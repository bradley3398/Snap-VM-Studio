package com.ruralerides.snapvm.engine

import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.truncate

/**
 * Persisted calibration and gesture configuration for Direct Touch, Trackpad Relative,
 * and External Display / DeX Touchpad input modes.
 */
data class TouchCalibrationConfig(
    val pointerSpeedScale: Float = 1.4f,
    val trackpadAcceleration: Boolean = true,
    val trackpadAccelerationLevel: TrackpadAccelerationLevel = TrackpadAccelerationLevel.MEDIUM,
    val trackpadTapToClick: Boolean = true,
    val naturalScrolling: Boolean = false,
    val scrollSpeedMultiplier: Float = 1.0f,
    val longPressRightClickDelayMs: Int = 420,
    val directTouchOffsetX: Float = 0f,
    val directTouchOffsetY: Float = 0f,
    val directTouchLongPressRightClick: Boolean = true,
    val directTouchTwoFingerRightClick: Boolean = true,
    val showPrecisionCrosshair: Boolean = false
) {
    fun clamped(): TouchCalibrationConfig = copy(
        pointerSpeedScale = pointerSpeedScale.coerceIn(0.4f, 3.0f),
        trackpadAcceleration = trackpadAcceleration && trackpadAccelerationLevel != TrackpadAccelerationLevel.OFF,
        scrollSpeedMultiplier = scrollSpeedMultiplier.coerceIn(0.5f, 3.0f),
        longPressRightClickDelayMs = longPressRightClickDelayMs.coerceIn(200, 800),
        directTouchOffsetX = directTouchOffsetX.coerceIn(-48f, 48f),
        directTouchOffsetY = directTouchOffsetY.coerceIn(-48f, 48f)
    )
}

data class ViewportRectF(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/**
 * Single source of truth for viewport projection, pinch-zoom & pan clamping,
 * calibrated canvas-to-framebuffer mapping, scroll wheel step quantization, and
 * interactive crosshair drift calibration across Compose Canvas, Native SurfaceView,
 * and JVM unit tests.
 */
object TouchInputCalibration {

    const val MIN_ZOOM = 1.0f
    const val MAX_ZOOM = 3.0f

    /**
     * Computes the exact rendered guest display rectangle inside `[0..canvasWidth] x [0..canvasHeight]`,
     * honoring scaling mode (including safe downscaling in `INTEGER_1X` when `fbWidth > canvasWidth`),
     * zoom magnification (`1.0x..3.0x`), and clamped pan offsets.
     */
    fun computeDisplayViewportRect(
        canvasWidth: Float,
        canvasHeight: Float,
        fbWidth: Int,
        fbHeight: Int,
        scalingMode: ResolutionScalingMode,
        zoomScale: Float = 1.0f,
        panX: Float = 0f,
        panY: Float = 0f
    ): ViewportRectF {
        val cw = canvasWidth.coerceAtLeast(1f)
        val ch = canvasHeight.coerceAtLeast(1f)
        val fw = fbWidth.toFloat().coerceAtLeast(1f)
        val fh = fbHeight.toFloat().coerceAtLeast(1f)

        val (baseW, baseH) = when (scalingMode) {
            ResolutionScalingMode.STRETCH_FILL -> cw to ch
            ResolutionScalingMode.INTEGER_1X -> {
                val downScale = min(1f, min(cw / fw, ch / fh))
                (fw * downScale).coerceAtLeast(1f) to (fh * downScale).coerceAtLeast(1f)
            }
            ResolutionScalingMode.FIT_ASPECT -> {
                val scale = min(cw / fw, ch / fh)
                (fw * scale).coerceAtLeast(1f) to (fh * scale).coerceAtLeast(1f)
            }
        }

        val z = zoomScale.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val zoomedW = baseW * z
        val zoomedH = baseH * z
        val (clampedPanX, clampedPanY) = clampPanOffset(
            panX = panX,
            panY = panY,
            canvasWidth = cw,
            canvasHeight = ch,
            zoomedWidth = zoomedW,
            zoomedHeight = zoomedH
        )
        val left = (cw - zoomedW) / 2f + clampedPanX
        val top = (ch - zoomedH) / 2f + clampedPanY
        return ViewportRectF(
            left = left,
            top = top,
            width = zoomedW,
            height = zoomedH
        )
    }

    fun clampPanOffset(
        panX: Float,
        panY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        zoomedWidth: Float,
        zoomedHeight: Float
    ): Pair<Float, Float> {
        val maxPanX = ((zoomedWidth - canvasWidth) / 2f).coerceAtLeast(0f)
        val maxPanY = ((zoomedHeight - canvasHeight) / 2f).coerceAtLeast(0f)
        return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
    }

    /**
     * Maps view coordinates `(touchX, touchY)` inside an aspect-fit letterboxed viewport
     * `(viewWidth x viewHeight)` directly to clamped VNC framebuffer coordinates
     * `(0..fbWidth-1, 0..fbHeight-1)`.
     */
    fun mapLetterboxTouchToVnc(
        touchX: Float,
        touchY: Float,
        viewWidth: Float,
        viewHeight: Float,
        fbWidth: Int,
        fbHeight: Int
    ): Pair<Int, Int> {
        if (fbWidth <= 0 || fbHeight <= 0 || viewWidth <= 0f || viewHeight <= 0f) return 0 to 0
        val scale = min(viewWidth / fbWidth.toFloat(), viewHeight / fbHeight.toFloat())
        val renderedWidth = (fbWidth * scale).coerceAtLeast(1f)
        val renderedHeight = (fbHeight * scale).coerceAtLeast(1f)
        val offsetX = (viewWidth - renderedWidth) / 2f
        val offsetY = (viewHeight - renderedHeight) / 2f
        val normX = ((touchX - offsetX) / renderedWidth).coerceIn(0f, 1f)
        val normY = ((touchY - offsetY) / renderedHeight).coerceIn(0f, 1f)
        val maxFbX = (fbWidth - 1).coerceAtLeast(0)
        val maxFbY = (fbHeight - 1).coerceAtLeast(0)
        val vncX = (normX * maxFbX).roundToInt().coerceIn(0, maxFbX)
        val vncY = (normY * maxFbY).roundToInt().coerceIn(0, maxFbY)
        return vncX to vncY
    }

    /**
     * Unified letterbox touch-to-framebuffer mapper shared by both SnapQGE zero-copy
     * native displays and VNC framebuffers across dynamic guest resizes (`640x480` -> `1280x720`).
     */
    fun mapLetterboxTouchToFramebuffer(
        touchX: Float,
        touchY: Float,
        viewWidth: Float,
        viewHeight: Float,
        fbWidth: Int,
        fbHeight: Int
    ): Pair<Int, Int> = mapLetterboxTouchToVnc(
        touchX = touchX,
        touchY = touchY,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
        fbWidth = fbWidth,
        fbHeight = fbHeight
    )

    /**
     * Maps an Android touch coordinate inside the display container to exact clamped
     * guest framebuffer pixel coordinates `(0..fbWidth-1, 0..fbHeight-1)` while applying
     * viewport scaling, pinch-zoom/pan, and user-calibrated X/Y offsets.
     */
    fun mapCanvasPointToFramebuffer(
        touchX: Float,
        touchY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        fbWidth: Int,
        fbHeight: Int,
        scalingMode: ResolutionScalingMode,
        zoomScale: Float = 1.0f,
        panX: Float = 0f,
        panY: Float = 0f,
        calibrationOffsetX: Float = 0f,
        calibrationOffsetY: Float = 0f
    ): Pair<Int, Int> {
        if (fbWidth <= 0 || fbHeight <= 0) return 0 to 0
        val maxFbX = (fbWidth - 1).coerceAtLeast(0)
        val maxFbY = (fbHeight - 1).coerceAtLeast(0)
        if (scalingMode == ResolutionScalingMode.FIT_ASPECT &&
            zoomScale <= 1.001f &&
            panX == 0f &&
            panY == 0f &&
            calibrationOffsetX == 0f &&
            calibrationOffsetY == 0f
        ) {
            return mapLetterboxTouchToVnc(
                touchX = touchX,
                touchY = touchY,
                viewWidth = canvasWidth,
                viewHeight = canvasHeight,
                fbWidth = fbWidth,
                fbHeight = fbHeight
            )
        }
        val rect = computeDisplayViewportRect(
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            fbWidth = fbWidth,
            fbHeight = fbHeight,
            scalingMode = scalingMode,
            zoomScale = zoomScale,
            panX = panX,
            panY = panY
        )
        val normX = ((touchX - rect.left) / rect.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val normY = ((touchY - rect.top) / rect.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val vx = (normX * maxFbX + calibrationOffsetX).roundToInt().coerceIn(0, maxFbX)
        val vy = (normY * maxFbY + calibrationOffsetY).roundToInt().coerceIn(0, maxFbY)
        return vx to vy
    }

    /**
     * Quantizes accumulated finger scroll distance into signed VNC wheel clicks (`+1` = wheel down,
     * `-1` = wheel up) and leftover sub-step remainder, honoring speed multiplier and Natural Scroll.
     */
    fun computeScrollWheelSteps(
        accumulatedPx: Float,
        deltaPx: Float,
        density: Float,
        scrollSpeedMultiplier: Float,
        naturalScrolling: Boolean
    ): Pair<Int, Float> {
        val safeDensity = density.coerceAtLeast(1f)
        val mult = scrollSpeedMultiplier.coerceIn(0.5f, 3.0f)
        val stepPx = (20f * safeDensity) / mult
        val effectiveDelta = if (naturalScrolling) -deltaPx else deltaPx
        val total = accumulatedPx + effectiveDelta
        if (abs(total) < stepPx) {
            return 0 to total
        }
        val clicks = truncate(total / stepPx).toInt()
        val remainder = total - (clicks * stepPx)
        return clicks to remainder
    }

    /**
     * Given an interactive target pad tap `(tappedX, tappedY)` when the user aimed at
     * target `(targetX, targetY)` inside a calibration pad of `(padWidth x padHeight)`,
     * computes the corrective framebuffer pixel offset `(offsetX, offsetY)` clamped to `-48..+48`.
     */
    fun computeDriftCalibrationOffset(
        targetX: Float,
        targetY: Float,
        tappedX: Float,
        tappedY: Float,
        padWidth: Float,
        padHeight: Float,
        fbWidth: Int,
        fbHeight: Int
    ): Pair<Float, Float> {
        val w = padWidth.coerceAtLeast(1f)
        val h = padHeight.coerceAtLeast(1f)
        val fw = fbWidth.coerceAtLeast(1).toFloat()
        val fh = fbHeight.coerceAtLeast(1).toFloat()
        val dxFb = ((targetX - tappedX) / w) * fw
        val dyFb = ((targetY - tappedY) / h) * fh
        return dxFb.coerceIn(-48f, 48f) to dyFb.coerceIn(-48f, 48f)
    }

    /**
     * Pass 9 #5: Locks physical USB/Bluetooth mice via Android's `View.requestPointerCapture()`
     * (`SOURCE_MOUSE_RELATIVE`) so FPS/RTS games and desktop OSes get true 1:1 mouse look.
     */
    fun setHardwarePointerCapture(targetView: android.view.View?, enabled: Boolean): Boolean {
        if (targetView == null || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
            return false
        }
        return runCatching {
            if (enabled) {
                targetView.isFocusable = true
                targetView.isFocusableInTouchMode = true
                targetView.requestFocus()
                targetView.requestPointerCapture()
                true
            } else {
                targetView.releasePointerCapture()
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Applies relative mouse motion (`AXIS_RELATIVE_X` / `AXIS_RELATIVE_Y` or `event.x` / `event.y`)
     * from a captured pointer event directly onto the guest framebuffer cursor coordinates.
     */
    fun applyCapturedMouseRelativeDelta(
        currentFbX: Float,
        currentFbY: Float,
        relDx: Float,
        relDy: Float,
        sensitivity: Float,
        fbWidth: Int,
        fbHeight: Int
    ): Pair<Float, Float> {
        val maxW = (fbWidth - 1).coerceAtLeast(1).toFloat()
        val maxH = (fbHeight - 1).coerceAtLeast(1).toFloat()
        val gain = sensitivity.coerceIn(0.25f, 4.0f)
        val nextX = (currentFbX + relDx * gain).coerceIn(0f, maxW)
        val nextY = (currentFbY + relDy * gain).coerceIn(0f, maxH)
        return nextX to nextY
    }
}

/**
 * Pass 11 #5: Android 16 Desktop Mode & Samsung DeX hardware keyboard shortcut forwarding
 * for Alt+Tab (`0xFFE9` + `0xFF09`), Meta/Win key (`0xFFEB`), and Ctrl+C / Ctrl+V (`0xFFE3` + `c`/`v`).
 */
object DesktopKeyboardShortcutForwarder {
    const val KEYSYM_LEFT_CTRL: Int = 0xFFE3
    const val KEYSYM_LEFT_ALT: Int = 0xFFE9
    const val KEYSYM_SUPER_WIN: Int = 0xFFEB
    const val KEYSYM_TAB: Int = 0xFF09

    fun resolveHardwareShortcutCombo(
        keyCode: Int,
        isCtrlPressed: Boolean,
        isAltPressed: Boolean,
        isMetaPressed: Boolean
    ): List<Int>? {
        return when {
            isAltPressed && keyCode == android.view.KeyEvent.KEYCODE_TAB ->
                listOf(KEYSYM_LEFT_ALT, KEYSYM_TAB)
            isCtrlPressed && keyCode == android.view.KeyEvent.KEYCODE_C ->
                listOf(KEYSYM_LEFT_CTRL, 'c'.code)
            isCtrlPressed && keyCode == android.view.KeyEvent.KEYCODE_V ->
                listOf(KEYSYM_LEFT_CTRL, 'v'.code)
            keyCode == android.view.KeyEvent.KEYCODE_META_LEFT ||
                keyCode == android.view.KeyEvent.KEYCODE_META_RIGHT ||
                (isMetaPressed && keyCode == android.view.KeyEvent.KEYCODE_UNKNOWN) ->
                listOf(KEYSYM_SUPER_WIN)
            else -> null
        }
    }
}

