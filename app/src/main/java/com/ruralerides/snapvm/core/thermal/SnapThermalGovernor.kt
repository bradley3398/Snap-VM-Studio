package com.ruralerides.snapvm.core.thermal

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Native C++ ADPF & Thermal Headroom Controller (`SnapThermalGovernor`).
 *
 * - Creates Android Dynamic Performance Framework (`APerformanceHintSession`) sessions for
 *   latency-critical `DISPLAY`, `AUDIO`, and `EMULATION` worker threads and reports actual
 *   frame/burst work durations in nanoseconds so the SoC scheduler boosts only when needed.
 * - Pins `HOUSEKEEPING` / background / logging threads to **Power Efficiency Mode**
 *   (`APerformanceHint_setPreferPowerEfficiency`).
 * - Continuously polls `AThermal_getThermalHeadroom(10)` (falling back to `PowerManager.getThermalHeadroom`
 *   on API 30+ and `/sys/class/thermal/` temperature sensors) to proactively dial back frame pacing
 *   and background shader compilation concurrency *before* the SoC hits hard thermal throttling.
 */
class SnapThermalGovernor(
    private val context: Context? = null
) {
    enum class HintDomain(val label: String, val defaultPowerEfficient: Boolean) {
        DISPLAY("Display Compositor", false),
        AUDIO("Exclusive Audio Thread", false),
        EMULATION("CPU / Wine / VM Worker", false),
        HOUSEKEEPING("Background / Logging (Power Efficient)", true)
    }

    enum class ThermalTier(
        val label: String,
        val recommendedFpsCap: Int,
        val shaderCompileThreads: Int,
        val warningMessage: String?
    ) {
        NOMINAL("Nominal", 120, 4, null),
        ELEVATED("Warm (Proactive Pacing)", 60, 2, "SoC warming up — shader compile threads trimmed to 2"),
        THROTTLE_APPROACHING("Thermal Headroom Low", 45, 1, "Approaching thermal limit — proactively capping frame pacing to 45 FPS"),
        CRITICAL("Thermal Throttling Active", 30, 0, "Critical thermal pressure — pausing background shader compilation & capping to 30 FPS")
    }

    data class ThermalGovernorState(
        val pollingActive: Boolean = false,
        val adpfNativeSupported: Boolean = false,
        val thermalHeadroomSupported: Boolean = false,
        val thermalHeadroomForecast: Float = -1f,
        val thermalStatusCode: Int = 0,
        val socTemperatureC: Float? = null,
        val tier: ThermalTier = ThermalTier.NOMINAL,
        val recommendedFpsCap: Int = 120,
        val recommendedShaderThreads: Int = 4,
        val activeSessions: Set<HintDomain> = emptySet(),
        val powerEfficientDomains: Set<HintDomain> = setOf(HintDomain.HOUSEKEEPING),
        val lastReportedWorkNanos: Map<HintDomain, Long> = emptyMap(),
        val warningBanner: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pollingFlag = AtomicBoolean(false)
    private var pollJob: Job? = null
    private val sessionHandles = ConcurrentHashMap<HintDomain, Long>()

    private val _state = MutableStateFlow(
        ThermalGovernorState(
            adpfNativeSupported = if (SnapThermalJniBridge.isNativeLoaded) {
                runCatching { SnapThermalJniBridge.nativeIsAdpfSupported() }.getOrDefault(false)
            } else {
                false
            },
            thermalHeadroomSupported = detectThermalHeadroomSupport()
        )
    )
    val state: StateFlow<ThermalGovernorState> = _state.asStateFlow()

    private fun detectThermalHeadroomSupport(): Boolean {
        if (SnapThermalJniBridge.isNativeLoaded) {
            if (runCatching { SnapThermalJniBridge.nativeIsThermalHeadroomSupported() }.getOrDefault(false)) {
                return true
            }
        }
        return context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }

    /**
     * Registers a worker thread group (`tids`) with an ADPF `APerformanceHintSession`.
     * Background domains (`HOUSEKEEPING`) are pinned to Power Efficiency Mode automatically.
     */
    fun registerHintSession(
        domain: HintDomain,
        tids: IntArray = intArrayOf(currentThreadId()),
        targetWorkDurationNanos: Long = 16_666_666L,
        preferPowerEfficiency: Boolean = domain.defaultPowerEfficient
    ): Boolean {
        closeHintSession(domain)
        if (tids.isEmpty() || targetWorkDurationNanos <= 0L) return false

        var handle = 0L
        if (SnapThermalJniBridge.isNativeLoaded && _state.value.adpfNativeSupported) {
            handle = runCatching {
                SnapThermalJniBridge.nativeCreateHintSession(
                    tids,
                    targetWorkDurationNanos,
                    preferPowerEfficiency
                )
            }.getOrDefault(0L)
        }
        if (handle != 0L) {
            sessionHandles[domain] = handle
        }
        _state.update { cur ->
            val nextEff = if (preferPowerEfficiency) {
                cur.powerEfficientDomains + domain
            } else {
                cur.powerEfficientDomains - domain
            }
            cur.copy(
                activeSessions = cur.activeSessions + domain,
                powerEfficientDomains = nextEff
            )
        }
        return handle != 0L
    }

    fun reportActualWorkDuration(domain: HintDomain, actualWorkDurationNanos: Long): Boolean {
        if (actualWorkDurationNanos <= 0L) return false
        val handle = sessionHandles[domain] ?: 0L
        val ok = if (handle != 0L && SnapThermalJniBridge.isNativeLoaded) {
            runCatching {
                SnapThermalJniBridge.nativeReportActualWorkDuration(handle, actualWorkDurationNanos)
            }.getOrDefault(false)
        } else {
            false
        }
        _state.update { cur ->
            val updated = cur.lastReportedWorkNanos.toMutableMap()
            updated[domain] = actualWorkDurationNanos
            cur.copy(lastReportedWorkNanos = updated)
        }
        return ok
    }

    fun updateTargetWorkDuration(domain: HintDomain, targetWorkDurationNanos: Long): Boolean {
        if (targetWorkDurationNanos <= 0L) return false
        val handle = sessionHandles[domain] ?: return false
        return if (SnapThermalJniBridge.isNativeLoaded) {
            runCatching {
                SnapThermalJniBridge.nativeUpdateTargetWorkDuration(handle, targetWorkDurationNanos)
            }.getOrDefault(false)
        } else {
            false
        }
    }

    fun setPreferPowerEfficiency(domain: HintDomain, enabled: Boolean): Boolean {
        val handle = sessionHandles[domain] ?: 0L
        val ok = if (handle != 0L && SnapThermalJniBridge.isNativeLoaded) {
            runCatching {
                SnapThermalJniBridge.nativeSetPreferPowerEfficiency(handle, enabled)
            }.getOrDefault(false)
        } else {
            false
        }
        _state.update { cur ->
            cur.copy(
                powerEfficientDomains = if (enabled) {
                    cur.powerEfficientDomains + domain
                } else {
                    cur.powerEfficientDomains - domain
                }
            )
        }
        return ok
    }

    fun closeHintSession(domain: HintDomain) {
        val prev = sessionHandles.remove(domain)
        if (prev != null && prev != 0L && SnapThermalJniBridge.isNativeLoaded) {
            runCatching { SnapThermalJniBridge.nativeCloseHintSession(prev) }
        }
        _state.update { cur ->
            cur.copy(activeSessions = cur.activeSessions - domain)
        }
    }

    fun startMonitoring(pollIntervalMs: Long = 2000L, forecastSeconds: Int = 10) {
        if (!pollingFlag.compareAndSet(false, true)) return
        _state.update { it.copy(pollingActive = true) }
        pollJob = scope.launch {
            while (pollingFlag.get()) {
                sampleThermalState(forecastSeconds)
                delay(max(500L, pollIntervalMs))
            }
        }
    }

    fun sampleThermalState(forecastSeconds: Int = 10): ThermalGovernorState {
        val headroom = readThermalHeadroom(forecastSeconds)
        val statusCode = readThermalStatusCode()
        val socTemp = readSoCTemperatureCelsius()
        val tier = evaluateThermalTier(headroom, statusCode, socTemp)

        // Automatically adjust display target duration if headroom narrows
        val targetFrameNanos = 1_000_000_000L / tier.recommendedFpsCap.toLong()
        updateTargetWorkDuration(HintDomain.DISPLAY, targetFrameNanos)

        val next = _state.value.copy(
            thermalHeadroomForecast = headroom,
            thermalStatusCode = statusCode,
            socTemperatureC = socTemp,
            tier = tier,
            recommendedFpsCap = tier.recommendedFpsCap,
            recommendedShaderThreads = tier.shaderCompileThreads,
            warningBanner = tier.warningMessage
        )
        _state.value = next
        return next
    }

    fun evaluateThermalTier(
        headroom: Float,
        thermalStatusCode: Int,
        socTempC: Float?
    ): ThermalTier {
        if (thermalStatusCode >= 4 || (headroom in 0.95f..2.0f) || (socTempC != null && socTempC >= 82f)) {
            return ThermalTier.CRITICAL
        }
        if (thermalStatusCode == 3 || (headroom in 0.80f..0.95f) || (socTempC != null && socTempC >= 72f)) {
            return ThermalTier.THROTTLE_APPROACHING
        }
        if (thermalStatusCode == 2 || (headroom in 0.65f..0.80f) || (socTempC != null && socTempC >= 60f)) {
            return ThermalTier.ELEVATED
        }
        return ThermalTier.NOMINAL
    }

    private fun readThermalHeadroom(forecastSeconds: Int): Float {
        if (SnapThermalJniBridge.isNativeLoaded) {
            val nativeVal = runCatching {
                SnapThermalJniBridge.nativeGetThermalHeadroom(forecastSeconds)
            }.getOrDefault(-1f)
            if (nativeVal >= 0f && !nativeVal.isNaN()) return nativeVal
        }
        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val hr = runCatching { pm?.getThermalHeadroom(forecastSeconds) ?: Float.NaN }.getOrDefault(Float.NaN)
            if (!hr.isNaN() && hr >= 0f) return hr
        }
        return -1f
    }

    private fun readThermalStatusCode(): Int {
        if (SnapThermalJniBridge.isNativeLoaded) {
            val nativeCode = runCatching { SnapThermalJniBridge.nativeGetThermalStatus() }.getOrDefault(0)
            if (nativeCode > 0) return nativeCode
        }
        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return runCatching { pm?.currentThermalStatus ?: 0 }.getOrDefault(0)
        }
        return 0
    }

    private fun readSoCTemperatureCelsius(): Float? {
        val thermalRoot = File("/sys/class/thermal")
        val zones = thermalRoot.listFiles { f -> f.name.startsWith("thermal_zone") } ?: return null
        var maxValidC: Float? = null
        for (zone in zones) {
            val tempFile = File(zone, "temp")
            val raw = runCatching { tempFile.readText().trim().toFloatOrNull() }.getOrNull() ?: continue
            val celsius = if (raw > 200f) raw / 1000f else raw
            if (celsius in 15f..115f) {
                if (maxValidC == null || celsius > maxValidC) {
                    maxValidC = celsius
                }
            }
        }
        return maxValidC
    }

    private fun currentThreadId(): Int {
        if (SnapThermalJniBridge.isNativeLoaded) {
            return runCatching { SnapThermalJniBridge.nativeGetCurrentThreadId() }
                .getOrDefault(Process.myTid())
        }
        return runCatching { Process.myTid() }.getOrDefault(Thread.currentThread().id.toInt())
    }

    fun stop() {
        pollingFlag.set(false)
        pollJob?.cancel()
        pollJob = null
        HintDomain.entries.forEach { closeHintSession(it) }
        _state.update { it.copy(pollingActive = false) }
    }
}
