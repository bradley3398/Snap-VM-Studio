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

    data class FramebufferBounds(val width: Int, val height: Int)

    @Volatile
    private var fbBounds: FramebufferBounds = FramebufferBounds(0, 0)

    private val connectLock = Any()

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

    @Volatile
    private var extendedDesktopSizeSupported: Boolean = false
    @Volatile
    private var primaryScreenId: Int = 0
    @Volatile
    private var primaryScreenFlags: Int = 0
    private val totalFramesCounter = java.util.concurrent.atomic.AtomicLong(0L)

    val totalFrames: Long
        get() = totalFramesCounter.get()

    fun supportsExtendedDesktopSize(): Boolean = extendedDesktopSizeSupported

    fun currentFramebufferSize(): Pair<Int, Int> {
        val bounds = fbBounds
        return bounds.width to bounds.height
    }

    fun latestNativeBitmap(): Bitmap? = latestNativeBitmapRef.get()

    fun copyCurrentFramebuffer(): Bitmap? {
        val src = latestNativeBitmapRef.get() ?: return null
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        return runCatching { src.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
    }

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

    private fun connectInternal(
        unixSocketPath: String?,
        host: String,
        port: Int,
        password: String? = null,
        retryDurationMs: Long,
        preserveLastFrame: Boolean
    ) {
        val prevReaderJob: Job?
        val prevWriterJob: Job?
        val prevTcpSocket: Socket?
        val prevUnixSocket: LocalSocket?
        val myGeneration: Long
        val sessionWriteChannel: Channel<suspend (DataOutputStream) -> Unit>
        synchronized(connectLock) {
            myGeneration = sessionGeneration.incrementAndGet()
            latestMovePointer.set(null)
            moveFlushScheduled.set(false)
            lastSentButtonMask = 0
            heldHardwareButtonMask = 0
            _activeButtonMask.value = 0
            writeChannel?.close()
            sessionWriteChannel = Channel(Channel.UNLIMITED)
            writeChannel = sessionWriteChannel
            prevWriterJob = writerJob
            prevReaderJob = readerJob
            prevTcpSocket = socket
            prevUnixSocket = unixSocket
            writerJob = null
            readerJob = null
            socket = null
            unixSocket = null
            outStream = null
            prevWriterJob?.cancel()
            prevReaderJob?.cancel()

            if (!preserveLastFrame) {
                latestNativeBitmapRef.set(null)
                _framebuffer.value = null
            }
            _currentFps.value = 0
            lastHost = host
            lastPort = port
            lastUnixSocketPath = unixSocketPath
            lastPassword = password
        }

        val displayEndpoint = if (!unixSocketPath.isNullOrBlank()) {
            "unix:${java.io.File(unixSocketPath).name}"
        } else {
            host
        }
        _connectionState.value = VncConnectionState.Connecting(displayEndpoint, port)

        val useRgb565 = _turboVideoMode.value

        readerJob = scope.launch(Dispatchers.IO) {
            // Ensure any previous transport sockets are closed on IO before opening a replacement session
            runCatching { prevTcpSocket?.close() }
            runCatching { prevUnixSocket?.close() }
            runCatching { prevReaderJob?.join() }
            if (sessionGeneration.get() != myGeneration) {
                sessionWriteChannel.close()
                return@launch
            }
            val inflater = Inflater()
            val zrleInflater = Inflater()
            val tightInflaters = Array(4) { Inflater() }
            var sessionWriterJob: Job? = null
            var tcpSock: Socket? = null
            var localSock: LocalSocket? = null
            try {
                val startTimeMs = System.currentTimeMillis()
                var lastConnectError: Exception? = null

                while (isActive && tcpSock == null && localSock == null) {
                    if (!unixSocketPath.isNullOrBlank()) {
                        var candidate: LocalSocket? = null
                        try {
                            candidate = LocalSocket(LocalSocket.SOCKET_STREAM)
                            candidate.connect(
                                LocalSocketAddress(unixSocketPath, LocalSocketAddress.Namespace.FILESYSTEM)
                            )
                            candidate.soTimeout = 10000
                            candidate.receiveBufferSize = 1024 * 1024
                            candidate.sendBufferSize = 64 * 1024
                            localSock = candidate
                            break
                        } catch (e: Exception) {
                            runCatching { candidate?.close() }
                            lastConnectError = e
                        }
                    } else {
                        var candidate: Socket? = null
                        try {
                            candidate = Socket()
                            candidate.tcpNoDelay = true
                            candidate.receiveBufferSize = 1024 * 1024
                            candidate.sendBufferSize = 64 * 1024
                            candidate.soTimeout = 10000
                            candidate.connect(InetSocketAddress(host, port), 1500)
                            tcpSock = candidate
                            break
                        } catch (e: Exception) {
                            runCatching { candidate?.close() }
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
                        val rawReasonLen = input.readInt().toLong() and 0xFFFFFFFFL
                        if (rawReasonLen > 16L * 1024L * 1024L) {
                            throw IOException("RFB security failure reason length out of bounds: $rawReasonLen")
                        }
                        val keepLen = rawReasonLen.coerceAtMost(1024L).toInt()
                        val reasonBytes = ByteArray(keepLen)
                        if (keepLen > 0) input.readFully(reasonBytes)
                        if (rawReasonLen > keepLen) skipFully(input, rawReasonLen - keepLen)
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
                fbBounds = FramebufferBounds(width, height)
                val (initX, initY) = clampPointerCoordinates(width / 2, height / 2, width, height)
                lastPointerX = initX
                lastPointerY = initY
                heldHardwareButtonMask = 0
                lastSentButtonMask = 0
                _activeButtonMask.value = 0

                val serverPixelFmt = ByteArray(16)
                input.readFully(serverPixelFmt)

                val rawNameLen = input.readInt().toLong() and 0xFFFFFFFFL
                if (rawNameLen > 16L * 1024L * 1024L) {
                    throw IOException("RFB ServerInit desktop name length out of bounds: $rawNameLen")
                }
                val nameKeepLen = rawNameLen.coerceAtMost(512L).toInt()
                val nameBytes = ByteArray(nameKeepLen)
                if (nameKeepLen > 0) input.readFully(nameBytes)
                if (rawNameLen > nameKeepLen) skipFully(input, rawNameLen - nameKeepLen)
                val desktopName = String(nameBytes, StandardCharsets.UTF_8).ifBlank { "QEMU VNC" }
                val srvBpp = serverPixelFmt[0].toInt() and 0xFF
                val srvDepth = serverPixelFmt[1].toInt() and 0xFF
                val isLocalIpc = isLocalIpcEndpoint(host = host, unixSocketPath = unixSocketPath)
                logVncInfo("ServerInit ${width}x${height} srvBpp=$srvBpp depth=$srvDepth clientMode=${if (useRgb565) "RGB565" else "ARGB32"} localIpc=$isLocalIpc name='$desktopName'")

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
                // In local RGB565 mode (default), prefer CopyRect -> ZRLE -> Tight ahead of Raw so
                // 1280x720 desktop updates stay smooth without flooding 1.84 MB raw frames; in local
                // 32-bit mode prefer Raw ahead of Zlib; on remote LAN prefer Zlib/ZRLE first.
                val encodings = choosePreferredEncodings(
                    useRgb565 = useRgb565,
                    isLocalIpc = isLocalIpc,
                    enableExtendedDesktopSize = true
                )
                synchronized(outputWriteLock) {
                    output.writeByte(2) // Message Type 2: SetEncodings
                    output.writeByte(0) // padding
                    output.writeShort(encodings.size)
                    for (encodingId in encodings) {
                        output.writeInt(encodingId)
                    }
                    output.flush()
                }

                _connectionState.value = VncConnectionState.Connected(width, height, desktopName)

                // Triple-buffered reusable Bitmaps eliminate RenderThread texture contention
                val bmpConfig = if (useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                var bmps = try {
                    arrayOf(
                        Bitmap.createBitmap(width, height, bmpConfig),
                        Bitmap.createBitmap(width, height, bmpConfig),
                        Bitmap.createBitmap(width, height, bmpConfig)
                    )
                } catch (_: OutOfMemoryError) {
                    throw IOException("Out of memory allocating ${width}x${height} VNC framebuffer")
                }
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
                var awaitingPostResizeFullFrame = true
                var loggedFirstVisualAfterResize = false

                while (isActive && !isTransportClosed()) {
                    val msgType = try {
                        resilientIn.allowIdleTimeout = true
                        input.readUnsignedByte()
                    } catch (_: SocketTimeoutException) {
                        // Keep requesting full non-incremental frames until real pixels arrive after connect/resize.
                        try {
                            sendFramebufferUpdateRequestLocked(
                                output,
                                incremental = !awaitingPostResizeFullFrame,
                                width = width,
                                height = height
                            )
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
                                        val expectedBytesLong = rw.toLong() * rh.toLong() * bpp.toLong()
                                        if (expectedBytesLong <= 0L || expectedBytesLong > 64L * 1024L * 1024L) {
                                            throw IllegalStateException("Invalid VNC Zlib rect size: ${rw}x${rh}")
                                        }
                                        val expectedBytes = expectedBytesLong.toInt()
                                        if (zlibUncompressed.size < expectedBytes) {
                                            zlibUncompressed = try {
                                                ByteArray(expectedBytes)
                                            } catch (_: OutOfMemoryError) {
                                                throw IOException("Out of memory allocating VNC Zlib decode buffer ($expectedBytes bytes)")
                                            }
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

                                    -223, -308 -> { // DesktopSize (-223) or ExtendedDesktopSize (-308) pseudo-encoding
                                        if (encoding == -308) {
                                            val numScreens = input.readUnsignedByte()
                                            skipFully(input, 3L)
                                            for (sIdx in 0 until numScreens) {
                                                val sId = input.readInt()
                                                input.readUnsignedShort() // x
                                                input.readUnsignedShort() // y
                                                input.readUnsignedShort() // w
                                                input.readUnsignedShort() // h
                                                val sFlags = input.readInt()
                                                if (sIdx == 0) {
                                                    primaryScreenId = sId
                                                    primaryScreenFlags = sFlags
                                                }
                                            }
                                            extendedDesktopSizeSupported = true
                                        }
                                        val newW = rw.coerceIn(64, 4096)
                                        val newH = rh.coerceIn(64, 4096)
                                        val oldW = width
                                        val oldH = height
                                        val dimChanged = (newW != width || newH != height)
                                        logVncInfo(
                                            "DesktopResize enc=$encoding ${oldW}x${oldH} -> ${newW}x${newH} " +
                                                "changed=$dimChanged fmt=${if (useRgb565) "RGB565" else "ARGB32"} hadVisualBefore=$hadVisualRect"
                                        )
                                        awaitingPostResizeFullFrame = true
                                        loggedFirstVisualAfterResize = false
                                        if (dimChanged) {
                                            val newBmps = try {
                                                arrayOf(
                                                    Bitmap.createBitmap(newW, newH, bmpConfig),
                                                    Bitmap.createBitmap(newW, newH, bmpConfig),
                                                    Bitmap.createBitmap(newW, newH, bmpConfig)
                                                )
                                            } catch (_: OutOfMemoryError) {
                                                throw IOException("Out of memory resizing VNC framebuffer to ${newW}x${newH}")
                                            }
                                            width = newW
                                            height = newH
                                            fbBounds = FramebufferBounds(newW, newH)
                                            val (reclampedX, reclampedY) = clampPointerCoordinates(
                                                lastPointerX,
                                                lastPointerY,
                                                newW,
                                                newH
                                            )
                                            lastPointerX = reclampedX
                                            lastPointerY = reclampedY
                                            bmps = newBmps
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
                                            if (sessionGeneration.get() == myGeneration) {
                                                _connectionState.value = VncConnectionState.Connected(newW, newH, desktopName)
                                            }
                                            resizedThisUpdate = true
                                            // Do not publish newly zeroed buffers as a visual frame.
                                            hadVisualRect = false
                                        } else {
                                            resizedThisUpdate = true
                                        }
                                    }

                                    -224 -> { // LastRect
                                        break
                                    }

                                    ENCODING_ZRLE -> { // ZRLE (RFC 6143 §7.7.6: 64x64 tiles over persistent zlib stream)
                                        hadVisualRect = true
                                        val compLen = input.readInt().coerceIn(0, 32 * 1024 * 1024)
                                        if (zlibCompressed.size < compLen) {
                                            zlibCompressed = ByteArray(compLen)
                                        }
                                        input.readFully(zlibCompressed, 0, compLen)
                                        val inflatedBytes = inflateZrleChunk(zrleInflater, zlibCompressed, compLen, rw, rh, useRgb565)
                                        decodeZrleTilesIntoFramebuffer(
                                            src = inflatedBytes,
                                            rx = rx, ry = ry, rw = rw, rh = rh,
                                            fbWidth = width, fbHeight = height,
                                            useRgb565 = useRgb565,
                                            rgb565Bytes = rgb565Bytes,
                                            argb32Pixels = argb32Pixels
                                        )
                                    }

                                    ENCODING_TIGHT -> { // Tight (RFC 6143 Tight: fill / JPEG / basic zlib)
                                        hadVisualRect = true
                                        decodeTightRect(
                                            input = input,
                                            rx = rx, ry = ry, rw = rw, rh = rh,
                                            fbWidth = width, fbHeight = height,
                                            useRgb565 = useRgb565,
                                            rgb565Bytes = rgb565Bytes,
                                            argb32Pixels = argb32Pixels,
                                            tightInflaters = tightInflaters
                                        )
                                    }

                                    else -> {
                                        throw IllegalStateException("Unsupported VNC encoding: $encoding")
                                    }
                                }
                            }

                            if (hadVisualRect) {
                                if (sessionGeneration.get() != myGeneration) break
                                val targetBmp = bmps[bufIdx]
                                val targetImg = imgs[bufIdx]
                                val wasAwaitingPostResize = awaitingPostResizeFullFrame
                                if (!targetBmp.isRecycled && targetBmp.width == width && targetBmp.height == height) {
                                    if (useRgb565) {
                                        copyRgb565ToBitmap(rgb565Bytes, rgb565Buffer, targetBmp, width, height)
                                    } else {
                                        targetBmp.setPixels(argb32Pixels, 0, width, 0, 0, width, height)
                                    }
                                    if (!loggedFirstVisualAfterResize) {
                                        val nonBlackSample = hasNonBlackSample(useRgb565, rgb565Bytes, argb32Pixels)
                                        logVncInfo(
                                            "First visual frame ${width}x${height} rowBytes=${targetBmp.rowBytes} " +
                                                "fmt=${targetBmp.config} nonBlackSample=$nonBlackSample"
                                        )
                                        loggedFirstVisualAfterResize = true
                                    }
                                    awaitingPostResizeFullFrame = false
                                    latestNativeBitmapRef.set(targetBmp)
                                    totalFramesCounter.incrementAndGet()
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
                                        if (_framebuffer.value == null || resizedThisUpdate || wasAwaitingPostResize) {
                                            _framebuffer.value = targetImg
                                        }
                                    } else {
                                        _framebuffer.value = targetImg
                                    }
                                }

                                // Immediately request the next incremental framebuffer update right after frame draw
                                // so there is zero artificial polling stutter.
                                sendFramebufferUpdateRequestLocked(
                                    output,
                                    incremental = !awaitingPostResizeFullFrame,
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
                                // After a resize/mode-switch with no pixels yet, keep the previous frame on screen
                                // and explicitly ask QEMU for a full non-incremental framebuffer.
                                sendFramebufferUpdateRequestLocked(
                                    output,
                                    incremental = !(resizedThisUpdate || awaitingPostResizeFullFrame),
                                    width = width,
                                    height = height
                                )
                            }
                        }

                        1 -> { // SetColourMapEntries
                            input.readUnsignedByte()
                            input.readUnsignedShort()
                            val nColors = input.readUnsignedShort()
                            skipFully(input, nColors.toLong() * 6L)
                        }

                        2 -> { /* Bell */ }

                        3 -> { // ServerCutText (Guest -> Android Clipboard sync!)
                            input.readFully(ByteArray(3))
                            val rawLen = input.readInt().toLong() and 0xFFFFFFFFL
                            if (rawLen > 32L * 1024L * 1024L) {
                                throw IOException("RFB ServerCutText length out of bounds: $rawLen")
                            }
                            val keepLen = rawLen.coerceAtMost(65536L).toInt()
                            if (keepLen > 0) {
                                val clipBytes = ByteArray(keepLen)
                                input.readFully(clipBytes)
                                _guestClipboardText.value = String(clipBytes, StandardCharsets.ISO_8859_1)
                            }
                            if (rawLen > keepLen) {
                                skipFully(input, rawLen - keepLen)
                            }
                        }

                        else -> {
                            throw IOException("Unsupported RFB server message type: $msgType")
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
                runCatching { tcpSock?.close() }
                runCatching { localSock?.close() }
                if (sessionGeneration.get() == myGeneration) {
                    if (socket === tcpSock) socket = null
                    if (unixSocket === localSock) unixSocket = null
                    outStream = null
                    _currentFps.value = 0
                }
                inflater.end()
                zrleInflater.end()
                tightInflaters.forEach { it.end() }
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
        SnapVmAdaptiveGovernor.notifyUserInput()
        val ch = writeChannel ?: return
        val bounds = fbBounds
        val (clampedX, clampedY) = clampPointerCoordinates(x, y, bounds.width, bounds.height)
        lastPointerX = clampedX
        lastPointerY = clampedY

        val effectiveMask = buttonMask or heldHardwareButtonMask
        val isButtonTransition = effectiveMask != lastSentButtonMask
        val isScrollEvent = (effectiveMask and 0b1111000) != 0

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

    /**
     * Dispatches a complete move -> settle -> press -> hold -> release click sequence over RFB.
     */
    fun sendPointerClick(
        x: Int,
        y: Int,
        buttonMask: Int,
        settleMs: Long = 14L,
        holdMs: Long = 22L
    ) {
        SnapVmAdaptiveGovernor.notifyUserInput()
        val ch = writeChannel ?: return
        val bounds = fbBounds
        val (clampedX, clampedY) = clampPointerCoordinates(x, y, bounds.width, bounds.height)
        lastPointerX = clampedX
        lastPointerY = clampedY
        val pressMask = (buttonMask or heldHardwareButtonMask) and 0x7F
        val releaseMask = heldHardwareButtonMask and buttonMask.inv() and 0x7F
        ch.trySend { out ->
            synchronized(outputWriteLock) {
                writePointerPacket(out, releaseMask, clampedX, clampedY)
                out.flush()
            }
            if (settleMs > 0L) delay(settleMs)
            synchronized(outputWriteLock) {
                writePointerPacket(out, pressMask, clampedX, clampedY)
                out.flush()
            }
            if (holdMs > 0L) delay(holdMs)
            synchronized(outputWriteLock) {
                writePointerPacket(out, releaseMask, clampedX, clampedY)
                out.flush()
            }
        }
    }

    /**
     * Sends RFB scroll wheel pulses (bit 3 = up/X11 btn 4, bit 4 = down/btn 5, bit 5 = left/btn 6, bit 6 = right/btn 7).
     */
    fun sendScrollWheel(x: Int, y: Int, verticalSteps: Int, horizontalSteps: Int = 0) {
        if (verticalSteps == 0 && horizontalSteps == 0) return
        SnapVmAdaptiveGovernor.notifyUserInput()
        val ch = writeChannel ?: return
        val bounds = fbBounds
        val (clampedX, clampedY) = clampPointerCoordinates(x, y, bounds.width, bounds.height)
        lastPointerX = clampedX
        lastPointerY = clampedY
        val baseMask = heldHardwareButtonMask and 0b111
        ch.trySend { out ->
            val vCount = kotlin.math.abs(verticalSteps).coerceAtMost(12)
            val vBit = if (verticalSteps > 0) 0x08 else 0x10
            repeat(vCount) {
                synchronized(outputWriteLock) {
                    writePointerPacket(out, baseMask or vBit, clampedX, clampedY)
                    writePointerPacket(out, baseMask, clampedX, clampedY)
                    out.flush()
                }
            }
            val hCount = kotlin.math.abs(horizontalSteps).coerceAtMost(12)
            val hBit = if (horizontalSteps > 0) 0x20 else 0x40
            repeat(hCount) {
                synchronized(outputWriteLock) {
                    writePointerPacket(out, baseMask or hBit, clampedX, clampedY)
                    writePointerPacket(out, baseMask, clampedX, clampedY)
                    out.flush()
                }
            }
        }
    }

    fun releaseAllPointerButtons() {
        heldHardwareButtonMask = 0
        lastSentButtonMask = 0
        _activeButtonMask.value = 0
        sendPointerEvent(0, lastPointerX, lastPointerY)
    }

    fun releaseAllModifierKeys() {
        val ch = writeChannel ?: return
        val modSyms = intArrayOf(0xFFE1, 0xFFE2, 0xFFE3, 0xFFE4, 0xFFE9, 0xFFEA, 0xFFEB, 0xFFEC)
        ch.trySend { out ->
            synchronized(outputWriteLock) {
                for (sym in modSyms) {
                    writeKeyPacket(out, sym, false)
                }
                out.flush()
            }
        }
    }

    /**
     * Sends RFB SetDesktopSize (message type 251) to dynamically resize an upstream Xtigervnc/Xvnc
     * X.Org RandR 1.5 display without restarting the session.
     */
    fun sendSetDesktopSize(targetWidth: Int, targetHeight: Int): Boolean {
        val ch = writeChannel ?: return false
        val w = targetWidth.coerceIn(480, 3840) and 1.inv()
        val h = targetHeight.coerceIn(480, 2160) and 1.inv()
        val packet = buildSetDesktopSizePacket(
            width = w,
            height = h,
            screenId = primaryScreenId,
            screenFlags = primaryScreenFlags
        )
        return ch.trySend { out ->
            synchronized(outputWriteLock) {
                out.write(packet)
                out.flush()
            }
        }.isSuccess
    }

    fun sendKeyEvent(keysym: Int, down: Boolean) {
        SnapVmAdaptiveGovernor.notifyUserInput()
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
        SnapVmAdaptiveGovernor.notifyUserInput()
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
        SnapVmAdaptiveGovernor.notifyUserInput()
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
        val oldTcp: Socket?
        val oldUnix: LocalSocket?
        synchronized(connectLock) {
            sessionGeneration.incrementAndGet()
            latestMovePointer.set(null)
            moveFlushScheduled.set(false)
            lastSentButtonMask = 0
            heldHardwareButtonMask = 0
            _activeButtonMask.value = 0
            writeChannel?.close()
            writeChannel = null
            writerJob?.cancel()
            writerJob = null
            readerJob?.cancel()
            readerJob = null
            oldTcp = socket
            oldUnix = unixSocket
            socket = null
            unixSocket = null
            outStream = null
            if (clearFramebuffer) {
                fbBounds = FramebufferBounds(0, 0)
                latestNativeBitmapRef.set(null)
                _framebuffer.value = null
            }
            _currentFps.value = 0
            extendedDesktopSizeSupported = false
            _connectionState.value = VncConnectionState.Disconnected
        }
        if (oldTcp != null || oldUnix != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { oldTcp?.close() }
                runCatching { oldUnix?.close() }
            }
        }
    }

    private fun skipFully(input: DataInputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(4096)
        while (remaining > 0L) {
            val chunk = remaining.coerceAtMost(discard.size.toLong()).toInt()
            input.readFully(discard, 0, chunk)
            remaining -= chunk
        }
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
        fun isLocalIpcEndpoint(host: String, unixSocketPath: String?): Boolean {
            if (!unixSocketPath.isNullOrBlank()) return true
            val normalized = host.trim().lowercase()
            return normalized == "127.0.0.1" ||
                normalized == "localhost" ||
                normalized == "::1" ||
                normalized == "[::1]"
        }

        const val ENCODING_RAW = 0
        const val ENCODING_COPY_RECT = 1
        const val ENCODING_ZLIB = 6
        const val ENCODING_TIGHT = 7
        const val ENCODING_ZRLE = 16
        const val ENCODING_DESKTOPSIZE = -223
        const val ENCODING_LAST_RECT = -224
        const val ENCODING_EXTENDED_DESKTOP_SIZE = -308

        private fun logVncInfo(msg: String) {
            runCatching { android.util.Log.i("SNAPVM-VNC", msg) }
        }

        private fun hasNonBlackSample(
            useRgb565: Boolean,
            rgb565Bytes: ByteArray,
            argb32Pixels: IntArray
        ): Boolean {
            if (useRgb565) {
                val len = rgb565Bytes.size
                if (len < 2) return false
                val step = maxOf(2, (len / 2048) and 1.inv())
                var i = 0
                while (i + 1 < len) {
                    if (rgb565Bytes[i].toInt() != 0 || rgb565Bytes[i + 1].toInt() != 0) return true
                    i += step
                }
                return false
            }
            val len = argb32Pixels.size
            if (len == 0) return false
            val step = maxOf(1, len / 1024)
            var i = 0
            while (i < len) {
                if ((argb32Pixels[i] and 0x00FFFFFF) != 0) return true
                i += step
            }
            return false
        }

        private fun copyRgb565ToBitmap(
            rgb565Bytes: ByteArray,
            rgb565Buffer: ByteBuffer,
            targetBmp: Bitmap,
            width: Int,
            height: Int
        ) {
            val expectedRowBytes = width * 2
            val bmpRowBytes = targetBmp.rowBytes
            if (bmpRowBytes == expectedRowBytes && rgb565Bytes.size == expectedRowBytes * height) {
                rgb565Buffer.rewind()
                targetBmp.copyPixelsFromBuffer(rgb565Buffer)
                return
            }
            val padded = ByteArray(bmpRowBytes * height)
            val copyBytes = minOf(expectedRowBytes, bmpRowBytes)
            for (row in 0 until height) {
                val srcOff = row * expectedRowBytes
                if (srcOff + copyBytes <= rgb565Bytes.size) {
                    System.arraycopy(rgb565Bytes, srcOff, padded, row * bmpRowBytes, copyBytes)
                }
            }
            targetBmp.copyPixelsFromBuffer(ByteBuffer.wrap(padded))
        }

        fun choosePreferredEncodings(
            useRgb565: Boolean,
            isLocalIpc: Boolean,
            enableExtendedDesktopSize: Boolean = false
        ): IntArray {
            val base = when {
                useRgb565 && !enableExtendedDesktopSize ->
                    intArrayOf(ENCODING_COPY_RECT, ENCODING_RAW, ENCODING_DESKTOPSIZE, ENCODING_LAST_RECT)
                useRgb565 && isLocalIpc ->
                    intArrayOf(ENCODING_COPY_RECT, ENCODING_ZRLE, ENCODING_TIGHT, ENCODING_RAW, ENCODING_DESKTOPSIZE, ENCODING_LAST_RECT)
                useRgb565 ->
                    intArrayOf(ENCODING_COPY_RECT, ENCODING_ZRLE, ENCODING_TIGHT, ENCODING_RAW, ENCODING_DESKTOPSIZE, ENCODING_LAST_RECT)
                isLocalIpc ->
                    intArrayOf(ENCODING_COPY_RECT, ENCODING_RAW, ENCODING_ZRLE, ENCODING_TIGHT, ENCODING_ZLIB, ENCODING_DESKTOPSIZE, ENCODING_LAST_RECT)
                else ->
                    intArrayOf(ENCODING_COPY_RECT, ENCODING_ZLIB, ENCODING_TIGHT, ENCODING_ZRLE, ENCODING_RAW, ENCODING_DESKTOPSIZE, ENCODING_LAST_RECT)
            }
            return if (enableExtendedDesktopSize) base + ENCODING_EXTENDED_DESKTOP_SIZE else base
        }

        private fun inflateZrleChunk(
            inflater: Inflater,
            compressed: ByteArray,
            compLen: Int,
            rw: Int,
            rh: Int,
            useRgb565: Boolean
        ): ByteArray {
            val bpp = if (useRgb565) 2 else 3
            val maxOut = (rw.toLong() * rh.toLong() * bpp.toLong() + 8192L)
                .coerceIn(4096L, 64L * 1024L * 1024L).toInt()
            val out = java.io.ByteArrayOutputStream(minOf(maxOut, 65536))
            val tmp = ByteArray(16384)
            inflater.setInput(compressed, 0, compLen)
            while (!inflater.needsInput() && out.size() < maxOut) {
                val n = inflater.inflate(tmp)
                if (n <= 0) break
                out.write(tmp, 0, n)
            }
            return out.toByteArray()
        }

        internal fun decodeZrleTilesIntoFramebuffer(
            src: ByteArray,
            rx: Int,
            ry: Int,
            rw: Int,
            rh: Int,
            fbWidth: Int,
            fbHeight: Int,
            useRgb565: Boolean,
            rgb565Bytes: ByteArray,
            argb32Pixels: IntArray
        ) {
            val cpixelLen = if (useRgb565) 2 else 3
            var pos = 0
            fun readCpixel(): Int {
                if (pos + cpixelLen > src.size) return 0
                return if (useRgb565) {
                    val lo = src[pos].toInt() and 0xFF
                    val hi = src[pos + 1].toInt() and 0xFF
                    pos += 2
                    (hi shl 8) or lo
                } else {
                    val b = src[pos].toInt() and 0xFF
                    val g = src[pos + 1].toInt() and 0xFF
                    val r = src[pos + 2].toInt() and 0xFF
                    pos += 3
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            fun putPixel(gx: Int, gy: Int, px: Int) {
                if (gx !in 0 until fbWidth || gy !in 0 until fbHeight) return
                if (useRgb565) {
                    val off = (gy * fbWidth + gx) * 2
                    if (off + 1 < rgb565Bytes.size) {
                        rgb565Bytes[off] = (px and 0xFF).toByte()
                        rgb565Bytes[off + 1] = ((px ushr 8) and 0xFF).toByte()
                    }
                } else {
                    val off = gy * fbWidth + gx
                    if (off < argb32Pixels.size) argb32Pixels[off] = px
                }
            }

            var ty = 0
            while (ty < rh && pos < src.size) {
                val th = minOf(64, rh - ty)
                var tx = 0
                while (tx < rw && pos < src.size) {
                    val tw = minOf(64, rw - tx)
                    val subencoding = src[pos++].toInt() and 0xFF
                    val isRle = (subencoding and 0x80) != 0
                    val paletteSize = subencoding and 0x7F
                    when {
                        !isRle && paletteSize == 0 -> { // Raw tile
                            for (py in 0 until th) {
                                for (px in 0 until tw) putPixel(rx + tx + px, ry + ty + py, readCpixel())
                            }
                        }
                        !isRle && paletteSize == 1 -> { // Solid tile
                            val solid = readCpixel()
                            for (py in 0 until th) {
                                for (px in 0 until tw) putPixel(rx + tx + px, ry + ty + py, solid)
                            }
                        }
                        !isRle && paletteSize in 2..16 -> { // Packed palette tile
                            val palette = IntArray(paletteSize) { readCpixel() }
                            val bitsPerPixel = when {
                                paletteSize <= 2 -> 1
                                paletteSize <= 4 -> 2
                                else -> 4
                            }
                            val mask = (1 shl bitsPerPixel) - 1
                            for (py in 0 until th) {
                                var bitBuf = 0
                                var bitsLeft = 0
                                for (px in 0 until tw) {
                                    if (bitsLeft == 0) {
                                        bitBuf = if (pos < src.size) src[pos++].toInt() and 0xFF else 0
                                        bitsLeft = 8
                                    }
                                    bitsLeft -= bitsPerPixel
                                    val idx = (bitBuf ushr bitsLeft) and mask
                                    putPixel(rx + tx + px, ry + ty + py, palette.getOrElse(idx) { 0 })
                                }
                            }
                        }
                        isRle && paletteSize == 0 -> { // Plain RLE
                            var py = 0
                            var px = 0
                            while (py < th && pos < src.size) {
                                val color = readCpixel()
                                var run = 1
                                while (pos < src.size) {
                                    val b = src[pos++].toInt() and 0xFF
                                    run += b
                                    if (b != 255) break
                                }
                                repeat(run) {
                                    if (py < th) {
                                        putPixel(rx + tx + px, ry + ty + py, color)
                                        if (++px >= tw) { px = 0; py++ }
                                    }
                                }
                            }
                        }
                        isRle && paletteSize in 2..127 -> { // Palette RLE
                            val palette = IntArray(paletteSize) { readCpixel() }
                            var py = 0
                            var px = 0
                            while (py < th && pos < src.size) {
                                val idxByte = src[pos++].toInt() and 0xFF
                                val color = palette.getOrElse(idxByte and 0x7F) { 0 }
                                var run = 1
                                if ((idxByte and 0x80) != 0) {
                                    while (pos < src.size) {
                                        val b = src[pos++].toInt() and 0xFF
                                        run += b
                                        if (b != 255) break
                                    }
                                }
                                repeat(run) {
                                    if (py < th) {
                                        putPixel(rx + tx + px, ry + ty + py, color)
                                        if (++px >= tw) { px = 0; py++ }
                                    }
                                }
                            }
                        }
                    }
                    tx += 64
                }
                ty += 64
            }
        }

        private fun readTightCompactLength(input: DataInputStream): Int {
            var len = 0
            var shift = 0
            for (i in 0 until 3) {
                val b = input.readUnsignedByte()
                len = len or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            return len.coerceIn(0, 32 * 1024 * 1024)
        }

        private fun decodeTightRect(
            input: DataInputStream,
            rx: Int, ry: Int, rw: Int, rh: Int,
            fbWidth: Int, fbHeight: Int,
            useRgb565: Boolean,
            rgb565Bytes: ByteArray,
            argb32Pixels: IntArray,
            tightInflaters: Array<Inflater>
        ) {
            val ctrl = input.readUnsignedByte()
            for (streamBit in 0 until 4) {
                if ((ctrl and (1 shl streamBit)) != 0) {
                    tightInflaters[streamBit].reset()
                }
            }
            val mode = (ctrl ushr 4) and 0x0F
            when {
                mode == 0x08 -> { // Fill compression (3-byte RGB TPIXEL)
                    val r = input.readUnsignedByte()
                    val g = input.readUnsignedByte()
                    val b = input.readUnsignedByte()
                    val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    val rgb565 = ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or (b ushr 3)
                    for (row in 0 until rh) {
                        val dy = ry + row
                        if (dy !in 0 until fbHeight) continue
                        for (col in 0 until rw) {
                            val dx = rx + col
                            if (dx !in 0 until fbWidth) continue
                            if (useRgb565) {
                                val off = (dy * fbWidth + dx) * 2
                                rgb565Bytes[off] = (rgb565 and 0xFF).toByte()
                                rgb565Bytes[off + 1] = ((rgb565 ushr 8) and 0xFF).toByte()
                            } else {
                                argb32Pixels[dy * fbWidth + dx] = argb
                            }
                        }
                    }
                }
                mode == 0x09 -> { // JPEG compression
                    val jpegLen = readTightCompactLength(input)
                    val jpegBytes = ByteArray(jpegLen)
                    input.readFully(jpegBytes)
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(jpegBytes, 0, jpegLen) ?: return
                    try {
                        val rowPx = IntArray(minOf(rw, bmp.width))
                        for (row in 0 until minOf(rh, bmp.height)) {
                            val dy = ry + row
                            if (dy !in 0 until fbHeight) continue
                            bmp.getPixels(rowPx, 0, rowPx.size, 0, row, rowPx.size, 1)
                            for (col in rowPx.indices) {
                                val dx = rx + col
                                if (dx !in 0 until fbWidth) continue
                                val c = rowPx[col]
                                if (useRgb565) {
                                    val r = (c ushr 16) and 0xFF
                                    val g = (c ushr 8) and 0xFF
                                    val b = c and 0xFF
                                    val p = ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or (b ushr 3)
                                    val off = (dy * fbWidth + dx) * 2
                                    rgb565Bytes[off] = (p and 0xFF).toByte()
                                    rgb565Bytes[off + 1] = ((p ushr 8) and 0xFF).toByte()
                                } else {
                                    argb32Pixels[dy * fbWidth + dx] = c
                                }
                            }
                        }
                    } finally {
                        bmp.recycle()
                    }
                }
                else -> { // Basic compression (copy/palette/gradient filter, raw or zlib-compressed)
                    val filterId = if ((ctrl and 0x40) != 0) input.readUnsignedByte() else 0
                    val palette = if (filterId == 1) {
                        val count = input.readUnsignedByte() + 1
                        IntArray(count) {
                            val r = input.readUnsignedByte()
                            val g = input.readUnsignedByte()
                            val b = input.readUnsignedByte()
                            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    } else null
                    val rawSize = if (palette != null && palette.size == 2) {
                        ((rw + 7) / 8) * rh
                    } else if (palette != null) {
                        rw * rh
                    } else {
                        rw * rh * 3
                    }
                    val pixelsRaw = if (rawSize < 12) {
                        ByteArray(rawSize).also { input.readFully(it) }
                    } else {
                        val compLen = readTightCompactLength(input)
                        val comp = ByteArray(compLen)
                        input.readFully(comp)
                        val inf = tightInflaters[(ctrl ushr 4) and 0x03]
                        inf.setInput(comp)
                        val out = ByteArray(rawSize)
                        var got = 0
                        while (got < rawSize && !inf.needsInput()) {
                            val n = inf.inflate(out, got, rawSize - got)
                            if (n <= 0) break
                            got += n
                        }
                        out
                    }
                    for (row in 0 until rh) {
                        val dy = ry + row
                        if (dy !in 0 until fbHeight) continue
                        for (col in 0 until rw) {
                            val dx = rx + col
                            if (dx !in 0 until fbWidth) continue
                            val argb = when {
                                palette != null && palette.size == 2 -> {
                                    val byteIdx = row * ((rw + 7) / 8) + (col ushr 3)
                                    val bit = 7 - (col and 7)
                                    val pIdx = (pixelsRaw.getOrElse(byteIdx) { 0 }.toInt() ushr bit) and 1
                                    palette[pIdx]
                                }
                                palette != null -> {
                                    val pIdx = pixelsRaw.getOrElse(row * rw + col) { 0 }.toInt() and 0xFF
                                    palette.getOrElse(pIdx) { 0 }
                                }
                                else -> {
                                    val o = (row * rw + col) * 3
                                    val r = pixelsRaw.getOrElse(o) { 0 }.toInt() and 0xFF
                                    val g = pixelsRaw.getOrElse(o + 1) { 0 }.toInt() and 0xFF
                                    val b = pixelsRaw.getOrElse(o + 2) { 0 }.toInt() and 0xFF
                                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                                }
                            }
                            if (useRgb565) {
                                val r = (argb ushr 16) and 0xFF
                                val g = (argb ushr 8) and 0xFF
                                val b = argb and 0xFF
                                val p = ((r and 0xF8) shl 8) or ((g and 0xFC) shl 3) or (b ushr 3)
                                val off = (dy * fbWidth + dx) * 2
                                if (off + 1 < rgb565Bytes.size) {
                                    rgb565Bytes[off] = (p and 0xFF).toByte()
                                    rgb565Bytes[off + 1] = ((p ushr 8) and 0xFF).toByte()
                                }
                            } else {
                                val pOff = dy * fbWidth + dx
                                if (pOff < argb32Pixels.size) argb32Pixels[pOff] = argb
                            }
                        }
                    }
                }
            }
        }

        /**
         * Encodes a standard 24-byte RFB SetDesktopSize (msg type 251) request for a single screen.
         */
        fun buildSetDesktopSizePacket(
            width: Int,
            height: Int,
            screenId: Int = 0,
            screenFlags: Int = 0
        ): ByteArray {
            val w = width.coerceIn(64, 4096)
            val h = height.coerceIn(64, 4096)
            val buf = ByteBuffer.allocate(24)
            buf.put(251.toByte()) // Message Type 251: SetDesktopSize
            buf.put(0.toByte())   // padding
            buf.putShort(w.toShort())
            buf.putShort(h.toShort())
            buf.put(1.toByte())   // number-of-screens
            buf.put(0.toByte())   // padding
            buf.putInt(screenId)
            buf.putShort(0)       // x-position
            buf.putShort(0)       // y-position
            buf.putShort(w.toShort())
            buf.putShort(h.toShort())
            buf.putInt(screenFlags)
            return buf.array()
        }

        /**
         * Pure-Kotlin pointer coordinate clamping across dynamic VNC framebuffer resizes
         * and orientation changes. When [fbWidth] or [fbHeight] is `<= 0` (before ServerInit),
         * coordinates clamp cleanly into `[0, 4095]`.
         */
        fun clampPointerCoordinates(
            x: Int,
            y: Int,
            fbWidth: Int,
            fbHeight: Int
        ): Pair<Int, Int> {
            val maxX = if (fbWidth > 0) (fbWidth - 1).coerceAtLeast(0) else 4095
            val maxY = if (fbHeight > 0) (fbHeight - 1).coerceAtLeast(0) else 4095
            return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
        }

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
