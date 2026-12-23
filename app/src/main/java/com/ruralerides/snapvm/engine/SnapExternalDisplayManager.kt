package com.ruralerides.snapvm.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * External Monitor (HDMI / USB-C DP-Alt-Mode) Desktop Mode Manager & Physical Shortcut Capture Policy.
 */
object SnapExternalDisplayManager {

    enum class AspectProfile(val label: String) {
        STANDARD_16_9("16:9 Widescreen"),
        ULTRAWIDE_21_9("21:9 Ultrawide"),
        SUPER_ULTRAWIDE_32_9("32:9 Super Ultrawide"),
        CUSTOM("Custom Desktop")
    }

    data class ExternalDisplayProfile(
        val displayId: Int,
        val displayName: String,
        val widthPx: Int,
        val heightPx: Int,
        val refreshHz: Float,
        val recommendedDpi: Int,
        val scaleFactor: Float,
        val aspectProfile: AspectProfile,
        val presetLabel: String
    ) {
        val isUltrawide: Boolean
            get() = aspectProfile == AspectProfile.ULTRAWIDE_21_9 || aspectProfile == AspectProfile.SUPER_ULTRAWIDE_32_9
    }

    data class DesktopMonitorHandoffState(
        val externalDisplayConnected: Boolean = false,
        val activeProfile: ExternalDisplayProfile? = null,
        val touchOverlayAutoCollapsed: Boolean = false,
        val preferHardwarePointerCapture: Boolean = false,
        val savedPhoneTouchOverlayVisible: Boolean = true,
        val capturePhysicalShortcuts: Boolean = false
    )

    private val _state = MutableStateFlow(DesktopMonitorHandoffState())
    val state: StateFlow<DesktopMonitorHandoffState> = _state.asStateFlow()

    @Volatile
    private var displayManager: DisplayManager? = null

    @Volatile
    private var listener: DisplayManager.DisplayListener? = null

    fun resolveExternalDisplayProfile(
        widthPx: Int,
        heightPx: Int,
        refreshHz: Float = 60f,
        displayId: Int = 1,
        displayName: String = "External Display"
    ): ExternalDisplayProfile {
        val safeW = (widthPx.coerceAtLeast(800) / 2) * 2
        val safeH = (heightPx.coerceAtLeast(600) / 2) * 2
        val ratio = safeW.toFloat() / safeH.toFloat()

        val aspect = when {
            ratio >= 3.1f -> AspectProfile.SUPER_ULTRAWIDE_32_9
            ratio >= 2.20f -> AspectProfile.ULTRAWIDE_21_9
            abs(ratio - (16f / 9f)) <= 0.14f -> AspectProfile.STANDARD_16_9
            else -> AspectProfile.CUSTOM
        }

        val (dpi, scale, preset) = when {
            safeW >= 3840 && safeH >= 2160 -> Triple(144, 1.50f, "4K UHD Desktop (${safeW}x${safeH})")
            safeW >= 3440 && safeH >= 1440 && aspect == AspectProfile.ULTRAWIDE_21_9 ->
                Triple(120, 1.25f, "21:9 WQHD Ultrawide (${safeW}x${safeH})")
            safeW >= 2560 && safeH >= 1440 ->
                Triple(120, 1.25f, "16:9 QHD Desktop (${safeW}x${safeH})")
            safeW >= 2560 && safeH >= 1080 && aspect == AspectProfile.ULTRAWIDE_21_9 ->
                Triple(96, 1.00f, "21:9 FHD Ultrawide (${safeW}x${safeH})")
            safeW >= 1920 && safeH >= 1080 ->
                Triple(96, 1.00f, "16:9 Full HD Desktop (${safeW}x${safeH})")
            else -> Triple(96, 1.00f, "${aspect.label} (${safeW}x${safeH})")
        }

        return ExternalDisplayProfile(
            displayId = displayId,
            displayName = displayName.ifBlank { "External Monitor" },
            widthPx = safeW,
            heightPx = safeH,
            refreshHz = refreshHz.coerceIn(30f, 240f),
            recommendedDpi = dpi,
            scaleFactor = scale,
            aspectProfile = aspect,
            presetLabel = preset
        )
    }

    fun onExternalDisplayAttached(
        profile: ExternalDisplayProfile,
        currentPhoneTouchOverlayVisible: Boolean = _state.value.savedPhoneTouchOverlayVisible
    ): DesktopMonitorHandoffState {
        val prev = _state.value
        val savedPhonePref = if (prev.externalDisplayConnected) {
            prev.savedPhoneTouchOverlayVisible
        } else {
            currentPhoneTouchOverlayVisible
        }
        val next = prev.copy(
            externalDisplayConnected = true,
            activeProfile = profile,
            touchOverlayAutoCollapsed = true,
            preferHardwarePointerCapture = true,
            savedPhoneTouchOverlayVisible = savedPhonePref
        )
        _state.value = next
        return next
    }

    fun onExternalDisplayDetached(): DesktopMonitorHandoffState {
        val prev = _state.value
        val next = prev.copy(
            externalDisplayConnected = false,
            activeProfile = null,
            touchOverlayAutoCollapsed = false,
            preferHardwarePointerCapture = false
        )
        _state.value = next
        return next
    }

    fun setPhysicalShortcutCapture(enabled: Boolean) {
        _state.value = _state.value.copy(capturePhysicalShortcuts = enabled)
    }

    fun install(context: Context) {
        if (listener != null) return
        val dm = runCatching {
            context.applicationContext.getSystemService(DisplayManager::class.java)
        }.getOrNull() ?: return
        displayManager = dm

        fun refreshExternalDisplays() {
            runCatching {
                val external = dm.displays?.firstOrNull { d ->
                    d != null && d.displayId != Display.DEFAULT_DISPLAY && d.state != Display.STATE_OFF
                }
                if (external != null) {
                    val mode = external.mode
                    val profile = resolveExternalDisplayProfile(
                        widthPx = mode?.physicalWidth ?: 1920,
                        heightPx = mode?.physicalHeight ?: 1080,
                        refreshHz = mode?.refreshRate ?: external.refreshRate,
                        displayId = external.displayId,
                        displayName = external.name.orEmpty().ifBlank { "External Monitor" }
                    )
                    onExternalDisplayAttached(profile)
                } else if (_state.value.externalDisplayConnected) {
                    onExternalDisplayDetached()
                }
            }
        }

        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = refreshExternalDisplays()
            override fun onDisplayRemoved(displayId: Int) = refreshExternalDisplays()
            override fun onDisplayChanged(displayId: Int) = refreshExternalDisplays()
        }
        val registered = runCatching {
            dm.registerDisplayListener(l, Handler(Looper.getMainLooper()))
            true
        }.getOrDefault(false)
        if (registered) {
            listener = l
        }
        refreshExternalDisplays()
    }

    fun uninstall() {
        val dm = displayManager
        val l = listener
        if (dm != null && l != null) {
            runCatching { dm.unregisterDisplayListener(l) }
        }
        listener = null
        displayManager = null
    }
}

object PhysicalShortcutCapturePolicy {

    sealed class ShortcutDecision {
        data class ForwardToGuest(val label: String) : ShortcutDecision()
        data object ReleaseCaptureChord : ShortcutDecision()
        data object PassToAndroidHost : ShortcutDecision()
    }

    fun evaluateKeyEvent(
        keyCode: Int,
        metaState: Int,
        captureEnabled: Boolean
    ): ShortcutDecision {
        val rightCtrlPressed = (metaState and KeyEvent.META_CTRL_RIGHT_ON) != 0 || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT
        val shiftPressed = (metaState and KeyEvent.META_SHIFT_ON) != 0 ||
            keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT
        if (captureEnabled && rightCtrlPressed && shiftPressed) {
            return ShortcutDecision.ReleaseCaptureChord
        }

        if (!captureEnabled) return ShortcutDecision.PassToAndroidHost

        val altPressed = (metaState and KeyEvent.META_ALT_ON) != 0
        val ctrlPressed = (metaState and KeyEvent.META_CTRL_ON) != 0
        val metaPressed = (metaState and KeyEvent.META_META_ON) != 0

        return when {
            altPressed && keyCode == KeyEvent.KEYCODE_TAB -> ShortcutDecision.ForwardToGuest("Alt+Tab")
            keyCode == KeyEvent.KEYCODE_META_LEFT || keyCode == KeyEvent.KEYCODE_META_RIGHT || metaPressed ->
                ShortcutDecision.ForwardToGuest("Win/Super")
            keyCode == KeyEvent.KEYCODE_ESCAPE -> ShortcutDecision.ForwardToGuest("Esc")
            ctrlPressed && keyCode == KeyEvent.KEYCODE_C -> ShortcutDecision.ForwardToGuest("Ctrl+C")
            ctrlPressed && keyCode == KeyEvent.KEYCODE_V -> ShortcutDecision.ForwardToGuest("Ctrl+V")
            ctrlPressed && keyCode == KeyEvent.KEYCODE_Z -> ShortcutDecision.ForwardToGuest("Ctrl+Z")
            keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 ->
                ShortcutDecision.ForwardToGuest("F${keyCode - KeyEvent.KEYCODE_F1 + 1}")
            else -> ShortcutDecision.PassToAndroidHost
        }
    }
}
