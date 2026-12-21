package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.Socket
import java.nio.file.Files

/**
 * Unmocked loopback socket & config tests verifying the PulseAudio Native Protocol v31 mixer flow
 * used by `lxqt-panel`'s `plugin-volume`, `pavucontrol`, and `pactl`, plus PRoot-safe `client.conf`
 * and hardened LXQt `panel.conf`.
 */
class PulseAudioBridgeProtocolTest {

    private fun ByteArrayOutputStream.paU32(value: Int) {
        write('L'.code)
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.paString(value: String?) {
        if (value == null) {
            write('N'.code)
        } else {
            write('t'.code)
            write(value.toByteArray(Charsets.UTF_8))
            write(0)
        }
    }

    private fun ByteArrayOutputStream.paBool(value: Boolean) {
        write(if (value) '1'.code else '0'.code)
    }

    private fun ByteArrayOutputStream.paArbitrary(bytes: ByteArray) {
        write('x'.code)
        write((bytes.size ushr 24) and 0xFF)
        write((bytes.size ushr 16) and 0xFF)
        write((bytes.size ushr 8) and 0xFF)
        write(bytes.size and 0xFF)
        write(bytes)
    }

    private fun ByteArrayOutputStream.paCvolumeStereo(paVolume: Int) {
        write('v'.code)
        write(2) // stereo
        repeat(2) {
            write((paVolume ushr 24) and 0xFF)
            write((paVolume ushr 16) and 0xFF)
            write((paVolume ushr 8) and 0xFF)
            write(paVolume and 0xFF)
        }
    }

    private fun sendControlFrame(out: DataOutputStream, payload: ByteArray) {
        out.writeInt(payload.size)
        out.writeInt(-1) // control channel = 0xFFFFFFFF
        out.writeInt(0)
        out.writeInt(0)
        out.writeInt(0)
        out.write(payload)
        out.flush()
    }

    private fun readControlFrame(dis: DataInputStream): ByteArray {
        val len = dis.readInt()
        val channel = dis.readInt()
        dis.readInt()
        dis.readInt()
        dis.readInt()
        assertEquals("Expected control channel 0xFFFFFFFF", -1, channel)
        val payload = ByteArray(len)
        dis.readFully(payload)
        return payload
    }

    private class TagReader(val buf: ByteArray) {
        var pos = 0

        fun readU32(): Int {
            assertEquals("Expected PA_TAG_U32 'L' at pos=$pos", 'L'.code.toByte(), buf[pos])
            val v = ((buf[pos + 1].toInt() and 0xFF) shl 24) or
                ((buf[pos + 2].toInt() and 0xFF) shl 16) or
                ((buf[pos + 3].toInt() and 0xFF) shl 8) or
                (buf[pos + 4].toInt() and 0xFF)
            pos += 5
            return v
        }

        fun readU8(): Int {
            assertEquals("Expected PA_TAG_U8 'B' at pos=$pos", 'B'.code.toByte(), buf[pos])
            val v = buf[pos + 1].toInt() and 0xFF
            pos += 2
            return v
        }

        fun readBool(): Boolean {
            val tag = buf[pos++]
            assertTrue("Expected PA_TAG_BOOLEAN at pos=${pos - 1}", tag == '1'.code.toByte() || tag == '0'.code.toByte())
            return tag == '1'.code.toByte()
        }

        fun readStringOrNull(): String? {
            val tag = buf[pos++]
            if (tag == 'N'.code.toByte()) return null
            assertEquals("Expected PA_TAG_STRING 't' at pos=${pos - 1}", 't'.code.toByte(), tag)
            val start = pos
            while (buf[pos] != 0.toByte()) pos++
            val s = String(buf, start, pos - start, Charsets.UTF_8)
            pos++
            return s
        }

        fun readSampleSpec() {
            assertEquals("Expected PA_TAG_SAMPLE_SPEC 'a' at pos=$pos", 'a'.code.toByte(), buf[pos])
            pos += 7 // tag + fmt + ch + u32 rate
        }

        fun readChannelMap(): Int {
            assertEquals("Expected PA_TAG_CHANNEL_MAP 'm' at pos=$pos", 'm'.code.toByte(), buf[pos])
            val ch = buf[pos + 1].toInt() and 0xFF
            pos += 2 + ch
            return ch
        }

        fun readCvolume(): IntArray {
            assertEquals("Expected PA_TAG_CVOLUME 'v' at pos=$pos", 'v'.code.toByte(), buf[pos])
            val ch = buf[pos + 1].toInt() and 0xFF
            pos += 2
            return IntArray(ch) {
                val v = ((buf[pos].toInt() and 0xFF) shl 24) or
                    ((buf[pos + 1].toInt() and 0xFF) shl 16) or
                    ((buf[pos + 2].toInt() and 0xFF) shl 8) or
                    (buf[pos + 3].toInt() and 0xFF)
                pos += 4
                v
            }
        }

        fun readUsec(): Long {
            assertEquals("Expected PA_TAG_USEC 'U' at pos=$pos", 'U'.code.toByte(), buf[pos])
            pos++
            var v = 0L
            repeat(8) { v = (v shl 8) or (buf[pos++].toLong() and 0xFFL) }
            return v
        }

        fun readVolume(): Int {
            assertEquals("Expected PA_TAG_VOLUME 'V' at pos=$pos", 'V'.code.toByte(), buf[pos])
            val v = ((buf[pos + 1].toInt() and 0xFF) shl 24) or
                ((buf[pos + 2].toInt() and 0xFF) shl 16) or
                ((buf[pos + 3].toInt() and 0xFF) shl 8) or
                (buf[pos + 4].toInt() and 0xFF)
            pos += 5
            return v
        }

        fun readEmptyPropList() {
            assertEquals("Expected PA_TAG_PROPLIST 'P' at pos=$pos", 'P'.code.toByte(), buf[pos])
            assertEquals("Expected proplist terminator 'N' at pos=${pos + 1}", 'N'.code.toByte(), buf[pos + 1])
            pos += 2
        }

        fun readTimeval() {
            assertEquals("Expected PA_TAG_TIMEVAL 'T' at pos=$pos", 'T'.code.toByte(), buf[pos])
            pos += 9
        }

        fun readS64(): Long {
            assertEquals("Expected PA_TAG_S64 'r' at pos=$pos", 'r'.code.toByte(), buf[pos])
            pos++
            var v = 0L
            repeat(8) { v = (v shl 8) or (buf[pos++].toLong() and 0xFFL) }
            return v
        }

        fun readFormatInfo() {
            assertEquals("Expected PA_TAG_FORMAT_INFO 'f' at pos=$pos", 'f'.code.toByte(), buf[pos])
            pos++
            readU8() // encoding
            readEmptyPropList()
        }
    }

    private fun readReplyMatchingTag(dis: DataInputStream, expectedTag: Int, events: MutableList<Pair<Int, Int>>): TagReader {
        while (true) {
            val frame = readControlFrame(dis)
            val r = TagReader(frame)
            val cmd = r.readU32()
            val tag = r.readU32()
            if (cmd == 61) { // PA_COMMAND_SUBSCRIBE_EVENT
                events += r.readU32() to r.readU32()
                continue
            }
            assertEquals("Expected PA_COMMAND_REPLY (2) for tag=$expectedTag", 2, cmd)
            assertEquals("Reply tag mismatch", expectedTag, tag)
            return r
        }
    }

    @Test
    fun pulseAudioMixerSession_staysAliveAndHandlesFullIntrospectionAndVolumeControl() {
        WineAudioBridgeServer.stop()
        WineAudioBridgeServer.isMuted = false
        WineAudioBridgeServer.volumeGain = 1.0f
        WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.LINUX, 1.0f)
        WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.LINUX, false)

        assertTrue("PulseAudio bridge should start on loopback", WineAudioBridgeServer.start(preferredPort = 0))
        try {
            assertTrue("Bridge TCP socket should accept connections", WineAudioBridgeServer.waitForTcpReady(1500L))
            val endpoint = WineAudioBridgeServer.currentServerEndpoint()
            val host = endpoint.substringBefore(":")
            val port = endpoint.substringAfter(":").toInt()

            Socket(host, port).use { socket ->
                socket.soTimeout = 3000
                socket.tcpNoDelay = true
                val out = DataOutputStream(socket.getOutputStream())
                val dis = DataInputStream(socket.getInputStream())
                val events = mutableListOf<Pair<Int, Int>>()

                // 1. PA_COMMAND_AUTH (8)
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(8); paU32(1); paU32(35); paArbitrary(ByteArray(256))
                }.toByteArray())
                val auth = readReplyMatchingTag(dis, 1, events)
                assertEquals(31, auth.readU32())

                // 2. PA_COMMAND_SET_CLIENT_NAME (9)
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(9); paU32(2); write('P'.code); write('N'.code)
                }.toByteArray())
                val setClient = readReplyMatchingTag(dis, 2, events)
                assertEquals(1, setClient.readU32())

                // 3. PA_COMMAND_GET_SERVER_INFO (20)
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(20); paU32(3)
                }.toByteArray())
                val srv = readReplyMatchingTag(dis, 3, events)
                assertEquals("SnapVM-PulseAudio", srv.readStringOrNull())
                assertNotNull(srv.readStringOrNull())
                assertNotNull(srv.readStringOrNull())
                assertNotNull(srv.readStringOrNull())
                srv.readSampleSpec()
                assertEquals("snapvm_android_sink", srv.readStringOrNull())
                assertEquals("snapvm_android_sink.monitor", srv.readStringOrNull())
                srv.readU32() // cookie
                assertEquals(2, srv.readChannelMap())

                // 4. PA_COMMAND_GET_SINK_INFO_LIST (22) — validates PA_TAG_VOLUME ('V') base_volume
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(22); paU32(4)
                }.toByteArray())
                val sink = readReplyMatchingTag(dis, 4, events)
                assertEquals(0, sink.readU32())
                assertEquals("snapvm_android_sink", sink.readStringOrNull())
                assertNotNull(sink.readStringOrNull())
                sink.readSampleSpec()
                sink.readChannelMap()
                assertEquals(-1, sink.readU32()) // owner_module
                val vols = sink.readCvolume()
                assertEquals(2, vols.size)
                assertEquals(65536, vols[0])
                assertFalse(sink.readBool()) // mute
                assertEquals(0, sink.readU32()) // monitor_source
                assertEquals("snapvm_android_sink.monitor", sink.readStringOrNull())
                sink.readUsec()
                sink.readStringOrNull()
                sink.readU32()
                sink.readEmptyPropList()
                sink.readUsec()
                assertEquals(0x10000, sink.readVolume()) // MUST be PA_TAG_VOLUME ('V')
                assertEquals(0, sink.readU32()) // PA_SINK_RUNNING
                assertEquals(65536, sink.readU32()) // n_volume_steps
                assertEquals(-1, sink.readU32()) // card
                assertEquals(0, sink.readU32()) // n_ports
                assertEquals(null, sink.readStringOrNull()) // active_port
                assertEquals(1, sink.readU8()) // n_formats
                sink.readFormatInfo()
                assertEquals("Sink info reply must have no trailing garbage", sink.pos, sink.buf.size)

                // 5. PA_COMMAND_GET_SOURCE_INFO_LIST (24)
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(24); paU32(5)
                }.toByteArray())
                val src = readReplyMatchingTag(dis, 5, events)
                assertEquals(0, src.readU32())
                assertEquals("snapvm_android_sink.monitor", src.readStringOrNull())
                assertNotNull(src.readStringOrNull())
                src.readSampleSpec()
                src.readChannelMap()
                assertEquals(-1, src.readU32())
                src.readCvolume()
                src.readBool()
                assertEquals(0, src.readU32())
                assertEquals("snapvm_android_sink", src.readStringOrNull())
                src.readUsec()
                src.readStringOrNull()
                src.readU32()
                src.readEmptyPropList()
                src.readUsec()
                assertEquals(0x10000, src.readVolume())
                assertEquals(0, src.readU32())
                assertEquals(65536, src.readU32())
                assertEquals(-1, src.readU32())
                assertEquals(0, src.readU32())
                assertEquals(null, src.readStringOrNull())
                assertEquals(1, src.readU8())
                src.readFormatInfo()

                // 6. PA_COMMAND_LOOKUP_SINK (10) & PA_COMMAND_LOOKUP_SOURCE (11)
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(10); paU32(6); paString("snapvm_android_sink")
                }.toByteArray())
                assertEquals(0, readReplyMatchingTag(dis, 6, events).readU32())

                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(11); paU32(7); paString("snapvm_android_sink.monitor")
                }.toByteArray())
                assertEquals(0, readReplyMatchingTag(dis, 7, events).readU32())

                // 7. PA_COMMAND_GET_PLAYBACK_LATENCY (14) — validates TIMEVAL 'T' & S64 'r'
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(14); paU32(8); paU32(0)
                }.toByteArray())
                val lat = readReplyMatchingTag(dis, 8, events)
                lat.readUsec(); lat.readUsec(); lat.readBool()
                lat.readTimeval(); lat.readTimeval()
                lat.readS64(); lat.readS64()
                lat.readUsec(); lat.readUsec()

                // 8. PA_COMMAND_SUBSCRIBE (35) — keep connection alive quietly
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(35); paU32(9); paU32(0x00FF)
                }.toByteArray())
                readReplyMatchingTag(dis, 9, events)

                // 9. PA_COMMAND_SET_SINK_VOLUME (36) -> 50% (32768)
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(36); paU32(10); paU32(0); paString("snapvm_android_sink"); paCvolumeStereo(32768)
                }.toByteArray())
                readReplyMatchingTag(dis, 10, events)
                assertEquals(0.5f, WineAudioBridgeServer.mixerState.value.linuxVolume, 0.01f)

                // 10. PA_COMMAND_SET_SINK_MUTE (39) -> true
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(39); paU32(11); paU32(0); paString("snapvm_android_sink"); paBool(true)
                }.toByteArray())
                readReplyMatchingTag(dis, 11, events)
                assertTrue(WineAudioBridgeServer.mixerState.value.linuxMuted)
                assertTrue("Expected PA_COMMAND_SUBSCRIBE_EVENT for sink change", events.any { it.first == 0x0020 && it.second == 0 })

                // 11. Connection must still be alive for follow-up queries after SUBSCRIBE + volume/mute
                sendControlFrame(out, ByteArrayOutputStream().apply {
                    paU32(20); paU32(12)
                }.toByteArray())
                assertEquals("SnapVM-PulseAudio", readReplyMatchingTag(dis, 12, events).readStringOrNull())
            }
        } finally {
            WineAudioBridgeServer.stop()
            WineAudioBridgeServer.isMuted = false
            WineAudioBridgeServer.volumeGain = 1.0f
            WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.LINUX, 1.0f)
            WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.LINUX, false)
        }
    }

    @Test
    fun pulseClientConf_and_lxqtPanelConf_areProotSafe() {
        val tmpRoot = Files.createTempDirectory("snapvm_pa_conf_test").toFile()
        try {
            WineAudioBridgeServer.writeGuestPulseClientConf(
                distroRoot = tmpRoot,
                pulseServerEndpoint = "127.0.0.1:4713",
                audioEnabled = true
            )
            val etcConf = File(tmpRoot, "etc/pulse/client.conf").readText()
            val userConf = File(tmpRoot, "root/.config/pulse/client.conf").readText()
            assertEquals(etcConf, userConf)
            assertTrue(etcConf.contains("autospawn = no"))
            assertTrue(etcConf.contains("enable-shm = no"))
            assertTrue(etcConf.contains("default-server = tcp:127.0.0.1:4713"))

            val disabledConf = WineAudioBridgeServer.buildGuestPulseClientConfContent("127.0.0.1:4713", audioEnabled = false)
            assertTrue(disabledConf.contains("autospawn = no"))
            assertTrue(disabledConf.contains("enable-shm = no"))
            assertFalse(disabledConf.contains("default-server ="))

            val lxqtEnabled = SnapOsThemeAndBrandingEngine.buildLxqtPanelConf(pulseAudioEnabled = true)
            assertTrue(lxqtEnabled.contains("plugins=mainmenu,desktopswitch,taskbar,statusnotifier,tray,volume,clock"))
            assertTrue(lxqtEnabled.contains("[volume]"))

            val lxqtDisabled = SnapOsThemeAndBrandingEngine.buildLxqtPanelConf(pulseAudioEnabled = false)
            assertTrue(lxqtDisabled.contains("plugins=mainmenu,desktopswitch,taskbar,statusnotifier,tray,clock"))
            assertFalse(lxqtDisabled.contains("[volume]"))
            assertFalse(lxqtDisabled.contains(",volume,"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }
}
