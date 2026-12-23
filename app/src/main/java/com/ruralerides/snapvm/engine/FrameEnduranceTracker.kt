package com.ruralerides.snapvm.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Arrays

/**
 * Zero-allocation circular frame-time ring buffer & adaptive idle power tracker.
 *
 * Tracks Average FPS, 1% Low FPS (99th percentile worst frame time), Average Frame Time (ms),
 * Input-to-Blit latency (ms), and adaptive idle power-saving state across Wine, Linux, and QEMU.
 */
class FrameEnduranceTracker(
    private val windowSize: Int = 240,
    private val idleThresholdNs: Long = DEFAULT_IDLE_THRESHOLD_NS
) {
    companion object {
        const val DEFAULT_IDLE_THRESHOLD_NS = 1_500_000_000L // 1.5 seconds visually idle
        const val IDLE_PRESENT_INTERVAL_NS = 333_333_333L    // 3 Hz idle power save
        const val SCREEN_OFF_INTERVAL_NS = 1_000_000_000L    // 1 Hz screen-off pocket cool
        private const val MIN_VALID_FRAME_MS = 0.25f
        private const val MAX_VALID_FRAME_MS = 500.0f
    }

    data class FrameEnduranceSnapshot(
        val avgFps: Float = 0f,
        val onePercentLowFps: Float = 0f,
        val avgFrameTimeMs: Float = 0f,
        val p99FrameTimeMs: Float = 0f,
        val inputToBlitLatencyMs: Float = 0f,
        val sampleCount: Int = 0,
        val isIdleThrottled: Boolean = false,
        val isScreenOffPaused: Boolean = false,
        val targetWakeHz: Int = 60
    ) {
        val powerStateLabel: String
            get() = when {
                isScreenOffPaused -> "PAUSED (Screen Off)"
                isIdleThrottled -> "IDLE (${targetWakeHz} Hz)"
                else -> "ACTIVE"
            }
    }

    private val lock = Any()
    private val frameTimesMs = FloatArray(windowSize.coerceIn(16, 480))
    private val scratchSorted = FloatArray(frameTimesMs.size)
    private var writeIndex = 0
    private var count = 0
    private var lastFrameNs = 0L

    @Volatile
    private var lastActivityNs = System.nanoTime()

    @Volatile
    private var pendingInputNs = 0L

    @Volatile
    private var smoothedInputLatencyMs = 0f

    @Volatile
    private var screenOffPaused = false

    fun reset(nowNs: Long = System.nanoTime()) = synchronized(lock) {
        writeIndex = 0
        count = 0
        lastFrameNs = 0L
        lastActivityNs = nowNs
        pendingInputNs = 0L
        smoothedInputLatencyMs = 0f
    }

    /**
     * Marks visual activity (dirty rectangle) or user input (touch/key/mouse),
     * instantly waking the display pipeline out of idle 3 Hz throttling back to full refresh.
     */
    fun recordActivity(nowNs: Long = System.nanoTime(), isUserInput: Boolean = false) {
        lastActivityNs = nowNs
        if (isUserInput && pendingInputNs == 0L) {
            pendingInputNs = nowNs
        }
    }

    fun setScreenOffPaused(paused: Boolean) {
        screenOffPaused = paused
    }

    private fun consumePendingInputLatency(nowNs: Long) {
        val inputStart = pendingInputNs
        if (inputStart > 0L && nowNs >= inputStart) {
            val latencyMs = ((nowNs - inputStart) / 1_000_000f).coerceIn(0.1f, 500f)
            smoothedInputLatencyMs = if (smoothedInputLatencyMs <= 0.01f) {
                latencyMs
            } else {
                smoothedInputLatencyMs * 0.7f + latencyMs * 0.3f
            }
            pendingInputNs = 0L
        }
    }

    /**
     * Records a presented frame timestamp into the fixed ring buffer (zero heap allocations).
     */
    fun recordFramePresented(nowNs: Long = System.nanoTime()) {
        consumePendingInputLatency(nowNs)
        synchronized(lock) {
            if (lastFrameNs > 0L && nowNs > lastFrameNs) {
                val deltaMs = (nowNs - lastFrameNs) / 1_000_000f
                if (deltaMs in MIN_VALID_FRAME_MS..MAX_VALID_FRAME_MS) {
                    frameTimesMs[writeIndex] = deltaMs
                    writeIndex = (writeIndex + 1) % frameTimesMs.size
                    if (count < frameTimesMs.size) count++
                }
            }
            lastFrameNs = nowNs
        }
    }

    /**
     * Directly inserts a measured frame duration in milliseconds (useful for QEMU/VNC/unit tests).
     */
    fun recordFrameDurationMs(durationMs: Float, nowNs: Long = System.nanoTime()) {
        if (durationMs !in MIN_VALID_FRAME_MS..MAX_VALID_FRAME_MS) return
        consumePendingInputLatency(nowNs)
        synchronized(lock) {
            frameTimesMs[writeIndex] = durationMs
            writeIndex = (writeIndex + 1) % frameTimesMs.size
            if (count < frameTimesMs.size) count++
            lastFrameNs = nowNs
        }
    }

    /**
     * Returns true when the desktop has had no dirty rects or user input for > [idleThresholdNs].
     */
    fun isVisuallyIdle(nowNs: Long = System.nanoTime()): Boolean {
        if (screenOffPaused) return true
        val elapsed = nowNs - lastActivityNs
        return elapsed >= idleThresholdNs
    }

    /**
     * Computes adaptive wakeup interval:
     * - Screen off paused -> 1 Hz (1000 ms)
     * - Visually idle > 1.5s -> 3 Hz (333 ms)
     * - Active -> caller's full refresh interval (e.g. 60/80/120 Hz)
     */
    fun resolvePresentIntervalNs(
        activeIntervalNs: Long,
        nowNs: Long = System.nanoTime()
    ): Long = when {
        screenOffPaused -> maxOf(activeIntervalNs, SCREEN_OFF_INTERVAL_NS)
        isVisuallyIdle(nowNs) -> maxOf(activeIntervalNs, IDLE_PRESENT_INTERVAL_NS)
        else -> activeIntervalNs
    }

    /**
     * Computes Average FPS, 1% Low FPS (99th percentile worst frame time), frame time ms,
     * input-to-blit latency ms, and idle status using the pre-allocated scratch array.
     */
    fun snapshot(nowNs: Long = System.nanoTime()): FrameEnduranceSnapshot {
        val idle = isVisuallyIdle(nowNs)
        val paused = screenOffPaused
        return synchronized(lock) {
            if (count == 0) {
                return@synchronized FrameEnduranceSnapshot(
                    inputToBlitLatencyMs = smoothedInputLatencyMs,
                    isIdleThrottled = idle && !paused,
                    isScreenOffPaused = paused,
                    targetWakeHz = when {
                        paused -> 1
                        idle -> 3
                        else -> 60
                    }
                )
            }
            var sumMs = 0.0
            for (i in 0 until count) {
                val v = frameTimesMs[i]
                scratchSorted[i] = v
                sumMs += v.toDouble()
            }
            Arrays.sort(scratchSorted, 0, count)
            val avgMs = (sumMs / count.toDouble()).toFloat().coerceAtLeast(0.1f)
            // 1% Low FPS corresponds to the 99th percentile slowest frame time (top 1% worst frames)
            val p99Index = (((count - 1) * 99) + 99) / 100
            val p99Ms = scratchSorted[p99Index.coerceIn(0, count - 1)].coerceAtLeast(avgMs)
            val avgFps = (1000f / avgMs).coerceIn(0f, 240f)
            val onePercentLowFps = (1000f / p99Ms).coerceIn(0f, avgFps)
            FrameEnduranceSnapshot(
                avgFps = avgFps,
                onePercentLowFps = onePercentLowFps,
                avgFrameTimeMs = avgMs,
                p99FrameTimeMs = p99Ms,
                inputToBlitLatencyMs = smoothedInputLatencyMs,
                sampleCount = count,
                isIdleThrottled = idle && !paused,
                isScreenOffPaused = paused,
                targetWakeHz = when {
                    paused -> 1
                    idle -> 3
                    else -> avgFps.toInt().coerceIn(30, 120)
                }
            )
        }
    }
}

/**
 * Process-wide live telemetry hub connecting Wine, Linux X11, and QEMU viewers
 * with `LiveProTelemetryHud` and `SnapResourceFocusEngine` screen-off auto-pause.
 */
object GlobalFrameTelemetryRegistry {
    private val _snapshot = MutableStateFlow(FrameEnduranceTracker.FrameEnduranceSnapshot())
    val snapshot: StateFlow<FrameEnduranceTracker.FrameEnduranceSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var globalScreenOffPaused = false

    fun publish(snapshot: FrameEnduranceTracker.FrameEnduranceSnapshot) {
        _snapshot.value = if (globalScreenOffPaused && !snapshot.isScreenOffPaused) {
            snapshot.copy(isScreenOffPaused = true, targetWakeHz = 1)
        } else {
            snapshot
        }
    }

    fun setGlobalScreenOffPaused(paused: Boolean) {
        globalScreenOffPaused = paused
        val cur = _snapshot.value
        _snapshot.value = cur.copy(
            isScreenOffPaused = paused,
            targetWakeHz = if (paused) 1 else cur.targetWakeHz.coerceAtLeast(30)
        )
    }

    fun isGlobalScreenOffPaused(): Boolean = globalScreenOffPaused
}
