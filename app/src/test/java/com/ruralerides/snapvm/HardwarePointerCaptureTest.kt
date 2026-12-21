package com.ruralerides.snapvm

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.ruralerides.snapvm.engine.HardwarePointerCaptureState
import com.ruralerides.snapvm.engine.WinlatorXServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Unmocked unit tests for Android Native Hardware Pointer Capture (`HardwarePointerCaptureState`)
 * and `WinlatorXServer` relative mouse-look / extra button (Back=8, Forward=9) wire delivery.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HardwarePointerCaptureTest {

    @Test
    fun `Relative delta accumulation preserves subpixel motion, scales sensitivity, and clamps bounds`() {
        val state = HardwarePointerCaptureState(initialX = 100f, initialY = 50f, initialSensitivity = 1.5f)
        val r1 = state.applyRelativeDelta(rawDx = 10f, rawDy = -4f, fbWidth = 800, fbHeight = 600)
        assertEquals(15f, r1.scaledDx, 0.001f)
        assertEquals(-6f, r1.scaledDy, 0.001f)
        assertEquals(115, r1.clampedX)
        assertEquals(44, r1.clampedY)

        // Subpixel deltas accumulate smoothly
        val s1 = state.applyRelativeDelta(rawDx = 0.2f, rawDy = 0.2f, fbWidth = 800, fbHeight = 600)
        val s2 = state.applyRelativeDelta(rawDx = 0.2f, rawDy = 0.2f, fbWidth = 800, fbHeight = 600)
        assertEquals(115, s1.clampedX)
        assertEquals(116, s2.clampedX)
        assertEquals(45, s2.clampedY)

        // Clamp upper & lower framebuffer edges while still preserving raw scaled deltas for mouse-look
        val hitMax = state.applyRelativeDelta(rawDx = 2000f, rawDy = 2000f, fbWidth = 800, fbHeight = 600)
        assertEquals(799, hitMax.clampedX)
        assertEquals(599, hitMax.clampedY)
        assertEquals(3000f, hitMax.scaledDx, 0.001f)

        val hitMin = state.applyRelativeDelta(rawDx = -5000f, rawDy = -5000f, fbWidth = 800, fbHeight = 600)
        assertEquals(0, hitMin.clampedX)
        assertEquals(0, hitMin.clampedY)

        // Sensitivity clamped safely to [0.25f, 4.0f]
        state.sensitivity = 99f
        assertEquals(HardwarePointerCaptureState.MAX_SENSITIVITY, state.sensitivity, 0.001f)
        state.sensitivity = 0.01f
        assertEquals(HardwarePointerCaptureState.MIN_SENSITIVITY, state.sensitivity, 0.001f)
    }

    @Test
    fun `Full mouse button mapping covers Left, Middle, Right, Back, Forward and vertical or horizontal scroll`() {
        assertEquals(1, HardwarePointerCaptureState.mapActionButtonToX11(MotionEvent.BUTTON_PRIMARY))
        assertEquals(2, HardwarePointerCaptureState.mapActionButtonToX11(MotionEvent.BUTTON_TERTIARY))
        assertEquals(3, HardwarePointerCaptureState.mapActionButtonToX11(MotionEvent.BUTTON_SECONDARY))
        assertEquals(8, HardwarePointerCaptureState.mapActionButtonToX11(MotionEvent.BUTTON_BACK))
        assertEquals(9, HardwarePointerCaptureState.mapActionButtonToX11(MotionEvent.BUTTON_FORWARD))
        assertEquals(0, HardwarePointerCaptureState.mapActionButtonToX11(0))

        // Scroll mapping: VSCROLL>0 -> Up (+), VSCROLL<0 -> Down (-); HSCROLL>0 -> Right (-), HSCROLL<0 -> Left (+)
        assertEquals(2 to 0, HardwarePointerCaptureState.computeScrollSteps(vScroll = 2.0f, hScroll = 0f))
        assertEquals(-1 to 0, HardwarePointerCaptureState.computeScrollSteps(vScroll = -0.5f, hScroll = 0f))
        assertEquals(0 to -1, HardwarePointerCaptureState.computeScrollSteps(vScroll = 0f, hScroll = 1.0f))
        assertEquals(0 to 2, HardwarePointerCaptureState.computeScrollSteps(vScroll = 0f, hScroll = -2.0f))
        assertEquals(0 to 0, HardwarePointerCaptureState.computeScrollSteps(vScroll = 0f, hScroll = 0f))

        // ButtonState bitmask reconciliation
        val state = HardwarePointerCaptureState()
        val downEvents = state.reconcileButtonStateMask(
            MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_BACK or MotionEvent.BUTTON_FORWARD
        )
        assertEquals(listOf(1 to true, 8 to true, 9 to true), downEvents)
        assertEquals(1, state.primaryButtonMask)
        assertEquals(listOf(1, 8, 9), state.activeHeldButtons())

        val upEvents = state.reconcileButtonStateMask(MotionEvent.BUTTON_BACK)
        assertEquals(listOf(1 to false, 9 to false), upEvents)
        assertEquals(0, state.primaryButtonMask)
        assertEquals(listOf(8), state.activeHeldButtons())
    }

    @Test
    fun `Uncapture and focus loss release every held button so nothing stays stuck pressed`() {
        val state = HardwarePointerCaptureState()
        state.setCaptured(true)
        assertTrue(state.setButtonPressed(1, true))
        assertTrue(state.setButtonPressed(2, true))
        assertTrue(state.setButtonPressed(3, true))
        assertTrue(state.setButtonPressed(8, true))
        assertTrue(state.setButtonPressed(9, true))
        assertEquals(7, state.primaryButtonMask)

        val released = state.setCaptured(false)
        assertFalse(state.isCaptured)
        assertEquals(listOf(1, 2, 3, 8, 9), released)
        assertEquals(0, state.primaryButtonMask)
        assertTrue(state.activeHeldButtons().isEmpty())
        assertTrue(state.releaseAllHeldButtons().isEmpty())
    }

    @Test
    fun `Ctrl+Alt and Right Ctrl escape shortcuts release capture cleanly`() {
        val state = HardwarePointerCaptureState()
        // Ignored when not captured
        assertFalse(state.onHardwareKeyEvent(KeyEvent.KEYCODE_CTRL_RIGHT, true))
        state.resetModifiers()

        state.setCaptured(true)
        // Left Ctrl alone does not release
        assertFalse(state.onHardwareKeyEvent(KeyEvent.KEYCODE_CTRL_LEFT, true))
        // Adding Left Alt triggers release
        assertTrue(state.onHardwareKeyEvent(KeyEvent.KEYCODE_ALT_LEFT, true))

        // Right Alt + Left Ctrl also triggers release
        assertFalse(state.onHardwareKeyEvent(KeyEvent.KEYCODE_ALT_RIGHT, true))
        assertTrue(state.onHardwareKeyEvent(KeyEvent.KEYCODE_CTRL_LEFT, true))

        // Right Ctrl alone triggers release immediately on press
        assertTrue(state.onHardwareKeyEvent(KeyEvent.KEYCODE_CTRL_RIGHT, true))
        assertFalse(state.onHardwareKeyEvent(KeyEvent.KEYCODE_CTRL_RIGHT, false))
    }

    @Test
    fun `Touchscreen isolation never activates pointer capture for finger devices`() {
        assertFalse(HardwarePointerCaptureState.isPhysicalMouseSource(0))
        assertFalse(HardwarePointerCaptureState.isPhysicalMouseSource(InputDevice.SOURCE_TOUCHSCREEN))
        assertFalse(HardwarePointerCaptureState.isPhysicalMouseSource(InputDevice.SOURCE_STYLUS))
        assertTrue(HardwarePointerCaptureState.isPhysicalMouseSource(InputDevice.SOURCE_MOUSE))
        assertTrue(HardwarePointerCaptureState.isPhysicalMouseSource(InputDevice.SOURCE_MOUSE_RELATIVE))
    }

    @Test
    fun `WinlatorXServer delivers relative motion, Back and Forward buttons (8 and 9), and releases held buttons`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 23
        }
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = freeDisplay,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out: OutputStream = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                // Subscribe root to ButtonPress(1<<2) | ButtonRelease(1<<3) | PointerMotion(1<<6)
                val cwa = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                cwa.put(2); cwa.put(0); cwa.putShort(4)
                cwa.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                cwa.putInt(0x00000800)
                cwa.putInt((1 shl 2) or (1 shl 3) or (1 shl 6))
                out.write(cwa.array())
                out.flush()
                Thread.sleep(60)

                srv.injectPointerEvent(100, 100, 0)
                srv.injectRelativePointerDelta(25f, -10f, 0)
                srv.injectX11Button(8, true, 125, 90)  // Back press
                srv.injectX11Button(9, true, 125, 90)  // Forward press
                srv.injectX11Button(1, true, 125, 90)  // Left press
                srv.releaseAllPointerButtons()         // Must release 8, 9, and 1

                var sawRelMotion = false
                var sawBackDown = false
                var sawForwardDown = false
                var sawBackUp = false
                var sawForwardUp = false
                var sawLeftUp = false
                val deadline = System.currentTimeMillis() + 2500L
                while (System.currentTimeMillis() < deadline &&
                    !(sawRelMotion && sawBackDown && sawForwardDown && sawBackUp && sawForwardUp && sawLeftUp)
                ) {
                    val ev = ByteArray(32)
                    try { dis.readFully(ev) } catch (_: java.net.SocketTimeoutException) { break }
                    val bb = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN)
                    val code = bb.get(0).toInt() and 0xFF
                    val detail = bb.get(1).toInt() and 0xFF
                    val rootX = bb.getShort(20).toInt()
                    val rootY = bb.getShort(22).toInt()
                    when {
                        code == 6 && rootX == 125 && rootY == 90 -> sawRelMotion = true
                        code == 4 && detail == 8 -> sawBackDown = true
                        code == 4 && detail == 9 -> sawForwardDown = true
                        code == 5 && detail == 8 -> sawBackUp = true
                        code == 5 && detail == 9 -> sawForwardUp = true
                        code == 5 && detail == 1 -> sawLeftUp = true
                    }
                }
                assertTrue("Expected relative MotionNotify to (125, 90)", sawRelMotion)
                assertTrue("Expected Back button (8) press", sawBackDown)
                assertTrue("Expected Forward button (9) press", sawForwardDown)
                assertTrue("Expected Back button (8) release via releaseAllPointerButtons", sawBackUp)
                assertTrue("Expected Forward button (9) release via releaseAllPointerButtons", sawForwardUp)
                assertTrue("Expected Left button (1) release via releaseAllPointerButtons", sawLeftUp)
            }
        } finally {
            srv.stop()
        }
    }
}
