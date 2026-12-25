package com.ruralerides.snapvm.engine

import android.app.Activity
import android.app.GameManager
import android.app.GameState
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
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

    enum class MemoryPressureLevel(val label: String, val isWarning: Boolean) {
        HEALTHY("Healthy", false),
        MODERATE("Moderate", false),
        HIGH("High — Trimming Caches", true),
        CRITICAL("Critical — Save Work (Pre-LMKD)", true)
    }

    data class HostMemoryHeadroom(
        val memAvailableMb: Int,
        val memTotalMb: Int
    ) {
        val availablePercent: Int
            get() = if (memTotalMb > 0) ((memAvailableMb * 100L) / memTotalMb).toInt().coerceIn(0, 100) else 100
    }

    data class OomShieldEvaluation(
        val pressure: MemoryPressureLevel,
        val memAvailableMb: Int,
        val memTotalMb: Int,
        val shouldPurgeCaches: Boolean,
        val shouldShrinkQemuBalloon: Boolean,
        val warningMessage: String?
    )

    data class ResourceFocusState(
        val isBoostActive: Boolean = false,
        val adpfSessionActive: Boolean = false,
        val sustainedPerformanceActive: Boolean = false,
        val gameStateActive: Boolean = false,
        val thermalLevel: ThermalLevel = ThermalLevel.UNKNOWN,
        val thermalHeadroom: Float = Float.NaN,
        val lastReclaimedBytes: Long = 0L,
        val idleEnginesPaused: Int = 0,
        val memAvailableMb: Int = 0,
        val memTotalMb: Int = 0,
        val memoryPressureLevel: MemoryPressureLevel = MemoryPressureLevel.HEALTHY,
        val oomShieldWarning: String? = null,
        val qmpBalloonReclaimCount: Int = 0,
        val autoPauseOnScreenOffEnabled: Boolean = true,
        val isScreenOffPaused: Boolean = false,
        val thermalWarningPill: String? = null,
        val statusSummary: String = "Idle — tap Resource Focus to boost active VM/Linux/Wine threads",
        val lastUpdatedMs: Long = 0L
    ) {
        val recommendedPollingDelayMs: Long
            get() = when {
                isScreenOffPaused -> 6000L
                thermalHeadroom.isFinite() && thermalHeadroom >= 0.95f -> 5000L
                thermalHeadroom.isFinite() && thermalHeadroom >= 0.85f -> 3000L
                else -> 1000L * thermalLevel.pollIntervalMultiplier.coerceAtLeast(1)
            }
    }

    data class FocusChecklistItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val actionLabel: String,
        val settingsAction: String
    )

    private const val PREFS_NAME = "snap_resource_focus_prefs"
    private const val KEY_AUTO_PAUSE_SCREEN_OFF = "auto_pause_on_screen_off"

    private val _state = MutableStateFlow(ResourceFocusState())
    val state: StateFlow<ResourceFocusState> = _state.asStateFlow()

    private var activeAdpfSession: PerformanceHintManager.Session? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var registeredPowerManager: PowerManager? = null
    private var screenStateReceiver: BroadcastReceiver? = null
    @Volatile
    private var qmpBalloonReclaimCallback: ((memAvailableMb: Int) -> Boolean)? = null
    @Volatile
    private var qemuPauseCallback: (() -> Boolean)? = null
    @Volatile
    private var qemuResumeCallback: (() -> Boolean)? = null

    /**
     * Registers an active QEMU QMP balloon reclaim callback invoked automatically by
     * SnapGovernor's Predictive OOM Shield when host `MemAvailable` or `onTrimMemory` drops low.
     */
    fun registerQmpBalloonReclaimCallback(callback: ((memAvailableMb: Int) -> Boolean)?) {
        qmpBalloonReclaimCallback = callback
    }

    /**
     * Registers active QEMU QMP `stop`/`cont` callbacks invoked by Screen-Off Auto-Pause.
     */
    fun registerQemuPauseResumeCallbacks(
        onPause: (() -> Boolean)?,
        onResume: (() -> Boolean)?
    ) {
        qemuPauseCallback = onPause
        qemuResumeCallback = onResume
    }

    fun setAutoPauseOnScreenOff(context: Context?, enabled: Boolean) {
        context?.applicationContext
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(KEY_AUTO_PAUSE_SCREEN_OFF, enabled)
            ?.apply()
        _state.value = _state.value.copy(autoPauseOnScreenOffEnabled = enabled)
        if (!enabled && _state.value.isScreenOffPaused) {
            onScreenOffStateChanged(screenOff = false)
        }
    }

    /**
     * Registers a process-wide `ACTION_SCREEN_OFF` / `ACTION_USER_PRESENT` receiver so
     * pocketed phones cleanly pause QEMU via QMP `stop` and throttle X11 present loops.
     */
    fun installScreenOffLifecycleGuard(context: Context) {
        val appContext = context.applicationContext ?: context
        val savedEnabled = runCatching {
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_PAUSE_SCREEN_OFF, true)
        }.getOrDefault(true)
        _state.value = _state.value.copy(autoPauseOnScreenOffEnabled = savedEnabled)
        if (screenStateReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> onScreenOffStateChanged(screenOff = true)
                    Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> onScreenOffStateChanged(screenOff = false)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
            screenStateReceiver = receiver
        }
    }

    /**
     * Deterministic Screen-Off / Resume handler (also directly unit-testable on JVM).
     */
    fun onScreenOffStateChanged(screenOff: Boolean): Boolean {
        val cur = _state.value
        if (screenOff) {
            if (!cur.autoPauseOnScreenOffEnabled) return false
            if (cur.isScreenOffPaused) return true
            GlobalFrameTelemetryRegistry.setGlobalScreenOffPaused(true)
            runCatching { qemuPauseCallback?.invoke() }
            _state.value = cur.copy(
                isScreenOffPaused = true,
                statusSummary = "Screen Off — Auto-Paused VM & throttled X11 to prevent overheating",
                lastUpdatedMs = System.currentTimeMillis()
            )
            return true
        } else {
            if (!cur.isScreenOffPaused) return false
            GlobalFrameTelemetryRegistry.setGlobalScreenOffPaused(false)
            runCatching { qemuResumeCallback?.invoke() }
            _state.value = cur.copy(
                isScreenOffPaused = false,
                statusSummary = "Resumed active display & VM clocks",
                lastUpdatedMs = System.currentTimeMillis()
            )
            return true
        }
    }

    /**
     * Evaluates `PowerManager.getThermalHeadroom()` thresholds and produces a non-intrusive
     * thermal warning pill before Android's thermal daemon slashes CPU clocks.
     */
    fun evaluateThermalHeadroomPill(headroom: Float, level: ThermalLevel): String? {
        if (headroom.isFinite()) {
            val pct = (headroom * 100f).toInt().coerceIn(0, 200)
            return when {
                headroom >= 0.95f -> "Thermal Shield (${pct}%) — Stepping Down UI"
                headroom >= 0.85f -> "Warm (${pct}%) — Conserving Clocks"
                else -> null
            }
        }
        return when (level) {
            ThermalLevel.CRITICAL -> "Critical Temp — Cooling Down"
            ThermalLevel.SEVERE -> "Thermal Throttling — Saving Power"
            ThermalLevel.MODERATE -> "Warm — Reduced Telemetry Poll"
            else -> null
        }
    }

    fun readHostMemoryHeadroom(procMemInfo: java.io.File = java.io.File("/proc/meminfo")): HostMemoryHeadroom {
        var totalKb = 0L
        var availKb = 0L
        var freeKb = 0L
        var cachedKb = 0L
        runCatching {
            if (procMemInfo.isFile && procMemInfo.canRead()) {
                procMemInfo.forEachLine { line ->
                    val colon = line.indexOf(':')
                    if (colon <= 0) return@forEachLine
                    val key = line.substring(0, colon).trim()
                    val num = line.substring(colon + 1).trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: return@forEachLine
                    when (key) {
                        "MemTotal" -> totalKb = num
                        "MemAvailable" -> availKb = num
                        "MemFree" -> freeKb = num
                        "Cached" -> cachedKb = num
                    }
                }
            }
        }
        val resolvedAvailKb = if (availKb > 0L) availKb else (freeKb + cachedKb)
        return HostMemoryHeadroom(
            memAvailableMb = (resolvedAvailKb / 1024L).toInt().coerceAtLeast(0),
            memTotalMb = (totalKb / 1024L).toInt().coerceAtLeast(0)
        )
    }

    fun evaluateOomShield(
        memAvailableMb: Int,
        memTotalMb: Int,
        trimMemoryLevel: Int = 0
    ): OomShieldEvaluation {
        val pct = if (memTotalMb > 0) ((memAvailableMb * 100L) / memTotalMb).toInt() else 100
        val isCriticalTrim = trimMemoryLevel >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        val isLowTrim = trimMemoryLevel >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        val pressure = when {
            isCriticalTrim || (memTotalMb > 0 && (memAvailableMb < 384 || pct < 7)) ->
                MemoryPressureLevel.CRITICAL
            isLowTrim || (memTotalMb > 0 && (memAvailableMb < 768 || pct < 12)) ->
                MemoryPressureLevel.HIGH
            memTotalMb > 0 && (memAvailableMb < 1280 || pct < 20) ->
                MemoryPressureLevel.MODERATE
            else -> MemoryPressureLevel.HEALTHY
        }
        val warning = when (pressure) {
            MemoryPressureLevel.CRITICAL ->
                "Low RAM (${memAvailableMb} MB free) — save your work now; Android LMKD may reclaim memory."
            MemoryPressureLevel.HIGH ->
                "Memory pressure high (${memAvailableMb} MB free) — SnapGovernor trimmed caches & signaled balloon."
            else -> null
        }
        return OomShieldEvaluation(
            pressure = pressure,
            memAvailableMb = memAvailableMb,
            memTotalMb = memTotalMb,
            shouldPurgeCaches = pressure == MemoryPressureLevel.HIGH || pressure == MemoryPressureLevel.CRITICAL,
            shouldShrinkQemuBalloon = pressure == MemoryPressureLevel.HIGH || pressure == MemoryPressureLevel.CRITICAL,
            warningMessage = warning
        )
    }

    /**
     * Live `ComponentCallbacks2.onTrimMemory` & periodic `/proc/meminfo` OOM Shield entry point.
     * Proactively purges Scudo allocator pages + temp caches, triggers optional QEMU QMP balloon
     * reclaim, and emits a pre-LMKD warning before Android kills an active container/VM.
     */
    fun onHostTrimMemoryOrSample(
        context: Context? = null,
        trimMemoryLevel: Int = 0,
        memHeadroomOverride: HostMemoryHeadroom? = null
    ): OomShieldEvaluation {
        val headroom = memHeadroomOverride ?: readHostMemoryHeadroom()
        val eval = evaluateOomShield(headroom.memAvailableMb, headroom.memTotalMb, trimMemoryLevel)
        var reclaimed = 0L
        var balloonTriggered = false

        if (eval.shouldPurgeCaches) {
            runCatching {
                com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.onTrimMemory(
                    if (trimMemoryLevel > 0) trimMemoryLevel else android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                )
            }
            if (context != null) {
                runCatching {
                    val cacheDir = (context.applicationContext ?: context).cacheDir
                    cacheDir?.listFiles()?.filter { it.isFile && (it.name.endsWith(".tmp") || it.name.endsWith(".part")) }?.forEach { f ->
                        val sz = f.length()
                        if (f.delete()) reclaimed += sz
                    }
                }
            }
        }
        if (eval.shouldShrinkQemuBalloon) {
            balloonTriggered = runCatching {
                qmpBalloonReclaimCallback?.invoke(headroom.memAvailableMb) == true
            }.getOrDefault(false)
        }

        val current = _state.value
        var sampledHeadroom = current.thermalHeadroom
        var sampledThermal = current.thermalLevel
        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = runCatching {
                (context.applicationContext ?: context).getSystemService(Context.POWER_SERVICE) as? PowerManager
            }.getOrNull()
            if (pm != null) {
                sampledThermal = runCatching { mapThermalStatus(pm.currentThermalStatus) }.getOrDefault(sampledThermal)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    sampledHeadroom = runCatching { pm.getThermalHeadroom(10) }.getOrDefault(sampledHeadroom)
                }
            }
        }
        val pill = evaluateThermalHeadroomPill(sampledHeadroom, sampledThermal)
        _state.value = current.copy(
            memAvailableMb = headroom.memAvailableMb,
            memTotalMb = headroom.memTotalMb,
            memoryPressureLevel = eval.pressure,
            oomShieldWarning = eval.warningMessage,
            thermalLevel = sampledThermal,
            thermalHeadroom = sampledHeadroom,
            thermalWarningPill = pill,
            lastReclaimedBytes = current.lastReclaimedBytes + reclaimed,
            qmpBalloonReclaimCount = current.qmpBalloonReclaimCount + if (balloonTriggered) 1 else 0,
            lastUpdatedMs = System.currentTimeMillis()
        )
        return eval
    }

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

    data class PhantomProcessStatus(
        val activeChildCount: Int,
        val limit: Int = PHANTOM_PROCESS_LIMIT,
        val isWarning: Boolean = activeChildCount >= PHANTOM_WARN_THRESHOLD,
        val isCritical: Boolean = activeChildCount >= PHANTOM_CRITICAL_THRESHOLD,
        val topProcessNames: List<String> = emptyList()
    ) {
        val summary: String
            get() = when {
                isCritical -> "CRITICAL: $activeChildCount/$limit processes — Android 12–16 Phantom Process Killer may terminate VMs!"
                isWarning -> "WARNING: $activeChildCount/$limit processes — approaching Android's 32-process ceiling."
                else -> "Healthy: $activeChildCount/$limit active app/child processes."
            }
    }

    const val PHANTOM_PROCESS_LIMIT = 32
    const val PHANTOM_WARN_THRESHOLD = 22
    const val PHANTOM_CRITICAL_THRESHOLD = 28

    fun probePhantomProcessStatus(procRoot: File = File("/proc")): PhantomProcessStatus {
        val myUid = runCatching { Process.myUid() }.getOrDefault(-1)
        val myPid = runCatching { Process.myPid() }.getOrDefault(-1)
        val names = mutableListOf<String>()
        runCatching {
            val entries = procRoot.listFiles { f -> f.isDirectory && f.name.all { it.isDigit() } } ?: return@runCatching
            for (dir in entries) {
                val pid = dir.name.toIntOrNull() ?: continue
                if (pid == myPid) continue
                val statusFile = File(dir, "status")
                if (!statusFile.isFile) continue
                val lines = runCatching { statusFile.readLines() }.getOrNull() ?: continue
                var uidMatch = myUid < 0
                var procName = ""
                for (line in lines) {
                    if (myUid >= 0 && line.startsWith("Uid:")) {
                        val realUid = line.removePrefix("Uid:").trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
                        if (realUid == myUid) uidMatch = true else break
                    } else if (line.startsWith("Name:")) {
                        procName = line.removePrefix("Name:").trim()
                    }
                    if (uidMatch && procName.isNotEmpty()) break
                }
                if (uidMatch && procName.isNotEmpty()) names.add(procName)
            }
        }
        return PhantomProcessStatus(
            activeChildCount = names.size,
            topProcessNames = names.groupingBy { it }.eachCount().entries
                .sortedByDescending { it.value }
                .take(4)
                .map { if (it.value > 1) "${it.key}×${it.value}" else it.key }
        )
    }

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
