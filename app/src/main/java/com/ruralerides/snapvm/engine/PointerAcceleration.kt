/*
 * Ported and adapted from QubeVM (https://github.com/rhn-1k/QubeVM)
 * Copyright (C) Rhn 2026
 * Licensed under GNU General Public License (GPL-2.0-or-later / GPL-3.0)
 */
package com.ruralerides.snapvm.engine

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Accumulates scaled fractional trackpad deltas and emits whole-pixel integer steps while carrying
 * the sub-pixel remainder forward so fine cursor positioning is never rounded away.
 *
 * Includes a ballistic velocity curve (`updateTrackpadDelta`) normalized by display density and
 * VM framebuffer size so slow micro-nudges offer pinpoint accuracy while fast swipes glide
 * smoothly across the entire desktop.
 */
class PointerAcceleration(initialScale: Float = 1.4f) {

    var speedScale: Float = initialScale.coerceIn(0.3f, 3.0f)
        set(value) {
            field = value.coerceIn(0.3f, 3.0f)
        }

    var accelerationEnabled: Boolean = true

    var accelerationLevel: TrackpadAccelerationLevel = TrackpadAccelerationLevel.MEDIUM

    private var accumX = 0f
    private var accumY = 0f

    fun clear() {
        accumX = 0f
        accumY = 0f
    }

    fun updateDx(dx: Float): Float {
        accumX += speedScale * dx
        val result = if (accumX >= 0f) floor(accumX) else ceil(accumX)
        accumX -= result
        return result
    }

    fun updateDy(dy: Float): Float {
        accumY += speedScale * dy
        val result = if (accumY >= 0f) floor(accumY) else ceil(accumY)
        accumY -= result
        return result
    }

    /**
     * Smooth ballistic (or 1:1 raw linear when [accelerationEnabled] is false or [accelerationLevel] is OFF)
     * 2D trackpad glide step:
     * - Converts Android raw touch pixels into density-independent dp (`dxPx / density`)
     * - Scales smoothly with VM framebuffer resolution (`fbWidth / 1024f`)
     * - Applies a 4-level (`OFF`, `LOW`, `MEDIUM`, `HIGH`) velocity curve based on finger speed in dp/ms
     */
    fun updateTrackpadDelta(
        dxPx: Float,
        dyPx: Float,
        density: Float,
        fbWidth: Int,
        fbHeight: Int,
        dtMs: Long
    ): Pair<Float, Float> {
        val safeDensity = density.coerceAtLeast(1f)
        val dxDp = dxPx / safeDensity
        val dyDp = dyPx / safeDensity
        val clampedDt = dtMs.coerceIn(4L, 50L).toFloat()
        val distDp = hypot(dxDp, dyDp)
        val speedDpPerMs = distDp / clampedDt

        val effectiveLevel = if (!accelerationEnabled) TrackpadAccelerationLevel.OFF else accelerationLevel
        val gain = ballisticGain(speedDpPerMs, effectiveLevel)
        val resScale = ((maxOf(fbWidth, fbHeight).coerceIn(640, 3840)) / 1024f).coerceIn(0.85f, 2.0f)
        // Convert screen touch displacement into guest framebuffer pixels.
        // Base scale delivers ~1.4 guest pixels per dp at 1.0x speed, giving natural 1:1 desktop glide.
        val effectiveScale = (speedScale * gain * resScale * 1.45f) / safeDensity

        accumX += dxPx * effectiveScale
        accumY += dyPx * effectiveScale
        val stepX = if (accumX >= 0f) floor(accumX) else ceil(accumX)
        val stepY = if (accumY >= 0f) floor(accumY) else ceil(accumY)
        accumX -= stepX
        accumY -= stepY
        return stepX to stepY
    }

    companion object {
        fun ballisticGain(
            speedDpPerMs: Float,
            level: TrackpadAccelerationLevel = TrackpadAccelerationLevel.MEDIUM
        ): Float {
            if (level == TrackpadAccelerationLevel.OFF) return 1.0f
            val v = speedDpPerMs.coerceAtLeast(0f)
            val baseGain = when {
                v <= 0.20f -> 0.85f // Responsive anti-jitter floor for pixel-perfect small clicks
                v <= 1.20f -> {
                    val t = (v - 0.20f) / (1.20f - 0.20f)
                    val smooth = t * t * (3f - 2f * t)
                    0.85f + smooth * (1.50f - 0.85f)
                }
                else -> {
                    val t = ((v - 1.20f) / 1.60f).coerceIn(0f, 1f)
                    val smooth = t * t * (3f - 2f * t)
                    1.50f + smooth * (2.40f - 1.50f)
                }
            }
            return when (level) {
                TrackpadAccelerationLevel.OFF -> 1.0f
                TrackpadAccelerationLevel.LOW -> (1.0f + (baseGain - 1.0f) * 0.55f).coerceIn(0.82f, 1.85f)
                TrackpadAccelerationLevel.MEDIUM -> baseGain
                TrackpadAccelerationLevel.HIGH -> (1.0f + (baseGain - 1.0f) * 1.45f).coerceIn(0.78f, 3.25f)
            }
        }
    }
}
