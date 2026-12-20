package com.ruralerides.snapvm.core.thermal

/**
 * JNI bridge to `libsnapvm_core.so` (`snap_thermal_adpf.cpp`).
 *
 * Exposes Android Dynamic Performance Framework (`APerformanceHintManager` /
 * `APerformanceHint_createSession` / `reportActualWorkDuration` / `setPreferPowerEfficiency`)
 * and `AThermal_getThermalHeadroom()`.
 */
object SnapThermalJniBridge {

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("snapvm_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun nativeIsAdpfSupported(): Boolean

    @JvmStatic
    external fun nativeIsThermalHeadroomSupported(): Boolean

    @JvmStatic
    external fun nativeGetCurrentThreadId(): Int

    @JvmStatic
    external fun nativeCreateHintSession(
        tidsArray: IntArray,
        targetDurationNanos: Long,
        preferPowerEfficiency: Boolean
    ): Long

    @JvmStatic
    external fun nativeReportActualWorkDuration(
        sessionHandle: Long,
        actualDurationNanos: Long
    ): Boolean

    @JvmStatic
    external fun nativeUpdateTargetWorkDuration(
        sessionHandle: Long,
        targetDurationNanos: Long
    ): Boolean

    @JvmStatic
    external fun nativeSetPreferPowerEfficiency(
        sessionHandle: Long,
        enabled: Boolean
    ): Boolean

    @JvmStatic
    external fun nativeCloseHintSession(sessionHandle: Long)

    @JvmStatic
    external fun nativeGetThermalStatus(): Int

    @JvmStatic
    external fun nativeGetThermalHeadroom(forecastSeconds: Int): Float
}
