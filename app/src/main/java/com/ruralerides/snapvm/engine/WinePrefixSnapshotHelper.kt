package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class PrefixSnapshotMeta(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val formattedDate: String,
    val containerId: Int
)

object WinePrefixSnapshotHelper {

    fun snapshotDir(filesDir: File, containerId: Int): File =
        File(filesDir, "prefix_snapshots").apply { mkdirs() }

    fun listSnapshots(filesDir: File, containerId: Int): List<PrefixSnapshotMeta> {
        val dir = snapshotDir(filesDir, containerId)
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("${containerId}_") && f.name.endsWith(".tar.gz") }
            ?: return emptyList()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return files.sortedByDescending { it.lastModified() }.map { f ->
            val size = f.length()
            val dateStr = fmt.format(Date(f.lastModified()))
            PrefixSnapshotMeta(
                file = f,
                name = f.name,
                sizeBytes = size,
                formattedDate = dateStr,
                containerId = containerId
            )
        }
    }

    /**
     * Creates a gzipped tar/zip snapshot of [prefixDir], explicitly skipping dosdevices/d:,
     * dosdevices/z:, symlinks pointing to external storage, and temp/lock files.
     */
    fun createSnapshot(filesDir: File, containerId: Int, prefixDir: File): File? {
        if (!prefixDir.isDirectory) return null
        val dir = snapshotDir(filesDir, containerId)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val snapshotFile = File(dir, "${containerId}_${timestamp}.tar.gz")

        return runCatching {
            FileOutputStream(snapshotFile).use { fos ->
                GZIPOutputStream(fos).use { gzos ->
                    ZipOutputStream(gzos).use { zos ->
                        val prefixPath = prefixDir.toPath().toAbsolutePath()
                        prefixDir.walkTopDown().forEach { file ->
                            val absPath = file.toPath().toAbsolutePath()
                            val relPath = prefixPath.relativize(absPath).toString().replace('\\', '/')

                            // Skip root itself
                            if (relPath.isBlank() || relPath == ".") return@forEach

                            // Exclude dosdevices/d:, dosdevices/z:, and external storage symlinks
                            if (relPath.startsWith("dosdevices/d:") || relPath.startsWith("dosdevices/z:") ||
                                relPath.equals("dosdevices/d", ignoreCase = true) || relPath.equals("dosdevices/z", ignoreCase = true)) {
                                return@forEach
                            }

                            // Check if file is a symlink pointing outside or to external storage
                            if (Files.isSymbolicLink(absPath)) {
                                val target = runCatching { Files.readSymbolicLink(absPath) }.getOrNull()?.toString().orEmpty()
                                if (target.contains("/storage/emulated") || target.contains("/sdcard") || target.startsWith("/")) {
                                    return@forEach
                                }
                            }

                            // Skip temp and lock files
                            if (relPath.contains("/tmp/") || relPath.startsWith("tmp/") ||
                                file.name.endsWith(".lock", ignoreCase = true) ||
                                file.name.endsWith("~", ignoreCase = true)) {
                                return@forEach
                            }

                            if (file.isFile) {
                                val entryName = relPath
                                zos.putNextEntry(ZipEntry(entryName))
                                FileInputStream(file).use { fis ->
                                    fis.copyTo(zos)
                                }
                                zos.closeEntry()
                            } else if (file.isDirectory) {
                                val entryName = if (relPath.endsWith("/")) relPath else "$relPath/"
                                zos.putNextEntry(ZipEntry(entryName))
                                zos.closeEntry()
                            }
                        }
                    }
                }
            }
            if (snapshotFile.exists() && snapshotFile.length() > 0L) snapshotFile else null
        }.getOrNull()
    }

    /**
     * Restores a prefix snapshot into [prefixDir], safely clearing existing contents
     * and re-applying dosdevices d: and z: symlinks.
     */
    fun restoreSnapshot(context: Context, containerId: Int, prefixDir: File, snapshotFile: File): Boolean {
        if (!snapshotFile.isFile) return false
        return runCatching {
            // Safely clear prefix contents
            if (prefixDir.exists()) {
                prefixDir.walkTopDown().sortedDescending().forEach { it.delete() }
            }
            prefixDir.mkdirs()

            // Extract snapshot
            FileInputStream(snapshotFile).use { fis ->
                GZIPInputStream(fis).use { gzis ->
                    ZipInputStream(gzis).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val newFile = File(prefixDir, entry.name)
                            if (entry.isDirectory) {
                                newFile.mkdirs()
                            } else {
                                newFile.parentFile?.mkdirs()
                                FileOutputStream(newFile).use { fos ->
                                    zis.copyTo(fos)
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
            }

            // Re-apply dosdevices/d: and dosdevices/z: symlinks
            val dosDevices = File(prefixDir, "dosdevices").apply { mkdirs() }
            val dLink = File(dosDevices, "d:")
            val zLink = File(dosDevices, "z:")
            if (!dLink.exists()) {
                runCatching {
                    val downloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)?.absolutePath
                        ?: "/storage/emulated/0/Download"
                    java.nio.file.Files.createSymbolicLink(dLink.toPath(), File(downloads).toPath())
                }
            }
            if (!zLink.exists()) {
                runCatching {
                    java.nio.file.Files.createSymbolicLink(zLink.toPath(), File("/").toPath())
                }
            }
            true
        }.getOrDefault(false)
    }

    fun deleteSnapshot(snapshotFile: File): Boolean {
        return runCatching { snapshotFile.delete() }.getOrDefault(false)
    }
}
