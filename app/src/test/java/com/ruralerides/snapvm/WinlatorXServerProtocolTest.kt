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

    @Test
    fun `ClearArea preserves CWBackPixmap and emits Expose, resize refreshes canvas, and popup menus stack above docks`() {
        val displayOffset = findFreeDisplayOffset()
        val xServer = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = displayOffset,
            enableHostWindowDecorations = false
        )
        try {
            assertTrue(xServer.start())

            // Verify popup/overrideRedirect layer sits above dock (layer 2) and alwaysOnTop (layer 3)
            val dockWin = WinlatorXServer.XWindow(
                id = 0x60001, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 0, width = 640, height = 32, mapped = true, isDockWindow = true
            )
            val popupMenuWin = WinlatorXServer.XWindow(
                id = 0x60002, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 32, width = 200, height = 300, mapped = true, overrideRedirect = true, isPopupOrMenu = true
            )
            assertTrue(
                "Popup menu must layer above dock windows",
                xServer.resolveTreeWindowLayer(popupMenuWin) > xServer.resolveTreeWindowLayer(dockWin)
            )

            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val setupReq = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put('l'.code.toByte()); put(0); putShort(11); putShort(0); putShort(0); putShort(0); putShort(0)
                }
                out.write(setupReq.array()); out.flush()
                val head = ByteArray(8); dis.readFully(head)
                val extraWords = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getShort(6).toInt() and 0xFFFF
                val setupBody = ByteArray(extraWords * 4); dis.readFully(setupBody)
                val xidBase = ByteBuffer.wrap(setupBody, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int

                val pixId = xidBase or 1
                val gcId = xidBase or 2
                val winId = xidBase or 3

                // seq=1: CreatePixmap 64x64 depth 24
                val cpBody = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(pixId); putInt(WinlatorXServer.ROOT_WINDOW_ID); putShort(64); putShort(64)
                }
                writeRequest(out, opcode = 53, dataByte = 24, body = cpBody.array())

                // seq=2: CreateGC foreground = 0x0011CC88 (teal wallpaper color)
                val gcBody = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(gcId); putInt(pixId); putInt(1 shl 2); putInt(0x0011CC88)
                }
                writeRequest(out, opcode = 55, dataByte = 0, body = gcBody.array())

                // seq=3: PolyFillRectangle on pixmap
                val pfBody = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(pixId); putInt(gcId); putShort(0); putShort(0); putShort(64); putShort(64)
                }
                writeRequest(out, opcode = 70, dataByte = 0, body = pfBody.array())

                // seq=4: CreateWindow with CWBackPixmap = pixId (bit 0)
                val cwBody = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(0); putShort(0); putShort(100); putShort(100)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                    putInt(1 shl 0); putInt(pixId)
                }
                writeRequest(out, opcode = 1, dataByte = 24, body = cwBody.array())

                // seq=5: MapWindow
                val mwBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).apply { putInt(winId) }
                writeRequest(out, opcode = 8, dataByte = 0, body = mwBody.array())

                // seq=6: ClearArea with exposures = 1 (dataByte = 1) -> must tile pixId AND emit Expose (12)
                val caBody = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putShort(0); putShort(0); putShort(0); putShort(0)
                }
                writeRequest(out, opcode = 61, dataByte = 1, body = caBody.array())

                // seq=7: ConfigureWindow resize to 160x120 -> must refresh cachedCanvas without recycling crash
                val cfgBody = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putShort(0x0C); putShort(0); putInt(160); putInt(120)
                }
                writeRequest(out, opcode = 12, dataByte = 0, body = cfgBody.array())

                // seq=8: PolyFillRectangle on resized window (would throw on stale cachedCanvas before fix)
                val pfWinBody = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(gcId); putShort(10); putShort(10); putShort(40); putShort(40)
                }
                writeRequest(out, opcode = 70, dataByte = 0, body = pfWinBody.array())

                // seq=9: GrabPointer (ownerEvents = 1)
                val gpBody = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putShort(0); put(1); put(1); putInt(0); putInt(0); putInt(0)
                }
                writeRequest(out, opcode = 26, dataByte = 1, body = gpBody.array())
                val gpReply = readNextReply(dis, expectedSeq = 9)
                assertEquals(0, gpReply.dataByte) // GrabSuccess
                assertTrue(
                    "Expected Expose events from MapWindow/ClearArea/ConfigureWindow",
                    gpReply.observedEvents.count { it == 12 } >= 2
                )

                // seq=10: UngrabPointer + seq=11: GetWindowAttributes barrier
                writeRequest(out, opcode = 27, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array())
                writeRequest(out, opcode = 3, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())
                val gwaReply = readNextReply(dis, expectedSeq = 11)
                assertEquals(2, gwaReply.header32[26].toInt() and 0xFF) // IsViewable
            }
        } finally {
            xServer.stop()
        }
    }

    private fun performX11Handshake(out: OutputStream, dis: DataInputStream): Int {
        val setupReq = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('l'.code.toByte()); put(0); putShort(11); putShort(0); putShort(0); putShort(0); putShort(0)
        }
        out.write(setupReq.array())
        out.flush()
        val head = ByteArray(8)
        dis.readFully(head)
        assertEquals(1, head[0].toInt() and 0xFF)
        val extraWords = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getShort(6).toInt() and 0xFFFF
        val setupBody = ByteArray(extraWords * 4)
        dis.readFully(setupBody)
        return ByteBuffer.wrap(setupBody, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }

    @Test
    fun `XRender 0_11 extension supports QueryVersion, QueryPictFormats, SolidFill, FillRectangles, Composite, and CompositeGlyphs8`() {
        val xServer = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = findFreeDisplayOffset(),
            enableHostWindowDecorations = false
        )
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val xidBase = performX11Handshake(out, dis)

                // seq=1: QueryExtension("RENDER") -> present=1, major=RENDER_OPCODE
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("RENDER"))
                val r1 = readNextReply(dis, expectedSeq = 1)
                assertEquals(1, r1.header32[8].toInt() and 0xFF)
                assertEquals(WinlatorXServer.RENDER_OPCODE, r1.header32[9].toInt() and 0xFF)

                // seq=2: RenderQueryVersion(0, 11) -> 0.11
                val qvBody = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(11).array()
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 0, body = qvBody)
                val r2 = readNextReply(dis, expectedSeq = 2)
                val r2Hdr = ByteBuffer.wrap(r2.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0, r2Hdr.getInt(8))
                assertEquals(11, r2Hdr.getInt(12))

                // seq=3: RenderQueryPictFormats -> 4 direct formats (ARGB32, RGB24, A8, A1)
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 1)
                val r3 = readNextReply(dis, expectedSeq = 3)
                val r3Hdr = ByteBuffer.wrap(r3.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(4, r3Hdr.getInt(8)) // num_formats
                assertEquals(1, r3Hdr.getInt(12)) // num_screens

                val winId = xidBase or 1
                val dstPic = xidBase or 2
                val solidPic = xidBase or 3
                val glyphSetId = xidBase or 4

                // seq=4: CreateWindow depth=32 (ARGB)
                val cwBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(0); putShort(0); putShort(128); putShort(128)
                    putShort(0); putShort(1); putInt(WinlatorXServer.ARGB_VISUAL_ID); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 32, body = cwBody.array())

                // seq=5: MapWindow
                writeRequest(out, opcode = 8, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())

                // seq=6: RenderCreatePicture(dstPic, winId, PICTFORMAT_ARGB32, mask=0)
                val cpBody = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(dstPic); putInt(winId); putInt(0x00000101); putInt(0)
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 4, body = cpBody.array())

                // seq=7: RenderCreateSolidFill(solidPic, red=0xFFFF, green=0x8000, blue=0x0000, alpha=0x8000)
                val sfBody = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(solidPic); putShort(0xFFFF.toShort()); putShort(0x8000.toShort()); putShort(0); putShort(0x8000.toShort())
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 33, body = sfBody.array())

                // seq=8: RenderFillRectangles(op=Over(3), dstPic, color, rect(0,0,64,64))
                val frBody = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put(3); put(0); putShort(0) // op=Over
                    putInt(dstPic)
                    putShort(0x1000); putShort(0x8000.toShort()); putShort(0xFFFF.toShort()); putShort(0xFFFF.toShort())
                    putShort(0); putShort(0); putShort(64); putShort(64)
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 26, body = frBody.array())

                // seq=9: RenderComposite(op=Over(3), src=solidPic, mask=0, dst=dstPic, 32x32)
                val compBody = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put(3); put(0); putShort(0)
                    putInt(solidPic); putInt(0); putInt(dstPic)
                    putShort(0); putShort(0); putShort(0); putShort(0)
                    putShort(16); putShort(16); putShort(32); putShort(32)
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 8, body = compBody.array())

                // seq=10: RenderCreateGlyphSet(glyphSetId, PICTFORMAT_A8=0x103)
                val cgsBody = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(glyphSetId).putInt(0x00000103).array()
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 17, body = cgsBody)

                // seq=11: RenderAddGlyphs (1 glyph 4x4 A8)
                val agBody = ByteBuffer.allocate(8 + 4 + 12 + 16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(glyphSetId); putInt(1) // 1 glyph
                    putInt(65) // glyphId 'A'
                    putShort(4); putShort(4); putShort(0); putShort(4); putShort(5); putShort(0)
                    repeat(16) { put(0xFF.toByte()) }
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 20, body = agBody.array())

                // seq=12: RenderCompositeGlyphs8
                val cg8Body = ByteBuffer.allocate(24 + 8 + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put(3); put(0); putShort(0) // op=Over
                    putInt(solidPic); putInt(dstPic); putInt(0x00000103); putInt(glyphSetId)
                    putShort(0); putShort(0) // srcX, srcY
                    // glyphElt8: len=1, pad3, deltax=10, deltay=20, glyph='A' + 3 pad bytes
                    put(1); put(0); put(0); put(0); putShort(10); putShort(20)
                    put(65); put(0); put(0); put(0)
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 23, body = cg8Body.array())

                // seq=13: Barrier GetWindowAttributes
                writeRequest(out, opcode = 3, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())
                readNextReply(dis, expectedSeq = 13)
                assertTrue("Expected XRender operations to increment live counter", xServer.totalXRenderOps() >= 3L)
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `MIT-SHM 1_2 extension supports QueryVersion and ShmPutImage with ShmCompletion event`() {
        val xServer = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = findFreeDisplayOffset(),
            enableHostWindowDecorations = false
        ).apply {
            allowMitShmOverTcpForTest = true
        }
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val xidBase = performX11Handshake(out, dis)

                // seq=1: QueryExtension("MIT-SHM") -> present=1 when enabled
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("MIT-SHM"))
                val r1 = readNextReply(dis, expectedSeq = 1)
                assertEquals(1, r1.header32[8].toInt() and 0xFF)
                assertEquals(WinlatorXServer.SHM_OPCODE, r1.header32[9].toInt() and 0xFF)
                assertEquals(WinlatorXServer.SHM_EVENT_BASE, r1.header32[10].toInt() and 0xFF)

                // seq=2: ShmQueryVersion -> 1.2 with sharedPixmaps=0 (forces explicit X_ShmPutImage sync in Cairo/GTK3)
                writeRequest(out, opcode = WinlatorXServer.SHM_OPCODE, dataByte = 0)
                val r2 = readNextReply(dis, expectedSeq = 2)
                assertEquals(0, r2.dataByte)
                val r2Hdr = ByteBuffer.wrap(r2.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(1, r2Hdr.getShort(8).toInt())
                assertEquals(2, r2Hdr.getShort(10).toInt())

                val winId = xidBase or 1
                val segId = xidBase or 2
                val gcId = xidBase or 3

                // seq=3: CreateWindow 64x64 + seq=4: MapWindow
                val cwBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(0); putShort(0); putShort(64); putShort(64)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 24, body = cwBody.array())
                writeRequest(out, opcode = 8, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())

                // Attach an in-memory 32x32 BGRA shared-memory buffer directly for JVM test verification
                val shmBuf = ByteBuffer.allocate(32 * 32 * 4).order(ByteOrder.LITTLE_ENDIAN)
                repeat(32 * 32) {
                    shmBuf.put(0xEE.toByte()) // B
                    shmBuf.put(0x99.toByte()) // G
                    shmBuf.put(0x22.toByte()) // R
                    shmBuf.put(0xFF.toByte()) // A
                }
                xServer.attachShmBufferForTest(segId, shmBuf)

                // seq=5: ShmPutImage(drawable=winId, gc=gcId, total=32x32, src=0,0,32,32, dst=8,8, depth=24, format=2, sendEvent=1, seg=segId, offset=0)
                val putBody = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(gcId)
                    putShort(32); putShort(32)
                    putShort(0); putShort(0); putShort(32); putShort(32)
                    putShort(8); putShort(8)
                    put(24); put(2); put(1); put(0)
                    putInt(segId); putInt(0)
                }
                writeRequest(out, opcode = WinlatorXServer.SHM_OPCODE, dataByte = 3, body = putBody.array())

                // seq=6: Barrier GetWindowAttributes -> must observe ShmCompletion (SHM_EVENT_BASE)
                writeRequest(out, opcode = 3, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())
                val r6 = readNextReply(dis, expectedSeq = 6)
                assertTrue(
                    "Expected ShmCompletion event (${WinlatorXServer.SHM_EVENT_BASE}), observed=${r6.observedEvents}",
                    r6.observedEvents.contains(WinlatorXServer.SHM_EVENT_BASE)
                )
                assertTrue("Expected MIT-SHM blit counter > 0", xServer.totalShmBlits() >= 1L)
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `Two-client SubstructureRedirectMask and SubstructureNotifyMask dispatch CreateNotify, MapRequest, ConfigureRequest, and MapNotify`() {
        val xServer = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = findFreeDisplayOffset(),
            enableHostWindowDecorations = false
        )
        assertTrue(xServer.start())
        try {
            // Client A acts as Window Manager (xfwm4) selecting SubstructureNotifyMask (1<<19) | SubstructureRedirectMask (1<<20) on ROOT
            Socket("127.0.0.1", xServer.tcpPort).use { wmSock ->
                wmSock.soTimeout = 3000
                val wmOut = wmSock.getOutputStream()
                val wmDis = DataInputStream(BufferedInputStream(wmSock.getInputStream()))
                performX11Handshake(wmOut, wmDis)

                // WM seq=1: ChangeWindowAttributes on ROOT with EventMask = SubstructureNotify | SubstructureRedirect
                val wmMask = (1 shl 19) or (1 shl 20)
                val cwa = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(WinlatorXServer.ROOT_WINDOW_ID); putInt(1 shl 11); putInt(wmMask)
                }
                writeRequest(wmOut, opcode = 2, dataByte = 0, body = cwa.array())
                // WM seq=2: Barrier GetInputFocus so mask registration completes before Client B connects
                writeRequest(wmOut, opcode = 43, dataByte = 0)
                readNextReply(wmDis, expectedSeq = 2)

                // Client B acts as a normal Linux GUI app creating, configuring, and mapping a top-level window
                Socket("127.0.0.1", xServer.tcpPort).use { appSock ->
                    appSock.soTimeout = 3000
                    val appOut = appSock.getOutputStream()
                    val appDis = DataInputStream(BufferedInputStream(appSock.getInputStream()))
                    val appXidBase = performX11Handshake(appOut, appDis)
                    val appWinId = appXidBase or 1

                    // App seq=1: CreateWindow
                    val cwBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(appWinId); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                        putShort(50); putShort(60); putShort(400); putShort(300)
                        putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                    }
                    writeRequest(appOut, opcode = 1, dataByte = 24, body = cwBody.array())

                    // App seq=2: ConfigureWindow (x=120, y=90) -> redirected to WM as ConfigureRequest (23)
                    val cfgBody = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(appWinId); putShort(0x03); putShort(0); putInt(120); putInt(90)
                    }
                    writeRequest(appOut, opcode = 12, dataByte = 0, body = cfgBody.array())

                    // App seq=3: MapWindow -> redirected to WM as MapRequest (20), NOT immediately mapped
                    writeRequest(appOut, opcode = 8, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(appWinId).array())

                    // App seq=4: GetWindowAttributes -> must still be IsUnmapped (0) until WM maps it
                    writeRequest(appOut, opcode = 3, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(appWinId).array())
                    val appGwaBefore = readNextReply(appDis, expectedSeq = 4)
                    assertEquals(0, appGwaBefore.header32[26].toInt() and 0xFF) // IsUnmapped

                    // WM seq=3: Barrier GetInputFocus to drain all redirected/notify events sent to WM
                    writeRequest(wmOut, opcode = 43, dataByte = 0)
                    val wmDrain = readNextReply(wmDis, expectedSeq = 3)
                    assertTrue("WM must receive CreateNotify (16), got=${wmDrain.observedEvents}", wmDrain.observedEvents.contains(16))
                    assertTrue("WM must receive ConfigureRequest (23), got=${wmDrain.observedEvents}", wmDrain.observedEvents.contains(23))
                    assertTrue("WM must receive MapRequest (20), got=${wmDrain.observedEvents}", wmDrain.observedEvents.contains(20))

                    // WM seq=4: WM calls MapWindow(appWinId) -> bypasses redirect and maps window + emits MapNotify (19)
                    writeRequest(wmOut, opcode = 8, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(appWinId).array())
                    writeRequest(wmOut, opcode = 43, dataByte = 0) // WM seq=5 barrier
                    val wmAfterMap = readNextReply(wmDis, expectedSeq = 5)
                    assertTrue("WM must receive MapNotify (19) after mapping appWin, got=${wmAfterMap.observedEvents}", wmAfterMap.observedEvents.contains(19))

                    // App seq=5: Verify appWinId is now IsViewable (2)
                    writeRequest(appOut, opcode = 3, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(appWinId).array())
                    val appGwaAfter = readNextReply(appDis, expectedSeq = 5)
                    assertEquals(2, appGwaAfter.header32[26].toInt() and 0xFF) // IsViewable
                }
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `Depth-32 alpha unpremultiplication, SetClipRectangles, and live RANDR resizeScreen work cleanly`() {
        // Verify XRender premultiplied BGRA -> straight ARGB preserves alpha=0 and semi-transparency
        val transparent = com.ruralerides.snapvm.engine.XRenderEngine.unpremultiplyBgraToStraightArgb(0, 0, 0, 0)
        assertEquals(0, transparent ushr 24)
        val halfRed = com.ruralerides.snapvm.engine.XRenderEngine.unpremultiplyBgraToStraightArgb(0, 0, 128, 128)
        assertEquals(128, (halfRed ushr 24) and 0xFF)
        assertEquals(255, (halfRed ushr 16) and 0xFF)

        val xServer = WinlatorXServer(
            screenWidth = 1280,
            screenHeight = 720,
            displayNumber = findFreeDisplayOffset(),
            enableHostWindowDecorations = false
        )
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val xidBase = performX11Handshake(out, dis)

                val gcId = xidBase or 1
                // seq=1: CreateGC + seq=2: SetClipRectangles (opcode 59)
                val gcBody = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(gcId); putInt(WinlatorXServer.ROOT_WINDOW_ID); putInt(0)
                }
                writeRequest(out, opcode = 55, dataByte = 0, body = gcBody.array())
                val clipBody = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(gcId); putShort(4); putShort(4) // clipOrigin
                    putShort(0); putShort(0); putShort(32); putShort(32) // 1 rect
                }
                writeRequest(out, opcode = 59, dataByte = 0, body = clipBody.array())

                // seq=3: InternAtom("_NET_DESKTOP_GEOMETRY")
                writeRequest(out, opcode = 16, dataByte = 0, body = internAtomBody("_NET_DESKTOP_GEOMETRY"))
                val r3 = readNextReply(dis, expectedSeq = 3)
                val geomAtom = ByteBuffer.wrap(r3.header32, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int

                // seq=4: RRSelectInput(root, RRScreenChangeNotifyMask = 0x1) + seq=5 barrier before resize
                val rrSelBody = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(0x1)
                    putShort(0)
                }.array()
                writeRequest(out, opcode = WinlatorXServer.RANDR_OPCODE, dataByte = 4, body = rrSelBody)
                writeRequest(out, opcode = 43, dataByte = 0)
                readNextReply(dis, expectedSeq = 5)

                // Live resize to portrait 720x1440 -> must update server geometry & deliver RRScreenChangeNotify to subscriber
                assertTrue(xServer.resizeScreen(720, 1440))
                assertEquals(720, xServer.screenWidth)
                assertEquals(1440, xServer.screenHeight)

                // seq=6: GetProperty(_NET_DESKTOP_GEOMETRY) -> verifies 720x1440 AND captures RRScreenChangeNotify
                writeRequest(out, opcode = 20, dataByte = 0, body = getPropertyBody(WinlatorXServer.ROOT_WINDOW_ID, geomAtom))
                val r4 = readNextReply(dis, expectedSeq = 6)
                assertTrue(
                    "Client must receive RRScreenChangeNotify (${WinlatorXServer.RANDR_EVENT_BASE}) on resizeScreen, observed=${r4.observedEvents}",
                    r4.observedEvents.contains(WinlatorXServer.RANDR_EVENT_BASE)
                )
                val geomBuf = ByteBuffer.wrap(r4.payload).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(720, geomBuf.getInt(0))
                assertEquals(1440, geomBuf.getInt(4))

                // Live resize back to landscape 1600x900
                assertTrue(xServer.resizeScreen(1600, 900))
                assertEquals(1600, xServer.screenWidth)
                assertEquals(900, xServer.screenHeight)
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun gtk3MenuInputOnlyGrabOutsideClickAndNestedQueryPointerReturnExactCoords() {
        val display = findFreeDisplayOffset()
        val xServer = WinlatorXServer(
            screenWidth = 1280,
            screenHeight = 720,
            displayNumber = display,
            enableHostWindowDecorations = false
        )
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val xidBase = performX11Handshake(out, dis)

                val menuWin = xidBase or 1
                val binChildWin = xidBase or 2
                val inputOnlyGrabWin = xidBase or 3

                // seq=1: CreateWindow(menuWin at 200,100 size 220x180, InputOutput)
                val menuBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(menuWin); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(200); putShort(100); putShort(220); putShort(180)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 24, body = menuBody.array())

                // seq=2: CreateWindow(binChildWin at 0,0 inside menuWin, InputOutput)
                val binBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(binChildWin); putInt(menuWin)
                    putShort(0); putShort(0); putShort(220); putShort(180)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 24, body = binBody.array())

                // seq=3: CreateWindow(inputOnlyGrabWin at 0,0 inside menuWin, InputOnly = class 2)
                val ioBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(inputOnlyGrabWin); putInt(menuWin)
                    putShort(0); putShort(0); putShort(1); putShort(1)
                    putShort(0); putShort(2); putInt(0); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 0, body = ioBody.array())

                // seq=4..6: MapWindow(menuWin, binChildWin, inputOnlyGrabWin)
                listOf(menuWin, binChildWin, inputOnlyGrabWin).forEach { w ->
                    val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(w).array()
                    writeRequest(out, opcode = 8, dataByte = 0, body = b)
                }

                // seq=7: GrabPointer(inputOnlyGrabWin, owner_events = 1)
                val grabBody = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(inputOnlyGrabWin)
                    putShort(0x000F) // eventMask
                    put(1); put(1) // async pointer/keyboard
                    putInt(0); putInt(0); putInt(0)
                }
                writeRequest(out, opcode = 26, dataByte = 1, body = grabBody.array())
                val grabReply = readNextReply(dis, expectedSeq = 7)
                assertEquals("GrabPointer on viewable InputOnly window must succeed (status=0)", 0, grabReply.header32[1].toInt() and 0xFF)

                // Clicking OUTSIDE the menu on empty desktop (900, 500) must still route to inputOnlyGrabWin so GTK3 dismisses the menu
                val outsideTarget = xServer.resolvePointerTargetAt(900, 500)
                org.junit.Assert.assertNotNull(outsideTarget)
                assertEquals(inputOnlyGrabWin, outsideTarget!!.first.id)

                // Move pointer inside menu at (260, 145) -> QueryPointer on binChildWin (0,0 relative to menuWin at 200,100) must report winX=60, winY=45!
                xServer.injectPointerEvent(260, 145, 0)
                Thread.sleep(30)

                // seq=8: QueryPointer(binChildWin)
                val qpBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(binChildWin).array()
                writeRequest(out, opcode = 38, dataByte = 0, body = qpBody)
                val qpReply = readNextReply(dis, expectedSeq = 8)
                val qpBuf = ByteBuffer.wrap(qpReply.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(260, qpBuf.getShort(16).toInt())
                assertEquals(145, qpBuf.getShort(18).toInt())
                assertEquals("Child window QueryPointer winX must subtract ancestor origin (260-200=60)", 60, qpBuf.getShort(20).toInt())
                assertEquals("Child window QueryPointer winY must subtract ancestor origin (145-100=45)", 45, qpBuf.getShort(22).toInt())

                // seq=9: UnmapWindow(menuWin) -> must automatically release descendant inputOnlyGrabWin pointer grab!
                val unmapBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(menuWin).array()
                writeRequest(out, opcode = 10, dataByte = 0, body = unmapBody)
                // seq=10: GetInputFocus sync barrier so server processes UnmapWindow
                writeRequest(out, opcode = 43, dataByte = 0)
                readNextReply(dis, expectedSeq = 10)

                val postUnmapTarget = xServer.resolvePointerTargetAt(900, 500)
                org.junit.Assert.assertNotNull(postUnmapTarget)
                assertEquals(
                    "Unmapping parent menu must release descendant InputOnly grab so root receives clicks",
                    WinlatorXServer.ROOT_WINDOW_ID,
                    postUnmapTarget!!.first.id
                )
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun gtkButtonInputOnlyEventWindowReceivesClicksAndPropagatesUnsubscribedOverlays() {
        val display = findFreeDisplayOffset()
        val xServer = WinlatorXServer(
            screenWidth = 1280,
            screenHeight = 720,
            displayNumber = display,
            enableHostWindowDecorations = false
        )
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val xidBase = performX11Handshake(out, dis)

                val panelWin = xidBase or 1
                val gtkButtonEventWin = xidBase or 2
                val passiveOverlayWin = xidBase or 3
                val buttonMasks = WinlatorXServer.X11_BUTTON_PRESS_MASK or
                    WinlatorXServer.X11_BUTTON_RELEASE_MASK or
                    WinlatorXServer.X11_ENTER_WINDOW_MASK or
                    WinlatorXServer.X11_LEAVE_WINDOW_MASK

                // seq=1: CreateWindow(panelWin at 0,40 size 52x500, InputOutput, selects ButtonPress|ButtonRelease)
                val panelBody = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(panelWin); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(0); putShort(40); putShort(52); putShort(500)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                    putInt(1 shl 11) // CWEventMask
                    putInt(buttonMasks)
                }
                writeRequest(out, opcode = 1, dataByte = 24, body = panelBody.array())

                // seq=2: CreateWindow(gtkButtonEventWin at 4,10 size 44x44 inside panelWin, InputOnly = class 2, selects buttonMasks)
                val btnBody = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(gtkButtonEventWin); putInt(panelWin)
                    putShort(4); putShort(10); putShort(44); putShort(44)
                    putShort(0); putShort(2); putInt(0)
                    putInt(1 shl 11) // CWEventMask
                    putInt(buttonMasks)
                }
                writeRequest(out, opcode = 1, dataByte = 0, body = btnBody.array())

                // seq=3: CreateWindow(passiveOverlayWin at 4,100 size 44x44 inside panelWin, InputOnly = class 2, eventMask = 0)
                val overlayBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(passiveOverlayWin); putInt(panelWin)
                    putShort(4); putShort(100); putShort(44); putShort(44)
                    putShort(0); putShort(2); putInt(0); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 0, body = overlayBody.array())

                // seq=4..6: MapWindow all three
                listOf(panelWin, gtkButtonEventWin, passiveOverlayWin).forEach { w ->
                    writeRequest(out, opcode = 8, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(w).array())
                }
                // seq=7: GetInputFocus sync barrier
                writeRequest(out, opcode = 43, dataByte = 0)
                readNextReply(dis, expectedSeq = 7)

                // Hit-testing over GtkButton InputOnly event_window (x=20, y=60 -> inside panel 0..52,40..540 & button 4..48,50..94)
                val btnHit = xServer.resolvePointerTargetAt(20, 60)
                org.junit.Assert.assertNotNull(btnHit)
                assertEquals("GtkButton InputOnly event_window must be hit-tested directly", gtkButtonEventWin, btnHit!!.first.id)
                val (resolvedBtnTarget, resolvedBtnChild) = xServer.resolveEventTargetForMask(btnHit, WinlatorXServer.X11_BUTTON_PRESS_MASK)
                assertEquals(gtkButtonEventWin, resolvedBtnTarget.first.id)
                assertEquals(0, resolvedBtnChild)

                // Inject click on gtkButtonEventWin and verify BOTH ButtonPress (4) and ButtonRelease (5) arrive for gtkButtonEventWin!
                xServer.injectPointerClick(20, 60, 1, settleMs = 4L, holdMs = 8L)
                Thread.sleep(60)
                // seq=8: QueryPointer(panelWin) must report gtkButtonEventWin as direct child AND drain click events
                writeRequest(out, opcode = 38, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(panelWin).array())
                val qpReply = readNextReply(dis, expectedSeq = 8)
                assertTrue("Client must receive ButtonPress (4) on GtkButton InputOnly event_window, got=${qpReply.observedEvents}", qpReply.observedEvents.contains(4))
                assertTrue("Client must receive ButtonRelease (5) on GtkButton InputOnly event_window, got=${qpReply.observedEvents}", qpReply.observedEvents.contains(5))
                val qpChild = ByteBuffer.wrap(qpReply.header32).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
                assertEquals("QueryPointer on panelWin must return InputOnly GtkButton event_window as child", gtkButtonEventWin, qpChild)

                // Hit-testing over passive InputOnly overlay (eventMask=0 at x=20, y=160) must propagate ButtonPress up to panelWin with child=passiveOverlayWin
                val overlayHit = xServer.resolvePointerTargetAt(20, 160)
                org.junit.Assert.assertNotNull(overlayHit)
                assertEquals(passiveOverlayWin, overlayHit!!.first.id)
                val (propagatedTarget, propagatedChild) = xServer.resolveEventTargetForMask(overlayHit, WinlatorXServer.X11_BUTTON_PRESS_MASK)
                assertEquals("Unsubscribed InputOnly overlay must propagate ButtonPress to parent panelWin", panelWin, propagatedTarget.first.id)
                assertEquals("Propagated event must report passiveOverlayWin as direct child", passiveOverlayWin, propagatedChild)
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `WinlatorXServer implements XShape 1_1 and X-Resource 1_2 wire protocol extensions for xfwm4`() {
        val xServer = WinlatorXServer(
            screenWidth = 1024,
            screenHeight = 768,
            displayNumber = findFreeDisplayOffset(),
            containerName = "XShape and XRes Protocol Test"
        )
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val xidBase = performX11Handshake(out, dis)

                // seq=1: QueryExtension("SHAPE")
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("SHAPE"))
                val shapeExt = readNextReply(dis, expectedSeq = 1)
                assertEquals(1, shapeExt.header32[8].toInt() and 0xFF)
                val shapeOp = shapeExt.header32[9].toInt() and 0xFF
                val shapeEventBase = shapeExt.header32[10].toInt() and 0xFF
                assertEquals(WinlatorXServer.SHAPE_OPCODE, shapeOp)
                assertEquals(WinlatorXServer.SHAPE_EVENT_BASE, shapeEventBase)

                // seq=2: QueryExtension("X-Resource")
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("X-Resource"))
                val xresExt = readNextReply(dis, expectedSeq = 2)
                assertEquals(1, xresExt.header32[8].toInt() and 0xFF)
                val xresOp = xresExt.header32[9].toInt() and 0xFF
                assertEquals(WinlatorXServer.XRES_OPCODE, xresOp)

                // seq=3: ShapeQueryVersion -> 1.1
                writeRequest(out, opcode = shapeOp, dataByte = 0)
                val shapeVer = readNextReply(dis, expectedSeq = 3)
                val svBuf = ByteBuffer.wrap(shapeVer.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(1, svBuf.getShort(8).toInt() and 0xFFFF)
                assertEquals(1, svBuf.getShort(10).toInt() and 0xFFFF)

                // seq=4: CreateWindow(winId = xidBase | 1, 200x120)
                val winId = xidBase or 1
                val createWinBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(10); putShort(20); putShort(200); putShort(120)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 24, body = createWinBody.array())

                // seq=5: ShapeSelectInput(winId, enable=1)
                val selectBody = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); put(1); put(0); putShort(0)
                }
                writeRequest(out, opcode = shapeOp, dataByte = 6, body = selectBody.array())

                // seq=6: ShapeInputSelected(winId) -> dataByte == 1
                writeRequest(out, opcode = shapeOp, dataByte = 7, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())
                val selReply = readNextReply(dis, expectedSeq = 6)
                assertEquals(1, selReply.dataByte)

                // seq=7: ShapeRectangles(Set, Bounding, winId, xOff=4, yOff=6, rect=[0,0,100,50])
                val rectBody = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put(0) // ShapeSet
                    put(0) // ShapeBounding
                    put(3) // YXBanded
                    put(0) // pad
                    putInt(winId)
                    putShort(4); putShort(6)
                    putShort(0); putShort(0); putShort(100); putShort(50)
                }
                writeRequest(out, opcode = shapeOp, dataByte = 1, body = rectBody.array())

                // seq=8: ShapeQueryExtents(winId) -> boundingShaped=1, extents=(4,6,100,50) + ShapeNotify event delivered
                writeRequest(out, opcode = shapeOp, dataByte = 5, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())
                val extReply = readNextReply(dis, expectedSeq = 8)
                assertTrue("ShapeNotify event must be emitted to subscribed client", extReply.observedEvents.contains(shapeEventBase))
                val exBuf = ByteBuffer.wrap(extReply.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(1, extReply.header32[8].toInt() and 0xFF) // boundingShaped
                assertEquals(0, extReply.header32[9].toInt() and 0xFF) // clipShaped
                assertEquals(4, exBuf.getShort(12).toInt())
                assertEquals(6, exBuf.getShort(14).toInt())
                assertEquals(100, exBuf.getShort(16).toInt() and 0xFFFF)
                assertEquals(50, exBuf.getShort(18).toInt() and 0xFFFF)

                // seq=9: ShapeGetRectangles(winId, Bounding)
                val getRectsBody = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); put(0); put(0); putShort(0)
                }
                writeRequest(out, opcode = shapeOp, dataByte = 8, body = getRectsBody.array())
                val rectsReply = readNextReply(dis, expectedSeq = 9)
                assertEquals(1, ByteBuffer.wrap(rectsReply.header32).order(ByteOrder.LITTLE_ENDIAN).getInt(8))
                assertEquals(8, rectsReply.payload.size)
                val rp = ByteBuffer.wrap(rectsReply.payload).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(4, rp.getShort(0).toInt())
                assertEquals(6, rp.getShort(2).toInt())
                assertEquals(100, rp.getShort(4).toInt() and 0xFFFF)
                assertEquals(50, rp.getShort(6).toInt() and 0xFFFF)

                // seq=10: XResQueryVersion(1, 2) -> 1.2
                writeRequest(out, opcode = xresOp, dataByte = 0, body = byteArrayOf(1, 2, 0, 0))
                val xresVer = readNextReply(dis, expectedSeq = 10)
                val xvBuf = ByteBuffer.wrap(xresVer.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(1, xvBuf.getShort(8).toInt() and 0xFFFF)
                assertEquals(2, xvBuf.getShort(10).toInt() and 0xFFFF)

                // seq=11: XResQueryClients -> contains active client xidBase
                writeRequest(out, opcode = xresOp, dataByte = 1)
                val clientsReply = readNextReply(dis, expectedSeq = 11)
                val numClients = ByteBuffer.wrap(clientsReply.header32).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
                assertTrue("Expected at least 1 active XRes client", numClients >= 1)
                assertEquals(numClients * 8, clientsReply.payload.size)
                assertEquals(xidBase, ByteBuffer.wrap(clientsReply.payload).order(ByteOrder.LITTLE_ENDIAN).getInt(0))

                // seq=12: InternAtom("_NET_WM_PID")
                writeRequest(out, opcode = 16, dataByte = 0, body = internAtomBody("_NET_WM_PID"))
                val pidAtomReply = readNextReply(dis, expectedSeq = 12)
                val pidAtom = ByteBuffer.wrap(pidAtomReply.header32).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
                assertTrue(pidAtom > 0)

                // seq=13: ChangeProperty(winId, _NET_WM_PID, CARDINAL=6, format=32, value=4242)
                val propBody = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(pidAtom); putInt(6) // CARDINAL
                    put(32); put(0); putShort(0)
                    putInt(1) // num items
                    putInt(4242)
                }
                writeRequest(out, opcode = 18, dataByte = 0, body = propBody.array())

                // seq=14: XResQueryClientIds(spec=[winId, CLIENT_XID | LOCAL_CLIENT_PID])
                val clientIdsBody = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(1) // num_specs
                    putInt(winId)
                    putInt(0x3) // CLIENT_XID (0x1) | LOCAL_CLIENT_PID (0x2)
                }
                writeRequest(out, opcode = xresOp, dataByte = 4, body = clientIdsBody.array())
                val idsReply = readNextReply(dis, expectedSeq = 14)
                val numIds = ByteBuffer.wrap(idsReply.header32).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
                assertEquals("Expected CLIENT_XID and LOCAL_CLIENT_PID entries", 2, numIds)
                assertEquals(32, idsReply.payload.size)
                val ip = ByteBuffer.wrap(idsReply.payload).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0x1, ip.getInt(4))
                assertEquals(4, ip.getInt(8))
                assertEquals(xidBase, ip.getInt(12))
                assertEquals(0x2, ip.getInt(20))
                assertEquals(4, ip.getInt(24))
                assertEquals(4242, ip.getInt(28))
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `XKEYBOARD defaults off for GTK3 stability and XKB 1_0, XI1 ListInputDevices, RRSelectInput gating, SelectionClear pass wire specs`() {
        val xServerDefault = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = findFreeDisplayOffset(),
            enableHostWindowDecorations = false
        )
        assertFalse("XKEYBOARD must default off to prevent Gdk-ERROR: Failed to get keymap", xServerDefault.enableXkbExtensionForTest)
        assertFalse("SUPPORTED_EXTENSIONS must not advertise XKEYBOARD by default", WinlatorXServer.SUPPORTED_EXTENSIONS.contains("XKEYBOARD"))
        assertTrue(xServerDefault.start())
        try {
            Socket("127.0.0.1", xServerDefault.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                performX11Handshake(out, dis)
                writeRequest(out, opcode = 98, dataByte = 0, body = queryExtensionBody("XKEYBOARD"))
                val reply = readNextReply(dis, expectedSeq = 1)
                assertEquals("Production QueryExtension(XKEYBOARD) must report present=0", 0, reply.header32[8].toInt() and 0xFF)
                writeRequest(out, opcode = 119, dataByte = 0)
                val modReply = readNextReply(dis, expectedSeq = 2)
                assertEquals("Super_L (133) must be bound on Mod4", 133, modReply.payload[12].toInt() and 0xFF)
            }
        } finally {
            xServerDefault.stop()
        }

        val xServer = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = findFreeDisplayOffset(),
            enableHostWindowDecorations = false
        ).apply {
            enableXkbExtensionForTest = true
        }
        assertTrue(xServer.start())
        try {
            // Client A: unsubscribed to RandR; verifies XKB, XI1, and receives SelectionClear on WM_S0 takeover
            Socket("127.0.0.1", xServer.tcpPort).use { sockA ->
                sockA.soTimeout = 3000
                val outA = sockA.getOutputStream()
                val disA = DataInputStream(BufferedInputStream(sockA.getInputStream()))
                val xidBaseA = performX11Handshake(outA, disA)

                // seq=1: QueryExtension("XKEYBOARD")
                writeRequest(outA, opcode = 98, dataByte = 0, body = queryExtensionBody("XKEYBOARD"))
                val xkbExt = readNextReply(disA, expectedSeq = 1)
                assertEquals(1, xkbExt.header32[8].toInt() and 0xFF)
                assertEquals(WinlatorXServer.XKB_OPCODE, xkbExt.header32[9].toInt() and 0xFF)
                assertEquals(WinlatorXServer.XKB_EVENT_BASE, xkbExt.header32[10].toInt() and 0xFF)
                assertEquals(WinlatorXServer.XKB_ERROR_BASE, xkbExt.header32[11].toInt() and 0xFF)

                // seq=2: XkbUseExtension(1.0)
                val useExtBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(1).putShort(0).array()
                writeRequest(outA, opcode = WinlatorXServer.XKB_OPCODE, dataByte = 0, body = useExtBody)
                val useExtReply = readNextReply(disA, expectedSeq = 2)
                assertEquals(1, useExtReply.dataByte) // supported = true
                assertEquals(1, ByteBuffer.wrap(useExtReply.header32).order(ByteOrder.LITTLE_ENDIAN).getShort(8).toInt() and 0xFFFF)
                assertEquals(0, ByteBuffer.wrap(useExtReply.header32).order(ByteOrder.LITTLE_ENDIAN).getShort(10).toInt() and 0xFFFF)

                // seq=3: XkbGetState -> mods/baseMods/latchedMods/lockedMods must all be 0 (no garbage timestamp!)
                writeRequest(outA, opcode = WinlatorXServer.XKB_OPCODE, dataByte = 4, body = byteArrayOf(0, 1, 0, 0))
                val stateReply = readNextReply(disA, expectedSeq = 3)
                assertEquals(3, stateReply.dataByte) // core keyboard deviceID
                assertEquals(0, stateReply.replyLengthWords)
                assertEquals(0, stateReply.header32[8].toInt() and 0xFF) // mods
                assertEquals(0, stateReply.header32[9].toInt() and 0xFF) // baseMods
                assertEquals(0, stateReply.header32[10].toInt() and 0xFF) // latchedMods
                assertEquals(0, stateReply.header32[11].toInt() and 0xFF) // lockedMods

                // seq=4: XkbGetControls (exact 92 bytes -> lengthWords = 15)
                writeRequest(outA, opcode = WinlatorXServer.XKB_OPCODE, dataByte = 6, body = byteArrayOf(0, 1, 0, 0))
                val ctrlReply = readNextReply(disA, expectedSeq = 4)
                assertEquals(3, ctrlReply.dataByte)
                assertEquals(15, ctrlReply.replyLengthWords)
                assertEquals(60, ctrlReply.payload.size)
                assertEquals(1, ctrlReply.header32[9].toInt() and 0xFF) // numGroups
                assertEquals(500, ByteBuffer.wrap(ctrlReply.header32).order(ByteOrder.LITTLE_ENDIAN).getShort(24).toInt() and 0xFFFF)
                assertEquals(30, ByteBuffer.wrap(ctrlReply.header32).order(ByteOrder.LITTLE_ENDIAN).getShort(26).toInt() and 0xFFFF)

                // seq=5: XkbGetMap (full = XkbAllClientInfoMask = 0x0007: KeyTypes | KeySyms | ModifierMap)
                val getMapReq = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(0x0100) // deviceSpec = XkbUseCoreKbd
                    putShort(0x0007) // full = KeyTypes | KeySyms | ModifierMap
                    putShort(0x0000) // partial
                }
                writeRequest(outA, opcode = WinlatorXServer.XKB_OPCODE, dataByte = 8, body = getMapReq.array())
                val mapReply = readNextReply(disA, expectedSeq = 5)
                assertEquals(3, mapReply.dataByte)
                val mapFull = ByteArray(32 + mapReply.payload.size)
                System.arraycopy(mapReply.header32, 0, mapFull, 0, 32)
                System.arraycopy(mapReply.payload, 0, mapFull, 32, mapReply.payload.size)
                val mb = ByteBuffer.wrap(mapFull).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(8, mapFull[10].toInt() and 0xFF) // minKeyCode
                assertEquals(255, mapFull[11].toInt() and 0xFF) // maxKeyCode
                assertEquals(0x0007, mb.getShort(12).toInt() and 0xFFFF) // present
                assertEquals(3, mapFull[15].toInt() and 0xFF) // nTypes
                assertEquals(3, mapFull[16].toInt() and 0xFF) // totalTypes
                assertEquals(8, mapFull[17].toInt() and 0xFF) // firstKeySym
                val totalSyms = mb.getShort(18).toInt() and 0xFFFF
                assertTrue("Expected real keysyms in XkbGetMap reply (got $totalSyms)", totalSyms > 100)
                assertEquals(248, mapFull[20].toInt() and 0xFF) // nKeySyms (8..255)
                assertEquals(8, mapFull[31].toInt() and 0xFF) // firstModMapKey
                assertEquals(248, mapFull[32].toInt() and 0xFF) // nModMapKeys
                assertEquals(8, mapFull[33].toInt() and 0xFF) // totalModMapKeys
                // Verify exact wire byte accounting: 40B hdr + 48B types + (248*8 + totalSyms*4) syms + 16B modmap
                val expectedMapBytes = 40 + (8 + 16 + 24) + (248 * 8 + totalSyms * 4) + (8 * 2)
                assertEquals("XkbGetMap wire size mismatch", expectedMapBytes, mapFull.size)

                // seq=6: XkbGetNames (which = 0x027F: Keycodes|Geometry|Symbols|PhysSymbols|Types|Compat|KeyTypeNames|KeyNames)
                val getNamesReq = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(0x0100) // deviceSpec = XkbUseCoreKbd
                    putShort(0) // pad
                    putInt(0x3FFF) // XkbAllNamesMask
                }
                writeRequest(outA, opcode = WinlatorXServer.XKB_OPCODE, dataByte = 17, body = getNamesReq.array())
                val namesReply = readNextReply(disA, expectedSeq = 6)
                val namesHdr = ByteBuffer.wrap(namesReply.header32).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0x027F, namesHdr.getInt(8))
                assertEquals(8, namesReply.header32[12].toInt() and 0xFF) // minKeyCode
                assertEquals(255, namesReply.header32[13].toInt() and 0xFF) // maxKeyCode
                assertEquals(3, namesReply.header32[14].toInt() and 0xFF) // nTypes
                assertEquals(8, namesReply.header32[18].toInt() and 0xFF) // firstKey
                assertEquals(248, namesReply.header32[19].toInt() and 0xFF) // nKeys
                // Exact payload: 6 component atoms (24B) + 3 type name atoms (12B) + 248 * 4B key names (992B) = 1028B
                assertEquals(1028, namesReply.payload.size)
                val keyNamesText = String(namesReply.payload, 36, 992, Charsets.ISO_8859_1)
                assertTrue(keyNamesText.contains("ESC"))
                assertTrue(keyNamesText.contains("RTRN"))
                assertTrue(keyNamesText.contains("SPCE"))

                // seq=7: XkbPerClientFlags
                writeRequest(outA, opcode = WinlatorXServer.XKB_OPCODE, dataByte = 21, body = ByteArray(24))
                val pcfReply = readNextReply(disA, expectedSeq = 7)
                assertEquals(0x1F, ByteBuffer.wrap(pcfReply.header32).order(ByteOrder.LITTLE_ENDIAN).getInt(8))

                // seq=8: XI ListInputDevices -> 2 real core devices with padded STR8 names
                writeRequest(outA, opcode = WinlatorXServer.XI_OPCODE, dataByte = 2)
                val xiReply = readNextReply(disA, expectedSeq = 8)
                val numDevices = xiReply.header32[8].toInt() and 0xFF
                assertEquals("Expected core pointer and core keyboard", 2, numDevices)
                assertTrue("ListInputDevices payload must contain names", xiReply.payload.size > numDevices * 8)
                val devText = String(xiReply.payload, Charsets.ISO_8859_1)
                assertTrue(devText.contains("Virtual core pointer"))
                assertTrue(devText.contains("Virtual core keyboard"))

                // seq=9: InternAtom("WM_S0") + seq=10: SetSelectionOwner(winA, WM_S0, time=0)
                writeRequest(outA, opcode = 16, dataByte = 0, body = internAtomBody("WM_S0"))
                val wmS0Atom = ByteBuffer.wrap(readNextReply(disA, expectedSeq = 9).header32).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
                val winA = xidBaseA or 1
                val cwA = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winA); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(0); putShort(0); putShort(10); putShort(10)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                }
                writeRequest(outA, opcode = 1, dataByte = 24, body = cwA.array()) // seq=10
                val setSelA = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winA); putInt(wmS0Atom); putInt(0)
                }
                writeRequest(outA, opcode = 22, dataByte = 0, body = setSelA.array()) // seq=11
                writeRequest(outA, opcode = 43, dataByte = 0) // seq=12 barrier
                readNextReply(disA, expectedSeq = 12)

                // Client B: subscribes to RRSelectInput and takes over WM_S0
                Socket("127.0.0.1", xServer.tcpPort).use { sockB ->
                    sockB.soTimeout = 3000
                    val outB = sockB.getOutputStream()
                    val disB = DataInputStream(BufferedInputStream(sockB.getInputStream()))
                    val xidBaseB = performX11Handshake(outB, disB)
                    val winB = xidBaseB or 1

                    // Client B seq=1: RRSelectInput(root, RRScreenChangeNotifyMask | RRCrtcChangeNotifyMask = 0x3)
                    val rrSel = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(WinlatorXServer.ROOT_WINDOW_ID)
                        putShort(0x3)
                        putShort(0)
                    }
                    writeRequest(outB, opcode = WinlatorXServer.RANDR_OPCODE, dataByte = 4, body = rrSel.array())
                    writeRequest(outB, opcode = 43, dataByte = 0) // seq=2 barrier
                    readNextReply(disB, expectedSeq = 2)

                    // Trigger live resize -> only subscribed Client B should get RRScreenChangeNotify (89)
                    xServer.resizeScreen(1024, 768)

                    // Client B seq=3: CreateWindow + seq=4: SetSelectionOwner(winB, WM_S0) + seq=5 barrier
                    val cwB = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(winB); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                        putShort(0); putShort(0); putShort(10); putShort(10)
                        putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                    }
                    writeRequest(outB, opcode = 1, dataByte = 24, body = cwB.array())
                    val setSelB = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(winB); putInt(wmS0Atom); putInt(0)
                    }
                    writeRequest(outB, opcode = 22, dataByte = 0, body = setSelB.array())
                    writeRequest(outB, opcode = 43, dataByte = 0)
                    val drainB = readNextReply(disB, expectedSeq = 5)
                    assertTrue(
                        "Subscribed Client B must receive RRScreenChangeNotify (${WinlatorXServer.RANDR_EVENT_BASE}), got=${drainB.observedEvents}",
                        drainB.observedEvents.contains(WinlatorXServer.RANDR_EVENT_BASE)
                    )
                    assertTrue(
                        "Subscribed Client B must receive RRNotify (${WinlatorXServer.RANDR_EVENT_BASE + 1}), got=${drainB.observedEvents}",
                        drainB.observedEvents.contains(WinlatorXServer.RANDR_EVENT_BASE + 1)
                    )
                }

                // Client A seq=13 barrier: must receive SelectionClear (29) and NO unsolicited RandR events
                writeRequest(outA, opcode = 43, dataByte = 0)
                val drainA = readNextReply(disA, expectedSeq = 13)
                assertFalse(
                    "Unsubscribed Client A must NOT receive RRScreenChangeNotify, got=${drainA.observedEvents}",
                    drainA.observedEvents.contains(WinlatorXServer.RANDR_EVENT_BASE)
                )
                assertFalse(
                    "Unsubscribed Client A must NOT receive RRNotify, got=${drainA.observedEvents}",
                    drainA.observedEvents.contains(WinlatorXServer.RANDR_EVENT_BASE + 1)
                )
                assertTrue(
                    "Displaced WM_S0 owner Client A must receive SelectionClear (29), got=${drainA.observedEvents}",
                    drainA.observedEvents.contains(29)
                )
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `MIT-SHM returns BadAccess on unavailable SysV ShmAttach and live-syncs late writes to ShmCreatePixmap`() {
        val xServer = WinlatorXServer(
            screenWidth = 128,
            screenHeight = 128,
            displayNumber = findFreeDisplayOffset(),
            enableHostWindowDecorations = false
        ).apply {
            allowMitShmOverTcpForTest = true
        }
        assertTrue(xServer.start())
        try {
            Socket("127.0.0.1", xServer.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val xidBase = performX11Handshake(out, dis)

                val badSegId = xidBase or 1
                // seq=1: X_ShmAttach with nonexistent SysV shmid must return X11 BadAccess error (type=0, code=10)
                val attachBody = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(badSegId)
                    putInt(987654)
                    put(0); put(0); put(0); put(0)
                }
                writeRequest(out, opcode = WinlatorXServer.SHM_OPCODE, dataByte = 1, body = attachBody.array())
                val errPkt = ByteArray(32)
                dis.readFully(errPkt)
                assertEquals("Expected X11 Error packet (type=0) for failed SysV ShmAttach", 0, errPkt[0].toInt() and 0xFF)
                assertEquals("Expected BadAccess (10) error code", 10, errPkt[1].toInt() and 0xFF)
                val errBb = ByteBuffer.wrap(errPkt).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(1, errBb.getShort(2).toInt() and 0xFFFF)
                assertEquals(badSegId, errBb.getInt(4))

                // Now verify live ShmCreatePixmap sync: allocate zero-filled SHM buffer BEFORE X_ShmCreatePixmap,
                // then write visible teal pixels AFTER X_ShmCreatePixmap (as Cairo 1.18 does), and XRenderComposite onto window.
                val winId = xidBase or 2
                val liveSegId = xidBase or 3
                val shmPixId = xidBase or 4
                val srcPicId = xidBase or 5
                val dstPicId = xidBase or 6

                // seq=2: CreateWindow 32x32 + seq=3: MapWindow
                val cwBody = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(0); putShort(0); putShort(32); putShort(32)
                    putShort(0); putShort(1); putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID); putInt(0)
                }
                writeRequest(out, opcode = 1, dataByte = 24, body = cwBody.array())
                writeRequest(out, opcode = 8, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(winId).array())

                val shmBuf = ByteBuffer.allocate(16 * 16 * 4).order(ByteOrder.LITTLE_ENDIAN)
                xServer.attachShmBufferForTest(liveSegId, shmBuf)

                // seq=4: X_ShmCreatePixmap while buffer is STILL ALL ZEROS
                val createShmPix = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(shmPixId); putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    putShort(16); putShort(16)
                    put(24); put(0); put(0); put(0)
                    putInt(liveSegId); putInt(0)
                }
                writeRequest(out, opcode = WinlatorXServer.SHM_OPCODE, dataByte = 5, body = createShmPix.array())
                // seq=5: barrier GetInputFocus so ShmCreatePixmap completes while buffer is still zeroed
                writeRequest(out, opcode = 43, dataByte = 0)
                readNextReply(dis, expectedSeq = 5)

                // Client now writes bright #10B981 (B=0x81, G=0xB9, R=0x10) into shared memory AFTER ShmCreatePixmap!
                shmBuf.clear()
                repeat(16 * 16) {
                    shmBuf.put(0x81.toByte())
                    shmBuf.put(0xB9.toByte())
                    shmBuf.put(0x10.toByte())
                    shmBuf.put(0xFF.toByte())
                }

                // seq=6: RenderCreatePicture(srcPicId, shmPixId, PICTFORMAT_RGB24)
                val mkSrcPic = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(srcPicId); putInt(shmPixId); putInt(0x00000102); putInt(0)
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 4, body = mkSrcPic.array())

                // seq=7: RenderCreatePicture(dstPicId, winId, PICTFORMAT_RGB24)
                val mkDstPic = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(dstPicId); putInt(winId); putInt(0x00000102); putInt(0)
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 4, body = mkDstPic.array())

                // seq=8: FreePixmap(shmPixId) BEFORE RenderComposite (verifies XRender Picture retains live synced pixels!)
                writeRequest(out, opcode = 54, dataByte = 0, body = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(shmPixId).array())

                // seq=9: RenderComposite(PictOpSrc=1, srcPicId, 0, dstPicId, 0, 0, 0, 0, 4, 4, 16, 16)
                val comp = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put(1); put(0); put(0); put(0)
                    putInt(srcPicId); putInt(0); putInt(dstPicId)
                    putShort(0); putShort(0); putShort(0); putShort(0)
                    putShort(4); putShort(4); putShort(16); putShort(16)
                }
                writeRequest(out, opcode = WinlatorXServer.RENDER_OPCODE, dataByte = 8, body = comp.array())

                // seq=10: GetImage(winId, x=8, y=8, w=1, h=1) -> must read #10B981 (NOT black #000000!)
                val getImg = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(winId); putShort(8); putShort(8); putShort(1); putShort(1); putInt(-1)
                }
                writeRequest(out, opcode = 73, dataByte = 2, body = getImg.array())
                val imgReply = readNextReply(dis, expectedSeq = 10)
                assertTrue("Expected 4-byte ZPixmap pixel from GetImage", imgReply.payload.size >= 4)
                val b = imgReply.payload[0].toInt() and 0xFF
                val g = imgReply.payload[1].toInt() and 0xFF
                val r = imgReply.payload[2].toInt() and 0xFF
                assertEquals("Red channel must reflect late SHM write & FreePixmap retention", 0x10, r)
                assertEquals("Green channel must reflect late SHM write & FreePixmap retention", 0xB9, g)
                assertEquals("Blue channel must reflect late SHM write & FreePixmap retention", 0x81, b)
            }
        } finally {
            xServer.stop()
        }
    }
}




