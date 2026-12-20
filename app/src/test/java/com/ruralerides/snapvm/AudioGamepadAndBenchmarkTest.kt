package com.ruralerides.snapvm

import android.view.KeyEvent
import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge
import com.ruralerides.snapvm.core.licenses.OpenSourceLicensesRegistry
import com.ruralerides.snapvm.engine.OpenSourceCredits
import com.ruralerides.snapvm.engine.SnapSpeedBenchmarkEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioGamepadAndBenchmarkTest {

    @Test
    fun `gamepad xinput bridge enforces scaled radial deadzone trigger normalization and zero-on-disconnect`() {
        val bridge = SnapGamepadXInputBridge(leftDeadzone = 0.15f, rightDeadzone = 0.15f, triggerThreshold = 0.05f)

        // Inside deadzone -> exact 0
        val (dzX, dzY) = SnapGamepadXInputBridge.applyScaledRadialDeadzone(0.08f, -0.08f, 0.15f)
        assertEquals(0.toShort(), dzX)
        assertEquals(0.toShort(), dzY)

        // NaN safety -> exact 0
        val (nanX, nanY) = SnapGamepadXInputBridge.applyScaledRadialDeadzone(Float.NaN, Float.POSITIVE_INFINITY, 0.15f)
        assertEquals(0.toShort(), nanX)
        assertEquals(0.toShort(), nanY)

        // Full deflection with Y inversion (Android -1.0f UP -> XInput +32767)
        val (fullX, fullY) = SnapGamepadXInputBridge.applyScaledRadialDeadzone(0f, -1f, 0.15f)
        assertEquals(0.toShort(), fullX)
        assertEquals(32767.toShort(), fullY)

        // Trigger normalization (0..255) supporting both LTRIGGER and BRAKE fallback
        assertEquals(0, SnapGamepadXInputBridge.normalizeTriggerAxis(0.02f, 0f, 0.05f))
        assertEquals(255, SnapGamepadXInputBridge.normalizeTriggerAxis(0f, 1.0f, 0.05f))

        // Full stateful flow + hotplug disconnect zeroing
        assertTrue(bridge.onKeyEvent(42, KeyEvent.KEYCODE_BUTTON_A, true, "Xbox Wireless"))
        val active = bridge.onAxisSample(
            deviceId = 42,
            leftX = 1f,
            leftY = 0f,
            rightX = 0f,
            rightY = -1f,
            hatX = 1f,
            hatY = 0f,
            leftTrigger = 1f,
            rightTrigger = 0.5f
        )
        assertNotNull(active)
        assertTrue((active!!.buttons and SnapGamepadXInputBridge.XINPUT_GAMEPAD_A) != 0)
        assertTrue((active.buttons and SnapGamepadXInputBridge.XINPUT_GAMEPAD_DPAD_RIGHT) != 0)
        assertEquals(255, active.leftTrigger)
        assertEquals(32767.toShort(), active.thumbLX)

        // Wire packet check (20 bytes, little endian)
        val pkt = active.toWirePacket()
        assertEquals(SnapGamepadXInputBridge.XINPUT_PACKET_BYTES, pkt.size)
        val bb = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(bb.int > 0) // packetNumber
        assertEquals(active.buttons.toShort(), bb.short)
        assertEquals(255, bb.get().toInt() and 0xFF) // leftTrigger

        // Disconnect MUST clear all buttons, sticks, and triggers immediately
        assertTrue(bridge.unregisterDevice(42))
        val cleared = bridge.getSlotState(0)!!
        assertFalse(cleared.connected)
        assertEquals(0, cleared.buttons)
        assertEquals(0, cleared.leftTrigger)
        assertEquals(0, cleared.rightTrigger)
        assertEquals(0.toShort(), cleared.thumbLX)
        assertEquals(0.toShort(), cleared.thumbRY)
    }

    @Test
    fun `display host handles ultrawide letterboxing split-screen zero and NaN coordinates without crashing`() {
        val dir = Files.createTempDirectory("snapvm_disp_edge").toFile()
        try {
            val host = SnapDisplayHost(dir, displayNumber = 1)
            host.start(SnapDisplayHost.DisplayProtocol.WAYLAND, width = 1920, height = 1080, dpi = 160)

            // 21:9 ultrawide view (2560x1080) with 16:9 guest -> pillarboxed left/right margins (320px each)
            val center = host.mapTouchToAbsolutePointer(1280f, 540f, 2560f, 1080f, preserveAspectFit = true)
            assertEquals(960, center.guestX)
            assertEquals(540, center.guestY)

            // Out-of-bounds negative & extreme touch clamps cleanly to [0..width-1]
            val neg = host.mapTouchToAbsolutePointer(-500f, -200f, 2560f, 1080f)
            assertEquals(0, neg.guestX)
            assertEquals(0, neg.guestY)

            // NaN / Infinite / 0x0 split-screen resize transition must never throw
            val nanSample = host.mapTouchToAbsolutePointer(Float.NaN, Float.POSITIVE_INFINITY, 0f, -10f)
            assertTrue(nanSample.guestX in 0..1919)
            assertTrue(nanSample.guestY in 0..1079)

            // Resolution cap enforces 8K ceiling
            host.updateResolution(99999, 99999, 999)
            assertEquals(7680, host.state.value.width)
            assertEquals(4320, host.state.value.height)
            assertEquals(480, host.state.value.dpi)

            host.stop()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `audio engine recovers cleanly from route change disconnects`() {
        val dir = Files.createTempDirectory("snapvm_audio_route").toFile()
        try {
            val engine = SnapAudioEngine(dir)
            assertTrue(engine.start(context = null, sampleRateHz = 48000, channels = 2))
            assertEquals(0, engine.state.value.routeChangeCount)
            assertTrue(engine.handleAudioRouteChanged("Bluetooth disconnect test"))
            assertEquals(1, engine.state.value.routeChangeCount)
            assertTrue(engine.state.value.running)
            engine.stop()
            assertFalse(engine.state.value.running)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `speed benchmark engine parses real tool outputs fuzz-safely and persists JSON history`() {
        val dir = Files.createTempDirectory("snapvm_bench_real").toFile()
        try {
            val hud = SnapSpeedBenchmarkEngine.parseDxvkHudLog(
                """
                # DXVK HUD CSV
                fps,frametime
                NaN,Inf
                0.0,0.0
                -5,10
                60.0,16.67
                58.5,17.09
                61.2,16.34
                """.trimIndent()
            )
            assertNotNull(hud)
            assertEquals(3, hud!!.sampleCount)
            assertTrue(hud.discardedInvalidLines >= 3)
            assertTrue(hud.avgFps in 58.0..62.0)

            val fio = SnapSpeedBenchmarkEngine.parseFioOutput(
                "READ: bw=640MiB/s (671MB/s)\nWRITE: bw=320MiB/s (335MB/s)"
            )
            assertNotNull(fio)
            assertEquals(640.0, fio!!.readMbPerSec!!, 0.1)
            assertEquals(320.0, fio.writeMbPerSec!!, 0.1)

            val r1 = SnapSpeedBenchmarkEngine.BenchmarkRecord(
                engineKind = SnapSpeedBenchmarkEngine.BenchmarkEngineKind.WINE,
                targetId = "wine_slot_1",
                targetName = "DXVK Test",
                configLabel = "Turnip 25.2",
                bootTimeMs = 1800L,
                avgFps = hud.avgFps,
                frameTimeP95Ms = hud.p95FrameTimeMs,
                diskReadMbPerSec = fio.readMbPerSec,
                diskWriteMbPerSec = fio.writeMbPerSec
            )
            assertTrue(SnapSpeedBenchmarkEngine.saveRecord(dir, r1))
            val loaded = SnapSpeedBenchmarkEngine.loadHistory(dir, SnapSpeedBenchmarkEngine.BenchmarkEngineKind.WINE, "wine_slot_1")
            assertEquals(1, loaded.size)
            assertEquals("DXVK Test", loaded[0].targetName)
            assertEquals(1800L, loaded[0].bootTimeMs)

            // Verify Open-Source License Attribution Registry completeness
            assertTrue(OpenSourceLicensesRegistry.entries.size >= 10)
            val allCreditIds = OpenSourceCredits.CORE_UPSTREAM_PROJECTS.map { it.id }.toSet()
            assertTrue(allCreditIds.contains("qemu"))
            assertTrue(allCreditIds.contains("fexcore"))
            assertTrue(allCreditIds.contains("wayland_xlorie"))
            assertTrue(allCreditIds.contains("oboe_aaudio"))
            assertTrue(allCreditIds.contains("proot"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
