package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Closed-loop adaptive Wine performance & thermal governor.
 *
 * Continuously balances responsiveness against device heat and battery drain by switching between:
 * - [GovernorState.BURST]: App launch, shader compilation bursts, or active touch/mouse/gamepad input.
 * - [GovernorState.BALANCED]: Normal interactive Windows desktop / gaming workloads.
 * - [GovernorState.ECO_IDLE]: Static desktop, reading, or screen-off (Pocket Battery Saver).
 * - [GovernorState.THERMAL_SHIELD]: Proactive step-down before Android thermal throttling or OOM kill.
 */
object SnapVmAdaptiveGovernor {

    enum class GovernorMode(val id: String, val label: String) {
        AUTO_SMART("auto_smart", "Auto Smart"),
        PERFORMANCE("performance", "Performance"),
        BATTERY_ECO("battery_eco", "Battery Eco");

        companion object {
            fun fromId(raw: String?): GovernorMode =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO_SMART
        }
    }

    enum class GovernorState(val label: String) {
        BURST("Burst"),
        BALANCED("Balanced"),
        ECO_IDLE("Eco Idle"),
        THERMAL_SHIELD("Thermal Shield")
    }

    data class TelemetryInput(
        val mode: GovernorMode = GovernorMode.AUTO_SMART,
        val nowMs: Long = System.currentTimeMillis(),
        val lastInputMs: Long = nowMs,
        val appLaunchBurstUntilMs: Long = 0L,
        val isShaderCompiling: Boolean = false,
        val cpuLoadPercent: Int = 25,
        val availableRamMb: Long = 3072L,
        val thermalStatus: Int = PowerManager.THERMAL_STATUS_NONE,
        val isScreenOff: Boolean = false,
        val pocketBatterySaverEnabled: Boolean = true,
        val thermalGuardEnabled: Boolean = true,
        val userFpsCap: Int = 60,
        val performanceCoreCount: Int = 4
    )

    data class GovernorDecision(
        val state: GovernorState,
        val targetFps: Int,
        val x11RedrawIntervalMs: Long,
        val dxvkCompilerThreads: Int,
        val preferPrimeCores: Boolean,
        val shouldHibernateBackgroundApps: Boolean,
        val reason: String
    )

    private val lastUserInputTimestampMs = AtomicLong(System.currentTimeMillis())
    private val launchBurstDeadlineMs = AtomicLong(0L)

    private val _currentDecision = MutableStateFlow(
        GovernorDecision(
            state = GovernorState.BALANCED,
            targetFps = 60,
            x11RedrawIntervalMs = 16L,
            dxvkCompilerThreads = 3,
            preferPrimeCores = true,
            shouldHibernateBackgroundApps = false,
            reason = "Initial balanced state"
        )
    )
    val currentDecision: StateFlow<GovernorDecision> = _currentDecision.asStateFlow()

    fun notifyUserInput(nowMs: Long = System.currentTimeMillis()) {
        lastUserInputTimestampMs.set(nowMs)
    }

    fun notifyAppLaunchBurst(durationMs: Long = 8_000L, nowMs: Long = System.currentTimeMillis()) {
        lastUserInputTimestampMs.set(nowMs)
        launchBurstDeadlineMs.set(nowMs + durationMs)
    }

    fun readCurrentThermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return PowerManager.THERMAL_STATUS_NONE
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
    }

    fun evaluate(input: TelemetryInput): GovernorDecision {
        val baseCap = if (input.userFpsCap > 0) input.userFpsCap else 60
        val perfCores = input.performanceCoreCount.coerceAtLeast(1)
        val idleMs = (input.nowMs - input.lastInputMs).coerceAtLeast(0L)
        val inLaunchBurst = input.nowMs < input.appLaunchBurstUntilMs

        // 1. Proactive Thermal Shield / Low-RAM OOM Protection (highest priority when enabled)
        val severeHeat = input.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        val criticalRam = input.availableRamMb in 1L..512L
        if (input.thermalGuardEnabled && (severeHeat || criticalRam)) {
            val throttledFps = when {
                input.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE || criticalRam -> minOf(baseCap, 30)
                else -> minOf(baseCap, 45)
            }
            val reason = if (criticalRam) {
                "Low free RAM (${input.availableRamMb} MB) — stepping down FPS & compiler threads"
            } else {
                "Device thermal status ${input.thermalStatus} — proactive thermal shield active"
            }
            return GovernorDecision(
                state = GovernorState.THERMAL_SHIELD,
                targetFps = throttledFps,
                x11RedrawIntervalMs = (1000L / throttledFps.coerceAtLeast(15)).coerceAtLeast(22L),
                dxvkCompilerThreads = 1,
                preferPrimeCores = false,
                shouldHibernateBackgroundApps = true,
                reason = reason
            ).also { _currentDecision.value = it }
        }

        // 2. Screen-off Pocket Battery Saver or Battery Eco idle
        if (input.isScreenOff && input.pocketBatterySaverEnabled) {
            return GovernorDecision(
                state = GovernorState.ECO_IDLE,
                targetFps = 10,
                x11RedrawIntervalMs = 100L,
                dxvkCompilerThreads = 1,
                preferPrimeCores = false,
                shouldHibernateBackgroundApps = true,
                reason = "Screen off — Pocket Battery Saver throttling X11 redraws"
            ).also { _currentDecision.value = it }
        }

        if (input.mode == GovernorMode.BATTERY_ECO) {
            val ecoFps = minOf(baseCap, 30)
            return GovernorDecision(
                state = GovernorState.ECO_IDLE,
                targetFps = ecoFps,
                x11RedrawIntervalMs = (1000L / ecoFps.coerceAtLeast(15)).coerceAtLeast(33L),
                dxvkCompilerThreads = (perfCores / 2).coerceAtLeast(1),
                preferPrimeCores = false,
                shouldHibernateBackgroundApps = idleMs >= 10_000L,
                reason = "Battery Eco mode active (${ecoFps} FPS cap)"
            ).also { _currentDecision.value = it }
        }

        // 3. Burst Mode: forced Performance, active launch burst, shader compile burst, or fresh rapid input
        val isActiveBurst = input.mode == GovernorMode.PERFORMANCE ||
            inLaunchBurst ||
            input.isShaderCompiling ||
            (idleMs < 3_000L && input.cpuLoadPercent >= 55)
        if (isActiveBurst) {
            val burstFps = if (input.userFpsCap == 0) 90 else baseCap
            val reason = when {
                inLaunchBurst -> "App launch burst — prioritizing Performance/Prime cores"
                input.isShaderCompiling -> "Shader compilation burst — allocating extra compiler threads"
                input.mode == GovernorMode.PERFORMANCE -> "Performance mode — maximum responsiveness"
                else -> "Active high-load interaction (${input.cpuLoadPercent}% CPU)"
            }
            return GovernorDecision(
                state = GovernorState.BURST,
                targetFps = burstFps,
                x11RedrawIntervalMs = (1000L / burstFps.coerceAtLeast(30)).coerceAtLeast(11L),
                dxvkCompilerThreads = perfCores.coerceIn(2, 6),
                preferPrimeCores = true,
                shouldHibernateBackgroundApps = false,
                reason = reason
            ).also { _currentDecision.value = it }
        }

        // 4. Eco Idle: static desktop / reading (> 15s without input and low CPU)
        if (idleMs >= 15_000L && input.cpuLoadPercent < 25) {
            val idleFps = minOf(baseCap, 20)
            return GovernorDecision(
                state = GovernorState.ECO_IDLE,
                targetFps = idleFps,
                x11RedrawIntervalMs = 50L,
                dxvkCompilerThreads = 1,
                preferPrimeCores = false,
                shouldHibernateBackgroundApps = true,
                reason = "Static desktop (${idleMs / 1000}s idle, ${input.cpuLoadPercent}% CPU) — saving battery"
            ).also { _currentDecision.value = it }
        }

        // 5. Balanced default
        return GovernorDecision(
            state = GovernorState.BALANCED,
            targetFps = baseCap,
            x11RedrawIntervalMs = (1000L / baseCap.coerceAtLeast(24)).coerceAtLeast(16L),
            dxvkCompilerThreads = (perfCores - 1).coerceIn(1, 4),
            preferPrimeCores = true,
            shouldHibernateBackgroundApps = idleMs >= 30_000L,
            reason = "Balanced interactive cadence (${baseCap} FPS)"
        ).also { _currentDecision.value = it }
    }

    fun evaluateLive(
        context: Context,
        mode: GovernorMode,
        cpuLoadPercent: Int,
        availableRamMb: Long,
        isShaderCompiling: Boolean = false,
        isScreenOff: Boolean = false,
        pocketBatterySaverEnabled: Boolean = true,
        thermalGuardEnabled: Boolean = true,
        userFpsCap: Int = 60,
        performanceCoreCount: Int = 4
    ): GovernorDecision = evaluate(
        TelemetryInput(
            mode = mode,
            nowMs = System.currentTimeMillis(),
            lastInputMs = lastUserInputTimestampMs.get(),
            appLaunchBurstUntilMs = launchBurstDeadlineMs.get(),
            isShaderCompiling = isShaderCompiling,
            cpuLoadPercent = cpuLoadPercent,
            availableRamMb = availableRamMb,
            thermalStatus = readCurrentThermalStatus(context),
            isScreenOff = isScreenOff,
            pocketBatterySaverEnabled = pocketBatterySaverEnabled,
            thermalGuardEnabled = thermalGuardEnabled,
            userFpsCap = userFpsCap,
            performanceCoreCount = performanceCoreCount
        )
    )
}
