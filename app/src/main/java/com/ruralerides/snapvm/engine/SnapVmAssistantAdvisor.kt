package com.ruralerides.snapvm.engine

import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipFile

/**
 * 100% offline Smart Assistant intelligence modules for SnapVM Studio:
 * 1. Auto-Tune Presets with transparent before/after config diffs.
 * 2. Real-Time Memory, GPU, Thermal & FPS Bottleneck Advisor (reads real /proc & GPU telemetry).
 * 3. Pre-Launch EXE / MSI / ZIP Compatibility Inspector (pure-Kotlin PE header & import scan).
 * 4. Offline Interactive Live-Log Assistant querying real Wine/Box64 console output.
 */
object SnapVmAssistantAdvisor {

    // -------------------------------------------------------------------------
    // 1. Auto-Tune Presets
    // -------------------------------------------------------------------------

    enum class SmartTunePresetId(
        val title: String,
        val subtitle: String,
        val badge: String,
        val fixAction: SnapVmLocalDoctor.DoctorFixAction
    ) {
        BROWSER_GECKO_SAFE(
            title = "Browser & Gecko Safe",
            subtitle = "39-bit mmap32, WineD3D OpenGL, software WebRender & Firefox AutoConfig",
            badge = "Browsers",
            fixAction = SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_BROWSER_SAFE
        ),
        GAMING_TURNIP_DXVK(
            title = "3D Gaming (Turnip + DXVK)",
            subtitle = "Turnip Vulkan, DXVK-GPLAsync, Box64 Performance, Shader Cache & 60 FPS cap",
            badge = "Gaming",
            fixAction = SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_GAMING_TURNIP
        ),
        DESKTOP_OPENGL_SAFE(
            title = "Max Compatibility (OpenGL)",
            subtitle = "WineD3D OpenGL, Box64 Stability, GStreamer guard & crash dialog suppression",
            badge = "Desktop / Office",
            fixAction = SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_OPENGL_SAFE
        ),
        LOW_RAM_39BIT_GUARD(
            title = "Low-RAM 39-Bit Guard",
            subtitle = "720p framebuffer, 2 GB VRAM cap, BOX64_MMAP32=1 & 45 FPS pacing",
            badge = "Low Memory",
            fixAction = SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_LOW_RAM_39BIT
        )
    }

    data class ConfigDiffEntry(
        val key: String,
        val currentValue: String,
        val targetValue: String
    ) {
        val isChanged: Boolean get() = !currentValue.equals(targetValue, ignoreCase = true)
    }

    data class SmartTunePresetPreview(
        val id: SmartTunePresetId,
        val diffs: List<ConfigDiffEntry>,
        val isAlreadyActive: Boolean,
        val warningNote: String? = null
    )

    fun transformConfigForPreset(
        config: WineContainerConfig,
        presetId: SmartTunePresetId
    ): WineContainerConfig {
        val env = LinkedHashMap(config.customEnvVars)
        val dlls = LinkedHashMap(config.customDllOverrides)
        return when (presetId) {
            SmartTunePresetId.BROWSER_GECKO_SAFE -> {
                env["BOX64_MMAP32"] = "1"
                env["BOX64_DYNAREC_STRONGMEM"] = "1"
                env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    env["WINEDLLOVERRIDES"],
                    "${WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES};${WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES}"
                )
                dlls["mfplat"] = "d"
                dlls["mfreadwrite"] = "d"
                dlls["winegstreamer"] = "d"
                config.copy(
                    dxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
                    d3dRendererBackend = "gl",
                    box64Preset = WinlatorBox64Preset.COMPATIBILITY,
                    box64Mmap32 = true,
                    chromium39BitSafeMode = true,
                    autoBrowserCompatShimsEnabled = true,
                    suppressCrashDialog = true,
                    fpsLimit = 60,
                    customEnvVars = env,
                    customDllOverrides = dlls
                )
            }

            SmartTunePresetId.GAMING_TURNIP_DXVK -> {
                env["WINE_LARGE_ADDRESS_AWARE"] = "1"
                config.copy(
                    graphicsDriver = WineGraphicsDriverOption.TURNIP_ADRENO,
                    dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                    d3dRendererBackend = "vulkan",
                    box64Preset = WinlatorBox64Preset.PERFORMANCE,
                    csmtEnabled = true,
                    dxvkAsyncEnabled = true,
                    dxvkStateCacheEnabled = true,
                    mesaShaderCacheEnabled = true,
                    gamingModeEnabled = true,
                    fpsLimit = 60,
                    suppressCrashDialog = true,
                    customEnvVars = env
                )
            }

            SmartTunePresetId.DESKTOP_OPENGL_SAFE -> {
                env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    env["WINEDLLOVERRIDES"],
                    "${WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES};${WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES}"
                )
                dlls["mfplat"] = "d"
                dlls["mfreadwrite"] = "d"
                dlls["winegstreamer"] = "d"
                config.copy(
                    dxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
                    d3dRendererBackend = "gl",
                    box64Preset = WinlatorBox64Preset.STABILITY,
                    csmtEnabled = true,
                    productivityCompatFixesEnabled = true,
                    suppressCrashDialog = true,
                    customEnvVars = env,
                    customDllOverrides = dlls
                )
            }

            SmartTunePresetId.LOW_RAM_39BIT_GUARD -> {
                env["BOX64_MMAP32"] = "1"
                env["BOX64_DYNAREC_STRONGMEM"] = "1"
                config.copy(
                    screenSize = "1280x720",
                    videoMemorySizeMb = 2048,
                    box64Preset = WinlatorBox64Preset.COMPATIBILITY,
                    box64Mmap32 = true,
                    chromium39BitSafeMode = true,
                    fpsLimit = 45,
                    suppressCrashDialog = true,
                    customEnvVars = env
                )
            }
        }
    }

    fun evaluatePresets(
        config: WineContainerConfig,
        gpuTier: WineEngineFutureGuard.VerifiedGpuTier? = null
    ): List<SmartTunePresetPreview> {
        return SmartTunePresetId.entries.map { presetId ->
            val target = transformConfigForPreset(config, presetId)
            val diffs = buildList {
                add(ConfigDiffEntry("DX Wrapper", config.dxWrapper.id, target.dxWrapper.id))
                add(ConfigDiffEntry("Box64 Preset", config.box64Preset.label, target.box64Preset.label))
                add(ConfigDiffEntry("BOX64_MMAP32", if (config.box64Mmap32 || config.customEnvVars["BOX64_MMAP32"] == "1") "ON" else "OFF", if (target.box64Mmap32 || target.customEnvVars["BOX64_MMAP32"] == "1") "ON" else "OFF"))
                add(ConfigDiffEntry("Resolution", config.screenSize, target.screenSize))
                add(ConfigDiffEntry("VRAM Cap", "${config.videoMemorySizeMb} MB", "${target.videoMemorySizeMb} MB"))
                add(ConfigDiffEntry("FPS Limit", if (config.fpsLimit == 0) "Unlimited" else "${config.fpsLimit} FPS", if (target.fpsLimit == 0) "Unlimited" else "${target.fpsLimit} FPS"))
                add(ConfigDiffEntry("Shader Cache", if (config.dxvkStateCacheEnabled && config.mesaShaderCacheEnabled) "ON" else "OFF", if (target.dxvkStateCacheEnabled && target.mesaShaderCacheEnabled) "ON" else "OFF"))
            }
            val changed = diffs.any { it.isChanged }
            val warning = if (presetId == SmartTunePresetId.GAMING_TURNIP_DXVK &&
                (gpuTier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                    gpuTier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL)
            ) {
                "Vulkan ICD is currently inactive (${gpuTier.chipLabel}); Turnip/DXVK requires an active Vulkan ICD."
            } else {
                null
            }
            SmartTunePresetPreview(
                id = presetId,
                diffs = diffs,
                isAlreadyActive = !changed,
                warningNote = warning
            )
        }
    }

    fun applyPreset(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        presetId: SmartTunePresetId
    ): SnapVmLocalDoctor.LocalDoctorFixResult {
        val updated = transformConfigForPreset(config, presetId)
        runCatching { WineContainerConfigStore.save(filesDir, updated) }
        var dirs = emptyList<File>()
        var userJs = emptyList<File>()
        if (presetId == SmartTunePresetId.BROWSER_GECKO_SAFE || presetId == SmartTunePresetId.LOW_RAM_39BIT_GUARD) {
            val written = ExePreflightAutoDetector.writeFirefoxAutoConfigAndUserJs(prefixDir)
            dirs = written.first
            userJs = written.second
        }
        if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            SnapVmLocalDoctor.writeShowCrashDialogZero(prefixDir)
        }
        return SnapVmLocalDoctor.LocalDoctorFixResult(
            success = true,
            updatedConfig = updated,
            autoConfigDirsWritten = dirs,
            userJsFilesUpdated = userJs,
            summary = "Applied '${presetId.title}' preset to container #${config.containerId}."
        )
    }

    // -------------------------------------------------------------------------
    // 2. Real-Time Memory, GPU, Thermal & FPS Bottleneck Advisor
    // -------------------------------------------------------------------------

    enum class PressureSeverity {
        OPTIMAL,
        ELEVATED,
        CRITICAL
    }

    data class BottleneckAdvisory(
        val id: String,
        val category: String,
        val severity: PressureSeverity,
        val title: String,
        val metricValue: String,
        val recommendation: String,
        val fixAction: SnapVmLocalDoctor.DoctorFixAction? = null
    )

    data class BottleneckReport(
        val primaryBottleneck: String,
        val memoryUsedPercent: Int,
        val hostFreeRamMb: Int,
        val guestRssMb: Int,
        val cpuLoadPercent: Int,
        val gpuBusyPercent: Int?,
        val deviceTempC: Float,
        val gpuTierLabel: String,
        val advisories: List<BottleneckAdvisory>
    )

    fun analyzeBottlenecks(
        hostSpecs: HostSystemSpecs,
        telemetry: ProcessTelemetrySnapshot,
        liveGpu: LiveGpuTelemetrySnapshot,
        config: WineContainerConfig?,
        gpuTier: WineEngineFutureGuard.VerifiedGpuTier? = null,
        recentLogs: List<String> = emptyList()
    ): BottleneckReport {
        val totalRam = hostSpecs.totalRamMb.coerceAtLeast(1)
        val availRam = hostSpecs.availableRamMb.coerceAtLeast(0)
        val usedRamPct = (((totalRam - availRam).toFloat() / totalRam.toFloat()) * 100f)
            .toInt().coerceIn(0, 100)
        val tempC = liveGpu.batteryTempC?.takeIf { it > 0f } ?: hostSpecs.batteryTempC
        val cpuPct = telemetry.cpuPercent.toInt().coerceIn(0, 100)
        val gpuBusy = liveGpu.gpuBusyPercent
        val tierLabel = gpuTier?.chipLabel ?: config?.graphicsDriver?.label ?: "Host GPU"

        val advisories = mutableListOf<BottleneckAdvisory>()

        // 1. Memory & 39-Bit Address Space Pressure
        val hasMmap32 = config?.let { it.box64Mmap32 || it.customEnvVars["BOX64_MMAP32"] == "1" } == true
        when {
            usedRamPct >= 82 || availRam in 1..1100 -> advisories += BottleneckAdvisory(
                id = "ram_critical",
                category = "Memory",
                severity = PressureSeverity.CRITICAL,
                title = "High Android RAM Pressure",
                metricValue = "$usedRamPct% used (${availRam} MB free)",
                recommendation = "Android LMKD may kill Wine/Box64 (exit 137). Apply Low-RAM 39-Bit Guard to cap VRAM and force BOX64_MMAP32=1.",
                fixAction = SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_LOW_RAM_39BIT
            )
            !hasMmap32 && config != null -> advisories += BottleneckAdvisory(
                id = "ram_39bit_guard",
                category = "Memory",
                severity = PressureSeverity.ELEVATED,
                title = "39-Bit Virtual Address Guard Off",
                metricValue = "Guest RSS ${telemetry.ramRssMb} MB",
                recommendation = "Enabling BOX64_MMAP32=1 prevents 64-bit browsers and JIT engines from mapping above Android's 39-bit ceiling.",
                fixAction = SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD
            )
            else -> advisories += BottleneckAdvisory(
                id = "ram_optimal",
                category = "Memory",
                severity = PressureSeverity.OPTIMAL,
                title = "Memory Headroom Healthy",
                metricValue = "$usedRamPct% used (${availRam} MB free)",
                recommendation = "BOX64_MMAP32 and host memory headroom look solid for Wine/Box64 workloads."
            )
        }

        // 2. GPU / Vulkan / Resolution Bottleneck
        val isHighRes = config?.screenSize?.let { sz ->
            val w = sz.substringBefore('x').toIntOrNull() ?: 1280
            w >= 1600
        } == true
        val wantsDxvk = config?.dxWrapper in setOf(
            WineDxWrapperOption.DXVK_GPLASYNC,
            WineDxWrapperOption.DXVK_SAREK,
            WineDxWrapperOption.DXVK_STANDARD,
            WineDxWrapperOption.VKD3D_PROTON
        )
        when {
            wantsDxvk && (gpuTier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                gpuTier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL) -> advisories += BottleneckAdvisory(
                id = "gpu_vulkan_inactive",
                category = "GPU",
                severity = PressureSeverity.CRITICAL,
                title = "Vulkan ICD Inactive for DXVK",
                metricValue = tierLabel,
                recommendation = "DXVK requires Vulkan ICD. Switch cleanly to WineD3D OpenGL to prevent Direct3D startup crashes.",
                fixAction = SnapVmLocalDoctor.DoctorFixAction.SWITCH_TO_WINED3D_OPENGL
            )
            (gpuBusy != null && gpuBusy >= 88) || isHighRes -> advisories += BottleneckAdvisory(
                id = "gpu_fillrate",
                category = "GPU",
                severity = PressureSeverity.ELEVATED,
                title = "High Resolution / GPU Load",
                metricValue = buildString {
                    append(config?.screenSize ?: "1280x720")
                    if (gpuBusy != null) append(" • $gpuBusy% load")
                },
                recommendation = "Dropping X11 resolution to 1280×720 significantly boosts frame rate and cuts GPU shader load.",
                fixAction = SnapVmLocalDoctor.DoctorFixAction.LOWER_RESOLUTION_720P
            )
            config != null && (!config.dxvkStateCacheEnabled || !config.mesaShaderCacheEnabled) -> advisories += BottleneckAdvisory(
                id = "gpu_shader_cache",
                category = "GPU",
                severity = PressureSeverity.ELEVATED,
                title = "Shader Compilation Stutter Risk",
                metricValue = "Cache disabled",
                recommendation = "Enable DXVK State Cache and Mesa Shader Cache to eliminate repeat shader-compile hitches.",
                fixAction = SnapVmLocalDoctor.DoctorFixAction.ENABLE_DXVK_ASYNC_AND_CACHE
            )
            else -> advisories += BottleneckAdvisory(
                id = "gpu_optimal",
                category = "GPU",
                severity = PressureSeverity.OPTIMAL,
                title = "GPU Pipeline Balanced",
                metricValue = gpuBusy?.let { "$tierLabel • $it%" } ?: tierLabel,
                recommendation = "Shader caching and active renderer tier are cleanly aligned."
            )
        }

        // 3. Thermal & FPS Pacing Bottleneck
        val recentLowFps = recentLogs.lastOrNull {
            it.contains("fps=", ignoreCase = true) || it.contains("fps:", ignoreCase = true)
        }
        when {
            tempC >= 43.0f || hostSpecs.thermalStatusCode >= 3 -> advisories += BottleneckAdvisory(
                id = "thermal_throttle",
                category = "Thermal / FPS",
                severity = PressureSeverity.CRITICAL,
                title = "Thermal Throttling Detected",
                metricValue = "${"%.1f".format(Locale.US, tempC)}°C (${hostSpecs.thermalStatusLabel})",
                recommendation = "SoC clocks are throttling. Cap frame rate to 30 FPS to stabilize frame times and lower heat.",
                fixAction = SnapVmLocalDoctor.DoctorFixAction.CAP_FPS_30_THERMAL
            )
            config != null && config.fpsLimit == 0 && (cpuPct >= 75 || tempC >= 39.0f) -> advisories += BottleneckAdvisory(
                id = "fps_uncapped",
                category = "Thermal / FPS",
                severity = PressureSeverity.ELEVATED,
                title = "Uncapped Frame Rate Raising CPU/Heat",
                metricValue = "CPU $cpuPct% • ${if (tempC > 0f) "${"%.1f".format(Locale.US, tempC)}°C" else "Unlimited"}",
                recommendation = "Cap FPS at 60 to prevent Box64 from saturating big cores unnecessarily.",
                fixAction = SnapVmLocalDoctor.DoctorFixAction.CAP_FPS_60
            )
            else -> advisories += BottleneckAdvisory(
                id = "thermal_optimal",
                category = "Thermal / FPS",
                severity = PressureSeverity.OPTIMAL,
                title = "CPU & Thermal Headroom Normal",
                metricValue = buildString {
                    append("CPU $cpuPct%")
                    if (tempC > 0f) append(" • ${"%.1f".format(Locale.US, tempC)}°C")
                    if (!recentLowFps.isNullOrBlank()) append(" • Live FPS tracked")
                },
                recommendation = "Thermals and frame pacing are within healthy limits."
            )
        }

        val topCritical = advisories.firstOrNull { it.severity == PressureSeverity.CRITICAL }
        val topElevated = advisories.firstOrNull { it.severity == PressureSeverity.ELEVATED }
        val primaryBottleneck = when {
            topCritical != null -> "${topCritical.category}: ${topCritical.title}"
            topElevated != null -> "${topElevated.category}: ${topElevated.title}"
            else -> "No active bottlenecks detected"
        }

        return BottleneckReport(
            primaryBottleneck = primaryBottleneck,
            memoryUsedPercent = usedRamPct,
            hostFreeRamMb = availRam,
            guestRssMb = telemetry.ramRssMb,
            cpuLoadPercent = cpuPct,
            gpuBusyPercent = gpuBusy,
            deviceTempC = tempC,
            gpuTierLabel = tierLabel,
            advisories = advisories
        )
    }

    // -------------------------------------------------------------------------
    // 3. Pre-Launch EXE / MSI / ZIP Compatibility Inspector
    // -------------------------------------------------------------------------

    enum class CompatibilityVerdict(val label: String) {
        READY("Ready to Launch"),
        NEEDS_PREP("Needs Quick Prep"),
        BLOCKED("Blocked (Incompatible)")
    }

    data class ExeCompatibilityReport(
        val fileName: String,
        val hostPath: String,
        val fileSizeBytes: Long,
        val peMachineHex: String,
        val archLabel: String,
        val isBlockedArm64: Boolean,
        val isZipArchive: Boolean,
        val zipNestedExecutables: List<String>,
        val framework: WinePeFramework,
        val verdict: CompatibilityVerdict,
        val importedDllCount: Int,
        val missingDlls: List<String>,
        val notes: List<String>,
        val recommendedFixes: List<SnapVmLocalDoctor.DoctorFixAction>
    )

    fun discoverContainerExecutables(prefixDir: File): List<File> {
        val driveC = File(prefixDir, "drive_c")
        if (!driveC.isDirectory) return emptyList()
        val roots = listOf(
            File(driveC, "SnapVM_Apps"),
            File(driveC, "Program Files"),
            File(driveC, "Program Files (x86)")
        )
        val found = mutableListOf<File>()
        val skipNames = setOf(
            "uninstall.exe", "unins000.exe", "crashreporter.exe", "maintenanceservice.exe",
            "updater.exe", "pingsender.exe", "minidump-analyzer.exe", "plugin-container.exe"
        )
        roots.forEach { root ->
            if (!root.isDirectory || Files.isSymbolicLink(root.toPath())) return@forEach
            root.walkTopDown()
                .maxDepth(4)
                .onEnter { !Files.isSymbolicLink(it.toPath()) }
                .forEach { file ->
                    if (Files.isSymbolicLink(file.toPath()) || !file.isFile) return@forEach
                    val low = file.name.lowercase(Locale.ROOT)
                    if ((low.endsWith(".exe") || low.endsWith(".msi") || low.endsWith(".zip")) && low !in skipNames) {
                        found += file
                    }
                }
        }
        return found.sortedBy { it.name.lowercase(Locale.ROOT) }.take(40)
    }

    fun inspectExecutable(
        file: File,
        prefixDir: File,
        config: WineContainerConfig? = null,
        wineRootfs: File? = null
    ): ExeCompatibilityReport {
        val lowName = file.name.lowercase(Locale.ROOT)

        // ZIP archive inspection: never pass .zip directly to Wine
        if (lowName.endsWith(".zip")) {
            val nested = runCatching {
                ZipFile(file).use { zf ->
                    zf.entries().asSequence()
                        .map { it.name }
                        .filter { it.endsWith(".exe", true) || it.endsWith(".msi", true) }
                        .take(12)
                        .toList()
                }
            }.getOrDefault(emptyList())
            val notes = buildList {
                add("ZIP archives cannot be launched directly by Wine — SnapVM extracts them automatically when launched from the Start Menu or Catalog.")
                if (nested.isEmpty()) {
                    add("No .exe or .msi files were found inside this ZIP archive.")
                } else {
                    add("Detected ${nested.size} Windows executable(s) inside archive: ${nested.take(3).joinToString(", ")}.")
                }
            }
            return ExeCompatibilityReport(
                fileName = file.name,
                hostPath = file.absolutePath,
                fileSizeBytes = file.length(),
                peMachineHex = "ZIP",
                archLabel = "ZIP Archive",
                isBlockedArm64 = false,
                isZipArchive = true,
                zipNestedExecutables = nested,
                framework = WinePeFramework.WIN32,
                verdict = if (nested.isNotEmpty()) CompatibilityVerdict.NEEDS_PREP else CompatibilityVerdict.BLOCKED,
                importedDllCount = 0,
                missingDlls = emptyList(),
                notes = notes,
                recommendedFixes = emptyList()
            )
        }

        // MSI installer inspection
        if (lowName.endsWith(".msi")) {
            return ExeCompatibilityReport(
                fileName = file.name,
                hostPath = file.absolutePath,
                fileSizeBytes = file.length(),
                peMachineHex = "MSI",
                archLabel = "Windows Installer (.msi)",
                isBlockedArm64 = false,
                isZipArchive = false,
                zipNestedExecutables = emptyList(),
                framework = WinePeFramework.INSTALLER,
                verdict = CompatibilityVerdict.READY,
                importedDllCount = 0,
                missingDlls = emptyList(),
                notes = listOf("Windows MSI packages launch via msiexec.exe /i inside the active Wine container."),
                recommendedFixes = emptyList()
            )
        }

        val peMachine = WinePePreFlightScanner.inspectPeMachineHeader(file)
        val peHex = peMachine?.let { "0x${it.toString(16).uppercase(Locale.ROOT).padStart(4, '0')}" } ?: "N/A"
        val isArm64 = peMachine == WineEngineFutureGuard.PE_MACHINE_ARM64
        val archLabel = when (peMachine) {
            WineEngineFutureGuard.PE_MACHINE_AMD64 -> "x64 (AMD64)"
            WineEngineFutureGuard.PE_MACHINE_I386 -> "x86 (32-bit WoW64)"
            WineEngineFutureGuard.PE_MACHINE_ARM64 -> "ARM64 Windows (Unsupported)"
            else -> "Unknown Binary"
        }

        if (isArm64) {
            return ExeCompatibilityReport(
                fileName = file.name,
                hostPath = file.absolutePath,
                fileSizeBytes = file.length(),
                peMachineHex = peHex,
                archLabel = archLabel,
                isBlockedArm64 = true,
                isZipArchive = false,
                zipNestedExecutables = emptyList(),
                framework = WinePeFramework.WIN32,
                verdict = CompatibilityVerdict.BLOCKED,
                importedDllCount = 0,
                missingDlls = emptyList(),
                notes = listOf("Wrong CPU Architecture: ARM64 Windows apps (PE 0xAA64) cannot run under x64 Wine/Box64. Download the x64 or x86 Windows build instead."),
                recommendedFixes = emptyList()
            )
        }

        val scan = WinePePreFlightScanner.scanSafely(
            guestCommand = file.absolutePath,
            prefixDir = prefixDir,
            wineRootfs = wineRootfs,
            currentDxWrapper = config?.dxWrapper
        )
        val isGecko = ExePreflightAutoDetector.isGeckoBrowserLaunch(file.name, file, scan)
        val framework = if (isGecko) WinePeFramework.GECKO else scan.framework

        val notes = mutableListOf<String>()
        val fixes = mutableListOf<SnapVmLocalDoctor.DoctorFixAction>()

        if (!scan.isValidPe && peMachine == null) {
            notes += "File does not contain a standard Windows MZ/PE header."
        }
        if (isGecko) {
            notes += "Mozilla Gecko browser detected. SnapVM will auto-inject sandbox-disable env vars and software WebRender."
            if (peMachine == WineEngineFutureGuard.PE_MACHINE_AMD64) {
                val hasMmap32 = config?.let { it.box64Mmap32 || it.customEnvVars["BOX64_MMAP32"] == "1" } == true
                if (!hasMmap32) {
                    notes += "64-bit Gecko browser on Android 39-bit VA: enable BOX64_MMAP32=1 + low-memory snapvm.cfg to avoid exit 137."
                    fixes += SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD
                } else {
                    notes += "39-bit memory guard (BOX64_MMAP32=1) is already active."
                }
            } else {
                notes += "32-bit x86 Gecko build detected — optimal for Android's 39-bit address space."
            }
            fixes += SnapVmLocalDoctor.DoctorFixAction.WRITE_GECKO_AUTOCONFIG
        }
        if (framework == WinePeFramework.ELECTRON) {
            notes += "Electron/Chromium runtime detected. Enable BOX64_MMAP32=1 and GStreamer guard for smooth startup."
            fixes += SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD
            fixes += SnapVmLocalDoctor.DoctorFixAction.DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL
        }
        if (scan.isDotNetMissingMono) {
            notes += "Imports .NET CLR (mscoree.dll) and Wine Mono is not yet detected in this prefix."
            fixes += SnapVmLocalDoctor.DoctorFixAction.INSTALL_WINE_MONO
        }
        if (scan.missingDlls.isNotEmpty()) {
            notes += "Missing ${scan.missingDlls.size} imported DLL(s): ${scan.missingDlls.take(4).joinToString(", ")}."
            if (scan.missingDlls.any { it.startsWith("vcruntime", true) || it.startsWith("msvcp", true) || it.startsWith("api-ms-win-crt", true) }) {
                fixes += SnapVmLocalDoctor.DoctorFixAction.INSTALL_VCPP_X64
            }
        }
        if (scan.recommendDxvkForUnity) {
            notes += "Unity engine detected: DXVK-GPLAsync + Shader Cache gives best 3D frame pacing when Vulkan ICD is active."
            fixes += SnapVmLocalDoctor.DoctorFixAction.ENABLE_DXVK_ASYNC_AND_CACHE
        }
        runCatching { AutoRecipeSynthesizer.synthesizeForExecutable(file, prefixDir) }.getOrNull()?.let { recipe ->
            notes += "Auto-Recipe: ${recipe.detectedEngine} • Score ${recipe.compatibilityScore}/100 • Route ${recipe.recommendedD3dRoute}."
        }
        if (notes.isEmpty()) {
            notes += "PE header, architecture ($archLabel), and imported DLL dependencies passed pre-launch checks."
        }

        val distinctFixes = fixes.distinct()
        val verdict = when {
            !scan.isValidPe && peMachine == null -> CompatibilityVerdict.BLOCKED
            scan.missingDlls.isNotEmpty() || scan.isDotNetMissingMono || distinctFixes.isNotEmpty() ->
                CompatibilityVerdict.NEEDS_PREP
            else -> CompatibilityVerdict.READY
        }

        return ExeCompatibilityReport(
            fileName = file.name,
            hostPath = file.absolutePath,
            fileSizeBytes = file.length(),
            peMachineHex = peHex,
            archLabel = archLabel,
            isBlockedArm64 = false,
            isZipArchive = false,
            zipNestedExecutables = emptyList(),
            framework = framework,
            verdict = verdict,
            importedDllCount = scan.importedDlls.size,
            missingDlls = scan.missingDlls,
            notes = notes,
            recommendedFixes = distinctFixes
        )
    }

    // -------------------------------------------------------------------------
    // 4. Offline Interactive Live-Log Assistant
    // -------------------------------------------------------------------------

    data class AssistantChatMessage(
        val id: String,
        val isUser: Boolean,
        val timestampMs: Long = System.currentTimeMillis(),
        val headline: String,
        val body: String,
        val matchedLogSnippets: List<String> = emptyList(),
        val actions: List<SnapVmLocalDoctor.DoctorFixAction> = emptyList()
    )

    val QUICK_PROMPTS: List<String> = listOf(
        "Why did my last app crash?",
        "Scan live logs for errors & DLLs",
        "Check 39-bit memory & Firefox stability",
        "Audit GPU, Vulkan & FPS bottlenecks",
        "Recommend best Auto-Tune preset"
    )

    fun answerLiveQuery(
        query: String,
        logLines: List<String>,
        config: WineContainerConfig?,
        healthReport: SnapVmLocalDoctor.ContainerHealthReport?,
        bottleneckReport: BottleneckReport?,
        lastCrash: SafeModeCrashPrompt?,
        containerName: String
    ): AssistantChatMessage {
        val low = query.lowercase(Locale.ROOT).trim()
        val id = "msg_${System.currentTimeMillis()}_${query.hashCode()}"

        val errLines = logLines.filter { line ->
            val l = line.lowercase(Locale.ROOT)
            l.contains("err:") ||
                l.contains("map_fixed_area") ||
                l.contains("try_map_free_area") ||
                l.contains("winegstreamer") ||
                l.contains("vkcreate") ||
                l.contains("icd=none") ||
                l.contains("exit code") ||
                l.contains("fail")
        }.takeLast(6)

        // Intent 1: Crash analysis / exit codes
        if (low.contains("crash") || low.contains("exit") || low.contains("137") || low.contains("code 53") || low.contains("code 84") || low.contains("why")) {
            val diag = if (lastCrash != null) {
                SnapVmLocalDoctor.diagnoseAppCrash(
                    exeName = lastCrash.exeName,
                    exitCode = lastCrash.exitCode,
                    logLines = logLines + listOfNotNull(lastCrash.diagnosis?.lastErrLine),
                    missingDllName = lastCrash.diagnosis?.missingDllName
                )
            } else {
                // Probe live logs even if no active banner is shown
                val inferredCode = when {
                    logLines.any { it.contains("map_fixed_area", true) || it.contains("try_map_free_area", true) } -> 137
                    logLines.any { it.contains("exit code 84", true) || it.contains("code 84", true) } -> 84
                    logLines.any { it.contains("import_dll", true) } -> 53
                    else -> 1
                }
                SnapVmLocalDoctor.diagnoseAppCrash(
                    exeName = containerName,
                    exitCode = inferredCode,
                    logLines = logLines
                )
            }

            if (diag != null) {
                return AssistantChatMessage(
                    id = id,
                    isUser = false,
                    headline = diag.title,
                    body = diag.summary,
                    matchedLogSnippets = listOfNotNull(diag.matchedLogLine) + errLines.takeLast(2),
                    actions = listOfNotNull(diag.fixAction, diag.secondaryFixAction).distinct()
                )
            }

            if (lastCrash != null) {
                return AssistantChatMessage(
                    id = id,
                    isUser = false,
                    headline = "Last Exit: ${lastCrash.exeName} (code ${lastCrash.exitCode})",
                    body = lastCrash.diagnosis?.message ?: lastCrash.customMessage ?: "Process exited with code ${lastCrash.exitCode}.",
                    matchedLogSnippets = listOfNotNull(lastCrash.diagnosis?.lastErrLine) + errLines.takeLast(2),
                    actions = listOf(
                        SnapVmLocalDoctor.DoctorFixAction.SWITCH_TO_WINED3D_OPENGL,
                        SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD
                    )
                )
            }

            return AssistantChatMessage(
                id = id,
                isUser = false,
                headline = "No Fatal Crash Signature in Current Log",
                body = if (errLines.isEmpty()) {
                    "Scanned ${logLines.size} live log lines for '$containerName' with zero fatal crash signatures. Run a Container Health Check or launch your app in the Viewer to capture live stderr."
                } else {
                    "Found ${errLines.size} non-fatal warning/error line(s) in the live log buffer (shown below)."
                },
                matchedLogSnippets = errLines.takeLast(4),
                actions = healthReport?.repairableActions?.take(2).orEmpty()
            )
        }

        fun hasWord(token: String): Boolean =
            Regex("\\b${Regex.escape(token)}\\b").containsMatchIn(low)

        // Intent 2: Missing DLL / VC++ / Mono scan
        if (hasWord("dll") || low.contains("vc++") || hasWord("mono") || low.contains(".net") || low.contains("import")) {
            val missingDll = SnapVmLocalDoctor.extractMissingDllFromLogs(logLines)
            val dllLines = logLines.filter { it.contains(".dll", ignoreCase = true) && (it.contains("err:", true) || it.contains("not found", true)) }.takeLast(4)
            return if (missingDll != null) {
                val isMono = missingDll.equals("mscoree.dll", ignoreCase = true)
                AssistantChatMessage(
                    id = id,
                    isUser = false,
                    headline = "Missing DLL Detected: $missingDll",
                    body = if (isMono) {
                        "Live Wine logs report missing .NET runtime ($missingDll). Install Wine Mono below."
                    } else {
                        "Live Wine logs show '$missingDll' could not be loaded. Installing Visual C++ 2015–2022 x64 resolves most modern CRT/VCRUNTIME dependencies."
                    },
                    matchedLogSnippets = dllLines,
                    actions = listOf(
                        if (isMono) SnapVmLocalDoctor.DoctorFixAction.INSTALL_WINE_MONO else SnapVmLocalDoctor.DoctorFixAction.INSTALL_VCPP_X64
                    )
                )
            } else {
                AssistantChatMessage(
                    id = id,
                    isUser = false,
                    headline = "No Missing DLL Errors in Live Logs",
                    body = "Scanned ${logLines.size} log lines and found no unresolved import_dll errors. You can also inspect any .exe directly in the Inspector tab before launching.",
                    matchedLogSnippets = dllLines,
                    actions = listOf(SnapVmLocalDoctor.DoctorFixAction.INSTALL_VCPP_X64)
                )
            }
        }

        // Intent 3: Memory, 39-bit, Firefox, Browser
        if (low.contains("memory") || hasWord("ram") || low.contains("39-bit") || low.contains("39bit") || low.contains("firefox") || low.contains("browser") || low.contains("mmap")) {
            val mmap32On = config?.let { it.box64Mmap32 || it.customEnvVars["BOX64_MMAP32"] == "1" } == true
            val ramInfo = bottleneckReport?.let {
                "Host RAM is ${it.memoryUsedPercent}% used (${it.hostFreeRamMb} MB free), Guest RSS ${it.guestRssMb} MB."
            } ?: "Select a container to inspect live memory telemetry."
            return AssistantChatMessage(
                id = id,
                isUser = false,
                headline = if (mmap32On) "39-Bit Memory Guard Active" else "39-Bit Memory Risk Detected",
                body = "$ramInfo BOX64_MMAP32 is currently ${if (mmap32On) "ON" else "OFF"}. For 64-bit Firefox/Gecko/Electron apps, keep BOX64_MMAP32=1 and global snapvm.cfg WASM caps active (or install 32-bit Firefox 115 ESR from the Catalog).",
                matchedLogSnippets = logLines.filter {
                    it.contains("map_fixed_area", true) || it.contains("try_map_free_area", true) || it.contains("MMAP32", true)
                }.takeLast(3),
                actions = buildList {
                    if (!mmap32On) add(SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD)
                    add(SnapVmLocalDoctor.DoctorFixAction.WRITE_GECKO_AUTOCONFIG)
                    add(SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_BROWSER_SAFE)
                }
            )
        }

        // Intent 4: GPU, Vulkan, Turnip, DXVK, FPS, Lag, Bottleneck
        if (hasWord("gpu") || low.contains("vulkan") || low.contains("turnip") || low.contains("dxvk") || hasWord("fps") || hasWord("lag") || low.contains("slow") || low.contains("bottleneck") || low.contains("thermal")) {
            val b = bottleneckReport
            val gpuLogLines = logLines.filter {
                val l = it.lowercase(Locale.ROOT)
                l.contains("turnip") || l.contains("vulkan") || l.contains("dxvk") || l.contains("wined3d") || l.contains("icd=")
            }.takeLast(4)
            val body = if (b != null) {
                "Primary bottleneck: ${b.primaryBottleneck}. Active GPU tier: ${b.gpuTierLabel}. CPU ${b.cpuLoadPercent}%, RAM ${b.memoryUsedPercent}% (${b.hostFreeRamMb} MB free), Thermal ${"%.1f".format(Locale.US, b.deviceTempC)}°C."
            } else {
                "Active wrapper is ${config?.dxWrapper?.label ?: "unknown"}."
            }
            val actions = b?.advisories
                ?.filter { it.severity != PressureSeverity.OPTIMAL }
                ?.mapNotNull { it.fixAction }
                ?.distinct()
                ?.take(3)
                .orEmpty()
                .ifEmpty { listOf(SnapVmLocalDoctor.DoctorFixAction.ENABLE_DXVK_ASYNC_AND_CACHE) }
            return AssistantChatMessage(
                id = id,
                isUser = false,
                headline = b?.primaryBottleneck ?: "GPU & FPS Audit",
                body = body,
                matchedLogSnippets = gpuLogLines,
                actions = actions
            )
        }

        // Intent 5: Preset / tuning recommendation
        if (low.contains("preset") || low.contains("tune") || low.contains("recommend") || low.contains("best") || low.contains("game")) {
            val isGameQuery = low.contains("game") || low.contains("3d")
            val isLowRam = (bottleneckReport?.memoryUsedPercent ?: 0) >= 80
            val recommended = when {
                isLowRam -> SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_LOW_RAM_39BIT
                isGameQuery -> SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_GAMING_TURNIP
                else -> SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_BROWSER_SAFE
            }
            return AssistantChatMessage(
                id = id,
                isUser = false,
                headline = "Recommended Auto-Tune Profile",
                body = when (recommended) {
                    SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_LOW_RAM_39BIT ->
                        "Host RAM is under pressure (${bottleneckReport?.memoryUsedPercent}% used). Low-RAM 39-Bit Guard gives the highest stability."
                    SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_GAMING_TURNIP ->
                        "For 3D games on Turnip Vulkan, apply 3D Gaming (Turnip + DXVK + Shader Cache + 60 FPS cap). If Vulkan ICD is unavailable, use OpenGL Safe."
                    else ->
                        "For browsers and general Windows apps, Browser & Gecko Safe locks BOX64_MMAP32=1, WineD3D OpenGL, and Firefox AutoConfig."
                },
                actions = listOf(
                    recommended,
                    SnapVmLocalDoctor.DoctorFixAction.APPLY_PRESET_OPENGL_SAFE
                ).distinct()
            )
        }

        // Default: Comprehensive live log + container health summary
        val healthSummary = healthReport?.let {
            "Container Health Score: ${it.scorePercent}/100 (${it.passCount} passed, ${it.warnCount} warnings, ${it.failCount} critical)."
        } ?: "Container health scan ready."
        val logSummary = if (errLines.isEmpty()) {
            "Scanned ${logLines.size} live Wine/Box64 log lines — no critical errors detected."
        } else {
            "Scanned ${logLines.size} live log lines — surfaced the ${errLines.size} most recent error/diagnostic lines below."
        }
        return AssistantChatMessage(
            id = id,
            isUser = false,
            headline = "Live Diagnostic Summary ($containerName)",
            body = "$healthSummary $logSummary",
            matchedLogSnippets = errLines.takeLast(4),
            actions = healthReport?.repairableActions?.take(3).orEmpty()
        )
    }
}
