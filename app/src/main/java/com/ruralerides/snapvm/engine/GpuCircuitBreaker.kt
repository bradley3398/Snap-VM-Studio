package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.SharedPreferences

/**
 * Automated GPU Vulkan/DXVK/Zink Circuit Breaker (Check #8).
 *
 * When a container arms Vulkan + DXVK + Zink (Check #7) and immediately crashes
 * (e.g., SIGSEGV / VK_ERROR_DEVICE_LOST / exit 139) within [TRIP_WINDOW_MS] or fails
 * to clear its armed flag cleanly before launch completion, the next launch automatically
 * trips this circuit breaker and falls back to safe WineD3D OpenGL software/GLES rendering
 * so the user never experiences a black-screen boot loop.
 */
object GpuCircuitBreaker {
    private const val PREFS_NAME = "snapvm_gpu_circuit_breaker"
    private const val KEY_TRIPPED_PREFIX = "tripped_"
    private const val KEY_TRIP_REASON_PREFIX = "reason_"
    private const val KEY_ARMED_AT_PREFIX = "armed_at_"
    const val TRIP_WINDOW_MS = 12_000L

    data class CircuitState(
        val containerId: Int,
        val isTripped: Boolean,
        val reason: String,
        val armedAtMs: Long
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Arm Vulkan/DXVK+Zink monitoring for [containerId] immediately before launching Wine.
     * If a previous armed launch crashed without calling [markLaunchHealthy], auto-trip.
     */
    fun armVulkanLaunch(context: Context, containerId: Int, nowMs: Long = System.currentTimeMillis()): CircuitState {
        val p = prefs(context)
        val prevArmed = p.getLong(KEY_ARMED_AT_PREFIX + containerId, 0L)
        if (prevArmed > 0L && (nowMs - prevArmed) in 0L..TRIP_WINDOW_MS) {
            return trip(
                context = context,
                containerId = containerId,
                reason = "Previous Vulkan/DXVK launch exited inside ${TRIP_WINDOW_MS / 1000}s startup window"
            )
        }
        p.edit()
            .putLong(KEY_ARMED_AT_PREFIX + containerId, nowMs)
            .apply()
        return inspect(context, containerId)
    }

    /**
     * Call once the X11 desktop or app window renders a healthy frame so the circuit stays closed.
     */
    fun markLaunchHealthy(context: Context, containerId: Int) {
        prefs(context).edit()
            .remove(KEY_ARMED_AT_PREFIX + containerId)
            .apply()
    }

    /**
     * Record a crash/non-zero exit for [containerId]. If the process crashed within
     * [TRIP_WINDOW_MS] of arming or mentions Vulkan/DXVK/SIGSEGV, trip to WineD3D OpenGL.
     */
    fun recordProcessExit(
        context: Context,
        containerId: Int,
        exitCode: Int,
        lastErrorLine: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): CircuitState {
        val p = prefs(context)
        val armedAt = p.getLong(KEY_ARMED_AT_PREFIX + containerId, 0L)
        p.edit().remove(KEY_ARMED_AT_PREFIX + containerId).apply()

        if (exitCode == 0) {
            return inspect(context, containerId)
        }
        val elapsed = if (armedAt > 0L) nowMs - armedAt else Long.MAX_VALUE
        val lower = lastErrorLine.orEmpty().lowercase()
        val isGpuFault = lower.contains("vk_error") ||
            lower.contains("vulkan") ||
            lower.contains("dxvk") ||
            lower.contains("zink") ||
            lower.contains("turnip") ||
            exitCode == 139 || exitCode == 134

        if (elapsed <= TRIP_WINDOW_MS || isGpuFault) {
            val why = buildString {
                append("Vulkan/DXVK fault detected (exit=$exitCode")
                if (elapsed <= TRIP_WINDOW_MS) append(", ${elapsed}ms after launch")
                if (!lastErrorLine.isNullOrBlank()) append(", ${lastErrorLine.take(96)}")
                append(") — tripped to safe WineD3D OpenGL")
            }
            return trip(context, containerId, why)
        }
        return inspect(context, containerId)
    }

    fun trip(context: Context, containerId: Int, reason: String): CircuitState {
        prefs(context).edit()
            .putBoolean(KEY_TRIPPED_PREFIX + containerId, true)
            .putString(KEY_TRIP_REASON_PREFIX + containerId, reason)
            .remove(KEY_ARMED_AT_PREFIX + containerId)
            .apply()
        return CircuitState(containerId, true, reason, 0L)
    }

    fun reset(context: Context, containerId: Int): CircuitState {
        prefs(context).edit()
            .remove(KEY_TRIPPED_PREFIX + containerId)
            .remove(KEY_TRIP_REASON_PREFIX + containerId)
            .remove(KEY_ARMED_AT_PREFIX + containerId)
            .apply()
        return CircuitState(containerId, false, "Reset by user", 0L)
    }

    fun isTripped(context: Context, containerId: Int): Boolean =
        prefs(context).getBoolean(KEY_TRIPPED_PREFIX + containerId, false)

    fun inspect(context: Context, containerId: Int): CircuitState {
        val p = prefs(context)
        return CircuitState(
            containerId = containerId,
            isTripped = p.getBoolean(KEY_TRIPPED_PREFIX + containerId, false),
            reason = p.getString(KEY_TRIP_REASON_PREFIX + containerId, "") ?: "",
            armedAtMs = p.getLong(KEY_ARMED_AT_PREFIX + containerId, 0L)
        )
    }
}
