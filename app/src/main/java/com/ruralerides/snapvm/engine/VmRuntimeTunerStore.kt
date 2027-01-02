package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.SharedPreferences

/**
 * Live runtime display path modes switchable on the fly without restarting QEMU.
 */
enum class LiveDisplayPathMode(val storageKey: String, val label: String) {
    AUTO_AHB_TO_MEMFD("AUTO_AHB_TO_MEMFD", "Auto (3D-AHB -> 2D-memfd)"),
    MEMFD_2D_SAFE("MEMFD_2D_SAFE", "2D-memfd Safe"),
    VNC_FALLBACK("VNC_FALLBACK", "VNC Fallback");

    companion object {
        fun fromKey(raw: String?): LiveDisplayPathMode =
            entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) } ?: AUTO_AHB_TO_MEMFD
    }
}

/**
 * Opt-in VMVGA / DXVK Vulkan ICD route for A/B testing without altering the default
 * Android `/system/lib64/libvulkan.so` boot path.
 */
enum class VmvgaVulkanIcdMode(val storageKey: String, val label: String) {
    SYSTEM_DEFAULT("SYSTEM_DEFAULT", "System Vulkan (Default)"),
    TURNIP_CUSTOM("TURNIP_CUSTOM", "Turnip / Custom ICD (A/B Test)");

    companion object {
        fun fromKey(raw: String?): VmvgaVulkanIcdMode =
            entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) } ?: SYSTEM_DEFAULT
    }
}

/**
 * 4-level trackpad ballistic acceleration profile applied immediately at runtime.
 */
enum class TrackpadAccelerationLevel(val storageKey: String, val label: String, val curveMultiplier: Float) {
    OFF("OFF", "Off", 0f),
    LOW("LOW", "Low", 0.55f),
    MEDIUM("MEDIUM", "Medium", 1.0f),
    HIGH("HIGH", "High", 1.45f);

    companion object {
        fun fromKey(raw: String?): TrackpadAccelerationLevel =
            entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) } ?: MEDIUM
    }
}

/**
 * Per-VM runtime tuner & auto-heal configuration persisted in SharedPreferences
 * (zero Room schema migration required).
 */
data class VmRuntimeTunerConfig(
    val preLaunchRamBoostEnabled: Boolean = true,
    val displayPathMode: LiveDisplayPathMode = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
    val refreshRateHz: Int = 60,
    val refreshHzExplicit: Boolean = false,
    val trackpadSpeed: Float = 1.4f,
    val trackpadAccelerationLevel: TrackpadAccelerationLevel = TrackpadAccelerationLevel.MEDIUM,
    val scrollSpeedMultiplier: Float = 1.0f,
    val longPressRightClickDelayMs: Int = 420,
    val directTouchOffsetX: Int = 0,
    val directTouchOffsetY: Int = 0,
    val autoHealAhbFallback: Boolean = false,
    val autoHealAhbReason: String? = null,
    val autoHealVncFallback: Boolean = false,
    val autoHealVncReason: String? = null,
    val vmvgaVulkanIcdMode: VmvgaVulkanIcdMode = VmvgaVulkanIcdMode.SYSTEM_DEFAULT,
    val vmvgaTurnipSysmemFallback: Boolean = false,
    val vmvgaForceSyncReadback: Boolean = false,
    val vmvgaD3d9AhbPresent: Boolean = false,
    val bootSplashOptInEnabled: Boolean = false,
    val bootSplashVesaMode: String = "640x480",
    val splashFallbackStockBios: Boolean = false,
    val splashFallbackReason: String? = null,
    // Opt-in TCG Hyper-FPS Lab (next launch; all OFF by default so vm_15 stays untouched)
    val tcgLeanCpuNoAvx: Boolean = false,
    val leanWindowsBusNoUhci: Boolean = false,
    val primeCore2VcpuTurbo: Boolean = false
) {
    val hasActiveAutoHealQuirk: Boolean
        get() = autoHealAhbFallback || autoHealVncFallback || splashFallbackStockBios

    fun isAhbAutoHealBypassedForTurnip(): Boolean =
        vmvgaVulkanIcdMode == VmvgaVulkanIcdMode.TURNIP_CUSTOM &&
            displayPathMode == LiveDisplayPathMode.AUTO_AHB_TO_MEMFD &&
            autoHealAhbFallback

    fun clamped(): VmRuntimeTunerConfig = copy(
        refreshRateHz = SnapQgeDisplayClient.normalizeRefreshRateHz(refreshRateHz),
        trackpadSpeed = trackpadSpeed.coerceIn(MIN_TRACKPAD_SPEED, MAX_TRACKPAD_SPEED),
        scrollSpeedMultiplier = scrollSpeedMultiplier.coerceIn(MIN_SCROLL_SPEED, MAX_SCROLL_SPEED),
        longPressRightClickDelayMs = longPressRightClickDelayMs.coerceIn(MIN_LONG_PRESS_MS, MAX_LONG_PRESS_MS),
        directTouchOffsetX = directTouchOffsetX.coerceIn(MIN_DIRECT_TOUCH_OFFSET_PX, MAX_DIRECT_TOUCH_OFFSET_PX),
        directTouchOffsetY = directTouchOffsetY.coerceIn(MIN_DIRECT_TOUCH_OFFSET_PX, MAX_DIRECT_TOUCH_OFFSET_PX)
    )

    /**
     * Resolves the effective display path for launch, honoring any non-destructive per-VM
     * Auto-Heal quirk saved after a previous compositor/socket fallback.
     * When [vmvgaVulkanIcdMode] is explicitly opted into [VmvgaVulkanIcdMode.TURNIP_CUSTOM],
     * a stale System-Vulkan [autoHealAhbFallback] quirk is bypassed so 3D-AHB can be A/B tested
     * cleanly without altering [VmvgaVulkanIcdMode.SYSTEM_DEFAULT] behavior.
     */
    fun effectiveLaunchDisplayPath(supportsAhbDirect: Boolean = true): LiveDisplayPathMode {
        val applyAutoHealAhb = autoHealAhbFallback && vmvgaVulkanIcdMode != VmvgaVulkanIcdMode.TURNIP_CUSTOM
        return when {
            displayPathMode == LiveDisplayPathMode.VNC_FALLBACK -> LiveDisplayPathMode.VNC_FALLBACK
            autoHealVncFallback -> LiveDisplayPathMode.VNC_FALLBACK
            displayPathMode == LiveDisplayPathMode.MEMFD_2D_SAFE -> LiveDisplayPathMode.MEMFD_2D_SAFE
            applyAutoHealAhb -> LiveDisplayPathMode.MEMFD_2D_SAFE
            !supportsAhbDirect -> LiveDisplayPathMode.MEMFD_2D_SAFE
            else -> LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
        }
    }

    /**
     * Returns true only when opt-in D3D9 Screen-Target -> AImageReader -> 3D-AHB presentation is
     * requested AND not auto-suppressed by 2D-memfd Safe, VNC Fallback, Force Sync Readback, or an
     * active Auto-Heal AHB quirk.
     */
    fun isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect: Boolean = true): Boolean {
        if (!vmvgaD3d9AhbPresent) return false
        if (vmvgaForceSyncReadback) return false
        return effectiveLaunchDisplayPath(supportsAhbDirect) == LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
    }

    /**
     * Merges live tuner touch/trackpad settings onto a [TouchCalibrationConfig] immediately.
     */
    fun applyToTouchCalibration(base: TouchCalibrationConfig): TouchCalibrationConfig {
        val c = clamped()
        return base.copy(
            pointerSpeedScale = c.trackpadSpeed,
            trackpadAcceleration = c.trackpadAccelerationLevel != TrackpadAccelerationLevel.OFF,
            trackpadAccelerationLevel = c.trackpadAccelerationLevel,
            scrollSpeedMultiplier = c.scrollSpeedMultiplier,
            longPressRightClickDelayMs = c.longPressRightClickDelayMs,
            directTouchOffsetX = c.directTouchOffsetX.toFloat(),
            directTouchOffsetY = c.directTouchOffsetY.toFloat()
        ).clamped()
    }

    companion object {
        const val MIN_TRACKPAD_SPEED = 0.4f
        const val MAX_TRACKPAD_SPEED = 3.0f
        const val MIN_SCROLL_SPEED = 0.5f
        const val MAX_SCROLL_SPEED = 3.0f
        const val MIN_LONG_PRESS_MS = 200
        const val MAX_LONG_PRESS_MS = 800
        const val MIN_DIRECT_TOUCH_OFFSET_PX = -20
        const val MAX_DIRECT_TOUCH_OFFSET_PX = 20
    }
}

/**
 * Lightweight SharedPreferences store backing per-VM Live Display & Input Tuner controls,
 * Pre-Launch RAM Boost toggle, and Per-VM Auto-Heal Quirk Memory.
 */
object VmRuntimeTunerStore {

    private const val PREFS_NAME = "snapvm_runtime_tuner_v1"
    private const val KEY_DEFAULT_RAM_BOOST = "default_pre_launch_ram_boost"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun prefix(vmId: Int): String = "vm_${vmId}_"

    fun getDefaultPreLaunchRamBoost(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DEFAULT_RAM_BOOST, true)

    fun setDefaultPreLaunchRamBoost(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DEFAULT_RAM_BOOST, enabled).apply()
    }

    fun load(context: Context, vmId: Int, fallbackRefreshHz: Int = 60): VmRuntimeTunerConfig {
        val sp = prefs(context)
        return loadFromPrefs(sp, vmId, fallbackRefreshHz)
    }

    fun loadFromPrefs(sp: SharedPreferences, vmId: Int, fallbackRefreshHz: Int = 60): VmRuntimeTunerConfig {
        val p = prefix(vmId)
        val defaultBoost = sp.getBoolean(KEY_DEFAULT_RAM_BOOST, true)
        val explicitRefresh = sp.getBoolean("${p}refresh_hz_explicit", false)
        val fallbackNormalized = SnapQgeDisplayClient.normalizeDefaultRefreshRateHz(fallbackRefreshHz, explicitRefresh)
        val rawRefresh = if (sp.contains("${p}refresh_hz")) {
            sp.getInt("${p}refresh_hz", fallbackNormalized)
        } else {
            fallbackNormalized
        }
        val resolvedRefreshHz = SnapQgeDisplayClient.normalizeDefaultRefreshRateHz(rawRefresh, explicitRefresh)
        return VmRuntimeTunerConfig(
            preLaunchRamBoostEnabled = sp.getBoolean("${p}ram_boost", defaultBoost),
            displayPathMode = LiveDisplayPathMode.fromKey(sp.getString("${p}display_path", null)),
            refreshRateHz = resolvedRefreshHz,
            refreshHzExplicit = explicitRefresh,
            trackpadSpeed = sp.getFloat("${p}tp_speed", 1.4f),
            trackpadAccelerationLevel = TrackpadAccelerationLevel.fromKey(sp.getString("${p}tp_accel", null)),
            scrollSpeedMultiplier = sp.getFloat("${p}scroll_speed", 1.0f),
            longPressRightClickDelayMs = sp.getInt("${p}long_press_ms", 420),
            directTouchOffsetX = sp.getInt("${p}dt_off_x", 0),
            directTouchOffsetY = sp.getInt("${p}dt_off_y", 0),
            autoHealAhbFallback = sp.getBoolean("${p}quirk_ahb_fb", false),
            autoHealAhbReason = sp.getString("${p}quirk_ahb_reason", null),
            autoHealVncFallback = sp.getBoolean("${p}quirk_vnc_fb", false),
            autoHealVncReason = sp.getString("${p}quirk_vnc_reason", null),
            vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.fromKey(sp.getString("${p}vmvga_vk_icd", null)),
            vmvgaTurnipSysmemFallback = sp.getBoolean("${p}vmvga_turnip_sysmem", false),
            vmvgaForceSyncReadback = sp.getBoolean("${p}vmvga_force_sync_rb", false),
            vmvgaD3d9AhbPresent = sp.getBoolean("${p}vmvga_d3d9_ahb_present", false),
            bootSplashOptInEnabled = sp.getBoolean("${p}boot_splash_optin", false),
            bootSplashVesaMode = SnapRealFirmwareEngine.BootSplashVesaMode.fromKey(
                sp.getString("${p}boot_splash_vesa", null)
            ).key,
            splashFallbackStockBios = sp.getBoolean("${p}quirk_splash_stock_bios", false),
            splashFallbackReason = sp.getString("${p}quirk_splash_stock_bios_reason", null),
            tcgLeanCpuNoAvx = sp.getBoolean("${p}tcg_lean_cpu_no_avx", false),
            leanWindowsBusNoUhci = sp.getBoolean("${p}lean_win_bus_no_uhci", false),
            primeCore2VcpuTurbo = sp.getBoolean("${p}prime_core_2vcpu_turbo", false)
        ).clamped()
    }

    fun save(context: Context, vmId: Int, config: VmRuntimeTunerConfig): VmRuntimeTunerConfig {
        return saveToPrefs(prefs(context), vmId, config)
    }

    fun saveToPrefs(sp: SharedPreferences, vmId: Int, config: VmRuntimeTunerConfig): VmRuntimeTunerConfig {
        val c = config.clamped()
        val p = prefix(vmId)
        sp.edit()
            .putBoolean("${p}ram_boost", c.preLaunchRamBoostEnabled)
            .putString("${p}display_path", c.displayPathMode.storageKey)
            .putInt("${p}refresh_hz", c.refreshRateHz)
            .putBoolean("${p}refresh_hz_explicit", c.refreshHzExplicit)
            .putFloat("${p}tp_speed", c.trackpadSpeed)
            .putString("${p}tp_accel", c.trackpadAccelerationLevel.storageKey)
            .putFloat("${p}scroll_speed", c.scrollSpeedMultiplier)
            .putInt("${p}long_press_ms", c.longPressRightClickDelayMs)
            .putInt("${p}dt_off_x", c.directTouchOffsetX)
            .putInt("${p}dt_off_y", c.directTouchOffsetY)
            .putBoolean("${p}quirk_ahb_fb", c.autoHealAhbFallback)
            .putString("${p}quirk_ahb_reason", c.autoHealAhbReason)
            .putBoolean("${p}quirk_vnc_fb", c.autoHealVncFallback)
            .putString("${p}quirk_vnc_reason", c.autoHealVncReason)
            .putString("${p}vmvga_vk_icd", c.vmvgaVulkanIcdMode.storageKey)
            .putBoolean("${p}vmvga_turnip_sysmem", c.vmvgaTurnipSysmemFallback)
            .putBoolean("${p}vmvga_force_sync_rb", c.vmvgaForceSyncReadback)
            .putBoolean("${p}vmvga_d3d9_ahb_present", c.vmvgaD3d9AhbPresent)
            .putBoolean("${p}boot_splash_optin", c.bootSplashOptInEnabled)
            .putString("${p}boot_splash_vesa", SnapRealFirmwareEngine.BootSplashVesaMode.fromKey(c.bootSplashVesaMode).key)
            .putBoolean("${p}quirk_splash_stock_bios", c.splashFallbackStockBios)
            .putString("${p}quirk_splash_stock_bios_reason", c.splashFallbackReason)
            .putBoolean("${p}tcg_lean_cpu_no_avx", c.tcgLeanCpuNoAvx)
            .putBoolean("${p}lean_win_bus_no_uhci", c.leanWindowsBusNoUhci)
            .putBoolean("${p}prime_core_2vcpu_turbo", c.primeCore2VcpuTurbo)
            .apply()
        return c
    }

    fun setPreLaunchRamBoost(context: Context, vmId: Int, enabled: Boolean) {
        val current = load(context, vmId)
        save(context, vmId, current.copy(preLaunchRamBoostEnabled = enabled))
    }

    fun recordAutoHealAhbFallback(
        context: Context,
        vmId: Int,
        reason: String,
        preserveExistingReason: Boolean = true
    ): VmRuntimeTunerConfig = recordAutoHealAhbFallbackInPrefs(
        sp = prefs(context),
        vmId = vmId,
        reason = reason,
        preserveExistingReason = preserveExistingReason
    )

    fun recordAutoHealAhbFallbackInPrefs(
        sp: SharedPreferences,
        vmId: Int,
        reason: String,
        preserveExistingReason: Boolean = true
    ): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId)
        val resolvedReason = if (
            preserveExistingReason &&
            current.autoHealAhbFallback &&
            !current.autoHealAhbReason.isNullOrBlank()
        ) {
            current.autoHealAhbReason
        } else {
            reason.take(120)
        }
        return saveToPrefs(
            sp,
            vmId,
            current.copy(
                autoHealAhbFallback = true,
                autoHealAhbReason = resolvedReason
            )
        )
    }

    fun recordAutoHealVncFallback(
        context: Context,
        vmId: Int,
        reason: String,
        preserveExistingReason: Boolean = true
    ): VmRuntimeTunerConfig = recordAutoHealVncFallbackInPrefs(
        sp = prefs(context),
        vmId = vmId,
        reason = reason,
        preserveExistingReason = preserveExistingReason
    )

    fun recordAutoHealVncFallbackInPrefs(
        sp: SharedPreferences,
        vmId: Int,
        reason: String,
        preserveExistingReason: Boolean = true
    ): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId)
        val resolvedReason = if (
            preserveExistingReason &&
            current.autoHealVncFallback &&
            !current.autoHealVncReason.isNullOrBlank()
        ) {
            current.autoHealVncReason
        } else {
            reason.take(120)
        }
        return saveToPrefs(
            sp,
            vmId,
            current.copy(
                autoHealVncFallback = true,
                autoHealVncReason = resolvedReason
            )
        )
    }

    fun recordSplashFallbackStockBios(
        context: Context,
        vmId: Int,
        reason: String
    ): VmRuntimeTunerConfig = recordSplashFallbackStockBiosInPrefs(
        sp = prefs(context),
        vmId = vmId,
        reason = reason
    )

    fun recordSplashFallbackStockBiosInPrefs(
        sp: SharedPreferences,
        vmId: Int,
        reason: String
    ): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId)
        return saveToPrefs(
            sp,
            vmId,
            current.copy(
                splashFallbackStockBios = true,
                splashFallbackReason = reason.take(140),
                bootSplashOptInEnabled = false
            )
        )
    }

    fun resetAutoHeal(context: Context, vmId: Int): VmRuntimeTunerConfig {
        return resetAutoHealInPrefs(prefs(context), vmId)
    }

    fun resetAutoHealInPrefs(sp: SharedPreferences, vmId: Int): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId)
        return saveToPrefs(
            sp,
            vmId,
            current.copy(
                displayPathMode = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
                autoHealAhbFallback = false,
                autoHealAhbReason = null,
                autoHealVncFallback = false,
                autoHealVncReason = null,
                splashFallbackStockBios = false,
                splashFallbackReason = null
            )
        )
    }

    fun clearAhbQuirk(context: Context, vmId: Int): VmRuntimeTunerConfig =
        clearAhbQuirkInPrefs(prefs(context), vmId)

    fun clearAhbQuirkInPrefs(sp: SharedPreferences, vmId: Int): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId)
        return saveToPrefs(
            sp,
            vmId,
            current.copy(
                autoHealAhbFallback = false,
                autoHealAhbReason = null
            )
        )
    }

    fun clearVncQuirk(context: Context, vmId: Int): VmRuntimeTunerConfig =
        clearVncQuirkInPrefs(prefs(context), vmId)

    fun clearVncQuirkInPrefs(sp: SharedPreferences, vmId: Int): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId)
        return saveToPrefs(
            sp,
            vmId,
            current.copy(
                autoHealVncFallback = false,
                autoHealVncReason = null
            )
        )
    }

    fun setDisplayPathMode(context: Context, vmId: Int, mode: LiveDisplayPathMode): VmRuntimeTunerConfig =
        setDisplayPathModeInPrefs(prefs(context), vmId, mode)

    fun setDisplayPathModeInPrefs(sp: SharedPreferences, vmId: Int, mode: LiveDisplayPathMode): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId)
        return saveToPrefs(sp, vmId, current.copy(displayPathMode = mode))
    }

    /**
     * Returns true when a saved Auto-Heal VNC fallback reason came from a stock QEMU binary
     * without embedded SnapQGE (should not trap QGE-capable `vmvga` launches on VNC).
     */
    fun isStaleStockQemuVncQuirkReason(reason: String?): Boolean {
        val r = reason?.lowercase() ?: return false
        return r.contains("stock qemu") || r.contains("snapqge socket timed out")
    }

    fun clearStaleStockQemuVncQuirk(context: Context, vmId: Int, fallbackRefreshHz: Int = 60): VmRuntimeTunerConfig {
        return clearStaleStockQemuVncQuirkInPrefs(prefs(context), vmId, fallbackRefreshHz)
    }

    fun clearStaleStockQemuVncQuirkInPrefs(
        sp: SharedPreferences,
        vmId: Int,
        fallbackRefreshHz: Int = 60
    ): VmRuntimeTunerConfig {
        val current = loadFromPrefs(sp, vmId, fallbackRefreshHz)
        if (!current.autoHealVncFallback || !isStaleStockQemuVncQuirkReason(current.autoHealVncReason)) {
            return current
        }
        return saveToPrefs(
            sp,
            vmId,
            current.copy(
                autoHealVncFallback = false,
                autoHealVncReason = null
            )
        )
    }
}
