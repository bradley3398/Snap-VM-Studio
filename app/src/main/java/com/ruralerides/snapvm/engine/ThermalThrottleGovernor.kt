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
    val thresholdC: Float = 42f,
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
 * Evaluates device temperature (battery / thermal zone), low battery (< 15%), plus Android
 * PowerManager thermal status with hysteresis recovery, and computes throttled vCPU + display FPS targets safely.
 */
object ThermalThrottleGovernor {

    const val DEFAULT_THRESHOLD_C = 42f
    const val DEFAULT_HYSTERESIS_C = 2.0f
    const val DEFAULT_LOW_BATTERY_PERCENT = 15
    const val DEFAULT_THROTTLED_FPS = 30
    const val DEFAULT_THROTTLED_VCPU_CAP = 2

    val SELECTABLE_THRESHOLDS_C = listOf(38f, 40f, 42f, 45f, 48f)
    val SELECTABLE_THROTTLED_FPS = listOf(15, 24, 30, 45)
    val SELECTABLE_VCPU_CAPS = listOf(1, 2, 3, 4)

    fun evaluateShouldThrottle(
        enabled: Boolean,
        currentlyThrottled: Boolean,
        currentTempC: Float,
        thresholdC: Float,
        thermalStatusCode: Int,
        hysteresisC: Float = DEFAULT_HYSTERESIS_C,
        batteryLevelPercent: Int = 100,
        isCharging: Boolean = false
    ): Boolean {
        if (!enabled) return false

        val clampedThreshold = thresholdC.coerceIn(35f, 55f)
        val hasValidTemp = currentTempC > 0f && currentTempC.isFinite()
        val tempTriggered = hasValidTemp && currentTempC >= clampedThreshold
        val osThermalSevere = thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE
        val lowBatteryTriggered = !isCharging && batteryLevelPercent in 1 until DEFAULT_LOW_BATTERY_PERCENT

        if (tempTriggered || osThermalSevere || lowBatteryTriggered) {
            return true
        }

        if (!currentlyThrottled) {
            return false
        }

        // Hysteresis prevents rapid toggling right on the threshold boundary
        val releaseTempLimit = clampedThreshold - hysteresisC.coerceAtLeast(0.5f)
        val tempCooled = !hasValidTemp || currentTempC <= releaseTempLimit
        val osThermalRecovered = thermalStatusCode < PowerManager.THERMAL_STATUS_SEVERE
        val batteryRecovered = isCharging || batteryLevelPercent <= 0 || batteryLevelPercent >= (DEFAULT_LOW_BATTERY_PERCENT + 3)
        return !(tempCooled && osThermalRecovered && batteryRecovered)
    }

    fun buildTriggerReason(
        currentTempC: Float,
        thresholdC: Float,
        thermalStatusCode: Int,
        thermalStatusLabel: String,
        batteryLevelPercent: Int = 100,
        isCharging: Boolean = false
    ): String {
        val tempHit = currentTempC >= thresholdC && currentTempC > 0f
        val osHit = thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE
        val batteryHit = !isCharging && batteryLevelPercent in 1 until DEFAULT_LOW_BATTERY_PERCENT
        return when {
            batteryHit && tempHit -> "Battery ${batteryLevelPercent}% (<15%) & ${String.format(java.util.Locale.US, "%.1f", currentTempC)}°C >= ${thresholdC.toInt()}°C"
            batteryHit -> "Low Battery ${batteryLevelPercent}% (<15%) -> Eco Mode"
            tempHit && osHit -> "${String.format(java.util.Locale.US, "%.1f", currentTempC)}°C >= ${thresholdC.toInt()}°C & $thermalStatusLabel"
            tempHit -> "Device temperature ${String.format(java.util.Locale.US, "%.1f", currentTempC)}°C reached ${thresholdC.toInt()}°C limit"
            osHit -> "Android thermal state: $thermalStatusLabel"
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
