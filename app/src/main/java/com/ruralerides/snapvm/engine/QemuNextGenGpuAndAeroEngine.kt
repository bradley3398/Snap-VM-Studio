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
        val hintLower = "${vm.name} ${vm.primaryImageName}".lowercase()
        val isWin10Or11 = hintLower.contains("win10") || hintLower.contains("windows 10") ||
            hintLower.contains("win11") || hintLower.contains("windows 11")
        val vgpuGen = if (isWin10Or11) 10 else 9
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
            put("DXVK_LOG_LEVEL", "info")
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
     * Automates driver status verification, `winsat dwm` / `winsat formal` WEI scoring,
     * Desktop Window Manager (`UxSms`) & `Themes` service activation, and reboot prompt.
     */
    fun generateSetupAeroCmd(): String = """
        @echo off
        setlocal enabledelayedexpansion
        title SnapVM Studio — Windows 7 / Vista Aero Glass Helper (AEROTOOLS)
        echo ============================================================================
        echo   SnapVM Studio - Windows Aero Glass Setup Helper (Open-Source Script)
        echo ============================================================================
        echo.
        echo [IMPORTANT DRIVER POLICY]
        echo   Install ONLY the standalone VMware SVGA 3D display INF via Device Manager:
        echo     - Windows 7 / 8 / 8.1 : SVGA 3D WDDM 8.17.03 (Tools ref 11.3.5)
        echo     - Windows Vista       : SVGA 3D WDDM 8.16.01 (Tools ref 10.3.10)
        echo     - Windows 10 / 11     : SVGA 3D WDDM 9.17.11 (experimental; Tools ref 13.1.5)
        echo     - Windows XP          : SVGA II XPDM 12.01.08 (Tools ref 10.0.12)
        echo   Runtime requires QEMU -device vmvga with -machine ...,vmport=on.
        echo   Linux KVM hosts also need: options kvm enable_vmware_backdoor=Y
        echo   DO NOT install full VMware Tools (causes unnecessary services / BSODs).
        echo.
        echo [1/4] Checking installed Video Controller & WDDM driver...
        wmic path win32_VideoController get Name,DriverVersion,AdapterRAM
        echo.
        echo [2/4] Enabling Desktop Window Manager Session Manager (UxSms) and Themes...
        sc config UxSms start= auto
        net start UxSms
        sc config Themes start= auto
        net start Themes
        reg add "HKCU\Software\Microsoft\Windows\DWM" /v Composition /t REG_DWORD /d 1 /f >nul 2>&1
        reg add "HKCU\Software\Microsoft\Windows\DWM" /v CompositionPolicy /t REG_DWORD /d 2 /f >nul 2>&1
        reg add "HKCU\Software\Microsoft\Windows\DWM" /v ColorizationOpaqueBlend /t REG_DWORD /d 0 /f >nul 2>&1
        echo.
        echo [3/4] Running WinSAT DWM & Formal Graphics Assessment to unlock Aero Glass...
        winsat dwm
        winsat formal
        echo.
        echo [4/4] Aero Glass setup complete!
        echo A reboot is recommended for full WDDM Aero Glass composition.
        choice /C YN /M "Reboot Windows now to activate Aero Glass"
        if errorlevel 2 goto :done
        shutdown /r /t 10 /c "SnapVM Aero Glass Activation Reboot"
        :done
        echo You can reboot manually whenever ready.
        pause
    """.trimIndent() + "\r\n"

    fun generateAeroDriverReadme(): String = buildString {
        appendLine("SnapVM Studio - Windows Aero Helper (AEROTOOLS)")
        appendLine("===============================================")
        appendLine("SnapVM Studio bundles ZERO proprietary Microsoft or VMware binaries.")
        appendLine("Use this helper disk alongside the standalone VMware SVGA 3D display INF")
        appendLine("when booting with the 'VMware SVGA3D (VMVGA + DXVK)' preset on a Phase 2 VMVGA QEMU build.")
        appendLine()
        appendLine("Recommended Standalone Display Driver Versions (NO Full VMware Tools!):")
        AERO_DRIVER_MATRIX.forEach { row ->
            appendLine("- ${row.guestOs}: ${row.driverVersion}")
            appendLine("  Note: ${row.notes}")
        }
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
        appendLine("1. Open Device Manager -> Display Adapters -> Update Driver -> Browse to standalone SVGA 3D INF.")
        appendLine("2. Run SETUP_AERO.CMD as Administrator from this AEROTOOLS CD-ROM.")
        appendLine("3. Reboot to enjoy full DWM Aero Glass translucency.")
    }

    /**
     * Packages `SETUP_AERO.CMD` + `README_AERO_DRIVERS.txt` into a mountable `AEROTOOLS` ISO-9660 CD.
     */
    fun generateAeroHelperIso(context: Context, vmTag: String = "win7"): GeneratedAeroHelperIso {
        val dir = File(context.filesDir, "unattend").apply { mkdirs() }
        val safeTag = vmTag.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "win7" }
        val outIso = File(dir, "aerotools_${safeTag}.iso")
        val cmdText = generateSetupAeroCmd()
        val readmeText = generateAeroDriverReadme()
        val packaged = IsoImagePackager.packageRawFilesToIso(
            rawFiles = mapOf(
                "SETUP_AERO.CMD" to cmdText.toByteArray(StandardCharsets.UTF_8),
                "README_AERO_DRIVERS.TXT" to readmeText.toByteArray(StandardCharsets.UTF_8)
            ),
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
