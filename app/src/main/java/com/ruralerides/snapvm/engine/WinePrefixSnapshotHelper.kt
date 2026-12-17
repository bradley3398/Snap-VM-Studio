package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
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
            PrefixSnapshotMeta(
                file = f,
                name = f.name,
                sizeBytes = f.length(),
                formattedDate = fmt.format(Date(f.lastModified())),
                containerId = containerId
            )
        }
    }

    /**
     * Creates a gzipped zip snapshot of [prefixDir], explicitly skipping `dosdevices/`,
     * `prefix_snapshots/`, external storage symlinks, and temp/lock files.
     */
    fun createSnapshot(filesDir: File, containerId: Int, prefixDir: File): File? =
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!prefixDir.isDirectory) return@withSyncPrefixLock null
            val dir = snapshotDir(filesDir, containerId)
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val snapshotFile = File(dir, "${containerId}_${timestamp}.tar.gz")
            val tmpFile = File(dir, ".${containerId}_${timestamp}.tar.gz.tmp")

            val result = runCatching {
                FileOutputStream(tmpFile).use { fos ->
                    GZIPOutputStream(fos).use { gzos ->
                        ZipOutputStream(gzos).use { zos ->
                            val prefixPath = prefixDir.toPath().toAbsolutePath().normalize()
                            Files.walkFileTree(prefixPath, object : SimpleFileVisitor<Path>() {
                                override fun preVisitDirectory(subDir: Path, attrs: BasicFileAttributes): FileVisitResult {
                                    if (subDir == prefixPath) return FileVisitResult.CONTINUE
                                    val name = subDir.fileName?.toString().orEmpty()
                                    if (attrs.isSymbolicLink || name == "dosdevices" || name == "prefix_snapshots") {
                                        return FileVisitResult.SKIP_SUBTREE
                                    }
                                    val relPath = prefixPath.relativize(subDir).toString().replace('\\', '/')
                                    if (relPath.startsWith("tmp/") || relPath.contains("/tmp/")) {
                                        return FileVisitResult.SKIP_SUBTREE
                                    }
                                    val entryName = if (relPath.endsWith("/")) relPath else "$relPath/"
                                    zos.putNextEntry(ZipEntry(entryName))
                                    zos.closeEntry()
                                    return FileVisitResult.CONTINUE
                                }

                                override fun visitFile(filePath: Path, attrs: BasicFileAttributes): FileVisitResult {
                                    if (attrs.isSymbolicLink) return FileVisitResult.CONTINUE
                                    val relPath = prefixPath.relativize(filePath).toString().replace('\\', '/')
                                    if (relPath.isBlank() ||
                                        relPath.startsWith("dosdevices/") ||
                                        relPath.startsWith("prefix_snapshots/") ||
                                        relPath.startsWith("tmp/") ||
                                        relPath.contains("/tmp/")
                                    ) {
                                        return FileVisitResult.CONTINUE
                                    }
                                    val file = filePath.toFile()
                                    if (file.name.endsWith(".lock", ignoreCase = true) ||
                                        file.name.endsWith("~", ignoreCase = true) ||
                                        file.canonicalPath == snapshotFile.canonicalPath ||
                                        file.canonicalPath == tmpFile.canonicalPath
                                    ) {
                                        return FileVisitResult.CONTINUE
                                    }
                                    if (file.isFile) {
                                        zos.putNextEntry(ZipEntry(relPath))
                                        FileInputStream(file).use { fis -> fis.copyTo(zos) }
                                        zos.closeEntry()
                                    }
                                    return FileVisitResult.CONTINUE
                                }
                            })
                        }
                    }
                }
                if (tmpFile.exists() && tmpFile.length() > 0L) {
                    if (snapshotFile.exists()) snapshotFile.delete()
                    if (tmpFile.renameTo(snapshotFile) || ContainerLockManager.atomicCopy(tmpFile, snapshotFile)) {
                        runCatching { tmpFile.delete() }
                        snapshotFile
                    } else {
                        runCatching { tmpFile.delete() }
                        null
                    }
                } else {
                    runCatching { tmpFile.delete() }
                    null
                }
            }.getOrNull()
            if (result == null) runCatching { tmpFile.delete() }
            result
        }

    /**
     * Restores a prefix snapshot into [prefixDir], safely clearing existing contents
     * without following symlinks, enforcing Zip-Slip protection, and re-applying dosdevices.
     */
    fun restoreSnapshot(context: Context, containerId: Int, prefixDir: File, snapshotFile: File): Boolean =
        restoreSnapshotWithFilesDir(context.filesDir, containerId, prefixDir, snapshotFile)

    fun restoreSnapshotWithFilesDir(
        filesDir: File,
        containerId: Int,
        prefixDir: File,
        snapshotFile: File
    ): Boolean = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        if (!snapshotFile.isFile) return@withSyncPrefixLock false
        runCatching {
            if (prefixDir.exists()) {
                WineContainerConfigStore.deleteDirectorySymlinkSafe(prefixDir)
            }
            prefixDir.mkdirs()
            val canonicalPrefix = prefixDir.canonicalPath

            FileInputStream(snapshotFile).use { fis ->
                GZIPInputStream(fis).use { gzis ->
                    ZipInputStream(gzis).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val normalizedName = entry.name.replace('\\', '/').trimStart('/')
                            val hasTraversal = normalizedName.isBlank() ||
                                normalizedName.split('/').any { it == ".." } ||
                                normalizedName.contains(':')
                            if (!hasTraversal) {
                                val newFile = File(prefixDir, normalizedName)
                                val newCanonical = newFile.canonicalPath
                                if (newCanonical == canonicalPrefix || newCanonical.startsWith(canonicalPrefix + File.separator)) {
                                    if (entry.isDirectory) {
                                        newFile.mkdirs()
                                    } else {
                                        newFile.parentFile?.mkdirs()
                                        ContainerLockManager.unlinkBeforeWrite(newFile)
                                        FileOutputStream(newFile).use { fos -> zis.copyTo(fos) }
                                    }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
            }

            WineContainerConfigStore.ensureWineDosDevices(
                filesDir = filesDir,
                prefixDir = prefixDir
            )
            true
        }.getOrDefault(false)
    }

    /**
     * Symlink-safe deep clone of an existing Wine container prefix (files, registry hives,
     * `drive_c`, pinned shortcuts, and per-app profile overrides) into a fresh target container.
     * Never follows symlinks (`dosdevices/z:` -> `/` is skipped and recreated freshly).
     */
    fun clonePrefixDirectory(
        filesDir: File,
        sourceContainerId: Int,
        sourcePrefixDir: File,
        targetContainerId: Int,
        targetPrefixDir: File
    ): Boolean = ContainerLockManager.withSyncPrefixLock(targetPrefixDir) {
        runCatching {
            if (targetPrefixDir.exists()) {
                WineContainerConfigStore.deleteDirectorySymlinkSafe(targetPrefixDir)
            }
            targetPrefixDir.mkdirs()

            if (sourcePrefixDir.isDirectory) {
                val srcRoot = sourcePrefixDir.toPath().toAbsolutePath().normalize()
                val dstRoot = targetPrefixDir.toPath().toAbsolutePath().normalize()
                Files.walkFileTree(srcRoot, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (dir == srcRoot) return FileVisitResult.CONTINUE
                        val name = dir.fileName?.toString().orEmpty()
                        if (attrs.isSymbolicLink || name == "dosdevices" || name == "prefix_snapshots") {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        val rel = srcRoot.relativize(dir)
                        Files.createDirectories(dstRoot.resolve(rel))
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (attrs.isSymbolicLink) return FileVisitResult.CONTINUE
                        val name = file.fileName?.toString().orEmpty()
                        if (name.endsWith(".lock", ignoreCase = true)) return FileVisitResult.CONTINUE
                        val rel = srcRoot.relativize(file)
                        val dest = dstRoot.resolve(rel)
                        dest.parent?.let { Files.createDirectories(it) }
                        Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING)
                        return FileVisitResult.CONTINUE
                    }
                })
            }

            // Clone pinned shortcuts and per-app overrides alongside the prefix
            val srcPins = WineShortcutStore.loadPinnedShortcuts(filesDir, sourceContainerId)
            if (srcPins.isNotEmpty()) {
                WineShortcutStore.savePinnedShortcuts(filesDir, targetContainerId, srcPins)
            }
            val srcProfiles = WineAppProfileStore.loadProfiles(filesDir, sourceContainerId)
            if (srcProfiles.isNotEmpty()) {
                WineAppProfileStore.saveProfiles(filesDir, targetContainerId, srcProfiles)
            }

            // Re-create clean lowercase dosdevices symlinks for the cloned container
            WineContainerConfigStore.ensureWineDosDevices(
                filesDir = filesDir,
                prefixDir = targetPrefixDir
            )
            true
        }.getOrDefault(false)
    }

    fun exportSnapshotToStream(snapshotFile: File, output: OutputStream): Boolean {
        if (!snapshotFile.isFile) return false
        return runCatching {
            FileInputStream(snapshotFile).use { fis -> fis.copyTo(output) }
            true
        }.getOrDefault(false)
    }

    fun importSnapshotFromStream(filesDir: File, containerId: Int, input: InputStream): File? {
        val dir = snapshotDir(filesDir, containerId)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "${containerId}_imported_${timestamp}.tar.gz")
        return runCatching {
            FileOutputStream(outFile).use { fos -> input.copyTo(fos) }
            if (outFile.exists() && outFile.length() > 0L) outFile else null
        }.getOrNull()
    }

    fun calculatePrefixDiskUsageBytes(prefixDir: File): Long {
        if (!prefixDir.isDirectory) return 0L
        var total = 0L
        runCatching {
            val root = prefixDir.toPath().toAbsolutePath().normalize()
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val name = dir.fileName?.toString().orEmpty()
                    if (dir != root && (attrs.isSymbolicLink || name == "dosdevices" || name == "prefix_snapshots")) {
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!attrs.isSymbolicLink && attrs.isRegularFile) {
                        total += attrs.size()
                    }
                    return FileVisitResult.CONTINUE
                }
            })
        }
        return total
    }

    fun deleteSnapshot(snapshotFile: File): Boolean {
        return runCatching { snapshotFile.delete() }.getOrDefault(false)
    }
}
