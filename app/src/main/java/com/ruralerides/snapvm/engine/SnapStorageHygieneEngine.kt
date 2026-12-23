package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import java.util.Locale

/**
 * Storage Hygiene & Zero-Copy External ISO Engine for SnapVM Studio.
 */
object SnapStorageHygieneEngine {

    enum class StorageCategory(val label: String) {
        LINUX_CONTAINERS("Linux Containers"),
        WINE_PREFIXES("Wine / Proton Prefixes"),
        QEMU_VM_BUNDLES("QEMU VM Bundles & Disks"),
        SHADER_AND_JIT_CACHES("Shader & JIT Caches"),
        DOWNLOADS_AND_TEMP("Downloads & Temp Files")
    }

    data class StorageCategorySlice(
        val category: StorageCategory,
        val bytes: Long,
        val fileCount: Int,
        val shareFraction: Float
    )

    data class VisualStorageMapReport(
        val totalBytes: Long,
        val slices: List<StorageCategorySlice>,
        val orphanedTempBytes: Long,
        val orphanedTempCount: Int,
        val compactableQcow2Files: List<File>
    ) {
        fun sliceFor(category: StorageCategory): StorageCategorySlice {
            return slices.firstOrNull { it.category == category }
                ?: StorageCategorySlice(category, 0L, 0, 0f)
        }
    }

    data class Qcow2CompactPlan(
        val sourceDisk: File,
        val stagedCompactFile: File,
        val backupFile: File,
        val convertCommand: List<String>,
        val verifyCommand: List<String>,
        val sourceBytes: Long
    )

    data class OrphanSweepResult(
        val deletedFiles: Int,
        val reclaimedBytes: Long,
        val skippedActiveFiles: Int
    )

    class DirectSafFdHandle(
        val uri: Uri,
        private val pfd: ParcelFileDescriptor
    ) : Closeable {
        val fdNumber: Int get() = pfd.fd
        val procFdPath: String get() = "/proc/self/fd/${pfd.fd}"
        val statSizeBytes: Long get() = pfd.statSize

        override fun close() {
            runCatching { pfd.close() }
        }
    }

    private val ORPHAN_TEMP_SUFFIXES = listOf(
        ".part",
        ".download.tmp",
        ".extract.tmp",
        ".compact.tmp",
        ".compact.bak",
        ".snap.tmp"
    )

    fun scanVisualStorageMap(
        filesDir: File,
        cacheDir: File
    ): VisualStorageMapReport {
        val bytesByCat = mutableMapOf<StorageCategory, Long>()
        val countByCat = mutableMapOf<StorageCategory, Int>()
        StorageCategory.entries.forEach {
            bytesByCat[it] = 0L
            countByCat[it] = 0
        }

        val compactableQcow2 = mutableListOf<File>()
        var orphanBytes = 0L
        var orphanCount = 0

        fun addFile(cat: StorageCategory, file: File) {
            val len = file.length().coerceAtLeast(0L)
            bytesByCat[cat] = (bytesByCat[cat] ?: 0L) + len
            countByCat[cat] = (countByCat[cat] ?: 0) + 1
            if (isOrphanTempFileName(file.name)) {
                orphanBytes += len
                orphanCount++
            }
            if (file.name.endsWith(".qcow2", ignoreCase = true) && !file.name.contains(".compact.", ignoreCase = true)) {
                compactableQcow2 += file
            }
        }

        if (filesDir.isDirectory) {
            filesDir.listFiles().orEmpty().forEach { entry ->
                val bucket = classifyFilesDirEntry(entry.name)
                walkRegularFiles(entry) { file ->
                    val effectiveBucket = if (isOrphanTempFileName(file.name)) {
                        StorageCategory.DOWNLOADS_AND_TEMP
                    } else {
                        bucket
                    }
                    addFile(effectiveBucket, file)
                }
            }
        }

        if (cacheDir.isDirectory) {
            cacheDir.listFiles().orEmpty().forEach { entry ->
                val bucket = classifyCacheDirEntry(entry.name)
                walkRegularFiles(entry) { file ->
                    val effectiveBucket = if (isOrphanTempFileName(file.name)) {
                        StorageCategory.DOWNLOADS_AND_TEMP
                    } else {
                        bucket
                    }
                    addFile(effectiveBucket, file)
                }
            }
        }

        val total = bytesByCat.values.sum()
        val slices = StorageCategory.entries.map { cat ->
            val b = bytesByCat[cat] ?: 0L
            val fraction = if (total > 0L) (b.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
            StorageCategorySlice(
                category = cat,
                bytes = b,
                fileCount = countByCat[cat] ?: 0,
                shareFraction = fraction
            )
        }

        return VisualStorageMapReport(
            totalBytes = total,
            slices = slices,
            orphanedTempBytes = orphanBytes,
            orphanedTempCount = orphanCount,
            compactableQcow2Files = compactableQcow2.sortedByDescending { it.length() }
        )
    }

    fun buildQcow2CompactPlan(
        diskFile: File,
        qemuImgBinaryPath: String = "libqemu-img.so"
    ): Qcow2CompactPlan {
        require(diskFile.name.endsWith(".qcow2", ignoreCase = true)) {
            "Only .qcow2 images can be compacted (got ${diskFile.name})."
        }
        val parent = diskFile.parentFile ?: File(".")
        val staged = File(parent, "${diskFile.name}.compact.tmp")
        val backup = File(parent, "${diskFile.name}.compact.bak")
        return Qcow2CompactPlan(
            sourceDisk = diskFile,
            stagedCompactFile = staged,
            backupFile = backup,
            convertCommand = listOf(
                qemuImgBinaryPath,
                "convert",
                "-p",
                "-O",
                "qcow2",
                diskFile.absolutePath,
                staged.absolutePath
            ),
            verifyCommand = listOf(
                qemuImgBinaryPath,
                "check",
                staged.absolutePath
            ),
            sourceBytes = if (diskFile.isFile) diskFile.length() else 0L
        )
    }

    fun compactStoppedVmQcow2(
        context: Context,
        diskPath: String,
        isVmRunning: Boolean,
        onProgress: ((Int, String) -> Unit)? = null
    ): Pair<Boolean, String> {
        if (isVmRunning) {
            return false to "Stop the VM before compacting its QCOW2 disk image."
        }
        val diskCreator = QemuDiskCreator(context, DiskImageParser(context))
        return diskCreator.compactQcow2Disk(
            diskPath = diskPath,
            onProgress = onProgress
        )
    }

    fun sweepOrphanedTempAndPartFiles(
        filesDir: File,
        cacheDir: File,
        includeShaderCaches: Boolean = false,
        minAgeMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): OrphanSweepResult {
        var deleted = 0
        var reclaimed = 0L
        var skipped = 0

        fun maybeDelete(file: File) {
            if (!file.isFile) return
            val ageMs = (nowMs - file.lastModified()).coerceAtLeast(0L)
            if (minAgeMs > 0L && ageMs < minAgeMs) {
                skipped++
                return
            }
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                deleted++
                reclaimed += size
            }
        }

        listOf(filesDir, cacheDir).forEach { root ->
            walkRegularFiles(root) { file ->
                if (isOrphanTempFileName(file.name)) {
                    maybeDelete(file)
                }
            }
        }

        if (includeShaderCaches && cacheDir.isDirectory) {
            cacheDir.listFiles().orEmpty()
                .filter { classifyCacheDirEntry(it.name) == StorageCategory.SHADER_AND_JIT_CACHES }
                .forEach { dir ->
                    walkRegularFiles(dir) { file -> maybeDelete(file) }
                }
        }

        return OrphanSweepResult(
            deletedFiles = deleted,
            reclaimedBytes = reclaimed,
            skippedActiveFiles = skipped
        )
    }

    fun openDirectSafIsoFd(context: Context, safUri: Uri): DirectSafFdHandle? {
        val pfd = runCatching {
            context.contentResolver.openFileDescriptor(safUri, "r")
        }.getOrNull() ?: return null
        return DirectSafFdHandle(safUri, pfd)
    }

    fun buildQemuDirectFdCdromDriveArg(procFdPath: String): String {
        require(procFdPath.startsWith("/proc/self/fd/")) {
            "Expected /proc/self/fd/<fd> path for zero-copy SAF ISO streaming."
        }
        return "file=$procFdPath,media=cdrom,readonly=on,if=ide"
    }

    fun isOrphanTempFileName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return ORPHAN_TEMP_SUFFIXES.any { lower.endsWith(it) }
    }

    fun formatBytesHuman(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    private fun classifyFilesDirEntry(name: String): StorageCategory {
        val lower = name.lowercase(Locale.US)
        return when {
            lower.contains("linux") || lower.contains("proot") || lower.contains("distro") ||
                lower.contains("rootfs_debian") || lower.contains("snapos") || lower.contains("alpine") ||
                lower.contains("ubuntu") || lower.contains("arch") -> StorageCategory.LINUX_CONTAINERS

            lower.contains("wine") || lower.contains("proton") || lower.contains("prefix") ||
                lower.contains("fex") || lower.contains("box64") || lower.contains("bionic") ||
                lower.contains("dxvk") || lower.contains("vkd3d") -> StorageCategory.WINE_PREFIXES

            lower.contains("vm") || lower.contains("qemu") || lower.contains("disk") ||
                lower.contains("iso") || lower.contains("qcow") || lower.contains("firmware") ||
                lower.contains("bios") || lower.contains("efi") -> StorageCategory.QEMU_VM_BUNDLES

            lower.contains("shader") || lower.contains("mesa") || lower.contains("cache") ||
                lower.contains("jit") -> StorageCategory.SHADER_AND_JIT_CACHES

            else -> StorageCategory.DOWNLOADS_AND_TEMP
        }
    }

    private fun classifyCacheDirEntry(name: String): StorageCategory {
        val lower = name.lowercase(Locale.US)
        return when {
            lower.contains("shader") || lower.contains("mesa") || lower.contains("dxvk") ||
                lower.contains("vkd3d") || lower.contains("vulkan") || lower.contains("jit") ||
                lower.contains("box64") || lower.contains("fex") || lower.contains("pipeline") ->
                StorageCategory.SHADER_AND_JIT_CACHES
            else -> StorageCategory.DOWNLOADS_AND_TEMP
        }
    }

    private fun walkRegularFiles(root: File, onFile: (File) -> Unit) {
        if (!root.exists()) return
        if (root.isFile) {
            onFile(root)
            return
        }
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                val isSymlink = runCatching {
                    child.canonicalPath != child.absolutePath &&
                        child.parentFile?.canonicalFile?.let { File(it, child.name).path != child.canonicalPath } == true
                }.getOrDefault(false)
                if (isSymlink) continue
                if (child.isDirectory) {
                    stack.addLast(child)
                } else if (child.isFile) {
                    onFile(child)
                }
            }
        }
    }
}
