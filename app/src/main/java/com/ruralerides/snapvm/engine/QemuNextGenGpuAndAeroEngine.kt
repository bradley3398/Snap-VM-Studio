package com.ruralerides.snapvm.engine

import android.content.ComponentCallbacks2
import android.content.Context
import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Next-Generation QEMU GPU, Windows 7/Vista Aero (`qemu-vmvga` + `dxvk-native`),
 * Retro 3D (`qemu-3dfx` / `SoftGPU`), Guest Snappiness Tune, and AVF `HYPRWIN1` / LMK
 * Balloon engine for SnapVM Studio.
 *
 * Strictly zero proprietary Microsoft or VMware binaries are bundled — all guest helpers
 * are pure open-source command scripts and driver-version guidance packaged into ISO-9660.
 */
object QemuNextGenGpuAndAeroEngine {

    const val CARD_VMVGA_AERO_DXVK = "vmvga-aero-dxvk"
    const val CARD_RETRO_3DFX_SOFTGPU = "retro-3dfx-softgpu"
    const val VMVGA_QEMU_X86_64_BINARY = "libqemu-system-x86_64-vmvga.so"

    const val VMVGA_VGPU_MODE_AUTO = "AERO_WDDM_3D"
    const val VMVGA_VGPU_MODE_9 = "AERO_VGPU9"
    const val VMVGA_VGPU_MODE_10 = "AERO_VGPU10"
    const val VMVGA_VGPU_MODE_11 = "AERO_VGPU11"

    /** Matches QubeVM's `vmvga`, `vmvga (9.0c)`, `vmvga (10)`, `vmvga (11)` VGPU presets. */
    val VMVGA_VGPU_OPTIONS: List<Pair<String, String>> = listOf(
        VMVGA_VGPU_MODE_AUTO to "Auto",
        VMVGA_VGPU_MODE_9 to "vmvga (9.0c)",
        VMVGA_VGPU_MODE_10 to "vmvga (10)",
        VMVGA_VGPU_MODE_11 to "vmvga (11)"
    )

    fun isExplicitVgpuOverride(gpuAccelMode: String): Boolean =
        gpuAccelMode == VMVGA_VGPU_MODE_9 ||
            gpuAccelMode == VMVGA_VGPU_MODE_10 ||
            gpuAccelMode == VMVGA_VGPU_MODE_11

    fun resolveVgpuGeneration(vm: VirtualMachineEntity): Int = when (vm.gpuAccelMode) {
        VMVGA_VGPU_MODE_9 -> 9
        VMVGA_VGPU_MODE_10 -> 10
        VMVGA_VGPU_MODE_11 -> 11
        else -> {
            val hintLower = "${vm.name} ${vm.primaryImageName}".lowercase()
            val isWin10Or11 = hintLower.contains("win10") || hintLower.contains("windows 10") ||
                hintLower.contains("win11") || hintLower.contains("windows 11")
            if (isWin10Or11) 10 else 9
        }
    }

    fun formatVmGpuDisplayLabel(vm: VirtualMachineEntity): String = when (vm.vgaCard) {
        CARD_VMVGA_AERO_DXVK -> {
            val vgpu = resolveVgpuGeneration(vm)
            val dxvkSuffix = if (vm.gpuAccelMode == VMVGA_VGPU_MODE_AUTO || isExplicitVgpuOverride(vm.gpuAccelMode)) {
                " • DXVK"
            } else {
                ""
            }
            "vmvga.vgpu=$vgpu$dxvkSuffix"
        }
        else -> "${vm.vgaCard}${if (vm.enable3dAcceleration) " 3D" else ""}"
    }

    fun formatVmSpecSummary(vm: VirtualMachineEntity): String =
        "${vm.cpuCores} vCPU • ${vm.ramLimitMb} MB • ${formatVmGpuDisplayLabel(vm)}"

    /** Valid power-of-two VRAM (`vgamem_mb`) sizes matching QEMU, libvirt, and QubeVM conventions. */
    val VRAM_SIZE_OPTIONS: List<Pair<Int, String>> = listOf(
        0 to "Auto",
        16 to "16 MB",
        32 to "32 MB",
        64 to "64 MB",
        128 to "128 MB",
        256 to "256 MB",
        512 to "512 MB"
    )

    private val VALID_POWER_OF_TWO_VRAM_MB = listOf(16, 32, 64, 128, 256, 512)

    fun normalizeVramMb(requestedMb: Int): Int {
        if (requestedMb <= 0) return 0
        return VALID_POWER_OF_TWO_VRAM_MB.minByOrNull { kotlin.math.abs(it - requestedMb) } ?: 128
    }

    fun vramSizeAppliesToCard(vgaCard: String): Boolean = vgaCard in setOf(
        CARD_VMVGA_AERO_DXVK,
        "vmware-svga",
        "vmware-svga-3d",
        "win7-aero-svga3d",
        "qxl-vga",
        "qxl",
        "intel-hd-graphics",
        "intel-gvt-vgpu",
        "std"
    )

    /**
     * Maximum safe 32-bit PCI BAR1 `vgamem_mb` for `vmvga` (`qemus/qemu-vmvga`).
     * `vmware_vga.c` registers BAR1 as a 32-bit prefetchable PCI BAR (`VMSVGA_DEFAULT_VRAM_SIZE=32`)
     * and ALWAYS adds `VMSVGA_SURFACE_MEMORY_SIZE` (512 MiB) on top of `vgamem_mb` for 3D surfaces.
     * Passing `vgamem_mb=512` on a 3–4 GB `-M pc` Windows 7 guest crowds the 32-bit PCI hole
     * (`0xC0000000..0xFE000000`) and can break Win7 `vm3d` WDDM scanout mapping (`nonZero=0`).
     * Capping BAR1 at 256 MB (Auto = 128 MB) still provides 640–768 MB total SVGA memory safely.
     */
    const val VMVGA_MAX_SAFE_BAR1_VRAM_MB = 256
    const val VMVGA_MAX_Q35_MODERN_VRAM_MB = 512

    fun resolveEffectiveVramMb(
        vgaCard: String,
        requestedVramMb: Int,
        isAero3dActive: Boolean,
        vgpuGeneration: Int = 9
    ): Int {
        val normalized = normalizeVramMb(requestedVramMb)
        if (normalized > 0) {
            return if (vgaCard == CARD_VMVGA_AERO_DXVK) {
                val cap = if (vgpuGeneration >= 10) VMVGA_MAX_Q35_MODERN_VRAM_MB else VMVGA_MAX_SAFE_BAR1_VRAM_MB
                normalized.coerceAtMost(cap)
            } else {
                normalized
            }
        }
        return when (vgaCard) {
            CARD_VMVGA_AERO_DXVK -> if (vgpuGeneration >= 10) 256 else 128
            "vmware-svga-3d", "win7-aero-svga3d" -> 128
            "vmware-svga", "intel-hd-graphics" -> if (isAero3dActive) 128 else 64
            "qxl-vga", "qxl", "intel-gvt-vgpu" -> 64
            else -> 16
        }
    }

    const val VMVGA_BADGE_REQUIRES_PHASE2 = "Requires Phase 2 VMVGA QEMU build"
    const val VMVGA_BADGE_READY = "VMVGA + DXVK-Native Ready"
    const val VMVGA_BADGE_DXVK_MISSING = "VMVGA Ready (Install DXVK-Native for Vulkan)"

    const val DXVK_NATIVE_SUBDIR = "vm_dxvk_native"

    const val UPSTREAM_VMVGA_REPO = "https://github.com/qemus/qemu-vmvga"
    const val UPSTREAM_VMM_REPO = "https://github.com/808x/VMM"
    const val UPSTREAM_GTK_KIT_REPO = "https://github.com/808x/QEMU-GTKKit"
    const val UPSTREAM_DXVK_REPO = "https://github.com/doitsujin/dxvk"
    const val UPSTREAM_DXVK_NATIVE_REPO = "https://github.com/misyltoad/dxvk-native"
    const val KVM_VMWARE_BACKDOOR_PARAM = "options kvm enable_vmware_backdoor=Y"

    /** Reference-only deterministic patch order from `808x/QEMU-GTKKit` (desktop GTK; not applied on headless Android). */
    val GTK_KIT_PATCH_ORDER: List<String> = listOf(
        "gtk-egl",
        "gtk-scanout",
        "virgl-gtk",
        "vmvga-gtk",
        "reims-gtk"
    )

    /** Modern per-backend DXVK Native WSI Meson feature flags (post-Apr 2025 `doitsujin/dxvk`). */
    val DXVK_NATIVE_WSI_FEATURE_OPTIONS: List<String> = listOf(
        "native_sdl2",
        "native_sdl3",
        "native_glfw",
        "native_xcb",
        "native_wayland"
    )

    /** Legacy `misyltoad/dxvk-native` / pre-Apr-2025 `doitsujin/dxvk` Meson WSI option. */
    const val DXVK_NATIVE_LEGACY_WSI_OPTION = "dxvk_native_wsi"

    data class DxvkNativeBundleStatus(
        val hasD3d9So: Boolean,
        val hasD3d11So: Boolean,
        val hasDxgiSo: Boolean,
        val dirPath: String?
    )

    data class VmvgaCompanionAudit(
        val presentSos: List<String>,
        val missingSos: List<String>,
        val hasVmwareVgaBios: Boolean,
        val hasSnapDriversIso: Boolean,
        val qemuHasHeadlessWsi: Boolean,
        val qemuHasCoroSwap: Boolean,
        val qemuHasAAudio: Boolean,
        val dxvkHasHeadlessWsi: Boolean,
        val dxvkHasVulkanFilter: Boolean
    ) {
        val allCompanionFilesPresent: Boolean
            get() = missingSos.isEmpty() && hasVmwareVgaBios && hasSnapDriversIso

        val isPhase2AeroBinaryReady: Boolean
            get() = allCompanionFilesPresent &&
                qemuHasHeadlessWsi &&
                qemuHasCoroSwap &&
                qemuHasAAudio &&
                dxvkHasHeadlessWsi &&
                dxvkHasVulkanFilter

        fun formatSummaryLog(): String {
            val missingTxt = if (missingSos.isEmpty()) "none" else missingSos.joinToString(",")
            val romTxt = "vgabios-vmware.bin=${if (hasVmwareVgaBios) "OK" else "MISSING"}, SnapDrivers.iso=${if (hasSnapDriversIso) "OK" else "MISSING"}"
            val flagsTxt = "HEADLESS=$qemuHasHeadlessWsi, coro=$qemuHasCoroSwap, aaudio=$qemuHasAAudio, dxvkHeadless=$dxvkHasHeadlessWsi, vkFilter=$dxvkHasVulkanFilter"
            return if (isPhase2AeroBinaryReady) {
                "[VMVGA-AUDIT] READY (${presentSos.size}/${REQUIRED_VMVGA_COMPANION_SOS.size} .so OK | $romTxt | $flagsTxt)"
            } else {
                "[VMVGA-AUDIT] INCOMPLETE/PRE-PHASE2 (missing=$missingTxt | $romTxt | $flagsTxt) — rebuild & install Phase 2 VMVGA + DXVK bundle for Windows 7 Aero Glass"
            }
        }
    }

    val REQUIRED_VMVGA_COMPANION_SOS: List<String> = listOf(
        VMVGA_QEMU_X86_64_BINARY,
        "libdxvk_d3d9.so",
        "libdxvk_d3d11.so",
        "libdxvk_dxgi.so",
        "libsnap_display_host.so",
        "libsnap_audio_aaudio.so",
        "libsnap_vulkan_probe.so"
    )

    data class QemuNextGenCapabilityReport(
        val qemuBinaryPath: String,
        val supportsVmvga: Boolean,
        val supportsVirtioVgaGl: Boolean,
        val supportsVirtioGpuRutabaga: Boolean,
        val supports3dfx: Boolean,
        val hasDxvkD3d9So: Boolean,
        val hasDxvkD3d11So: Boolean,
        val dxvkNativeDirPath: String?,
        val vmvgaBadge: String,
        val probedFromLiveBinary: Boolean,
        val hasDxvkDxgiSo: Boolean = false
    ) {
        val isDxvkNativeReady: Boolean get() = hasDxvkD3d9So || hasDxvkD3d11So
        val isFullVmvgaAeroReady: Boolean get() = supportsVmvga && isDxvkNativeReady
    }

    data class VmvgaAeroResolution(
        val useRealVmvgaDevice: Boolean,
        val emittedMachineSuffix: String,
        val emittedDeviceArg: String,
        val recommendedResolution: String,
        val recommendedTbSizeMb: Int,
        val vgpuGeneration: Int,
        val fallbackUsed: Boolean,
        val badge: String,
        val vulkanEnvOverrides: Map<String, String>
    )

    data class AeroDriverGuidanceRow(
        val guestOs: String,
        val driverVersion: String,
        val notes: String
    )

    data class GeneratedAeroHelperIso(
        val isoFile: File,
        val volumeLabel: String,
        val setupCmdText: String,
        val readmeText: String
    )

    /**
     * Modular `HYPRWIN1`-style zero-copy shared-memory bridge protocol specification
     * for host-rendered AVF / pKVM / QEMU GPU frames + 48 kHz stereo audio.
     */
    data class HyprwinShmBridgeSpec(
        val magic: String = "HYPRWIN1",
        val protocolVersion: Int = 1,
        val sharedWindowBytes: Long = 128L * 1024L * 1024L, // 128 MiB window
        val headerBytes: Int = 4096,
        val pixelFormat: String = "BGRA8888",
        val doubleBuffered: Boolean = true,
        val maxWidth: Int = 2560,
        val maxHeight: Int = 1600,
        val audioSampleRateHz: Int = 48_000,
        val audioChannels: Int = 2,
        val audioRingBytes: Int = 512 * 1024, // 512 KiB (~2.7s @ 48kHz stereo S16LE)
        val zeroCopyAhbPreferred: Boolean = true
    ) {
        val singleFrameMaxBytes: Long get() = maxWidth.toLong() * maxHeight.toLong() * 4L
        val frameBufferSlotsOffset: Long get() = headerBytes.toLong()
        val audioRingOffset: Long get() = headerBytes.toLong() + (singleFrameMaxBytes * if (doubleBuffered) 2L else 1L)
        val fitsInSharedWindow: Boolean get() = (audioRingOffset + audioRingBytes) <= sharedWindowBytes
    }

    data class AvfBalloonLmkDecision(
        val shouldInflateBalloon: Boolean,
        val targetGuestRamMb: Int,
        val reclaimMb: Int,
        val reason: String
    )

    private val capabilityCache = ConcurrentHashMap<String, QemuNextGenCapabilityReport>()

    val AERO_DRIVER_MATRIX: List<AeroDriverGuidanceRow> = listOf(
        AeroDriverGuidanceRow(
            guestOs = "Windows 7 / Windows 8 / 8.1 (x86 / x64)",
            driverVersion = "VMware SVGA 3D WDDM 8.17.03 (standalone display driver; Tools ref 11.3.5)",
            notes = "Install standalone display INF via Device Manager ONLY — DO NOT install full VMware Tools."
        ),
        AeroDriverGuidanceRow(
            guestOs = "Windows Vista (x86 / x64)",
            driverVersion = "VMware SVGA 3D WDDM 8.16.01 (standalone display driver; Tools ref 10.3.10)",
            notes = "Best stability for Vista Aero Glass; run SETUP_AERO.CMD after driver install."
        ),
        AeroDriverGuidanceRow(
            guestOs = "Windows 10 / 11 (Experimental VGPU10/11)",
            driverVersion = "VMware SVGA 3D WDDM 9.17.11 (standalone display driver; Tools ref 13.1.5)",
            notes = "Experimental DX11/VGPU10 mode; VirGL/Venus remains primary for Win10/11."
        ),
        AeroDriverGuidanceRow(
            guestOs = "Windows XP (Legacy XPDM 2D/3D)",
            driverVersion = "VMware SVGA II 12.01.08 (standalone display driver; Tools ref 10.0.12)",
            notes = "Standalone XPDM display driver only; avoid full VMware Tools background daemons."
        )
    )

    /**
     * Recommends the snappiest ARM64 CPU model:
     * - KVM / AVF EL2: `host`
     * - Windows 11 ARM64 TCG: `max` (paired with `pauth-impdef=on,sve=off,sme=off,lpa2=off,pmu=off`)
     * - Linux / BSD ARM64 TCG: `neoverse-n1` (clean ARMv8.2 server core without ARMv9 trap overhead)
     */
    fun recommendedArm64TcgCpu(kvmOrAvfActive: Boolean, isWindowsArm64: Boolean): String = when {
        kvmOrAvfActive -> "host"
        isWindowsArm64 -> "max"
        else -> "neoverse-n1"
    }

    /**
     * Computes aggressive snappiness TCG TB-cache sizing for 8 GB+ (512 MiB) and 12 GB+ (1024 MiB)
     * devices while keeping low-RAM devices safe against Android LMKD.
     */
    fun computeSnappyTcgTbSizeMb(totalHostRamMb: Int): Int = when {
        totalHostRamMb >= 12_000 -> 1024
        totalHostRamMb >= 7_600 -> 512
        totalHostRamMb >= 5_120 -> 384
        else -> 256
    }

    fun clearCapabilityCache() {
        capabilityCache.clear()
    }

    /**
     * Inspects `nativeLibraryDir` and `filesDir/vm_dxvk_native/` for Android ARM64 `dxvk-native`
     * shared libraries (`libdxvk_d3d9.so`, `libdxvk_d3d11.so`, `libdxvk_dxgi.so`).
     */
    fun locateDxvkNativeBundle(nativeLibraryDir: String, filesDir: File?): DxvkNativeBundleStatus {
        val candidates = buildList {
            if (filesDir != null) add(File(filesDir, DXVK_NATIVE_SUBDIR))
            if (nativeLibraryDir.isNotBlank()) add(File(nativeLibraryDir))
        }
        var hasD3d9 = false
        var hasD3d11 = false
        var hasDxgi = false
        var foundDir: String? = null
        for (dir in candidates) {
            if (!dir.exists() || !dir.isDirectory) continue
            val d9 = File(dir, "libdxvk_d3d9.so").let { it.exists() && it.length() > 16_384L }
            val d11 = File(dir, "libdxvk_d3d11.so").let { it.exists() && it.length() > 16_384L }
            val dxgi = File(dir, "libdxvk_dxgi.so").let { it.exists() && it.length() > 16_384L }
            if (d9) hasD3d9 = true
            if (d11) hasD3d11 = true
            if (dxgi) hasDxgi = true
            if ((d9 || d11 || dxgi) && foundDir == null) {
                foundDir = dir.absolutePath
            }
        }
        return DxvkNativeBundleStatus(
            hasD3d9So = hasD3d9,
            hasD3d11So = hasD3d11,
            hasDxgiSo = hasDxgi,
            dirPath = foundDir
        )
    }

    /**
     * Backwards-compatible wrapper returning `(hasD3d9, hasD3d11, dirPath)`.
     */
    fun locateDxvkNativeLibs(nativeLibraryDir: String, filesDir: File?): Triple<Boolean, Boolean, String?> {
        val status = locateDxvkNativeBundle(nativeLibraryDir, filesDir)
        return Triple(status.hasD3d9So, status.hasD3d11So, status.dirPath)
    }

    /**
     * Verifies every VMVGA / DXVK-Native / ROM / ISO companion file and checks whether the
     * bundled `.so` binaries include Phase 2 Aero markers (`HEADLESS`, `snapvm_coro_swap`,
     * `audio-aaudio`, `DXVK_WSI_SNAP_HEADLESS`, `SnapVM Vulkan Filter`).
     */
    fun inspectVmvgaCompanionFiles(
        nativeLibraryDir: String,
        qemuShareDir: File?,
        filesDir: File? = null
    ): VmvgaCompanionAudit {
        val nativeDir = File(nativeLibraryDir)
        val dxvkOverrideDir = filesDir?.let { File(it, DXVK_NATIVE_SUBDIR) }
        val present = mutableListOf<String>()
        val missing = mutableListOf<String>()

        fun resolveSo(name: String): File? {
            if (name.startsWith("libdxvk_") && dxvkOverrideDir != null) {
                val overrideFile = File(dxvkOverrideDir, name)
                if (overrideFile.isFile && overrideFile.length() > 16_384L) return overrideFile
            }
            val jniFile = File(nativeDir, name)
            return jniFile.takeIf { it.isFile && it.length() > 16_384L }
        }

        for (soName in REQUIRED_VMVGA_COMPANION_SOS) {
            if (resolveSo(soName) != null) present.add(soName) else missing.add(soName)
        }

        val hasVmwareBios = qemuShareDir?.let { File(it, "vgabios-vmware.bin").let { f -> f.isFile && f.length() > 0L } } ?: false
        val hasSnapDrivers = qemuShareDir?.let { File(it, "SnapDrivers.iso").let { f -> f.isFile && f.length() > 0x8006L } } ?: false

        val qemuVmvgaFile = resolveSo(VMVGA_QEMU_X86_64_BINARY)
        val qemuMarkers = qemuVmvgaFile?.let {
            scanFileForAsciiMarkers(it, listOf("HEADLESS", "snapvm_coro_swap", "audio-aaudio"))
        } ?: emptySet()

        val dxvkFiles = listOf("libdxvk_d3d9.so", "libdxvk_d3d11.so", "libdxvk_dxgi.so")
            .mapNotNull { resolveSo(it) }
        val dxvkHeadlessAll = dxvkFiles.size == 3 && dxvkFiles.all { f ->
            scanFileForAsciiMarkers(f, listOf("DXVK_WSI_SNAP_HEADLESS")).contains("DXVK_WSI_SNAP_HEADLESS")
        }
        val dxvkFilterAll = dxvkFiles.size == 3 && dxvkFiles.all { f ->
            scanFileForAsciiMarkers(f, listOf("SnapVM Vulkan Filter")).contains("SnapVM Vulkan Filter")
        }

        return VmvgaCompanionAudit(
            presentSos = present,
            missingSos = missing,
            hasVmwareVgaBios = hasVmwareBios,
            hasSnapDriversIso = hasSnapDrivers,
            qemuHasHeadlessWsi = qemuMarkers.contains("HEADLESS"),
            qemuHasCoroSwap = qemuMarkers.contains("snapvm_coro_swap"),
            qemuHasAAudio = qemuMarkers.contains("audio-aaudio"),
            dxvkHasHeadlessWsi = dxvkHeadlessAll,
            dxvkHasVulkanFilter = dxvkFilterAll
        )
    }

    private fun scanFileForAsciiMarkers(file: File, markers: List<String>): Set<String> {
        if (!file.isFile || markers.isEmpty()) return emptySet()
        val pending = markers.associateWith { it.toByteArray(Charsets.US_ASCII) }.toMutableMap()
        val found = mutableSetOf<String>()
        val overlap = 128
        val chunkSize = 1024 * 1024
        val buf = ByteArray(overlap + chunkSize)
        var carry = 0
        runCatching {
            file.inputStream().use { input ->
                while (pending.isNotEmpty()) {
                    val read = input.read(buf, carry, chunkSize)
                    if (read <= 0) break
                    val total = carry + read
                    val iter = pending.entries.iterator()
                    while (iter.hasNext()) {
                        val (label, needle) = iter.next()
                        if (containsSubarray(buf, total, needle)) {
                            found.add(label)
                            iter.remove()
                        }
                    }
                    carry = minOf(overlap, total)
                    System.arraycopy(buf, total - carry, buf, 0, carry)
                }
            }
        }
        return found
    }

    private fun containsSubarray(haystack: ByteArray, length: Int, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        val maxStart = length - needle.size
        if (maxStart < 0) return false
        val first = needle[0]
        var i = 0
        while (i <= maxStart) {
            if (haystack[i] == first) {
                var matched = true
                for (j in 1 until needle.size) {
                    if (haystack[i + j] != needle[j]) {
                        matched = false
                        break
                    }
                }
                if (matched) return true
            }
            i++
        }
        return false
    }

    /**
     * Pure-Kotlin capability report builder from an existing [QemuCapabilities] snapshot + disk check.
     * Used by both unit tests and runtime paths where QEMU was already probed.
     */
    fun buildCapabilityReportFromSnapshot(
        qemuBinaryPath: String,
        capabilities: QemuCapabilities,
        nativeLibraryDir: String,
        filesDir: File?
    ): QemuNextGenCapabilityReport {
        val dxvkBundle = locateDxvkNativeBundle(nativeLibraryDir, filesDir)
        val devs = capabilities.supportedDevices
        val supportsVmvga = "vmvga" in devs
        val supportsVgaGl = "virtio-vga-gl" in devs || "virtio-gpu-gl-pci" in devs
        val supportsRutabaga = "virtio-gpu-rutabaga" in devs
        val supports3dfx = "3dfx" in devs || "voodoo" in devs
        val hasDxvk = dxvkBundle.hasD3d9So || dxvkBundle.hasD3d11So
        val badge = resolveVmvgaBadge(supportsVmvga, hasDxvk)
        return QemuNextGenCapabilityReport(
            qemuBinaryPath = qemuBinaryPath,
            supportsVmvga = supportsVmvga,
            supportsVirtioVgaGl = supportsVgaGl,
            supportsVirtioGpuRutabaga = supportsRutabaga,
            supports3dfx = supports3dfx,
            hasDxvkD3d9So = dxvkBundle.hasD3d9So,
            hasDxvkD3d11So = dxvkBundle.hasD3d11So,
            dxvkNativeDirPath = dxvkBundle.dirPath,
            vmvgaBadge = badge,
            probedFromLiveBinary = capabilities.probeSucceeded,
            hasDxvkDxgiSo = dxvkBundle.hasDxgiSo
        )
    }

    /**
     * Resolves the side-by-side VMVGA-enabled x86_64 binary (`libqemu-system-x86_64-vmvga.so`) when
     * present for `x86_64`, falling back to the standard architecture QEMU binary otherwise.
     */
    fun resolveVmvgaProbeBinary(
        nativeLibraryDir: String,
        architecture: String = QemuCommandBuilder.ARCH_X86_64
    ): File {
        val stockBin = File(nativeLibraryDir, QemuCommandBuilder.binaryFileNameForArch(architecture))
        if (architecture == QemuCommandBuilder.ARCH_X86_64) {
            val vmvgaBin = File(nativeLibraryDir, VMVGA_QEMU_X86_64_BINARY)
            if (vmvgaBin.exists()) return vmvgaBin
        }
        return stockBin
    }

    /**
     * Cached runtime probe of `-device <name>,help` against the installed QEMU binaries plus
     * `libdxvk_d3d9.so` / `libdxvk_d3d11.so` / `libdxvk_dxgi.so` availability. Never throws on
     * missing binaries and never fakes `vmvga` support on stock QEMU.
     *
     * For `x86_64`, probes side-by-side `libqemu-system-x86_64-vmvga.so` for `vmvga` while keeping
     * stock `libqemu-system-x86_64.so` probed for VirGL / Rutabaga / 3dfx devices so no existing
     * x86_64 preset regresses.
     */
    fun probeQemuNextGenCapabilities(
        context: Context,
        architecture: String = QemuCommandBuilder.ARCH_X86_64
    ): QemuNextGenCapabilityReport {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val stockBin = File(nativeDir, QemuCommandBuilder.binaryFileNameForArch(architecture))
        val vmvgaBin = resolveVmvgaProbeBinary(nativeDir, architecture)
        val dxvkDir = File(context.filesDir, DXVK_NATIVE_SUBDIR)
        val cacheKey = "${stockBin.absolutePath}:${stockBin.lastModified()}:${vmvgaBin.absolutePath}:${vmvgaBin.lastModified()}:${dxvkDir.lastModified()}"
        capabilityCache[cacheKey]?.let { return it }

        val dxvkBundle = locateDxvkNativeBundle(nativeDir, context.filesDir)
        val hasDxvk = dxvkBundle.hasD3d9So || dxvkBundle.hasD3d11So
        if (!stockBin.exists() && !vmvgaBin.exists()) {
            val report = QemuNextGenCapabilityReport(
                qemuBinaryPath = vmvgaBin.absolutePath,
                supportsVmvga = false,
                supportsVirtioVgaGl = false,
                supportsVirtioGpuRutabaga = false,
                supports3dfx = false,
                hasDxvkD3d9So = dxvkBundle.hasD3d9So,
                hasDxvkD3d11So = dxvkBundle.hasD3d11So,
                dxvkNativeDirPath = dxvkBundle.dirPath,
                vmvgaBadge = resolveVmvgaBadge(false, hasDxvk),
                probedFromLiveBinary = false,
                hasDxvkDxgiSo = dxvkBundle.hasDxgiSo
            )
            capabilityCache[cacheKey] = report
            return report
        }

        val supportsVmvga = if (vmvgaBin.exists()) {
            probeSingleDeviceHelp(vmvgaBin, nativeDir, context.cacheDir, "vmvga")
        } else {
            false
        }
        val glProbeBin = if (stockBin.exists()) stockBin else vmvgaBin
        val supportsVgaGl = probeSingleDeviceHelp(glProbeBin, nativeDir, context.cacheDir, "virtio-vga-gl") ||
            probeSingleDeviceHelp(glProbeBin, nativeDir, context.cacheDir, "virtio-gpu-gl-pci")
        val supportsRutabaga = probeSingleDeviceHelp(glProbeBin, nativeDir, context.cacheDir, "virtio-gpu-rutabaga")
        val supports3dfx = probeSingleDeviceHelp(glProbeBin, nativeDir, context.cacheDir, "3dfx")

        val reportedBin = if (supportsVmvga && vmvgaBin.exists()) vmvgaBin else glProbeBin
        val report = QemuNextGenCapabilityReport(
            qemuBinaryPath = reportedBin.absolutePath,
            supportsVmvga = supportsVmvga,
            supportsVirtioVgaGl = supportsVgaGl,
            supportsVirtioGpuRutabaga = supportsRutabaga,
            supports3dfx = supports3dfx,
            hasDxvkD3d9So = dxvkBundle.hasD3d9So,
            hasDxvkD3d11So = dxvkBundle.hasD3d11So,
            dxvkNativeDirPath = dxvkBundle.dirPath,
            vmvgaBadge = resolveVmvgaBadge(supportsVmvga, hasDxvk),
            probedFromLiveBinary = true,
            hasDxvkDxgiSo = dxvkBundle.hasDxgiSo
        )
        capabilityCache[cacheKey] = report
        return report
    }

    private fun probeSingleDeviceHelp(
        qemuBin: File,
        nativeDir: String,
        cacheDir: File,
        deviceName: String
    ): Boolean = runCatching {
        if (!qemuBin.canExecute()) qemuBin.setExecutable(true)
        val pb = ProcessBuilder(qemuBin.absolutePath, "-device", "$deviceName,help")
        pb.environment()["LD_LIBRARY_PATH"] = nativeDir
        pb.environment()["TMPDIR"] = cacheDir.absolutePath
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        val finished = proc.waitFor(2500L, TimeUnit.MILLISECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return@runCatching false
        }
        val low = out.lowercase()
        proc.exitValue() == 0 && !low.contains("not found") && !low.contains("is not a valid device")
    }.getOrDefault(false)

    fun resolveVmvgaBadge(supportsVmvga: Boolean, hasDxvkNative: Boolean): String = when {
        !supportsVmvga -> VMVGA_BADGE_REQUIRES_PHASE2
        hasDxvkNative -> VMVGA_BADGE_READY
        else -> VMVGA_BADGE_DXVK_MISSING
    }

    /**
     * Resolves the exact `-machine` suffix, `-device` flag, resolution, TB size, and Vulkan ICD/wrapper
     * environment variables for the **VMware SVGA3D (VMVGA + DXVK — Windows 7/Vista Aero)** preset.
     * Always emits `vmvga` and `,vmport=on` for non-legacy guests (only degrades to `std` on legacy XP/9x),
     * while reporting Phase 2 readiness via [VmvgaAeroResolution.useRealVmvgaDevice] and [VmvgaAeroResolution.badge].
     */
    fun resolveVmvgaAeroPreset(
        vm: VirtualMachineEntity,
        capabilities: QemuCapabilities,
        nativeLibraryDir: String,
        filesDir: File? = null,
        activeTurnipIcdJson: String? = null,
        isLegacyXpOr9x: Boolean = false
    ): VmvgaAeroResolution {
        val vgpuGen = resolveVgpuGeneration(vm)
        val (hasD9, hasD11, dxvkDir) = locateDxvkNativeLibs(nativeLibraryDir, filesDir)
        val supportsVmvga = capabilities.supportsVmvga
        val badge = resolveVmvgaBadge(supportsVmvga, hasD9 || hasD11)
        val vulkanEnv = buildMap {
            if (!dxvkDir.isNullOrBlank()) {
                put("SNAPVM_DXVK_NATIVE_DIR", dxvkDir)
            }
            if (!activeTurnipIcdJson.isNullOrBlank()) {
                put("VK_ICD_FILENAMES", activeTurnipIcdJson)
            }
            if (filesDir != null) {
                val cacheDir = File(filesDir, "vm_dxvk_shader_cache").apply { mkdirs() }
                put("DXVK_STATE_CACHE_PATH", cacheDir.absolutePath)
                put("DXVK_SHADER_CACHE_PATH", cacheDir.absolutePath)
            }
            put("DXVK_LOG_LEVEL", "warn")
        }

        if (!isLegacyXpOr9x) {
            return VmvgaAeroResolution(
                useRealVmvgaDevice = supportsVmvga,
                emittedMachineSuffix = ",vmport=on",
                emittedDeviceArg = "vmvga",
                recommendedResolution = "1280x800",
                recommendedTbSizeMb = 1024,
                vgpuGeneration = vgpuGen,
                fallbackUsed = !supportsVmvga,
                badge = badge,
                vulkanEnvOverrides = vulkanEnv
            )
        }

        return VmvgaAeroResolution(
            useRealVmvgaDevice = false,
            emittedMachineSuffix = "",
            emittedDeviceArg = "std",
            recommendedResolution = "1280x800",
            recommendedTbSizeMb = 1024,
            vgpuGeneration = vgpuGen,
            fallbackUsed = true,
            badge = badge,
            vulkanEnvOverrides = vulkanEnv
        )
    }

    /**
     * Generates the open-source `SETUP_AERO.CMD` helper script for Windows 7 / Vista Aero Glass.
     * Recursively scans drives D:..Z: for extracted `.inf` drivers (VMware SVGA3D WDDM, VirtIO,
     * QXL), installs them directly via `pnputil -i -a` with Code 52 / SHA-2 (KB4474419) logging,
     * falls back to silent administrative extraction (`/a /s /v"/qn TARGETDIR=C:\SnapVMDrivers"`)
     * if only a raw VMware Tools ISO is found (never running the normal hypervisor-checked setup),
     * and provides a one-step Aero activation (`winsat dwm` + `net stop uxsms && net start uxsms`).
     */
    fun generateSetupAeroCmd(): String = """
        @echo off
        setlocal enabledelayedexpansion
        title SnapVM Studio - Windows Aero Glass & Extracted INF Auto-Installer
        set "LOGFILE=%TEMP%\SnapVM_Aero_Install.log"
        set "INF_COUNT=0"
        set "ERR_COUNT=0"
        set "SIGN_WARN=0"
        set "RAW_SETUP="
        set "EXTRACT_DIR=C:\SnapVMDrivers"
        echo ============================================================================
        echo   SnapVM Studio - Zero-Check Extracted INF Auto-Installer & Aero Helper
        echo ============================================================================
        echo   Log file: %LOGFILE%
        echo.
        echo [POLICY] This script NEVER runs VMware Tools normal setup.exe installer
        echo          (which fails the VMware hypervisor check under QEMU).
        echo   - Windows 7 / 8 / 8.1 : SVGA 3D WDDM 8.17.03 (Tools ref 11.3.5)
        echo   - Windows Vista       : SVGA 3D WDDM 8.16.01 (Tools ref 10.3.10)
        echo   - Windows 10 / 11     : SVGA 3D WDDM 9.17.11 (experimental; Tools ref 13.1.5)
        echo   - Windows XP          : SVGA II XPDM 12.01.08 (Tools ref 10.0.12)
        echo   - VirtIO (Windows 7)  : Use virtio-win-0.1.173-9 (last Win7-compatible pack)
        echo   - VirtIO (Win 10/11)  : Use latest Fedora virtio-win ISO
        echo   - Runtime requires    : -device vmvga with -machine ...,vmport=on
        echo   - Linux KVM hosts only: options kvm enable_vmware_backdoor=Y
        echo.
        echo === SnapVM Studio Aero/INF Auto-Install Log === > "%LOGFILE%"
        date /t >> "%LOGFILE%" 2>&1
        time /t >> "%LOGFILE%" 2>&1

        echo [1/4] Checking installed Video Controller & WDDM driver...
        wmic path win32_VideoController get Name,DriverVersion,AdapterRAM
        wmic path win32_VideoController get Name,DriverVersion,AdapterRAM >> "%LOGFILE%" 2>&1
        echo.

        echo [2/4] Scanning drives D: through Z: recursively for extracted .inf drivers...
        for %%D in (D E F G H I J K L M N O P Q R S T U V W X Y Z) do (
          if exist "%%D:\" (
            echo   [SCAN] Checking %%D:\ ...
            for /r "%%D:\" %%F in (
              vm3dmp_loader.inf vm3dmp.inf
              viostor.inf vioscsi.inf netkvm.inf balloon.inf vioserial.inf viogpudo.inf
              qxldod.inf qxl.inf
            ) do (
              if exist "%%~fF" call :install_inf "%%~fF"
            )
            for /d /r "%%D:\" %%W in (video_wddm) do (
              if exist "%%~fW\*.inf" (
                for %%F in ("%%~fW\*.inf") do (
                  if exist "%%~fF" call :install_inf "%%~fF"
                )
              )
            )
            if not defined RAW_SETUP (
              if exist "%%D:\setup64.exe" (
                set "RAW_SETUP=%%D:\setup64.exe"
              ) else if exist "%%D:\setup.exe" (
                set "RAW_SETUP=%%D:\setup.exe"
              )
            )
          )
        )

        if "!INF_COUNT!"=="0" if defined RAW_SETUP (
          echo.
          echo [FALLBACK] No pre-extracted .inf found. Found raw VMware Tools installer:
          echo            !RAW_SETUP!
          echo            Extracting silently via administrative mode /a to bypass hypervisor check...
          if not exist "%EXTRACT_DIR%" mkdir "%EXTRACT_DIR%"
          echo [EXTRACT] "!RAW_SETUP!" /a /s /v"/qn TARGETDIR=%EXTRACT_DIR%" >> "%LOGFILE%"
          "!RAW_SETUP!" /a /s /v"/qn TARGETDIR=%EXTRACT_DIR%" >> "%LOGFILE%" 2>&1
          echo [INFO] Installing ONLY extracted video_wddm\vm3dmp*.inf files...
          for /r "%EXTRACT_DIR%" %%F in (vm3dmp_loader.inf vm3dmp.inf) do (
            if exist "%%~fF" call :install_inf "%%~fF"
          )
          for /d /r "%EXTRACT_DIR%" %%W in (video_wddm) do (
            for %%F in ("%%~fW\vm3dmp*.inf") do (
              if exist "%%~fF" call :install_inf "%%~fF"
            )
          )
        )

        echo.
        echo [SUMMARY] Matched/installed INFs: !INF_COUNT!  ^|  Errors: !ERR_COUNT!
        echo [SUMMARY] Matched/installed INFs: !INF_COUNT!  ^|  Errors: !ERR_COUNT! >> "%LOGFILE%"
        if "!SIGN_WARN!"=="1" (
          echo.
          echo [WARN] Possible Code 52 / SHA-2 driver signature rejection detected.
          echo        On unpatched Windows 7 RTM/SP1, install Microsoft SHA-2 update KB4474419
          echo        (and reboot) before retrying pnputil -i -a.
          echo [WARN] Code 52 / SHA-2 rejection hint logged - install KB4474419 on Win7 RTM/SP1. >> "%LOGFILE%"
        )
        if "!INF_COUNT!"=="0" (
          echo [INFO] No extracted .inf packages or setup64.exe/setup.exe detected on D:-Z:.
          echo        Mount your extracted driver ISO on cdrom1 (Custom Driver ISO) and re-run.
        )

        echo.
        echo [3/4] One-step Aero Glass activation (UxSms, Themes, DWM, WinSAT)...
        choice /C YN /M "Activate Aero Glass now (UxSms restart + winsat dwm)"
        if errorlevel 2 goto :skip_aero
        sc config UxSms start= auto
        net stop uxsms >nul 2>&1 && net start uxsms
        if errorlevel 1 net start UxSms
        sc config Themes start= auto
        net start Themes
        reg add "HKCU\Software\Microsoft\Windows\DWM" /v Composition /t REG_DWORD /d 1 /f >nul 2>&1
        reg add "HKCU\Software\Microsoft\Windows\DWM" /v CompositionPolicy /t REG_DWORD /d 2 /f >nul 2>&1
        reg add "HKCU\Software\Microsoft\Windows\DWM" /v ColorizationOpaqueBlend /t REG_DWORD /d 0 /f >nul 2>&1
        winsat dwm
        winsat formal
        goto :reboot_step

        :skip_aero
        echo [INFO] Skipped Aero activation step. Re-run SETUP_AERO.CMD after rebooting.

        :reboot_step
        echo.
        echo [4/4] Done! Log saved to %LOGFILE%.
        echo A reboot is recommended for full WDDM Aero Glass composition.
        choice /C YN /M "Reboot Windows now to finish driver and Aero setup"
        if errorlevel 2 goto :done
        shutdown /r /t 10 /c "SnapVM Aero Glass Activation Reboot"
        :done
        echo You can reboot manually whenever ready.
        pause
        exit /b 0

        :install_inf
        set "TARGET_INF=%~1"
        set /a INF_COUNT+=1
        echo   [INSTALL] pnputil -i -a "!TARGET_INF!"
        echo   [INSTALL] pnputil -i -a "!TARGET_INF!" >> "%LOGFILE%"
        pnputil -i -a "!TARGET_INF!" >> "%LOGFILE%" 2>&1
        set "RC=!ERRORLEVEL!"
        if not "!RC!"=="0" (
          set /a ERR_COUNT+=1
          echo     [WARN] pnputil returned exit code !RC! for !TARGET_INF!
          echo     [WARN] pnputil exit code !RC! for !TARGET_INF! >> "%LOGFILE%"
          set "SIGN_WARN=1"
        )
        exit /b 0
    """.trimIndent() + "\r\n"

    /**
     * Generates `INSTALL_STANDALONE_INF.CMD` which installs a user-supplied standalone VMware
     * SVGA 3D display INF placed inside `AERO\DRV\` (or passed as arg 1) via `pnputil -i -a`
     * so users never run the full VMware Tools installer.
     */
    fun generateInstallStandaloneInfCmd(): String = """
        @echo off
        setlocal enabledelayedexpansion
        title SnapVM Studio - Standalone SVGA 3D INF Installer
        set "INF_DIR=%~dp0DRV"
        if not "%~1"=="" set "INF_DIR=%~1"
        echo ============================================================================
        echo   SnapVM Studio - Standalone Display INF Installer (No Full VMware Tools)
        echo ============================================================================
        if not exist "%INF_DIR%" (
          echo [INFO] Place your extracted standalone SVGA 3D display INF files in:
          echo        %INF_DIR%
          echo        (e.g. vm3d.inf / svga3d.inf + .sys/.dll/.cat from Tools ref 11.3.5)
          echo        Or pass the folder path: INSTALL_STANDALONE_INF.CMD C:\path\to\inf
          pause
          exit /b 1
        )
        set "FOUND=0"
        for %%F in ("%INF_DIR%\*.inf") do (
          set "FOUND=1"
          echo [INSTALL] pnputil -i -a "%%~fF"
          pnputil -i -a "%%~fF"
        )
        if "%FOUND%"=="0" (
          echo [WARN] No .inf files found in %INF_DIR%
          pause
          exit /b 1
        )
        echo [OK] Standalone INF install finished. Run SETUP_AERO.CMD next and reboot!
        pause
    """.trimIndent() + "\r\n"

    /**
     * Generates `VMWGFX_CHECK.SH` for Linux guests running `-device vmvga` to verify the
     * inbox `vmwgfx` DRM/OpenGL kernel module and render node.
     */
    fun generateLinuxVmwgfxCheckScript(): String = """
        #!/bin/sh
        echo "=== SnapVM Studio VMVGA Linux (vmwgfx) Check ==="
        if lsmod 2>/dev/null | grep -q '^vmwgfx'; then
          echo "[OK] vmwgfx kernel module is loaded."
        else
          echo "[INFO] vmwgfx module not loaded yet. Attempting: sudo modprobe vmwgfx"
          sudo modprobe vmwgfx 2>/dev/null || echo "[WARN] Could not load vmwgfx (check kernel config)."
        fi
        ls -la /dev/dri/ 2>/dev/null || echo "[WARN] /dev/dri/ not present."
        if command -v glxinfo >/dev/null 2>&1; then
          glxinfo -B 2>/dev/null || echo "[INFO] glxinfo requires an active X11/Wayland session."
        else
          echo "[TIP] Install mesa-utils to run glxinfo -B and verify SVGA3D OpenGL acceleration."
        fi
    """.trimIndent() + "\n"

    fun generateAeroDriverReadme(): String = buildString {
        appendLine("SnapVM Studio - Windows Aero & Multi-OS VMVGA Helper (AEROTOOLS)")
        appendLine("=================================================================")
        appendLine("SnapVM Studio bundles ZERO proprietary Microsoft or VMware binaries.")
        appendLine("Mount your extracted driver ISO on the secondary CD-ROM slot (cdrom1 / Custom Driver ISO)")
        appendLine("alongside your Windows install ISO (cdrom0) when using 'VMware SVGA3D (VMVGA + DXVK)'.")
        appendLine()
        appendLine("Recommended Standalone Display Driver Versions (NO Full VMware Tools!):")
        AERO_DRIVER_MATRIX.forEach { row ->
            appendLine("- ${row.guestOs}: ${row.driverVersion}")
            appendLine("  Note: ${row.notes}")
        }
        appendLine()
        appendLine("VirtIO Driver Pack Matching:")
        appendLine("- Windows 7 / Server 2008 R2 : virtio-win-0.1.173-9 (last Win7-compatible signed pack)")
        appendLine("- Windows 10 / 11            : latest Fedora virtio-win ISO")
        appendLine("- Windows 7 RTM/SP1 SHA-2    : Install KB4474419 if pnputil reports Code 52 signing rejection")
        appendLine()
        appendLine("Upstream references:")
        appendLine("- qemu-vmvga : $UPSTREAM_VMVGA_REPO")
        appendLine("- 808x/VMM   : $UPSTREAM_VMM_REPO")
        appendLine("- GTKKit     : $UPSTREAM_GTK_KIT_REPO (desktop presenter reference only)")
        appendLine("- DXVK       : $UPSTREAM_DXVK_REPO")
        appendLine("- dxvk-native: $UPSTREAM_DXVK_NATIVE_REPO")
        appendLine()
        appendLine("Host requirements:")
        appendLine("- QEMU built with qemus/qemu-vmvga (-device vmvga) and -machine ...,vmport=on")
        appendLine("- Linux KVM hosts only: $KVM_VMWARE_BACKDOOR_PARAM (Android TCG unaffected)")
        appendLine()
        appendLine("Steps inside Windows 7 / Vista:")
        appendLine("1. Mount your extracted driver ISO on cdrom1 (Custom Driver ISO) in Create/Edit VM or toolbar.")
        appendLine("2. Run SETUP_AERO.CMD as Administrator — it auto-scans D:-Z: for vm3dmp/VirtIO/QXL INFs,")
        appendLine("   installs them via pnputil -i -a (or silently unpacks raw setup64.exe via /a),")
        appendLine("   logs any Code 52 / KB4474419 hint, and runs winsat dwm + UxSms restart.")
        appendLine("3. Reboot to enjoy full DWM Aero Glass translucency.")
        appendLine()
        appendLine("Optional Windows 7 Ultrawide Resolution Tool (snapvm_res.exe):")
        appendLine("- snapvm_res.exe list                   : List active adapters & EDS_RAWMODE modes")
        appendLine("- snapvm_res.exe register-ultrawide     : [Admin] Backup + register ultrawide modes, then reboot")
        appendLine("- snapvm_res.exe set 1560 720           : Test (CDS_TEST), apply & auto-revert in 15s unless confirmed")
        appendLine("- snapvm_res.exe restore                : [Admin] Restore C:\\SnapVM_Display_Backup\\*.reg")
        appendLine()
        appendLine("Steps inside Linux (vmwgfx DRM/OpenGL):")
        appendLine("1. Boot with the 'Linux Desktop x64 (VMVGA 3D • vmwgfx DRM)' preset.")
        appendLine("2. Run: sh VMWGFX_CHECK.SH to verify the inbox vmwgfx driver and /dev/dri/renderD128.")
    }

    const val GUEST_STUDIO_AUTORUN_INF: String =
        "[AutoRun]\r\n" +
            "icon=SnapVMStudio.exe,0\r\n" +
            "label=SnapVM Guest Studio (Rural ERides)\r\n" +
            "open=SnapVMStudio.exe\r\n" +
            "action=Launch SnapVM Guest Studio - Bradley Callison\r\n"

    internal val BUNDLED_WIN7_DISPLAY_HELPERS: List<String> = listOf(
        "SnapVMStudio.exe",
        "SnapVMStudio_x86.exe",
        "autorun.inf",
        "snapvm_res.exe",
        "ADD_ULTRAWIDE_WIN7.CMD",
        "ADD_ULTRAWIDE_WIN7.PS1",
        "RESTORE_WIN7_DISPLAY.CMD",
        "PROBE_MODES_WIN7.CMD",
        "PROBE_MODES_WIN7.PS1"
    )

    /**
     * Loads bundled open-source SnapVM Guest Studio & Windows display helpers (including CI-compiled
     * `SnapVMStudio.exe`, `SnapVMStudio_x86.exe`, and `snapvm_res.exe` when present) from
     * `assets/qemu/display/` (falling back to extracted `qemu-share/display/`).
     */
    fun loadBundledDisplayHelperFiles(context: Context): Map<String, ByteArray> {
        val loaded = linkedMapOf<String, ByteArray>()
        val assetNames = runCatching { context.assets.list("qemu/display")?.toList().orEmpty() }
            .getOrDefault(emptyList())
        val orderedNames = (BUNDLED_WIN7_DISPLAY_HELPERS + assetNames).distinct()
        for (name in orderedNames) {
            if (name.isBlank() || name.contains('/') || name.contains('\\')) continue
            val bytes = runCatching {
                context.assets.open("qemu/display/$name").use { it.readBytes() }
            }.getOrNull() ?: runCatching {
                val extracted = File(QemuFirmwareManager.getQemuShareDir(context), "display/$name")
                if (extracted.isFile && extracted.length() > 0L) extracted.readBytes() else null
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                loaded[name] = bytes
            }
        }
        if (!loaded.containsKey("autorun.inf")) {
            loaded["autorun.inf"] = GUEST_STUDIO_AUTORUN_INF.toByteArray(StandardCharsets.US_ASCII)
        }
        return loaded
    }

    /**
     * Copies `SnapVMStudio.exe`, `SnapVMStudio_x86.exe`, `snapvm_res.exe`, `autorun.inf`, and
     * Windows ultrawide display helper scripts into BOTH `<sharedFolderHostPath>/SnapVM_Studio/`
     * and `<sharedFolderHostPath>/SnapVM_Display/` so any Windows guest can launch them over `hostshare`.
     */
    fun stageDisplayHelpersToSharedFolder(context: Context, sharedFolderHostPath: String?): Int {
        if (sharedFolderHostPath.isNullOrBlank()) return 0
        val rootDir = File(sharedFolderHostPath)
        if (!rootDir.isDirectory || !rootDir.canWrite()) return 0
        val helpers = loadBundledDisplayHelperFiles(context)
        if (helpers.isEmpty()) return 0
        val targetDirs = listOf(
            File(rootDir, "SnapVM_Studio").apply { runCatching { mkdirs() } },
            File(rootDir, "SnapVM_Display").apply { runCatching { mkdirs() } }
        ).filter { it.isDirectory }
        if (targetDirs.isEmpty()) return 0
        var staged = 0
        for (dir in targetDirs) {
            helpers.forEach { (name, bytes) ->
                val dst = File(dir, name)
                if (!dst.isFile || dst.length() != bytes.size.toLong()) {
                    val ok = runCatching {
                        dst.writeBytes(bytes)
                        true
                    }.getOrDefault(false)
                    if (ok) staged++
                }
            }
        }
        return staged
    }

    /**
     * Automatically refreshes an existing `aerotools_*.iso` on disk if the APK now bundles
     * `SnapVMStudio.exe`, `snapvm_res.exe`, `autorun.inf`, or updated Win7 display helpers
     * that are not yet inside that ISO.
     */
    fun refreshAeroHelperIsoIfStale(context: Context, isoPath: String?, vmId: Int): Boolean {
        if (isoPath.isNullOrBlank()) return false
        val isoFile = File(isoPath)
        if (!isoFile.isFile || !isoFile.name.startsWith("aerotools_", ignoreCase = true) ||
            !isoFile.name.endsWith(".iso", ignoreCase = true)
        ) {
            return false
        }
        val helpers = loadBundledDisplayHelperFiles(context)
        if (helpers.isEmpty()) return false
        val isoBytes = runCatching { isoFile.readBytes() }.getOrNull() ?: return false
        val isoText = String(isoBytes, StandardCharsets.ISO_8859_1)
        val missingStudio = helpers.containsKey("SnapVMStudio.exe") &&
            !isoText.contains("SnapVMStudio", ignoreCase = true)
        val missingExe = helpers.containsKey("snapvm_res.exe") &&
            !isoText.contains("snapvm_res.exe", ignoreCase = true)
        val missingAutorun = !isoText.contains("autorun.inf", ignoreCase = true)
        val missingUltrawide = helpers.containsKey("ADD_ULTRAWIDE_WIN7.CMD") &&
            !isoText.contains("ADD_ULTRAWIDE_WIN7.CMD", ignoreCase = true)
        if (!missingStudio && !missingExe && !missingAutorun && !missingUltrawide) return false
        val tag = isoFile.name
            .removePrefix("aerotools_")
            .removeSuffix(".iso")
            .ifBlank { "vm_$vmId" }
        return runCatching {
            val regenerated = generateAeroHelperIso(context, tag, targetFileOverride = isoFile)
            regenerated.isoFile.isFile && regenerated.isoFile.length() > 0x8006L
        }.getOrDefault(false)
    }

    /**
     * Packages `SnapVMStudio.exe`, `SnapVMStudio_x86.exe`, `autorun.inf`, `SETUP_AERO.CMD`,
     * `INSTALL_STANDALONE_INF.CMD`, `VMWGFX_CHECK.SH`, `README_AERO_DRIVERS.TXT`, and bundled
     * Windows display helpers (`snapvm_res.exe`, `ADD_ULTRAWIDE_WIN7.CMD/.PS1`, etc.) into
     * a mountable `AEROTOOLS` ISO-9660 CD.
     */
    fun generateAeroHelperIso(
        context: Context,
        vmTag: String = "win7",
        targetFileOverride: File? = null
    ): GeneratedAeroHelperIso {
        val dir = File(context.filesDir, "unattend").apply { mkdirs() }
        val safeTag = vmTag.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "win7" }
        val outIso = targetFileOverride ?: File(dir, "aerotools_${safeTag}.iso")
        val cmdText = generateSetupAeroCmd()
        val installInfText = generateInstallStandaloneInfCmd()
        val linuxCheckText = generateLinuxVmwgfxCheckScript()
        val readmeText = generateAeroDriverReadme()
        val rawFiles = linkedMapOf<String, ByteArray>(
            "autorun.inf" to GUEST_STUDIO_AUTORUN_INF.toByteArray(StandardCharsets.US_ASCII),
            "SETUP_AERO.CMD" to cmdText.toByteArray(StandardCharsets.UTF_8),
            "INSTALL_STANDALONE_INF.CMD" to installInfText.toByteArray(StandardCharsets.UTF_8),
            "VMWGFX_CHECK.SH" to linuxCheckText.toByteArray(StandardCharsets.UTF_8),
            "README_AERO_DRIVERS.TXT" to readmeText.toByteArray(StandardCharsets.UTF_8)
        )
        loadBundledDisplayHelperFiles(context).forEach { (name, bytes) ->
            rawFiles[name] = bytes
        }
        val packaged = IsoImagePackager.packageRawFilesToIso(
            rawFiles = rawFiles,
            outputIsoFile = outIso,
            volumeLabel = "AEROTOOLS"
        )
        return GeneratedAeroHelperIso(
            isoFile = packaged.isoFile,
            volumeLabel = packaged.volumeLabel,
            setupCmdText = cmdText,
            readmeText = readmeText
        )
    }

    /**
     * Opt-in Windows 10/11 Guest **VM Snappiness Tune** script:
     * disables heavy compositor animations/transparency, SysMain, Windows Search indexing,
     * and isolated-guest Spectre/Meltdown software mitigations while activating High Performance power plan.
     */
    fun generateWindowsSnappinessTuneCmd(): String = """
        @echo off
        title SnapVM Studio — Windows VM Snappiness Tune (Opt-In)
        echo [SnapVM] Applying opt-in VM snappiness & TCG responsiveness tweaks...
        reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Explorer\VisualEffects" /v VisualFXSetting /t REG_DWORD /d 2 /f >nul 2>&1
        reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize" /v EnableTransparency /t REG_DWORD /d 0 /f >nul 2>&1
        reg add "HKCU\Control Panel\Desktop\WindowMetrics" /v MinAnimate /t REG_SZ /d 0 /f >nul 2>&1
        sc stop SysMain >nul 2>&1
        sc config SysMain start= disabled >nul 2>&1
        sc stop WSearch >nul 2>&1
        sc config WSearch start= disabled >nul 2>&1
        reg add "HKLM\SYSTEM\CurrentControlSet\Control\Session Manager\Memory Management" /v FeatureSettingsOverride /t REG_DWORD /d 3 /f >nul 2>&1
        reg add "HKLM\SYSTEM\CurrentControlSet\Control\Session Manager\Memory Management" /v FeatureSettingsOverrideMask /t REG_DWORD /d 3 /f >nul 2>&1
        powercfg -setactive 8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c >nul 2>&1
        echo [SnapVM] Done! Animations/Transparency/SysMain/WSearch disabled; High Performance enabled.
    """.trimIndent() + "\r\n"

    /**
     * Opt-in Linux Guest VM Snappiness preset script:
     * enables compressed `zram` swap (`lz4`), remounts root with `noatime,nodiratime`,
     * and disables XFCE/MATE window compositing for ultra-snappy TCG/AVF desktops.
     */
    fun generateLinuxVmSnappinessScript(): String = """
        #!/bin/sh
        set -e
        echo "[SnapVM] Applying Linux VM snappiness preset (zram + noatime + compositor-off)..."
        if command -v modprobe >/dev/null 2>&1 && modprobe zram 2>/dev/null; then
          if command -v zramctl >/dev/null 2>&1; then
            ZRAM_DEV=$(zramctl --find --size 50% --algorithm lz4 2>/dev/null || true)
            if [ -n "${'$'}ZRAM_DEV" ]; then
              mkswap "${'$'}ZRAM_DEV" >/dev/null 2>&1 && swapon -p 100 "${'$'}ZRAM_DEV" 2>/dev/null || true
            fi
          fi
        fi
        mount -o remount,noatime,nodiratime / 2>/dev/null || true
        if command -v xfconf-query >/dev/null 2>&1; then
          xfconf-query -c xfwm4 -p /general/use_compositing -s false 2>/dev/null || true
        fi
        if command -v gsettings >/dev/null 2>&1; then
          gsettings set org.mate.Marco.general compositing-manager false 2>/dev/null || true
        fi
        echo "[SnapVM] Linux VM snappiness tuning complete."
    """.trimIndent() + "\n"

    /**
     * Evaluates Android host memory pressure (`onTrimMemory` / `availMem`) for AVF/pKVM guests
     * so `virtio-balloon` reclaims RAM smoothly before Android `lmkd` kills the VM process.
     */
    fun evaluateAvfBalloonLmkGuard(
        hostAvailableRamMb: Long,
        hostTotalRamMb: Long,
        currentGuestRamMb: Int,
        trimMemoryLevel: Int = 0
    ): AvfBalloonLmkDecision {
        val safeGuest = currentGuestRamMb.coerceAtLeast(512)
        val availRatio = if (hostTotalRamMb > 0L) hostAvailableRamMb.toDouble() / hostTotalRamMb.toDouble() else 0.5
        val severeTrim = trimMemoryLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            trimMemoryLevel == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        val moderateTrim = trimMemoryLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            trimMemoryLevel >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND

        return when {
            severeTrim || hostAvailableRamMb < 900L || availRatio < 0.12 -> {
                val target = (safeGuest * 0.60).toInt().coerceAtLeast(512)
                val reclaim = (safeGuest - target).coerceAtLeast(0)
                AvfBalloonLmkDecision(
                    shouldInflateBalloon = reclaim > 0,
                    targetGuestRamMb = target,
                    reclaimMb = reclaim,
                    reason = "Critical Android memory pressure (avail=${hostAvailableRamMb}MB, trim=$trimMemoryLevel) — inflating virtio-balloon by ${reclaim}MB to prevent LMKD kill."
                )
            }
            moderateTrim || hostAvailableRamMb < 1600L || availRatio < 0.20 -> {
                val target = (safeGuest * 0.80).toInt().coerceAtLeast(512)
                val reclaim = (safeGuest - target).coerceAtLeast(0)
                AvfBalloonLmkDecision(
                    shouldInflateBalloon = reclaim > 0,
                    targetGuestRamMb = target,
                    reclaimMb = reclaim,
                    reason = "Moderate Android memory pressure (avail=${hostAvailableRamMb}MB, trim=$trimMemoryLevel) — trimming ${reclaim}MB via virtio-balloon."
                )
            }
            else -> AvfBalloonLmkDecision(
                shouldInflateBalloon = false,
                targetGuestRamMb = safeGuest,
                reclaimMb = 0,
                reason = "Host RAM healthy (avail=${hostAvailableRamMb}MB) — AVF guest keeps full ${safeGuest}MB."
            )
        }
    }

    /**
     * Resolves retro 3D graphics device for Windows 95/98/ME/2000/XP (`qemu-3dfx` when compiled into
     * QEMU, or `vmware-svga`/`cirrus-vga` paired with open-source `SoftGPU` / `VMDisp9x`).
     */
    fun resolveRetro3dDeviceArgs(
        capabilities: QemuCapabilities,
        isWin95: Boolean
    ): Pair<List<String>, String> {
        val supports3dfx = "3dfx" in capabilities.supportedDevices || "voodoo" in capabilities.supportedDevices
        return if (supports3dfx) {
            listOf("-device", "vmware-svga,vgamem_mb=64", "-device", "3dfx") to
                "qemu-3dfx Voodoo + SVGA-II active"
        } else if (isWin95) {
            listOf("-device", "cirrus-vga") to
                "Win95 Cirrus VGA + SoftGPU (VMDisp9x) software/OpenGL 3D"
        } else {
            listOf("-device", "vmware-svga,vgamem_mb=64") to
                "SVGA-II + SoftGPU (VMDisp9x + WineD3D/Mesa3D) retro 3D"
        }
    }
}
