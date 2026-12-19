package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineStartupSelectionOption
import com.ruralerides.snapvm.engine.WinlatorXServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WinlatorXServerProtocolTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun pad4(len: Int): Int = (4 - (len and 3)) and 3

    private fun findFreeDisplayOffset(): Int = ServerSocket(0).use { sock ->
        val port = sock.localPort
        if (port > 6000) port - 6000 else 65
    }

    private fun writeRequest(
        out: OutputStream,
        opcode: Int,
        dataByte: Int,
        body: ByteArray = ByteArray(0)
    ) {
        val paddedLen = body.size + pad4(body.size)
        val totalBytes = 4 + paddedLen
        val words = totalBytes / 4
        val buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(opcode.toByte())
        buf.put(dataByte.toByte())
        buf.putShort(words.toShort())
        if (body.isNotEmpty()) {
            buf.put(body)
        }
        out.write(buf.array())
        out.flush()
    }

    private data class X11ReplyPacket(
        val header32: ByteArray,
        val payload: ByteArray,
        val dataByte: Int,
        val sequenceNumber: Int,
        val replyLengthWords: Int,
        val observedEvents: List<Int>
    )

    private fun readNextReply(dis: DataInputStream, expectedSeq: Int): X11ReplyPacket {
        val events = mutableListOf<Int>()
        while (true) {
            val header = ByteArray(32)
            dis.readFully(header)
            val type = header[0].toInt() and 0xFF
            if (type == 1) {
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val dataByte = header[1].toInt() and 0xFF
                val seq = bb.getShort(2).toInt() and 0xFFFF
                val replyLength = bb.getInt(4)
                assertTrue("replyLength ($replyLength) must be non-negative", replyLength >= 0)
                val payload = ByteArray(replyLength * 4)
                if (payload.isNotEmpty()) {
                    dis.readFully(payload)
                }
                assertEquals(
                    "Reply sequence number mismatch",
                    expectedSeq and 0xFFFF,
                    seq
                )
                assertEquals(
                    "Total wire bytes must equal 32 + replyLength * 4",
                    32 + replyLength * 4,
                    header.size + payload.size
                )
                return X11ReplyPacket(
                    header32 = header,
                    payload = payload,
                    dataByte = dataByte,
                    sequenceNumber = seq,
                    replyLengthWords = replyLength,
                    observedEvents = events
                )
            } else {
                // X11 Event (32 bytes) emitted asynchronously (e.g. MapNotify/Expose)
                assertTrue("Unexpected X11 Error packet (type=0, err=${header[1]})", type != 0)
                events += type
            }
        }
    }

    private fun internAtomBody(name: String): ByteArray {
        val nameBytes = name.toByteArray(Charsets.ISO_8859_1)
        val bb = ByteBuffer.allocate(4 + nameBytes.size + pad4(nameBytes.size)).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(nameBytes.size.toShort())
        bb.putShort(0)
        bb.put(nameBytes)
        return bb.array()
    }

    private fun queryExtensionBody(name: String): ByteArray {
        val nameBytes = name.toByteArray(Charsets.ISO_8859_1)
        val bb = ByteBuffer.allocate(4 + nameBytes.size + pad4(nameBytes.size)).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(nameBytes.size.toShort())
        bb.putShort(0)
        bb.put(nameBytes)
        return bb.array()
    }

    private fun getPropertyBody(wid: Int, atom: Int, typeAtom: Int = 0): ByteArray {
        val bb = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(wid)
        bb.putInt(atom)
        bb.putInt(typeAtom)
        bb.putInt(0) // longOffset
        bb.putInt(1024) // longLength (1024 * 4 = 4096 bytes)
        return bb.array()
    }

    @Test
    fun `WinlatorXServer enforces exact 32 plus 4xN wire framing, sequence numbers, and CreateWindow MapWindow tracking`() {
        val xServer = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = findFreeDisplayOffset(),
            containerName = "X11 Wire Framing Test"
        )
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))

                // Connection Setup (Little-Endian X11.0, no auth)
                val setupReq = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                setupReq.put('l'.code.toByte())
                setupReq.put(0.toByte())
                setupReq.putShort(11)
                setupReq.putShort(0)
                setupReq.putShort(0)
                setupReq.putShort(0)
                setupReq.putShort(0)
                out.write(setupReq.array())
                out.flush()

                val setupPrefix = ByteArray(8)
                dis.readFully(setupPrefix)
                assertEquals(1, setupPrefix[0].toInt() and 0xFF)
                val setupWords = ByteBuffer.wrap(setupPrefix, 6, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                val setupBody = ByteArray(setupWords * 4)
                dis.readFully(setupBody)
                val xidBase = ByteBuffer.wrap(setupBody, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int

                // seq=1: op16 InternAtom("_GTK_WORKAREAS_D0")
                writeRequest(out, opcode = 16, dataByte = 0, body = internAtomBody("_GTK_WORKAREAS_D0"))
                val r1 = readNextReply(dis, expectedSeq = 1)
                val workareaAtom = ByteBuffer.wrap(r1.header32, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
                assertTrue("Expected valid _GTK_WORKAREAS_D0 atom", workareaAtom > 0)

                // seq=2: op16 InternAtom("_SNAPVM_NONEXISTENT_PROP")
                writeRequest(out, opcode = 16, dataByte = 0, body = internAtomBody("_SNAPVM_NONEXISTENT_PROP"))
                val r2 = readNextReply(dis, expectedSeq = 2)
                val absentAtom = ByteBuffer.wrap(r2.header32, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
                assertTrue(absentAtom > 0)

                // seq=3: op20 GetProperty(_GTK_WORKAREAS_D0 -> present)
                writeRequest(
                    out,
                    opcode = 20,
                    dataByte = 0,
                    body = getPropertyBody(WinlatorXServer.ROOT_WINDOW_ID, workareaAtom)
                )
                val r3 = readNextReply(dis, expectedSeq = 3)
                assertEquals(32, r3.dataByte) // format = 32
                assertEquals(4, r3.replyLengthWords)
                assertEquals(16, r3.payload.size)
                val r3Hdr = ByteBuffer.wrap(r3.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(6, r3Hdr.getInt(8)) // CARDINAL
                assertEquals(0, r3Hdr.getInt(12)) // bytesAfter == 0
                assertEquals(4, r3Hdr.getInt(16)) // valueLen == 4
                val r3Pay = ByteBuffer.wrap(r3.payload).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0, r3Pay.getInt(0))
                assertEquals(0, r3Pay.getInt(4))
                assertEquals(800, r3Pay.getInt(8))
                assertEquals(600, r3Pay.getInt(12))

                // seq=4: op20 GetProperty(_SNAPVM_NONEXISTENT_PROP -> absent, exact 32B None reply)
                writeRequest(
                    out,
                    opcode = 20,
                    dataByte = 0,
                    body = getPropertyBody(WinlatorXServer.ROOT_WINDOW_ID, absentAtom)
                )
                val r4 = readNextReply(dis, expectedSeq = 4)
                assertEquals(0, r4.dataByte) // format = 0
                assertEquals(0, r4.replyLengthWords)
                assertEquals(0, r4.payload.size)
                val r4Hdr = ByteBuffer.wrap(r4.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0, r4Hdr.getInt(8)) // propType = None (0)
                assertEquals(0, r4Hdr.getInt(12)) // bytesAfter = 0
                assertEquals(0, r4Hdr.getInt(16)) // valueLen = 0

                // seq=5: op98 QueryExtension("GLX") -> present=0 in 32-byte reply
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("GLX"))
                val r5 = readNextReply(dis, expectedSeq = 5)
                assertEquals(0, r5.replyLengthWords)
                assertEquals(0, r5.header32[8].toInt() and 0xFF)

                // seq=6: op98 QueryExtension("MIT-SHM") -> present=0 in 32-byte reply
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("MIT-SHM"))
                val r6 = readNextReply(dis, expectedSeq = 6)
                assertEquals(0, r6.replyLengthWords)
                assertEquals(0, r6.header32[8].toInt() and 0xFF)

                // seq=7: op98 QueryExtension("RANDR") -> present=1
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("RANDR"))
                val r7 = readNextReply(dis, expectedSeq = 7)
                assertEquals(0, r7.replyLengthWords)
                assertEquals(1, r7.header32[8].toInt() and 0xFF)
                assertEquals(WinlatorXServer.RANDR_OPCODE, r7.header32[9].toInt() and 0xFF)

                // seq=8: op101 GetKeyboardMapping(firstKeycode=8, count=10)
                writeRequest(out, opcode = 101, dataByte = 0, body = byteArrayOf(8, 10, 0, 0))
                val r8 = readNextReply(dis, expectedSeq = 8)
                val symsPerKeycode = r8.dataByte
                assertEquals(2, symsPerKeycode)
                assertEquals(10 * symsPerKeycode, r8.replyLengthWords)
                assertEquals(10 * symsPerKeycode * 4, r8.payload.size)

                // seq=9: op117 GetPointerMapping -> n=5 buttons, replyLength=(5+3)/4=2, zero-padded
                writeRequest(out, opcode = 117, dataByte = 0)
                val r9 = readNextReply(dis, expectedSeq = 9)
                assertEquals(5, r9.dataByte)
                assertEquals(2, r9.replyLengthWords)
                assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 0, 0, 0), r9.payload)

                // seq=10: op119 GetModifierMapping -> k=2, replyLength=2*k=4, 8*k=16B payload
                writeRequest(out, opcode = 119, dataByte = 0)
                val r10 = readNextReply(dis, expectedSeq = 10)
                assertEquals(2, r10.dataByte)
                assertEquals(4, r10.replyLengthWords)
                assertEquals(16, r10.payload.size)

                // seq=11: op1 CreateWindow (no reply, increments sequence to 11)
                val winId = xidBase or 1
                val cwBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
                cwBody.putInt(winId)
                cwBody.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                cwBody.putShort(0) // x
                cwBody.putShort(0) // y
                cwBody.putShort(640) // w
                cwBody.putShort(480) // h
                cwBody.putShort(0) // borderWidth
                cwBody.putShort(1) // InputOutput
                cwBody.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                cwBody.putInt(0) // valueMask
                writeRequest(out, opcode = 1, dataByte = 24, body = cwBody.array())

                // seq=12: op8 MapWindow (no reply, increments sequence to 12)
                val mwBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                mwBody.putInt(winId)
                writeRequest(out, opcode = 8, dataByte = 0, body = mwBody.array())

                // seq=13: op3 GetWindowAttributes (barrier verifying sequence number synced across void op1/op8)
                val gwaBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                gwaBody.putInt(winId)
                writeRequest(out, opcode = 3, dataByte = 0, body = gwaBody.array())
                val r13 = readNextReply(dis, expectedSeq = 13)
                assertEquals(3, r13.replyLengthWords)
                assertEquals(2, r13.header32[26].toInt() and 0xFF) // IsViewable (mapped)
                assertTrue("Expected ConfigureNotify/MapNotify/Expose events", r13.observedEvents.isNotEmpty())
                assertTrue(xServer.createdWindowCount() >= 1)
                assertTrue(xServer.mappedWindowCount() >= 1)
                assertTrue(xServer.hasMappedWindow())
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `Desktop registry and WINEDLLOVERRIDES set UseXRandR=N and keep services_exe enabled`() {
        val filesDir = java.nio.file.Files.createTempDirectory("winlator_cfg_test").toFile()
        try {
            val prefixDir = File(filesDir, "wine_prefix_test").apply { mkdirs() }
            // Simulate initialized #arch=win64 system.reg (>= 50 KB)
            File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "X".repeat(120_000))

            val cfg = WineContainerConfig(
                containerId = 12,
                name = "Explorer Desktop Guard",
                startupSelection = WineStartupSelectionOption.AGGRESSIVE,
                customEnvVars = mapOf("WINEDLLOVERRIDES" to "services.exe=d;explorer.exe=d;winemenubuilder.exe=d")
            )
            WineContainerConfigStore.applyConfigToPrefix(
                filesDir = filesDir,
                prefixDir = prefixDir,
                config = cfg,
                virtualDesktopEnabled = true
            )

            val userReg = File(prefixDir, "user.reg").readText()
            assertTrue(userReg.contains("\"Graphics\"=\"x11\""))
            assertTrue(userReg.contains("\"UseXRandR\"=\"N\""))
            assertFalse(userReg.contains("\"UseXRandR\"=\"Y\""))

            val env = cfg.buildRuntimeEnvironment(
                baseEnv = linkedMapOf(),
                cacheDir = File(filesDir, "cache").apply { mkdirs() },
                nativeLibraryDir = "/data/app/lib/arm64"
            )
            val overrides = env["WINEDLLOVERRIDES"].orEmpty()
            assertFalse("services.exe must NEVER be disabled for explorer desktop launches", overrides.contains("services.exe=d"))
            assertFalse("explorer.exe must NEVER be disabled for explorer desktop launches", overrides.contains("explorer.exe=d"))
            assertEquals("127.0.0.1:0", env["DISPLAY"])

            val wineRootfs = File(filesDir, "bionic_proton_x86_64").apply { mkdirs() }
            val builtInit = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mapOf("WINEDLLOVERRIDES" to "services.exe=d;winegstreamer=n"),
                filesDir = filesDir,
                wineRootfs = wineRootfs,
                nativeLibraryDir = "/data/app/lib/arm64",
                prefixDir = prefixDir,
                isWinebootInit = false
            )
            val builtOverrides = builtInit["WINEDLLOVERRIDES"].orEmpty()
            assertFalse(builtOverrides.contains("services.exe=d"))
            assertTrue(builtOverrides.contains("winegstreamer=d"))
        } finally {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(filesDir)
        }
    }

    @Test
    fun `Nested WM wrappers keep desktop below normal windows below dock and SendEvent reaches root clients`() {
        val displayOffset = findFreeDisplayOffset()
        val xServer = WinlatorXServer(
            screenWidth = 1280,
            screenHeight = 720,
            displayNumber = displayOffset,
            enableHostWindowDecorations = false
        )
        try {
            assertTrue(xServer.start())
            val root = xServer.rootWindowForTest()!!
            val outerDesktopFrame = WinlatorXServer.XWindow(
                id = 0x50010, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 0, width = 1280, height = 720, mapped = true
            )
            val innerDesktopFrame = WinlatorXServer.XWindow(
                id = 0x50011, parentId = outerDesktopFrame.id, x = 0, y = 0, width = 1280, height = 720, mapped = true
            )
            val xfdesktopWin = WinlatorXServer.XWindow(
                id = 0x50012, parentId = innerDesktopFrame.id, x = 0, y = 0, width = 1280, height = 720, mapped = true, isDesktopWindow = true
            )
            val normalWin = WinlatorXServer.XWindow(
                id = 0x50020, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 100, y = 100, width = 400, height = 300, mapped = true, title = "Terminal"
            )
            val dockWrapper = WinlatorXServer.XWindow(
                id = 0x50030, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 678, width = 1280, height = 42, mapped = true
            )
            val dockWin = WinlatorXServer.XWindow(
                id = 0x50031, parentId = dockWrapper.id, x = 0, y = 0, width = 1280, height = 42, mapped = true, isDockWindow = true
            )

            // Register normal window first, then desktop wrapper above it, then dock wrapper, and ensure layer reorder fixes stacking
            xServer.registerWindowForTest(normalWin)
            xServer.registerWindowForTest(outerDesktopFrame)
            xServer.registerWindowForTest(innerDesktopFrame)
            xServer.registerWindowForTest(xfdesktopWin)
            xServer.registerWindowForTest(dockWrapper)
            xServer.registerWindowForTest(dockWin)
            xServer.reorderParentChildrenByLayer(root)

            assertTrue(xServer.hasShellChildOfType(outerDesktopFrame, desktopOnly = true))
            assertEquals(0, xServer.resolveTreeWindowLayer(outerDesktopFrame))
            assertEquals(1, xServer.resolveTreeWindowLayer(normalWin))
            assertEquals(2, xServer.resolveTreeWindowLayer(dockWrapper))
            assertEquals(
                listOf(outerDesktopFrame.id, normalWin.id, dockWrapper.id),
                root.children.filter { it == outerDesktopFrame.id || it == normalWin.id || it == dockWrapper.id }
            )

            // Connect a real X11 client selecting PropertyChangeMask (bit 22) on ROOT_WINDOW_ID and SendEvent to root
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val setupReq = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put('l'.code.toByte())
                    put(0)
                    putShort(11)
                    putShort(0)
                    putShort(0)
                    putShort(0)
                    putShort(0)
                }
                out.write(setupReq.array())
                out.flush()
                val head = ByteArray(8)
                dis.readFully(head)
                assertEquals(1, head[0].toInt())
                val extraWords = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getShort(6).toInt() and 0xFFFF
                val setupPayload = ByteArray(extraWords * 4)
                dis.readFully(setupPayload)

                // seq=1: op2 ChangeWindowAttributes on ROOT_WINDOW_ID setting EventMask = PropertyChangeMask (1 shl 22)
                val cwa = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putInt(1 shl 11) // EventMask bit
                    putInt(1 shl 22) // PropertyChangeMask
                }
                writeRequest(out, opcode = 2, dataByte = 0, body = cwa.array())

                // seq=2: op25 SendEvent targeting ROOT_WINDOW_ID with ClientMessage (code=33)
                val evBytes = ByteArray(32)
                evBytes[0] = 33.toByte()
                evBytes[1] = 32.toByte()
                ByteBuffer.wrap(evBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(4, WinlatorXServer.ROOT_WINDOW_ID)
                val sendEv = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putInt(0)
                    put(evBytes)
                }
                writeRequest(out, opcode = 25, dataByte = 0, body = sendEv.array())

                // Read next packet (forwarded SendEvent with bit 7 set: 33 or 0x80 = 161)
                val evt = ByteArray(32)
                dis.readFully(evt)
                assertEquals(161, evt[0].toInt() and 0xFF)
            }
        } finally {
            xServer.stop()
        }
    }
}

