package com.ruralerides.snapvm.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import kotlin.math.abs

/**
 * Universal form-factor & external-display engine supporting:
 * - Android 15–17 Desktop Mode, Samsung DeX, Motorola Ready For, Lenovo PC Mode,
 *   Honor/Xiaomi Desktop, and USB-C HDMI/Miracast external displays (via standard DisplayManager)
 * - Dual-Screen Phone-as-Glass-Trackpad + Keyboard + Telemetry Deck
 * - Foldable Mini-Laptop Tabletop Posture (VM top half, controls bottom half)
 * - Gaming Handheld Controller-to-Desktop Mouse Mode
 */
object UniversalFormFactorEngine {

    enum class FormFactorMode(val label: String) {
        PHONE_HANDHELD("Phone"),
        TABLET_DESKTOP("Tablet / Desktop"),
        FOLDABLE_TABLETOP("Foldable Mini-Laptop"),
        EXTERNAL_DOCK_DUAL_SCREEN("External Monitor Dock"),
        GAMING_HANDHELD("Gaming Handheld")
    }

    enum class ExternalDockAction {
        SHOW_VM_ON_EXTERNAL,
        PHONE_GLASS_TRACKPAD_DECK
    }

    data class DisplayEnvironment(
        val displayId: Int,
        val name: String,
        val widthPx: Int,
        val heightPx: Int,
        val refreshHz: Int,
        val isExternal: Boolean
    )

    data class GamepadMouseDelta(
        val dx: Float,
        val dy: Float,
        val leftClickPressed: Boolean,
        val rightClickPressed: Boolean,
        val dpadUp: Boolean,
        val dpadDown: Boolean,
        val dpadLeft: Boolean,
        val dpadRight: Boolean,
        val toggleHudChord: Boolean
    )

    data class SafeAreaInsetsPx(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    fun evaluateFormFactor(
        smallestWidthDp: Int,
        hasExternalDisplay: Boolean,
        isFoldedHalfOpen: Boolean,
        hasGamepadConnected: Boolean
    ): FormFactorMode = when {
        hasExternalDisplay -> FormFactorMode.EXTERNAL_DOCK_DUAL_SCREEN
        isFoldedHalfOpen -> FormFactorMode.FOLDABLE_TABLETOP
        hasGamepadConnected && smallestWidthDp >= 520 -> FormFactorMode.GAMING_HANDHELD
        smallestWidthDp >= 600 -> FormFactorMode.TABLET_DESKTOP
        else -> FormFactorMode.PHONE_HANDHELD
    }

    /**
     * Pure JVM gamepad-to-desktop-mouse mapper:
     * Right stick -> cursor delta, R2 -> left click, L2 -> right click,
     * D-pad -> arrow keys, L1+R1 -> HUD toggle chord.
     */
    fun mapGamepadToDesktopMouse(
        rightStickX: Float,
        rightStickY: Float,
        l2Trigger: Float,
        r2Trigger: Float,
        dpadX: Float,
        dpadY: Float,
        l1Pressed: Boolean,
        r1Pressed: Boolean,
        deadzone: Float = 0.14f,
        sensitivityPx: Float = 18.0f
    ): GamepadMouseDelta {
        val adjX = if (abs(rightStickX) < deadzone) 0f else (rightStickX - kotlin.math.sign(rightStickX) * deadzone) / (1f - deadzone)
        val adjY = if (abs(rightStickY) < deadzone) 0f else (rightStickY - kotlin.math.sign(rightStickY) * deadzone) / (1f - deadzone)
        return GamepadMouseDelta(
            dx = (adjX.coerceIn(-1f, 1f)) * sensitivityPx,
            dy = (adjY.coerceIn(-1f, 1f)) * sensitivityPx,
            leftClickPressed = r2Trigger >= 0.45f,
            rightClickPressed = l2Trigger >= 0.45f,
            dpadLeft = dpadX <= -0.5f,
            dpadRight = dpadX >= 0.5f,
            dpadUp = dpadY <= -0.5f,
            dpadDown = dpadY >= 0.5f,
            toggleHudChord = l1Pressed && r1Pressed
        )
    }

    fun fitViewportInsideSafeArea(
        containerW: Int,
        containerH: Int,
        insets: SafeAreaInsetsPx
    ): Pair<Int, Int> {
        val w = (containerW - insets.left - insets.right).coerceAtLeast(320)
        val h = (containerH - insets.top - insets.bottom).coerceAtLeast(240)
        return w to h
    }

    fun listExternalDisplays(context: Context): List<DisplayEnvironment> {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        return dm.displays.orEmpty().mapNotNull { d ->
            if (d.displayId == Display.DEFAULT_DISPLAY) return@mapNotNull null
            val mode = runCatching { d.mode }.getOrNull()
            DisplayEnvironment(
                displayId = d.displayId,
                name = d.name.orEmpty().ifBlank { "External Display ${d.displayId}" },
                widthPx = mode?.physicalWidth ?: 1920,
                heightPx = mode?.physicalHeight ?: 1080,
                refreshHz = (mode?.refreshRate ?: 60f).toInt().coerceIn(30, 240),
                isExternal = true
            )
        }
    }

    fun observeExternalDisplays(
        context: Context,
        onChanged: (List<DisplayEnvironment>) -> Unit
    ): (() -> Unit)? {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return null
        val handler = Handler(Looper.getMainLooper())
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = onChanged(listExternalDisplays(context))
            override fun onDisplayRemoved(displayId: Int) = onChanged(listExternalDisplays(context))
            override fun onDisplayChanged(displayId: Int) = onChanged(listExternalDisplays(context))
        }
        dm.registerDisplayListener(listener, handler)
        return { runCatching { dm.unregisterDisplayListener(listener) } }
    }
}
