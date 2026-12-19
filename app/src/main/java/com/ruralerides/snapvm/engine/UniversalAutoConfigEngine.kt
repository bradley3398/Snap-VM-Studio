package com.ruralerides.snapvm.engine

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import java.io.File

/**
 * Pass 10 + Dual Wine Environment Presets (`WineEnvironmentType.SOFTWARE` & `WineEnvironmentType.GAMING`):
 * Universal Auto-Configuration Engine deterministically mapping any Android device's `DeviceHardwareProfile`
 * into optimal settings across all 4 virtualization backends AND both isolated Wine container environments.
 */
enum class UniversalGpuDriverRoute(val displayName: String, val driverKey: String) {
    TURNIP_ADRENO_GEN8_SYSMEM(
        "Mesa Turnip Gen 8 (Adreno 830 + TU_DEBUG=sysmem + WRAPPER_BLIT=1)",
        "TURNIP_GEN8"
    ),
    TURNIP_ADRENO_GEN7_GEN6_GMEM(
        "Mesa Turnip Gen 7/6 (Fast GMEM Tile Rendering + Native BCn)",
        "TURNIP_GEN7_6"
    ),
    MALI_IMMORTALIS_SYSTEM_VULKAN_ZINK(
        "System Mali/Immortalis Vulkan Wrapper + Zink/VirGL (Software BCn Decode)",
        "SYSTEM_MALI_VULKAN_WRAPPER"
    ),
    SAMSUNG_XCLIPSE_RDNA_NATIVE_VULKAN(
        "System Samsung Xclipse RDNA Vulkan Driver (Native Desktop BCn)",
        "SYSTEM_XCLIPSE_RDNA_VULKAN"
    ),
    POWERVR_OR_VIRGL_FALLBACK(
        "VirGL / LLVMpipe Software + System GLES Wrapper (Guaranteed Boot)",
        "VIRGL_LLVMPIPE_SAFE"
    )
}

data class UniversalOptimalConfig(
    // 1. Virtualization Backend Routing
    val recommendedExecutionBackend: String,
    val enableHardwareKvmOrAvf: Boolean,
    val offerProtectedMicrodroidEl2: Boolean,
    val kvmUnavailableReasonBadge: String?,
    val preferredMicrodroidVideoCodec: String,

    // 2. ARM64 & x86_64 QEMU Auto-Tuning
    val recommendedAarch64CpuModel: String,
    val recommendedX8664CpuModel: String,
    val recommendedVCpuCount: Int,
    val guestVCpuAffinityCores: List<Int>,
    val ioAudioThreadAffinityCores: List<Int>,
    val recommendedGuestRamMb: Int,
    val recommendedTcgTbSizeMb: Int,
    val recommendedQcow2L2CacheSize: String,
    val recommendedQcow2L2CacheMb: Int,
    val enableQcow232MbL2Cache: Boolean,
    val enableMadvHugepageHint: Boolean,
    val enableVirtioBalloonRamReclaim: Boolean,
    val enableVirtioRngEntropy: Boolean,

    // 3. Universal GPU Driver & Display Upscaler Auto-Selection
    val gpuDriverRoute: UniversalGpuDriverRoute,
    val allowAdrenoTurnipControls: Boolean,
    val forceTuDebugSysmem: Boolean,
    val enableWrapperBlit: Boolean,
    val disableSoftwareBcnEmulation: Boolean,
    val recommendedUpscalerShader: String,
    val recommendedRenderResolutionScale: String,
    val recommendedTargetRefreshRateHz: Int,

    // 4. Userspace Wine / Box64 / FEXCore / Proton Auto-Selection
    val recommendedUserspaceContainerProfile: String,
    val recommendedBox64DynarecPreset: String,
    val enableBox64DynaCache: Boolean,
    val enableFexDiskCache: Boolean,
    val enableOryonRdseedFallback: Boolean,
    val enableForceSsbs: Boolean,
    val enableLauncherLowRamMode: Boolean,
    val enableSharedBaseThinContainers: Boolean,
    val enableLowLatencyAAudioMmap: Boolean
)

/**
 * Isolated auto-configured Wine environment profile for either:
 *   - `WineEnvironmentType.SOFTWARE` ("Wine: Software & Productivity")
 *   - `WineEnvironmentType.GAMING` ("Wine: Gaming & 3D")
 */
data class WineEnvironmentAutoConfig(
    val environmentType: WineEnvironmentType,
    val presetId: String,
    val presetTitle: String,
    val thinPrefixRelativePath: String,
    val sharedBaseRuntimeRelativePath: String,
    val mountsSnapVmSoftwareFolder: Boolean,
    val mountedWindowsSoftwareDrivePath: String?,
    val userspaceExecutionMode: String,
    val box64DynarecPreset: String,
    val box64StrongMem: Int,
    val fexTsoMode: String,
    val fexMultiblockEnabled: Boolean,
    val fexMaxInst: Int,
    val wineFastYieldEnabled: Boolean,
    val ntsyncAndroidEnabled: Boolean,
    val wine1123WaylandWin32uSwapchain: Boolean,
    val dxvkPresetMode: String,
    val vkd3dNonBlockingFencePolling: Boolean,
    val gpuDriverRoute: UniversalGpuDriverRoute,
    val forceTuDebugSysmem: Boolean,
    val enableWrapperBlit: Boolean,
    val disableSoftwareBcnEmulation: Boolean,
    val displayUpscalerMode: String,
    val guestRenderResolutionScale: String,
    val displayResolution: String,
    val audioLatencyMode: String,
    val aaudioMmapExclusive: Boolean,
    val ltpoSeamlessFrameRateMatching: Boolean,
    val targetGuestRefreshRateHz: Int,
    val gameStateUninterruptibleMode: Boolean,
    val hardwareMouseCaptureEnabled: Boolean,
    val hostToGuestClipboardSyncEnabled: Boolean,
    val launcherLowRamMode: Boolean
)

object UniversalAutoConfigEngine {

    /**
     * Computes deterministic optimal settings across all 4 backends from a probed `DeviceHardwareProfile`.
     */
    fun computeOptimalConfig(profile: DeviceHardwareProfile): UniversalOptimalConfig {
        val (backend, enableKvmAvf, offerMicrodroidEl2, kvmBadge) = when (profile.virtualizationTier) {
            HostVirtualizationTier.TIER_1_NATIVE_KVM -> Quad(
                "NATIVE_KVM_QEMU",
                true,
                true,
                null
            )
            HostVirtualizationTier.TIER_2_NON_PROTECTED_AVF -> Quad(
                "NON_PROTECTED_AVF",
                true,
                true,
                null
            )
            HostVirtualizationTier.TIER_3_PROTECTED_AVF_ONLY -> Quad(
                "PROTECTED_MICRODROID_EL2",
                false,
                true,
                "Direct /dev/kvm locked by OEM; Protected Microdroid EL2 & Multi-Threaded QEMU TCG active"
            )
            HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY -> Quad(
                "QEMU_MTTCG",
                false,
                false,
                "Host kernel lacks EL2 KVM/AVF; Multi-Threaded QEMU TCG + Native Bionic Wine active"
            )
        }

        val aarch64CpuModel = when {
            enableKvmAvf && profile.cpuTopology != HostCpuTopologyClass.NATIVE_X86_64 -> "host"
            profile.cpuFeatures.hasPac || profile.cpuTopology == HostCpuTopologyClass.ALL_BIG ||
                profile.cpuTopology == HostCpuTopologyClass.NATIVE_X86_64 -> "max,pauth-impdef=on"
            else -> "cortex-a76"
        }

        val x8664CpuModel = when {
            profile.cpuTopology == HostCpuTopologyClass.NATIVE_X86_64 && enableKvmAvf -> "host"
            profile.cpuTopology == HostCpuTopologyClass.NATIVE_X86_64 -> "max"
            else -> "qemu64,+ssse3,+sse4.1,+sse4.2,+popcnt"
        }

        val safeCoreCount = profile.coreCount.coerceIn(2, 16)
        val validBigCores = profile.bigCoreIndices.filter { it in 0 until safeCoreCount }.distinct()
        val validLittleCores = profile.littleCoreIndices.filter { it in 0 until safeCoreCount }.distinct()
        val upperHalf = ((safeCoreCount / 2) until safeCoreCount).toList().ifEmpty { listOf(safeCoreCount - 1) }
        val lowerHalf = (0 until (safeCoreCount / 2).coerceAtLeast(1)).toList()

        val (vCpuCount, vCpuAffinity, ioAffinity) = when (profile.cpuTopology) {
            HostCpuTopologyClass.ALL_BIG -> {
                val maxVcpus = (safeCoreCount - if (safeCoreCount >= 6) 2 else 1).coerceIn(2, 6).coerceAtMost(safeCoreCount)
                val guestCores = validBigCores.takeLast(maxVcpus)
                    .ifEmpty { ((safeCoreCount - maxVcpus).coerceAtLeast(0) until safeCoreCount).toList() }
                val ioCores = (0 until safeCoreCount).filter { it !in guestCores }.ifEmpty { listOf(0) }
                Triple(guestCores.size.coerceIn(2, 6), guestCores, ioCores)
            }
            HostCpuTopologyClass.BIG_LITTLE -> {
                val bigCores = validBigCores.ifEmpty { upperHalf }
                val littleCores = validLittleCores.ifEmpty { lowerHalf }
                val count = bigCores.size.coerceIn(2, 6).coerceAtMost(safeCoreCount)
                val selectedGuest = if (bigCores.size >= count) {
                    bigCores.take(count)
                } else {
                    (bigCores + littleCores.reversed()).distinct().take(count).sorted()
                }
                Triple(selectedGuest.size, selectedGuest, littleCores)
            }
            HostCpuTopologyClass.BUDGET_ENTRY -> {
                val count = (safeCoreCount / 2).coerceIn(2, 4).coerceAtMost(safeCoreCount)
                val guestCores = validBigCores.take(count).ifEmpty {
                    ((safeCoreCount - count).coerceAtLeast(0) until safeCoreCount).toList()
                }
                val ioCores = validLittleCores.ifEmpty { listOf(0) }
                Triple(guestCores.size, guestCores, ioCores)
            }
            HostCpuTopologyClass.NATIVE_X86_64 -> {
                val count = (safeCoreCount - if (safeCoreCount >= 4) 2 else 1).coerceIn(2, 8).coerceAtMost(safeCoreCount)
                val guestCores = (0 until count).toList()
                val ioCores = (count until safeCoreCount).toList().ifEmpty { listOf(0) }
                Triple(guestCores.size, guestCores, ioCores)
            }
        }

        val (rawGuestRamMb, rawTbSizeMb, l2CacheStr, l2CacheMb, useHugepage) = when (profile.ramTier) {
            HostRamTier.LOW_4_6GB -> when {
                profile.totalRamMb in 1L..3_584L -> Quint(1536, 192, "4M", 4, false)
                profile.totalRamMb >= 5_500L -> Quint(3072, 384, "12M", 12, false)
                else -> Quint(2048, 256, "8M", 8, false)
            }
            HostRamTier.MID_8GB -> Quint(4096, 512, "16M", 16, true)
            HostRamTier.FLAGSHIP_12GB -> Quint(6144, 1024, "32M", 32, true)
            HostRamTier.ULTRA_16GB_PLUS -> Quint(8192, 1024, "32M", 32, true)
        }
        val is39BitVa = VirtualAddressSpaceProber.is39BitKernel()
        val guestRamMb = if (is39BitVa) rawGuestRamMb.coerceAtMost(4096) else rawGuestRamMb
        val tbSizeMb = if (is39BitVa) rawTbSizeMb.coerceAtMost(512) else rawTbSizeMb

        val (gpuRoute, allowTurnip, forceSysmem, wrapperBlit, disableSwBcn) = when (profile.gpuFamily) {
            HostGpuFamily.ADRENO_8XX -> Quint(
                UniversalGpuDriverRoute.TURNIP_ADRENO_GEN8_SYSMEM,
                true,
                true,
                true,
                true
            )
            HostGpuFamily.ADRENO_7XX,
            HostGpuFamily.ADRENO_6XX -> Quint(
                UniversalGpuDriverRoute.TURNIP_ADRENO_GEN7_GEN6_GMEM,
                true,
                false,
                false,
                profile.supportsNativeBcnCompression
            )
            HostGpuFamily.ARM_MALI_IMMORTALIS -> Quint(
                UniversalGpuDriverRoute.MALI_IMMORTALIS_SYSTEM_VULKAN_ZINK,
                false,
                false,
                false,
                false
            )
            HostGpuFamily.SAMSUNG_XCLIPSE_RDNA -> Quint(
                UniversalGpuDriverRoute.SAMSUNG_XCLIPSE_RDNA_NATIVE_VULKAN,
                false,
                false,
                false,
                true
            )
            HostGpuFamily.POWERVR,
            HostGpuFamily.OTHER_SOFTWARE -> Quint(
                UniversalGpuDriverRoute.POWERVR_OR_VIRGL_FALLBACK,
                false,
                false,
                false,
                false
            )
        }

        val upscaler = when (profile.gpuFamily) {
            HostGpuFamily.ADRENO_8XX,
            HostGpuFamily.ADRENO_7XX -> DisplayShaderFilter.QUALCOMM_SGSR.id
            else -> DisplayShaderFilter.AMD_FSR_1_0.id
        }

        val renderScale = when (profile.ramTier) {
            HostRamTier.LOW_4_6GB -> GuestRenderResolutionScale.SCALE_540P.id
            else -> GuestRenderResolutionScale.SCALE_720P.id
        }

        val targetRefreshHz = 60

        val socLower = profile.socModel.lowercase()
        val isOryon8Elite = profile.gpuFamily == HostGpuFamily.ADRENO_8XX ||
            socLower.contains("sm8750") ||
            socLower.contains("8 elite") ||
            socLower.contains("oryon")

        val isLowRam = profile.ramTier == HostRamTier.LOW_4_6GB
        val containerProfile = if (!isLowRam && profile.primaryAbi.contains("arm64")) {
            "PROTON_11_BIONIC_ARM64EC"
        } else {
            "ARM64EC_FEXCORE_WINE"
        }
        val box64Tier = if (isLowRam) "SAFE_DEFAULT" else "PERFORMANCE"

        return UniversalOptimalConfig(
            recommendedExecutionBackend = backend,
            enableHardwareKvmOrAvf = enableKvmAvf,
            offerProtectedMicrodroidEl2 = offerMicrodroidEl2,
            kvmUnavailableReasonBadge = kvmBadge,
            preferredMicrodroidVideoCodec = "AV1_OR_H264",
            recommendedAarch64CpuModel = aarch64CpuModel,
            recommendedX8664CpuModel = x8664CpuModel,
            recommendedVCpuCount = vCpuCount,
            guestVCpuAffinityCores = vCpuAffinity,
            ioAudioThreadAffinityCores = ioAffinity,
            recommendedGuestRamMb = guestRamMb,
            recommendedTcgTbSizeMb = tbSizeMb,
            recommendedQcow2L2CacheSize = l2CacheStr,
            recommendedQcow2L2CacheMb = l2CacheMb,
            enableQcow232MbL2Cache = l2CacheMb >= 32,
            enableMadvHugepageHint = useHugepage,
            enableVirtioBalloonRamReclaim = true,
            enableVirtioRngEntropy = true,
            gpuDriverRoute = gpuRoute,
            allowAdrenoTurnipControls = allowTurnip,
            forceTuDebugSysmem = forceSysmem,
            enableWrapperBlit = wrapperBlit,
            disableSoftwareBcnEmulation = disableSwBcn,
            recommendedUpscalerShader = upscaler,
            recommendedRenderResolutionScale = renderScale,
            recommendedTargetRefreshRateHz = targetRefreshHz,
            recommendedUserspaceContainerProfile = containerProfile,
            recommendedBox64DynarecPreset = box64Tier,
            enableBox64DynaCache = true,
            enableFexDiskCache = true,
            enableOryonRdseedFallback = isOryon8Elite,
            enableForceSsbs = isOryon8Elite && profile.cpuFeatures.hasSsbs,
            enableLauncherLowRamMode = isLowRam,
            enableSharedBaseThinContainers = true,
            enableLowLatencyAAudioMmap = profile.supportsLowLatencyAAudioMmap
        )
    }

    /**
     * Computes distinct, isolated configurations for `WineEnvironmentType.SOFTWARE` ("Wine: Software & Productivity")
     * vs. `WineEnvironmentType.GAMING` ("Wine: Gaming & 3D") tailored to the host `DeviceHardwareProfile`.
     */
    fun computeWineEnvironmentConfig(
        profile: DeviceHardwareProfile,
        environmentType: WineEnvironmentType
    ): WineEnvironmentAutoConfig {
        val baseOpt = computeOptimalConfig(profile)
        return when (environmentType) {
            WineEnvironmentType.SOFTWARE -> {
                // Wine: Software & Productivity
                // Prioritizes maximum compatibility and crisp desktop rendering for installers,
                // utilities, Office/productivity tools, and Chromium/CEF apps.
                WineEnvironmentAutoConfig(
                    environmentType = WineEnvironmentType.SOFTWARE,
                    presetId = "WINE_SOFTWARE_PRODUCTIVITY",
                    presetTitle = WineEnvironmentType.SOFTWARE.presetTitle,
                    thinPrefixRelativePath = "containers/software_prefixes/software_default/pfx",
                    sharedBaseRuntimeRelativePath = "proton11_shared_base",
                    mountsSnapVmSoftwareFolder = true,
                    mountedWindowsSoftwareDrivePath = "C:\\SnapVM_Software",
                    userspaceExecutionMode = "BOX64_WINE",
                    box64DynarecPreset = "SAFE_DEFAULT",
                    box64StrongMem = 1,
                    fexTsoMode = "ENABLED_SAFE", // Strict / Hybrid TSO
                    fexMultiblockEnabled = true,
                    fexMaxInst = 2500,
                    wineFastYieldEnabled = true,
                    ntsyncAndroidEnabled = true,
                    wine1123WaylandWin32uSwapchain = true, // Remote OpenGL swapchains ON for Chromium/CEF
                    dxvkPresetMode = "STANDARD",
                    vkd3dNonBlockingFencePolling = false,
                    gpuDriverRoute = baseOpt.gpuDriverRoute,
                    forceTuDebugSysmem = baseOpt.forceTuDebugSysmem,
                    enableWrapperBlit = baseOpt.enableWrapperBlit,
                    disableSoftwareBcnEmulation = baseOpt.disableSoftwareBcnEmulation,
                    displayUpscalerMode = DisplayShaderFilter.OFF.id, // SGSR/FSR upscaling OFF for sharp fonts
                    guestRenderResolutionScale = GuestRenderResolutionScale.NATIVE.id,
                    displayResolution = "1920x1080",
                    audioLatencyMode = AudioLatencyMode.LOW_LATENCY.id, // Standard stable audio
                    aaudioMmapExclusive = false,
                    ltpoSeamlessFrameRateMatching = false,
                    targetGuestRefreshRateHz = 60,
                    gameStateUninterruptibleMode = false,
                    hardwareMouseCaptureEnabled = false,
                    hostToGuestClipboardSyncEnabled = true, // Host-to-guest clipboard sync ON
                    launcherLowRamMode = profile.ramTier == HostRamTier.LOW_4_6GB
                )
            }

            WineEnvironmentType.GAMING -> {
                // Wine: Gaming & 3D
                // Prioritizes raw 3D throughput and low frame latency.
                val gamingResolutionScale = when (profile.ramTier) {
                    HostRamTier.LOW_4_6GB -> GuestRenderResolutionScale.SCALE_540P.id
                    else -> GuestRenderResolutionScale.SCALE_720P.id
                }
                val gamingResolutionStr = when (profile.ramTier) {
                    HostRamTier.LOW_4_6GB -> "960x540"
                    else -> "1280x720"
                }
                val is8GbOrLess = profile.ramTier == HostRamTier.LOW_4_6GB ||
                    profile.ramTier == HostRamTier.MID_8GB
                val gamingBox64Tier = when (profile.ramTier) {
                    HostRamTier.FLAGSHIP_12GB,
                    HostRamTier.ULTRA_16GB_PLUS -> "PERFORMANCE"
                    HostRamTier.MID_8GB -> "PERFORMANCE"
                    HostRamTier.LOW_4_6GB -> "PERFORMANCE"
                }

                WineEnvironmentAutoConfig(
                    environmentType = WineEnvironmentType.GAMING,
                    presetId = "WINE_GAMING_3D",
                    presetTitle = WineEnvironmentType.GAMING.presetTitle,
                    thinPrefixRelativePath = "containers/gaming_prefixes/gaming_default/pfx",
                    sharedBaseRuntimeRelativePath = "proton11_shared_base",
                    mountsSnapVmSoftwareFolder = false,
                    mountedWindowsSoftwareDrivePath = null,
                    userspaceExecutionMode = baseOpt.recommendedUserspaceContainerProfile,
                    box64DynarecPreset = gamingBox64Tier,
                    box64StrongMem = 0,
                    fexTsoMode = "AUTO_UNALIGNED", // Fast/Off TSO
                    fexMultiblockEnabled = true,
                    fexMaxInst = 5000,
                    wineFastYieldEnabled = true,
                    ntsyncAndroidEnabled = true,
                    wine1123WaylandWin32uSwapchain = true,
                    dxvkPresetMode = "DXVK_GPLASYNC",
                    vkd3dNonBlockingFencePolling = true,
                    gpuDriverRoute = baseOpt.gpuDriverRoute,
                    forceTuDebugSysmem = baseOpt.forceTuDebugSysmem,
                    enableWrapperBlit = baseOpt.enableWrapperBlit,
                    disableSoftwareBcnEmulation = baseOpt.disableSoftwareBcnEmulation,
                    displayUpscalerMode = baseOpt.recommendedUpscalerShader, // SGSR on Adreno 8xx/7xx, FSR 1.0 on Mali/Xclipse/Other
                    guestRenderResolutionScale = gamingResolutionScale, // 540p on 4-6GB, 720p on 8GB+
                    displayResolution = gamingResolutionStr,
                    audioLatencyMode = AudioLatencyMode.AAUDIO_MMAP_EXCLUSIVE.id,
                    aaudioMmapExclusive = profile.supportsLowLatencyAAudioMmap,
                    ltpoSeamlessFrameRateMatching = true,
                    targetGuestRefreshRateHz = if (profile.supportedRefreshRatesHz.contains(120) && !is8GbOrLess) 120 else 60,
                    gameStateUninterruptibleMode = true,
                    hardwareMouseCaptureEnabled = true,
                    hostToGuestClipboardSyncEnabled = true,
                    launcherLowRamMode = is8GbOrLess // Auto-enabled on <= 8 GB devices
                )
            }

            WineEnvironmentType.CREATIVE_STUDIO -> {
                WineEnvironmentAutoConfig(
                    environmentType = WineEnvironmentType.CREATIVE_STUDIO,
                    presetId = "WINE_CREATIVE_STUDIO",
                    presetTitle = WineEnvironmentType.CREATIVE_STUDIO.presetTitle,
                    thinPrefixRelativePath = "containers/creative_prefixes/creative_default/pfx",
                    sharedBaseRuntimeRelativePath = "proton11_shared_base",
                    mountsSnapVmSoftwareFolder = true,
                    mountedWindowsSoftwareDrivePath = "C:\\SnapVM_Software",
                    userspaceExecutionMode = baseOpt.recommendedUserspaceContainerProfile,
                    box64DynarecPreset = "PERFORMANCE",
                    box64StrongMem = 1,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblockEnabled = true,
                    fexMaxInst = 3500,
                    wineFastYieldEnabled = true,
                    ntsyncAndroidEnabled = true,
                    wine1123WaylandWin32uSwapchain = true,
                    dxvkPresetMode = "STANDARD",
                    vkd3dNonBlockingFencePolling = false,
                    gpuDriverRoute = baseOpt.gpuDriverRoute,
                    forceTuDebugSysmem = baseOpt.forceTuDebugSysmem,
                    enableWrapperBlit = baseOpt.enableWrapperBlit,
                    disableSoftwareBcnEmulation = baseOpt.disableSoftwareBcnEmulation,
                    displayUpscalerMode = DisplayShaderFilter.OFF.id,
                    guestRenderResolutionScale = GuestRenderResolutionScale.NATIVE.id,
                    displayResolution = "1920x1080",
                    audioLatencyMode = AudioLatencyMode.LOW_LATENCY.id,
                    aaudioMmapExclusive = profile.supportsLowLatencyAAudioMmap,
                    ltpoSeamlessFrameRateMatching = false,
                    targetGuestRefreshRateHz = 60,
                    gameStateUninterruptibleMode = false,
                    hardwareMouseCaptureEnabled = false,
                    hostToGuestClipboardSyncEnabled = true,
                    launcherLowRamMode = profile.ramTier == HostRamTier.LOW_4_6GB
                )
            }

            WineEnvironmentType.DEVELOPER_WORKSTATION -> {
                WineEnvironmentAutoConfig(
                    environmentType = WineEnvironmentType.DEVELOPER_WORKSTATION,
                    presetId = "WINE_DEVELOPER_IDE",
                    presetTitle = WineEnvironmentType.DEVELOPER_WORKSTATION.presetTitle,
                    thinPrefixRelativePath = "containers/developer_prefixes/dev_default/pfx",
                    sharedBaseRuntimeRelativePath = "proton11_shared_base",
                    mountsSnapVmSoftwareFolder = true,
                    mountedWindowsSoftwareDrivePath = "C:\\SnapVM_Software",
                    userspaceExecutionMode = baseOpt.recommendedUserspaceContainerProfile,
                    box64DynarecPreset = "SAFE_DEFAULT",
                    box64StrongMem = 1,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblockEnabled = true,
                    fexMaxInst = 3000,
                    wineFastYieldEnabled = true,
                    ntsyncAndroidEnabled = true,
                    wine1123WaylandWin32uSwapchain = true,
                    dxvkPresetMode = "STANDARD",
                    vkd3dNonBlockingFencePolling = false,
                    gpuDriverRoute = baseOpt.gpuDriverRoute,
                    forceTuDebugSysmem = baseOpt.forceTuDebugSysmem,
                    enableWrapperBlit = baseOpt.enableWrapperBlit,
                    disableSoftwareBcnEmulation = baseOpt.disableSoftwareBcnEmulation,
                    displayUpscalerMode = DisplayShaderFilter.OFF.id,
                    guestRenderResolutionScale = GuestRenderResolutionScale.NATIVE.id,
                    displayResolution = "1920x1080",
                    audioLatencyMode = AudioLatencyMode.LOW_LATENCY.id,
                    aaudioMmapExclusive = false,
                    ltpoSeamlessFrameRateMatching = false,
                    targetGuestRefreshRateHz = 60,
                    gameStateUninterruptibleMode = false,
                    hardwareMouseCaptureEnabled = false,
                    hostToGuestClipboardSyncEnabled = true,
                    launcherLowRamMode = profile.ramTier == HostRamTier.LOW_4_6GB
                )
            }

            WineEnvironmentType.RETRO_CLASSIC -> {
                WineEnvironmentAutoConfig(
                    environmentType = WineEnvironmentType.RETRO_CLASSIC,
                    presetId = "WINE_RETRO_CLASSIC",
                    presetTitle = WineEnvironmentType.RETRO_CLASSIC.presetTitle,
                    thinPrefixRelativePath = "containers/retro_prefixes/retro_default/pfx",
                    sharedBaseRuntimeRelativePath = "proton11_shared_base",
                    mountsSnapVmSoftwareFolder = false,
                    mountedWindowsSoftwareDrivePath = null,
                    userspaceExecutionMode = baseOpt.recommendedUserspaceContainerProfile,
                    box64DynarecPreset = "SAFE_DEFAULT",
                    box64StrongMem = 2,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblockEnabled = true,
                    fexMaxInst = 2000,
                    wineFastYieldEnabled = true,
                    ntsyncAndroidEnabled = false,
                    wine1123WaylandWin32uSwapchain = true,
                    dxvkPresetMode = "CNC_DDRAW",
                    vkd3dNonBlockingFencePolling = false,
                    gpuDriverRoute = baseOpt.gpuDriverRoute,
                    forceTuDebugSysmem = baseOpt.forceTuDebugSysmem,
                    enableWrapperBlit = baseOpt.enableWrapperBlit,
                    disableSoftwareBcnEmulation = baseOpt.disableSoftwareBcnEmulation,
                    displayUpscalerMode = DisplayShaderFilter.OFF.id,
                    guestRenderResolutionScale = GuestRenderResolutionScale.NATIVE.id,
                    displayResolution = "1024x768",
                    audioLatencyMode = AudioLatencyMode.LOW_LATENCY.id,
                    aaudioMmapExclusive = profile.supportsLowLatencyAAudioMmap,
                    ltpoSeamlessFrameRateMatching = false,
                    targetGuestRefreshRateHz = 60,
                    gameStateUninterruptibleMode = true,
                    hardwareMouseCaptureEnabled = true,
                    hostToGuestClipboardSyncEnabled = true,
                    launcherLowRamMode = true
                )
            }

            WineEnvironmentType.ULTRA_LITE_STABLE -> {
                WineEnvironmentAutoConfig(
                    environmentType = WineEnvironmentType.ULTRA_LITE_STABLE,
                    presetId = "WINE_ULTRA_LITE_SAFE",
                    presetTitle = WineEnvironmentType.ULTRA_LITE_STABLE.presetTitle,
                    thinPrefixRelativePath = "containers/safe_prefixes/safe_default/pfx",
                    sharedBaseRuntimeRelativePath = "proton11_shared_base",
                    mountsSnapVmSoftwareFolder = true,
                    mountedWindowsSoftwareDrivePath = "C:\\SnapVM_Software",
                    userspaceExecutionMode = baseOpt.recommendedUserspaceContainerProfile,
                    box64DynarecPreset = "SAFE_DEFAULT",
                    box64StrongMem = 2,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblockEnabled = false,
                    fexMaxInst = 1500,
                    wineFastYieldEnabled = false,
                    ntsyncAndroidEnabled = false,
                    wine1123WaylandWin32uSwapchain = true,
                    dxvkPresetMode = "WINED3D",
                    vkd3dNonBlockingFencePolling = false,
                    gpuDriverRoute = baseOpt.gpuDriverRoute,
                    forceTuDebugSysmem = true,
                    enableWrapperBlit = true,
                    disableSoftwareBcnEmulation = false,
                    displayUpscalerMode = DisplayShaderFilter.OFF.id,
                    guestRenderResolutionScale = GuestRenderResolutionScale.SCALE_720P.id,
                    displayResolution = "1024x768",
                    audioLatencyMode = AudioLatencyMode.LOW_LATENCY.id,
                    aaudioMmapExclusive = false,
                    ltpoSeamlessFrameRateMatching = false,
                    targetGuestRefreshRateHz = 60,
                    gameStateUninterruptibleMode = false,
                    hardwareMouseCaptureEnabled = false,
                    hostToGuestClipboardSyncEnabled = true,
                    launcherLowRamMode = true
                )
            }
        }
    }

    /**
     * Applies the device-optimal configuration to an existing or newly created `VirtualMachineEntity`
     * ("Reset to Device Optimal").
     */
    fun applyOptimalConfigToVm(
        vm: VirtualMachineEntity,
        profile: DeviceHardwareProfile
    ): VirtualMachineEntity {
        val opt = computeOptimalConfig(profile)
        val isX86Guest = vm.architecture.lowercase().contains("x86") ||
            vm.architecture.lowercase().contains("i386")
        return vm.copy(
            cpuCores = opt.recommendedVCpuCount,
            ramLimitMb = opt.recommendedGuestRamMb,
            cpuModel = if (isX86Guest) opt.recommendedX8664CpuModel else opt.recommendedAarch64CpuModel,
            useKvmIfAvailable = opt.enableHardwareKvmOrAvf,
            tcgTbSizeMb = opt.recommendedTcgTbSizeMb,
            pinPerformanceCores = true,
            virtioBalloonEnabled = opt.enableVirtioBalloonRamReclaim,
            virtioRngEnabled = opt.enableVirtioRngEntropy,
            l2CacheSizeMb = opt.recommendedQcow2L2CacheMb,
            qcow2L2Cache32Mb = opt.enableQcow232MbL2Cache,
            madvHugepageEnabled = opt.enableMadvHugepageHint,
            userspaceExecutionMode = opt.recommendedUserspaceContainerProfile,
            box64DynarecPreset = opt.recommendedBox64DynarecPreset,
            box64DynaCacheEnabled = opt.enableBox64DynaCache,
            fexDiskCacheEnabled = opt.enableFexDiskCache,
            fexOryonRdseedFix = opt.enableOryonRdseedFallback,
            forceSsbsEnabled = opt.enableForceSsbs,
            launcherLowRamMode = opt.enableLauncherLowRamMode,
            sharedBaseThinContainerEnabled = opt.enableSharedBaseThinContainers,
            adrenoDriverMode = opt.gpuDriverRoute.driverKey,
            tuDebugSysmemEnabled = opt.forceTuDebugSysmem,
            wrapperBlitEnabled = opt.enableWrapperBlit,
            disableSoftwareBcn = opt.disableSoftwareBcnEmulation,
            displayUpscalerMode = opt.recommendedUpscalerShader,
            guestRenderResolutionScale = opt.recommendedRenderResolutionScale,
            targetGuestRefreshRateHz = opt.recommendedTargetRefreshRateHz,
            aaudioMmapExclusive = opt.enableLowLatencyAAudioMmap
        )
    }

    /**
     * Applies either `WineEnvironmentType.SOFTWARE` or `WineEnvironmentType.GAMING` onto a
     * `VirtualMachineEntity`, combined with the device's `UniversalOptimalConfig`.
     */
    fun applyWineEnvironmentToVm(
        vm: VirtualMachineEntity,
        profile: DeviceHardwareProfile,
        environmentType: WineEnvironmentType
    ): VirtualMachineEntity {
        val baseOpt = computeOptimalConfig(profile)
        val baseVm = applyOptimalConfigToVm(vm, profile)
        val wineCfg = computeWineEnvironmentConfig(profile, environmentType)
        val allowTurnip = baseOpt.allowAdrenoTurnipControls
        val resolvedGpuAccelMode = if (allowTurnip) {
            "TURNIP_ZINK_DXVK"
        } else {
            when (baseOpt.gpuDriverRoute) {
                UniversalGpuDriverRoute.MALI_IMMORTALIS_SYSTEM_VULKAN_ZINK -> "MALI_VULKAN_ZINK"
                UniversalGpuDriverRoute.SAMSUNG_XCLIPSE_RDNA_NATIVE_VULKAN -> "XCLIPSE_RDNA_VULKAN"
                else -> "VIRGL_LLVMPIPE_SAFE"
            }
        }
        return baseVm.copy(
            osFamily = "Windows",
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            bootloaderMode = "WINE_USER_SPACE",
            gpuAccelMode = resolvedGpuAccelMode,
            enable3dAcceleration = true,
            turnipZinkEnabled = allowTurnip,
            wineEnvironmentType = environmentType.id,
            userspaceExecutionMode = wineCfg.userspaceExecutionMode,
            box64DynarecPreset = wineCfg.box64DynarecPreset,
            fexTsoMode = wineCfg.fexTsoMode,
            ntsyncAndroidEnabled = wineCfg.ntsyncAndroidEnabled,
            wine1123WaylandWin32uSwapchain = wineCfg.wine1123WaylandWin32uSwapchain,
            dxvkPresetMode = wineCfg.dxvkPresetMode,
            vkd3dNonBlockingFencePolling = wineCfg.vkd3dNonBlockingFencePolling,
            adrenoDriverMode = wineCfg.gpuDriverRoute.driverKey,
            tuDebugSysmemEnabled = wineCfg.forceTuDebugSysmem,
            wrapperBlitEnabled = wineCfg.enableWrapperBlit,
            disableSoftwareBcn = wineCfg.disableSoftwareBcnEmulation,
            displayUpscalerMode = wineCfg.displayUpscalerMode,
            guestRenderResolutionScale = wineCfg.guestRenderResolutionScale,
            displayResolution = wineCfg.displayResolution,
            audioLatencyMode = wineCfg.audioLatencyMode,
            aaudioMmapExclusive = wineCfg.aaudioMmapExclusive,
            targetGuestRefreshRateHz = wineCfg.targetGuestRefreshRateHz,
            gameStateUninterruptibleMode = wineCfg.gameStateUninterruptibleMode,
            hardwareMouseCaptureEnabled = wineCfg.hardwareMouseCaptureEnabled,
            hostToGuestClipboardSyncEnabled = wineCfg.hostToGuestClipboardSyncEnabled,
            launcherLowRamMode = wineCfg.launcherLowRamMode,
            sharedBaseThinContainerEnabled = true
        )
    }

    data class AutoConfiguredWineReport(
        val environmentType: WineEnvironmentType,
        val isWineRootfsInstalled: Boolean,
        val wineRootfsPath: String?,
        val activeTranslator: String,
        val gpuDriverRoute: UniversalGpuDriverRoute,
        val thinPrefixPath: String,
        val softwareHubPath: String,
        val statusSummary: String
    )

    fun autoConfigureWineEnvironment(
        context: Context,
        profile: DeviceHardwareProfile,
        environmentType: WineEnvironmentType = WineEnvironmentType.SOFTWARE
    ): AutoConfiguredWineReport {
        val wineCfg = computeWineEnvironmentConfig(profile, environmentType)
        val filesDir = context.filesDir
        val wineRootfs = Box64WineRootfsHelper.findWineRootfs(context)
        val containerId = if (environmentType == WineEnvironmentType.SOFTWARE) 9001 else 9002
        val prefixDir = EngineModeRouter.winePrefixDir(filesDir, containerId).apply { mkdirs() }

        val fakeVm = VirtualMachineEntity(
            id = containerId,
            name = wineCfg.presetTitle,
            osFamily = "Windows",
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "",
            primaryImageName = "Wine Runtime Container",
            primaryImageFormat = "ROOTFS",
            primaryImageSizeBytes = 0L
        )
        val defaultWineConfig = WineContainerConfig.presetFor(
            containerId = fakeVm.id,
            name = wineCfg.presetTitle,
            envType = environmentType,
            profile = profile
        )
        MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
            filesDir = filesDir,
            vm = fakeVm,
            rootfsOrPrefixBaseDir = prefixDir,
            context = context,
            wineConfig = defaultWineConfig
        )

        val nativeLibDir = context.applicationInfo?.nativeLibraryDir.orEmpty()
        val (_, fexInterpOk) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibDir, filesDir, "libFEXInterpreter.so"
        )
        val (_, fexEmuOk) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibDir, filesDir, "libfex_emu.so"
        )
        val box64Bin = nativeLibDir.takeIf { it.isNotBlank() }?.let { File(it, "libbox64.so") }?.takeIf { QemuVirtualizationEngine.isValidElfBinary(it) }
            ?: File(filesDir, "engines/libbox64.so").takeIf { QemuVirtualizationEngine.isValidElfBinary(it) }
            ?: File(filesDir, "engines/libwowbox64.so").takeIf { QemuVirtualizationEngine.isValidElfBinary(it) }
        val activeTrans = when {
            fexInterpOk -> "FEX-Emu (libFEXInterpreter.so)"
            fexEmuOk -> "FEX-Emu (libfex_emu.so)"
            box64Bin != null -> "Box64 Dynarec (${box64Bin.name})"
            else -> "Box64 / FEX Translator Required (Non-QEMU)"
        }

        val isInstalled = wineRootfs != null && Box64WineRootfsHelper.hasRealWineElfBinaries(wineRootfs)
        val summary = if (isInstalled) {
            "${wineCfg.presetTitle} auto-configured! Proton 11 / 10 ready (${wineRootfs.name}), GPU: ${wineCfg.gpuDriverRoute.displayName}, Translator: $activeTrans."
        } else {
            "${wineCfg.presetTitle} thin prefix staged. Download Android Bionic Proton 11 / 10 Runtime Pack to execute Windows binaries."
        }

        return AutoConfiguredWineReport(
            environmentType = environmentType,
            isWineRootfsInstalled = isInstalled,
            wineRootfsPath = wineRootfs?.absolutePath,
            activeTranslator = activeTrans,
            gpuDriverRoute = wineCfg.gpuDriverRoute,
            thinPrefixPath = prefixDir.absolutePath,
            softwareHubPath = File(prefixDir, "drive_c/SnapVM_Software").absolutePath,
            statusSummary = summary
        )
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
    private data class Quint<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}

/**
 * Wine Environment Presets #2:
 * Clear 2-Card Selector for the "New Container / VM" creation flow:
 *   - "Windows Software (Stability & Apps)" (`WineEnvironmentType.SOFTWARE`)
 *   - "PC Games (3D & Max FPS)" (`WineEnvironmentType.GAMING`)
 * Pre-filled by `UniversalAutoConfigEngine` for the detected device.
 */
@Composable
fun WineEnvironmentPresetPickerCards(
    selectedEnvironment: WineEnvironmentType,
    profile: DeviceHardwareProfile,
    onSelectEnvironment: (WineEnvironmentType, WineEnvironmentAutoConfig) -> Unit,
    modifier: Modifier = Modifier,
    wineDownloadState: ManagedVmAssetState? = null,
    isWineRuntimeInstalled: Boolean = false,
    onDownloadAndAutoConfigureWine: ((WineEnvironmentType) -> Unit)? = null
) {
    val softwareCfg = UniversalAutoConfigEngine.computeWineEnvironmentConfig(profile, WineEnvironmentType.SOFTWARE)
    val gamingCfg = UniversalAutoConfigEngine.computeWineEnvironmentConfig(profile, WineEnvironmentType.GAMING)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("wine_environment_2card_picker"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Wine Container Environment (Isolated Thin Prefixes • Shared Proton/Wine Base)",
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xFFE2E8F0),
            fontWeight = FontWeight.Bold
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            WineEnvironmentCard(
                environmentType = WineEnvironmentType.SOFTWARE,
                config = softwareCfg,
                selected = selectedEnvironment == WineEnvironmentType.SOFTWARE,
                onClick = { onSelectEnvironment(WineEnvironmentType.SOFTWARE, softwareCfg) },
                testTag = "wine_env_card_software",
                modifier = Modifier.weight(1f)
            )
            WineEnvironmentCard(
                environmentType = WineEnvironmentType.GAMING,
                config = gamingCfg,
                selected = selectedEnvironment == WineEnvironmentType.GAMING,
                onClick = { onSelectEnvironment(WineEnvironmentType.GAMING, gamingCfg) },
                testTag = "wine_env_card_gaming",
                modifier = Modifier.weight(1f)
            )
        }

        if (onDownloadAndAutoConfigureWine != null) {
            val isDownloading = wineDownloadState?.phase == AssetDownloadPhase.DOWNLOADING ||
                wineDownloadState?.phase == AssetDownloadPhase.VERIFYING_SHA256
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isWineRuntimeInstalled) Color(0xFF0A2A22) else Color(0xFF172033),
                border = BorderStroke(
                    1.dp,
                    if (isWineRuntimeInstalled) Color(0xFF10B981) else Color(0xFF38BDF8)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wine_download_autoconfig_card")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isWineRuntimeInstalled) {
                                    "Android Bionic Proton 11 / 10 Runtime Installed & Ready"
                                } else {
                                    "Android Bionic Proton 11 / 10 Runtime Pack Required (~85 MB)"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = if (isWineRuntimeInstalled) {
                                    "Android Bionic Proton 11 / 10 ELF rootfs verified. Tap to re-tune prefix, C:\\SnapVM_Software, Cyber theme & ${profile.gpuFamily.displayName} rules."
                                } else {
                                    "Downloads official Android Bionic Proton x86_64 (.wcp), extracts into bionic_proton_x86_64, provisions C:\\SnapVM_Software & configures DXVK/Turnip automatically."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }

                    if (isDownloading && wineDownloadState != null) {
                        val pct = (wineDownloadState.progressFraction * 100f).toInt()
                        val mbDone = wineDownloadState.downloadedBytes / (1024f * 1024f)
                        Text(
                            text = if (wineDownloadState.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                                "Verifying & unpacking Proton 11 / 10 rootfs..."
                            } else {
                                "Downloading Proton 11 / 10... $pct% (${String.format("%.1f", mbDone)} MB)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF38BDF8)
                        )
                        LinearProgressIndicator(
                            progress = { wineDownloadState.progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = Color(0xFF38BDF8),
                            trackColor = Color(0xFF1E293B)
                        )
                    } else {
                        Button(
                            onClick = { onDownloadAndAutoConfigureWine(selectedEnvironment) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("download_and_autoconfigure_wine_button")
                        ) {
                            Icon(
                                imageVector = if (isWineRuntimeInstalled) Icons.Default.AutoFixHigh else Icons.Default.CloudDownload,
                                contentDescription = "Download and auto-configure Proton",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isWineRuntimeInstalled) {
                                    "Auto-Configure ${selectedEnvironment.cardHeadline} Container"
                                } else {
                                    "Download Proton 11 / 10 & Auto-Configure Env"
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WineEnvironmentCard(
    environmentType: WineEnvironmentType,
    config: WineEnvironmentAutoConfig,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val isSoftware = environmentType == WineEnvironmentType.SOFTWARE
    val borderColor = when {
        selected && isSoftware -> Color(0xFF38BDF8)
        selected && !isSoftware -> Color(0xFF10B981)
        else -> Color(0xFF334155)
    }
    val containerColor = if (selected) Color(0xFF0F243C) else Color(0xFF0F172A)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
        modifier = modifier
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (isSoftware) Icons.Default.DesktopWindows else Icons.Default.SportsEsports,
                    contentDescription = environmentType.cardHeadline,
                    tint = borderColor,
                    modifier = Modifier.size(20.dp)
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Selected Wine Environment",
                        tint = borderColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = environmentType.cardHeadline,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = environmentType.presetTitle,
                style = MaterialTheme.typography.labelSmall,
                color = borderColor,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                text = if (isSoftware) {
                    "Box64 Safe (STRONGMEM=1) • FEX Strict TSO • Native ${config.displayResolution} (Upscaler OFF) • C:\\SnapVM_Software"
                } else {
                    "${config.userspaceExecutionMode} • DXVK-GPLAsync + VKD3D 3.0b+ • ${config.displayUpscalerMode} (${config.displayResolution}) • AAudio MMAP"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8)
            )

            Text(
                text = "Prefix: ${config.thinPrefixRelativePath}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = Color(0xFF64748B)
            )
        }
    }
}

/**
 * Pass 10 #3: First-Launch & Settings "Device Capability Card" with "Reset to Device Optimal"
 * and "Re-Scan Hardware" controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceCapabilityCard(
    profile: DeviceHardwareProfile,
    optimalConfig: UniversalOptimalConfig,
    onRescanHardware: () -> Unit,
    onResetAllToDeviceOptimal: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF0F172A),
        border = BorderStroke(1.dp, Color(0xFF0284C7)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("device_capability_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = "Detected Host Hardware Profile",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Universal Device Hardware Profiler",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Detected: ${profile.toSummaryHeadline()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF38BDF8),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CapabilityBadgePill("CPU: ${profile.cpuTopology.displayName}")
                CapabilityBadgePill("vCPUs: ${optimalConfig.recommendedVCpuCount} pinned (${optimalConfig.guestVCpuAffinityCores.joinToString(",")})")
                CapabilityBadgePill("Guest RAM: ${optimalConfig.recommendedGuestRamMb} MB (TB ${optimalConfig.recommendedTcgTbSizeMb} MB)")
                CapabilityBadgePill("GPU Driver: ${optimalConfig.gpuDriverRoute.driverKey}")
                CapabilityBadgePill("Upscaler: ${optimalConfig.recommendedUpscalerShader}")
                CapabilityBadgePill("QCOW2 L2: ${optimalConfig.recommendedQcow2L2CacheSize}")
            }

            optimalConfig.kvmUnavailableReasonBadge?.let { reason ->
                Text(
                    text = "Virtualization Routing: $reason",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFBBF24)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onResetAllToDeviceOptimal,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("reset_to_device_optimal_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoFixHigh,
                        contentDescription = "Reset to Device Optimal",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reset to Device Optimal", style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = onRescanHardware,
                    modifier = Modifier.testTag("rescan_hardware_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Re-Scan Hardware",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Re-Scan", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun CapabilityBadgePill(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        color = Color(0xFFE2E8F0),
        modifier = Modifier
            .background(Color(0xFF1E293B), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}
