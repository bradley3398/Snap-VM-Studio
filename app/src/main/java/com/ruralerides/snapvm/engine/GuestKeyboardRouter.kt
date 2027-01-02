package com.ruralerides.snapvm.engine

import java.util.Locale

enum class GuestKeyBackend {
    QGE,
    VNC,
    QMP,
    NONE
}

/**
 * Pure-JVM guest keyboard routing, X11 keysym/qcode translation, and rate-limited
 * diagnostic logging so IME `commitText()`, Backspace, Enter, and special keys work
 * identically when QGE is active (`vncAttached=0`), VNC is attached, or only QMP is live.
 */
object GuestKeyboardRouter {

    const val DEFAULT_MAX_DIAG_LOGS_PER_SESSION = 8

    fun selectBackend(
        qgeConnected: Boolean,
        vncConnected: Boolean,
        qmpAvailable: Boolean
    ): GuestKeyBackend = when {
        qgeConnected -> GuestKeyBackend.QGE
        vncConnected -> GuestKeyBackend.VNC
        qmpAvailable -> GuestKeyBackend.QMP
        else -> GuestKeyBackend.NONE
    }

    fun keysymForChar(ch: Char): Int = when (ch) {
        '\n', '\r' -> 0xFF0D
        '\t' -> 0xFF09
        '\b' -> 0xFF08
        else -> KeySymMap.unicodeToKeysym(ch.code)
    }

    fun qcodeForKeysym(keysym: Int): String? = when (keysym) {
        0x0020 -> "spc"
        0xFF0D -> "ret"
        0xFF09 -> "tab"
        0xFF08 -> "backspace"
        0xFF1B -> "esc"
        0xFFFF -> "delete"
        0xFF51 -> "left"
        0xFF52 -> "up"
        0xFF53 -> "right"
        0xFF54 -> "down"
        0xFFBE -> "f1"
        0xFFBF -> "f2"
        0xFFC0 -> "f3"
        0xFFC1 -> "f4"
        0xFFC2 -> "f5"
        0xFFC3 -> "f6"
        0xFFC4 -> "f7"
        0xFFC5 -> "f8"
        0xFFC6 -> "f9"
        0xFFC7 -> "f10"
        0xFFC8 -> "f11"
        0xFFC9 -> "f12"
        else -> null
    }

    fun qcodeComboForKeysym(
        keysym: Int,
        ctrl: Boolean = false,
        alt: Boolean = false,
        shift: Boolean = false,
        superWin: Boolean = false
    ): List<String>? {
        val base = qcodeForKeysym(keysym) ?: return null
        val list = ArrayList<String>(5)
        if (ctrl) list.add("ctrl")
        if (alt) list.add("alt")
        if (shift) list.add("shift")
        if (superWin) list.add("meta_l")
        list.add(base)
        return list
    }

    /**
     * Routes committed plain text to the active live input backend without silently dropping
     * keystrokes when QGE is active and `vncAttached=0`.
     */
    fun dispatchText(
        text: String,
        qgeConnected: Boolean,
        vncConnected: Boolean,
        qmpAvailable: Boolean,
        sendQgeKey: (keysym: Int, down: Boolean) -> Unit,
        sendVncText: (String) -> Unit,
        sendQmpText: (String) -> Unit,
        sleepBetweenEvents: () -> Unit = {}
    ): GuestKeyBackend {
        if (text.isEmpty()) return GuestKeyBackend.NONE
        val backend = selectBackend(qgeConnected, vncConnected, qmpAvailable)
        when (backend) {
            GuestKeyBackend.QGE -> {
                for (ch in text) {
                    if (ch == '\r') continue
                    val sym = keysymForChar(ch)
                    sendQgeKey(sym, true)
                    sleepBetweenEvents()
                    sendQgeKey(sym, false)
                    sleepBetweenEvents()
                }
            }
            GuestKeyBackend.VNC -> sendVncText(text)
            GuestKeyBackend.QMP -> sendQmpText(text)
            GuestKeyBackend.NONE -> Unit
        }
        return backend
    }

    /**
     * Routes a single key press/release to the active live input backend.
     */
    fun dispatchKeyEvent(
        keysym: Int,
        down: Boolean,
        qgeConnected: Boolean,
        vncConnected: Boolean,
        qmpAvailable: Boolean,
        sendQgeKey: (keysym: Int, down: Boolean) -> Unit,
        sendVncKey: (keysym: Int, down: Boolean) -> Unit,
        sendQmpKey: (qcodes: List<String>) -> Unit
    ): GuestKeyBackend {
        val backend = selectBackend(qgeConnected, vncConnected, qmpAvailable)
        when (backend) {
            GuestKeyBackend.QGE -> sendQgeKey(keysym, down)
            GuestKeyBackend.VNC -> sendVncKey(keysym, down)
            GuestKeyBackend.QMP -> {
                if (down) {
                    qcodeForKeysym(keysym)?.let { sendQmpKey(listOf(it)) }
                }
            }
            GuestKeyBackend.NONE -> Unit
        }
        return backend
    }

    fun formatDiagDetailForText(text: String): String {
        val preview = text
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
            .take(12)
        return "text len=${text.length} sample=\"$preview\""
    }

    fun formatDiagDetailForKey(keysym: Int, down: Boolean, mods: String = ""): String {
        val hex = String.format(Locale.ROOT, "0x%04X", keysym)
        val modSuffix = if (mods.isNotEmpty()) " mods=$mods" else ""
        return "key sym=$hex down=${if (down) 1 else 0}$modSuffix"
    }

    class InputKeyDiagLimiter(
        private val maxLogsPerSession: Int = DEFAULT_MAX_DIAG_LOGS_PER_SESSION
    ) {
        private var currentSessionKey: String? = null
        private var loggedCount: Int = 0

        @Synchronized
        fun reset() {
            currentSessionKey = null
            loggedCount = 0
        }

        @Synchronized
        fun formatIfAllowed(
            sessionKey: String,
            backend: GuestKeyBackend,
            detail: String
        ): String? {
            if (currentSessionKey != sessionKey) {
                currentSessionKey = sessionKey
                loggedCount = 0
            }
            if (loggedCount >= maxLogsPerSession) return null
            loggedCount++
            return "[SNAPVM-INPUT-KEY] backend=${backend.name} n=$loggedCount/$maxLogsPerSession $detail"
        }
    }
}
