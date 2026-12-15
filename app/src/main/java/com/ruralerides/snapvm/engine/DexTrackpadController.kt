package com.ruralerides.snapvm.engine

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Samsung DeX & Precision Laptop Trackpad Controller for [SNAPVM-X11].
 *
 * Translates raw touch/mouse deltas with configurable acceleration curve, deadzone
 * filtering, two-finger scroll velocity, and right-click / middle-click gesture mapping.
 */
object DexTrackpadController {

    data class TrackpadConfig(
        val sensitivity: Float = 1.35f,
        val accelerationEnabled: Boolean = true,
        val naturalScroll: Boolean = true,
        val scrollSensitivity: Float = 1.0f,
        val tapToClick: Boolean = true
    )

    data class PointerDelta(
        val dx: Float,
        val dy: Float
    )

    data class ScrollStep(
        val horizontalTicks: Int,
        val verticalTicks: Int
    )

    fun transformPointerDelta(
        rawDx: Float,
        rawDy: Float,
        config: TrackpadConfig = TrackpadConfig()
    ): PointerDelta {
        val speed = hypot(rawDx.toDouble(), rawDy.toDouble()).toFloat()
        if (speed < 0.05f) return PointerDelta(0f, 0f)
        val accelFactor = if (config.accelerationEnabled) {
            (1.0f + (speed / 28f).coerceIn(0f, 1.4f))
        } else {
            1.0f
        }
        val gain = config.sensitivity.coerceIn(0.3f, 4.0f) * accelFactor
        return PointerDelta(
            dx = rawDx * gain,
            dy = rawDy * gain
        )
    }

    fun computeTwoFingerScroll(
        rawDx: Float,
        rawDy: Float,
        config: TrackpadConfig = TrackpadConfig()
    ): ScrollStep {
        val sign = if (config.naturalScroll) 1 else -1
        val scale = config.scrollSensitivity.coerceIn(0.25f, 3.0f)
        val vTicks = if (abs(rawDy) >= 6f) ((rawDy * scale) / 14f).toInt() * sign else 0
        val hTicks = if (abs(rawDx) >= 8f) ((rawDx * scale) / 18f).toInt() * sign else 0
        return ScrollStep(horizontalTicks = hTicks, verticalTicks = vTicks)
    }
}
