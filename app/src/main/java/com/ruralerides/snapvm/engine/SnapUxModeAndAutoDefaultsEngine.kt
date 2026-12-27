package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SnapVM Studio Zero-Friction First-60-Seconds UX Engine.
 *
 * Manages:
 *  1. Persisted Simple Mode (Smart Auto Defaults) vs. Pro Mode (Full Raw Flags & Knobs).
 *  2. Hardware-tier auto-tuned profile derivation (Lite / Standard / Ultra) from real
 *     CPU topology, RAM headroom, GPU family, and 4-tier kernel Sync capabilities.
 *  3. 2-Tap Guided Quick-Start recommendations for empty Linux, Wine, and QEMU workspaces.
 */
object SnapUxModeAndAutoDefaultsEngine {

    enum class StudioUxMode(val id: String, val label: String, val subtitle: String) {
        SIMPLE(
            id = "simple",
            label = "Simple Mode (Smart Auto)",
            subtitle = "Auto-tunes CPU cores, GPU driver, Sync tier & safe RAM caps with plain-English badges"
        ),
        PRO(
            id = "pro",
            label = "Pro Mode (All Knobs)",
            subtitle = "Reveals raw Box64/FEX flags, DLL overrides, custom QEMU CLI args, QMP console & shader paths"
        )
    }

    enum class HardwareTier(val label: String, val badgeText: String) {
        LITE("Lite", "Lite • Battery & Low-RAM Safe"),
        STANDARD("Standard", "Standard • Balanced Desktop"),
        ULTRA("Ultra", "Ultra • Flagship Full-Speed")
    }

    enum class WorkspaceEngine {
        LINUX,
        WINE,
        QEMU
    }

    data class SmartAutoDefaultsProfile(
        val hardwareTier: HardwareTier,
        val socLabel: String,
        val gpuLabel: String,
        val syncModeLabel: String,
        val cpuMaskSummary: String,
        val recommendedWineTranslatorPreset: WinePerformanceManager.TranslatorTunePreset,
        val recommendedLinuxDistroId: String,
        val recommendedLinuxDesktopLabel: String,
        val recommendedQemuRamMb: Int,
        val recommendedQemuCores: Int,
        val summaryBadge: String
    )

    data class QuickStartCardSpec(
        val engine: WorkspaceEngine,
        val headline: String,
        val subtitle: String,
        val tierBadge: String,
        val autoSummary: String,
        val primaryCtaLabel: String
    )

    private const val PREFS_NAME = "snap_ux_mode_prefs"
    private const val KEY_UX_MODE = "studio_ux_mode"

    private val _uxMode = MutableStateFlow(StudioUxMode.SIMPLE)
    val uxMode: StateFlow<StudioUxMode> = _uxMode.asStateFlow()

    @Volatile
    private var loadedFromPrefs = false

    fun loadPersistedMode(context: Context): StudioUxMode {
        if (loadedFromPrefs) return _uxMode.value
        val savedId = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_UX_MODE, StudioUxMode.SIMPLE.id)
        }.getOrNull()
        val resolved = StudioUxMode.entries.firstOrNull { it.id == savedId } ?: StudioUxMode.SIMPLE
        _uxMode.value = resolved
        loadedFromPrefs = true
        return resolved
    }

    fun setUxMode(context: Context?, mode: StudioUxMode) {
        _uxMode.value = mode
        loadedFromPrefs = true
        context?.applicationContext
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_UX_MODE, mode.id)
            ?.apply()
    }

    fun isProMode(): Boolean = _uxMode.value == StudioUxMode.PRO

    /**
     * Pure deterministic Smart Auto-Default derivation across Lite / Standard / Ultra devices.
     * Directly unit-testable on JVM without Android framework mocks.
     */
    fun deriveSmartAutoDefaults(
        totalRamMb: Int,
        cpuCoreCount: Int,
        gpuFamily: VulkanCapabilityProber.GpuFamily,
        syncMode: WineSyncAndTopologyEngine.ActiveSyncMode,
        socDisplayName: String = "ARM64 Device",
        cpuMaskSummary: String = if (cpuCoreCount >= 8) "7:1,2,3,4,5,6,7" else "${cpuCoreCount.coerceAtLeast(2)}:0..${(cpuCoreCount - 1).coerceAtLeast(1)}"
    ): SmartAutoDefaultsProfile {
        val tier = when {
            totalRamMb >= 10_000 && cpuCoreCount >= 8 &&
                (gpuFamily == VulkanCapabilityProber.GpuFamily.ADRENO_8XX ||
                    gpuFamily == VulkanCapabilityProber.GpuFamily.ADRENO_7XX ||
                    gpuFamily == VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS ||
                    gpuFamily == VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA) -> HardwareTier.ULTRA
            totalRamMb >= 5_500 && cpuCoreCount >= 6 -> HardwareTier.STANDARD
            else -> HardwareTier.LITE
        }

        val gpuDriverShort = when (gpuFamily) {
            VulkanCapabilityProber.GpuFamily.ADRENO_8XX -> "Adreno 8xx Turnip/OEM"
            VulkanCapabilityProber.GpuFamily.ADRENO_710_720 -> "Adreno 710/720 System Vulkan"
            VulkanCapabilityProber.GpuFamily.ADRENO_7XX -> "Adreno Turnip 25.x"
            VulkanCapabilityProber.GpuFamily.ADRENO_6XX -> "Adreno Turnip Safe"
            VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS -> "Mali System Vulkan"
            VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA -> "Xclipse RDNA Vulkan"
            VulkanCapabilityProber.GpuFamily.POWERVR -> "PowerVR Vulkan Safe"
            VulkanCapabilityProber.GpuFamily.MALEOON -> "Maleoon Vulkan Safe"
            VulkanCapabilityProber.GpuFamily.UNKNOWN -> "Universal Vulkan/GL"
        }

        val winePreset = when (tier) {
            HardwareTier.ULTRA -> WinePerformanceManager.TranslatorTunePreset.TURBO
            HardwareTier.STANDARD -> WinePerformanceManager.TranslatorTunePreset.BALANCED
            HardwareTier.LITE -> WinePerformanceManager.TranslatorTunePreset.SAFE
        }

        val (linuxDistroId, linuxDeLabel) = when (tier) {
            HardwareTier.ULTRA -> "debian" to "Debian 13 XFCE / KDE"
            HardwareTier.STANDARD -> "debian" to "Debian 13 XFCE"
            HardwareTier.LITE -> "alpine" to "Alpine LXQt (Ultra-Light)"
        }

        val qemuRamMb = when (tier) {
            HardwareTier.ULTRA -> ((totalRamMb * 35) / 100).coerceIn(2048, 4096)
            HardwareTier.STANDARD -> ((totalRamMb * 30) / 100).coerceIn(1536, 2560)
            HardwareTier.LITE -> ((totalRamMb * 25) / 100).coerceIn(512, 1024)
        }

        val qemuCores = when (tier) {
            HardwareTier.ULTRA -> (cpuCoreCount - 2).coerceIn(4, 6)
            HardwareTier.STANDARD -> (cpuCoreCount / 2).coerceIn(2, 4)
            HardwareTier.LITE -> 2
        }

        val syncShort = when (syncMode) {
            WineSyncAndTopologyEngine.ActiveSyncMode.NTSYNC -> "NTSYNC"
            WineSyncAndTopologyEngine.ActiveSyncMode.FSYNC -> "FSYNC"
            WineSyncAndTopologyEngine.ActiveSyncMode.ESYNC -> "ESYNC"
            WineSyncAndTopologyEngine.ActiveSyncMode.SERVER -> "Server Sync"
        }

        val cleanSoc = socDisplayName.trim().ifBlank { "ARM64 Device" }
        val badge = "Auto-Tuned for $cleanSoc • $gpuDriverShort • $syncShort"

        return SmartAutoDefaultsProfile(
            hardwareTier = tier,
            socLabel = cleanSoc,
            gpuLabel = gpuDriverShort,
            syncModeLabel = syncShort,
            cpuMaskSummary = cpuMaskSummary,
            recommendedWineTranslatorPreset = winePreset,
            recommendedLinuxDistroId = linuxDistroId,
            recommendedLinuxDesktopLabel = linuxDeLabel,
            recommendedQemuRamMb = qemuRamMb,
            recommendedQemuCores = qemuCores,
            summaryBadge = badge
        )
    }

    /**
     * Live device Smart Auto-Default builder using real procfs/sysfs/Vulkan probes.
     */
    fun resolveForHostDevice(context: Context): SmartAutoDefaultsProfile {
        val mem = SnapResourceFocusEngine.readHostMemoryHeadroom()
        val topo = WineSyncAndTopologyEngine.probeCpuTopology()
        val vk = VulkanCapabilityProber.probeHostCapabilities(context)
        val sync = WineSyncAndTopologyEngine.probeKernelSync()
        val soc = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
        return deriveSmartAutoDefaults(
            totalRamMb = mem.memTotalMb.coerceAtLeast(4096),
            cpuCoreCount = topo.allCores.size.coerceAtLeast(Runtime.getRuntime().availableProcessors()),
            gpuFamily = vk.gpuFamily,
            syncMode = sync.activeMode,
            socDisplayName = soc,
            cpuMaskSummary = topo.wineCpuTopology
        )
    }

    /**
     * Generates a 2-tap Guided Quick-Start card spec for empty Linux, Wine, or QEMU workspaces.
     */
    fun buildQuickStartCard(
        engine: WorkspaceEngine,
        profile: SmartAutoDefaultsProfile
    ): QuickStartCardSpec = when (engine) {
        WorkspaceEngine.LINUX -> QuickStartCardSpec(
            engine = engine,
            headline = "60-Second Linux Desktop Quick Start",
            subtitle = "Zero-config PRoot workstation with hardware-matched ${profile.recommendedLinuxDesktopLabel}, zero-copy Unix X11, and PulseAudio.",
            tierBadge = profile.hardwareTier.badgeText,
            autoSummary = "${profile.recommendedLinuxDesktopLabel} • ${profile.summaryBadge}",
            primaryCtaLabel = "Create ${profile.recommendedLinuxDesktopLabel}"
        )
        WorkspaceEngine.WINE -> QuickStartCardSpec(
            engine = engine,
            headline = "60-Second Windows & PC App Quick Start",
            subtitle = "Auto-tuned Wine/Proton workstation with ${profile.gpuLabel}, ${profile.syncModeLabel}, and ${profile.recommendedWineTranslatorPreset.label}.",
            tierBadge = profile.hardwareTier.badgeText,
            autoSummary = "${profile.recommendedWineTranslatorPreset.label} • CPU ${profile.cpuMaskSummary}",
            primaryCtaLabel = "Launch Smart Windows Container"
        )
        WorkspaceEngine.QEMU -> QuickStartCardSpec(
            engine = engine,
            headline = "60-Second QEMU Virtual Machine Quick Start",
            subtitle = "Pre-tuned QEMU 11.2.0 machine with ${profile.recommendedQemuCores} vCPUs, ${profile.recommendedQemuRamMb} MB safe RAM cap, VirtIO, and SnapUEFI.",
            tierBadge = profile.hardwareTier.badgeText,
            autoSummary = "${profile.recommendedQemuCores} vCPU • ${profile.recommendedQemuRamMb} MB RAM • Anti-BSOD Verified",
            primaryCtaLabel = "Create Auto-Tuned VM"
        )
    }
}
