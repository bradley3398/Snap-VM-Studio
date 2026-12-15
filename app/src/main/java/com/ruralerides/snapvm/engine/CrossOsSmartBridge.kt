package com.ruralerides.snapvm.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Native Windows <-> Android OS Bridge:
 * 1. Stages Android `ACTION_VIEW` / `ACTION_SEND` `content://` URIs cleanly into fast internal storage.
 * 2. Dispatches `.zip`/`.cab`/`.dll`/`.msi`/`.bat`/`.cmd`/`.lnk`/`.snaprecipe`/`.exe` cleanly
 *    (NEVER passing `.zip`/`.cab` or ARM64 PE `0xAA64` to `wine`).
 * 3. `winebrowser` -> Android URL bridge.
 * 4. Windows Downloads & Installer Completion Android Notifications + Virtual PDF Print Share bridge.
 */
object CrossOsSmartBridge {

    const val CHANNEL_ID_BRIDGE = "snapvm_cross_os_bridge"

    enum class DispatchKind {
        EXECUTABLE_EXE,
        MSI_INSTALLER,
        BATCH_SCRIPT,
        SHORTCUT_LNK,
        ARCHIVE_DLL_PACK,
        ARCHIVE_PORTABLE_APP,
        SINGLE_DLL_IMPORT,
        SNAP_RECIPE,
        UNSUPPORTED_OR_BLOCKED
    }

    data class StagedFileResult(
        val success: Boolean,
        val stagedFile: File?,
        val originalName: String,
        val dispatchKind: DispatchKind,
        val message: String
    )

    data class DispatchExecutionPlan(
        val kind: DispatchKind,
        val wineCommandArgs: List<String>,
        val workingDirectory: File?,
        val extractedDestinationDir: File?,
        val importedDllCount: Int = 0,
        val message: String
    )

    fun classifyFileName(fileName: String): DispatchKind {
        val low = fileName.trim().lowercase(Locale.ROOT)
        return when {
            low.endsWith(".exe") -> DispatchKind.EXECUTABLE_EXE
            low.endsWith(".msi") -> DispatchKind.MSI_INSTALLER
            low.endsWith(".bat") || low.endsWith(".cmd") -> DispatchKind.BATCH_SCRIPT
            low.endsWith(".lnk") -> DispatchKind.SHORTCUT_LNK
            low.endsWith(".dll") -> DispatchKind.SINGLE_DLL_IMPORT
            low.endsWith(".snaprecipe") -> DispatchKind.SNAP_RECIPE
            low.endsWith(".zip") || low.endsWith(".cab") || low.endsWith(".7z") -> DispatchKind.ARCHIVE_PORTABLE_APP
            else -> DispatchKind.UNSUPPORTED_OR_BLOCKED
        }
    }

    suspend fun stageContentUri(
        context: Context,
        uri: Uri,
        fallbackFileName: String? = null
    ): StagedFileResult = withContext(Dispatchers.IO) {
        val resolvedName = resolveDisplayName(context, uri) ?: fallbackFileName ?: "imported_${System.currentTimeMillis()}"
        val safeName = resolvedName.replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
        val stageDir = File(context.filesDir, "staged_imports").apply { mkdirs() }
        val destFile = File(stageDir, safeName)

        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { ins ->
                val tmp = File(stageDir, "$safeName.tmp")
                tmp.outputStream().use { fos ->
                    ins.copyTo(fos, 64 * 1024)
                    fos.fd.sync()
                }
                if (destFile.exists()) destFile.delete()
                tmp.renameTo(destFile) || tmp.copyTo(destFile, overwrite = true).also { tmp.delete() }.exists()
            } ?: false
        }.getOrDefault(false)

        if (!copied || !destFile.isFile) {
            return@withContext StagedFileResult(
                success = false,
                stagedFile = null,
                originalName = safeName,
                dispatchKind = DispatchKind.UNSUPPORTED_OR_BLOCKED,
                message = "Could not read file from Android URI."
            )
        }

        val kind = classifyFileName(safeName)
        StagedFileResult(
            success = true,
            stagedFile = destFile,
            originalName = safeName,
            dispatchKind = kind,
            message = "Staged $safeName (${destFile.length() / 1024} KB)"
        )
    }

    /**
     * Dispatches any staged file cleanly:
     * - `.zip` containing only DLLs -> extracts into `system32` (`0x8664`) / `syswow64` (`0x014C`), skipping `0xAA64`, symlink-safe!
     * - `.zip` containing an `.exe` -> extracts portable app to `drive_c/Program Files/<AppName>/`, returns `.exe` launch plan.
     * - `.exe` -> blocks `0xAA64` ARM64 PE immediately; returns launch command with `workingDirectory = file.parentFile`.
     * - `.msi` -> `msiexec /i "<path>"`.
     * - `.bat`/`.cmd` -> `cmd.exe /c "<path>"`.
     * - `.lnk` -> `start "<path>"`.
     * NEVER passes `.zip` or `.cab` directly to `wine`.
     */
    fun prepareFileDispatch(
        file: File,
        prefixDir: File
    ): DispatchExecutionPlan {
        if (!file.isFile) {
            return DispatchExecutionPlan(DispatchKind.UNSUPPORTED_OR_BLOCKED, emptyList(), null, null, 0, "File does not exist.")
        }
        val low = file.name.lowercase(Locale.ROOT)
        return when {
            low.endsWith(".zip") -> dispatchZipArchive(file, prefixDir)
            low.endsWith(".cab") -> {
                DispatchExecutionPlan(
                    kind = DispatchKind.ARCHIVE_DLL_PACK,
                    wineCommandArgs = emptyList(),
                    workingDirectory = null,
                    extractedDestinationDir = File(prefixDir, "drive_c/windows/system32"),
                    message = "CAB archives are extracted natively via SnapVM CAB extractor (never passed to wine directly)."
                )
            }
            low.endsWith(".dll") -> {
                val res = WineOnlineDllResolver.importSingleDllFile(file, prefixDir)
                DispatchExecutionPlan(
                    kind = DispatchKind.SINGLE_DLL_IMPORT,
                    wineCommandArgs = emptyList(),
                    workingDirectory = null,
                    extractedDestinationDir = res.destinationDir,
                    importedDllCount = if (res.imported) 1 else 0,
                    message = res.message
                )
            }
            low.endsWith(".exe") -> {
                if (WineEngineFutureGuard.isArm64WindowsPe(file)) {
                    DispatchExecutionPlan(
                        kind = DispatchKind.UNSUPPORTED_OR_BLOCKED,
                        wineCommandArgs = emptyList(),
                        workingDirectory = null,
                        extractedDestinationDir = null,
                        message = "Wrong CPU Architecture — ${file.name} is an ARM64 Windows PE (0xAA64). Download the x64 or x86 build."
                    )
                } else {
                    DispatchExecutionPlan(
                        kind = DispatchKind.EXECUTABLE_EXE,
                        wineCommandArgs = listOf(file.absolutePath),
                        workingDirectory = file.parentFile,
                        extractedDestinationDir = null,
                        message = "Ready to launch ${file.name} in ${file.parentFile?.name ?: "working dir"}."
                    )
                }
            }
            low.endsWith(".msi") -> DispatchExecutionPlan(
                kind = DispatchKind.MSI_INSTALLER,
                wineCommandArgs = listOf("msiexec", "/i", file.absolutePath),
                workingDirectory = file.parentFile,
                extractedDestinationDir = null,
                message = "Launching MSI installer via msiexec /i."
            )
            low.endsWith(".bat") || low.endsWith(".cmd") -> DispatchExecutionPlan(
                kind = DispatchKind.BATCH_SCRIPT,
                wineCommandArgs = listOf("cmd.exe", "/c", file.absolutePath),
                workingDirectory = file.parentFile,
                extractedDestinationDir = null,
                message = "Executing Windows batch script via cmd.exe /c."
            )
            low.endsWith(".lnk") -> DispatchExecutionPlan(
                kind = DispatchKind.SHORTCUT_LNK,
                wineCommandArgs = listOf("start", file.absolutePath),
                workingDirectory = file.parentFile,
                extractedDestinationDir = null,
                message = "Launching Windows shortcut via wine start."
            )
            else -> DispatchExecutionPlan(
                kind = DispatchKind.UNSUPPORTED_OR_BLOCKED,
                wineCommandArgs = emptyList(),
                workingDirectory = null,
                extractedDestinationDir = null,
                message = "Unsupported file type: ${file.name}"
            )
        }
    }

    private fun dispatchZipArchive(zipFile: File, prefixDir: File): DispatchExecutionPlan {
        val entries = mutableListOf<String>()
        runCatching {
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    if (!e.isDirectory) entries += e.name
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
        }
        val hasExe = entries.any { it.lowercase(Locale.ROOT).endsWith(".exe") }
        val hasDll = entries.any { it.lowercase(Locale.ROOT).endsWith(".dll") }

        if (hasDll && !hasExe) {
            val tmpExtract = File(prefixDir, ".tmp_dll_zip_${System.currentTimeMillis()}").apply { mkdirs() }
            var imported = 0
            try {
                ZipInputStream(FileInputStream(zipFile)).use { zis ->
                    var e = zis.nextEntry
                    while (e != null) {
                        if (!e.isDirectory && e.name.lowercase(Locale.ROOT).endsWith(".dll")) {
                            val outFile = File(tmpExtract, File(e.name).name)
                            outFile.outputStream().use { fos -> zis.copyTo(fos) }
                            if (WineOnlineDllResolver.importSingleDllFile(outFile, prefixDir).imported) {
                                imported++
                            }
                        }
                        zis.closeEntry()
                        e = zis.nextEntry
                    }
                }
            } finally {
                runCatching { tmpExtract.deleteRecursively() }
            }
            return DispatchExecutionPlan(
                kind = DispatchKind.ARCHIVE_DLL_PACK,
                wineCommandArgs = emptyList(),
                workingDirectory = null,
                extractedDestinationDir = File(prefixDir, "drive_c/windows/system32"),
                importedDllCount = imported,
                message = "Extracted and installed $imported DLL(s) into system32/syswow64."
            )
        }

        // Portable app archive -> extract into drive_c/Program Files/<AppName>/
        val safeAppFolder = zipFile.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._\\- ]"), "_").ifBlank { "PortableApp" }
        val destDir = File(prefixDir, "drive_c/Program Files/$safeAppFolder").apply { mkdirs() }
        val destCanonical = destDir.canonicalPath
        var primaryExe: File? = null

        runCatching {
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    val out = File(destDir, e.name)
                    if (out.canonicalPath.startsWith(destCanonical)) {
                        if (e.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { fos -> zis.copyTo(fos) }
                            val low = out.name.lowercase(Locale.ROOT)
                            if (primaryExe == null && low.endsWith(".exe") && !low.startsWith("unins")) {
                                primaryExe = out
                            }
                        }
                    }
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
        }

        val exe = primaryExe
        return DispatchExecutionPlan(
            kind = DispatchKind.ARCHIVE_PORTABLE_APP,
            wineCommandArgs = if (exe != null) listOf(exe.absolutePath) else emptyList(),
            workingDirectory = exe?.parentFile ?: destDir,
            extractedDestinationDir = destDir,
            message = if (exe != null) {
                "Extracted portable app to Program Files/$safeAppFolder and found ${exe.name}."
            } else {
                "Extracted archive to Program Files/$safeAppFolder."
            }
        )
    }

    fun openUrlInAndroidBrowser(context: Context, url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return false
        }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun sharePrintedPdfOrFile(context: Context, file: File, mimeType: String = "application/pdf"): Boolean {
        if (!file.isFile) return false
        return runCatching {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Share from Windows").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    fun notifyWindowsEvent(context: Context, title: String, message: String, notificationId: Int) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID_BRIDGE,
                    "Windows Downloads & Installers",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                nm.createNotificationChannel(channel)
            }
            val notif = NotificationCompat.Builder(context, CHANNEL_ID_BRIDGE)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(message)
                .setAutoCancel(true)
                .build()
            nm.notify(notificationId, notif)
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
