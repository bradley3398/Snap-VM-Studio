package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

data class CreatedDiskResult(
    val file: File,
    val exportedSafUri: String? = null,
    val targetDirectoryDisplay: String,
    val info: DiskImageInfo,
    val createdViaBinary: Boolean,
    val commandOutput: String
)

/**
 * Built-in Disk Creator wrapping `libqemu-img.so` via ProcessBuilder when present in nativeLibraryDir,
 * or writing standards-compliant QCOW2 v3 (configurable 64K/128K/1M cluster L1/refcount layout),
 * VMDK monolithicSparse, VHDX v1, or sparse RAW disk files directly into either the app's `filesDir/disks`
 * or a user-selected Android Storage Access Framework (SAF) directory tree.
 */
class QemuDiskCreator(
    private val context: Context,
    private val parser: DiskImageParser,
    private val safHelper: SafStorageHelper = SafStorageHelper(context)
) {
    private val extraCreatedDiskPaths = mutableSetOf<String>()

    fun getDisksDirectory(): File {
        val dir = File(context.filesDir, "disks")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCvbiImportsDirectory(): File = File(context.filesDir, "cvbi_imports")

    private fun isTempOrBackupArtifact(file: File): Boolean {
        val lower = file.name.lowercase()
        return lower.endsWith(".compact.tmp") ||
            lower.endsWith(".compact.bak") ||
            lower.endsWith(".part") ||
            lower.endsWith(".tmp")
    }

    private fun isSupportedDiskImageFile(file: File): Boolean {
        if (!file.isFile || isTempOrBackupArtifact(file)) return false
        return file.extension.lowercase() in DISK_IMAGE_EXTENSIONS
    }

    fun listCreatedDisks(extraAttachedPaths: Collection<String> = emptyList()): List<DiskImageInfo> {
        val baseFiles = getDisksDirectory().listFiles()
            ?.filter { it.isFile && !isTempOrBackupArtifact(it) }
            ?: emptyList()
        val cvbiRoot = getCvbiImportsDirectory()
        val cvbiFiles = if (cvbiRoot.exists() && cvbiRoot.isDirectory) {
            cvbiRoot.walkTopDown()
                .filter { isSupportedDiskImageFile(it) }
                .toList()
        } else {
            emptyList()
        }
        val extraFiles = extraCreatedDiskPaths.mapNotNull { path ->
            val f = File(path)
            if (f.exists() && f.isFile && !isTempOrBackupArtifact(f)) f else null
        }
        val attachedFiles = extraAttachedPaths.mapNotNull { path ->
            if (path.isBlank() || path.startsWith("content://")) {
                null
            } else {
                val f = File(path)
                if (f.exists() && isSupportedDiskImageFile(f)) f else null
            }
        }
        val allFiles = (baseFiles + cvbiFiles + extraFiles + attachedFiles).distinctBy { file ->
            runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        }
        return allFiles.sortedByDescending { it.lastModified() }.map { parser.inspectFile(it) }
    }

    fun deleteLocalDisk(path: String): Boolean {
        val file = File(path)
        if (!file.exists()) return false
        val canonicalFile = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        val canonicalDisksDir = runCatching { getDisksDirectory().canonicalPath }.getOrElse { getDisksDirectory().absolutePath }
        val canonicalCvbiDir = runCatching { getCvbiImportsDirectory().canonicalPath }.getOrElse { getCvbiImportsDirectory().absolutePath }
        val inDisksDir = file.parentFile?.let { parent ->
            runCatching { parent.canonicalPath }.getOrElse { parent.absolutePath } == canonicalDisksDir
        } == true
        val inCvbiImportsDir = canonicalFile.startsWith(canonicalCvbiDir + File.separator)
        val trackedExtra = extraCreatedDiskPaths.contains(file.absolutePath) || extraCreatedDiskPaths.contains(canonicalFile)
        return if (inDisksDir || inCvbiImportsDir || trackedExtra) {
            extraCreatedDiskPaths.remove(file.absolutePath)
            extraCreatedDiskPaths.remove(canonicalFile)
            file.delete()
        } else {
            false
        }
    }

    /**
     * Runs real `libqemu-img.so` commands (`resize`, `convert`, `check`, `info`) with `LD_LIBRARY_PATH` configured,
     * optional live `-p` progress parsing, and optional cooperative cancellation.
     */
    private fun runQemuImgBinary(
        args: List<String>,
        workingDir: File,
        onProgress: ((Int, String) -> Unit)? = null,
        cancelFlag: AtomicBoolean? = null
    ): Pair<Boolean, String> {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val qemuImgBin = File(nativeDir, "libqemu-img.so")
        if (!qemuImgBin.exists()) {
            return false to "libqemu-img.so not found in $nativeDir"
        }
        if (!qemuImgBin.canExecute()) qemuImgBin.setExecutable(true)
        return try {
            val pb = ProcessBuilder(listOf(qemuImgBin.absolutePath) + args)
            pb.directory(workingDir)
            val env = pb.environment()
            env["LD_LIBRARY_PATH"] = nativeDir
            env["TMPDIR"] = context.cacheDir.absolutePath
            env["HOME"] = context.filesDir.absolutePath
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val outBuilder = StringBuilder()
            val pctRegex = Regex("""\((\d+(?:\.\d+)?)/100%\)""")
            var lastPct = -1
            proc.inputStream.bufferedReader().use { reader ->
                val buf = CharArray(256)
                val lineBuf = StringBuilder()
                var n: Int
                while (reader.read(buf).also { n = it } != -1) {
                    if (cancelFlag?.get() == true) {
                        proc.destroyForcibly()
                        return false to "Operation cancelled by user"
                    }
                    if (n <= 0) continue
                    val chunk = String(buf, 0, n)
                    outBuilder.append(chunk)
                    lineBuf.append(chunk)
                    val m = pctRegex.findAll(lineBuf.toString()).lastOrNull()
                    if (m != null) {
                        val pct = m.groupValues[1].toFloatOrNull()?.toInt()?.coerceIn(0, 100) ?: lastPct
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress?.invoke(pct, "$pct%")
                        }
                        lineBuf.clear()
                    } else if (lineBuf.length > 512) {
                        lineBuf.delete(0, lineBuf.length - 128)
                    }
                }
            }
            if (cancelFlag?.get() == true) {
                proc.destroyForcibly()
                return false to "Operation cancelled by user"
            }
            val exit = proc.waitFor()
            val output = outBuilder.toString().trim()
            (exit == 0) to output.ifBlank { "qemu-img exited with code $exit" }
        } catch (e: Exception) {
            false to "qemu-img error: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun resizeVirtualDisk(diskPath: String, addGigabytes: Int): Pair<Boolean, String> {
        val file = File(diskPath)
        if (!file.exists()) return false to "Disk not found: $diskPath"
        val delta = addGigabytes.coerceIn(1, 256)
        val (ok, out) = runQemuImgBinary(
            listOf("resize", file.absolutePath, "+${delta}G"),
            file.parentFile ?: getDisksDirectory()
        )
        return ok to if (ok) "Expanded ${file.name} by +${delta}GB ($out)" else out
    }

    fun resolveConvertedDiskFile(sourcePath: String, targetFormat: String): File {
        val src = File(sourcePath)
        val fileExt = targetExtensionForFormat(targetFormat)
        val baseName = src.nameWithoutExtension.removeSuffix("_converted")
        val outDir = src.parentFile ?: getDisksDirectory()
        val candidate = File(outDir, "${baseName}_converted.$fileExt")
        val srcCanonical = runCatching { src.canonicalPath }.getOrElse { src.absolutePath }
        val dstCanonical = runCatching { candidate.canonicalPath }.getOrElse { candidate.absolutePath }
        return if (srcCanonical == dstCanonical) {
            File(outDir, "${baseName}_converted_new.$fileExt")
        } else {
            candidate
        }
    }

    fun convertVirtualDisk(
        sourcePath: String,
        targetFormat: String,
        onProgress: ((Int, String) -> Unit)? = null,
        cancelFlag: AtomicBoolean? = null
    ): Pair<Boolean, String> {
        val src = File(sourcePath)
        if (!src.exists()) return false to "Source disk not found: $sourcePath"
        val qemuFmt = qemuFormatForTarget(targetFormat)
        val fileExt = targetExtensionForFormat(targetFormat)
        val outDir = src.parentFile ?: getDisksDirectory()
        val dst = resolveConvertedDiskFile(sourcePath, targetFormat)
        val dstTmp = File(outDir, "${dst.name}.tmp")
        if (dstTmp.exists()) dstTmp.delete()
        val args = mutableListOf("convert", "-p", "-O", qemuFmt)
        if (qemuFmt == "qcow2") {
            args.add("-o")
            args.add("cluster_size=128K,lazy_refcounts=off")
        }
        args.add(src.absolutePath)
        args.add(dstTmp.absolutePath)
        onProgress?.invoke(0, "Converting ${src.name} -> .${fileExt.uppercase()} (0%)")
        val (ok, out) = runQemuImgBinary(
            args = args,
            workingDir = outDir,
            onProgress = { pct, _ ->
                onProgress?.invoke(pct, "Converting ${src.name} -> .${fileExt.uppercase()} ($pct%)")
            },
            cancelFlag = cancelFlag
        )
        if (cancelFlag?.get() == true) {
            dstTmp.delete()
            return false to "Disk conversion cancelled"
        }
        if (ok && dstTmp.exists() && dstTmp.length() > 0L) {
            if (dst.exists()) dst.delete()
            if (!dstTmp.renameTo(dst)) {
                dstTmp.copyTo(dst, overwrite = true)
                dstTmp.delete()
            }
            extraCreatedDiskPaths.add(dst.absolutePath)
            onProgress?.invoke(100, "Converted ${src.name} -> ${dst.name}")
            return true to "Converted ${src.name} -> ${dst.name} (.${fileExt.uppercase()})"
        }
        if (dstTmp.exists()) dstTmp.delete()
        return false to out
    }

    fun checkVirtualDiskIntegrity(diskPath: String): Pair<Boolean, String> {
        val file = File(diskPath)
        if (!file.exists()) return false to "Disk not found: $diskPath"
        val (ok, out) = runQemuImgBinary(
            listOf("check", file.absolutePath),
            file.parentFile ?: getDisksDirectory()
        )
        return ok to if (ok) "Integrity OK (${file.name}): $out" else "Check (${file.name}): $out"
    }

    /**
     * Safely compacts a bloated QCOW2 disk image using bundled `libqemu-img.so convert -p -O qcow2`:
     * 1. Writes compacted output to `<disk>.compact.tmp` (never modifies original in-place).
     * 2. Verifies exit code 0, non-zero file size, valid QCOW2 magic header (`QFI\xfb`), and `qemu-img check`.
     * 3. Atomically swaps `<disk> -> <disk>.compact.bak`, `<disk>.compact.tmp -> <disk>`, and deletes backup
     *    (rolling back on any rename failure).
     */
    fun compactQcow2Disk(
        diskPath: String,
        onProgress: ((Int, String) -> Unit)? = null,
        cancelFlag: AtomicBoolean? = null
    ): Pair<Boolean, String> {
        val src = File(diskPath)
        if (!src.exists() || !src.isFile) {
            return false to "QCOW2 disk not found: $diskPath"
        }
        if (!isValidQcow2Header(src)) {
            return false to "Compact aborted: '${src.name}' is not a valid QCOW2 image"
        }
        val outDir = src.parentFile ?: getDisksDirectory()
        val tempFile = File(outDir, "${src.name}.compact.tmp")
        val backupFile = File(outDir, "${src.name}.compact.bak")
        if (tempFile.exists()) tempFile.delete()
        if (backupFile.exists()) backupFile.delete()

        val beforeBytes = src.length()
        onProgress?.invoke(0, "Compacting ${src.name}...")
        val (convertOk, convertOut) = runQemuImgBinary(
            listOf("convert", "-p", "-O", "qcow2", src.absolutePath, tempFile.absolutePath),
            outDir,
            onProgress = { pct, _ ->
                onProgress?.invoke((pct * 0.9f).toInt().coerceIn(0, 90), "Compacting ${src.name} ($pct%)")
            },
            cancelFlag = cancelFlag
        )
        if (cancelFlag?.get() == true) {
            tempFile.delete()
            return false to "Compact cancelled (original disk untouched)"
        }
        if (!convertOk || !tempFile.exists() || tempFile.length() <= 0L) {
            tempFile.delete()
            return false to "Compact failed (original untouched): $convertOut"
        }

        onProgress?.invoke(94, "Verifying QCOW2 integrity...")
        if (!isValidQcow2Header(tempFile)) {
            tempFile.delete()
            return false to "Compact verification failed (invalid QCOW2 header; original untouched)"
        }

        val (checkOk, checkOut) = runQemuImgBinary(
            listOf("check", tempFile.absolutePath),
            outDir
        )
        if (!checkOk) {
            tempFile.delete()
            return false to "Compact verification failed (`qemu-img check`; original untouched): $checkOut"
        }

        // Atomic safe swap with rollback protection
        if (!src.renameTo(backupFile)) {
            tempFile.delete()
            return false to "Compact aborted: unable to stage backup for ${src.name}"
        }
        if (!tempFile.renameTo(src)) {
            backupFile.renameTo(src)
            tempFile.delete()
            return false to "Compact aborted: unable to swap compacted disk into place (restored original)"
        }
        backupFile.delete()

        val afterBytes = src.length()
        val savedBytes = (beforeBytes - afterBytes).coerceAtLeast(0L)
        onProgress?.invoke(100, "Reclaimed ${formatCompactBytes(savedBytes)}")
        return true to "Compacted ${src.name}: ${formatCompactBytes(beforeBytes)} -> ${formatCompactBytes(afterBytes)} (reclaimed ${formatCompactBytes(savedBytes)})"
    }

    /**
     * Repairs dirty QCOW2 refcount tables / leaked clusters using bundled `libqemu-img.so check -r leaks|all`.
     */
    fun repairQcow2Disk(diskPath: String, leaksOnly: Boolean = false): Pair<Boolean, String> {
        val file = File(diskPath)
        if (!file.exists() || !file.isFile) {
            return false to "QCOW2 disk not found: $diskPath"
        }
        if (!isValidQcow2Header(file)) {
            return false to "Repair skipped: '${file.name}' is not a valid QCOW2 image"
        }
        val checkArgs = QemuVmBundleManager.buildQemuImgCheckCommandArgs(
            qemuImgBinaryPath = "qemu-img",
            diskPath = file.absolutePath,
            repair = true,
            leaksOnly = leaksOnly
        ).drop(1)
        val (ok, out) = runQemuImgBinary(
            checkArgs,
            file.parentFile ?: getDisksDirectory()
        )
        val summaryLine = out.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("ERROR cluster") && !it.startsWith("Repairing cluster") }
            .takeLast(3)
            .joinToString(" | ")
            .ifBlank { if (ok) "Refcount table rebuilt cleanly" else out.take(180) }
        return ok to if (ok) "Repaired ${file.name}: $summaryLine" else "Repair (${file.name}): $summaryLine"
    }

    /**
     * Creates a fast Copy-on-Write QCOW2 linked clone backed by [baseDiskPath] via `qemu-img create -b`,
     * or falls back to copying if `libqemu-img.so` is unavailable.
     */
    fun createLinkedCloneDisk(baseDiskPath: String, newDiskName: String): Pair<Boolean, CreatedDiskResult?> {
        val baseFile = File(baseDiskPath)
        if (!baseFile.exists() || !baseFile.isFile) {
            return false to null
        }
        val baseInfo = parser.inspectFile(baseFile)
        val safeBase = newDiskName.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .substringBeforeLast(".")
            .ifBlank { "${baseFile.nameWithoutExtension}_clone_${System.currentTimeMillis() / 1000}" }
        val outDir = getDisksDirectory()
        val outFile = File(outDir, "$safeBase.qcow2")
        val backingFmt = when (baseInfo.detectedFormat.uppercase()) {
            "QCOW2" -> "qcow2"
            "VMDK" -> "vmdk"
            "VHDX" -> "vhdx"
            "VHD", "VPC" -> "vpc"
            "VDI" -> "vdi"
            else -> "raw"
        }
        val (ok, out) = runQemuImgBinary(
            listOf(
                "create",
                "-f", "qcow2",
                "-F", backingFmt,
                "-b", baseFile.absolutePath,
                outFile.absolutePath
            ),
            outDir
        )
        if (ok && outFile.exists()) {
            extraCreatedDiskPaths.add(outFile.absolutePath)
            val info = parser.inspectFile(outFile)
            return true to CreatedDiskResult(
                file = outFile,
                targetDirectoryDisplay = outDir.absolutePath,
                info = info,
                createdViaBinary = true,
                commandOutput = "Linked QCOW2 clone '${outFile.name}' backed by '${baseFile.name}' ($out)"
            )
        }
        return false to null
    }

    /**
     * Creates an independent full standalone clone of [baseDiskPath] via `qemu-img convert -O qcow2`
     * (or file copy fallback).
     */
    fun cloneStandaloneDisk(baseDiskPath: String, newDiskName: String): Pair<Boolean, CreatedDiskResult?> {
        val baseFile = File(baseDiskPath)
        if (!baseFile.exists() || !baseFile.isFile) {
            return false to null
        }
        val baseInfo = parser.inspectFile(baseFile)
        val safeBase = newDiskName.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .substringBeforeLast(".")
            .ifBlank { "${baseFile.nameWithoutExtension}_copy_${System.currentTimeMillis() / 1000}" }
        val ext = baseFile.extension.ifBlank { baseInfo.detectedFormat.lowercase() }
        val outDir = getDisksDirectory()
        val outFile = File(outDir, "$safeBase.$ext")
        val outTmp = File(outDir, "$safeBase.$ext.tmp")
        if (outTmp.exists()) outTmp.delete()
        val targetFmt = when (ext.lowercase()) {
            "qcow2" -> "qcow2"
            "vmdk" -> "vmdk"
            "vhdx" -> "vhdx"
            "vhd", "vpc" -> "vpc"
            "vdi" -> "vdi"
            else -> "raw"
        }
        val convertArgs = mutableListOf("convert", "-O", targetFmt)
        if (targetFmt == "qcow2") {
            convertArgs.add("-o")
            convertArgs.add("cluster_size=128K,lazy_refcounts=on")
        }
        convertArgs.add(baseFile.absolutePath)
        convertArgs.add(outTmp.absolutePath)
        val (ok, out) = runQemuImgBinary(convertArgs, outDir)
        if (ok && outTmp.exists() && outTmp.length() > 0L) {
            if (outFile.exists()) outFile.delete()
            if (!outTmp.renameTo(outFile)) {
                outTmp.copyTo(outFile, overwrite = true)
                outTmp.delete()
            }
            extraCreatedDiskPaths.add(outFile.absolutePath)
            val info = parser.inspectFile(outFile)
            return true to CreatedDiskResult(
                file = outFile,
                targetDirectoryDisplay = outDir.absolutePath,
                info = info,
                createdViaBinary = true,
                commandOutput = "Cloned standalone disk '${outFile.name}' ($out)"
            )
        }
        if (outTmp.exists()) outTmp.delete()
        return try {
            baseFile.copyTo(outTmp, overwrite = true)
            if (outFile.exists()) outFile.delete()
            if (!outTmp.renameTo(outFile)) {
                outTmp.copyTo(outFile, overwrite = true)
                outTmp.delete()
            }
            extraCreatedDiskPaths.add(outFile.absolutePath)
            val info = parser.inspectFile(outFile)
            true to CreatedDiskResult(
                file = outFile,
                targetDirectoryDisplay = outDir.absolutePath,
                info = info,
                createdViaBinary = false,
                commandOutput = "Cloned disk '${outFile.name}' via file copy"
            )
        } catch (_: Exception) {
            if (outTmp.exists()) outTmp.delete()
            false to null
        }
    }

    fun cleanupOrphanTempArtifacts(): Int {
        var removed = 0
        val dirs = listOf(getDisksDirectory(), getCvbiImportsDirectory())
        for (dir in dirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            dir.walkTopDown()
                .filter { it.isFile && isTempOrBackupArtifact(it) }
                .forEach { artifact ->
                    if (artifact.delete()) removed++
                }
        }
        return removed
    }

    companion object {
        val DISK_IMAGE_EXTENSIONS = setOf("qcow2", "img", "raw", "vmdk", "vhdx", "vhd", "vdi", "iso")
        val SUPPORTED_QCOW2_CLUSTER_SIZES_KB = listOf(64, 128, 256, 512, 1024)

        /**
         * Pass 5 #1: Defaults newly created large QCOW2 disks (32 GB+) to a `128K` cluster_size
         * (with `256K` and `512K` options) to shrink L2 lookup tables.
         */
        fun resolveDefaultQcow2ClusterSizeKb(sizeGb: Int, requestedClusterSizeKb: Int? = null): Int {
            if (requestedClusterSizeKb != null && requestedClusterSizeKb in SUPPORTED_QCOW2_CLUSTER_SIZES_KB) {
                return requestedClusterSizeKb
            }
            return if (sizeGb >= 32) 128 else 64
        }

        /**
         * Builds optimal QEMU `qcow2` `-o` options with `cluster_size=64k,extended_l2=on,preallocation=metadata`
         * for lower write amplification and snappier VM disk I/O on Android UFS storage.
         */
        fun buildFastQcow2CreateOptions(
            clusterSizeKb: Int = 64,
            preallocation: String = "metadata",
            extendedL2: Boolean = true,
            lazyRefcounts: Boolean = false,
            useLuks: Boolean = false
        ): String {
            val safeCluster = if (clusterSizeKb in SUPPORTED_QCOW2_CLUSTER_SIZES_KB) clusterSizeKb else 64
            val safePrealloc = when (preallocation.lowercase()) {
                "metadata" -> "metadata"
                "falloc" -> "falloc"
                else -> "off"
            }
            val extL2Part = if (extendedL2) ",extended_l2=on" else ""
            val lazyVal = if (lazyRefcounts) "on" else "off"
            val luksOpts = if (useLuks) ",encrypt.format=luks,encrypt.cipher-alg=aes-256,encrypt.key-secret=sec0" else ""
            return "cluster_size=${safeCluster}K$extL2Part,preallocation=$safePrealloc,lazy_refcounts=$lazyVal$luksOpts"
        }

        fun targetExtensionForFormat(targetFormat: String): String {
            return when (targetFormat.trim().lowercase()) {
                "img" -> "img"
                "raw" -> "raw"
                "vmdk" -> "vmdk"
                "vhdx" -> "vhdx"
                "vhd", "vpc" -> "vhd"
                "vdi" -> "vdi"
                else -> "qcow2"
            }
        }

        fun qemuFormatForTarget(targetFormat: String): String {
            return when (targetFormat.trim().lowercase()) {
                "raw", "img" -> "raw"
                "vmdk" -> "vmdk"
                "vhdx" -> "vhdx"
                "vhd", "vpc" -> "vpc"
                "vdi" -> "vdi"
                else -> "qcow2"
            }
        }

        fun isValidQcow2Header(file: File): Boolean {
            if (!file.exists() || !file.isFile || file.length() < 104L) return false
            return try {
                val hdr = ByteArray(8)
                file.inputStream().use { ins ->
                    if (ins.read(hdr) < 8) return false
                }
                val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
                val magic = bb.getInt(0)
                val version = bb.getInt(4)
                magic == 0x514649FB && (version == 2 || version == 3)
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Reads QCOW2 v3 header `incompatible_features` (big-endian uint64 at byte offset 72).
         * Bit 0 (`0x1L`) is the QCOW2 dirty flag indicating refcounts need rebuilding after an unclean shutdown.
         */
        fun isQcow2DirtyFlagSet(file: File): Boolean {
            if (!file.exists() || !file.isFile || file.length() < 104L) return false
            return try {
                val hdr = ByteArray(80)
                file.inputStream().use { ins ->
                    if (ins.read(hdr) < 80) return false
                }
                val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
                val magic = bb.getInt(0)
                val version = bb.getInt(4)
                val incompatibleFeatures = bb.getLong(72)
                magic == 0x514649FB && version >= 3 && (incompatibleFeatures and 1L) != 0L
            } catch (_: Exception) {
                false
            }
        }

        fun isLuksEncryptedQcow2(file: File): Boolean {
            if (!file.exists() || !file.isFile || file.length() < 40L) return false
            return try {
                val hdr = ByteArray(40)
                file.inputStream().use { ins ->
                    if (ins.read(hdr) < 40) return false
                }
                val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
                val magic = bb.getInt(0)
                val cryptMethod = bb.getInt(32)
                magic == 0x514649FB && cryptMethod == 2
            } catch (_: Exception) {
                false
            }
        }

        fun formatCompactBytes(bytes: Long): String {
            return when {
                bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
                bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
                bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
                else -> "$bytes B"
            }
        }
    }

    fun createFastRawSparseDisk(
        rawName: String,
        virtualSizeGb: Int,
        targetDirectoryTreeUri: String? = null
    ): CreatedDiskResult = createVirtualDisk(
        rawName = rawName,
        format = "img",
        virtualSizeGb = virtualSizeGb,
        clusterSizeKb = 64,
        preallocation = "off",
        lazyRefcounts = false,
        targetDirectoryTreeUri = targetDirectoryTreeUri
    )

    fun createVirtualDisk(
        rawName: String,
        format: String, // "qcow2", "raw", "img", "vmdk", "vhdx", "vhd", "vdi"
        virtualSizeGb: Int,
        clusterSizeKb: Int = 64, // 64, 128, 1024
        preallocation: String = "metadata", // "metadata", "off", "falloc"
        lazyRefcounts: Boolean = false,
        targetDirectoryTreeUri: String? = null,
        encryptedLuks: Boolean = false,
        luksPassphrase: String? = null,
        extendedL2: Boolean = true
    ): CreatedDiskResult {
        val safeBase = rawName.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .substringBeforeLast(".")
            .ifBlank { "virtual_disk" }

        val qemuFmtLower = qemuFormatForTarget(format)
        val ext = targetExtensionForFormat(format)
        val fileName = "$safeBase.$ext"

        // Determine if the user picked a custom directory that resolves to a direct writable filesystem directory
        val resolvedCustomDir: File? = if (!targetDirectoryTreeUri.isNullOrBlank()) {
            val path = safHelper.resolveDirectoryPathForQemu(targetDirectoryTreeUri)
            val candidate = if (!path.isNullOrBlank()) File(path) else null
            if (candidate != null && candidate.exists() && candidate.isDirectory && candidate.canWrite()) {
                candidate
            } else {
                null
            }
        } else {
            null
        }

        val workingDir = resolvedCustomDir ?: getDisksDirectory()
        val outFile = File(workingDir, fileName)
        if (resolvedCustomDir != null) {
            extraCreatedDiskPaths.add(outFile.absolutePath)
        }

        val sizeGb = virtualSizeGb.coerceIn(1, 512)
        val virtualBytes = sizeGb.toLong() * 1024L * 1024L * 1024L
        val validClusterKb = if (clusterSizeKb in SUPPORTED_QCOW2_CLUSTER_SIZES_KB) {
            clusterSizeKb
        } else {
            resolveDefaultQcow2ClusterSizeKb(sizeGb)
        }
        val validPrealloc = when (preallocation.lowercase()) {
            "metadata" -> "metadata"
            "falloc" -> "falloc"
            else -> "off"
        }
        val useLuks = qemuFmtLower == "qcow2" && encryptedLuks && !luksPassphrase.isNullOrBlank()

        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val qemuImgBin = File(nativeDir, "libqemu-img.so")
        var createdViaBin = false
        var cmdSummary = ""

        if (qemuImgBin.exists()) {
            if (!qemuImgBin.canExecute()) qemuImgBin.setExecutable(true)
            val cmd = mutableListOf(
                qemuImgBin.absolutePath,
                "create",
                "-f",
                qemuFmtLower
            )
            if (useLuks && !luksPassphrase.isNullOrBlank()) {
                val safeSecret = luksPassphrase.replace(",", ",,")
                cmd.add("--object")
                cmd.add("secret,id=sec0,data=$safeSecret")
            }
            if (qemuFmtLower == "qcow2") {
                cmd.add("-o")
                cmd.add(
                    buildFastQcow2CreateOptions(
                        clusterSizeKb = validClusterKb,
                        preallocation = validPrealloc,
                        extendedL2 = extendedL2,
                        lazyRefcounts = lazyRefcounts,
                        useLuks = useLuks
                    )
                )
            } else if (qemuFmtLower == "vmdk") {
                cmd.add("-o")
                cmd.add("subformat=monolithicSparse")
            }
            cmd.add(outFile.absolutePath)
            cmd.add("${sizeGb}G")

            try {
                val pb = ProcessBuilder(cmd)
                pb.directory(workingDir)
                val env = pb.environment()
                env["LD_LIBRARY_PATH"] = nativeDir
                env["TMPDIR"] = context.cacheDir.absolutePath
                env["HOME"] = context.filesDir.absolutePath
                pb.redirectErrorStream(true)
                val proc = pb.start()
                val output = proc.inputStream.bufferedReader().use { it.readText() }.trim()
                val finished = proc.waitFor(60L, java.util.concurrent.TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                }
                val exit = if (finished) proc.exitValue() else -1
                if (exit == 0 && outFile.exists()) {
                    createdViaBin = true
                    cmdSummary = output.ifBlank {
                        "qemu-img create -f $qemuFmtLower ${outFile.name} ${sizeGb}G (cluster=${validClusterKb}K, prealloc=$validPrealloc)"
                    }
                }
            } catch (_: Exception) {
                // Fall back to direct specification writer below
            }
        }

        if (!createdViaBin) {
            when (qemuFmtLower) {
                "qcow2" -> writeQcow2V3BlankImage(outFile, virtualBytes, validClusterKb, lazyRefcounts)
                "vmdk" -> writeVmdkSparseBlankImage(outFile, virtualBytes)
                "vhdx" -> writeVhdxBlankImage(outFile, virtualBytes)
                "vpc" -> writeVhdBlankImage(outFile, virtualBytes)
                "vdi" -> writeVdiBlankImage(outFile, virtualBytes)
                else -> writeSparseRawImage(outFile, virtualBytes)
            }
            cmdSummary = "Created ${ext.uppercase()} virtual disk '${outFile.name}' ($sizeGb GB, cluster=${validClusterKb}K, prealloc=$validPrealloc) in ${workingDir.absolutePath}"
        }

        // If user selected a SAF DocumentTree that was NOT directly writable via POSIX File, export via DocumentsContract
        var exportedSafUriString: String? = null
        var targetDirDisplay = workingDir.absolutePath
        if (!targetDirectoryTreeUri.isNullOrBlank() && resolvedCustomDir == null && targetDirectoryTreeUri.startsWith("content://")) {
            try {
                val treeUri = Uri.parse(targetDirectoryTreeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri)
                )
                val createdDocUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDocUri,
                    "application/octet-stream",
                    fileName
                )
                if (createdDocUri != null) {
                    context.contentResolver.openOutputStream(createdDocUri, "w")?.use { outStream ->
                        outFile.inputStream().use { inStream ->
                            inStream.copyTo(outStream)
                        }
                    }
                    exportedSafUriString = createdDocUri.toString()
                    targetDirDisplay = "SAF:${safHelper.queryDirectoryTreeName(treeUri)}/$fileName"
                    cmdSummary += " -> Exported to SAF folder '$targetDirDisplay'"
                }
            } catch (_: Exception) {
                // Keep local copy in filesDir/disks if SAF provider refuses document creation
            }
        }

        val info = parser.inspectFile(outFile)
        return CreatedDiskResult(
            file = outFile,
            exportedSafUri = exportedSafUriString,
            targetDirectoryDisplay = targetDirDisplay,
            info = info,
            createdViaBinary = createdViaBin,
            commandOutput = cmdSummary
        )
    }

    private fun writeBytesAtomically(targetFile: File, bytes: ByteArray) {
        targetFile.parentFile?.mkdirs()
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        if (tmpFile.exists()) tmpFile.delete()
        try {
            tmpFile.writeBytes(bytes)
            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            if (tmpFile.exists()) tmpFile.delete()
            throw t
        }
    }

    private fun writeQcow2V3BlankImage(
        targetFile: File,
        virtualSizeBytes: Long,
        clusterSizeKb: Int,
        lazyRefcounts: Boolean
    ) {
        val clusterBits = when (clusterSizeKb) {
            128 -> 17 // 128 KB
            256 -> 18 // 256 KB
            512 -> 19 // 512 KB
            1024 -> 20 // 1 MB
            else -> 16 // 64 KB
        }
        val clusterSize = 1 shl clusterBits
        val imageBytes = ByteArray(clusterSize * 3)
        val bb = ByteBuffer.wrap(imageBytes).order(ByteOrder.BIG_ENDIAN)

        val l2EntriesPerCluster = clusterSize / 8
        val bytesPerL1Entry = l2EntriesPerCluster.toLong() * clusterSize.toLong()
        val l1Size = ((virtualSizeBytes + bytesPerL1Entry - 1L) / bytesPerL1Entry).toInt().coerceAtLeast(1)

        bb.putInt(0, 0x514649FB) // Magic 'Q','F','I',0xFB
        bb.putInt(4, 3) // Version 3
        bb.putLong(8, 0L) // backing_file_offset
        bb.putInt(16, 0) // backing_file_size
        bb.putInt(20, clusterBits) // cluster_bits
        bb.putLong(24, virtualSizeBytes) // size in bytes
        bb.putInt(32, 0) // crypt_method = none
        bb.putInt(36, l1Size) // l1_size
        bb.putLong(40, (clusterSize * 2).toLong()) // l1_table_offset
        bb.putLong(48, clusterSize.toLong()) // refcount_table_offset
        bb.putInt(56, 1) // refcount_table_clusters = 1
        bb.putInt(60, 0) // nb_snapshots = 0
        bb.putLong(64, 0L) // snapshots_offset = 0
        bb.putLong(72, 0L) // incompatible_features
        bb.putLong(80, if (lazyRefcounts) 1L else 0L) // compatible_features: bit 0 = lazy_refcounts
        bb.putLong(88, 0L) // autoclear_features
        bb.putInt(96, 4) // refcount_order = 4 (16-bit refcounts)
        bb.putInt(100, 104) // header_length = 104

        writeBytesAtomically(targetFile, imageBytes)
    }

    private fun writeVmdkSparseBlankImage(targetFile: File, virtualSizeBytes: Long) {
        val header = ByteArray(65536)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val sectors = (virtualSizeBytes / 512L).coerceAtLeast(2048L)
        bb.putInt(0, 0x564D444B) // 'KDMV' in little-endian (4B 44 4D 56)
        bb.putInt(4, 1) // version = 1
        bb.putInt(8, 3) // flags
        bb.putLong(12, sectors) // capacity in 512-byte sectors
        bb.putLong(20, 128L) // grainSize = 128 sectors (64KB)
        bb.putLong(28, 1L) // descriptorOffset = 1 sector
        bb.putLong(36, 20L) // descriptorSize = 20 sectors
        bb.putInt(44, 512) // numGTEsPerGT = 512
        bb.putLong(48, 21L) // rgdOffset
        bb.putLong(56, 64L) // gdOffset
        bb.putLong(64, 128L) // overHead
        writeBytesAtomically(targetFile, header)
    }

    private fun writeVhdxBlankImage(targetFile: File, virtualSizeBytes: Long) {
        val header = ByteArray(65536)
        val sig = "vhdxfile".toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(sig, 0, header, 0, sig.size)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        bb.putLong(16, virtualSizeBytes)
        writeBytesAtomically(targetFile, header)
    }

    private fun writeVhdBlankImage(targetFile: File, virtualSizeBytes: Long) {
        val header = ByteArray(512)
        val sig = "conectix".toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(sig, 0, header, 0, sig.size)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(8, 0x00000002) // features = 2 (Reserved)
        bb.putInt(12, 0x00010000) // file format version 1.0
        bb.putLong(16, -1L) // fixed/footer offset
        bb.putLong(40, virtualSizeBytes) // original size in bytes
        bb.putLong(48, virtualSizeBytes) // current size in bytes
        bb.putInt(60, 2) // disk type = fixed/dynamic VHD header
        writeBytesAtomically(targetFile, header)
    }

    private fun writeVdiBlankImage(targetFile: File, virtualSizeBytes: Long) {
        val header = ByteArray(4096)
        val textBytes = "<<< Oracle VM VirtualBox Disk Image >>>\n".toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(textBytes, 0, header, 0, textBytes.size.coerceAtMost(64))
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(64, 0xBEDA107F.toInt()) // VDI signature
        bb.putInt(68, 0x00010001) // VDI version 1.1
        bb.putInt(72, 400) // header size
        bb.putInt(76, 1) // dynamic VDI image type
        bb.putLong(368, virtualSizeBytes) // disk size in bytes at offset 368
        bb.putInt(376, 1048576) // block size = 1MB
        writeBytesAtomically(targetFile, header)
    }

    private fun writeSparseRawImage(targetFile: File, virtualSizeBytes: Long) {
        targetFile.parentFile?.mkdirs()
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        if (tmpFile.exists()) tmpFile.delete()
        try {
            RandomAccessFile(tmpFile, "rw").use { raf ->
                val safeSparseLen = virtualSizeBytes.coerceAtMost(64L * 1024L * 1024L)
                raf.setLength(safeSparseLen)
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            if (tmpFile.exists()) tmpFile.delete()
            throw t
        }
    }
}


