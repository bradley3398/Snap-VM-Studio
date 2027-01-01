package com.ruralerides.snapvm.engine

import android.os.PowerManager
import com.ruralerides.snapvm.data.VirtualMachineEntity

enum class ThermalThrottleAction(
    val id: String,
    val label: String,
    val description: String
) {
    REDUCE_BOTH(
        id = "BOTH",
        label = "FPS + vCPU Cap",
        description = "Drops display refresh rate and lowers active QEMU CPU power + next-boot vCPUs"
    ),
    REDUCE_FPS_ONLY(
        id = "FPS_ONLY",
        label = "Refresh Rate Only",
        description = "Caps display FPS (e.g. 30 FPS) to reduce compositor/VNC heat without altering vCPUs"
    ),
    REDUCE_VCPU_ONLY(
        id = "VCPU_ONLY",
        label = "vCPU & Scheduler Cap",
        description = "Caps vCPUs, unpins hot Prime cores, and lowers QEMU thread priority without dropping FPS"
    );

    companion object {
        fun fromId(id: String?): ThermalThrottleAction {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: REDUCE_BOTH
        }
    }
}

data class ThermalThrottleStatus(
    val enabled: Boolean = true,
    val isThrottled: Boolean = false,
    val triggerReason: String? = null,
    val currentTempC: Float = 0f,
    val socTempC: Float = 0f,
    val batteryTempC: Float = 0f,
    val batteryWarning: Boolean = false,
    val batteryTempTriggered: Boolean = false,
    val thresholdC: Float = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
    val thermalStatusLabel: String = "Cool (Nominal)",
    val thermalStatusCode: Int = 0,
    val actionMode: ThermalThrottleAction = ThermalThrottleAction.REDUCE_BOTH,
    val originalFps: Int? = null,
    val effectiveFps: Int = 120,
    val throttledVcpuCap: Int = 2,
    val activeVmBaseVcpus: Int = 0,
    val activeVmEffectiveVcpus: Int = 0,
    val lastTransitionMs: Long = 0L,
    val batteryLevelPercent: Int = 100,
    val batteryTriggered: Boolean = false,
    val isCharging: Boolean = false
)

/**
 * Pure, deterministic Automated Thermal & Battery Throttling governor for QEMU VMs.
 * Separates SoC/CPU thermal head-room (default 82°C user threshold, 55–85°C range aligned with
 * SnapThermalGovernor's 60/72/82°C zones) from lithium-ion battery safety limits (45°C warning,
 * 48°C hard protect, 46°C hysteresis release), alongside low battery (< 15%) and Android
 * PowerManager thermal status.
 */
object ThermalThrottleGovernor {

    const val DEFAULT_THRESHOLD_C = 82f
    const val MIN_USER_SOC_THRESHOLD_C = 55f
    const val MAX_USER_SOC_THRESHOLD_C = 85f
    const val DEFAULT_HYSTERESIS_C = 2.0f
    const val SOC_HYSTERESIS_C = 5.0f
    const val MIN_THROTTLE_DWELL_MS = 15_000L
    const val MIN_RESTORE_COOLDOWN_MS = 20_000L
    const val COLD_START_WARMUP_GRACE_MS = 10_000L
    const val SOC_CONSECUTIVE_HOT_TICKS = 3
    const val SOC_CONSECUTIVE_COOL_TICKS = 3
    const val SOC_EMA_ALPHA = 0.35f
    const val BATTERY_WARNING_C = 45f
    const val BATTERY_PROTECT_C = 48f
    const val BATTERY_RELEASE_C = 46f
    const val DEFAULT_LOW_BATTERY_PERCENT = 15
    const val DEFAULT_THROTTLED_FPS = 30
    const val DEFAULT_THROTTLED_VCPU_CAP = 2

    val SELECTABLE_THRESHOLDS_C = listOf(55f, 65f, 70f, 75f, 80f, 82f, 85f)
    val SELECTABLE_THROTTLED_FPS = listOf(15, 24, 30, 45)
    val SELECTABLE_VCPU_CAPS = listOf(1, 2, 3, 4)

    fun isBatteryTempWarning(batteryTempC: Float): Boolean =
        batteryTempC > 0f && batteryTempC.isFinite() && batteryTempC >= BATTERY_WARNING_C

    fun isBatteryTempProtected(batteryTempC: Float): Boolean =
        batteryTempC > 0f && batteryTempC.isFinite() && batteryTempC >= BATTERY_PROTECT_C

    /**
     * Exponential moving average smoothing for volatile per-core SoC `tsens` hotspots so
     * 1-second Oryon Prime-core spikes do not cause 1–2s throttle/unthrottle flapping.
     */
    fun smoothSocTempC(
        previousEmaC: Float,
        rawSocTempC: Float,
        alpha: Float = SOC_EMA_ALPHA
    ): Float {
        if (rawSocTempC <= 0f || !rawSocTempC.isFinite()) return 0f
        if (previousEmaC <= 0f || !previousEmaC.isFinite()) return rawSocTempC
        val a = alpha.coerceIn(0.05f, 1.0f)
        return previousEmaC + a * (rawSocTempC - previousEmaC)
    }

    /**
     * Counts consecutive telemetry samples where the smoothed SoC temperature meets or exceeds
     * [thresholdC]; resets to 0 immediately when below [thresholdC].
     */
    fun updateConsecutiveHotTicks(
        previousTicks: Int,
        socTempC: Float,
        thresholdC: Float
    ): Int {
        val clampedThreshold = thresholdC.coerceIn(35f, MAX_USER_SOC_THRESHOLD_C)
        return if (socTempC > 0f && socTempC.isFinite() && socTempC >= clampedThreshold) {
            (previousTicks.coerceAtLeast(0) + 1).coerceAtMost(1000)
        } else {
            0
        }
    }

    /**
     * Counts consecutive telemetry samples where the smoothed SoC temperature stays at or below
     * the hysteresis release limit (`thresholdC - hysteresisC`); resets to 0 on any spike above it.
     */
    fun updateConsecutiveCoolTicks(
        previousTicks: Int,
        socTempC: Float,
        thresholdC: Float,
        hysteresisC: Float = SOC_HYSTERESIS_C
    ): Int {
        if (socTempC <= 0f || !socTempC.isFinite()) return previousTicks.coerceAtLeast(0)
        val clampedThreshold = thresholdC.coerceIn(35f, MAX_USER_SOC_THRESHOLD_C)
        val releaseLimit = clampedThreshold - hysteresisC.coerceAtLeast(0.5f)
        return if (socTempC <= releaseLimit) {
            (previousTicks.coerceAtLeast(0) + 1).coerceAtMost(1000)
        } else {
            0
        }
    }

    fun evaluateShouldThrottle(
        enabled: Boolean,
        currentlyThrottled: Boolean,
        currentTempC: Float,
        thresholdC: Float,
        thermalStatusCode: Int,
        hysteresisC: Float = DEFAULT_HYSTERESIS_C,
        batteryLevelPercent: Int = 100,
        isCharging: Boolean = false,
        batteryTempC: Float = 0f,
        consecutiveSocHotTicks: Int = SOC_CONSECUTIVE_HOT_TICKS,
        requiredSocHotTicks: Int = SOC_CONSECUTIVE_HOT_TICKS,
        nowMs: Long = 0L,
        lastTransitionMs: Long = 0L,
        minDwellMs: Long = 0L,
        osThermalReleaseMaxCode: Int = PowerManager.THERMAL_STATUS_MODERATE,
        hasActiveVm: Boolean = true,
        coldStartGraceElapsed: Boolean = true,
        consecutiveSocCoolTicks: Int = SOC_CONSECUTIVE_COOL_TICKS,
        requiredSocCoolTicks: Int = SOC_CONSECUTIVE_COOL_TICKS,
        postSpikeCooldownMs: Long = 0L,
        lastHotSpikeMs: Long = 0L
    ): Boolean {
        if (!enabled) return false

        val clampedThreshold = thresholdC.coerceIn(35f, MAX_USER_SOC_THRESHOLD_C)
        val hasValidSocTemp = currentTempC > 0f && currentTempC.isFinite()
        val socCanTrigger = hasActiveVm && coldStartGraceElapsed
        val socTempExceeded = socCanTrigger && hasValidSocTemp && currentTempC >= clampedThreshold
        val socTempTriggered = socTempExceeded &&
            (currentlyThrottled || consecutiveSocHotTicks >= requiredSocHotTicks.coerceAtLeast(1))
        val hasValidBatteryTemp = batteryTempC > 0f && batteryTempC.isFinite()
        // Battery hard guard (48°C), OS severe thermal, and low battery (<15%) engage immediately.
        val batteryTempTriggered = hasValidBatteryTemp && batteryTempC >= BATTERY_PROTECT_C
        val osThermalSevere = thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE
        val lowBatteryTriggered = !isCharging && batteryLevelPercent in 1 until DEFAULT_LOW_BATTERY_PERCENT

        if (socTempTriggered || batteryTempTriggered || osThermalSevere || lowBatteryTriggered) {
            return true
        }

        if (!currentlyThrottled || !hasActiveVm) {
            return false
        }

        // Enforce minimum throttle dwell time to prevent 1–2s Prime-core affinity flapping.
        if (minDwellMs > 0L && nowMs > 0L && lastTransitionMs > 0L && (nowMs - lastTransitionMs) < minDwellMs) {
            return true
        }

        // Enforce cooldown after the most recent 82°C+ spike before restoring priority/affinity.
        if (postSpikeCooldownMs > 0L && nowMs > 0L && lastHotSpikeMs > 0L && (nowMs - lastHotSpikeMs) < postSpikeCooldownMs) {
            return true
        }

        // Hysteresis prevents rapid toggling right on the SoC, Battery, or Android thermal boundaries
        val releaseSocTempLimit = clampedThreshold - hysteresisC.coerceAtLeast(0.5f)
        val socTempCooled = !hasValidSocTemp || currentTempC <= releaseSocTempLimit
        val socSustainedCool = !hasValidSocTemp || consecutiveSocCoolTicks >= requiredSocCoolTicks.coerceAtLeast(1)
        val batteryTempCooled = !hasValidBatteryTemp || batteryTempC <= BATTERY_RELEASE_C
        val osThermalRecovered = thermalStatusCode <= osThermalReleaseMaxCode
        val batteryRecovered = isCharging || batteryLevelPercent <= 0 || batteryLevelPercent >= (DEFAULT_LOW_BATTERY_PERCENT + 3)
        return !(socTempCooled && socSustainedCool && batteryTempCooled && osThermalRecovered && batteryRecovered)
    }

    fun buildTriggerReason(
        currentTempC: Float,
        thresholdC: Float,
        thermalStatusCode: Int,
        thermalStatusLabel: String,
        batteryLevelPercent: Int = 100,
        isCharging: Boolean = false,
        batteryTempC: Float = 0f
    ): String {
        val socTempHit = currentTempC >= thresholdC && currentTempC > 0f && currentTempC.isFinite()
        val battTempHit = isBatteryTempProtected(batteryTempC)
        val osHit = thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE
        val lowBatteryHit = !isCharging && batteryLevelPercent in 1 until DEFAULT_LOW_BATTERY_PERCENT
        return when {
            battTempHit && socTempHit ->
                "Battery guard ${String.format(java.util.Locale.US, "%.1f", batteryTempC)}°C >= ${BATTERY_PROTECT_C.toInt()}°C & SoC ${String.format(java.util.Locale.US, "%.1f", currentTempC)}°C >= ${thresholdC.toInt()}°C"
            battTempHit ->
                "Battery thermal guard ${String.format(java.util.Locale.US, "%.1f", batteryTempC)}°C reached ${BATTERY_PROTECT_C.toInt()}°C safe limit"
            lowBatteryHit && socTempHit ->
                "Battery ${batteryLevelPercent}% (<15%) & ${String.format(java.util.Locale.US, "%.1f", currentTempC)}°C >= ${thresholdC.toInt()}°C"
            lowBatteryHit -> "Low Battery ${batteryLevelPercent}% (<15%) -> Eco Mode"
            socTempHit && osHit ->
                "SoC ${String.format(java.util.Locale.US, "%.1f", currentTempC)}°C >= ${thresholdC.toInt()}°C & $thermalStatusLabel"
            socTempHit ->
                "SoC temperature ${String.format(java.util.Locale.US, "%.1f", currentTempC)}°C reached ${thresholdC.toInt()}°C limit"
            osHit -> "Android thermal state: $thermalStatusLabel"
            batteryTempC > BATTERY_RELEASE_C && batteryTempC.isFinite() ->
                "Battery thermal cooldown hold (${String.format(java.util.Locale.US, "%.1f", batteryTempC)}°C > ${BATTERY_RELEASE_C.toInt()}°C release)"
            else -> "Eco/Thermal cooldown hold (below ${thresholdC.toInt()}°C hysteresis)"
        }
    }

    fun computeThrottledTargetFps(normalFps: Int, throttledFpsCap: Int): Int {
        val safeCap = throttledFpsCap.coerceIn(15, 60)
        return minOf(normalFps.coerceIn(15, 144), safeCap).coerceIn(15, 144)
    }

    fun computeThrottledVcpuCount(baseCores: Int, throttledVcpuCap: Int): Int {
        val safeBase = baseCores.coerceAtLeast(1)
        val safeCap = throttledVcpuCap.coerceIn(1, 4)
        return minOf(safeBase, safeCap).coerceAtLeast(1)
    }

    fun isSafeForUnthrottledColdLaunch(
        status: ThermalThrottleStatus,
        nowMs: Long,
        viewModelCreatedAtMs: Long,
        graceMs: Long = COLD_START_WARMUP_GRACE_MS
    ): Boolean {
        if (!status.enabled || !status.isThrottled) return true
        val hardwareEmergency = status.batteryTempTriggered ||
            status.batteryTriggered ||
            status.thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE
        if (hardwareEmergency) return false
        return nowMs >= viewModelCreatedAtMs && (nowMs - viewModelCreatedAtMs) < graceMs
    }

    fun applyLaunchThermalOverride(
        vm: VirtualMachineEntity,
        status: ThermalThrottleStatus,
        nowMs: Long,
        viewModelCreatedAtMs: Long,
        graceMs: Long = COLD_START_WARMUP_GRACE_MS
    ): VirtualMachineEntity {
        if (isSafeForUnthrottledColdLaunch(status, nowMs, viewModelCreatedAtMs, graceMs)) {
            return vm
        }
        return applyThermalOverrideToVmForLaunch(
            vm = vm,
            isThrottled = status.isThrottled,
            actionMode = status.actionMode,
            throttledVcpuCap = status.throttledVcpuCap
        )
    }

    fun applyThermalOverrideToVmForLaunch(
        vm: VirtualMachineEntity,
        isThrottled: Boolean,
        actionMode: ThermalThrottleAction,
        throttledVcpuCap: Int
    ): VirtualMachineEntity {
        if (!isThrottled || actionMode == ThermalThrottleAction.REDUCE_FPS_ONLY) {
            return vm
        }
        val cappedCores = computeThrottledVcpuCount(vm.cpuCores, throttledVcpuCap)
        return vm.copy(
            cpuCores = cappedCores,
            pinPerformanceCores = false,
            nativeSpeedMode = false,
            performancePreset = "ECO",
            tcgTbSizeMb = vm.tcgTbSizeMb.coerceAtMost(256)
        )
    }
}
