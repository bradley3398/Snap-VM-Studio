package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.GuestKeyBackend
import com.ruralerides.snapvm.engine.GuestKeyboardRouter
import com.ruralerides.snapvm.engine.HwBridgeIoDisposition
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.SnapHwBridgeClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class SmS936uInputUiAndThermalPolishTest {

    @Test
    fun keyboardRouter_commitTextRoutesToQgeWhenVncDisconnected() {
        val qgeEvents = mutableListOf<Pair<Int, Boolean>>()
        val vncTexts = mutableListOf<String>()
        val qmpTexts = mutableListOf<String>()

        val backend = GuestKeyboardRouter.dispatchText(
            text = "Hi\n",
            qgeConnected = true,
            vncConnected = false,
            qmpAvailable = true,
            sendQgeKey = { sym, down -> qgeEvents.add(sym to down) },
            sendVncText = { vncTexts.add(it) },
            sendQmpText = { qmpTexts.add(it) }
        )

        assertEquals(GuestKeyBackend.QGE, backend)
        assertTrue(vncTexts.isEmpty())
        assertTrue(qmpTexts.isEmpty())
        assertEquals(
            listOf(
                'H'.code to true, 'H'.code to false,
                'i'.code to true, 'i'.code to false,
                0xFF0D to true, 0xFF0D to false
            ),
            qgeEvents
        )
    }

    @Test
    fun keyboardRouter_backspaceAndEnterRouteToQgeWhenVncUnattached() {
        val qgeEvents = mutableListOf<Pair<Int, Boolean>>()
        val qmpKeys = mutableListOf<List<String>>()

        val bksp = GuestKeyboardRouter.dispatchKeyEvent(
            keysym = 0xFF08,
            down = true,
            qgeConnected = true,
            vncConnected = false,
            qmpAvailable = true,
            sendQgeKey = { sym, down -> qgeEvents.add(sym to down) },
            sendVncKey = { _, _ -> throw AssertionError("Should not touch VNC when QGE is active") },
            sendQmpKey = { qmpKeys.add(it) }
        )
        val enter = GuestKeyboardRouter.dispatchKeyEvent(
            keysym = 0xFF0D,
            down = true,
            qgeConnected = true,
            vncConnected = false,
            qmpAvailable = true,
            sendQgeKey = { sym, down -> qgeEvents.add(sym to down) },
            sendVncKey = { _, _ -> throw AssertionError("Should not touch VNC when QGE is active") },
            sendQmpKey = { qmpKeys.add(it) }
        )

        assertEquals(GuestKeyBackend.QGE, bksp)
        assertEquals(GuestKeyBackend.QGE, enter)
        assertTrue(qmpKeys.isEmpty())
        assertEquals(listOf(0xFF08 to true, 0xFF0D to true), qgeEvents)
    }

    @Test
    fun keyboardRouter_fallsBackToVncThenQmpWhenQgeDisconnected() {
        val vncTexts = mutableListOf<String>()
        val qmpTexts = mutableListOf<String>()

        assertEquals(
            GuestKeyBackend.VNC,
            GuestKeyboardRouter.dispatchText(
                text = "abc",
                qgeConnected = false,
                vncConnected = true,
                qmpAvailable = true,
                sendQgeKey = { _, _ -> throw AssertionError("QGE is disconnected") },
                sendVncText = { vncTexts.add(it) },
                sendQmpText = { qmpTexts.add(it) }
            )
        )
        assertEquals(listOf("abc"), vncTexts)
        assertTrue(qmpTexts.isEmpty())

        assertEquals(
            GuestKeyBackend.QMP,
            GuestKeyboardRouter.dispatchText(
                text = "xyz",
                qgeConnected = false,
                vncConnected = false,
                qmpAvailable = true,
                sendQgeKey = { _, _ -> throw AssertionError("QGE is disconnected") },
                sendVncText = { throw AssertionError("VNC is disconnected") },
                sendQmpText = { qmpTexts.add(it) }
            )
        )
        assertEquals(listOf("xyz"), qmpTexts)
    }

    @Test
    fun inputKeyDiagLimiter_capsPerSessionAndResetsOnNewSession() {
        val limiter = GuestKeyboardRouter.InputKeyDiagLimiter(maxLogsPerSession = 3)
        val emitted = (1..5).mapNotNull {
            limiter.formatIfAllowed("7:100", GuestKeyBackend.QGE, "key sym=0xFF0D down=1")
        }
        assertEquals(3, emitted.size)
        assertTrue(emitted.first().startsWith("[SNAPVM-INPUT-KEY] backend=QGE n=1/3 "))
        assertTrue(emitted.last().startsWith("[SNAPVM-INPUT-KEY] backend=QGE n=3/3 "))

        val nextSession = limiter.formatIfAllowed("7:200", GuestKeyBackend.QMP, "text len=4 sample=\"test\"")
        assertNotNull(nextSession)
        assertTrue(nextSession!!.startsWith("[SNAPVM-INPUT-KEY] backend=QMP n=1/3 "))
    }

    @Test
    fun displayAndConsoleScreen_hidesToolbarWithImeAndInlinesToolsMenu() {
        val displayFile = File("src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt")
        assertTrue("DisplayAndConsoleScreen.kt missing", displayFile.exists())
        val source = displayFile.readText()

        assertTrue(
            "showProKeyboardToolbar must start hidden (false)",
            source.contains("var showProKeyboardToolbar by remember { mutableStateOf(false) }")
        )
        assertTrue(
            "Must observe WindowInsets.ime to auto-hide toolbar on soft keyboard dismiss",
            source.contains("WindowInsets.ime.getBottom") && source.contains("if (wasImeVisible && !isImeVisible)")
        )
        assertTrue(
            "Special Keys bar must include a compact KeyboardHide close button",
            source.contains("testTag(\"hide_pro_keyboard_toolbar_button\")")
        )
        assertTrue(
            "Soft keyboard proxy must handle raw KeyEvents via onPreviewKeyEvent",
            source.contains(".onPreviewKeyEvent { keyEvent ->") && source.contains("KEYCODE_DEL")
        )
        assertFalse(
            "Floating QuickPillDockOverlay must be removed from DisplayAndConsoleScreen.kt",
            source.contains("QuickPillDockOverlay(")
        )
        assertTrue(
            "Windowed Studio tab bar must include inline AI Tools chip",
            source.contains("testTag(\"tab_inline_ai_tools\")")
        )
        assertTrue(
            "Fullscreen HUD Tools dropdown must include Snappy AI, LAN/QR, and Perf HUD toggle",
            source.contains("testTag(\"hud_snappy_ai_button\")") &&
                source.contains("testTag(\"hud_lan_qr_button\")") &&
                source.contains("testTag(\"hud_perf_hud_toggle_button\")")
        )
        val wineViewer = File("src/main/java/com/ruralerides/snapvm/ui/screens/WineContainerViewerScreen.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/ruralerides/snapvm/ui/screens/WineContainerViewerScreen.kt")
        if (wineViewer.exists()) {
            assertTrue(
                "QuickPillDockOverlay must remain available for WineContainerViewerScreen.kt",
                wineViewer.readText().contains("QuickPillDockOverlay(")
            )
        }
    }

    @Test
    fun thermalAudioImmunity_matchesMixerAndCaseInsensitiveKeywords() {
        assertTrue(QemuProcessManager.AUDIO_THREAD_COMM_KEYWORDS.contains("mixer"))
        assertTrue(QemuProcessManager.isAudioThreadComm("AAudioOut"))
        assertTrue(QemuProcessManager.isAudioThreadComm("HDA_Playback"))
        assertTrue(QemuProcessManager.isAudioThreadComm("snd_pcm_0"))
        assertTrue(QemuProcessManager.isAudioThreadComm("audio-mixer"))
        assertTrue(QemuProcessManager.isAudioThreadComm("MIXER_THREAD"))
        assertFalse(QemuProcessManager.isAudioThreadComm("CPU 0/TCG"))
    }

    @Test
    fun thermalDiag_summarizesUniqueCommsCappedTo20WhenAtLeast10Threads() {
        val tempRoot = Files.createTempDirectory("thermal_diag_test").toFile()
        try {
            // Fewer than 10 threads -> null
            for (i in 1..9) {
                val tidDir = File(tempRoot, "${1000 + i}").apply { mkdirs() }
                File(tidDir, "comm").writeText("qemu-vcpu-$i\n")
            }
            assertNull(QemuProcessManager.buildUnmatchedAudioThreadDiag(tempRoot, fallbackPid = 4242))

            // 25 threads with 2 duplicate names -> 23 unique, capped to 20 with "(+3 more)"
            for (i in 10..25) {
                val tidDir = File(tempRoot, "${1000 + i}").apply { mkdirs() }
                val name = if (i >= 24) "qemu-vcpu-1" else "qemu-worker-$i"
                File(tidDir, "comm").writeText("$name\n")
            }
            val diag = QemuProcessManager.buildUnmatchedAudioThreadDiag(tempRoot, fallbackPid = 4242)
            assertNotNull(diag)
            assertTrue(diag!!.startsWith("[THERMAL-DIAG] PID 4242 scanned=25 threads protectedAudio=0 uniqueComms=["))
            assertTrue(diag.endsWith("(+3 more)"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun hwBridge_delaysBeforeFlaggingErrorAndTreatsGuestShutdownAsBenign() = runBlocking {
        assertEquals(450L, SnapHwBridgeClient.GUEST_SHUTDOWN_GRACE_MS)

        // Simulate QEMU exiting between the first check (still alive) and the delayed re-check (exited).
        val checks = AtomicInteger(0)
        val dispositionExiting = SnapHwBridgeClient.resolveDisconnectDisposition(
            throwable = IOException("Connection reset by peer (ECONNRESET)"),
            everConnected = true,
            isShuttingDown = false,
            isPeerAlive = { checks.incrementAndGet() == 1 },
            graceMs = 20L
        )
        assertEquals(HwBridgeIoDisposition.BENIGN_SHUTDOWN, dispositionExiting)
        assertEquals(2, checks.get())

        // If peer stays alive past graceMs, it remains a real error.
        val eofChecks = AtomicInteger(0)
        val dispositionAlive = SnapHwBridgeClient.resolveDisconnectDisposition(
            throwable = EOFException("hwbridge EOF after 0/12 bytes"),
            everConnected = true,
            isShuttingDown = false,
            isPeerAlive = {
                eofChecks.incrementAndGet()
                true
            },
            graceMs = 20L
        )
        assertEquals(HwBridgeIoDisposition.REAL_ERROR, dispositionAlive)
        assertEquals(2, eofChecks.get())
    }
}
