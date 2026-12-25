package com.ruralerides.snapvm.engine

import androidx.compose.runtime.Immutable
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Strongly-typed, persistent configuration model for every independent SnapLinux container
 * stored at `filesDir/snaplinux_containers/<container_id>/config.json`.
 *
 * Uses zero external JSON library dependencies (pure Kotlin serialization/parsing) so it works
 * identically on Android devices and JVM unit tests, with atomic `.part` -> rename persistence.
 */
object SnapLinuxContainerConfigStore {

    const val CONFIG_FILE_NAME = "config.json"

    enum class DisplayScalingMode(val id: String, val label: String) {
        PIXEL_PERFECT("pixel_perfect", "1:1 Pixel-Perfect"),
        ASPECT_FIT("aspect_fit", "Aspect Fit"),
        FILL_SCREEN("fill_screen", "Fill Screen");

        companion object {
            fun fromId(raw: String?): DisplayScalingMode =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: ASPECT_FIT
        }
    }

    enum class LinuxDisplayBackend(val id: String, val label: String, val subtitle: String) {
        XORG_NATIVE_VNC(
            id = "xorg_native",
            label = "X.Org Native (Xtigervnc)",
            subtitle = "Real upstream C X.Org Server — full Pixman, XRender, MIT-SHM, RandR & GTK3/Qt6"
        ),
        EMBEDDED_X11(
            id = "embedded_x11",
            label = "Embedded X11 (Direct)",
            subtitle = "Built-in SNAPVM-X11 server — zero guest packages, works fully offline"
        );

        companion object {
            fun fromId(raw: String?): LinuxDisplayBackend =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: XORG_NATIVE_VNC
        }
    }

    enum class LinuxGpuBackend(val id: String, val label: String) {
        AUTO("auto", "Auto (UniversalDeviceProfiler)"),
        TURNIP_ZINK("turnip_zink", "Turnip + Zink (Adreno)"),
        FREEDRENO("freedreno", "Freedreno Gallium"),
        SYSTEM_VULKAN_VIRGL("system_vulkan_virgl", "System Vulkan / VirGL"),
        LLVMPIPE_SAFE("llvmpipe", "llvmpipe Software Safe Mode");

        companion object {
            fun fromId(raw: String?): LinuxGpuBackend =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO
        }
    }

    enum class LinuxPowerProfile(val id: String, val label: String) {
        ECO_COOL("eco", "Eco / Cool"),
        BALANCED("balanced", "Balanced Daily"),
        PERFORMANCE_TURBO("turbo", "Performance Turbo");

        companion object {
            fun fromId(raw: String?): LinuxPowerProfile =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: BALANCED
        }
    }

    enum class ResolutionPreset(
        val id: String,
        val label: String,
        val width: Int,
        val height: Int
    ) {
        MATCH_NATIVE("native", "Match Device Native", 1920, 1080),
        HD_720P("1280x720", "1280×720 (HD)", 1280, 720),
        HD_PLUS_900P("1600x900", "1600×900 (HD+)", 1600, 900),
        FHD_1080P("1920x1080", "1920×1080 (Full HD)", 1920, 1080),
        ULTRAWIDE_1080P("2560x1080", "2560×1080 (21:9 UW)", 2560, 1080),
        QHD_1440P("2560x1440", "2560×1440 (QHD)", 2560, 1440),
        UWQHD_1440P("3440x1440", "3440×1440 (21:9 UWQHD)", 3440, 1440),
        CUSTOM("custom", "Custom W × H", 1280, 720);

        companion object {
            fun fromId(raw: String?): ResolutionPreset =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: HD_720P
        }
    }

    val DPI_PRESETS: List<Pair<Int, String>> = listOf(
        96 to "96 DPI (100%)",
        120 to "120 DPI (125%)",
        144 to "144 DPI (150%)",
        168 to "168 DPI (175% UltraWide)",
        192 to "192 DPI (200%)"
    )

    /**
     * Smart mobile HiDPI scaling for high-density Android screens (2560x1080+ -> 144–168 DPI).
     */
    fun recommendedMobileDpi(screenWidth: Int, screenHeight: Int): Int {
        val longEdge = maxOf(screenWidth, screenHeight)
        return when {
            longEdge >= 3000 -> 168
            longEdge >= 2400 -> 168
            longEdge >= 1920 -> 144
            longEdge >= 1280 -> 120
            else -> 96
        }
    }

    /**
     * Computes a crisp, even-dimension X11 desktop resolution matching the live Android viewport's
     * exact aspect ratio (portrait OR landscape) so there are zero black letterbox bars while
     * keeping pixel fill-rate snappy for software/Zink/XRender compositing.
     */
    fun computeAutoFitResolution(
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        maxLongEdge: Int = 1600
    ): Pair<Int, Int> {
        val vw = viewportWidthPx.coerceAtLeast(320)
        val vh = viewportHeightPx.coerceAtLeast(320)
        val longEdge = maxOf(vw, vh)
        val clampedMax = maxLongEdge.coerceIn(720, 2560)
        val scale = if (longEdge > clampedMax) clampedMax.toFloat() / longEdge.toFloat() else 1f
        val targetW = ((vw * scale).toInt().coerceIn(480, 3840) and 1.inv()).coerceAtLeast(480)
        val targetH = ((vh * scale).toInt().coerceIn(480, 2160) and 1.inv()).coerceAtLeast(480)
        return targetW to targetH
    }

    @Immutable
    data class SnapLinuxContainerConfig(
        val containerId: String,
        val name: String,
        val distroId: String,
        val desktopProfileId: String = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20.id,
        // Display & Sharpness
        val resolutionPresetId: String = ResolutionPreset.HD_720P.id,
        val screenWidth: Int = 1280,
        val screenHeight: Int = 720,
        val dpi: Int = 120,
        val scalingMode: DisplayScalingMode = DisplayScalingMode.ASPECT_FIT,
        val displayBackend: LinuxDisplayBackend = LinuxDisplayBackend.XORG_NATIVE_VNC,
        val vsyncEnabled: Boolean = true,
        val autoFullscreenLandscape: Boolean = false,
        val autoFitOrientation: Boolean = true,
        val showLivePerfHud: Boolean = true,
        val autoSyncClipboard: Boolean = true,
        // Theme & Layout
        val desktopLayout: SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout =
            SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
        val themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId =
            SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
        val accentColorHex: String = "#0EA5E9",
        val enableConkyHud: Boolean = false,
        // GPU, CPU & Gaming
        val gpuBackend: LinuxGpuBackend = LinuxGpuBackend.AUTO,
        val powerProfile: LinuxPowerProfile = LinuxPowerProfile.BALANCED,
        val enableMangoHud: Boolean = false,
        val prewireSteamBox64: Boolean = false,
        val safeModeForced: Boolean = false,
        val forceNoSeccomp: Boolean = true,
        val isMasterTemplateSource: Boolean = false,
        // Audio, Input, Storage & Advanced
        val pulseAudioEnabled: Boolean = true,
        val audioLatencyPresetId: String = "balanced_80",
        val micPassthroughEnabled: Boolean = false,
        val preferredInputMode: String = "auto",
        val mountSnapShared: Boolean = true,
        val mountWineDrives: Boolean = true,
        val extraBindMounts: List<String> = emptyList(),
        val customEnvVars: Map<String, String> = emptyMap(),
        val onBootScript: String = "",
        // Section 4, 7 & 8: Non-root user, Advanced PRoot Controls, Security, Sandbox & Shader Cache
        val linuxUserName: String = "root",
        val passwordlessAccount: Boolean = true,
        val autoFillUsername: Boolean = true,
        val hostname: String = "snapos-linux",
        val kernelReleaseSpoof: String = "6.6.0-snapos",
        val link2SymlinkEnabled: Boolean = true,
        val customDnsServers: List<String> = emptyList(),
        val biometricLockEnabled: Boolean = false,
        val ephemeralSandboxMode: Boolean = false,
        val cpuAffinityTier: String = "balanced",
        val thermalGuardEnabled: Boolean = true,
        val mesaShaderCacheMaxSize: String = "512M",
        val createdAtMs: Long = System.currentTimeMillis()
    ) {
        val desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile
            get() = SnapLinuxContainerEngine.DesktopGuiProfile.entries
                .firstOrNull { it.id == desktopProfileId }
                ?: SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20

        val hidpiScale: Float
            get() = (dpi.coerceIn(96, 240) / 96f).coerceIn(1.0f, 2.5f)

        val resolutionLabel: String
            get() = "${screenWidth.coerceIn(480, 4096)}×${screenHeight.coerceIn(480, 2160)}"
    }

    /**
     * Generates smart hardware-tuned defaults for a new Linux container using [UniversalDeviceProfiler].
     */
    fun createSmartDefaults(
        containerId: String,
        name: String,
        distroId: String,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile? = null
    ): SnapLinuxContainerConfig {
        val ramTier = deviceProfile?.ramTier ?: UniversalDeviceProfiler.RamTier.MID_8GB
        val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
        val suggestedDe = when (ramTier) {
            UniversalDeviceProfiler.RamTier.LOW_6GB_OR_LESS -> SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4.id
            UniversalDeviceProfiler.RamTier.MID_8GB,
            UniversalDeviceProfiler.RamTier.HIGH_12GB_PLUS -> SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20.id
        }
        val (w, h, preset) = when (ramTier) {
            UniversalDeviceProfiler.RamTier.LOW_6GB_OR_LESS -> Triple(1280, 720, ResolutionPreset.HD_720P.id)
            UniversalDeviceProfiler.RamTier.MID_8GB -> Triple(1600, 900, ResolutionPreset.HD_PLUS_900P.id)
            UniversalDeviceProfiler.RamTier.HIGH_12GB_PLUS -> Triple(1920, 1080, ResolutionPreset.FHD_1080P.id)
        }
        val isGlibcDistro = distroId == "debian_13" || distroId == "ubuntu_24_04"
        return SnapLinuxContainerConfig(
            containerId = containerId,
            name = name,
            distroId = distroId,
            desktopProfileId = suggestedDe,
            resolutionPresetId = preset,
            screenWidth = w,
            screenHeight = h,
            dpi = recommendedMobileDpi(w, h),
            scalingMode = DisplayScalingMode.ASPECT_FIT,
            vsyncEnabled = true,
            autoFullscreenLandscape = false,
            desktopLayout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
            themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
            accentColorHex = "#0EA5E9",
            enableConkyHud = ramTier != UniversalDeviceProfiler.RamTier.LOW_6GB_OR_LESS,
            gpuBackend = if (isAdreno) LinuxGpuBackend.AUTO else LinuxGpuBackend.SYSTEM_VULKAN_VIRGL,
            powerProfile = LinuxPowerProfile.BALANCED,
            enableMangoHud = false,
            prewireSteamBox64 = isGlibcDistro && ramTier == UniversalDeviceProfiler.RamTier.HIGH_12GB_PLUS
        )
    }

    /**
     * Atomically writes [config] to `containerDir/config.json` with a `.bak` backup of the previous
     * valid config using [RootfsSafeIo.safeWriteFileAtomic].
     */
    fun saveConfig(containerDir: File, config: SnapLinuxContainerConfig): File {
        containerDir.mkdirs()
        val dest = File(containerDir, CONFIG_FILE_NAME)
        return RootfsSafeIo.safeWriteFileAtomic(
            target = dest,
            content = serializeJson(config),
            backupBak = true,
            executable = false
        )
    }

    const val CONFIG_SNAPSHOT_FILE_NAME = "config.snapshot.json"

    /**
     * Atomically captures a known-good snapshot of [config] to `containerDir/config.snapshot.json`
     * so users can safely revert broken display/GPU/DE experiments with one tap.
     */
    fun saveConfigSnapshot(containerDir: File, config: SnapLinuxContainerConfig): File {
        containerDir.mkdirs()
        val dest = File(containerDir, CONFIG_SNAPSHOT_FILE_NAME)
        return RootfsSafeIo.safeWriteFileAtomic(
            target = dest,
            content = serializeJson(config),
            backupBak = false,
            executable = false
        )
    }

    fun hasConfigSnapshot(containerDir: File): Boolean {
        val snap = File(containerDir, CONFIG_SNAPSHOT_FILE_NAME)
        return snap.isFile && snap.length() > 2L
    }

    /**
     * Atomically restores `containerDir/config.json` from `containerDir/config.snapshot.json`.
     * Returns the restored [SnapLinuxContainerConfig] or null if no valid snapshot exists.
     */
    fun restoreConfigSnapshot(containerDir: File): SnapLinuxContainerConfig? {
        val snap = File(containerDir, CONFIG_SNAPSHOT_FILE_NAME)
        if (!snap.isFile || snap.length() <= 2L) return null
        val text = runCatching { snap.readText(Charsets.UTF_8).trim() }.getOrNull() ?: return null
        if (!text.startsWith("{") || !text.endsWith("}")) return null
        val parsed = runCatching {
            deserializeJson(text, fallbackContainerId = containerDir.name)
        }.getOrNull() ?: return null
        saveConfig(containerDir, parsed)
        return parsed
    }

    /**
     * Reads `containerDir/config.json`. If the primary file is truncated, 0-byte, or corrupt JSON,
     * automatically recovers from `config.json.bak` and logs a warning. Returns null only when
     * neither primary nor backup contains a valid config.
     */
    fun loadConfig(containerDir: File): SnapLinuxContainerConfig? {
        val file = File(containerDir, CONFIG_FILE_NAME)
        val bakFile = File(containerDir, "$CONFIG_FILE_NAME.bak")

        fun tryParse(candidate: File): SnapLinuxContainerConfig? {
            if (!candidate.isFile || candidate.length() <= 2L) return null
            val text = runCatching { candidate.readText(Charsets.UTF_8).trim() }.getOrNull() ?: return null
            if (!text.startsWith("{") || !text.endsWith("}")) return null
            return runCatching {
                deserializeJson(text, fallbackContainerId = containerDir.name)
            }.getOrNull()
        }

        if (file.isFile) {
            tryParse(file)?.let { return it }
            runCatching {
                android.util.Log.w(
                    "SnapLinuxConfig",
                    "Corrupt or truncated ${file.name} in ${containerDir.name}; attempting .bak recovery"
                )
            }
        }
        if (bakFile.isFile) {
            tryParse(bakFile)?.let { recovered ->
                SnapStartupSelfCheck.recordConfigBackupRecovery(containerDir.name)
                runCatching {
                    RootfsSafeIo.safeWriteFileAtomic(
                        target = file,
                        content = serializeJson(recovered),
                        backupBak = false,
                        executable = false
                    )
                }
                return recovered
            }
            runCatching {
                android.util.Log.w(
                    "SnapLinuxConfig",
                    "Backup ${bakFile.name} in ${containerDir.name} is also unreadable; caller should fall back to defaults"
                )
            }
        }
        return null
    }

    fun serializeJson(c: SnapLinuxContainerConfig): String = buildString {
        appendLine("{")
        appendLine("  \"containerId\": \"${esc(c.containerId)}\",")
        appendLine("  \"name\": \"${esc(c.name)}\",")
        appendLine("  \"distroId\": \"${esc(c.distroId)}\",")
        appendLine("  \"desktopProfileId\": \"${esc(c.desktopProfileId)}\",")
        appendLine("  \"resolutionPresetId\": \"${esc(c.resolutionPresetId)}\",")
        appendLine("  \"screenWidth\": ${c.screenWidth.coerceIn(480, 4096)},")
        appendLine("  \"screenHeight\": ${c.screenHeight.coerceIn(480, 2160)},")
        appendLine("  \"dpi\": ${c.dpi.coerceIn(96, 240)},")
        appendLine("  \"scalingMode\": \"${esc(c.scalingMode.id)}\",")
        appendLine("  \"displayBackend\": \"${esc(c.displayBackend.id)}\",")
        appendLine("  \"vsyncEnabled\": ${c.vsyncEnabled},")
        appendLine("  \"autoFullscreenLandscape\": ${c.autoFullscreenLandscape},")
        appendLine("  \"autoFitOrientation\": ${c.autoFitOrientation},")
        appendLine("  \"showLivePerfHud\": ${c.showLivePerfHud},")
        appendLine("  \"autoSyncClipboard\": ${c.autoSyncClipboard},")
        appendLine("  \"desktopLayout\": \"${esc(c.desktopLayout.id)}\",")
        appendLine("  \"themeId\": \"${esc(c.themeId.id)}\",")
        appendLine("  \"accentColorHex\": \"${esc(c.accentColorHex)}\",")
        appendLine("  \"enableConkyHud\": ${c.enableConkyHud},")
        appendLine("  \"gpuBackend\": \"${esc(c.gpuBackend.id)}\",")
        appendLine("  \"powerProfile\": \"${esc(c.powerProfile.id)}\",")
        appendLine("  \"enableMangoHud\": ${c.enableMangoHud},")
        appendLine("  \"prewireSteamBox64\": ${c.prewireSteamBox64},")
        appendLine("  \"safeModeForced\": ${c.safeModeForced},")
        appendLine("  \"forceNoSeccomp\": ${c.forceNoSeccomp},")
        appendLine("  \"isMasterTemplateSource\": ${c.isMasterTemplateSource},")
        appendLine("  \"pulseAudioEnabled\": ${c.pulseAudioEnabled},")
        appendLine("  \"audioLatencyPresetId\": \"${esc(c.audioLatencyPresetId)}\",")
        appendLine("  \"micPassthroughEnabled\": ${c.micPassthroughEnabled},")
        appendLine("  \"preferredInputMode\": \"${esc(c.preferredInputMode)}\",")
        appendLine("  \"mountSnapShared\": ${c.mountSnapShared},")
        appendLine("  \"mountWineDrives\": ${c.mountWineDrives},")
        appendLine("  \"extraBindMounts\": [${c.extraBindMounts.joinToString(", ") { "\"${esc(it)}\"" }}],")
        val envJoined = c.customEnvVars.entries.joinToString(", ") { (k, v) -> "\"${esc(k)}=${esc(v)}\"" }
        appendLine("  \"customEnvVars\": [$envJoined],")
        appendLine("  \"onBootScript\": \"${esc(c.onBootScript)}\",")
        appendLine("  \"linuxUserName\": \"${esc(c.linuxUserName)}\",")
        appendLine("  \"passwordlessAccount\": ${c.passwordlessAccount},")
        appendLine("  \"autoFillUsername\": ${c.autoFillUsername},")
        appendLine("  \"hostname\": \"${esc(c.hostname)}\",")
        appendLine("  \"kernelReleaseSpoof\": \"${esc(c.kernelReleaseSpoof)}\",")
        appendLine("  \"link2SymlinkEnabled\": ${c.link2SymlinkEnabled},")
        appendLine("  \"customDnsServers\": [${c.customDnsServers.joinToString(", ") { "\"${esc(it)}\"" }}],")
        appendLine("  \"biometricLockEnabled\": ${c.biometricLockEnabled},")
        appendLine("  \"ephemeralSandboxMode\": ${c.ephemeralSandboxMode},")
        appendLine("  \"cpuAffinityTier\": \"${esc(c.cpuAffinityTier)}\",")
        appendLine("  \"thermalGuardEnabled\": ${c.thermalGuardEnabled},")
        appendLine("  \"mesaShaderCacheMaxSize\": \"${esc(c.mesaShaderCacheMaxSize)}\",")
        appendLine("  \"createdAtMs\": ${c.createdAtMs}")
        appendLine("}")
    }

    fun deserializeJson(json: String, fallbackContainerId: String = "linux_1"): SnapLinuxContainerConfig {
        fun str(key: String, def: String): String = extractStringField(json, key) ?: def
        fun intVal(key: String, def: Int): Int = extractNumberField(json, key)?.toIntOrNull() ?: def
        fun longVal(key: String, def: Long): Long = extractNumberField(json, key)?.toLongOrNull() ?: def
        fun boolVal(key: String, def: Boolean): Boolean = extractBooleanField(json, key) ?: def
        fun strList(key: String): List<String> = extractStringArrayField(json, key)

        val envMap = linkedMapOf<String, String>()
        strList("customEnvVars").forEach { entry ->
            val eq = entry.indexOf('=')
            if (eq > 0) envMap[entry.substring(0, eq).trim()] = entry.substring(eq + 1)
        }
        val themeRaw = str("themeId", SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN.id)
        val theme = SnapOsThemeAndBrandingEngine.SnapOsThemeId.entries.firstOrNull { it.id == themeRaw }
            ?: SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN

        return SnapLinuxContainerConfig(
            containerId = str("containerId", fallbackContainerId),
            name = str("name", fallbackContainerId.replace('_', ' ')),
            distroId = str("distroId", "alpine_3_21"),
            desktopProfileId = str("desktopProfileId", SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20.id),
            resolutionPresetId = str("resolutionPresetId", ResolutionPreset.HD_720P.id),
            screenWidth = intVal("screenWidth", 1280).coerceIn(480, 4096),
            screenHeight = intVal("screenHeight", 720).coerceIn(480, 2160),
            dpi = intVal("dpi", 120).coerceIn(96, 240),
            scalingMode = DisplayScalingMode.fromId(str("scalingMode", DisplayScalingMode.ASPECT_FIT.id)),
            displayBackend = LinuxDisplayBackend.fromId(str("displayBackend", LinuxDisplayBackend.XORG_NATIVE_VNC.id)),
            vsyncEnabled = boolVal("vsyncEnabled", true),
            autoFullscreenLandscape = boolVal("autoFullscreenLandscape", false),
            autoFitOrientation = boolVal("autoFitOrientation", true),
            showLivePerfHud = boolVal("showLivePerfHud", true),
            autoSyncClipboard = boolVal("autoSyncClipboard", true),
            desktopLayout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.fromId(str("desktopLayout", "win11_centered")),
            themeId = theme,
            accentColorHex = str("accentColorHex", "#0EA5E9"),
            enableConkyHud = boolVal("enableConkyHud", false),
            gpuBackend = LinuxGpuBackend.fromId(str("gpuBackend", LinuxGpuBackend.AUTO.id)),
            powerProfile = LinuxPowerProfile.fromId(str("powerProfile", LinuxPowerProfile.BALANCED.id)),
            enableMangoHud = boolVal("enableMangoHud", false),
            prewireSteamBox64 = boolVal("prewireSteamBox64", false),
            safeModeForced = boolVal("safeModeForced", false),
            forceNoSeccomp = boolVal("forceNoSeccomp", true),
            isMasterTemplateSource = boolVal("isMasterTemplateSource", false),
            pulseAudioEnabled = boolVal("pulseAudioEnabled", true),
            audioLatencyPresetId = str("audioLatencyPresetId", "balanced_80"),
            micPassthroughEnabled = boolVal("micPassthroughEnabled", false),
            preferredInputMode = str("preferredInputMode", "auto"),
            mountSnapShared = boolVal("mountSnapShared", true),
            mountWineDrives = boolVal("mountWineDrives", true),
            extraBindMounts = strList("extraBindMounts"),
            customEnvVars = envMap,
            onBootScript = str("onBootScript", ""),
            linuxUserName = str("linuxUserName", "root"),
            passwordlessAccount = boolVal("passwordlessAccount", true),
            autoFillUsername = boolVal("autoFillUsername", true),
            hostname = str("hostname", "snapos-linux"),
            kernelReleaseSpoof = str("kernelReleaseSpoof", "6.6.0-snapos"),
            link2SymlinkEnabled = boolVal("link2SymlinkEnabled", true),
            customDnsServers = strList("customDnsServers"),
            biometricLockEnabled = boolVal("biometricLockEnabled", false),
            ephemeralSandboxMode = boolVal("ephemeralSandboxMode", false),
            cpuAffinityTier = str("cpuAffinityTier", "balanced"),
            thermalGuardEnabled = boolVal("thermalGuardEnabled", true),
            mesaShaderCacheMaxSize = str("mesaShaderCacheMaxSize", "512M"),
            createdAtMs = longVal("createdAtMs", System.currentTimeMillis())
        )
    }

    private fun esc(s: String): String = buildString(s.length + 8) {
        s.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun extractStringField(json: String, key: String): String? {
        val pattern = "\"$key\""
        val idx = json.indexOf(pattern)
        if (idx < 0) return null
        val colon = json.indexOf(':', idx + pattern.length)
        if (colon < 0) return null
        var i = colon + 1
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') return null
        return readQuotedString(json, i).first
    }

    private fun extractNumberField(json: String, key: String): String? {
        val pattern = "\"$key\""
        val idx = json.indexOf(pattern)
        if (idx < 0) return null
        val colon = json.indexOf(':', idx + pattern.length)
        if (colon < 0) return null
        var i = colon + 1
        while (i < json.length && json[i].isWhitespace()) i++
        val start = i
        while (i < json.length && (json[i].isDigit() || json[i] == '-' || json[i] == '.')) i++
        return if (i > start) json.substring(start, i) else null
    }

    private fun extractBooleanField(json: String, key: String): Boolean? {
        val pattern = "\"$key\""
        val idx = json.indexOf(pattern)
        if (idx < 0) return null
        val colon = json.indexOf(':', idx + pattern.length)
        if (colon < 0) return null
        var i = colon + 1
        while (i < json.length && json[i].isWhitespace()) i++
        return when {
            json.startsWith("true", i) -> true
            json.startsWith("false", i) -> false
            else -> null
        }
    }

    private fun extractStringArrayField(json: String, key: String): List<String> {
        val pattern = "\"$key\""
        val idx = json.indexOf(pattern)
        if (idx < 0) return emptyList()
        val bracket = json.indexOf('[', idx + pattern.length)
        if (bracket < 0) return emptyList()
        val list = mutableListOf<String>()
        var i = bracket + 1
        while (i < json.length) {
            when (json[i]) {
                ']' -> return list
                '"' -> {
                    val (v, nextIdx) = readQuotedString(json, i)
                    list += v
                    i = nextIdx
                }
                else -> i++
            }
        }
        return list
    }

    private fun readQuotedString(json: String, startQuote: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = startQuote + 1
        while (i < json.length) {
            val c = json[i]
            if (c == '\\' && i + 1 < json.length) {
                when (val n = json[i + 1]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    '/' -> sb.append('/')
                    else -> sb.append(n)
                }
                i += 2
            } else if (c == '"') {
                return sb.toString() to (i + 1)
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString() to json.length
    }
}
