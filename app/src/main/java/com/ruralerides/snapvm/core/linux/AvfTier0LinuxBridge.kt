package com.ruralerides.snapvm.core.linux

import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.engine.AvfLiveRuntimeCapability
import com.ruralerides.snapvm.engine.AvfVirtualMachineRunner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Tier-0 **AVF / pKVM / Gunyah** execution bridge for Linux desktops & ARM64 VMs on
 * Android 15–17 (with clean automatic fallback to hardened PRoot on Android 7–14 or locked devices).
 *
 * When a real hardware VM hypervisor (`pKVM` / `Gunyah` / `/dev/kvm`) is available:
 * - Completely eliminates PRoot's `ptrace` syscall tax (far faster `apt`/`dpkg`, compiles, Firefox, and YouTube).
 * - Boots a real guest Linux kernel, enabling **full browser sandboxing** (`SNAPVM_REAL_KERNEL=1`,
 *   no `MOZ_DISABLE_CONTENT_SANDBOX=1` needed).
 * - Connects VirtIO-GPU directly to the host Vulkan passthrough tier (`gfxstream-vulkan` / `venus`
 *   / `virglrenderer`) selected by [GpuDriverManager.buildHostVulkanPassthroughPlan].
 * - Caps guest RAM safely to `60%` of free host RAM (4 MB aligned) to prevent LMKD kills.
 */
object AvfTier0LinuxBridge {

    enum class LinuxExecutionTier(
        val id: String,
        val badgeLabel: String,
        val eliminatesProotPtrace: Boolean,
        val supportsFullBrowserSandbox: Boolean
    ) {
        AVF_PKVM_TIER0(
            id = "avf_pkvm_tier0",
            badgeLabel = "Tier 0 • AVF / pKVM Real Kernel",
            eliminatesProotPtrace = true,
            supportsFullBrowserSandbox = true
        ),
        AVF_GUNYAH_TIER0(
            id = "avf_gunyah_tier0",
            badgeLabel = "Tier 0 • Qualcomm Gunyah EL2",
            eliminatesProotPtrace = true,
            supportsFullBrowserSandbox = true
        ),
        KVM_DIRECT_TIER0(
            id = "kvm_direct_tier0",
            badgeLabel = "Tier 0 • Native /dev/kvm",
            eliminatesProotPtrace = true,
            supportsFullBrowserSandbox = true
        ),
        PROOT_TIER1_FALLBACK(
            id = "proot_tier1_fallback",
            badgeLabel = "Tier 1 • PRoot (Universal Android)",
            eliminatesProotPtrace = false,
            supportsFullBrowserSandbox = false
        )
    }

    data class Tier0CapabilityInput(
        val sdkInt: Int,
        val isArm64Host: Boolean = true,
        val hasAvfFeature: Boolean = false,
        val hasVmmClass: Boolean = false,
        val hasManageVmPermission: Boolean = false,
        val hasCustomVmPermission: Boolean = false,
        val canRunProtectedVm: Boolean = false,
        val canRunNonProtectedVm: Boolean = false,
        val apexVmExists: Boolean = false,
        val apexCrosvmExists: Boolean = false,
        val wirelessAdbReady: Boolean = false,
        val gunyahAccessible: Boolean = false,
        val kvmAccessible: Boolean = false,
        val availableHostRamMb: Long? = null
    ) {
        companion object {
            fun fromLiveAvf(
                cap: AvfLiveRuntimeCapability,
                gunyahAccessible: Boolean = false,
                kvmAccessible: Boolean = false,
                availableHostRamMb: Long? = null,
                isArm64Host: Boolean = true
            ): Tier0CapabilityInput = Tier0CapabilityInput(
                sdkInt = cap.sdkInt,
                isArm64Host = isArm64Host,
                hasAvfFeature = cap.hasSystemFeatureAvf,
                hasVmmClass = cap.hasVirtualMachineManagerClass,
                hasManageVmPermission = cap.hasManageVmPermission,
                hasCustomVmPermission = cap.hasCustomVmPermission,
                canRunProtectedVm = cap.canRunProtectedVm,
                canRunNonProtectedVm = cap.canRunNonProtectedVm,
                apexVmExists = cap.apexVmExists,
                apexCrosvmExists = cap.apexCrosvmExists,
                wirelessAdbReady = cap.isAdbPairedOrSaved,
                gunyahAccessible = gunyahAccessible,
                kvmAccessible = kvmAccessible,
                availableHostRamMb = availableHostRamMb
            )
        }
    }

    data class Tier0ExecutionDecision(
        val tier: LinuxExecutionTier,
        val gpuBackend: String,
        val gpuContextTypes: List<String>,
        val safeMemoryMb: Int,
        val cpuTopology: String,
        val useProtectedMode: Boolean,
        val launchModeLabel: String,
        val reason: String,
        val guestRuntimeEnv: Map<String, String>
    )

    /**
     * Resolves the fastest honest Linux execution tier for the current device hardware & Android version.
     */
    fun resolveExecutionDecision(
        input: Tier0CapabilityInput,
        requestedRamMb: Int = 3072,
        gpuPlan: GpuDriverManager.HostVulkanPassthroughPlan? = null
    ): Tier0ExecutionDecision {
        val safeRamMb = AvfVirtualMachineRunner.computeSafeAvfMemoryMb(
            requestedMb = requestedRamMb,
            availHostRamMb = input.availableHostRamMb
        )

        val gpuBackend = when {
            gpuPlan?.usesVenus3d == true -> "gfxstream"
            gpuPlan?.usesHostVulkanPassthrough == true -> "gfxstream"
            gpuPlan?.usesVirglFallback == true -> "virglrenderer"
            else -> "virglrenderer"
        }
        val gpuContexts = buildList {
            if (gpuPlan?.usesVenus3d == true) add("venus")
            if (gpuPlan?.usesHostVulkanPassthrough == true) add("gfxstream-vulkan")
            add("virgl2")
            add("cross-domain")
        }.distinct()

        val hasAvfRuntime = (input.hasAvfFeature || input.hasVmmClass || input.apexVmExists || input.apexCrosvmExists)
        val avfCallable = (input.hasManageVmPermission && hasAvfRuntime) ||
            (input.wirelessAdbReady && (input.apexVmExists || input.apexCrosvmExists || hasAvfRuntime))

        // Prefer unprotected pKVM/AVF when available on Android 15+ (SDK 35+), or Gunyah EL2, or direct KVM
        val (tier, protectedMode, modeLabel, reason) = when {
            !input.isArm64Host -> Quad(
                LinuxExecutionTier.PROOT_TIER1_FALLBACK,
                false,
                "PRoot Userspace",
                "Non-ARM64 host — using universal PRoot fallback."
            )
            avfCallable && input.canRunNonProtectedVm && input.sdkInt >= 34 -> Quad(
                LinuxExecutionTier.AVF_PKVM_TIER0,
                false,
                if (input.hasManageVmPermission) "AVF VMM Binder (Non-Protected)" else "Wireless ADB /apex/vm",
                "Android ${input.sdkInt} pKVM/AVF unlocked — full Linux kernel with zero PRoot ptrace overhead and full browser sandboxing."
            )
            input.gunyahAccessible -> Quad(
                LinuxExecutionTier.AVF_GUNYAH_TIER0,
                false,
                "Qualcomm /dev/gunyah + crosvm",
                "Direct Qualcomm Gunyah EL2 hypervisor accessible — hardware-accelerated Linux VM ready."
            )
            input.kvmAccessible -> Quad(
                LinuxExecutionTier.KVM_DIRECT_TIER0,
                false,
                "Direct /dev/kvm",
                "Kernel KVM device is read/write accessible — hardware-accelerated ARM64 Linux VM ready."
            )
            avfCallable && input.canRunProtectedVm && input.sdkInt >= 35 -> Quad(
                LinuxExecutionTier.AVF_PKVM_TIER0,
                true,
                if (input.hasManageVmPermission) "AVF Protected pVM (EL2)" else "Wireless ADB Protected pVM",
                "Android ${input.sdkInt} Protected Microdroid EL2 ready — isolated Linux VM with real kernel sandboxing."
            )
            hasAvfRuntime && input.sdkInt >= 35 -> Quad(
                LinuxExecutionTier.PROOT_TIER1_FALLBACK,
                false,
                "PRoot (Pair Wireless ADB to unlock AVF Tier 0)",
                "AVF hardware is present on Android ${input.sdkInt}, but MANAGE_VIRTUAL_MACHINE / Wireless ADB isn't unlocked yet — running PRoot safely."
            )
            else -> Quad(
                LinuxExecutionTier.PROOT_TIER1_FALLBACK,
                false,
                "PRoot Universal Userspace",
                "Host ROM (SDK ${input.sdkInt}) does not expose unlocked AVF/pKVM or /dev/kvm — using hardened PRoot fallback."
            )
        }

        val guestEnv = linkedMapOf(
            "SNAPVM_EXECUTION_TIER" to tier.id,
            "SNAPVM_REAL_KERNEL" to if (tier.eliminatesProotPtrace) "1" else "0",
            "SNAPVM_BROWSER_SANDBOX_MODE" to if (tier.supportsFullBrowserSandbox) "full_seccomp" else "proot_android_sandbox",
            "SNAPVM_AVF_GPU_BACKEND" to gpuBackend
        )
        if (tier.supportsFullBrowserSandbox) {
            // Real kernel supports full nested namespaces & seccomp sandboxing — never disable Firefox sandbox here.
            guestEnv["MOZ_DISABLE_CONTENT_SANDBOX"] = "0"
            guestEnv["SNAPVM_DISABLE_BROWSER_SANDBOX"] = "0"
        }

        return Tier0ExecutionDecision(
            tier = tier,
            gpuBackend = gpuBackend,
            gpuContextTypes = gpuContexts,
            safeMemoryMb = safeRamMb,
            cpuTopology = "match_host",
            useProtectedMode = protectedMode,
            launchModeLabel = modeLabel,
            reason = reason,
            guestRuntimeEnv = guestEnv
        )
    }

    /**
     * Generates a standards-compliant AVF / crosvm `vm_config.json` (Android 15–17 Ferrochrome style)
     * with VirtIO-GPU (`gfxstream`/`venus`/`virglrenderer`), `virtio-vsock`, audio, and host share folder.
     */
    fun buildFerrochromeLinuxConfigJson(
        vmName: String,
        rootfsDiskPath: String,
        sharedFolderHostPath: String?,
        decision: Tier0ExecutionDecision,
        widthPx: Int = 1280,
        heightPx: Int = 720,
        refreshRateHz: Int = 60,
        kernelPath: String? = null,
        initrdPath: String? = null
    ): String {
        val root = JSONObject().apply {
            put("name", vmName.replace("\"", "'").ifBlank { "SnapLinux-Tier0" })
            put("cpu_topology", decision.cpuTopology)
            put("memory_mib", decision.safeMemoryMb)
            put("protected", decision.useProtectedMode)
            put("console_input_device", "ttyS0")
            put("network", true)
            put("balloon", true)
            if (!kernelPath.isNullOrBlank()) put("kernel", kernelPath)
            if (!initrdPath.isNullOrBlank()) put("initrd", initrdPath)
            if (!sharedFolderHostPath.isNullOrBlank()) put("shared_path", sharedFolderHostPath)
            put("audio", JSONObject().put("speaker", true).put("microphone", false))
            put(
                "gpu",
                JSONObject().apply {
                    put("backend", decision.gpuBackend)
                    put("context_types", JSONArray(decision.gpuContextTypes))
                    put("egl", true)
                    put("gles", true)
                    put("surfaceless", true)
                    put("vulkan", decision.gpuContextTypes.contains("venus") || decision.gpuContextTypes.contains("gfxstream-vulkan"))
                }
            )
            put(
                "display",
                JSONObject().apply {
                    put("width_pixels", widthPx.coerceIn(640, 3840))
                    put("height_pixels", heightPx.coerceIn(480, 2160))
                    put("refresh_rate", refreshRateHz.coerceIn(30, 144))
                }
            )
            put(
                "disks",
                JSONArray().put(
                    JSONObject()
                        .put("image", rootfsDiskPath)
                        .put("writable", true)
                )
            )
        }
        return root.toString(2)
    }

    /**
     * Convenience helper that writes the generated AVF Tier-0 config JSON into `filesDir/avf_tier0/`.
     */
    fun writeTier0ConfigFile(
        filesDir: File,
        containerId: String,
        configJson: String
    ): File {
        val dir = File(filesDir, "avf_tier0").apply { mkdirs() }
        val safeId = containerId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "linux" }
        return File(dir, "${safeId}_vm_config.json").apply { writeText(configJson, Charsets.UTF_8) }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
