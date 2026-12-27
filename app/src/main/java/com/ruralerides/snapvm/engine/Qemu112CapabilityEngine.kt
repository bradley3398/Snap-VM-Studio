package com.ruralerides.snapvm.engine

/**
 * SnapVM Studio v79 — QEMU 11.2.0 Readiness, Capability Probe & Feature Filter Engine.
 *
 * Parses `--version`, `-accel help`, `-audiodev help`, and `-device help` output so
 * both full custom-built QEMU 11.2.0 binaries and fallback binaries boot cleanly
 * without unsupported-flag crashes. Accounts for upstream QEMU 11.2.0 dropping
 * 32-bit ARM/i386 EDK2 firmware by keeping 64-bit SnapUEFI and SeaBIOS fallback.
 */
object Qemu112CapabilityEngine {

    const val TARGET_QEMU_VERSION = "11.2.0"
    const val TARGET_QEMU_TAG = "v11.2.0"
    const val RELEASE_BASE_URL =
        "https://github.com/bradley3398/Snap-VM-Studio/releases/download/qemu-11.2.0-android"

    data class QemuBinaryArtifact(
        val abi: String,
        val archiveName: String,
        val downloadUrl: String,
        val includedBinaries: List<String>,
        val pageSizeAlignedBytes: Int = 16384
    )

    val BINARY_CATALOG: List<QemuBinaryArtifact> = listOf(
        QemuBinaryArtifact(
            abi = "arm64-v8a",
            archiveName = "snapvm-qemu-11.2.0-arm64-v8a-16kb.tar.zst",
            downloadUrl = "$RELEASE_BASE_URL/snapvm-qemu-11.2.0-arm64-v8a-16kb.tar.zst",
            includedBinaries = listOf("libqemu-system-aarch64.so", "libqemu-system-x86_64.so", "libqemu-img.so")
        ),
        QemuBinaryArtifact(
            abi = "x86_64",
            archiveName = "snapvm-qemu-11.2.0-x86_64-16kb.tar.zst",
            downloadUrl = "$RELEASE_BASE_URL/snapvm-qemu-11.2.0-x86_64-16kb.tar.zst",
            includedBinaries = listOf("libqemu-system-x86_64.so", "libqemu-system-aarch64.so", "libqemu-img.so")
        )
    )

    data class ParsedQemuVersion(
        val rawLine: String,
        val major: Int,
        val minor: Int,
        val patch: Int
    ) {
        val formatted: String get() = "$major.$minor.$patch"
        val isAtLeast11_2: Boolean get() = major > 11 || (major == 11 && minor >= 2)
        val isAtLeast11_0: Boolean get() = major >= 11
        val dropped32BitEdk2: Boolean get() = isAtLeast11_2
    }

    data class QemuProbeSnapshot(
        val version: ParsedQemuVersion?,
        val accelerators: Set<String>,
        val audioBackends: Set<String>,
        val devices: Set<String>,
        val supportsZstdCompression: Boolean = false
    ) {
        val supportsVirtioSound: Boolean get() = "virtio-sound-pci" in devices || "virtio-sound-device" in devices
        val supportsVirtioGpu: Boolean get() = "virtio-gpu-pci" in devices || "virtio-gpu-gl-pci" in devices || "virtio-gpu-device" in devices
        val supportsVirtio9p: Boolean get() = "virtio-9p-pci" in devices || "virtio-9p-device" in devices
        val supportsUsbRedir: Boolean get() = "usb-redir" in devices
        val supportsPulseAudio: Boolean get() = "pa" in audioBackends
        val supportsTcg: Boolean get() = accelerators.isEmpty() || "tcg" in accelerators
        val supportsKvm: Boolean get() = "kvm" in accelerators
        val supportsVirtioBlkFua: Boolean get() = version?.isAtLeast11_2 == true
        val supportsUiInfoHints: Boolean get() = version?.isAtLeast11_0 == true
        val supportsVmvga: Boolean get() = "vmvga" in devices
        val supports3dfx: Boolean get() = "3dfx" in devices || "voodoo" in devices
    }

    fun parseVersionOutput(output: String): ParsedQemuVersion? {
        val line = output.lineSequence().firstOrNull { it.contains("version", ignoreCase = true) }
            ?: output.lineSequence().firstOrNull { it.isNotBlank() }
            ?: return null
        val match = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""").find(line) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: 0
        val patch = match.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
        return ParsedQemuVersion(rawLine = line.trim(), major = major, minor = minor, patch = patch)
    }

    fun parseListHelpOutput(output: String): Set<String> {
        val results = linkedSetOf<String>()
        val quotedNameRegex = Regex("""name\s+"([^"]+)"""")
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.endsWith(":")) {
                return@forEach
            }
            val quoted = quotedNameRegex.find(line)?.groupValues?.getOrNull(1)
            if (quoted != null) {
                results.add(quoted.lowercase())
                return@forEach
            }
            if (line.startsWith("Available", ignoreCase = true) ||
                line.startsWith("Accelerators", ignoreCase = true) ||
                line.startsWith("name ", ignoreCase = true)
            ) {
                return@forEach
            }
            val token = line.substringBefore(' ').substringBefore(',').trim()
            if (token.isNotEmpty() && token.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }) {
                results.add(token.lowercase())
            }
        }
        return results
    }

    fun buildProbeSnapshot(
        versionOutput: String,
        accelHelpOutput: String,
        audiodevHelpOutput: String,
        deviceHelpOutput: String,
        supportsZstdCompression: Boolean = false
    ): QemuProbeSnapshot = QemuProbeSnapshot(
        version = parseVersionOutput(versionOutput),
        accelerators = parseListHelpOutput(accelHelpOutput),
        audioBackends = parseListHelpOutput(audiodevHelpOutput),
        devices = parseListHelpOutput(deviceHelpOutput),
        supportsZstdCompression = supportsZstdCompression
    )

    /**
     * Filters optional QEMU 11.2.0 optimization flags safely against probed capabilities
     * so older or trimmed fallback binaries never crash with "invalid option".
     */
    fun buildSafeOptimizationFlags(
        probe: QemuProbeSnapshot,
        enablePulseAudio: Boolean = true,
        enableVirtio9p: Boolean = true,
        enableUsbRedir: Boolean = false,
        preferFuaWriteBarrier: Boolean = true
    ): List<String> = buildList {
        if (probe.supportsVirtioBlkFua && preferFuaWriteBarrier) {
            add("fua=on")
        }
        if (enablePulseAudio && probe.supportsPulseAudio) {
            add("-audiodev")
            add("pa,id=snap_audio,out.latency=60000")
        }
        if (probe.supportsVirtioSound) {
            add("-device")
            add("virtio-sound-pci,audiodev=snap_audio")
        }
        if (enableVirtio9p && probe.supportsVirtio9p) {
            add("-fsdev")
            add("local,id=snapshare,path=.,security_model=mapped-xattr")
        }
        if (enableUsbRedir && probe.supportsUsbRedir) {
            add("-device")
            add("usb-redir,chardev=usbredirchardev1")
        }
    }

    /**
     * Upstream QEMU 11.2.0 drops 32-bit ARM and i386 EDK2 firmware images.
     * Keep 64-bit SnapUEFI for arm64/x86_64 and route 32-bit guests cleanly to SeaBIOS / legacy boot.
     */
    fun resolveFirmwareRecommendation(
        architecture: String,
        probe: QemuProbeSnapshot?
    ): String {
        val arch = architecture.trim().lowercase()
        val dropped32 = probe?.version?.dropped32BitEdk2 ?: true
        return when {
            arch == "i386" || arch == "arm" || arch == "armv7" ->
                if (dropped32) "seabios_legacy" else "edk2_32bit"
            arch == "aarch64" -> "snapuefi_aa64"
            arch == "x86_64" -> "snapuefi_x64"
            else -> "seabios_legacy"
        }
    }

    fun catalogEntryForAbi(abi: String): QemuBinaryArtifact =
        BINARY_CATALOG.firstOrNull { it.abi.equals(abi.trim(), ignoreCase = true) }
            ?: BINARY_CATALOG.first()
}
