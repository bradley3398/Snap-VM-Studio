package com.ruralerides.snapvm.engine

import android.app.Activity
import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

/**
 * SnapVM Studio v79 — Real Android Resource Focus & Performance Boost Engine.
 *
 * Strictly Google Play Policy & Creator Program compliant:
 *   • NO `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` permission
 *   • NO fake RAM booster / task-killer claims
 *   • Uses real Android platform APIs with null-safe Android 9.0–17 (API 28–37+, minSdk 24 floor) guards:
 *       1. Android ADPF (`PerformanceHintManager.createHintSession`, API 31+)
 *       2. `Window.setSustainedPerformanceMode(true)` when supported (API 24+ / Android 9.0+)
 *       3. `GameManager.setGameState(MODE_GAMEPLAY_UNINTERRUPTIBLE)` (API 33+)
 *       4. `PowerManager.getThermalHeadroom` & `addThermalStatusListener` (API 29/30+)
 *       5. One-tap deep links to Android system Focus settings & ARR/Live Updates parity (API 35–37+)
 *       6. Real internal cache reclamation + idle engine pause callbacks
 */
object SnapResourceFocusEngine {

    enum class ThermalLevel(val label: String, val pollIntervalMultiplier: Int, val shouldReduceEffects: Boolean) {
        NORMAL("Nominal", 1, false),
        LIGHT("Warm", 2, false),
        MODERATE("Hot — Saving Power", 3, true),
        SEVERE("Throttling", 4, true),
        CRITICAL("Critical — Cool Down", 6, true),
        UNKNOWN("Monitoring", 1, false)
    }

    data class ResourceFocusState(
        val isBoostActive: Boolean = false,
        val adpfSessionActive: Boolean = false,
        val sustainedPerformanceActive: Boolean = false,
        val gameStateActive: Boolean = false,
        val thermalLevel: ThermalLevel = ThermalLevel.UNKNOWN,
        val thermalHeadroom: Float = Float.NaN,
        val lastReclaimedBytes: Long = 0L,
        val idleEnginesPaused: Int = 0,
        val statusSummary: String = "Idle — tap Resource Focus to boost active VM/Linux/Wine threads",
        val lastUpdatedMs: Long = 0L
    ) {
        val recommendedPollingDelayMs: Long
            get() = 1000L * thermalLevel.pollIntervalMultiplier.coerceAtLeast(1)
    }

    data class FocusChecklistItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val actionLabel: String,
        val settingsAction: String
    )

    private val _state = MutableStateFlow(ResourceFocusState())
    val state: StateFlow<ResourceFocusState> = _state.asStateFlow()

    private var activeAdpfSession: PerformanceHintManager.Session? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var registeredPowerManager: PowerManager? = null

    /**
     * Pure API-level capability snapshot useful for both diagnostics and unit testing.
     */
    data class CapabilityReport(
        val apiLevel: Int,
        val supportsSustainedPerformanceApi: Boolean,
        val supportsThermalStatusApi: Boolean,
        val supportsThermalHeadroomApi: Boolean,
        val supportsAdpfHintApi: Boolean,
        val supportsGameStateApi: Boolean,
        val supportsDisplayCutoutApi: Boolean = apiLevel >= Build.VERSION_CODES.P,
        val supportsArrSyncApi: Boolean = apiLevel >= 35,
        val supportsLiveUpdatesApi: Boolean = apiLevel >= 36,
        val androidOsGenerationLabel: String = UniversalDeviceProfileEngine.classifyAndroidOsGeneration(apiLevel).label
    )

    fun evaluateCapabilities(apiLevel: Int): CapabilityReport = CapabilityReport(
        apiLevel = apiLevel,
        supportsSustainedPerformanceApi = apiLevel >= Build.VERSION_CODES.N,
        supportsThermalStatusApi = apiLevel >= Build.VERSION_CODES.Q,
        supportsThermalHeadroomApi = apiLevel >= Build.VERSION_CODES.R,
        supportsAdpfHintApi = apiLevel >= Build.VERSION_CODES.S,
        supportsGameStateApi = apiLevel >= Build.VERSION_CODES.TIRAMISU,
        supportsDisplayCutoutApi = apiLevel >= Build.VERSION_CODES.P,
        supportsArrSyncApi = apiLevel >= 35,
        supportsLiveUpdatesApi = apiLevel >= 36,
        androidOsGenerationLabel = UniversalDeviceProfileEngine.classifyAndroidOsGeneration(apiLevel).label
    )

    fun mapThermalStatus(rawStatus: Int): ThermalLevel = when (rawStatus) {
        PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NORMAL
        PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
        PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
        PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
        PowerManager.THERMAL_STATUS_CRITICAL,
        PowerManager.THERMAL_STATUS_EMERGENCY,
        PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalLevel.CRITICAL
        else -> ThermalLevel.UNKNOWN
    }

    fun getBackgroundFocusChecklist(): List<FocusChecklistItem> = listOf(
        FocusChecklistItem(
            id = "dnd",
            title = "Do Not Disturb",
            subtitle = "Silence background pop-ups and heads-up interruptions during sessions.",
            actionLabel = "Open DND Settings",
            settingsAction = Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
        ),
        FocusChecklistItem(
            id = "battery",
            title = "Battery Usage (Unrestricted)",
            subtitle = "Manually set SnapVM Studio to Unrestricted so Android doesn't throttle active VMs.",
            actionLabel = "App Battery Settings",
            settingsAction = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        ),
        FocusChecklistItem(
            id = "dev_opts",
            title = "Background Process Limit",
            subtitle = "Optional: open Developer Options to limit idle background apps on low-RAM phones.",
            actionLabel = "Developer Options",
            settingsAction = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        )
    )

    val ADVANCED_ADB_SHIZUKU_GUIDE: String = """
Optional Power-User Focus (No Root Required — ADB or Shizuku)
Run from a paired computer or Shizuku terminal to pause noisy non-essential apps during heavy VM sessions:
  • Pause Phantom Process Killer ceiling (Android 12–17+):
    adb shell device_config put activity_manager max_phantom_processes 2147483647
  • Disable Android child-process sync throttling:
    adb shell settings put global settings_enable_monitor_phantom_procs false
  • Inspect live thermal state:
    adb shell dumpsys thermalservice
  • Revert anytime by rebooting or setting max_phantom_processes back to 32.
SnapVM Studio NEVER silently kills third-party apps or requests banned permissions.
""".trimIndent()

    /**
     * Activates real Android ADPF, sustained performance, GameState, thermal monitoring,
     * and internal cache reclamation. Safe to call on Android 9.0–17+ (API 24–37+) including Watch/TV/null services.
     */
    fun engageFocus(
        context: Context,
        activity: Activity? = null,
        workerThreadIds: IntArray = intArrayOf(Process.myTid()),
        targetFrameTimeMs: Long = 16L,
        reclaimInternalCaches: (() -> Long)? = null,
        pauseIdleEngines: (() -> Int)? = null
    ): ResourceFocusState {
        val appContext = context.applicationContext ?: context
        val caps = evaluateCapabilities(Build.VERSION.SDK_INT)

        // 1. Reclaim internal SnapVM resources (idle engines + expendable caches)
        val pausedCount = runCatching { pauseIdleEngines?.invoke() ?: 0 }.getOrDefault(0)
        val reclaimedBytes = runCatching {
            var total = reclaimInternalCaches?.invoke() ?: 0L
            val tempCache = appContext.cacheDir
            if (tempCache != null && tempCache.isDirectory) {
                tempCache.listFiles()?.filter { it.isFile && it.name.endsWith(".tmp") }?.forEach { tmp ->
                    val sz = tmp.length()
                    if (tmp.delete()) total += sz
                }
            }
            total
        }.getOrDefault(0L)

        // 2. Sustained Performance Mode (where supported by OEM power HAL)
        var sustainedActive = false
        val powerManager = runCatching {
            appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }.getOrNull()
        if (caps.supportsSustainedPerformanceApi && activity != null && powerManager != null) {
            sustainedActive = runCatching {
                if (powerManager.isSustainedPerformanceModeSupported) {
                    activity.window?.setSustainedPerformanceMode(true)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }

        // 3. Android ADPF PerformanceHintManager Session (API 31+)
        var adpfActive = false
        if (caps.supportsAdpfHintApi) {
            adpfActive = runCatching {
                closeAdpfSessionLocked()
                val phm = appContext.getSystemService(Context.PERFORMANCE_HINT_SERVICE) as? PerformanceHintManager
                val validTids = workerThreadIds.filter { it > 0 }.distinct().toIntArray()
                if (phm != null && validTids.isNotEmpty()) {
                    val targetNs = TimeUnit.MILLISECONDS.toNanos(targetFrameTimeMs.coerceIn(8L, 100L))
                    activeAdpfSession = phm.createHintSession(validTids, targetNs)
                    activeAdpfSession != null
                } else {
                    false
                }
            }.getOrDefault(false)
        }

        // 4. Android 13+ GameManager.setGameState (null-safe for non-game/Watch devices)
        var gameStateActive = false
        if (caps.supportsGameStateApi) {
            gameStateActive = runCatching {
                val gm = appContext.getSystemService(Context.GAME_SERVICE) as? GameManager
                if (gm != null) {
                    gm.setGameState(GameState(false, GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE))
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }

        // 5. Thermal headroom & status listener (API 29/30+)
        var thermalLevel = ThermalLevel.UNKNOWN
        var headroom = Float.NaN
        if (powerManager != null && caps.supportsThermalStatusApi) {
            thermalLevel = runCatching { mapThermalStatus(powerManager.currentThermalStatus) }
                .getOrDefault(ThermalLevel.UNKNOWN)
            registerThermalListenerLocked(powerManager)
        }
        if (powerManager != null && caps.supportsThermalHeadroomApi) {
            headroom = runCatching { powerManager.getThermalHeadroom(10) }.getOrDefault(Float.NaN)
        }

        val activeTags = buildList {
            if (adpfActive) add("ADPF")
            if (sustainedActive) add("Sustained")
            if (gameStateActive) add("GameState")
            if (pausedCount > 0) add("Paused $pausedCount idle")
            if (reclaimedBytes > 0L) add("Freed ${reclaimedBytes / 1024L} KB")
        }
        val summary = if (activeTags.isEmpty()) {
            "Resource Focus armed (thermal monitoring active)"
        } else {
            "Focus Active: ${activeTags.joinToString(" • ")}"
        }
        val updated = ResourceFocusState(
            isBoostActive = true,
            adpfSessionActive = adpfActive,
            sustainedPerformanceActive = sustainedActive,
            gameStateActive = gameStateActive,
            thermalLevel = thermalLevel,
            thermalHeadroom = headroom,
            lastReclaimedBytes = reclaimedBytes,
            idleEnginesPaused = pausedCount,
            statusSummary = summary,
            lastUpdatedMs = System.currentTimeMillis()
        )
        _state.value = updated
        return updated
    }

    /**
     * Reports actual frame/tick work duration to Android's ADPF Hint Session (API 31+).
     */
    fun reportWorkDurationNs(actualDurationNs: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && actualDurationNs > 0L) {
            runCatching {
                activeAdpfSession?.reportActualWorkDuration(actualDurationNs)
            }
        }
    }

    fun releaseFocus(context: Context, activity: Activity? = null): ResourceFocusState {
        val appContext = context.applicationContext ?: context
        val caps = evaluateCapabilities(Build.VERSION.SDK_INT)

        runCatching { closeAdpfSessionLocked() }
        runCatching { unregisterThermalListenerLocked() }

        if (caps.supportsSustainedPerformanceApi && activity != null) {
            runCatching { activity.window?.setSustainedPerformanceMode(false) }
        }
        if (caps.supportsGameStateApi) {
            runCatching {
                val gm = appContext.getSystemService(Context.GAME_SERVICE) as? GameManager
                gm?.setGameState(GameState(false, GameState.MODE_NONE))
            }
        }
        val cleared = ResourceFocusState(
            isBoostActive = false,
            thermalLevel = _state.value.thermalLevel,
            thermalHeadroom = _state.value.thermalHeadroom,
            statusSummary = "Idle — Resource Focus released cleanly",
            lastUpdatedMs = System.currentTimeMillis()
        )
        _state.value = cleared
        return cleared
    }

    fun buildSafeSettingsIntent(context: Context, item: FocusChecklistItem): Intent {
        return when (item.settingsAction) {
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS -> Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            )
            else -> Intent(item.settingsAction)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun openFocusSetting(context: Context, item: FocusChecklistItem): Boolean {
        return runCatching {
            context.startActivity(buildSafeSettingsIntent(context, item))
            true
        }.getOrElse {
            runCatching {
                val fallback = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
    }

    private fun registerThermalListenerLocked(powerManager: PowerManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        unregisterThermalListenerLocked()
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            val mapped = mapThermalStatus(status)
            val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { powerManager.getThermalHeadroom(10) }.getOrDefault(Float.NaN)
            } else {
                Float.NaN
            }
            _state.value = _state.value.copy(
                thermalLevel = mapped,
                thermalHeadroom = headroom,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
        runCatching {
            powerManager.addThermalStatusListener(listener)
            registeredPowerManager = powerManager
            thermalListener = listener
        }
    }

    private fun unregisterThermalListenerLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val listener = thermalListener
            val pm = registeredPowerManager
            if (listener != null && pm != null) {
                runCatching { pm.removeThermalStatusListener(listener) }
            }
        }
        thermalListener = null
        registeredPowerManager = null
    }

    private fun closeAdpfSessionLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { activeAdpfSession?.close() }
        }
        activeAdpfSession = null
    }
}
