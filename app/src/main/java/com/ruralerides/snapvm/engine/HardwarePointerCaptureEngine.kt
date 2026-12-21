package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure, framework-independent state machine for Android Hardware Pointer Capture
 * (`View.requestPointerCapture()` / `SOURCE_MOUSE_RELATIVE`).
 *
 * Tracks sub-pixel guest coordinates, sensitivity scaling, held mouse buttons
 * (Left=1, Middle=2, Right=3, Back=8, Forward=9), scroll conversion, modifier-based
 * escape shortcuts (`Ctrl+Alt` or `Right Ctrl`), and stuck-button cleanup on uncapture.
 */
class HardwarePointerCaptureState(
    initialX: Float = 0f,
    initialY: Float = 0f,
    initialSensitivity: Float = 1.0f
) {
    var cursorX: Float = initialX
        private set

    var cursorY: Float = initialY
        private set

    var sensitivity: Float = initialSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        set(value) {
            field = value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        }

    var captureEnabled: Boolean = true

    var isCaptured: Boolean = false
        private set

    private val heldButtons = LinkedHashSet<Int>()

    /** Canonical bitmask for primary guest buttons (Left=1, Middle=2, Right=4). */
    val primaryButtonMask: Int
        get() {
            var m = 0
            if (1 in heldButtons) m = m or 1
            if (2 in heldButtons) m = m or 2
            if (3 in heldButtons) m = m or 4
            return m
        }

    /** Full list of currently held X11 button numbers (1, 2, 3, 8, 9). */
    fun activeHeldButtons(): List<Int> = heldButtons.toList()

    private var leftCtrlDown: Boolean = false
    private var rightCtrlDown: Boolean = false
    private var leftAltDown: Boolean = false
    private var rightAltDown: Boolean = false

    fun syncCursorPosition(x: Float, y: Float, fbWidth: Int, fbHeight: Int) {
        val maxX = (fbWidth - 1).coerceAtLeast(0).toFloat()
        val maxY = (fbHeight - 1).coerceAtLeast(0).toFloat()
        cursorX = x.coerceIn(0f, maxX)
        cursorY = y.coerceIn(0f, maxY)
    }

    fun setCaptured(captured: Boolean): List<Int> {
        isCaptured = captured
        return if (!captured) {
            releaseAllHeldButtons()
        } else {
            emptyList()
        }
    }

    data class RelativeMoveResult(
        val clampedX: Int,
        val clampedY: Int,
        val scaledDx: Float,
        val scaledDy: Float,
        val primaryButtonMask: Int
    )

    /**
     * Applies a raw hardware mouse delta (`AXIS_X` / `AXIS_Y` under `SOURCE_MOUSE_RELATIVE`)
     * with sensitivity scaling and clamps the desktop cursor to `[0, fbWidth - 1] x [0, fbHeight - 1]`.
     * Returns both clamped absolute coordinates AND scaled relative deltas for grabbed mouse-look apps.
     */
    fun applyRelativeDelta(
        rawDx: Float,
        rawDy: Float,
        fbWidth: Int,
        fbHeight: Int
    ): RelativeMoveResult {
        val maxX = (fbWidth - 1).coerceAtLeast(0).toFloat()
        val maxY = (fbHeight - 1).coerceAtLeast(0).toFloat()
        val scaledDx = rawDx * sensitivity
        val scaledDy = rawDy * sensitivity
        cursorX = (cursorX + scaledDx).coerceIn(0f, maxX)
        cursorY = (cursorY + scaledDy).coerceIn(0f, maxY)
        return RelativeMoveResult(
            clampedX = cursorX.roundToInt().coerceIn(0, (fbWidth - 1).coerceAtLeast(0)),
            clampedY = cursorY.roundToInt().coerceIn(0, (fbHeight - 1).coerceAtLeast(0)),
            scaledDx = scaledDx,
            scaledDy = scaledDy,
            primaryButtonMask = primaryButtonMask
        )
    }

    /** Records an X11 mouse button transition (1=Left, 2=Middle, 3=Right, 8=Back, 9=Forward). */
    fun setButtonPressed(x11Button: Int, pressed: Boolean): Boolean {
        if (x11Button !in SUPPORTED_BUTTONS) return false
        return if (pressed) {
            heldButtons.add(x11Button)
        } else {
            heldButtons.remove(x11Button)
        }
    }

    /**
     * Reconciles `MotionEvent.buttonState` bitmask against [heldButtons] and returns `(button, pressed)`
     * transitions for any buttons that changed (handles mice reporting Back/Forward or multi-buttons
     * without an explicit `actionButton`).
     */
    fun reconcileButtonStateMask(androidButtonState: Int): List<Pair<Int, Boolean>> {
        val transitions = mutableListOf<Pair<Int, Boolean>>()
        val mapping = arrayOf(
            MotionEvent.BUTTON_PRIMARY to 1,
            MotionEvent.BUTTON_TERTIARY to 2,
            MotionEvent.BUTTON_SECONDARY to 3,
            MotionEvent.BUTTON_BACK to 8,
            MotionEvent.BUTTON_FORWARD to 9
        )
        for ((androidBit, x11Btn) in mapping) {
            val shouldBeDown = (androidButtonState and androidBit) != 0
            val wasDown = x11Btn in heldButtons
            if (shouldBeDown != wasDown) {
                if (shouldBeDown) heldButtons.add(x11Btn) else heldButtons.remove(x11Btn)
                transitions += x11Btn to shouldBeDown
            }
        }
        return transitions
    }

    /** Clears and returns all currently held mouse buttons so nothing ever stays stuck pressed. */
    fun releaseAllHeldButtons(): List<Int> {
        if (heldButtons.isEmpty()) return emptyList()
        val released = heldButtons.toList()
        heldButtons.clear()
        return released
    }

    /**
     * Tracks Ctrl / Alt hardware key state and returns `true` when the user triggers a safe
     * escape shortcut (**Right Ctrl** press or **Ctrl+Alt** pressed together).
     */
    fun onHardwareKeyEvent(keyCode: Int, isDown: Boolean): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_CTRL_LEFT -> leftCtrlDown = isDown
            KeyEvent.KEYCODE_CTRL_RIGHT -> {
                val newlyPressed = isDown && !rightCtrlDown
                rightCtrlDown = isDown
                if (newlyPressed && isCaptured) {
                    resetModifiers()
                    return true
                }
            }
            KeyEvent.KEYCODE_ALT_LEFT -> leftAltDown = isDown
            KeyEvent.KEYCODE_ALT_RIGHT -> rightAltDown = isDown
            else -> return false
        }
        val ctrlHeld = leftCtrlDown || rightCtrlDown
        val altHeld = leftAltDown || rightAltDown
        if (isDown && ctrlHeld && altHeld && isCaptured) {
            resetModifiers()
            return true
        }
        return false
    }

    fun resetModifiers() {
        leftCtrlDown = false
        rightCtrlDown = false
        leftAltDown = false
        rightAltDown = false
    }

    companion object {
        const val MIN_SENSITIVITY = 0.25f
        const val MAX_SENSITIVITY = 4.0f
        const val CAPTURE_HINT_TEXT = "Mouse captured — press Ctrl+Alt to release"
        private val SUPPORTED_BUTTONS = setOf(1, 2, 3, 8, 9)

        /**
         * Returns `true` strictly for physical mouse/trackball relative devices.
         * Never matches finger touchscreens (`SOURCE_TOUCHSCREEN`).
         */
        fun isPhysicalMouseSource(source: Int): Boolean {
            if (source == 0) return false
            val isMouse = (source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
            val isMouseRel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
            } else {
                false
            }
            return isMouse || isMouseRel
        }

        /** Maps Android `MotionEvent.actionButton` to X11 button number (1/2/3/8/9), or 0 if unmapped. */
        fun mapActionButtonToX11(actionButton: Int): Int = when (actionButton) {
            MotionEvent.BUTTON_PRIMARY -> 1
            MotionEvent.BUTTON_TERTIARY -> 2
            MotionEvent.BUTTON_SECONDARY -> 3
            MotionEvent.BUTTON_BACK -> 8
            MotionEvent.BUTTON_FORWARD -> 9
            else -> 0
        }

        /** Converts Android `AXIS_VSCROLL` / `AXIS_HSCROLL` into integer guest scroll wheel steps. */
        fun computeScrollSteps(vScroll: Float, hScroll: Float): Pair<Int, Int> {
            val vSteps = when {
                vScroll > 0.01f -> vScroll.roundToInt().coerceAtLeast(1)
                vScroll < -0.01f -> vScroll.roundToInt().coerceAtMost(-1)
                else -> 0
            }
            // Android AXIS_HSCROLL: positive scrolls right, X11 Button 6=left(+1), Button 7=right(-1)
            val hSteps = when {
                hScroll > 0.01f -> -hScroll.roundToInt().coerceAtLeast(1)
                hScroll < -0.01f -> (-hScroll).roundToInt().coerceAtLeast(1)
                else -> 0
            }
            return vSteps to hSteps
        }

        /** Ensures sub-pixel mouse reports still register at least a non-zero delta when moving. */
        fun extractRelativeDelta(axisX: Float, axisY: Float, eventX: Float, eventY: Float): Pair<Float, Float> {
            return if (abs(axisX) > 0f || abs(axisY) > 0f) {
                axisX to axisY
            } else {
                eventX to eventY
            }
        }
    }
}

/** Callback sink connecting Android pointer capture events to Linux X11, Wine, or QEMU guests. */
interface HardwarePointerCaptureCallbacks {
    fun getFramebufferSize(): Pair<Int, Int>
    fun onRelativeMove(clampedX: Int, clampedY: Int, scaledDx: Float, scaledDy: Float, primaryButtonMask: Int)
    fun onButton(x11Button: Int, pressed: Boolean, clampedX: Int, clampedY: Int, primaryButtonMask: Int)
    fun onScroll(verticalSteps: Int, horizontalSteps: Int, clampedX: Int, clampedY: Int)
    fun onReleaseAllButtons(releasedButtons: List<Int>, clampedX: Int, clampedY: Int)
    fun onCaptureStateChanged(captured: Boolean) {}
}

/**
 * Reusable controller that wires Android O+ `View.requestPointerCapture()`, `OnCapturedPointerListener`,
 * `PointerIcon.TYPE_NULL` (zero double cursor), focus-safe auto-capture, escape shortcuts
 * (`Ctrl+Alt` / `Right Ctrl`), and touchscreen isolation onto any Android [View].
 */
class HardwarePointerCaptureController(
    private val hostView: View
) {
    val state = HardwarePointerCaptureState()

    @Volatile
    var callbacks: HardwarePointerCaptureCallbacks? = null

    @Volatile
    private var pendingCaptureOnFocus: Boolean = false

    private var listenerAttached: Boolean = false

    fun install() {
        applyNullPointerIcon()
        hostView.isFocusable = true
        hostView.isFocusableInTouchMode = true
        if (!listenerAttached && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            listenerAttached = true
            hostView.setOnCapturedPointerListener { _, event ->
                handleCapturedPointerEvent(event)
            }
        }
    }

    /** Hides Android's system cursor over this surface so only the guest OS cursor is visible. */
    fun applyNullPointerIcon() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                hostView.pointerIcon = PointerIcon.getSystemIcon(hostView.context, PointerIcon.TYPE_NULL)
            }
        }
    }

    fun setCaptureEnabled(enabled: Boolean) {
        state.captureEnabled = enabled
        if (!enabled) {
            pendingCaptureOnFocus = false
            releaseCapture()
        }
    }

    fun setSensitivity(value: Float) {
        state.sensitivity = value
    }

    fun syncCursor(x: Float, y: Float) {
        val (fbW, fbH) = callbacks?.getFramebufferSize() ?: return
        state.syncCursorPosition(x, y, fbW, fbH)
    }

    /** Requests Android pointer capture only when the window actually has focus; otherwise defers. */
    fun requestCapture(): Boolean {
        if (!state.captureEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            hostView.isFocusable = true
            hostView.isFocusableInTouchMode = true
            hostView.requestFocus()
            if (hostView.hasWindowFocus()) {
                pendingCaptureOnFocus = false
                hostView.requestPointerCapture()
                true
            } else {
                pendingCaptureOnFocus = true
                false
            }
        }.getOrDefault(false)
    }

    fun releaseCapture() {
        pendingCaptureOnFocus = false
        val released = state.releaseAllHeldButtons()
        state.resetModifiers()
        if (released.isNotEmpty()) {
            val (fbW, fbH) = callbacks?.getFramebufferSize() ?: (1 to 1)
            val cx = state.cursorX.roundToInt().coerceIn(0, (fbW - 1).coerceAtLeast(0))
            val cy = state.cursorY.roundToInt().coerceIn(0, (fbH - 1).coerceAtLeast(0))
            callbacks?.onReleaseAllButtons(released, cx, cy)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                if (hostView.hasPointerCapture()) {
                    hostView.releasePointerCapture()
                }
            }
        }
        if (state.isCaptured) {
            state.setCaptured(false)
            callbacks?.onCaptureStateChanged(false)
        }
    }

    fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (hasWindowFocus) {
            applyNullPointerIcon()
            if (pendingCaptureOnFocus && state.captureEnabled) {
                pendingCaptureOnFocus = false
                requestCapture()
            }
        } else {
            pendingCaptureOnFocus = false
            releaseCapture()
        }
    }

    fun onPointerCaptureChange(hasCapture: Boolean) {
        val released = state.setCaptured(hasCapture)
        if (!hasCapture) {
            state.resetModifiers()
            if (released.isNotEmpty()) {
                val (fbW, fbH) = callbacks?.getFramebufferSize() ?: (1 to 1)
                val cx = state.cursorX.roundToInt().coerceIn(0, (fbW - 1).coerceAtLeast(0))
                val cy = state.cursorY.roundToInt().coerceIn(0, (fbH - 1).coerceAtLeast(0))
                callbacks?.onReleaseAllButtons(released, cx, cy)
            }
        } else {
            applyNullPointerIcon()
        }
        callbacks?.onCaptureStateChanged(hasCapture)
    }

    fun handleKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val isUp = event.action == KeyEvent.ACTION_UP
        if (!isDown && !isUp) return false
        if (state.onHardwareKeyEvent(event.keyCode, isDown)) {
            releaseCapture()
            return true
        }
        return false
    }

    /**
     * Handles touch vs physical mouse clicks:
     * - Physical mouse `ACTION_DOWN` auto-engages pointer capture when enabled.
     * - Finger touches always return `false` so Compose touch/trackpad gestures stay unaffected.
     */
    fun handleTouchEvent(event: MotionEvent?): Boolean {
        if (event == null) return false
        if (!HardwarePointerCaptureState.isPhysicalMouseSource(event.source)) {
            return false
        }
        applyNullPointerIcon()
        if (state.captureEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !hostView.hasPointerCapture() &&
            event.actionMasked == MotionEvent.ACTION_DOWN
        ) {
            requestCapture()
            return true
        }
        return false
    }

    /** Handles uncaptured physical mouse button presses to auto-capture cleanly. */
    fun handleGenericMotionEvent(event: MotionEvent?): Boolean {
        if (event == null) return false
        if (!HardwarePointerCaptureState.isPhysicalMouseSource(event.source)) {
            return false
        }
        applyNullPointerIcon()
        if (state.captureEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !hostView.hasPointerCapture() &&
            event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS
        ) {
            requestCapture()
            return true
        }
        return false
    }

    private fun handleCapturedPointerEvent(event: MotionEvent): Boolean {
        val cb = callbacks ?: return false
        val (fbW, fbH) = cb.getFramebufferSize()
        if (fbW <= 0 || fbH <= 0) return false
        val cx = state.cursorX.roundToInt().coerceIn(0, (fbW - 1).coerceAtLeast(0))
        val cy = state.cursorY.roundToInt().coerceIn(0, (fbH - 1).coerceAtLeast(0))

        return when (event.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                val (rawDx, rawDy) = HardwarePointerCaptureState.extractRelativeDelta(
                    axisX = event.getAxisValue(MotionEvent.AXIS_X),
                    axisY = event.getAxisValue(MotionEvent.AXIS_Y),
                    eventX = event.x,
                    eventY = event.y
                )
                val moved = state.applyRelativeDelta(rawDx, rawDy, fbW, fbH)
                if (rawDx != 0f || rawDy != 0f) {
                    cb.onRelativeMove(moved.clampedX, moved.clampedY, moved.scaledDx, moved.scaledDy, moved.primaryButtonMask)
                }
                val reconciled = state.reconcileButtonStateMask(event.buttonState)
                for ((btn, pressed) in reconciled) {
                    cb.onButton(btn, pressed, moved.clampedX, moved.clampedY, state.primaryButtonMask)
                }
                true
            }
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_DOWN -> {
                val mapped = HardwarePointerCaptureState.mapActionButtonToX11(event.actionButton)
                if (mapped != 0) {
                    if (state.setButtonPressed(mapped, true)) {
                        cb.onButton(mapped, true, cx, cy, state.primaryButtonMask)
                    }
                } else {
                    val reconciled = state.reconcileButtonStateMask(event.buttonState)
                    if (reconciled.isNotEmpty()) {
                        for ((btn, pressed) in reconciled) {
                            cb.onButton(btn, pressed, cx, cy, state.primaryButtonMask)
                        }
                    } else if (state.setButtonPressed(1, true)) {
                        cb.onButton(1, true, cx, cy, state.primaryButtonMask)
                    }
                }
                true
            }
            MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.ACTION_UP -> {
                val mapped = HardwarePointerCaptureState.mapActionButtonToX11(event.actionButton)
                if (mapped != 0) {
                    if (state.setButtonPressed(mapped, false)) {
                        cb.onButton(mapped, false, cx, cy, state.primaryButtonMask)
                    }
                } else {
                    val reconciled = state.reconcileButtonStateMask(event.buttonState)
                    if (reconciled.isNotEmpty()) {
                        for ((btn, pressed) in reconciled) {
                            cb.onButton(btn, pressed, cx, cy, state.primaryButtonMask)
                        }
                    } else if (state.setButtonPressed(1, false)) {
                        cb.onButton(1, false, cx, cy, state.primaryButtonMask)
                    }
                }
                true
            }
            MotionEvent.ACTION_SCROLL -> {
                val (vSteps, hSteps) = HardwarePointerCaptureState.computeScrollSteps(
                    vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL),
                    hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                )
                if (vSteps != 0 || hSteps != 0) {
                    cb.onScroll(vSteps, hSteps, cx, cy)
                }
                true
            }
            else -> false
        }
    }
}

/**
 * Transparent zero-double-cursor overlay [View] for Compose-rendered guest viewers
 * (Wine, QEMU Compose fallback, Linux shader mode). Finger touches always pass through
 * (`onTouchEvent` returns `false`), while physical mouse clicks engage true Android
 * Pointer Capture (`requestPointerCapture()`) with `PointerIcon.TYPE_NULL`.
 */
class PointerCaptureHostView(context: Context) : FrameLayout(context) {
    val captureController = HardwarePointerCaptureController(this)

    init {
        setWillNotDraw(true)
        isClickable = false
        captureController.install()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        captureController.onWindowFocusChanged(hasWindowFocus)
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        super.onPointerCaptureChange(hasCapture)
        captureController.onPointerCaptureChange(hasCapture)
    }

    override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
        if (captureController.handleKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        return captureController.handleTouchEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (captureController.handleGenericMotionEvent(event)) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onDetachedFromWindow() {
        captureController.releaseCapture()
        super.onDetachedFromWindow()
    }
}
