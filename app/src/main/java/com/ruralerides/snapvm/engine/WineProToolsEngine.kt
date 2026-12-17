package com.ruralerides.snapvm.engine

import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Production Wine & Vanilla Proton Pro Tools Engine:
 * - Live Wine Task Manager (/proc live scan + mapped X11 windows)
 * - Win64-Guarded Safe Registry Editor (strictly enforces hasHealthyWin64SystemReg + atomic writes + Mutex)
 * - Prefix Backup & Restore (.zip archive of healthy .reg hives + drive_c user data)
 * - Live DXVK / VKD3D / Mesa Shader Cache telemetry & cleanup
 * - Container DLL override editor helpers
 */
object WineProToolsEngine {

    data class LiveWineTask(
        val id: String,
        val pid: Int?,
        val windowId: Int?,
        val name: String,
        val detail: String,
        val memoryMb: Int,
        val isWindowBacked: Boolean
    )

    data class SafeRegEntry(
        val section: String,
        val key: String,
        val value: String,
        val isDword: Boolean,
        val description: String
    )

    data class PrefixBackupInfo(
        val fileName: String,
        val filePath: String,
        val sizeBytes: Long,
        val createdAtMs: Long,
        val label: String
    ) {
        val sizeMbLabel: String
            get() = String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
    }

    data class ShaderCacheStats(
        val totalBytes: Long,
        val fileCount: Int,
        val locations: List<String>
    ) {
        val sizeMbLabel: String
            get() = String.format(Locale.US, "%.1f MB", totalBytes / (1024.0 * 1024.0))
    }

    data class SafeRegEditResult(
        val success: Boolean,
        val message: String
    )

    data class BackupOperationResult(
        val success: Boolean,
        val message: String,
        val backupInfo: PrefixBackupInfo? = null
    )

    /**
     * Whitelisted safe user.reg sections permitted for interactive inspection and editing.
     */
    val SAFE_REGISTRY_SECTIONS: List<Pair<String, String>> = listOf(
        "Software\\\\Wine\\\\Direct3D" to "Direct3D Renderer & Video Memory",
        "Software\\\\Wine\\\\Drivers" to "Audio & Graphics Drivers",
        "Software\\\\Wine\\\\DllOverrides" to "Native / Builtin DLL Overrides",
        "Software\\\\Wine\\\\X11 Driver" to "X11 Desktop & Windowing",
        "Software\\\\Wine\\\\WineDbg" to "Crash Dialog & Debugger Policy",
        "Control Panel\\\\Desktop" to "Desktop Font Smoothing & Theme"
    )

    /**
     * Scans live Wine/Proton/Box64/FEX tasks from /proc combined with live mapped [SNAPVM-X11] windows.
     */
    suspend fun scanLiveWineTasks(
        containerId: Int,
        mappedWindows: List<WineWindowSummary>,
        activeWinePid: Int?
    ): List<LiveWineTask> = withContext(Dispatchers.IO) {
        val tasks = mutableListOf<LiveWineTask>()
        val seenPids = mutableSetOf<Int>()

        // 1. Live mapped X11 windows first
        mappedWindows.forEach { win ->
            tasks += LiveWineTask(
                id = "win_${win.windowId}",
                pid = null,
                windowId = win.windowId,
                name = win.title.ifBlank { "Wine Window #${win.windowId}" },
                detail = buildString {
                    append("Window #${win.windowId}")
                    when {
                        win.isMinimized -> append(" • Minimized")
                        win.isMaximized -> append(" • Maximized")
                        win.isFocused -> append(" • Focused")
                        else -> append(" • Active Window")
                    }
                },
                memoryMb = 0,
                isWindowBacked = true
            )
        }

        // 2. Live /proc scan for Wine / Proton / Box64 / FEX child processes owned by our UID
        val myUid = runCatching { Process.myUid() }.getOrDefault(-1)
        val prefixTag = "wine_prefix_vm_$containerId"
        val procDir = File("/proc")
        if (procDir.isDirectory) {
            procDir.listFiles()?.forEach { entry ->
                val pid = entry.name.toIntOrNull() ?: return@forEach
                if (pid <= 1 || pid == Process.myPid()) return@forEach
                val cmdline = runCatching {
                    File(entry, "cmdline").readBytes()
                        .map { b -> if (b == 0.toByte()) ' ' else b.toInt().toChar() }
                        .joinToString("")
                        .trim()
                }.getOrDefault("")
                if (cmdline.isBlank()) return@forEach

                val lower = cmdline.lowercase(Locale.ROOT)
                val isWineProcess = lower.contains("wine") ||
                    lower.contains("proton") ||
                    lower.contains("box64") ||
                    lower.contains("fex") ||
                    lower.contains(".exe") ||
                    pid == activeWinePid

                if (!isWineProcess) return@forEach

                // Verify process belongs to our app UID when /proc/<pid>/status is readable
                val statusText = runCatching { File(entry, "status").readText() }.getOrDefault("")
                if (myUid >= 0 && statusText.isNotBlank()) {
                    val uidLine = statusText.lineSequence().firstOrNull { it.startsWith("Uid:") }
                    val procUid = uidLine?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull()
                    if (procUid != null && procUid != myUid) return@forEach
                }

                // Prefer processes belonging to this container prefix if environ is readable
                val envText = runCatching { File(entry, "environ").readText() }.getOrDefault("")
                val belongsToContainer = envText.isBlank() || envText.contains(prefixTag) || pid == activeWinePid
                if (!belongsToContainer) return@forEach

                val rssKb = statusText.lineSequence()
                    .firstOrNull { it.startsWith("VmRSS:") }
                    ?.replace(Regex("[^0-9]"), "")
                    ?.toIntOrNull() ?: 0
                val displayName = cmdline.split(' ')
                    .lastOrNull { it.endsWith(".exe", ignoreCase = true) }
                    ?.substringAfterLast('\\')
                    ?.substringAfterLast('/')
                    ?: cmdline.substringBefore(' ').substringAfterLast('/')

                if (seenPids.add(pid)) {
                    tasks += LiveWineTask(
                        id = "pid_$pid",
                        pid = pid,
                        windowId = null,
                        name = displayName.ifBlank { "wine-proc-$pid" },
                        detail = "PID $pid • ${cmdline.take(64)}",
                        memoryMb = (rssKb / 1024).coerceAtLeast(1),
                        isWindowBacked = false
                    )
                }
            }
        }
        tasks.sortedWith(compareByDescending<LiveWineTask> { it.isWindowBacked }.thenByDescending { it.memoryMb })
    }

    /**
     * Terminates a live Wine process PID cleanly (SIGTERM).
     */
    suspend fun terminateWinePid(pid: Int): Boolean = withContext(Dispatchers.IO) {
        if (pid <= 1 || pid == Process.myPid()) return@withContext false
        runCatching {
            Process.sendSignal(pid, 15) // SIGTERM
            true
        }.getOrDefault(false)
    }

    /**
     * Reads safe user.reg entries from an initialized Win64 prefix.
     */
    suspend fun readSafeRegistryEntries(prefixDir: File): Pair<Boolean, List<SafeRegEntry>> =
        withContext(Dispatchers.IO) {
            val healthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
            if (!healthy) {
                return@withContext false to emptyList()
            }
            val userReg = File(prefixDir, "user.reg")
            if (!userReg.isFile || userReg.length() == 0L) {
                return@withContext true to emptyList()
            }
            val allowedMap = SAFE_REGISTRY_SECTIONS.toMap()
            val entries = mutableListOf<SafeRegEntry>()
            var currentSection: String? = null
            runCatching {
                userReg.readLines(StandardCharsets.UTF_8).forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.startsWith("[") && line.contains("]")) {
                        val sec = line.substringAfter("[").substringBefore("]")
                        currentSection = allowedMap.keys.firstOrNull { sec.equals(it, ignoreCase = true) }
                    } else if (currentSection != null && line.startsWith("\"") && line.contains("=")) {
                        val key = line.substringAfter("\"").substringBefore("\"")
                        val rawVal = line.substringAfter("=").trim()
                        val isDword = rawVal.startsWith("dword:", ignoreCase = true)
                        val cleanVal = if (isDword) {
                            rawVal.removePrefix("dword:")
                        } else {
                            rawVal.trim('"')
                        }
                        if (key.isNotBlank()) {
                            entries += SafeRegEntry(
                                section = currentSection!!,
                                key = key,
                                value = cleanVal,
                                isDword = isDword,
                                description = allowedMap[currentSection] ?: currentSection!!
                            )
                        }
                    }
                }
            }
            true to entries
        }

    /**
     * Updates or inserts a key inside a whitelisted safe user.reg section.
     * Strictly gated by [WineEngineFutureGuard.hasHealthyWin64SystemReg], per-container Mutex, and atomic writes.
     */
    suspend fun upsertSafeRegistryEntry(
        containerId: Int,
        prefixDir: File,
        section: String,
        key: String,
        value: String,
        isDword: Boolean = false
    ): SafeRegEditResult = ContainerLockManager.withContainerLock(containerId) {
        withContext(Dispatchers.IO) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                return@withContext SafeRegEditResult(
                    success = false,
                    message = "Blocked: Container prefix is not initialized as healthy Win64 yet. Boot the container once first."
                )
            }
            val canonicalSection = SAFE_REGISTRY_SECTIONS
                .firstOrNull { it.first.equals(section.trim(), ignoreCase = true) }
                ?.first
                ?: return@withContext SafeRegEditResult(
                    success = false,
                    message = "Blocked: Registry branch '$section' is outside the safe allowlist."
                )
            val cleanKey = key.trim().replace("\"", "").replace("\n", "").replace("\r", "")
            val cleanVal = value.trim().replace("\n", "").replace("\r", "")
            if (cleanKey.isBlank()) {
                return@withContext SafeRegEditResult(false, "Registry key name cannot be blank.")
            }

            val formattedLine = if (isDword) {
                val parsedHex = cleanVal.removePrefix("0x").removePrefix("0X").lowercase(Locale.ROOT)
                    .filter { it in '0'..'9' || it in 'a'..'f' }
                    .padStart(8, '0')
                    .takeLast(8)
                "\"$cleanKey\"=dword:$parsedHex"
            } else {
                val escaped = cleanVal.replace("\\", "\\\\").replace("\"", "\\\"")
                "\"$cleanKey\"=\"$escaped\""
            }

            val userReg = File(prefixDir, "user.reg")
            val originalLines = if (userReg.isFile) {
                userReg.readLines(StandardCharsets.UTF_8).toMutableList()
            } else {
                mutableListOf("WINE REGISTRY Version 2", "#arch=win64", "")
            }

            var sectionHeaderIdx = -1
            var nextSectionIdx = originalLines.size
            for (i in originalLines.indices) {
                val trimmed = originalLines[i].trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val headerName = trimmed.substringAfter("[").substringBefore("]")
                    if (sectionHeaderIdx < 0 && headerName.equals(canonicalSection, ignoreCase = true)) {
                        sectionHeaderIdx = i
                    } else if (sectionHeaderIdx >= 0) {
                        nextSectionIdx = i
                        break
                    }
                }
            }

            if (sectionHeaderIdx < 0) {
                originalLines.add("")
                originalLines.add("[$canonicalSection] ${System.currentTimeMillis() / 1000L}")
                originalLines.add(formattedLine)
            } else {
                var replaced = false
                for (i in (sectionHeaderIdx + 1) until nextSectionIdx) {
                    val trimmed = originalLines[i].trim()
                    if (trimmed.startsWith("\"$cleanKey\"=", ignoreCase = true)) {
                        originalLines[i] = formattedLine
                        replaced = true
                        break
                    }
                }
                if (!replaced) {
                    originalLines.add(nextSectionIdx, formattedLine)
                }
            }

            ContainerLockManager.unlinkBeforeWrite(userReg)
            val written = ContainerLockManager.atomicWriteText(
                userReg,
                originalLines.joinToString("\n") + "\n"
            )
            if (written) {
                SafeRegEditResult(true, "Saved [$canonicalSection] \"$cleanKey\" cleanly.")
            } else {
                SafeRegEditResult(false, "Atomic write to user.reg failed.")
            }
        }
    }

    /**
     * Scans live DXVK, VKD3D-Proton, and Mesa shader caches for a container.
     */
    suspend fun inspectShaderCache(filesDir: File, containerId: Int): ShaderCacheStats =
        withContext(Dispatchers.IO) {
            val prefixDir = EngineModeRouter.winePrefixDir(filesDir, containerId)
            val dirs = listOf(
                File(prefixDir, "dxvk_cache"),
                File(prefixDir, "vkd3d_cache"),
                File(prefixDir, "mesa_shader_cache"),
                File(filesDir, "shader_cache/container_$containerId"),
                File(filesDir, "mesa_shader_cache")
            ).filter { it.isDirectory }

            var totalBytes = 0L
            var count = 0
            val activeLocations = mutableListOf<String>()
            dirs.forEach { dir ->
                if (isSymlink(dir)) return@forEach
                var dirBytes = 0L
                dir.walkTopDown()
                    .onEnter { !isSymlink(it) }
                    .filter { !isSymlink(it) && it.isFile }
                    .forEach { f ->
                        val len = f.length()
                        totalBytes += len
                        dirBytes += len
                        count++
                    }
                if (dirBytes > 0L) activeLocations += dir.name
            }
            ShaderCacheStats(totalBytes = totalBytes, fileCount = count, locations = activeLocations)
        }

    /**
     * Clears DXVK/VKD3D/Mesa shader caches cleanly to fix shader corruption or reclaim storage.
     */
    suspend fun clearShaderCache(filesDir: File, containerId: Int): String =
        ContainerLockManager.withContainerLock(containerId) {
            withContext(Dispatchers.IO) {
                val prefixDir = EngineModeRouter.winePrefixDir(filesDir, containerId)
                val dirs = listOf(
                    File(prefixDir, "dxvk_cache"),
                    File(prefixDir, "vkd3d_cache"),
                    File(prefixDir, "mesa_shader_cache"),
                    File(filesDir, "shader_cache/container_$containerId")
                )
                var removedFiles = 0
                var freedBytes = 0L
                dirs.forEach { dir ->
                    if (dir.isDirectory && !isSymlink(dir)) {
                        dir.walkTopDown()
                            .onEnter { !isSymlink(it) }
                            .filter { !isSymlink(it) && it.isFile }
                            .forEach { f ->
                                val len = f.length()
                                if (f.delete()) {
                                    removedFiles++
                                    freedBytes += len
                                }
                            }
                    }
                }
                val mb = String.format(Locale.US, "%.1f", freedBytes / (1024.0 * 1024.0))
                "Cleared $removedFiles shader cache files ($mb MB reclaimed)."
            }
        }

    fun backupsDir(filesDir: File, containerId: Int): File =
        File(filesDir, "wine_backups/container_$containerId").apply { mkdirs() }

    /**
     * Lists existing compressed prefix backups for a container, newest first.
     */
    suspend fun listPrefixBackups(filesDir: File, containerId: Int): List<PrefixBackupInfo> =
        withContext(Dispatchers.IO) {
            val dir = backupsDir(filesDir, containerId)
            dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".zip", ignoreCase = true) }
                ?.sortedByDescending { it.lastModified() }
                ?.map { file ->
                    PrefixBackupInfo(
                        fileName = file.name,
                        filePath = file.absolutePath,
                        sizeBytes = file.length(),
                        createdAtMs = file.lastModified(),
                        label = file.name.removeSuffix(".zip").replace("_", " ")
                    )
                }.orEmpty()
        }

    /**
     * Creates a real compressed .zip backup of a container's registry hives, app profiles, and drive_c user files.
     * Strictly skips symlink loops (`dosdevices/`) and huge cache/temp directories so backups stay fast and clean.
     */
    suspend fun createPrefixBackup(
        filesDir: File,
        containerId: Int,
        label: String = "Snapshot"
    ): BackupOperationResult = ContainerLockManager.withContainerLock(containerId) {
        withContext(Dispatchers.IO) {
            val prefixDir = EngineModeRouter.winePrefixDir(filesDir, containerId)
            if (!prefixDir.isDirectory) {
                return@withContext BackupOperationResult(false, "Container prefix does not exist yet.")
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val safeLabel = label.trim().replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifBlank { "Snapshot" }
            val outDir = backupsDir(filesDir, containerId)
            val tmpFile = File(outDir, "${safeLabel}_${stamp}.zip.tmp")
            val finalFile = File(outDir, "${safeLabel}_${stamp}.zip")

            val result = runCatching {
                var archivedCount = 0
                val rootCanonical = prefixDir.canonicalPath
                ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpFile))).use { zos ->
                    fun addFile(file: File, entryName: String) {
                        if (!file.isFile) return
                        // Prevent traversing symlinks outside the prefix
                        val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return
                        if (!canonical.startsWith(rootCanonical)) return
                        zos.putNextEntry(ZipEntry(entryName))
                        BufferedInputStream(FileInputStream(file)).use { bis ->
                            bis.copyTo(zos, 32 * 1024)
                        }
                        zos.closeEntry()
                        archivedCount++
                    }

                    // Always include registry hives and per-app profile metadata
                    listOf("system.reg", "user.reg", "userdef.reg", ".update-timestamp", WineAppProfileStore.PREFIX_PROFILES_FILE_NAME)
                        .forEach { name ->
                            val f = File(prefixDir, name)
                            if (f.isFile) addFile(f, name)
                        }

                    // Include drive_c/users and drive_c/ProgramData (saves, configs, shortcuts)
                    val driveC = File(prefixDir, "drive_c")
                    if (driveC.isDirectory) {
                        val skipDirs = setOf("temp", "cache", "dxvk_cache", "vkd3d_cache", "mesa_shader_cache", "installer")
                        driveC.walkTopDown()
                            .onEnter { dir -> dir.name.lowercase(Locale.ROOT) !in skipDirs && !isSymlink(dir) }
                            .filter { it.isFile && !isSymlink(it) && it.length() <= 64L * 1024L * 1024L }
                            .forEach { f ->
                                val rel = f.relativeTo(prefixDir).path.replace('\\', '/')
                                addFile(f, rel)
                            }
                    }
                }
                if (archivedCount == 0) {
                    tmpFile.delete()
                    return@runCatching BackupOperationResult(false, "Prefix has no files to back up yet.")
                }
                if (finalFile.exists()) finalFile.delete()
                check(tmpFile.renameTo(finalFile)) { "Failed to finalize prefix backup archive." }
                val info = PrefixBackupInfo(
                    fileName = finalFile.name,
                    filePath = finalFile.absolutePath,
                    sizeBytes = finalFile.length(),
                    createdAtMs = finalFile.lastModified(),
                    label = safeLabel.replace("_", " ")
                )
                BackupOperationResult(
                    success = true,
                    message = "Backed up $archivedCount prefix files (${info.sizeMbLabel}).",
                    backupInfo = info
                )
            }
            result.getOrElse { err ->
                runCatching { tmpFile.delete() }
                BackupOperationResult(false, "Prefix backup failed: ${err.message}")
            }
        }
    }

    /**
     * Restores a previously created compressed prefix backup safely (guards against zip-slip and unlinks Proton symlinks).
     */
    suspend fun restorePrefixBackup(
        filesDir: File,
        containerId: Int,
        backupFile: File
    ): BackupOperationResult = ContainerLockManager.withContainerLock(containerId) {
        withContext(Dispatchers.IO) {
            if (!backupFile.isFile) {
                return@withContext BackupOperationResult(false, "Backup archive not found.")
            }
            val prefixDir = EngineModeRouter.winePrefixDir(filesDir, containerId).apply { mkdirs() }
            val canonicalRoot = prefixDir.canonicalPath
            runCatching {
                var restoredCount = 0
                ZipInputStream(BufferedInputStream(FileInputStream(backupFile))).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val normalizedName = entry.name.replace('\\', '/').trimStart('/')
                        val hasTraversal = normalizedName.isBlank() ||
                            normalizedName.split('/').any { it == ".." } ||
                            normalizedName.contains(':')
                        if (!entry.isDirectory && !hasTraversal) {
                            val target = File(prefixDir, normalizedName)
                            val targetCanonical = target.canonicalPath
                            if (targetCanonical.startsWith(canonicalRoot + File.separator)) {
                                target.parentFile?.mkdirs()
                                ContainerLockManager.unlinkBeforeWrite(target)
                                FileOutputStream(target).use { fos ->
                                    zis.copyTo(fos, 32 * 1024)
                                }
                                restoredCount++
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                val regHealthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
                val suffix = if (regHealthy) "Win64 registry verified." else "Boot container to refresh registry."
                BackupOperationResult(true, "Restored $restoredCount files from ${backupFile.name}. $suffix")
            }.getOrElse { err ->
                BackupOperationResult(false, "Restore failed: ${err.message}")
            }
        }
    }

    /**
     * Parses a semicolon-delimited WINEDLLOVERRIDES string into an ordered map of dll -> mode.
     */
    fun parseDllOverrides(raw: String): LinkedHashMap<String, String> {
        val result = linkedMapOf<String, String>()
        raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { token ->
            val idx = token.indexOf('=')
            if (idx > 0) {
                val names = token.substring(0, idx).split(',').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
                val mode = token.substring(idx + 1).trim().ifBlank { "n,b" }
                names.forEach { n -> result[n] = mode }
            }
        }
        return result
    }

    fun formatDllOverrides(map: Map<String, String>): String =
        map.entries.joinToString(";") { (k, v) -> "${k.trim().lowercase(Locale.ROOT)}=${v.trim()}" }

    private fun isSymlink(file: File): Boolean {
        return runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)
    }
}
