package com.ruralerides.snapvm.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.ruralerides.snapvm.engine.GuestKeyboardRouter
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Privacy-hardened AccessibilityService for physical hardware key capture ONLY when
 * the SnapVM guest console is foreground-focused and the user explicitly opts in.
 *
 * Security invariants:
 * - res/xml/snapvm_key_capture_config.xml sets android:canRetrieveWindowContent="false".
 * - NEVER reads screen content, accessibility nodes, text fields, or passwords.
 * - Immediately returns false for all events outside the SnapVM console or when disabled.
 */
class SnapVmKeyCaptureAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceConnected.set(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally ignored: canRetrieveWindowContent="false" and we only filter hardware keys.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        serviceConnected.set(false)
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        val ev = event ?: return false
        if (!isVmConsoleFocused.get()) return false
        val enabled = runCatching {
            SnapLinkPrefs.create(applicationContext).isEnabled(SnapLinkFeature.SYSTEM_KEY_CAPTURE)
        }.getOrDefault(false)
        if (!enabled) return false

        val combo = classifyInterceptedCombo(
            keyCode = ev.keyCode,
            isAltPressed = ev.isAltPressed,
            isCtrlPressed = ev.isCtrlPressed,
            isMetaPressed = ev.isMetaPressed
        ) ?: return false

        val isDown = when (ev.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }

        val dispatcher = keyComboDispatcher ?: return false
        return runCatching { dispatcher(combo, isDown) }.getOrDefault(false)
    }

    enum class InterceptedCombo(val keysyms: IntArray) {
        META_WIN(intArrayOf(0xFFEB)),
        ALT_TAB(intArrayOf(0xFFE9, 0xFF09)),
        WIN_D(intArrayOf(0xFFEB, 'd'.code)),
        WIN_E(intArrayOf(0xFFEB, 'e'.code)),
        WIN_R(intArrayOf(0xFFEB, 'r'.code)),
        WIN_L(intArrayOf(0xFFEB, 'l'.code)),
        CTRL_ALT_DEL(intArrayOf(0xFFE3, 0xFFE9, 0xFFFF))
    }

    companion object {
        private val isVmConsoleFocused = AtomicBoolean(false)
        private val serviceConnected = AtomicBoolean(false)

        @Volatile
        private var keyComboDispatcher: ((InterceptedCombo, Boolean) -> Boolean)? = null

        fun setVmConsoleFocused(focused: Boolean) {
            isVmConsoleFocused.set(focused)
        }

        fun isVmConsoleFocused(): Boolean = isVmConsoleFocused.get()

        fun isServiceConnected(): Boolean = serviceConnected.get()

        fun setComboDispatcher(dispatcher: ((InterceptedCombo, Boolean) -> Boolean)?) {
            keyComboDispatcher = dispatcher
        }

        /**
         * Pure-JVM combo classifier so hardware key interception can be tested cleanly.
         * Returns null for all regular typing/navigation keys so Android handles them normally.
         */
        fun classifyInterceptedCombo(
            keyCode: Int,
            isAltPressed: Boolean,
            isCtrlPressed: Boolean,
            isMetaPressed: Boolean
        ): InterceptedCombo? = when {
            keyCode == KeyEvent.KEYCODE_META_LEFT || keyCode == KeyEvent.KEYCODE_META_RIGHT -> InterceptedCombo.META_WIN
            keyCode == KeyEvent.KEYCODE_TAB && isAltPressed -> InterceptedCombo.ALT_TAB
            keyCode == KeyEvent.KEYCODE_D && isMetaPressed -> InterceptedCombo.WIN_D
            keyCode == KeyEvent.KEYCODE_E && isMetaPressed -> InterceptedCombo.WIN_E
            keyCode == KeyEvent.KEYCODE_R && isMetaPressed -> InterceptedCombo.WIN_R
            keyCode == KeyEvent.KEYCODE_L && isMetaPressed -> InterceptedCombo.WIN_L
            (keyCode == KeyEvent.KEYCODE_FORWARD_DEL || keyCode == KeyEvent.KEYCODE_DEL) &&
                isCtrlPressed && isAltPressed -> InterceptedCombo.CTRL_ALT_DEL
            else -> null
        }

        fun forwardComboViaRouter(
            combo: InterceptedCombo,
            isDown: Boolean,
            qgeConnected: Boolean,
            vncConnected: Boolean,
            qmpAvailable: Boolean,
            sendQgeKey: (keysym: Int, down: Boolean) -> Unit,
            sendVncKey: (keysym: Int, down: Boolean) -> Unit,
            sendQmpCombo: (List<String>) -> Unit
        ) {
            val seq = if (isDown) combo.keysyms else combo.keysyms.reversedArray()
            for (sym in seq) {
                GuestKeyboardRouter.dispatchKeyEvent(
                    keysym = sym,
                    down = isDown,
                    qgeConnected = qgeConnected,
                    vncConnected = vncConnected,
                    qmpAvailable = qmpAvailable,
                    sendQgeKey = sendQgeKey,
                    sendVncKey = sendVncKey,
                    sendQmpKey = { qcodes -> if (isDown) sendQmpCombo(qcodes) }
                )
            }
        }

        fun buildAccessibilitySettingsIntent(): Intent =
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
