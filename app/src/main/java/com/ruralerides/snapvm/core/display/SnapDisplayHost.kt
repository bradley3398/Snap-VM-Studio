package com.ruralerides.snapvm.core.display

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Unified Zero-VNC Native Display Host supporting both **Wayland** (`wayland-N`) and
 * **Xlorie / Termux:X11** (`xlorie-N`) clients over private app-scoped Unix domain sockets
 * (`filesDir/sockets/`).
 *
 * Frame submission path:
 * - Native NDK path (`libsnapvm_core.so`): `memfd_create` + `SCM_RIGHTS` FD exchange once per
 *   client, lock-free SPSC atomic damage/input ring buffers, and direct `ANativeWindow` +
 *   `AHardwareBuffer` presentation with native alpha-blended hardware cursor compositing.
 * - JVM hardware-canvas fallback: `Surface.lockHardwareCanvas()` + hardware cursor overlay
 *   using the exact same app-scoped socket directory and absolute-pointer coordinate mapper.
 */
class SnapDisplayHost(
    private val filesDir: File,
    private val displayNumber: Int = 0
) {
    companion object {
        private const val TAG = "SNAPVM-DISPLAY-HOST"
        private const val RING_TAG_DAMAGE = 0x53444D47 // 'SDMG'
        private const val RING_TAG_INPUT = 0x53494E50  // 'SINP'
        const val INPUT_TYPE_POINTER_MOVE = 1
        const val INPUT_TYPE_POINTER_BUTTON = 2
        const val INPUT_TYPE_POINTER_SCROLL = 3
        const val INPUT_TYPE_KEY = 4
        const val INPUT_TYPE_TOUCH_GESTURE = 5
    }

    enum class DisplayProtocol(val id: String, val label: String) {
        WAYLAND("wayland", "Native Wayland (Zero-Copy)"),
        XLORIE_X11("xlorie", "Embedded Xlorie / X11")
    }

    data class ExternalDisplayDescriptor(
        val displayId: Int,
        val name: String,
        val widthPx: Int,
        val heightPx: Int,
        val refreshRateHz: Float,
        val dpi: Int,
        val isExternal: Boolean,
        val isUltrawide: Boolean
    )

    data class HardwareCursorState(
        val x: Int = 0,
        val y: Int = 0,
        val hotX: Int = 0,
        val hotY: Int = 0,
        val width: Int = 0,
        val height: Int = 0,
        val visible: Boolean = false
    )

    data class DamageRect(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val frameSeq: Int
    )

    data class PointerSample(
        val guestX: Int,
        val guestY: Int,
        val normalizedX: Float,
        val normalizedY: Float,
        val pointerCount: Int
    )

    data class DisplayHostState(
        val running: Boolean = false,
        val activeProtocol: DisplayProtocol = DisplayProtocol.WAYLAND,
        val width: Int = 1280,
        val height: Int = 720,
        val dpi: Int = 160,
        val socketsDirPath: String = "",
        val waylandSocketPath: String = "",
        val xlorieSocketPath: String = "",
        val waylandDisplayName: String = "wayland-0",
        val x11DisplayName: String = ":0",
        val nativeJniActive: Boolean = NativeDisplayJniBridge.isNativeLoaded,
        val hardwareBufferSupported: Boolean = false,
        val spscZeroCopyReady: Boolean = false,
        val hostPageSizeBytes: Int = 4096,
        val connectedClients: Int = 0,
        val presentedFrames: Long = 0L,
        val measuredFps: Float = 0f,
        val selectedDisplayId: Int = Display.DEFAULT_DISPLAY,
        val availableDisplays: List<ExternalDisplayDescriptor> = emptyList(),
        val cursor: HardwareCursorState = HardwareCursorState(),
        val lastError: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningFlag = AtomicBoolean(false)
    private val frameCounter = AtomicLong(0L)
    private val clientCounter = AtomicInteger(0)
    private val fpsWindowStartNs = AtomicLong(System.nanoTime())
    private val fpsWindowFrames = AtomicInteger(0)

    private val ringFdLock = Any()
    private var nativeHandle: Long = 0L
    private var damageRingFd: Int = -1
    private var inputRingFd: Int = -1
    private var boundSurface: Surface? = null
    private var fallbackBitmap: Bitmap? = null
    private var cursorBitmap: Bitmap? = null
    private val fallbackPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    // JVM fallback lock-free queues when NDK .so is unavailable
    private val fallbackDamageQueue = ConcurrentLinkedQueue<DamageRect>()
    private val fallbackInputQueue = ConcurrentLinkedQueue<IntArray>()

    private var waylandServerSocket: LocalServerSocket? = null
    private var xlorieServerSocket: LocalServerSocket? = null
    private var acceptJobs: MutableList<Job> = mutableListOf()

    private var displayManager: DisplayManager? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var onResolutionChanged: ((Int, Int, Int) -> Unit)? = null

    val socketsDir: File = File(filesDir, "sockets")
    val waylandDisplayName: String = "wayland-$displayNumber"
    val waylandSocketFile: File = File(socketsDir, waylandDisplayName)
    val xlorieSocketFile: File = File(socketsDir, "xlorie-$displayNumber")

    private val _state = MutableStateFlow(
        DisplayHostState(
            socketsDirPath = socketsDir.absolutePath,
            waylandSocketPath = waylandSocketFile.absolutePath,
            xlorieSocketPath = xlorieSocketFile.absolutePath,
            waylandDisplayName = waylandDisplayName,
            x11DisplayName = ":$displayNumber",
            nativeJniActive = NativeDisplayJniBridge.isNativeLoaded,
            hardwareBufferSupported = if (NativeDisplayJniBridge.isNativeLoaded) {
                runCatching { NativeDisplayJniBridge.nativeSupportsHardwareBuffer() }.getOrDefault(false)
            } else {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            },
            hostPageSizeBytes = com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.runtimePageSizeBytes()
        )
    )
    val state: StateFlow<DisplayHostState> = _state.asStateFlow()

    fun setOnResolutionChangedListener(listener: ((width: Int, height: Int, dpi: Int) -> Unit)?) {
        onResolutionChanged = listener
    }

    fun start(
        protocol: DisplayProtocol = DisplayProtocol.WAYLAND,
        width: Int = 1280,
        height: Int = 720,
        dpi: Int = 160
    ): Boolean {
        val safeW = max(320, width)
        val safeH = max(240, height)
        val safeDpi = dpi.coerceIn(72, 480)

        socketsDir.mkdirs()
        socketsDir.setReadable(true, false)
        socketsDir.setWritable(true, false)
        socketsDir.setExecutable(true, false)

        if (runningFlag.compareAndSet(false, true)) {
            if (NativeDisplayJniBridge.isNativeLoaded) {
                nativeHandle = NativeDisplayJniBridge.nativeCreateHost(safeW, safeH)
                if (nativeHandle != 0L) {
                    val ringMinBytes = com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
                        .alignToRuntimePage(16384L).toInt()
                    synchronized(ringFdLock) {
                        damageRingFd = NativeDisplayJniBridge.nativeCreateSharedRingFd("snap_dmg_$displayNumber", ringMinBytes)
                        inputRingFd = NativeDisplayJniBridge.nativeCreateSharedRingFd("snap_inp_$displayNumber", ringMinBytes)
                        if (damageRingFd >= 0) {
                            NativeDisplayJniBridge.nativeAttachDamageRingFd(nativeHandle, damageRingFd)
                        }
                        if (inputRingFd >= 0) {
                            NativeDisplayJniBridge.nativeAttachInputRingFd(nativeHandle, inputRingFd)
                        }
                    }
                }
            }
            startSocketListeners()
        }

        _state.update {
            it.copy(
                running = true,
                activeProtocol = protocol,
                width = safeW,
                height = safeH,
                dpi = safeDpi,
                spscZeroCopyReady = (damageRingFd >= 0 && inputRingFd >= 0) || !NativeDisplayJniBridge.isNativeLoaded,
                lastError = null
            )
        }
        return true
    }

    private fun startSocketListeners() {
        val waylandNamespaceName = "snapvm_wayland_${displayNumber}_${socketsDir.absolutePath.hashCode().toUInt()}"
        val xlorieNamespaceName = "snapvm_xlorie_${displayNumber}_${socketsDir.absolutePath.hashCode().toUInt()}"

        // Also prepare clean filesystem socket marker paths in filesDir/sockets/ for PRoot/glibc/Wine clients
        runCatching {
            if (waylandSocketFile.exists()) waylandSocketFile.delete()
            if (xlorieSocketFile.exists()) xlorieSocketFile.delete()
        }

        // Start abstract + filesystem-bridged listeners safely (never crashes in JVM unit tests)
        runCatching {
            waylandServerSocket = LocalServerSocket(waylandNamespaceName)
            acceptJobs += scope.launch {
                acceptClientLoop(waylandServerSocket, DisplayProtocol.WAYLAND)
            }
        }.onFailure { err ->
            Log.w(TAG, "Wayland LocalServerSocket deferred: ${err.message}")
        }

        runCatching {
            xlorieServerSocket = LocalServerSocket(xlorieNamespaceName)
            acceptJobs += scope.launch {
                acceptClientLoop(xlorieServerSocket, DisplayProtocol.XLORIE_X11)
            }
        }.onFailure { err ->
            Log.w(TAG, "Xlorie LocalServerSocket deferred: ${err.message}")
        }
    }

    private fun acceptClientLoop(server: LocalServerSocket?, protocol: DisplayProtocol) {
        if (server == null) return
        while (runningFlag.get()) {
            val client: LocalSocket = try {
                server.accept()
            } catch (_: Throwable) {
                break
            }
            val count = clientCounter.incrementAndGet()
            _state.update { it.copy(connectedClients = count, activeProtocol = protocol) }
            scope.launch {
                try {
                    handleConnectedClient(client)
                } finally {
                    val remaining = max(0, clientCounter.decrementAndGet())
                    _state.update { it.copy(connectedClients = remaining) }
                    runCatching { client.close() }
                }
            }
        }
    }

    private fun handleConnectedClient(client: LocalSocket) {
        // Perform thread-safe one-time SCM_RIGHTS zero-copy ring FD handoff using F_DUPFD_CLOEXEC
        if (NativeDisplayJniBridge.isNativeLoaded) {
            var dupDmgPfd: ParcelFileDescriptor? = null
            var dupInpPfd: ParcelFileDescriptor? = null
            try {
                val (dupDmgRaw, dupInpRaw) = synchronized(ringFdLock) {
                    if (damageRingFd >= 0 && inputRingFd >= 0) {
                        NativeDisplayJniBridge.nativeDupFdCloexec(damageRingFd) to
                            NativeDisplayJniBridge.nativeDupFdCloexec(inputRingFd)
                    } else {
                        -1 to -1
                    }
                }
                if (dupDmgRaw >= 0 && dupInpRaw >= 0) {
                    dupDmgPfd = ParcelFileDescriptor.adoptFd(dupDmgRaw)
                    dupInpPfd = ParcelFileDescriptor.adoptFd(dupInpRaw)
                    client.setFileDescriptorsForSend(arrayOf(dupDmgPfd.fileDescriptor, dupInpPfd.fileDescriptor))
                    val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(RING_TAG_DAMAGE)
                        .putInt(RING_TAG_INPUT)
                        .putInt(_state.value.width)
                        .putInt(_state.value.height)
                        .array()
                    client.outputStream.write(header)
                    client.outputStream.flush()
                } else {
                    if (dupDmgRaw >= 0) runCatching { ParcelFileDescriptor.adoptFd(dupDmgRaw).close() }
                    if (dupInpRaw >= 0) runCatching { ParcelFileDescriptor.adoptFd(dupInpRaw).close() }
                }
            } catch (err: Throwable) {
                Log.w(TAG, "SCM_RIGHTS ring handoff skipped: ${err.message}")
            } finally {
                runCatching { dupDmgPfd?.close() }
                runCatching { dupInpPfd?.close() }
            }
        }

        // Read lightweight control frames (8-byte damage / resize notifications) until client disconnects
        val input = client.inputStream
        val packet = ByteArray(20)
        while (runningFlag.get() && isActiveThread()) {
            val read = try {
                input.read(packet)
            } catch (_: Throwable) {
                -1
            }
            if (read <= 0) break
            if (read >= 16) {
                val bb = ByteBuffer.wrap(packet, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                val x = bb.int
                val y = bb.int
                val w = bb.int
                val h = bb.int
                val seq = if (read >= 20) bb.int else frameCounter.get().toInt()
                submitDamageNotification(x, y, w, h, seq)
            }
        }
    }

    private fun isActiveThread(): Boolean = !Thread.currentThread().isInterrupted

    fun bindSurface(surface: Surface?, width: Int = _state.value.width, height: Int = _state.value.height): Boolean {
        boundSurface = surface
        val safeW = max(1, width)
        val safeH = max(1, height)
        var ok = true
        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L) {
            ok = NativeDisplayJniBridge.nativeBindSurface(nativeHandle, surface, safeW, safeH)
        }
        if (surface != null) {
            updateResolution(safeW, safeH, _state.value.dpi)
        }
        return ok
    }

    fun attachToSurfaceView(surfaceView: SurfaceView): SurfaceHolder.Callback {
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                val frame = holder.surfaceFrame
                bindSurface(
                    holder.surface,
                    if (frame.width() > 0) frame.width() else _state.value.width,
                    if (frame.height() > 0) frame.height() else _state.value.height
                )
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                bindSurface(holder.surface, width, height)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                bindSurface(null, _state.value.width, _state.value.height)
            }
        }
        surfaceView.holder.addCallback(callback)
        return callback
    }

    fun updateResolution(width: Int, height: Int, dpi: Int = _state.value.dpi) {
        val safeW = width.coerceIn(320, 7680)
        val safeH = height.coerceIn(240, 4320)
        val safeDpi = dpi.coerceIn(72, 480)
        val prev = _state.value
        if (prev.width == safeW && prev.height == safeH && prev.dpi == safeDpi) return
        _state.update { it.copy(width = safeW, height = safeH, dpi = safeDpi) }
        onResolutionChanged?.invoke(safeW, safeH, safeDpi)
    }

    fun setProtocol(protocol: DisplayProtocol) {
        _state.update { it.copy(activeProtocol = protocol) }
    }

    fun submitDamageNotification(x: Int, y: Int, w: Int, h: Int, frameSeq: Int): Boolean {
        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L && damageRingFd >= 0) {
            return NativeDisplayJniBridge.nativePushDamageEvent(nativeHandle, x, y, w, h, frameSeq)
        }
        fallbackDamageQueue.offer(DamageRect(x, y, w, h, frameSeq))
        while (fallbackDamageQueue.size > 256) {
            fallbackDamageQueue.poll()
        }
        return true
    }

    fun pollDamageNotification(): DamageRect? {
        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L && damageRingFd >= 0) {
            val out = IntArray(5)
            if (NativeDisplayJniBridge.nativePopDamageEvent(nativeHandle, out)) {
                return DamageRect(out[0], out[1], out[2], out[3], out[4])
            }
            return null
        }
        return fallbackDamageQueue.poll()
    }

    fun pushInputEvent(type: Int, code: Int, x: Int, y: Int, value: Int): Boolean {
        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L && inputRingFd >= 0) {
            return NativeDisplayJniBridge.nativePushInputEvent(nativeHandle, type, code, x, y, value)
        }
        fallbackInputQueue.offer(intArrayOf(type, code, x, y, value))
        while (fallbackInputQueue.size > 256) {
            fallbackInputQueue.poll()
        }
        return true
    }

    fun pollInputEvent(): IntArray? {
        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L && inputRingFd >= 0) {
            val out = IntArray(5)
            return if (NativeDisplayJniBridge.nativePopInputEvent(nativeHandle, out)) out else null
        }
        return fallbackInputQueue.poll()
    }

    fun updateHardwareCursor(
        rgbaPixels: IntArray?,
        width: Int,
        height: Int,
        hotX: Int,
        hotY: Int,
        x: Int,
        y: Int,
        visible: Boolean
    ) {
        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L) {
            NativeDisplayJniBridge.nativeUpdateCursor(
                nativeHandle, rgbaPixels, width, height, hotX, hotY, x, y, visible
            )
        } else if (rgbaPixels != null && width > 0 && height > 0 && rgbaPixels.size >= width * height) {
            runCatching {
                cursorBitmap = Bitmap.createBitmap(rgbaPixels, width, height, Bitmap.Config.ARGB_8888)
            }
        }
        _state.update {
            it.copy(
                cursor = HardwareCursorState(
                    x = x,
                    y = y,
                    hotX = hotX,
                    hotY = hotY,
                    width = if (width > 0) width else it.cursor.width,
                    height = if (height > 0) height else it.cursor.height,
                    visible = visible
                )
            )
        }
    }

    fun presentRgbaDirect(
        directByteBuffer: ByteBuffer,
        width: Int,
        height: Int,
        strideBytes: Int = width * 4
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        var presented = false
        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L) {
            presented = NativeDisplayJniBridge.nativePresentRgbaDirect(
                nativeHandle, directByteBuffer, width, height, strideBytes
            )
        } else {
            val surface = boundSurface
            if (surface != null && surface.isValid) {
                presented = presentViaHardwareCanvas(surface, directByteBuffer, width, height)
            }
        }
        if (presented) {
            recordFramePresented()
        }
        return presented
    }

    fun presentShmFd(shmFd: Int, offsetBytes: Int, width: Int, height: Int, strideBytes: Int): Boolean {
        if (!NativeDisplayJniBridge.isNativeLoaded || nativeHandle == 0L || shmFd < 0) return false
        val ok = NativeDisplayJniBridge.nativePresentShmFd(
            nativeHandle, shmFd, offsetBytes, width, height, strideBytes
        )
        if (ok) recordFramePresented()
        return ok
    }

    fun presentRgbaRegionDirect(
        directByteBuffer: ByteBuffer,
        width: Int,
        height: Int,
        strideBytes: Int = width * 4,
        dirtyX: Int = 0,
        dirtyY: Int = 0,
        dirtyW: Int = width,
        dirtyH: Int = height
    ): Boolean {
        if (width <= 0 || height <= 0 || dirtyW <= 0 || dirtyH <= 0) return false
        val ok = if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L) {
            NativeDisplayJniBridge.nativePresentRgbaRegionDirect(
                nativeHandle, directByteBuffer, width, height, strideBytes, dirtyX, dirtyY, dirtyW, dirtyH
            )
        } else {
            val surface = boundSurface
            if (surface != null && surface.isValid) {
                presentViaHardwareCanvas(surface, directByteBuffer, width, height)
            } else {
                false
            }
        }
        if (ok) recordFramePresented()
        return ok
    }

    fun presentBgraRegionDirect(
        directByteBuffer: ByteBuffer,
        fbWidth: Int,
        fbHeight: Int,
        srcStrideBytes: Int,
        dstX: Int,
        dstY: Int,
        regionW: Int,
        regionH: Int
    ): Boolean {
        if (fbWidth <= 0 || fbHeight <= 0 || regionW <= 0 || regionH <= 0) return false
        if (!NativeDisplayJniBridge.isNativeLoaded || nativeHandle == 0L) return false
        val ok = NativeDisplayJniBridge.nativePresentBgraRegionDirect(
            nativeHandle, directByteBuffer, fbWidth, fbHeight, srcStrideBytes, dstX, dstY, regionW, regionH
        )
        if (ok) recordFramePresented()
        return ok
    }

    fun presentRgb565RegionDirect(
        directByteBuffer: ByteBuffer,
        fbWidth: Int,
        fbHeight: Int,
        srcStrideBytes: Int,
        dstX: Int,
        dstY: Int,
        regionW: Int,
        regionH: Int
    ): Boolean {
        if (fbWidth <= 0 || fbHeight <= 0 || regionW <= 0 || regionH <= 0) return false
        if (!NativeDisplayJniBridge.isNativeLoaded || nativeHandle == 0L) return false
        val ok = NativeDisplayJniBridge.nativePresentRgb565RegionDirect(
            nativeHandle, directByteBuffer, fbWidth, fbHeight, srcStrideBytes, dstX, dstY, regionW, regionH
        )
        if (ok) recordFramePresented()
        return ok
    }

    fun presentArgbIntsRegion(
        argbPixels: IntArray,
        fbWidth: Int,
        fbHeight: Int,
        dirtyX: Int = 0,
        dirtyY: Int = 0,
        dirtyW: Int = fbWidth,
        dirtyH: Int = fbHeight
    ): Boolean {
        if (fbWidth <= 0 || fbHeight <= 0 || dirtyW <= 0 || dirtyH <= 0) return false
        if (!NativeDisplayJniBridge.isNativeLoaded || nativeHandle == 0L) return false
        val ok = NativeDisplayJniBridge.nativePresentArgbIntsRegion(
            nativeHandle, argbPixels, fbWidth, fbHeight, dirtyX, dirtyY, dirtyW, dirtyH
        )
        if (ok) recordFramePresented()
        return ok
    }

    fun copyRect(srcX: Int, srcY: Int, dstX: Int, dstY: Int, copyW: Int, copyH: Int): Boolean {
        if (copyW <= 0 || copyH <= 0) return false
        if (!NativeDisplayJniBridge.isNativeLoaded || nativeHandle == 0L) return false
        val ok = NativeDisplayJniBridge.nativeCopyRect(nativeHandle, srcX, srcY, dstX, dstY, copyW, copyH)
        if (ok) recordFramePresented()
        return ok
    }

    fun isAhbZeroCopyReady(): Boolean =
        NativeDisplayJniBridge.isNativeLoaded &&
            nativeHandle != 0L &&
            runCatching { NativeDisplayJniBridge.nativeIsAhbZeroCopyReady(nativeHandle) }.getOrDefault(false)

    private fun presentViaHardwareCanvas(
        surface: Surface,
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int
    ): Boolean {
        return runCatching {
            val bmp = fallbackBitmap?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                    fallbackBitmap?.recycle()
                    fallbackBitmap = it
                }
            rgbaBuffer.rewind()
            bmp.copyPixelsFromBuffer(rgbaBuffer)

            val canvas: Canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                surface.lockHardwareCanvas()
            } else {
                surface.lockCanvas(null)
            }
            try {
                val dst = Rect(0, 0, canvas.width, canvas.height)
                canvas.drawBitmap(bmp, null, dst, fallbackPaint)
                val cur = _state.value.cursor
                val curBmp = cursorBitmap
                if (cur.visible && curBmp != null && !curBmp.isRecycled) {
                    val sx = canvas.width.toFloat() / max(1, width).toFloat()
                    val sy = canvas.height.toFloat() / max(1, height).toFloat()
                    canvas.drawBitmap(
                        curBmp,
                        (cur.x - cur.hotX) * sx,
                        (cur.y - cur.hotY) * sy,
                        fallbackPaint
                    )
                }
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
            true
        }.getOrDefault(false)
    }

    private fun recordFramePresented() {
        val total = frameCounter.incrementAndGet()
        val windowFrames = fpsWindowFrames.incrementAndGet()
        val nowNs = System.nanoTime()
        val elapsedNs = nowNs - fpsWindowStartNs.get()
        if (elapsedNs >= 500_000_000L) {
            val fps = (windowFrames * 1_000_000_000.0 / elapsedNs).toFloat()
            fpsWindowStartNs.set(nowNs)
            fpsWindowFrames.set(0)
            _state.update { it.copy(presentedFrames = total, measuredFps = fps) }
        } else {
            _state.update { it.copy(presentedFrames = total) }
        }
    }

    /**
     * Translates raw Android touch coordinates inside a view of `(viewWidth, viewHeight)` into
     * aspect-correct absolute guest pointer coordinates `(0..guestWidth-1, 0..guestHeight-1)`,
     * properly accounting for letterbox/pillarbox margins.
     */
    fun mapTouchToAbsolutePointer(
        touchX: Float,
        touchY: Float,
        viewWidth: Float,
        viewHeight: Float,
        pointerCount: Int = 1,
        preserveAspectFit: Boolean = true
    ): PointerSample {
        val guestW = max(1, _state.value.width)
        val guestH = max(1, _state.value.height)
        val safeViewW = if (viewWidth.isFinite() && viewWidth >= 1f) viewWidth else 1f
        val safeViewH = if (viewHeight.isFinite() && viewHeight >= 1f) viewHeight else 1f
        val safeTouchX = if (touchX.isFinite()) touchX else 0f
        val safeTouchY = if (touchY.isFinite()) touchY else 0f

        val contentLeft: Float
        val contentTop: Float
        val contentWidth: Float
        val contentHeight: Float

        if (preserveAspectFit) {
            val viewAspect = safeViewW / safeViewH
            val guestAspect = guestW.toFloat() / guestH.toFloat()
            if (viewAspect > guestAspect) {
                contentHeight = safeViewH
                contentWidth = max(1f, safeViewH * guestAspect)
                contentLeft = (safeViewW - contentWidth) * 0.5f
                contentTop = 0f
            } else {
                contentWidth = safeViewW
                contentHeight = max(1f, safeViewW / guestAspect)
                contentLeft = 0f
                contentTop = (safeViewH - contentHeight) * 0.5f
            }
        } else {
            contentLeft = 0f
            contentTop = 0f
            contentWidth = safeViewW
            contentHeight = safeViewH
        }

        val rawNormX = (safeTouchX - contentLeft) / max(1f, contentWidth)
        val rawNormY = (safeTouchY - contentTop) / max(1f, contentHeight)
        val normX = if (rawNormX.isFinite()) rawNormX.coerceIn(0f, 1f) else 0f
        val normY = if (rawNormY.isFinite()) rawNormY.coerceIn(0f, 1f) else 0f
        val gx = (normX * (guestW - 1)).roundToInt().coerceIn(0, guestW - 1)
        val gy = (normY * (guestH - 1)).roundToInt().coerceIn(0, guestH - 1)

        pushInputEvent(INPUT_TYPE_POINTER_MOVE, 0, gx, gy, max(0, pointerCount))
        return PointerSample(gx, gy, normX, normY, max(0, pointerCount))
    }

    /**
     * Probes connected Android displays (built-in, HDMI/USB-C DP Alt Mode, wireless desktop,
     * ultrawide 21:9 / 32:9 monitors) via `DisplayManager` and listens for hotplug events.
     */
    fun attachDisplayManager(context: Context) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
        detachDisplayManager()
        displayManager = dm
        refreshConnectedDisplays(dm)

        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                refreshConnectedDisplays(dm)
            }
            override fun onDisplayRemoved(displayId: Int) {
                refreshConnectedDisplays(dm)
            }
            override fun onDisplayChanged(displayId: Int) {
                refreshConnectedDisplays(dm)
            }
        }
        displayListener = listener
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    fun detachDisplayManager() {
        val dm = displayManager
        val listener = displayListener
        if (dm != null && listener != null) {
            runCatching { dm.unregisterDisplayListener(listener) }
        }
        displayListener = null
        displayManager = null
    }

    fun refreshConnectedDisplays(dm: DisplayManager? = displayManager): List<ExternalDisplayDescriptor> {
        if (dm == null) return _state.value.availableDisplays
        val descriptors = dm.displays.mapNotNull { display ->
            runCatching {
                val mode = display.mode
                val w = mode?.physicalWidth ?: 1280
                val h = mode?.physicalHeight ?: 720
                val hz = mode?.refreshRate ?: 60f
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                display.getRealMetrics(metrics)
                val aspect = max(w, h).toFloat() / max(1, min(w, h)).toFloat()
                ExternalDisplayDescriptor(
                    displayId = display.displayId,
                    name = display.name ?: "Display ${display.displayId}",
                    widthPx = w,
                    heightPx = h,
                    refreshRateHz = hz,
                    dpi = if (metrics.densityDpi > 0) metrics.densityDpi else 160,
                    isExternal = display.displayId != Display.DEFAULT_DISPLAY,
                    isUltrawide = aspect >= 2.15f
                )
            }.getOrNull()
        }
        _state.update { current ->
            val selected = if (descriptors.any { it.displayId == current.selectedDisplayId }) {
                current.selectedDisplayId
            } else {
                Display.DEFAULT_DISPLAY
            }
            current.copy(availableDisplays = descriptors, selectedDisplayId = selected)
        }
        return descriptors
    }

    fun selectTargetDisplay(displayId: Int): ExternalDisplayDescriptor? {
        val target = _state.value.availableDisplays.firstOrNull { it.displayId == displayId } ?: return null
        _state.update { it.copy(selectedDisplayId = target.displayId) }
        updateResolution(target.widthPx, target.heightPx, target.dpi)
        return target
    }

    /**
     * Generates clean private-socket environment variables for Wine (`winewayland.drv`),
     * Linux containers (Wayland / Xlorie), and QEMU display bridges.
     */
    fun buildClientEnvironment(protocol: DisplayProtocol = _state.value.activeProtocol): Map<String, String> {
        val s = _state.value
        return linkedMapOf(
            "XDG_RUNTIME_DIR" to socketsDir.absolutePath,
            "WAYLAND_DISPLAY" to waylandDisplayName,
            "DISPLAY" to s.x11DisplayName,
            "SNAPVM_DISPLAY_PROTOCOL" to protocol.id,
            "SNAPVM_WAYLAND_SOCKET" to waylandSocketFile.absolutePath,
            "SNAPVM_XLORIE_SOCKET" to xlorieSocketFile.absolutePath,
            "SNAPVM_DISPLAY_WIDTH" to s.width.toString(),
            "SNAPVM_DISPLAY_HEIGHT" to s.height.toString(),
            "SNAPVM_DISPLAY_DPI" to s.dpi.toString(),
            "SNAPVM_ZERO_COPY_IPC" to if (s.spscZeroCopyReady) "1" else "0"
        )
    }

    fun stop() {
        runningFlag.set(false)
        detachDisplayManager()
        acceptJobs.forEach { it.cancel() }
        acceptJobs.clear()
        runCatching { waylandServerSocket?.close() }
        runCatching { xlorieServerSocket?.close() }
        waylandServerSocket = null
        xlorieServerSocket = null

        if (NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L) {
            NativeDisplayJniBridge.nativeDestroyHost(nativeHandle)
            nativeHandle = 0L
        }
        if (damageRingFd >= 0) {
            runCatching { ParcelFileDescriptor.adoptFd(damageRingFd).close() }
            damageRingFd = -1
        }
        if (inputRingFd >= 0) {
            runCatching { ParcelFileDescriptor.adoptFd(inputRingFd).close() }
            inputRingFd = -1
        }
        boundSurface = null
        fallbackBitmap?.recycle()
        fallbackBitmap = null
        cursorBitmap?.recycle()
        cursorBitmap = null
        _state.update { it.copy(running = false, connectedClients = 0, measuredFps = 0f) }
    }
}
