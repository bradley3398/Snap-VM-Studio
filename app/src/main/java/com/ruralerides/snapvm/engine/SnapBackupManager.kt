package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * `.snapbackup` Portable Container Export & Import Manager.
 *
 * Exports container config JSON, verified healthy `.reg` hives, `dxvk.conf`, and
 * user-installed apps/saves (`drive_c/SnapVM_Apps/`, `drive_c/users/`) into a single
 * portable `.snapbackup` ZIP archive (never following symlinks!).
 */
object SnapBackupManager {

    data class BackupResult(
        val success: Boolean,
        val archiveFile: File,
        val fileCount: Int,
        val sizeBytes: Long,
        val message: String
    )

    suspend fun exportContainerBackup(
        containerId: Int,
        prefixDir: File,
        configFile: File?,
        outputArchive: File
    ): BackupResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            if (!prefixDir.isDirectory) {
                return@withContainerLock BackupResult(false, outputArchive, 0, 0L, "Prefix directory does not exist.")
            }
            outputArchive.parentFile?.mkdirs()
            val tmp = File(outputArchive.parentFile, "${outputArchive.name}.tmp")
            var count = 0
            runCatching {
                ZipOutputStream(FileOutputStream(tmp)).use { zos ->
                    if (configFile != null && configFile.isFile) {
                        addFileToZip(zos, configFile, "container.json")
                        count++
                    }
                    listOf("system.reg", "user.reg", "userdef.reg", "dxvk.conf").forEach { name ->
                        val f = File(prefixDir, name)
                        if (f.isFile && !Files.isSymbolicLink(f.toPath())) {
                            addFileToZip(zos, f, "prefix/$name")
                            count++
                        }
                    }
                    listOf("drive_c/SnapVM_Apps", "drive_c/users").forEach { rel ->
                        val dir = File(prefixDir, rel)
                        if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                            count += addDirRecursivelyNoFollow(zos, dir, "prefix/$rel")
                        }
                    }
                }
                ContainerLockManager.unlinkBeforeWrite(outputArchive)
                if (!tmp.renameTo(outputArchive)) {
                    tmp.copyTo(outputArchive, overwrite = true)
                    tmp.delete()
                }
                BackupResult(
                    success = true,
                    archiveFile = outputArchive,
                    fileCount = count,
                    sizeBytes = outputArchive.length(),
                    message = "Exported $count file(s) to ${outputArchive.name}."
                )
            }.getOrElse { err ->
                tmp.delete()
                BackupResult(false, outputArchive, 0, 0L, "Backup export failed: ${err.message}")
            }
        }
    }

    suspend fun restoreContainerBackup(
        containerId: Int,
        archiveFile: File,
        targetPrefixDir: File,
        targetConfigFile: File? = null
    ): BackupResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            if (!archiveFile.isFile) {
                return@withContainerLock BackupResult(false, archiveFile, 0, 0L, "Backup archive not found.")
            }
            targetPrefixDir.mkdirs()
            val canonPrefix = targetPrefixDir.canonicalPath
            var restored = 0
            runCatching {
                ZipInputStream(archiveFile.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val name = entry.name
                            val dest: File? = when {
                                name == "container.json" && targetConfigFile != null -> targetConfigFile
                                name.startsWith("prefix/") -> {
                                    val rel = name.removePrefix("prefix/")
                                    val candidate = File(targetPrefixDir, rel)
                                    // Zip-Slip path traversal protection
                                    if (candidate.canonicalPath.startsWith(canonPrefix + File.separator)) candidate else null
                                }
                                else -> null
                            }
                            if (dest != null) {
                                dest.parentFile?.mkdirs()
                                ContainerLockManager.unlinkBeforeWrite(dest)
                                FileOutputStream(dest).use { out -> zis.copyTo(out) }
                                restored++
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                BackupResult(
                    success = restored > 0,
                    archiveFile = archiveFile,
                    fileCount = restored,
                    sizeBytes = archiveFile.length(),
                    message = "Restored $restored file(s) from ${archiveFile.name}."
                )
            }.getOrElse { err ->
                BackupResult(false, archiveFile, 0, 0L, "Backup restore failed: ${err.message}")
            }
        }
    }

    private fun addFileToZip(zos: ZipOutputStream, file: File, entryName: String) {
        zos.putNextEntry(ZipEntry(entryName))
        file.inputStream().use { it.copyTo(zos) }
        zos.closeEntry()
    }

    private fun addDirRecursivelyNoFollow(zos: ZipOutputStream, root: File, baseEntryPath: String): Int {
        var added = 0
        val stack = ArrayDeque<Pair<File, String>>()
        stack.add(root to baseEntryPath)
        while (stack.isNotEmpty()) {
            val (dir, relBase) = stack.removeFirst()
            dir.listFiles()?.forEach { child ->
                if (Files.isSymbolicLink(child.toPath())) return@forEach
                val childEntry = "$relBase/${child.name}"
                if (child.isDirectory) {
                    stack.add(child to childEntry)
                } else if (child.isFile) {
                    addFileToZip(zos, child, childEntry)
                    added++
                }
            }
        }
        return added
    }
}
