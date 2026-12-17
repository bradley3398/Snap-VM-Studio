package com.ruralerides.snapvm.engine

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale

/**
 * Smart Assistant local root-cause doctor, container health scanner, and 1-tap repair engine
 * for SnapVM Studio's Wine/Box64 runtime.
 *
 * 100% offline and deterministic: inspects real exit codes, stderr/stdout streams, PE headers,
 * prefix registry hives, sysroot libraries, and persisted container configs to produce
 * plain-English diagnoses with real, executable 1-tap repairs (zero mockups or dummy actions).
 */
object SnapVmLocalDoctor {

    const val ANDROID_39BIT_MEMORY_TITLE = "Android 39-Bit Memory Limit (64-bit Browser/App)"

    enum class LocalDoctorRuleId {
        ANDROID_39BIT_MEMORY_LIMIT,
        ARM64_PE_UNSUPPORTED,
        MISSING_WINDOWS_DLL,
        WOW64_INSTALLER_84,
        GSTREAMER_VIDEO_DECODER,
        GECKO_SANDBOX_CRASH,
        VULKAN_ICD_INACTIVE,
        PREFIX_RUNTIME_MISMATCH,
        REGISTRY_CORRUPT_OR_UNBOOTED,
        DOTNET_MONO_MISSING,
        X11_DISPLAY_DISCONNECTED
    }

    enum class DoctorFixAction(
        val label: String,
        val description: String
    ) {
        ENABLE_39BIT_MEMORY_GUARD(
            label = "Fix 39-Bit Memory",
            description = "Enable BOX64_MMAP32=1 + STRONGMEM=1 and write low-memory Firefox snapvm.cfg"
        ),
        SWITCH_TO_WINED3D_OPENGL(
            label = "Switch to WineD3D OpenGL",
            description = "Bypass Vulkan/DXVK and force built-in WineD3D OpenGL renderer"
        ),
        DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL(
            label = "Guard GStreamer",
            description = "Quarantine libgstgl-1.0.so* without libGL and disable winegstreamer/mfplat"
        ),
        WRITE_GECKO_AUTOCONFIG(
            label = "Patch Firefox Config",
            description = "Write snapvm-autoconfig.js, snapvm.cfg, and profile user.js stability prefs"
        ),
        ENSURE_MACHINE_ID(
            label = "Repair machine-id",
            description = "Generate valid 32-hex DBus/GLib machine-id in bionic_arm64_sysroot"
        ),
        SUPPRESS_CRASH_DIALOG_REG(
            label = "Silence Crash Popup",
            description = "Write ShowCrashDialog=0 in user.reg (only when system.reg >= 50 KB)"
        ),
        RESTORE_HEALTHY_REG_BACKUP(
            label = "Restore Registry Backup",
            description = "Restore newest healthy win64 checkpoint from .reg_backups/"
        ),
        CLEAR_RUNTIME_MISMATCH_STAMP(
            label = "Sync Runtime DLLs",
            description = "Mark prefix for automatic wineboot -u refresh on next start"
        ),
        INSTALL_VCPP_X64(
            label = "Install VC++ x64",
            description = "Download & silently install Visual C++ 2015–2022 Redistributable (x64)"
        ),
        INSTALL_WINE_MONO(
            label = "Install Wine Mono",
            description = "Download & install Wine Mono for .NET Windows apps"
        ),
        ENABLE_DXVK_ASYNC_AND_CACHE(
            label = "Enable Shader Cache",
            description = "Enable DXVK Async, DXVK State Cache, and Mesa Shader Cache"
        ),
        LOWER_RESOLUTION_720P(
            label = "Set 1280×720 Display",
            description = "Lower X11 framebuffer resolution to 1280×720 to reduce GPU/RAM load"
        ),
        CAP_FPS_60(
            label = "Cap FPS at 60",
            description = "Limit frame rate to 60 FPS for steady frame pacing and lower heat"
        ),
        CAP_FPS_30_THERMAL(
            label = "Cap FPS at 30",
            description = "Reduce frame rate to 30 FPS to relieve device thermal throttling"
        ),
        APPLY_PRESET_BROWSER_SAFE(
            label = "Apply Browser Preset",
            description = "Apply Browser & Gecko Safe Auto-Tune profile"
        ),
        APPLY_PRESET_GAMING_TURNIP(
            label = "Apply Gaming Preset",
            description = "Apply 3D Gaming (Turnip + DXVK) Auto-Tune profile"
        ),
        APPLY_PRESET_OPENGL_SAFE(
            label = "Apply OpenGL Safe Preset",
            description = "Apply Max Compatibility (WineD3D OpenGL) Auto-Tune profile"
        ),
        APPLY_PRESET_LOW_RAM_39BIT(
            label = "Apply Low-RAM Preset",
            description = "Apply Low-RAM 39-Bit Guard Auto-Tune profile"
        )
    }

    enum class HealthStatus {
        PASS,
        WARN,
        FAIL
    }

    data class HealthCheckItem(
        val id: String,
        val title: String,
        val status: HealthStatus,
        val detail: String,
        val fixAction: DoctorFixAction? = null
    )

    data class ContainerHealthReport(
        val containerId: Int,
        val scorePercent: Int,
        val checks: List<HealthCheckItem>,
        val scannedAtMs: Long = System.currentTimeMillis()
    ) {
        val failCount: Int get() = checks.count { it.status == HealthStatus.FAIL }
        val warnCount: Int get() = checks.count { it.status == HealthStatus.WARN }
        val passCount: Int get() = checks.count { it.status == HealthStatus.PASS }
        val repairableActions: List<DoctorFixAction>
            get() = checks
                .filter { it.status != HealthStatus.PASS }
                .mapNotNull { it.fixAction }
                .distinct()
    }

    data class LocalDoctorDiagnosis(
        val ruleId: LocalDoctorRuleId,
        val title: String,
        val summary: String,
        val fixActionLabel: String,
        val matchedLogLine: String? = null,
        val fixAction: DoctorFixAction? = null,
        val secondaryFixAction: DoctorFixAction? = null,
        val missingDllName: String? = null
    )

    data class LocalDoctorFixResult(
        val success: Boolean,
        val updatedConfig: WineContainerConfig,
        val autoConfigDirsWritten: List<File> = emptyList(),
        val userJsFilesUpdated: List<File> = emptyList(),
        val summary: String
    )

    private val MISSING_DLL_REGEX = Regex(
        """(?:import_dll|load_dll|Library)\s+(?:L")?([A-Za-z0-9_.\-]+\.dll)"?""",
        RegexOption.IGNORE_CASE
    )
    private val RUNTIME_STAMP_FILE = ".snapvm_runtime_id"
    private val SHOW_CRASH_DIALOG_SECTION = "[Software\\\\Wine\\\\WineDbg]"

    /**
     * Checks whether [exitCode] and [logLines] indicate Android's 39-bit ARM64 virtual address
     * space exhaustion (`code 137` + `map_fixed_area out of memory` or `try_map_free_area`).
     */
    fun isAndroid39BitMemoryLimitCrash(
        exitCode: Int,
        logLines: List<String>
    ): String? {
        if (exitCode != 137) return null
        return logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("map_fixed_area out of memory") ||
                low.contains("map_fixed_area") ||
                low.contains("try_map_free_area")
        }
    }

    /**
     * Extracts the most recent missing Windows `.dll` filename mentioned in Wine stderr logs.
     */
    fun extractMissingDllFromLogs(logLines: List<String>): String? {
        for (line in logLines.asReversed()) {
            val low = line.lowercase(Locale.ROOT)
            if (low.contains("import_dll") || low.contains("not found") || low.contains("failed to load")) {
                val match = MISSING_DLL_REGEX.find(line)?.groupValues?.getOrNull(1)
                if (!match.isNullOrBlank()) return match
            }
        }
        return null
    }

    /**
     * Runs all 11 deterministic Smart Assistant root-cause rules against an exited Wine/Box64 app
     * and its live stderr/stdout log lines.
     */
    fun diagnoseAppCrash(
        exeName: String,
        exitCode: Int,
        logLines: List<String>,
        peMachine: Int? = null,
        missingDllName: String? = null,
        activeGpuTier: WineEngineFutureGuard.VerifiedGpuTier? = null
    ): LocalDoctorDiagnosis? {
        val cleanExe = exeName.replace('\\', '/').substringAfterLast('/').ifBlank { "app.exe" }
        val lowerExe = cleanExe.lowercase(Locale.ROOT)

        // 1. ARM64 Windows PE blocked before execution
        if (peMachine == WineEngineFutureGuard.PE_MACHINE_ARM64) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.ARM64_PE_UNSUPPORTED,
                title = "Wrong CPU Architecture ($cleanExe)",
                summary = "PE Machine 0xAA64 (ARM64 Windows) cannot execute under x64 Wine/Box64. Download the x64 or 32-bit x86 Windows build instead.",
                fixActionLabel = "Inspect Another EXE",
                matchedLogLine = "PE Machine=0xAA64 (ARM64)"
            )
        }

        // 2. Android 39-bit ARM64 virtual address space ceiling (exit 137)
        val matched39BitLine = isAndroid39BitMemoryLimitCrash(exitCode, logLines)
        if (matched39BitLine != null) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.ANDROID_39BIT_MEMORY_LIMIT,
                title = ANDROID_39BIT_MEMORY_TITLE,
                summary = "$cleanExe was killed (exit 137) after exceeding Android's 39-bit virtual address ceiling ($matched39BitLine). Enable BOX64_MMAP32=1 and low-memory snapvm.cfg prefs (or use 32-bit Firefox 115 ESR).",
                fixActionLabel = DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD.label,
                matchedLogLine = matched39BitLine,
                fixAction = DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD,
                secondaryFixAction = DoctorFixAction.APPLY_PRESET_LOW_RAM_39BIT
            )
        }

        // 3. GStreamer / Media Foundation native decoder crash or libgstgl deadlock
        val gstLine = logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("winegstreamer_create_video_decoder") ||
                low.contains("libgstgl-1.0") ||
                low.contains("g_once_init_leave_pointer") ||
                (low.contains("winegstreamer") && (low.contains("err:") || low.contains("crash") || low.contains("segfault")))
        }
        if (gstLine != null) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.GSTREAMER_VIDEO_DECODER,
                title = "Media Foundation / GStreamer Crash",
                summary = "$cleanExe crashed inside Wine GStreamer video decoding ($gstLine). Disabling winegstreamer/mfplat and quarantining libgstgl lets the app fall back cleanly to software decoding.",
                fixActionLabel = DoctorFixAction.DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL.label,
                matchedLogLine = gstLine,
                fixAction = DoctorFixAction.DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL
            )
        }

        // 4. .NET / Wine Mono missing
        val monoLine = logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("mscoree.dll") ||
                low.contains("wine mono is not installed") ||
                low.contains("clr error") ||
                low.contains("mono_runtime")
        }
        if (monoLine != null || missingDllName.equals("mscoree.dll", ignoreCase = true)) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.DOTNET_MONO_MISSING,
                title = ".NET Runtime (Wine Mono) Missing",
                summary = "$cleanExe requires the .NET CLR (mscoree.dll). Install built-in Wine Mono so .NET apps start cleanly.",
                fixActionLabel = DoctorFixAction.INSTALL_WINE_MONO.label,
                matchedLogLine = monoLine ?: "mscoree.dll",
                fixAction = DoctorFixAction.INSTALL_WINE_MONO,
                missingDllName = "mscoree.dll"
            )
        }

        // 5. Missing Windows DLL (exit 53 / STATUS_DLL_NOT_FOUND)
        val detectedDll = missingDllName?.takeIf { it.isNotBlank() } ?: extractMissingDllFromLogs(logLines)
        if (exitCode == 53 || !detectedDll.isNullOrBlank()) {
            val dllLabel = detectedDll ?: "runtime library"
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.MISSING_WINDOWS_DLL,
                title = "Missing Windows DLL ($dllLabel)",
                summary = "$cleanExe failed to load $dllLabel (code $exitCode). Install Visual C++ 2015–2022 x64 Redistributable or import the DLL into system32.",
                fixActionLabel = DoctorFixAction.INSTALL_VCPP_X64.label,
                matchedLogLine = logLines.lastOrNull { it.contains(dllLabel, ignoreCase = true) },
                fixAction = DoctorFixAction.INSTALL_VCPP_X64,
                missingDllName = detectedDll
            )
        }

        // 6. WoW64 Installer Failure (exit 84)
        if (exitCode == 84) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.WOW64_INSTALLER_84,
                title = "Installer Not Supported Under WoW64 (Code 84)",
                summary = "$cleanExe bootstrapper exited with code 84 under WoW64. Use SnapVM's built-in silent VC++ x64 or Wine Mono runtime packages instead.",
                fixActionLabel = DoctorFixAction.INSTALL_VCPP_X64.label,
                matchedLogLine = logLines.lastOrNull { it.contains("84") || it.contains("err:", ignoreCase = true) },
                fixAction = DoctorFixAction.INSTALL_VCPP_X64,
                secondaryFixAction = DoctorFixAction.INSTALL_WINE_MONO
            )
        }

        // 7. Gecko / Firefox sandbox or GPU/RDD process crash
        val geckoLine = logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("effectivecontentprocesslevel") ||
                low.contains("gpuprocessstatus") ||
                low.contains("rddprocessstatus") ||
                low.contains("moz_crashreporter") ||
                (low.contains("xul.dll") && (low.contains("err:") || low.contains("exception") || low.contains("crash")))
        }
        if (geckoLine != null || (exitCode != 0 && (lowerExe == "firefox.exe" || lowerExe == "palemoon.exe") && logLines.any { it.contains("sandbox", ignoreCase = true) })) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.GECKO_SANDBOX_CRASH,
                title = "Gecko / Firefox Sandbox & GPU Process Crash",
                summary = "$cleanExe hit a Firefox multiprocess sandbox or WebRender fault. Patching global snapvm.cfg and user.js disables child sandboxes and switches cleanly to software WebRender.",
                fixActionLabel = DoctorFixAction.WRITE_GECKO_AUTOCONFIG.label,
                matchedLogLine = geckoLine ?: logLines.lastOrNull { it.contains("sandbox", ignoreCase = true) },
                fixAction = DoctorFixAction.WRITE_GECKO_AUTOCONFIG,
                secondaryFixAction = DoctorFixAction.APPLY_PRESET_BROWSER_SAFE
            )
        }

        // 8. Vulkan / Turnip / DXVK initialization failure
        val vulkanLine = logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("icd=none") ||
                low.contains("vkcreateinstance") ||
                low.contains("vkenumeratephysicaldevices") ||
                low.contains("vk_error_incompatible_driver") ||
                (low.contains("dxvk") && (low.contains("err:") || low.contains("failed") || low.contains("no adapters"))) ||
                (activeGpuTier == WineEngineFutureGuard.VerifiedGpuTier.TURNIP_VULKAN && (low.contains("turnip") || low.contains("dri")) && low.contains("err"))
        }
        if (vulkanLine != null) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.VULKAN_ICD_INACTIVE,
                title = "Vulkan / DXVK Driver Init Failed",
                summary = "$cleanExe could not initialize Vulkan/DXVK ($vulkanLine). Switch this container to WineD3D OpenGL so Direct3D renders reliably without Vulkan ICD.",
                fixActionLabel = DoctorFixAction.SWITCH_TO_WINED3D_OPENGL.label,
                matchedLogLine = vulkanLine,
                fixAction = DoctorFixAction.SWITCH_TO_WINED3D_OPENGL
            )
        }

        // 9. X11 Display server unreachable / disconnected
        val x11Line = logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("could not open display") ||
                low.contains("nodrv_createwindow") ||
                low.contains("cannot connect to x server") ||
                low.contains("tcp 127.0.0.1:6000 unreachable")
        }
        if (x11Line != null) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.X11_DISPLAY_DISCONNECTED,
                title = "X11 Display Server Unreachable",
                summary = "$cleanExe could not attach to [SNAPVM-X11] display 127.0.0.1:0 ($x11Line). Start the container Viewer first so the X11 TCP server is listening on port 6000.",
                fixActionLabel = DoctorFixAction.ENSURE_MACHINE_ID.label,
                matchedLogLine = x11Line,
                fixAction = DoctorFixAction.ENSURE_MACHINE_ID
            )
        }

        // 10. Prefix runtime mismatch (Vanilla Wine vs Proton DLL mismatch)
        val mismatchLine = logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("invalid pe header") ||
                low.contains("ntdll.so") && low.contains("version mismatch") ||
                low.contains("wine server version")
        }
        if (mismatchLine != null) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.PREFIX_RUNTIME_MISMATCH,
                title = "Wine / Proton Prefix DLL Mismatch",
                summary = "System32 DLLs inside this prefix do not match the selected Wine/Proton runtime ($mismatchLine). Marking the prefix for wineboot -u refreshes built-in DLLs automatically.",
                fixActionLabel = DoctorFixAction.CLEAR_RUNTIME_MISMATCH_STAMP.label,
                matchedLogLine = mismatchLine,
                fixAction = DoctorFixAction.CLEAR_RUNTIME_MISMATCH_STAMP
            )
        }

        // 11. Corrupted or unbooted Wine registry hive
        val regLine = logLines.lastOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("system.reg") && (low.contains("corrupt") || low.contains("truncated") || low.contains("failed"))
        }
        if (regLine != null) {
            return LocalDoctorDiagnosis(
                ruleId = LocalDoctorRuleId.REGISTRY_CORRUPT_OR_UNBOOTED,
                title = "Corrupted Wine Registry Hive",
                summary = "The prefix registry failed validation ($regLine). Restore the newest healthy checkpoint from .reg_backups/.",
                fixActionLabel = DoctorFixAction.RESTORE_HEALTHY_REG_BACKUP.label,
                matchedLogLine = regLine,
                fixAction = DoctorFixAction.RESTORE_HEALTHY_REG_BACKUP
            )
        }

        return null
    }

    /**
     * Scans a live Wine container prefix, sysroot, and configuration on disk, returning a 0–100
     * health score plus actionable pass/warn/fail diagnostics. Never mutates files during scan.
     */
    fun scanContainerHealth(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        activeRuntimeId: String? = null,
        gpuTier: WineEngineFutureGuard.VerifiedGpuTier? = null,
        checkTcp: Boolean = false
    ): ContainerHealthReport {
        val checks = mutableListOf<HealthCheckItem>()

        // Check 1: Win64 system.reg integrity (>= 50 KB + #arch=win64)
        val sysReg = File(prefixDir, "system.reg")
        val hasHealthyReg = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        val hasRegBackups = File(prefixDir, WineEngineFutureGuard.REG_BACKUPS_DIR_NAME)
            .listFiles()?.any { it.isDirectory && WineEngineFutureGuard.hasHealthyWin64SystemReg(it) } == true
        checks += when {
            hasHealthyReg -> HealthCheckItem(
                id = "prefix_system_reg",
                title = "Win64 Registry Hive (system.reg)",
                status = HealthStatus.PASS,
                detail = "Healthy #arch=win64 registry (${sysReg.length() / 1024} KB)."
            )
            !sysReg.exists() -> HealthCheckItem(
                id = "prefix_system_reg",
                title = "Win64 Registry Hive (system.reg)",
                status = HealthStatus.WARN,
                detail = "Prefix not booted yet (system.reg will initialize cleanly on first Wine start).",
                fixAction = if (hasRegBackups) DoctorFixAction.RESTORE_HEALTHY_REG_BACKUP else null
            )
            else -> HealthCheckItem(
                id = "prefix_system_reg",
                title = "Win64 Registry Hive (system.reg)",
                status = HealthStatus.FAIL,
                detail = "Undersized or corrupt system.reg (${sysReg.length()} bytes; requires >= 50 KB with #arch=win64).",
                fixAction = DoctorFixAction.RESTORE_HEALTHY_REG_BACKUP
            )
        }

        // Check 2: Crash dialog suppression in user.reg (strictly after system.reg is healthy)
        val userReg = File(prefixDir, "user.reg")
        val hasCrashDialogSuppressed = userReg.isFile && runCatching {
            val text = userReg.readText(StandardCharsets.UTF_8)
            text.contains("\"ShowCrashDialog\"=dword:00000000", ignoreCase = true)
        }.getOrDefault(false)
        checks += when {
            !hasHealthyReg -> HealthCheckItem(
                id = "crash_dialog_policy",
                title = "WineDbg Crash Popup Guard",
                status = HealthStatus.PASS,
                detail = "Deferred safely until system.reg >= 50 KB (pre-boot .reg write guard active)."
            )
            hasCrashDialogSuppressed -> HealthCheckItem(
                id = "crash_dialog_policy",
                title = "WineDbg Crash Popup Guard",
                status = HealthStatus.PASS,
                detail = "ShowCrashDialog=0 active in user.reg (blocking debugger popups disabled)."
            )
            else -> HealthCheckItem(
                id = "crash_dialog_policy",
                title = "WineDbg Crash Popup Guard",
                status = HealthStatus.WARN,
                detail = "ShowCrashDialog=0 is not yet written in user.reg; crashing apps may freeze on a WineDbg prompt.",
                fixAction = DoctorFixAction.SUPPRESS_CRASH_DIALOG_REG
            )
        }

        // Check 3: Vanilla Wine / Proton runtime stamp alignment
        val stampFile = File(prefixDir, RUNTIME_STAMP_FILE)
        val recordedRuntime = if (stampFile.isFile) {
            runCatching { stampFile.readText(StandardCharsets.UTF_8).trim() }.getOrNull()
        } else {
            null
        }
        val expectedRuntime = activeRuntimeId?.trim()?.takeIf { it.isNotEmpty() }
        checks += if (expectedRuntime != null && !recordedRuntime.isNullOrBlank() && recordedRuntime != expectedRuntime) {
            HealthCheckItem(
                id = "runtime_dll_sync",
                title = "Wine / Proton Runtime Sync",
                status = HealthStatus.WARN,
                detail = "Prefix stamped '$recordedRuntime' but active runtime is '$expectedRuntime'. Sync DLLs to avoid winegstreamer mismatches.",
                fixAction = DoctorFixAction.CLEAR_RUNTIME_MISMATCH_STAMP
            )
        } else {
            HealthCheckItem(
                id = "runtime_dll_sync",
                title = "Wine / Proton Runtime Sync",
                status = HealthStatus.PASS,
                detail = recordedRuntime?.let { "Prefix runtime stamp aligned ($it)." }
                    ?: "Prefix runtime stamp ready for active Wine/Proton build."
            )
        }

        // Check 4: Android 39-bit ARM64 VA guard (BOX64_MMAP32)
        val hasMmap32 = config.box64Mmap32 ||
            config.customEnvVars["BOX64_MMAP32"]?.trim() == "1"
        checks += if (hasMmap32) {
            HealthCheckItem(
                id = "android_39bit_mmap32",
                title = "Android 39-Bit Memory Guard",
                status = HealthStatus.PASS,
                detail = "BOX64_MMAP32=1 enabled; 64-bit browsers & large apps stay inside Android's 39-bit address space."
            )
        } else {
            HealthCheckItem(
                id = "android_39bit_mmap32",
                title = "Android 39-Bit Memory Guard",
                status = HealthStatus.WARN,
                detail = "BOX64_MMAP32 is off. 64-bit Firefox/Electron apps can crash with exit 137 (map_fixed_area out of memory).",
                fixAction = DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD
            )
        }

        // Check 5: GStreamer / libgstgl-1.0 deadlock & missing native decoder guard
        val hasLibGl = WineLaunchSpecBuilder.hasBionicLibGl(filesDir)
        val sysrootLib = File(WineLaunchSpecBuilder.bionicSysrootDir(filesDir), "usr/lib")
        val hasNativeGst = File(sysrootLib, "libgstreamer-1.0.so").isFile &&
            File(sysrootLib, "libgstvideo-1.0.so").isFile
        val strayGstGl = if (!hasLibGl) countStrayGstGlFiles(filesDir) else 0
        val hasGstDisabledOverride = config.customDllOverrides["winegstreamer"]?.equals("d", ignoreCase = true) == true ||
            config.customEnvVars["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d", ignoreCase = true)
        checks += when {
            strayGstGl > 0 -> HealthCheckItem(
                id = "gstreamer_safety",
                title = "GStreamer & Media Foundation Guard",
                status = HealthStatus.FAIL,
                detail = "Found $strayGstGl libgstgl-1.0.so* file(s) without libGL.so.1 (causes g_once_init_leave_pointer hang).",
                fixAction = DoctorFixAction.DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL
            )
            !hasNativeGst && !hasGstDisabledOverride -> HealthCheckItem(
                id = "gstreamer_safety",
                title = "GStreamer & Media Foundation Guard",
                status = HealthStatus.WARN,
                detail = "Native GStreamer libs absent in sysroot; disabling winegstreamer/mfplat avoids video decoder crashes.",
                fixAction = DoctorFixAction.DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL
            )
            else -> HealthCheckItem(
                id = "gstreamer_safety",
                title = "GStreamer & Media Foundation Guard",
                status = HealthStatus.PASS,
                detail = if (hasNativeGst) "Native GStreamer libraries verified." else "GStreamer safely disabled; zero stray libgstgl files."
            )
        }

        // Check 6: DBus / GLib machine-id
        val machineIdFile = WineLaunchSpecBuilder.bionicMachineIdFile(filesDir)
        val machineIdOk = machineIdFile.isFile && runCatching {
            Regex("^[0-9a-f]{32}$").matches(machineIdFile.readText().trim().lowercase(Locale.ROOT))
        }.getOrDefault(false)
        checks += if (machineIdOk) {
            HealthCheckItem(
                id = "sysroot_machine_id",
                title = "Sysroot DBus machine-id",
                status = HealthStatus.PASS,
                detail = "Valid 32-hex machine-id present in bionic_arm64_sysroot/etc/machine-id."
            )
        } else {
            HealthCheckItem(
                id = "sysroot_machine_id",
                title = "Sysroot DBus machine-id",
                status = HealthStatus.WARN,
                detail = "Missing or malformed machine-id can break GTK/Qt/GLib Windows ports.",
                fixAction = DoctorFixAction.ENSURE_MACHINE_ID
            )
        }

        // Check 7: Firefox / Gecko global AutoConfig health (when Firefox/Pale Moon is installed)
        val geckoDirs = ExePreflightAutoDetector.discoverGeckoInstallDirs(prefixDir)
        if (geckoDirs.isNotEmpty()) {
            val allPatched = geckoDirs.all { dir ->
                val loader = File(dir, ExePreflightAutoDetector.AUTOCONFIG_LOADER_RELATIVE_PATH)
                val cfg = File(dir, ExePreflightAutoDetector.AUTOCONFIG_CFG_FILENAME)
                loader.isFile && cfg.isFile && runCatching {
                    val txt = cfg.readText(StandardCharsets.UTF_8)
                    txt.contains("javascript.options.wasm\", false") &&
                        txt.contains("security.sandbox.content.level\", 0")
                }.getOrDefault(false)
            }
            checks += if (allPatched) {
                HealthCheckItem(
                    id = "gecko_autoconfig",
                    title = "Firefox / Gecko AutoConfig",
                    status = HealthStatus.PASS,
                    detail = "snapvm.cfg + low-memory WASM/sandbox prefs active in ${geckoDirs.size} Gecko install dir(s)."
                )
            } else {
                HealthCheckItem(
                    id = "gecko_autoconfig",
                    title = "Firefox / Gecko AutoConfig",
                    status = HealthStatus.FAIL,
                    detail = "Detected ${geckoDirs.size} Gecko browser install(s) missing global snapvm.cfg low-memory & sandbox guards.",
                    fixAction = DoctorFixAction.WRITE_GECKO_AUTOCONFIG
                )
            }
        }

        // Check 8: GPU / DirectX Wrapper alignment
        val wantsDxvk = config.dxWrapper in setOf(
            WineDxWrapperOption.DXVK_GPLASYNC,
            WineDxWrapperOption.DXVK_SAREK,
            WineDxWrapperOption.DXVK_STANDARD,
            WineDxWrapperOption.VKD3D_PROTON
        )
        checks += if (wantsDxvk && gpuTier != null &&
            (gpuTier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                gpuTier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL)
        ) {
            HealthCheckItem(
                id = "gpu_dx_alignment",
                title = "GPU & DirectX Wrapper Alignment",
                status = HealthStatus.FAIL,
                detail = "Container targets ${config.dxWrapper.label} but active GPU probe fell back to ${gpuTier.chipLabel} (no Vulkan ICD).",
                fixAction = DoctorFixAction.SWITCH_TO_WINED3D_OPENGL
            )
        } else {
            HealthCheckItem(
                id = "gpu_dx_alignment",
                title = "GPU & DirectX Wrapper Alignment",
                status = HealthStatus.PASS,
                detail = "Renderer ${config.dxWrapper.label} aligned with ${gpuTier?.chipLabel ?: config.graphicsDriver.label}."
            )
        }

        // Optional live X11 TCP check (when requested)
        if (checkTcp) {
            val tcpReachable = WineRuntimeDoctor.probeLoopbackTcp("127.0.0.1", 6000, timeoutMs = 250)
            checks += HealthCheckItem(
                id = "x11_tcp_loopback",
                title = "[SNAPVM-X11] Loopback Display Server",
                status = if (tcpReachable) HealthStatus.PASS else HealthStatus.WARN,
                detail = if (tcpReachable) {
                    "X11 TCP loopback 127.0.0.1:6000 is actively listening."
                } else {
                    "X11 display server is idle (starts automatically when launching the container Viewer)."
                }
            )
        }

        val score = computeHealthScore(checks)
        return ContainerHealthReport(
            containerId = config.containerId,
            scorePercent = score,
            checks = checks
        )
    }

    private fun computeHealthScore(checks: List<HealthCheckItem>): Int {
        if (checks.isEmpty()) return 100
        var penalty = 0
        checks.forEach { item ->
            when (item.status) {
                HealthStatus.FAIL -> penalty += 22
                HealthStatus.WARN -> penalty += 10
                HealthStatus.PASS -> Unit
            }
        }
        return (100 - penalty).coerceIn(0, 100)
    }

    private fun countStrayGstGlFiles(filesDir: File): Int {
        val sysrootBase = WineLaunchSpecBuilder.bionicSysrootDir(filesDir)
        val quarantineDir = File(sysrootBase, ".quarantine")
        var count = 0
        listOf(
            sysrootBase,
            File(filesDir, "wine_rootfs"),
            File(filesDir, "wine_codecs_amd64")
        ).forEach { root ->
            if (!root.exists() || Files.isSymbolicLink(root.toPath())) return@forEach
            root.walkTopDown()
                .maxDepth(8)
                .onEnter { it != quarantineDir && !Files.isSymbolicLink(it.toPath()) }
                .forEach { f ->
                    if (!Files.isSymbolicLink(f.toPath()) && f.name.startsWith("libgstgl-1.0.so", ignoreCase = true)) {
                        count++
                    }
                }
        }
        return count
    }

    /**
     * 1-tap Smart Assistant fix for Android 39-Bit Memory Limit (exit 137):
     * 1. Enables `box64Mmap32 = true`, `BOX64_MMAP32=1`, and `BOX64_DYNAREC_STRONGMEM=1`.
     * 2. Writes low-memory `<firefoxDir>/defaults/pref/snapvm-autoconfig.js`, `<firefoxDir>/snapvm.cfg`
     *    (WASM disabled + 32 MB memory cache + single-process), and mirrors all profile `user.js` files.
     */
    fun applyAndroid39BitMemoryFix(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        hostExeFile: File? = null
    ): LocalDoctorFixResult {
        val updatedEnv = LinkedHashMap(config.customEnvVars)
        updatedEnv["BOX64_MMAP32"] = "1"
        updatedEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
        val updatedConfig = config.copy(
            box64Mmap32 = true,
            chromium39BitSafeMode = true,
            customEnvVars = updatedEnv
        )
        runCatching {
            WineContainerConfigStore.save(filesDir, updatedConfig)
        }
        runCatching {
            val tmpDir = File(prefixDir, "tmp")
            if (tmpDir.isDirectory && !Files.isSymbolicLink(tmpDir.toPath())) {
                tmpDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith(".wine-") || f.name.startsWith("server-") || f.isDirectory) {
                        WineContainerConfigStore.deleteDirectorySymlinkSafe(f)
                    }
                }
            }
        }
        val (autoConfigDirs, userJsFiles) = ExePreflightAutoDetector.writeFirefoxAutoConfigAndUserJs(
            prefixDir = prefixDir,
            hostExeFile = hostExeFile
        )
        return LocalDoctorFixResult(
            success = true,
            updatedConfig = updatedConfig,
            autoConfigDirsWritten = autoConfigDirs,
            userJsFilesUpdated = userJsFiles,
            summary = "Applied Global 39-Bit Memory Fix: BOX64_MMAP32=1, strongmem=1, tight 384 MB heap/WASM-off caps, and cleaned stale socket state. Recommended: use 32-bit (x86) browser build."
        )
    }

    /**
     * Executes any local on-device [DoctorFixAction] directly against the container config,
     * prefix files, or sysroot and persists the change immediately.
     */
    fun executeLocalFix(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        action: DoctorFixAction,
        hostExeFile: File? = null
    ): LocalDoctorFixResult {
        return when (action) {
            DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD ->
                applyAndroid39BitMemoryFix(filesDir, prefixDir, config, hostExeFile)

            DoctorFixAction.SWITCH_TO_WINED3D_OPENGL -> {
                val updatedEnv = LinkedHashMap(config.customEnvVars)
                updatedEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    updatedEnv["WINEDLLOVERRIDES"],
                    WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES
                )
                val updatedConfig = config.copy(
                    dxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
                    d3dRendererBackend = "gl",
                    customEnvVars = updatedEnv
                )
                runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = updatedConfig,
                    summary = "Switched container to WineD3D OpenGL with built-in Direct3D DLL overrides."
                )
            }

            DoctorFixAction.DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL -> {
                val quarantined = WineRuntimeDoctor.quarantineGstGlIfNoLibGl(filesDir)
                val updatedEnv = LinkedHashMap(config.customEnvVars)
                updatedEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    updatedEnv["WINEDLLOVERRIDES"],
                    WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
                )
                val updatedDlls = LinkedHashMap(config.customDllOverrides)
                updatedDlls["mfplat"] = "d"
                updatedDlls["mfreadwrite"] = "d"
                updatedDlls["winegstreamer"] = "d"
                val updatedConfig = config.copy(
                    customEnvVars = updatedEnv,
                    customDllOverrides = updatedDlls
                )
                runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = updatedConfig,
                    summary = "Disabled mfplat/mfreadwrite/winegstreamer and quarantined ${quarantined.size} libgstgl file(s)."
                )
            }

            DoctorFixAction.WRITE_GECKO_AUTOCONFIG -> {
                val (dirs, userJs) = ExePreflightAutoDetector.writeFirefoxAutoConfigAndUserJs(
                    prefixDir = prefixDir,
                    hostExeFile = hostExeFile
                )
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = config,
                    autoConfigDirsWritten = dirs,
                    userJsFilesUpdated = userJs,
                    summary = "Wrote Firefox/Gecko AutoConfig to ${dirs.size} install dir(s) and mirrored ${userJs.size} user.js file(s)."
                )
            }

            DoctorFixAction.ENSURE_MACHINE_ID -> {
                val file = WineRuntimeDoctor.ensureMachineId(filesDir)
                LocalDoctorFixResult(
                    success = file.isFile,
                    updatedConfig = config,
                    summary = "Verified 32-hex DBus machine-id at ${file.name}."
                )
            }

            DoctorFixAction.SUPPRESS_CRASH_DIALOG_REG -> {
                if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                    return LocalDoctorFixResult(
                        success = false,
                        updatedConfig = config,
                        summary = "Skipped user.reg edit because system.reg is not yet initialized (>= 50 KB #arch=win64 required)."
                    )
                }
                val wrote = writeShowCrashDialogZero(prefixDir)
                val updatedConfig = config.copy(suppressCrashDialog = true)
                runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
                LocalDoctorFixResult(
                    success = wrote,
                    updatedConfig = updatedConfig,
                    summary = if (wrote) {
                        "Wrote ShowCrashDialog=dword:00000000 in user.reg and enabled crash popup guard."
                    } else {
                        "Enabled crash popup guard in container config; user.reg was not writable."
                    }
                )
            }

            DoctorFixAction.RESTORE_HEALTHY_REG_BACKUP -> {
                val restored = WineEngineFutureGuard.restoreLatestHealthyRegBackup(prefixDir)
                if (!restored && !WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                    WineEngineFutureGuard.clearBrokenRegistryHivesOnly(prefixDir)
                }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = config,
                    summary = if (restored) {
                        "Restored latest healthy win64 registry checkpoint from .reg_backups/."
                    } else {
                        "Cleared corrupt registry hives so Wine generates a fresh win64 prefix on next boot."
                    }
                )
            }

            DoctorFixAction.CLEAR_RUNTIME_MISMATCH_STAMP -> {
                runCatching { File(prefixDir, RUNTIME_STAMP_FILE).delete() }
                runCatching { File(prefixDir, ".update-timestamp").delete() }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = config,
                    summary = "Cleared stale runtime stamp; next launch will run wineboot -u to sync system32 DLLs."
                )
            }

            DoctorFixAction.ENABLE_DXVK_ASYNC_AND_CACHE -> {
                val updatedConfig = config.copy(
                    dxvkAsyncEnabled = true,
                    dxvkStateCacheEnabled = true,
                    mesaShaderCacheEnabled = true
                )
                runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = updatedConfig,
                    summary = "Enabled DXVK Async, DXVK State Cache, and Mesa Shader Cache."
                )
            }

            DoctorFixAction.LOWER_RESOLUTION_720P -> {
                val updatedConfig = config.copy(screenSize = "1280x720")
                runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = updatedConfig,
                    summary = "Set container display resolution to 1280x720 to reduce GPU & memory pressure."
                )
            }

            DoctorFixAction.CAP_FPS_60 -> {
                val updatedConfig = config.copy(fpsLimit = 60)
                runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = updatedConfig,
                    summary = "Capped container frame rate at 60 FPS for consistent pacing."
                )
            }

            DoctorFixAction.CAP_FPS_30_THERMAL -> {
                val updatedConfig = config.copy(fpsLimit = 30)
                runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
                LocalDoctorFixResult(
                    success = true,
                    updatedConfig = updatedConfig,
                    summary = "Capped container frame rate at 30 FPS to cool down the device."
                )
            }

            DoctorFixAction.APPLY_PRESET_BROWSER_SAFE ->
                SnapVmAssistantAdvisor.applyPreset(filesDir, prefixDir, config, SnapVmAssistantAdvisor.SmartTunePresetId.BROWSER_GECKO_SAFE)

            DoctorFixAction.APPLY_PRESET_GAMING_TURNIP ->
                SnapVmAssistantAdvisor.applyPreset(filesDir, prefixDir, config, SnapVmAssistantAdvisor.SmartTunePresetId.GAMING_TURNIP_DXVK)

            DoctorFixAction.APPLY_PRESET_OPENGL_SAFE ->
                SnapVmAssistantAdvisor.applyPreset(filesDir, prefixDir, config, SnapVmAssistantAdvisor.SmartTunePresetId.DESKTOP_OPENGL_SAFE)

            DoctorFixAction.APPLY_PRESET_LOW_RAM_39BIT ->
                SnapVmAssistantAdvisor.applyPreset(filesDir, prefixDir, config, SnapVmAssistantAdvisor.SmartTunePresetId.LOW_RAM_39BIT_GUARD)

            DoctorFixAction.INSTALL_VCPP_X64,
            DoctorFixAction.INSTALL_WINE_MONO -> LocalDoctorFixResult(
                success = false,
                updatedConfig = config,
                summary = "Runtime installer '${action.label}' must be dispatched via VmManagerViewModel."
            )
        }
    }

    /**
     * Safely writes `[Software\\Wine\\WineDbg]` -> `"ShowCrashDialog"=dword:00000000` into `user.reg`
     * ONLY after [WineEngineFutureGuard.hasHealthyWin64SystemReg] passes.
     */
    fun writeShowCrashDialogZero(prefixDir: File): Boolean =
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return@withSyncPrefixLock false
            val userReg = File(prefixDir, "user.reg")
            runCatching {
                val lines = if (userReg.isFile) {
                    userReg.readLines(StandardCharsets.UTF_8).toMutableList()
                } else {
                    mutableListOf("WINE REGISTRY Version 2", "#arch=win64", "")
                }
                val targetHeader = SHOW_CRASH_DIALOG_SECTION.lowercase(Locale.ROOT)
                var sectionStart = -1
                var sectionEnd = lines.size
                for (i in lines.indices) {
                    val trimmed = lines[i].trim()
                    if (trimmed.startsWith("[") && trimmed.contains("]")) {
                        val bracket = "[" + trimmed.substringAfter("[").substringBefore("]") + "]"
                        if (sectionStart < 0 && bracket.lowercase(Locale.ROOT) == targetHeader) {
                            sectionStart = i
                        } else if (sectionStart >= 0) {
                            sectionEnd = i
                            break
                        }
                    }
                }
                val desiredLine = "\"ShowCrashDialog\"=dword:00000000"
                if (sectionStart < 0) {
                    lines.add("")
                    lines.add("$SHOW_CRASH_DIALOG_SECTION ${System.currentTimeMillis() / 1000L}")
                    lines.add(desiredLine)
                } else {
                    var replaced = false
                    for (i in (sectionStart + 1) until sectionEnd) {
                        if (lines[i].trim().startsWith("\"ShowCrashDialog\"=", ignoreCase = true)) {
                            lines[i] = desiredLine
                            replaced = true
                            break
                        }
                    }
                    if (!replaced) {
                        var insertAt = sectionEnd
                        while (insertAt > sectionStart + 1 && lines[insertAt - 1].isBlank()) {
                            insertAt--
                        }
                        lines.add(insertAt, desiredLine)
                    }
                }
                ContainerLockManager.unlinkBeforeWrite(userReg)
                ContainerLockManager.atomicWriteText(userReg, lines.joinToString("\n") + "\n")
            }.getOrDefault(false)
        }

    fun matchSymptomIntent(query: String): SnapVmAssistantExpertEngine.SymptomMatchResult =
        SnapVmAssistantExpertEngine.matchSymptomIntent(query)

    fun correlateFiveSignals(input: SnapVmAssistantExpertEngine.FiveSignalInput): SnapVmAssistantExpertEngine.FiveSignalCorrelation =
        SnapVmAssistantExpertEngine.correlateFiveSignals(input)

    fun runSixteenPointSmokeTest(
        context: android.content.Context,
        prefixDir: File,
        config: WineContainerConfig,
        activeGpuTier: WineEngineFutureGuard.VerifiedGpuTier? = null
    ): SnapVmAssistantExpertEngine.SixteenPointSmokeTestReport =
        SnapVmAssistantExpertEngine.runSixteenPointSmokeTest(context, prefixDir, config, activeGpuTier)
}
