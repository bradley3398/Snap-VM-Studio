package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets

data class IsoOsDetectionResult(
    val osId: String,
    val displayTitle: String,
    val osFamily: String,
    val architecture: String,
    val recommendedTheme: OsVisualTheme,
    val isDriverOrUtilityIso: Boolean = false,
    val volumeId: String = "",
    val detectionSource: String = "",
    val recommendedCores: Int = 4,
    val recommendedRamMb: Int = 2048,
    val recommendedDiskSizeGb: Int = 32,
    val bootloaderMode: String = "UEFI_EDK2",
    val cpuModel: String = "AUTO_FAST",
    val vgaCard: String = "virtio-vga",
    val enable3dAcceleration: Boolean = false,
    val gpuAccelMode: String = "VIRTIO_2D",
    val storageController: String = "ahci",
    val nicModel: String = "e1000e",
    val audioDevice: String = "intel-hda",
    val usbController: String = "qemu-xhci",
    val hidDeviceMode: String = "USB_TABLET_KBD",
    val hyperVEnlightenments: Boolean = true,
    val noHpetOnX86: Boolean = true,
    val virtioRngEnabled: Boolean = true,
    val virtioBalloonEnabled: Boolean = false,
    val tpm2Enabled: Boolean = false,
    val displayResolution: String = "1280x720",
    val portForwardRules: String = "tcp::2222-:22,tcp::8080-:80",
    val inlineDiskNameHint: String = "vm_root_disk",
    val recommendedVmName: String = "Virtual Machine",
    val hardwareSummary: String = "",
    val legacyXpAcpiMode: Boolean = false
) {
    fun applyToVm(
        vm: VirtualMachineEntity,
        maxHostCores: Int,
        safeMaxRamMb: Int
    ): VirtualMachineEntity {
        if (isDriverOrUtilityIso) return vm
        val targetCores = recommendedCores.coerceIn(1, maxHostCores.coerceAtLeast(1))
        val targetRam = recommendedRamMb.coerceIn(256, safeMaxRamMb.coerceAtLeast(512))
        val targetCpuFlags = when (architecture) {
            QemuCommandBuilder.ARCH_AARCH64 -> "pmu=off"
            else -> ""
        }
        return vm.copy(
            osFamily = osFamily,
            engineType = VirtualizationEngineType.QEMU,
            architecture = architecture,
            cpuCores = targetCores,
            ramLimitMb = targetRam,
            bootloaderMode = bootloaderMode,
            bootOrder = "dc",
            cpuModel = cpuModel,
            vgaCard = vgaCard,
            enable3dAcceleration = enable3dAcceleration,
            virglOpenGlEs = enable3dAcceleration && vgaCard !in setOf(
                "qxl-vga", "qxl", "vmvga-aero-dxvk", "vmware-svga",
                "vmware-svga-3d", "win7-aero-svga3d", "retro-3dfx-softgpu",
                "std", "ramfb", "cirrus-vga", "ati-vga", "ati-rage128", "ati-rv100"
            ),
            vGpuEnabled = true,
            gpuAccelMode = gpuAccelMode,
            storageController = storageController,
            nicModel = nicModel,
            audioDevice = audioDevice,
            usbController = usbController,
            hidDeviceMode = hidDeviceMode,
            hyperVEnlightenments = hyperVEnlightenments,
            noHpetOnX86 = noHpetOnX86,
            virtioRngEnabled = virtioRngEnabled,
            virtioBalloonEnabled = virtioBalloonEnabled,
            tpm2Enabled = tpm2Enabled,
            displayResolution = displayResolution,
            portForwardRules = portForwardRules,
            cpuExtraFlags = targetCpuFlags,
            legacyXpAcpiMode = legacyXpAcpiMode,
            disableAcpi = if (legacyXpAcpiMode) vm.disableAcpi else false
        )
    }
}

/**
 * Inspects ISO-9660 volume descriptors, Joliet UTF-16BE descriptors, root directory layout,
 * EFI bootloaders (`/EFI/BOOT/BOOT*.EFI`), `.disk/info`, and filename hints to identify the
 * exact guest OS and architecture when a user inserts an ISO, then selects compatible QEMU hardware.
 */
object IsoOsDetector {

    private data class DirEntry(
        val upperName: String,
        val isDir: Boolean,
        val extentLba: Long,
        val dataLength: Long
    )

    private fun interface ByteRangeReader {
        fun read(offset: Long, length: Int): ByteArray
    }

    fun inspectUri(context: Context, uri: Uri, displayName: String, reportedSize: Long = 0L): IsoOsDetectionResult {
        // 1. Try seekable ParcelFileDescriptor so we can read PVD, root directory, EFI/BOOT & .disk/info in <30ms
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val channel = fis.channel
                    val fileSize = maxOf(reportedSize, channel.size())
                    val reader = ByteRangeReader { offset, length ->
                        readFromChannel(channel, fileSize, offset, length)
                    }
                    return inspectWithReader(displayName, reader)
                }
            }
        } catch (_: Exception) {
        }

        // 2. Fallback: stream first 256 KB via InputStream (covers PVD/Joliet sectors 16..32)
        val headBytes = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(262_144)
                var total = 0
                while (total < buf.size) {
                    val n = stream.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                buf.copyOf(total)
            } ?: ByteArray(0)
        } catch (_: Exception) {
            ByteArray(0)
        }
        return inspectWithReader(displayName) { offset, length ->
            if (offset < 0L || offset >= headBytes.size) {
                ByteArray(0)
            } else {
                val start = offset.toInt()
                val end = (start + length).coerceAtMost(headBytes.size)
                headBytes.copyOfRange(start, end)
            }
        }
    }

    fun inspectFile(file: File): IsoOsDetectionResult {
        if (!file.exists() || !file.canRead()) {
            return classifyFromSignals(
                displayName = file.name,
                volumeId = "",
                publisherId = "",
                creationYear = null,
                rootEntries = emptySet(),
                efiBootFiles = emptySet(),
                diskInfoText = ""
            )
        }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val fileSize = raf.length()
                val reader = ByteRangeReader { offset, length ->
                    if (offset < 0L || offset >= fileSize || length <= 0) {
                        ByteArray(0)
                    } else {
                        val avail = (fileSize - offset).coerceAtMost(length.toLong()).toInt()
                        val buf = ByteArray(avail)
                        raf.seek(offset)
                        raf.readFully(buf)
                        buf
                    }
                }
                inspectWithReader(file.name, reader)
            }
        } catch (_: Exception) {
            classifyFromSignals(
                displayName = file.name,
                volumeId = "",
                publisherId = "",
                creationYear = null,
                rootEntries = emptySet(),
                efiBootFiles = emptySet(),
                diskInfoText = ""
            )
        }
    }

    fun inspectBytes(displayName: String, isoBytes: ByteArray): IsoOsDetectionResult {
        return inspectWithReader(displayName) { offset, length ->
            if (offset < 0L || offset >= isoBytes.size || length <= 0) {
                ByteArray(0)
            } else {
                val start = offset.toInt()
                val end = (start + length).coerceAtMost(isoBytes.size)
                isoBytes.copyOfRange(start, end)
            }
        }
    }

    private fun readFromChannel(channel: FileChannel, fileSize: Long, offset: Long, length: Int): ByteArray {
        if (offset < 0L || offset >= fileSize || length <= 0) return ByteArray(0)
        val avail = (fileSize - offset).coerceAtMost(length.toLong()).toInt()
        val buffer = ByteBuffer.allocate(avail)
        channel.position(offset)
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer)
            if (n <= 0) break
        }
        return if (buffer.position() == avail) buffer.array() else buffer.array().copyOf(buffer.position())
    }

    private fun inspectWithReader(displayName: String, reader: ByteRangeReader): IsoOsDetectionResult {
        var volumeId = ""
        var jolietVolumeId = ""
        var publisherId = ""
        var creationYear: Int? = null
        var rootExtentLba = 0L
        var rootDataLen = 0L

        // Read Volume Descriptors from sector 16 (32768) up to sector 31
        val vdBlock = reader.read(16L * 2048L, 16 * 2048)
        var sectorOffset = 0
        while (sectorOffset + 2048 <= vdBlock.size) {
            val type = vdBlock[sectorOffset].toInt() and 0xFF
            val magic = String(vdBlock, sectorOffset + 1, 5, StandardCharsets.US_ASCII)
            if (magic != "CD001") break
            if (type == 255) break // Volume Descriptor Set Terminator

            if (type == 1) {
                volumeId = String(vdBlock, sectorOffset + 40, 32, StandardCharsets.US_ASCII).trim()
                val pub = String(vdBlock, sectorOffset + 318, 128, StandardCharsets.US_ASCII).trim()
                val prep = String(vdBlock, sectorOffset + 446, 128, StandardCharsets.US_ASCII).trim()
                val app = String(vdBlock, sectorOffset + 574, 128, StandardCharsets.US_ASCII).trim()
                publisherId = listOf(pub, prep, app).filter { it.isNotBlank() }.joinToString(" ")
                val dateAscii = String(vdBlock, sectorOffset + 813, 4, StandardCharsets.US_ASCII)
                creationYear = dateAscii.toIntOrNull()?.takeIf { it in 1985..2099 }
                rootExtentLba = readLeUInt32(vdBlock, sectorOffset + 156 + 2)
                rootDataLen = readLeUInt32(vdBlock, sectorOffset + 156 + 10)
            } else if (type == 2 && jolietVolumeId.isBlank()) {
                val rawJoliet = vdBlock.copyOfRange(sectorOffset + 40, sectorOffset + 72)
                jolietVolumeId = String(rawJoliet, StandardCharsets.UTF_16BE).trim('\u0000', ' ')
                if (rootExtentLba == 0L) {
                    rootExtentLba = readLeUInt32(vdBlock, sectorOffset + 156 + 2)
                    rootDataLen = readLeUInt32(vdBlock, sectorOffset + 156 + 10)
                }
            }
            sectorOffset += 2048
        }

        val effectiveVolumeId = jolietVolumeId.ifBlank { volumeId }
        val rootEntries = if (rootExtentLba > 0L && rootDataLen > 0L) {
            val bytes = reader.read(rootExtentLba * 2048L, rootDataLen.coerceAtMost(65536L).toInt())
            parseIsoDirectory(bytes)
        } else {
            emptyList()
        }

        val rootNames = rootEntries.map { it.upperName }.toSet()

        // Inspect /EFI/BOOT if present
        val efiBootFiles = mutableSetOf<String>()
        val efiDir = rootEntries.firstOrNull { it.isDir && it.upperName == "EFI" }
        if (efiDir != null && efiDir.extentLba > 0L && efiDir.dataLength > 0L) {
            val efiSub = parseIsoDirectory(
                reader.read(efiDir.extentLba * 2048L, efiDir.dataLength.coerceAtMost(32768L).toInt())
            )
            val bootDir = efiSub.firstOrNull { it.isDir && it.upperName == "BOOT" }
            if (bootDir != null && bootDir.extentLba > 0L && bootDir.dataLength > 0L) {
                parseIsoDirectory(
                    reader.read(bootDir.extentLba * 2048L, bootDir.dataLength.coerceAtMost(32768L).toInt())
                ).forEach { entry ->
                    if (!entry.isDir) efiBootFiles.add(entry.upperName)
                }
            }
        }

        // Inspect /.disk/info for Ubuntu/Debian/Mint/Kali/Zorin metadata
        var diskInfoText = ""
        val dotDiskDir = rootEntries.firstOrNull { it.isDir && it.upperName == ".DISK" }
        if (dotDiskDir != null && dotDiskDir.extentLba > 0L && dotDiskDir.dataLength > 0L) {
            val sub = parseIsoDirectory(
                reader.read(dotDiskDir.extentLba * 2048L, dotDiskDir.dataLength.coerceAtMost(32768L).toInt())
            )
            val infoFile = sub.firstOrNull { !it.isDir && it.upperName == "INFO" }
            if (infoFile != null && infoFile.extentLba > 0L && infoFile.dataLength > 0L) {
                val infoBytes = reader.read(infoFile.extentLba * 2048L, infoFile.dataLength.coerceAtMost(1024L).toInt())
                diskInfoText = String(infoBytes, StandardCharsets.UTF_8).trim('\u0000', '\r', '\n', ' ')
            }
        }

        return classifyFromSignals(
            displayName = displayName,
            volumeId = effectiveVolumeId,
            publisherId = publisherId,
            creationYear = creationYear,
            rootEntries = rootNames,
            efiBootFiles = efiBootFiles,
            diskInfoText = diskInfoText
        )
    }

    private fun parseIsoDirectory(dirBytes: ByteArray): List<DirEntry> {
        val list = mutableListOf<DirEntry>()
        var pos = 0
        while (pos < dirBytes.size) {
            val recLen = dirBytes[pos].toInt() and 0xFF
            if (recLen == 0) {
                // Advance to next 2048-byte sector boundary
                val nextSector = ((pos / 2048) + 1) * 2048
                if (nextSector >= dirBytes.size) break
                pos = nextSector
                continue
            }
            if (pos + recLen > dirBytes.size || recLen < 34) break

            val extentLba = readLeUInt32(dirBytes, pos + 2)
            val dataLen = readLeUInt32(dirBytes, pos + 10)
            val flags = dirBytes[pos + 25].toInt() and 0xFF
            val isDir = (flags and 0x02) != 0
            val nameLen = dirBytes[pos + 32].toInt() and 0xFF
            if (nameLen > 0 && pos + 33 + nameLen <= pos + recLen) {
                val rawName = dirBytes.copyOfRange(pos + 33, pos + 33 + nameLen)
                // Skip '.' (0x00) and '..' (0x01)
                if (!(nameLen == 1 && (rawName[0] == 0.toByte() || rawName[0] == 1.toByte()))) {
                    val decoded = decodeIsoFileName(rawName)
                        .substringBefore(';')
                        .trim()
                        .uppercase()
                    if (decoded.isNotEmpty()) {
                        list.add(DirEntry(decoded, isDir, extentLba, dataLen))
                    }
                }
            }
            pos += recLen
        }
        return list
    }

    private fun decodeIsoFileName(raw: ByteArray): String {
        // Joliet directory names are UTF-16BE when even length and containing leading zero bytes for ASCII
        if (raw.size >= 2 && raw.size % 2 == 0) {
            val looksUtf16Be = raw.indices.step(2).any { idx -> raw[idx] == 0.toByte() }
            if (looksUtf16Be) {
                return String(raw, StandardCharsets.UTF_16BE)
            }
        }
        return String(raw, StandardCharsets.US_ASCII)
    }

    private fun readLeUInt32(buf: ByteArray, offset: Int): Long {
        if (offset + 4 > buf.size) return 0L
        return ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
    }

    internal fun classifyFromSignals(
        displayName: String,
        volumeId: String,
        publisherId: String,
        creationYear: Int?,
        rootEntries: Set<String>,
        efiBootFiles: Set<String>,
        diskInfoText: String
    ): IsoOsDetectionResult {
        val combined = "$displayName $volumeId $publisherId $diskInfoText".lowercase()
        val fileAndVol = "$displayName $volumeId".lowercase()
        val hasMicrosoftPub = publisherId.contains("microsoft", ignoreCase = true)

        // 0. Guard: Driver / Guest Tools ISOs must NOT overwrite guest OS hardware
        val isDriversIso = fileAndVol.contains("virtio-win") ||
            fileAndVol.contains("virtio_win") ||
            fileAndVol.contains("softgpu") ||
            fileAndVol.contains("vmware-tools") ||
            fileAndVol.contains("vmware_tools") ||
            fileAndVol.contains("vboxguestadditions") ||
            fileAndVol.contains("spice-guest-tools") ||
            Regex("vm_\\d+_drivers\\.iso").containsMatchIn(displayName.lowercase())
        if (isDriversIso) {
            return IsoOsDetectionResult(
                osId = "DRIVER_UTILITY_ISO",
                displayTitle = "Device Drivers / Guest Tools ISO",
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                recommendedTheme = OsVisualTheme.SNAPVM_CYBER,
                isDriverOrUtilityIso = true,
                volumeId = volumeId,
                detectionSource = "Driver/Tools ISO (${volumeId.ifBlank { displayName }})"
            )
        }

        // Architecture hints from EFI boot files + metadata
        val efiArm64 = efiBootFiles.any { it.contains("BOOTAA64") }
        val efiX64 = efiBootFiles.any { it.contains("BOOTX64") }
        val efiIa32 = efiBootFiles.any { it.contains("BOOTIA32") }
        val hintArm64 = efiArm64 ||
            combined.contains("arm64") ||
            combined.contains("aarch64") ||
            combined.contains("a64fre")
        val hintX64 = efiX64 ||
            combined.contains("x86_64") ||
            combined.contains("amd64") ||
            combined.contains("x64") ||
            combined.contains("64-bit") ||
            combined.contains("64bit") ||
            combined.contains("pure64")
        val hintI386 = efiIa32 ||
            (!hintArm64 && !hintX64 && (
                combined.contains("i386") ||
                    combined.contains("i686") ||
                    combined.contains("x86") ||
                    combined.contains("32-bit") ||
                    combined.contains("32bit") ||
                    combined.contains("win32")
                ))

        // 1. Windows XP x64 Edition / Server 2003 x64 (NT 5.2 AMD64)
        val hasWin51XpX64Files = rootEntries.contains("AMD64") && (
            rootEntries.contains("I386") ||
                rootEntries.any { it.startsWith("WIN51") } ||
                rootEntries.contains("SETUP.EXE") ||
                hasMicrosoftPub
            )
        val hasXpNameHints = fileAndVol.contains("winxp") ||
            fileAndVol.contains("win xp") ||
            fileAndVol.contains("windows xp") ||
            fileAndVol.contains("windows_xp") ||
            fileAndVol.contains("armpx") ||
            fileAndVol.contains("crmpx") ||
            fileAndVol.contains("axpx") ||
            fileAndVol.contains("grtmp") ||
            fileAndVol.contains("vrmp") ||
            fileAndVol.contains("wxp") ||
            fileAndVol.contains("xpsp") ||
            fileAndVol.contains("server 2003") ||
            fileAndVol.contains("server2003") ||
            fileAndVol.contains("server_2003") ||
            fileAndVol.contains("win2003") ||
            fileAndVol.contains("win 2003") ||
            fileAndVol.contains("windows 2003") ||
            fileAndVol.contains("armsx") ||
            fileAndVol.contains("crmsx")
        val isXpX64Explicit = (hasXpNameHints && (hintX64 || fileAndVol.contains("armpx") || fileAndVol.contains("crmpx") || fileAndVol.contains("axpx") || fileAndVol.contains("armsx") || fileAndVol.contains("crmsx")))
        if (hasWin51XpX64Files || isXpX64Explicit) {
            val isServer2003 = fileAndVol.contains("2003") || fileAndVol.contains("armsx") || fileAndVol.contains("crmsx")
            val title = if (isServer2003) "Windows Server 2003 x64 Edition (NT 5.2)" else "Windows XP Professional x64 Edition (NT 5.2)"
            val reason = buildReason(
                prefix = if (hasWin51XpX64Files) "ISO Root (/AMD64 + NT5.2)" else "Volume/Name",
                volumeId = volumeId,
                efiFiles = efiBootFiles
            )
            return IsoOsDetectionResult(
                osId = "WINXP_X64",
                displayTitle = title,
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                recommendedTheme = OsVisualTheme.WINDOWS_11_FLUENT,
                volumeId = volumeId,
                detectionSource = reason,
                recommendedCores = 2,
                recommendedRamMb = 2048,
                recommendedDiskSizeGb = 24,
                bootloaderMode = "SEABIOS_LEGACY",
                cpuModel = "core2duo",
                vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                enable3dAcceleration = true,
                gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_9,
                storageController = "ide",
                nicModel = "rtl8139",
                audioDevice = "AC97",
                usbController = "piix3-usb-uhci",
                hidDeviceMode = "USB_TABLET_KBD",
                hyperVEnlightenments = false,
                noHpetOnX86 = true,
                virtioRngEnabled = false,
                virtioBalloonEnabled = false,
                tpm2Enabled = false,
                displayResolution = "1024x768",
                inlineDiskNameHint = "winxp_x64_root",
                recommendedVmName = if (isServer2003) "Windows Server 2003 x64" else "Windows XP Professional x64",
                hardwareSummary = "x86_64 • core2duo • SeaBIOS • IDE (i440FX PC) • VMVGA vgpu=9 • RTL8139 • AC97 • 2 GB RAM",
                legacyXpAcpiMode = true
            )
        }

        // 2. Windows XP 32-bit (i386) / Windows 2000
        val hasWin51X86Files = rootEntries.contains("I386") && !rootEntries.contains("SOURCES") && (
            rootEntries.any { it.startsWith("WIN51") || it.startsWith("WIN50") } || hasMicrosoftPub
            )
        if (hasWin51X86Files || hasXpNameHints || fileAndVol.contains("win2000") || fileAndVol.contains("win 2000") || fileAndVol.contains("win98")) {
            val is98 = fileAndVol.contains("win98") || fileAndVol.contains("windows 98")
            val is2000 = fileAndVol.contains("2000")
            val title = when {
                is98 -> "Windows 98 SE (i386)"
                is2000 -> "Windows 2000 Professional (i386)"
                else -> "Windows XP 32-bit (i386)"
            }
            return IsoOsDetectionResult(
                osId = if (is98) "WIN98_X86" else "WINXP_X86",
                displayTitle = title,
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_I386,
                recommendedTheme = OsVisualTheme.WINDOWS_11_FLUENT,
                volumeId = volumeId,
                detectionSource = buildReason(if (hasWin51X86Files) "ISO Root (/I386 + WIN51)" else "Volume/Name", volumeId, efiBootFiles),
                recommendedCores = if (is98) 1 else 2,
                recommendedRamMb = if (is98) 512 else 1024,
                recommendedDiskSizeGb = if (is98) 8 else 16,
                bootloaderMode = if (is98) "SEABIOS_CLASSIC_128K" else "SEABIOS_LEGACY",
                cpuModel = if (is98) "pentium3" else "core2duo",
                vgaCard = "std",
                enable3dAcceleration = false,
                gpuAccelMode = "VIRTIO_2D",
                storageController = "ide",
                nicModel = "rtl8139",
                audioDevice = if (is98) "sb16" else "AC97",
                usbController = "piix3-usb-uhci",
                hidDeviceMode = if (is98) "PS2_LEGACY" else "USB_TABLET_KBD",
                hyperVEnlightenments = false,
                noHpetOnX86 = true,
                virtioRngEnabled = false,
                virtioBalloonEnabled = false,
                displayResolution = "1024x768",
                inlineDiskNameHint = if (is98) "win98_root" else "winxp_x86_root",
                recommendedVmName = title,
                hardwareSummary = "i386 • ${if (is98) "pentium3" else "core2duo"} • SeaBIOS • IDE • Std VGA • RTL8139 • ${if (is98) "SB16" else "AC97"}",
                legacyXpAcpiMode = true
            )
        }

        // 3. ReactOS & FreeDOS & KolibriOS
        if (rootEntries.contains("REACTOS") || fileAndVol.contains("reactos")) {
            return IsoOsDetectionResult(
                osId = "REACTOS_X86",
                displayTitle = "ReactOS Windows NT Compatible (i386)",
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_I386,
                recommendedTheme = OsVisualTheme.WINDOWS_11_FLUENT,
                volumeId = volumeId,
                detectionSource = buildReason(if (rootEntries.contains("REACTOS")) "ISO Root (/REACTOS)" else "Volume/Name", volumeId, efiBootFiles),
                recommendedCores = 2,
                recommendedRamMb = 1024,
                recommendedDiskSizeGb = 16,
                bootloaderMode = "SEABIOS_LEGACY",
                cpuModel = "AUTO_FAST",
                vgaCard = "std",
                storageController = "ide",
                nicModel = "pcnet",
                audioDevice = "AC97",
                usbController = "piix3-usb-uhci",
                hidDeviceMode = "USB_TABLET_KBD",
                hyperVEnlightenments = false,
                virtioRngEnabled = false,
                displayResolution = "1024x768",
                inlineDiskNameHint = "reactos_root",
                recommendedVmName = "ReactOS Desktop (i386)",
                hardwareSummary = "i386 • SeaBIOS • IDE • Std VGA • PCnet • AC97 • 1 GB RAM"
            )
        }
        if (rootEntries.contains("FDOS") || rootEntries.contains("FREEDOS") || fileAndVol.contains("freedos") || fileAndVol.contains("fd13")) {
            return IsoOsDetectionResult(
                osId = "FREEDOS_X86",
                displayTitle = "FreeDOS / MS-DOS (i386 Retro)",
                osFamily = "Other",
                architecture = QemuCommandBuilder.ARCH_I386,
                recommendedTheme = OsVisualTheme.SNAPVM_CYBER,
                volumeId = volumeId,
                detectionSource = buildReason("ISO Root/Name", volumeId, efiBootFiles),
                recommendedCores = 1,
                recommendedRamMb = 512,
                recommendedDiskSizeGb = 4,
                bootloaderMode = "SEABIOS_CLASSIC_128K",
                cpuModel = "pentium3",
                vgaCard = "std",
                storageController = "ide",
                nicModel = "pcnet",
                audioDevice = "sb16",
                usbController = "piix3-usb-uhci",
                hidDeviceMode = "PS2_LEGACY",
                hyperVEnlightenments = false,
                virtioRngEnabled = false,
                displayResolution = "1024x768",
                inlineDiskNameHint = "freedos_root",
                recommendedVmName = "FreeDOS 1.3 Retro PC",
                hardwareSummary = "i386 • Pentium III • SeaBIOS 128K • IDE • Std VGA • SoundBlaster 16"
            )
        }
        if (rootEntries.contains("KOLIBRI.IMG") || fileAndVol.contains("kolibri")) {
            return IsoOsDetectionResult(
                osId = "KOLIBRI_I386",
                displayTitle = "KolibriOS Assembly Desktop (i386)",
                osFamily = "Other",
                architecture = QemuCommandBuilder.ARCH_I386,
                recommendedTheme = OsVisualTheme.SNAPVM_CYBER,
                volumeId = volumeId,
                detectionSource = buildReason("KolibriOS ISO", volumeId, efiBootFiles),
                recommendedCores = 1,
                recommendedRamMb = 512,
                recommendedDiskSizeGb = 2,
                bootloaderMode = "SEABIOS_CLASSIC_128K",
                cpuModel = "AUTO_FAST",
                vgaCard = "std",
                storageController = "ide",
                nicModel = "pcnet",
                audioDevice = "AC97",
                usbController = "piix3-usb-uhci",
                hidDeviceMode = "PS2_LEGACY",
                hyperVEnlightenments = false,
                virtioRngEnabled = false,
                displayResolution = "1024x768",
                inlineDiskNameHint = "kolibri_disk",
                recommendedVmName = "KolibriOS Instant GUI",
                hardwareSummary = "i386 • SeaBIOS • IDE • Std VGA • AC97 • 512 MB RAM"
            )
        }

        // 4. Modern Windows (Vista / 7 / 8 / 10 / 11 / Server / WinPE)
        val hasModernWinFiles = rootEntries.contains("SOURCES") || rootEntries.contains("BOOTMGR") || rootEntries.contains("BOOTMGR.EFI")
        val hasWinHints = hasModernWinFiles ||
            hasMicrosoftPub ||
            fileAndVol.contains("win11") || fileAndVol.contains("windows 11") || fileAndVol.contains("windows_11") ||
            fileAndVol.contains("win10") || fileAndVol.contains("windows 10") || fileAndVol.contains("windows_10") ||
            fileAndVol.contains("win7") || fileAndVol.contains("win 7") || fileAndVol.contains("win_7") ||
            fileAndVol.contains("windows 7") || fileAndVol.contains("windows_7") || fileAndVol.contains("windows7") ||
            fileAndVol.contains("win8") || fileAndVol.contains("windows 8") ||
            fileAndVol.contains("vista") ||
            fileAndVol.contains("hbcd") ||
            fileAndVol.contains("winpe") ||
            fileAndVol.contains("server_20") || fileAndVol.contains("server 20") ||
            fileAndVol.contains("cccoma") || fileAndVol.contains("grmcul") || fileAndVol.contains("gsp1rmc")

        if (hasWinHints) {
            val isPe = fileAndVol.contains("hbcd") || fileAndVol.contains("winpe") || fileAndVol.contains("hiren")
            val isWin7OrVista = fileAndVol.contains("win7") || fileAndVol.contains("win 7") || fileAndVol.contains("win_7") ||
                fileAndVol.contains("windows 7") || fileAndVol.contains("windows_7") || fileAndVol.contains("windows7") ||
                fileAndVol.contains("grmc") || fileAndVol.contains("gsp1") ||
                fileAndVol.contains("vista") || fileAndVol.contains("2008") ||
                (creationYear != null && creationYear in 2006..2012)
            val isWin11 = fileAndVol.contains("win11") || fileAndVol.contains("windows 11") || fileAndVol.contains("windows_11") ||
                fileAndVol.contains("24h2") || fileAndVol.contains("23h2") ||
                (creationYear != null && creationYear >= 2022 && !fileAndVol.contains("win10") && !fileAndVol.contains("server"))
            val isServer = fileAndVol.contains("server")

            val winArch = when {
                efiArm64 && !efiX64 -> QemuCommandBuilder.ARCH_AARCH64
                hintArm64 && !hintX64 -> QemuCommandBuilder.ARCH_AARCH64
                efiIa32 && !efiX64 -> QemuCommandBuilder.ARCH_I386
                hintI386 -> QemuCommandBuilder.ARCH_I386
                else -> QemuCommandBuilder.ARCH_X86_64
            }

            if (winArch == QemuCommandBuilder.ARCH_AARCH64) {
                val title = if (isWin11) "Windows 11 ARM64" else "Windows 10/11 ARM64"
                return IsoOsDetectionResult(
                    osId = "WIN11_ARM64",
                    displayTitle = title,
                    osFamily = "Windows",
                    architecture = QemuCommandBuilder.ARCH_AARCH64,
                    recommendedTheme = OsVisualTheme.WINDOWS_11_FLUENT,
                    volumeId = volumeId,
                    detectionSource = buildReason("Windows ARM64", volumeId, efiBootFiles),
                    recommendedCores = 4,
                    recommendedRamMb = 3072,
                    recommendedDiskSizeGb = 64,
                    bootloaderMode = "UEFI_EDK2",
                    cpuModel = "SNAPDRAGON_X2_ELITE",
                    vgaCard = "ramfb",
                    enable3dAcceleration = false,
                    gpuAccelMode = "VIRTIO_2D",
                    storageController = "nvme",
                    nicModel = "e1000e",
                    audioDevice = "intel-hda",
                    usbController = "qemu-xhci",
                    hidDeviceMode = "USB_TABLET_KBD",
                    hyperVEnlightenments = false,
                    virtioRngEnabled = true,
                    virtioBalloonEnabled = false,
                    displayResolution = "1280x720",
                    inlineDiskNameHint = "win11_arm64_root",
                    recommendedVmName = "$title (Snapdragon X2)",
                    hardwareSummary = "aarch64 • Snapdragon X2 • UEFI EDK2 • NVMe • RamFB • e1000e • HDA • 3 GB RAM"
                )
            }

            if (isWin7OrVista) {
                val archLabel = if (winArch == QemuCommandBuilder.ARCH_I386) "x86 (32-bit)" else "x64"
                val title = if (fileAndVol.contains("vista")) "Windows Vista $archLabel" else "Windows 7 $archLabel"
                return IsoOsDetectionResult(
                    osId = if (winArch == QemuCommandBuilder.ARCH_I386) "WIN7_X86" else "WIN7_X64",
                    displayTitle = title,
                    osFamily = "Windows",
                    architecture = winArch,
                    recommendedTheme = OsVisualTheme.WINDOWS_11_FLUENT,
                    volumeId = volumeId,
                    detectionSource = buildReason("Windows 7/Vista", volumeId, efiBootFiles),
                    recommendedCores = 4,
                    recommendedRamMb = if (winArch == QemuCommandBuilder.ARCH_I386) 2048 else 3072,
                    recommendedDiskSizeGb = 32,
                    bootloaderMode = "SEABIOS_LEGACY",
                    cpuModel = "AUTO_FAST",
                    vgaCard = "qxl-vga",
                    enable3dAcceleration = true,
                    gpuAccelMode = "AERO_WDDM_3D",
                    storageController = "ahci",
                    nicModel = "e1000",
                    audioDevice = if (winArch == QemuCommandBuilder.ARCH_I386) "intel-hda" else "ich9-intel-hda",
                    usbController = "piix3-usb-uhci",
                    hidDeviceMode = "USB_TABLET_KBD",
                    hyperVEnlightenments = true,
                    noHpetOnX86 = true,
                    virtioRngEnabled = false,
                    virtioBalloonEnabled = false,
                    displayResolution = "1280x720",
                    portForwardRules = "tcp::2222-:22,tcp::8080-:80,tcp::3389-:3389",
                    inlineDiskNameHint = "win7_${archLabel.replace(" ", "_").lowercase()}_root",
                    recommendedVmName = title,
                    hardwareSummary = "$winArch • SeaBIOS • SATA AHCI • QXL 128MB • RDP 3389 Aero • USB UHCI • e1000 • HDA"
                )
            }

            if (isPe) {
                return IsoOsDetectionResult(
                    osId = "WINPE_X64",
                    displayTitle = "Windows PE / Hiren's BootCD PE x64",
                    osFamily = "Windows",
                    architecture = winArch,
                    recommendedTheme = OsVisualTheme.WINDOWS_11_FLUENT,
                    volumeId = volumeId,
                    detectionSource = buildReason("WinPE Live", volumeId, efiBootFiles),
                    recommendedCores = 4,
                    recommendedRamMb = 3072,
                    recommendedDiskSizeGb = 16,
                    bootloaderMode = "UEFI_EDK2",
                    cpuModel = "AUTO_FAST",
                    vgaCard = "std",
                    storageController = "ahci",
                    nicModel = "e1000e",
                    audioDevice = "intel-hda",
                    usbController = "qemu-xhci",
                    hidDeviceMode = "USB_TABLET_KBD",
                    hyperVEnlightenments = true,
                    displayResolution = "1280x720",
                    inlineDiskNameHint = "winpe_scratch",
                    recommendedVmName = "Windows PE Live Desktop",
                    hardwareSummary = "$winArch • UEFI EDK2 • AHCI • Std VGA • e1000e • xHCI • HDA"
                )
            }

            val modernTitle = when {
                isServer -> "Windows Server x64"
                isWin11 -> "Windows 11 x64"
                else -> "Windows 10 / Modern Windows x64"
            }
            return IsoOsDetectionResult(
                osId = if (isWin11) "WIN11_X64" else "WIN10_X64",
                displayTitle = modernTitle,
                osFamily = "Windows",
                architecture = winArch,
                recommendedTheme = OsVisualTheme.WINDOWS_11_FLUENT,
                volumeId = volumeId,
                detectionSource = buildReason("Modern Windows", volumeId, efiBootFiles),
                recommendedCores = 4,
                recommendedRamMb = if (winArch == QemuCommandBuilder.ARCH_I386) 2048 else 3072,
                recommendedDiskSizeGb = 64,
                bootloaderMode = "UEFI_EDK2",
                cpuModel = "AUTO_FAST",
                vgaCard = if (winArch == QemuCommandBuilder.ARCH_X86_64) {
                    QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK
                } else {
                    "virtio-vga"
                },
                enable3dAcceleration = winArch == QemuCommandBuilder.ARCH_X86_64,
                gpuAccelMode = if (winArch == QemuCommandBuilder.ARCH_X86_64) {
                    QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_10
                } else {
                    "VIRTIO_2D"
                },
                storageController = if (winArch == QemuCommandBuilder.ARCH_I386) "ahci" else "nvme",
                nicModel = "e1000e",
                audioDevice = "intel-hda",
                usbController = "qemu-xhci",
                hidDeviceMode = "USB_TABLET_KBD",
                hyperVEnlightenments = true,
                tpm2Enabled = isWin11,
                displayResolution = "1280x720",
                inlineDiskNameHint = if (isWin11) "win11_x64_root" else "win10_x64_root",
                recommendedVmName = modernTitle,
                hardwareSummary = "$winArch • UEFI EDK2 • ${if (winArch == QemuCommandBuilder.ARCH_I386) "AHCI • VirtIO-VGA" else "NVMe • VMVGA vgpu=10"} • e1000e • xHCI • HDA"
            )
        }

        // 5. macOS / OpenCore
        if (combined.contains("opencore") || combined.contains("darwin") || combined.contains("macos")) {
            return IsoOsDetectionResult(
                osId = "MACOS_OPENCORE_X64",
                displayTitle = "macOS Darwin (OpenCore EFI)",
                osFamily = "macOS",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                recommendedTheme = OsVisualTheme.MACOS_AQUA,
                volumeId = volumeId,
                detectionSource = buildReason("macOS/OpenCore", volumeId, efiBootFiles),
                recommendedCores = 4,
                recommendedRamMb = 3072,
                recommendedDiskSizeGb = 64,
                bootloaderMode = "OPENCORE_EFI",
                cpuModel = "AUTO_FAST",
                vgaCard = "vmware-svga",
                storageController = "ahci",
                nicModel = "e1000e",
                audioDevice = "intel-hda",
                usbController = "nec-usb-xhci",
                hidDeviceMode = "USB_TABLET_KBD",
                hyperVEnlightenments = false,
                displayResolution = "1280x720",
                inlineDiskNameHint = "macos_root",
                recommendedVmName = "macOS Darwin OpenCore",
                hardwareSummary = "x86_64 • OpenCore EFI • AHCI • VMware SVGA • e1000e • NEC xHCI • HDA"
            )
        }

        // 6. Haiku OS & FreeBSD
        if (rootEntries.contains("HAIKU") || rootEntries.contains("BEOS") || combined.contains("haiku")) {
            val arch = if (hintI386) QemuCommandBuilder.ARCH_I386 else QemuCommandBuilder.ARCH_X86_64
            return IsoOsDetectionResult(
                osId = "HAIKU_OS",
                displayTitle = "Haiku OS Desktop ($arch)",
                osFamily = "Other",
                architecture = arch,
                recommendedTheme = OsVisualTheme.SNAPVM_CYBER,
                volumeId = volumeId,
                detectionSource = buildReason("Haiku ISO", volumeId, efiBootFiles),
                recommendedCores = 4,
                recommendedRamMb = 2048,
                recommendedDiskSizeGb = 16,
                bootloaderMode = "SEABIOS_LEGACY",
                cpuModel = "AUTO_FAST",
                vgaCard = "std",
                storageController = "ahci",
                nicModel = "e1000",
                audioDevice = "intel-hda",
                usbController = "qemu-xhci",
                hidDeviceMode = "USB_TABLET_KBD",
                hyperVEnlightenments = false,
                displayResolution = "1280x720",
                inlineDiskNameHint = "haiku_root",
                recommendedVmName = "Haiku Desktop ($arch)",
                hardwareSummary = "$arch • SeaBIOS • AHCI • Std VGA • e1000 • HDA"
            )
        }
        if (combined.contains("freebsd")) {
            val arch = when {
                efiArm64 || hintArm64 -> QemuCommandBuilder.ARCH_AARCH64
                hintI386 -> QemuCommandBuilder.ARCH_I386
                else -> QemuCommandBuilder.ARCH_X86_64
            }
            return IsoOsDetectionResult(
                osId = "FREEBSD_$arch",
                displayTitle = "FreeBSD ($arch)",
                osFamily = "Other",
                architecture = arch,
                recommendedTheme = OsVisualTheme.SNAPVM_CYBER,
                volumeId = volumeId,
                detectionSource = buildReason("FreeBSD", volumeId, efiBootFiles),
                recommendedCores = 4,
                recommendedRamMb = 2048,
                recommendedDiskSizeGb = 24,
                bootloaderMode = if (arch == QemuCommandBuilder.ARCH_I386) "SEABIOS_LEGACY" else "UEFI_EDK2",
                cpuModel = if (arch == QemuCommandBuilder.ARCH_AARCH64) "cortex-a76" else "AUTO_FAST",
                vgaCard = if (arch == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-pci" else "std",
                storageController = if (arch == QemuCommandBuilder.ARCH_AARCH64) "virtio-blk" else "ahci",
                nicModel = "e1000e",
                audioDevice = "ich9-intel-hda",
                usbController = "qemu-xhci",
                hidDeviceMode = "USB_TABLET_KBD",
                hyperVEnlightenments = false,
                displayResolution = "1280x720",
                inlineDiskNameHint = "freebsd_root",
                recommendedVmName = "FreeBSD ($arch)",
                hardwareSummary = "$arch • ${if (arch == QemuCommandBuilder.ARCH_I386) "SeaBIOS" else "UEFI"} • e1000e • ICH9 HDA"
            )
        }

        // 7. TinyCore / Slax / Puppy / Kali / Ubuntu / Mint / Zorin / Fedora / Debian / Alpine / Generic Linux
        val detectedLinuxArch = when {
            efiArm64 && !efiX64 -> QemuCommandBuilder.ARCH_AARCH64
            hintArm64 && !hintX64 -> QemuCommandBuilder.ARCH_AARCH64
            efiIa32 && !efiX64 -> QemuCommandBuilder.ARCH_I386
            hintI386 -> QemuCommandBuilder.ARCH_I386
            else -> QemuCommandBuilder.ARCH_X86_64
        }

        val isTinyCore = rootEntries.contains("CDE") || combined.contains("tinycore")
        val isSlax = rootEntries.contains("SLAX") || combined.contains("slax")
        val isPuppy = combined.contains("puppy") || combined.contains("bookwormpup")
        val isAlpine = combined.contains("alpine")
        val isKali = combined.contains("kali")
        val isUbuntu = combined.contains("ubuntu") || combined.contains("xubuntu") || combined.contains("lubuntu") || combined.contains("kubuntu")
        val isMint = combined.contains("mint")
        val isZorin = combined.contains("zorin")
        val isFedora = combined.contains("fedora")
        val isDebian = combined.contains("debian")
        val isAlmaOrRocky = combined.contains("almalinux") || combined.contains("rocky")
        val isGparted = combined.contains("gparted")
        val hasLinuxIsoMarkers = rootEntries.contains("CASPER") ||
            rootEntries.contains("LIVE") ||
            rootEntries.contains("ISOLINUX") ||
            rootEntries.contains(".DISK") ||
            efiBootFiles.isNotEmpty() ||
            isTinyCore || isSlax || isPuppy || isAlpine || isKali ||
            isUbuntu || isMint || isZorin || isFedora || isDebian || isAlmaOrRocky || isGparted

        if (hasLinuxIsoMarkers) {
            val distroName = when {
                isTinyCore -> "TinyCore Linux"
                isSlax -> "Slax Linux"
                isPuppy -> "Puppy Linux"
                isAlpine -> "Alpine Linux"
                isKali -> "Kali Linux"
                isMint -> "Linux Mint"
                isZorin -> "Zorin OS"
                isUbuntu -> "Ubuntu Linux"
                isFedora -> "Fedora Linux"
                isAlmaOrRocky -> if (combined.contains("rocky")) "Rocky Linux" else "AlmaLinux"
                isGparted -> "GParted Live"
                isDebian -> "Debian Linux"
                else -> "Linux OS"
            }
            val theme = when {
                isKali -> OsVisualTheme.KALI_MATRIX
                isUbuntu || isMint -> OsVisualTheme.UBUNTU_YARU
                else -> OsVisualTheme.SNAPVM_CYBER
            }
            val isArm64 = detectedLinuxArch == QemuCommandBuilder.ARCH_AARCH64
            val isLightMini = isTinyCore || isSlax || isPuppy || isAlpine || isGparted
            val vga = when {
                isArm64 -> "virtio-gpu-pci"
                isTinyCore || isSlax || isPuppy || isGparted -> "std"
                else -> "virtio-vga"
            }
            val bootMode = when {
                isArm64 -> "UEFI_EDK2"
                isTinyCore || isSlax || isPuppy || isGparted -> "SEABIOS_LEGACY"
                efiX64 -> "UEFI_EDK2"
                else -> "SEABIOS_LEGACY"
            }
            val storage = when {
                isTinyCore -> "ide"
                isArm64 -> "virtio-blk"
                else -> "virtio-blk"
            }
            val nic = if (isTinyCore) "e1000" else "virtio-net-pci"
            val sound = when {
                isAlpine || isGparted -> "none"
                isArm64 -> "virtio-sound-pci"
                else -> "intel-hda"
            }
            val ramMb = when {
                isTinyCore || isAlpine -> 1024
                isSlax || isPuppy || isGparted -> 1536
                else -> 3072
            }
            val diskGb = if (isLightMini) 16 else 32
            return IsoOsDetectionResult(
                osId = "${distroName.uppercase().replace(" ", "_")}_$detectedLinuxArch",
                displayTitle = "$distroName ($detectedLinuxArch)",
                osFamily = "Linux",
                architecture = detectedLinuxArch,
                recommendedTheme = theme,
                volumeId = volumeId,
                detectionSource = buildReason(if (diskInfoText.isNotBlank()) ".disk/info" else "Linux ISO", volumeId, efiBootFiles),
                recommendedCores = if (isLightMini) 2 else 4,
                recommendedRamMb = ramMb,
                recommendedDiskSizeGb = diskGb,
                bootloaderMode = bootMode,
                cpuModel = if (isArm64) "cortex-a76" else "AUTO_FAST",
                vgaCard = vga,
                enable3dAcceleration = false,
                gpuAccelMode = "VIRTIO_2D",
                storageController = storage,
                nicModel = nic,
                audioDevice = sound,
                usbController = if (isArm64) "none" else "qemu-xhci",
                hidDeviceMode = if (isArm64) "VIRTIO_ONLY" else "USB_TABLET_KBD",
                hyperVEnlightenments = false,
                virtioRngEnabled = true,
                virtioBalloonEnabled = false,
                displayResolution = if (isTinyCore) "1024x768" else "1280x720",
                inlineDiskNameHint = "${distroName.lowercase().replace(" ", "_")}_$detectedLinuxArch",
                recommendedVmName = "$distroName ($detectedLinuxArch)",
                hardwareSummary = "$detectedLinuxArch • ${if (bootMode == "UEFI_EDK2") "UEFI EDK2" else "SeaBIOS"} • $storage • $vga • $nic"
            )
        }

        // 8. Generic Fallback (respects explicit arch if found in filename/volumeId/EFI)
        val genericArch = when {
            efiArm64 || hintArm64 -> QemuCommandBuilder.ARCH_AARCH64
            hintI386 -> QemuCommandBuilder.ARCH_I386
            else -> QemuCommandBuilder.ARCH_X86_64
        }
        return IsoOsDetectionResult(
            osId = "GENERIC_ISO_$genericArch",
            displayTitle = "Bootable ISO Image ($genericArch)",
            osFamily = "Other",
            architecture = genericArch,
            recommendedTheme = OsVisualTheme.SNAPVM_CYBER,
            volumeId = volumeId,
            detectionSource = buildReason("Generic ISO", volumeId, efiBootFiles),
            recommendedCores = 4,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 32,
            bootloaderMode = if (genericArch == QemuCommandBuilder.ARCH_AARCH64 || efiX64) "UEFI_EDK2" else "SEABIOS_LEGACY",
            cpuModel = if (genericArch == QemuCommandBuilder.ARCH_AARCH64) "cortex-a76" else "AUTO_FAST",
            vgaCard = if (genericArch == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-pci" else "std",
            storageController = if (genericArch == QemuCommandBuilder.ARCH_AARCH64) "virtio-blk" else "ahci",
            nicModel = if (genericArch == QemuCommandBuilder.ARCH_AARCH64) "virtio-net-pci" else "e1000",
            audioDevice = "intel-hda",
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            hyperVEnlightenments = false,
            displayResolution = "1280x720",
            inlineDiskNameHint = "vm_root_disk",
            recommendedVmName = displayName.substringBeforeLast('.').ifBlank { "Bootable ISO VM" },
            hardwareSummary = "$genericArch • ${if (genericArch == QemuCommandBuilder.ARCH_AARCH64 || efiX64) "UEFI EDK2" else "SeaBIOS"} • Standard Compatible Hardware"
        )
    }

    private fun buildReason(prefix: String, volumeId: String, efiFiles: Set<String>): String {
        val parts = mutableListOf(prefix)
        if (volumeId.isNotBlank()) parts.add("Vol: $volumeId")
        if (efiFiles.isNotEmpty()) parts.add("EFI: ${efiFiles.joinToString("/")}")
        return parts.joinToString(" • ")
    }
}
