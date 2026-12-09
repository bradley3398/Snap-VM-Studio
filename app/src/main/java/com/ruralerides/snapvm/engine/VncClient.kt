package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import android.net.LocalSocket
import android.net.LocalSocketAddress
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.Inflater

sealed interface VncConnectionState {
    data object Disconnected : VncConnectionState
    data class Connecting(val host: String, val port: Int) : VncConnectionState
    data class Connected(
        val width: Int,
        val height: Int,
        val desktopName: String
    ) : VncConnectionState
    data class Error(val message: String) : VncConnectionState
}

/**
 * High-Performance Pure-Kotlin RFB 3.8 / 3.3 VNC client tuned for buttery-smooth 60–120 Hz display output:
 * - Triple-buffered reusable Bitmaps (zero per-frame GC stalls, zero HWUI RenderThread texture contention)
 * - Full-duplex pipelined FramebufferUpdateRequest sent immediately after reading each frame (before bitmap blit)
 * - Direct Native SurfaceView frame callback (`addNativeFrameListener`) for SDL-style hardware `lockHardwareCanvas()`
 *   rendering with ZERO Jetpack Compose main-thread recompositions per frame
 * - Turbo Video 16-bit RGB565 mode using native C++ `Bitmap.copyPixelsFromBuffer` (50% less bandwidth)
 * - TrueColor 32-bit ARGB_8888 mode with Zlib (encoding 6) + CopyRect (encoding 1) + Raw (encoding 0)
 * - DesktopSize (-223) dynamic resize + LastRect (-224) + Bidirectional Clipboard sync
 */
class VncClient(private val scope: CoroutineScope) {

    fun interface NativeFrameListener {
        fun onFrameReady(bitmap: Bitmap, width: Int, height: Int)
    }

    private val _connectionState = MutableStateFlow<VncConnectionState>(VncConnectionState.Disconnected)
    val connectionState: StateFlow<VncConnectionState> = _connectionState.asStateFlow()

    private val _framebuffer = MutableStateFlow<ImageBitmap?>(null)
    val framebuffer: StateFlow<ImageBitmap?> = _framebuffer.asStateFlow()

    private val _currentFps = MutableStateFlow(0)
    val currentFps: StateFlow<Int> = _currentFps.asStateFlow()

    private val _targetFps = MutableStateFlow(120)
    val targetFps: StateFlow<Int> = _targetFps.asStateFlow()

    private val _turboVideoMode = MutableStateFlow(true)
    val turboVideoMode: StateFlow<Boolean> = _turboVideoMode.asStateFlow()

    private val _renderScale = MutableStateFlow(1.0f)
    val renderScale: StateFlow<Float> = _renderScale.asStateFlow()

    private val _guestClipboardText = MutableStateFlow<String?>(null)
    val guestClipboardText: StateFlow<String?> = _guestClipboardText.asStateFlow()

    private val nativeFrameListeners = CopyOnWriteArrayList<NativeFrameListener>()
    private val latestNativeBitmapRef = AtomicReference<Bitmap?>(null)
    @Volatile
    private var frameRecorderCallback: ((Bitmap) -> Unit)? = null

    private var socket: Socket? = null
    private var unixSocket: LocalSocket? = null
    private var outStream: DataOutputStream? = null
    private val outputWriteLock = Any()
    private var readerJob: Job? = null
    private var writerJob: Job? = null
    private val sessionGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var writeChannel: Channel<suspend (DataOutputStream) -> Unit>? = null

    private var lastHost: String = "127.0.0.1"
    private var lastPort: Int = 5900
    private var lastUnixSocketPath: String? = null
    private var lastPassword: String? = null

    @Volatile
    private var attachedWinlatorXServer: WinlatorXServer? = null
    @Volatile
    private var winlatorFrameListener: WinlatorXServer.FrameListener? = null
    @Volatile
    private var winlatorFpsFrames: Int = 0
    @Volatile
    private var winlatorFpsWindowStartMs: Long = 0L

    @Volatile
    private var fbWidth: Int = 0

    @Volatile
    private var fbHeight: Int = 0

    private data class PointerPacket(val buttonMask: Int, val x: Int, val y: Int)
    private val latestMovePointer = AtomicReference<PointerPacket?>(null)
    private val moveFlushScheduled = AtomicBoolean(false)
    @Volatile
    private var lastSentButtonMask: Int = 0
    @Volatile
    private var lastPointerX: Int = 320
    @Volatile
    private var lastPointerY: Int = 240
    @Volatile
    private var heldHardwareButtonMask: Int = 0

    private val _activeButtonMask = MutableStateFlow(0)
    val activeButtonMask: StateFlow<Int> = _activeButtonMask.asStateFlow()

    fun currentFramebufferSize(): Pair<Int, Int> = fbWidth to fbHeight

    fun latestNativeBitmap(): Bitmap? = latestNativeBitmapRef.get()

    fun addNativeFrameListener(listener: NativeFrameListener) {
        if (!nativeFrameListeners.contains(listener)) {
            nativeFrameListeners.add(listener)
        }
        val bmp = latestNativeBitmapRef.get()
        if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            listener.onFrameReady(bmp, bmp.width, bmp.height)
        }
    }

    fun removeNativeFrameListener(listener: NativeFrameListener) {
        nativeFrameListeners.remove(listener)
    }

    fun setFrameRecorderCallback(callback: ((Bitmap) -> Unit)?) {
        frameRecorderCallback = callback
    }

    fun setTurboVideoMode(enabled: Boolean) {
        if (_turboVideoMode.value == enabled) return
        _turboVideoMode.value = enabled
        if (attachedWinlatorXServer != null) return
        val isLive = _connectionState.value is VncConnectionState.Connected
        if (isLive) {
            connectInternal(
                unixSocketPath = lastUnixSocketPath,
                host = lastHost,
                port = lastPort,
                password = lastPassword,
                retryDurationMs = 5000L,
                preserveLastFrame = true
            )
        }
    }

    fun setRenderScale(scale: Float) {
        _renderScale.value = if (scale <= 0.85f) 0.75f else 1.0f
    }

    fun cycleRenderScale(): Float {
        val next = if (_renderScale.value <= 0.85f) 1.0f else 0.75f
        _renderScale.value = next
        return next
    }

    fun setTargetFps(fps: Int) {
        _targetFps.value = fps.coerceIn(15, 144)
    }

    fun cycleTargetFps(): Int {
        val next = when (_targetFps.value) {
            30 -> 60
            60 -> 90
            90 -> 120
            120 -> 144
            else -> 30
        }
        _targetFps.value = next
        return next
    }

    fun toggleTurboVideoMode(): Boolean {
        val next = !_turboVideoMode.value
        setTurboVideoMode(next)
        return next
    }

    fun connect(
        host: String = "127.0.0.1",
        port: Int = 5900,
        retryDurationMs: Long = 10000L,
        preserveLastFrame: Boolean = false,
        password: String? = null
    ) {
        connectInternal(
            unixSocketPath = null,
            host = host,
            port = port,
            password = password,
            retryDurationMs = retryDurationMs,
            preserveLastFrame = preserveLastFrame
        )
    }

    fun connectUnix(
        socketPath: String?,
        fallbackHost: String = "127.0.0.1",
        fallbackPort: Int = 5900,
        retryDurationMs: Long = 10000L,
        preserveLastFrame: Boolean = false,
        password: String? = null
    ) {
        connectInternal(
            unixSocketPath = socketPath,
            host = fallbackHost,
            port = fallbackPort,
            password = password,
            retryDurationMs = retryDurationMs,
            preserveLastFrame = preserveLastFrame
        )
    }

    /**
     * Attaches the Display viewport directly to SnapVM's embedded [WinlatorXServer] (zero VNC TCP/Unix sockets).
     * All live X11 framebuffer blits, pointer motion, clicks, scroll, keyboard, and 6-controller gamepad inputs
     * flow straight between Compose and the in-process X11R6 display server.
     */
    fun attachWinlatorXServer(xServer: WinlatorXServer, desktopName: String = "Winlator X11 Desktop") {
        disconnect(clearFramebuffer = false)
        attachedWinlatorXServer = xServer
        fbWidth = xServer.screenWidth
        fbHeight = xServer.screenHeight
        winlatorFpsFrames = 0
        winlatorFpsWindowStartMs = System.currentTimeMillis()
        _currentFps.value = 60
        _connectionState.value = VncConnectionState.Connected(
            width = xServer.screenWidth,
            height = xServer.screenHeight,
            desktopName = desktopName
        )

        val listener = WinlatorXServer.FrameListener { srcBitmap, w, h ->
            if (attachedWinlatorXServer !== xServer) return@FrameListener
            fbWidth = w
            fbHeight = h
            val frameCopy = runCatching { srcBitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@FrameListener
            latestNativeBitmapRef.set(frameCopy)
            _framebuffer.value = frameCopy.asImageBitmap()
            frameRecorderCallback?.invoke(frameCopy)
            for (nativeListener in nativeFrameListeners) {
                nativeListener.onFrameReady(frameCopy, w, h)
            }
            winlatorFpsFrames++
            val now = System.currentTimeMillis()
            val elapsed = now - winlatorFpsWindowStartMs
            if (elapsed >= 1000L) {
                val measured = ((winlatorFpsFrames * 1000L) / elapsed).toInt().coerceIn(1, 144)
                _currentFps.value = measured
                winlatorFpsFrames = 0
                winlatorFpsWindowStartMs = now
            }
        }
        winlatorFrameListener = listener
        xServer.addFrameListener(listener)
    }

    fun detachWinlatorXServer() {
        val xServer = attachedWinlatorXServer
        val listener = winlatorFrameListener
        attachedWinlatorXServer = null
        winlatorFrameListener = null
        if (xServer != null && listener != null) {
            xServer.removeFrameListener(listener)
        }
    }

    private fun connectInternal(
        unixSocketPath: String?,
        host: String,
        port: Int,
        password: String? = null,
        retryDurationMs: Long,
        preserveLastFrame: Boolean
    ) {
        disconnect(clearFramebuffer = !preserveLastFrame)
        lastHost = host
        lastPort = port
        lastUnixSocketPath = unixSocketPath
        lastPassword = password
        val displayEndpoint = if (!unixSocketPath.isNullOrBlank()) {
            "unix:${java.io.File(unixSocketPath).name}"
        } else {
            host
        }
        _connectionState.value = VncConnectionState.Connecting(displayEndpoint, port)

        val myGeneration = sessionGeneration.incrementAndGet()
        val useRgb565 = _turboVideoMode.value
        val sessionWriteChannel = Channel<suspend (DataOutputStream) -> Unit>(Channel.UNLIMITED)
        writeChannel = sessionWriteChannel

        readerJob = scope.launch(Dispatchers.IO) {
            val inflater = Inflater()
            var sessionWriterJob: Job? = null
            try {
                val startTimeMs = System.currentTimeMillis()
                var tcpSock: Socket? = null
                var localSock: LocalSocket? = null
                var lastConnectError: Exception? = null

                while (isActive && tcpSock == null && localSock == null) {
                    if (!unixSocketPath.isNullOrBlank()) {
                        try {
                            val candidate = LocalSocket(LocalSocket.SOCKET_STREAM)
                            candidate.connect(
                                LocalSocketAddress(unixSocketPath, LocalSocketAddress.Namespace.FILESYSTEM)
                            )
                            candidate.soTimeout = 10000
                            candidate.receiveBufferSize = 1024 * 1024
                            candidate.sendBufferSize = 64 * 1024
                            localSock = candidate
                            break
                        } catch (e: Exception) {
                            lastConnectError = e
                        }
                    } else {
                        try {
                            val candidate = Socket()
                            candidate.tcpNoDelay = true
                            candidate.receiveBufferSize = 1024 * 1024
                            candidate.sendBufferSize = 64 * 1024
                            candidate.soTimeout = 10000
                            candidate.connect(InetSocketAddress(host, port), 1500)
                            tcpSock = candidate
                            break
                        } catch (e: Exception) {
                            lastConnectError = e
                        }
                    }

                    val elapsed = System.currentTimeMillis() - startTimeMs
                    if (elapsed >= retryDurationMs) {
                        throw (lastConnectError ?: IllegalStateException("VNC endpoint unavailable"))
                    }
                    delay(60L)
                }

                socket = tcpSock
                unixSocket = localSock

                val rawIn: InputStream
                val rawOut: OutputStream
                val setTimeoutMs: (Int) -> Unit
                val isTransportClosed: () -> Boolean
                if (localSock != null) {
                    rawIn = localSock.inputStream
                    rawOut = localSock.outputStream
                    setTimeoutMs = { ms -> localSock.soTimeout = ms }
                    isTransportClosed = { localSock.fileDescriptor == null }
                } else {
                    val connectedTcp = tcpSock ?: throw (lastConnectError ?: IllegalStateException("VNC socket cancelled"))
                    rawIn = connectedTcp.getInputStream()
                    rawOut = connectedTcp.getOutputStream()
                    setTimeoutMs = { ms -> connectedTcp.soTimeout = ms }
                    isTransportClosed = { connectedTcp.isClosed }
                }

                val resilientIn = TimeoutResilientInputStream(rawIn, isTransportClosed)
                val input = DataInputStream(BufferedInputStream(resilientIn, 524288))
                val output = DataOutputStream(BufferedOutputStream(rawOut, 16384))
                outStream = output

                // 1. RFB ProtocolVersion handshake (12 bytes)
                val versionBuf = ByteArray(12)
                input.readFully(versionBuf)
                val serverVersion = String(versionBuf, StandardCharsets.US_ASCII)
                if (!serverVersion.startsWith("RFB ")) {
                    throw IllegalStateException("Invalid RFB server banner: $serverVersion")
                }
                val is38 = serverVersion.contains("003.008")
                synchronized(outputWriteLock) {
                    output.write(
                        (if (is38) "RFB 003.008\n" else "RFB 003.003\n").toByteArray(StandardCharsets.US_ASCII)
                    )
                    output.flush()
                }

                // 2. Security handshake (Type 1 = None, Type 2 = VNC DES Password Auth)
                if (is38) {
                    val numSecTypes = input.readUnsignedByte()
                    if (numSecTypes == 0) {
                        val reasonLen = input.readInt().coerceIn(0, 1024)
                        val reasonBytes = ByteArray(reasonLen)
                        input.readFully(reasonBytes)
                        throw IllegalStateException(String(reasonBytes, StandardCharsets.UTF_8))
                    }
                    val types = ByteArray(numSecTypes)
                    input.readFully(types)
                    val chosenType: Int = when {
                        types.contains(1.toByte()) && password.isNullOrBlank() -> 1
                        types.contains(2.toByte()) -> 2
                        types.contains(1.toByte()) -> 1
                        else -> throw IllegalStateException("VNC server requires unsupported authentication (${types.joinToString()})")
                    }
                    synchronized(outputWriteLock) {
                        output.writeByte(chosenType)
                        output.flush()
                    }
                    if (chosenType == 2) {
                        val challenge = ByteArray(16)
                        input.readFully(challenge)
                        val response = encryptVncDesChallenge(challenge, password.orEmpty())
                        synchronized(outputWriteLock) {
                            output.write(response)
                            output.flush()
                        }
                    }

                    val secResult = input.readInt()
                    if (secResult != 0) {
                        throw IllegalStateException("RFB security handshake rejected (code $secResult)")
                    }
                } else {
                    val secType = input.readInt()
                    when (secType) {
                        1 -> Unit
                        2 -> {
                            val challenge = ByteArray(16)
                            input.readFully(challenge)
                            val response = encryptVncDesChallenge(challenge, password.orEmpty())
                            synchronized(outputWriteLock) {
                                output.write(response)
                                output.flush()
                            }
                            val secResult = input.readInt()
                            if (secResult != 0) {
                                throw IllegalStateException("RFB 3.3 password rejected (code $secResult)")
                            }
                        }
                        else -> throw IllegalStateException("RFB 3.3 unsupported security type: $secType")
                    }
                }

                // 3. ClientInit (shared-flag = 1)
                synchronized(outputWriteLock) {
                    output.writeByte(1)
                    output.flush()
                }

                // 4. ServerInit
                var width = input.readUnsignedShort().coerceIn(64, 4096)
                var height = input.readUnsignedShort().coerceIn(64, 4096)
                fbWidth = width
                fbHeight = height
                lastPointerX = (width / 2).coerceIn(0, (width - 1).coerceAtLeast(0))
                lastPointerY = (height / 2).coerceIn(0, (height - 1).coerceAtLeast(0))
                heldHardwareButtonMask = 0
                lastSentButtonMask = 0
                _activeButtonMask.value = 0

                val serverPixelFmt = ByteArray(16)
                input.readFully(serverPixelFmt)

                val nameLen = input.readInt().coerceIn(0, 512)
                val nameBytes = ByteArray(nameLen)
                input.readFully(nameBytes)
                val desktopName = String(nameBytes, StandardCharsets.UTF_8).ifBlank { "QEMU VNC" }

                // 5. SetPixelFormat:
                // Turbo Video = 16-bit RGB565 little-endian (native Android Bitmap.Config.RGB_565 layout!)
                // TrueColor = 32-bit BGRA little-endian (full 24-bit color)
                synchronized(outputWriteLock) {
                    output.writeByte(0) // Message Type 0: SetPixelFormat
                    output.write(ByteArray(3))
                    if (useRgb565) {
                        output.writeByte(16) // bits-per-pixel
                        output.writeByte(16) // depth
                        output.writeByte(0) // little-endian
                        output.writeByte(1) // true-colour
                        output.writeShort(31) // red-max (5 bits)
                        output.writeShort(63) // green-max (6 bits)
                        output.writeShort(31) // blue-max (5 bits)
                        output.writeByte(11) // red-shift
                        output.writeByte(5) // green-shift
                        output.writeByte(0) // blue-shift
                    } else {
                        output.writeByte(32) // bits-per-pixel
                        output.writeByte(24) // depth
                        output.writeByte(0) // little-endian
                        output.writeByte(1) // true-colour
                        output.writeShort(255) // red-max
                        output.writeShort(255) // green-max
                        output.writeShort(255) // blue-max
                        output.writeByte(16) // red-shift
                        output.writeByte(8) // green-shift
                        output.writeByte(0) // blue-shift
                    }
                    output.write(ByteArray(3))
                    output.flush()
                }

                // 6. SetEncodings:
                // Over local loopback (127.0.0.1), uncompressed 16-bit Raw + CopyRect avoids zlib CPU overhead
                // on both QEMU and Android so desktop dragging & video achieve peak FPS!
                synchronized(outputWriteLock) {
                    output.writeByte(2) // Message Type 2: SetEncodings
                    output.writeByte(0) // padding
                    if (useRgb565) {
                        output.writeShort(4)
                        output.writeInt(1) // CopyRect
                        output.writeInt(0) // Raw (zero-CPU-overhead native RGB565 blit!)
                        output.writeInt(-223) // DesktopSize
                        output.writeInt(-224) // LastRect
                    } else {
                        output.writeShort(5)
                        output.writeInt(1) // CopyRect
                        output.writeInt(6) // Zlib
                        output.writeInt(0) // Raw
                        output.writeInt(-223) // DesktopSize
                        output.writeInt(-224) // LastRect
                    }
                    output.flush()
                }

                _connectionState.value = VncConnectionState.Connected(width, height, desktopName)

                // Triple-buffered reusable Bitmaps eliminate RenderThread texture contention
                val bmpConfig = if (useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                var bmps = arrayOf(
                    Bitmap.createBitmap(width, height, bmpConfig),
                    Bitmap.createBitmap(width, height, bmpConfig),
                    Bitmap.createBitmap(width, height, bmpConfig)
                )
                var imgs = arrayOf(
                    bmps[0].asImageBitmap(),
                    bmps[1].asImageBitmap(),
                    bmps[2].asImageBitmap()
                )
                var bufIdx = 0

                // Persistent backing stores (zero per-frame heap allocation!)
                var rgb565Bytes = if (useRgb565) ByteArray(width * height * 2) else ByteArray(0)
                var rgb565Buffer = ByteBuffer.wrap(rgb565Bytes)
                var argb32Pixels = if (!useRgb565) IntArray(width * height) else IntArray(0)
                var scratchRow = ByteArray(width * 4)
                var copyRectRgb565Scratch = ByteArray(0)
                var copyRectArgb32Scratch = IntArray(0)
                var zlibCompressed = ByteArray(65536)
                var zlibUncompressed = ByteArray(65536)

                // Initial full framebuffer request
                sendFramebufferUpdateRequestLocked(output, incremental = false, width = width, height = height)
                // Use 1000ms read timeout (gentle on LocalSocket SO_RCVTIMEO/SO_SNDTIMEO during 100% CPU spikes)
                setTimeoutMs(1000)

                // Single ordered writer coroutine for pointer/key/clipboard events (synchronized with outputWriteLock)
                sessionWriterJob?.cancel()
                val launchedWriter = launch(Dispatchers.IO) {
                    try {
                        for (task in sessionWriteChannel) {
                            if (!isActive || isTransportClosed() || sessionGeneration.get() != myGeneration) break
                            task(output)
                        }
                    } catch (_: Exception) {
                    }
                }
                sessionWriterJob = launchedWriter
                writerJob = launchedWriter

                var framesInWindow = 0
                var windowStartMs = System.currentTimeMillis()
                var lastFramePublishNs = System.nanoTime()

                while (isActive && !isTransportClosed()) {
                    val msgType = try {
                        resilientIn.allowIdleTimeout = true
                        input.readUnsignedByte()
                    } catch (_: SocketTimeoutException) {
                        // Static screen or QEMU CPU pause: smoothly re-probe incrementally without disconnecting
                        try {
                            sendFramebufferUpdateRequestLocked(output, incremental = true, width = width, height = height)
                        } catch (writeErr: IOException) {
                            if (!isTransientReadTimeout(writeErr)) throw writeErr
                        }
                        val now = System.currentTimeMillis()
                        if (now - windowStartMs >= 1200L) {
                            _currentFps.value = 0
                            framesInWindow = 0
                            windowStartMs = now
                        }
                        continue
                    } finally {
                        resilientIn.allowIdleTimeout = false
                    }
                    when (msgType) {
                        0 -> { // FramebufferUpdate
                            input.readUnsignedByte() // padding
                            val numRects = input.readUnsignedShort()
                            var resizedThisUpdate = false
                            var hadVisualRect = false

                            for (r in 0 until numRects) {
                                val rx = input.readUnsignedShort()
                                val ry = input.readUnsignedShort()
                                val rw = input.readUnsignedShort()
                                val rh = input.readUnsignedShort()
                                val encoding = input.readInt()

                                when (encoding) {
                                    0 -> { // Raw
                                        hadVisualRect = true
                                        if (useRgb565) {
                                            val rowByteLen = rw * 2
                                            if (rx == 0 && rw == width && ry >= 0 && ry + rh <= height) {
                                                // Fastest path: contiguous bulk read directly into framebuffer array!
                                                input.readFully(rgb565Bytes, ry * width * 2, rh * rowByteLen)
                                            } else {
                                                if (scratchRow.size < rowByteLen) scratchRow = ByteArray(rowByteLen)
                                                val stride = width * 2
                                                for (row in 0 until rh) {
                                                    input.readFully(scratchRow, 0, rowByteLen)
                                                    val destY = ry + row
                                                    if (destY in 0 until height) {
                                                        val copyCols = minOf(rw, width - rx).coerceAtLeast(0)
                                                        if (copyCols > 0) {
                                                            System.arraycopy(
                                                                scratchRow,
                                                                0,
                                                                rgb565Bytes,
                                                                destY * stride + rx * 2,
                                                                copyCols * 2
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            val rowByteLen = rw * 4
                                            if (scratchRow.size < rowByteLen) scratchRow = ByteArray(rowByteLen)
                                            for (row in 0 until rh) {
                                                input.readFully(scratchRow, 0, rowByteLen)
                                                val destY = ry + row
                                                if (destY in 0 until height) {
                                                    val rowOff = destY * width
                                                    val maxCol = minOf(rw, width - rx).coerceAtLeast(0)
                                                    for (col in 0 until maxCol) {
                                                        val bOff = col * 4
                                                        val b = scratchRow[bOff].toInt() and 0xFF
                                                        val g = scratchRow[bOff + 1].toInt() and 0xFF
                                                        val rd = scratchRow[bOff + 2].toInt() and 0xFF
                                                        argb32Pixels[rowOff + rx + col] =
                                                            (0xFF shl 24) or (rd shl 16) or (g shl 8) or b
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    6 -> { // Zlib (RFC 6143 persistent zlib stream)
                                        hadVisualRect = true
                                        val compLen = input.readInt().coerceIn(0, 32 * 1024 * 1024)
                                        if (zlibCompressed.size < compLen) {
                                            zlibCompressed = ByteArray(compLen)
                                        }
                                        input.readFully(zlibCompressed, 0, compLen)

                                        val bpp = if (useRgb565) 2 else 4
                                        val expectedBytes = rw * rh * bpp
                                        if (zlibUncompressed.size < expectedBytes) {
                                            zlibUncompressed = ByteArray(expectedBytes)
                                        }
                                        inflater.setInput(zlibCompressed, 0, compLen)
                                        var inflatedTotal = 0
                                        while (inflatedTotal < expectedBytes && !inflater.needsInput()) {
                                            val n = inflater.inflate(
                                                zlibUncompressed,
                                                inflatedTotal,
                                                expectedBytes - inflatedTotal
                                            )
                                            if (n <= 0) break
                                            inflatedTotal += n
                                        }

                                        if (useRgb565) {
                                            val stride = width * 2
                                            val rowByteLen = rw * 2
                                            for (row in 0 until rh) {
                                                val destY = ry + row
                                                if (destY in 0 until height) {
                                                    val copyCols = minOf(rw, width - rx).coerceAtLeast(0)
                                                    if (copyCols > 0) {
                                                        System.arraycopy(
                                                            zlibUncompressed,
                                                            row * rowByteLen,
                                                            rgb565Bytes,
                                                            destY * stride + rx * 2,
                                                            copyCols * 2
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            val rowByteLen = rw * 4
                                            for (row in 0 until rh) {
                                                val destY = ry + row
                                                if (destY in 0 until height) {
                                                    val rowOff = destY * width
                                                    val srcRowOff = row * rowByteLen
                                                    val maxCol = minOf(rw, width - rx).coerceAtLeast(0)
                                                    for (col in 0 until maxCol) {
                                                        val bOff = srcRowOff + col * 4
                                                        val b = zlibUncompressed[bOff].toInt() and 0xFF
                                                        val g = zlibUncompressed[bOff + 1].toInt() and 0xFF
                                                        val rd = zlibUncompressed[bOff + 2].toInt() and 0xFF
                                                        argb32Pixels[rowOff + rx + col] =
                                                            (0xFF shl 24) or (rd shl 16) or (g shl 8) or b
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    1 -> { // CopyRect (persistent reusable scratch buffers — zero per-frame allocations)
                                        hadVisualRect = true
                                        val srcX = input.readUnsignedShort()
                                        val srcY = input.readUnsignedShort()
                                        if (rw > 0 && rh > 0) {
                                            if (useRgb565) {
                                                val stride = width * 2
                                                val needed = rw * rh * 2
                                                if (copyRectRgb565Scratch.size < needed) {
                                                    copyRectRgb565Scratch = ByteArray(needed)
                                                }
                                                for (row in 0 until rh) {
                                                    val sy = srcY + row
                                                    if (sy in 0 until height) {
                                                        val cols = minOf(rw, width - srcX).coerceAtLeast(0)
                                                        if (cols > 0) {
                                                            System.arraycopy(
                                                                rgb565Bytes,
                                                                sy * stride + srcX * 2,
                                                                copyRectRgb565Scratch,
                                                                row * rw * 2,
                                                                cols * 2
                                                            )
                                                        }
                                                    }
                                                }
                                                for (row in 0 until rh) {
                                                    val dy = ry + row
                                                    if (dy in 0 until height) {
                                                        val cols = minOf(rw, width - rx).coerceAtLeast(0)
                                                        if (cols > 0) {
                                                            System.arraycopy(
                                                                copyRectRgb565Scratch,
                                                                row * rw * 2,
                                                                rgb565Bytes,
                                                                dy * stride + rx * 2,
                                                                cols * 2
                                                            )
                                                        }
                                                    }
                                                }
                                            } else {
                                                val needed = rw * rh
                                                if (copyRectArgb32Scratch.size < needed) {
                                                    copyRectArgb32Scratch = IntArray(needed)
                                                }
                                                for (row in 0 until rh) {
                                                    val sy = srcY + row
                                                    if (sy in 0 until height) {
                                                        val cols = minOf(rw, width - srcX).coerceAtLeast(0)
                                                        if (cols > 0) {
                                                            System.arraycopy(
                                                                argb32Pixels,
                                                                sy * width + srcX,
                                                                copyRectArgb32Scratch,
                                                                row * rw,
                                                                cols
                                                            )
                                                        }
                                                    }
                                                }
                                                for (row in 0 until rh) {
                                                    val dy = ry + row
                                                    if (dy in 0 until height) {
                                                        val cols = minOf(rw, width - rx).coerceAtLeast(0)
                                                        if (cols > 0) {
                                                            System.arraycopy(
                                                                copyRectArgb32Scratch,
                                                                row * rw,
                                                                argb32Pixels,
                                                                dy * width + rx,
                                                                cols
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    -223 -> { // DesktopSize pseudo-encoding (only reallocate when dimensions actually change)
                                        val newW = rw.coerceIn(64, 4096)
                                        val newH = rh.coerceIn(64, 4096)
                                        if (newW != width || newH != height) {
                                            width = newW
                                            height = newH
                                            fbWidth = newW
                                            fbHeight = newH
                                            bmps = arrayOf(
                                                Bitmap.createBitmap(newW, newH, bmpConfig),
                                                Bitmap.createBitmap(newW, newH, bmpConfig),
                                                Bitmap.createBitmap(newW, newH, bmpConfig)
                                            )
                                            imgs = arrayOf(
                                                bmps[0].asImageBitmap(),
                                                bmps[1].asImageBitmap(),
                                                bmps[2].asImageBitmap()
                                            )
                                            bufIdx = 0
                                            rgb565Bytes = if (useRgb565) ByteArray(newW * newH * 2) else ByteArray(0)
                                            rgb565Buffer = ByteBuffer.wrap(rgb565Bytes)
                                            argb32Pixels = if (!useRgb565) IntArray(newW * newH) else IntArray(0)
                                            scratchRow = ByteArray(newW * 4)
                                            _connectionState.value = VncConnectionState.Connected(newW, newH, desktopName)
                                            resizedThisUpdate = true
                                        }
                                    }

                                    -224 -> { // LastRect
                                        break
                                    }

                                    else -> {
                                        throw IllegalStateException("Unsupported VNC encoding: $encoding")
                                    }
                                }
                            }

                            if (hadVisualRect || resizedThisUpdate) {
                                val targetBmp = bmps[bufIdx]
                                val targetImg = imgs[bufIdx]
                                if (useRgb565) {
                                    rgb565Buffer.rewind()
                                    targetBmp.copyPixelsFromBuffer(rgb565Buffer)
                                } else {
                                    targetBmp.setPixels(argb32Pixels, 0, width, 0, 0, width, height)
                                }
                                latestNativeBitmapRef.set(targetBmp)
                                frameRecorderCallback?.invoke(targetBmp)
                                bufIdx = (bufIdx + 1) % bmps.size

                                // Push directly to Native Hardware SurfaceView listeners (ZERO Compose recomposition!)
                                val hasNativeSurface = nativeFrameListeners.isNotEmpty()
                                if (hasNativeSurface) {
                                    for (listener in nativeFrameListeners) {
                                        listener.onFrameReady(targetBmp, width, height)
                                    }
                                    // Keep Compose fallback primed only on first frame / resize so parent composables
                                    // never recompose 60 times/sec while Native SurfaceView is rendering!
                                    if (_framebuffer.value == null || resizedThisUpdate) {
                                        _framebuffer.value = targetImg
                                    }
                                } else {
                                    _framebuffer.value = targetImg
                                }

                                // Immediately request the next incremental framebuffer update right after frame draw
                                // so there is zero artificial polling stutter.
                                sendFramebufferUpdateRequestLocked(
                                    output,
                                    incremental = !resizedThisUpdate,
                                    width = width,
                                    height = height
                                )

                                framesInWindow++
                                val now = System.currentTimeMillis()
                                val deltaMs = now - windowStartMs
                                if (deltaMs >= 1000L) {
                                    _currentFps.value = ((framesInWindow * 1000L) / deltaMs).toInt()
                                    framesInWindow = 0
                                    windowStartMs = now
                                }

                                // Pace frames when target FPS <= 45 (power saving or thermal throttling);
                                // 60 / 90 / 120 / 144 FPS run unthrottled on local loopback for lowest latency!
                                val desiredFps = _targetFps.value
                                if (desiredFps <= 45) {
                                    val nowNs = System.nanoTime()
                                    val minIntervalNs = 1_000_000_000L / desiredFps.coerceIn(15, 45)
                                    val elapsedNs = nowNs - lastFramePublishNs
                                    if (elapsedNs < minIntervalNs) {
                                        val sleepMs = (minIntervalNs - elapsedNs) / 1_000_000L
                                        if (sleepMs > 0L) delay(sleepMs)
                                    }
                                    lastFramePublishNs = System.nanoTime()
                                }
                            } else {
                                sendFramebufferUpdateRequestLocked(
                                    output,
                                    incremental = true,
                                    width = width,
                                    height = height
                                )
                            }
                        }

                        1 -> { // SetColourMapEntries
                            input.readUnsignedByte()
                            input.readUnsignedShort()
                            val nColors = input.readUnsignedShort()
                            input.skipBytes(nColors * 6)
                        }

                        2 -> { /* Bell */ }

                        3 -> { // ServerCutText (Guest -> Android Clipboard sync!)
                            input.readFully(ByteArray(3))
                            val len = input.readInt().coerceIn(0, 65536)
                            if (len > 0) {
                                val clipBytes = ByteArray(len)
                                input.readFully(clipBytes)
                                _guestClipboardText.value = String(clipBytes, StandardCharsets.ISO_8859_1)
                            }
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive && sessionGeneration.get() == myGeneration) {
                    val msg = e.message ?: e.javaClass.simpleName
                    _connectionState.value = VncConnectionState.Error("VNC $host:$port -> $msg")
                }
            } finally {
                sessionWriteChannel.close()
                sessionWriterJob?.cancel()
                inflater.end()
                if (sessionGeneration.get() == myGeneration) {
                    _currentFps.value = 0
                }
            }
        }
    }

    /**
     * Sends text from the Android host clipboard directly into the QEMU guest OS via RFB ClientCutText (msg type 6).
     */
    fun sendClientCutText(text: String) {
        val ch = writeChannel ?: return
        val bytes = text.toByteArray(StandardCharsets.ISO_8859_1)
        ch.trySend { out ->
            synchronized(outputWriteLock) {
                out.writeByte(6) // ClientCutText
                out.write(ByteArray(3)) // padding
                out.writeInt(bytes.size)
                out.write(bytes)
                out.flush()
            }
        }
    }

    fun sendPointerEvent(buttonMask: Int, x: Int, y: Int) {
        val maxX = if (fbWidth > 0) fbWidth - 1 else 4095
        val maxY = if (fbHeight > 0) fbHeight - 1 else 4095
        val clampedX = x.coerceIn(0, maxX.coerceAtLeast(0))
        val clampedY = y.coerceIn(0, maxY.coerceAtLeast(0))
        lastPointerX = clampedX
        lastPointerY = clampedY

        val effectiveMask = buttonMask or heldHardwareButtonMask
        val xServer = attachedWinlatorXServer
        if (xServer != null) {
            lastSentButtonMask = effectiveMask
            _activeButtonMask.value = effectiveMask and 0b111
            xServer.injectPointerEvent(clampedX, clampedY, effectiveMask)
            return
        }

        val ch = writeChannel ?: return
        val isButtonTransition = effectiveMask != lastSentButtonMask
        val isScrollEvent = (effectiveMask and 0b11000) != 0

        if (isButtonTransition || isScrollEvent) {
            lastSentButtonMask = effectiveMask
            _activeButtonMask.value = effectiveMask and 0b111
            latestMovePointer.set(null)
            ch.trySend { out ->
                synchronized(outputWriteLock) {
                    writePointerPacket(out, effectiveMask, clampedX, clampedY)
                    out.flush()
                }
            }
        } else {
            latestMovePointer.set(PointerPacket(effectiveMask, clampedX, clampedY))
            if (moveFlushScheduled.compareAndSet(false, true)) {
                ch.trySend { out ->
                    moveFlushScheduled.set(false)
                    val packet = latestMovePointer.getAndSet(null)
                    if (packet != null) {
                        synchronized(outputWriteLock) {
                            writePointerPacket(out, packet.buttonMask, packet.x, packet.y)
                            out.flush()
                        }
                    }
                }
            }
        }
    }

    fun setPointerButtonState(buttonBit: Int, pressed: Boolean) {
        val prevHeld = heldHardwareButtonMask
        val nextHeld = if (pressed) {
            prevHeld or buttonBit
        } else {
            prevHeld and buttonBit.inv()
        }
        heldHardwareButtonMask = nextHeld
        _activeButtonMask.value = nextHeld and 0b111
        if (nextHeld == prevHeld && pressed) {
            return
        }
        sendPointerEvent(nextHeld, lastPointerX, lastPointerY)
    }

    private fun writePointerPacket(out: DataOutputStream, buttonMask: Int, x: Int, y: Int) {
        out.writeByte(5) // PointerEvent
        out.writeByte(buttonMask)
        out.writeShort(x)
        out.writeShort(y)
    }

    fun sendKeyEvent(keysym: Int, down: Boolean) {
        val xServer = attachedWinlatorXServer
        if (xServer != null) {
            xServer.injectKeyEvent(keysym, down)
            return
        }
        val ch = writeChannel ?: return
        ch.trySend { out ->
            synchronized(outputWriteLock) {
                writeKeyPacket(out, keysym, down)
                out.flush()
            }
        }
    }

    fun sendKeyClick(
        keysym: Int,
        ctrl: Boolean = false,
        alt: Boolean = false,
        shift: Boolean = false,
        superWin: Boolean = false,
        holdMs: Long = 90L
    ) {
        val xServer = attachedWinlatorXServer
        if (xServer != null) {
            scope.launch(Dispatchers.IO) {
                if (ctrl) xServer.injectKeyEvent(0xFFE3, true)
                if (alt) xServer.injectKeyEvent(0xFFE9, true)
                if (shift) xServer.injectKeyEvent(0xFFE1, true)
                if (superWin) xServer.injectKeyEvent(0xFFEB, true)
                xServer.injectKeyEvent(keysym, true)
                if (holdMs > 0L) delay(holdMs)
                xServer.injectKeyEvent(keysym, false)
                if (superWin) xServer.injectKeyEvent(0xFFEB, false)
                if (shift) xServer.injectKeyEvent(0xFFE1, false)
                if (alt) xServer.injectKeyEvent(0xFFE9, false)
                if (ctrl) xServer.injectKeyEvent(0xFFE3, false)
            }
            return
        }
        val ch = writeChannel ?: return
        ch.trySend { out ->
            synchronized(outputWriteLock) {
                if (ctrl) writeKeyPacket(out, 0xFFE3, true)
                if (alt) writeKeyPacket(out, 0xFFE9, true)
                if (shift) writeKeyPacket(out, 0xFFE1, true)
                if (superWin) writeKeyPacket(out, 0xFFEB, true)
                writeKeyPacket(out, keysym, true)
                out.flush()
            }

            if (holdMs > 0L) delay(holdMs)

            synchronized(outputWriteLock) {
                writeKeyPacket(out, keysym, false)
                if (superWin) writeKeyPacket(out, 0xFFEB, false)
                if (shift) writeKeyPacket(out, 0xFFE1, false)
                if (alt) writeKeyPacket(out, 0xFFE9, false)
                if (ctrl) writeKeyPacket(out, 0xFFE3, false)
                out.flush()
            }
        }
    }

    fun sendTextString(text: String) {
        val xServer = attachedWinlatorXServer
        if (xServer != null) {
            scope.launch(Dispatchers.IO) {
                for (rawChar in text) {
                    if (rawChar == '\r') continue
                    val sym = when (rawChar) {
                        '\n' -> 0xFF0D
                        '\t' -> 0xFF09
                        else -> KeySymMap.unicodeToKeysym(rawChar.code)
                    }
                    xServer.injectKeyEvent(sym, true)
                    delay(24L)
                    xServer.injectKeyEvent(sym, false)
                    delay(10L)
                }
            }
            return
        }
        val ch = writeChannel ?: return
        ch.trySend { out ->
            for (rawChar in text) {
                if (rawChar == '\r') continue
                val sym = when (rawChar) {
                    '\n' -> 0xFF0D
                    '\t' -> 0xFF09
                    else -> KeySymMap.unicodeToKeysym(rawChar.code)
                }
                synchronized(outputWriteLock) {
                    writeKeyPacket(out, sym, true)
                    out.flush()
                }
                delay(24L)
                synchronized(outputWriteLock) {
                    writeKeyPacket(out, sym, false)
                    out.flush()
                }
                delay(10L)
            }
        }
    }

    fun sendCtrlAltDel() {
        val xServer = attachedWinlatorXServer
        if (xServer != null) {
            scope.launch(Dispatchers.IO) {
                xServer.injectKeyEvent(0xFFE3, true)
                xServer.injectKeyEvent(0xFFE9, true)
                xServer.injectKeyEvent(0xFFFF, true)
                delay(100L)
                xServer.injectKeyEvent(0xFFFF, false)
                xServer.injectKeyEvent(0xFFE9, false)
                xServer.injectKeyEvent(0xFFE3, false)
            }
            return
        }
        val ch = writeChannel ?: return
        ch.trySend { out ->
            val ctrl = 0xFFE3
            val alt = 0xFFE9
            val del = 0xFFFF
            synchronized(outputWriteLock) {
                writeKeyPacket(out, ctrl, true)
                writeKeyPacket(out, alt, true)
                writeKeyPacket(out, del, true)
                out.flush()
            }
            delay(100L)
            synchronized(outputWriteLock) {
                writeKeyPacket(out, del, false)
                writeKeyPacket(out, alt, false)
                writeKeyPacket(out, ctrl, false)
                out.flush()
            }
        }
    }

    fun disconnect(clearFramebuffer: Boolean = true) {
        detachWinlatorXServer()
        sessionGeneration.incrementAndGet()
        latestMovePointer.set(null)
        moveFlushScheduled.set(false)
        lastSentButtonMask = 0
        writeChannel?.close()
        writeChannel = null
        writerJob?.cancel()
        writerJob = null
        readerJob?.cancel()
        readerJob = null
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        try {
            unixSocket?.close()
        } catch (_: Exception) {
        }
        socket = null
        unixSocket = null
        outStream = null
        if (clearFramebuffer) {
            latestNativeBitmapRef.set(null)
            _framebuffer.value = null
        }
        _currentFps.value = 0
        _connectionState.value = VncConnectionState.Disconnected
    }

    private fun writeKeyPacket(out: DataOutputStream, keysym: Int, down: Boolean) {
        out.writeByte(4) // KeyEvent
        out.writeByte(if (down) 1 else 0)
        out.writeShort(0) // padding
        out.writeInt(keysym)
    }

    private fun sendFramebufferUpdateRequestLocked(
        out: DataOutputStream,
        incremental: Boolean,
        width: Int,
        height: Int
    ) {
        synchronized(outputWriteLock) {
            out.writeByte(3) // FramebufferUpdateRequest
            out.writeByte(if (incremental) 1 else 0)
            out.writeShort(0)
            out.writeShort(0)
            out.writeShort(width)
            out.writeShort(height)
            out.flush()
        }
    }

    /**
     * InputStream wrapper that normalizes Android `LocalSocket` `IOException("Try again")` (`EAGAIN`)
     * timeouts so Unix-domain VNC sessions behave identically to TCP sockets:
     * - At RFB message boundaries (`allowIdleTimeout = true`), transient timeouts throw [SocketTimeoutException]
     *   so the loop cleanly updates idle FPS and re-probes without dropping the connection.
     * - Mid-frame (`allowIdleTimeout = false`), transient timeouts retry seamlessly up to
     *   [maxConsecutivePayloadTimeouts] times so temporary 100% guest CPU stalls never corrupt or drop VNC.
     */
    internal class TimeoutResilientInputStream(
        private val delegate: InputStream,
        private val isClosed: () -> Boolean,
        private val maxConsecutivePayloadTimeouts: Int = 20
    ) : InputStream() {
        @Volatile
        var allowIdleTimeout: Boolean = false

        override fun read(): Int {
            var timeouts = 0
            while (true) {
                try {
                    return delegate.read()
                } catch (e: IOException) {
                    if (!isTransientReadTimeout(e) || isClosed()) throw e
                    if (allowIdleTimeout) throw SocketTimeoutException(e.message ?: "VNC idle read timeout")
                    timeouts++
                    if (timeouts >= maxConsecutivePayloadTimeouts) throw e
                }
            }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            var timeouts = 0
            while (true) {
                try {
                    return delegate.read(b, off, len)
                } catch (e: IOException) {
                    if (!isTransientReadTimeout(e) || isClosed()) throw e
                    if (allowIdleTimeout) throw SocketTimeoutException(e.message ?: "VNC idle read timeout")
                    timeouts++
                    if (timeouts >= maxConsecutivePayloadTimeouts) throw e
                }
            }
        }

        override fun available(): Int = delegate.available()

        override fun close() {
            delegate.close()
        }
    }

    companion object {
        /**
         * Returns true when [throwable] represents a non-fatal read/write timeout, including
         * Android `LocalSocketImpl`'s `IOException("Try again")` (`EAGAIN` / `EWOULDBLOCK`).
         */
        fun isTransientReadTimeout(throwable: Throwable?): Boolean {
            var cur = throwable
            while (cur != null) {
                if (cur is SocketTimeoutException || cur is InterruptedIOException) return true
                val msg = cur.message.orEmpty()
                if (
                    msg.contains("Try again", ignoreCase = true) ||
                    msg.contains("EAGAIN", ignoreCase = true) ||
                    msg.contains("EWOULDBLOCK", ignoreCase = true) ||
                    msg.contains("Resource temporarily unavailable", ignoreCase = true) ||
                    msg.contains("timed out", ignoreCase = true)
                ) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }

        /**
         * Implements standard RFB Security Type 2 (VNC Authentication): pads/truncates password to 8 bytes,
         * reverses the bits in each byte as required by libvncserver/QEMU, and DES-ECB encrypts the 16-byte challenge.
         */
        fun encryptVncDesChallenge(challenge: ByteArray, password: String): ByteArray {
            val rawKey = ByteArray(8)
            val passBytes = password.toByteArray(StandardCharsets.ISO_8859_1)
            for (i in 0 until minOf(8, passBytes.size)) {
                val orig = passBytes[i].toInt() and 0xFF
                var reversed = 0
                for (bit in 0 until 8) {
                    if ((orig and (1 shl bit)) != 0) {
                        reversed = reversed or (1 shl (7 - bit))
                    }
                }
                rawKey[i] = reversed.toByte()
            }
            val cipher = javax.crypto.Cipher.getInstance("DES/ECB/NoPadding")
            val keySpec = javax.crypto.spec.SecretKeySpec(rawKey, "DES")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, keySpec)
            return cipher.doFinal(challenge)
        }
    }
}
