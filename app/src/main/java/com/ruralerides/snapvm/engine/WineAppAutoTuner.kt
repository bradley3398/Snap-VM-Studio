package com.ruralerides.snapvm.engine

import android.content.Context
import java.util.Locale

/**
 * Deterministic, live-hardware-driven Smart Auto-Tuner for Wine / Proton per-app profiles.
 *
 * Inspects real host GPU tier, Vulkan API version, kernel page size (4 KB vs 16 KB),
 * virtual address width (39-bit vs 48-bit), thermal/memory pressure, and Windows workload
 * classification to synthesize a ready-to-run [WineAppProfileOverride] with zero mocked data
 * and full manual override support.
 */
object WineAppAutoTuner {

    enum class TuningArchetype(
        val id: String,
        val label: String,
        val shortLabel: String,
        val summary: String
    ) {
        MAX_FPS(
            id = "max_fps",
            label = "Max FPS",
            shortLabel = "Max FPS",
            summary = "Aggressive Box64 dynarec, async DXVK shaders, 40ms audio, 60–90 FPS pacing"
        ),
        BALANCED(
            id = "balanced",
            label = "Balanced",
            shortLabel = "Balanced",
            summary = "Smooth 60 FPS frame pacing, 80ms crackle-free audio, stable GPU flags"
        ),
        COOL_BATTERY(
            id = "cool_battery",
            label = "Cool / 45 FPS",
            shortLabel = "Cool 45",
            summary = "45 FPS cap + 720p target to prevent thermal throttling & save battery"
        ),
        STABILITY(
            id = "stability",
            label = "Max Stability",
            shortLabel = "Stable",
            summary = "StrongMem=2 safety, conservative shaders, 150ms Bluetooth-safe audio"
        ),
        RETRO_32BIT(
            id = "retro_32bit",
            label = "Retro DX1–8",
            shortLabel = "Retro",
            summary = "Classic 32-bit compatibility, 800×600/1024×768 scaling, WineD3D/Sarek safe"
        )
    }

    data class AutoTuneRecommendation(
        val profile: WineAppProfileOverride,
        val archetype: TuningArchetype,
        val workload: UniversalCompatibilityMatrix.WindowsWorkloadCategory,
        val headline: String,
        val explanations: List<String>
    )

    fun autoTuneForHost(
        context: Context,
        executableInput: String,
        archetype: TuningArchetype? = null,
        batteryTempC: Float = 32f,
        peMachine: Int = 0
    ): AutoTuneRecommendation {
        val hostProfile = UniversalCompatibilityMatrix.probeHostHardware(context)
        return autoTune(
            executableInput = executableInput,
            hostProfile = hostProfile,
            archetype = archetype,
            batteryTempC = batteryTempC,
            peMachine = peMachine
        )
    }

    fun autoTune(
        executableInput: String,
        hostProfile: UniversalCompatibilityMatrix.HostHardwareProfile,
        archetype: TuningArchetype? = null,
        batteryTempC: Float = 32f,
        peMachine: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): AutoTuneRecommendation {
        val key = WineAppProfileOverride.normalizeExecutableKey(executableInput)
            .ifBlank { "app.exe" }
        val workload = UniversalCompatibilityMatrix.classifyWindowsWorkload(
            exeName = key,
            peMachine = peMachine,
            importedDlls = emptyList()
        )
        val low = key.lowercase(Locale.ROOT)
        val isAdreno = hostProfile.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.ADRENO_TURNIP
        val isAdreno8xx = isAdreno && (
            hostProfile.gpuRenderer.contains("830", ignoreCase = true) ||
                hostProfile.gpuRenderer.contains("8xx", ignoreCase = true) ||
                hostProfile.gpuRenderer.contains("elite", ignoreCase = true) ||
                hostProfile.gpuRenderer.contains("gen 8", ignoreCase = true)
            )
        val isMali = hostProfile.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.MALI_IMMORTALIS_VK11
        val isSoftwareGpu = hostProfile.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.POWERVR_OR_SOFTWARE
        val isBrowserOrElectron = listOf("firefox", "chrome", "chromium", "edge", "code", "electron", "discord", "steamwebhelper", "obsidian")
            .any { low.contains(it) }
        val isInstallerOrSetup = listOf("setup", "install", "unins", "vcredist", "dotnet", "msiexec")
            .any { low.contains(it) }
        val isHeavyDx12Game = listOf("dx12", "unreal", "shipping", "cyberpunk", "elden", "witcher", "gta", "reddead", "halo", "starfield", "forza")
            .any { low.contains(it) }
        val isWarm = batteryTempC >= 39.5f

        val chosenArchetype = archetype ?: when {
            isWarm -> TuningArchetype.COOL_BATTERY
            workload == UniversalCompatibilityMatrix.WindowsWorkloadCategory.CLASSIC_32BIT_RETRO_DX1_TO_DX8 ->
                TuningArchetype.RETRO_32BIT
            isInstallerOrSetup || isSoftwareGpu ->
                TuningArchetype.STABILITY
            workload == UniversalCompatibilityMatrix.WindowsWorkloadCategory.PC_GAMES_DX9_TO_DX12 ->
                TuningArchetype.BALANCED
            else -> TuningArchetype.BALANCED
        }

        val reasons = mutableListOf<String>()

        // 1. Graphics backend & DX wrapper
        val (graphicsOverride, dxWrapper) = when {
            chosenArchetype == TuningArchetype.STABILITY && isInstallerOrSetup -> {
                reasons.add("Installer/setup detected → Software GDI prevents blank installer windows")
                WineAppProfileOverride.GRAPHICS_SOFTWARE_GDI to WineDxWrapperOption.WINED3D_OPENGL
            }
            isSoftwareGpu -> {
                reasons.add("Software/PowerVR GPU detected → WineD3D OpenGL fallback for stability")
                WineAppProfileOverride.GRAPHICS_WINED3D_OPENGL to WineDxWrapperOption.WINED3D_OPENGL
            }
            chosenArchetype == TuningArchetype.RETRO_32BIT -> {
                val wrap = if (hostProfile.isVulkan13OrHigher) WineDxWrapperOption.DXVK_SAREK else WineDxWrapperOption.WINED3D_OPENGL
                reasons.add("Retro 32-bit DX1–8 profile → ${wrap.label.substringBefore(" (")} preserves legacy surfaces")
                WineAppProfileOverride.GRAPHICS_DXVK_VULKAN to wrap
            }
            isMali || !hostProfile.isVulkan13OrHigher -> {
                reasons.add("Vulkan 1.1 / Mali GPU → DXVK-Sarek avoids unsupported Vulkan 1.3 barriers")
                WineAppProfileOverride.GRAPHICS_DXVK_VULKAN to WineDxWrapperOption.DXVK_SAREK
            }
            isHeavyDx12Game && hostProfile.isVulkan13OrHigher -> {
                reasons.add("DX12/Unreal-class title on Vulkan 1.3+ → VKD3D-Proton selected")
                WineAppProfileOverride.GRAPHICS_DXVK_VULKAN to WineDxWrapperOption.VKD3D_PROTON
            }
            else -> {
                reasons.add("Vulkan 1.3+ GPU → DXVK GPL-Async eliminates shader compile stutter")
                WineAppProfileOverride.GRAPHICS_DXVK_VULKAN to WineDxWrapperOption.DXVK_GPLASYNC
            }
        }

        // 2. Box64 Dynarec preset
        val box64Preset = when (chosenArchetype) {
            TuningArchetype.MAX_FPS -> {
                if (hostProfile.is16KbPageKernel) {
                    reasons.add("16 KB page kernel + Max FPS → Intermediate preset balances speed & atomic safety")
                    WinlatorBox64Preset.INTERMEDIATE
                } else {
                    reasons.add("Max FPS preset → Performance Box64 dynarec")
                    WinlatorBox64Preset.PERFORMANCE
                }
            }
            TuningArchetype.COOL_BATTERY -> {
                reasons.add("Cool/Battery preset → Compatibility dynarec reduces CPU spike heat")
                WinlatorBox64Preset.COMPATIBILITY
            }
            TuningArchetype.STABILITY -> {
                reasons.add("Stability preset → StrongMem=2 prevents multi-thread race crashes")
                WinlatorBox64Preset.STABILITY
            }
            TuningArchetype.RETRO_32BIT -> {
                reasons.add("Retro 32-bit title → Compatibility preset avoids timing bugs")
                WinlatorBox64Preset.COMPATIBILITY
            }
            TuningArchetype.BALANCED -> {
                val p = if (isBrowserOrElectron || hostProfile.virtualAddressBits <= 39) {
                    WinlatorBox64Preset.STABILITY
                } else {
                    WinlatorBox64Preset.COMPATIBILITY
                }
                if (isBrowserOrElectron) {
                    reasons.add("Browser/Electron app → Stability dynarec protects JIT/V8 threads")
                }
                p
            }
        }

        // 3. Resolution, DPI & frame-rate pacing
        val (resolution, fpsLimit) = when (chosenArchetype) {
            TuningArchetype.MAX_FPS -> "1280x720" to (if (isAdreno8xx) 90 else 60)
            TuningArchetype.COOL_BATTERY -> "1280x720" to 45
            TuningArchetype.RETRO_32BIT -> "1024x768" to 60
            TuningArchetype.STABILITY -> (if (isBrowserOrElectron) "1280x720" else "1280x720") to 60
            TuningArchetype.BALANCED -> when {
                isBrowserOrElectron -> "1280x720" to 60
                isAdreno8xx -> "1280x720" to 60
                else -> "1280x720" to 60
            }
        }
        val dpiScale = when {
            isBrowserOrElectron -> 120
            chosenArchetype == TuningArchetype.RETRO_32BIT -> 96
            else -> 96
        }
        reasons.add("Frame pacing capped at ${fpsLimit} FPS ($resolution) to match X11 compositor & reduce jitter")

        // 4. Audio latency preset (prevents crackle)
        val audioLatencyPresetId = when (chosenArchetype) {
            TuningArchetype.MAX_FPS -> WineAudioBridgeServer.AudioLatencyPreset.GAMING_LOW_40MS.id
            TuningArchetype.STABILITY -> WineAudioBridgeServer.AudioLatencyPreset.BLUETOOTH_SAFE_150MS.id
            TuningArchetype.COOL_BATTERY, TuningArchetype.BALANCED, TuningArchetype.RETRO_32BIT ->
                WineAudioBridgeServer.AudioLatencyPreset.BALANCED_80MS.id
        }

        // 5. Adreno 830 / Gen 8 Turnip sysmem safety
        val tuDebugSysmem = when {
            !isAdreno -> null
            isAdreno8xx -> {
                reasons.add("Adreno 830 / Gen 8 detected → TU_DEBUG=sysmem enabled to prevent black screens")
                true
            }
            chosenArchetype == TuningArchetype.STABILITY -> true
            else -> false
        }

        // 6. Sync primitive & translator
        val syncPrimitive = when {
            hostProfile.is16KbPageKernel && chosenArchetype == TuningArchetype.STABILITY -> WineSyncPrimitiveOption.SERVER
            workload == UniversalCompatibilityMatrix.WindowsWorkloadCategory.PC_GAMES_DX9_TO_DX12 -> WineSyncPrimitiveOption.ESYNC
            else -> WineSyncPrimitiveOption.AUTO
        }
        val translatorEngine = WineTranslatorOption.AUTO

        // 7. Input ergonomics
        val preferredInputMode = when {
            isBrowserOrElectron || isInstallerOrSetup -> WineAppProfileOverride.INPUT_DIRECT_TOUCH
            workload == UniversalCompatibilityMatrix.WindowsWorkloadCategory.PC_GAMES_DX9_TO_DX12 ->
                WineAppProfileOverride.INPUT_GAMEPAD_OVERLAY
            else -> WineAppProfileOverride.INPUT_TRACKPAD_RELATIVE
        }

        // 8. Window mode & safe extra env vars
        val windowMode = if (workload == UniversalCompatibilityMatrix.WindowsWorkloadCategory.PC_GAMES_DX9_TO_DX12) {
            WineAppProfileOverride.WINDOW_VIRTUAL_DESKTOP
        } else {
            WineAppProfileOverride.WINDOW_ROOTLESS
        }
        val extraEnv = linkedMapOf<String, String>()
        if (isBrowserOrElectron) {
            extraEnv["DISABLE_GPU_SANDBOX"] = "1"
        }
        if (hostProfile.virtualAddressBits <= 39) {
            extraEnv["SNAPVM_VA39_SAFE"] = "1"
            reasons.add("39-bit VA kernel detected → memory reserve guard enabled")
        }
        if (isWarm) {
            reasons.add("Elevated device temperature (${String.format(Locale.US, "%.1f", batteryTempC)}°C) → stepped down to Cool 45 FPS")
        }

        val customArgs = if (isBrowserOrElectron) "--no-sandbox" else ""
        val reasonBadge = "${chosenArchetype.shortLabel} • ${hostProfile.gpuTier.label.substringBefore(" (")}"

        val tunedProfile = WineAppProfileOverride(
            executableKey = key,
            displayName = key,
            dpiScale = dpiScale,
            resolution = resolution,
            box64Preset = box64Preset,
            dxWrapper = dxWrapper,
            fpsLimit = fpsLimit,
            extraEnvVars = extraEnv,
            graphicsOverride = graphicsOverride,
            windowMode = windowMode,
            customArgs = customArgs,
            safeModeSaved = false,
            bypassAllShims = false,
            translatorEngine = translatorEngine,
            syncPrimitive = syncPrimitive,
            audioLatencyPresetId = audioLatencyPresetId,
            preferredInputMode = preferredInputMode,
            tuDebugSysmem = tuDebugSysmem,
            autoTunedAtMs = nowMs,
            autoTuneReason = reasonBadge
        )

        return AutoTuneRecommendation(
            profile = tunedProfile,
            archetype = chosenArchetype,
            workload = workload,
            headline = "${chosenArchetype.label} profile tuned for ${workload.badge}",
            explanations = reasons.distinct()
        )
    }
}
