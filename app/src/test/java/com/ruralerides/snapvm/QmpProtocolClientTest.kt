package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.QmpClient
import com.ruralerides.snapvm.engine.QmpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.StringReader
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QmpProtocolClientTest {

    @Test
    fun `skips interleaved async QMP events before greeting and command replies`() {
        val stream = listOf(
            """{"timestamp":{"seconds":1,"microseconds":1},"event":"VNC_CONNECTED","data":{}}""",
            """{"QMP":{"version":{"qemu":{"micro":4,"minor":1,"major":11},"package":"SnapVM"},"capabilities":["oob"]}}""",
            """{"timestamp":{"seconds":1,"microseconds":2},"event":"BALLOON_CHANGE","data":{"actual":2147483648}}""",
            """{"timestamp":{"seconds":1,"microseconds":3},"event":"RTC_CHANGE","data":{"offset":0}}""",
            """{"return":{"running":true,"status":"running"}}"""
        ).joinToString("\n") + "\n"

        val reader = BufferedReader(StringReader(stream))
        val greeting = QmpClient.readQmpGreeting(reader)
        assertTrue("Greeting must skip leading async events", QmpClient.isQmpGreetingLine(greeting))

        val reply = QmpClient.readNonEventReply(reader)
        val (running, status) = QmpClient.parseStatusJson(reply)
        assertTrue(running)
        assertEquals("running", status)
    }

    @Test
    fun `rejects QMP JSON errors and HMP error replies`() {
        val errReply = QmpClient.evaluateQmpReply(
            """{"error":{"class":"GenericError","desc":"Device 'drive0' is locked"}}""",
            "OK"
        )
        assertFalse(errReply.success)
        assertTrue(errReply.message.contains("locked"))

        val hmpErrReply = QmpClient.evaluateQmpReply(
            """{"return":"Error while writing VM state: No space left on device\r\n"}""",
            "Saved"
        )
        assertFalse("HMP error string inside return must fail", hmpErrReply.success)

        val okReply = QmpClient.evaluateQmpReply("""{"return":{}}""", "Paused")
        assertTrue(okReply.success)
        assertEquals("Paused", okReply.message)
    }

    @Test
    fun `saveQuiescedSnapshot always runs guest-fsfreeze-thaw on both success failure and exception`() = runBlocking {
        val client = QmpClient()

        // Case 1: savevm fails with QmpResponse(success=false)
        val thawCalls1 = AtomicInteger(0)
        val res1 = client.saveQuiescedSnapshot(
            qmpSocketPath = "/tmp/qmp.sock",
            guestAgentSocketPath = "/tmp/qga.sock",
            tag = "snap_fail",
            freezeExecutor = { QmpResponse(true, """{"return":2}""", "frozen") },
            thawExecutor = {
                thawCalls1.incrementAndGet()
                QmpResponse(true, """{"return":2}""", "thawed")
            },
            snapshotExecutor = { _, _ -> QmpResponse(false, """{"error":{}}""", "disk full") }
        )
        assertFalse(res1.success)
        assertEquals("Thaw MUST run when savevm fails", 1, thawCalls1.get())

        // Case 2: savevm throws RuntimeException
        val thawCalls2 = AtomicInteger(0)
        val threw = runCatching {
            client.saveQuiescedSnapshot(
                qmpSocketPath = "/tmp/qmp.sock",
                guestAgentSocketPath = "/tmp/qga.sock",
                tag = "snap_throw",
                freezeExecutor = { QmpResponse(true, """{"return":1}""", "frozen") },
                thawExecutor = {
                    thawCalls2.incrementAndGet()
                    QmpResponse(true, """{"return":1}""", "thawed")
                },
                snapshotExecutor = { _, _ -> throw IllegalStateException("QMP pipe broken") }
            )
        }.isFailure
        assertTrue(threw)
        assertEquals("Thaw MUST run in finally even when savevm throws", 1, thawCalls2.get())
    }
}
