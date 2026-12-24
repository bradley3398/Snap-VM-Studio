package com.ruralerides.snapvm.engine

import androidx.compose.runtime.Immutable
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure-Kotlin, unit-testable Input & Gesture Engine for Pure Fullscreen SNAPVM-X11 Desktops.
 *
 * Implements:
 * - **Precision Trackpad Mode** (default on 2560×1080+ HiDPI phones):
 *   - 1-finger drag with configurable sensitivity & velocity acceleration
 *   - 1-finger tap = Left Click
 *   - 2-finger tap = Right Click
 *   - 2-finger drag = Scroll Wheel (`Button4–7`)
 *   - Double-tap-hold-drag = Left-Click-Drag
 *   - 3-finger tap = Pure Fullscreen Quick Menu
 * - **Direct Touch Mode**:
 *   - 1:1 coordinate mapping + 400ms long-press = Right Click
 * - **Customizable Virtual Gamepad & Macro Overlay Profiles** saved per container.
 */
object PureFullscreenGestureEngine {

    const val LONG_PRESS_RIGHT_CLICK_MS = 400L
    const val DOUBLE_TAP_WINDOW_MS = 280L
    const val SCROLL_STEP_THRESHOLD_PX = 24f

    enum class InputMode(val id: String, val label: String) {
        PRECISION_TRACKPAD("trackpad", "Precision Trackpad"),
        DIRECT_TOUCH("direct_touch", "Direct Touch 1:1");

        companion object {
            fun resolveDefault(screenWidth: Int, screenHeight: Int, preferredId: String?): InputMode {
                return when (preferredId?.lowercase()) {
                    "trackpad" -> PRECISION_TRACKPAD
                    "direct_touch" -> DIRECT_TOUCH
                    else -> {
                        // Default to Precision Trackpad on HiDPI phones (2560x1080+)
                        val longEdge = maxOf(screenWidth, screenHeight)
                        if (longEdge >= 2400) PRECISION_TRACKPAD else DIRECT_TOUCH
                    }
                }
            }
        }
    }

    data class TrackpadMoveResult(
        val nextX: Float,
        val nextY: Float,
        val intX: Int,
        val intY: Int
    )

    /**
     * Computes smooth pointer movement with subtle velocity acceleration so slow drags give
     * pixel-accurate clicks on small XFCE/Firefox controls while fast flicks traverse 2560px screens.
     */
    fun computeTrackpadMove(
        currentX: Float,
        currentY: Float,
        deltaPxX: Float,
        deltaPxY: Float,
        screenWidth: Int,
        screenHeight: Int,
        sensitivity: Float = 1.35f
    ): TrackpadMoveResult {
        val clampedSens = sensitivity.coerceIn(0.5f, 3.0f)
        val speed = hypot(deltaPxX.toDouble(), deltaPxY.toDouble()).toFloat()
        val accelBoost = when {
            speed > 40f -> 1.85f
            speed > 18f -> 1.35f
            speed < 3f -> 0.80f
            else -> 1.0f
        }
        val gain = clampedSens * accelBoost
        val nx = (currentX + deltaPxX * gain).coerceIn(0f, (screenWidth - 1).coerceAtLeast(1).toFloat())
        val ny = (currentY + deltaPxY * gain).coerceIn(0f, (screenHeight - 1).coerceAtLeast(1).toFloat())
        return TrackpadMoveResult(nx, ny, nx.roundToInt(), ny.roundToInt())
    }

    /**
     * Converts accumulated 2-finger drag delta (px) into discrete X11 scroll wheel impulses
     * (`Button4` up / `Button5` down / `Button6` left / `Button7` right) and remaining fractional px.
     */
    fun computeScrollSteps(
        accumX: Float,
        accumY: Float,
        thresholdPx: Float = SCROLL_STEP_THRESHOLD_PX
    ): ScrollStepOutput {
        val t = thresholdPx.coerceAtLeast(8f)
        val vSteps = (accumY / t).toInt()
        val hSteps = (accumX / t).toInt()
        return ScrollStepOutput(
            verticalSteps = vSteps,
            horizontalSteps = hSteps,
            remainingX = accumX - hSteps * t,
            remainingY = accumY - vSteps * t
        )
    }

    data class ScrollStepOutput(
        val verticalSteps: Int,
        val horizontalSteps: Int,
        val remainingX: Float,
        val remainingY: Float
    )

    /**
     * Evaluates whether a single-finger press qualifies as the start of a double-tap-hold-drag
     * Left-Click-Drag gesture.
     */
    fun isDoubleTapDragStart(lastTapMs: Long, nowMs: Long): Boolean =
        lastTapMs > 0L && (nowMs - lastTapMs) in 1L..DOUBLE_TAP_WINDOW_MS

    // =========================================================================
    // VIRTUAL GAMEPAD & MACRO OVERLAY PROFILES (PER-CONTAINER)
    // =========================================================================

    @Immutable
    data class MacroKeyButton(
        val id: String,
        val label: String,
        val keySyms: List<Int>,
        val isHoldable: Boolean = true
    )

    @Immutable
    data class GamepadOverlayProfile(
        val id: String,
        val name: String,
        val leftPadButtons: List<MacroKeyButton>,
        val rightActionButtons: List<MacroKeyButton>
    )

    val BUILTIN_GAMEPAD_PROFILES: List<GamepadOverlayProfile> = listOf(
        GamepadOverlayProfile(
            id = "fps_wasd",
            name = "PC Gaming (WASD + Space/Shift/E)",
            leftPadButtons = listOf(
                MacroKeyButton("w", "W", listOf('w'.code)),
                MacroKeyButton("a", "A", listOf('a'.code)),
                MacroKeyButton("s", "S", listOf('s'.code)),
                MacroKeyButton("d", "D", listOf('d'.code))
            ),
            rightActionButtons = listOf(
                MacroKeyButton("space", "JUMP", listOf(0x0020)),
                MacroKeyButton("shift", "RUN", listOf(0xFFE1)),
                MacroKeyButton("e", "USE", listOf('e'.code)),
                MacroKeyButton("esc", "ESC", listOf(0xFF1B), isHoldable = false)
            )
        ),
        GamepadOverlayProfile(
            id = "retro_arrows",
            name = "Retro & Indie (Arrows + Z/X/Enter)",
            leftPadButtons = listOf(
                MacroKeyButton("up", "▲", listOf(0xFF52)),
                MacroKeyButton("left", "◀", listOf(0xFF51)),
                MacroKeyButton("down", "▼", listOf(0xFF54)),
                MacroKeyButton("right", "▶", listOf(0xFF53))
            ),
            rightActionButtons = listOf(
                MacroKeyButton("z", "A (Z)", listOf('z'.code)),
                MacroKeyButton("x", "B (X)", listOf('x'.code)),
                MacroKeyButton("enter", "START", listOf(0xFF0D), isHoldable = false),
                MacroKeyButton("tab", "SEL", listOf(0xFF09), isHoldable = false)
            )
        ),
        GamepadOverlayProfile(
            id = "desktop_macros",
            name = "Desktop Power Macros (Copy/Paste/F12)",
            leftPadButtons = listOf(
                MacroKeyButton("up", "▲", listOf(0xFF52)),
                MacroKeyButton("left", "◀", listOf(0xFF51)),
                MacroKeyButton("down", "▼", listOf(0xFF54)),
                MacroKeyButton("right", "▶", listOf(0xFF53))
            ),
            rightActionButtons = listOf(
                MacroKeyButton("copy", "Ctrl+C", listOf(0xFFE3, 'c'.code), isHoldable = false),
                MacroKeyButton("paste", "Ctrl+V", listOf(0xFFE3, 'v'.code), isHoldable = false),
                MacroKeyButton("alttab", "Alt+Tab", listOf(0xFFE9, 0xFF09), isHoldable = false),
                MacroKeyButton("quake", "F12", listOf(0xFFC9), isHoldable = false)
            )
        )
    )

    private const val PROFILE_FILE = "gamepad_profile.txt"

    fun saveSelectedGamepadProfileId(containerDir: File, profileId: String) {
        runCatching {
            containerDir.mkdirs()
            RootfsSafeIo.safeWriteFileAtomic(File(containerDir, PROFILE_FILE), profileId.trim(), backupBak = true)
        }
    }

    fun loadSelectedGamepadProfile(containerDir: File?): GamepadOverlayProfile {
        val raw = containerDir?.let { File(it, PROFILE_FILE) }
            ?.takeIf { it.isFile }
            ?.let { runCatching { it.readText().trim() }.getOrNull() }
        return BUILTIN_GAMEPAD_PROFILES.firstOrNull { it.id == raw } ?: BUILTIN_GAMEPAD_PROFILES.first()
    }

    /**
     * Dispatches a macro button press/release (supporting multi-key chords like Ctrl+C / Alt+Tab)
     * directly into [WinlatorXServer].
     */
    fun dispatchMacroButton(xServer: WinlatorXServer?, button: MacroKeyButton, down: Boolean) {
        if (xServer == null || button.keySyms.isEmpty()) return
        if (!button.isHoldable) {
            if (!down) return
            // Press chord in order, release in reverse order
            button.keySyms.forEach { sym -> xServer.injectKeyEvent(sym, true) }
            button.keySyms.asReversed().forEach { sym -> xServer.injectKeyEvent(sym, false) }
        } else {
            val ordered = if (down) button.keySyms else button.keySyms.asReversed()
            ordered.forEach { sym -> xServer.injectKeyEvent(sym, down) }
        }
    }

    /**
     * Dispatches a macro button press/release directly into a live RFB [VncClient]
     * (used by SnapLinux Native X.Org `Xtigervnc`/`Xvnc` sessions).
     */
    fun dispatchMacroButton(vncClient: VncClient?, button: MacroKeyButton, down: Boolean) {
        if (vncClient == null || button.keySyms.isEmpty()) return
        if (!button.isHoldable) {
            if (!down) return
            button.keySyms.forEach { sym -> vncClient.sendKeyEvent(sym, true) }
            button.keySyms.asReversed().forEach { sym -> vncClient.sendKeyEvent(sym, false) }
        } else {
            val ordered = if (down) button.keySyms else button.keySyms.asReversed()
            ordered.forEach { sym -> vncClient.sendKeyEvent(sym, down) }
        }
    }
}
