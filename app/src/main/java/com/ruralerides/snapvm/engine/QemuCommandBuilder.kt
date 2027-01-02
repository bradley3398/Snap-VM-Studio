package com.ruralerides.snapvm.engine

import android.content.Context
import com.ruralerides.snapvm.BuildConfig
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import java.io.File

data class QemuCapabilities(
    val supportedDisplayBackends: Set<String> = emptySet(),
    val supportedAudioBackends: Set<String> = emptySet(),
    val supportedAccelerators: Set<String> = emptySet(),
    val supportedDevices: Set<String> = emptySet(),
    val qemuVersionString: String = "",
    val probedBinaryName: String = "",
    val probedBinaryMtimeMs: Long = 0L,
    val probeSucceeded: Boolean = false,
    val hasDrmRenderNode: Boolean = true
) {
    val supportsNativeSdl: Boolean get() = "sdl" in supportedDisplayBackends
    val supportsEglHeadless: Boolean get() = "egl-headless" in supportedDisplayBackends && hasDrmRenderNode
    val supportsSpiceDisplay: Boolean get() = "spice-app" in supportedDisplayBackends || "spice" in supportedDisplayBackends
    val supportsSpiceAudio: Boolean get() = "spice" in supportedAudioBackends
    val supportsPulseAudio: Boolean get() = "pa" in supportedAudioBackends
    val supportsAAudio: Boolean get() = "aaudio" in supportedAudioBackends
    val supportsWavAudio: Boolean get() = "wav" in supportedAudioBackends
    val supportsTcgAccel: Boolean get() = supportedAccelerators.isEmpty() || "tcg" in supportedAccelerators
    val supportsKvmAccel: Boolean
        get() = if (supportedAccelerators.isNotEmpty()) {
            "kvm" in supportedAccelerators
        } else {
            !probeSucceeded
        }
    val supportsGunyahAccel: Boolean get() = "gunyah" in supportedAccelerators
    val supportsVirtioBalloon: Boolean
        get() = supportedDevices.isEmpty() || "virtio-balloon-pci" in supportedDevices
    val supportsVirtioScsi: Boolean
        get() = supportedDevices.isEmpty() || "virtio-scsi-pci" in supportedDevices
    val supportsVirtio9p: Boolean
        get() = supportedDevices.isEmpty() || "virtio-9p-pci" in supportedDevices
    val supportsIoThread: Boolean
        get() = supportedDevices.isEmpty() || "virtio-blk-pci" in supportedDevices || "virtio-scsi-pci" in supportedDevices
    val supportsVenusGpu: Boolean
        get() = ("virtio-gpu-gl-pci" in supportedDevices || "virtio-vga-gl" in supportedDevices || "virtio-gpu-gl-venus" in supportedDevices) &&
            "egl-headless" in supportedDisplayBackends && hasDrmRenderNode
    val supportsRutabagaGpu: Boolean
        get() = "virtio-gpu-rutabaga" in supportedDevices && hasDrmRenderNode
    val supportsVmvga: Boolean
        get() = "vmvga" in supportedDevices
    val supports3dfx: Boolean
        get() = "3dfx" in supportedDevices || "voodoo" in supportedDevices
    val isFullNonHeadlessBuild: Boolean get() = supportsNativeSdl
}

/**
 * Probes host Vulkan + QEMU binary support for **Venus (`virtio-gpu-gl-venus`) / `rutabaga`**
 * and falls back safely to VirGL or 2D `virtio-gpu-pci`/`qxl-vga` without breaking Anti-BSOD guardrails.
 */
data class QemuGpuProbeResult(
    val selectedCard: String,
    val selectedGpuAccelMode: String,
    val venusEnabled: Boolean,
    val rutabagaEnabled: Boolean,
    val reason: String
)

fun resolveVenusOrSafeGpuCard(
    requestedVga: String,
    requestedGpuAccelMode: String,
    capabilities: QemuCapabilities,
    hostVulkanReady: Boolean,
    virglBundled: Boolean,
    isArm64Guest: Boolean,
    isLegacyXpCompat: Boolean = false
): QemuGpuProbeResult {
    if (isLegacyXpCompat) {
        return QemuGpuProbeResult("std", "STANDARD_2D", false, false, "Legacy XP/2K Anti-BSOD guardrail keeps std VGA.")
    }
    val wantsVenus = requestedVga in setOf("virtio-gpu-gl-venus", "virtio-vga-venus") ||
        requestedGpuAccelMode == "VULKAN_VENUS"
    val wantsRutabaga = requestedVga == "virtio-gpu-rutabaga" || requestedGpuAccelMode == "RUTABAGA_VULKAN"

    if (wantsRutabaga) {
        if (hostVulkanReady && capabilities.supportsRutabagaGpu) {
            return QemuGpuProbeResult("virtio-gpu-rutabaga", "RUTABAGA_VULKAN", false, true, "Host Vulkan + QEMU virtio-gpu-rutabaga ready.")
        }
    }
    if (wantsVenus || (hostVulkanReady && capabilities.supportsVenusGpu && requestedVga in setOf("virtio-gpu-gl-pci", "virtio-vga-gl"))) {
        if (hostVulkanReady && capabilities.supportsVenusGpu) {
            val card = if (isArm64Guest) "virtio-gpu-gl-venus" else "virtio-vga-venus"
            return QemuGpuProbeResult(card, "VULKAN_VENUS", true, false, "Host Vulkan + QEMU Venus (egl-headless/DRM) verified.")
        }
    }
    if (virglBundled && capabilities.supportsEglHeadless) {
        val card = if (isArm64Guest) "virtio-gpu-gl-pci" else "virtio-vga-gl"
        return QemuGpuProbeResult(card, "VIRGL_HOST_BLOBS", false, false, "Venus unavailable; fell back cleanly to VirGL 3D.")
    }
    val safe2d = if (isArm64Guest) {
        if (requestedVga == "ramfb") "ramfb" else "virtio-gpu-pci"
    } else {
        if (requestedVga.startsWith("qxl")) "qxl-vga" else "virtio-gpu-pci"
    }
    return QemuGpuProbeResult(safe2d, "STANDARD_2D", false, false, "Headless/no-DRM QEMU build detected; safe 2D fallback ($safe2d) selected.")
}

data class QemuPreFlightStatus(
    val nativeLibraryDir: String,
    val aarch64BinaryPath: String,
    val aarch64BinaryExists: Boolean,
    val aarch64BinaryExecutable: Boolean,
    val x8664BinaryPath: String,
    val x8664BinaryExists: Boolean,
    val x8664BinaryExecutable: Boolean,
    val i386BinaryPath: String,
    val i386BinaryExists: Boolean,
    val i386BinaryExecutable: Boolean,
    val qemuImgBinaryPath: String,
    val qemuImgBinaryExists: Boolean,
    val kvmDeviceExists: Boolean,
    val kvmAccessible: Boolean,
    val recommendedAccel: String,
    val gunyahDeviceExists: Boolean = false,
    val gunyahAccessible: Boolean = false,
    val avfSupported: Boolean = false,
    val avfStatusSummary: String = "",
    val installedNativeSoFiles: List<String> = emptyList(),
    val missingTermuxSharedLibs: List<String> = emptyList(),
    val engineReports: List<EngineAvailabilityReport> = emptyList(),
    val bundledRomCount: Int = 0,
    val qemuShareDir: String = "",
    val virglServerExists: Boolean = false,
    val capabilities: QemuCapabilities = QemuCapabilities()
)

/**
 * Ready-to-use VM Configuration Presets tuned for Snapdragon ARM64 and multi-architecture guests.
 */
data class VmConfigurationPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultVmName: String,
    val osFamily: String,
    val recommendedOsTheme: OsVisualTheme,
    val engineType: String,
    val architecture: String,
    val recommendedCores: Int,
    val recommendedRamMb: Int,
    val recommendedDiskSizeGb: Int,
    val displayBackend: String,
    val virglOpenGlEs: Boolean,
    val turnipZinkEnabled: Boolean,
    val vGpuEnabled: Boolean,
    val gpuAccelMode: String,
    val bootloaderMode: String,
    val performancePreset: String,
    val tcgTbSizeMb: Int,
    val diskCacheMode: String,
    val diskAioMode: String,
    val ioThreadEnabled: Boolean,
    val virtioMultiQueue: Boolean,
    val virtioRngEnabled: Boolean,
    val virtioBalloonEnabled: Boolean,
    val cpuExtraFlags: String,
    val customCliFlags: String,
    val vgaCard: String = "virtio-gpu-pci",
    val enable3dAcceleration: Boolean = true,
    val nicModel: String = "virtio-net-pci",
    val storageController: String = "virtio-blk",
    val usbController: String = "qemu-xhci",
    val hidDeviceMode: String = "VIRTIO_AND_USB",
    val cpuModel: String = "AUTO_FAST",
    val audioDevice: String = "intel-hda",
    val audioBackend: String = "android_live",
    val displayResolution: String = "1280x720",
    val recommendedL2CacheMb: Int = 0,
    val recommendedPortForwardRules: String = "tcp::2222-:22,tcp::8080-:80",
    val fastRdpMode: Boolean = false,
    val headlessNoVnc: Boolean = false,
    val legacyXpAcpiMode: Boolean = false,
    val disableAcpi: Boolean = false
)

object QemuCommandBuilder {

    const val ARCH_AARCH64 = "aarch64"
    const val ARCH_X86_64 = "x86_64"
    const val ARCH_I386 = "i386"

    /**
     * Maximum auto/launch vCPU count under software MTTCG (`!useKvm`).
     * Capping TCG guests at 4 cores on 8-core Snapdragon/ARM64 SoCs leaves 4 host cores
     * free for DXVK/Vulkan, SnapQGE composition, AAudio, and Android SurfaceFlinger.
     */
    const val MAX_AUTO_TCG_VCPUS = 4

    /**
     * Computes a non-hardcoded host-aware TCG vCPU ceiling so low-core devices also retain
     * host headroom for SurfaceFlinger/audio while 8+ core devices cap at [MAX_AUTO_TCG_VCPUS].
     */
    fun defaultMaxTcgVcpus(hostLogicalCores: Int = Runtime.getRuntime().availableProcessors()): Int {
        val safeHost = hostLogicalCores.coerceAtLeast(1)
        val halfHost = (safeHost / 2).coerceAtLeast(1)
        return halfHost.coerceAtMost(MAX_AUTO_TCG_VCPUS)
    }

    fun resolveSafeVcpuCount(
        requestedCores: Int,
        useKvm: Boolean,
        isAcpiDisabled: Boolean = false,
        maxTcgVcpus: Int = MAX_AUTO_TCG_VCPUS
    ): Int {
        if (isAcpiDisabled) return 1
        val clamped = requestedCores.coerceAtLeast(1)
        val tcgCap = maxTcgVcpus.coerceAtLeast(1)
        return if (useKvm) clamped else clamped.coerceAtMost(tcgCap)
    }

    /**
     * Produces a transient in-memory copy of [vm] for one-tap "Safe 2D Boot" recovery:
     * forces `-vga std` + VNC display (routing to stock `libqemu-system-x86_64.so` and bypassing
     * `vmvga`, DXVK, and SnapQGE AHB completely) without modifying the saved Room entity,
     * disk image, storage controller, RAM, bootloader, or USB controller.
     */
    fun applySafe2dBootOverrides(vm: VirtualMachineEntity): VirtualMachineEntity = vm.copy(
        vgaCard = "std",
        enable3dAcceleration = false,
        virglOpenGlEs = false,
        gpuAccelMode = "STANDARD_2D",
        displayBackend = DISPLAY_VNC,
        snapQgeAhbEnabled = false
    )

    private val PURE_2D_VGA_CARDS = setOf(
        "std", "cirrus-vga", "qxl-vga", "qxl", "ramfb", "bochs-display",
        "secondary-vga", "intel-hd-graphics", "ati-vga", "ati-rage128", "ati-rv100",
        "retro-3dfx-softgpu"
    )

    private val VGPU_3D_CAPABLE_CARDS = setOf(
        QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
        "vmvga", "vmware-svga-3d", "win7-aero-svga3d", "win7-aero-virgl",
        "virtio-gpu-gl-pci", "virtio-gpu-gl-venus", "virtio-vga-gl", "virtio-vga-venus",
        "virtio-gpu-rutabaga", "intel-gvt-vgpu"
    )

    /**
     * Returns true only when [vm] uses a 3D/vGPU adapter capable of producing AHardwareBuffer
     * frames. Pure 2D adapters (std, cirrus-vga, qxl, ramfb, ati-*, bochs-display, non-3D
     * virtio/vmware) return false so SnapQGE binds directly to 2D-memfd without AHB fences.
     */
    fun supportsAhbDirectDisplay(vm: VirtualMachineEntity): Boolean {
        val card = vm.vgaCard.trim().lowercase()
        if (card.isBlank() || card in PURE_2D_VGA_CARDS) return false
        if (!vm.enable3dAcceleration && !vm.virglOpenGlEs) return false
        if (card in VGPU_3D_CAPABLE_CARDS) return true
        return card == "virtio-gpu-pci" || card == "virtio-vga" || card == "vmware-svga"
    }

    /**
     * Returns the default display backend for a GPU adapter / preset.
     * Defaults all non-VNC 2D and vGPU profiles to [DISPLAY_QGE] while preserving
     * explicit opt-in backends ([DISPLAY_RDP], [DISPLAY_SPICE], [DISPLAY_VNC], etc.).
     */
    fun defaultDisplayBackendForAdapter(requestedBackend: String? = null): String {
        val normalized = requestedBackend?.trim()?.uppercase().orEmpty()
        return when (normalized) {
            DISPLAY_RDP -> DISPLAY_RDP
            DISPLAY_SPICE -> DISPLAY_SPICE
            DISPLAY_VNC -> DISPLAY_VNC
            DISPLAY_SDL2 -> DISPLAY_SDL2
            DISPLAY_SDL_NATIVE -> DISPLAY_SDL_NATIVE
            DISPLAY_QGE, "" -> DISPLAY_QGE
            else -> DISPLAY_QGE
        }
    }

    const val DISPLAY_QGE = "QGE"
    const val DISPLAY_SDL2 = "SDL2"
    const val DISPLAY_SDL_NATIVE = "SDL_NATIVE"
    const val DISPLAY_SPICE = "SPICE"
    const val DISPLAY_VNC = "VNC"
    const val DISPLAY_RDP = "RDP"

    val DISPLAY_BACKEND_OPTIONS = listOf(
        DISPLAY_QGE to "QGE Native (Zero-Copy AHB/memfd)",
        DISPLAY_VNC to "VNC Standard (In-App / External VNC)",
        DISPLAY_SPICE to "SPICE 60Hz + Live Preview (QXL/aSPICE)",
        DISPLAY_SDL2 to "Native SurfaceView (Triple-Buffered VNC 60/120Hz)",
        DISPLAY_SDL_NATIVE to "QEMU SDL + GL (Termux-X11 DISPLAY=:0 VirGL 3D)",
        DISPLAY_RDP to "RDP 60 FPS + Win7 Aero (Port 3389)"
    )

    fun availableDisplayBackendOptions(supportsNativeSdl: Boolean): List<Pair<String, String>> {
        return if (supportsNativeSdl) {
            DISPLAY_BACKEND_OPTIONS
        } else {
            DISPLAY_BACKEND_OPTIONS.filterNot { it.first == DISPLAY_SDL_NATIVE }
        }
    }

    /**
     * Parses the stdout/stderr output of `qemu-system-* -display help`, `-audiodev help`, or `-accel help`
     * into a normalized lowercase set of supported backend/accelerator identifiers.
     */
    fun parseQemuHelpListOutput(rawOutput: String): Set<String> {
        if (rawOutput.isBlank()) return emptySet()
        return rawOutput.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.endsWith(":") &&
                    !line.contains(" ") &&
                    !line.startsWith("-") &&
                    line.all { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' }
            }
            .map { it.lowercase() }
            .toSet()
    }

    /**
     * Parses `qemu-system-* -device help` output lines (`name "virtio-balloon-pci", bus PCI, ...`)
     * into a normalized lowercase set of compiled-in device names.
     */
    fun parseQemuDeviceHelpOutput(rawOutput: String): Set<String> {
        if (rawOutput.isBlank()) return emptySet()
        val rx = Regex("""name\s+"([A-Za-z0-9._-]+)"""")
        return rx.findAll(rawOutput)
            .map { it.groupValues[1].lowercase() }
            .toSet()
    }

    /**
     * Filters QEMU command-line arguments against live probed binary capabilities so
     * custom/trimmed QEMU builds never hard-crash on unsupported `virtio-balloon-pci`,
     * `virtio-scsi-pci`, `iothread`, or `spice` flags.
     */
    fun filterCommandArgsForCapabilities(
        args: List<String>,
        capabilities: QemuCapabilities
    ): List<String> {
        if (!capabilities.probeSucceeded) return args
        val stripBalloon = capabilities.supportedDevices.isNotEmpty() && !capabilities.supportsVirtioBalloon
        val stripScsi = capabilities.supportedDevices.isNotEmpty() && !capabilities.supportsVirtioScsi
        val stripIoThread = capabilities.supportedDevices.isNotEmpty() && !capabilities.supportsIoThread
        val stripSpice = capabilities.supportedDisplayBackends.isNotEmpty() && !capabilities.supportsSpiceDisplay
        val stripPulse = capabilities.supportedAudioBackends.isNotEmpty() && !capabilities.supportsPulseAudio
        val stripAAudio = capabilities.supportedAudioBackends.isNotEmpty() && !capabilities.supportsAAudio
        if (!stripBalloon && !stripScsi && !stripIoThread && !stripSpice && !stripPulse && !stripAAudio) return args

        val out = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val tok = args[i]
            val next = args.getOrNull(i + 1)
            when {
                stripIoThread && tok == "-object" && next != null && next.startsWith("iothread") -> {
                    i += 2
                }
                stripBalloon && tok == "-device" && next != null && next.lowercase().startsWith("virtio-balloon") -> {
                    i += 2
                }
                stripScsi && tok == "-device" && next != null && next.lowercase().startsWith("virtio-scsi") -> {
                    i += 2
                }
                stripSpice && tok == "-spice" && next != null -> {
                    i += 2
                }
                stripSpice && tok == "-audiodev" && next != null && next.lowercase().startsWith("spice,") -> {
                    out.add(tok)
                    out.add("none," + next.substringAfter(","))
                    i += 2
                }
                stripPulse && tok == "-audiodev" && next != null && next.lowercase().startsWith("pa,") -> {
                    out.add(tok)
                    out.add("none," + next.substringAfter(","))
                    i += 2
                }
                stripAAudio && tok == "-audiodev" && next != null && next.lowercase().startsWith("aaudio,") -> {
                    out.add(tok)
                    out.add("none," + next.substringAfter(","))
                    i += 2
                }
                stripIoThread && tok == "-device" && next != null && next.contains("iothread=", ignoreCase = true) -> {
                    val cleaned = next.split(",")
                        .filterNot { it.startsWith("iothread=", ignoreCase = true) }
                        .joinToString(",")
                    out.add(tok)
                    out.add(cleaned)
                    i += 2
                }
                else -> {
                    out.add(tok)
                    i++
                }
            }
        }
        return out
    }

    data class QemuValidationIssue(
        val code: String,
        val severity: String, // "ERROR" or "WARN"
        val message: String,
        val autoRepairHint: String
    )

    data class QemuLaunchValidationReport(
        val valid: Boolean,
        val errors: List<QemuValidationIssue>,
        val warnings: List<QemuValidationIssue>
    ) {
        val allIssues: List<QemuValidationIssue> get() = errors + warnings
    }

    /**
     * Hard pre-launch Anti-BSOD validator for QEMU command lines & VM configs.
     * Catches:
     *  1. Conflicting dual primary GPUs (`qxl-vga` + `virtio-gpu-pci`/`virtio-vga`/`vmware-svga`).
     *  2. Broken `-numa node` splits whose sum does not match guest `-m` RAM.
     *  3. Unstable TCG CPU flags (`-cpu host` or `avx`/`avx2`/`avx512` under software `-accel tcg`).
     *  4. Mismatched UEFI firmware architecture (ARM64 AAVMF/QEMU_EFI on x86, or OVMF x86 on ARM64).
     *  5. Guest RAM exceeding safe live host `MemAvailable` headroom (>80% risks instant LMKD kill).
     */
    fun validateLaunchConfig(
        vm: VirtualMachineEntity,
        commandArgs: List<String>,
        availableHostRamMb: Int = -1,
        uefiFirmwarePath: String? = null
    ): QemuLaunchValidationReport {
        val errors = mutableListOf<QemuValidationIssue>()
        val warnings = mutableListOf<QemuValidationIssue>()

        val primaryGpuDevs = mutableListOf<String>()
        var isSoftwareTcg = false
        var cpuArg = ""
        var guestRamMb = vm.ramLimitMb
        val numaNodeMemValues = mutableListOf<Int>()
        var malformedNuma = false

        var i = 0
        while (i < commandArgs.size) {
            val tok = commandArgs[i]
            val next = commandArgs.getOrNull(i + 1).orEmpty()
            when (tok) {
                "-accel" -> {
                    if (next.lowercase().startsWith("tcg")) isSoftwareTcg = true
                    i += 2
                }
                "-cpu" -> {
                    cpuArg = next
                    i += 2
                }
                "-m" -> {
                    val mVal = next.substringBefore(",").trim().lowercase()
                    guestRamMb = when {
                        mVal.endsWith("g") -> (mVal.dropLast(1).toIntOrNull() ?: 0) * 1024
                        mVal.endsWith("m") -> mVal.dropLast(1).toIntOrNull() ?: guestRamMb
                        else -> mVal.toIntOrNull() ?: guestRamMb
                    }
                    i += 2
                }
                "-vga" -> {
                    if (!next.equals("none", ignoreCase = true) && next.isNotBlank()) {
                        primaryGpuDevs.add("-vga $next")
                    }
                    i += 2
                }
                "-device" -> {
                    val devName = next.substringBefore(",").lowercase()
                    if (devName in setOf(
                            "qxl-vga", "virtio-gpu-pci", "virtio-gpu-gl-pci", "virtio-vga",
                            "virtio-vga-gl", "vmware-svga", "cirrus-vga", "ati-vga",
                            "bochs-display", "ramfb", "vga"
                        )
                    ) {
                        primaryGpuDevs.add(devName)
                    }
                    i += 2
                }
                "-numa" -> {
                    val low = next.lowercase()
                    if (low.startsWith("node")) {
                        val memMatch = Regex("""mem=([0-9]+)([gm]?)""").find(low)
                        if (memMatch != null) {
                            val raw = memMatch.groupValues[1].toIntOrNull() ?: 0
                            val unit = memMatch.groupValues[2]
                            numaNodeMemValues.add(if (unit == "g") raw * 1024 else raw)
                        } else if (low.contains("mem=")) {
                            malformedNuma = true
                        }
                    }
                    i += 2
                }
                else -> i++
            }
        }

        // 1. Conflicting Dual Primary GPUs (allow ramfb + virtio-gpu-pci only on ARM64 UEFI setup)
        val nonRamfbGpus = primaryGpuDevs.filterNot { it == "ramfb" }
        if (nonRamfbGpus.size > 1) {
            errors += QemuValidationIssue(
                code = "DUAL_PRIMARY_GPU_CONFLICT",
                severity = "ERROR",
                message = "Conflicting primary GPUs detected (${nonRamfbGpus.joinToString(" + ")}) — causes Windows VIDEO_TDR_FAILURE / Code 12 BSOD.",
                autoRepairHint = "Keep only a single primary GPU device and remove extra -vga or -device GPU flags."
            )
        }

        // 2. Broken NUMA split
        if (malformedNuma) {
            errors += QemuValidationIssue(
                code = "BROKEN_NUMA_SYNTAX",
                severity = "ERROR",
                message = "Malformed -numa node memory specification in custom CLI flags.",
                autoRepairHint = "Remove invalid -numa flags from custom CLI options."
            )
        } else if (numaNodeMemValues.isNotEmpty() && numaNodeMemValues.sum() != guestRamMb) {
            errors += QemuValidationIssue(
                code = "BROKEN_NUMA_SPLIT",
                severity = "ERROR",
                message = "NUMA node memory total (${numaNodeMemValues.sum()} MB) does not match guest RAM (${guestRamMb} MB).",
                autoRepairHint = "Remove mismatched -numa flags or ensure node sizes sum to ${guestRamMb}M."
            )
        }

        // 3. Unstable CPU flags under software TCG
        if (isSoftwareTcg && cpuArg.isNotBlank()) {
            val cpuLow = cpuArg.lowercase()
            if (cpuLow == "host" || cpuLow.startsWith("host,")) {
                errors += QemuValidationIssue(
                    code = "TCG_HOST_CPU_INVALID",
                    severity = "ERROR",
                    message = "'-cpu host' cannot run under software TCG acceleration (requires /dev/kvm).",
                    autoRepairHint = "Switch CPU model to AUTO_FAST / qemu64 / max,pauth-impdef=on."
                )
            }
            val hasUnstableAvx = Regex("""(\+avx\b|\+avx2\b|\+avx512|,avx=on|,avx2=on|,avx512)""").containsMatchIn(cpuLow)
            if (hasUnstableAvx && (vm.architecture == ARCH_X86_64 || vm.architecture == ARCH_I386)) {
                errors += QemuValidationIssue(
                    code = "TCG_UNSTABLE_AVX_FLAGS",
                    severity = "ERROR",
                    message = "Explicit AVX/AVX2/AVX-512 flags under software TCG ('$cpuArg') cause guest ILLEGAL_INSTRUCTION BSODs.",
                    autoRepairHint = "Strip +avx/+avx2/+avx512 flags from cpuExtraFlags when using software TCG."
                )
            }
        }

        // 4. Mismatched UEFI firmware architecture
        val fwPath = (uefiFirmwarePath ?: vm.uefiBiosUri).orEmpty().lowercase()
        if (fwPath.isNotBlank()) {
            val looksArmFw = fwPath.contains("aavmf") || fwPath.contains("qemu_efi") || fwPath.contains("arm64") || fwPath.contains("aarch64")
            val looksX86Fw = fwPath.contains("ovmf") || fwPath.contains("x86_64") || fwPath.contains("x64") || fwPath.contains("seabios")
            if (vm.architecture == ARCH_AARCH64 && looksX86Fw && !looksArmFw) {
                errors += QemuValidationIssue(
                    code = "FIRMWARE_ARCH_MISMATCH",
                    severity = "ERROR",
                    message = "x86/OVMF firmware ('$fwPath') is incompatible with aarch64 VM.",
                    autoRepairHint = "Clear custom UEFI path to use bundled ARM64 QEMU_EFI.fd."
                )
            } else if ((vm.architecture == ARCH_X86_64 || vm.architecture == ARCH_I386) && looksArmFw && !looksX86Fw) {
                errors += QemuValidationIssue(
                    code = "FIRMWARE_ARCH_MISMATCH",
                    severity = "ERROR",
                    message = "ARM64 AAVMF/QEMU_EFI firmware ('$fwPath') is incompatible with ${vm.architecture} VM.",
                    autoRepairHint = "Clear custom UEFI path to use bundled x86 OVMF/SeaBIOS."
                )
            }
        }

        // 5. Guest RAM exceeding live host MemAvailable safety cap
        if (availableHostRamMb > 0) {
            val safeCapMb = computeSafeRamCapMb(availableHostRamMb)
            if (guestRamMb > safeCapMb) {
                errors += QemuValidationIssue(
                    code = "RAM_EXCEEDS_HOST_HEADROOM",
                    severity = "ERROR",
                    message = "Guest RAM (${guestRamMb} MB) exceeds safe live MemAvailable cap (${safeCapMb} MB of ${availableHostRamMb} MB free) — risks immediate Android LMKD kill.",
                    autoRepairHint = "Clamp guest RAM to ${safeCapMb} MB."
                )
            } else if (guestRamMb > (availableHostRamMb * 68 / 100).coerceAtLeast(512)) {
                warnings += QemuValidationIssue(
                    code = "RAM_TIGHT_HEADROOM",
                    severity = "WARN",
                    message = "Guest RAM (${guestRamMb} MB) uses >68% of live free RAM (${availableHostRamMb} MB); VirtIO-Balloon reclaim recommended.",
                    autoRepairHint = "Enable virtioBalloonEnabled for dynamic RAM reclamation."
                )
            }
        }

        return QemuLaunchValidationReport(
            valid = errors.isEmpty(),
            errors = errors,
            warnings = warnings
        )
    }

    /**
     * Deterministically repairs Anti-BSOD validation issues on a [VirtualMachineEntity] before launch
     * and returns the repaired entity paired with human-readable repair log lines.
     */
    fun autoRepairLaunchConfig(
        vm: VirtualMachineEntity,
        isSoftwareTcg: Boolean = true,
        availableHostRamMb: Int = -1
    ): Pair<VirtualMachineEntity, List<String>> {
        var fixed = vm
        val repairs = mutableListOf<String>()

        if (isSoftwareTcg && fixed.cpuModel.equals("host", ignoreCase = true)) {
            fixed = fixed.copy(cpuModel = "AUTO_FAST")
            repairs += "Replaced '-cpu host' with AUTO_FAST for software TCG."
        }
        if (isSoftwareTcg && Regex("""(\+avx\b|\+avx2\b|\+avx512|,?avx=on|,?avx2=on)""", RegexOption.IGNORE_CASE).containsMatchIn(fixed.cpuExtraFlags)) {
            val cleanedFlags = fixed.cpuExtraFlags
                .split(",")
                .filterNot { tok ->
                    val l = tok.trim().lowercase()
                    l.contains("avx")
                }
                .joinToString(",")
            fixed = fixed.copy(cpuExtraFlags = cleanedFlags)
            repairs += "Stripped unstable AVX flags from cpuExtraFlags under software TCG."
        }
        if (fixed.customCliFlags.contains("-numa", ignoreCase = true)) {
            val cleanedCli = fixed.customCliFlags
                .replace(Regex("""-numa\s+\S+"""), "")
                .trim()
            if (cleanedCli != fixed.customCliFlags) {
                fixed = fixed.copy(customCliFlags = cleanedCli)
                repairs += "Removed conflicting -numa custom CLI flags."
            }
        }
        val fwPath = fixed.uefiBiosUri.orEmpty().lowercase()
        if (fwPath.isNotBlank()) {
            val looksArmFw = fwPath.contains("aavmf") || fwPath.contains("qemu_efi") || fwPath.contains("arm64") || fwPath.contains("aarch64")
            val looksX86Fw = fwPath.contains("ovmf") || fwPath.contains("x86_64") || fwPath.contains("x64") || fwPath.contains("seabios")
            if ((fixed.architecture == ARCH_AARCH64 && looksX86Fw && !looksArmFw) ||
                ((fixed.architecture == ARCH_X86_64 || fixed.architecture == ARCH_I386) && looksArmFw && !looksX86Fw)
            ) {
                fixed = fixed.copy(uefiBiosUri = null)
                repairs += "Cleared mismatched UEFI firmware path for ${fixed.architecture}."
            }
        }
        if (isLegacyWindows7OrOlderX86(fixed) &&
            (fixed.usbController.equals("qemu-xhci", ignoreCase = true) || fixed.usbController.isBlank())
        ) {
            fixed = fixed.copy(usbController = "piix3-usb-uhci")
            repairs += "Routed x86 Windows 7/Vista/XP USB controller to piix3-usb-uhci (bus=uhci.0)."
        }
        if (fixed.primaryImageFormat.equals("QCOW2", ignoreCase = true) &&
            fixed.diskCacheMode.equals("unsafe", ignoreCase = true)
        ) {
            fixed = fixed.copy(diskCacheMode = "writeback")
            repairs += "Upgraded QCOW2 disk cache from 'unsafe' to 'writeback' to prevent refcount/NTFS corruption on crash or reset."
        }
        if (isSoftwareTcg && fixed.cpuCores > MAX_AUTO_TCG_VCPUS) {
            val configuredCores = fixed.cpuCores
            fixed = fixed.copy(cpuCores = MAX_AUTO_TCG_VCPUS)
            repairs += formatVcpuClampRepairNote(
                vm = fixed,
                configuredCores = configuredCores,
                launchedCores = MAX_AUTO_TCG_VCPUS,
                isSoftwareTcg = isSoftwareTcg
            )
        }
        if (availableHostRamMb > 0) {
            val safeCapMb = computeSafeRamCapMb(availableHostRamMb)
            if (fixed.ramLimitMb > safeCapMb) {
                fixed = fixed.copy(ramLimitMb = safeCapMb)
                val capReason = if (availableHostRamMb > 3584) "leaving 768 MB host headroom" else "80% of live MemAvailable"
                repairs += "Clamped guest RAM from ${vm.ramLimitMb} MB to ${safeCapMb} MB ($capReason)."
            }
        }
        return fixed to repairs
    }

    internal fun formatVcpuClampRepairNote(
        vm: VirtualMachineEntity,
        configuredCores: Int,
        launchedCores: Int,
        isSoftwareTcg: Boolean
    ): String {
        val hint = "${vm.name} ${vm.osFamily} ${vm.primaryImageName}".lowercase(java.util.Locale.ROOT)
        val isWin7 = hint.contains("win7") || hint.contains("win 7") || hint.contains("windows 7")
        return when {
            isSoftwareTcg && isWin7 ->
                "Clamped ${vm.architecture} Windows 7 TCG vCPUs from $configuredCores to $launchedCores for stability/thermals"
            isSoftwareTcg ->
                "Clamped ${vm.architecture} software TCG vCPUs from $configuredCores to $launchedCores for stability/thermals"
            else ->
                "Clamped ${vm.architecture} vCPUs from $configuredCores to $launchedCores for stability/thermals"
        }
    }

    /**
     * Computes the safe guest `-m` ceiling from live `MemAvailable`.
     * Above 3.5 GB (`3584 MB`) free, reserve a fixed 768 MB Android LMKD margin instead of
     * discarding a full 20% (>720–1200 MB) so a 3072 MB Windows 7 VM isn't over-clamped.
     */
    fun computeSafeRamCapMb(availableHostRamMb: Int): Int {
        if (availableHostRamMb <= 0) return 512
        val pctCap = availableHostRamMb * 80 / 100
        return if (availableHostRamMb > 3584) {
            maxOf(pctCap, availableHostRamMb - 768).coerceAtLeast(512)
        } else {
            pctCap.coerceAtLeast(512)
        }
    }

    /**
     * Clamps a QMP `balloon` target strictly inside `[minMb..launchedRamMb]` so QEMU is never
     * asked to inflate above its actual launched `-m` ceiling.
     */
    fun clampBalloonTargetMb(requestedMb: Int, launchedRamMb: Int, minMb: Int = 512): Int {
        val safeMax = launchedRamMb.coerceAtLeast(64)
        val safeMin = minMb.coerceAtMost(safeMax)
        return requestedMb.coerceIn(safeMin, safeMax)
    }

    /**
     * Strips `order=...` from `-boot` whenever any drive/CD-ROM emits `bootindex=`, preventing
     * conflicting boot order directives in SeaBIOS/QEMU.
     */
    fun stripConflictingBootOrderWhenBootIndexPresent(args: MutableList<String>) {
        val hasBootIndex = args.any { it.contains("bootindex=", ignoreCase = true) }
        if (!hasBootIndex) return
        val hasPxeBootOrder = (0 until args.size - 1).any { i ->
            args[i] == "-boot" && args[i + 1].split(",").any {
                it.startsWith("order=n", ignoreCase = true)
            }
        }
        if (hasPxeBootOrder) {
            for (i in args.indices) {
                if (args[i].contains("bootindex=", ignoreCase = true)) {
                    args[i] = args[i]
                        .split(",")
                        .filter { !it.startsWith("bootindex=", ignoreCase = true) }
                        .joinToString(",")
                }
            }
            return
        }
        for (i in 0 until args.size - 1) {
            if (args[i] == "-boot") {
                val filtered = args[i + 1]
                    .split(",")
                    .filter { it.isNotBlank() && !it.startsWith("order=", ignoreCase = true) }
                    .joinToString(",")
                args[i + 1] = filtered.ifBlank { "menu=on" }
            }
        }
    }

    /**
     * Verifies both QEMU `-accel help` binary support and host `/dev/gunyah` or `/dev/kvm` readability
     * before selecting `-accel gunyah` or `-accel kvm`. Always falls back to Multi-Threaded TCG
     * (`tcg,thread=multi,tb-size=<tbSizeMb>`) if the accelerator is unsupported or the device node is unreadable.
     */
    fun resolveSafeQemuAccelerator(
        useKvmIfAvailable: Boolean,
        kvmAccessible: Boolean,
        gunyahAccessible: Boolean = false,
        preferGunyahIfSupported: Boolean = false,
        qemuCapabilities: QemuCapabilities = QemuCapabilities(),
        tbSizeMb: Int = 512
    ): String {
        val safeTb = tbSizeMb.coerceIn(128, 2048)
        return when {
            preferGunyahIfSupported && gunyahAccessible && qemuCapabilities.supportsGunyahAccel ->
                "gunyah"
            useKvmIfAvailable && kvmAccessible && qemuCapabilities.supportsKvmAccel ->
                "kvm,kernel-irqchip=on"
            else ->
                "tcg,thread=multi,tb-size=$safeTb"
        }
    }

    /**
     * Selectable TCG Translation Block cache sizes (`0` = Auto).
     */
    val TCG_TB_SIZE_OPTIONS: List<Pair<Int, String>> = listOf(
        0 to "Auto",
        128 to "128 MB",
        256 to "256 MB",
        512 to "512 MB",
        1024 to "1024 MB"
    )

    /**
     * Dynamically scales QEMU's MTTCG JIT Translation Block cache (`tb-size`) to host device RAM
     * so 8–12 GB+ phones stop thrashing JIT blocks during OS boot/desktop use (256–512 MiB)
     * while lower-RAM devices stay safely at 128 MiB without triggering Android's LMKD.
     */
    fun computeDynamicTcgTbSizeMb(availableHostRamMb: Int): Int = when {
        availableHostRamMb >= 10_240 -> 512
        availableHostRamMb >= 7_168 -> 384
        availableHostRamMb >= 5_120 -> 256
        else -> 128
    }

    /**
     * Resolves the effective MTTCG `tb-size` (in MiB) with Android LMK safety clamping so
     * `guestRamMb + tbSizeMb` always leaves comfortable host headroom:
     * - In `Auto` mode (`configuredTbSizeMb <= 0`): picks `512 MB` for 64-bit Windows 7–11 when
     *   host `MemAvailable` headroom is high, stepping down cleanly to `256 MB` or `128 MB`.
     * - When explicitly configured (`128`, `256`, `512`, `1024 MB`): honors the user's choice up to
     *   the LMK-safe ceiling derived from live `availableHostRamMb - guestRamMb`.
     */
    fun resolveEffectiveTcgTbSizeMb(
        configuredTbSizeMb: Int,
        guestRamMb: Int,
        availableHostRamMb: Int?,
        is64BitWindows: Boolean,
        is39BitHost: Boolean = false
    ): Int {
        val headroomAfterGuestMb = if (availableHostRamMb != null && availableHostRamMb > 0) {
            (availableHostRamMb - guestRamMb.coerceAtLeast(256)).coerceAtLeast(0)
        } else {
            2_560
        }
        val safeMaxTb = when {
            headroomAfterGuestMb >= 6_144 -> if (is39BitHost) 512 else 1_536
            headroomAfterGuestMb >= 2_048 -> if (is39BitHost) 512 else 1_024
            headroomAfterGuestMb >= 1_280 -> 512
            headroomAfterGuestMb >= 768 -> 256
            else -> 128
        }
        val requested = if (configuredTbSizeMb <= 0) {
            when {
                is64BitWindows -> 512
                headroomAfterGuestMb >= 2_560 -> if (is39BitHost) 256 else 512
                headroomAfterGuestMb >= 1_280 -> 256
                else -> 128
            }
        } else {
            configuredTbSizeMb.coerceIn(128, 2_048)
        }
        return requested.coerceIn(128, safeMaxTb)
    }

    /**
     * Extracts the effective `tb-size=<N>` value from a built QEMU command argument list, if present.
     */
    fun extractLaunchedTcgTbSizeMb(commandArgs: List<String>): Int? {
        val accelIdx = commandArgs.indexOf("-accel")
        if (accelIdx >= 0 && accelIdx + 1 < commandArgs.size) {
            val match = Regex("""tb-size=(\d+)""").find(commandArgs[accelIdx + 1])
            return match?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
        return null
    }

    /**
     * Clamps the `-accel tcg,...,tb-size=<N>` token inside an existing command list against
     * live host `MemAvailable` and returns `(updatedArgs, effectiveTbSizeMb)`.
     */
    fun clampCommandTcgTbSizeToHeadroom(
        commandArgs: List<String>,
        configuredTbSizeMb: Int,
        launchedRamMb: Int,
        availableHostRamMb: Int,
        is64BitWindows: Boolean,
        is39BitHost: Boolean = false
    ): Pair<List<String>, Int?> {
        val accelIdx = commandArgs.indexOf("-accel")
        if (accelIdx < 0 || accelIdx + 1 >= commandArgs.size) return commandArgs to null
        val accelVal = commandArgs[accelIdx + 1]
        if (!accelVal.startsWith("tcg")) return commandArgs to null
        val targetTb = resolveEffectiveTcgTbSizeMb(
            configuredTbSizeMb = configuredTbSizeMb,
            guestRamMb = launchedRamMb,
            availableHostRamMb = availableHostRamMb,
            is64BitWindows = is64BitWindows,
            is39BitHost = is39BitHost
        )
        val updatedAccel = if (accelVal.contains("tb-size=")) {
            accelVal.replace(Regex("""tb-size=\d+"""), "tb-size=$targetTb")
        } else {
            "$accelVal,tb-size=$targetTb"
        }
        if (updatedAccel == accelVal) return commandArgs to targetTb
        val mutable = commandArgs.toMutableList()
        mutable[accelIdx + 1] = updatedAccel
        return mutable to targetTb
    }

    data class QemuSmpTopology(
        val cores: Int,
        val sockets: Int = 1,
        val threads: Int = 1
    ) {
        fun toQemuSmpArg(): String = "cores=$cores,threads=$threads,sockets=$sockets"
    }

    /**
     * Prevents oversubscribing guest vCPUs onto slow efficiency cores on Android big.LITTLE /
     * tri-cluster SoCs. Caps default auto-SMP to detected performance/prime cores (1..8).
     */
    fun computeBigCoreSmpCap(
        hostTotalCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
        detectedPerformanceCores: Int? = null
    ): QemuSmpTopology {
        val perfCap = when {
            detectedPerformanceCores != null && detectedPerformanceCores > 0 ->
                detectedPerformanceCores.coerceIn(1, hostTotalCores.coerceAtLeast(1))
            hostTotalCores >= 8 -> (hostTotalCores / 2).coerceIn(4, 6)
            hostTotalCores >= 6 -> 4
            hostTotalCores >= 4 -> 3
            else -> hostTotalCores.coerceAtLeast(1)
        }.coerceIn(1, 8)
        return QemuSmpTopology(cores = perfCap, sockets = 1, threads = 1)
    }

    /**
     * Recommends the fastest, safest storage controller by guest OS profile:
     * - Legacy OSes (WinXP/7/95/98/DOS/older BSDs): strict IDE/AHCI compatibility
     * - Windows 11 ARM64 installer: NVMe (`stornvme.sys` inbox)
     * - Modern Linux & Windows 10/11 x86_64: `virtio-scsi` (`virtio-scsi-pci` + `scsi-hd` + TRIM/unmap)
     */
    fun recommendModernStorageController(
        osFamily: String,
        osHint: String = "",
        architecture: String = ARCH_X86_64,
        isLegacyOs: Boolean = false
    ): String {
        val hintLow = "$osFamily $osHint".lowercase()
        val legacyDetected = isLegacyOs || listOf(
            "xp", "win95", "win98", "windows 95", "windows 98", "win7", "windows 7",
            "vista", "dos", "freedos", "ms-dos", "win2000", "windows 2000", "nt4", "netbsd", "openbsd"
        ).any { hintLow.contains(it) }
        return when {
            legacyDetected -> if (hintLow.contains("win7") || hintLow.contains("windows 7") || hintLow.contains("vista")) "ahci" else "ide"
            architecture.equals(ARCH_AARCH64, ignoreCase = true) && osFamily.equals("Windows", ignoreCase = true) -> "nvme"
            else -> "virtio-scsi"
        }
    }

    /**
     * Guest mount helper exposing the host's `virtio-9p-pci` (`security_model=mapped-xattr`)
     * shared folder inside Linux VMs at `/mnt/android`.
     */
    fun buildVirtio9pGuestMountCommand(
        mountTag: String = "hostshare",
        guestMountPoint: String = "/mnt/android"
    ): String {
        val safeTag = mountTag.replace(Regex("[^A-Za-z0-9._-]"), "").ifBlank { "hostshare" }
        val safeMount = guestMountPoint.ifBlank { "/mnt/android" }
        return "mkdir -p $safeMount && mount -t 9p -o trans=virtio,version=9p2000.L $safeTag $safeMount"
    }

    /**
     * Strips any custom `-accel gunyah` or `-accel kvm` flags from user custom CLI flags
     * when the QEMU binary does not support that accelerator or the device node is unreadable,
     * preventing fatal startup crashes and preserving the safe TCG fallback.
     */
    fun sanitizeCustomAccelFlags(
        tokens: List<String>,
        kvmAccessible: Boolean,
        gunyahAccessible: Boolean,
        qemuCapabilities: QemuCapabilities
    ): List<String> {
        if (tokens.isEmpty()) return tokens
        val out = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok == "-accel" && i + 1 < tokens.size) {
                val accelSpec = tokens[i + 1].lowercase()
                val isGunyah = accelSpec.startsWith("gunyah")
                val isKvm = accelSpec.startsWith("kvm")
                val allowed = when {
                    isGunyah -> gunyahAccessible && qemuCapabilities.supportsGunyahAccel
                    isKvm -> kvmAccessible && qemuCapabilities.supportsKvmAccel
                    else -> true
                }
                if (allowed) {
                    out.add(tok)
                    out.add(tokens[i + 1])
                }
                i += 2
            } else if (tok.startsWith("-accel=")) {
                val accelSpec = tok.substringAfter("-accel=").lowercase()
                val isGunyah = accelSpec.startsWith("gunyah")
                val isKvm = accelSpec.startsWith("kvm")
                val allowed = when {
                    isGunyah -> gunyahAccessible && qemuCapabilities.supportsGunyahAccel
                    isKvm -> kvmAccessible && qemuCapabilities.supportsKvmAccel
                    else -> true
                }
                if (allowed) {
                    out.add(tok)
                }
                i++
            } else {
                out.add(tok)
                i++
            }
        }
        return out
    }

    fun spicePortForDisplayPort(displayPort: Int): Int {
        val base = displayPort.coerceIn(5900, 65500)
        return if (base >= 5930) base else (base + 30).coerceAtMost(65535)
    }

    fun rdpHostPortForDisplayPort(displayPort: Int): Int {
        val offset = (displayPort - 5900).coerceIn(0, 100)
        return 3389 + offset
    }

    val SUPPORTED_QEMU_AUDIO_BACKENDS = setOf("android_live", "aaudio", "none", "pa", "alsa", "wav", "spice", "jack")

    val AUDIO_BACKEND_OPTIONS = listOf(
        "android_live" to "Live Android Speakers / Bluetooth (44.1kHz Stereo)",
        "spice" to "SPICE Audio Stream (Zero-Drop with aSPICE)",
        "pa" to "PulseAudio Server (Termux / TCP 4713)",
        "none" to "Silent / Disabled (Max CPU Speed)"
    )

    val GPU_ACCEL_MODES = listOf(
        "VIRGL_OPENGL_ES" to "Standard VirGL 3D (Linux Mesa + Win11 viogpu3d/Triton)",
        "VIRGL_HOST_BLOBS" to "OpenGL 4.6 Host Blobs (hostmem=2G, blob)",
        "VULKAN_VENUS" to "Experimental Venus Vulkan 3D (hostmem=2G, blob, venus)",
        "VIRTIO_2D" to "2D High-Res (Win7/Win11 viogpudo)",
        "AERO_WDDM_3D" to "Win7 QXL 128MB High-Res + Mesa3D (OpenGL/D3D Apps)",
        "ZINK_TURNIP" to "Mesa Turnip + Zink (Adreno Vulkan -> GL)",
        "RUTABAGA_VULKAN" to "Rutabaga GFXStream Vulkan"
    )

    /**
     * Per-Windows-version virtual GPU compatibility matrix comparing official VMware virtual GPU
     * hardware generations against QEMU 11.1.4's actual compiled hardware 3D adapters.
     *
     * Important hardware fact: QEMU's `vmware-svga` device (`hw/display/vmware_vga.c`) ONLY emulates
     * 2D VMware SVGA-II (`PCI\VEN_15AD&DEV_0405`, `SVGA_CAP_3D=0`) — it does NOT emulate VMware's
     * 3D FIFO or SVGA3 (`PCI\VEN_15AD&DEV_0406`, HW v18+ WDDM 2.x). Installing VMware Tools WDDM
     * `vm3d` on QEMU `vmware-svga` triggers Device Manager Code 43. For genuine hardware 3D in QEMU,
     * use `virtio-vga-gl` / `win7-aero-virgl` (VirGL 3D) or `virtio-vga-venus` (Vulkan Venus 3D).
     */
    data class WindowsVersionGpuSpec(
        val windowsVersion: String,
        val officialVmwareHardware: String,
        val qemuRecommended3dCard: String,
        val qemuDriverStack: String,
        val notes: String
    )

    val WINDOWS_VERSION_GPU_MATRIX = listOf(
        WindowsVersionGpuSpec(
            windowsVersion = "Windows 98 / 2000 / XP",
            officialVmwareHardware = "SVGA-II 2D (PCI 15AD:0405 • XPDM vmx_svga.sys)",
            qemuRecommended3dCard = "vmware-svga",
            qemuDriverStack = "VMware Tools XPDM 2D + SoftGPU (DX9/OpenGL)",
            notes = "QEMU vmware-svga matches legacy 2D XPDM cleanly without WDDM."
        ),
        WindowsVersionGpuSpec(
            windowsVersion = "Windows Vista / 7 SP1",
            officialVmwareHardware = "SVGA-II + 3D FIFO (15AD:0405 • WDDM 1.1 vm3d.sys)",
            qemuRecommended3dCard = "win7-aero-virgl",
            qemuDriverStack = "VirtIO-VGA VirGL 3D (viogpu3d WDDM) or QXL 128MB + Mesa3D/SoftGPU",
            notes = "QEMU lacks SVGA_CAP_3D (vm3d causes Code 43). Use VirGL 3D for real hardware 3D or QXL 128MB for zero-Code-43 2D+SoftGPU."
        ),
        WindowsVersionGpuSpec(
            windowsVersion = "Windows 8 / 8.1 / 10 / 11 (x64)",
            officialVmwareHardware = "SVGA3 PCIe (PCI 15AD:0406 • HW v18+ WDDM 2.x DX11/12)",
            qemuRecommended3dCard = "virtio-vga-gl",
            qemuDriverStack = "VirtIO-VGA VirGL 3D (viogpu3d/Triton) or VirtIO-VGA Venus 3D + DXVK",
            notes = "QEMU does not implement PCI 15AD:0406 SVGA3. Use virtio-vga-gl (VirGL 3D) or virtio-vga-venus (Vulkan 3D) for real hardware 3D."
        ),
        WindowsVersionGpuSpec(
            windowsVersion = "Windows 11 ARM64",
            officialVmwareHardware = "SVGA3 ARM64 WDDM 2.x (15AD:0406)",
            qemuRecommended3dCard = "virtio-gpu-gl-pci",
            qemuDriverStack = "RamFB (UEFI setup/boot) → VirtIO-GPU-GL PCI (VirGL 3D) after VirtIO install",
            notes = "Use RamFB during Windows 11 ARM64 setup, then VirtIO-GPU-GL PCI for hardware 3D."
        )
    )

    val VGA_CARD_OPTIONS = listOf(
        "virtio-gpu-pci" to "VirtIO-GPU PCI — 2D High-Res (Win7/Win11 viogpudo)",
        "virtio-vga" to "VirtIO VGA — 2D High-Res (Win7/Win11 viogpudo)",
        "virtio-vga-gl" to "VirtIO VGA-GL — Real VirGL 3D (Win10/11 viogpu3d/Triton + Linux Mesa)",
        "virtio-gpu-gl-pci" to "VirtIO-GPU-GL PCI — Real VirGL 3D (ARM64/x64 viogpu3d + Linux Mesa)",
        "virtio-vga-venus" to "VirtIO VGA Vulkan Venus 3D (Win10/11 + Linux hostmem=2G + DXVK)",
        "virtio-gpu-gl-venus" to "VirtIO-GPU Vulkan Venus 3D (ARM64/x64 hostmem=2G + blob)",
        "virtio-gpu-rutabaga" to "VirtIO-GPU Rutabaga GFXStream Vulkan (Cross-Domain)",
        "win7-aero-virgl" to "Win7 Real 3D GPU — VirtIO-VGA VirGL 3D (viogpu3d WDDM — No Code 43)",
        "vmvga-aero-dxvk" to "VMware SVGA3D (VMVGA + DXVK — Windows 7/Vista Aero)",
        "retro-3dfx-softgpu" to "Retro 3D (3dfx Voodoo / SoftGPU VMDisp9x — Win95/98/ME/2K/XP)",
        "qxl-vga" to "QXL 128MB (Win7 XDDM 2D / Win8-11 WDDM-DOD + Mesa3D — No Code 43)",
        "qxl" to "QXL Secondary Display (Multi-Monitor / Paravirtual)",
        "intel-hd-graphics" to "Intel HD Graphics (Bochs-DRM / WDDM 128MB — Win7/10/11)",
        "intel-gvt-vgpu" to "Intel HD Graphics GVT-g / VirGL 3D (OpenGL/Aero)",
        "vmware-svga" to "VMware SVGA-II 2D (PCI 15AD:0405 — Win98/XP XPDM Only; No 3D in QEMU)",
        "vmware-svga-3d" to "VMware SVGA-II 128MB (2D Only in QEMU — WDDM vm3d = Code 43; Use VirGL 3D)",
        "win7-aero-svga3d" to "Win7 Legacy SVGA-II 128MB (2D Only — Causes Code 43 w/ vm3d; Use VirGL 3D)",
        "bochs-display" to "Bochs DRM / UEFI Display",
        "secondary-vga" to "Secondary Bochs VGA (Multi-Head Display)",
        "std" to "Standard VBE VGA (64MB VRAM)",
        "cirrus-vga" to "Cirrus Logic GD5446 (Retro)",
        "ati-vga" to "ATI Rage128 Pro (Default ati-vga)",
        "ati-rage128" to "ATI Rage128 Pro AGP (ati-vga model=rage128p)",
        "ati-rv100" to "ATI Radeon 7000 / RV100 (ati-vga model=rv100)",
        "ramfb" to "ARM64 UEFI RamFB"
    )

    data class GpuFirmwareDriverProfile(
        val vgaCard: String,
        val romFileName: String,
        val driverStackLabel: String,
        val supportsHardware3d: Boolean
    )

    /**
     * Maps every supported GPU adapter to its exact bundled QEMU VGA/EFI Option ROM firmware
     * (`assets/qemu/vgabios-*.bin`) and matching guest OS driver stack.
     */
    fun gpuFirmwareDriverProfile(
        vgaCard: String,
        bootloaderMode: String = ""
    ): GpuFirmwareDriverProfile {
        val isUefi = SnapRealFirmwareEngine.isUefiMode(bootloaderMode, ARCH_X86_64)
        return when (vgaCard) {
            "virtio-vga-gl" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-virtio.bin",
                driverStackLabel = "VirGL 3D (Linux Mesa + Win11 viogpu3d/Triton)",
                supportsHardware3d = true
            )
            "virtio-gpu-gl-pci" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-virtio.bin",
                driverStackLabel = "VirGL 3D (Linux Mesa + Win11 viogpu3d/Triton)",
                supportsHardware3d = true
            )
            "virtio-vga-venus", "virtio-gpu-gl-venus" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-virtio.bin",
                driverStackLabel = "Vulkan Venus 3D + VirGL Blob (Mesa Turnip/Zink + DXVK)",
                supportsHardware3d = true
            )
            "virtio-gpu-rutabaga" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-virtio.bin",
                driverStackLabel = "Rutabaga GFXStream Vulkan + Wayland/Surface Cross-Domain",
                supportsHardware3d = true
            )
            "virtio-vga" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-virtio.bin",
                driverStackLabel = "2D High-Res (Win7/Win11 viogpudo + VirtIO-Win)",
                supportsHardware3d = false
            )
            "virtio-gpu-pci" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-virtio.bin",
                driverStackLabel = "2D High-Res (Win7/Win11 viogpudo + VirtIO-Win)",
                supportsHardware3d = false
            )
            "qxl-vga", "qxl" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-qxl.bin",
                driverStackLabel = "QXL-WDDM-DOD + SPICE Guest Tools (+ SoftGPU/Mesa3D)",
                supportsHardware3d = false
            )
            "intel-hd-graphics" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = if (isUefi) "vgabios-bochs-display.bin" else "vgabios-stdvga.bin",
                driverStackLabel = "Intel HD Graphics 15.40/15.33 + Mesa3D WDDM",
                supportsHardware3d = false
            )
            "intel-gvt-vgpu" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-qxl.bin",
                driverStackLabel = "Intel HD GVT-g / QXL-WDDM + Mesa3D DirectX/OpenGL",
                supportsHardware3d = true
            )
            "vmware-svga-3d" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-vmware.bin",
                driverStackLabel = "QEMU VMware SVGA-II 2D 128MB (PCI 15AD:0405 — No 3D FIFO/SVGA3; use VirGL 3D for WDDM)",
                supportsHardware3d = false
            )
            "win7-aero-svga3d" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-vmware.bin",
                driverStackLabel = "Legacy SVGA-II 2D 128MB (PCI 15AD:0405 — WDDM vm3d reports Code 43; switch to VirGL 3D)",
                supportsHardware3d = false
            )
            "win7-aero-virgl" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-virtio.bin",
                driverStackLabel = "Win7 Real Hardware 3D: VirtIO-VGA VirGL 3D (viogpu3d WDDM + Mesa3D + RDP)",
                supportsHardware3d = true
            )
            "vmvga-aero-dxvk" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-vmware.bin",
                driverStackLabel = "VMware SVGA3D (qemu-vmvga + dxvk-native — Win7 8.17.03 / Vista 8.16.01 standalone INF)",
                supportsHardware3d = true
            )
            "retro-3dfx-softgpu" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-vmware.bin",
                driverStackLabel = "Retro 3D: qemu-3dfx Voodoo / SoftGPU VMDisp9x (Win95/98/ME/2K/XP)",
                supportsHardware3d = true
            )
            "vmware-svga" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-vmware.bin",
                driverStackLabel = "VMware SVGA-II 2D XPDM (Win98/XP + SoftGPU 3D; no WDDM 3D)",
                supportsHardware3d = false
            )
            "bochs-display", "secondary-vga" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-bochs-display.bin",
                driverStackLabel = "Bochs DRM / UEFI GOP (+ SoftGPU / Mesa3D)",
                supportsHardware3d = false
            )
            "std" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-stdvga.bin",
                driverStackLabel = "Standard VBE VGA 64MB (+ SoftGPU / Mesa3D)",
                supportsHardware3d = false
            )
            "cirrus-vga" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-cirrus.bin",
                driverStackLabel = "Cirrus Logic GD5446 Inbox (+ SoftGPU)",
                supportsHardware3d = false
            )
            "ati-vga", "ati-rage128", "ati-rv100" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-ati.bin",
                driverStackLabel = "ATI Rage128 Pro / Radeon RV100 (+ SoftGPU)",
                supportsHardware3d = false
            )
            "ramfb" -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-ramfb.bin",
                driverStackLabel = "ARM64 UEFI RamFB Linear Framebuffer",
                supportsHardware3d = false
            )
            else -> GpuFirmwareDriverProfile(
                vgaCard = vgaCard,
                romFileName = "vgabios-stdvga.bin",
                driverStackLabel = "Standard VBE / VirtIO Display",
                supportsHardware3d = false
            )
        }
    }

    val SOUND_CARD_OPTIONS = listOf(
        "intel-hda" to "Intel HD Audio (Windows/macOS/Linux)",
        "ich9-intel-hda" to "ICH9 Intel HD Audio (Q35/Win7+)",
        "hda-micro" to "Intel HDA Micro Codec (Low-Overhead Stereo)",
        "virtio-sound-pci" to "VirtIO Sound PCI (Low Latency)",
        "AC97" to "Intel 82801AA AC'97 (XP/Win7/Linux)",
        "es1370" to "Creative AudioPCI ES1370 (Retro PCI)",
        "sb16" to "Creative Sound Blaster 16 (ISA/DOS)",
        "gus" to "Gravis UltraSound GF1 (ISA Retro DOS MIDI)",
        "adlib" to "Yamaha YM3812 AdLib OPL2",
        "cs4231a" to "Crystal CS4231A Audio",
        "usb-audio" to "USB Audio Class 2.0 (xHCI)",
        "none" to "Disabled (Max CPU Speed)"
    )

    val NIC_MODEL_OPTIONS = listOf(
        "virtio-net-pci" to "VirtIO-Net Gigabit (NetKVM Fastest)",
        "e1000e" to "Intel 82574L e1000e PCIe (Win7/10/11)",
        "e1000" to "Intel 82540EM PRO/1000 MT (Universal)",
        "e1000-82545em" to "Intel 82545EM Server Gigabit (Win7/2008)",
        "rtl8139" to "Realtek RTL8139C+ Fast Ethernet (XP/7)",
        "vmxnet3" to "VMware Paravirtual VMXNET3 10GbE",
        "i82550" to "Intel 82550 PRO/100+ Ethernet (Legacy Win/BSD/DOS)",
        "i82557b" to "Intel 82557B EtherExpress PRO/100B",
        "sungem" to "Sun GEM Gigabit Ethernet (Linux/BSD/Darwin)",
        "pcnet" to "AMD PCnet-FAST III (Am79C973)",
        "tulip" to "DEC 21143 Tulip 100Mbps PCI",
        "usb-net" to "USB RNDIS / CDC Ethernet Adapter",
        "ne2k_pci" to "Realtek RTL8029AS NE2000 PCI (DOS/98)"
    )

    val STORAGE_CONTROLLER_OPTIONS = listOf(
        "auto" to "Auto (OS-Safe: AHCI Win7 / VirtIO Linux)",
        "ahci" to "AHCI / SATA (Intel ICH9 • Win7/Vista/10/11)",
        "virtio-scsi" to "VirtIO-SCSI (Multi-Queue + TRIM • Linux/Win10+)",
        "ide" to "IDE / PATA (Intel PIIX4 • XP/9x/DOS)",
        "nvme" to "NVMe (PCIe 1.4 SSD • Win10/11/Linux)",
        "virtio-blk" to "VirtIO-Block IOThread (viostor Fastest)",
        "pvscsi" to "VMware Paravirtual SCSI HBA (ESXi/Linux/Win)",
        "lsi-scsi" to "LSI Logic 53C895A Ultra2 SCSI (Win7/XP/2000)",
        "lsi53c810" to "LSI Logic 53C810A Fast-SCSI (Legacy NT/DOS/BSD)",
        "megasas" to "LSI MegaRAID SAS 1078 (megasas Win7/Server)",
        "megasas-gen2" to "LSI MegaRAID SAS 2108 Gen2 RAID (Win7+)",
        "am53c974" to "AMD PCscsi AM53C974 (NT/98/2000/XP)",
        "dc390" to "Tekram DC-390 PCI Fast SCSI",
        "ufs" to "QEMU 11.1 UFS 4.1 Flash Storage (Write Booster)",
        "sdhci-pci" to "SDHCI PCI SD/eMMC Card Reader",
        "usb-storage" to "USB 3.0 Mass Storage Bot/UASP"
    )

    val USB_CONTROLLER_OPTIONS = listOf(
        "qemu-xhci" to "QEMU USB 3.0 xHCI (Fastest Modern)",
        "nec-usb-xhci" to "Renesas/NEC uPD720200 USB 3.0 xHCI (Win7/macOS)",
        "usb-ehci" to "Intel ICH9 USB 2.0 EHCI (Win7/Vista/Linux)",
        "piix3-usb-uhci" to "Intel PIIX3 USB 1.1 UHCI (In-Box Win7/XP)",
        "vt82c686b-usb-uhci" to "VIA VT82C686B USB 1.1 UHCI",
        "pci-ohci" to "Apple/CMD PCI USB 1.1 OHCI",
        "none" to "Disabled (Bare-Metal Speed)"
    )

    val HID_DEVICE_MODES = listOf(
        "VIRTIO_AND_USB" to "VirtIO HID + USB Tablet (Best All-Round)",
        "USB_TABLET_KBD" to "USB Absolute Wacom Tablet + Keyboard",
        "USB_MOUSE_KBD" to "USB Relative Gaming Mouse + Keyboard",
        "VIRTIO_ONLY" to "Pure VirtIO Keyboard + Tablet (Zero Polling)",
        "VIRTIO_MMIO_ARM64" to "VirtIO MMIO Keyboard + Tablet (ARM64 virt)",
        "PS2_LEGACY" to "Standard i8042 PS/2 Keyboard & Mouse"
    )

    val CPU_MODEL_OPTIONS = listOf(
        "SNAPDRAGON_X2_ELITE" to "Qualcomm Snapdragon X2 Elite (Oryon Gen 3 • Win11 ARM)",
        "SNAPDRAGON_8_ELITE_GEN2" to "Qualcomm Snapdragon 8 Elite Gen 2 (SM8850 • 4.74GHz Oryon)",
        "SNAPDRAGON_8_ELITE" to "Qualcomm Snapdragon 8 Elite (SM8750 • Oryon Mobile)",
        "SNAPDRAGON_8_GEN3" to "Qualcomm Snapdragon 8 Gen 3 (SM8650 • Kryo ARMv9)",
        "SNAPDRAGON_X_ELITE_84" to "Qualcomm Snapdragon X Elite X1E-84-100 (4.2GHz • Win11 ARM)",
        "SNAPDRAGON_X_ELITE_80" to "Qualcomm Snapdragon X Elite X1E-80-100 (4.0GHz • Win11 ARM)",
        "SNAPDRAGON_X_ELITE_78" to "Qualcomm Snapdragon X Elite X1E-78-100 (3.4GHz • Win11 ARM)",
        "SNAPDRAGON_X_PLUS" to "Qualcomm Snapdragon X Plus X1P-64-100 (Oryon • Win11 ARM)",
        "SNAPDRAGON_8CX_GEN3" to "Qualcomm Snapdragon 8cx Gen 3 (SC8280XP • ARMv9 Kryo)",
        "SNAPDRAGON_8CX_GEN2_SQ2" to "Qualcomm Snapdragon 8cx Gen 2 / SQ2 (Kryo 495 • Fastest TCG)",
        "RENEGADE_SDM845" to "Project Renegade Snapdragon 845 (SDM845 • WoA EDK2)",
        "RENEGADE_SM8250_865" to "Project Renegade Snapdragon 865/888 (WoA EDK2/ACPI)",
        "AMPERE_ALTRA" to "Ampere Altra Max M128 (Neoverse-N1 ARM64 Server)",
        "X86_ARM64_DYNAREC" to "x86_64 / i386 -> ARM64 JIT Translator (MTTCG Turbo)",
        "AUTO_FAST" to "Native Speed Auto (KVM host / ARM64 pauth-impdef)",
        "cortex-a78ae" to "ARM Cortex-A78AE (ARMv8.2 High-Efficiency)",
        "cortex-a76" to "ARM Cortex-A76 (Fast ARMv8.2 Native)",
        "cortex-a72" to "ARM Cortex-A72 (Raspberry Pi 4 / Fast ARM64)",
        "cortex-a710" to "ARM Cortex-A710 (ARMv9 Performance)",
        "cortex-a57" to "ARM Cortex-A57 (ARMv8.0 Baseline)",
        "cortex-a55" to "ARM Cortex-A55 (Little Core In-Order)",
        "cortex-a53" to "ARM Cortex-A53 (Raspberry Pi / Embedded)",
        "neoverse-v1" to "ARM Neoverse-V1 (Server SVE ARM64)",
        "neoverse-n2" to "ARM Neoverse-N2 (ARMv9 Server)",
        "neoverse-n1" to "ARM Neoverse-N1 (ARMv8.2 Server)",
        "a64fx" to "Fujitsu A64FX (ARMv8.2 SVE High-Throughput)",
        "max" to "QEMU Max ISA Features",
        "max-v9" to "ARM64 Max ARMv9 ISA (SVE2 / PAuth)",
        "max-v8" to "ARM64 Max ARMv8 Compat (No SVE/SME — Legacy/32-bit Safe)",
        "GraniteRapids" to "Intel Xeon Granite Rapids (x86_64 AVX-512 Workstation)",
        "SapphireRapids" to "Intel Xeon Sapphire Rapids (x86_64 Server/Desktop)",
        "Icelake-Client" to "Intel Core Ice Lake-Client (x86_64 AVX2)",
        "Skylake-Client" to "Intel Core Skylake-Client (x86_64 Desktop)",
        "Broadwell" to "Intel Core Broadwell (x86_64 Balanced)",
        "Haswell" to "Intel Core Haswell (x86_64 Fast AVX2)",
        "EPYC-Genoa" to "AMD EPYC Genoa Zen 4 (x86_64 Flagship)",
        "EPYC-Milan" to "AMD EPYC Milan Zen 3 (x86_64 Workstation)",
        "EPYC-Rome" to "AMD EPYC Rome Zen 2 (x86_64 Server)",
        "core2duo" to "Intel Core 2 Duo T7700 (WinXP/7/macOS Classic)",
        "athlon" to "AMD Athlon XP (Legacy 32-bit/64-bit)",
        "pentium3" to "Intel Pentium III (Win98/2000/XP Retro)",
        "qemu64" to "QEMU64 (Compatible x86_64)",
        "qemu32" to "QEMU32 (Compatible 32-bit x86)",
        "host" to "Host Silicon Passthrough (Requires /dev/kvm)"
    )

    val BOOTLOADER_MODES = listOf(
        SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL to "SnapUEFI v1.0 Real (EDK2 + NVRAM + Bradley Callison SMBIOS)",
        SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11 to "SnapUEFI v1.0 Secure Boot (Win11 EDK2 + NVRAM + SMBIOS)",
        SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL to "SnapBIOS v1.0 Real (SeaBIOS + Graphical Splash • Win95/98/XP/7)",
        "UEFI_EDK2" to "UEFI EDK2 (ARM64 / x86_64 OVMF Fast RAM)",
        "UEFI_EDK2_NVRAM" to "UEFI EDK2 + Persistent NVRAM (pflash vars.fd)",
        "UEFI_QUBE_EDK2" to "QubeVM EDK2 UEFI (QUBE_ARM / x86 EFI)",
        "UEFI_EDK2_SECURE" to "UEFI Secure Boot (EDK2 x64 Win11)",
        "UEFI_I386_32BIT" to "UEFI 32-bit (EDK2 i386)",
        "UEFI_I386_SECURE" to "UEFI 32-bit Secure Boot (EDK2 i386)",
        "UEFI_ARM32" to "UEFI ARM32 (EDK2 ARM)",
        "SEABIOS_LEGACY" to "SeaBIOS 256K Modern Legacy (ACPI/NVMe)",
        "SEABIOS_CLASSIC_128K" to "SeaBIOS 128K Classic Retro (DOS/Win9x/XP)",
        "SEABIOS_MICROVM" to "SeaBIOS MicroVM (Lightweight Fast BIOS)",
        "QBOOT_FAST" to "QBoot Ultra-Fast BIOS (x86 <1s Boot)",
        "LINUXBOOT_DMA" to "LinuxBoot DMA Fast Boot (linuxboot_dma.bin)",
        "MULTIBOOT_DMA" to "Multiboot DMA (GRUB / OSDev ELF Kernel)",
        "PVH_DIRECT" to "PVH Direct Kernel Boot (pvh.bin)",
        "PXE_NETWORK_BOOT" to "iPXE / Network Boot (PXE/EFI NIC ROM)",
        "UBOOT" to "U-Boot Embedded Firmware",
        "OPENSBI_RISCV64" to "OpenSBI RISC-V 64-bit Firmware",
        "DIRECT_LINUX_KERNEL" to "Direct Linux Kernel (-kernel/-initrd)",
        "OPENCORE_EFI" to "OpenCore EFI (macOS Darwin)"
    )

    fun vgaCardOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf(
                "virtio-gpu-pci", "virtio-gpu-gl-pci", "virtio-gpu-gl-venus",
                "virtio-gpu-rutabaga", "ramfb", "bochs-display", "intel-gvt-vgpu"
            )
            ARCH_I386 -> setOf(
                "std", "qxl-vga", "qxl", "vmvga-aero-dxvk", "retro-3dfx-softgpu",
                "win7-aero-svga3d", "win7-aero-virgl",
                "vmware-svga-3d", "vmware-svga", "cirrus-vga",
                "ati-vga", "ati-rage128", "ati-rv100", "virtio-vga",
                "bochs-display", "secondary-vga", "intel-hd-graphics"
            )
            else -> setOf(
                "virtio-vga", "virtio-vga-gl", "virtio-vga-venus",
                "virtio-gpu-pci", "virtio-gpu-gl-pci", "virtio-gpu-gl-venus",
                "virtio-gpu-rutabaga", "vmvga-aero-dxvk", "retro-3dfx-softgpu",
                "qxl-vga", "qxl", "intel-hd-graphics",
                "intel-gvt-vgpu", "win7-aero-svga3d", "win7-aero-virgl",
                "vmware-svga-3d", "vmware-svga", "bochs-display", "secondary-vga",
                "std", "cirrus-vga", "ati-vga", "ati-rage128", "ati-rv100"
            )
        }
        return VGA_CARD_OPTIONS.filter { it.first in allowed }
    }

    fun cpuModelOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf(
                "SNAPDRAGON_X2_ELITE", "SNAPDRAGON_8_ELITE_GEN2", "SNAPDRAGON_8_ELITE",
                "SNAPDRAGON_8_GEN3", "SNAPDRAGON_X_ELITE_84", "SNAPDRAGON_X_ELITE_80",
                "SNAPDRAGON_X_ELITE_78", "SNAPDRAGON_X_PLUS", "SNAPDRAGON_8CX_GEN3",
                "SNAPDRAGON_8CX_GEN2_SQ2", "RENEGADE_SDM845", "RENEGADE_SM8250_865",
                "AMPERE_ALTRA", "AUTO_FAST", "cortex-a78ae", "cortex-a76", "cortex-a72",
                "cortex-a710", "cortex-a57", "cortex-a55", "cortex-a53", "neoverse-v1",
                "neoverse-n2", "neoverse-n1", "a64fx", "max", "max-v9", "max-v8", "host"
            )
            ARCH_I386 -> setOf(
                "AUTO_FAST", "X86_ARM64_DYNAREC", "max", "pentium3",
                "athlon", "core2duo", "qemu32", "host"
            )
            else -> setOf(
                "AUTO_FAST", "X86_ARM64_DYNAREC", "max", "GraniteRapids",
                "SapphireRapids", "Icelake-Client", "Skylake-Client", "Broadwell",
                "Haswell", "EPYC-Genoa", "EPYC-Milan", "EPYC-Rome",
                "core2duo", "athlon", "pentium3", "qemu64", "host"
            )
        }
        return CPU_MODEL_OPTIONS.filter { it.first in allowed }
    }

    fun soundCardOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf(
                "ich9-intel-hda", "intel-hda", "hda-micro", "virtio-sound-pci",
                "AC97", "es1370", "usb-audio", "none"
            )
            else -> SOUND_CARD_OPTIONS.map { it.first }.toSet()
        }
        return SOUND_CARD_OPTIONS.filter { it.first in allowed }
    }

    fun nicModelOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf(
                "virtio-net-pci", "e1000e", "e1000", "e1000-82545em",
                "rtl8139", "vmxnet3", "sungem", "usb-net"
            )
            else -> NIC_MODEL_OPTIONS.map { it.first }.toSet()
        }
        return NIC_MODEL_OPTIONS.filter { it.first in allowed }
    }

    fun storageControllerOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf(
                "auto", "nvme", "virtio-blk", "virtio-scsi", "pvscsi",
                "ufs", "usb-storage", "sdhci-pci"
            )
            else -> STORAGE_CONTROLLER_OPTIONS.map { it.first }.toSet()
        }
        return STORAGE_CONTROLLER_OPTIONS.filter { it.first in allowed }
    }

    /**
     * Resolves `"auto"` (or blank) primary storage bus to the safest inbox-supported controller
     * per guest OS & architecture, while honoring explicit user choices (`ahci`, `virtio-scsi`,
     * `ide`, `nvme`, `virtio-blk`, etc.):
     * - Windows 7 / Vista (x86/x64): `ahci` (`ich9-ahci`, inbox `msahci.sys`, prevents 0x0000007B)
     * - Legacy XP / 9x / DOS: `ide`
     * - Windows 10/11 ARM64: `nvme` (inbox `stornvme.sys`)
     * - Windows 10/11 x86_64: `ahci` (inbox `storahci.sys`; users can opt into `virtio-scsi` or `nvme`)
     * - Linux & modern POSIX guests: `virtio-scsi` (or `virtio-blk` in MAX_PERF_MINIMAL)
     */
    fun resolveEffectiveStorageController(
        vm: VirtualMachineEntity,
        isLegacyXpCompat: Boolean,
        isWindowsArm64: Boolean,
        isArm64: Boolean,
        isMaxPerfMinimal: Boolean,
        legacyXpUnconfiguredEntityDefaults: Boolean,
        primaryImagePath: String = vm.primaryImageUri,
        driverIsoPath: String? = vm.driverIsoUri
    ): String {
        val raw = vm.storageController.trim().lowercase()
        val isAuto = raw.isBlank() || raw == "auto"
        val hintLower = "${vm.name} ${vm.osFamily} ${vm.primaryImageName} $primaryImagePath ${driverIsoPath.orEmpty()}".lowercase()
        val isWin7OrVista = !isLegacyXpCompat && (
            hintLower.contains("win7") || hintLower.contains("win 7") || hintLower.contains("windows 7") ||
                hintLower.contains("vista") || hintLower.contains("server 2008")
            )
        val isWindowsGuest = vm.osFamily.contains("Windows", ignoreCase = true) ||
            hintLower.contains("windows") || hintLower.contains("win10") || hintLower.contains("win11") || isWin7OrVista

        if (isAuto) {
            return when {
                isLegacyXpCompat -> "ide"
                isWindowsArm64 -> "nvme"
                isWin7OrVista -> "ahci"
                isWindowsGuest && !isArm64 -> "ahci"
                isMaxPerfMinimal -> "virtio-blk"
                else -> "virtio-scsi"
            }
        }
        return when {
            isMaxPerfMinimal && raw in setOf("virtio-blk", "virtio-scsi") -> "virtio-blk"
            isLegacyXpCompat && (
                raw in setOf("nvme", "ufs") ||
                    (legacyXpUnconfiguredEntityDefaults && raw == "virtio-blk")
                ) -> "ide"
            isWindowsArm64 && !vm.fastRdpMode && raw in setOf("virtio-blk", "virtio-scsi", "ahci", "ide") -> "nvme"
            isWindowsArm64 && vm.fastRdpMode && raw == "virtio-blk" -> "virtio-blk"
            isArm64 && raw in setOf("ide", "ahci") -> "virtio-blk"
            else -> raw
        }
    }

    fun usbControllerOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf("qemu-xhci", "nec-usb-xhci", "usb-ehci", "pci-ohci", "none")
            else -> USB_CONTROLLER_OPTIONS.map { it.first }.toSet()
        }
        return USB_CONTROLLER_OPTIONS.filter { it.first in allowed }
    }

    fun hidDeviceModeOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf("VIRTIO_AND_USB", "USB_TABLET_KBD", "USB_MOUSE_KBD", "VIRTIO_ONLY", "VIRTIO_MMIO_ARM64")
            else -> setOf("VIRTIO_AND_USB", "USB_TABLET_KBD", "USB_MOUSE_KBD", "VIRTIO_ONLY", "PS2_LEGACY")
        }
        return HID_DEVICE_MODES.filter { it.first in allowed }
    }

    fun bootloaderOptionsForArch(architecture: String): List<Pair<String, String>> {
        val allowed = when (architecture) {
            ARCH_AARCH64 -> setOf(
                SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL,
                SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11,
                "UEFI_EDK2", "UEFI_EDK2_NVRAM", "UEFI_QUBE_EDK2",
                "PXE_NETWORK_BOOT", "UBOOT", "DIRECT_LINUX_KERNEL"
            )
            ARCH_I386 -> setOf(
                SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL,
                SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL,
                "SEABIOS_LEGACY", "SEABIOS_CLASSIC_128K", "SEABIOS_MICROVM",
                "QBOOT_FAST", "UEFI_I386_32BIT", "UEFI_I386_SECURE",
                "LINUXBOOT_DMA", "MULTIBOOT_DMA", "PVH_DIRECT",
                "PXE_NETWORK_BOOT", "DIRECT_LINUX_KERNEL"
            )
            else -> setOf(
                SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL,
                SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11,
                SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL,
                "UEFI_EDK2", "UEFI_EDK2_NVRAM", "UEFI_EDK2_SECURE", "UEFI_QUBE_EDK2",
                "SEABIOS_LEGACY", "SEABIOS_CLASSIC_128K", "SEABIOS_MICROVM",
                "QBOOT_FAST", "LINUXBOOT_DMA", "MULTIBOOT_DMA", "PVH_DIRECT",
                "PXE_NETWORK_BOOT", "DIRECT_LINUX_KERNEL", "OPENCORE_EFI"
            )
        }
        return BOOTLOADER_MODES.filter { it.first in allowed }
    }

    fun coerceOptionForArch(current: String, allowedOptions: List<Pair<String, String>>): String {
        return if (allowedOptions.any { it.first == current }) {
            current
        } else {
            allowedOptions.firstOrNull()?.first ?: current
        }
    }

    fun coerceVmHardwareForArch(
        vm: VirtualMachineEntity,
        targetArch: String
    ): VirtualMachineEntity {
        val safeArch = targetArch.ifBlank { ARCH_AARCH64 }
        return vm.copy(
            architecture = safeArch,
            vgaCard = coerceOptionForArch(vm.vgaCard, vgaCardOptionsForArch(safeArch)),
            cpuModel = coerceOptionForArch(vm.cpuModel, cpuModelOptionsForArch(safeArch)),
            audioDevice = coerceOptionForArch(vm.audioDevice, soundCardOptionsForArch(safeArch)),
            nicModel = coerceOptionForArch(vm.nicModel, nicModelOptionsForArch(safeArch)),
            storageController = coerceOptionForArch(vm.storageController, storageControllerOptionsForArch(safeArch)),
            usbController = coerceOptionForArch(vm.usbController, usbControllerOptionsForArch(safeArch)),
            hidDeviceMode = coerceOptionForArch(vm.hidDeviceMode, hidDeviceModeOptionsForArch(safeArch)),
            bootloaderMode = coerceOptionForArch(vm.bootloaderMode, bootloaderOptionsForArch(safeArch))
        )
    }

    fun isLegacyXpOrPreVistaWindows(
        vm: VirtualMachineEntity,
        primaryImagePath: String = vm.primaryImageUri,
        driverIsoPath: String? = vm.driverIsoUri
    ): Boolean {
        if (vm.legacyXpAcpiMode) return true
        val isX86 = vm.architecture == ARCH_X86_64 || vm.architecture == ARCH_I386
        if (!isX86 || !vm.osFamily.equals("Windows", ignoreCase = true)) return false
        val hintLower = "${vm.name} ${vm.primaryImageName} $primaryImagePath ${vm.driverIsoName.orEmpty()} ${driverIsoPath.orEmpty()}".lowercase()
        return listOf(
            "winxp", "win xp", "windows xp", "windows_xp", "xp x64", "xpx64", "xp64",
            "server 2003", "server2003", "win2003", "win 2003", "windows 2003",
            "armpx", "crmpx", "armsx", "crmsx", "win2000", "win 2000", "windows 2000",
            "win95", "win 95", "windows 95", "win98", "win 98", "windows 98",
            "winme", "win me", "windows me", "millennium", "nt4", "windows nt"
        ).any { hintLower.contains(it) }
    }

    /**
     * Strictly matches Win95/98/ME/NT4/2000 guests that must stay on vanilla QEMU (no vmvga-aero-dxvk).
     * Windows XP x64 (x86_64) is allowed to route to `libqemu-system-x86_64-vmvga.so` with `vmvga.vgpu=9`.
     */
    fun isWin95Or98MeOnly(
        vm: VirtualMachineEntity,
        primaryImagePath: String = vm.primaryImageUri,
        driverIsoPath: String? = vm.driverIsoUri
    ): Boolean {
        val hintLower = "${vm.name} ${vm.primaryImageName} $primaryImagePath ${vm.driverIsoName.orEmpty()} ${driverIsoPath.orEmpty()}".lowercase()
        return listOf(
            "win95", "win 95", "windows 95",
            "win98", "win 98", "windows 98",
            "winme", "win me", "windows me", "millennium",
            "nt4", "windows nt", "win2000", "win 2000", "windows 2000"
        ).any { hintLower.contains(it) }
    }

    val VM_PRESETS: List<VmConfigurationPreset> = listOf(
        VmConfigurationPreset(
            id = "YOUTUBE_MEDIA_TURBO",
            title = "YouTube & Video Streaming (60 FPS + Live Audio)",
            subtitle = "Snapdragon X2 Elite • 960x540 Turbo RGB565 • Live 44.1kHz Stereo Speakers • VirGL 3D",
            defaultVmName = "YouTube Media ARM64 VM",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "virtio-sound-pci",
            audioBackend = "android_live",
            displayResolution = "960x540"
        ),
        VmConfigurationPreset(
            id = "X86_TO_ARM64_TRANSLATOR",
            title = "x86_64 / i386 -> ARM64 Binary Translator",
            subtitle = "Native ARM64 Translation (Box64 / FEX-Emu • Zero QEMU) • 10x Faster than Full PC",
            defaultVmName = "x86_64 to ARM64 Translator",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.BOX64_FEX,
            architecture = ARCH_X86_64,
            recommendedCores = 6,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 16,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "ZINK_TURNIP",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "X86_ARM64_DYNAREC",
            audioDevice = "intel-hda",
            audioBackend = "android_live",
            displayResolution = "960x540"
        ),
        VmConfigurationPreset(
            id = "ARM64EC_FEXCORE_WINE",
            title = "ARM64EC (FEXCore) Wine Container",
            subtitle = "Native ARM64 Bionic Wine DLLs • FEXCore x86_64 App JIT • Adreno 830 Turnip Gen 8",
            defaultVmName = "ARM64EC FEXCore Wine",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.BOX64_FEX,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 6144,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "ZINK_TURNIP",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "max,pauth-impdef=on",
            audioDevice = "intel-hda",
            audioBackend = "android_live",
            displayResolution = "1280x720"
        ),
        VmConfigurationPreset(
            id = "PROTON_11_BIONIC_ARM64EC",
            title = "Proton 11 ARM64EC Bionic (Zero-proot + Wayland)",
            subtitle = "WINE_FAST_YIELD=1 • Dynamic FEX UnixLib • Native Wayland xdg-shell v3 • VKD3D 3.0b+",
            defaultVmName = "Proton 11 Bionic ARM64EC",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.BOX64_FEX,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 6144,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "ZINK_TURNIP",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "max,pauth-impdef=on",
            audioDevice = "intel-hda",
            audioBackend = "android_live",
            displayResolution = "1280x720"
        ),
        VmConfigurationPreset(
            id = "WINE_SOFTWARE_PRODUCTIVITY",
            title = "Wine: Software & Productivity",
            subtitle = "Windows Software (Stability & Apps) • Box64 Safe / FEX Strict TSO • Native Crisp Fonts • C:\\SnapVM_Software",
            defaultVmName = "Wine Software & Productivity",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.BOX64_FEX,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 4096,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "BALANCED",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "max,pauth-impdef=on",
            audioDevice = "intel-hda",
            audioBackend = "android_live",
            displayResolution = "1920x1080"
        ),
        VmConfigurationPreset(
            id = "WINE_GAMING_3D",
            title = "Wine: Gaming & 3D",
            subtitle = "PC Games (3D & Max FPS) • ARM64EC FEXCore Fast TSO • DXVK-GPLAsync + VKD3D 3.0b+ • SGSR/FSR Upscaling • AAudio MMAP",
            defaultVmName = "Wine Gaming & 3D",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.BOX64_FEX,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 6144,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "ZINK_TURNIP",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "max,pauth-impdef=on",
            audioDevice = "intel-hda",
            audioBackend = "android_live",
            displayResolution = "1280x720"
        ),
        VmConfigurationPreset(
            id = "WIN11_ARM64_TURBO",
            title = "Windows 11 ARM64 (Snapdragon X2 / X Elite)",
            subtitle = "Snapdragon X2 Elite • ACPI UEFI EDK2 • PAuth Impdef • PCIe NVMe • SCSI+USB ISO",
            defaultVmName = "Windows 11 ARM64 X2 Elite",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 768,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "ramfb",
            enable3dAcceleration = false,
            nicModel = "e1000e",
            storageController = "nvme",
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "SNAPDRAGON_X2_ELITE",
            audioDevice = "intel-hda",
            recommendedL2CacheMb = -1
        ),
        VmConfigurationPreset(
            id = "WIN11_ARM64_MAX_PERF_MINIMAL",
            title = "Max Performance (Minimal Hardware) — Win11 ARM64",
            subtitle = "VirtIO-Blk writeback/threads • VirtIO-Net • Fast RDP 127.0.0.1:3389 • Strips USB & Audio",
            defaultVmName = "Win11 ARM64 Max Perf",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 4096,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_RDP,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "MAX_PERF_MINIMAL",
            tcgTbSizeMb = 1024,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "ramfb",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "SNAPDRAGON_X2_ELITE",
            audioDevice = "none",
            audioBackend = "none",
            recommendedL2CacheMb = -1,
            recommendedPortForwardRules = "tcp:127.0.0.1:3389-:3389",
            fastRdpMode = true,
            headlessNoVnc = false
        ),
        VmConfigurationPreset(
            id = "UTM_SPICE_WORKSTATION",
            title = "UTM (.utm / SPICE + VirtIO-GPU)",
            subtitle = "UTM config.plist compatible • QXL/VirtIO-GPU • USB xHCI + WebDAV/VirtIO-Net",
            defaultVmName = "UTM Workstation",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.MACOS_AQUA,
            engineType = VirtualizationEngineType.UTM,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 4096,
            recommendedDiskSizeGb = 40,
            displayBackend = DISPLAY_SPICE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "AUTO_FAST",
            audioDevice = "virtio-sound-pci"
        ),
        VmConfigurationPreset(
            id = "UTM_WIN11_ARM64",
            title = "UTM (.utm / Windows 11 ARM64 v4.7)",
            subtitle = "UTM config.plist v4 + VirtIO-GPU PCI + TPM 2.0 + NVMe + TSO + VirtFS",
            defaultVmName = "Windows 11 ARM64 (UTM)",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.UTM,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 4096,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 768,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "nvme",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "SNAPDRAGON_8_ELITE",
            audioDevice = "intel-hda",
            recommendedPortForwardRules = "tcp:127.0.0.1:3389-:3389"
        ),
        VmConfigurationPreset(
            id = "RENEGADE_WOA_SNAPDRAGON",
            title = "Project Renegade WoA (EDK2 + ACPI + SimpleFB)",
            subtitle = "Renegade EDK2 Profile • Snapdragon 8cx/845/865 • RamFB/VirtIO • Fast TCG",
            defaultVmName = "Renegade Windows on ARM",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 768,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "ramfb",
            enable3dAcceleration = false,
            nicModel = "e1000e",
            storageController = "nvme",
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "RENEGADE_SM8250_865",
            audioDevice = "intel-hda"
        ),
        VmConfigurationPreset(
            id = "UBUNTU_ARM64_DESKTOP_3D",
            title = "Ubuntu / Debian ARM64 Desktop",
            subtitle = "Cortex-A76 • VirtIO-Blk IOThread • Zero-Polling VirtIO HID • Fast TCG",
            defaultVmName = "Ubuntu 24.04 ARM64 Desktop",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.UBUNTU_YARU,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "virtio-sound-pci"
        ),
        VmConfigurationPreset(
            id = "KALI_LINUX_SECURITY_ARM64",
            title = "Kali Linux ARM64 Pentest",
            subtitle = "Cortex-A76 • VirtIO-Net • SSH 2222 • Zero-Polling VirtIO HID",
            defaultVmName = "Kali Linux ARM64 Rolling",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.KALI_MATRIX,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 40,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "virtio-sound-pci"
        ),
        VmConfigurationPreset(
            id = "WIN10_X86_64_MTTCG_EXTREME",
            title = "Windows 10 / 11 x86_64 (VMVGA 3D + QGE)",
            subtitle = "Hyper-V Enlightenments • Q35 UEFI • VMVGA vgpu=10 3D-AHB • PCIe NVMe • Intel e1000e",
            defaultVmName = "Windows 10 x86_64 LTSC",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 6,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 48,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_10,
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            enable3dAcceleration = true,
            nicModel = "e1000e",
            storageController = "nvme",
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "intel-hda",
            recommendedL2CacheMb = -1
        ),
        VmConfigurationPreset(
            id = "WIN10_I386_FAST",
            title = "Windows 10 x86 (32-bit PAE Turbo)",
            subtitle = "i440FX SeaBIOS • Core 2 Duo • Std VGA • IDE + USB Tablet • Intel e1000 & HDA",
            defaultVmName = "Windows 10 x86 32-bit",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_I386,
            recommendedCores = 4,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = false,
            virtioRngEnabled = false,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "std",
            enable3dAcceleration = false,
            nicModel = "e1000",
            storageController = "ide",
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "core2duo",
            audioDevice = "intel-hda",
            recommendedPortForwardRules = "tcp::3389-:3389"
        ),
        VmConfigurationPreset(
            id = "WIN7_AERO_3D_X64",
            title = "Windows 7 Ultimate x64 (Aero Glass 3D Accelerator)",
            subtitle = "SeaBIOS • VMware SVGA-II 3D 128MB VRAM / VirGL • Intel SATA AHCI • USB UHCI • e1000 • AC97",
            defaultVmName = "Windows 7 Aero Glass 3D x64",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "AERO_WDDM_3D",
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = false,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "+topoext",
            customCliFlags = "",
            vgaCard = "vmware-svga",
            enable3dAcceleration = true,
            nicModel = "e1000",
            storageController = "ahci",
            usbController = "piix3-usb-uhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "ich9-intel-hda",
            recommendedPortForwardRules = "tcp::2222-:22,tcp::8080-:80,tcp::3389-:3389"
        ),
        VmConfigurationPreset(
            id = "WIN7_AERO_VMVGA_DXVK_X64",
            title = "Windows 7 / Vista x64 Aero Glass (VMVGA + DXVK 3D)",
            subtitle = "QEMU 11.2.0 VMVGA • vmport=on • Standalone WDDM 8.17.03 • SATA AHCI • USB UHCI • e1000e • HDA",
            defaultVmName = "Windows 7 Aero (VMVGA + DXVK)",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_7_AERO,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "AERO_WDDM_3D",
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = false,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "+topoext",
            customCliFlags = "",
            vgaCard = "vmvga-aero-dxvk",
            enable3dAcceleration = true,
            nicModel = "e1000e",
            storageController = "ahci",
            usbController = "piix3-usb-uhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "ich9-intel-hda",
            displayResolution = "1280x800",
            recommendedPortForwardRules = "tcp::2222-:22,tcp::8080-:80,tcp::3389-:3389"
        ),
        VmConfigurationPreset(
            id = "LINUX_VMWGFX_VMVGA_X64",
            title = "Linux Desktop x64 (VMVGA 3D • vmwgfx DRM)",
            subtitle = "QEMU 11.2.0 VMVGA • vmport=on • Inbox vmwgfx OpenGL • VirtIO-Blk • VirtIO-Net • HDA",
            defaultVmName = "Linux VMVGA 3D Desktop",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "AERO_WDDM_3D",
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "+topoext",
            customCliFlags = "",
            vgaCard = "vmvga-aero-dxvk",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "ich9-intel-hda",
            displayResolution = "1280x800",
            recommendedPortForwardRules = "tcp::2222-:22,tcp::8080-:80"
        ),
        VmConfigurationPreset(
            id = "WIN7_AERO_SPECIAL",
            title = "Windows 7 Aero Glass Real 3D (VirGL viogpu3d + RDP)",
            subtitle = "SeaBIOS • VirtIO-VGA VirGL 3D (Real 3D, No Code 43) • SATA AHCI • USB UHCI • e1000e • HDA • RDP 3389",
            defaultVmName = "Windows 7 Aero Real 3D x64",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_7_AERO,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 4,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 40,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "VIRGL_OPENGL_ES",
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = false,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "+topoext",
            customCliFlags = "",
            vgaCard = "win7-aero-virgl",
            enable3dAcceleration = true,
            nicModel = "e1000e",
            storageController = "ahci",
            usbController = "piix3-usb-uhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "ich9-intel-hda",
            recommendedPortForwardRules = "tcp:127.0.0.1:3389-:3389"
        ),
        VmConfigurationPreset(
            id = "WIN7_CLASSIC_X64",
            title = "Windows 7 / Vista x64 Classic (SATA AHCI • UHCI)",
            subtitle = "SeaBIOS • Intel SATA AHCI • USB UHCI Tablet • Standard VGA • e1000 • HDA",
            defaultVmName = "Windows 7 Ultimate x64",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 4,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = false,
            virtioRngEnabled = false,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "+topoext",
            customCliFlags = "",
            vgaCard = "std",
            enable3dAcceleration = false,
            nicModel = "e1000",
            storageController = "ahci",
            usbController = "piix3-usb-uhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "ich9-intel-hda",
            recommendedPortForwardRules = "tcp::2222-:22,tcp::8080-:80,tcp::3389-:3389"
        ),
        VmConfigurationPreset(
            id = "WINXP_I386_RETRO_GAMING",
            title = "Windows XP / 98 i386 Retro PC",
            subtitle = "Bundled QEMU i386 + SeaBIOS • Cirrus/VMware VGA • AC97/SB16 • RTL8139",
            defaultVmName = "Windows XP SP3 Retro",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_I386,
            recommendedCores = 2,
            recommendedRamMb = 1024,
            recommendedDiskSizeGb = 16,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 256,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = false,
            virtioMultiQueue = false,
            virtioRngEnabled = false,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "vmware-svga",
            enable3dAcceleration = false,
            nicModel = "rtl8139",
            storageController = "ide",
            usbController = "piix3-usb-uhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "AC97",
            legacyXpAcpiMode = true
        ),
        VmConfigurationPreset(
            id = "WINXP_X64_EDITION",
            title = "Windows XP Professional x64 Edition (VMVGA + QGE)",
            subtitle = "SeaBIOS • i440FX PC + Dual IDE • Core 2 Duo • VMVGA vgpu=9 • RTL8139 • AC97 • USB UHCI",
            defaultVmName = "Windows XP Professional x64",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 2,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 24,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_9,
            bootloaderMode = "SEABIOS_LEGACY",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = false,
            virtioMultiQueue = false,
            virtioRngEnabled = false,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            enable3dAcceleration = true,
            nicModel = "rtl8139",
            storageController = "ide",
            usbController = "piix3-usb-uhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "core2duo",
            audioDevice = "AC97",
            displayResolution = "1024x768",
            legacyXpAcpiMode = true
        ),
        VmConfigurationPreset(
            id = "ALPINE_FAST_SERVER",
            title = "Alpine Linux Ultra-Fast MicroVM",
            subtitle = "Sub-3s ARM64 Boot • Cortex-A76 • VirtIO-Blk + RNG • Minimal RAM",
            defaultVmName = "Alpine Linux Fast Server",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 1024,
            recommendedDiskSizeGb = 8,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 256,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "none"
        ),
        VmConfigurationPreset(
            id = "MACOS_DARWIN_OPENCORE",
            title = "macOS Darwin OpenCore Profile",
            subtitle = "Q35 + OpenCore EFI • AHCI/NVMe • Intel e1000e • NEC USB 3.0 xHCI",
            defaultVmName = "macOS Darwin Workstation",
            osFamily = "macOS",
            recommendedOsTheme = OsVisualTheme.MACOS_AQUA,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 6,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "OPENCORE_EFI",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "+invtsc",
            customCliFlags = "-smbios type=2",
            vgaCard = "vmware-svga",
            enable3dAcceleration = false,
            nicModel = "e1000e",
            storageController = "ahci",
            usbController = "nec-usb-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "AUTO_FAST",
            audioDevice = "intel-hda"
        ),
        VmConfigurationPreset(
            id = "WIN11_X64_GAMING_VENUS",
            title = "Windows 11 x64 Gaming (Vulkan Venus 3D • 144 Hz)",
            subtitle = "EPYC Genoa • VirtIO VGA Venus (2GB Blob) • NVMe SSD • VirtIO Sound + NetKVM",
            defaultVmName = "Windows 11 x64 Venus Gaming",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_X86_64,
            recommendedCores = 6,
            recommendedRamMb = 4096,
            recommendedDiskSizeGb = 64,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "VULKAN_VENUS",
            bootloaderMode = "UEFI_EDK2_NVRAM",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 768,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "virtio-vga-venus",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "nvme",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "EPYC-Genoa",
            audioDevice = "virtio-sound-pci",
            audioBackend = "android_live",
            displayResolution = "1280x720",
            recommendedL2CacheMb = -1
        ),
        VmConfigurationPreset(
            id = "ALMALINUX_9_ARM64_WORKSTATION",
            title = "AlmaLinux 9 ARM64 Workstation (Ampere Altra)",
            subtitle = "Neoverse-N1 Server Silicon • VirGL 3D • PVSCSI / VirtIO-Blk • 144Hz Ready",
            defaultVmName = "AlmaLinux 9 ARM64",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRGL_OPENGL_ES",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-gl-pci",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "AMPERE_ALTRA",
            audioDevice = "virtio-sound-pci",
            audioBackend = "android_live",
            displayResolution = "1280x720"
        ),
        VmConfigurationPreset(
            id = "FREEBSD_14_DESKTOP",
            title = "FreeBSD 14 Desktop (UEFI • e1000e + VirtIO-GPU)",
            subtitle = "BSD Unix Workstation • ARM64 UEFI • PVSCSI/VirtIO • Intel HDA Audio",
            defaultVmName = "FreeBSD 14 ARM64",
            osFamily = "Unix",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 24,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "e1000e",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD",
            cpuModel = "cortex-a76",
            audioDevice = "ich9-intel-hda",
            audioBackend = "android_live",
            displayResolution = "1280x720"
        ),
        VmConfigurationPreset(
            id = "DOS_WIN98_GUS_RETRO",
            title = "MS-DOS 6.22 / Win98SE Retro (Gravis GUS + ATI Rage128)",
            subtitle = "Pentium III • Classic 128K SeaBIOS • IDE + i82550 Ethernet • GUS Wavetable Audio",
            defaultVmName = "Win98SE / DOS Retro PC",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.WINDOWS_11_FLUENT,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_I386,
            recommendedCores = 1,
            recommendedRamMb = 512,
            recommendedDiskSizeGb = 8,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "SEABIOS_CLASSIC_128K",
            performancePreset = "BALANCED",
            tcgTbSizeMb = 256,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = false,
            virtioMultiQueue = false,
            virtioRngEnabled = false,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "ati-rage128",
            enable3dAcceleration = false,
            nicModel = "i82550",
            storageController = "ide",
            usbController = "piix3-usb-uhci",
            hidDeviceMode = "PS2_LEGACY",
            cpuModel = "pentium3",
            audioDevice = "gus",
            audioBackend = "android_live",
            displayResolution = "1024x768"
        ),
        VmConfigurationPreset(
            id = "ULTRA_REFRESH_144HZ_MEDIA",
            title = "Ultra-Smooth 144Hz Desktop (Rutabaga/Venus + SDL2)",
            subtitle = "Snapdragon 8 Elite Gen 2 • 144Hz Native SurfaceView • Turbo RGB565 + VirtIO Audio",
            defaultVmName = "144Hz Turbo Desktop ARM64",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.QEMU,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 3072,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "VULKAN_VENUS",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 768,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = false,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-gl-venus",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "SNAPDRAGON_8_ELITE_GEN2",
            audioDevice = "virtio-sound-pci",
            audioBackend = "android_live",
            displayResolution = "1280x720"
        ),
        VmConfigurationPreset(
            id = "AVF_PROTECTED_MICRODROID_EL2",
            title = "Protected Microdroid EL2 (Built-In pVM • 0 MB)",
            subtitle = "Zero-download Android /apex/com.android.virt/etc/fs/microdroid.img on pKVM / Gunyah EL2",
            defaultVmName = "Protected Microdroid EL2",
            osFamily = "Microdroid",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.AVF_MICRODROID_EL2,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 1024,
            recommendedDiskSizeGb = 0,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = false,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 256,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "ramfb",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "none",
            audioBackend = "none"
        ),
        VmConfigurationPreset(
            id = "AVF_PROTECTED_ALPINE_PVM",
            title = "Alpine Linux 3.21 Protected EL2 pVM (ARM64)",
            subtitle = "Protected Microdroid EL2 + Alpine MiniRootFS (auto-routes to PRoot ARM64 if installed)",
            defaultVmName = "Alpine 3.21 Protected pVM",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.AVF_MICRODROID_EL2,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 1024,
            recommendedDiskSizeGb = 0,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = false,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 256,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "none",
            audioBackend = "none"
        ),
        VmConfigurationPreset(
            id = "AVF_PROTECTED_UBUNTU_PVM",
            title = "Ubuntu 24.04 Protected EL2 pVM (ARM64)",
            subtitle = "Protected Microdroid EL2 + Ubuntu 24.04 Base RootFS (auto-routes to PRoot ARM64)",
            defaultVmName = "Ubuntu 24.04 Protected pVM",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.AVF_MICRODROID_EL2,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 0,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = false,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 384,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "none",
            audioBackend = "none"
        ),
        VmConfigurationPreset(
            id = "AVF_PROTECTED_DEBIAN_FERROCHROME",
            title = "Ferrochrome Debian 12 ARM64 (AVF EL2 / QEMU)",
            subtitle = "Android Terminal Debian ARM64 • Native nonPVM EL2 or QEMU 11.1.4 VirtIO Fallback",
            defaultVmName = "Ferrochrome Debian 12 ARM64",
            osFamily = "Linux",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.AVF_FERROCHROME,
            architecture = ARCH_AARCH64,
            recommendedCores = 4,
            recommendedRamMb = 2048,
            recommendedDiskSizeGb = 8,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = false,
            turnipZinkEnabled = false,
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = false,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "none",
            hidDeviceMode = "VIRTIO_ONLY",
            cpuModel = "cortex-a76",
            audioDevice = "virtio-sound-pci",
            audioBackend = "android_live"
        ),
        VmConfigurationPreset(
            id = "AVF_MICRODROID_EL2_BOX64_WINE",
            title = "Wine: SnapVM Cyber (Box64 / FEXCore)",
            subtitle = "Wine x86/x64 Container • SnapVM Cyber Neon Theme, Wallpaper & Software Suite • Adreno GPU Direct Acceleration",
            defaultVmName = "Wine SnapVM Cyber Desktop",
            osFamily = "Windows",
            recommendedOsTheme = OsVisualTheme.SNAPVM_CYBER,
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            architecture = ARCH_AARCH64,
            recommendedCores = 6,
            recommendedRamMb = 4096,
            recommendedDiskSizeGb = 32,
            displayBackend = DISPLAY_QGE,
            virglOpenGlEs = true,
            turnipZinkEnabled = true,
            vGpuEnabled = true,
            gpuAccelMode = "ZINK_TURNIP",
            bootloaderMode = "UEFI_EDK2",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            cpuExtraFlags = "",
            customCliFlags = "",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = true,
            nicModel = "virtio-net-pci",
            storageController = "virtio-blk",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "max,pauth-impdef=on",
            audioDevice = "intel-hda",
            audioBackend = "android_live",
            displayResolution = "1280x720",
            recommendedPortForwardRules = "tcp:127.0.0.1:7890-:7890,tcp:127.0.0.1:7891-:7891,tcp:127.0.0.1:3389-:3389"
        )
    )

    fun binaryFileNameForArch(architecture: String): String {
        return when (architecture) {
            ARCH_X86_64 -> "libqemu-system-x86_64.so"
            ARCH_I386 -> "libqemu-system-i386.so"
            else -> "libqemu-system-aarch64.so"
        }
    }

    /**
     * Routes ONLY `vmvga-aero-dxvk` on non-legacy `x86_64` guests to the side-by-side Phase 2
     * VMVGA QEMU binary (`libqemu-system-x86_64-vmvga.so`) when bundled (or during synthetic
     * non-existent-dir CLI previews), keeping ALL other `x86_64` presets (`virtio-vga-gl`, `qxl`,
     * `vmware-svga`, `std`, etc.) on stock Termux `libqemu-system-x86_64.so` with SPICE/Pulse/VirGL.
     */
    fun binaryFileNameForVm(
        vm: VirtualMachineEntity,
        nativeLibraryDir: String = "",
        isLegacyXpOr9x: Boolean = isWin95Or98MeOnly(vm)
    ): String {
        if (vm.architecture == ARCH_X86_64 &&
            vm.vgaCard == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK &&
            !isLegacyXpOr9x
        ) {
            val nativeDirFile = if (nativeLibraryDir.isNotBlank()) File(nativeLibraryDir) else null
            val vmvgaExistsOrSynthetic = nativeDirFile == null ||
                !nativeDirFile.isDirectory ||
                File(nativeDirFile, QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY).exists()
            if (vmvgaExistsOrSynthetic) {
                return QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY
            }
        }
        return binaryFileNameForArch(vm.architecture)
    }

    /**
     * Downgrades experimental 3D/VMVGA/VirGL GPU presets to a safe 2D display card during
     * automatic stability fallback. Downgrading `vmvga-aero-dxvk` -> `virtio-vga` BEFORE
     * `binaryFileNameForVm(...)` ensures fallback relaunches stock `libqemu-system-x86_64.so`
     * + `-device virtio-vga` instead of relaunching `libqemu-system-x86_64-vmvga.so`.
     */
    fun applyStabilityFallbackVga(vgaCard: String): String = when (vgaCard) {
        QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
        "virtio-vga-gl", "virtio-vga-venus", "win7-aero-virgl" -> "virtio-vga"
        "virtio-gpu-gl-pci", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga" -> "virtio-gpu-pci"
        else -> vgaCard
    }

    val STANDARD_DISPLAY_RESOLUTIONS = listOf(
        "640x360",
        "800x600",
        "960x540",
        "1024x768",
        "1152x720",
        "1280x720",
        "1280x800",
        "1600x900",
        "1920x1080",
        "2560x1440"
    )

    val ULTRAWIDE_DISPLAY_RESOLUTIONS = listOf(
        "1280x592" to "1280×592 (19.5:9 Phone)",
        "1560x720" to "1560×720 (19.5:9 Phone)",
        "1280x544" to "1280×544 (21:9 UW)",
        "1680x720" to "1680×720 (21:9 UW)",
        "1600x720" to "1600×720 (20:9)",
        "2160x1080" to "2160×1080 (18:9)",
        "2400x1080" to "2400×1080 (20:9)",
        "2560x1080" to "2560×1080 (21:9)",
        "3440x1440" to "3440×1440 (21:9 UWQHD)",
        "3840x1080" to "3840×1080 (32:9 Super UW)"
    )

    fun parseResolution(resolution: String): Pair<Int, Int> {
        val parts = resolution.lowercase().split("x")
        val w = parts.getOrNull(0)?.trim()?.toIntOrNull()?.coerceIn(640, 3840) ?: 1280
        val h = parts.getOrNull(1)?.trim()?.toIntOrNull()?.coerceIn(360, 2160) ?: 720
        return w to h
    }

    /**
     * Dynamically constructs the complete QEMU CLI argument list with:
     * - `-L <qemuShareDir>` so all 78+ bundled ROMs, BIOSes, UEFI Secure Boot, VGABIOSes, EFI NIC ROMs & keymaps resolve cleanly
     * - Native-speed KVM auto-selection OR ARM64 `pauth-impdef=on` (5x-10x TCG speedup) + x86/i386 -> ARM64 MTTCG JIT tuning
     * - Real-time Android stereo speaker audio via `-audiodev wav,id=snd0,path=...,frequency=44100,channels=2`
     * - Full virtual hardware devices: Graphics + 3D Acceleration (VirGL/Turnip/Zink) + EDID,
     *   Sound Cards, Network NICs, HID Input Devices, 12 BIOS/UEFI modes, Storage I/O Controllers, and USB Controllers
     */
    fun buildCommand(context: Context, vm: VirtualMachineEntity): List<String> {
        val nativeLibraryDir = context.applicationInfo?.nativeLibraryDir
            ?: "/data/app/${BuildConfig.APPLICATION_ID}/lib/arm64"
        val kvmAccessible = File("/dev/kvm").canRead() && File("/dev/kvm").canWrite()
        val primaryPath = if (vm.primaryImageUri.isNotBlank()) {
            vm.primaryImageUri
        } else {
            File(
                EngineModeRouter.qemuDisksDir(context.filesDir),
                vm.primaryImageName.ifBlank { "vm_${vm.id}.qcow2" }
            ).absolutePath
        }
        val base = buildCommand(
            vm = vm,
            nativeLibraryDir = nativeLibraryDir,
            kvmAccessible = kvmAccessible && vm.useKvmIfAvailable,
            primaryImagePath = primaryPath
        ).toMutableList()
        val notebook = runCatching {
            SnapInputAndDisplayShaderEngine.loadQemuParamNotebook(context.filesDir, vm.id.toString())
        }.getOrNull()
        if (notebook != null) {
            if (notebook.lastFloppyPath.isNotBlank() && File(notebook.lastFloppyPath).isFile) {
                base.add("-fda")
                base.add(notebook.lastFloppyPath)
            }
            base.addAll(notebook.tokenizedExtraArgs())
        }
        return base
    }

    fun buildCommand(
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String? = null,
        uefiBiosPath: String? = null,
        uefiVarsPath: String? = null,
        qmpSocketPath: String? = null,
        sharedFolderHostPath: String? = null,
        kernelPath: String? = null,
        initrdPath: String? = null,
        dtbPath: String? = null,
        guestAgentSocketPath: String? = null,
        qemuShareDirPath: String? = null,
        availableHostRamMb: Int? = null,
        qemuBinarySupportsEglGl: Boolean = false,
        audioStreamWavPath: String? = null,
        qemuCapabilities: QemuCapabilities = QemuCapabilities(),
        vncUnixSocketPath: String? = null,
        loadVmTag: String? = null,
        sandboxSnapshotMode: Boolean = false,
        luksPassphrase: String? = null,
        lanVncBindAll: Boolean = false,
        pcapOutputPath: String? = null,
        adBlockDnsPort: Int? = null,
        customDriverIsoPath: String? = vm.customDriverIsoUri,
        hwBridgeSocketPath: String? = null,
        bootSplashOptIn: Boolean = false,
        hostHardwareSummary: SnapRealFirmwareEngine.HostHardwareSplashSummary? = null,
        attachedUsbRedirDevices: List<AttachedUsbRedirDevice> = emptyList(),
        forceStockBiosNoSplash: Boolean = false,
        tcgLeanCpuNoAvx: Boolean = false,
        leanWindowsBusNoUhci: Boolean = false,
        primeCore2VcpuTurbo: Boolean = false
    ): List<String> {
        val selectedBinaryName = binaryFileNameForVm(
            vm = vm,
            nativeLibraryDir = nativeLibraryDir,
            isLegacyXpOr9x = isLegacyXpOrPreVistaWindows(vm, primaryImagePath, driverIsoPath)
        )
        val usesVmvgaSideBySideBinary = selectedBinaryName == QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY
        val binaryPath = File(nativeLibraryDir, selectedBinaryName).absolutePath
        val args = mutableListOf<String>()
        args.add(binaryPath)

        // Point QEMU directly at our extracted 73-file ROM/BIOS/VGABIOS/EFI/keymap directory
        if (!qemuShareDirPath.isNullOrBlank()) {
            args.add("-L")
            args.add(qemuShareDirPath)
        }

        // OOM-Safe dynamic RAM & TCG translation buffer governor so Android lmkd never kills the VM
        val is39BitHost = VirtualAddressSpaceProber.is39BitKernel()
        val baseSafeRam = if (availableHostRamMb != null && availableHostRamMb > 768) {
            val safeRatio = if (availableHostRamMb >= 4096) 0.78 else 0.72
            val maxSafeGuest = ((availableHostRamMb * safeRatio).toInt()).coerceAtLeast(512)
            vm.ramLimitMb.coerceIn(256, maxSafeGuest)
        } else {
            vm.ramLimitMb.coerceAtLeast(256)
        }
        val safeRamMb = if (is39BitHost) {
            val physical50Pct = if (availableHostRamMb != null) (availableHostRamMb * 0.50).toInt() else 4096
            baseSafeRam.coerceAtMost(4096).coerceAtMost(physical50Pct.coerceAtLeast(256))
        } else {
            baseSafeRam
        }

        val isArm64 = vm.architecture == ARCH_AARCH64
        val isX86Family = vm.architecture == ARCH_X86_64 || vm.architecture == ARCH_I386
        val isWindowsArm64 = isArm64 && (
            vm.osFamily.equals("Windows", ignoreCase = true) ||
                vm.name.contains("win", ignoreCase = true) ||
                (driverIsoPath?.contains("win", ignoreCase = true) == true) ||
                primaryImagePath.contains("win", ignoreCase = true)
            )
        val isMaxPerfMinimal = vm.performancePreset.equals("MAX_PERF_MINIMAL", ignoreCase = true)
        val isVmvgaAeroRequested = vm.vgaCard == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK
        val is64BitWindows = (vm.architecture == ARCH_X86_64 || isWindowsArm64) && (
            vm.osFamily.contains("Windows", ignoreCase = true) ||
                vm.name.contains("win", ignoreCase = true) ||
                isVmvgaAeroRequested
            )
        val tbSize = resolveEffectiveTcgTbSizeMb(
            configuredTbSizeMb = vm.tcgTbSizeMb,
            guestRamMb = safeRamMb,
            availableHostRamMb = availableHostRamMb,
            is64BitWindows = is64BitWindows,
            is39BitHost = is39BitHost
        )

        val gunyahNodeReadable = try {
            val gFile = File("/dev/gunyah")
            gFile.exists() && gFile.canRead()
        } catch (_: Exception) {
            false
        }
        val resolvedAccel = resolveSafeQemuAccelerator(
            useKvmIfAvailable = vm.useKvmIfAvailable,
            kvmAccessible = kvmAccessible,
            gunyahAccessible = gunyahNodeReadable,
            preferGunyahIfSupported = vm.engineType.equals(VirtualizationEngineType.GUNYAH, ignoreCase = true),
            qemuCapabilities = qemuCapabilities,
            tbSizeMb = tbSize
        )
        val useKvm = resolvedAccel.startsWith("kvm")

        args.add("-no-user-config")
        if (!vm.customCliFlags.contains("-overcommit")) {
            args.add("-overcommit")
            args.add("mem-lock=off")
        }

        args.add("-accel")
        args.add(resolvedAccel)

        val effectiveGpuMode = when {
            !vm.vGpuEnabled -> "NONE"
            vm.vgaCard in setOf("virtio-vga-venus", "virtio-gpu-gl-venus") -> "VULKAN_VENUS"
            vm.vgaCard == "virtio-gpu-rutabaga" -> "RUTABAGA_VULKAN"
            vm.enable3dAcceleration && vm.gpuAccelMode == "VIRTIO_2D" -> "VIRGL_OPENGL_ES"
            vm.gpuAccelMode != "VIRTIO_2D" -> vm.gpuAccelMode
            vm.virglOpenGlEs -> "VIRGL_OPENGL_ES"
            else -> "VIRTIO_2D"
        }
        val isExplicitVirglCard = vm.vgaCard in setOf(
            "virtio-gpu-gl-pci", "virtio-vga-gl", "virtio-vga-venus",
            "virtio-gpu-gl-venus", "virtio-gpu-rutabaga", "win7-aero-virgl"
        )
        val eglDisplayPermitted = qemuCapabilities.hasDrmRenderNode && (
            if (qemuCapabilities.probeSucceeded) {
                qemuCapabilities.supportsEglHeadless
            } else {
                qemuBinarySupportsEglGl || qemuCapabilities.supportsEglHeadless || isExplicitVirglCard || (isWindowsArm64 && vm.virglOpenGlEs)
            }
        )
        // On Android, QEMU has no native desktop SDL/OpenGL or GTK window surface and segfaults
        // when launched with `-display sdl,gl=on`. Never enable SDL/GTK display backends on Android.
        val useNativeSdlGlEarly = false
        val canEmitGlDisplay = eglDisplayPermitted
        val effectiveSupportsEglGl = canEmitGlDisplay && (
            if (qemuCapabilities.probeSucceeded) {
                qemuCapabilities.supportsEglHeadless
            } else {
                qemuBinarySupportsEglGl || qemuCapabilities.supportsEglHeadless
            }
        )
        val isDedicatedNonVirglWin7Gpu = vm.vgaCard in setOf(
            "vmvga-aero-dxvk", "retro-3dfx-softgpu",
            "win7-aero-svga3d", "vmware-svga-3d", "vmware-svga", "qxl-vga", "qxl", "intel-hd-graphics"
        )
        val usesHardwareGlInQemu = effectiveSupportsEglGl && !isDedicatedNonVirglWin7Gpu &&
            (effectiveGpuMode == "VIRGL_OPENGL_ES" ||
                effectiveGpuMode == "VIRGL_HOST_BLOBS" ||
                effectiveGpuMode == "AERO_WDDM_3D" ||
                effectiveGpuMode == "VULKAN_VENUS" ||
                effectiveGpuMode == "ZINK_TURNIP" ||
                effectiveGpuMode == "RUTABAGA_VULKAN")
        val usesMemfdBacking = vm.useMemfdBackend ||
            (canEmitGlDisplay && isExplicitVirglCard && (effectiveGpuMode == "VIRGL_HOST_BLOBS" || effectiveGpuMode == "VULKAN_VENUS" || effectiveGpuMode == "RUTABAGA_VULKAN")) ||
            (effectiveSupportsEglGl && (effectiveGpuMode == "VIRGL_HOST_BLOBS" || effectiveGpuMode == "VULKAN_VENUS" || effectiveGpuMode == "RUTABAGA_VULKAN"))

        // Native-Speed CPU Model Selection + Qualcomm Snapdragon ARM PC Hardware Profiles
        // Under TCG (!useKvm), ARMv8.2 `cortex-a76` (with LSE atomics, FP16, DotProd) avoids
        // QEMU 11 `-cpu max` ARMv9 MTE/BTI/NV2 software trap overhead and boots 2x-3x faster
        // while SMBIOS Type 1 & Type 4 still present Qualcomm Snapdragon X2 / X Elite silicon.
        data class SnapdragonSmbiosProfile(
            val product: String,
            val cpuVersion: String,
            val maxSpeedMhz: Int,
            val currentSpeedMhz: Int,
            val tcgCpuModel: String,
            val supportsPauthImpdef: Boolean
        )
        val snapdragonProfile: SnapdragonSmbiosProfile? = if (isArm64) {
            when (vm.cpuModel) {
                "SNAPDRAGON_X2_ELITE" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon X2 Elite Compute PC",
                    cpuVersion = "Snapdragon X2 Elite Qualcomm Oryon Gen 3 CPU",
                    maxSpeedMhz = 4400,
                    currentSpeedMhz = 4000,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_X_ELITE_84" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon X Elite CRD X1E-84-100",
                    cpuVersion = "Snapdragon X Elite X1E-84-100 Qualcomm Oryon CPU",
                    maxSpeedMhz = 4200,
                    currentSpeedMhz = 3800,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_X_ELITE", "SNAPDRAGON_X_ELITE_80" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon X Elite CRD X1E-80-100",
                    cpuVersion = "Snapdragon X Elite X1E-80-100 Qualcomm Oryon CPU",
                    maxSpeedMhz = 4000,
                    currentSpeedMhz = 3400,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_X_ELITE_78" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon X Elite PC X1E-78-100",
                    cpuVersion = "Snapdragon X Elite X1E-78-100 Qualcomm Oryon CPU",
                    maxSpeedMhz = 3400,
                    currentSpeedMhz = 3400,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_X_PLUS" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon X Plus PC",
                    cpuVersion = "Snapdragon X Plus X1P-64-100 Qualcomm Oryon CPU",
                    maxSpeedMhz = 3400,
                    currentSpeedMhz = 3200,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_8CX_GEN3" -> SnapdragonSmbiosProfile(
                    product = "Snapdragon 8cx Gen 3 Compute Platform",
                    cpuVersion = "Qualcomm Snapdragon 8cx Gen 3 SC8280XP",
                    maxSpeedMhz = 3000,
                    currentSpeedMhz = 3000,
                    tcgCpuModel = "cortex-a710",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_8CX_GEN2_SQ2" -> SnapdragonSmbiosProfile(
                    product = "Surface Pro X SQ2 / Snapdragon 8cx Gen 2",
                    cpuVersion = "Qualcomm Snapdragon 8cx Gen 2 5G / Microsoft SQ2",
                    maxSpeedMhz = 3150,
                    currentSpeedMhz = 3000,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "RENEGADE_SDM845" -> SnapdragonSmbiosProfile(
                    product = "Project Renegade SDM845 UEFI Platform",
                    cpuVersion = "Qualcomm Snapdragon 845 SDM845 Kryo 385",
                    maxSpeedMhz = 2800,
                    currentSpeedMhz = 2800,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "RENEGADE_SM8250_865" -> SnapdragonSmbiosProfile(
                    product = "Project Renegade SM8250/8350 WoA UEFI Platform",
                    cpuVersion = "Qualcomm Snapdragon 865 / 888 Kryo 585",
                    maxSpeedMhz = 2840,
                    currentSpeedMhz = 2840,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_8_ELITE_GEN2" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon 8 Elite Gen 2 Compute PC",
                    cpuVersion = "Snapdragon 8 Elite Gen 2 SM8850 Oryon CPU",
                    maxSpeedMhz = 4740,
                    currentSpeedMhz = 4200,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_8_ELITE" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon 8 Elite Compute Device",
                    cpuVersion = "Qualcomm Snapdragon 8 Elite SM8750 Oryon",
                    maxSpeedMhz = 4320,
                    currentSpeedMhz = 3530,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "SNAPDRAGON_8_GEN3" -> SnapdragonSmbiosProfile(
                    product = "Qualcomm Snapdragon 8 Gen 3 Compute Platform",
                    cpuVersion = "Qualcomm Snapdragon 8 Gen 3 SM8650 Kryo",
                    maxSpeedMhz = 3300,
                    currentSpeedMhz = 3150,
                    tcgCpuModel = "cortex-a76",
                    supportsPauthImpdef = false
                )
                "AMPERE_ALTRA" -> SnapdragonSmbiosProfile(
                    product = "Ampere Altra Max M128 ARM64 Workstation",
                    cpuVersion = "Ampere Altra Max Neoverse-N1",
                    maxSpeedMhz = 3000,
                    currentSpeedMhz = 3000,
                    tcgCpuModel = "neoverse-n1",
                    supportsPauthImpdef = false
                )
                else -> null
            }
        } else {
            null
        }

        val arm64VectorFlag = if (isArm64 && !useKvm && !vm.arm64Aarch64Off) {
            when (vm.arm64VectorMode.uppercase()) {
                "SVE_128" -> "sve=on,sve128=on"
                "SVE_256" -> "sve=on,sve256=on"
                "SME_FP8" -> "sve=on,sme=on,fp8=on"
                else -> ""
            }
        } else {
            ""
        }

        val cleanExtraCpuFlags = vm.cpuExtraFlags.trim().trim(',')
        // Windows 11 24H2/25H2 ARM64 (build 26100/26300+) requires ARMv8.3 Pointer Authentication (FEAT_PAuth).
        // Under TCG (!useKvm), use `max,pauth-impdef=on,sve=off,sme=off,lpa2=off,pmu=off` for Snapdragon / AUTO_FAST
        // so PAuth executes via fast XOR without SVE/SME/LPA2/QARMA trap overhead, while Linux/Unix ARM64 keeps fast cortex-a76.
        val winArm64NeedsMaxPauth = isWindowsArm64 && !useKvm && (
            snapdragonProfile != null ||
                vm.cpuModel in setOf("AUTO_FAST", "max", "max-v8", "max-v9", "host") ||
                cleanExtraCpuFlags.contains("pauth", ignoreCase = true)
            )

        val isSeaBiosLegacy = vm.bootloaderMode == "SEABIOS_LEGACY"
        val vmHintLower = "${vm.name} ${vm.primaryImageName} $primaryImagePath ${vm.driverIsoName.orEmpty()} ${driverIsoPath.orEmpty()}".lowercase()
        val isWin95Or98 = vm.osFamily.equals("Windows", ignoreCase = true) && listOf(
            "win95", "win 95", "windows 95", "win98", "win 98", "windows 98",
            "winme", "win me", "windows me", "millennium"
        ).any { vmHintLower.contains(it) }
        val isPreVistaWindows = isWin95Or98 || isLegacyXpOrPreVistaWindows(vm, primaryImagePath, driverIsoPath)
        val isLegacyXpCompat = isX86Family && (vm.legacyXpAcpiMode || isPreVistaWindows)
        val isAcpiDisabled = isX86Family && vm.disableAcpi
        val forceLegacyPcForXpOrAcpi = isLegacyXpCompat || isAcpiDisabled
        val legacyXpUnconfiguredEntityDefaults = vm.legacyXpAcpiMode && vm.bootloaderMode == "UEFI_EDK2"

        val resolvedBaseCpu = when {
            isArm64 && !useKvm && vm.arm64Aarch64Off -> "max"
            isArm64 && !useKvm && arm64VectorFlag.isNotEmpty() -> "max"
            isArm64 && (vm.cpuModel == "max-v9" || vm.cpuModel == "max-v8") -> "max"
            winArm64NeedsMaxPauth -> "max"
            useKvm && (vm.cpuModel == "AUTO_FAST" || vm.cpuModel == "host" || snapdragonProfile != null) -> "host"
            snapdragonProfile != null -> snapdragonProfile.tcgCpuModel
            vm.architecture == ARCH_I386 -> when {
                vm.cpuModel in setOf("pentium3", "athlon", "core2duo", "qemu32") -> vm.cpuModel
                isPreVistaWindows || isLegacyXpCompat -> "pentium3"
                else -> "qemu32"
            }
            vm.architecture == ARCH_X86_64 && isLegacyXpCompat -> when {
                vm.cpuModel in setOf("core2duo", "qemu64", "athlon", "pentium3", "Nehalem") -> vm.cpuModel
                else -> "core2duo"
            }
            vm.architecture == ARCH_X86_64 && isSeaBiosLegacy -> when {
                vm.cpuModel == "AUTO_FAST" || (vm.cpuModel == "host" && !useKvm) -> "qemu64"
                vm.cpuModel == "X86_ARM64_DYNAREC" -> "max"
                vm.cpuModel in setOf(
                    "max", "qemu64", "GraniteRapids", "SapphireRapids", "Icelake-Client",
                    "Skylake-Client", "Haswell", "Broadwell", "Nehalem", "core2duo",
                    "EPYC-Genoa", "EPYC-Milan", "EPYC-Rome", "EPYC", "athlon", "pentium3"
                ) -> vm.cpuModel
                else -> "qemu64"
            }
            vm.cpuModel == "X86_ARM64_DYNAREC" -> "max"
            vm.cpuModel == "host" && !useKvm -> if (isArm64) "cortex-a76" else "max"
            vm.cpuModel == "AUTO_FAST" -> if (isArm64) "cortex-a76" else "max"
            isArm64 && vm.cpuModel in setOf(
                "cortex-a78ae", "cortex-a76", "cortex-a710", "cortex-a55", "cortex-a53", "cortex-a35",
                "neoverse-v1", "neoverse-n2", "neoverse-n1", "cortex-a72", "cortex-a57", "a64fx", "max"
            ) -> vm.cpuModel
            isX86Family && vm.cpuModel in setOf(
                "max", "qemu64", "qemu32", "GraniteRapids", "SapphireRapids", "Icelake-Client",
                "Skylake-Client", "Haswell", "Broadwell", "Nehalem", "core2duo",
                "EPYC-Genoa", "EPYC-Milan", "EPYC-Rome", "EPYC", "athlon", "pentium3"
            ) -> vm.cpuModel
            else -> if (isArm64) "cortex-a76" else "max"
        }

        val arm64FastFlag = when {
            isArm64 && !useKvm && vm.arm64Aarch64Off -> "aarch64=off"
            isArm64 && !useKvm && arm64VectorFlag.isNotEmpty() -> "pauth-impdef=on,$arm64VectorFlag,pmu=off"
            isArm64 && !useKvm && vm.cpuModel == "max-v8" -> "pauth=off,sve=off,sme=off,lpa2=off,pmu=off"
            isArm64 && !useKvm && vm.cpuModel == "max-v9" -> "pauth-impdef=on,pmu=off"
            isWindowsArm64 && !useKvm && resolvedBaseCpu == "max" -> "pauth-impdef=on,sve=off,sme=off,lpa2=off,pmu=off"
            isArm64 && !useKvm && resolvedBaseCpu == "max" && vm.nativeSpeedMode && !cleanExtraCpuFlags.contains("pauth") ->
                "pauth=off,sve=off,sme=off,lpa2=off,pmu=off"
            isArm64 && !useKvm && resolvedBaseCpu in setOf("cortex-a76", "neoverse-n1", "cortex-a72", "cortex-a57") &&
                vm.nativeSpeedMode && !cleanExtraCpuFlags.contains("pmu") ->
                "pmu=off"
            else -> ""
        }

        // On x86_64 UEFI translated to ARM64 via MTTCG JIT, enable L3 cache modeling & non-migratable
        // extensions; strictly omit l3-cache=on,migratable=off for i386, SEABIOS_LEGACY, and XP compat to avoid SIGBUS/0xA5.
        val x86ToArm64JitFlags = if (vm.architecture == ARCH_X86_64 &&
            !isSeaBiosLegacy &&
            !isLegacyXpCompat &&
            !isAcpiDisabled &&
            !useKvm &&
            (vm.nativeSpeedMode || vm.cpuModel == "X86_ARM64_DYNAREC") &&
            resolvedBaseCpu == "max" &&
            !cleanExtraCpuFlags.contains("l3-cache")
        ) {
            "l3-cache=on,migratable=off"
        } else {
            ""
        }

        val safeExtraCpuFlags = when {
            isArm64 && (cleanExtraCpuFlags.contains("+topoext") || cleanExtraCpuFlags.contains("+invtsc")) -> "pmu=off"
            isWindowsArm64 && resolvedBaseCpu == "max" -> cleanExtraCpuFlags
                .split(",")
                .map { it.trim() }
                .filter {
                    it.isNotEmpty() &&
                        !it.startsWith("pauth", ignoreCase = true) &&
                        !it.equals("pmu=off", ignoreCase = true) &&
                        !it.equals("sve=off", ignoreCase = true) &&
                        !it.equals("sme=off", ignoreCase = true) &&
                        !it.equals("lpa2=off", ignoreCase = true)
                }
                .joinToString(",")
            isArm64 && resolvedBaseCpu != "max" -> cleanExtraCpuFlags
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("pauth", ignoreCase = true) }
                .joinToString(",")
                .ifBlank { if (resolvedBaseCpu in setOf("cortex-a76", "cortex-a72", "cortex-a57") && vm.nativeSpeedMode) "pmu=off" else "" }
            isX86Family && cleanExtraCpuFlags == "pmu=off" -> ""
            isX86Family && !useKvm -> cleanExtraCpuFlags
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals("+topoext", ignoreCase = true) && !it.equals("+invtsc", ignoreCase = true) }
                .joinToString(",")
            isArm64 && resolvedBaseCpu in setOf("cortex-a76", "cortex-a72", "cortex-a57") && cleanExtraCpuFlags == "pmu=off" -> "pmu=off"
            else -> cleanExtraCpuFlags
        }

        val hyperVFlags = if (vm.architecture == ARCH_X86_64 &&
            vm.osFamily.equals("Windows", ignoreCase = true) &&
            vm.hyperVEnlightenments &&
            !isPreVistaWindows &&
            !isLegacyXpCompat &&
            !isAcpiDisabled &&
            !safeExtraCpuFlags.contains("hv-time") &&
            !safeExtraCpuFlags.contains("hv_time")
        ) {
            "hv-relaxed,hv-spinlocks=0x1fff,hv-vapic,hv-time,hv-vpindex,hv-synic,hv-stimer,hv-reset,hv-frequencies,hv-tlbflush,hv-ipi,hv-vendor-id=SnapVM"
        } else {
            ""
        }
        val useLeanTcgCpu = tcgLeanCpuNoAvx && !useKvm && vm.architecture == ARCH_X86_64 &&
            !isLegacyXpCompat && !isAcpiDisabled
        val cpuArg = if (useLeanTcgCpu) {
            buildList {
                add("qemu64")
                val leanFlags = "+ssse3,+sse4.1,+sse4.2,+popcnt,+cx16,-avx,-avx2,-fma,l3-cache=on,migratable=off"
                val seenKeys = linkedSetOf<String>()
                listOf(leanFlags, hyperVFlags)
                    .filter { it.isNotEmpty() }
                    .flatMap { it.split(",") }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { token ->
                        val key = token.substringBefore('=').lowercase()
                        if (seenKeys.add(key)) add(token)
                    }
            }.joinToString(",")
        } else {
            buildList {
                add(resolvedBaseCpu)
                val seenKeys = linkedSetOf<String>()
                listOf(arm64FastFlag, x86ToArm64JitFlags, safeExtraCpuFlags, hyperVFlags)
                    .filter { it.isNotEmpty() }
                    .flatMap { it.split(",") }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { token ->
                        val key = token.substringBefore('=').lowercase()
                        if (seenKeys.add(key)) {
                            add(token)
                        }
                    }
            }.joinToString(",")
        }

        // Resolve effective storage controller up front so legacy IDE on x86_64 selects i440FX (`pc`),
        // Windows 7/Vista Auto stays on `ich9-ahci` (preventing 0x0000007B), and ARM64 EDK2 never binds AHCI.
        val preStorageCtrl = resolveEffectiveStorageController(
            vm = vm,
            isLegacyXpCompat = isLegacyXpCompat,
            isWindowsArm64 = isWindowsArm64,
            isArm64 = isArm64,
            isMaxPerfMinimal = isMaxPerfMinimal,
            legacyXpUnconfiguredEntityDefaults = legacyXpUnconfiguredEntityDefaults,
            primaryImagePath = primaryImagePath,
            driverIsoPath = driverIsoPath
        )
        val useLegacyPcMachine = (vm.architecture == ARCH_I386) ||
            (vm.architecture == ARCH_X86_64 && (preStorageCtrl == "ide" || forceLegacyPcForXpOrAcpi))

        val vmvgaResolution = if (isVmvgaAeroRequested && isX86Family) {
            QemuNextGenGpuAndAeroEngine.resolveVmvgaAeroPreset(
                vm = vm,
                capabilities = qemuCapabilities,
                nativeLibraryDir = nativeLibraryDir,
                isLegacyXpOr9x = isPreVistaWindows || isLegacyXpCompat
            )
        } else {
            null
        }
        val allowVmport = !vm.customCliFlags.contains("i8042=off", ignoreCase = true)
        val forceVmportForLeanWinBus = allowVmport && leanWindowsBusNoUhci &&
            isX86Family && vm.osFamily.contains("Windows", ignoreCase = true) && !isWindowsArm64
        when {
            vm.architecture == ARCH_X86_64 && !useLegacyPcMachine -> {
                val q35Opts = StringBuilder("q35")
                if (vm.noHpetOnX86) q35Opts.append(",hpet=off")
                if (isAcpiDisabled) q35Opts.append(",acpi=off")
                if (allowVmport && vmvgaResolution != null && vmvgaResolution.emittedMachineSuffix.isNotEmpty()) q35Opts.append(vmvgaResolution.emittedMachineSuffix)
                if (forceVmportForLeanWinBus && !q35Opts.toString().contains("vmport=")) q35Opts.append(",vmport=on")
                if (usesMemfdBacking) q35Opts.append(",memory-backend=mem0")
                args.add("-machine")
                args.add(q35Opts.toString())
                args.add("-cpu")
                args.add(cpuArg)
                if (vm.nativeSpeedMode && !vm.customCliFlags.contains("ICH9-LPC.disable_s3")) {
                    args.add("-global")
                    args.add("ICH9-LPC.disable_s3=1")
                    if (!vm.customCliFlags.contains("ICH9-LPC.disable_s4")) {
                        args.add("-global")
                        args.add("ICH9-LPC.disable_s4=1")
                    }
                }
            }
            useLegacyPcMachine -> {
                val pcOpts = StringBuilder("pc")
                if (vm.noHpetOnX86) pcOpts.append(",hpet=off")
                if (isAcpiDisabled) pcOpts.append(",acpi=off")
                if (allowVmport && vmvgaResolution != null && vmvgaResolution.emittedMachineSuffix.isNotEmpty()) pcOpts.append(vmvgaResolution.emittedMachineSuffix)
                if (forceVmportForLeanWinBus && !pcOpts.toString().contains("vmport=")) pcOpts.append(",vmport=on")
                if (usesMemfdBacking) pcOpts.append(",memory-backend=mem0")
                args.add("-machine")
                args.add(pcOpts.toString())
                args.add("-cpu")
                args.add(cpuArg)
                if (vm.nativeSpeedMode &&
                    !isLegacyXpCompat &&
                    !isAcpiDisabled &&
                    !vm.customCliFlags.contains("PIIX4_PM.disable_s3")
                ) {
                    args.add("-global")
                    args.add("PIIX4_PM.disable_s3=1")
                    if (!vm.customCliFlags.contains("PIIX4_PM.disable_s4")) {
                        args.add("-global")
                        args.add("PIIX4_PM.disable_s4=1")
                    }
                }
            }
            else -> {
                val gic = when {
                    isWindowsArm64 -> 3
                    vm.experimentalGicV5 -> 5
                    else -> vm.gicVersion.coerceIn(2, 3)
                }
                val highmemVal = if (VirtualAddressSpaceProber.is39BitKernel()) "off" else "on"
                val virtOpts = StringBuilder("virt,gic-version=$gic,highmem=$highmemVal")
                if (gic == 3 && !isWindowsArm64) {
                    virtOpts.append(",its=on")
                }
                if (isWindowsArm64 ||
                    vm.bootloaderMode == "UEFI_EDK2" ||
                    vm.bootloaderMode == "UEFI_QUBE_EDK2" ||
                    vm.bootloaderMode == "UEFI_EDK2_SECURE" ||
                    vm.bootloaderMode == SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL ||
                    vm.bootloaderMode == SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11 ||
                    vm.osFamily.equals("Windows", ignoreCase = true)
                ) {
                    virtOpts.append(",acpi=on")
                }
                if (usesMemfdBacking) {
                    virtOpts.append(",memory-backend=mem0")
                }
                args.add("-machine")
                args.add(virtOpts.toString())
                args.add("-cpu")
                args.add(cpuArg)
            }
        }

        // Inject real Qualcomm Snapdragon ARM PC SMBIOS Type 1 & Type 4 tables for Windows on ARM
        val emittedSnapdragonSmbios = snapdragonProfile != null && !vm.customCliFlags.contains("-smbios")
        if (emittedSnapdragonSmbios && snapdragonProfile != null) {
            args.add("-smbios")
            args.add("type=1,manufacturer=Qualcomm,product=${snapdragonProfile.product},version=SnapVM")
            args.add("-smbios")
            args.add(
                "type=4,manufacturer=Qualcomm Technologies Inc,version=${snapdragonProfile.cpuVersion},max-speed=${snapdragonProfile.maxSpeedMhz},current-speed=${snapdragonProfile.currentSpeedMhz}"
            )
        }

        // Inject REAL SnapUEFI / SnapBIOS Bradley Callison SMBIOS Type 0/1/2/3 & QEMU fw_cfg identity
        // so real Windows (msinfo32, wmic bios, dxdiag) and real Linux (dmidecode) report our custom firmware!
        val isOpenCoreDarwin = vm.bootloaderMode == "OPENCORE_EFI" && isX86Family
        val snapFirmwareIdentityArgs = SnapRealFirmwareEngine.buildRealFirmwareIdentityArgs(
            vm = vm,
            hasExistingSmbiosType1 = emittedSnapdragonSmbios,
            hasExistingSmbiosType2 = isOpenCoreDarwin,
            hostHardwareSummary = hostHardwareSummary
        )
        args.addAll(snapFirmwareIdentityArgs)

        val rawCores = resolveSafeVcpuCount(vm.cpuCores, useKvm, isAcpiDisabled)
        val cores = if (primeCore2VcpuTurbo && !useKvm && isX86Family) 2 else rawCores
        args.add("-smp")
        if (isLegacyXpCompat || isAcpiDisabled) {
            // Keep XP / XP x64 / non-ACPI CPU topology flat and simple (no modern socket/die/hotplug topology)
            args.add("$cores")
        } else {
            args.add("$cores,sockets=1,cores=$cores,threads=1")
        }

        args.add("-m")
        args.add("${safeRamMb}M")

        // Android LMK safety: NEVER emit `-mem-prealloc` (keep `-overcommit mem-lock=off` and lazy
        // `memory-backend-memfd` demand paging so guest RAM faults in smoothly without RSS spikes).
        if (usesMemfdBacking) {
            args.add("-object")
            args.add("memory-backend-memfd,id=mem0,size=${safeRamMb}M")
        }

        // BIOS / UEFI / SnapUEFI / SnapBIOS / QBoot / U-Boot / OpenCore Bootloader Firmware
        // On ARM64 with nativeSpeedMode, boot EDK2 directly in RAM via `-bios` (EmuVariableFvbRuntimeDxe)
        // unless persistent NVRAM pflash is explicitly requested (SnapUEFI Real / Secure / Win11 ARM64).
        val skipUefiForLegacyXp = isLegacyXpCompat && vm.bootloaderMode.startsWith("UEFI_")
        if (!uefiBiosPath.isNullOrBlank() && !vm.biosFirmwareOption.equals("NONE", ignoreCase = true) && !skipUefiForLegacyXp) {
            val codeFile = File(uefiBiosPath)
            val varsFile = uefiVarsPath?.let { File(it) }
            val forceNvramPflash = vm.bootloaderMode in setOf(
                "UEFI_EDK2_NVRAM",
                SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL,
                SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11
            )
            val canUseArm64Pflash = isArm64 &&
                (forceNvramPflash || isWindowsArm64 || !vm.nativeSpeedMode) &&
                varsFile != null &&
                codeFile.exists() &&
                varsFile.exists()
            val canUseX86Pflash = isX86Family &&
                !isLegacyXpCompat &&
                !vm.bootloaderMode.startsWith("SEABIOS_") &&
                vm.bootloaderMode != SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL &&
                vm.bootloaderMode !in setOf("QBOOT_FAST", "LINUXBOOT_DMA", "MULTIBOOT_DMA", "PVH_DIRECT") &&
                varsFile != null &&
                codeFile.exists() && codeFile.length() in setOf(2_097_152L, 3_653_632L, 4_194_304L) &&
                varsFile.exists() && varsFile.length() == 540_672L
            if (canUseArm64Pflash || canUseX86Pflash) {
                val unit0 = if (isX86Family) "unit=0," else ""
                val unit1 = if (isX86Family) "unit=1," else ""
                args.add("-drive")
                args.add("if=pflash,format=raw,${unit0}readonly=on,file=${escapeQemuOpt(uefiBiosPath)}")
                args.add("-drive")
                args.add("if=pflash,format=raw,${unit1}file=${escapeQemuOpt(varsFile.absolutePath)}")
            } else if (
                codeFile.name.equals(QemuFirmwareManager.SNAPBIOS_256K, ignoreCase = true) ||
                codeFile.name.equals(QemuFirmwareManager.STOCK_SEABIOS_256K, ignoreCase = true)
            ) {
                // Prefer verified 262,144-byte snapbios-256k.bin unless the automatic crash
                // rollback guard (forceStockBiosNoSplash) pinned this VM to stock bios-256k.bin.
                val snapCandidate = if (forceStockBiosNoSplash) {
                    null
                } else {
                    codeFile.parentFile
                        ?.let { File(it, QemuFirmwareManager.SNAPBIOS_256K) }
                        ?.takeIf { it.exists() && it.length() == 262_144L }
                }
                val stockCandidate = codeFile.parentFile
                    ?.let { File(it, QemuFirmwareManager.STOCK_SEABIOS_256K) }
                    ?.takeIf { it.exists() && it.length() == 262_144L }
                val chosen256k = if (forceStockBiosNoSplash) {
                    stockCandidate
                        ?: codeFile.takeIf {
                            it.exists() && it.length() == 262_144L &&
                                !it.name.equals(QemuFirmwareManager.SNAPBIOS_256K, ignoreCase = true)
                        }
                } else {
                    snapCandidate ?: codeFile.takeIf { it.exists() && it.length() == 262_144L } ?: stockCandidate
                }
                if (chosen256k != null) {
                    args.add("-bios")
                    args.add(chosen256k.absolutePath)
                } else {
                    val shareFallback128 = qemuShareDirPath
                        ?.takeIf { it.isNotBlank() }
                        ?.let { File(it, "bios.bin") }
                        ?.takeIf { it.exists() && it.length() == 131_072L }
                        ?: codeFile.parentFile
                            ?.let { File(it, "bios.bin") }
                            ?.takeIf { it.exists() && it.length() == 131_072L }
                    if (shareFallback128 != null) {
                        args.add("-bios")
                        args.add(shareFallback128.absolutePath)
                    }
                }
            } else if (isSeaBiosLegacy && codeFile.name.equals("bios.bin", ignoreCase = true)) {
                if (codeFile.exists() && codeFile.length() == 131_072L) {
                    args.add("-bios")
                    args.add(uefiBiosPath)
                }
            } else {
                args.add("-bios")
                args.add(uefiBiosPath)
            }
        }

        // Bootloader Boot Order, Real Graphical BMP Boot Splash & Interactive Boot Menu
        val safeBootOrder = if (vm.bootloaderMode == "PXE_NETWORK_BOOT") {
            "ncd"
        } else {
            vm.bootOrder.ifBlank { "dc" }.lowercase()
        }
        val isLegacyBiosMode = vm.bootloaderMode.startsWith("SEABIOS_") ||
            vm.bootloaderMode == SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL ||
            vm.bootloaderMode in setOf("QBOOT_FAST", "LINUXBOOT_DMA", "MULTIBOOT_DMA", "PVH_DIRECT", "PXE_NETWORK_BOOT") ||
            skipUefiForLegacyXp
        if (vm.nativeSpeedMode &&
            !isLegacyBiosMode &&
            !isPreVistaWindows &&
            !isLegacyXpCompat &&
            vm.hidDeviceMode != "PS2_LEGACY" &&
            !vm.customCliFlags.contains("-nodefaults")
        ) {
            args.add("-nodefaults")
        }
        val splashPath = SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(
            isSeaBiosLegacy = isSeaBiosLegacy,
            skipUefiForLegacyXp = skipUefiForLegacyXp,
            isVmvgaBoot = usesVmvgaSideBySideBinary ||
                vm.vgaCard.equals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, ignoreCase = true),
            bootSplashOptIn = bootSplashOptIn,
            splashPath = vm.bootSplashImagePath,
            splashFallbackStockBios = forceStockBiosNoSplash
        )
        val splashSuffix = if (splashPath != null) ",splash=${escapeQemuOpt(splashPath)}" else ""
        if ((isSeaBiosLegacy || skipUefiForLegacyXp || forceStockBiosNoSplash) && splashPath == null) {
            // SEABIOS_LEGACY / rollback-guarded VMs strictly omit splash-time= and splash= to prevent fw_cfg BMP SIGBUS.
            args.add("-boot")
            args.add(if (vm.bootMenuEnabled) "order=$safeBootOrder,menu=on" else "order=$safeBootOrder")
        } else if (isX86Family || isLegacyBiosMode) {
            args.add("-boot")
            val splashTimeMs = if (SnapRealFirmwareEngine.isUefiMode(vm.bootloaderMode, vm.architecture) || splashPath != null) 3500 else 3000
            args.add(
                if (vm.bootMenuEnabled) "order=$safeBootOrder,menu=on,splash-time=$splashTimeMs$splashSuffix"
                else "order=$safeBootOrder$splashSuffix"
            )
        } else if (safeBootOrder != "dc" || vm.bootMenuEnabled || splashPath != null) {
            args.add("-boot")
            args.add(
                if (vm.bootMenuEnabled) "order=$safeBootOrder,menu=on,splash-time=3500$splashSuffix"
                else "order=$safeBootOrder$splashSuffix"
            )
        }
        val shimPath = vm.arm64ShimPath?.trim()?.takeIf { it.isNotEmpty() }
        if (isArm64 && shimPath != null) {
            args.add("-shim")
            args.add(shimPath)
        }

        // Direct Linux Kernel Bootloader (-kernel / -initrd / -dtb / -append)
        if (!kernelPath.isNullOrBlank()) {
            args.add("-kernel")
            args.add(kernelPath)
            if (!initrdPath.isNullOrBlank()) {
                args.add("-initrd")
                args.add(initrdPath)
            }
            if (!dtbPath.isNullOrBlank()) {
                args.add("-dtb")
                args.add(dtbPath)
            }
            if (vm.kernelCmdline.isNotBlank()) {
                args.add("-append")
                args.add(vm.kernelCmdline.trim())
            }
        }

        // OpenCore macOS Darwin SMBIOS baseline if not explicitly overridden
        if (vm.bootloaderMode == "OPENCORE_EFI" && isX86Family && !vm.customCliFlags.contains("-smbios")) {
            args.add("-smbios")
            args.add("type=2")
        }

        val usesVirtioStorage = preStorageCtrl in setOf("virtio-blk", "virtio-scsi", "nvme", "ufs", "sdhci-pci", "usb-storage")
        val suppressLegacyVirtioClutter = isLegacyXpCompat && !usesVirtioStorage
        // Dedicated Asynchronous I/O Thread for zero-lock block/SCSI data-plane throughput
        if (vm.ioThreadEnabled && !suppressLegacyVirtioClutter) {
            args.add("-object")
            args.add("iothread,id=iothread0")
        }

        // USB Controller (must be created BEFORE usb-storage / usb-audio / usb-tablet / usb-kbd devices)
        // Windows 7 / Vista / 2008 / XP lack inbox USB 3.0 xHCI drivers (`qemu-xhci`), which breaks
        // `usb-tablet` and forces relative PS/2 cursor drift. Automatically route default `qemu-xhci` to
        // `piix3-usb-uhci` unless the user explicitly selected `nec-usb-xhci`, `usb-ehci`, `pci-ohci`, or `none`.
        val osIdentityHintLower = "${vm.name} ${vm.primaryImageName} $primaryImagePath ${vm.osFamily}".lowercase()
        val isModernWin8To11 = listOf(
            "win8", "win 8", "windows 8", "win10", "win 10", "windows 10",
            "win11", "win 11", "windows 11", "server 2016", "server 2019",
            "server 2022", "server 2025"
        ).any { osIdentityHintLower.contains(it) }
        val isLegacyWindowsX86 = isLegacyWindows7OrOlderX86(vm, primaryImagePath, driverIsoPath) ||
            (isX86Family && vm.osFamily.contains("Windows", ignoreCase = true) && !isModernWin8To11 && (
                isPreVistaWindows || isLegacyXpCompat ||
                    vm.vgaCard.lowercase().contains("std") || vm.vgaCard.lowercase().contains("cirrus") ||
                    vm.vgaCard.lowercase().contains("vmware") || vm.vgaCard.equals("win7-aero-virgl", ignoreCase = true) ||
                    vm.vgaCard.equals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, ignoreCase = true)
                ))
        val applyLeanWinBus = leanWindowsBusNoUhci && isX86Family &&
            vm.osFamily.contains("Windows", ignoreCase = true) && !isWindowsArm64
        val effectiveUsbController = when {
            isMaxPerfMinimal -> "none"
            applyLeanWinBus -> "none"
            isWindowsArm64 && vm.usbController == "none" && vm.fastRdpMode -> "none"
            isWindowsArm64 -> "qemu-xhci" // Windows 11 ARM64 uses in-box usbxhci.sys for USB CD-ROM + keyboard + mouse
            isLegacyWindowsX86 && (vm.usbController.equals("qemu-xhci", ignoreCase = true) || vm.usbController.isBlank()) -> "piix3-usb-uhci"
            !vm.usbXhciEnabled && vm.usbController == "qemu-xhci" -> "none"
            isArm64 && vm.usbController in setOf("piix3-usb-uhci", "vt82c686b-usb-uhci") -> "qemu-xhci"
            else -> vm.usbController.ifBlank { "qemu-xhci" }
        }
        val usbBusName: String? = when (effectiveUsbController) {
            "qemu-xhci" -> {
                args.add("-device")
                args.add("qemu-xhci,id=xhci")
                "xhci.0"
            }
            "nec-usb-xhci" -> {
                args.add("-device")
                args.add("nec-usb-xhci,id=xhci")
                "xhci.0"
            }
            "usb-ehci" -> {
                args.add("-device")
                args.add("usb-ehci,id=ehci")
                "ehci.0"
            }
            "piix3-usb-uhci" -> {
                args.add("-device")
                args.add("piix3-usb-uhci,id=uhci")
                "uhci.0"
            }
            "vt82c686b-usb-uhci" -> {
                args.add("-device")
                args.add("vt82c686b-usb-uhci,id=uhci")
                "uhci.0"
            }
            "pci-ohci" -> {
                args.add("-device")
                args.add("pci-ohci,id=ohci")
                "ohci.0"
            }
            else -> null
        }

        // SCSI Controller for CD-ROM ISO drives (supports QMP blockdev-change-medium hot-swap via id=scsi_cdrom0).
        // For Legacy XP / IDE / Classic SCSI / AHCI profiles, avoid attaching modern virtio-scsi-pci unless VirtIO-SCSI or an auxiliary SCSI CD-ROM is active.
        val usesScsi0ForAuxiliaryIso =
            (!vm.unattendedIsoPath.isNullOrBlank() && usbBusName == null && !(isX86Family && preStorageCtrl == "ide") && preStorageCtrl != "ahci") ||
                (!vm.cloudInitIsoPath.isNullOrBlank() && !(isWindowsArm64 && usbBusName != null) && !(isX86Family && preStorageCtrl == "ide") && preStorageCtrl != "ahci")
        val needsVirtioScsiController = if (applyLeanWinBus) {
            preStorageCtrl == "virtio-scsi" || usesScsi0ForAuxiliaryIso
        } else {
            !suppressLegacyVirtioClutter || preStorageCtrl == "virtio-scsi" || usesScsi0ForAuxiliaryIso
        }
        if (needsVirtioScsiController) {
            args.add("-device")
            val scsiBuilder = StringBuilder("virtio-scsi-pci,id=scsi0")
            if (vm.ioThreadEnabled && !suppressLegacyVirtioClutter) {
                scsiBuilder.append(",iothread=iothread0")
            }
            if (vm.virtioMultiQueue && cores > 1) {
                scsiBuilder.append(",num_queues=${cores.coerceAtMost(4)}")
            }
            args.add(scsiBuilder.toString())
        }

        val safeCacheMode = vm.diskCacheMode.ifBlank { "writeback" }.lowercase()
        val safeAioMode = vm.diskAioMode.ifBlank { "threads" }.lowercase()

        // Primary Disk Image or Boot ISO with selectable Storage I/O Controller
        // Windows 11 ARM64 ships with in-box NVMe (stornvme.sys) but NOT VirtIO-Blk (viostor.sys),
        // so automatically upgrade default virtio-blk to nvme for Windows ARM64 VMs.
        val effectiveStorageCtrl = when {
            preStorageCtrl == "usb-storage" && usbBusName == null -> "virtio-blk"
            else -> preStorageCtrl
        }

        // Windows Setup (Win10/11/Server) ships inbox AHCI (storahci.sys) but NOT VirtIO-SCSI (vioscsi.sys),
        // so attach CD-ROMs to ich9-ahci when the primary OS disk uses NVMe to avoid "missing media driver".
        val effectiveCustomDriverIso = customDriverIsoPath?.takeIf { it.isNotBlank() }
        val isWindowsOsFamily = vm.osFamily.contains("Windows", ignoreCase = true)
        val useAhciForWindowsNvmeCd = isX86Family &&
            isWindowsOsFamily &&
            effectiveStorageCtrl == "nvme"
        // Also ensure ich9-ahci is present on x86/x86_64 Windows VMs when mounting a secondary custom driver ISO
        // (cdrom1) alongside virtio-blk/virtio-scsi so Windows Setup/guest OS always sees cdrom1 via inbox AHCI.
        val useAhciForCustomDriverCd = effectiveCustomDriverIso != null &&
            isX86Family &&
            effectiveStorageCtrl != "ahci" &&
            effectiveStorageCtrl != "ide" &&
            !useAhciForWindowsNvmeCd &&
            (isWindowsOsFamily || effectiveStorageCtrl == "nvme")
        val hasAhci0Controller = effectiveStorageCtrl == "ahci" || useAhciForWindowsNvmeCd || useAhciForCustomDriverCd
        // Pre-instantiate selected classic SCSI, SATA/AHCI, or SDHCI HBA controllers so both HDD & CD-ROM can bind cleanly
        when (effectiveStorageCtrl) {
            "ahci" -> {
                args.add("-device")
                args.add("ich9-ahci,id=ahci0")
            }
            "nvme" -> if (useAhciForWindowsNvmeCd || useAhciForCustomDriverCd) {
                args.add("-device")
                args.add("ich9-ahci,id=ahci0")
            }
            else -> if (useAhciForCustomDriverCd) {
                args.add("-device")
                args.add("ich9-ahci,id=ahci0")
            }
        }
        when (effectiveStorageCtrl) {
            "ahci", "nvme" -> Unit
            "pvscsi" -> {
                args.add("-device")
                args.add("pvscsi,id=pvscsi0")
            }
            "lsi-scsi" -> {
                args.add("-device")
                args.add("lsi53c895a,id=lsi0")
            }
            "lsi53c810" -> {
                args.add("-device")
                args.add("lsi53c810,id=lsi810")
            }
            "megasas" -> {
                args.add("-device")
                args.add("megasas,id=mega0")
            }
            "megasas-gen2" -> {
                args.add("-device")
                args.add("megasas-gen2,id=mega0")
            }
            "am53c974" -> {
                args.add("-device")
                args.add("am53c974,id=amdscsi0")
            }
            "dc390" -> {
                args.add("-device")
                args.add("dc390,id=dcscsi0")
            }
            "ufs" -> {
                args.add("-device")
                args.add("ufs,id=ufs0")
            }
            "sdhci-pci" -> {
                args.add("-device")
                args.add("sdhci-pci,id=sdhci0")
            }
        }

        val cdBootIdx = if (safeBootOrder.startsWith("d")) 1 else 2
        val diskBootIdx = if (safeBootOrder.startsWith("d")) 2 else 1
        val remoteIsoJsonSpec = vm.remoteIsoUrl
            ?.takeIf { RemoteHttpIsoValidator.isValidHttpOrHttpsUrl(it) }
            ?.let { RemoteHttpIsoValidator.buildQemuJsonBlockSpec(it) }
        val effectivePrimaryPath = if (primaryImagePath.isBlank() && remoteIsoJsonSpec != null) {
            remoteIsoJsonSpec
        } else {
            primaryImagePath
        }
        val effectivePrimaryFormat = if (primaryImagePath.isBlank() && remoteIsoJsonSpec != null) {
            "ISO"
        } else {
            vm.primaryImageFormat
        }
        val primaryIsIso = effectivePrimaryPath.isNotBlank() && effectivePrimaryFormat.equals("ISO", ignoreCase = true)

        if (effectivePrimaryPath.isNotBlank()) {
            val safePrimaryPath = escapeQemuOpt(effectivePrimaryPath)
            when (effectivePrimaryFormat.uppercase()) {
                "ISO" -> {
                    args.add("-drive")
                    args.add("file=$safePrimaryPath,media=cdrom,readonly=on,file.locking=off,if=none,id=cd0,cache=unsafe,aio=threads")
                    args.add("-device")
                    when {
                        effectiveStorageCtrl == "ahci" || useAhciForWindowsNvmeCd ->
                            args.add("ide-cd,drive=cd0,bus=ahci0.0,bootindex=$cdBootIdx")
                        isX86Family && effectiveStorageCtrl == "ide" ->
                            args.add("ide-cd,drive=cd0,bootindex=$cdBootIdx")
                        effectiveStorageCtrl == "pvscsi" ->
                            args.add("scsi-cd,drive=cd0,bus=pvscsi0.0,bootindex=$cdBootIdx")
                        effectiveStorageCtrl == "lsi-scsi" ->
                            args.add("scsi-cd,drive=cd0,bus=lsi0.0,bootindex=$cdBootIdx")
                        effectiveStorageCtrl == "lsi53c810" ->
                            args.add("scsi-cd,drive=cd0,bus=lsi810.0,bootindex=$cdBootIdx")
                        effectiveStorageCtrl in setOf("megasas", "megasas-gen2") ->
                            args.add("scsi-cd,drive=cd0,bus=mega0.0,bootindex=$cdBootIdx")
                        effectiveStorageCtrl == "am53c974" ->
                            args.add("scsi-cd,drive=cd0,bus=amdscsi0.0,bootindex=$cdBootIdx")
                        effectiveStorageCtrl == "dc390" ->
                            args.add("scsi-cd,drive=cd0,bus=dcscsi0.0,bootindex=$cdBootIdx")
                        else ->
                            args.add("scsi-cd,drive=cd0,bus=scsi0.0,bootindex=$cdBootIdx")
                    }
                    // For Windows ARM64, attach a non-bootable readonly USB mirror so WinPE (which lacks
                    // inbox vioscsi.sys) still sees install.wim via inbox usbstor.sys after fast VirtIO-SCSI UEFI boot!
                    if (isWindowsArm64 && usbBusName != null) {
                        args.add("-drive")
                        args.add("file=$safePrimaryPath,media=cdrom,readonly=on,file.locking=off,if=none,id=cd0_usb,cache=unsafe,aio=threads")
                        args.add("-device")
                        args.add("usb-storage,drive=cd0_usb,bus=$usbBusName,removable=on")
                    }
                }
                else -> {
                    val fmt = when (vm.primaryImageFormat.uppercase()) {
                        "QCOW2" -> "qcow2"
                        "VMDK" -> "vmdk"
                        "VHDX" -> "vhdx"
                        "VHD", "VPC" -> "vpc"
                        "VDI" -> "vdi"
                        else -> "raw"
                    }
                    val trimSuffix = if (vm.fastTrimDiscard || fmt == "qcow2") ",discard=unmap,detect-zeroes=unmap" else ""
                    val qcow2CacheSuffix = if (fmt == "qcow2") {
                        resolveQcow2CacheOpts(vm, availableHostRamMb)
                    } else {
                        ""
                    }
                    // Stability Lock & Max Disk I/O: when QCOW2 L2/refcount caching is active, or
                    // Max Performance / Fast RDP Windows VirtIO-Blk is active, force writeback + threads.
                    val forceWritebackThreads = (fmt == "qcow2" && qcow2CacheSuffix.isNotEmpty()) ||
                        isMaxPerfMinimal ||
                        (effectiveStorageCtrl == "virtio-blk" && vm.osFamily.equals("Windows", ignoreCase = true) && vm.fastRdpMode)
                    val effectiveDriveCache = when {
                        fmt == "qcow2" && safeCacheMode == "unsafe" -> "writeback"
                        safeCacheMode == "unsafe" -> "unsafe"
                        forceWritebackThreads -> "writeback"
                        else -> safeCacheMode
                    }
                    val effectiveDriveAio = if (forceWritebackThreads || safeAioMode == "native") {
                        "threads"
                    } else {
                        safeAioMode
                    }
                    val validLuksPass = luksPassphrase?.takeIf { it.isNotBlank() }
                    val usesLuksSecret = fmt == "qcow2" && vm.luksEncrypted && validLuksPass != null
                    if (usesLuksSecret && validLuksPass != null) {
                        args.add("-object")
                        args.add("secret,id=disksec0,data=${escapeQemuOpt(validLuksPass)}")
                    }
                    val luksSuffix = if (usesLuksSecret) ",encrypt.key-secret=disksec0" else ""
                    args.add("-drive")
                    args.add("file=$safePrimaryPath,format=$fmt,if=none,id=drive0,cache=$effectiveDriveCache,aio=$effectiveDriveAio$trimSuffix$qcow2CacheSuffix$luksSuffix")

                    when (effectiveStorageCtrl) {
                        "nvme" -> {
                            args.add("-device")
                            args.add("nvme,serial=SNAPVMNVME01,id=nvme0")
                            args.add("-device")
                            args.add("nvme-ns,drive=drive0,bus=nvme0,bootindex=$diskBootIdx")
                        }
                        "ufs" -> {
                            args.add("-device")
                            val wbOpt = if (vm.ufsWriteBoosterEnabled) ",write-booster=on" else ""
                            val hidOpt = if (vm.ufsHidEnabled) ",hid=on" else ""
                            args.add("ufs-lu,drive=drive0,bus=ufs0,lun=0$wbOpt$hidOpt")
                        }
                        "virtio-scsi" -> {
                            args.add("-device")
                            args.add("scsi-hd,drive=drive0,bus=scsi0.0,bootindex=$diskBootIdx")
                        }
                        "pvscsi" -> {
                            args.add("-device")
                            args.add("scsi-hd,drive=drive0,bus=pvscsi0.0,bootindex=$diskBootIdx")
                        }
                        "lsi-scsi" -> {
                            args.add("-device")
                            args.add("scsi-hd,drive=drive0,bus=lsi0.0,bootindex=$diskBootIdx")
                        }
                        "lsi53c810" -> {
                            args.add("-device")
                            args.add("scsi-hd,drive=drive0,bus=lsi810.0,bootindex=$diskBootIdx")
                        }
                        "megasas", "megasas-gen2" -> {
                            args.add("-device")
                            args.add("scsi-hd,drive=drive0,bus=mega0.0,bootindex=$diskBootIdx")
                        }
                        "am53c974" -> {
                            args.add("-device")
                            args.add("scsi-hd,drive=drive0,bus=amdscsi0.0,bootindex=$diskBootIdx")
                        }
                        "dc390" -> {
                            args.add("-device")
                            args.add("scsi-hd,drive=drive0,bus=dcscsi0.0,bootindex=$diskBootIdx")
                        }
                        "sdhci-pci" -> {
                            args.add("-device")
                            args.add("sd-card,drive=drive0,bootindex=$diskBootIdx")
                        }
                        "ahci" -> {
                            args.add("-device")
                            args.add("ide-hd,drive=drive0,bus=ahci0.0,bootindex=$diskBootIdx")
                        }
                        "ide" -> {
                            args.add("-device")
                            args.add("ide-hd,drive=drive0,bootindex=$diskBootIdx")
                        }
                        "usb-storage" -> {
                            args.add("-device")
                            args.add("usb-storage,drive=drive0,bus=$usbBusName,bootindex=$diskBootIdx")
                        }
                        else -> { // virtio-blk
                            args.add("-device")
                            val blkBuilder = StringBuilder("virtio-blk-pci,drive=drive0,bootindex=$diskBootIdx")
                            if (vm.ioThreadEnabled) blkBuilder.append(",iothread=iothread0")
                            if (vm.virtioMultiQueue && cores > 1) blkBuilder.append(",num-queues=${cores.coerceAtMost(4)}")
                            if (effectiveDriveCache == "writeback") blkBuilder.append(",write-cache=on")
                            args.add(blkBuilder.toString())
                        }
                    }
                }
            }
        }

        // Secondary / Bootable Hot-Swappable CD-ROM Drive (id=cdrom0, QMP device id=scsi_cdrom0)
        // Automatically matches SATA/AHCI, Legacy IDE, Classic SCSI, or USB for Windows ARM64 so older OS
        // installers (Win7/Vista/XP/2000/NT) always see the installer CD-ROM without missing VirtIO drivers.
        val secondaryCdBootIdx = if (primaryIsIso) 3 else cdBootIdx
        fun appendCdrom0DeviceArg(includeBootIndex: Boolean) {
            val bootIdxSuffix = if (includeBootIndex) ",bootindex=$secondaryCdBootIdx" else ""
            args.add("-device")
            when {
                effectiveStorageCtrl == "ahci" || useAhciForWindowsNvmeCd ->
                    args.add("ide-cd,drive=cdrom0,bus=ahci0.1,id=scsi_cdrom0$bootIdxSuffix")
                isX86Family && effectiveStorageCtrl == "ide" ->
                    args.add("ide-cd,drive=cdrom0,id=scsi_cdrom0$bootIdxSuffix")
                effectiveStorageCtrl == "pvscsi" ->
                    args.add("scsi-cd,drive=cdrom0,bus=pvscsi0.0,id=scsi_cdrom0$bootIdxSuffix")
                effectiveStorageCtrl == "lsi-scsi" ->
                    args.add("scsi-cd,drive=cdrom0,bus=lsi0.0,id=scsi_cdrom0$bootIdxSuffix")
                effectiveStorageCtrl == "lsi53c810" ->
                    args.add("scsi-cd,drive=cdrom0,bus=lsi810.0,id=scsi_cdrom0$bootIdxSuffix")
                effectiveStorageCtrl in setOf("megasas", "megasas-gen2") ->
                    args.add("scsi-cd,drive=cdrom0,bus=mega0.0,id=scsi_cdrom0$bootIdxSuffix")
                effectiveStorageCtrl == "am53c974" ->
                    args.add("scsi-cd,drive=cdrom0,bus=amdscsi0.0,id=scsi_cdrom0$bootIdxSuffix")
                effectiveStorageCtrl == "dc390" ->
                    args.add("scsi-cd,drive=cdrom0,bus=dcscsi0.0,id=scsi_cdrom0$bootIdxSuffix")
                else ->
                    args.add("scsi-cd,drive=cdrom0,bus=scsi0.0,id=scsi_cdrom0$bootIdxSuffix")
            }
        }
        val effectiveSecondaryIso = driverIsoPath?.takeIf { it.isNotBlank() }
            ?: if (primaryImagePath.isNotBlank()) remoteIsoJsonSpec else null
        if (!effectiveSecondaryIso.isNullOrBlank()) {
            val safeSecondaryIso = escapeQemuOpt(effectiveSecondaryIso)
            args.add("-drive")
            args.add("file=$safeSecondaryIso,if=none,id=cdrom0,media=cdrom,readonly=on,file.locking=off,cache=unsafe,aio=threads")
            appendCdrom0DeviceArg(includeBootIndex = true)
            // Mirror the ISO read-only onto xHCI usb-storage (no bootindex) on Windows ARM64 so UEFI
            // loads bootmgfw.efi/boot.wim 20x faster via VirtioScsiDxe DMA while WinPE sees install.wim via USB.
            if (isWindowsArm64 && usbBusName != null) {
                args.add("-drive")
                args.add("file=$safeSecondaryIso,if=none,id=cdrom0_usb,media=cdrom,readonly=on,file.locking=off,cache=unsafe,aio=threads")
                args.add("-device")
                args.add("usb-storage,drive=cdrom0_usb,bus=$usbBusName,removable=on")
            }
        } else if (!(isWindowsArm64 && primaryIsIso)) {
            args.add("-drive")
            args.add("media=cdrom,if=none,id=cdrom0")
            appendCdrom0DeviceArg(includeBootIndex = false)
        }

        // Secondary Extracted Custom Driver ISO (`cdrom1`, QMP device id=`scsi_cdrom1`)
        // Mounted alongside `cdrom0` (OS install ISO / SnapDrivers.iso) with NO bootindex so the
        // OS installer or HDD remains the boot target while Windows sees both discs simultaneously.
        // Emit an empty tray on AHCI (non-ARM64) and Windows IDE VMs so live QMP swaps of
        // SnapDrivers.iso / VirtIO ISO / Custom Driver ISO never fail with "Device 'cdrom1' not found".
        val emitCdrom1Tray = effectiveCustomDriverIso != null ||
            (hasAhci0Controller && !isWindowsArm64) ||
            (isX86Family && effectiveStorageCtrl == "ide" && isWindowsOsFamily)
        if (emitCdrom1Tray) {
            args.add("-drive")
            if (effectiveCustomDriverIso != null) {
                val safeCustomIso = escapeQemuOpt(effectiveCustomDriverIso)
                args.add("file=$safeCustomIso,if=none,id=cdrom1,media=cdrom,readonly=on,file.locking=off,cache=unsafe,aio=threads")
            } else {
                args.add("media=cdrom,if=none,id=cdrom1")
            }
            args.add("-device")
            when {
                hasAhci0Controller ->
                    args.add("ide-cd,drive=cdrom1,bus=ahci0.2,id=scsi_cdrom1")
                isX86Family && effectiveStorageCtrl == "ide" ->
                    args.add("ide-cd,drive=cdrom1,id=scsi_cdrom1")
                isWindowsArm64 && usbBusName != null ->
                    args.add("usb-storage,drive=cdrom1,bus=$usbBusName,removable=on,id=scsi_cdrom1")
                else ->
                    args.add("scsi-cd,drive=cdrom1,bus=scsi0.0,id=scsi_cdrom1")
            }
        }

        // Auto-mount Windows Unattended Setup ISO & Linux Cloud-Init `cidata` ISO when generated
        val unattendPath = vm.unattendedIsoPath?.takeIf { it.isNotBlank() }
        if (unattendPath != null) {
            args.add("-drive")
            args.add("file=${escapeQemuOpt(unattendPath)},if=none,id=unattend_cd0,media=cdrom,readonly=on")
            args.add("-device")
            if (usbBusName != null) {
                args.add("usb-storage,bus=$usbBusName,drive=unattend_cd0,removable=on")
            } else if (hasAhci0Controller) {
                args.add("ide-cd,drive=unattend_cd0,bus=ahci0.${if (emitCdrom1Tray) "3" else "2"}")
            } else if (isX86Family && effectiveStorageCtrl == "ide") {
                args.add("ide-cd,drive=unattend_cd0")
            } else {
                args.add("scsi-cd,drive=unattend_cd0,bus=scsi0.0")
            }
        }
        val cloudInitPath = vm.cloudInitIsoPath?.takeIf { it.isNotBlank() }
        if (cloudInitPath != null) {
            args.add("-drive")
            args.add("file=${escapeQemuOpt(cloudInitPath)},if=none,id=cidata0,media=cdrom,readonly=on")
            args.add("-device")
            if (isWindowsArm64 && usbBusName != null) {
                args.add("usb-storage,bus=$usbBusName,drive=cidata0,removable=on")
            } else if (hasAhci0Controller) {
                args.add("ide-cd,drive=cidata0,bus=ahci0.${if (emitCdrom1Tray) "4" else "3"}")
            } else if (isX86Family && effectiveStorageCtrl == "ide") {
                args.add("ide-cd,drive=cidata0")
            } else {
                args.add("scsi-cd,drive=cidata0,bus=scsi0.0")
            }
        }

        // Optional NFS Network Disk mount (`nfs://host/export/image.img`)
        val nfsUrl = vm.nfsDiskUrl?.trim()?.takeIf { it.startsWith("nfs://", ignoreCase = true) }
        if (nfsUrl != null) {
            args.add("-drive")
            args.add("file=${escapeQemuOpt(nfsUrl)},if=none,id=nfs0,format=raw,cache=writeback,aio=threads")
            args.add("-device")
            args.add("virtio-blk-pci,drive=nfs0")
        }

        // Prevent conflicting QEMU/SeaBIOS directives: omit -boot order=... whenever bootindex= is emitted.
        stripConflictingBootOrderWhenBootIndexPresent(args)

        // Virtual Graphics Adapter & 3D Acceleration Pipeline (Crash-Proof Architecture Matching)
        // CRITICAL for Windows 11 ARM64: Windows bootmgfw.efi / winload.efi / BasicDisplay.sys CANNOT
        // flush frames to virtio-gpu-pci after UEFI ExitBootServices() (causes permanent freeze on the
        // TianoCore splash screen). Always use linear framebuffer `ramfb` for Windows ARM64 VMs unless
        // another explicitly compatible card (e.g. bochs-display) was chosen.
        val (xres, yres) = parseResolution(vm.displayResolution)
        val rawRequestedVga = vm.vgaCard.ifBlank {
            when {
                isWindowsArm64 -> "ramfb"
                isArm64 -> "virtio-gpu-pci"
                isLegacyXpCompat -> "std"
                else -> "virtio-vga"
            }
        }
        val requestedVga = if (isLegacyXpCompat && (
                rawRequestedVga in setOf("virtio-gpu-pci", "virtio-gpu-gl-pci", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga", "ramfb") ||
                    (rawRequestedVga == "virtio-vga" && !vm.virglOpenGlEs && (!vm.enable3dAcceleration || legacyXpUnconfiguredEntityDefaults))
                )
        ) {
            "std"
        } else {
            rawRequestedVga
        }
        val isAero3dActive = !isLegacyXpCompat && (
            vm.enable3dAcceleration ||
                vm.gpuAccelMode == "AERO_WDDM_3D" ||
                QemuNextGenGpuAndAeroEngine.isExplicitVgpuOverride(vm.gpuAccelMode)
            )
        val isVirgl3dProfile = !isLegacyXpCompat && !isDedicatedNonVirglWin7Gpu && canEmitGlDisplay && (
            (isWindowsArm64 && vm.virglOpenGlEs) || isExplicitVirglCard ||
                (effectiveSupportsEglGl && (effectiveGpuMode == "VIRGL_HOST_BLOBS" || effectiveGpuMode == "VULKAN_VENUS"))
        )
        val isVenusToggleActive = effectiveGpuMode == "VULKAN_VENUS"
        val isHostBlobsActive = effectiveGpuMode == "VIRGL_HOST_BLOBS"
        val gpuMaxOutputs = vm.virtualDisplayCount.coerceIn(1, 2)
        val multiOutOpt = if (gpuMaxOutputs > 1) ",max_outputs=$gpuMaxOutputs" else ""
        val nativeContextOpt = if (vm.nativeContextGpuEnabled) ",drm-native-context=on" else ""
        var emittedEglHeadlessDisplay = false

        if (isVirgl3dProfile) {
            // Always pass `-vga none` for VirGL / HostBlobs / Venus / Rutabaga 3D profiles so no secondary VGA scanout conflicts
            args.add("-vga")
            args.add("none")
            when {
                requestedVga == "virtio-gpu-rutabaga" || effectiveGpuMode == "RUTABAGA_VULKAN" -> {
                    args.add("-device")
                    args.add("virtio-gpu-rutabaga,gfxstream-vulkan=on,cross-domain=on,wsi=headless,xres=$xres,yres=$yres")
                }
                else -> {
                    val useVgaGlDevice = isX86Family && (requestedVga == "virtio-vga-gl" || requestedVga == "virtio-vga-venus" || requestedVga == "win7-aero-virgl")
                    val glDeviceBase = if (useVgaGlDevice) "virtio-vga-gl" else "virtio-gpu-gl-pci"
                    val glDeviceArg = when {
                        isVenusToggleActive && requestedVga != "win7-aero-virgl" ->
                            "$glDeviceBase,id=gpu0,edid=on,hostmem=2G,blob=true,venus=true$nativeContextOpt$multiOutOpt,xres=$xres,yres=$yres"
                        (isHostBlobsActive || vm.nativeContextGpuEnabled) && requestedVga != "win7-aero-virgl" ->
                            "$glDeviceBase,id=gpu0,edid=on,hostmem=2G,blob=true$nativeContextOpt$multiOutOpt,xres=$xres,yres=$yres"
                        else ->
                            "$glDeviceBase,id=gpu0,edid=on$multiOutOpt,xres=$xres,yres=$yres"
                    }
                    args.add("-device")
                    args.add(glDeviceArg)
                }
            }
            args.add("-display")
            args.add("egl-headless,gl=on")
            emittedEglHeadlessDisplay = true
        } else if (!isLegacyXpCompat && usesHardwareGlInQemu && !isWindowsArm64) {
            args.add("-vga")
            args.add("none")
            when {
                isX86Family && (requestedVga == "virtio-vga-gl" || requestedVga == "virtio-vga-venus" || requestedVga == "win7-aero-virgl") -> {
                    val vgaGlArg = when {
                        isVenusToggleActive && requestedVga != "win7-aero-virgl" ->
                            "virtio-vga-gl,id=gpu0,edid=on,hostmem=2G,blob=true,venus=true$nativeContextOpt$multiOutOpt,xres=$xres,yres=$yres"
                        (isHostBlobsActive || vm.nativeContextGpuEnabled) && requestedVga != "win7-aero-virgl" ->
                            "virtio-vga-gl,id=gpu0,edid=on,hostmem=2G,blob=true$nativeContextOpt$multiOutOpt,xres=$xres,yres=$yres"
                        else ->
                            "virtio-vga-gl,id=gpu0,edid=on$multiOutOpt,xres=$xres,yres=$yres"
                    }
                    args.add("-device")
                    args.add(vgaGlArg)
                }
                requestedVga == "virtio-gpu-rutabaga" || effectiveGpuMode == "RUTABAGA_VULKAN" -> {
                    args.add("-device")
                    args.add("virtio-gpu-rutabaga,gfxstream-vulkan=on,cross-domain=on,wsi=headless,xres=$xres,yres=$yres")
                }
                isVenusToggleActive -> {
                    args.add("-device")
                    args.add("virtio-gpu-gl-pci,id=gpu0,edid=on,hostmem=2G,blob=true,venus=true$nativeContextOpt$multiOutOpt,xres=$xres,yres=$yres")
                }
                isHostBlobsActive || vm.nativeContextGpuEnabled -> {
                    args.add("-device")
                    args.add("virtio-gpu-gl-pci,id=gpu0,edid=on,hostmem=2G,blob=true$nativeContextOpt$multiOutOpt,xres=$xres,yres=$yres")
                }
                else -> {
                    args.add("-device")
                    args.add("virtio-gpu-gl-pci,id=gpu0,edid=on$multiOutOpt,xres=$xres,yres=$yres")
                }
            }
            args.add("-display")
            args.add("egl-headless,gl=on")
            emittedEglHeadlessDisplay = true
        } else if (vm.vGpuEnabled || isVmvgaAeroRequested) {
            val safeCard = when {
                isWindowsArm64 && requestedVga != "bochs-display" -> "ramfb"
                isArm64 && requestedVga in setOf(
                    "std", "cirrus-vga", "vmware-svga", "win7-aero-svga3d", "win7-aero-virgl",
                    "vmvga-aero-dxvk", "retro-3dfx-softgpu",
                    "qxl-vga", "qxl", "virtio-vga", "virtio-vga-gl", "virtio-vga-venus",
                    "ati-vga", "ati-rage128", "ati-rv100", "secondary-vga"
                ) -> "virtio-gpu-pci"
                else -> requestedVga
            }
            // Prevent x86 Q35/PC from attaching a second default `-vga std` device on PCI 00:02.0
            // alongside any `-device` GPU (vmware-svga, qxl-vga, virtio-vga, cirrus-vga, ati-vga, etc.),
            // which otherwise pushes the GPU to PCI 00:04.0 and causes Windows Device Manager Code 43.
            if (isX86Family && safeCard != "std") {
                args.add("-vga")
                args.add("none")
            }
            when (safeCard) {
                "virtio-gpu-pci", "virtio-gpu-gl-pci", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga" -> {
                    args.add("-device")
                    args.add("virtio-gpu-pci,edid=on,max_outputs=$gpuMaxOutputs,xres=$xres,yres=$yres")
                }
                "virtio-vga", "virtio-vga-gl", "virtio-vga-venus", "win7-aero-virgl" -> {
                    args.add("-device")
                    args.add("virtio-vga,edid=on,max_outputs=$gpuMaxOutputs,xres=$xres,yres=$yres")
                }
                "ramfb" -> {
                    args.add("-device")
                    args.add("ramfb")
                }
                "bochs-display" -> {
                    args.add("-device")
                    args.add("bochs-display,edid=on,xres=$xres,yres=$yres")
                }
                "secondary-vga" -> {
                    args.add("-device")
                    args.add("secondary-vga,edid=on,xres=$xres,yres=$yres")
                }
                "intel-hd-graphics" -> {
                    args.add("-device")
                    if (isX86Family && !SnapRealFirmwareEngine.isUefiMode(vm.bootloaderMode, vm.architecture)) {
                        // Legacy BIOS (Win7/Vista/XP): VGA-compatible PCI display with configurable VRAM (Auto = 64/128MB) + EDID
                        val effVram = QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb("intel-hd-graphics", vm.vramMb, isAero3dActive)
                        args.add("VGA,vgamem_mb=$effVram,edid=on,xres=$xres,yres=$yres")
                    } else if (isX86Family) {
                        args.add("bochs-display,edid=on,xres=$xres,yres=$yres")
                    } else {
                        args.add("virtio-gpu-pci,edid=on,max_outputs=1,xres=$xres,yres=$yres")
                    }
                }
                "intel-gvt-vgpu" -> {
                    args.add("-device")
                    if (isX86Family && usesHardwareGlInQemu) {
                        args.add("virtio-vga-gl,id=gpu0,xres=$xres,yres=$yres")
                    } else if (isX86Family) {
                        val qxlVgamem = QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb("qxl-vga", vm.vramMb, true)
                        val qxlBarMb = if (vm.vramMb > 0) (qxlVgamem * 2).coerceAtMost(512) else 128
                        val qxlVramMb = if (vm.vramMb > 0) qxlVgamem else 128
                        args.add("qxl-vga,vgamem_mb=$qxlVgamem,ram_size_mb=$qxlBarMb,vram_size_mb=$qxlVramMb")
                    } else if (usesHardwareGlInQemu) {
                        args.add("virtio-gpu-gl-pci,id=gpu0,xres=$xres,yres=$yres")
                    } else {
                        args.add("virtio-gpu-pci,edid=on,max_outputs=1,xres=$xres,yres=$yres")
                    }
                }
                "vmvga-aero-dxvk" -> {
                    val res = vmvgaResolution ?: QemuNextGenGpuAndAeroEngine.resolveVmvgaAeroPreset(
                        vm = vm,
                        capabilities = qemuCapabilities,
                        nativeLibraryDir = nativeLibraryDir,
                        isLegacyXpOr9x = isWin95Or98MeOnly(vm, primaryImagePath, driverIsoPath)
                    )
                    // Stock libqemu-system-i386.so has no vmvga device compiled in (Phase 2 binary is x86_64-only).
                    val i386MissingVmvga = vm.architecture == ARCH_I386 &&
                        qemuCapabilities.probeSucceeded && !qemuCapabilities.supportsVmvga
                    if (res.emittedDeviceArg == "std" || i386MissingVmvga) {
                        args.add("-vga")
                        args.add("std")
                    } else {
                        val vmvgaVram = QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(
                            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                            requestedVramMb = vm.vramMb,
                            isAero3dActive = true,
                            vgpuGeneration = res.vgpuGeneration
                        )
                        args.add("-global")
                        args.add("vmvga.vgamem_mb=$vmvgaVram")
                        val isWindowsVmvgaGuest = vm.osFamily.equals("Windows", ignoreCase = true) ||
                            vmHintLower.contains("win") ||
                            vm.primaryImageName.lowercase().contains("win")
                        if (res.vgpuGeneration in setOf(9, 10, 11) &&
                            (isWindowsVmvgaGuest || QemuNextGenGpuAndAeroEngine.isExplicitVgpuOverride(vm.gpuAccelMode))
                        ) {
                            args.add("-global")
                            args.add("vmvga.vgpu=${res.vgpuGeneration}")
                        }
                        args.add("-device")
                        args.add(res.emittedDeviceArg)
                    }
                }
                "retro-3dfx-softgpu" -> {
                    val (retroArgs, _) = QemuNextGenGpuAndAeroEngine.resolveRetro3dDeviceArgs(
                        capabilities = qemuCapabilities,
                        isWin95 = vmHintLower.contains("win95") || vmHintLower.contains("windows 95")
                    )
                    args.addAll(retroArgs)
                }
                "vmware-svga", "vmware-svga-3d", "win7-aero-svga3d" -> {
                    args.add("-device")
                    val vram = QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(
                        vgaCard = safeCard,
                        requestedVramMb = vm.vramMb,
                        isAero3dActive = isAero3dActive
                    )
                    args.add("vmware-svga,vgamem_mb=$vram")
                }
                "qxl-vga" -> {
                    val normVram = QemuNextGenGpuAndAeroEngine.normalizeVramMb(vm.vramMb)
                    val qxlGlobal = if (normVram > 0) normVram else 64
                    val qxlRamMb = if (normVram > 0) (normVram * 2).coerceAtMost(512) else if (isAero3dActive) 128 else 64
                    val qxlVramMb = if (normVram > 0) normVram else if (isAero3dActive) 128 else 64
                    args.add("-global")
                    args.add("qxl-vga.ram_size_mb=$qxlGlobal")
                    args.add("-global")
                    args.add("qxl-vga.vram_size_mb=$qxlGlobal")
                    args.add("-global")
                    args.add("qxl-vga.vgamem_mb=$qxlGlobal")
                    args.add("-device")
                    args.add(
                        if (isAero3dActive || normVram > 0) {
                            "qxl-vga,vgamem_mb=$qxlGlobal,ram_size_mb=$qxlRamMb,vram_size_mb=$qxlVramMb"
                        } else {
                            "qxl-vga,ram_size_mb=64,vram_size_mb=64,vgamem_mb=64"
                        }
                    )
                }
                "qxl" -> {
                    val normVram = QemuNextGenGpuAndAeroEngine.normalizeVramMb(vm.vramMb)
                    val qxlVgamem = if (normVram > 0) normVram else 64
                    val qxlRamMb = if (normVram > 0) (normVram * 2).coerceAtMost(512) else 128
                    val qxlVramMb = if (normVram > 0) normVram else 128
                    args.add("-device")
                    args.add("qxl,vgamem_mb=$qxlVgamem,ram_size_mb=$qxlRamMb,vram_size_mb=$qxlVramMb")
                }
                "cirrus-vga" -> {
                    args.add("-device")
                    args.add("cirrus-vga")
                }
                "ati-vga" -> {
                    args.add("-device")
                    args.add("ati-vga")
                }
                "ati-rage128" -> {
                    args.add("-device")
                    args.add("ati-vga,model=rage128p")
                }
                "ati-rv100" -> {
                    args.add("-device")
                    args.add("ati-vga,model=rv100")
                }
                "std" -> {
                    val normVram = QemuNextGenGpuAndAeroEngine.normalizeVramMb(vm.vramMb)
                    if (normVram > 0) {
                        args.add("-global")
                        args.add("VGA.vgamem_mb=$normVram")
                    }
                    args.add("-vga")
                    args.add("std")
                }
                else -> {
                    args.add("-device")
                    args.add("virtio-gpu-pci,xres=$xres,yres=$yres")
                }
            }
        } else {
            if (isArm64) {
                args.add("-device")
                args.add("ramfb")
            } else {
                val normVram = QemuNextGenGpuAndAeroEngine.normalizeVramMb(vm.vramMb)
                if (normVram > 0) {
                    args.add("-global")
                    args.add("VGA.vgamem_mb=$normVram")
                }
                args.add("-vga")
                args.add("std")
            }
        }

        // Display Backend:
        // - Android has NO native desktop SDL/OpenGL or GTK window surface; emitting `-display sdl,gl=on`
        //   or `-display gtk` causes immediate QEMU segfaults on Android.
        // - ALL VNC-backed QEMU launches explicitly emit `-display none` (unless DRM-backed
        //   `egl-headless,gl=on` was explicitly enabled on a host with an accessible DRM render node)
        //   and NEVER emit `-display sdl`, `-display sdl,gl=on`, or `-display gtk`.
        val port = vm.displayPort.coerceIn(5900, 65535)
        val vncIdx = (port - 5900).coerceAtLeast(0)
        val backendUpper = vm.displayBackend.uppercase()

        if (usesHardwareGlInQemu && !emittedEglHeadlessDisplay) {
            args.add("-display")
            args.add("egl-headless,gl=on")
            emittedEglHeadlessDisplay = true
        }

        val spiceSupportedForBinary = !usesVmvgaSideBySideBinary &&
            (!qemuCapabilities.probeSucceeded || qemuCapabilities.supportsSpiceDisplay)
        if (backendUpper == DISPLAY_SPICE && spiceSupportedForBinary) {
            val spicePort = spicePortForDisplayPort(port)
            args.add("-spice")
            args.add("port=$spicePort,addr=127.0.0.1,disable-ticketing=on,image-compression=off,streaming-video=all,playback-compression=off,max-refresh-rate=60")
        }

        val isHeadlessNoVnc = vm.headlessNoVnc && !lanVncBindAll
        if (isHeadlessNoVnc) {
            if (!usesHardwareGlInQemu && !emittedEglHeadlessDisplay) {
                args.add("-display")
                args.add("none")
            }
        } else {
            if (!emittedEglHeadlessDisplay) {
                args.add("-display")
                args.add("none")
            }
            val validUnixVncPath = vncUnixSocketPath?.takeIf { it.isNotBlank() }
            val useUnixVnc = !lanVncBindAll && vm.useUnixSocketVnc && validUnixVncPath != null
            val vncTarget = when {
                lanVncBindAll -> "0.0.0.0:$vncIdx"
                useUnixVnc && validUnixVncPath != null -> "unix:${escapeQemuOpt(validUnixVncPath)}"
                else -> "127.0.0.1:$vncIdx"
            }
            val vncOptions = when {
                lanVncBindAll -> "$vncTarget,password=on,share=force-shared"
                backendUpper == DISPLAY_QGE || backendUpper == DISPLAY_SDL2 || backendUpper == DISPLAY_SDL_NATIVE ->
                    "$vncTarget,share=force-shared,non-adaptive=on"
                backendUpper == DISPLAY_SPICE || backendUpper == DISPLAY_RDP ->
                    "$vncTarget,share=force-shared"
                useUnixVnc ->
                    "$vncTarget,share=force-shared,non-adaptive=on"
                else ->
                    "$vncTarget,share=force-shared"
            }
            args.add("-vnc")
            args.add(vncOptions)
            if (!qemuShareDirPath.isNullOrBlank() && File(qemuShareDirPath, "keymaps/en-us").exists()) {
                args.add("-k")
                args.add("en-us")
            }
        }

        // Emulated Network Interface (-netdev user,id=net0 + selectable NIC model with bundled EFI/PXE ROMs)
        // Explicitly enable IPv4 DHCP/NAT/DNS (10.0.2.0/24, gw=10.0.2.2, dns=10.0.2.3) and disable
        // SLIRP IPv6 SLAAC/DHCPv6 (`ipv6=off`) so Windows 7/10/11 never stalls on unreachable IPv6
        // DNS (fec0::3) or marks Ethernet as "No Internet access" in NCSI.
        val isLegacyWindowsX86Net = isX86Family && vm.osFamily.equals("Windows", ignoreCase = true) &&
            (isPreVistaWindows || listOf("win7", "win 7", "windows 7", "windows7", "vista", "server 2008", "2008")
                .any { vmHintLower.contains(it) })
        if (vm.ethernetEnabled) {
            val safeNic = when {
                isArm64 && vm.nicModel in setOf("ne2k_pci", "pcnet", "i82550", "i82557b") -> "virtio-net-pci"
                isLegacyXpCompat && legacyXpUnconfiguredEntityDefaults && vm.nicModel == "virtio-net-pci" -> "rtl8139"
                vm.nicModel == "usb-net" && usbBusName == null -> if (isLegacyXpCompat) "rtl8139" else "virtio-net-pci"
                vm.nicModel in setOf(
                    "virtio-net-pci", "e1000e", "e1000", "e1000-82545em",
                    "rtl8139", "vmxnet3", "i82550", "i82557b", "sungem",
                    "pcnet", "tulip", "ne2k_pci", "usb-net"
                ) -> vm.nicModel
                else -> if (isLegacyXpCompat) "rtl8139" else "virtio-net-pci"
            }
            val netdevBuilder = StringBuilder("user,id=net0,ipv4=on,ipv6=off,net=10.0.2.0/24,host=10.0.2.2,dhcpstart=10.0.2.15,dns=10.0.2.3")
            if (vm.networkProfile.equals("AIR_GAPPED", ignoreCase = true)) {
                netdevBuilder.append(",restrict=on")
            }
            if (vm.adBlockDnsEnabled && adBlockDnsPort != null && adBlockDnsPort > 0) {
                netdevBuilder.append(",guestfwd=tcp:10.0.2.53:53-tcp:127.0.0.1:$adBlockDnsPort")
            }
            val parsedForwards = parseHostForwardRules(vm.portForwardRules).toMutableList()
            val isWindowsVm = vm.osFamily.equals("Windows", ignoreCase = true) ||
                vm.name.contains("Win", ignoreCase = true)
            val rdpHostPort = rdpHostPortForDisplayPort(port)
            val isWin7AeroRemoteFxGpu = requestedVga in setOf("win7-aero-svga3d", "win7-aero-virgl")
            val useLocalLoopbackRdp = backendUpper == DISPLAY_RDP ||
                vm.fastRdpMode ||
                isWin7AeroRemoteFxGpu ||
                (isWindowsVm && !isLegacyWindowsX86Net && safeNic == "virtio-net-pci")
            if (useLocalLoopbackRdp) {
                if (vm.fastRdpMode || isWin7AeroRemoteFxGpu) {
                    parsedForwards.removeAll { it == "tcp::3389-:3389" }
                }
                if (parsedForwards.none { it.endsWith("-:3389") }) {
                    parsedForwards.add("tcp:127.0.0.1:$rdpHostPort-:3389")
                }
            } else if (isWindowsVm && parsedForwards.none { it.endsWith("-:3389") }) {
                parsedForwards.add("tcp::3389-:3389")
            }
            for (rule in parsedForwards) {
                netdevBuilder.append(",hostfwd=").append(rule)
            }
            if (!sharedFolderHostPath.isNullOrBlank() && vm.sharedFolderMode.equals("smb", ignoreCase = true)) {
                netdevBuilder.append(",smb=").append(sharedFolderHostPath)
            }
            args.add("-netdev")
            args.add(netdevBuilder.toString())

            args.add("-device")
            if (safeNic == "usb-net" && usbBusName != null) {
                args.add("usb-net,netdev=net0,bus=$usbBusName")
            } else {
                // Disable PXE Option ROM mmap/loading for legacy NICs (e1000, rtl8139), SEABIOS_LEGACY,
                // and non-virtio ARM64 UEFI NICs unless PXE_NETWORK_BOOT is explicitly requested.
                val suppressRom = vm.bootloaderMode != "PXE_NETWORK_BOOT" && (
                    (isArm64 && safeNic != "virtio-net-pci") ||
                        safeNic in setOf("e1000", "rtl8139") ||
                        isSeaBiosLegacy
                    )
                val romSuffix = if (suppressRom) ",romfile=" else ""
                args.add("$safeNic,netdev=net0$romSuffix")
            }

            if (vm.pcapCaptureEnabled || !pcapOutputPath.isNullOrBlank()) {
                val pcapFile = pcapOutputPath?.takeIf { it.isNotBlank() } ?: "vm_${vm.id}_capture.pcap"
                args.add("-object")
                args.add("filter-dump,id=f0,netdev=net0,file=${escapeQemuOpt(pcapFile)}")
            }
        } else {
            args.add("-nic")
            args.add("none")
        }

        // Virtual VM-to-VM Multicast LAN Switch (`-netdev socket,mcast=230.0.0.1:1234`)
        if (vm.networkProfile.equals("VM_TO_VM_LAN", ignoreCase = true)) {
            args.add("-netdev")
            args.add("socket,id=vmlan0,mcast=230.0.0.1:1234")
            args.add("-device")
            args.add("virtio-net-pci,netdev=vmlan0")
        }

        // Shared Folder via VirtIO-9P (virtfs)
        val effectiveSharePath = when {
            !sharedFolderHostPath.isNullOrBlank() -> sharedFolderHostPath
            !vm.sharedFolderUri.isNullOrBlank() && vm.sharedFolderMode.equals("virtio-9p", ignoreCase = true) ->
                "/storage/emulated/0/Download/SnapVM_Share"
            else -> null
        }
        if (!effectiveSharePath.isNullOrBlank() && vm.sharedFolderMode.equals("virtio-9p", ignoreCase = true) && !applyLeanWinBus) {
            args.add("-fsdev")
            args.add("local,id=fsdev0,path=${escapeQemuOpt(effectiveSharePath)},security_model=mapped-xattr")
            args.add("-device")
            args.add("virtio-9p-pci,id=fs0,fsdev=fsdev0,mount_tag=hostshare")
        }

        // Virtual Sound Card Hardware with SPICE, PulseAudio (`pa`), and Live Android Stereo Bridge (`wav`)
        val requestedSound = if (isMaxPerfMinimal && (vm.fastRdpMode || backendUpper == DISPLAY_RDP || vm.audioDevice == "none")) {
            "none"
        } else if (isLegacyXpCompat && legacyXpUnconfiguredEntityDefaults && vm.audioDevice == "intel-hda") {
            "AC97"
        } else {
            vm.audioDevice.ifBlank { "none" }
        }
        if (requestedSound != "none") {
            val rawBackend = vm.audioBackend.trim().lowercase()
            val safeSoundCard = when {
                isArm64 && requestedSound in setOf("sb16", "gus", "adlib", "cs4231a") -> "ich9-intel-hda"
                requestedSound == "usb-audio" && usbBusName == null -> "virtio-sound-pci"
                else -> requestedSound
            }
            val pulseSupportedForBinary = !usesVmvgaSideBySideBinary &&
                (!qemuCapabilities.probeSucceeded || qemuCapabilities.supportsPulseAudio)
            val spiceAudioSupportedForBinary = spiceSupportedForBinary && backendUpper == DISPLAY_SPICE
            val aaudioSupportedForBinary = usesVmvgaSideBySideBinary &&
                qemuCapabilities.probeSucceeded &&
                qemuCapabilities.supportsAAudio
            val resolvedAudioBackend = when {
                // Phase 2 VMVGA QEMU 11.2.0 binary supports native Android AAudio (`-audiodev aaudio,id=snd0`)
                // when probed with `aaudio`; otherwise fall back safely to `none` (never wav/pa/spice).
                usesVmvgaSideBySideBinary && aaudioSupportedForBinary && rawBackend != "none" -> "aaudio"
                usesVmvgaSideBySideBinary -> "none"
                rawBackend == "spice" && spiceAudioSupportedForBinary -> "spice"
                rawBackend == "pa" && pulseSupportedForBinary -> "pa"
                (rawBackend == "android_live" || rawBackend == "wav") && !audioStreamWavPath.isNullOrBlank() -> "wav"
                rawBackend in SUPPORTED_QEMU_AUDIO_BACKENDS &&
                    rawBackend != "android_live" &&
                    rawBackend != "aaudio" &&
                    rawBackend != "wav" &&
                    rawBackend != "spice" &&
                    rawBackend != "pa" -> rawBackend
                (rawBackend == "spice" || rawBackend == "pa") && !audioStreamWavPath.isNullOrBlank() -> "wav"
                else -> "none"
            }
            args.add("-audiodev")
            if (resolvedAudioBackend == "wav" && !audioStreamWavPath.isNullOrBlank()) {
                args.add("wav,id=snd0,path=${escapeQemuOpt(audioStreamWavPath)},out.fixed-settings=on,out.frequency=44100,out.channels=2,out.format=s16")
            } else if (resolvedAudioBackend == "aaudio") {
                args.add("aaudio,id=snd0,out.fixed-settings=on,out.frequency=48000,out.channels=2,out.format=s16,out.buffer-length=240000,timer-period=15000")
            } else {
                args.add("$resolvedAudioBackend,id=snd0")
            }
            when (safeSoundCard) {
                "virtio-sound-pci", "virtio-sound" -> {
                    args.add("-device")
                    args.add("virtio-sound-pci,audiodev=snd0")
                }
                "intel-hda", "ich9-intel-hda" -> {
                    args.add("-global")
                    args.add("$safeSoundCard.msi=off")
                    args.add("-device")
                    args.add(safeSoundCard)
                    args.add("-device")
                    val hdaCodec = if (safeSoundCard == "ich9-intel-hda" || resolvedAudioBackend in setOf("spice", "pa")) {
                        "hda-duplex"
                    } else if (!audioStreamWavPath.isNullOrBlank()) {
                        "hda-output"
                    } else {
                        "hda-duplex"
                    }
                    args.add("$hdaCodec,audiodev=snd0")
                }
                "hda-micro" -> {
                    args.add("-global")
                    args.add("intel-hda.msi=off")
                    args.add("-device")
                    args.add("intel-hda")
                    args.add("-device")
                    args.add("hda-micro,audiodev=snd0")
                }
                "AC97" -> {
                    args.add("-device")
                    args.add("AC97,audiodev=snd0")
                }
                "es1370" -> {
                    args.add("-device")
                    args.add("es1370,audiodev=snd0")
                }
                "sb16" -> {
                    args.add("-device")
                    args.add("sb16,audiodev=snd0")
                }
                "gus" -> {
                    args.add("-device")
                    args.add("gus,audiodev=snd0")
                }
                "adlib" -> {
                    args.add("-device")
                    args.add("adlib,audiodev=snd0")
                }
                "cs4231a" -> {
                    args.add("-device")
                    args.add("cs4231a,audiodev=snd0")
                }
                "usb-audio" -> {
                    args.add("-device")
                    args.add("usb-audio,audiodev=snd0,bus=$usbBusName")
                }
            }
        }

        // VirtIO Hardware RNG Entropy Device (-device virtio-rng-pci)
        if (vm.virtioRngEnabled && !suppressLegacyVirtioClutter) {
            args.add("-object")
            args.add("rng-random,filename=/dev/urandom,id=rng0")
            args.add("-device")
            args.add("virtio-rng-pci,rng=rng0")
        }

        // VirtIO Dynamic Memory Balloon with free-page-reporting so unused guest RAM returns to Android host
        if (vm.virtioBalloonEnabled && !suppressLegacyVirtioClutter) {
            args.add("-device")
            args.add("virtio-balloon-pci,free-page-reporting=on")
        }

        // QEMU Guest Agent (QGA) & SPICE vdagent VirtIO Serial Channels (single shared vserial0 bus)
        var emittedVirtioSerial = false
        if (vm.guestAgentEnabled && !suppressLegacyVirtioClutter && !guestAgentSocketPath.isNullOrBlank()) {
            args.add("-device")
            args.add("virtio-serial-pci,id=vserial0")
            emittedVirtioSerial = true
            args.add("-chardev")
            args.add("socket,path=$guestAgentSocketPath,server=on,wait=off,id=qga0")
            args.add("-device")
            args.add("virtserialport,chardev=qga0,name=org.qemu.guest_agent.0")
        }

        // SPICE Bidirectional Clipboard / Auto-Resize (vdagent) & USB Redirection (libusbredirparser.so)
        if (backendUpper == DISPLAY_SPICE) {
            if (!emittedVirtioSerial) {
                args.add("-device")
                args.add("virtio-serial-pci,id=vserial0")
                emittedVirtioSerial = true
            }
            args.add("-chardev")
            args.add("spicevmc,id=vdagent,name=vdagent")
            args.add("-device")
            args.add("virtserialport,chardev=vdagent,name=com.redhat.spice.0")
            if (usbBusName != null) {
                args.add("-chardev")
                args.add("spicevmc,name=usbredir,id=usbredirchardev1")
                args.add("-device")
                args.add("usb-redir,chardev=usbredirchardev1,id=usbredirdev1,bus=$usbBusName")
            }
        }

        // Phase 3b/3c: Rootless Host <-> Guest Hardware Bridge (telemetry, battery, clipboard, XInput packets)
        // Attached cleanly on both stock and vmvga QEMU without disturbing qga_vm_<id>.sock or SPICE.
        if (!suppressLegacyVirtioClutter && !hwBridgeSocketPath.isNullOrBlank()) {
            if (!emittedVirtioSerial) {
                args.add("-device")
                args.add("virtio-serial-pci,id=vserial0")
                emittedVirtioSerial = true
            }
            args.add("-chardev")
            args.add("socket,path=$hwBridgeSocketPath,server=on,wait=off,id=${SnapHwBridgeProtocol.CHARDEV_ID}")
            args.add("-device")
            args.add("virtserialport,chardev=${SnapHwBridgeProtocol.CHARDEV_ID},name=${SnapHwBridgeProtocol.PORT_NAME}")
        }

        // Phase 3a: Opt-in rootless USB OTG redirection over local AF_UNIX socket (libusb NO_DEVICE_DISCOVERY).
        // Non-USB launches pass emptyList(), keeping QEMU CLI identical for vm_15 and all existing VMs.
        if (attachedUsbRedirDevices.isNotEmpty() && usbBusName != null) {
            attachedUsbRedirDevices.forEach { dev ->
                val chId = "usbredir_ch_${dev.deviceId}"
                val devId = "usbredir_dev_${dev.deviceId}"
                args.add("-chardev")
                args.add("socket,path=${dev.socketPath},server=on,wait=off,id=$chId")
                args.add("-device")
                args.add("usb-redir,chardev=$chId,id=$devId,bus=$usbBusName")
            }
        }

        // HID Input Devices (Keyboard, Absolute Tablet, Relative Mouse, VirtIO HID, PS/2)
        // On ALL Windows guests (Windows 7/8/10/11 ARM64 and x86/x64), use pure USB HID
        // (usb-tablet + usb-kbd) and strictly omit virtio-tablet-pci/virtio-keyboard-pci!
        // Windows lacks in-box VirtIO input drivers, and QEMU prioritizes the last-registered
        // tablet device for VNC events — attaching virtio-tablet-pci causes QEMU to route all
        // mouse events into the dead VirtIO device, breaking the mouse completely!
        val isWindowsGuest = vm.osFamily.equals("Windows", ignoreCase = true) || isWindowsArm64 ||
            vmHintLower.contains("win") || vmHintLower.contains("windows") ||
            vm.primaryImageName.lowercase().let { it.contains("win") || it.contains("windows") }
        val effectiveHidMode = when {
            isMaxPerfMinimal && usbBusName == null -> "VIRTIO_ONLY"
            applyLeanWinBus -> "PS2_LEGACY" // Zero-polling PS/2 + VMware vmmouse (vmport=on)
            isWindowsGuest && usbBusName != null -> "USB_TABLET_KBD"
            usbBusName == null && vm.hidDeviceMode in setOf("USB_TABLET_KBD", "USB_MOUSE_KBD") ->
                "VIRTIO_ONLY"
            else -> vm.hidDeviceMode.ifBlank { "VIRTIO_AND_USB" }
        }
        when (effectiveHidMode) {
            "VIRTIO_ONLY" -> {
                args.add("-device")
                args.add("virtio-keyboard-pci")
                args.add("-device")
                args.add("virtio-tablet-pci")
            }
            "VIRTIO_MMIO_ARM64" -> {
                if (isArm64) {
                    args.add("-device")
                    args.add("virtio-keyboard-device")
                    args.add("-device")
                    args.add("virtio-tablet-device")
                } else {
                    args.add("-device")
                    args.add("virtio-keyboard-pci")
                    args.add("-device")
                    args.add("virtio-tablet-pci")
                }
            }
            "USB_TABLET_KBD" -> {
                if (usbBusName != null) {
                    args.add("-device"); args.add("usb-tablet,bus=$usbBusName")
                    args.add("-device"); args.add("usb-kbd,bus=$usbBusName")
                }
            }
            "USB_MOUSE_KBD" -> {
                if (usbBusName != null) {
                    args.add("-device"); args.add("usb-mouse,bus=$usbBusName")
                    args.add("-device"); args.add("usb-kbd,bus=$usbBusName")
                }
            }
            "PS2_LEGACY" -> {
                // Standard PS/2 controller built into PC/Q35; on ARM64 attach virtio-keyboard/tablet fallback
                if (isArm64) {
                    args.add("-device"); args.add("virtio-keyboard-pci")
                    args.add("-device"); args.add("virtio-tablet-pci")
                }
            }
            else -> { // VIRTIO_AND_USB
                if (usbBusName != null) {
                    args.add("-device"); args.add("usb-tablet,bus=$usbBusName")
                    args.add("-device"); args.add("usb-kbd,bus=$usbBusName")
                }
                if (shouldAttachVirtioInputForGuest(vm.virtioInputEnabled, isWindowsGuest)) {
                    args.add("-device"); args.add("virtio-keyboard-pci")
                    args.add("-device"); args.add("virtio-tablet-pci")
                }
            }
        }

        // Optional Guest Crash-Dump Metadata (`vmcoreinfo`) + Kernel Panic / BSOD QMP Detector (`pvpanic-pci`)
        if (vm.vmcoreinfoEnabled && !suppressLegacyVirtioClutter) {
            args.add("-device")
            args.add("vmcoreinfo")
            args.add("-device")
            args.add("pvpanic-pci")
        }

        // Host-synchronized RTC Clock (optional driftfix=slew for Windows/Linux clock skew immunity)
        if (vm.rtcHostClock && !vm.customCliFlags.contains("-rtc")) {
            args.add("-rtc")
            args.add(if (vm.rtcDriftfixSlew) "base=utc,clock=host,driftfix=slew" else "base=localtime,clock=host")
        }

        // QMP Local Unix Socket for live pause/resume/reset/powerdown/snapshots/ISO hot-swap/screendump
        if (!qmpSocketPath.isNullOrBlank()) {
            if (vm.dynamicMonitorQmpObject) {
                args.add("-chardev")
                args.add("socket,id=qmpchar0,path=$qmpSocketPath,server=on,wait=off")
                args.add("-object")
                args.add("monitor-qmp,id=qmp0,chardev=qmpchar0")
            } else {
                args.add("-qmp")
                args.add("unix:$qmpSocketPath,server,nowait")
            }
        }

        args.add("-serial")
        args.add("stdio")
        args.add("-monitor")
        args.add("none")

        // Append Power-User Custom CLI Flags (sanitizing unsupported -accel gunyah / -accel kvm flags)
        val customTokens = sanitizeCustomAccelFlags(
            tokens = tokenizeCustomFlags(vm.customCliFlags),
            kvmAccessible = kvmAccessible,
            gunyahAccessible = gunyahNodeReadable,
            qemuCapabilities = qemuCapabilities
        )
        args.addAll(customTokens)

        // Sandbox / No-Save Boot (-snapshot): writes go to a temporary overlay discarded at poweroff
        if (sandboxSnapshotMode && !args.contains("-snapshot")) {
            args.add("-snapshot")
        }

        // Instant Warm-Boot snapshot resume (-loadvm <tag>) when present and not bypassed
        val safeLoadTag = loadVmTag?.trim()?.replace(Regex("[^A-Za-z0-9_.-]"), "")
        if (!safeLoadTag.isNullOrBlank() && !sandboxSnapshotMode) {
            args.add("-loadvm")
            args.add(safeLoadTag)
        }

        // Final safety strip: NEVER allow `-display sdl*` or `-display gtk*` on Android
        // (including via customCliFlags), and ensure VNC launches always carry a `-display` flag.
        val sanitizedArgs = mutableListOf<String>()
        var idx = 0
        while (idx < args.size) {
            val token = args[idx]
            if (token == "-no-acpi") {
                val machineIdx = sanitizedArgs.indexOf("-machine")
                if (machineIdx >= 0 && machineIdx + 1 < sanitizedArgs.size) {
                    val mOpt = sanitizedArgs[machineIdx + 1]
                    if (!mOpt.contains("acpi=off")) {
                        sanitizedArgs[machineIdx + 1] = "$mOpt,acpi=off"
                    }
                }
                idx++
                continue
            } else if (token == "-display" && idx + 1 < args.size) {
                val valLow = args[idx + 1].lowercase()
                if (valLow.startsWith("sdl") || valLow.startsWith("gtk")) {
                    idx += 2
                    continue
                }
            } else if (token.startsWith("-display=", ignoreCase = true)) {
                val valLow = token.substringAfter('=').lowercase()
                if (valLow.startsWith("sdl") || valLow.startsWith("gtk")) {
                    idx++
                    continue
                }
            }
            sanitizedArgs.add(token)
            idx++
        }
        if (sanitizedArgs.contains("-vnc") && !sanitizedArgs.contains("-display")) {
            val vncPos = sanitizedArgs.indexOf("-vnc")
            sanitizedArgs.add(vncPos, "none")
            sanitizedArgs.add(vncPos, "-display")
        }

        return enforceSinglePrimaryGpuAndSanitizeFlags(sanitizedArgs)
    }

    /**
     * Prevents dual primary VGA devices (e.g. `qxl-vga` + `virtio-gpu-pci` or default `-vga std`
     * alongside `-device qxl-vga`) and strips broken/deprecated options such as malformed
     * `playbackcompression` or unsupported AVX flags under TCG software emulation.
     */
    fun enforceSinglePrimaryGpuAndSanitizeFlags(rawArgs: List<String>): List<String> {
        val primaryGpuPrefixes = listOf(
            "virtio-gpu-pci", "virtio-gpu-gl-pci", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga",
            "virtio-vga", "virtio-vga-gl", "virtio-vga-venus",
            "qxl-vga", "vmware-svga", "cirrus-vga", "ati-vga", "bochs-display", "ramfb", "VGA"
        )
        val hasDevicePrimaryGpu = rawArgs.indices.any { i ->
            rawArgs[i] == "-device" && i + 1 < rawArgs.size && primaryGpuPrefixes.any { p ->
                val v = rawArgs[i + 1]
                v == p || v.startsWith("$p,")
            }
        }
        val usingTcg = rawArgs.indices.none { i ->
            (rawArgs[i] == "-accel" && i + 1 < rawArgs.size && rawArgs[i + 1].startsWith("kvm")) ||
                rawArgs[i] == "-enable-kvm"
        }

        val out = ArrayList<String>(rawArgs.size)
        var keptPrimaryGpu = false
        var idx = 0
        while (idx < rawArgs.size) {
            val tok = rawArgs[idx]
            if (tok == "-device" && idx + 1 < rawArgs.size) {
                val dev = rawArgs[idx + 1]
                val isPrimary = primaryGpuPrefixes.any { p -> dev == p || dev.startsWith("$p,") }
                if (isPrimary) {
                    if (keptPrimaryGpu) {
                        idx += 2
                        continue
                    }
                    keptPrimaryGpu = true
                }
                out.add(tok)
                out.add(dev)
                idx += 2
                continue
            }
            if (tok == "-vga" && idx + 1 < rawArgs.size) {
                val vgaVal = rawArgs[idx + 1]
                if (hasDevicePrimaryGpu && !vgaVal.equals("none", ignoreCase = true)) {
                    out.add("-vga")
                    out.add("none")
                } else {
                    out.add(tok)
                    out.add(vgaVal)
                }
                idx += 2
                continue
            }
            if (tok == "-spice" && idx + 1 < rawArgs.size) {
                val cleanedSpice = rawArgs[idx + 1]
                    .split(',')
                    .filterNot { it.trim().lowercase().startsWith("playbackcompression=") }
                    .joinToString(",")
                out.add(tok)
                out.add(cleanedSpice)
                idx += 2
                continue
            }
            if (usingTcg && tok == "-cpu" && idx + 1 < rawArgs.size) {
                val cleanedCpu = rawArgs[idx + 1]
                    .split(',')
                    .filterNot { part ->
                        val low = part.trim().lowercase()
                        low == "+avx" || low == "+avx2" || low.startsWith("+avx512") || low == "avx=on" || low == "avx2=on"
                    }
                    .joinToString(",")
                out.add(tok)
                out.add(cleanedCpu)
                idx += 2
                continue
            }
            out.add(tok)
            idx++
        }
        return out
    }

    /**
     * Pass 5 #1: Resolves QCOW2 L2 & Refcount RAM cache options (`l2-cache-size=16M` by default,
     * with a `32M` toggle on 12 GB+ devices, and `cache-clean-interval=900`) so hot Windows disk
     * lookups stay in RAM while idle cache entries are reclaimed every 15 minutes.
     */
    fun resolveQcow2CacheOpts(vm: VirtualMachineEntity, availableHostRamMb: Int?): String {
        val rawMb = vm.l2CacheSizeMb
        val l2Mb = when {
            vm.qcow2L2Cache32Mb -> 32
            rawMb > 0 -> rawMb.coerceIn(4, 64)
            (availableHostRamMb ?: 0) >= 8192 -> 32
            else -> 16
        }
        val refMb = (l2Mb / 4).coerceIn(2, 16)
        val entrySize = com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.runtimePageSizeBytes()
            .coerceIn(4096, 65536)
        return ",l2-cache-size=${l2Mb}M,l2-cache-entry-size=$entrySize,refcount-cache-size=${refMb}M,cache-clean-interval=900"
    }

    fun resolveQcow2CacheOpts(
        l2CacheSizeMb: Int = 16,
        qcow2L2Cache32Mb: Boolean = false,
        cacheCleanIntervalSec: Int = 900
    ): String {
        val l2Mb = if (qcow2L2Cache32Mb) 32 else l2CacheSizeMb.coerceIn(4, 64)
        val refMb = (l2Mb / 4).coerceIn(2, 16)
        val entrySize = com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.runtimePageSizeBytes()
            .coerceIn(4096, 65536)
        return ",l2-cache-size=${l2Mb}M,l2-cache-entry-size=$entrySize,refcount-cache-size=${refMb}M,cache-clean-interval=$cacheCleanIntervalSec"
    }

    /**
     * Overflow-safe 64-bit QCOW2 L2 cache calculation:
     * `l2_bytes = (diskSizeBytes / clusterSizeBytes) * 8L` (divides BEFORE multiplying to prevent
     * 64-bit overflow even on multi-TB images), safely clamped to available host RAM, with
     * `l2-cache-entry-size` matched to runtime host page size (`4096` or `16384`).
     */
    fun computeDynamicQcow2L2CacheOpts(
        diskSizeBytes: Long,
        clusterSizeBytes: Int = 131_072,
        availableHostRamMb: Int = 4096,
        hostPageSizeBytes: Int = com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.runtimePageSizeBytes()
    ): String {
        val safeCluster = clusterSizeBytes.coerceIn(4096, 2_097_152).toLong()
        val safeDisk = diskSizeBytes.coerceAtLeast(64L * 1024L * 1024L)
        val clusters = safeDisk / safeCluster
        val idealL2Bytes = clusters.coerceAtMost(Long.MAX_VALUE / 8L) * 8L
        val idealL2Mb = ((idealL2Bytes + (1024L * 1024L - 1L)) / (1024L * 1024L)).coerceAtLeast(4L)
        val maxRamBudgetMb = (availableHostRamMb / 32).coerceIn(8, 64).toLong()
        val l2Mb = idealL2Mb.coerceIn(4L, maxRamBudgetMb).toInt()
        val refMb = (l2Mb / 4).coerceIn(2, 16)
        val entrySize = if (hostPageSizeBytes >= 16384) 16384 else 4096
        val safeEntry = entrySize.coerceAtMost(safeCluster.toInt())
        return ",l2-cache-size=${l2Mb}M,l2-cache-entry-size=$safeEntry,refcount-cache-size=${refMb}M,cache-clean-interval=900"
    }

    /**
     * Pass 1 #4: VirtIO-GPU Venus (Vulkan Forwarding) with automatic fallback to `virtio-gpu-pci`
     * or `ramfb` when `virglrenderer` Venus support is absent in the bundled QEMU binary.
     */
    fun resolveVirtioGpuVenusFallback(
        requestedVgaCard: String,
        supportsVenusVulkan: Boolean,
        isWindows11Arm64Installer: Boolean = false
    ): String {
        val lower = requestedVgaCard.lowercase()
        if (lower.contains("venus")) {
            return when {
                supportsVenusVulkan -> "virtio-gpu-gl-pci,hostmem=2G,blob=true,venus=true"
                isWindows11Arm64Installer -> "ramfb"
                else -> "virtio-gpu-pci"
            }
        }
        return requestedVgaCard
    }

    /** QEMU splits option values on ',', so literal commas in paths must be escaped as ',,'. */
    fun escapeQemuOpt(path: String): String = path.replace(",", ",,")

    fun parseHostForwardRules(rawRules: String): List<String> {
        if (rawRules.isBlank()) return emptyList()
        return rawRules.split(",", ";", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { token ->
                if (token.contains("::") || token.startsWith("tcp:") || token.startsWith("udp:")) {
                    token
                } else {
                    val parts = token.split(":")
                    if (parts.size == 2) {
                        "tcp::${parts[0].trim()}-:${parts[1].trim()}"
                    } else {
                        token
                    }
                }
            }
    }

    /**
     * Checks whether a local TCP/UDP port can currently be bound by QEMU SLIRP `hostfwd`.
     */
    fun isLocalPortBindable(protocol: String, hostAddr: String, port: Int): Boolean {
        if (port !in 1..65535) return false
        val bindAddress = hostAddr.trim().takeIf { it.isNotEmpty() } ?: "0.0.0.0"
        return try {
            val inet = java.net.InetAddress.getByName(bindAddress)
            if (protocol.equals("udp", ignoreCase = true)) {
                java.net.DatagramSocket(null).use { sock ->
                    sock.reuseAddress = true
                    sock.bind(java.net.InetSocketAddress(inet, port))
                }
            } else {
                java.net.ServerSocket().use { sock ->
                    sock.reuseAddress = true
                    sock.bind(java.net.InetSocketAddress(inet, port))
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private val HOSTFWD_RULE_REGEX = Regex(
        """^(tcp|udp):([^:]*):(\d+)-([^:]*):(\d+)$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Prevents QEMU exit code 1 (`Could not set up host forwarding rule 'tcp::3389-:3389'`) when
     * a requested host port is already in use or stuck in TIME_WAIT on Android.
     * Reallocates colliding hostfwd ports to the next available port (+1..+30) or drops the rule cleanly.
     */
    fun sanitizeUnavailableHostForwardRules(
        commandArgs: List<String>,
        isPortAvailable: (protocol: String, hostAddr: String, port: Int) -> Boolean = ::isLocalPortBindable
    ): Pair<List<String>, List<String>> {
        val notes = mutableListOf<String>()
        val claimedPorts = mutableSetOf<String>()
        val updated = commandArgs.toMutableList()
        var idx = 0
        while (idx < updated.size) {
            if (updated[idx] == "-netdev" && idx + 1 < updated.size) {
                val netdevVal = updated[idx + 1]
                if (netdevVal.contains("hostfwd=")) {
                    val parts = netdevVal.split(",")
                    val rebuilt = mutableListOf<String>()
                    for (part in parts) {
                        if (!part.startsWith("hostfwd=")) {
                            rebuilt.add(part)
                            continue
                        }
                        val ruleSpec = part.removePrefix("hostfwd=")
                        val match = HOSTFWD_RULE_REGEX.matchEntire(ruleSpec)
                        if (match == null) {
                            rebuilt.add(part)
                            continue
                        }
                        val proto = match.groupValues[1].lowercase()
                        val hostAddr = match.groupValues[2]
                        val hostPort = match.groupValues[3].toIntOrNull()
                        val guestAddr = match.groupValues[4]
                        val guestPort = match.groupValues[5]
                        if (hostPort == null) {
                            rebuilt.add(part)
                            continue
                        }
                        val claimKey = "$proto:$hostPort"
                        if (claimKey !in claimedPorts && isPortAvailable(proto, hostAddr, hostPort)) {
                            claimedPorts.add(claimKey)
                            rebuilt.add(part)
                        } else {
                            var reallocatedPort: Int? = null
                            for (offset in 1..30) {
                                val candidate = hostPort + offset
                                if (candidate > 65535) break
                                val candidateKey = "$proto:$candidate"
                                if (candidateKey !in claimedPorts && isPortAvailable(proto, "127.0.0.1", candidate)) {
                                    reallocatedPort = candidate
                                    claimedPorts.add(candidateKey)
                                    break
                                }
                            }
                            if (reallocatedPort != null) {
                                val newRule = "$proto:127.0.0.1:$reallocatedPort-$guestAddr:$guestPort"
                                rebuilt.add("hostfwd=$newRule")
                                notes.add("Host port $proto:$hostPort busy — auto-remapped guest :$guestPort to 127.0.0.1:$reallocatedPort")
                            } else {
                                notes.add("Host port $proto:$hostPort busy (no free fallback in +1..+30) — skipped hostfwd=$ruleSpec to prevent QEMU launch failure")
                            }
                        }
                    }
                    updated[idx + 1] = rebuilt.joinToString(",")
                }
                idx += 2
            } else {
                idx++
            }
        }
        return updated to notes
    }

    fun tokenizeCustomFlags(flags: String): List<String> {
        if (flags.isBlank()) return emptyList()
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var quoteChar = '"'

        for (c in flags.trim()) {
            when {
                (c == '"' || c == '\'') && !inQuotes -> {
                    inQuotes = true
                    quoteChar = c
                }
                c == quoteChar && inQuotes -> {
                    inQuotes = false
                }
                c.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(c)
            }
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }

    /** Generates a clean, human-readable CLI preview for Create/Edit VM sheets. */
    fun generateCliPreview(
        vm: VirtualMachineEntity,
        primaryPath: String = vm.primaryImageName.ifBlank { "disk.qcow2" },
        driverIsoPath: String? = vm.driverIsoName,
        uefiBiosPath: String? = vm.uefiBiosName,
        qemuCapabilities: QemuCapabilities = QemuCapabilities(),
        nativeLibraryDir: String? = null,
        filesDirPath: String? = null
    ): String {
        val effectiveFilesDir = filesDirPath?.takeIf { it.isNotBlank() }
            ?: "/data/user/0/${BuildConfig.APPLICATION_ID}/files"
        val effectiveNativeLibDir = nativeLibraryDir?.takeIf { it.isNotBlank() }
            ?: "/data/app/${BuildConfig.APPLICATION_ID}/lib/arm64"
        val sharePath = if (!vm.sharedFolderUri.isNullOrBlank() && vm.sharedFolderMode.equals("virtio-9p", ignoreCase = true)) {
            SnapShellEngine.sharedDir(File(effectiveFilesDir)).absolutePath
        } else null
        val vmSessionDir = EngineModeRouter.qemuVmDir(File(effectiveFilesDir), vm.id)
        val cmd = buildCommand(
            vm = vm,
            nativeLibraryDir = effectiveNativeLibDir,
            kvmAccessible = false,
            primaryImagePath = primaryPath,
            driverIsoPath = driverIsoPath,
            uefiBiosPath = uefiBiosPath,
            qmpSocketPath = File(vmSessionDir, "qmp.sock").absolutePath,
            sharedFolderHostPath = sharePath,
            qemuShareDirPath = File(effectiveFilesDir, "qemu-share").absolutePath,
            qemuCapabilities = qemuCapabilities
        )
        return cmd.joinToString(" ") { token ->
            if (token.contains(" ") || token.contains("\"")) "\"$token\"" else token
        }
    }

    /**
     * Identifies x86/x86_64 Windows 7, Vista, Server 2008, XP, or earlier guests that lack inbox
     * USB 3.0 xHCI drivers (`qemu-xhci`) and require `piix3-usb-uhci` (`bus=uhci.0`).
     */
    fun isLegacyWindows7OrOlderX86(
        vm: VirtualMachineEntity,
        primaryImagePath: String = vm.primaryImageUri,
        driverIsoPath: String? = vm.driverIsoUri
    ): Boolean {
        if (vm.architecture !in setOf(ARCH_X86_64, ARCH_I386)) return false
        val osFamLower = vm.osFamily.trim().lowercase()
        val explicitNonWindowsOs = listOf("linux", "macos", "darwin", "android", "freebsd", "bsd", "ubuntu", "debian", "alpine", "kali", "alma")
            .any { osFamLower.contains(it) }
        if (explicitNonWindowsOs) return false

        val osIdentityHint = "${vm.name} ${vm.primaryImageName} $primaryImagePath $osFamLower".lowercase()
        val isModernWin8To11 = listOf(
            "win8", "win 8", "windows 8", "win10", "win 10", "windows 10",
            "win11", "win 11", "windows 11", "server 2016", "server 2019",
            "server 2022", "server 2025"
        ).any { osIdentityHint.contains(it) }
        if (isModernWin8To11) return false

        val fullHint = "$osIdentityHint ${vm.driverIsoName.orEmpty()} ${driverIsoPath.orEmpty()} ${vm.customDriverIsoUri.orEmpty()}".lowercase()
        if (!osFamLower.contains("windows") && !fullHint.contains("win") && !fullHint.contains("vista") && !fullHint.contains("2008")) {
            return false
        }
        if (isLegacyXpOrPreVistaWindows(vm, primaryImagePath, driverIsoPath)) return true
        return listOf(
            "win7", "win 7", "win_7", "windows 7", "windows7", "windows_7",
            "7 pro", "7 ultimate", "7 home", "7 enterprise", "7 sp1",
            "vista", "server 2008", "2008", "standard vga", "aero"
        ).any { fullHint.contains(it) } ||
            vm.gpuAccelMode.equals("AERO_WDDM_3D", ignoreCase = true) ||
            vm.vgaCard.equals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, ignoreCase = true) ||
            vm.vgaCard.equals("win7-aero-virgl", ignoreCase = true) ||
            vm.vgaCard.equals("win7-aero-svga3d", ignoreCase = true) ||
            vm.usbController.equals("piix3-usb-uhci", ignoreCase = true)
    }

    /**
     * Rewrites an x86_64/i386 command into the minimal Safe SeaBIOS profile
     * (`-machine pc`, `-cpu qemu64/qemu32`, `-vga std`, omitting `-bios`, `splash=`, `iothread`, and `AC97`)
     * used for the 1-shot `[QEMU-SIGBUS-PROBE]` recovery launch.
     */
    fun applyMinimalSafeSeaBiosProfile(
        commandArgs: List<String>,
        architecture: String,
        preserveLegacyWindowsUhci: Boolean = false
    ): List<String> {
        val safeCpu = if (architecture == ARCH_I386) "qemu32" else "qemu64"
        val argsDetectLegacyWin = preserveLegacyWindowsUhci || commandArgs.any { token ->
            val low = token.lowercase()
            low.contains("product=windows 7") ||
                low.contains("product=win7") ||
                low.contains("product=win 7") ||
                low.contains("product=windows vista") ||
                low.contains("product=vista") ||
                low.contains("product=windows xp") ||
                low.contains("product=windows server 2008") ||
                low.contains("win7") ||
                low.contains("windows 7") ||
                low.contains("vista")
        }
        val out = mutableListOf<String>()
        var idx = 0
        var sawMachine = false
        var sawCpu = false
        var sawVga = false
        while (idx < commandArgs.size) {
            val tok = commandArgs[idx]
            when {
                tok == "-bios" && idx + 1 < commandArgs.size -> {
                    idx += 2
                }
                tok == "-machine" && idx + 1 < commandArgs.size -> {
                    out.add("-machine")
                    out.add("pc")
                    sawMachine = true
                    idx += 2
                }
                tok == "-cpu" && idx + 1 < commandArgs.size -> {
                    out.add("-cpu")
                    out.add(safeCpu)
                    sawCpu = true
                    idx += 2
                }
                tok == "-global" && idx + 1 < commandArgs.size && commandArgs[idx + 1].startsWith("ICH9-LPC.disable_s3") -> {
                    out.add("-global")
                    out.add("PIIX4_PM.disable_s3=1")
                    idx += 2
                }
                tok == "-global" && idx + 1 < commandArgs.size && commandArgs[idx + 1].startsWith("ICH9-LPC.disable_s4") -> {
                    out.add("-global")
                    out.add("PIIX4_PM.disable_s4=1")
                    idx += 2
                }
                tok == "-global" && idx + 1 < commandArgs.size && (
                    commandArgs[idx + 1].startsWith("vmvga.") ||
                        commandArgs[idx + 1].startsWith("qxl-vga.") ||
                        commandArgs[idx + 1].startsWith("VGA.vgamem_mb=")
                    ) -> {
                    idx += 2
                }
                tok == "-vga" && idx + 1 < commandArgs.size -> {
                    out.add("-vga")
                    out.add("std")
                    sawVga = true
                    idx += 2
                }
                tok == "-boot" && idx + 1 < commandArgs.size -> {
                    val cleanedBoot = commandArgs[idx + 1]
                        .split(",")
                        .filterNot { part ->
                            part.startsWith("splash=", ignoreCase = true) ||
                                part.startsWith("splash-time=", ignoreCase = true)
                        }
                        .joinToString(",")
                        .ifBlank { "order=dc,menu=on" }
                    out.add("-boot")
                    out.add(cleanedBoot)
                    idx += 2
                }
                tok == "-object" && idx + 1 < commandArgs.size && commandArgs[idx + 1].startsWith("iothread") -> {
                    idx += 2
                }
                tok == "-device" && idx + 1 < commandArgs.size -> {
                    val dev = commandArgs[idx + 1]
                    val devLow = dev.lowercase()
                    if (devLow.startsWith("ac97")) {
                        idx += 2
                    } else if (devLow.startsWith("virtio-vga") ||
                        devLow.startsWith("virtio-gpu") ||
                        devLow.startsWith("qxl") ||
                        devLow.startsWith("vmware-svga") ||
                        devLow == "vmvga" || devLow.startsWith("vmvga,") ||
                        devLow.startsWith("cirrus-vga") ||
                        devLow.startsWith("ati-vga") ||
                        devLow.startsWith("bochs-display") ||
                        devLow.startsWith("secondary-vga") ||
                        devLow.startsWith("vga,")
                    ) {
                        idx += 2
                    } else if (argsDetectLegacyWin && (devLow == "qemu-xhci" || devLow.startsWith("qemu-xhci,"))) {
                        out.add("-device")
                        out.add("piix3-usb-uhci,id=uhci")
                        idx += 2
                    } else {
                        val cleanedDev = dev
                            .split(",")
                            .filterNot { it.startsWith("iothread=", ignoreCase = true) }
                            .joinToString(",") { part ->
                                if (argsDetectLegacyWin && part.equals("bus=xhci.0", ignoreCase = true)) {
                                    "bus=uhci.0"
                                } else {
                                    part
                                }
                            }
                        out.add("-device")
                        out.add(cleanedDev)
                        idx += 2
                    }
                }
                else -> {
                    out.add(tok)
                    idx++
                }
            }
        }
        val insertPos = if (out.isNotEmpty()) 1 else 0
        if (!sawMachine) {
            out.add(insertPos, "pc")
            out.add(insertPos, "-machine")
        }
        if (!sawCpu) {
            out.add(insertPos, safeCpu)
            out.add(insertPos, "-cpu")
        }
        if (!sawVga) {
            out.add("-vga")
            out.add("std")
        }
        stripConflictingBootOrderWhenBootIndexPresent(out)
        return out
    }

    /**
     * Checks whether the host Linux/Android kernel exposes a readable & writable DRM render node
     * (`/dev/dri/renderD128`, etc.). QEMU's `-display egl-headless,gl=on` requires a DRM render node
     * and exits with `egl: no drm render node available` on unprivileged Android devices.
     */
    fun hasAccessibleDrmRenderNode(driDir: File = File("/dev/dri")): Boolean {
        return runCatching {
            if (!driDir.exists() || !driDir.isDirectory) return false
            val nodes = driDir.listFiles { file -> file.name.startsWith("renderD") } ?: return false
            nodes.any { it.canRead() && it.canWrite() }
        }.getOrDefault(false)
    }

    /**
     * Phase 3c guard: Linux guests may attach VirtIO input (`virtio-keyboard-pci` / `virtio-tablet-pci`)
     * alongside USB HID when enabled, whereas Windows guests MUST stay strictly USB HID (`usb-tablet`
     * + `usb-kbd`) to avoid QEMU routing pointer events into a driverless VirtIO device.
     */
    internal fun shouldAttachVirtioInputForGuest(
        virtioInputEnabled: Boolean,
        isWindowsGuest: Boolean
    ): Boolean = virtioInputEnabled && !isWindowsGuest
}
