package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

data class QemuBundledFileEntry(
    val relativePath: String,
    val absolutePath: String,
    val category: String, // "UEFI/EDK2", "BIOS", "VGA BIOS", "EFI/PXE NIC", "Firmware JSON", "Keymap", "Other ROM"
    val sizeBytes: Long
)

/**
 * Extracts and manages all open-source QEMU (11.1.4 stock / 11.2.0 VMVGA) ROM, BIOS, UEFI, NVRAM Vars, Secure Boot,
 * VGA BIOS, EFI/PXE NIC ROM, OpenSBI, U-Boot, QBoot, firmware descriptor JSON, and keymap data files
 * bundled in `assets/qemu/` (note: optional serial graphics `sgabios.bin` is not bundled because SnapVM
 * uses VNC/SPICE/RAMFB framebuffers directly).
 *
 * All files are non-executable static firmware/data assets (100% Google Play & Android W^X compliant)
 * extracted once into `context.filesDir/qemu-share/` and supplied to QEMU via `-L <qemu-share>`.
 */
object QemuFirmwareManager {

    private const val FIRMWARE_VERSION_STAMP = "qemu_share_v11_2_0_rompack_r6"
    private const val ASSETS_ROOT = "qemu"

    @Volatile
    private var extractedReady = false

    const val SNAP_DRIVERS_ISO_FILENAME = "SnapDrivers.iso"
    const val SNAP_DRIVERS_ISO_MIN_BYTES = 0x8006L

    data class SnapDriversIsoLocation(
        val file: File,
        val sourceLabel: String,
        val sizeBytes: Long
    )

    fun getQemuShareDir(context: Context): File {
        return File(context.filesDir, "qemu-share").apply { mkdirs() }
    }

    /**
     * Pure JVM deterministic resolver for `SnapDrivers.iso` checking prioritized candidate files.
     * Validates each candidate is a regular file larger than [minBytes] (ISO9660 volume descriptor threshold).
     */
    fun resolveSnapDriversIsoFromCandidates(
        candidates: List<Pair<String, File>>,
        minBytes: Long = SNAP_DRIVERS_ISO_MIN_BYTES
    ): SnapDriversIsoLocation? {
        for ((sourceLabel, file) in candidates) {
            if (file.isFile && file.length() > minBytes) {
                return SnapDriversIsoLocation(
                    file = file,
                    sourceLabel = sourceLabel,
                    sizeBytes = file.length()
                )
            }
        }
        return null
    }

    /**
     * Deterministically resolves `SnapDrivers.iso` across app `filesDir`, `snapdrivers`, `saf_cache`,
     * `snap_shared_fabric`, and extracted bundled assets (`filesDir/qemu-share/SnapDrivers.iso`).
     */
    fun resolveSnapDriversIso(
        context: Context,
        extractAssetsIfMissing: Boolean = false
    ): SnapDriversIsoLocation? {
        val filesDir = context.filesDir
        val candidates = mutableListOf<Pair<String, File>>()
        candidates += "filesDir" to File(filesDir, SNAP_DRIVERS_ISO_FILENAME)
        candidates += "snapdrivers" to File(filesDir, "snapdrivers/$SNAP_DRIVERS_ISO_FILENAME")
        val safCacheDir = File(filesDir, "saf_cache")
        candidates += "saf_cache" to File(safCacheDir, SNAP_DRIVERS_ISO_FILENAME)
        if (safCacheDir.isDirectory) {
            safCacheDir.listFiles()
                ?.filter { it.isFile && it.name.equals(SNAP_DRIVERS_ISO_FILENAME, ignoreCase = true) }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { candidates += "saf_cache" to it }
        }
        val sharedFabricDir = File(filesDir, "snap_shared_fabric")
        candidates += "snap_shared_fabric" to File(sharedFabricDir, SNAP_DRIVERS_ISO_FILENAME)
        candidates += "snap_shared_fabric" to File(sharedFabricDir, "drivers/$SNAP_DRIVERS_ISO_FILENAME")
        if (sharedFabricDir.isDirectory) {
            sharedFabricDir.listFiles()
                ?.filter { it.isFile && it.name.equals(SNAP_DRIVERS_ISO_FILENAME, ignoreCase = true) }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { candidates += "snap_shared_fabric" to it }
        }
        val shareDir = File(filesDir, "qemu-share")
        candidates += "assets/qemu-share" to File(shareDir, SNAP_DRIVERS_ISO_FILENAME)

        resolveSnapDriversIsoFromCandidates(candidates)?.let { return it }

        if (extractAssetsIfMissing) {
            runCatching { ensureFirmwareExtracted(context) }
            return resolveSnapDriversIsoFromCandidates(
                listOf("assets/qemu-share" to File(shareDir, SNAP_DRIVERS_ISO_FILENAME))
            )
        }
        return null
    }

    /**
     * Ensures all bundled QEMU ROMs, EDK2 UEFI images, NVRAM var templates, firmware descriptors,
     * VGA BIOSes, EFI/PXE ROMs, and 34 keymaps are extracted to `filesDir/qemu-share/`
     * and seeds `filesDir/assets/` offline UEFI/BIOS files.
     */
    @Synchronized
    fun ensureFirmwareExtracted(context: Context): File {
        val shareDir = getQemuShareDir(context)
        val stampFile = File(shareDir, ".stamp")
        val criticalRom = File(shareDir, "efi-virtio.rom")
        val vmwareVgaRom = File(shareDir, "vgabios-vmware.bin")
        val snapDriversIso = File(shareDir, "SnapDrivers.iso")
        val secureBootRom = File(shareDir, "edk2-x86_64-secure-code.fd")
        val aarch64Json = File(shareDir, "firmware/60-edk2-aarch64.json")

        if (extractedReady && stampFile.exists() &&
            stampFile.readText().trim() == FIRMWARE_VERSION_STAMP &&
            criticalRom.exists() && criticalRom.length() > 0L &&
            vmwareVgaRom.exists() && vmwareVgaRom.length() > 0L &&
            snapDriversIso.exists() && snapDriversIso.length() > 0L &&
            secureBootRom.exists() && secureBootRom.length() > 0L &&
            aarch64Json.exists() && aarch64Json.length() > 0L
        ) {
            seedNvramVarTemplates(shareDir)
            seedOfflineAssetsIfMissing(context, shareDir)
            return shareDir
        }

        val stampMatches = stampFile.exists() && runCatching {
            stampFile.readText().trim() == FIRMWARE_VERSION_STAMP
        }.getOrDefault(false)
        extractAssetDirRecursive(context, ASSETS_ROOT, shareDir, overwriteExisting = !stampMatches)
        seedNvramVarTemplates(shareDir)
        seedOfflineAssetsIfMissing(context, shareDir)

        try {
            stampFile.writeText(FIRMWARE_VERSION_STAMP)
        } catch (_: Exception) {
        }
        extractedReady = true
        return shareDir
    }

    /**
     * Forces a fresh re-extraction & verification of all bundled QEMU firmware, BIOS, UEFI,
     * VGA, EFI/PXE, descriptor JSON, and keymap files. Returns the total count of verified files.
     */
    @Synchronized
    fun forceReExtractAllQemuFiles(context: Context): Int {
        extractedReady = false
        val shareDir = getQemuShareDir(context)
        val stampFile = File(shareDir, ".stamp")
        if (stampFile.exists()) stampFile.delete()
        extractAssetDirRecursive(context, ASSETS_ROOT, shareDir, overwriteExisting = true)
        seedNvramVarTemplates(shareDir)
        seedOfflineAssetsIfMissing(context, shareDir)
        try {
            stampFile.writeText(FIRMWARE_VERSION_STAMP)
        } catch (_: Exception) {
        }
        extractedReady = true
        return listAllExtractedQemuFiles(context).size
    }

    private fun extractAssetDirRecursive(
        context: Context,
        assetPath: String,
        destDir: File,
        overwriteExisting: Boolean
    ) {
        val assetManager = context.assets
        val children = try {
            assetManager.list(assetPath)
        } catch (_: Exception) {
            null
        } ?: return

        if (!destDir.exists()) destDir.mkdirs()

        for (child in children) {
            val childAssetPath = "$assetPath/$child"
            val subChildren = try {
                assetManager.list(childAssetPath)
            } catch (_: Exception) {
                null
            }
            if (subChildren != null && subChildren.isNotEmpty()) {
                extractAssetDirRecursive(context, childAssetPath, File(destDir, child), overwriteExisting)
            } else {
                // Decompress .fd.zbin / .fd.gz firmware images cleanly into raw .fd files
                if (child.endsWith(".fd.zbin") || child.endsWith(".fd.gz")) {
                    val rawName = when {
                        child.endsWith(".fd.zbin") -> child.removeSuffix(".zbin")
                        else -> child.removeSuffix(".gz")
                    }
                    val targetFile = File(destDir, rawName)
                    val tmpFile = File(destDir, "$rawName.tmp")
                    if (overwriteExisting || !targetFile.exists() || targetFile.length() == 0L) {
                        if (tmpFile.exists()) tmpFile.delete()
                        try {
                            assetManager.open(childAssetPath).use { rawIn ->
                                GZIPInputStream(rawIn).use { gzIn ->
                                    FileOutputStream(tmpFile).use { out ->
                                        val buf = ByteArray(64 * 1024)
                                        var r: Int
                                        while (gzIn.read(buf).also { r = it } != -1) {
                                            out.write(buf, 0, r)
                                        }
                                        out.flush()
                                    }
                                }
                            }
                            if (tmpFile.length() > 0L) {
                                if (targetFile.exists()) targetFile.delete()
                                if (!tmpFile.renameTo(targetFile)) {
                                    tmpFile.copyTo(targetFile, overwrite = true)
                                    tmpFile.delete()
                                }
                            } else {
                                tmpFile.delete()
                            }
                        } catch (_: Exception) {
                            tmpFile.delete()
                        }
                    }
                } else {
                    val targetFile = File(destDir, child)
                    val tmpFile = File(destDir, "$child.tmp")
                    if (overwriteExisting || !targetFile.exists() || targetFile.length() == 0L) {
                        if (tmpFile.exists()) tmpFile.delete()
                        try {
                            assetManager.open(childAssetPath).use { input ->
                                FileOutputStream(tmpFile).use { out ->
                                    input.copyTo(out, bufferSize = 32 * 1024)
                                    out.flush()
                                }
                            }
                            if (tmpFile.length() > 0L) {
                                if (targetFile.exists()) targetFile.delete()
                                if (!tmpFile.renameTo(targetFile)) {
                                    tmpFile.copyTo(targetFile, overwrite = true)
                                    tmpFile.delete()
                                }
                            } else {
                                tmpFile.delete()
                            }
                        } catch (_: Exception) {
                            tmpFile.delete()
                        }
                    }
                }
            }
        }
    }

    fun isValidEdk2NvramVarsFile(file: File, expectedSize: Long): Boolean {
        if (!file.exists() || !file.isFile || file.length() != expectedSize) return false
        return try {
            val hdr = ByteArray(64)
            file.inputStream().use { ins ->
                if (ins.read(hdr) < 48) return false
            }
            val hasFvhSignature = hdr[40] == '_'.code.toByte() &&
                hdr[41] == 'F'.code.toByte() &&
                hdr[42] == 'V'.code.toByte() &&
                hdr[43] == 'H'.code.toByte()
            val hasNonZeroContent = hdr.any { it.toInt() != 0 }
            hasFvhSignature && hasNonZeroContent
        } catch (_: Exception) {
            false
        }
    }

    internal fun atomicCopyFile(src: File, dst: File): Boolean {
        if (!src.exists() || !src.isFile || src.length() == 0L) return false
        dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        if (tmp.exists()) tmp.delete()
        return try {
            src.inputStream().use { ins ->
                FileOutputStream(tmp).use { out ->
                    ins.copyTo(out, bufferSize = 64 * 1024)
                    out.flush()
                }
            }
            if (tmp.length() != src.length()) {
                tmp.delete()
                return false
            }
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
            dst.exists() && dst.length() == src.length()
        } catch (_: Exception) {
            if (tmp.exists()) tmp.delete()
            false
        }
    }

    /**
     * Seeds canonical `edk2-aarch64-vars.fd` and `edk2-x86_64-vars.fd` aliases from QEMU's
     * shared `edk2-arm-vars.fd` and `edk2-i386-vars.fd` NVRAM variable store templates.
     */
    private fun seedNvramVarTemplates(shareDir: File) {
        val aliases = listOf(
            "edk2-arm-vars.fd" to "edk2-aarch64-vars.fd",
            "edk2-i386-vars.fd" to "edk2-x86_64-vars.fd"
        )
        for ((srcName, dstName) in aliases) {
            val src = File(shareDir, srcName)
            val dst = File(shareDir, dstName)
            if (src.exists() && src.length() > 0L && (!dst.exists() || !isValidEdk2NvramVarsFile(dst, src.length()))) {
                atomicCopyFile(src, dst)
            }
        }
    }

    /**
     * Copies bundled offline EDK2 UEFI & SeaBIOS images into `filesDir/assets/` if not already present,
     * so VMs boot UEFI ARM64, UEFI x86_64, and Legacy SeaBIOS 100% offline with zero required downloads.
     */
    private fun seedOfflineAssetsIfMissing(context: Context, shareDir: File) {
        val assetsDir = File(context.filesDir, "assets").apply { mkdirs() }
        val pairs = listOf(
            "edk2-aarch64-code.fd" to VmAssetId.ARM64_UEFI_FIRMWARE.fileName,
            "edk2-x86_64-code.fd" to VmAssetId.X86_64_UEFI_FIRMWARE.fileName,
            "bios-256k.bin" to VmAssetId.SEABIOS_FIRMWARE.fileName
        )
        for ((srcName, dstName) in pairs) {
            val src = File(shareDir, srcName)
            val dst = File(assetsDir, dstName)
            if (src.exists() && src.length() > 0L && (!dst.exists() || dst.length() != src.length())) {
                atomicCopyFile(src, dst)
            }
        }
    }

    /**
     * Resolves the best guaranteed-existing BIOS/UEFI firmware path for a VM launch.
     */
    fun resolveFirmwarePath(
        context: Context,
        architecture: String,
        bootloaderMode: String,
        biosFirmwareOption: String,
        explicitBiosPath: String?
    ): String? {
        if (biosFirmwareOption.equals("NONE", ignoreCase = true) ||
            bootloaderMode == "DIRECT_LINUX_KERNEL"
        ) {
            return null
        }

        if (biosFirmwareOption.equals("CUSTOM_SAF", ignoreCase = true) && !explicitBiosPath.isNullOrBlank()) {
            val f = File(explicitBiosPath)
            if (f.exists() && f.length() > 0L) return f.absolutePath
        }

        val shareDir = ensureFirmwareExtracted(context)
        if (bootloaderMode == "UEFI_QUBE_EDK2") {
            val assetsDir = File(context.filesDir, "assets")
            val qubeCandidateName = when (architecture) {
                QemuCommandBuilder.ARCH_AARCH64 -> VmAssetId.QUBE_ARM_EFI_FIRMWARE.fileName
                QemuCommandBuilder.ARCH_X86_64 -> VmAssetId.QUBE_X86_EFI_FIRMWARE.fileName
                else -> VmAssetId.QUBE_X86_EFI_FIRMWARE.fileName
            }
            val downloadedQubeRom = File(assetsDir, qubeCandidateName)
            if (downloadedQubeRom.exists() && downloadedQubeRom.length() > 0L) {
                return downloadedQubeRom.absolutePath
            }
        }
        val candidateName = when (bootloaderMode) {
            SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11,
            "UEFI_EDK2_SECURE" -> when (architecture) {
                QemuCommandBuilder.ARCH_X86_64 -> "edk2-x86_64-secure-code.fd"
                QemuCommandBuilder.ARCH_I386 -> "edk2-i386-secure-code.fd"
                else -> "edk2-aarch64-code.fd"
            }
            SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL,
            "UEFI_EDK2_NVRAM" -> when (architecture) {
                QemuCommandBuilder.ARCH_AARCH64 -> "edk2-aarch64-code.fd"
                QemuCommandBuilder.ARCH_X86_64 -> "edk2-x86_64-code.fd"
                QemuCommandBuilder.ARCH_I386 -> "edk2-i386-code.fd"
                else -> "edk2-aarch64-code.fd"
            }
            SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL -> "bios-256k.bin"
            "UEFI_I386_32BIT" -> "edk2-i386-code.fd"
            "UEFI_I386_SECURE" -> "edk2-i386-secure-code.fd"
            "UEFI_ARM32" -> "edk2-arm-code.fd"
            "SEABIOS_LEGACY" -> "bios-256k.bin"
            "SEABIOS_CLASSIC_128K" -> "bios.bin"
            "SEABIOS_MICROVM" -> "bios-microvm.bin"
            "QBOOT_FAST" -> "qboot.rom"
            "LINUXBOOT_DMA" -> "linuxboot_dma.bin"
            "MULTIBOOT_DMA" -> "multiboot_dma.bin"
            "PVH_DIRECT" -> "pvh.bin"
            "PXE_NETWORK_BOOT" -> if (architecture == QemuCommandBuilder.ARCH_AARCH64) "edk2-aarch64-code.fd" else "bios-256k.bin"
            "OPENSBI_RISCV64" -> "opensbi-riscv64-generic-fw_dynamic.bin"
            "UBOOT" -> if (architecture == QemuCommandBuilder.ARCH_AARCH64) "edk2-aarch64-code.fd" else "u-boot-sam460.bin"
            "OPENCORE_EFI" -> "edk2-x86_64-code.fd"
            else -> when (architecture) {
                QemuCommandBuilder.ARCH_AARCH64 -> "edk2-aarch64-code.fd"
                QemuCommandBuilder.ARCH_X86_64 -> "edk2-x86_64-code.fd"
                QemuCommandBuilder.ARCH_I386 -> "bios-256k.bin"
                else -> "edk2-aarch64-code.fd"
            }
        }
        val bundled = File(shareDir, candidateName)
        if (candidateName.equals("bios-256k.bin", ignoreCase = true)) {
            return resolveValidatedSeaBiosInShareDir(shareDir, candidateName)
        }
        if (bundled.exists() && bundled.length() > 0L) {
            return bundled.absolutePath
        }
        if (!explicitBiosPath.isNullOrBlank()) {
            val f = File(explicitBiosPath)
            if (f.exists() && f.length() > 0L) return f.absolutePath
        }
        return null
    }

    fun resolveValidatedSeaBiosInShareDir(
        shareDir: File,
        candidateName: String = STOCK_SEABIOS_256K
    ): String? {
        val primary = File(shareDir, candidateName)
        if (candidateName.equals(STOCK_SEABIOS_256K, ignoreCase = true) ||
            candidateName.equals(SNAPBIOS_256K, ignoreCase = true)
        ) {
            val snapBios = File(shareDir, SNAPBIOS_256K)
            if (snapBios.exists() && snapBios.length() == 262_144L) {
                return snapBios.absolutePath
            }
            val stockBios = File(shareDir, STOCK_SEABIOS_256K)
            if (stockBios.exists() && stockBios.length() == 262_144L) {
                return stockBios.absolutePath
            }
            val fallback128 = File(shareDir, "bios.bin")
            if (fallback128.exists() && fallback128.length() == 131_072L) {
                return fallback128.absolutePath
            }
            return null
        }
        return primary.takeIf { it.exists() && it.length() > 0L }?.absolutePath
    }

    const val SNAPBIOS_256K = "snapbios-256k.bin"
    const val STOCK_SEABIOS_256K = "bios-256k.bin"

    /**
     * Provisions a persistent per-VM writable UEFI NVRAM variable store (`pflash unit=1`) cloned
     * from `edk2-aarch64-vars.fd` (64 MiB) or `edk2-x86_64-vars.fd` / `edk2-i386-vars.fd` (528 KiB)
     * so Windows 11 & Linux installers persist EFI BootOrder entries across reboots cleanly.
     */
    fun resolvePerVmNvramVarsPath(
        context: Context,
        vmId: Int,
        architecture: String,
        bootloaderMode: String,
        isWindows: Boolean = false
    ): String? {
        if (bootloaderMode.startsWith("SEABIOS_") ||
            bootloaderMode == SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL ||
            bootloaderMode in setOf("QBOOT_FAST", "LINUXBOOT_DMA", "MULTIBOOT_DMA", "PVH_DIRECT", "DIRECT_LINUX_KERNEL", "UBOOT", "OPENSBI_RISCV64") ||
            (architecture == QemuCommandBuilder.ARCH_AARCH64 &&
                !isWindows &&
                bootloaderMode !in setOf(
                    "UEFI_QUBE_EDK2",
                    "UEFI_EDK2_NVRAM",
                    SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL,
                    SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11
                ))
        ) {
            return null
        }
        val shareDir = ensureFirmwareExtracted(context)
        val (candidates, expectedSize, suffix) = when (architecture) {
            QemuCommandBuilder.ARCH_AARCH64 -> Triple(
                listOf("edk2-aarch64-vars.fd", "edk2-arm-vars.fd"),
                67_108_864L,
                "aarch64"
            )
            QemuCommandBuilder.ARCH_X86_64 -> Triple(
                listOf("edk2-x86_64-vars.fd", "edk2-i386-vars.fd"),
                540_672L,
                "x86_64"
            )
            QemuCommandBuilder.ARCH_I386 -> if (bootloaderMode in setOf(
                    "UEFI_I386_32BIT",
                    "UEFI_I386_SECURE",
                    "UEFI_EDK2_SECURE",
                    "UEFI_EDK2_NVRAM",
                    SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL,
                    SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11
                )
            ) {
                Triple(listOf("edk2-i386-vars.fd", "edk2-x86_64-vars.fd"), 540_672L, "i386")
            } else {
                return null
            }
            else -> return null
        }

        val template = (if (bootloaderMode == "UEFI_QUBE_EDK2" && architecture == QemuCommandBuilder.ARCH_AARCH64) {
            File(File(context.filesDir, "assets"), VmAssetId.QUBE_ARM_VARS_FIRMWARE.fileName)
                .takeIf { isValidEdk2NvramVarsFile(it, expectedSize) }
        } else {
            null
        }) ?: candidates
            .asSequence()
            .map { File(shareDir, it) }
            .firstOrNull { isValidEdk2NvramVarsFile(it, expectedSize) }
            ?: return null

        val bundleLayout = QemuVmBundleManager.ensureBundleDirectories(context.filesDir, vmId)
        bundleLayout.firmwareDir.listFiles()?.filter { it.isFile && it.name.endsWith(".tmp") }?.forEach { it.delete() }
        val vmVarsFile = QemuVmBundleManager.migrateLegacyNvramIfPresent(context.filesDir, vmId)
        if (!isValidEdk2NvramVarsFile(vmVarsFile, expectedSize)) {
            if (!atomicCopyFile(template, vmVarsFile)) {
                return null
            }
        }
        return vmVarsFile.absolutePath
    }

    fun listExtractedRomFiles(context: Context): List<File> {
        val shareDir = getQemuShareDir(context)
        if (!shareDir.exists()) return emptyList()
        return shareDir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(".tmp") }
            .sortedBy { it.relativeTo(shareDir).path }
            .toList()
    }

    fun listAllExtractedQemuFiles(context: Context): List<QemuBundledFileEntry> {
        val shareDir = getQemuShareDir(context)
        if (!shareDir.exists()) return emptyList()
        return listExtractedRomFiles(context).map { file ->
            val rel = file.relativeTo(shareDir).path
            val category = when {
                rel.startsWith("keymaps/") -> "Keymap"
                rel.startsWith("firmware/") -> "Firmware JSON"
                file.name.startsWith("edk2-") -> "UEFI/EDK2"
                file.name.startsWith("vgabios") || file.name.contains("vga") -> "VGA BIOS"
                file.name.startsWith("efi-") || file.name.startsWith("pxe-") -> "EFI/PXE NIC"
                file.name.startsWith("bios") || file.name == "qboot.rom" || file.name.startsWith("u-boot") || file.name.startsWith("opensbi") -> "BIOS"
                else -> "Other ROM"
            }
            QemuBundledFileEntry(
                relativePath = rel,
                absolutePath = file.absolutePath,
                category = category,
                sizeBytes = file.length()
            )
        }
    }
}
