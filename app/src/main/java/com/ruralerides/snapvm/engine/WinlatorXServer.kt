package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.FileDescriptor
import android.system.Os
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Authentic Winlator-method Embedded X11R6 Display Server (pure Kotlin, zero root).
 *
 * Implements the X11 Core Protocol (v11.0) over loopback TCP (`127.0.0.1:6000` -> `DISPLAY=127.0.0.1:0`)
 * and Linux abstract Unix socket (`\0/tmp/.X11-unix/X0` -> `DISPLAY=:0`) so Wine's `winex11.drv`
 * renders directly into SnapVM Studio's live Android framebuffer without VNC.
 *
 * Supports:
 * - Root & child window tree, `PutImage` (ZPixmap 24/32-bit BGRA/ARGB), `CopyArea`, `PolyFillRectangle`,
 *   `PolyRectangle`, `PolyLine`, `ClearArea`, Pixmaps, Graphics Contexts, Atoms, Properties, Selections,
 *   Keyboard/Modifier mapping, and live X11 input events (`MotionNotify`, `ButtonPress`/`Release`, `KeyPress`/`Release`).
 * - Instant Root Window compositing of the branded SnapVM Studio • Lord Bradley Callison wallpaper BMP.
 * - Ultrawide & custom resolutions up to 3840x2160.
 */
data class WineWindowSummary(
    val windowId: Int,
    val title: String,
    val isFocused: Boolean,
    val isMinimized: Boolean,
    val isMaximized: Boolean = false,
    val isAlwaysOnTop: Boolean = false
)

data class WineLivePerfMetrics(
    val fps: Float = 0f,
    val frameTimeMs: Float = 0f,
    val totalFrames: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val mappedWindows: Int = 0,
    val xRenderOps: Long = 0L,
    val shmBlits: Long = 0L,
    val xRenderActive: Boolean = true,
    val shmActive: Boolean = false
)

class WinlatorXServer(
    @Volatile var screenWidth: Int,
    @Volatile var screenHeight: Int,
    val displayNumber: Int = 0,
    val containerName: String = "Wine Environment",
    private val wallpaperBmpFile: File? = null,
    private val ownerName: String = "Lord Bradley Callison",
    private val onLog: (String, String) -> Unit = { _, _ -> },
    private val onClientConnected: ((Int) -> Unit)? = null,
    private val onZeroMappedWindowsWarning: ((clientId: Int, elapsedSec: Int) -> Unit)? = null,
    private val clipboardTextProvider: () -> String? = { null },
    private val onClipboardTextCopied: (String) -> Unit = {},
    private val tmpDirsForSocketCleanup: List<File> = emptyList(),
    private val filesystemUnixTmpDir: File? = null,
    val enableHostWindowDecorations: Boolean = true
) {
    fun interface FrameListener {
        fun onFrameUpdated(bitmap: Bitmap, width: Int, height: Int)
    }

    fun interface NativeFrameListener {
        fun onFrameReady(bitmap: Bitmap, width: Int, height: Int)
    }

    val tcpPort: Int = 6000 + displayNumber
    val displayEnvValue: String = "127.0.0.1:$displayNumber"
    @Volatile var targetFpsCap: Int = 0

    internal interface AbstractUnixX11Handle : java.io.Closeable {
        val localServerSocket: LocalServerSocket?
        fun acceptClient(): LocalSocket?
    }

    private class RealLocalServerSocketHandle(
        override val localServerSocket: LocalServerSocket
    ) : AbstractUnixX11Handle {
        override fun acceptClient(): LocalSocket = localServerSocket.accept()
        override fun close() {
            localServerSocket.close()
        }
    }

    private class RealFilesystemLocalServerSocketHandle(
        private val boundSocket: LocalSocket,
        override val localServerSocket: LocalServerSocket,
        private val socketFile: File
    ) : AbstractUnixX11Handle {
        override fun acceptClient(): LocalSocket = localServerSocket.accept()
        override fun close() {
            runCatching { localServerSocket.close() }
            runCatching { boundSocket.close() }
            runCatching { socketFile.delete() }
        }
    }

    internal var abstractUnixSocketFactory: (String) -> AbstractUnixX11Handle = { name ->
        RealLocalServerSocketHandle(LocalServerSocket(name))
    }

    internal var filesystemUnixSocketFactory: (File) -> AbstractUnixX11Handle = { socketFile ->
        socketFile.parentFile?.let { dir ->
            if (!dir.exists()) dir.mkdirs()
            runCatching { Os.chmod(dir.absolutePath, 0x1FF /* 0777 */) }
        }
        if (socketFile.exists()) {
            runCatching { socketFile.delete() }
        }
        val boundSocket = LocalSocket(LocalSocket.SOCKET_STREAM)
        try {
            boundSocket.bind(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
            runCatching { Os.chmod(socketFile.absolutePath, 0x1B6 /* 0666 */) }
            val srv = LocalServerSocket(boundSocket.fileDescriptor)
            RealFilesystemLocalServerSocketHandle(boundSocket, srv, socketFile)
        } catch (e: Exception) {
            runCatching { boundSocket.close() }
            runCatching { socketFile.delete() }
            throw e
        }
    }

    private val running = AtomicBoolean(false)
    private val socketLifecycleLock = Any()
    private var serverScope: CoroutineScope? = null
    @Volatile
    private var tcpServerSocket: ServerSocket? = null
    @Volatile
    private var abstractUnixSocket: LocalServerSocket? = null
    @Volatile
    private var abstractUnixHandle: AbstractUnixX11Handle? = null
    @Volatile
    private var filesystemUnixHandle: AbstractUnixX11Handle? = null
    @Volatile
    private var boundFilesystemUnixPath: String? = null
    private val activeLocalClientSockets = CopyOnWriteArrayList<LocalSocket>()
    private val activeTcpClientSockets = CopyOnWriteArrayList<java.net.Socket>()
    private var tcpAcceptJob: Job? = null
    private var unixAcceptJob: Job? = null
    private var filesystemUnixAcceptJob: Job? = null
    private var inputEventChannel: Channel<() -> Unit>? = null
    private var inputDispatchJob: Job? = null
    private var recompositeChannel: Channel<Unit>? = null
    private var compositorJob: Job? = null

    private val fbLock = Any()
    @Volatile
    private var framebuffer: Bitmap = Bitmap.createBitmap(
        screenWidth.coerceIn(320, 3840),
        screenHeight.coerceIn(240, 2160),
        Bitmap.Config.ARGB_8888
    )
    private var fbCanvas: Canvas = Canvas(framebuffer)
    private var cachedWallpaperBitmap: Bitmap? = null
    private val frameListeners = CopyOnWriteArrayList<FrameListener>()
    private val nativeFrameListeners = CopyOnWriteArrayList<NativeFrameListener>()
    private val presentRing = arrayOfNulls<Bitmap>(3)
    private val presentRingCanvases = arrayOfNulls<Canvas>(3)
    private var presentIdx = 0
    private val latestPresentBitmapRef = AtomicReference<Bitmap?>(null)
    private val reusableDrawPaint = Paint()
    private val reusableCopySrcPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }
    private val reusableCopyOpaqueSrcPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        colorFilter = XRenderEngine.OPAQUE_ALPHA_COLOR_FILTER
    }
    private val reusableStrokePaint = Paint().apply { style = Paint.Style.STROKE }
    private val reusableCopySrcRect = Rect()
    private val reusableCopyDstRect = Rect()
    private val reusableAeroFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(64, 0, 229, 255)
        style = Paint.Style.FILL
    }
    private val reusableAeroStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 0, 229, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val reusableShadowPaint = Paint().apply { style = Paint.Style.FILL }
    private val syncCounters = ConcurrentHashMap<Int, Long>()

    /** Allows JVM protocol unit tests to exercise MIT-SHM over loopback TCP. Production advertises MIT-SHM only on Unix sockets. */
    @Volatile
    var allowMitShmOverTcpForTest: Boolean = false

    /**
     * XKEYBOARD 1.0 opt-in flag. Defaults to `false` (matching Winlator's production Android X11 server)
     * so GTK3/GDK3 apps (`xfsettingsd`, `xfce4-panel`, `wrapper-2.0`, `xfce4-about`) use core X11
     * `GetKeyboardMapping`/`GetModifierMapping` cleanly instead of aborting with `Gdk-ERROR: Failed to get keymap`.
     */
    @Volatile
    var enableXkbExtensionForTest: Boolean = false

    private val xRenderEngine = XRenderEngine(
        resolveDrawableBitmap = { drawableId -> resolveDrawableBitmap(drawableId) },
        drawToDrawable = { drawableId, block -> drawToDrawable(drawableId, block) },
        isWindowMapped = { wid -> windows[wid]?.let { isWindowTreeMapped(it) } == true },
        scheduleRecomposite = { scheduleCoalescedRecomposite() },
        trueColorVisualId = TRUE_COLOR_VISUAL_ID,
        argbVisualId = ARGB_VISUAL_ID,
        isOpaqueDrawable = { drawableId -> isOpaqueDepthDrawable(drawableId) }
    )

    private val xShmEngine = XShmEngine(
        shmBaseDir = filesystemUnixTmpDir ?: tmpDirsForSocketCleanup.firstOrNull(),
        shmEventBase = SHM_EVENT_BASE,
        shmMajorOpcode = SHM_OPCODE,
        blitPixelsToDrawable = { drawableId, pixels, w, h, dstX, dstY ->
            blitZPixmapDirectToDrawable(drawableId, pixels, w, h, dstX, dstY)
        },
        resolveDrawableBitmap = { drawableId -> resolveDrawableBitmap(drawableId) },
        registerPixmap = { pixmapId, width, height, depth, bitmap ->
            pixmaps[pixmapId] = XPixmap(pixmapId, width, height, depth, bitmap)
        },
        sendShmCompletionEvent = { client, event32 -> client.sendEvent(event32) },
        shmErrorBase = SHM_ERROR_BASE,
        registerShmPixmap = { pixmapId, width, height, depth, bitmap, segId, offset ->
            pixmaps[pixmapId] = XPixmap(
                id = pixmapId,
                width = width,
                height = height,
                depth = depth,
                bitmap = bitmap,
                shmSegId = segId,
                shmOffset = offset
            )
        }
    )

    internal fun attachShmBufferForTest(segId: Int, buffer: ByteBuffer) {
        xShmEngine.attachMemoryBufferForTest(segId, buffer)
    }

    fun totalXRenderOps(): Long = xRenderEngine.totalRenderOps()
    fun totalShmBlits(): Long = xShmEngine.totalShmBlits()
    fun totalPutImages(): Long = putImageCounter.get()

    @Volatile
    var activeEraTheme: SnapVmWindowDecorator.WindowsEraTheme = SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK
        set(value) {
            val changed = field != value
            field = value
            if (changed) {
                synchronized(fbLock) {
                    cachedWallpaperBitmap?.recycle()
                    cachedWallpaperBitmap = null
                }
            }
            scheduleCoalescedRecomposite()
        }

    @Volatile
    var externalWmActive: Boolean = false
        private set

    /** True only when SnapVM's built-in Wine titlebar decorator should frame windows. */
    fun hasHostWindowDecorations(): Boolean = enableHostWindowDecorations && !externalWmActive

    fun getTitlebarHeight(): Int {
        if (!hasHostWindowDecorations()) return 0
        return when (activeEraTheme.eraGroup) {
            "95" -> 22
            "XP" -> 28
            "Vista", "7" -> 30
            "8.1" -> 30
            "10" -> 32
            "11" -> 34
            else -> 28
        }
    }

    fun getCaptionBtnWidth(): Int = when (activeEraTheme.eraGroup) {
        "95" -> 16
        "XP" -> 22
        "Vista", "7" -> 28
        "8.1" -> 36
        "10" -> 46
        "11" -> 38
        else -> 26
    }

    fun getCloseBtnWidth(): Int = when (activeEraTheme.eraGroup) {
        "95" -> 16
        "XP" -> 24
        "Vista", "7" -> 46
        "8.1" -> 36
        "10" -> 46
        "11" -> 42
        else -> 26
    }

    private val nextClientId = AtomicInteger(0)
    private val clients = CopyOnWriteArrayList<X11ClientSession>()
    private val xidSlotLock = Any()
    private val allocatedXidSlots = HashSet<Int>()
    private var nextXidSlotCursor = 1

    /**
     * Allocates a strictly X11-compliant 29-bit client XID slot in 1..255
     * (`resourceIdBase = slot shl 21`, range `0x00200000..0x1FE00000`, top 3 bits always 0).
     * Recycles slots from disconnected clients so long-lived Wine/Linux sessions with >255
     * cumulative connections never overflow bit 29 (`0x20000000`) or wrap to 0.
     */
    internal fun allocateClientXidSlot(): Int = synchronized(xidSlotLock) {
        for (offset in 0 until 255) {
            val candidate = ((nextXidSlotCursor - 1 + offset) % 255) + 1
            if (allocatedXidSlots.add(candidate)) {
                nextXidSlotCursor = (candidate % 255) + 1
                return@synchronized candidate
            }
        }
        // All 255 concurrent slots saturated; reuse cursor slot safely within 1..255 (never 0 or >=256).
        val fallback = ((nextXidSlotCursor - 1) % 255) + 1
        nextXidSlotCursor = (fallback % 255) + 1
        fallback
    }

    internal fun releaseClientXidSlot(slot: Int) {
        if (slot in 1..255) {
            synchronized(xidSlotLock) {
                allocatedXidSlots.remove(slot)
            }
        }
    }

    // Core X11 Resource Tables
    private val windows = ConcurrentHashMap<Int, XWindow>()
    private val pixmaps = ConcurrentHashMap<Int, XPixmap>()
    private val gcs = ConcurrentHashMap<Int, XGraphicsContext>()
    private val atomsByName = ConcurrentHashMap<String, Int>()
    private val atomsById = ConcurrentHashMap<Int, String>()
    private val nextAtomId = AtomicInteger(69)
    private val selectionOwners = ConcurrentHashMap<Int, Int>()
    private val randrSelectClients = ConcurrentHashMap<X11ClientSession, Int>()

    @Volatile
    private var focusedWindowId: Int = ROOT_WINDOW_ID

    @Volatile
    private var pointerX: Int = screenWidth / 2

    @Volatile
    private var pointerY: Int = screenHeight / 2

    @Volatile
    private var pointerButtonMask: Int = 0

    @Volatile
    private var keyModifierMask: Int = 0

    @Volatile
    private var lastPointerWindowId: Int = ROOT_WINDOW_ID

    @Volatile
    private var activePointerGrabWindowId: Int = 0

    @Volatile
    private var activePointerGrabOwnerEvents: Boolean = false

    @Volatile
    private var activePointerGrabClient: X11ClientSession? = null

    @Volatile
    private var implicitButtonGrabWindowId: Int = 0

    private val lastX11EventTimestampMs = java.util.concurrent.atomic.AtomicLong(0L)

    private fun nextX11Timestamp(): Int {
        while (true) {
            val now = System.currentTimeMillis()
            val prev = lastX11EventTimestampMs.get()
            val next = if (now > prev) now else prev + 1L
            if (lastX11EventTimestampMs.compareAndSet(prev, next)) {
                return (next and 0xFFFFFFFFL).toInt()
            }
        }
    }

    @Volatile
    private var dragWindowId: Int = 0

    @Volatile
    private var dragOffsetX: Int = 0

    @Volatile
    private var dragOffsetY: Int = 0

    @Volatile
    private var resizeWindowId: Int = 0

    @Volatile
    private var resizeStartX: Int = 0

    @Volatile
    private var resizeStartY: Int = 0

    @Volatile
    private var resizeOrigW: Int = 0

    @Volatile
    private var resizeOrigH: Int = 0

    @Volatile
    private var hostClipboardFallbackText: String = ""

    fun setHostClipboardText(text: String) {
        hostClipboardFallbackText = text
    }

    fun getLatestClipboardText(): String = hostClipboardFallbackText

    @Volatile
    var connectedClientCount: Int = 0
        private set

    private val windowsCreatedLogged = AtomicInteger(0)
    private val windowsMappedLogged = AtomicInteger(0)
    private val firstPutImageLogged = AtomicBoolean(false)
    private val firstCopyAreaLogged = AtomicBoolean(false)
    private val firstPolyFillLogged = AtomicBoolean(false)
    private val putImageMismatchLogged = AtomicBoolean(false)
    private val loggedUnhandledOpcodes = ConcurrentHashMap.newKeySet<Int>()
    private val copyAreaCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val putImageCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val polyFillCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val diagSummaryScheduled = AtomicBoolean(false)
    private val autoDismissedUacWindows = ConcurrentHashMap.newKeySet<Int>()

    enum class SnapZone { NONE, LEFT, RIGHT, MAXIMIZE }

    @Volatile
    private var activeSnapPreviewZone: SnapZone = SnapZone.NONE

    @Volatile
    private var lastTitlebarTapTimeMs: Long = 0L

    @Volatile
    private var lastTitlebarTapWindowId: Int = 0

    data class XWindow(
        val id: Int,
        var parentId: Int,
        var x: Int,
        var y: Int,
        var width: Int,
        var height: Int,
        var depth: Int = 24,
        var visualId: Int = TRUE_COLOR_VISUAL_ID,
        var inputOnly: Boolean = false,
        var mapped: Boolean = false,
        var minimized: Boolean = false,
        var overrideRedirect: Boolean = false,
        var transientFor: Int = 0,
        var isDialogWindow: Boolean = false,
        var isDesktopWindow: Boolean = false,
        var isDockWindow: Boolean = false,
        var isSplashWindow: Boolean = false,
        var isBelowLayer: Boolean = false,
        var isFullscreen: Boolean = false,
        var isPopupOrMenu: Boolean = false,
        var hasMotifNoDecorations: Boolean = false,
        var strutLeft: Int = 0,
        var strutRight: Int = 0,
        var strutTop: Int = 0,
        var strutBottom: Int = 0,
        var isMaximized: Boolean = false,
        var alwaysOnTop: Boolean = false,
        var savedX: Int = 0,
        var savedY: Int = 0,
        var savedWidth: Int = 0,
        var savedHeight: Int = 0,
        var wmName: String = "",
        var netWmName: String = "",
        var title: String = "",
        var backgroundPixel: Int = Color.rgb(10, 20, 26),
        var backgroundPixmap: Int = 0, // 0 = None, 1 = ParentRelative, >1 = Pixmap XID
        var backgroundPixmapBitmap: Bitmap? = null, // Owned X11 server copy retained after FreePixmap (used by xfwm4 titlebars/buttons)
        var hasExplicitBackgroundPixel: Boolean = false,
        var eventMask: Int = 0,
        val clientEventMasks: ConcurrentHashMap<X11ClientSession, Int> = ConcurrentHashMap(),
        var ownerClient: X11ClientSession? = null,
        val properties: ConcurrentHashMap<Int, XProperty> = ConcurrentHashMap(),
        val children: CopyOnWriteArrayList<Int> = CopyOnWriteArrayList(),
        var backingBitmap: Bitmap? = null,
        var cachedCanvas: Canvas? = null,
        var boundingShaped: Boolean = false,
        var clipShaped: Boolean = false,
        var inputShaped: Boolean = false,
        var boundingRects: List<Rect>? = null,
        var clipRects: List<Rect>? = null,
        var inputRects: List<Rect>? = null,
        val shapeSelectClients: ConcurrentHashMap<X11ClientSession, Boolean> = ConcurrentHashMap(),
        val xi2EventMasks: ConcurrentHashMap<X11ClientSession, Int> = ConcurrentHashMap()
    )

    data class XProperty(
        val typeAtom: Int,
        val format: Int,
        val data: ByteArray
    )

    data class XPixmap(
        val id: Int,
        val width: Int,
        val height: Int,
        val depth: Int,
        val bitmap: Bitmap,
        var cachedCanvas: Canvas? = null,
        val shmSegId: Int = 0,
        val shmOffset: Int = 0
    )

    data class XGraphicsContext(
        val id: Int,
        var foreground: Int = Color.WHITE,
        var background: Int = Color.BLACK,
        var lineWidth: Int = 1,
        var function: Int = 3, // GXcopy
        var clipOriginX: Int = 0,
        var clipOriginY: Int = 0,
        var clipRects: List<Rect>? = null
    )

    init {
        seedPredefinedAtoms()
        val root = XWindow(
            id = ROOT_WINDOW_ID,
            parentId = 0,
            x = 0,
            y = 0,
            width = framebuffer.width,
            height = framebuffer.height,
            depth = 24,
            mapped = true,
            backgroundPixel = Color.rgb(10, 20, 26)
        )
        windows[ROOT_WINDOW_ID] = root
        populateRootEwmhProperties(root)
        renderInitialDesktopWallpaper()
    }

    fun isRunning(): Boolean = running.get()

    fun isTcpListening(): Boolean =
        running.get() && tcpServerSocket?.let { it.isBound && !it.isClosed } == true

    fun isAbstractUnixListening(): Boolean =
        running.get() && (abstractUnixHandle != null || abstractUnixSocket != null)

    fun isFilesystemUnixListening(): Boolean =
        running.get() && filesystemUnixHandle != null && !boundFilesystemUnixPath.isNullOrBlank()

    fun filesystemUnixSocketPath(): String? = boundFilesystemUnixPath

    internal fun hasActiveSocketHandles(): Boolean =
        tcpServerSocket != null || abstractUnixSocket != null || abstractUnixHandle != null || filesystemUnixHandle != null

    private val _mappedWindowCount = MutableStateFlow(0)
    val mappedWindowCountFlow: StateFlow<Int> = _mappedWindowCount.asStateFlow()

    private val _mappedWindows = MutableStateFlow<List<WineWindowSummary>>(emptyList())
    val mappedWindows: StateFlow<List<WineWindowSummary>> = _mappedWindows.asStateFlow()

    private val _livePerfMetrics = MutableStateFlow(WineLivePerfMetrics(width = screenWidth, height = screenHeight))
    val livePerfMetrics: StateFlow<WineLivePerfMetrics> = _livePerfMetrics.asStateFlow()
    private val frameTimestampLock = Any()
    private val recentFrameTimestampsNs = ArrayDeque<Long>()
    private var totalPresentedFrames: Long = 0L
    private var lastPerfPublishNs: Long = 0L

    fun hasMappedWindow(): Boolean = windowsMappedLogged.get() > 0

    fun addFrameListener(listener: FrameListener) {
        frameListeners.addIfAbsent(listener)
        synchronized(fbLock) {
            if (!framebuffer.isRecycled) {
                listener.onFrameUpdated(framebuffer, framebuffer.width, framebuffer.height)
            }
        }
    }

    fun removeFrameListener(listener: FrameListener) {
        frameListeners.remove(listener)
    }

    fun addNativeFrameListener(listener: NativeFrameListener) {
        nativeFrameListeners.addIfAbsent(listener)
        val present = ensurePresentSnapshotLocked()
        if (present != null && !present.isRecycled) {
            runCatching { listener.onFrameReady(present, present.width, present.height) }
        }
    }

    fun removeNativeFrameListener(listener: NativeFrameListener) {
        nativeFrameListeners.remove(listener)
    }

    fun nativeListenerCount(): Int = nativeFrameListeners.size

    fun latestNativeBitmap(): Bitmap? = latestPresentBitmapRef.get()

    private fun ensurePresentSnapshotLocked(): Bitmap? = synchronized(fbLock) {
        if (framebuffer.isRecycled) return@synchronized null
        val w = framebuffer.width
        val h = framebuffer.height
        val existing = latestPresentBitmapRef.get()
        if (existing != null && !existing.isRecycled && existing.width == w && existing.height == h) {
            return@synchronized existing
        }
        val slot = presentIdx
        var dst = presentRing[slot]
        if (dst == null || dst.isRecycled || dst.width != w || dst.height != h) {
            // Detach old present bitmap for GC rather than recycling while Compose/RenderThread may draw it
            dst = safeCreateBitmap(w, h) ?: return@synchronized null
            presentRing[slot] = dst
            presentRingCanvases[slot] = Canvas(dst)
        }
        val c = presentRingCanvases[slot] ?: Canvas(dst).also { presentRingCanvases[slot] = it }
        c.drawBitmap(framebuffer, 0f, 0f, null)
        presentIdx = (slot + 1) % presentRing.size
        latestPresentBitmapRef.set(dst)
        dst
    }

    fun copyCurrentFramebuffer(): Bitmap = synchronized(fbLock) {
        if (framebuffer.isRecycled) {
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        } else {
            framebuffer.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    @Volatile
    private var pendingResizeJob: Job? = null

    /**
     * Debounces rapid Android orientation/IME viewport changes over a [settleWindowMs] window
     * (~300ms default) before resizing the framebuffer and broadcasting `RRScreenChangeNotify`.
     */
    fun scheduleDebouncedResizeScreen(
        newWidth: Int,
        newHeight: Int,
        settleWindowMs: Long = 300L
    ) {
        val scope = serverScope
        if (scope == null || settleWindowMs <= 0L) {
            resizeScreen(newWidth, newHeight)
            return
        }
        pendingResizeJob?.cancel()
        pendingResizeJob = scope.launch {
            delay(settleWindowMs.coerceIn(50L, 1500L))
            resizeScreen(newWidth, newHeight)
        }
    }

    /**
     * Dynamically resizes the live X11 screen framebuffer (portrait <-> landscape or split-screen)
     * without restarting the guest Linux desktop. Updates root window & EWMH geometry/workarea,
     * re-fits desktop & dock windows, and broadcasts RANDR `RRScreenChangeNotify` +
     * `RRCrtcChangeNotify` + root `ConfigureNotify` to all connected clients.
     */
    fun resizeScreen(newWidth: Int, newHeight: Int): Boolean {
        var targetW = (newWidth.coerceIn(320, 3840) and 1.inv()).coerceAtLeast(320)
        var targetH = (newHeight.coerceIn(240, 3840) and 1.inv()).coerceAtLeast(240)
        // Enforce 4K pixel budget (3840x2160) while preserving portrait OR landscape aspect ratio
        val maxPixels = 3840L * 2160L
        if (targetW.toLong() * targetH.toLong() > maxPixels) {
            val scale = kotlin.math.sqrt(maxPixels.toDouble() / (targetW.toDouble() * targetH.toDouble()))
            targetW = ((targetW * scale).toInt() and 1.inv()).coerceAtLeast(320)
            targetH = ((targetH * scale).toInt() and 1.inv()).coerceAtLeast(240)
        }
        var resized = false
        var prevFbW = screenWidth
        var prevFbH = screenHeight
        synchronized(fbLock) {
            if (!framebuffer.isRecycled && framebuffer.width == targetW && framebuffer.height == targetH) {
                return false
            }
            prevFbW = framebuffer.width
            prevFbH = framebuffer.height
            val nextFb = safeCreateBitmap(targetW, targetH) ?: return false
            val oldFb = framebuffer
            framebuffer = nextFb
            fbCanvas = Canvas(nextFb)
            screenWidth = targetW
            screenHeight = targetH
            pointerX = pointerX.coerceIn(0, targetW - 1)
            pointerY = pointerY.coerceIn(0, targetH - 1)
            cachedWallpaperBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            cachedWallpaperBitmap = null
            // Reset stale-dimension desktop backing bitmaps so xfdesktop never paints a clipped corner
            // over the new orientation before its Expose/ConfigureNotify repaint arrives.
            for (win in windows.values) {
                if (win.isDesktopWindow) {
                    val curBmp = win.backingBitmap
                    if (curBmp != null && (curBmp.width != targetW || curBmp.height != targetH)) {
                        win.backingBitmap = null
                        win.cachedCanvas = null
                        if (!curBmp.isRecycled) curBmp.recycle()
                    }
                }
            }
            // Seed the resized framebuffer immediately with the desktop wallpaper/theme base
            // so listeners never observe an uninitialized black frame during rotation.
            renderInitialDesktopWallpaper()
            // Detach presentRing slots without explicit .recycle() so RenderThread never draws a recycled frame mid-rotation
            for (i in presentRing.indices) {
                presentRing[i] = null
                presentRingCanvases[i] = null
            }
            latestPresentBitmapRef.set(null)
            if (!oldFb.isRecycled) {
                oldFb.recycle()
            }
            resized = true
        }
        if (!resized) return false

        val root = windows[ROOT_WINDOW_ID]
        if (root != null) {
            root.width = targetW
            root.height = targetH
            val cardinalType = atomsByName["CARDINAL"] ?: 6
            atomsByName["_NET_DESKTOP_GEOMETRY"]?.let { atom ->
                root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(targetW, targetH))
            }
            recomputeRootWorkArea()
            for (cid in root.children.toList()) {
                val child = windows[cid] ?: continue
                val prevW = child.width
                val prevH = child.height
                val prevX = child.x
                val prevY = child.y
                val grandPreGeom = child.children.mapNotNull { grandId ->
                    windows[grandId]?.takeIf { it.isDockWindow || it.isDesktopWindow }?.let { g ->
                        g to intArrayOf(g.x, g.y, g.width, g.height)
                    }
                }
                enforceShellWindowGeometryAndStacking(child, prevFbW = prevFbW, prevFbH = prevFbH)
                val childChanged = child.width != prevW || child.height != prevH || child.x != prevX || child.y != prevY
                if (childChanged) {
                    sendEventToWindow(
                        child,
                        buildConfigureNotifyEvent(
                            child.id, child.id, 0,
                            child.x, child.y, child.width, child.height,
                            child.overrideRedirect
                        )
                    )
                    if (child.mapped && !child.inputOnly) {
                        sendEventToWindow(child, buildExposeEvent(child.id, 0, 0, child.width, child.height))
                    }
                }
                // Notify any wrapped shell child (e.g. xfce4-panel/xfdesktop reparented by xfwm4)
                for ((grand, prevG) in grandPreGeom) {
                    val grandChanged = grand.x != prevG[0] || grand.y != prevG[1] || grand.width != prevG[2] || grand.height != prevG[3]
                    if (childChanged || grandChanged) {
                        val grandCfgEv = buildConfigureNotifyEvent(
                            grand.id, grand.id, 0,
                            grand.x, grand.y, grand.width, grand.height,
                            grand.overrideRedirect
                        )
                        sendEventToWindow(grand, grandCfgEv)
                        sendEventToSubscribers(grand, STRUCTURE_NOTIFY_MASK, grandCfgEv, excludeClient = grand.ownerClient)
                        if (grand.mapped && !grand.inputOnly) {
                            sendEventToWindow(grand, buildExposeEvent(grand.id, 0, 0, grand.width, grand.height))
                        }
                    }
                }
            }
        }

        val wMm = (targetW * 254 / 960).coerceAtLeast(100)
        val hMm = (targetH * 254 / 960).coerceAtLeast(80)
        val rrScreenEvt = buildRRScreenChangeNotifyEvent(targetW, targetH, wMm, hMm)
        val rrCrtcEvt = buildRRCrtcChangeNotifyEvent(targetW, targetH)
        val rootCfgEvt = buildConfigureNotifyEvent(ROOT_WINDOW_ID, ROOT_WINDOW_ID, 0, 0, 0, targetW, targetH, false)
        // Per X11/RandR spec: deliver RRScreenChangeNotify/RRCrtcChangeNotify only to subscribed clients
        for ((subClient, rrMask) in randrSelectClients) {
            if (!subClient.closed.get()) {
                if ((rrMask and 0x1) != 0) { // RRScreenChangeNotifyMask
                    subClient.sendEvent(rrScreenEvt)
                }
                if ((rrMask and 0x2) != 0) { // RRCrtcChangeNotifyMask
                    subClient.sendEvent(rrCrtcEvt)
                }
            }
        }
        windows[ROOT_WINDOW_ID]?.let { rootWin ->
            sendEventToSubscribers(rootWin, STRUCTURE_NOTIFY_MASK, rootCfgEvt)
        }

        _livePerfMetrics.value = _livePerfMetrics.value.copy(
            width = targetW,
            height = targetH,
            xRenderOps = xRenderEngine.totalRenderOps(),
            shmBlits = xShmEngine.totalShmBlits(),
            shmActive = xShmEngine.totalShmBlits() > 0L || xShmEngine.activeSegmentCount() > 0
        )
        recompositeVisibleWindows(forceNotify = true)
        onLog("SYSTEM", "[SNAPVM-X11] Live RANDR screen resized to ${targetW}x${targetH}")
        return true
    }

    /**
     * Bounded loopback readiness poll confirming TCP `127.0.0.1:(6000 + display)` is accepting
     * connections before launching PRoot / XFCE / Wine clients.
     */
    fun waitForTcpReady(timeoutMs: Long = 1500L): Boolean {
        val srv = tcpServerSocket ?: return false
        val port = srv.localPort
        if (port <= 0 || srv.isClosed) return false
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(100L)
        while (System.currentTimeMillis() < deadline) {
            if (!running.get() || srv.isClosed) return false
            val ok = runCatching {
                java.net.Socket().use { probe ->
                    probe.connect(java.net.InetSocketAddress("127.0.0.1", port), 150)
                    true
                }
            }.getOrDefault(false)
            if (ok) return true
            runCatching { Thread.sleep(25L) }
        }
        return false
    }

    fun start(): Boolean = synchronized(socketLifecycleLock) {
        if (!running.compareAndSet(false, true)) return true
        val x11ExceptionHandler = CoroutineExceptionHandler { _, throwable ->
            onLog("STDERR", "[SNAPVM-X11] Caught X11 coroutine exception: ${throwable.message ?: throwable.javaClass.simpleName}")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + x11ExceptionHandler)
        serverScope = scope
        val ch = Channel<() -> Unit>(Channel.UNLIMITED)
        inputEventChannel = ch
        inputDispatchJob = scope.launch(Dispatchers.IO) {
            for (action in ch) {
                if (!running.get()) break
                runCatching { action() }
            }
        }
        val compCh = Channel<Unit>(Channel.CONFLATED)
        recompositeChannel = compCh
        compositorJob = scope.launch(Dispatchers.IO) {
            for (sig in compCh) {
                if (!running.get()) break
                val intervalNs = resolveAdaptiveFrameIntervalNs(fpsCapOverride = targetFpsCap)
                val elapsedNs = System.nanoTime() - lastFrameTimeNs
                if (elapsedNs in 0 until intervalNs) {
                    val waitMs = ((intervalNs - elapsedNs) / 1_000_000L).coerceIn(1L, 50L)
                    delay(waitMs)
                }
                if (!running.get()) break
                recompositeVisibleWindows()
            }
        }

        // 1. Bind Loopback TCP 127.0.0.1:(6000 + displayNumber) for DISPLAY=127.0.0.1:0
        var tcpBound = false
        try {
            val srv = ServerSocket()
            srv.reuseAddress = true
            srv.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), tcpPort), 16)
            tcpServerSocket = srv
            tcpBound = true
            onLog("SYSTEM", "[SNAPVM-X11] Embedded X11R6 Display Server listening on $displayEnvValue (TCP 127.0.0.1:$tcpPort, ${framebuffer.width}x${framebuffer.height})")
            tcpAcceptJob = scope.launch(Dispatchers.IO) {
                while (running.get() && isActive) {
                    try {
                        val sock = srv.accept()
                        sock.tcpNoDelay = true
                        runCatching { sock.receiveBufferSize = 1024 * 1024 }
                        runCatching { sock.sendBufferSize = 512 * 1024 }
                        activeTcpClientSockets.add(sock)
                        val client = X11ClientSession(
                            clientId = nextClientId.getAndIncrement(),
                            input = BufferedInputStream(sock.getInputStream(), 262144),
                            output = BufferedOutputStream(sock.getOutputStream(), 131072),
                            closeAction = {
                                activeTcpClientSockets.remove(sock)
                                runCatching { sock.close() }
                            },
                            transportLabel = "TCP 127.0.0.1:$tcpPort",
                            supportsMitShm = allowMitShmOverTcpForTest
                        )
                        launch { handleClient(client) }
                    } catch (_: IOException) {
                        if (!running.get()) break
                    }
                }
            }
        } catch (e: Exception) {
            onLog("STDERR", "[SNAPVM-X11] TCP port $tcpPort bind warning: ${e.message}")
        }

        // 2. Clean up any stale X11 filesystem sockets/locks, then bind Linux Abstract Unix Domain Socket
        // "@/tmp/.X11-unix/X0" for DISPLAY=:0. Retry up to 3 times (100ms backoff) on Address already in use.
        val abstractName = "/tmp/.X11-unix/X$displayNumber"
        val preCleaned = cleanupStaleX11SocketsAndLocks(displayNumber, tmpDirsForSocketCleanup)
        if (preCleaned.isNotEmpty()) {
            onLog("SYSTEM", "[SNAPVM-X11] Cleaned ${preCleaned.size} stale X11 socket/lock file(s): ${preCleaned.joinToString(", ")}")
        }
        var boundHandle: AbstractUnixX11Handle? = null
        var lastUnixBindError: Exception? = null
        val maxBindAttempts = 4
        for (attempt in 1..maxBindAttempts) {
            try {
                boundHandle = abstractUnixSocketFactory(abstractName)
                lastUnixBindError = null
                break
            } catch (e: Exception) {
                lastUnixBindError = e
                val isAddrInUse = e.message?.contains("Address already in use", ignoreCase = true) == true
                if (isAddrInUse && attempt < maxBindAttempts) {
                    val retryCleaned = cleanupStaleX11SocketsAndLocks(displayNumber, tmpDirsForSocketCleanup)
                    val cleanNote = if (retryCleaned.isNotEmpty()) " (removed ${retryCleaned.size} stale lock/socket)" else ""
                    onLog(
                        "SYSTEM",
                        "[SNAPVM-X11] Abstract Unix socket @$abstractName busy (retry $attempt/3 in 100ms)$cleanNote..."
                    )
                    runCatching { Thread.sleep(100L) }
                } else {
                    break
                }
            }
        }

        if (boundHandle != null) {
            abstractUnixHandle = boundHandle
            abstractUnixSocket = boundHandle.localServerSocket
            onLog("SYSTEM", "[SNAPVM-X11] Abstract Unix X11 socket bound: @$abstractName (DISPLAY=:$displayNumber)")
            unixAcceptJob = scope.launch(Dispatchers.IO) {
                while (running.get() && isActive) {
                    try {
                        val localSock: LocalSocket = boundHandle.acceptClient() ?: break
                        activeLocalClientSockets.add(localSock)
                        val client = X11ClientSession(
                            clientId = nextClientId.getAndIncrement(),
                            input = BufferedInputStream(localSock.inputStream, 65536),
                            output = BufferedOutputStream(localSock.outputStream, 65536),
                            closeAction = {
                                activeLocalClientSockets.remove(localSock)
                                runCatching { localSock.close() }
                            },
                            transportLabel = "Unix @$abstractName",
                            supportsMitShm = true,
                            localSocket = localSock
                        )
                        launch { handleClient(client) }
                    } catch (_: IOException) {
                        if (!running.get()) break
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }
        } else if (lastUnixBindError != null) {
            // Abstract Unix sockets may be unavailable on JVM unit tests or busy; TCP 127.0.0.1:6000 remains active.
            onLog("SYSTEM", "[SNAPVM-X11] Abstract Unix socket skipped (${lastUnixBindError.message}); using TCP $displayEnvValue")
        }

        // 3. Bind filesystem Unix domain socket at $TMPDIR/.X11-unix/X<displayNumber> if permitted
        val resolvedFsTmpDir = filesystemUnixTmpDir ?: tmpDirsForSocketCleanup.firstOrNull()
        var boundFsHandle: AbstractUnixX11Handle? = null
        var boundFsFile: File? = null
        if (resolvedFsTmpDir != null) {
            val fsDir = File(resolvedFsTmpDir, ".X11-unix")
            val fsSockTarget = File(fsDir, "X$displayNumber")
            try {
                if (fsSockTarget.exists() || java.nio.file.Files.isSymbolicLink(fsSockTarget.toPath())) {
                    runCatching { java.nio.file.Files.deleteIfExists(fsSockTarget.toPath()) }
                }
                val handle = filesystemUnixSocketFactory(fsSockTarget)
                boundFsHandle = handle
                boundFsFile = fsSockTarget
                filesystemUnixHandle = handle
                boundFilesystemUnixPath = fsSockTarget.absolutePath
                onLog("SYSTEM", "[SNAPVM-X11] Filesystem Unix X11 socket bound: ${fsSockTarget.absolutePath} (DISPLAY=:$displayNumber)")
                filesystemUnixAcceptJob = scope.launch(Dispatchers.IO) {
                    while (running.get() && isActive) {
                        try {
                            val localSock: LocalSocket = handle.acceptClient() ?: break
                            activeLocalClientSockets.add(localSock)
                            val client = X11ClientSession(
                                clientId = nextClientId.getAndIncrement(),
                                input = BufferedInputStream(localSock.inputStream, 65536),
                                output = BufferedOutputStream(localSock.outputStream, 65536),
                                closeAction = {
                                    activeLocalClientSockets.remove(localSock)
                                    runCatching { localSock.close() }
                                },
                                transportLabel = "UnixFS ${fsSockTarget.absolutePath}",
                                supportsMitShm = true,
                                localSocket = localSock
                            )
                            launch { handleClient(client) }
                        } catch (_: IOException) {
                            if (!running.get()) break
                        } catch (_: Exception) {
                            if (!running.get()) break
                        }
                    }
                }
            } catch (e: Exception) {
                boundFilesystemUnixPath = null
                onLog("SYSTEM", "[SNAPVM-X11] Filesystem Unix socket ${fsSockTarget.absolutePath} skipped (${e.message}); TCP $displayEnvValue remains active")
            }
        }

        val fsSocketFile = boundFsFile ?: File("/tmp/.X11-unix/X$displayNumber")
        val fsSocketExists = runCatching { fsSocketFile.exists() }.getOrDefault(false)
        val activeDisplayLog = if (boundHandle != null || boundFsHandle != null) ":$displayNumber / $displayEnvValue" else displayEnvValue
        onLog(
            "SYSTEM",
            "[SNAPVM-X11] Display bind summary: activeDISPLAY=$activeDisplayLog | tcp=$tcpBound (127.0.0.1:$tcpPort) | abstractUnix=${boundHandle != null} (@$abstractName) | fsUnix=${boundFsHandle != null} (${fsSocketFile.absolutePath} exists=$fsSocketExists)"
        )

        notifyFrameListeners()
        return tcpBound || abstractUnixHandle != null || abstractUnixSocket != null || filesystemUnixHandle != null
    }

    fun shutdown() = stop()

    fun stop() {
        synchronized(socketLifecycleLock) {
            val wasRunning = running.compareAndSet(true, false)
            if (!wasRunning && tcpServerSocket == null && abstractUnixSocket == null && abstractUnixHandle == null && filesystemUnixHandle == null) {
                return
            }
            try {
                recompositeChannel?.close()
                recompositeChannel = null
                compositorJob?.cancel()
                compositorJob = null
                inputEventChannel?.close()
                inputEventChannel = null
                inputDispatchJob?.cancel()
                inputDispatchJob = null
                tcpAcceptJob?.cancel()
                tcpAcceptJob = null
                unixAcceptJob?.cancel()
                unixAcceptJob = null
                filesystemUnixAcceptJob?.cancel()
                filesystemUnixAcceptJob = null

                clients.forEach { runCatching { it.close() } }
                clients.clear()
                synchronized(xidSlotLock) {
                    allocatedXidSlots.clear()
                    nextXidSlotCursor = 1
                }
                activeLocalClientSockets.forEach { runCatching { it.close() } }
                activeLocalClientSockets.clear()
                activeTcpClientSockets.forEach { runCatching { it.close() } }
                activeTcpClientSockets.clear()

                connectedClientCount = 0
                windowsMappedLogged.set(0)
                autoDismissedUacWindows.clear()
                _mappedWindowCount.value = 0
                _mappedWindows.value = emptyList()
            } finally {
                // Explicitly close TCP, abstract Unix, and filesystem Unix handles
                // before clearing references so repeat container launches never hit Address already in use.
                runCatching { filesystemUnixHandle?.close() }
                runCatching { abstractUnixHandle?.close() }
                runCatching { abstractUnixSocket?.close() }
                runCatching { tcpServerSocket?.close() }
                boundFilesystemUnixPath?.let { path ->
                    runCatching { java.nio.file.Files.deleteIfExists(File(path).toPath()) }
                }
                filesystemUnixHandle = null
                boundFilesystemUnixPath = null
                abstractUnixHandle = null
                abstractUnixSocket = null
                tcpServerSocket = null

                serverScope?.cancel()
                serverScope = null
                frameListeners.clear()
                nativeFrameListeners.clear()
                latestPresentBitmapRef.set(null)
                synchronized(fbLock) {
                    for (i in presentRing.indices) {
                        presentRing[i] = null
                        presentRingCanvases[i] = null
                    }
                    windows.values.forEach { win ->
                        win.cachedCanvas = null
                        win.backingBitmap?.let { bmp ->
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                        win.backingBitmap = null
                        win.backgroundPixmapBitmap?.let { bgBmp ->
                            if (!bgBmp.isRecycled) bgBmp.recycle()
                        }
                        win.backgroundPixmapBitmap = null
                    }
                    windows.clear()
                    pixmaps.values.forEach { pix ->
                        pix.cachedCanvas = null
                        if (!pix.bitmap.isRecycled) pix.bitmap.recycle()
                    }
                    pixmaps.clear()
                    gcs.clear()
                    xRenderEngine.clear()
                    xShmEngine.clear()
                    cachedWallpaperBitmap?.let { bmp ->
                        if (!bmp.isRecycled) bmp.recycle()
                    }
                    cachedWallpaperBitmap = null
                    if (!framebuffer.isRecycled) {
                        framebuffer.recycle()
                    }
                }
            }
            onLog("SYSTEM", "[SNAPVM-X11] Embedded X11 Display Server stopped (TCP port $tcpPort & abstract Unix socket released).")
        }
    }

    private fun enqueueInputEvent(block: () -> Unit) {
        if (!running.get()) return
        val ch = inputEventChannel
        if (ch != null) {
            ch.trySend(block)
        } else {
            // Fallback when invoked in unit tests before start(): execute off main thread if needed
            serverScope?.launch(Dispatchers.IO) { runCatching { block() } }
        }
    }

    /**
     * Injects pointer movement and button press/release events from SnapVM Studio's touch/trackpad
     * directly into Wine's active X11 window (`MotionNotify`, `ButtonPress`, `ButtonRelease`).
     * Always dispatches socket I/O off the Android Main Thread in strict FIFO order.
     */
    @Volatile
    private var relDeltaResidualX: Float = 0f

    @Volatile
    private var relDeltaResidualY: Float = 0f

    private val heldExtraX11Buttons = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /** Returns true while a guest X11 application holds an explicit pointer grab (e.g., 3D mouse-look). */
    fun hasActivePointerGrab(): Boolean = activePointerGrabWindowId != 0

    fun injectPointerEvent(x: Int, y: Int, buttonMask: Int) {
        SnapVmAdaptiveGovernor.notifyUserInput()
        val clampedX = x.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
        val clampedY = y.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
        pointerX = clampedX
        pointerY = clampedY

        enqueueInputEvent {
            dispatchPointerEventOnInputThread(clampedX, clampedY, buttonMask)
        }
    }

    /**
     * Feeds captured raw relative hardware mouse deltas (`dx`, `dy`) directly into the guest X11
     * pointer. Clamps desktop coordinates to `[0, screenWidth-1] x [0, screenHeight-1]`, and when
     * an application holds an active pointer grab (3D games / mouse-look), emits warp-safe relative
     * `MotionNotify` / `XI_Motion` deltas even when the cursor rests against a screen edge.
     */
    fun injectRelativePointerDelta(
        dx: Float,
        dy: Float,
        buttonMask: Int = pointerButtonMask
    ) {
        if (dx == 0f && dy == 0f) return
        SnapVmAdaptiveGovernor.notifyUserInput()
        val totalDx = dx + relDeltaResidualX
        val totalDy = dy + relDeltaResidualY
        val stepX = totalDx.toInt()
        val stepY = totalDy.toInt()
        relDeltaResidualX = totalDx - stepX
        relDeltaResidualY = totalDy - stepY
        if (stepX == 0 && stepY == 0) return

        val maxX = (screenWidth - 1).coerceAtLeast(0)
        val maxY = (screenHeight - 1).coerceAtLeast(0)
        val nextX = (pointerX + stepX).coerceIn(0, maxX)
        val nextY = (pointerY + stepY).coerceIn(0, maxY)
        pointerX = nextX
        pointerY = nextY

        enqueueInputEvent {
            val grabbedWin = if (activePointerGrabWindowId != 0) {
                windows[activePointerGrabWindowId]?.takeIf { isWindowViewable(it) }
            } else {
                null
            }
            if (grabbedWin != null) {
                pointerButtonMask = buttonMask
                val (absX, absY) = computeWindowAbsoluteOrigin(grabbedWin.id)
                val atEdgeX = (nextX == 0 && stepX < 0) || (nextX == maxX && stepX > 0)
                val atEdgeY = (nextY == 0 && stepY < 0) || (nextY == maxY && stepY > 0)
                val xState = vncMaskToX11State(buttonMask)
                val ts = nextX11Timestamp()
                val effRootX = if (atEdgeX) (nextX + stepX).coerceIn(-32768, 32767) else nextX
                val effRootY = if (atEdgeY) (nextY + stepY).coerceIn(-32768, 32767) else nextY
                val effEventX = (nextX - absX) + if (atEdgeX) stepX else 0
                val effEventY = (nextY - absY) + if (atEdgeY) stepY else 0
                sendPointerEventToWindow(
                    grabbedWin,
                    X11_POINTER_MOTION_MASK,
                    buildPointerEvent(
                        code = 6,
                        detail = 0,
                        timestamp = ts,
                        root = ROOT_WINDOW_ID,
                        eventWin = grabbedWin.id,
                        child = 0,
                        rootX = effRootX,
                        rootY = effRootY,
                        eventX = effEventX,
                        eventY = effEventY,
                        state = xState
                    ),
                    xi2Event = buildXi2DeviceEvent(
                        evtype = 6,
                        deviceId = 2,
                        timestamp = ts,
                        detail = 0,
                        root = ROOT_WINDOW_ID,
                        eventWin = grabbedWin.id,
                        child = 0,
                        rootX = effRootX,
                        rootY = effRootY,
                        eventX = effEventX,
                        eventY = effEventY,
                        state = xState,
                        buttonMask = buttonMask
                    )
                )
            } else {
                dispatchPointerEventOnInputThread(nextX, nextY, buttonMask)
            }
        }
    }

    /**
     * Dispatches an explicit X11 mouse button (`1`=Left, `2`=Middle, `3`=Right,
     * `4..7`=Scroll, `8`=Back, `9`=Forward) without colliding with VNC button-mask scroll bits.
     */
    fun injectX11Button(
        x11Button: Int,
        pressed: Boolean,
        x: Int = pointerX,
        y: Int = pointerY
    ) {
        SnapVmAdaptiveGovernor.notifyUserInput()
        val clampedX = x.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
        val clampedY = y.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
        pointerX = clampedX
        pointerY = clampedY

        when (x11Button) {
            1, 2, 3 -> {
                val bit = when (x11Button) {
                    1 -> 1
                    2 -> 2
                    else -> 4
                }
                enqueueInputEvent {
                    val nextMask = if (pressed) (pointerButtonMask or bit) else (pointerButtonMask and bit.inv())
                    dispatchPointerEventOnInputThread(clampedX, clampedY, nextMask)
                }
            }
            4 -> if (pressed) injectScrollWheel(clampedX, clampedY, verticalSteps = 1)
            5 -> if (pressed) injectScrollWheel(clampedX, clampedY, verticalSteps = -1)
            6 -> if (pressed) injectScrollWheel(clampedX, clampedY, horizontalSteps = 1)
            7 -> if (pressed) injectScrollWheel(clampedX, clampedY, horizontalSteps = -1)
            8, 9 -> {
                enqueueInputEvent {
                    val changed = if (pressed) {
                        heldExtraX11Buttons.add(x11Button)
                    } else {
                        heldExtraX11Buttons.remove(x11Button)
                    }
                    if (!changed) return@enqueueInputEvent
                    val targetTriple = if (activePointerGrabWindowId != 0) {
                        windows[activePointerGrabWindowId]?.takeIf { isWindowViewable(it) }?.let {
                            val (gx, gy) = computeWindowAbsoluteOrigin(it.id)
                            Triple(it, gx, gy)
                        }
                    } else {
                        null
                    } ?: findDeepestWindowAt(clampedX, clampedY)
                        ?: windows[ROOT_WINDOW_ID]?.let { Triple(it, 0, 0) }
                        ?: return@enqueueInputEvent
                    val (target, absX, absY) = targetTriple
                    val evMask = if (pressed) X11_BUTTON_PRESS_MASK else X11_BUTTON_RELEASE_MASK
                    val ts = nextX11Timestamp()
                    val stateMask = vncMaskToX11State(pointerButtonMask)
                    sendPointerEventToWindow(
                        target,
                        evMask,
                        buildPointerEvent(
                            code = if (pressed) 4 else 5,
                            detail = x11Button,
                            timestamp = ts,
                            root = ROOT_WINDOW_ID,
                            eventWin = target.id,
                            child = 0,
                            rootX = clampedX,
                            rootY = clampedY,
                            eventX = clampedX - absX,
                            eventY = clampedY - absY,
                            state = stateMask
                        ),
                        xi2Event = buildXi2DeviceEvent(
                            evtype = if (pressed) 4 else 5,
                            deviceId = 2,
                            timestamp = ts,
                            detail = x11Button,
                            root = ROOT_WINDOW_ID,
                            eventWin = target.id,
                            child = 0,
                            rootX = clampedX,
                            rootY = clampedY,
                            eventX = clampedX - absX,
                            eventY = clampedY - absY,
                            state = stateMask,
                            buttonMask = pointerButtonMask
                        )
                    )
                }
            }
        }
    }

    /** Releases all held mouse buttons (1/2/3/8/9) so uncapture or focus loss never leaves stuck presses. */
    fun releaseAllPointerButtons() {
        enqueueInputEvent {
            val clampedX = pointerX.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
            val clampedY = pointerY.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
            val extras = heldExtraX11Buttons.toList()
            heldExtraX11Buttons.clear()
            for (btn in extras) {
                val targetTriple = if (activePointerGrabWindowId != 0) {
                    windows[activePointerGrabWindowId]?.takeIf { isWindowViewable(it) }?.let {
                        val (gx, gy) = computeWindowAbsoluteOrigin(it.id)
                        Triple(it, gx, gy)
                    }
                } else {
                    null
                } ?: findDeepestWindowAt(clampedX, clampedY)
                    ?: windows[ROOT_WINDOW_ID]?.let { Triple(it, 0, 0) }
                if (targetTriple != null) {
                    val (target, absX, absY) = targetTriple
                    val ts = nextX11Timestamp()
                    val stateMask = vncMaskToX11State(pointerButtonMask)
                    sendPointerEventToWindow(
                        target,
                        X11_BUTTON_RELEASE_MASK,
                        buildPointerEvent(
                            code = 5, detail = btn, timestamp = ts,
                            root = ROOT_WINDOW_ID, eventWin = target.id, child = 0,
                            rootX = clampedX, rootY = clampedY,
                            eventX = clampedX - absX, eventY = clampedY - absY,
                            state = stateMask
                        ),
                        xi2Event = buildXi2DeviceEvent(
                            evtype = 5, deviceId = 2, timestamp = ts, detail = btn,
                            root = ROOT_WINDOW_ID, eventWin = target.id, child = 0,
                            rootX = clampedX, rootY = clampedY,
                            eventX = clampedX - absX, eventY = clampedY - absY,
                            state = stateMask, buttonMask = pointerButtonMask
                        )
                    )
                }
            }
            if ((pointerButtonMask and 0x7) != 0) {
                dispatchPointerEventOnInputThread(clampedX, clampedY, 0)
            }
        }
    }

    /**
     * Performs a complete X11 pointer click (`Motion/Enter -> settle -> ButtonPress -> hold -> ButtonRelease`)
     * sequentially on the background input executor with strictly monotonic timestamps so GTK3/XFCE menus,
     * submenus, and buttons never drop 0 ms clicks or miss hover-before-click transitions.
     */
    fun injectPointerClick(
        x: Int,
        y: Int,
        buttonMask: Int,
        settleMs: Long = 16L,
        holdMs: Long = 24L
    ) {
        SnapVmAdaptiveGovernor.notifyUserInput()
        val clampedX = x.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
        val clampedY = y.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
        pointerX = clampedX
        pointerY = clampedY

        val safeSettle = settleMs.coerceIn(0L, 60L)
        val safeHold = holdMs.coerceIn(0L, 80L)

        enqueueInputEvent {
            dispatchPointerEventOnInputThread(clampedX, clampedY, 0)
            if (safeSettle > 0L) {
                runCatching { Thread.sleep(safeSettle) }
            }
            dispatchPointerEventOnInputThread(clampedX, clampedY, buttonMask)
            if (safeHold > 0L) {
                runCatching { Thread.sleep(safeHold) }
            }
            dispatchPointerEventOnInputThread(clampedX, clampedY, 0)
        }
    }

    private fun dispatchPointerEventOnInputThread(clampedX: Int, clampedY: Int, buttonMask: Int) {
            val prevMask = pointerButtonMask
            pointerX = clampedX
            pointerY = clampedY
            pointerButtonMask = buttonMask
            val leftWasDown = (prevMask and 1) != 0
            val leftIsDown = (buttonMask and 1) != 0

            // Handle active SnapVM bottom-right edge resize
            val activeResizeId = resizeWindowId
            if (activeResizeId != 0) {
                if (leftIsDown) {
                    val resized = windows[activeResizeId]
                    if (resized != null && resized.mapped && !resized.minimized) {
                        val newW = (resizeOrigW + (clampedX - resizeStartX)).coerceIn(220, framebuffer.width - resized.x)
                        val newH = (resizeOrigH + (clampedY - resizeStartY)).coerceIn(120, framebuffer.height - resized.y)
                        if (newW != resized.width || newH != resized.height) {
                            resized.width = newW
                            resized.height = newH
                            resized.isMaximized = false
                            sendEventToWindow(
                                resized,
                                buildConfigureNotifyEvent(
                                    resized.id, resized.id, 0,
                                    resized.x, resized.y, resized.width, resized.height,
                                    resized.overrideRedirect
                                )
                            )
                            sendEventToWindow(resized, buildExposeEvent(resized.id, 0, 0, resized.width, resized.height))
                            recompositeVisibleWindows()
                        }
                    } else {
                        resizeWindowId = 0
                    }
                    return
                } else {
                    resizeWindowId = 0
                    return
                }
            }

            // Handle active SnapVM dialog/window titlebar drag + live Aero Snap zone preview
            val activeDragId = dragWindowId
            if (activeDragId != 0) {
                if (leftIsDown) {
                    val dragged = windows[activeDragId]
                    if (dragged != null && dragged.mapped && !dragged.minimized) {
                        val tbH = getTitlebarHeight()
                        val maxX = (framebuffer.width - 48).coerceAtLeast(0)
                        val maxY = (framebuffer.height - 32).coerceAtLeast(tbH)
                        dragged.x = (clampedX - dragOffsetX).coerceIn(-dragged.width / 2, maxX)
                        dragged.y = (clampedY - dragOffsetY).coerceIn(tbH, maxY)
                        dragged.isMaximized = false
                        activeSnapPreviewZone = if (!dragged.isDialogWindow) {
                            when {
                                clampedY <= tbH + 8 -> SnapZone.MAXIMIZE
                                clampedX <= 24 -> SnapZone.LEFT
                                clampedX >= framebuffer.width - 24 -> SnapZone.RIGHT
                                else -> SnapZone.NONE
                            }
                        } else {
                            SnapZone.NONE
                        }
                        sendEventToWindow(
                            dragged,
                            buildConfigureNotifyEvent(
                                dragged.id,
                                dragged.id,
                                0,
                                dragged.x,
                                dragged.y,
                                dragged.width,
                                dragged.height,
                                dragged.overrideRedirect
                            )
                        )
                        recompositeVisibleWindows()
                    } else {
                        dragWindowId = 0
                        activeSnapPreviewZone = SnapZone.NONE
                    }
                    return
                } else {
                    val pendingSnap = activeSnapPreviewZone
                    dragWindowId = 0
                    activeSnapPreviewZone = SnapZone.NONE
                    if (pendingSnap != SnapZone.NONE) {
                        when (pendingSnap) {
                            SnapZone.LEFT -> snapWindowLeftInternal(activeDragId)
                            SnapZone.RIGHT -> snapWindowRightInternal(activeDragId)
                            SnapZone.MAXIMIZE -> toggleMaximizeWindowInternal(activeDragId)
                            SnapZone.NONE -> Unit
                        }
                    } else {
                        recompositeVisibleWindows()
                    }
                    return
                }
            }

            // Hit-test SnapVM titlebars & caption buttons (Pin / Snap / Minimize / Maximize / Close) + bottom-right resize grip
            if (!leftWasDown && leftIsDown) {
                val titlebarHit = findTopLevelTitlebarAt(clampedX, clampedY)
                if (titlebarHit != null) {
                    val btnW = getCaptionBtnWidth()
                    val closeW = getCloseBtnWidth()
                    val rightEdge = titlebarHit.x + titlebarHit.width
                    val closeBtnLeft = rightEdge - closeW
                    val maxBtnLeft = closeBtnLeft - btnW
                    val minBtnLeft = maxBtnLeft - btnW
                    val snapBtnLeft = minBtnLeft - btnW
                    val pinBtnLeft = snapBtnLeft - btnW
                    val hasMinMax = !titlebarHit.isDialogWindow && titlebarHit.width >= (closeW + btnW * 2)
                    val hasSnap = !titlebarHit.isDialogWindow && activeEraTheme.supportsSnapLayouts && titlebarHit.width >= (closeW + btnW * 3)
                    val hasPin = !titlebarHit.isDialogWindow && titlebarHit.width >= (closeW + btnW * 4)
                    when {
                        clampedX >= closeBtnLeft -> closeWindowGracefully(titlebarHit)
                        hasMinMax && clampedX >= maxBtnLeft -> toggleMaximizeWindowInternal(titlebarHit.id)
                        hasMinMax && clampedX >= minBtnLeft -> toggleMinimizeWindow(titlebarHit.id)
                        hasSnap && clampedX >= snapBtnLeft -> cycleSnapWindowInternal(titlebarHit.id)
                        hasPin && clampedX >= pinBtnLeft -> toggleAlwaysOnTopInternal(titlebarHit.id)
                        else -> {
                            val nowMs = System.currentTimeMillis()
                            val isDoubleTap = !titlebarHit.isDialogWindow &&
                                lastTitlebarTapWindowId == titlebarHit.id &&
                                (nowMs - lastTitlebarTapTimeMs) in 1L..350L
                            if (isDoubleTap) {
                                lastTitlebarTapTimeMs = 0L
                                lastTitlebarTapWindowId = 0
                                dragWindowId = 0
                                toggleMaximizeWindowInternal(titlebarHit.id)
                            } else {
                                lastTitlebarTapTimeMs = nowMs
                                lastTitlebarTapWindowId = titlebarHit.id
                                applyFocusAndRaise(titlebarHit.id)
                                dragWindowId = titlebarHit.id
                                dragOffsetX = clampedX - titlebarHit.x
                                dragOffsetY = clampedY - titlebarHit.y
                            }
                        }
                    }
                    return
                }
                val resizeHit = findTopLevelResizeGripAt(clampedX, clampedY)
                if (resizeHit != null) {
                    applyFocusAndRaise(resizeHit.id)
                    resizeWindowId = resizeHit.id
                    resizeStartX = clampedX
                    resizeStartY = clampedY
                    resizeOrigW = resizeHit.width
                    resizeOrigH = resizeHit.height
                    return
                }
            }

            val rawHit = resolvePointerTargetAt(clampedX, clampedY)
                ?: (windows[ROOT_WINDOW_ID]?.let { Triple(it, 0, 0) } ?: return)
            val isExplicitGrab = activePointerGrabWindowId != 0
            val activeImplicitWin = if (!isExplicitGrab && implicitButtonGrabWindowId != 0) {
                windows[implicitButtonGrabWindowId]?.takeIf { isWindowViewable(it) }
                    ?: run {
                        implicitButtonGrabWindowId = 0
                        null
                    }
            } else {
                null
            }
            val effectiveHit = if (activeImplicitWin != null) {
                val (gAbsX, gAbsY) = computeWindowAbsoluteOrigin(activeImplicitWin.id)
                Triple(activeImplicitWin, gAbsX, gAbsY)
            } else {
                rawHit
            }
            val (target, absX, absY) = effectiveHit
            val xState = vncMaskToX11State(buttonMask)
            val ts = nextX11Timestamp()

            // Emit LeaveNotify (8) / EnterNotify (7) when crossing between windows (including InputOnly GtkButton event_windows)
            val prevPtrId = lastPointerWindowId
            if (prevPtrId != target.id) {
                if (prevPtrId != ROOT_WINDOW_ID) {
                    windows[prevPtrId]?.let { prevWin ->
                        if (prevWin.mapped && !prevWin.minimized) {
                            val (pAbsX, pAbsY) = computeWindowAbsoluteOrigin(prevWin.id)
                            sendPointerEventToWindow(
                                prevWin,
                                X11_LEAVE_WINDOW_MASK,
                                buildCrossingEvent(
                                    code = 8, // LeaveNotify
                                    detail = 3, // NotifyNonlinear
                                    timestamp = ts,
                                    root = ROOT_WINDOW_ID,
                                    eventWin = prevWin.id,
                                    child = 0,
                                    rootX = clampedX,
                                    rootY = clampedY,
                                    eventX = clampedX - pAbsX,
                                    eventY = clampedY - pAbsY,
                                    state = xState
                                )
                            )
                        }
                    }
                }
                lastPointerWindowId = target.id
                if (target.id != ROOT_WINDOW_ID) {
                    sendPointerEventToWindow(
                        target,
                        X11_ENTER_WINDOW_MASK,
                        buildCrossingEvent(
                            code = 7, // EnterNotify
                            detail = 3, // NotifyNonlinear
                            timestamp = ts,
                            root = ROOT_WINDOW_ID,
                            eventWin = target.id,
                            child = 0,
                            rootX = clampedX,
                            rootY = clampedY,
                            eventX = clampedX - absX,
                            eventY = clampedY - absY,
                            state = xState
                        )
                    )
                }
            }

            // MotionNotify (opcode 6) — propagate up ancestor chain to the window selecting motion masks
            val motionMask = X11_POINTER_MOTION_MASK or
                (if (buttonMask != 0) X11_BUTTON_MOTION_MASK else 0) or
                (if ((buttonMask and 1) != 0) X11_BUTTON1_MOTION_MASK else 0) or
                (if ((buttonMask and 2) != 0) X11_BUTTON2_MOTION_MASK else 0) or
                (if ((buttonMask and 4) != 0) X11_BUTTON3_MOTION_MASK else 0)
            val (motionTriple, motionChild) = if (isExplicitGrab || activeImplicitWin != null) {
                effectiveHit to 0
            } else {
                resolveEventTargetForMask(effectiveHit, motionMask)
            }
            val (motionWin, motionAbsX, motionAbsY) = motionTriple
            sendPointerEventToWindow(
                motionWin,
                motionMask,
                buildPointerEvent(
                    code = 6,
                    detail = 0,
                    timestamp = ts,
                    root = ROOT_WINDOW_ID,
                    eventWin = motionWin.id,
                    child = motionChild,
                    rootX = clampedX,
                    rootY = clampedY,
                    eventX = clampedX - motionAbsX,
                    eventY = clampedY - motionAbsY,
                    state = xState
                ),
                xi2Event = buildXi2DeviceEvent(
                    evtype = 6, // XI_Motion
                    deviceId = 2,
                    timestamp = ts,
                    detail = 0,
                    root = ROOT_WINDOW_ID,
                    eventWin = motionWin.id,
                    child = motionChild,
                    rootX = clampedX,
                    rootY = clampedY,
                    eventX = clampedX - motionAbsX,
                    eventY = clampedY - motionAbsY,
                    state = xState,
                    buttonMask = buttonMask
                )
            )

            // Button transitions: VNC bits 0=Left(1), 1=Middle(2), 2=Right(3), 3=WheelUp(4), 4=WheelDown(5)
            // X11 protocol requires ButtonPress/ButtonRelease `state` to reflect the mask JUST PRIOR to the event,
            // and activates an implicit active pointer grab on ButtonPress until all buttons are released.
            var runningMask = prevMask
            for (bit in 0..4) {
                val bitFlag = 1 shl bit
                val wasDown = (prevMask and bitFlag) != 0
                val isDown = (buttonMask and bitFlag) != 0
                if (wasDown != isDown) {
                    val xButton = bit + 1
                    val priorState = vncMaskToX11State(runningMask)
                    val buttonEventMask = if (isDown) X11_BUTTON_PRESS_MASK else X11_BUTTON_RELEASE_MASK
                    val (btnTriple, btnChild) = if (isExplicitGrab || activeImplicitWin != null) {
                        effectiveHit to 0
                    } else {
                        resolveEventTargetForMask(rawHit, buttonEventMask)
                    }
                    val (btnWin, btnAbsX, btnAbsY) = btnTriple
                    if (isDown && !isExplicitGrab && implicitButtonGrabWindowId == 0 && bit <= 2) {
                        implicitButtonGrabWindowId = btnWin.id
                    }
                    val topFocusCandidate = resolveTopLevelFocusableAncestor(btnWin)
                    if (isDown && topFocusCandidate != null && focusedWindowId != topFocusCandidate.id) {
                        val prevFocus = focusedWindowId
                        if (prevFocus != ROOT_WINDOW_ID && prevFocus != topFocusCandidate.id) {
                            windows[prevFocus]?.let { prevWin ->
                                sendEventToWindow(prevWin, buildFocusOutEvent(prevWin.id))
                            }
                        }
                        focusedWindowId = topFocusCandidate.id
                        updateRootActiveWindowProperty(topFocusCandidate.id)
                        sendEventToWindow(topFocusCandidate, buildFocusInEvent(topFocusCandidate.id))
                        publishMappedWindowsSnapshot()
                    }
                    val btnTs = nextX11Timestamp()
                    sendPointerEventToWindow(
                        btnWin,
                        buttonEventMask,
                        buildPointerEvent(
                            code = if (isDown) 4 else 5, // ButtonPress = 4, ButtonRelease = 5
                            detail = xButton,
                            timestamp = btnTs,
                            root = ROOT_WINDOW_ID,
                            eventWin = btnWin.id,
                            child = btnChild,
                            rootX = clampedX,
                            rootY = clampedY,
                            eventX = clampedX - btnAbsX,
                            eventY = clampedY - btnAbsY,
                            state = priorState
                        ),
                        xi2Event = buildXi2DeviceEvent(
                            evtype = if (isDown) 4 else 5, // XI_ButtonPress / XI_ButtonRelease
                            deviceId = 2,
                            timestamp = btnTs,
                            detail = xButton,
                            root = ROOT_WINDOW_ID,
                            eventWin = btnWin.id,
                            child = btnChild,
                            rootX = clampedX,
                            rootY = clampedY,
                            eventX = clampedX - btnAbsX,
                            eventY = clampedY - btnAbsY,
                            state = priorState,
                            buttonMask = runningMask
                        )
                    )
                    runningMask = if (isDown) (runningMask or bitFlag) else (runningMask and bitFlag.inv())
                }
            }
            if ((buttonMask and 0x7) == 0) {
                implicitButtonGrabWindowId = 0
            }
    }

    data class TouchPointerSample(
        val pointerId: Int,
        val x: Int,
        val y: Int,
        val pressed: Boolean
    )

    /**
     * Presses or releases a mouse button at the current pointer coordinates without warping the cursor.
     */
    fun injectPointerButtonState(buttonBit: Int, pressed: Boolean) {
        val nextMask = if (pressed) {
            pointerButtonMask or buttonBit
        } else {
            pointerButtonMask and buttonBit.inv()
        }
        injectPointerEvent(pointerX, pointerY, nextMask)
    }

    /**
     * Forwards multi-touch pointer frames from `[SNAPVM-X11]` Android Compose gestures into Wine 10/11:
     * updates primary pointer motion, dispatches 2-finger pinch/scroll wheel or 2-finger tap right-click,
     * and keeps socket I/O off the UI thread via `enqueueInputEvent`.
     */
    fun injectMultiTouchEvent(pointers: List<TouchPointerSample>) {
        if (pointers.isEmpty()) return
        val snapshot = pointers.toList()
        enqueueInputEvent {
            val activePointers = snapshot.filter { it.pressed }
            val primary = activePointers.firstOrNull() ?: snapshot.first()
            val clampedX = primary.x.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
            val clampedY = primary.y.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
            val targetTriple = findDeepestWindowAt(clampedX, clampedY)
                ?: windows[ROOT_WINDOW_ID]?.let { Triple(it, 0, 0) }
                ?: return@enqueueInputEvent
            val (target, absX, absY) = targetTriple
            val ts = (System.currentTimeMillis() and 0xFFFFFFFFL).toInt()

            if (activePointers.size >= 2) {
                val p1 = activePointers[0]
                val p2 = activePointers[1]
                val midX = ((p1.x + p2.x) / 2).coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
                val midY = ((p1.y + p2.y) / 2).coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
                val deltaY = midY - pointerY
                pointerX = midX
                pointerY = midY
                val stateMask = vncMaskToX11State(pointerButtonMask)
                sendEventToWindow(
                    target,
                    buildPointerEvent(
                        code = 6,
                        detail = 0,
                        timestamp = ts,
                        root = ROOT_WINDOW_ID,
                        eventWin = target.id,
                        child = 0,
                        rootX = midX,
                        rootY = midY,
                        eventX = midX - absX,
                        eventY = midY - absY,
                        state = stateMask
                    )
                )
                if (kotlin.math.abs(deltaY) >= 18) {
                    val scrollBtn = if (deltaY < 0) 4 else 5
                    sendEventToWindow(
                        target,
                        buildPointerEvent(
                            code = 4,
                            detail = scrollBtn,
                            timestamp = ts,
                            root = ROOT_WINDOW_ID,
                            eventWin = target.id,
                            child = 0,
                            rootX = midX,
                            rootY = midY,
                            eventX = midX - absX,
                            eventY = midY - absY,
                            state = stateMask
                        )
                    )
                    sendEventToWindow(
                        target,
                        buildPointerEvent(
                            code = 5,
                            detail = scrollBtn,
                            timestamp = ts + 1,
                            root = ROOT_WINDOW_ID,
                            eventWin = target.id,
                            child = 0,
                            rootX = midX,
                            rootY = midY,
                            eventX = midX - absX,
                            eventY = midY - absY,
                            state = stateMask
                        )
                    )
                }
            } else {
                pointerX = clampedX
                pointerY = clampedY
                val mask = if (primary.pressed) (pointerButtonMask or 1) else (pointerButtonMask and 1.inv())
                val stateMask = vncMaskToX11State(mask)
                sendEventToWindow(
                    target,
                    buildPointerEvent(
                        code = 6,
                        detail = 0,
                        timestamp = ts,
                        root = ROOT_WINDOW_ID,
                        eventWin = target.id,
                        child = 0,
                        rootX = clampedX,
                        rootY = clampedY,
                        eventX = clampedX - absX,
                        eventY = clampedY - absY,
                        state = stateMask
                    )
                )
            }
        }
    }

    /**
     * Injects an X11 KeySym key press/release event from SnapVM Studio's keyboard / macros / 6 game controllers
     * directly into Wine (`KeyPress = 2`, `KeyRelease = 3`).
     * Always dispatches socket I/O off the Android Main Thread in strict FIFO order.
     */
    fun injectKeyEvent(keySym: Int, down: Boolean) {
        SnapVmAdaptiveGovernor.notifyUserInput()
        enqueueInputEvent {
            val keycode = keySymToX11Keycode(keySym)
            if (keycode == 0) {
                return@enqueueInputEvent
            }
            val target = windows[focusedWindowId] ?: windows[ROOT_WINDOW_ID] ?: return@enqueueInputEvent
            val (absX, absY) = computeWindowAbsoluteOrigin(target.id)
            val ts = nextX11Timestamp()
            // X11 semantics: KeyPress/KeyRelease state reflects modifiers BEFORE the transition.
            val stateBefore = vncMaskToX11State(pointerButtonMask)
            updateKeyModifierMask(keySym, down)
            val coreCode = if (down) 2 else 3
            val coreEv = buildPointerEvent(
                code = coreCode,
                detail = keycode,
                timestamp = ts,
                root = ROOT_WINDOW_ID,
                eventWin = target.id,
                child = 0,
                rootX = pointerX,
                rootY = pointerY,
                eventX = pointerX - absX,
                eventY = pointerY - absY,
                state = stateBefore
            )
            val xi2KeyEv = buildXi2DeviceEvent(
                evtype = coreCode, // XI_KeyPress = 2, XI_KeyRelease = 3
                deviceId = 3,
                timestamp = ts,
                detail = keycode,
                root = ROOT_WINDOW_ID,
                eventWin = target.id,
                child = 0,
                rootX = pointerX,
                rootY = pointerY,
                eventX = pointerX - absX,
                eventY = pointerY - absY,
                state = stateBefore,
                buttonMask = pointerButtonMask
            )
            val xi2Bit = 1 shl coreCode
            var xi2Delivered = 0
            val xi2Clients = HashSet<X11ClientSession>()
            for ((subClient, mask) in target.xi2EventMasks) {
                if (!subClient.closed.get() && (mask and xi2Bit) != 0) {
                    subClient.sendGenericEvent(xi2KeyEv)
                    xi2Clients.add(subClient)
                    xi2Delivered++
                }
            }
            val coreMaskBit = if (down) 0x00000001 else 0x00000002 // KeyPressMask / KeyReleaseMask
            var coreDelivered = 0
            for ((subClient, mask) in target.clientEventMasks) {
                if (subClient !in xi2Clients && !subClient.closed.get() && (mask and coreMaskBit) != 0) {
                    subClient.sendEvent(coreEv)
                    coreDelivered++
                }
            }
            if (xi2Delivered == 0 && coreDelivered == 0) {
                sendEventToWindow(target, coreEv)
            }
        }
    }

    /**
     * Tracks X11 modifier state bits for held modifier keys (`ShiftMask`, `LockMask`, `ControlMask`,
     * `Mod1Mask` Alt, `Mod2Mask` NumLock, `Mod4Mask` Super, `Mod5Mask` AltGr/ISO_Level3_Shift).
     */
    private fun updateKeyModifierMask(keySym: Int, down: Boolean) {
        when (keySym) {
            0xFFE5 -> if (down) keyModifierMask = keyModifierMask xor 0x02 // Caps_Lock (LockMask)
            0xFF7F -> if (down) keyModifierMask = keyModifierMask xor 0x10 // Num_Lock (Mod2Mask)
            else -> {
                val bit = keySymToModifierMaskBit(keySym)
                if (bit != 0) {
                    keyModifierMask = if (down) (keyModifierMask or bit) else (keyModifierMask and bit.inv())
                }
            }
        }
    }

    /**
     * Dispatches X11 scroll wheel impulses (`Button4` up, `Button5` down, `Button6` left, `Button7` right)
     * strictly off the main thread for Precision Trackpad 2-finger scrolling and hardware mice.
     */
    fun injectScrollWheel(x: Int, y: Int, verticalSteps: Int = 0, horizontalSteps: Int = 0) {
        if (verticalSteps == 0 && horizontalSteps == 0) return
        SnapVmAdaptiveGovernor.notifyUserInput()
        enqueueInputEvent {
            val clampedX = x.coerceIn(0, (screenWidth - 1).coerceAtLeast(0))
            val clampedY = y.coerceIn(0, (screenHeight - 1).coerceAtLeast(0))
            pointerX = clampedX
            pointerY = clampedY
            val targetTriple = findDeepestWindowAt(clampedX, clampedY)
                ?: windows[ROOT_WINDOW_ID]?.let { Triple(it, 0, 0) }
                ?: return@enqueueInputEvent
            val (target, absX, absY) = targetTriple
            val stateMask = vncMaskToX11State(pointerButtonMask)

            fun emitScrollButton(btn: Int, steps: Int) {
                val count = kotlin.math.abs(steps).coerceAtMost(8)
                repeat(count) {
                    val pressTs = nextX11Timestamp()
                    sendPointerEventToWindow(
                        target,
                        X11_BUTTON_PRESS_MASK,
                        buildPointerEvent(
                            code = 4, detail = btn, timestamp = pressTs,
                            root = ROOT_WINDOW_ID, eventWin = target.id, child = 0,
                            rootX = clampedX, rootY = clampedY,
                            eventX = clampedX - absX, eventY = clampedY - absY,
                            state = stateMask
                        ),
                        xi2Event = buildXi2DeviceEvent(
                            evtype = 4, deviceId = 2, timestamp = pressTs, detail = btn,
                            root = ROOT_WINDOW_ID, eventWin = target.id, child = 0,
                            rootX = clampedX, rootY = clampedY,
                            eventX = clampedX - absX, eventY = clampedY - absY,
                            state = stateMask, buttonMask = pointerButtonMask
                        )
                    )
                    val relTs = nextX11Timestamp()
                    sendPointerEventToWindow(
                        target,
                        X11_BUTTON_RELEASE_MASK,
                        buildPointerEvent(
                            code = 5, detail = btn, timestamp = relTs,
                            root = ROOT_WINDOW_ID, eventWin = target.id, child = 0,
                            rootX = clampedX, rootY = clampedY,
                            eventX = clampedX - absX, eventY = clampedY - absY,
                            state = stateMask
                        ),
                        xi2Event = buildXi2DeviceEvent(
                            evtype = 5, deviceId = 2, timestamp = relTs, detail = btn,
                            root = ROOT_WINDOW_ID, eventWin = target.id, child = 0,
                            rootX = clampedX, rootY = clampedY,
                            eventX = clampedX - absX, eventY = clampedY - absY,
                            state = stateMask, buttonMask = pointerButtonMask
                        )
                    )
                }
            }

            if (verticalSteps != 0) {
                emitScrollButton(if (verticalSteps > 0) 4 else 5, verticalSteps)
            }
            if (horizontalSteps != 0) {
                emitScrollButton(if (horizontalSteps > 0) 6 else 7, horizontalSteps)
            }
        }
    }

    /**
     * Releases all modifier keys (Shift, Ctrl, Alt, Super) and any latched pointer buttons whenever
     * Quick Menu opens or the Activity pauses, preventing stuck modifiers in X11/Linux/Wine apps.
     */
    fun releaseAllModifierKeys() {
        val modifierSyms = intArrayOf(
            0xFFE1, // Shift_L
            0xFFE2, // Shift_R
            0xFFE3, // Control_L
            0xFFE4, // Control_R
            0xFFE9, // Alt_L
            0xFFEA, // Alt_R
            0xFFEB, // Super_L
            0xFFEC, // Super_R
            0xFE03  // ISO_Level3_Shift (AltGr)
        )
        enqueueInputEvent {
            if (pointerButtonMask != 0) {
                pointerButtonMask = 0
            }
            keyModifierMask = 0
            val target = windows[focusedWindowId] ?: windows[ROOT_WINDOW_ID] ?: return@enqueueInputEvent
            var ts = (System.currentTimeMillis() and 0xFFFFFFFFL).toInt()
            for (sym in modifierSyms) {
                val keycode = keySymToX11Keycode(sym)
                sendEventToWindow(
                    target,
                    buildPointerEvent(
                        code = 3, // KeyRelease
                        detail = keycode,
                        timestamp = ts++,
                        root = ROOT_WINDOW_ID,
                        eventWin = target.id,
                        child = 0,
                        rootX = pointerX,
                        rootY = pointerY,
                        eventX = pointerX - target.x,
                        eventY = pointerY - target.y,
                        state = 0
                    )
                )
            }
        }
    }

    fun focusAndRaiseWindow(windowId: Int) {
        val block = {
            applyFocusAndRaise(windowId)
        }
        if (running.get()) {
            enqueueInputEvent(block)
        } else {
            block()
        }
    }

    fun closeWindowById(windowId: Int) {
        val block: () -> Unit = {
            windows[windowId]?.let { win -> closeWindowGracefully(win) }
        }
        if (running.get()) {
            enqueueInputEvent(block)
        } else {
            block()
        }
    }

    fun toggleMinimizeWindow(windowId: Int) {
        val block = {
            val win = windows[windowId]
            if (win != null) {
                if (win.minimized) {
                    applyFocusAndRaise(windowId)
                } else {
                    win.minimized = true
                    if (focusedWindowId == windowId) {
                        val nextFocus = windows.values.firstOrNull {
                            it.id != ROOT_WINDOW_ID && it.id != windowId &&
                                it.mapped && !it.minimized && !it.inputOnly && !it.overrideRedirect
                        }?.id ?: ROOT_WINDOW_ID
                        focusedWindowId = nextFocus
                        updateRootActiveWindowProperty(nextFocus)
                    }
                    recompositeVisibleWindows()
                    publishMappedWindowsSnapshot()
                }
            }
        }
        if (running.get()) {
            enqueueInputEvent(block)
        } else {
            block()
        }
    }

    private fun applyFocusAndRaise(windowId: Int) {
        val win = windows[windowId] ?: return
        val prevFocus = focusedWindowId
        if (prevFocus != ROOT_WINDOW_ID && prevFocus != windowId) {
            windows[prevFocus]?.let { prevWin ->
                sendEventToWindow(prevWin, buildFocusOutEvent(prevWin.id))
            }
        }
        win.minimized = false
        if (hasHostWindowDecorations()) {
            val parent = windows[win.parentId]
            if (parent != null) {
                parent.children.remove(windowId)
                when {
                    win.isDesktopWindow || win.isBelowLayer || hasShellChildOfType(win, desktopOnly = true) -> {
                        parent.children.add(0, windowId)
                    }
                    win.alwaysOnTop || win.isDockWindow || hasShellChildOfType(win, dockOnly = true) -> {
                        parent.children.add(windowId)
                    }
                    else -> {
                        val firstTopIdx = parent.children.indexOfFirst { cid ->
                            val cw = windows[cid]
                            cw != null && (cw.alwaysOnTop || cw.isDockWindow || hasShellChildOfType(cw, dockOnly = true))
                        }
                        if (firstTopIdx >= 0) {
                            parent.children.add(firstTopIdx, windowId)
                        } else {
                            parent.children.add(windowId)
                        }
                    }
                }
            }
        }
        focusedWindowId = windowId
        updateRootActiveWindowProperty(windowId)
        sendEventToWindow(
            win,
            buildConfigureNotifyEvent(win.id, win.id, 0, win.x, win.y, win.width, win.height, win.overrideRedirect)
        )
        sendEventToWindow(win, buildFocusInEvent(win.id))
        sendEventToWindow(win, buildExposeEvent(win.id, 0, 0, win.width, win.height))
        recompositeVisibleWindows()
        publishMappedWindowsSnapshot()
    }

    fun toggleMaximizeWindow(windowId: Int) {
        val block = { toggleMaximizeWindowInternal(windowId) }
        if (running.get()) enqueueInputEvent(block) else block()
    }

    fun snapWindowLeft(windowId: Int) {
        val block = { snapWindowLeftInternal(windowId) }
        if (running.get()) enqueueInputEvent(block) else block()
    }

    fun snapWindowRight(windowId: Int) {
        val block = { snapWindowRightInternal(windowId) }
        if (running.get()) enqueueInputEvent(block) else block()
    }

    fun toggleAlwaysOnTop(windowId: Int) {
        val block = { toggleAlwaysOnTopInternal(windowId) }
        if (running.get()) enqueueInputEvent(block) else block()
    }

    fun tileAllWindows() {
        val block = { tileAllWindowsInternal() }
        if (running.get()) enqueueInputEvent(block) else block()
    }

    fun cascadeAllWindows() {
        val block = { cascadeAllWindowsInternal() }
        if (running.get()) enqueueInputEvent(block) else block()
    }

    fun minimizeAllWindows() {
        val block = { minimizeAllWindowsInternal() }
        if (running.get()) enqueueInputEvent(block) else block()
    }

    private fun savePreSnapBoundsIfNeeded(win: XWindow) {
        if (!win.isMaximized && win.savedWidth <= 0) {
            win.savedX = win.x
            win.savedY = win.y
            win.savedWidth = win.width
            win.savedHeight = win.height
        }
    }

    private fun snapWindowLeftInternal(windowId: Int) {
        val win = windows[windowId] ?: return
        if (win.isDialogWindow || isFramelessOrShellWindow(win)) return
        val wa = currentWorkArea()
        val tbH = getTitlebarHeight()
        savePreSnapBoundsIfNeeded(win)
        win.x = wa.x
        win.y = wa.y + tbH
        win.width = (wa.width / 2).coerceAtLeast(220)
        win.height = (wa.height - tbH).coerceAtLeast(120)
        win.isMaximized = false
        applyFocusAndRaise(windowId)
    }

    private fun snapWindowRightInternal(windowId: Int) {
        val win = windows[windowId] ?: return
        if (win.isDialogWindow || isFramelessOrShellWindow(win)) return
        val wa = currentWorkArea()
        val tbH = getTitlebarHeight()
        savePreSnapBoundsIfNeeded(win)
        val halfW = wa.width / 2
        win.x = wa.x + halfW
        win.y = wa.y + tbH
        win.width = (wa.width - halfW).coerceAtLeast(220)
        win.height = (wa.height - tbH).coerceAtLeast(120)
        win.isMaximized = false
        applyFocusAndRaise(windowId)
    }

    private fun cycleSnapWindowInternal(windowId: Int) {
        val win = windows[windowId] ?: return
        val tbH = getTitlebarHeight()
        val halfW = framebuffer.width / 2
        val isLeftSnapped = win.x <= 4 && kotlin.math.abs(win.width - halfW) <= 16
        val isRightSnapped = kotlin.math.abs(win.x - halfW) <= 16 && kotlin.math.abs(win.width - (framebuffer.width - halfW)) <= 16
        when {
            !isLeftSnapped && !isRightSnapped -> snapWindowLeftInternal(windowId)
            isLeftSnapped -> snapWindowRightInternal(windowId)
            else -> {
                if (win.savedWidth >= 220 && win.savedHeight >= 120) {
                    win.x = win.savedX.coerceIn(8, (framebuffer.width - 120).coerceAtLeast(8))
                    win.y = win.savedY.coerceIn(tbH + 4, (framebuffer.height - 80).coerceAtLeast(tbH + 4))
                    win.width = win.savedWidth.coerceIn(220, framebuffer.width)
                    win.height = win.savedHeight.coerceIn(120, (framebuffer.height - tbH).coerceAtLeast(120))
                    win.isMaximized = false
                    applyFocusAndRaise(windowId)
                } else {
                    toggleMaximizeWindowInternal(windowId)
                }
            }
        }
    }

    private fun toggleAlwaysOnTopInternal(windowId: Int) {
        val win = windows[windowId] ?: return
        win.alwaysOnTop = !win.alwaysOnTop
        applyFocusAndRaise(windowId)
    }

    private fun tileAllWindowsInternal() {
        val root = windows[ROOT_WINDOW_ID] ?: return
        val visibleWins = root.children.mapNotNull { cid ->
            windows[cid]?.takeIf {
                shouldDrawSnapVmTitlebar(it) && !it.isDialogWindow
            }
        }
        if (visibleWins.isEmpty()) return
        val tbH = getTitlebarHeight()
        val cols = when {
            visibleWins.size == 1 -> 1
            visibleWins.size <= 4 -> 2
            else -> 3
        }
        val rows = ((visibleWins.size + cols - 1) / cols).coerceAtLeast(1)
        val cellW = (framebuffer.width / cols).coerceAtLeast(220)
        val cellH = ((framebuffer.height - tbH) / rows).coerceAtLeast(140)
        visibleWins.forEachIndexed { idx, win ->
            val col = idx % cols
            val row = idx / cols
            win.isMaximized = false
            win.x = col * cellW
            win.y = tbH + (row * cellH)
            win.width = (cellW - 4).coerceAtLeast(200)
            win.height = (cellH - tbH - 2).coerceAtLeast(100)
            sendEventToWindow(win, buildConfigureNotifyEvent(win.id, win.id, 0, win.x, win.y, win.width, win.height, win.overrideRedirect))
            sendEventToWindow(win, buildExposeEvent(win.id, 0, 0, win.width, win.height))
        }
        recompositeVisibleWindows()
        publishMappedWindowsSnapshot()
    }

    private fun cascadeAllWindowsInternal() {
        val root = windows[ROOT_WINDOW_ID] ?: return
        val visibleWins = root.children.mapNotNull { cid ->
            windows[cid]?.takeIf { shouldDrawSnapVmTitlebar(it) }
        }
        if (visibleWins.isEmpty()) return
        val tbH = getTitlebarHeight()
        visibleWins.forEachIndexed { idx, win ->
            val step = 32 * (idx % 7)
            val targetW = win.width.coerceIn(280, (framebuffer.width - 96).coerceAtLeast(320))
            val targetH = win.height.coerceIn(180, (framebuffer.height - tbH - 80).coerceAtLeast(220))
            win.isMaximized = false
            win.x = (28 + step).coerceIn(8, (framebuffer.width - targetW - 8).coerceAtLeast(8))
            win.y = (tbH + 16 + step).coerceIn(
                tbH + 4,
                (framebuffer.height - targetH - 8).coerceAtLeast(tbH + 4)
            )
            win.width = targetW
            win.height = targetH
            sendEventToWindow(win, buildConfigureNotifyEvent(win.id, win.id, 0, win.x, win.y, win.width, win.height, win.overrideRedirect))
            sendEventToWindow(win, buildExposeEvent(win.id, 0, 0, win.width, win.height))
        }
        recompositeVisibleWindows()
        publishMappedWindowsSnapshot()
    }

    private fun minimizeAllWindowsInternal() {
        val root = windows[ROOT_WINDOW_ID] ?: return
        var anyChanged = false
        root.children.forEach { cid ->
            val win = windows[cid] ?: return@forEach
            if (shouldDrawSnapVmTitlebar(win) && !win.minimized) {
                win.minimized = true
                anyChanged = true
            }
        }
        if (anyChanged) {
            focusedWindowId = ROOT_WINDOW_ID
            updateRootActiveWindowProperty(ROOT_WINDOW_ID)
            recompositeVisibleWindows()
            publishMappedWindowsSnapshot()
        }
    }

    private fun toggleMaximizeWindowInternal(windowId: Int) {
        val win = windows[windowId] ?: return
        if (win.isDialogWindow || isFramelessOrShellWindow(win)) return
        val wa = currentWorkArea()
        val barH = getTitlebarHeight()
        if (!win.isMaximized) {
            win.savedX = win.x
            win.savedY = win.y
            win.savedWidth = win.width
            win.savedHeight = win.height
            win.x = wa.x
            win.y = wa.y + barH
            win.width = wa.width
            win.height = (wa.height - barH).coerceAtLeast(120)
            win.isMaximized = true
        } else {
            win.x = win.savedX.coerceIn(wa.x + 8, (wa.x + wa.width - 120).coerceAtLeast(wa.x + 8))
            win.y = win.savedY.coerceIn(wa.y + barH + 4, (wa.y + wa.height - 80).coerceAtLeast(wa.y + barH + 4))
            win.width = win.savedWidth.coerceIn(220, wa.width)
            win.height = win.savedHeight.coerceIn(120, (wa.height - barH).coerceAtLeast(120))
            win.isMaximized = false
        }
        applyFocusAndRaise(windowId)
    }

    internal fun hasShellChildOfType(
        win: XWindow,
        desktopOnly: Boolean = false,
        dockOnly: Boolean = false,
        depth: Int = 0,
        visited: MutableSet<Int> = HashSet()
    ): Boolean {
        if (depth > 4 || !visited.add(win.id)) return false
        for (cid in win.children) {
            val child = windows[cid] ?: continue
            val directMatch = when {
                desktopOnly -> child.isDesktopWindow || isDesktopShellWindowTitle(child.title)
                dockOnly -> child.isDockWindow
                else -> child.isDesktopWindow || child.isDockWindow || child.isSplashWindow ||
                    isDesktopShellWindowTitle(child.title)
            }
            if (directMatch) return true
            if (child.children.isNotEmpty() &&
                hasShellChildOfType(child, desktopOnly = desktopOnly, dockOnly = dockOnly, depth = depth + 1, visited = visited)
            ) {
                return true
            }
        }
        return false
    }

    internal fun resolveTreeWindowLayer(win: XWindow): Int = when {
        win.isDesktopWindow || win.isBelowLayer || hasShellChildOfType(win, desktopOnly = true) -> 0
        win.isPopupOrMenu || win.overrideRedirect -> 4
        win.alwaysOnTop -> 3
        win.isDockWindow || hasShellChildOfType(win, dockOnly = true) -> 2
        else -> 1
    }

    internal fun reorderParentChildrenByLayer(parent: XWindow) {
        val snapshot = parent.children.toList()
        if (snapshot.size <= 1) return
        val ordered = snapshot.sortedBy { cid ->
            windows[cid]?.let { resolveTreeWindowLayer(it) } ?: 1
        }
        if (ordered != snapshot) {
            parent.children.clear()
            parent.children.addAll(ordered)
        }
    }

    internal fun registerWindowForTest(win: XWindow) {
        windows[win.id] = win
        if (win.id != ROOT_WINDOW_ID) {
            windows[win.parentId]?.children?.addIfAbsent(win.id)
        }
    }

    internal fun shouldDrawSnapVmTitlebar(win: XWindow): Boolean {
        if (!hasHostWindowDecorations()) return false
        if (win.id == ROOT_WINDOW_ID) return false
        val parent = windows[win.parentId]
        val isTopLevel = win.parentId == ROOT_WINDOW_ID ||
            (parent != null && (isDesktopShellWindowTitle(parent.title) || parent.isDesktopWindow || (parent.width >= framebuffer.width - 2 && parent.height >= framebuffer.height - 2)))
        if (!isTopLevel) return false
        if (!win.mapped || win.minimized || win.inputOnly || win.overrideRedirect) return false
        if (win.isFullscreen || win.isPopupOrMenu || win.isDesktopWindow || win.isDockWindow || win.isSplashWindow) return false
        if (win.hasMotifNoDecorations) return false
        if (hasShellChildOfType(win)) return false
        if (win.width < 100 || win.height < 40) return false
        if (isDesktopShellWindowTitle(win.title)) return false
        return true
    }

    private fun getDecoratedWindowsTopToBottom(): List<XWindow> {
        val result = ArrayList<XWindow>()
        val root = windows[ROOT_WINDOW_ID] ?: return emptyList()
        for (i in root.children.size - 1 downTo 0) {
            val win = windows[root.children[i]] ?: continue
            if (isDesktopShellWindowTitle(win.title)) {
                for (j in win.children.size - 1 downTo 0) {
                    val sub = windows[win.children[j]] ?: continue
                    if (shouldDrawSnapVmTitlebar(sub)) result.add(sub)
                }
            } else if (shouldDrawSnapVmTitlebar(win)) {
                result.add(win)
            }
        }
        return result
    }

    private fun findTopLevelTitlebarAt(x: Int, y: Int): XWindow? {
        val barH = getTitlebarHeight()
        for (win in getDecoratedWindowsTopToBottom()) {
            val barTop = win.y - barH
            if (x >= win.x && x < win.x + win.width && y >= barTop && y < win.y) {
                return win
            }
        }
        return null
    }

    private fun findTopLevelResizeGripAt(x: Int, y: Int): XWindow? {
        val gripSize = 18
        for (win in getDecoratedWindowsTopToBottom()) {
            if (win.isDialogWindow || win.isMaximized) continue
            val right = win.x + win.width
            val bottom = win.y + win.height
            if (x in (right - gripSize)..(right + 6) && y in (bottom - gripSize)..(bottom + 6)) {
                return win
            }
        }
        return null
    }

    private fun closeWindowGracefully(win: XWindow) {
        val wmProtocolsAtom = atomsByName["WM_PROTOCOLS"] ?: 0
        val wmDeleteAtom = atomsByName["WM_DELETE_WINDOW"] ?: 0
        val supportsDelete = if (wmProtocolsAtom > 0 && wmDeleteAtom > 0) {
            val prop = win.properties[wmProtocolsAtom]
            if (prop != null && prop.data.size >= 4) {
                val pbb = ByteBuffer.wrap(prop.data).order(ByteOrder.LITTLE_ENDIAN)
                var found = false
                while (pbb.remaining() >= 4) {
                    if (pbb.int == wmDeleteAtom) {
                        found = true
                        break
                    }
                }
                found
            } else {
                false
            }
        } else {
            false
        }
        if (wmProtocolsAtom > 0 && wmDeleteAtom > 0) {
            val ts = (System.currentTimeMillis() and 0xFFFFFFFFL).toInt()
            sendEventToWindow(win, buildClientMessageEvent(win.id, wmProtocolsAtom, wmDeleteAtom, ts))
        }
        if (!supportsDelete) {
            win.mapped = false
            win.minimized = false
            sendEventToWindow(win, buildUnmapNotifyEvent(win.id, win.id))
            if (focusedWindowId == win.id) {
                val nextFocus = windows.values.firstOrNull {
                    it.id != ROOT_WINDOW_ID && it.id != win.id &&
                        it.mapped && !it.minimized && !it.inputOnly && !it.overrideRedirect &&
                        !it.isDesktopWindow && !it.isDockWindow && !it.isSplashWindow &&
                        !isDesktopShellWindowTitle(it.title)
                }?.id ?: ROOT_WINDOW_ID
                focusedWindowId = nextFocus
                updateRootActiveWindowProperty(nextFocus)
            }
            recompositeVisibleWindows()
            publishMappedWindowsSnapshot()
        }
    }

    private fun cascadeWindowPositionIfNeeded(win: XWindow) {
        if (!shouldDrawSnapVmTitlebar(win)) return
        val root = windows[ROOT_WINDOW_ID] ?: return
        val barH = getTitlebarHeight()
        if (!win.isMaximized && !win.isFullscreen) {
            val maxAllowedW = (framebuffer.width - 16).coerceAtLeast(220)
            val maxAllowedH = (framebuffer.height - barH - 16).coerceAtLeast(140)
            if (win.width > maxAllowedW) win.width = maxAllowedW
            if (win.height > maxAllowedH) win.height = maxAllowedH
        }
        val otherDecorated = root.children.mapNotNull { cid ->
            windows[cid]?.takeIf { it.id != win.id && shouldDrawSnapVmTitlebar(it) }
        }
        val collides = otherDecorated.any { other ->
            kotlin.math.abs(other.x - win.x) <= 12 && kotlin.math.abs(other.y - win.y) <= 12
        }
        val offscreenLeftOrRight = win.x < 8 || (!win.isMaximized && (win.x + win.width) > framebuffer.width - 8)
        val needsHeaderClearance = win.y < barH + 4 || (!win.isMaximized && (win.y + win.height) > framebuffer.height - 8)
        if (offscreenLeftOrRight || needsHeaderClearance || collides) {
            val cascadeStep = 28 * ((otherDecorated.size + 1) % 6)
            val baseX = if (win.x < 8 || collides) 36 + cascadeStep else win.x
            val baseY = if (win.y < barH + 4 || collides) barH + 16 + cascadeStep else win.y
            val maxX = (framebuffer.width - win.width - 8).coerceAtLeast(8)
            val maxY = (framebuffer.height - win.height - 8).coerceAtLeast(barH + 4)
            win.x = baseX.coerceIn(8, maxX)
            win.y = baseY.coerceIn(barH + 4, maxY)
        }
    }

    private fun publishMappedWindowsSnapshot() {
        val root = windows[ROOT_WINDOW_ID] ?: return
        val visited = HashSet<Int>()
        val collected = ArrayList<WineWindowSummary>()
        val currentFocus = focusedWindowId
        fun walk(parent: XWindow, depth: Int) {
            if (depth > 8) return
            for (childId in parent.children) {
                if (!visited.add(childId)) continue
                val win = windows[childId] ?: continue
                val eligible = !win.inputOnly &&
                    !win.overrideRedirect &&
                    !win.isDesktopWindow &&
                    !win.isDockWindow &&
                    !win.isSplashWindow &&
                    (win.mapped || win.minimized) &&
                    win.width >= 80 &&
                    win.height >= 40
                if (eligible) {
                    val cleanTitle = win.title.trim().ifBlank {
                        "Wine Window 0x${win.id.toString(16)}"
                    }
                    if (!isDesktopShellWindowTitle(cleanTitle)) {
                        collected.add(
                            WineWindowSummary(
                                windowId = win.id,
                                title = cleanTitle,
                                isFocused = !win.minimized && win.id == currentFocus,
                                isMinimized = win.minimized,
                                isMaximized = win.isMaximized,
                                isAlwaysOnTop = win.alwaysOnTop
                            )
                        )
                    }
                }
                if (win.children.isNotEmpty()) {
                    walk(win, depth + 1)
                }
            }
        }
        walk(root, 0)
        _mappedWindows.value = collected
    }

    private fun renderInitialDesktopWallpaper() {
        synchronized(fbLock) {
            if (framebuffer.isRecycled) return
            val existingCache = cachedWallpaperBitmap
            if (existingCache != null && !existingCache.isRecycled) {
                fbCanvas.drawBitmap(existingCache, 0f, 0f, null)
                return
            }
            val w = framebuffer.width
            val h = framebuffer.height
            val cacheBmp = safeCreateBitmap(w, h)
            val targetCanvas = if (cacheBmp != null) Canvas(cacheBmp) else fbCanvas
            targetCanvas.drawColor(Color.rgb(10, 20, 26)) // #0A141A full-bleed base
            val loadedBmp = wallpaperBmpFile?.takeIf { it.exists() && it.length() > 54L }?.let { file ->
                runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            }
            if (loadedBmp != null) {
                // Center-crop wallpaper across full viewport width/height to eliminate white sidebars & duplicate text
                val srcW = loadedBmp.width.toFloat().coerceAtLeast(1f)
                val srcH = loadedBmp.height.toFloat().coerceAtLeast(1f)
                val scale = maxOf(w.toFloat() / srcW, h.toFloat() / srcH)
                val scaledW = srcW * scale
                val scaledH = srcH * scale
                val left = ((w - scaledW) / 2f).toInt()
                val top = ((h - scaledH) / 2f).toInt()
                val dstRect = Rect(left, top, (left + scaledW).toInt(), (top + scaledH).toInt())
                targetCanvas.drawBitmap(loadedBmp, null, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
                loadedBmp.recycle()
            } else {
                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textAlign = Paint.Align.CENTER
                    textSize = (h * 0.062f).coerceIn(24f, 62f)
                    isFakeBoldText = true
                }
                val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(226, 232, 240)
                    textAlign = Paint.Align.CENTER
                    textSize = (h * 0.03f).coerceIn(14f, 32f)
                }
                when (activeEraTheme) {
                    SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC,
                    SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC -> {
                        // Windows 2000 / Classic solid steel-blue #3A6EA5 matching reference screenshot
                        targetCanvas.drawColor(Color.rgb(58, 110, 165))
                        titlePaint.alpha = 230
                        subPaint.color = Color.rgb(212, 208, 200)
                    }
                    SnapVmWindowDecorator.WindowsEraTheme.WIN81_METRO -> {
                        // Windows 8.1 Amber Gold Metro matching reference screenshot
                        targetCanvas.drawColor(Color.rgb(230, 162, 26))
                        val foldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = Color.rgb(212, 130, 12)
                        }
                        val foldPath = android.graphics.Path().apply {
                            moveTo(0f, h * 0.42f)
                            lineTo(w * 0.56f, h.toFloat())
                            lineTo(0f, h.toFloat())
                            close()
                        }
                        targetCanvas.drawPath(foldPath, foldPaint)
                        val lightFoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = Color.argb(95, 255, 246, 224)
                        }
                        val lightPath = android.graphics.Path().apply {
                            moveTo(w * 0.42f, h * 0.35f)
                            lineTo(w * 0.85f, h.toFloat())
                            lineTo(w * 0.56f, h.toFloat())
                            close()
                        }
                        targetCanvas.drawPath(lightPath, lightFoldPaint)
                        titlePaint.color = Color.rgb(255, 251, 242)
                        subPaint.color = Color.rgb(255, 248, 230)
                    }
                    SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO,
                    SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO -> {
                        // Windows 7 Harmony Deep Sky Aero matching reference screenshot
                        val aeroShader = android.graphics.LinearGradient(
                            0f, 0f, w.toFloat(), h.toFloat(),
                            intArrayOf(
                                Color.rgb(16, 58, 108),
                                Color.rgb(31, 101, 172),
                                Color.rgb(15, 50, 92)
                            ),
                            floatArrayOf(0f, 0.52f, 1f),
                            android.graphics.Shader.TileMode.CLAMP
                        )
                        targetCanvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = aeroShader })
                        val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = (h * 0.012f).coerceAtLeast(3f)
                            color = Color.argb(65, 165, 220, 255)
                        }
                        targetCanvas.drawArc(
                            -w * 0.25f, h * 0.38f, w * 0.72f, h * 1.15f,
                            210f, 110f, false, auraPaint
                        )
                        subPaint.color = Color.rgb(174, 216, 250)
                    }
                    SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE,
                    SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE,
                    SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER -> {
                        // Windows XP Luna sky-to-meadow backdrop
                        val xpShader = android.graphics.LinearGradient(
                            0f, 0f, 0f, h.toFloat(),
                            intArrayOf(
                                Color.rgb(36, 94, 220),
                                Color.rgb(91, 162, 234),
                                Color.rgb(63, 141, 41)
                            ),
                            floatArrayOf(0f, 0.58f, 1f),
                            android.graphics.Shader.TileMode.CLAMP
                        )
                        targetCanvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = xpShader })
                        subPaint.color = Color.rgb(211, 229, 250)
                    }
                    else -> {
                        targetCanvas.drawColor(Color.rgb(10, 20, 26))
                        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.argb(48, 34, 197, 94)
                            style = Paint.Style.STROKE
                            strokeWidth = 2f
                        }
                        val blueGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.argb(48, 56, 189, 248)
                            style = Paint.Style.STROKE
                            strokeWidth = 2f
                        }
                        val gridStep = (w / 16).coerceAtLeast(48)
                        var gx = 0
                        while (gx < w) {
                            targetCanvas.drawLine(gx.toFloat(), 0f, gx.toFloat(), h.toFloat(), blueGridPaint)
                            gx += gridStep
                        }
                        var gy = 0
                        while (gy < h) {
                            targetCanvas.drawLine(0f, gy.toFloat(), w.toFloat(), gy.toFloat(), accentPaint)
                            gy += gridStep
                        }
                        subPaint.color = Color.rgb(52, 211, 153)
                    }
                }
                val safeOwner = ownerName.trim().ifBlank { "Lord Bradley Callison" }
                targetCanvas.drawText(safeOwner, w / 2f, h * 0.48f, titlePaint)
                targetCanvas.drawText("SnapVM Studio • $containerName (${w}x${h})", w / 2f, h * 0.56f, subPaint)
            }
            if (cacheBmp != null) {
                cachedWallpaperBitmap = cacheBmp
                fbCanvas.drawBitmap(cacheBmp, 0f, 0f, null)
            }
        }
    }

    private fun safeCreateBitmap(width: Int, height: Int): Bitmap? {
        val safeW = width.coerceIn(1, 4096)
        val safeH = height.coerceIn(1, 4096)
        return try {
            Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            onLog("STDERR", "[SNAPVM-X11] Skipped ${safeW}x${safeH} bitmap allocation under memory pressure")
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun safeCreateBitmapFromPixels(pixels: IntArray, width: Int, height: Int): Bitmap? {
        val safeW = width.coerceIn(1, 4096)
        val safeH = height.coerceIn(1, 4096)
        if (pixels.size < safeW * safeH) return null
        return try {
            Bitmap.createBitmap(pixels, safeW, safeH, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            onLog("STDERR", "[SNAPVM-X11] Skipped PutImage ${safeW}x${safeH} patch under memory pressure")
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @Volatile
    private var lastFrameTimeNs = 0L
    @Volatile
    private var pendingFrameDispatch = false

    private val dirtyRectLock = Any()
    private var dirtyLeft = Int.MAX_VALUE
    private var dirtyTop = Int.MAX_VALUE
    private var dirtyRight = Int.MIN_VALUE
    private var dirtyBottom = Int.MIN_VALUE
    private var dirtyRectMarked = false
    private val dirtyBlitUpdates = AtomicLong(0L)
    private val activeNativeBlitter: com.ruralerides.snapvm.core.display.SnapNativeSurfaceBlitter by lazy {
        com.ruralerides.snapvm.core.display.SnapNativeSurfaceBlitter(screenWidth, screenHeight)
    }
    @Volatile
    private var lastPresentedDirtyRect: Rect? = null

    /**
     * Accumulates the dirty-rectangle union bounds for a partial X11/MIT-SHM blit or repaint.
     */
    fun markDirtyRect(x: Int, y: Int, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val x1 = x.coerceIn(0, screenWidth)
        val y1 = y.coerceIn(0, screenHeight)
        val x2 = (x + w).coerceIn(x1, screenWidth)
        val y2 = (y + h).coerceIn(y1, screenHeight)
        if (x2 <= x1 || y2 <= y1) return
        synchronized(dirtyRectLock) {
            if (!dirtyRectMarked) {
                dirtyLeft = x1
                dirtyTop = y1
                dirtyRight = x2
                dirtyBottom = y2
                dirtyRectMarked = true
            } else {
                if (x1 < dirtyLeft) dirtyLeft = x1
                if (y1 < dirtyTop) dirtyTop = y1
                if (x2 > dirtyRight) dirtyRight = x2
                if (y2 > dirtyBottom) dirtyBottom = y2
            }
        }
        dirtyBlitUpdates.incrementAndGet()
    }

    /**
     * Returns and resets the accumulated dirty-rectangle union bounds (null if none recorded).
     */
    fun consumeDirtyRectSnapshot(): Rect? = synchronized(dirtyRectLock) {
        if (!dirtyRectMarked) return null
        val rect = Rect(dirtyLeft, dirtyTop, dirtyRight, dirtyBottom)
        dirtyRectMarked = false
        dirtyLeft = Int.MAX_VALUE
        dirtyTop = Int.MAX_VALUE
        dirtyRight = Int.MIN_VALUE
        dirtyBottom = Int.MIN_VALUE
        lastPresentedDirtyRect = rect
        rect
    }

    fun lastDirtyRectBounds(): Rect? = lastPresentedDirtyRect
    fun totalDirtyBlitUpdates(): Long = dirtyBlitUpdates.get()

    private fun scheduleCoalescedRecomposite() {
        val ch = recompositeChannel
        if (running.get() && ch != null) {
            ch.trySend(Unit)
        } else {
            recompositeVisibleWindows()
        }
    }

    private fun notifyFrameListeners(force: Boolean = false) {
        val hasLegacyListeners = frameListeners.isNotEmpty()
        val hasNativeListeners = nativeFrameListeners.isNotEmpty()
        if (!hasLegacyListeners && !hasNativeListeners) {
            if (force) {
                ensurePresentSnapshotLocked()
            }
            return
        }

        val now = System.nanoTime()
        val minIntervalNs = resolveAdaptiveFrameIntervalNs(fpsCapOverride = targetFpsCap)
        if (!force && (now - lastFrameTimeNs) < minIntervalNs) {
            if (!pendingFrameDispatch) {
                pendingFrameDispatch = true
                val waitMs = ((minIntervalNs - (now - lastFrameTimeNs)) / 1_000_000L).coerceIn(1L, 50L)
                serverScope?.launch {
                    delay(waitMs)
                    pendingFrameDispatch = false
                    notifyFrameListeners(force = true)
                }
            }
            return
        }
        val prevFrameNs = lastFrameTimeNs
        lastFrameTimeNs = now

        var nativeBitmap: Bitmap? = null
        var legacyCopy: Bitmap? = null
        var fbW = 0
        var fbH = 0
        synchronized(fbLock) {
            if (framebuffer.isRecycled) return
            fbW = framebuffer.width
            fbH = framebuffer.height
            if (hasNativeListeners) {
                val slot = presentIdx
                var dst = presentRing[slot]
                if (dst == null || dst.isRecycled || dst.width != fbW || dst.height != fbH) {
                    dst = safeCreateBitmap(fbW, fbH)
                    presentRing[slot] = dst
                    presentRingCanvases[slot] = dst?.let { Canvas(it) }
                }
                if (dst != null) {
                    val canvas = presentRingCanvases[slot] ?: Canvas(dst).also { presentRingCanvases[slot] = it }
                    val dirty = consumeDirtyRectSnapshot()
                    if (dirty != null && dirty.width() > 0 && dirty.height() > 0 &&
                        dirty.left >= 0 && dirty.top >= 0 && dirty.right <= fbW && dirty.bottom <= fbH
                    ) {
                        val clamped = com.ruralerides.snapvm.core.display.SnapNativeSurfaceBlitter.clampRect(
                            x = dirty.left,
                            y = dirty.top,
                            w = dirty.width(),
                            h = dirty.height(),
                            maxW = fbW,
                            maxH = fbH
                        )
                        if (clamped != null && com.ruralerides.snapvm.core.display.NativeDisplayJniBridge.isNativeLoaded) {
                            activeNativeBlitter.presentBitmap(
                                bitmap = framebuffer,
                                dirtyX = clamped.left,
                                dirtyY = clamped.top,
                                dirtyW = clamped.width,
                                dirtyH = clamped.height
                            )
                        }
                        canvas.drawBitmap(framebuffer, 0f, 0f, null)
                    } else {
                        canvas.drawBitmap(framebuffer, 0f, 0f, null)
                    }
                    presentIdx = (slot + 1) % presentRing.size
                    latestPresentBitmapRef.set(dst)
                    nativeBitmap = dst
                }
            }
            if (hasLegacyListeners) {
                legacyCopy = runCatching { framebuffer.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
            }
        }
        if (nativeBitmap == null && legacyCopy == null) return

        synchronized(frameTimestampLock) {
            totalPresentedFrames++
            recentFrameTimestampsNs.addLast(now)
            val cutoff = now - 1_000_000_000L
            while (recentFrameTimestampsNs.isNotEmpty() && recentFrameTimestampsNs.first() < cutoff) {
                recentFrameTimestampsNs.removeFirst()
            }
            if ((now - lastPerfPublishNs) >= 250_000_000L || totalPresentedFrames <= 2L) {
                lastPerfPublishNs = now
                val fps = recentFrameTimestampsNs.size.toFloat()
                val frameMs = computeFrameTimeMs(fps, now, prevFrameNs)
                _livePerfMetrics.value = WineLivePerfMetrics(
                    fps = fps,
                    frameTimeMs = frameMs,
                    totalFrames = totalPresentedFrames,
                    width = fbW,
                    height = fbH,
                    mappedWindows = _mappedWindowCount.value,
                    xRenderOps = xRenderEngine.totalRenderOps(),
                    shmBlits = xShmEngine.totalShmBlits(),
                    xRenderActive = true,
                    shmActive = xShmEngine.totalShmBlits() > 0L || xShmEngine.activeSegmentCount() > 0
                )
            }
        }
        nativeBitmap?.let { bmp ->
            for (listener in nativeFrameListeners) {
                runCatching { listener.onFrameReady(bmp, fbW, fbH) }
            }
        }
        legacyCopy?.let { copyBmp ->
            for (listener in frameListeners) {
                runCatching { listener.onFrameUpdated(copyBmp, fbW, fbH) }
            }
        }
    }

    private fun hasFullScreenOpaqueCoverageLocked(fbW: Int, fbH: Int): Boolean {
        val root = windows[ROOT_WINDOW_ID] ?: return false
        fun covers(win: XWindow, absX: Int, absY: Int, depth: Int): Boolean {
            if (!win.mapped || win.minimized || win.inputOnly || depth > 2) return false
            if (win.depth != 32 && absX <= 0 && absY <= 0 && absX + win.width >= fbW && absY + win.height >= fbH) {
                val bmp = win.backingBitmap
                if (bmp != null && !bmp.isRecycled && bmp.width >= fbW && bmp.height >= fbH) {
                    return true
                }
            }
            for (cid in win.children) {
                val child = windows[cid] ?: continue
                if (covers(child, absX + child.x, absY + child.y, depth + 1)) return true
            }
            return false
        }
        for (cid in root.children) {
            val child = windows[cid] ?: continue
            if (covers(child, child.x, child.y, 0)) return true
        }
        return false
    }

    private fun recompositeVisibleWindows(forceNotify: Boolean = false) {
        synchronized(fbLock) {
            if (framebuffer.isRecycled) return
            if (!hasFullScreenOpaqueCoverageLocked(framebuffer.width, framebuffer.height)) {
                renderInitialDesktopWallpaper()
            }
            compositeWindowTree(ROOT_WINDOW_ID, 0, 0)
            drawAeroSnapPreviewOverlay()
        }
        notifyFrameListeners(force = forceNotify)
    }

    private fun drawAeroSnapPreviewOverlay() {
        val zone = activeSnapPreviewZone
        if (zone == SnapZone.NONE) return
        val snapRect = when (zone) {
            SnapZone.LEFT -> android.graphics.RectF(6f, 6f, framebuffer.width / 2f - 4f, framebuffer.height - 6f)
            SnapZone.RIGHT -> android.graphics.RectF(framebuffer.width / 2f + 4f, 6f, framebuffer.width - 6f, framebuffer.height - 6f)
            SnapZone.MAXIMIZE -> android.graphics.RectF(6f, 6f, framebuffer.width - 6f, framebuffer.height - 6f)
            SnapZone.NONE -> return
        }
        fbCanvas.drawRoundRect(snapRect, 10f, 10f, reusableAeroFillPaint)
        fbCanvas.drawRoundRect(snapRect, 10f, 10f, reusableAeroStrokePaint)
    }

    private fun compositeWindowTree(parentId: Int, parentAbsX: Int, parentAbsY: Int) {
        val parent = windows[parentId] ?: return
        val orderedChildren = if (parentId == ROOT_WINDOW_ID) {
            parent.children.sortedBy { cid ->
                windows[cid]?.let { resolveTreeWindowLayer(it) } ?: 1
            }
        } else {
            parent.children.toList()
        }
        for (childId in orderedChildren) {
            val win = windows[childId] ?: continue
            if (!win.mapped || win.minimized || win.inputOnly) continue
            val absX = parentAbsX + win.x
            val absY = parentAbsY + win.y
            val drawTitlebar = shouldDrawSnapVmTitlebar(win)
            val barH = getTitlebarHeight()
            if (drawTitlebar) {
                reusableShadowPaint.color = Color.argb(if (win.id == focusedWindowId) 95 else 55, 0, 0, 0)
                fbCanvas.drawRect(
                    (absX + 3).toFloat(),
                    (absY - barH + 4).toFloat(),
                    (absX + win.width + 5).toFloat(),
                    (absY + win.height + 5).toFloat(),
                    reusableShadowPaint
                )
                drawSnapVmTitlebarDecoration(win, absX, absY)
            }
            val bmp = win.backingBitmap
            if (bmp != null && !bmp.isRecycled) {
                fbCanvas.drawBitmap(bmp, absX.toFloat(), absY.toFloat(), null)
            } else if (win.backgroundPixmap > 1) {
                val bgBmp = resolveWindowBackgroundPixmapLocked(win)
                if (bgBmp != null) {
                    tileBitmapIntoRect(fbCanvas, bgBmp, absX, absY, win.width, win.height, originX = absX, originY = absY)
                }
            } else if (win.hasExplicitBackgroundPixel) {
                reusableDrawPaint.color = if (win.depth == 32) {
                    win.backgroundPixel
                } else {
                    win.backgroundPixel or (0xFF shl 24)
                }
                reusableDrawPaint.style = Paint.Style.FILL
                if (Color.alpha(reusableDrawPaint.color) > 0) {
                    fbCanvas.drawRect(
                        absX.toFloat(),
                        absY.toFloat(),
                        (absX + win.width).toFloat(),
                        (absY + win.height).toFloat(),
                        reusableDrawPaint
                    )
                }
            }
            if (drawTitlebar) {
                drawWindowOuterFrameBorder(win, absX, absY)
            }
            if (win.children.isNotEmpty()) {
                compositeWindowTree(win.id, absX, absY)
            }
        }
    }

    private fun drawSnapVmTitlebarDecoration(win: XWindow, absX: Int, absY: Int) {
        val barH = getTitlebarHeight()
        val barTop = (absY - barH).toFloat()
        val barLeft = absX.toFloat()
        val barRight = (absX + win.width).toFloat()
        val barBottom = absY.toFloat()
        val isFocused = win.id == focusedWindowId

        when (activeEraTheme) {
            SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC,
            SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC ->
                drawClassic95Titlebar(win, barLeft, barTop, barRight, barBottom, isFocused, activeEraTheme)
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE,
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE,
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER ->
                drawLunaTitlebar(win, barLeft, barTop, barRight, barBottom, isFocused, activeEraTheme)
            SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO,
            SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO ->
                drawAeroTitlebar(win, barLeft, barTop, barRight, barBottom, isFocused, activeEraTheme)
            SnapVmWindowDecorator.WindowsEraTheme.WIN81_METRO ->
                drawMetro8Titlebar(win, barLeft, barTop, barRight, barBottom, isFocused)
            SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK,
            SnapVmWindowDecorator.WindowsEraTheme.WIN10_LIGHT ->
                drawWindows10Titlebar(win, barLeft, barTop, barRight, barBottom, isFocused, activeEraTheme)
            else ->
                drawWindows11Titlebar(win, barLeft, barTop, barRight, barBottom, isFocused, activeEraTheme)
        }
    }

    private fun drawClassic95Titlebar(
        win: XWindow,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        isFocused: Boolean,
        era: SnapVmWindowDecorator.WindowsEraTheme = SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC
    ) {
        val isXpClassic = era == SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC
        val bgPaint = Paint().apply {
            if (isFocused) {
                val leftColor = if (isXpClassic) Color.rgb(10, 36, 106) else Color.rgb(0, 0, 128)
                val rightColor = if (isXpClassic) Color.rgb(166, 202, 240) else Color.rgb(16, 132, 208)
                shader = android.graphics.LinearGradient(
                    left, top, right, top,
                    leftColor, rightColor,
                    android.graphics.Shader.TileMode.CLAMP
                )
            } else {
                color = Color.rgb(128, 128, 128)
            }
            style = Paint.Style.FILL
        }
        fbCanvas.drawRect(left, top, right, bottom, bgPaint)

        // Title text
        val titleLabel = win.title.trim().ifBlank { if (win.isDialogWindow) "Dialog" else "Application" }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isFocused) Color.WHITE else Color.rgb(212, 208, 200)
            textSize = 12f
            isFakeBoldText = true
        }
        // Classic 14x14 3D window icon
        val iconLeft = left + 4f
        val iconTop = top + 4f
        val faceRgb = if (isXpClassic) Color.rgb(212, 208, 200) else Color.rgb(192, 192, 192)
        val iconPaint = Paint().apply { color = Color.rgb(140, 213, 255); style = Paint.Style.FILL }
        fbCanvas.drawRect(iconLeft, iconTop, iconLeft + 12f, iconTop + 10f, iconPaint)
        val iconBasePaint = Paint().apply { color = faceRgb; style = Paint.Style.FILL }
        fbCanvas.drawRect(iconLeft - 1f, iconTop + 10f, iconLeft + 13f, iconTop + 13f, iconBasePaint)

        val btnW = 16f
        val btnH = 14f
        val btnTop = top + 4f
        val closeLeft = right - btnW - 3f

        fun draw3DBeveledButton(btnL: Float, glyphType: Int) {
            val facePaint = Paint().apply { color = faceRgb; style = Paint.Style.FILL }
            fbCanvas.drawRect(btnL, btnTop, btnL + btnW, btnTop + btnH, facePaint)
            val whitePaint = Paint().apply { color = Color.WHITE; strokeWidth = 1f }
            fbCanvas.drawLine(btnL, btnTop, btnL + btnW - 1f, btnTop, whitePaint)
            fbCanvas.drawLine(btnL, btnTop, btnL, btnTop + btnH - 1f, whitePaint)
            val blackPaint = Paint().apply { color = Color.BLACK; strokeWidth = 1f }
            fbCanvas.drawLine(btnL, btnTop + btnH - 1f, btnL + btnW, btnTop + btnH - 1f, blackPaint)
            fbCanvas.drawLine(btnL + btnW - 1f, btnTop, btnL + btnW - 1f, btnTop + btnH, blackPaint)
            val grayPaint = Paint().apply { color = Color.rgb(128, 128, 128); strokeWidth = 1f }
            fbCanvas.drawLine(btnL + 1f, btnTop + btnH - 2f, btnL + btnW - 1f, btnTop + btnH - 2f, grayPaint)
            fbCanvas.drawLine(btnL + btnW - 2f, btnTop + 1f, btnL + btnW - 2f, btnTop + btnH - 1f, grayPaint)

            val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                strokeWidth = 1.5f
            }
            when (glyphType) {
                0 -> { // Close 'X'
                    val cx = btnL + btnW / 2f
                    val cy = btnTop + btnH / 2f
                    fbCanvas.drawLine(cx - 3.5f, cy - 3.5f, cx + 3.5f, cy + 3.5f, glyphPaint)
                    fbCanvas.drawLine(cx + 3.5f, cy - 3.5f, cx - 3.5f, cy + 3.5f, glyphPaint)
                }
                1 -> { // Maximize
                    val maxBox = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1f }
                    fbCanvas.drawRect(btnL + 3f, btnTop + 3f, btnL + btnW - 3f, btnTop + btnH - 3f, maxBox)
                    val maxHeader = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                    fbCanvas.drawRect(btnL + 3f, btnTop + 3f, btnL + btnW - 3f, btnTop + 5f, maxHeader)
                }
                2 -> { // Minimize
                    val minBar = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                    fbCanvas.drawRect(btnL + 3f, btnTop + btnH - 5f, btnL + btnW - 3f, btnTop + btnH - 3f, minBar)
                }
            }
        }

        draw3DBeveledButton(closeLeft, 0)
        var reservedRight = btnW + 5f
        if (!win.isDialogWindow && win.width >= 120) {
            val maxLeft = closeLeft - btnW - 2f
            val minLeft = maxLeft - btnW
            draw3DBeveledButton(maxLeft, 1)
            draw3DBeveledButton(minLeft, 2)
            reservedRight = btnW * 3f + 9f
        }

        val maxChars = ((win.width - reservedRight - 28) / 7.5f).toInt().coerceAtLeast(4)
        val clipped = if (titleLabel.length > maxChars) titleLabel.take(maxChars - 1) + "…" else titleLabel
        fbCanvas.drawText(clipped, iconLeft + 18f, top + 15f, titlePaint)
    }

    private fun drawLunaTitlebar(win: XWindow, left: Float, top: Float, right: Float, bottom: Float, isFocused: Boolean, era: SnapVmWindowDecorator.WindowsEraTheme) {
        val barH = bottom - top
        val (cTop, cMid, cBot) = when (era) {
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE ->
                if (isFocused) Triple(Color.rgb(107, 142, 35), Color.rgb(164, 186, 103), Color.rgb(85, 114, 28))
                else Triple(Color.rgb(156, 175, 120), Color.rgb(156, 175, 120), Color.rgb(156, 175, 120))
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER ->
                if (isFocused) Triple(Color.rgb(140, 146, 168), Color.rgb(197, 201, 216), Color.rgb(123, 129, 152))
                else Triple(Color.rgb(184, 188, 203), Color.rgb(184, 188, 203), Color.rgb(184, 188, 203))
            else -> // XP_LUNA_BLUE
                if (isFocused) Triple(Color.rgb(0, 88, 230), Color.rgb(58, 147, 255), Color.rgb(0, 70, 213))
                else Triple(Color.rgb(122, 150, 223), Color.rgb(122, 150, 223), Color.rgb(122, 150, 223))
        }

        val bgPaint = Paint().apply {
            shader = android.graphics.LinearGradient(
                left, top, left, bottom,
                intArrayOf(cTop, cMid, cBot),
                floatArrayOf(0f, 0.45f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        val barRect = RectF(left, top, right, bottom)
        fbCanvas.drawRoundRect(barRect, 8f, 8f, bgPaint)
        // Ensure bottom corners are sharp
        fbCanvas.drawRect(left, top + 8f, right, bottom, bgPaint)

        // Top specular gloss line
        if (isFocused) {
            val glossPaint = Paint().apply {
                color = Color.argb(125, 255, 255, 255)
                strokeWidth = 2.5f
            }
            fbCanvas.drawLine(left + 6f, top + 1.5f, right - 6f, top + 1.5f, glossPaint)
        }

        // Title with shadow
        val titleLabel = win.title.trim().ifBlank { if (win.isDialogWindow) "Dialog" else "Windows App" }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 0, 24, 96)
            textSize = 13f
            isFakeBoldText = true
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 13f
            isFakeBoldText = true
        }
        val iconBadge = RectF(left + 6f, top + 5f, left + 24f, top + 23f)
        val badgePaint = Paint().apply { color = Color.rgb(255, 215, 0); style = Paint.Style.FILL }
        fbCanvas.drawRoundRect(iconBadge, 3f, 3f, badgePaint)

        val btnW = 22f
        val btnH = 21f
        val btnTop = top + 3.5f
        val closeLeft = right - 24f - 4f

        fun drawLunaSquircle(btnL: Float, isClose: Boolean, glyph: String) {
            val pillRect = RectF(btnL, btnTop, btnL + (if (isClose) 24f else 22f), btnTop + btnH)
            val pillShader = if (isClose) {
                android.graphics.LinearGradient(
                    btnL, btnTop, btnL, btnTop + btnH,
                    Color.rgb(244, 114, 83), Color.rgb(196, 48, 27),
                    android.graphics.Shader.TileMode.CLAMP
                )
            } else {
                android.graphics.LinearGradient(
                    btnL, btnTop, btnL, btnTop + btnH,
                    Color.rgb(40, 116, 238), Color.rgb(18, 73, 184),
                    android.graphics.Shader.TileMode.CLAMP
                )
            }
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = pillShader
                style = Paint.Style.FILL
            }
            fbCanvas.drawRoundRect(pillRect, 3f, 3f, pillPaint)
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isClose) Color.rgb(120, 26, 8) else Color.rgb(8, 36, 107)
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
            fbCanvas.drawRoundRect(pillRect, 3f, 3f, strokePaint)
            // Crescent specular gloss on top half
            val glossPill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(135, 255, 255, 255)
                strokeWidth = 1.5f
            }
            fbCanvas.drawLine(btnL + 2f, btnTop + 2.5f, btnL + (if (isClose) 22f else 20f), btnTop + 2.5f, glossPill)

            val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 12f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            val cy = btnTop + btnH * 0.72f
            val cx = btnL + (if (isClose) 12f else 11f)
            fbCanvas.drawText(glyph, cx, cy, glyphPaint)
        }

        drawLunaSquircle(closeLeft, true, "✕")
        var reservedRight = 32f
        if (!win.isDialogWindow && win.width >= 150) {
            val maxLeft = closeLeft - btnW - 3f
            val minLeft = maxLeft - btnW - 2f
            drawLunaSquircle(maxLeft, false, if (win.isMaximized) "❐" else "□")
            drawLunaSquircle(minLeft, false, "—")
            reservedRight = btnW * 2f + 36f
        }

        val maxChars = ((win.width - reservedRight - 32) / 8f).toInt().coerceAtLeast(4)
        val clipped = if (titleLabel.length > maxChars) titleLabel.take(maxChars - 1) + "…" else titleLabel
        fbCanvas.drawText(clipped, left + 30f + 1f, top + 19f + 1f, shadowPaint)
        fbCanvas.drawText(clipped, left + 30f, top + 19f, titlePaint)
    }

    private fun drawAeroTitlebar(win: XWindow, left: Float, top: Float, right: Float, bottom: Float, isFocused: Boolean, era: SnapVmWindowDecorator.WindowsEraTheme) {
        val barH = bottom - top
        val isWin7 = era != SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO
        val (bgTop, bgMid, bgBot) = when (era) {
            SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO ->
                if (isFocused) Triple(Color.rgb(27, 43, 52), Color.rgb(47, 79, 90), Color.rgb(19, 32, 39))
                else Triple(Color.rgb(53, 75, 86), Color.rgb(53, 75, 86), Color.rgb(53, 75, 86))
            else -> // WIN7_AERO Sky Glass
                if (isFocused) Triple(Color.rgb(174, 216, 250), Color.rgb(104, 172, 230), Color.rgb(75, 142, 210))
                else Triple(Color.rgb(156, 196, 234), Color.rgb(156, 196, 234), Color.rgb(156, 196, 234))
        }

        val bgPaint = Paint().apply {
            shader = android.graphics.LinearGradient(
                left, top, left, bottom,
                intArrayOf(bgTop, bgMid, bgBot),
                floatArrayOf(0f, 0.5f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        val barRect = RectF(left, top, right, bottom)
        fbCanvas.drawRoundRect(barRect, 6f, 6f, bgPaint)
        fbCanvas.drawRect(left, top + 6f, right, bottom, bgPaint)

        // Top 50% specular glass reflection streak
        if (isFocused) {
            val glassStreak = Paint().apply {
                shader = android.graphics.LinearGradient(
                    left, top, left, top + barH * 0.52f,
                    Color.argb(165, 255, 255, 255), Color.argb(30, 255, 255, 255),
                    android.graphics.Shader.TileMode.CLAMP
                )
                style = Paint.Style.FILL
            }
            fbCanvas.drawRect(left, top, right, top + barH * 0.52f, glassStreak)
            val bottomReflect = Paint().apply {
                color = Color.argb(120, 255, 255, 255)
                strokeWidth = 1f
            }
            fbCanvas.drawLine(left, bottom - 1f, right, bottom - 1f, bottomReflect)
        }

        // Title with authentic white luminous glow halo
        val titleLabel = win.title.trim().ifBlank { if (win.isDialogWindow) "Dialog" else "Windows App" }
        val titleHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            textSize = 13f
            isFakeBoldText = true
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isWin7) Color.rgb(15, 27, 41) else if (isFocused) Color.WHITE else Color.rgb(240, 244, 249)
            textSize = 13f
            isFakeBoldText = true
        }

        val closeW = 46f
        val closeH = 20f
        val closeLeft = right - closeW - 4f
        val btnTop = top + 1f

        // Aero Crimson Glass Close Button
        val closeShader = android.graphics.LinearGradient(
            closeLeft, btnTop, closeLeft, btnTop + closeH,
            Color.rgb(227, 91, 77), Color.rgb(181, 31, 22),
            android.graphics.Shader.TileMode.CLAMP
        )
        val closePaint = Paint().apply { shader = closeShader; style = Paint.Style.FILL }
        fbCanvas.drawRect(closeLeft, btnTop, closeLeft + closeW, btnTop + closeH, closePaint)
        val closeRimPaint = Paint().apply {
            color = Color.argb(185, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        fbCanvas.drawRect(closeLeft, btnTop, closeLeft + closeW, btnTop + closeH, closeRimPaint)
        val closeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        fbCanvas.drawText("✕", closeLeft + closeW / 2f, btnTop + closeH * 0.72f, closeIconPaint)

        var reservedRight = closeW + 8f
        if (!win.isDialogWindow && win.width >= 170) {
            val btnW = 28f
            val maxLeft = closeLeft - btnW
            val minLeft = maxLeft - btnW
            val glassTabPaint = Paint().apply {
                color = Color.argb(82, 255, 255, 255)
                style = Paint.Style.FILL
            }
            val tabBorder = Paint().apply {
                color = Color.argb(145, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
            fbCanvas.drawRect(maxLeft, btnTop, closeLeft, btnTop + closeH, glassTabPaint)
            fbCanvas.drawRect(maxLeft, btnTop, closeLeft, btnTop + closeH, tabBorder)
            fbCanvas.drawRect(minLeft, btnTop, maxLeft, btnTop + closeH, glassTabPaint)
            fbCanvas.drawRect(minLeft, btnTop, maxLeft, btnTop + closeH, tabBorder)
            fbCanvas.drawText(if (win.isMaximized) "❐" else "□", (maxLeft + closeLeft) / 2f, btnTop + closeH * 0.72f, closeIconPaint)
            fbCanvas.drawText("—", (minLeft + maxLeft) / 2f, btnTop + closeH * 0.72f, closeIconPaint)
            reservedRight = closeW + btnW * 2f + 10f
        }

        val maxChars = ((win.width - reservedRight - 28) / 8f).toInt().coerceAtLeast(4)
        val clipped = if (titleLabel.length > maxChars) titleLabel.take(maxChars - 1) + "…" else titleLabel
        val textX = left + 12f
        val textY = top + 20f
        // Luminous glow halo in 4 directions
        fbCanvas.drawText(clipped, textX - 1f, textY, titleHaloPaint)
        fbCanvas.drawText(clipped, textX + 1f, textY, titleHaloPaint)
        fbCanvas.drawText(clipped, textX, textY - 1f, titleHaloPaint)
        fbCanvas.drawText(clipped, textX, textY + 1f, titleHaloPaint)
        fbCanvas.drawText(clipped, textX, textY, titlePaint)
    }

    private fun drawMetro8Titlebar(win: XWindow, left: Float, top: Float, right: Float, bottom: Float, isFocused: Boolean) {
        val bgPaint = Paint().apply {
            color = if (isFocused) Color.rgb(223, 172, 76) else Color.rgb(235, 235, 235)
            style = Paint.Style.FILL
        }
        fbCanvas.drawRect(left, top, right, bottom, bgPaint)

        val btnW = 40f
        val btnH = (bottom - top) - 4f
        val closeLeft = right - btnW - 2f
        val closePaint = Paint().apply { color = Color.rgb(199, 80, 80); style = Paint.Style.FILL }
        fbCanvas.drawRect(closeLeft, top, right - 2f, top + btnH, closePaint)

        val closeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12f
            textAlign = Paint.Align.CENTER
        }
        fbCanvas.drawText("✕", (closeLeft + right - 2f) / 2f, top + btnH * 0.70f, closeIconPaint)

        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(20, 17, 11)
            textSize = 12f
            textAlign = Paint.Align.CENTER
        }
        var reservedRight = btnW + 4f
        if (!win.isDialogWindow && win.width >= 160) {
            val subW = 30f
            val maxLeft = closeLeft - subW
            val minLeft = maxLeft - subW
            fbCanvas.drawText(if (win.isMaximized) "❐" else "□", (maxLeft + closeLeft) / 2f, top + btnH * 0.70f, glyphPaint)
            fbCanvas.drawText("—", (minLeft + maxLeft) / 2f, top + btnH * 0.70f, glyphPaint)
            reservedRight = btnW + subW * 2f + 6f
        }

        val titleLabel = win.title.trim().ifBlank { if (win.isDialogWindow) "Dialog" else "Windows App" }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(20, 17, 11)
            textSize = 12.5f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = false
        }
        fbCanvas.drawText(titleLabel, (left + right - reservedRight) / 2f, top + (bottom - top) * 0.68f, titlePaint)
    }

    private fun drawWindows10Titlebar(win: XWindow, left: Float, top: Float, right: Float, bottom: Float, isFocused: Boolean, era: SnapVmWindowDecorator.WindowsEraTheme) {
        val isDark = era == SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK
        val bgPaint = Paint().apply {
            color = if (isDark) {
                if (isFocused) Color.rgb(31, 31, 31) else Color.rgb(43, 43, 43)
            } else {
                if (isFocused) Color.rgb(255, 255, 255) else Color.rgb(241, 245, 249)
            }
            style = Paint.Style.FILL
        }
        fbCanvas.drawRect(left, top, right, bottom, bgPaint)

        val btnW = 46f
        val closeLeft = right - btnW
        val closePaint = Paint().apply { color = Color.rgb(232, 17, 35); style = Paint.Style.FILL }
        fbCanvas.drawRect(closeLeft, top, right, bottom, closePaint)

        val closeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11f
            textAlign = Paint.Align.CENTER
        }
        fbCanvas.drawText("✕", closeLeft + btnW / 2f, top + (bottom - top) * 0.64f, closeIconPaint)

        var reservedRight = btnW
        if (!win.isDialogWindow && win.width >= 180) {
            val maxLeft = closeLeft - btnW
            val minLeft = maxLeft - btnW
            val subBtn = Paint().apply {
                color = if (isDark) Color.rgb(45, 45, 45) else Color.rgb(226, 232, 240)
                style = Paint.Style.FILL
            }
            fbCanvas.drawRect(maxLeft, top, closeLeft, bottom, subBtn)
            fbCanvas.drawRect(minLeft, top, maxLeft, bottom, subBtn)
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isDark) Color.WHITE else Color.rgb(15, 23, 42)
                textSize = 11f
                textAlign = Paint.Align.CENTER
            }
            fbCanvas.drawText(if (win.isMaximized) "❐" else "□", (maxLeft + closeLeft) / 2f, top + (bottom - top) * 0.64f, iconPaint)
            fbCanvas.drawText("—", (minLeft + maxLeft) / 2f, top + (bottom - top) * 0.64f, iconPaint)
            reservedRight = btnW * 3f
        }

        val titleLabel = win.title.trim().ifBlank { if (win.isDialogWindow) "Dialog" else "Windows App" }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.rgb(248, 250, 252) else Color.rgb(15, 23, 42)
            textSize = 12f
        }
        val maxChars = ((win.width - reservedRight - 20) / 7.5f).toInt().coerceAtLeast(4)
        val clipped = if (titleLabel.length > maxChars) titleLabel.take(maxChars - 1) + "…" else titleLabel
        fbCanvas.drawText(clipped, left + 10f, top + (bottom - top) * 0.64f, titlePaint)
    }

    private fun drawWindows11Titlebar(win: XWindow, left: Float, top: Float, right: Float, bottom: Float, isFocused: Boolean, era: SnapVmWindowDecorator.WindowsEraTheme) {
        val isDark = era != SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_LIGHT
        val barH = bottom - top
        val bgPaint = Paint().apply {
            shader = android.graphics.LinearGradient(
                left, top, left, bottom,
                if (isDark) Color.rgb(32, 36, 42) else Color.rgb(243, 243, 243),
                if (isDark) Color.rgb(26, 30, 36) else Color.rgb(234, 234, 234),
                android.graphics.Shader.TileMode.CLAMP
            )
            style = Paint.Style.FILL
        }
        val barRect = RectF(left, top, right, bottom)
        fbCanvas.drawRoundRect(barRect, 8f, 8f, bgPaint)
        fbCanvas.drawRect(left, top + 8f, right, bottom, bgPaint)

        if (isFocused) {
            val topHairline = Paint().apply {
                color = if (isDark) Color.rgb(56, 189, 248) else Color.rgb(0, 120, 212)
                strokeWidth = 1f
            }
            fbCanvas.drawLine(left + 8f, top + 1f, right - 8f, top + 1f, topHairline)
        }

        val btnW = 38f
        val btnH = 26f
        val btnTop = top + 4f
        val closeW = 42f
        val closeLeft = right - closeW - 6f

        val closeRect = RectF(closeLeft, btnTop, closeLeft + closeW, btnTop + btnH)
        val closeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(196, 43, 28)
            style = Paint.Style.FILL
        }
        fbCanvas.drawRoundRect(closeRect, 4f, 4f, closeBg)
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12f
            textAlign = Paint.Align.CENTER
        }
        fbCanvas.drawText("✕", closeLeft + closeW / 2f, btnTop + btnH * 0.68f, iconPaint)

        var reservedRight = closeW + 10f
        if (!win.isDialogWindow && win.width >= 190) {
            val snapLeft = closeLeft - btnW - 4f
            val maxLeft = snapLeft - btnW - 3f
            val minLeft = maxLeft - btnW - 3f
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isDark) Color.rgb(43, 49, 59) else Color.rgb(226, 232, 240)
                style = Paint.Style.FILL
            }
            val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isDark) Color.rgb(60, 68, 80) else Color.rgb(203, 213, 225)
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
            for (pL in listOf(snapLeft, maxLeft, minLeft)) {
                val r = RectF(pL, btnTop, pL + btnW, btnTop + btnH)
                fbCanvas.drawRoundRect(r, 4f, 4f, pillPaint)
                fbCanvas.drawRoundRect(r, 4f, 4f, pillBorder)
            }
            val darkIcon = Paint(iconPaint).apply {
                color = if (isDark) Color.rgb(248, 250, 252) else Color.rgb(15, 23, 42)
            }
            fbCanvas.drawText("◧", snapLeft + btnW / 2f, btnTop + btnH * 0.68f, darkIcon)
            fbCanvas.drawText(if (win.isMaximized) "❐" else "□", maxLeft + btnW / 2f, btnTop + btnH * 0.68f, darkIcon)
            fbCanvas.drawText("—", minLeft + btnW / 2f, btnTop + btnH * 0.68f, darkIcon)
            reservedRight = closeW + btnW * 3f + 18f
        }

        val titleLabel = win.title.trim().ifBlank { if (win.isDialogWindow) "Dialog" else "Windows App" }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.rgb(248, 250, 252) else Color.rgb(15, 23, 42)
            textSize = 12.5f
            isFakeBoldText = isFocused
        }
        val maxChars = ((win.width - reservedRight - 20) / 7.5f).toInt().coerceAtLeast(4)
        val clipped = if (titleLabel.length > maxChars) titleLabel.take(maxChars - 1) + "…" else titleLabel
        fbCanvas.drawText(clipped, left + 12f, top + barH * 0.66f, titlePaint)
    }

    private fun drawWindowOuterFrameBorder(win: XWindow, absX: Int, absY: Int) {
        val isFocused = win.id == focusedWindowId
        val barH = getTitlebarHeight()
        val frameTop = (absY - barH).toFloat()
        val frameLeft = absX.toFloat()
        val frameRight = (absX + win.width).toFloat()
        val frameBottom = (absY + win.height).toFloat()

        when (activeEraTheme.eraGroup) {
            "95" -> {
                // Classic 3D beveled 2px border
                val outerWhite = Paint().apply { color = Color.WHITE; strokeWidth = 1f }
                val outerBlack = Paint().apply { color = Color.BLACK; strokeWidth = 1f }
                val innerGray = Paint().apply { color = Color.rgb(128, 128, 128); strokeWidth = 1f }
                val innerLite = Paint().apply { color = Color.rgb(223, 223, 223); strokeWidth = 1f }
                fbCanvas.drawLine(frameLeft, frameTop, frameRight, frameTop, outerWhite)
                fbCanvas.drawLine(frameLeft, frameTop, frameLeft, frameBottom, outerWhite)
                fbCanvas.drawLine(frameLeft, frameBottom - 1f, frameRight, frameBottom - 1f, outerBlack)
                fbCanvas.drawLine(frameRight - 1f, frameTop, frameRight - 1f, frameBottom, outerBlack)
                fbCanvas.drawLine(frameLeft + 1f, frameTop + 1f, frameRight - 1f, frameTop + 1f, innerLite)
                fbCanvas.drawLine(frameLeft + 1f, frameTop + 1f, frameLeft + 1f, frameBottom - 1f, innerLite)
                fbCanvas.drawLine(frameLeft + 1f, frameBottom - 2f, frameRight - 1f, frameBottom - 2f, innerGray)
                fbCanvas.drawLine(frameRight - 2f, frameTop + 1f, frameRight - 2f, frameBottom - 1f, innerGray)
            }
            "XP" -> {
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = when (activeEraTheme) {
                        SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE -> Color.rgb(79, 107, 28)
                        SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER -> Color.rgb(108, 114, 136)
                        else -> Color.rgb(8, 49, 217) // XP_LUNA_BLUE
                    }
                    style = Paint.Style.STROKE
                    strokeWidth = 2.5f
                }
                val rect = RectF(frameLeft, frameTop, frameRight, frameBottom)
                fbCanvas.drawRoundRect(rect, 8f, 8f, borderPaint)
            }
            "Vista", "7" -> {
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (activeEraTheme == SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO) {
                        Color.argb(170, 111, 162, 184)
                    } else {
                        Color.argb(220, 232, 244, 253)
                    }
                    style = Paint.Style.STROKE
                    strokeWidth = 2.5f
                }
                val rect = RectF(frameLeft, frameTop, frameRight, frameBottom)
                fbCanvas.drawRoundRect(rect, 6f, 6f, borderPaint)
            }
            "8.1" -> {
                val borderPaint = Paint().apply {
                    color = Color.rgb(223, 172, 76)
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                }
                fbCanvas.drawRect(frameLeft, frameTop, frameRight, frameBottom, borderPaint)
            }
            "10" -> {
                val borderPaint = Paint().apply {
                    color = Color.rgb(0, 120, 212)
                    style = Paint.Style.STROKE
                    strokeWidth = 1f
                }
                fbCanvas.drawRect(frameLeft, frameTop, frameRight, frameBottom, borderPaint)
            }
            else -> { // 11
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (isFocused) Color.rgb(56, 189, 248) else Color.rgb(64, 70, 82)
                    style = Paint.Style.STROKE
                    strokeWidth = 1f
                }
                val rect = RectF(frameLeft, frameTop, frameRight, frameBottom)
                fbCanvas.drawRoundRect(rect, 8f, 8f, borderPaint)
            }
        }

        // Bottom-right resize grip
        if (!win.isDialogWindow && !win.isMaximized) {
            val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isFocused) Color.rgb(0, 229, 255) else Color.rgb(100, 116, 139)
                strokeWidth = 1.5f
            }
            val r = (absX + win.width - 3).toFloat()
            val b = (absY + win.height - 3).toFloat()
            fbCanvas.drawLine(r - 9f, b, r, b - 9f, gripPaint)
            fbCanvas.drawLine(r - 5f, b, r, b - 5f, gripPaint)
        }
    }

    private fun findDeepestWindowAt(x: Int, y: Int): Triple<XWindow, Int, Int>? {
        val root = windows[ROOT_WINDOW_ID] ?: return null
        fun walk(parent: XWindow, parentAbsX: Int, parentAbsY: Int, depth: Int): Triple<XWindow, Int, Int> {
            if (depth < 16) {
                val ordered = if (parent.id == ROOT_WINDOW_ID) {
                    parent.children.sortedBy { cid ->
                        windows[cid]?.let { resolveTreeWindowLayer(it) } ?: 1
                    }
                } else {
                    parent.children.toList()
                }
                for (i in ordered.size - 1 downTo 0) {
                    val child = windows[ordered[i]] ?: continue
                    // Include InputOnly child windows (GTK3 GtkButton/toolbar/panel launcher event_windows!)
                    if (!child.mapped || child.minimized) continue
                    // Skip empty invisible fullscreen WM wrapper frames with zero mapped children and no drawn pixels
                    // so an orphaned frame (e.g. from a withdrawn splash/desktop probe) never traps desktop clicks.
                    if (parent.id == ROOT_WINDOW_ID &&
                        externalWmActive &&
                        !child.isDesktopWindow &&
                        !child.isDockWindow &&
                        child.backingBitmap == null &&
                        child.backgroundPixmap == 0 &&
                        child.backgroundPixmapBitmap == null &&
                        child.width >= framebuffer.width - 8 &&
                        child.height >= framebuffer.height - 8 &&
                        child.children.isNotEmpty() &&
                        child.children.none { cid -> windows[cid]?.mapped == true }
                    ) {
                        continue
                    }
                    val absX = parentAbsX + child.x
                    val absY = parentAbsY + child.y
                    if (x >= absX && x < absX + child.width && y >= absY && y < absY + child.height) {
                        val localX = x - absX
                        val localY = y - absY
                        // Honor XShape input/bounding regions so transparent full-screen overlays do not trap touches
                        val shapedInput = child.inputRects
                        if (child.inputShaped && shapedInput != null && shapedInput.none { it.contains(localX, localY) }) {
                            continue
                        }
                        val shapedBound = child.boundingRects
                        if (child.boundingShaped && shapedBound != null && shapedBound.none { it.contains(localX, localY) }) {
                            continue
                        }
                        return walk(child, absX, absY, depth + 1)
                    }
                }
            }
            return Triple(parent, parentAbsX, parentAbsY)
        }
        return walk(root, 0, 0, 0)
    }

    /**
     * Implements X11 Core Protocol pointer event propagation: walks up from [deepest] to the first
     * ancestor that selected [eventMaskBit]. Falls back to [deepest] if no window in the chain
     * explicitly configured event masks (preserving compatibility with raw X11 clients/tests).
     */
    internal fun resolveEventTargetForMask(
        deepest: Triple<XWindow, Int, Int>,
        eventMaskBit: Int
    ): Pair<Triple<XWindow, Int, Int>, Int> {
        var cur: XWindow = deepest.first
        var childId = 0
        var depth = 0
        var anyMaskSelected = false
        while (depth < 16) {
            if (cur.eventMask != 0 || cur.xi2EventMasks.isNotEmpty()) anyMaskSelected = true
            val xi2EvBit = when (eventMaskBit) {
                X11_BUTTON_PRESS_MASK -> (1 shl 4)
                X11_BUTTON_RELEASE_MASK -> (1 shl 5)
                X11_ENTER_WINDOW_MASK -> (1 shl 7)
                X11_LEAVE_WINDOW_MASK -> (1 shl 8)
                else -> (1 shl 6)
            }
            val matchesXi2 = cur.xi2EventMasks.any { (c, m) -> !c.closed.get() && (m and xi2EvBit) != 0 }
            if ((cur.eventMask and eventMaskBit) != 0 || matchesXi2) {
                val (absX, absY) = computeWindowAbsoluteOrigin(cur.id)
                return Triple(cur, absX, absY) to childId
            }
            if (cur.id == ROOT_WINDOW_ID) break
            val parent = windows[cur.parentId] ?: break
            childId = cur.id
            cur = parent
            depth++
        }
        // If an ancestor selected OTHER masks (e.g. a transparent InputOnly overlay with eventMask == 0
        // over a parent window), prefer the nearest non-inputOnly ancestor when the leaf is InputOnly with 0 mask.
        if (deepest.first.inputOnly && deepest.first.eventMask == 0 && !anyMaskSelected) {
            var p: XWindow? = windows[deepest.first.parentId]
            var d = 0
            while (p != null && p.inputOnly && p.id != ROOT_WINDOW_ID && d < 16) {
                p = windows[p.parentId]
                d++
            }
            if (p != null) {
                val (absX, absY) = computeWindowAbsoluteOrigin(p.id)
                return Triple(p, absX, absY) to deepest.first.id
            }
        }
        return deepest to 0
    }

    private fun resolveTopLevelFocusableAncestor(win: XWindow): XWindow? {
        var cur: XWindow? = win
        var depth = 0
        while (cur != null && cur.id != ROOT_WINDOW_ID && depth < 16) {
            if (cur.isDesktopWindow || cur.isDockWindow || cur.isSplashWindow || cur.isPopupOrMenu) {
                return null
            }
            if (cur.parentId == ROOT_WINDOW_ID) {
                val canTakeFocus = !cur.inputOnly && !cur.overrideRedirect
                if (!canTakeFocus) return null
                // When an external WM (e.g. xfwm4) frames a client window, focus the reparented
                // client window rather than the WM's outer frame so keyboard input reaches the app
                // and desktop/dock wrapper frames never steal focus.
                if (externalWmActive && cur.ownerClient != null) {
                    val clientChild = cur.children.mapNotNull { windows[it] }.firstOrNull { child ->
                        child.mapped && !child.inputOnly && child.ownerClient != null && child.ownerClient !== cur.ownerClient
                    }
                    if (clientChild != null) {
                        if (clientChild.isDesktopWindow || clientChild.isDockWindow || clientChild.isSplashWindow || clientChild.isPopupOrMenu) {
                            return null
                        }
                        return clientChild
                    }
                }
                return cur
            }
            cur = windows[cur.parentId]
            depth++
        }
        return null
    }

    private fun sendPointerEventToWindow(
        win: XWindow,
        eventMaskBit: Int,
        event32: ByteArray,
        xi2Event: ByteArray? = null
    ) {
        val coreEventCode = event32[0].toInt() and 0xFF
        val xi2Bit = 1 shl coreEventCode
        var xi2Delivered = 0
        val xi2Clients = HashSet<X11ClientSession>()
        if (xi2Event != null && win.xi2EventMasks.isNotEmpty()) {
            for ((subClient, mask) in win.xi2EventMasks) {
                if (!subClient.closed.get() && (mask and xi2Bit) != 0) {
                    subClient.sendGenericEvent(xi2Event)
                    xi2Clients.add(subClient)
                    xi2Delivered++
                }
            }
        }
        var coreDelivered = 0
        for ((subClient, mask) in win.clientEventMasks) {
            if (subClient !in xi2Clients && !subClient.closed.get() && (mask and eventMaskBit) != 0) {
                subClient.sendEvent(event32)
                coreDelivered++
            }
        }
        if (xi2Delivered == 0 && coreDelivered == 0) {
            sendEventToWindow(win, event32)
        }
    }

    private fun isWindowViewable(win: XWindow): Boolean {
        var cur: XWindow? = win
        var depth = 0
        while (cur != null && depth < 16) {
            if (!cur.mapped || cur.minimized) return false
            if (cur.id == ROOT_WINDOW_ID) return true
            cur = windows[cur.parentId]
            depth++
        }
        return false
    }

    private fun isSameOrDescendantWindow(candidateWid: Int, ancestorWid: Int): Boolean {
        if (candidateWid == 0 || ancestorWid == 0) return false
        var curId = candidateWid
        var depth = 0
        while (curId != 0 && depth < 16) {
            if (curId == ancestorWid) return true
            if (curId == ROOT_WINDOW_ID) return false
            curId = windows[curId]?.parentId ?: 0
            depth++
        }
        return false
    }

    private fun clearPointerGrabIfAffected(affectedWid: Int) {
        val grabId = activePointerGrabWindowId
        if (grabId != 0 && (grabId == affectedWid || isSameOrDescendantWindow(grabId, affectedWid))) {
            activePointerGrabWindowId = 0
            activePointerGrabOwnerEvents = false
            activePointerGrabClient = null
        }
        val impId = implicitButtonGrabWindowId
        if (impId != 0 && (impId == affectedWid || isSameOrDescendantWindow(impId, affectedWid))) {
            implicitButtonGrabWindowId = 0
        }
        val lastPtr = lastPointerWindowId
        if (lastPtr != ROOT_WINDOW_ID && (lastPtr == affectedWid || isSameOrDescendantWindow(lastPtr, affectedWid))) {
            lastPointerWindowId = ROOT_WINDOW_ID
        }
    }

    internal fun resolvePointerTargetAt(x: Int, y: Int): Triple<XWindow, Int, Int>? {
        val hit = findDeepestWindowAt(x, y)
        val grabId = activePointerGrabWindowId
        if (grabId == 0) return hit
        val grabWin = windows[grabId]?.takeIf { isWindowViewable(it) }
        if (grabWin == null) {
            activePointerGrabWindowId = 0
            activePointerGrabOwnerEvents = false
            activePointerGrabClient = null
            return hit
        }
        val grabClient = activePointerGrabClient
        if (activePointerGrabOwnerEvents && hit != null && grabClient != null && hit.first.ownerClient === grabClient) {
            return hit
        }
        val (gAbsX, gAbsY) = computeWindowAbsoluteOrigin(grabWin.id)
        return Triple(grabWin, gAbsX, gAbsY)
    }

    internal fun computeQueryPointerReplyCoords(wid: Int): Triple<Int, Int, Int>? {
        val win = windows[wid] ?: windows[ROOT_WINDOW_ID] ?: return null
        val (winAbsX, winAbsY) = computeWindowAbsoluteOrigin(win.id)
        val winX = pointerX - winAbsX
        val winY = pointerY - winAbsY
        var directChildId = 0
        val childrenSnapshot = win.children.toList()
        for (i in childrenSnapshot.size - 1 downTo 0) {
            val child = windows[childrenSnapshot[i]] ?: continue
            if (!child.mapped || child.minimized) continue
            if (winX >= child.x && winX < child.x + child.width && winY >= child.y && winY < child.y + child.height) {
                directChildId = child.id
                break
            }
        }
        return Triple(winX, winY, directChildId)
    }

    private fun handleClient(client: X11ClientSession) {
        clients.add(client)
        connectedClientCount = clients.size
        try {
            val dis = DataInputStream(client.input)
            val byteOrderByte = client.input.read()
            if (byteOrderByte < 0) {
                // Pre-flight TCP reachability probe closed cleanly before sending X11 byte order
                client.close()
                return
            }
            val order = when (byteOrderByte) {
                'l'.code -> ByteOrder.LITTLE_ENDIAN
                'B'.code -> ByteOrder.BIG_ENDIAN
                else -> {
                    onLog("STDERR", "[SNAPVM-X11] Client #${client.clientId} via ${client.transportLabel} sent invalid X11 byte order: 0x${byteOrderByte.toString(16)}")
                    client.close()
                    return
                }
            }
            client.byteOrder = order
            dis.readUnsignedByte() // unused pad
            val major = readU16(dis, order)
            val minor = readU16(dis, order)
            val authNameLen = readU16(dis, order)
            val authDataLen = readU16(dis, order)
            readU16(dis, order) // unused
            skipFully(dis, authNameLen + pad4(authNameLen))
            skipFully(dis, authDataLen + pad4(authDataLen))

            // Client #0 must NEVER get resourceIdBase=0 (0 collides with None, Colormap 0x20, Visual 0x21, RootWindow 0x40),
            // and X11 protocol forbids setting top 3 bits (bits 29..31 must be 0 -> slot MUST be 1..255, max 0x1FE00000).
            val xidSlot = allocateClientXidSlot()
            val resourceIdBase = xidSlot shl 21
            val resourceIdMask = 0x001FFFFF
            client.xidSlot = xidSlot
            client.resourceIdBase = resourceIdBase
            client.resourceIdMask = resourceIdMask
            writeSetupSuccessReply(client, resourceIdBase, resourceIdMask)
            if (client.clientId <= 12 || client.clientId % 25 == 0) {
                onLog("SYSTEM", "[SNAPVM-X11] Accepted X11 client #${client.clientId} via ${client.transportLabel} (X$major.$minor, ${if (order == ByteOrder.LITTLE_ENDIAN) "LSB" else "MSB"}, xidBase=0x${resourceIdBase.toString(16)})")
            }
            onClientConnected?.invoke(client.clientId)
            scheduleDiagSummaryIfNeeded()

            val traceJob = if (client.clientId <= 2) {
                serverScope?.launch {
                    kotlinx.coroutines.delay(3500L)
                    if (!client.closed.get() && windowsMappedLogged.get() == 0) {
                        val snap = client.snapshotRecentOps()
                        val repSnap = client.snapshotRecentReplies(5)
                        onLog(
                            "SYSTEM",
                            "[SNAPVM-X11] Client #${client.clientId} status @3.5s: reqs=${client.lastSequence()}, created=${windowsCreatedLogged.get()}, mapped=0, trace=[$snap], replies=[$repSnap]"
                        )
                    }
                    kotlinx.coroutines.delay(6500L)
                    if (!client.closed.get() && windowsMappedLogged.get() == 0) {
                        val snap = client.snapshotRecentOps()
                        val repSnap = client.snapshotRecentReplies(5)
                        onLog(
                            "STDERR",
                            "[SNAPVM-X11-WARN] Client #${client.clientId} still has 0 mapped windows @10s (reqs=${client.lastSequence()}, created=${windowsCreatedLogged.get()}, last=[$snap], lastReplies=[$repSnap])"
                        )
                        onZeroMappedWindowsWarning?.invoke(client.clientId, 10)
                    }
                    kotlinx.coroutines.delay(15000L)
                    if (!client.closed.get() && windowsMappedLogged.get() == 0) {
                        val snap = client.snapshotRecentOps()
                        val repSnap = client.snapshotRecentReplies(5)
                        onLog(
                            "STDERR",
                            "[SNAPVM-X11-WARN] Client #${client.clientId} still has 0 mapped windows @25s (reqs=${client.lastSequence()}, created=${windowsCreatedLogged.get()}, clients=$connectedClientCount, last=[$snap], lastReplies=[$repSnap])"
                        )
                        onZeroMappedWindowsWarning?.invoke(client.clientId, 25)
                    }
                }
            } else {
                null
            }

            // Core X11 + BIG-REQUESTS Dispatch Loop
            while (running.get() && !client.closed.get()) {
                val opcode = client.input.read()
                if (opcode < 0) break
                val dataByte = dis.readUnsignedByte()
                val lengthWords = readU16(dis, order)
                val bodyLen = if (lengthWords == 0) {
                    // BIG-REQUESTS extended length: next 4 bytes = total 32-bit words including header + extLen
                    val extWords = readI32(dis, order)
                    if (extWords < 2 || extWords > 8 * 1024 * 1024) {
                        onLog("STDERR", "[SNAPVM-X11] Invalid BIG-REQUESTS length ($extWords words) on opcode $opcode")
                        break
                    }
                    (extWords - 2) * 4
                } else {
                    ((lengthWords - 1).coerceAtLeast(0)) * 4
                }
                val body = if (bodyLen > 0) ByteArray(bodyLen).also { dis.readFully(it) } else ByteArray(0)
                val seq = client.nextSequence()
                client.recordOp(opcode, bodyLen)
                dispatchRequest(client, opcode, dataByte, body, seq)
            }
            traceJob?.cancel()
        } catch (_: IOException) {
            onLog("SYSTEM", "[SNAPVM-X11] Client #${client.clientId} disconnected (requests=${client.lastSequence()}, last=[${client.snapshotRecentOps()}])")
        } catch (e: Exception) {
            onLog("SYSTEM", "[SNAPVM-X11] Client #${client.clientId} ended (requests=${client.lastSequence()}): ${e.message}")
        } finally {
            client.close()
            clients.remove(client)
            randrSelectClients.remove(client)
            connectedClientCount = clients.size
            if (activePointerGrabClient === client) {
                activePointerGrabWindowId = 0
                activePointerGrabOwnerEvents = false
                activePointerGrabClient = null
            }
            windows.values.forEach { w ->
                if (w.clientEventMasks.remove(client) != null) {
                    w.eventMask = w.clientEventMasks.values.fold(0) { acc, m -> acc or m }
                }
                w.xi2EventMasks.remove(client)
                w.shapeSelectClients.remove(client)
            }
            if (running.get()) {
                val ownedWinIds = windows.values
                    .filter { it.id != ROOT_WINDOW_ID && it.ownerClient === client }
                    .map { it.id }
                if (ownedWinIds.isNotEmpty()) {
                    val ownedSet = ownedWinIds.toHashSet()
                    val rescuedChildren = ArrayList<Triple<XWindow, Int, Int>>()
                    val destroyedNotifications = ArrayList<Triple<XWindow, XWindow?, Boolean>>()
                    val wmS0Atom = atomsByName["WM_S0"] ?: -1
                    val supportingWmAtom = atomsByName["_NET_SUPPORTING_WM_CHECK"] ?: -1
                    val rootWin = windows[ROOT_WINDOW_ID]
                    var removedMapped = false
                    var wmExited = false
                    synchronized(fbLock) {
                        for (wid in ownedWinIds) {
                            val doomed = windows[wid] ?: continue
                            if (wmS0Atom > 0 && selectionOwners[wmS0Atom] == wid) {
                                selectionOwners.remove(wmS0Atom)
                                wmExited = true
                            }
                            if (rootWin != null && supportingWmAtom > 0) {
                                val prop = rootWin.properties[supportingWmAtom]
                                if (prop != null && prop.data.size >= 4) {
                                    val propWmId = ByteBuffer.wrap(prop.data).order(ByteOrder.LITTLE_ENDIAN).int
                                    if (propWmId == wid) {
                                        rootWin.properties.remove(supportingWmAtom)
                                        wmExited = true
                                    }
                                }
                            }
                            // ICCCM Save-Set rescue: never orphan live client windows (e.g. xfce4-panel/xfdesktop) if WM exits
                            for (cid in doomed.children.toList()) {
                                if (cid in ownedSet) continue
                                val child = windows[cid] ?: continue
                                val (absX, absY) = computeWindowAbsoluteOrigin(cid)
                                child.parentId = ROOT_WINDOW_ID
                                child.x = absX
                                child.y = absY
                                rootWin?.children?.addIfAbsent(cid)
                                rescuedChildren.add(Triple(child, absX, absY))
                            }
                        }
                        for (wid in ownedWinIds) {
                            val removed = windows.remove(wid) ?: continue
                            val wasMapped = removed.mapped
                            if (wasMapped) removedMapped = true
                            removed.mapped = false
                            val parentWin = windows[removed.parentId]
                            parentWin?.children?.remove(wid)
                            destroyedNotifications.add(Triple(removed, parentWin, wasMapped))
                            removed.cachedCanvas = null
                            removed.backingBitmap?.let { bmp ->
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                            removed.backingBitmap = null
                            removed.backgroundPixmapBitmap?.let { bgBmp ->
                                if (!bgBmp.isRecycled) bgBmp.recycle()
                            }
                            removed.backgroundPixmapBitmap = null
                            clearPointerGrabIfAffected(wid)
                        }
                        if (rootWin != null && rescuedChildren.isNotEmpty()) {
                            reorderParentChildrenByLayer(rootWin)
                        }
                    }
                    if (wmExited) {
                        externalWmActive = false
                        onLog("SYSTEM", "[SNAPVM-X11] External WM client #${client.clientId} disconnected (rescued=${rescuedChildren.size})")
                    }
                    // Per X11 Core Protocol: notify surviving WM / parent frames (SUBSTRUCTURE_NOTIFY + STRUCTURE_NOTIFY)
                    // so xfwm4 immediately unframes and destroys wrapper frames instead of leaving ghost frames mapped.
                    for ((removed, parentWin, wasMapped) in destroyedNotifications) {
                        if (wasMapped) {
                            sendEventToSubscribers(removed, STRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(removed.id, removed.id))
                            if (parentWin != null && parentWin.id !in ownedSet) {
                                sendEventToSubscribers(parentWin, SUBSTRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(parentWin.id, removed.id))
                            }
                        }
                        sendEventToSubscribers(removed, STRUCTURE_NOTIFY_MASK, buildDestroyNotifyEvent(removed.id, removed.id))
                        if (parentWin != null && parentWin.id !in ownedSet) {
                            sendEventToSubscribers(parentWin, SUBSTRUCTURE_NOTIFY_MASK, buildDestroyNotifyEvent(parentWin.id, removed.id))
                        }
                    }
                    for ((child, absX, absY) in rescuedChildren) {
                        sendEventToWindow(child, buildReparentNotifyEvent(child.id, child.id, ROOT_WINDOW_ID, absX, absY, child.overrideRedirect))
                        if (child.mapped && !child.inputOnly) {
                            notifyNewlyViewableSubtree(child)
                        }
                    }
                    val staleSelections = selectionOwners.entries
                        .filter { it.value in ownedSet }
                        .map { it.key }
                    staleSelections.forEach { selectionOwners.remove(it) }
                    if (removedMapped || rescuedChildren.isNotEmpty()) {
                        recomputeRootWorkArea()
                        recompositeVisibleWindows()
                        publishMappedWindowsSnapshot()
                    }
                }
                val clientBase = client.resourceIdBase
                val clientMask = client.resourceIdMask
                if (clientBase != 0) {
                    val baseMask = clientMask.inv()
                    val ownedPixIds = pixmaps.keys.filter { (it and baseMask) == clientBase }
                    if (ownedPixIds.isNotEmpty()) {
                        synchronized(fbLock) {
                            for (pid in ownedPixIds) {
                                val removedPix = pixmaps.remove(pid) ?: continue
                                removedPix.cachedCanvas = null
                                if (!removedPix.bitmap.isRecycled) {
                                    removedPix.bitmap.recycle()
                                }
                            }
                        }
                    }
                    gcs.keys.filter { (it and baseMask) == clientBase }.forEach { gid ->
                        gcs.remove(gid)
                    }
                }
            }
            xShmEngine.releaseClientSegments(client.clientId)
            releaseClientXidSlot(client.xidSlot)
            client.xidSlot = 0
        }
    }

    private fun dispatchRequest(
        client: X11ClientSession,
        opcode: Int,
        dataByte: Int,
        body: ByteArray,
        seq: Int
    ) {
        val bb = ByteBuffer.wrap(body).order(client.byteOrder)
        when (opcode) {
            1 -> { // CreateWindow
                if (body.size < 28) return
                val wid = bb.int
                val parentId = bb.int
                val x = bb.short.toInt()
                val y = bb.short.toInt()
                val w = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
                val h = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
                bb.short // borderWidth
                val windowClass = bb.short.toInt() and 0xFFFF
                val visual = bb.int
                val valueMask = bb.int
                val parentWin = windows[parentId]
                val resolvedDepth = if (dataByte == 0) (parentWin?.depth ?: 24) else dataByte
                val resolvedVisual = when {
                    visual == 0 -> parentWin?.visualId ?: TRUE_COLOR_VISUAL_ID
                    visual == ARGB_VISUAL_ID || resolvedDepth == 32 -> ARGB_VISUAL_ID
                    else -> TRUE_COLOR_VISUAL_ID
                }
                val win = XWindow(
                    id = wid,
                    parentId = parentId,
                    x = x,
                    y = y,
                    width = w,
                    height = h,
                    depth = resolvedDepth,
                    visualId = resolvedVisual,
                    inputOnly = (windowClass == 2),
                    ownerClient = client
                )
                applyWindowValueMask(win, valueMask, bb, client)
                windows[wid] = win
                parentWin?.children?.addIfAbsent(wid)
                if (wid != ROOT_WINDOW_ID && parentWin != null) {
                    sendEventToSubscribers(
                        parentWin,
                        SUBSTRUCTURE_NOTIFY_MASK,
                        buildCreateNotifyEvent(parentId, wid, x, y, w, h, win.overrideRedirect)
                    )
                }
                if (wid != ROOT_WINDOW_ID && windowsCreatedLogged.getAndIncrement() < 5) {
                    val cls = if (win.inputOnly) "InputOnly" else "InputOutput"
                    onLog("SYSTEM", "[SNAPVM-X11] Wine created $cls window 0x${wid.toString(16)} (${win.width}x${win.height} depth=${win.depth} parent=0x${parentId.toString(16)})")
                }
                client.annotateLastOp("op1(${win.width}x${win.height})")
            }

            2 -> { // ChangeWindowAttributes
                if (body.size < 8) return
                val wid = bb.int
                val valueMask = bb.int
                windows[wid]?.let { win ->
                    applyWindowValueMask(win, valueMask, bb, client)
                    if ((valueMask and 0x03) != 0 && win.mapped && !win.inputOnly) {
                        scheduleCoalescedRecomposite()
                    }
                }
            }

            3 -> { // GetWindowAttributes
                if (body.size < 4) return
                val wid = bb.int
                val win = windows[wid] ?: windows[ROOT_WINDOW_ID] ?: return
                val reply = allocateReply(client.byteOrder, 44, seq, dataByte = 0)
                reply.putInt(8, win.visualId)
                reply.putShort(12, if (win.inputOnly) 2 else 1) // InputOnly / InputOutput
                reply.put(14, 0) // bitGravity
                reply.put(15, 0) // winGravity
                reply.putInt(16, 0) // backingPlanes
                reply.putInt(20, 0) // backingPixel
                reply.put(24, 0) // saveUnder
                reply.put(25, 1) // mapIsInstalled
                val mapState = when {
                    !win.mapped -> 0 // IsUnmapped
                    isWindowTreeMapped(win) -> 2 // IsViewable
                    else -> 1 // IsUnviewable (mapped, ancestor unmapped)
                }
                reply.put(26, mapState.toByte()) // IsUnmapped / IsUnviewable / IsViewable
                reply.put(27, if (win.overrideRedirect) 1 else 0) // overrideRedirect
                reply.putInt(28, DEFAULT_COLORMAP_ID)
                reply.putInt(32, win.eventMask)
                reply.putInt(36, win.clientEventMasks[client] ?: 0)
                reply.putShort(40, 0)
                sendReply(client, opcode, seq, reply.array())
            }

            4 -> { // DestroyWindow
                if (body.size < 4) return
                val wid = bb.int
                if (wid != ROOT_WINDOW_ID) {
                    val toDestroy = ArrayList<Int>()
                    fun collectPostOrder(id: Int, depth: Int) {
                        if (depth > 16) return
                        val w = windows[id] ?: return
                        for (cid in w.children.toList()) {
                            collectPostOrder(cid, depth + 1)
                        }
                        toDestroy.add(id)
                    }
                    collectPostOrder(wid, 0)
                    var affectsWorkArea = false
                    for (did in toDestroy) {
                        autoDismissedUacWindows.remove(did)
                        val removed = windows.remove(did) ?: continue
                        val wasMapped = removed.mapped
                        removed.mapped = false
                        synchronized(fbLock) {
                            removed.cachedCanvas = null
                            removed.backingBitmap?.let { bmp ->
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                            removed.backingBitmap = null
                            removed.backgroundPixmapBitmap?.let { bgBmp ->
                                if (!bgBmp.isRecycled) bgBmp.recycle()
                            }
                            removed.backgroundPixmapBitmap = null
                        }
                        val parentWin = windows[removed.parentId]
                        parentWin?.children?.remove(did)
                        if (wasMapped) {
                            sendEventToSubscribers(removed, STRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(did, did))
                            if (parentWin != null) {
                                sendEventToSubscribers(parentWin, SUBSTRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(parentWin.id, did))
                            }
                        }
                        sendEventToSubscribers(removed, STRUCTURE_NOTIFY_MASK, buildDestroyNotifyEvent(did, did))
                        if (parentWin != null) {
                            sendEventToSubscribers(parentWin, SUBSTRUCTURE_NOTIFY_MASK, buildDestroyNotifyEvent(parentWin.id, did))
                        }
                        clearPointerGrabIfAffected(did)
                        if (removed.isDockWindow || removed.strutLeft > 0 || removed.strutRight > 0 || removed.strutTop > 0 || removed.strutBottom > 0) {
                            affectsWorkArea = true
                        }
                    }
                    if (affectsWorkArea) {
                        recomputeRootWorkArea()
                    }
                    recompositeVisibleWindows()
                    publishMappedWindowsSnapshot()
                }
            }

            5 -> { // DestroySubwindows
                if (body.size < 4) return
                val wid = bb.int
                val rootTarget = windows[wid] ?: return
                val toDestroy = ArrayList<Int>()
                fun collectPostOrder(id: Int, depth: Int) {
                    if (depth > 16) return
                    val w = windows[id] ?: return
                    for (cid in w.children.toList()) {
                        collectPostOrder(cid, depth + 1)
                    }
                    toDestroy.add(id)
                }
                for (cid in rootTarget.children.toList()) {
                    collectPostOrder(cid, 0)
                }
                var affectsWorkArea = false
                for (did in toDestroy) {
                    if (did == ROOT_WINDOW_ID) continue
                    autoDismissedUacWindows.remove(did)
                    val removed = windows.remove(did) ?: continue
                    val wasMapped = removed.mapped
                    removed.mapped = false
                    synchronized(fbLock) {
                        removed.cachedCanvas = null
                        removed.backingBitmap?.let { bmp ->
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                        removed.backingBitmap = null
                        removed.backgroundPixmapBitmap?.let { bgBmp ->
                            if (!bgBmp.isRecycled) bgBmp.recycle()
                        }
                        removed.backgroundPixmapBitmap = null
                    }
                    val parentWin = windows[removed.parentId]
                    parentWin?.children?.remove(did)
                    if (wasMapped) {
                        sendEventToSubscribers(removed, STRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(did, did))
                        if (parentWin != null) {
                            sendEventToSubscribers(parentWin, SUBSTRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(parentWin.id, did))
                        }
                    }
                    sendEventToSubscribers(removed, STRUCTURE_NOTIFY_MASK, buildDestroyNotifyEvent(did, did))
                    if (parentWin != null) {
                        sendEventToSubscribers(parentWin, SUBSTRUCTURE_NOTIFY_MASK, buildDestroyNotifyEvent(parentWin.id, did))
                    }
                    clearPointerGrabIfAffected(did)
                    if (removed.isDockWindow || removed.strutLeft > 0 || removed.strutRight > 0 || removed.strutTop > 0 || removed.strutBottom > 0) {
                        affectsWorkArea = true
                    }
                }
                if (affectsWorkArea) {
                    recomputeRootWorkArea()
                }
                recompositeVisibleWindows()
                publishMappedWindowsSnapshot()
            }

            7 -> { // ReparentWindow
                if (body.size < 12) return
                val wid = bb.int
                val newParentId = bb.int
                val x = bb.short.toInt()
                val y = bb.short.toInt()
                val win = windows[wid] ?: return
                val oldParent = windows[win.parentId]
                oldParent?.children?.remove(wid)
                win.parentId = newParentId
                win.x = x
                win.y = y
                val newParent = windows[newParentId]
                newParent?.children?.addIfAbsent(wid)
                // If an external WM reparented a desktop/dock client into a wrapper frame, keep frame layer aligned
                val prevChildX = win.x
                val prevChildY = win.y
                val prevChildW = win.width
                val prevChildH = win.height
                val prevWrapGeom = newParent?.let { intArrayOf(it.x, it.y, it.width, it.height) }
                newParent?.let { wrapper ->
                    if (win.isDesktopWindow || win.isDockWindow) {
                        enforceShellWindowGeometryAndStacking(wrapper)
                    }
                    windows[wrapper.parentId]?.let { grandParent ->
                        reorderParentChildrenByLayer(grandParent)
                    }
                }
                val reparentEv = buildReparentNotifyEvent(wid, wid, newParentId, win.x, win.y, win.overrideRedirect)
                sendEventToWindow(win, reparentEv)
                sendEventToSubscribers(win, STRUCTURE_NOTIFY_MASK, reparentEv, excludeClient = win.ownerClient)
                if (oldParent != null) {
                    sendEventToSubscribers(oldParent, SUBSTRUCTURE_NOTIFY_MASK, buildReparentNotifyEvent(oldParent.id, wid, newParentId, win.x, win.y, win.overrideRedirect))
                }
                if (newParent != null && newParent !== oldParent) {
                    sendEventToSubscribers(newParent, SUBSTRUCTURE_NOTIFY_MASK, buildReparentNotifyEvent(newParent.id, wid, newParentId, win.x, win.y, win.overrideRedirect))
                }
                if (newParent != null && prevWrapGeom != null &&
                    (newParent.x != prevWrapGeom[0] || newParent.y != prevWrapGeom[1] || newParent.width != prevWrapGeom[2] || newParent.height != prevWrapGeom[3])
                ) {
                    val wrapCfgEv = buildConfigureNotifyEvent(newParent.id, newParent.id, 0, newParent.x, newParent.y, newParent.width, newParent.height, newParent.overrideRedirect)
                    sendEventToWindow(newParent, wrapCfgEv)
                    sendEventToSubscribers(newParent, STRUCTURE_NOTIFY_MASK, wrapCfgEv, excludeClient = newParent.ownerClient)
                }
                if (win.x != prevChildX || win.y != prevChildY || win.width != prevChildW || win.height != prevChildH) {
                    val cfgEv = buildConfigureNotifyEvent(win.id, win.id, 0, win.x, win.y, win.width, win.height, win.overrideRedirect)
                    sendEventToWindow(win, cfgEv)
                    sendEventToSubscribers(win, STRUCTURE_NOTIFY_MASK, cfgEv, excludeClient = win.ownerClient)
                }
                if (win.mapped) {
                    if (isWindowTreeMapped(win) && !win.inputOnly) {
                        notifyNewlyViewableSubtree(win)
                    }
                    recompositeVisibleWindows()
                    publishMappedWindowsSnapshot()
                }
            }

            8 -> { // MapWindow
                if (body.size < 4) return
                val wid = bb.int
                val win = windows[wid] ?: return
                val parent = windows[win.parentId]
                // Real X11 ICCCM/EWMH SubstructureRedirect routing (used by xfwm4/openbox to frame apps!)
                if (wid != ROOT_WINDOW_ID && !win.overrideRedirect && parent != null) {
                    val redirectClient = findSubstructureRedirectClient(parent, client)
                    if (redirectClient != null) {
                        redirectClient.sendEvent(buildMapRequestEvent(parent.id, wid))
                        return
                    }
                }
                val wasMapped = win.mapped
                val wasViewable = isWindowTreeMapped(win)
                val shellChildPreGeom = win.children.mapNotNull { cid ->
                    windows[cid]?.takeIf { it.isDesktopWindow || it.isDockWindow }?.let {
                        it to intArrayOf(it.x, it.y, it.width, it.height)
                    }
                }
                win.mapped = true
                win.minimized = false
                enforceShellWindowGeometryAndStacking(win)
                if (hasHostWindowDecorations()) {
                    cascadeWindowPositionIfNeeded(win)
                }
                // Rescue off-screen top-level installer/app windows (e.g. mapped at y=-108 or y=-198)
                // so titlebars and top edges stay reachable inside the virtual desktop.
                if (wid != ROOT_WINDOW_ID &&
                    !win.inputOnly &&
                    !win.isDesktopWindow &&
                    !win.isDockWindow &&
                    !win.isPopupOrMenu &&
                    !win.overrideRedirect &&
                    win.width >= 120 &&
                    win.height >= 80
                ) {
                    val parentW = parent?.width?.takeIf { it > 0 } ?: screenWidth
                    val parentH = parent?.height?.takeIf { it > 0 } ?: screenHeight
                    if (win.y < 0) {
                        win.y = 0
                    }
                    if (win.x < 0 && win.width <= parentW) {
                        win.x = ((parentW - win.width) / 2).coerceAtLeast(0)
                    } else if (win.x < -win.width / 2) {
                        win.x = 0
                    }
                    if (win.y >= parentH - 32) {
                        win.y = (parentH - win.height).coerceAtLeast(0)
                    }
                }
                if (wid != ROOT_WINDOW_ID && !win.inputOnly) {
                    if (parent != null) {
                        parent.children.remove(wid)
                        parent.children.add(wid)
                        reorderParentChildrenByLayer(parent)
                    }
                    val hasShellChild = win.children.any { cid ->
                        windows[cid]?.let { it.isDesktopWindow || it.isDockWindow || it.isSplashWindow } == true
                    }
                    val isWmOwnedFrame = externalWmActive && win.parentId == ROOT_WINDOW_ID && win.children.any { cid ->
                        windows[cid]?.ownerClient === win.ownerClient
                    }
                    if (!win.isDesktopWindow &&
                        !win.isDockWindow &&
                        !win.isSplashWindow &&
                        !win.isPopupOrMenu &&
                        !win.overrideRedirect &&
                        !hasShellChild &&
                        !isWmOwnedFrame
                    ) {
                        val prevFocus = focusedWindowId
                        if (prevFocus != ROOT_WINDOW_ID && prevFocus != wid) {
                            windows[prevFocus]?.let { prevWin ->
                                sendEventToWindow(prevWin, buildFocusOutEvent(prevWin.id))
                            }
                        }
                        focusedWindowId = wid
                        updateRootActiveWindowProperty(wid)
                    }
                    if (win.isDockWindow || win.strutLeft > 0 || win.strutRight > 0 || win.strutTop > 0 || win.strutBottom > 0) {
                        recomputeRootWorkArea()
                    }
                    val mappedCount = windowsMappedLogged.incrementAndGet()
                    _mappedWindowCount.value = mappedCount
                    if (mappedCount <= 8 || win.isDesktopWindow || win.isDockWindow || hasShellChild) {
                        onLog("SYSTEM", "[SNAPVM-X11] Mapped window 0x${wid.toString(16)} (${win.width}x${win.height} @ ${win.x},${win.y}, d=${win.depth}, desktop=${win.isDesktopWindow}, dock=${win.isDockWindow}, parent=0x${win.parentId.toString(16)})")
                    }
                    scheduleDiagSummaryIfNeeded()
                }
                // Notify any wrapped shell children (xfce4-panel / xfdesktop) whose geometry was normalized by enforceShellWindowGeometryAndStacking
                for ((child, prev) in shellChildPreGeom) {
                    if (child.x != prev[0] || child.y != prev[1] || child.width != prev[2] || child.height != prev[3]) {
                        val childCfgEv = buildConfigureNotifyEvent(child.id, child.id, 0, child.x, child.y, child.width, child.height, child.overrideRedirect)
                        sendEventToWindow(child, childCfgEv)
                        sendEventToSubscribers(child, STRUCTURE_NOTIFY_MASK, childCfgEv, excludeClient = child.ownerClient)
                    }
                }
                // Send ConfigureNotify (22), MapNotify (19), FocusIn (9), VisibilityNotify (15), and Expose (12)
                val cfgEv = buildConfigureNotifyEvent(win.id, win.id, 0, win.x, win.y, win.width, win.height, win.overrideRedirect)
                sendEventToWindow(win, cfgEv)
                sendEventToSubscribers(win, STRUCTURE_NOTIFY_MASK, cfgEv, excludeClient = win.ownerClient)
                val mapEv = buildMapNotifyEvent(win.id, win.id, win.overrideRedirect)
                sendEventToWindow(win, mapEv)
                sendEventToSubscribers(win, STRUCTURE_NOTIFY_MASK, mapEv, excludeClient = win.ownerClient)
                if (parent != null && wid != ROOT_WINDOW_ID) {
                    sendEventToSubscribers(
                        parent,
                        SUBSTRUCTURE_NOTIFY_MASK,
                        buildMapNotifyEvent(parent.id, win.id, win.overrideRedirect)
                    )
                }
                if (wid != ROOT_WINDOW_ID && !win.inputOnly && !win.isDesktopWindow && !win.isDockWindow) {
                    sendEventToWindow(win, buildFocusInEvent(win.id))
                }
                val nowViewable = isWindowTreeMapped(win)
                if (nowViewable && (!wasViewable || !wasMapped)) {
                    // Per X11 spec: mapping a parent frame makes all mapped descendants transition IsUnviewable -> IsViewable,
                    // so EVERY mapped InputOutput descendant (e.g. xfce4-panel/xfdesktop inside xfwm4 frame) MUST receive VisibilityNotify + Expose!
                    notifyNewlyViewableSubtree(win)
                } else if (!win.inputOnly) {
                    sendEventToWindow(win, buildExposeEvent(win.id, 0, 0, win.width, win.height))
                }
                recompositeVisibleWindows()
                publishMappedWindowsSnapshot()
                maybeAutoBypassWineUacDialog(win)
            }

            9 -> { // MapSubwindows
                if (body.size < 4) return
                val wid = bb.int
                val parent = windows[wid] ?: return
                val parentViewable = isWindowTreeMapped(parent)
                parent.children.forEach { cid ->
                    windows[cid]?.let { child ->
                        child.mapped = true
                        child.minimized = false
                        val cfgEv = buildConfigureNotifyEvent(child.id, child.id, 0, child.x, child.y, child.width, child.height, child.overrideRedirect)
                        sendEventToWindow(child, cfgEv)
                        sendEventToSubscribers(child, STRUCTURE_NOTIFY_MASK, cfgEv, excludeClient = child.ownerClient)
                        val mapEv = buildMapNotifyEvent(child.id, child.id, child.overrideRedirect)
                        sendEventToWindow(child, mapEv)
                        sendEventToSubscribers(child, STRUCTURE_NOTIFY_MASK, mapEv, excludeClient = child.ownerClient)
                        sendEventToSubscribers(parent, SUBSTRUCTURE_NOTIFY_MASK, buildMapNotifyEvent(parent.id, child.id, child.overrideRedirect))
                        if (parentViewable && !child.inputOnly) {
                            notifyNewlyViewableSubtree(child)
                        } else if (!child.inputOnly) {
                            sendEventToWindow(child, buildExposeEvent(child.id, 0, 0, child.width, child.height))
                        }
                    }
                }
                recompositeVisibleWindows()
                publishMappedWindowsSnapshot()
            }

            10 -> { // UnmapWindow
                if (body.size < 4) return
                val wid = bb.int
                windows[wid]?.let { win ->
                    win.mapped = false
                    win.minimized = false
                    clearPointerGrabIfAffected(wid)
                    if (win.isDockWindow || win.strutLeft > 0 || win.strutRight > 0 || win.strutTop > 0 || win.strutBottom > 0) {
                        recomputeRootWorkArea()
                    }
                    val unmapEv = buildUnmapNotifyEvent(win.id, win.id)
                    sendEventToWindow(win, unmapEv)
                    sendEventToSubscribers(win, STRUCTURE_NOTIFY_MASK, unmapEv, excludeClient = win.ownerClient)
                    windows[win.parentId]?.let { parentWin ->
                        sendEventToSubscribers(parentWin, SUBSTRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(parentWin.id, win.id))
                    }
                }
                recompositeVisibleWindows()
                publishMappedWindowsSnapshot()
            }

            11 -> { // UnmapSubwindows
                if (body.size < 4) return
                val wid = bb.int
                val parent = windows[wid] ?: return
                var affectsWorkArea = false
                for (cid in parent.children.toList()) {
                    val child = windows[cid] ?: continue
                    if (!child.mapped) continue
                    child.mapped = false
                    child.minimized = false
                    clearPointerGrabIfAffected(cid)
                    if (child.isDockWindow || child.strutLeft > 0 || child.strutRight > 0 || child.strutTop > 0 || child.strutBottom > 0) {
                        affectsWorkArea = true
                    }
                    val unmapEv = buildUnmapNotifyEvent(child.id, child.id)
                    sendEventToWindow(child, unmapEv)
                    sendEventToSubscribers(child, STRUCTURE_NOTIFY_MASK, unmapEv, excludeClient = child.ownerClient)
                    sendEventToSubscribers(parent, SUBSTRUCTURE_NOTIFY_MASK, buildUnmapNotifyEvent(parent.id, child.id))
                }
                if (affectsWorkArea) {
                    recomputeRootWorkArea()
                }
                recompositeVisibleWindows()
                publishMappedWindowsSnapshot()
            }

            12 -> { // ConfigureWindow
                if (body.size < 8) return
                val wid = bb.int
                val mask = bb.short.toInt() and 0xFFFF
                bb.short // pad
                val win = windows[wid] ?: return
                var reqX = win.x
                var reqY = win.y
                var reqW = win.width
                var reqH = win.height
                var reqBorder = 0
                var reqSibling = 0
                var reqStackMode = 0
                // Per X11 protocol spec: x/y are INT16, w/h/border are CARD16, stackMode is CARD8 in low bits of 32-bit value words
                if ((mask and 0x01) != 0 && bb.remaining() >= 4) reqX = (bb.int and 0xFFFF).toShort().toInt()
                if ((mask and 0x02) != 0 && bb.remaining() >= 4) reqY = (bb.int and 0xFFFF).toShort().toInt()
                if ((mask and 0x04) != 0 && bb.remaining() >= 4) reqW = (bb.int and 0xFFFF).coerceIn(1, 4096)
                if ((mask and 0x08) != 0 && bb.remaining() >= 4) reqH = (bb.int and 0xFFFF).coerceIn(1, 4096)
                if ((mask and 0x10) != 0 && bb.remaining() >= 4) reqBorder = bb.int and 0xFFFF
                if ((mask and 0x20) != 0 && bb.remaining() >= 4) reqSibling = bb.int
                if ((mask and 0x40) != 0 && bb.remaining() >= 4) reqStackMode = bb.int and 0xFF

                val parent = windows[win.parentId]
                if (wid != ROOT_WINDOW_ID && !win.overrideRedirect && parent != null) {
                    val redirectClient = findSubstructureRedirectClient(parent, client)
                    if (redirectClient != null) {
                        redirectClient.sendEvent(
                            buildConfigureRequestEvent(
                                parentId = parent.id,
                                windowId = wid,
                                sibling = reqSibling,
                                x = reqX,
                                y = reqY,
                                w = reqW,
                                h = reqH,
                                borderWidth = reqBorder,
                                valueMask = mask,
                                stackMode = reqStackMode
                            )
                        )
                        return
                    }
                }

                val oldW = win.width
                val oldH = win.height
                val shellChildPreGeom = win.children.mapNotNull { cid ->
                    windows[cid]?.takeIf { it.isDesktopWindow || it.isDockWindow }?.let {
                        it to intArrayOf(it.x, it.y, it.width, it.height)
                    }
                }
                if ((mask and 0x01) != 0) win.x = reqX
                if ((mask and 0x02) != 0) win.y = reqY
                if ((mask and 0x04) != 0) win.width = reqW
                if ((mask and 0x08) != 0) win.height = reqH
                if ((mask and 0x40) != 0 && parent != null) {
                    parent.children.remove(wid)
                    val sibIdx = if ((mask and 0x20) != 0 && reqSibling != 0) parent.children.indexOf(reqSibling) else -1
                    if (sibIdx >= 0) {
                        if (reqStackMode == 1) { // Below sibling
                            parent.children.add(sibIdx, wid)
                        } else { // Above sibling
                            parent.children.add((sibIdx + 1).coerceAtMost(parent.children.size), wid)
                        }
                    } else if (reqStackMode == 1) { // Below all
                        parent.children.add(0, wid)
                    } else { // Above all / TopIf / Opposite
                        parent.children.add(wid)
                    }
                    reorderParentChildrenByLayer(parent)
                }
                enforceShellWindowGeometryAndStacking(win)
                val resizedBounds = (win.width != oldW || win.height != oldH)
                if (resizedBounds) {
                    synchronized(fbLock) {
                        val oldBmp = win.backingBitmap
                        if (oldBmp != null && !oldBmp.isRecycled) {
                            val resized = safeCreateBitmap(win.width, win.height)
                            if (resized != null) {
                                val resizedCanvas = Canvas(resized)
                                resizedCanvas.drawBitmap(oldBmp, 0f, 0f, null)
                                win.backingBitmap = resized
                                win.cachedCanvas = resizedCanvas
                                oldBmp.recycle()
                            } else {
                                win.cachedCanvas = null
                                win.backingBitmap = null
                                oldBmp.recycle()
                            }
                        } else {
                            win.cachedCanvas = null
                            win.backingBitmap = null
                        }
                    }
                }
                if (hasHostWindowDecorations() && win.mapped && dragWindowId != wid && !win.isMaximized && !win.isFullscreen && shouldDrawSnapVmTitlebar(win)) {
                    if (win.x < 8) win.x = 8
                    if (win.y < getTitlebarHeight() + 4) win.y = getTitlebarHeight() + 4
                }
                val cfgEv = buildConfigureNotifyEvent(win.id, win.id, reqSibling, win.x, win.y, win.width, win.height, win.overrideRedirect)
                sendEventToWindow(win, cfgEv)
                sendEventToSubscribers(win, STRUCTURE_NOTIFY_MASK, cfgEv, excludeClient = win.ownerClient)
                if (parent != null && wid != ROOT_WINDOW_ID) {
                    sendEventToSubscribers(
                        parent,
                        SUBSTRUCTURE_NOTIFY_MASK,
                        buildConfigureNotifyEvent(parent.id, win.id, reqSibling, win.x, win.y, win.width, win.height, win.overrideRedirect)
                    )
                }
                val winViewable = isWindowTreeMapped(win)
                for ((child, prev) in shellChildPreGeom) {
                    if (child.x != prev[0] || child.y != prev[1] || child.width != prev[2] || child.height != prev[3]) {
                        val childCfgEv = buildConfigureNotifyEvent(child.id, child.id, 0, child.x, child.y, child.width, child.height, child.overrideRedirect)
                        sendEventToWindow(child, childCfgEv)
                        sendEventToSubscribers(child, STRUCTURE_NOTIFY_MASK, childCfgEv, excludeClient = child.ownerClient)
                        if (winViewable && child.mapped && !child.inputOnly) {
                            sendEventToWindow(child, buildExposeEvent(child.id, 0, 0, child.width, child.height))
                        }
                    }
                }
                if (win.mapped) {
                    if (resizedBounds && !win.inputOnly) {
                        sendEventToWindow(win, buildExposeEvent(win.id, 0, 0, win.width, win.height))
                    }
                    if (win.isDockWindow || win.strutLeft > 0 || win.strutRight > 0 || win.strutTop > 0 || win.strutBottom > 0) {
                        recomputeRootWorkArea()
                    }
                    scheduleCoalescedRecomposite()
                    publishMappedWindowsSnapshot()
                }
            }

            14 -> { // GetGeometry
                if (body.size < 4) return
                val drawableId = bb.int
                val win = windows[drawableId]
                val pix = pixmaps[drawableId]
                val w = win?.width ?: pix?.width ?: framebuffer.width
                val h = win?.height ?: pix?.height ?: framebuffer.height
                val x = win?.x ?: 0
                val y = win?.y ?: 0
                val depth = win?.depth ?: pix?.depth ?: 24
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = depth)
                reply.putInt(8, ROOT_WINDOW_ID)
                reply.putShort(12, x.toShort())
                reply.putShort(14, y.toShort())
                reply.putShort(16, w.toShort())
                reply.putShort(18, h.toShort())
                reply.putShort(20, 0) // borderWidth
                sendReply(client, opcode, seq, reply.array())
            }

            15 -> { // QueryTree
                if (body.size < 4) return
                val wid = bb.int
                val win = windows[wid] ?: windows[ROOT_WINDOW_ID] ?: return
                val childList = win.children.toList()
                val reply = allocateReply(client.byteOrder, 32 + childList.size * 4, seq, dataByte = 0)
                reply.putInt(8, ROOT_WINDOW_ID)
                reply.putInt(12, win.parentId)
                reply.putShort(16, childList.size.toShort())
                childList.forEachIndexed { idx, cid ->
                    reply.putInt(32 + idx * 4, cid)
                }
                sendReply(client, opcode, seq, reply.array())
            }

            16 -> { // InternAtom
                if (body.size < 4) return
                val nameLen = bb.short.toInt() and 0xFFFF
                bb.short // pad
                val name = if (nameLen > 0 && bb.remaining() >= nameLen) {
                    val bytes = ByteArray(nameLen)
                    bb.get(bytes)
                    String(bytes, Charsets.ISO_8859_1)
                } else {
                    ""
                }
                val onlyIfExists = dataByte != 0
                val atomId = atomsByName[name] ?: if (!onlyIfExists && name.isNotEmpty()) {
                    val assigned = nextAtomId.getAndIncrement()
                    atomsByName[name] = assigned
                    atomsById[assigned] = name
                    assigned
                } else {
                    0
                }
                if (name.isNotEmpty()) {
                    client.annotateLastOp("op16($name)")
                }
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putInt(8, atomId)
                sendReply(client, opcode, seq, reply.array())
            }

            17 -> { // GetAtomName
                if (body.size < 4) return
                val atomId = bb.int
                val name = atomsById[atomId].orEmpty()
                val nameBytes = name.toByteArray(Charsets.ISO_8859_1)
                val padded = nameBytes.size + pad4(nameBytes.size)
                val reply = allocateReply(client.byteOrder, 32 + padded, seq, dataByte = 0)
                reply.putShort(8, nameBytes.size.toShort())
                if (nameBytes.isNotEmpty()) {
                    reply.position(32)
                    reply.put(nameBytes)
                }
                sendReply(client, opcode, seq, reply.array())
            }

            18 -> { // ChangeProperty
                if (body.size < 20) return
                val wid = bb.int
                val propertyAtom = bb.int
                val typeAtom = bb.int
                val format = bb.get().toInt() and 0xFF
                bb.get(); bb.get(); bb.get()
                val numItems = bb.int.coerceAtLeast(0)
                val byteLen = (numItems * (format / 8)).coerceAtMost(bb.remaining())
                val data = ByteArray(byteLen)
                if (byteLen > 0) bb.get(data)
                windows[wid]?.let { win ->
                    val preWinGeom = intArrayOf(win.x, win.y, win.width, win.height)
                    val topFrame = findTopLevelAncestorFrame(win)
                    val preFrameGeom = topFrame?.let { intArrayOf(it.x, it.y, it.width, it.height) }
                    val existing = win.properties[propertyAtom]
                    val finalData = when (dataByte) {
                        1 -> if (existing != null) data + existing.data else data // Prepend
                        2 -> if (existing != null) existing.data + data else data // Append
                        else -> data // Replace
                    }
                    val needsRecomposite = applyWindowProperty(
                        win = win,
                        propertyAtom = propertyAtom,
                        typeAtom = typeAtom,
                        format = format,
                        finalData = finalData,
                        byteOrder = client.byteOrder
                    )
                    // Forward clipboard writes back to Android ClipboardManager when a client owns CLIPBOARD
                    val clipboardAtom = atomsByName["CLIPBOARD"] ?: -1
                    val utf8Atom = atomsByName["UTF8_STRING"] ?: -1
                    val netWmNameAtom = atomsByName["_NET_WM_NAME"] ?: -1
                    if ((typeAtom == utf8Atom || typeAtom == 31) &&
                        finalData.isNotEmpty() &&
                        clipboardAtom > 0 &&
                        selectionOwners[clipboardAtom] == wid &&
                        propertyAtom != 39 &&
                        propertyAtom != netWmNameAtom
                    ) {
                        val copied = String(finalData, if (typeAtom == 31) Charsets.ISO_8859_1 else Charsets.UTF_8)
                            .trimEnd('\u0000')
                        if (copied.isNotEmpty()) {
                            hostClipboardFallbackText = copied
                            runCatching { onClipboardTextCopied(copied) }
                        }
                    }
                    if (needsRecomposite && win.mapped) {
                        enforceShellWindowGeometryAndStacking(win)
                        cascadeWindowPositionIfNeeded(win)
                        scheduleCoalescedRecomposite()
                    }
                    if (topFrame != null && preFrameGeom != null &&
                        (topFrame.x != preFrameGeom[0] || topFrame.y != preFrameGeom[1] || topFrame.width != preFrameGeom[2] || topFrame.height != preFrameGeom[3])
                    ) {
                        val fCfgEv = buildConfigureNotifyEvent(topFrame.id, topFrame.id, 0, topFrame.x, topFrame.y, topFrame.width, topFrame.height, topFrame.overrideRedirect)
                        sendEventToWindow(topFrame, fCfgEv)
                        sendEventToSubscribers(topFrame, STRUCTURE_NOTIFY_MASK, fCfgEv, excludeClient = topFrame.ownerClient)
                    }
                    if (win.x != preWinGeom[0] || win.y != preWinGeom[1] || win.width != preWinGeom[2] || win.height != preWinGeom[3]) {
                        val wCfgEv = buildConfigureNotifyEvent(win.id, win.id, 0, win.x, win.y, win.width, win.height, win.overrideRedirect)
                        sendEventToWindow(win, wCfgEv)
                        sendEventToSubscribers(win, STRUCTURE_NOTIFY_MASK, wCfgEv, excludeClient = win.ownerClient)
                    }
                    if ((win.eventMask and PROPERTY_CHANGE_MASK) != 0) {
                        sendEventToSubscribers(win, PROPERTY_CHANGE_MASK, buildPropertyNotifyEvent(win.id, propertyAtom, deleted = false))
                    }
                }
            }

            19 -> { // DeleteProperty
                if (body.size < 8) return
                val wid = bb.int
                val prop = bb.int
                windows[wid]?.let { win ->
                    val removedProp = clearWindowProperty(win, prop)
                    if (removedProp != null) {
                        if (win.mapped) {
                            scheduleCoalescedRecomposite()
                        }
                        if ((win.eventMask and PROPERTY_CHANGE_MASK) != 0) {
                            sendEventToSubscribers(win, PROPERTY_CHANGE_MASK, buildPropertyNotifyEvent(win.id, prop, deleted = true))
                        }
                    }
                }
            }

            20 -> { // GetProperty
                if (body.size < 20) {
                    onLog("STDERR", "[SNAPVM-X11-WARN] Truncated op20 GetProperty (len=${body.size}, seq=$seq)")
                    val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                    sendReply(client, 20, seq, reply.array())
                    return
                }
                val deleteFlag = dataByte != 0
                val wid = bb.int
                val propAtom = bb.int
                val propName = atomsById[propAtom] ?: "#$propAtom"
                client.annotateLastOp("op20($propName)")
                val requestedTypeAtom = bb.int
                // X11 long_offset and long_length are unsigned CARD32 (~0L = 0xFFFFFFFF means "all bytes")
                val longOffset = bb.int.toLong() and 0xFFFFFFFFL
                val longLength = bb.int.toLong() and 0xFFFFFFFFL
                val prop = windows[wid]?.properties?.get(propAtom)
                if (prop == null) {
                    val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                    reply.putInt(8, 0) // type = None
                    reply.putInt(12, 0) // bytesAfter = 0
                    reply.putInt(16, 0) // valueLen = 0
                    sendReply(client, 20, seq, reply.array())
                } else if (requestedTypeAtom != 0 && requestedTypeAtom != prop.typeAtom) {
                    // X11 spec: mismatched requested type returns type/format/bytesAfter with 0 value length
                    val reply = allocateReply(client.byteOrder, 32, seq, dataByte = prop.format)
                    reply.putInt(8, prop.typeAtom)
                    reply.putInt(12, prop.data.size)
                    reply.putInt(16, 0)
                    sendReply(client, 20, seq, reply.array())
                } else {
                    val totalBytes = prop.data.size
                    val startByte = (longOffset * 4L).coerceAtMost(totalBytes.toLong()).toInt()
                    val remainingBytes = (totalBytes - startByte).coerceAtLeast(0).toLong()
                    val requestedBytes = if (longLength >= 0x1FFFFFFFL) remainingBytes else (longLength * 4L)
                    val maxLenBytes = requestedBytes.coerceAtMost(remainingBytes).toInt().coerceAtLeast(0)
                    val slice = if (maxLenBytes > 0) prop.data.copyOfRange(startByte, startByte + maxLenBytes) else ByteArray(0)
                    val bytesAfter = (totalBytes - (startByte + slice.size)).coerceAtLeast(0)
                    if (deleteFlag && bytesAfter == 0) {
                        windows[wid]?.properties?.remove(propAtom)
                    }
                    val padded = slice.size + pad4(slice.size)
                    val reply = allocateReply(client.byteOrder, 32 + padded, seq, dataByte = prop.format)
                    reply.putInt(8, prop.typeAtom)
                    reply.putInt(12, bytesAfter)
                    val unitBytes = (prop.format / 8).coerceAtLeast(1)
                    val units = slice.size / unitBytes
                    reply.putInt(16, units)
                    if (slice.isNotEmpty()) {
                        reply.position(32)
                        reply.put(slice)
                    }
                    sendReply(client, 20, seq, reply.array())
                }
            }

            21 -> { // ListProperties
                if (body.size < 4) return
                val wid = bb.int
                val atomList = windows[wid]?.properties?.keys?.toList().orEmpty()
                val reply = allocateReply(client.byteOrder, 32 + atomList.size * 4, seq, dataByte = 0)
                reply.putShort(8, atomList.size.toShort())
                atomList.forEachIndexed { idx, atomId -> reply.putInt(32 + idx * 4, atomId) }
                sendReply(client, opcode, seq, reply.array())
            }

            22 -> { // SetSelectionOwner
                if (body.size < 12) return
                val owner = bb.int
                val selection = bb.int
                val time = bb.int
                val prevOwner = selectionOwners[selection]
                if (owner == 0) {
                    selectionOwners.remove(selection)
                } else {
                    selectionOwners[selection] = owner
                }
                if (prevOwner != null && prevOwner != 0 && prevOwner != owner) {
                    val prevWin = windows[prevOwner]
                    val newOwnerClient = if (owner != 0) windows[owner]?.ownerClient else null
                    if (prevWin != null && prevWin.ownerClient !== newOwnerClient) {
                        val clearEv = ByteBuffer.allocate(32).order(client.byteOrder)
                        clearEv.put(0, 29) // SelectionClear
                        clearEv.putInt(4, if (time != 0) time else nextX11Timestamp())
                        clearEv.putInt(8, prevOwner)
                        clearEv.putInt(12, selection)
                        sendEventToWindow(prevWin, clearEv.array())
                    }
                }
                val selName = atomsById[selection]
                if (selName == "WM_S0" && owner != 0) {
                    onLog("SYSTEM", "[SNAPVM-X11] Selection WM_S0 claimed by window 0x${owner.toString(16)} (client #${client.clientId})")
                }
                // If Wine claimed CLIPBOARD and already populated a text property, sync to Android ClipboardManager
                val clipboardAtom = atomsByName["CLIPBOARD"] ?: -1
                if (owner != 0 && selection == clipboardAtom) {
                    val utf8Atom = atomsByName["UTF8_STRING"] ?: -1
                    windows[owner]?.properties?.values?.firstOrNull { prop ->
                        (prop.typeAtom == utf8Atom || prop.typeAtom == 31) && prop.data.isNotEmpty()
                    }?.let { prop ->
                        val text = String(prop.data, if (prop.typeAtom == 31) Charsets.ISO_8859_1 else Charsets.UTF_8)
                            .trimEnd('\u0000')
                        if (text.isNotEmpty()) {
                            hostClipboardFallbackText = text
                            runCatching { onClipboardTextCopied(text) }
                        }
                    }
                }
            }

            23 -> { // GetSelectionOwner
                if (body.size < 4) return
                val selection = bb.int
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putInt(8, selectionOwners[selection] ?: 0)
                sendReply(client, opcode, seq, reply.array())
            }

            24 -> { // ConvertSelection -> ALWAYS emit immediate 32-byte SelectionNotify (type 31)
                if (body.size < 20) return
                val requestor = bb.int
                val selection = bb.int
                val target = bb.int
                val property = bb.int
                val time = bb.int

                val clipboardAtom = atomsByName["CLIPBOARD"] ?: -1
                val primaryAtom = atomsByName["PRIMARY"] ?: 1
                val targetsAtom = atomsByName["TARGETS"] ?: -1
                val utf8Atom = atomsByName["UTF8_STRING"] ?: -1
                val stringAtom = atomsByName["STRING"] ?: 31
                val textAtom = atomsByName["TEXT"] ?: -1
                val atomType = atomsByName["ATOM"] ?: 4

                val activeClipText = runCatching { clipboardTextProvider() }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?: hostClipboardFallbackText.takeIf { it.isNotEmpty() }

                val reqWin = windows[requestor]
                val effectiveProp = if (property != 0) property else target
                var replyProp = 0

                if (reqWin != null &&
                    !activeClipText.isNullOrEmpty() &&
                    (selection == clipboardAtom || selection == primaryAtom)
                ) {
                    when {
                        targetsAtom > 0 && target == targetsAtom -> {
                            val supported = intArrayOf(targetsAtom, utf8Atom, stringAtom).filter { it > 0 }.toIntArray()
                            reqWin.properties[effectiveProp] = XProperty(atomType, 32, packInt32ArrayLE(*supported))
                            replyProp = effectiveProp
                        }
                        target == utf8Atom || target == stringAtom || (textAtom > 0 && target == textAtom) -> {
                            val bytes = if (target == stringAtom) {
                                activeClipText.toByteArray(Charsets.ISO_8859_1)
                            } else {
                                activeClipText.toByteArray(Charsets.UTF_8)
                            }
                            reqWin.properties[effectiveProp] = XProperty(target, 8, bytes)
                            replyProp = effectiveProp
                        }
                    }
                }

                // Immediately send 32-byte SelectionNotify (type 31) so Wine NEVER times out waiting 5s
                val notifyEvent = buildSelectionNotifyEvent(
                    byteOrder = client.byteOrder,
                    time = time,
                    requestor = requestor,
                    selection = selection,
                    target = target,
                    property = replyProp
                )
                client.sendEvent(notifyEvent)
            }

            25 -> { // SendEvent (X11 Core Protocol Section 11: PointerWindow / InputFocus / strict eventMask routing)
                if (body.size >= 40) {
                    val propagate = (dataByte != 0)
                    val destWinId = bb.int
                    val eventMask = bb.int
                    val eventPayload = ByteArray(32)
                    bb.get(eventPayload)
                    val rawEventCode = eventPayload[0].toInt() and 0x7F
                    // Set bit 7 on event code to mark SendEvent origin per X11 spec
                    eventPayload[0] = (rawEventCode or 0x80).toByte()
                    val pointerWin = findDeepestWindowAt(pointerX, pointerY)?.first
                    val target: XWindow? = when (destWinId) {
                        0 -> pointerWin ?: windows[ROOT_WINDOW_ID] // PointerWindow
                        1 -> { // InputFocus
                            val focusWin = windows[focusedWindowId]
                            if (focusWin != null && pointerWin != null && isSameOrDescendantWindow(pointerWin.id, focusWin.id)) {
                                pointerWin
                            } else {
                                focusWin ?: pointerWin ?: windows[ROOT_WINDOW_ID]
                            }
                        }
                        else -> windows[destWinId]
                    }
                    // Prevent WM synthetic pointer/key forwarding (e.g. xfwm4 ButtonPress -> SendEvent + AllowEvents)
                    // from ever echoing back to the sending client in a feedback loop.
                    val excludeSelf = if (rawEventCode in 2..6) client else null
                    if (target != null) {
                        if (eventMask == 0) {
                            // X11 spec: eventMask == 0 sends to the client that created `destination`.
                            // For EWMH ClientMessage (33) sent to ROOT with mask 0, preserve root-client delivery;
                            // never broadcast synthetic input events (ButtonPress/KeyPress) on ROOT.
                            val owner = target.ownerClient
                            if (owner != null) {
                                if (!owner.closed.get() && owner !== excludeSelf) {
                                    owner.sendEvent(eventPayload)
                                }
                            } else if (target.id == ROOT_WINDOW_ID && rawEventCode == 33) {
                                sendEventToWindow(target, eventPayload)
                            }
                        } else {
                            // X11 spec: deliver to clients selecting `eventMask` on `target`, or walk up ancestors
                            // ONLY if `propagate == true`. If none match, drop silently (never fall back to owner/broadcast).
                            var cur: XWindow? = target
                            var depth = 0
                            while (cur != null && depth < 16) {
                                val delivered = sendEventToSubscribers(
                                    win = cur,
                                    maskBit = eventMask,
                                    event32 = eventPayload,
                                    excludeClient = excludeSelf
                                )
                                if (delivered > 0 || !propagate || cur.id == ROOT_WINDOW_ID) {
                                    break
                                }
                                cur = windows[cur.parentId]
                                depth++
                            }
                        }
                    }
                }
            }

            26 -> { // GrabPointer
                var grabStatus = 0 // GrabSuccess
                if (body.size >= 4) {
                    val grabWinId = bb.int
                    val grabWin = windows[grabWinId]
                    if (grabWin != null && isWindowViewable(grabWin)) {
                        val prevPtrId = lastPointerWindowId
                        val ts = nextX11Timestamp()
                        val xState = vncMaskToX11State(pointerButtonMask)
                        if (prevPtrId != ROOT_WINDOW_ID && prevPtrId != grabWinId) {
                            windows[prevPtrId]?.let { prevWin ->
                                if (prevWin.mapped) {
                                    val (pAbsX, pAbsY) = computeWindowAbsoluteOrigin(prevWin.id)
                                    sendEventToWindow(
                                        prevWin,
                                        buildCrossingEvent(
                                            code = 8, // LeaveNotify
                                            detail = 3, // NotifyNonlinear
                                            timestamp = ts,
                                            root = ROOT_WINDOW_ID,
                                            eventWin = prevWin.id,
                                            child = 0,
                                            rootX = pointerX,
                                            rootY = pointerY,
                                            eventX = pointerX - pAbsX,
                                            eventY = pointerY - pAbsY,
                                            state = xState,
                                            mode = 1 // NotifyGrab
                                        )
                                    )
                                }
                            }
                        }
                        activePointerGrabWindowId = grabWinId
                        activePointerGrabOwnerEvents = (dataByte != 0)
                        activePointerGrabClient = client
                        lastPointerWindowId = grabWinId
                        val (gAbsX, gAbsY) = computeWindowAbsoluteOrigin(grabWinId)
                        sendEventToWindow(
                            grabWin,
                            buildCrossingEvent(
                                code = 7, // EnterNotify
                                detail = 3, // NotifyNonlinear
                                timestamp = nextX11Timestamp(),
                                root = ROOT_WINDOW_ID,
                                eventWin = grabWin.id,
                                child = 0,
                                rootX = pointerX,
                                rootY = pointerY,
                                eventX = pointerX - gAbsX,
                                eventY = pointerY - gAbsY,
                                state = xState,
                                mode = 1 // NotifyGrab
                            )
                        )
                    } else {
                        grabStatus = 3 // GrabNotViewable
                    }
                }
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = grabStatus)
                sendReply(client, opcode, seq, reply.array())
            }

            27 -> { // UngrabPointer
                val prevGrabId = activePointerGrabWindowId
                activePointerGrabWindowId = 0
                activePointerGrabOwnerEvents = false
                activePointerGrabClient = null
                val xState = vncMaskToX11State(pointerButtonMask)
                if (prevGrabId != 0 && prevGrabId != ROOT_WINDOW_ID) {
                    windows[prevGrabId]?.let { prevWin ->
                        if (prevWin.mapped) {
                            val (pAbsX, pAbsY) = computeWindowAbsoluteOrigin(prevWin.id)
                            sendEventToWindow(
                                prevWin,
                                buildCrossingEvent(
                                    code = 8, // LeaveNotify
                                    detail = 3,
                                    timestamp = nextX11Timestamp(),
                                    root = ROOT_WINDOW_ID,
                                    eventWin = prevWin.id,
                                    child = 0,
                                    rootX = pointerX,
                                    rootY = pointerY,
                                    eventX = pointerX - pAbsX,
                                    eventY = pointerY - pAbsY,
                                    state = xState,
                                    mode = 2 // NotifyUngrab
                                )
                            )
                        }
                    }
                }
                val under = findDeepestWindowAt(pointerX, pointerY)
                if (under != null) {
                    lastPointerWindowId = under.first.id
                    if (under.first.id != ROOT_WINDOW_ID) {
                        sendEventToWindow(
                            under.first,
                            buildCrossingEvent(
                                code = 7, // EnterNotify
                                detail = 3,
                                timestamp = nextX11Timestamp(),
                                root = ROOT_WINDOW_ID,
                                eventWin = under.first.id,
                                child = 0,
                                rootX = pointerX,
                                rootY = pointerY,
                                eventX = pointerX - under.second,
                                eventY = pointerY - under.third,
                                state = xState,
                                mode = 2 // NotifyUngrab
                            )
                        )
                    }
                } else {
                    lastPointerWindowId = ROOT_WINDOW_ID
                }
            }

            31 -> { // GrabKeyboard
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0) // GrabSuccess = 0
                sendReply(client, opcode, seq, reply.array())
            }

            35 -> { // AllowEvents (AsyncPointer=0, SyncPointer=1, ReplayPointer=2, ..., AsyncBoth=6, SyncBoth=7)
                val mode = dataByte
                if ((mode == 0 || mode == 2 || mode == 6) && activePointerGrabClient === client) {
                    activePointerGrabWindowId = 0
                    activePointerGrabOwnerEvents = false
                    activePointerGrabClient = null
                }
            }

            38 -> { // QueryPointer
                if (body.size < 4) return
                val wid = bb.int
                val (winX, winY, directChildId) = computeQueryPointerReplyCoords(wid) ?: return
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 1)
                reply.putInt(8, ROOT_WINDOW_ID)
                reply.putInt(12, directChildId)
                reply.putShort(16, pointerX.toShort())
                reply.putShort(18, pointerY.toShort())
                reply.putShort(20, winX.toShort())
                reply.putShort(22, winY.toShort())
                reply.putShort(24, vncMaskToX11State(pointerButtonMask).toShort())
                sendReply(client, opcode, seq, reply.array())
            }

            39 -> { // GetMotionEvents
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putInt(8, 0)
                sendReply(client, opcode, seq, reply.array())
            }

            40 -> { // TranslateCoordinates
                if (body.size < 12) return
                val srcId = bb.int
                val dstId = bb.int
                val srcX = bb.short.toInt()
                val srcY = bb.short.toInt()
                val (srcAbsX, srcAbsY) = computeWindowAbsoluteOrigin(srcId)
                val (dstAbsX, dstAbsY) = computeWindowAbsoluteOrigin(dstId)
                val dstX = srcX + srcAbsX - dstAbsX
                val dstY = srcY + srcAbsY - dstAbsY
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 1)
                reply.putInt(8, 0)
                reply.putShort(12, dstX.toShort())
                reply.putShort(14, dstY.toShort())
                sendReply(client, opcode, seq, reply.array())
            }

            41 -> { // WarpPointer
                if (body.size >= 20) {
                    bb.int; bb.int; bb.short; bb.short; bb.short; bb.short
                    val dx = bb.short.toInt()
                    val dy = bb.short.toInt()
                    pointerX = dx.coerceIn(0, framebuffer.width - 1)
                    pointerY = dy.coerceIn(0, framebuffer.height - 1)
                }
            }

            42 -> { // SetInputFocus
                if (body.size >= 4) {
                    val focus = bb.int
                    val nextFocus = when {
                        focus == 0 || focus == 1 -> ROOT_WINDOW_ID
                        windows.containsKey(focus) -> focus
                        else -> focusedWindowId
                    }
                    if (nextFocus != focusedWindowId) {
                        focusedWindowId = nextFocus
                        publishMappedWindowsSnapshot()
                    }
                }
            }

            43 -> { // GetInputFocus
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 1)
                reply.putInt(8, focusedWindowId)
                sendReply(client, opcode, seq, reply.array())
            }

            44 -> { // QueryKeymap
                val reply = allocateReply(client.byteOrder, 40, seq, dataByte = 0)
                sendReply(client, opcode, seq, reply.array())
            }

            47 -> { // QueryFont (minimal valid font metrics reply so legacy X11/Wine dialogs succeed)
                val reply = allocateReply(client.byteOrder, 60, seq, dataByte = 0)
                reply.putShort(8, 0) // minBounds leftSideBearing
                reply.putShort(12, 8) // characterWidth
                reply.putShort(14, 10) // ascent
                reply.putShort(16, 3) // descent
                reply.putShort(24, 0) // maxBounds
                reply.putShort(28, 8)
                reply.putShort(30, 10)
                reply.putShort(32, 3)
                reply.putShort(40, 32) // minCharOrByte2
                reply.putShort(42, 126) // maxCharOrByte2
                reply.putShort(44, 32) // defaultChar
                reply.putShort(52, 10) // fontAscent
                reply.putShort(54, 3) // fontDescent
                sendReply(client, opcode, seq, reply.array())
            }

            48 -> { // QueryTextExtents
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 10) // fontAscent
                reply.putShort(10, 3) // fontDescent
                reply.putShort(12, 10) // overallAscent
                reply.putShort(14, 3) // overallDescent
                reply.putInt(16, 8) // overallWidth
                reply.putInt(20, 0) // overallLeft
                reply.putInt(24, 8) // overallRight
                sendReply(client, opcode, seq, reply.array())
            }

            49 -> { // ListFonts
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 0)
                sendReply(client, opcode, seq, reply.array())
            }

            50 -> { // ListFontsWithInfo (end marker)
                val reply = allocateReply(client.byteOrder, 60, seq, dataByte = 0)
                sendReply(client, opcode, seq, reply.array())
            }

            52 -> { // GetFontPath
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 0)
                sendReply(client, opcode, seq, reply.array())
            }

            53 -> { // CreatePixmap
                if (body.size < 12) return
                val pid = bb.int
                bb.int // drawable
                val w = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
                val h = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
                val bmp = safeCreateBitmap(w, h) ?: return
                pixmaps[pid] = XPixmap(pid, w, h, dataByte.coerceAtLeast(1), bmp)
            }

            54 -> { // FreePixmap
                if (body.size < 4) return
                val pid = bb.int
                synchronized(fbLock) {
                    val removed = pixmaps.remove(pid)
                    val srcBmp = removed?.bitmap?.takeUnless { it.isRecycled }
                    if (srcBmp != null) {
                        if (removed.shmSegId != 0) {
                            xShmEngine.syncPixmapFromShm(
                                removed.shmSegId,
                                removed.shmOffset,
                                removed.width,
                                removed.height,
                                removed.depth,
                                srcBmp
                            )
                        }
                        // X11/XRender spec: retain pixmap pixels for both window background-pixmaps and live XRender Pictures.
                        xRenderEngine.retainBitmapForFreedPixmap(pid, srcBmp)
                        for (win in windows.values) {
                            if (win.backgroundPixmap == pid) {
                                win.backgroundPixmapBitmap?.let { oldBg ->
                                    if (!oldBg.isRecycled) oldBg.recycle()
                                }
                                win.backgroundPixmapBitmap = runCatching {
                                    srcBmp.copy(Bitmap.Config.ARGB_8888, false)
                                }.getOrNull()
                            }
                        }
                    }
                    removed?.cachedCanvas = null
                    removed?.bitmap?.let { bmp ->
                        if (!bmp.isRecycled) bmp.recycle()
                    }
                }
            }

            55 -> { // CreateGC
                if (body.size < 12) return
                val gcid = bb.int
                bb.int // drawable
                val mask = bb.int
                val gc = XGraphicsContext(gcid)
                applyGcMask(gc, mask, bb)
                gcs[gcid] = gc
            }

            56 -> { // ChangeGC
                if (body.size < 8) return
                val gcid = bb.int
                val mask = bb.int
                gcs[gcid]?.let { applyGcMask(it, mask, bb) }
            }

            59 -> { // SetClipRectangles
                if (body.size >= 8) {
                    val gcid = bb.int
                    val clipOrigX = bb.short.toInt()
                    val clipOrigY = bb.short.toInt()
                    val gc = gcs[gcid]
                    if (gc != null) {
                        val rects = mutableListOf<Rect>()
                        while (bb.remaining() >= 8) {
                            val rx = bb.short.toInt()
                            val ry = bb.short.toInt()
                            val rw = bb.short.toInt() and 0xFFFF
                            val rh = bb.short.toInt() and 0xFFFF
                            rects.add(Rect(rx + clipOrigX, ry + clipOrigY, rx + clipOrigX + rw, ry + clipOrigY + rh))
                        }
                        gc.clipOriginX = clipOrigX
                        gc.clipOriginY = clipOrigY
                        gc.clipRects = rects
                    }
                }
            }

            60 -> { // FreeGC
                if (body.size >= 4) gcs.remove(bb.int)
            }

            61 -> { // ClearArea
                if (body.size < 12) return
                val exposures = dataByte != 0
                val wid = bb.int
                val win = windows[wid] ?: return
                val x = bb.short.toInt()
                val y = bb.short.toInt()
                val rawW = bb.short.toInt() and 0xFFFF
                val rawH = bb.short.toInt() and 0xFFFF
                val w = (if (rawW == 0) win.width - x else rawW).coerceAtLeast(0)
                val h = (if (rawH == 0) win.height - y else rawH).coerceAtLeast(0)
                if (w > 0 && h > 0) {
                    val bgPixId = win.backgroundPixmap
                    if (bgPixId > 1) {
                        drawToDrawable(wid) { canvas ->
                            val bgBmp = resolveWindowBackgroundPixmapLocked(win)
                            if (bgBmp != null) {
                                tileBitmapIntoRect(canvas, bgBmp, x, y, w, h, originX = 0, originY = 0)
                            }
                        }
                    } else if (win.hasExplicitBackgroundPixel) {
                        drawToDrawable(wid) { canvas ->
                            reusableDrawPaint.color = if (win.depth == 32) win.backgroundPixel else (win.backgroundPixel or (0xFF shl 24))
                            reusableDrawPaint.style = Paint.Style.FILL
                            canvas.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), reusableDrawPaint)
                        }
                    }
                    // Per X11 spec: ClearArea with exposures=True MUST emit Expose so GTK3/xfdesktop repaints
                    if (exposures && win.mapped && !win.inputOnly) {
                        sendEventToWindow(win, buildExposeEvent(win.id, x, y, w, h))
                    }
                }
            }

            62 -> { // CopyArea (uses SRC PorterDuff mode for GXcopy so depth-32 alpha replaces cleanly)
                if (body.size < 24) return
                val srcId = bb.int
                val dstId = bb.int
                val gcid = bb.int
                val srcX = bb.short.toInt()
                val srcY = bb.short.toInt()
                val dstX = bb.short.toInt()
                val dstY = bb.short.toInt()
                val w = bb.short.toInt() and 0xFFFF
                val h = bb.short.toInt() and 0xFFFF
                val srcBmp = resolveDrawableBitmap(srcId) ?: return
                if (srcBmp.isRecycled) return
                val gc = gcs[gcid]
                copyAreaCounter.incrementAndGet()
                if (firstCopyAreaLogged.compareAndSet(false, true)) {
                    onLog("SYSTEM", "[SNAPVM-X11] First CopyArea draw received (${w}x${h} -> 0x${dstId.toString(16)} @ ${dstX},${dstY})")
                }
                val isGxCopy = (gc == null || gc.function == 3)
                val copyPaint = when {
                    isGxCopy && isOpaqueDepthDrawable(srcId) -> reusableCopyOpaqueSrcPaint
                    isGxCopy -> reusableCopySrcPaint
                    else -> null
                }
                drawToDrawable(dstId) { canvas ->
                    if (!srcBmp.isRecycled) {
                        val save = applyGcClip(canvas, gc)
                        try {
                            reusableCopySrcRect.set(srcX, srcY, srcX + w, srcY + h)
                            reusableCopyDstRect.set(dstX, dstY, dstX + w, dstY + h)
                            canvas.drawBitmap(srcBmp, reusableCopySrcRect, reusableCopyDstRect, copyPaint)
                        } finally {
                            if (save >= 0) canvas.restoreToCount(save)
                        }
                    }
                }
            }

            65 -> { // PolyLine
                if (body.size < 16) return
                val drawableId = bb.int
                val gcid = bb.int
                val gc = gcs[gcid]
                val fg = (gc?.foreground ?: Color.WHITE) or (0xFF shl 24)
                val sw = (gc?.lineWidth ?: 1).coerceAtLeast(1).toFloat()
                val relativeMode = dataByte == 1
                var prevX = bb.short.toInt()
                var prevY = bb.short.toInt()
                val segs = mutableListOf<Float>()
                while (bb.remaining() >= 4) {
                    val nx = bb.short.toInt()
                    val ny = bb.short.toInt()
                    val cx = if (relativeMode) prevX + nx else nx
                    val cy = if (relativeMode) prevY + ny else ny
                    segs.add(prevX.toFloat()); segs.add(prevY.toFloat())
                    segs.add(cx.toFloat()); segs.add(cy.toFloat())
                    prevX = cx; prevY = cy
                }
                if (segs.size >= 4) {
                    val arr = segs.toFloatArray()
                    drawToDrawable(drawableId) { canvas ->
                        val save = applyGcClip(canvas, gc)
                        try {
                            reusableStrokePaint.color = fg
                            reusableStrokePaint.strokeWidth = sw
                            canvas.drawLines(arr, reusableStrokePaint)
                        } finally {
                            if (save >= 0) canvas.restoreToCount(save)
                        }
                    }
                }
            }

            66 -> { // PolySegment
                if (body.size < 16) return
                val drawableId = bb.int
                val gcid = bb.int
                val gc = gcs[gcid]
                val fg = (gc?.foreground ?: Color.WHITE) or (0xFF shl 24)
                val sw = (gc?.lineWidth ?: 1).coerceAtLeast(1).toFloat()
                val segs = mutableListOf<Float>()
                while (bb.remaining() >= 8) {
                    segs.add(bb.short.toInt().toFloat())
                    segs.add(bb.short.toInt().toFloat())
                    segs.add(bb.short.toInt().toFloat())
                    segs.add(bb.short.toInt().toFloat())
                }
                if (segs.size >= 4) {
                    val arr = segs.toFloatArray()
                    drawToDrawable(drawableId) { canvas ->
                        val save = applyGcClip(canvas, gc)
                        try {
                            reusableStrokePaint.color = fg
                            reusableStrokePaint.strokeWidth = sw
                            canvas.drawLines(arr, reusableStrokePaint)
                        } finally {
                            if (save >= 0) canvas.restoreToCount(save)
                        }
                    }
                }
            }

            67 -> { // PolyRectangle
                if (body.size < 16) return
                val drawableId = bb.int
                val gcid = bb.int
                val gc = gcs[gcid]
                val fg = (gc?.foreground ?: Color.WHITE) or (0xFF shl 24)
                val sw = (gc?.lineWidth ?: 1).coerceAtLeast(1).toFloat()
                drawToDrawable(drawableId) { canvas ->
                    val save = applyGcClip(canvas, gc)
                    try {
                        reusableStrokePaint.color = fg
                        reusableStrokePaint.strokeWidth = sw
                        while (bb.remaining() >= 8) {
                            val rx = bb.short.toInt()
                            val ry = bb.short.toInt()
                            val rw = bb.short.toInt() and 0xFFFF
                            val rh = bb.short.toInt() and 0xFFFF
                            canvas.drawRect(rx.toFloat(), ry.toFloat(), (rx + rw).toFloat(), (ry + rh).toFloat(), reusableStrokePaint)
                        }
                    } finally {
                        if (save >= 0) canvas.restoreToCount(save)
                    }
                }
            }

            70 -> { // PolyFillRectangle
                if (body.size < 8) return
                val drawableId = bb.int
                val gcid = bb.int
                val gc = gcs[gcid]
                val fg = (gc?.foreground ?: Color.WHITE) or (0xFF shl 24)
                polyFillCounter.incrementAndGet()
                if (firstPolyFillLogged.compareAndSet(false, true)) {
                    onLog("SYSTEM", "[SNAPVM-X11] First PolyFillRectangle draw received (drawable=0x${drawableId.toString(16)})")
                }
                drawToDrawable(drawableId) { canvas ->
                    val save = applyGcClip(canvas, gc)
                    try {
                        reusableDrawPaint.color = fg
                        reusableDrawPaint.style = Paint.Style.FILL
                        while (bb.remaining() >= 8) {
                            val rx = bb.short.toInt()
                            val ry = bb.short.toInt()
                            val rw = bb.short.toInt() and 0xFFFF
                            val rh = bb.short.toInt() and 0xFFFF
                            canvas.drawRect(rx.toFloat(), ry.toFloat(), (rx + rw).toFloat(), (ry + rh).toFloat(), reusableDrawPaint)
                        }
                    } finally {
                        if (save >= 0) canvas.restoreToCount(save)
                    }
                }
            }

            72 -> { // PutImage — primary pixel blit used by Wine winex11.drv & SnapLinux X11!
                if (body.size < 20) return
                val format = dataByte // 0=XYBitmap, 1=XYPixmap, 2=ZPixmap
                val drawableId = bb.int
                val gcid = bb.int
                val w = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
                val h = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
                val dstX = bb.short.toInt()
                val dstY = bb.short.toInt()
                val leftPad = bb.get().toInt() and 0xFF
                val depth = bb.get().toInt() and 0xFF
                bb.short // pad
                val neededPixels = w * h
                if (format == 2 && (depth == 24 || depth == 32) && bb.remaining() >= neededPixels * 4) {
                    val pixels = client.acquirePutImageBuffer(neededPixels)
                    val raw = bb.array()
                    var srcIdx = bb.arrayOffset() + bb.position()
                    if (depth == 32) {
                        // Preserve real ARGB alpha with inline opaque/transparent fast paths (avoids ~1M divisions/frame in Firefox!)
                        if (client.byteOrder == ByteOrder.LITTLE_ENDIAN) {
                            for (i in 0 until neededPixels) {
                                val a = raw[srcIdx + 3].toInt() and 0xFF
                                pixels[i] = when (a) {
                                    0xFF -> {
                                        val b = raw[srcIdx].toInt() and 0xFF
                                        val g = raw[srcIdx + 1].toInt() and 0xFF
                                        val r = raw[srcIdx + 2].toInt() and 0xFF
                                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                                    }
                                    0 -> 0
                                    else -> {
                                        val b = raw[srcIdx].toInt() and 0xFF
                                        val g = raw[srcIdx + 1].toInt() and 0xFF
                                        val r = raw[srcIdx + 2].toInt() and 0xFF
                                        XRenderEngine.unpremultiplyBgraToStraightArgb(b, g, r, a)
                                    }
                                }
                                srcIdx += 4
                            }
                        } else {
                            for (i in 0 until neededPixels) {
                                val a = raw[srcIdx].toInt() and 0xFF
                                pixels[i] = when (a) {
                                    0xFF -> {
                                        val r = raw[srcIdx + 1].toInt() and 0xFF
                                        val g = raw[srcIdx + 2].toInt() and 0xFF
                                        val b = raw[srcIdx + 3].toInt() and 0xFF
                                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                                    }
                                    0 -> 0
                                    else -> {
                                        val r = raw[srcIdx + 1].toInt() and 0xFF
                                        val g = raw[srcIdx + 2].toInt() and 0xFF
                                        val b = raw[srcIdx + 3].toInt() and 0xFF
                                        XRenderEngine.unpremultiplyBgraToStraightArgb(b, g, r, a)
                                    }
                                }
                                srcIdx += 4
                            }
                        }
                    } else if (client.byteOrder == ByteOrder.LITTLE_ENDIAN) {
                        for (i in 0 until neededPixels) {
                            val b0 = raw[srcIdx].toInt() and 0xFF
                            val b1 = raw[srcIdx + 1].toInt() and 0xFF
                            val b2 = raw[srcIdx + 2].toInt() and 0xFF
                            pixels[i] = (0xFF shl 24) or (b2 shl 16) or (b1 shl 8) or b0
                            srcIdx += 4
                        }
                    } else {
                        for (i in 0 until neededPixels) {
                            val b0 = raw[srcIdx].toInt() and 0xFF
                            val b1 = raw[srcIdx + 1].toInt() and 0xFF
                            val b2 = raw[srcIdx + 2].toInt() and 0xFF
                            pixels[i] = (0xFF shl 24) or (b0 shl 16) or (b1 shl 8) or b2
                            srcIdx += 4
                        }
                    }
                    putImageCounter.incrementAndGet()
                    if (firstPutImageLogged.compareAndSet(false, true)) {
                        onLog("SYSTEM", "[SNAPVM-X11] First live X11 GUI frame blit received (${w}x${h} depth=$depth @ ${dstX},${dstY})")
                    }
                    blitZPixmapDirectToDrawable(drawableId, pixels, w, h, dstX, dstY, alreadyOpaque = (depth == 24))
                } else if (format == 2 && depth == 8) {
                    val stride = ((w + 3) / 4) * 4
                    if (bb.remaining() >= stride * h) {
                        val pixels = client.acquirePutImageBuffer(neededPixels)
                        val raw = bb.array()
                        val base = bb.arrayOffset() + bb.position()
                        for (row in 0 until h) {
                            val rowOff = base + row * stride
                            val dstRow = row * w
                            for (col in 0 until w) {
                                val a = raw[rowOff + col].toInt() and 0xFF
                                pixels[dstRow + col] = (a shl 24) or 0x00FFFFFF
                            }
                        }
                        blitZPixmapDirectToDrawable(drawableId, pixels, w, h, dstX, dstY)
                    }
                } else if ((format == 0 || format == 1) && depth == 1) {
                    val rowBits = w + leftPad
                    val stride = ((rowBits + 31) / 32) * 4
                    if (bb.remaining() >= stride * h) {
                        val pixels = client.acquirePutImageBuffer(neededPixels)
                        val raw = bb.array()
                        val base = bb.arrayOffset() + bb.position()
                        val isAlphaMaskPixmap = pixmaps[drawableId]?.depth == 1
                        val gc = gcs[gcid]
                        val fgColor = if (isAlphaMaskPixmap) Color.WHITE else ((gc?.foreground ?: Color.WHITE) or (0xFF shl 24))
                        val bgColor = if (isAlphaMaskPixmap) Color.TRANSPARENT else ((gc?.background ?: Color.BLACK) or (0xFF shl 24))
                        val lsbFirst = client.byteOrder == ByteOrder.LITTLE_ENDIAN
                        for (row in 0 until h) {
                            val rowOff = base + row * stride
                            val dstRow = row * w
                            for (col in 0 until w) {
                                val bitIndex = col + leftPad
                                val byteVal = raw[rowOff + (bitIndex ushr 3)].toInt() and 0xFF
                                val bitPos = if (lsbFirst) (bitIndex and 7) else (7 - (bitIndex and 7))
                                val set = ((byteVal ushr bitPos) and 1) != 0
                                pixels[dstRow + col] = if (set) fgColor else bgColor
                            }
                        }
                        blitZPixmapDirectToDrawable(drawableId, pixels, w, h, dstX, dstY)
                    }
                } else if (depth >= 16 && putImageMismatchLogged.compareAndSet(false, true)) {
                    onLog(
                        "STDERR",
                        "[SNAPVM-X11-WARN] Unexpected PutImage format=$format depth=$depth size=${w}x${h} remaining=${bb.remaining()}B (expected ${w * h * 4}B)"
                    )
                }
            }

            73 -> { // GetImage
                if (body.size < 16) return
                val drawableId = bb.int
                val x = bb.short.toInt()
                val y = bb.short.toInt()
                val w = (bb.short.toInt() and 0xFFFF).coerceIn(1, 2048)
                val h = (bb.short.toInt() and 0xFFFF).coerceIn(1, 2048)
                val src = resolveDrawableBitmap(drawableId)?.takeUnless { it.isRecycled } ?: framebuffer
                val pixels = IntArray(w * h)
                synchronized(fbLock) {
                    if (!src.isRecycled) {
                        val safeX = x.coerceIn(0, (src.width - 1).coerceAtLeast(0))
                        val safeY = y.coerceIn(0, (src.height - 1).coerceAtLeast(0))
                        val safeW = w.coerceAtMost(src.width - safeX).coerceAtLeast(1)
                        val safeH = h.coerceAtMost(src.height - safeY).coerceAtLeast(1)
                        src.getPixels(pixels, 0, w, safeX, safeY, safeW, safeH)
                    }
                }
                val isDepth32 = (pixmaps[drawableId]?.depth == 32) || (windows[drawableId]?.depth == 32)
                val replyDepth = if (isDepth32) 32 else 24
                val replyVisual = if (isDepth32) ARGB_VISUAL_ID else TRUE_COLOR_VISUAL_ID
                val reply = allocateReply(client.byteOrder, 32 + pixels.size * 4, seq, dataByte = replyDepth)
                reply.putInt(8, replyVisual)
                reply.position(32)
                if (isDepth32) {
                    for (px in pixels) {
                        val a = (px ushr 24) and 0xFF
                        val r = ((px ushr 16) and 0xFF) * a / 255
                        val g = ((px ushr 8) and 0xFF) * a / 255
                        val b = (px and 0xFF) * a / 255
                        reply.put(b.toByte())
                        reply.put(g.toByte())
                        reply.put(r.toByte())
                        reply.put(a.toByte())
                    }
                } else {
                    for (px in pixels) {
                        val r = (px ushr 16) and 0xFF
                        val g = (px ushr 8) and 0xFF
                        val b = px and 0xFF
                        reply.put(b.toByte())
                        reply.put(g.toByte())
                        reply.put(r.toByte())
                        reply.put(0xFF.toByte())
                    }
                }
                sendReply(client, opcode, seq, reply.array())
            }

            83 -> { // ListInstalledColormaps
                val reply = allocateReply(client.byteOrder, 36, seq, dataByte = 0)
                reply.putShort(8, 1)
                reply.putInt(32, DEFAULT_COLORMAP_ID)
                sendReply(client, opcode, seq, reply.array())
            }

            84 -> { // AllocColor
                if (body.size < 10) return
                bb.int // cmap
                val r = bb.short.toInt() and 0xFFFF
                val g = bb.short.toInt() and 0xFFFF
                val b = bb.short.toInt() and 0xFFFF
                val pixel = ((r ushr 8) shl 16) or ((g ushr 8) shl 8) or (b ushr 8)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, r.toShort())
                reply.putShort(10, g.toShort())
                reply.putShort(12, b.toShort())
                reply.putInt(16, pixel)
                sendReply(client, opcode, seq, reply.array())
            }

            85, 92 -> { // AllocNamedColor / LookupColor
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putInt(8, 0x00FFFFFF)
                reply.putShort(12, 0xFFFF.toShort())
                reply.putShort(14, 0xFFFF.toShort())
                reply.putShort(16, 0xFFFF.toShort())
                reply.putShort(18, 0xFFFF.toShort())
                reply.putShort(20, 0xFFFF.toShort())
                reply.putShort(22, 0xFFFF.toShort())
                sendReply(client, opcode, seq, reply.array())
            }

            86, 87 -> { // AllocColorCells / AllocColorPlanes
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                sendReply(client, opcode, seq, reply.array())
            }

            91 -> { // QueryColors
                if (body.size < 4) return
                bb.int // cmap
                val count = (bb.remaining() / 4).coerceAtLeast(0)
                val reply = allocateReply(client.byteOrder, 32 + count * 8, seq, dataByte = 0)
                reply.putShort(8, count.toShort())
                reply.position(32)
                for (i in 0 until count) {
                    val px = bb.int
                    val r = ((px ushr 16) and 0xFF) * 257
                    val g = ((px ushr 8) and 0xFF) * 257
                    val b = (px and 0xFF) * 257
                    reply.putShort(r.toShort())
                    reply.putShort(g.toShort())
                    reply.putShort(b.toShort())
                    reply.putShort(0)
                }
                sendReply(client, opcode, seq, reply.array())
            }

            97 -> { // QueryBestSize
                val reqW = if (body.size >= 8) (bb.getShort(4).toInt() and 0xFFFF).coerceIn(1, 256) else 32
                val reqH = if (body.size >= 8) (bb.getShort(6).toInt() and 0xFFFF).coerceIn(1, 256) else 32
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, reqW.toShort())
                reply.putShort(10, reqH.toShort())
                sendReply(client, opcode, seq, reply.array())
            }

            98 -> { // QueryExtension
                val nameLen = if (body.size >= 4) (bb.short.toInt() and 0xFFFF) else 0
                if (body.size >= 4) bb.short // pad
                val extName = if (nameLen > 0 && bb.remaining() >= nameLen) {
                    val bytes = ByteArray(nameLen)
                    bb.get(bytes)
                    String(bytes, Charsets.ISO_8859_1)
                } else {
                    ""
                }
                if (extName.isNotEmpty()) {
                    client.annotateLastOp("op98($extName)")
                }
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                when (extName) {
                    "BIG-REQUESTS" -> {
                        reply.put(8, 1) // present = true
                        reply.put(9, BIG_REQUESTS_OPCODE.toByte())
                        reply.put(10, 0)
                        reply.put(11, 0)
                    }
                    "XC-MISC" -> {
                        reply.put(8, 1)
                        reply.put(9, XC_MISC_OPCODE.toByte())
                        reply.put(10, 0)
                        reply.put(11, 0)
                    }
                    "XINERAMA" -> {
                        reply.put(8, 1)
                        reply.put(9, XINERAMA_OPCODE.toByte())
                        reply.put(10, 0)
                        reply.put(11, 0)
                    }
                    "RANDR" -> {
                        reply.put(8, 1)
                        reply.put(9, RANDR_OPCODE.toByte())
                        reply.put(10, RANDR_EVENT_BASE.toByte())
                        reply.put(11, RANDR_ERROR_BASE.toByte())
                    }
                    "XFIXES" -> {
                        reply.put(8, 1)
                        reply.put(9, XFIXES_OPCODE.toByte())
                        reply.put(10, XFIXES_EVENT_BASE.toByte())
                        reply.put(11, XFIXES_ERROR_BASE.toByte())
                    }
                    "SYNC" -> {
                        reply.put(8, 1)
                        reply.put(9, SYNC_OPCODE.toByte())
                        reply.put(10, SYNC_EVENT_BASE.toByte())
                        reply.put(11, SYNC_ERROR_BASE.toByte())
                    }
                    "XInputExtension" -> {
                        reply.put(8, 1)
                        reply.put(9, XI_OPCODE.toByte())
                        reply.put(10, XI_EVENT_BASE.toByte())
                        reply.put(11, XI_ERROR_BASE.toByte())
                    }
                    "RENDER" -> {
                        reply.put(8, 1)
                        reply.put(9, RENDER_OPCODE.toByte())
                        reply.put(10, RENDER_EVENT_BASE.toByte())
                        reply.put(11, RENDER_ERROR_BASE.toByte())
                    }
                    "MIT-SHM" -> {
                        if (client.supportsMitShm || allowMitShmOverTcpForTest) {
                            reply.put(8, 1)
                            reply.put(9, SHM_OPCODE.toByte())
                            reply.put(10, SHM_EVENT_BASE.toByte())
                            reply.put(11, SHM_ERROR_BASE.toByte())
                        } else {
                            reply.put(8, 0)
                        }
                    }
                    "SHAPE" -> {
                        reply.put(8, 1)
                        reply.put(9, SHAPE_OPCODE.toByte())
                        reply.put(10, SHAPE_EVENT_BASE.toByte())
                        reply.put(11, SHAPE_ERROR_BASE.toByte())
                    }
                    "X-Resource" -> {
                        reply.put(8, 1)
                        reply.put(9, XRES_OPCODE.toByte())
                        reply.put(10, XRES_EVENT_BASE.toByte())
                        reply.put(11, XRES_ERROR_BASE.toByte())
                    }
                    "XKEYBOARD" -> {
                        if (enableXkbExtensionForTest) {
                            reply.put(8, 1)
                            reply.put(9, XKB_OPCODE.toByte())
                            reply.put(10, XKB_EVENT_BASE.toByte())
                            reply.put(11, XKB_ERROR_BASE.toByte())
                        } else {
                            reply.put(8, 0)
                        }
                    }
                    "DPMS" -> {
                        reply.put(8, 1)
                        reply.put(9, DPMS_OPCODE.toByte())
                        reply.put(10, DPMS_EVENT_BASE.toByte())
                        reply.put(11, DPMS_ERROR_BASE.toByte())
                    }
                    else -> {
                        reply.put(8, 0) // present = false
                    }
                }
                sendReply(client, 98, seq, reply.array())
            }

            99 -> { // ListExtensions
                val extNames = buildList {
                    addAll(SUPPORTED_EXTENSIONS)
                    if (client.supportsMitShm || allowMitShmOverTcpForTest) add("MIT-SHM")
                    if (enableXkbExtensionForTest) add("XKEYBOARD")
                }
                val payload = ByteArrayOutputStream()
                for (name in extNames) {
                    val b = name.toByteArray(Charsets.ISO_8859_1)
                    payload.write(b.size)
                    payload.write(b)
                }
                val raw = payload.toByteArray()
                val padded = raw.size + pad4(raw.size)
                val reply = allocateReply(client.byteOrder, 32 + padded, seq, dataByte = extNames.size)
                reply.position(32)
                reply.put(raw)
                sendReply(client, 99, seq, reply.array())
            }

            101 -> { // GetKeyboardMapping
                val symsPerCode = 2
                if (body.size < 2) {
                    onLog("STDERR", "[SNAPVM-X11-WARN] Truncated op101 GetKeyboardMapping (len=${body.size}, seq=$seq)")
                    val reply = allocateReply(client.byteOrder, 32, seq, dataByte = symsPerCode)
                    sendReply(client, 101, seq, reply.array())
                    return
                }
                val firstKeycode = bb.get().toInt() and 0xFF
                val count = bb.get().toInt() and 0xFF
                val reply = allocateReply(client.byteOrder, 32 + count * symsPerCode * 4, seq, dataByte = symsPerCode)
                reply.position(32)
                for (i in 0 until count) {
                    val kc = firstKeycode + i
                    val baseSym = x11KeycodeToKeySym(kc)
                    val shiftedSym = shiftedKeySymForUsLayout(baseSym)
                    reply.putInt(baseSym)
                    reply.putInt(shiftedSym)
                }
                sendReply(client, 101, seq, reply.array())
            }

            103 -> { // GetKeyboardControl
                val reply = allocateReply(client.byteOrder, 52, seq, dataByte = 1)
                sendReply(client, 103, seq, reply.array())
            }

            106 -> { // GetPointerControl
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 1)
                reply.putShort(10, 1)
                reply.putShort(12, 0)
                sendReply(client, 106, seq, reply.array())
            }

            108 -> { // GetScreenSaver
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                sendReply(client, 108, seq, reply.array())
            }

            110 -> { // ListHosts
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 0)
                sendReply(client, 110, seq, reply.array())
            }

            116 -> { // SetPointerMapping -> MappingSuccess (0)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                sendReply(client, 116, seq, reply.array())
            }

            117 -> { // GetPointerMapping
                val mapLen = 5
                val replyLengthWords = (mapLen + 3) / 4
                val padded = replyLengthWords * 4
                val reply = allocateReply(client.byteOrder, 32 + padded, seq, dataByte = mapLen)
                for (i in 0 until mapLen) {
                    reply.put(32 + i, (i + 1).toByte())
                }
                sendReply(client, 117, seq, reply.array())
            }

            118 -> { // SetModifierMapping -> MappingSuccess (0)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                sendReply(client, 118, seq, reply.array())
            }

            119 -> { // GetModifierMapping
                val keycodesPerMod = 2
                val reply = allocateReply(client.byteOrder, 32 + 8 * keycodesPerMod, seq, dataByte = keycodesPerMod)
                reply.put(32, 50)            // Shift: Shift_L
                reply.put(33, 62)            // Shift: Shift_R
                reply.put(34, 66)            // Lock:  Caps_Lock
                reply.put(36, 37)            // Ctrl:  Control_L
                reply.put(37, 105)           // Ctrl:  Control_R
                reply.put(38, 64)            // Mod1:  Alt_L
                reply.put(39, 108)           // Mod1:  Alt_R
                reply.put(40, 77)            // Mod2:  Num_Lock
                reply.put(44, 133.toByte())  // Mod4:  Super_L
                reply.put(45, 134.toByte())  // Mod4:  Super_R
                reply.put(46, 92)            // Mod5:  ISO_Level3_Shift (AltGr)
                sendReply(client, 119, seq, reply.array())
            }

            BIG_REQUESTS_OPCODE -> { // BigReqEnable
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putInt(8, 0x003FFFFF) // maxRequestLength = ~16 MB in 4-byte words
                sendReply(client, opcode, seq, reply.array())
            }

            XC_MISC_OPCODE -> { // XC-MISC (GetVersion / GetXIDRange / GetXIDList)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                when (dataByte) {
                    0 -> { // XCMiscGetVersion -> 1.1
                        reply.putShort(8, 1)
                        reply.putShort(10, 1)
                    }
                    1 -> { // XCMiscGetXIDRange
                        val base = (((client.clientId + 1) and 0x1FF) shl 21) or 0x00010000
                        reply.putInt(8, base)
                        reply.putInt(12, 0x001E0000)
                    }
                    else -> { // XCMiscGetXIDList -> 0 ids
                        reply.putInt(8, 0)
                    }
                }
                sendReply(client, opcode, seq, reply.array())
            }

            XINERAMA_OPCODE -> { // XINERAMA 1.1
                client.annotateLastOp("XINERAMA(min=$dataByte)")
                when (dataByte) {
                    0 -> { // PanoramiXQueryVersion -> 1.1
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putShort(8, 1)
                        reply.putShort(10, 1)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    1 -> { // PanoramiXGetState -> active=1
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 1)
                        reply.putInt(8, ROOT_WINDOW_ID)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    2 -> { // PanoramiXGetScreenCount -> 1
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 1)
                        reply.putInt(8, ROOT_WINDOW_ID)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    3 -> { // PanoramiXGetScreenSize
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, framebuffer.width)
                        reply.putInt(12, framebuffer.height)
                        reply.putInt(16, ROOT_WINDOW_ID)
                        reply.putInt(20, 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    4 -> { // XineramaIsActive -> 1
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, 1)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    5 -> { // XineramaQueryScreens -> 1 screen (0, 0, W, H)
                        val reply = allocateReply(client.byteOrder, 40, seq, dataByte = 0)
                        reply.putInt(8, 1) // number of screens
                        reply.putShort(32, 0) // x_org
                        reply.putShort(34, 0) // y_org
                        reply.putShort(36, framebuffer.width.toShort())
                        reply.putShort(38, framebuffer.height.toShort())
                        sendReply(client, opcode, seq, reply.array())
                    }
                }
            }

            RANDR_OPCODE -> { // RANDR 1.4 (Single CRTC + Single Connected Output + Active Mode)
                client.annotateLastOp("RANDR(min=$dataByte)")
                val w = framebuffer.width
                val h = framebuffer.height
                val wMm = (w * 254 / 960).coerceAtLeast(100)
                val hMm = (h * 254 / 960).coerceAtLeast(80)
                val ts = ((System.currentTimeMillis() and 0x7FFFFFFFL).toInt()).coerceAtLeast(1)
                when (dataByte) {
                    0 -> { // RRQueryVersion -> 1.5
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, 1)
                        reply.putInt(12, 5)
                        sendReply(client, RANDR_OPCODE, seq, reply.array())
                    }
                    2 -> { // RRSetScreenConfig -> Success
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        reply.putInt(12, RR_CONFIG_TIMESTAMP)
                        reply.putInt(16, ROOT_WINDOW_ID)
                        reply.putShort(20, 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    4 -> { // RRSelectInput (window + enable mask)
                        if (body.size >= 6) {
                            val enable = bb.getShort(4).toInt() and 0xFFFF
                            if (enable == 0) {
                                randrSelectClients.remove(client)
                            } else {
                                randrSelectClients[client] = enable
                            }
                        }
                    }
                    7, 12, 13, 14, 17, 18, 19, 24, 26, 30, 43, 44 -> {
                        // Void RANDR requests (SetScreenSize, ChangeOutputProperty, SetCrtcGamma, SetOutputPrimary, etc.)
                    }
                    16 -> { // RRCreateMode -> return RR_MODE_ID
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, RR_MODE_ID)
                        sendReply(client, RANDR_OPCODE, seq, reply.array())
                    }
                    5 -> { // RRGetScreenInfo
                        val reply = allocateReply(client.byteOrder, 44, seq, dataByte = 1) // RR_Rotate_0
                        reply.putInt(8, ROOT_WINDOW_ID)
                        reply.putInt(12, ts)
                        reply.putInt(16, RR_CONFIG_TIMESTAMP)
                        reply.putShort(20, 1) // nSizes
                        reply.putShort(22, 0) // sizeID
                        reply.putShort(24, 1) // rotations (RR_Rotate_0)
                        reply.putShort(26, 60) // rate
                        reply.putShort(28, 2) // nrateEnts (count=1 + rate=60)
                        reply.putShort(32, w.toShort())
                        reply.putShort(34, h.toShort())
                        reply.putShort(36, wMm.toShort())
                        reply.putShort(38, hMm.toShort())
                        reply.putShort(40, 1) // 1 refresh rate for size 0
                        reply.putShort(42, 60) // 60 Hz
                        sendReply(client, opcode, seq, reply.array())
                    }
                    6 -> { // RRGetScreenSizeRange
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putShort(8, 320)
                        reply.putShort(10, 240)
                        reply.putShort(12, 4096)
                        reply.putShort(14, 4096)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    8, 25 -> { // RRGetScreenResources / RRGetScreenResourcesCurrent
                        val modeName = "${w}x${h}".toByteArray(Charsets.ISO_8859_1)
                        val paddedNamesLen = modeName.size + pad4(modeName.size)
                        val totalLen = 32 + 4 + 4 + 32 + paddedNamesLen
                        val reply = allocateReply(client.byteOrder, totalLen, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        reply.putInt(12, RR_CONFIG_TIMESTAMP)
                        reply.putShort(16, 1) // nCrtcs
                        reply.putShort(18, 1) // nOutputs
                        reply.putShort(20, 1) // nModes
                        reply.putShort(22, modeName.size.toShort()) // nbytesNames
                        reply.position(32)
                        reply.putInt(RR_CRTC_ID)
                        reply.putInt(RR_OUTPUT_ID)
                        // xRRModeInfo (32 bytes)
                        reply.putInt(RR_MODE_ID)
                        reply.putShort(w.toShort())
                        reply.putShort(h.toShort())
                        reply.putInt(w * h * 60) // dotClock
                        reply.putShort((w + 16).toShort()) // hSyncStart
                        reply.putShort((w + 32).toShort()) // hSyncEnd
                        reply.putShort((w + 64).toShort()) // hTotal
                        reply.putShort(0) // hSkew
                        reply.putShort((h + 4).toShort()) // vSyncStart
                        reply.putShort((h + 8).toShort()) // vSyncEnd
                        reply.putShort((h + 16).toShort()) // vTotal
                        reply.putShort(modeName.size.toShort()) // nameLength
                        reply.putInt(0) // modeFlags
                        reply.put(modeName)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    9 -> { // RRGetOutputInfo (xRRGetOutputInfoReply header is 36 bytes + crtcs + modes + name)
                        val outName = "SnapVM-0".toByteArray(Charsets.ISO_8859_1)
                        val paddedNameLen = outName.size + pad4(outName.size)
                        val totalLen = 36 + 4 + 4 + paddedNameLen
                        val reply = allocateReply(client.byteOrder, totalLen, seq, dataByte = 0) // Success
                        reply.putInt(8, ts)
                        reply.putInt(12, RR_CRTC_ID)
                        reply.putInt(16, wMm)
                        reply.putInt(20, hMm)
                        reply.put(24, 0) // RR_Connected
                        reply.put(25, 0) // SubPixelUnknown
                        reply.putShort(26, 1) // nCrtcs
                        reply.putShort(28, 1) // nModes
                        reply.putShort(30, 1) // nPreferred
                        reply.putShort(32, 0) // nClones
                        reply.putShort(34, outName.size.toShort()) // nameLength
                        reply.position(36)
                        reply.putInt(RR_CRTC_ID)
                        reply.putInt(RR_MODE_ID)
                        reply.put(outName)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    10 -> { // RRListOutputProperties -> 0 atoms
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putShort(8, 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    11 -> { // RRQueryOutputProperty
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    15 -> { // RRGetOutputProperty -> None
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    20 -> { // RRGetCrtcInfo (32 + 4 outputs + 4 possible = 40 bytes)
                        val reply = allocateReply(client.byteOrder, 40, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        reply.putShort(12, 0) // x
                        reply.putShort(14, 0) // y
                        reply.putShort(16, w.toShort())
                        reply.putShort(18, h.toShort())
                        reply.putInt(20, RR_MODE_ID)
                        reply.putShort(24, 1) // rotation (RR_Rotate_0)
                        reply.putShort(26, 1) // rotations
                        reply.putShort(28, 1) // nOutput
                        reply.putShort(30, 1) // nPossibleOutput
                        reply.putInt(32, RR_OUTPUT_ID)
                        reply.putInt(36, RR_OUTPUT_ID)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    21 -> { // RRSetCrtcConfig -> Success
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    22 -> { // RRGetCrtcGammaSize -> 256
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putShort(8, 256)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    23 -> { // RRGetCrtcGamma -> linear 256-entry RGB ramp
                        val reply = allocateReply(client.byteOrder, 32 + 256 * 6, seq, dataByte = 0)
                        reply.putShort(8, 256)
                        reply.position(32)
                        repeat(3) {
                            for (i in 0 until 256) reply.putShort((i * 257).toShort())
                        }
                        sendReply(client, opcode, seq, reply.array())
                    }
                    27 -> { // RRGetCrtcTransform -> 96-byte identity transform
                        val reply = allocateReply(client.byteOrder, 96, seq, dataByte = 0)
                        reply.putInt(8, 0x00010000)
                        reply.putInt(24, 0x00010000)
                        reply.putInt(40, 0x00010000)
                        reply.put(44, 0) // hasTransforms = false
                        reply.putInt(48, 0x00010000)
                        reply.putInt(64, 0x00010000)
                        reply.putInt(80, 0x00010000)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    28 -> { // RRGetPanning -> 36 bytes (no panning)
                        val reply = allocateReply(client.byteOrder, 36, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    29 -> { // RRSetPanning -> Success
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    31 -> { // RRGetOutputPrimary -> RR_OUTPUT_ID
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, RR_OUTPUT_ID)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    32 -> { // RRGetProviders -> 0 providers
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        reply.putShort(12, 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    42 -> { // RRGetMonitors (RandR 1.5)
                        val monAtom = atomsByName.computeIfAbsent("SnapVM-0") { nextAtomId.getAndIncrement().also { atomsById[it] = "SnapVM-0" } }
                        val reply = allocateReply(client.byteOrder, 60, seq, dataByte = 0)
                        reply.putInt(8, ts)
                        reply.putInt(12, 1) // nMonitors
                        reply.putInt(16, 1) // nOutputs
                        reply.position(32)
                        reply.putInt(monAtom)
                        reply.put(1) // primary
                        reply.put(1) // automatic
                        reply.putShort(1) // noutput
                        reply.putShort(0) // x
                        reply.putShort(0) // y
                        reply.putShort(w.toShort())
                        reply.putShort(h.toShort())
                        reply.putInt(wMm)
                        reply.putInt(hMm)
                        reply.putInt(RR_OUTPUT_ID)
                        sendReply(client, RANDR_OPCODE, seq, reply.array())
                    }
                    else -> {
                        onLog("STDERR", "[SNAPVM-X11-WARN] Unhandled RANDR minor opcode $dataByte (seq=$seq, len=${body.size})")
                    }
                }
            }

            XFIXES_OPCODE -> { // XFIXES 5.0
                client.annotateLastOp("XFIXES(min=$dataByte)")
                when (dataByte) {
                    0 -> { // XFixesQueryVersion -> 5.0
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, 5)
                        reply.putInt(12, 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    4 -> { // XFixesGetCursorImage -> 1x1 transparent cursor
                        val reply = allocateReply(client.byteOrder, 36, seq, dataByte = 0)
                        reply.putShort(8, pointerX.toShort())
                        reply.putShort(10, pointerY.toShort())
                        reply.putShort(12, 1)
                        reply.putShort(14, 1)
                        reply.putShort(16, 0)
                        reply.putShort(18, 0)
                        reply.putInt(20, 1)
                        reply.putInt(32, 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    8 -> { // XFixesGetCursorName
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    19 -> { // XFixesFetchRegion
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    25 -> { // XFixesGetCursorImageAndName
                        val reply = allocateReply(client.byteOrder, 36, seq, dataByte = 0)
                        reply.putShort(8, pointerX.toShort())
                        reply.putShort(10, pointerY.toShort())
                        reply.putShort(12, 1)
                        reply.putShort(14, 1)
                        reply.putShort(16, 0)
                        reply.putShort(18, 0)
                        reply.putInt(20, 1)
                        reply.putInt(24, 0) // atom
                        reply.putShort(28, 0) // nbytes
                        reply.putInt(32, 0) // 1 pixel
                        sendReply(client, opcode, seq, reply.array())
                    }
                    // All other XFIXES opcodes (SelectSelectionInput, CreateRegion, DestroyRegion, HideCursor, ShowCursor, etc.) are void
                }
            }

            SYNC_OPCODE -> { // SYNC 3.1 (tracks real 64-bit counters for GTK3/Firefox _NET_WM_SYNC_REQUEST)
                client.annotateLastOp("SYNC(min=$dataByte)")
                when (dataByte) {
                    0 -> { // SyncInitialize -> 3.1
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.put(8, 3)
                        reply.put(9, 1)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    1 -> { // ListSystemCounters -> 0
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    2 -> { // CreateCounter(id, initialHi, initialLo)
                        if (body.size >= 12) {
                            val cid = bb.int
                            val hi = bb.int.toLong()
                            val lo = bb.int.toLong() and 0xFFFFFFFFL
                            syncCounters[cid] = (hi shl 32) or lo
                        }
                    }
                    3 -> { // SetCounter(id, hi, lo)
                        if (body.size >= 12) {
                            val cid = bb.int
                            val hi = bb.int.toLong()
                            val lo = bb.int.toLong() and 0xFFFFFFFFL
                            syncCounters[cid] = (hi shl 32) or lo
                        }
                    }
                    4 -> { // ChangeCounter(id, deltaHi, deltaLo)
                        if (body.size >= 12) {
                            val cid = bb.int
                            val hi = bb.int.toLong()
                            val lo = bb.int.toLong() and 0xFFFFFFFFL
                            val delta = (hi shl 32) or lo
                            syncCounters[cid] = (syncCounters[cid] ?: 0L) + delta
                        }
                    }
                    5 -> { // QueryCounter(id) -> (hi, lo)
                        val cid = if (body.size >= 4) bb.int else 0
                        val value = syncCounters[cid] ?: 0L
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.putInt(8, (value ushr 32).toInt())
                        reply.putInt(12, (value and 0xFFFFFFFFL).toInt())
                        sendReply(client, opcode, seq, reply.array())
                    }
                    6 -> { // DestroyCounter(id)
                        if (body.size >= 4) {
                            syncCounters.remove(bb.int)
                        }
                    }
                    10 -> { // QueryAlarm -> 40 bytes
                        val reply = allocateReply(client.byteOrder, 40, seq, dataByte = 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    13 -> { // GetPriority -> 0
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    18 -> { // QueryFence -> triggered = 1
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                        reply.put(8, 1)
                        sendReply(client, opcode, seq, reply.array())
                    }
                }
            }

            XI_OPCODE -> { // XInputExtension (XI 2.2 minimal GTK3/GDK3 compatibility)
                client.annotateLastOp("XI(min=$dataByte)")
                when (dataByte) {
                    1 -> { // GetExtensionVersion (XI1 legacy probe)
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 1)
                        reply.putShort(8, 2) // major
                        reply.putShort(10, 2) // minor
                        reply.put(12, 1) // present = true
                        sendReply(client, opcode, seq, reply.array())
                    }
                    2 -> { // ListInputDevices -> Virtual Core Pointer (2) + Virtual Core Keyboard (3)
                        val mouseAtom = ensureAtom("MOUSE")
                        val kbdAtom = ensureAtom("KEYBOARD")
                        val ptrName = "Virtual core pointer".toByteArray(Charsets.ISO_8859_1)
                        val kbdName = "Virtual core keyboard".toByteArray(Charsets.ISO_8859_1)
                        val namesRawLen = (1 + ptrName.size) + (1 + kbdName.size)
                        val namesPaddedLen = namesRawLen + pad4(namesRawLen)
                        val payloadLen = 16 + namesPaddedLen // 2 * xDeviceInfo(8B) + padded xString list
                        val reply = allocateReply(client.byteOrder, 32 + payloadLen, seq, dataByte = 2)
                        reply.put(8, 2) // ndevices = 2
                        reply.position(32)
                        // xDeviceInfo[0]: Virtual core pointer (id=2, use=0 IsXPointer)
                        reply.putInt(mouseAtom)
                        reply.put(2)
                        reply.put(0) // num_classes
                        reply.put(0) // IsXPointer
                        reply.put(0) // pad
                        // xDeviceInfo[1]: Virtual core keyboard (id=3, use=1 IsXKeyboard)
                        reply.putInt(kbdAtom)
                        reply.put(3)
                        reply.put(0) // num_classes
                        reply.put(1) // IsXKeyboard
                        reply.put(0) // pad
                        // Device names (length-prefixed STR8 list)
                        reply.put(ptrName.size.toByte())
                        reply.put(ptrName)
                        reply.put(kbdName.size.toByte())
                        reply.put(kbdName)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    45 -> { // XIGetClientPointer -> Virtual Core Pointer (deviceid=2)
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 45)
                        reply.put(8, 1) // set = true
                        reply.putShort(10, 2) // deviceid = Virtual Core Pointer
                        sendReply(client, opcode, seq, reply.array())
                    }
                    46 -> { // XISelectEvents -> record per-window XI2 GenericEvent mask
                        val req = ByteBuffer.wrap(body).order(client.byteOrder)
                        if (body.size >= 8) {
                            val wid = req.int
                            val numMasks = req.short.toInt() and 0xFFFF
                            req.short // pad
                            val win = windows[wid]
                            if (win != null) {
                                var combinedMask = 0
                                var parsedAny = false
                                repeat(numMasks) {
                                    if (req.remaining() < 4) return@repeat
                                    val deviceId = req.short.toInt() and 0xFFFF
                                    val maskLenWords = req.short.toInt() and 0xFFFF
                                    val maskBytes = maskLenWords * 4
                                    if (req.remaining() < maskBytes) return@repeat
                                    val rawMask = if (maskBytes >= 4) req.int else 0
                                    if (maskBytes > 4) req.position(req.position() + (maskBytes - 4))
                                    // XIAllDevices(0), XIAllMasterDevices(1), Virtual Core Pointer(2), Virtual Core Keyboard(3)
                                    if (deviceId in 0..3) {
                                        combinedMask = combinedMask or rawMask
                                        parsedAny = true
                                    }
                                }
                                if (parsedAny) {
                                    if (combinedMask == 0) {
                                        win.xi2EventMasks.remove(client)
                                    } else {
                                        win.xi2EventMasks[client] = combinedMask
                                    }
                                }
                            }
                        }
                    }
                    47 -> { // XIQueryVersion -> 2.2 (capped to client requested major/minor)
                        val reqMajor = if (body.size >= 2) ByteBuffer.wrap(body).order(client.byteOrder).getShort(0).toInt() and 0xFFFF else 2
                        val reqMinor = if (body.size >= 4) ByteBuffer.wrap(body).order(client.byteOrder).getShort(2).toInt() and 0xFFFF else 2
                        val maj = minOf(reqMajor, 2)
                        val min = if (maj == 2) minOf(reqMinor, 2) else reqMinor
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 47)
                        reply.putShort(8, maj.toShort())
                        reply.putShort(10, min.toShort())
                        sendReply(client, opcode, seq, reply.array())
                    }
                    48 -> { // XIQueryDevice -> minimal Virtual Core Pointer (2) + Virtual Core Keyboard (3)
                        val devicesPayload = ByteArrayOutputStream()
                        fun writeDeviceInfo(deviceId: Int, useType: Int, attachment: Int, name: String) {
                            val nameBytes = name.toByteArray(Charsets.ISO_8859_1)
                            val pad = pad4(nameBytes.size)
                            val hdr = ByteBuffer.allocate(12).order(client.byteOrder)
                            hdr.putShort(deviceId.toShort())   // deviceid
                            hdr.putShort(useType.toShort())    // use (1=XIMasterPointer, 2=XIMasterKeyboard)
                            hdr.putShort(attachment.toShort()) // attachment
                            hdr.putShort(0)                    // num_classes
                            hdr.putShort(nameBytes.size.toShort()) // name_len
                            hdr.put(1)                         // enabled = true
                            hdr.put(0)                         // pad
                            devicesPayload.write(hdr.array())
                            devicesPayload.write(nameBytes)
                            repeat(pad) { devicesPayload.write(0) }
                        }
                        writeDeviceInfo(2, 1, 3, "Virtual core pointer")
                        writeDeviceInfo(3, 2, 2, "Virtual core keyboard")
                        val raw = devicesPayload.toByteArray()
                        val reply = allocateReply(client.byteOrder, 32 + raw.size, seq, dataByte = 48)
                        reply.putShort(8, 2) // num_devices = 2
                        reply.position(32)
                        reply.put(raw)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    51 -> { // XIGrabDevice -> GrabSuccess (0)
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 51)
                        reply.put(8, 0) // status = GrabSuccess
                        sendReply(client, opcode, seq, reply.array())
                    }
                    52 -> { // XIUngrabDevice -> void
                    }
                    54 -> { // XIQueryPointer -> current pointer coordinates in FP1616
                        val wid = if (body.size >= 4) ByteBuffer.wrap(body).order(client.byteOrder).getInt(0) else ROOT_WINDOW_ID
                        val (winX, winY, directChildId) = computeQueryPointerReplyCoords(wid) ?: Triple(pointerX, pointerY, 0)
                        val reply = allocateReply(client.byteOrder, 56, seq, dataByte = 54)
                        reply.putInt(8, ROOT_WINDOW_ID)
                        reply.putInt(12, directChildId)
                        reply.putInt(16, pointerX shl 16) // root_x FP1616
                        reply.putInt(20, pointerY shl 16) // root_y FP1616
                        reply.putInt(24, winX shl 16)     // win_x FP1616
                        reply.putInt(28, winY shl 16)     // win_y FP1616
                        reply.put(32, 1)                  // same_screen = true
                        reply.putShort(34, 1)             // buttons_len = 1 (4 bytes)
                        // mods (16 bytes: base/latched/locked/effective) + group (4 bytes) + buttons (4 bytes)
                        var xiBtns = 0
                        if ((pointerButtonMask and 1) != 0) xiBtns = xiBtns or (1 shl 1)
                        if ((pointerButtonMask and 2) != 0) xiBtns = xiBtns or (1 shl 2)
                        if ((pointerButtonMask and 4) != 0) xiBtns = xiBtns or (1 shl 3)
                        reply.putInt(52, xiBtns)
                        sendReply(client, opcode, seq, reply.array())
                    }
                    59 -> { // XIGetProperty -> None / empty
                        val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 59)
                        reply.putInt(8, 0) // type = None
                        reply.putInt(12, 0) // bytes_after
                        reply.putInt(16, 0) // num_items
                        reply.put(20, 0) // format
                        sendReply(client, opcode, seq, reply.array())
                    }
                    else -> {
                        // Safe no-op for remaining XI2 setup/set-focus/grab requests
                    }
                }
            }

            RENDER_OPCODE -> { // XRender 0.11 (antialiased glyphs, alpha compositing, gradients, trapezoids)
                client.annotateLastOp("RENDER(min=$dataByte)")
                val replyBytes = xRenderEngine.handleRequest(dataByte, body, seq, client.byteOrder)
                if (replyBytes != null) {
                    sendReply(client, opcode, seq, replyBytes)
                }
            }

            SHM_OPCODE -> { // MIT-SHM 1.2 (shared memory blits & FD segments)
                client.annotateLastOp("MIT-SHM(min=$dataByte)")
                val receivedFds = runCatching { client.localSocket?.ancillaryFileDescriptors }.getOrNull()
                val (replyBytes, fdToSend) = xShmEngine.handleRequest(client, dataByte, body, seq, receivedFds)
                if (replyBytes != null) {
                    if (replyBytes.isNotEmpty() && replyBytes[0] == 0.toByte()) {
                        // X11 Error packet (e.g. BadAccess on SysV X_ShmAttach or BadShmSeg)
                        client.sendSequencedPacket(seq, replyBytes)
                    } else if (fdToSend != null) {
                        val lenWords = ((replyBytes.size - 32).coerceAtLeast(0)) / 4
                        client.recordReply(opcode, seq, lenWords, replyBytes.size)
                        client.sendSequencedPacket(seq, replyBytes, fdToSend)
                    } else {
                        sendReply(client, opcode, seq, replyBytes)
                    }
                }
            }

            SHAPE_OPCODE -> { // XShape 1.1 (nonrectangular window bounding/clip/input shapes)
                client.annotateLastOp("SHAPE(min=$dataByte)")
                handleShapeRequest(client, dataByte, body, seq)
            }

            XRES_OPCODE -> { // X-Resource 1.2 (client resource inspection & PID resolution)
                client.annotateLastOp("XRES(min=$dataByte)")
                handleXResRequest(client, dataByte, body, seq)
            }

            XKB_OPCODE -> { // XKEYBOARD 1.0 (keyboard & accessibility settings support for xfsettingsd/GTK3)
                client.annotateLastOp("XKB(min=$dataByte)")
                handleXkbRequest(client, dataByte, body, seq)
            }

            DPMS_OPCODE -> { // DPMS 1.1 (Display Power Management Signaling — reports capable=false cleanly)
                client.annotateLastOp("DPMS(min=$dataByte)")
                handleDpmsRequest(client, dataByte, body, seq)
            }

            else -> {
                // Standard fire-and-forget core X11 opcodes need no reply; log any unexpected opcode once
                val knownNoReply = opcode in setOf(
                    5, 6, 11, 13, 24, 25, 27, 28, 29, 30, 32, 33, 34, 35, 36, 37,
                    45, 46, 51, 57, 58, 59, 63, 64, 65, 66, 67, 68, 69, 71, 74, 75,
                    76, 77, 78, 79, 80, 81, 82, 88, 89, 90, 93, 94, 95, 96, 100, 102,
                    104, 105, 107, 109, 111, 112, 113, 114, 115, 127
                )
                if (!knownNoReply && loggedUnhandledOpcodes.add(opcode)) {
                    val stream = if (opcode >= 128) "STDERR" else "SYSTEM"
                    val kind = if (opcode >= 128) "extension" else "core"
                    onLog(stream, "[SNAPVM-X11-WARN] Unhandled $kind X11 opcode $opcode (len=${body.size})")
                }
            }
        }
    }

    private fun shapeBoundsOf(rects: List<Rect>?, defaultW: Int, defaultH: Int): Rect {
        if (rects == null) return Rect(0, 0, defaultW.coerceAtLeast(0), defaultH.coerceAtLeast(0))
        if (rects.isEmpty()) return Rect(0, 0, 0, 0)
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE
        for (r in rects) {
            if (r.left < minX) minX = r.left
            if (r.top < minY) minY = r.top
            if (r.right > maxX) maxX = r.right
            if (r.bottom > maxY) maxY = r.bottom
        }
        return Rect(minX, minY, maxX.coerceAtLeast(minX), maxY.coerceAtLeast(minY))
    }

    private fun applyWindowShape(
        win: XWindow,
        kind: Int,
        op: Int,
        incoming: List<Rect>?
    ) {
        val current = when (kind) {
            0 -> win.boundingRects ?: listOf(Rect(0, 0, win.width, win.height))
            1 -> win.clipRects ?: listOf(Rect(0, 0, win.width, win.height))
            2 -> win.inputRects ?: listOf(Rect(0, 0, win.width, win.height))
            else -> return
        }
        val nextRects: List<Rect>? = if (incoming == null) {
            null
        } else {
            when (op) {
                0 -> incoming // ShapeSet
                1 -> (current + incoming).distinct() // ShapeUnion
                2 -> { // ShapeIntersect
                    val out = mutableListOf<Rect>()
                    for (a in current) {
                        for (b in incoming) {
                            val l = maxOf(a.left, b.left)
                            val t = maxOf(a.top, b.top)
                            val r = minOf(a.right, b.right)
                            val bot = minOf(a.bottom, b.bottom)
                            if (r > l && bot > t) out += Rect(l, t, r, bot)
                        }
                    }
                    out
                }
                3 -> { // ShapeSubtract
                    current.filterNot { a ->
                        incoming.any { b ->
                            b.left <= a.left && b.top <= a.top && b.right >= a.right && b.bottom >= a.bottom
                        }
                    }
                }
                else -> incoming
            }
        }
        val isShaped = nextRects != null
        when (kind) {
            0 -> {
                win.boundingShaped = isShaped
                win.boundingRects = nextRects
            }
            1 -> {
                win.clipShaped = isShaped
                win.clipRects = nextRects
            }
            2 -> {
                win.inputShaped = isShaped
                win.inputRects = nextRects
            }
        }
        if (win.shapeSelectClients.isNotEmpty()) {
            val bounds = shapeBoundsOf(nextRects, win.width, win.height)
            val ts = nextX11Timestamp()
            for (subscriber in win.shapeSelectClients.keys) {
                val ev = ByteBuffer.allocate(32).order(subscriber.byteOrder)
                ev.put(0, SHAPE_EVENT_BASE.toByte())
                ev.put(1, kind.toByte())
                ev.putInt(4, win.id)
                ev.putShort(8, bounds.left.toShort())
                ev.putShort(10, bounds.top.toShort())
                ev.putShort(12, (bounds.right - bounds.left).coerceAtLeast(0).toShort())
                ev.putShort(14, (bounds.bottom - bounds.top).coerceAtLeast(0).toShort())
                ev.putInt(16, ts)
                ev.put(20, if (isShaped) 1 else 0)
                subscriber.sendEvent(ev.array())
            }
        }
    }

    private fun handleShapeRequest(client: X11ClientSession, minorOpcode: Int, body: ByteArray, seq: Int) {
        val bb = ByteBuffer.wrap(body).order(client.byteOrder)
        when (minorOpcode) {
            0 -> { // ShapeQueryVersion -> 1.1
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 1) // major_version
                reply.putShort(10, 1) // minor_version
                sendReply(client, SHAPE_OPCODE, seq, reply.array())
            }
            1 -> { // ShapeRectangles
                if (body.size < 12) return
                val op = bb.get(0).toInt() and 0xFF
                val destKind = bb.get(1).toInt() and 0xFF
                val destWinId = bb.getInt(4)
                val xOff = bb.getShort(8).toInt()
                val yOff = bb.getShort(10).toInt()
                val win = windows[destWinId] ?: return
                val rectCount = (body.size - 12) / 8
                val rects = ArrayList<Rect>(rectCount)
                for (i in 0 until rectCount) {
                    val off = 12 + i * 8
                    val rx = bb.getShort(off).toInt() + xOff
                    val ry = bb.getShort(off + 2).toInt() + yOff
                    val rw = bb.getShort(off + 4).toInt() and 0xFFFF
                    val rh = bb.getShort(off + 6).toInt() and 0xFFFF
                    rects += Rect(rx, ry, rx + rw, ry + rh)
                }
                applyWindowShape(win, destKind, op, rects)
            }
            2 -> { // ShapeMask
                if (body.size < 16) return
                val op = bb.get(0).toInt() and 0xFF
                val destKind = bb.get(1).toInt() and 0xFF
                val destWinId = bb.getInt(4)
                val xOff = bb.getShort(8).toInt()
                val yOff = bb.getShort(10).toInt()
                val srcPixmapId = bb.getInt(12)
                val win = windows[destWinId] ?: return
                if (srcPixmapId == 0) {
                    applyWindowShape(win, destKind, 0, null)
                } else {
                    val pm = pixmaps[srcPixmapId]
                    val w = pm?.width ?: win.width
                    val h = pm?.height ?: win.height
                    applyWindowShape(win, destKind, op, listOf(Rect(xOff, yOff, xOff + w, yOff + h)))
                }
            }
            3 -> { // ShapeCombine
                if (body.size < 16) return
                val op = bb.get(0).toInt() and 0xFF
                val destKind = bb.get(1).toInt() and 0xFF
                val srcKind = bb.get(2).toInt() and 0xFF
                val destWinId = bb.getInt(4)
                val xOff = bb.getShort(8).toInt()
                val yOff = bb.getShort(10).toInt()
                val srcWinId = bb.getInt(12)
                val destWin = windows[destWinId] ?: return
                val srcWin = windows[srcWinId] ?: return
                val srcRects = when (srcKind) {
                    0 -> srcWin.boundingRects ?: listOf(Rect(0, 0, srcWin.width, srcWin.height))
                    1 -> srcWin.clipRects ?: listOf(Rect(0, 0, srcWin.width, srcWin.height))
                    2 -> srcWin.inputRects ?: listOf(Rect(0, 0, srcWin.width, srcWin.height))
                    else -> listOf(Rect(0, 0, srcWin.width, srcWin.height))
                }.map { Rect(it.left + xOff, it.top + yOff, it.right + xOff, it.bottom + yOff) }
                applyWindowShape(destWin, destKind, op, srcRects)
            }
            4 -> { // ShapeOffset
                if (body.size < 12) return
                val destKind = bb.get(0).toInt() and 0xFF
                val destWinId = bb.getInt(4)
                val xOff = bb.getShort(8).toInt()
                val yOff = bb.getShort(10).toInt()
                val win = windows[destWinId] ?: return
                val existing = when (destKind) {
                    0 -> win.boundingRects
                    1 -> win.clipRects
                    2 -> win.inputRects
                    else -> null
                } ?: return
                val shifted = existing.map { Rect(it.left + xOff, it.top + yOff, it.right + xOff, it.bottom + yOff) }
                applyWindowShape(win, destKind, 0, shifted)
            }
            5 -> { // ShapeQueryExtents
                val wid = if (body.size >= 4) bb.getInt(0) else ROOT_WINDOW_ID
                val win = windows[wid]
                val bBounds = if (win != null) shapeBoundsOf(win.boundingRects, win.width, win.height) else Rect(0, 0, 0, 0)
                val cBounds = if (win != null) shapeBoundsOf(win.clipRects, win.width, win.height) else Rect(0, 0, 0, 0)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.put(8, if (win?.boundingShaped == true) 1 else 0)
                reply.put(9, if (win?.clipShaped == true) 1 else 0)
                reply.putShort(12, bBounds.left.toShort())
                reply.putShort(14, bBounds.top.toShort())
                reply.putShort(16, (bBounds.right - bBounds.left).coerceAtLeast(0).toShort())
                reply.putShort(18, (bBounds.bottom - bBounds.top).coerceAtLeast(0).toShort())
                reply.putShort(20, cBounds.left.toShort())
                reply.putShort(22, cBounds.top.toShort())
                reply.putShort(24, (cBounds.right - cBounds.left).coerceAtLeast(0).toShort())
                reply.putShort(26, (cBounds.bottom - cBounds.top).coerceAtLeast(0).toShort())
                sendReply(client, SHAPE_OPCODE, seq, reply.array())
            }
            6 -> { // ShapeSelectInput
                if (body.size < 5) return
                val wid = bb.getInt(0)
                val enable = (bb.get(4).toInt() and 0xFF) != 0
                val win = windows[wid] ?: return
                if (enable) {
                    win.shapeSelectClients[client] = true
                } else {
                    win.shapeSelectClients.remove(client)
                }
            }
            7 -> { // ShapeInputSelected
                val wid = if (body.size >= 4) bb.getInt(0) else ROOT_WINDOW_ID
                val enabled = windows[wid]?.shapeSelectClients?.containsKey(client) == true
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = if (enabled) 1 else 0)
                sendReply(client, SHAPE_OPCODE, seq, reply.array())
            }
            8 -> { // ShapeGetRectangles
                val wid = if (body.size >= 4) bb.getInt(0) else ROOT_WINDOW_ID
                val kind = if (body.size >= 5) (bb.get(4).toInt() and 0xFF) else 0
                val win = windows[wid]
                val rects: List<Rect> = if (win == null) {
                    emptyList()
                } else {
                    when (kind) {
                        0 -> win.boundingRects ?: listOf(Rect(0, 0, win.width, win.height))
                        1 -> win.clipRects ?: listOf(Rect(0, 0, win.width, win.height))
                        2 -> win.inputRects ?: listOf(Rect(0, 0, win.width, win.height))
                        else -> listOf(Rect(0, 0, win.width, win.height))
                    }
                }
                val reply = allocateReply(client.byteOrder, 32 + rects.size * 8, seq, dataByte = 3 /* YXBanded */)
                reply.putInt(8, rects.size)
                reply.position(32)
                for (r in rects) {
                    reply.putShort(r.left.toShort())
                    reply.putShort(r.top.toShort())
                    reply.putShort((r.right - r.left).coerceAtLeast(0).toShort())
                    reply.putShort((r.bottom - r.top).coerceAtLeast(0).toShort())
                }
                sendReply(client, SHAPE_OPCODE, seq, reply.array())
            }
        }
    }

    private fun resolveClientPid(clientXid: Int, clientBase: Int): Int {
        val pidAtom = atomsByName["_NET_WM_PID"]
        if (pidAtom != null) {
            val directProp = windows[clientXid]?.properties?.get(pidAtom)
            if (directProp != null && directProp.data.size >= 4) {
                val pid = ByteBuffer.wrap(directProp.data).order(ByteOrder.LITTLE_ENDIAN).int
                if (pid > 0) return pid
            }
            if (clientBase != 0) {
                for (w in windows.values) {
                    if ((w.id and 0x001FFFFF.inv()) == clientBase) {
                        val prop = w.properties[pidAtom]
                        if (prop != null && prop.data.size >= 4) {
                            val pid = ByteBuffer.wrap(prop.data).order(ByteOrder.LITTLE_ENDIAN).int
                            if (pid > 0) return pid
                        }
                    }
                }
            }
        }
        val targetClient = clients.firstOrNull { !it.closed.get() && it.resourceIdBase == clientBase }
        val peerPid = runCatching { targetClient?.localSocket?.peerCredentials?.pid ?: 0 }.getOrDefault(0)
        return if (peerPid > 0) peerPid else 0
    }

    private fun ensureAtom(name: String): Int {
        atomsByName[name]?.let { return it }
        val assigned = nextAtomId.getAndIncrement()
        val prev = atomsByName.putIfAbsent(name, assigned)
        if (prev != null) return prev
        atomsById[assigned] = name
        return assigned
    }

    private fun handleXResRequest(client: X11ClientSession, minorOpcode: Int, body: ByteArray, seq: Int) {
        val bb = ByteBuffer.wrap(body).order(client.byteOrder)
        when (minorOpcode) {
            0 -> { // XResQueryVersion -> 1.2
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 1) // server_major
                reply.putShort(10, 2) // server_minor
                sendReply(client, XRES_OPCODE, seq, reply.array())
            }
            1 -> { // XResQueryClients
                val activeClients = clients.filter { !it.closed.get() && it.resourceIdBase != 0 }
                val reply = allocateReply(client.byteOrder, 32 + activeClients.size * 8, seq, dataByte = 0)
                reply.putInt(8, activeClients.size)
                reply.position(32)
                for (c in activeClients) {
                    reply.putInt(c.resourceIdBase)
                    reply.putInt(c.resourceIdMask)
                }
                sendReply(client, XRES_OPCODE, seq, reply.array())
            }
            2 -> { // XResQueryClientResources
                val xid = if (body.size >= 4) bb.getInt(0) else 0
                val base = xid and 0x001FFFFF.inv()
                val winCount = windows.keys.count { it != ROOT_WINDOW_ID && (it and 0x001FFFFF.inv()) == base }
                val pixCount = pixmaps.keys.count { (it and 0x001FFFFF.inv()) == base }
                val gcCount = gcs.keys.count { (it and 0x001FFFFF.inv()) == base }
                val types = mutableListOf<Pair<Int, Int>>()
                if (winCount > 0) types += (atomsByName["WINDOW"] ?: 33) to winCount
                if (pixCount > 0) types += (atomsByName["PIXMAP"] ?: 20) to pixCount
                if (gcCount > 0) types += ensureAtom("GC") to gcCount
                val reply = allocateReply(client.byteOrder, 32 + types.size * 8, seq, dataByte = 0)
                reply.putInt(8, types.size)
                reply.position(32)
                for ((atomId, count) in types) {
                    reply.putInt(atomId)
                    reply.putInt(count)
                }
                sendReply(client, XRES_OPCODE, seq, reply.array())
            }
            3 -> { // XResQueryClientPixmapBytes
                val xid = if (body.size >= 4) bb.getInt(0) else 0
                val base = xid and 0x001FFFFF.inv()
                var totalBytes = 0L
                for ((pid, pm) in pixmaps) {
                    if ((pid and 0x001FFFFF.inv()) == base) {
                        totalBytes += pm.width.toLong() * pm.height.toLong() * 4L
                    }
                }
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putInt(8, (totalBytes and 0xFFFFFFFFL).toInt())
                reply.putInt(12, ((totalBytes ushr 32) and 0xFFFFFFFFL).toInt())
                sendReply(client, XRES_OPCODE, seq, reply.array())
            }
            4 -> { // XResQueryClientIds (XRes 1.2)
                val numSpecs = if (body.size >= 4) bb.getInt(0).coerceIn(0, (body.size - 4) / 8) else 0
                val out = ByteArrayOutputStream()
                val tmp = ByteBuffer.allocate(16).order(client.byteOrder)
                var numIds = 0
                for (i in 0 until numSpecs) {
                    val off = 4 + i * 8
                    val specClient = bb.getInt(off)
                    val specMask = bb.getInt(off + 4)
                    val targetBases: List<Int> = if (specClient == 0) {
                        clients.filter { !it.closed.get() && it.resourceIdBase != 0 }.map { it.resourceIdBase }
                    } else {
                        val b = specClient and 0x001FFFFF.inv()
                        if (b != 0) listOf(b) else emptyList()
                    }
                    for (base in targetBases) {
                        if ((specMask and 0x1) != 0) { // XRES_CLIENT_ID_MASK_CLIENT_XID
                            tmp.clear()
                            tmp.putInt(if (specClient != 0) specClient else base)
                            tmp.putInt(0x1)
                            tmp.putInt(4) // length in bytes
                            tmp.putInt(base)
                            out.write(tmp.array())
                            numIds++
                        }
                        if ((specMask and 0x2) != 0) { // XRES_CLIENT_ID_MASK_LOCAL_CLIENT_PID
                            val pid = resolveClientPid(specClient, base)
                            if (pid > 0) {
                                tmp.clear()
                                tmp.putInt(if (specClient != 0) specClient else base)
                                tmp.putInt(0x2)
                                tmp.putInt(4) // length in bytes
                                tmp.putInt(pid)
                                out.write(tmp.array())
                                numIds++
                            }
                        }
                    }
                }
                val payload = out.toByteArray()
                val reply = allocateReply(client.byteOrder, 32 + payload.size, seq, dataByte = 0)
                reply.putInt(8, numIds)
                if (payload.isNotEmpty()) {
                    reply.position(32)
                    reply.put(payload)
                }
                sendReply(client, XRES_OPCODE, seq, reply.array())
            }
            5 -> { // XResQueryResourceBytes (XRes 1.2)
                val targetClient = if (body.size >= 4) bb.getInt(0) else 0
                val numSpecs = if (body.size >= 8) bb.getInt(4).coerceIn(0, (body.size - 8) / 8) else 0
                val targetBase = targetClient and 0x001FFFFF.inv()
                val out = ByteArrayOutputStream()
                val entry = ByteBuffer.allocate(24).order(client.byteOrder)
                var numSizes = 0
                val pixmapAtom = atomsByName["PIXMAP"] ?: 20
                val windowAtom = atomsByName["WINDOW"] ?: 33
                for (i in 0 until numSpecs) {
                    val off = 8 + i * 8
                    val resId = bb.getInt(off)
                    val resType = bb.getInt(off + 4)
                    if (resId != 0) {
                        val pm = pixmaps[resId]
                        if (pm != null && (resType == 0 || resType == pixmapAtom)) {
                            val bytes = (pm.width.toLong() * pm.height.toLong() * 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                            entry.clear()
                            entry.putInt(resId)
                            entry.putInt(pixmapAtom)
                            entry.putInt(bytes)
                            entry.putInt(1)
                            entry.putInt(1)
                            entry.putInt(0) // num_cross_references
                            out.write(entry.array())
                            numSizes++
                        } else {
                            val win = windows[resId]
                            if (win != null && (resType == 0 || resType == windowAtom)) {
                                val bytes = (win.width.toLong() * win.height.toLong() * 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                                entry.clear()
                                entry.putInt(resId)
                                entry.putInt(windowAtom)
                                entry.putInt(bytes)
                                entry.putInt(1)
                                entry.putInt(1)
                                entry.putInt(0)
                                out.write(entry.array())
                                numSizes++
                            }
                        }
                    } else if (targetBase != 0 && (resType == 0 || resType == pixmapAtom)) {
                        for ((pid, pm) in pixmaps) {
                            if ((pid and 0x001FFFFF.inv()) == targetBase) {
                                val bytes = (pm.width.toLong() * pm.height.toLong() * 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                                entry.clear()
                                entry.putInt(pid)
                                entry.putInt(pixmapAtom)
                                entry.putInt(bytes)
                                entry.putInt(1)
                                entry.putInt(1)
                                entry.putInt(0)
                                out.write(entry.array())
                                numSizes++
                            }
                        }
                    }
                }
                val payload = out.toByteArray()
                val reply = allocateReply(client.byteOrder, 32 + payload.size, seq, dataByte = 0)
                reply.putInt(8, numSizes)
                if (payload.isNotEmpty()) {
                    reply.position(32)
                    reply.put(payload)
                }
                sendReply(client, XRES_OPCODE, seq, reply.array())
            }
        }
    }

    /**
     * X11 DPMS 1.1 extension handler (`DPMSGetVersion`, `DPMSCapable`, `DPMSGetTimeouts`, `DPMSInfo`).
     * Advertises DPMS present with `capable = false` and `DPMSModeOn` so desktop power daemons
     * (`xfce4-power-manager`, `xfsettingsd`, Chromium/Firefox) never spam `DPMS missing` errors
     * and never blank the Android guest display.
     */
    private fun handleDpmsRequest(client: X11ClientSession, minorOpcode: Int, body: ByteArray, seq: Int) {
        when (minorOpcode) {
            0 -> { // DPMSGetVersion -> 1.1
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 1) // server_major_version
                reply.putShort(10, 1) // server_minor_version
                sendReply(client, DPMS_OPCODE, seq, reply.array())
            }
            1 -> { // DPMSCapable -> capable = false (0)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.put(8, 0) // capable = false
                sendReply(client, DPMS_OPCODE, seq, reply.array())
            }
            2 -> { // DPMSGetTimeouts -> standby=0, suspend=0, off=0
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 0)
                reply.putShort(10, 0)
                reply.putShort(12, 0)
                sendReply(client, DPMS_OPCODE, seq, reply.array())
            }
            3, 4, 5, 6 -> {
                // Void DPMS requests: DPMSSetTimeouts, DPMSEnable, DPMSDisable, DPMSForceLevel
            }
            7 -> { // DPMSInfo -> power_level = DPMSModeOn (0), state = disabled (0)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 0)
                reply.putShort(8, 0) // DPMSModeOn
                reply.put(10, 0) // state = false (disabled)
                sendReply(client, DPMS_OPCODE, seq, reply.array())
            }
        }
    }

    private fun handleXkbRequest(client: X11ClientSession, minorOpcode: Int, body: ByteArray, seq: Int) {
        val bb = ByteBuffer.wrap(body).order(client.byteOrder)
        when (minorOpcode) {
            0 -> { // XkbUseExtension -> 1.0 supported
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 1) // supported = true
                reply.putShort(8, 1) // serverMajor
                reply.putShort(10, 0) // serverMinor
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            1, 3, 5, 7, 9, 11, 14, 16, 18 -> {
                // Void XKB requests (SelectEvents, Bell, LatchLockState, SetControls, SetMap, SetCompatMap, SetIndicatorMap, SetNamedIndicator, SetNames)
            }
            4 -> { // XkbGetState (bytes 8..25 are mods/groups/ptrBtnState — never write a timestamp here)
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 3) // deviceID = core keyboard
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            6 -> { // XkbGetControls (sz_xkbGetControlsReply == 92 bytes -> lengthWords = 15)
                val reply = allocateReply(client.byteOrder, 92, seq, dataByte = 3)
                reply.put(8, 1) // mouseKeysDfltBtn
                reply.put(9, 1) // numGroups
                reply.putShort(24, 500) // repeatDelay ms
                reply.putShort(26, 30)  // repeatInterval ms
                reply.putShort(28, 300) // slowKeysDelay ms
                reply.putShort(30, 300) // debounceDelay ms
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            8 -> { // XkbGetMap (sz_xkbGetMapReply == 40 bytes + real KeyTypes, KeySyms, ModifierMap)
                val full = if (body.size >= 4) bb.getShort(2).toInt() and 0xFFFF else 0
                val partial = if (body.size >= 6) bb.getShort(4).toInt() and 0xFFFF else 0
                val reqMask = full or partial
                val wantTypes = (reqMask and 0x0001) != 0
                val wantSyms = (reqMask and 0x0002) != 0
                val wantModMap = (reqMask and 0x0004) != 0

                val minKc = 8
                val maxKc = 255
                val numKeys = maxKc - minKc + 1 // 248

                var symFirst = minKc
                var symCount = numKeys
                if (wantSyms && (full and 0x0002) == 0 && body.size >= 10) {
                    val rf = (body[8].toInt() and 0xFF).coerceIn(minKc, maxKc)
                    val rn = (body[9].toInt() and 0xFF).coerceIn(0, maxKc - rf + 1)
                    symFirst = rf
                    symCount = rn
                }

                var modFirst = minKc
                var modCount = numKeys
                if (wantModMap && (full and 0x0004) == 0 && body.size >= 20) {
                    val rf = (body[18].toInt() and 0xFF).coerceIn(minKc, maxKc)
                    val rn = (body[19].toInt() and 0xFF).coerceIn(0, maxKc - rf + 1)
                    modFirst = rf
                    modCount = rn
                }

                val payload = ByteArrayOutputStream()
                val tmp = ByteArray(16)
                val tb = ByteBuffer.wrap(tmp).order(client.byteOrder)

                var present = 0
                var firstType = 0
                var nTypes = 0
                val totalTypes = 3 // 0=ONE_LEVEL, 1=TWO_LEVEL, 2=ALPHABETIC

                if (wantTypes) {
                    present = present or 0x0001
                    firstType = 0
                    nTypes = totalTypes
                    // Type 0: ONE_LEVEL (8B desc, 0 entries)
                    tb.clear()
                    tb.put(0); tb.put(0); tb.putShort(0); tb.put(1); tb.put(0); tb.put(0); tb.put(0)
                    payload.write(tmp, 0, 8)
                    // Type 1: TWO_LEVEL (8B desc + 1x8B Shift entry)
                    tb.clear()
                    tb.put(1); tb.put(1); tb.putShort(0); tb.put(2); tb.put(1); tb.put(0); tb.put(0)
                    tb.put(1); tb.put(1); tb.put(1); tb.put(1); tb.putShort(0); tb.putShort(0)
                    payload.write(tmp, 0, 16)
                    // Type 2: ALPHABETIC (8B desc + 2x8B Shift/Lock entries)
                    tb.clear()
                    tb.put(3); tb.put(3); tb.putShort(0); tb.put(2); tb.put(2); tb.put(0); tb.put(0)
                    tb.put(1); tb.put(1); tb.put(1); tb.put(1); tb.putShort(0); tb.putShort(0)
                    payload.write(tmp, 0, 16)
                    tb.clear()
                    tb.put(1); tb.put(2); tb.put(1); tb.put(2); tb.putShort(0); tb.putShort(0)
                    payload.write(tmp, 0, 8)
                }

                var totalSyms = 0
                var outFirstKeySym = 0
                var outNKeySyms = 0
                if (wantSyms && symCount > 0) {
                    present = present or 0x0002
                    outFirstKeySym = symFirst
                    outNKeySyms = symCount
                    for (kc in symFirst until symFirst + symCount) {
                        val baseSym = x11KeycodeToKeySym(kc)
                        if (baseSym == 0) {
                            tb.clear()
                            tb.put(0); tb.put(0); tb.put(0); tb.put(0) // ktIndex[4]
                            tb.put(0); tb.put(0); tb.putShort(0) // groupInfo=0, width=0, nSyms=0
                            payload.write(tmp, 0, 8)
                        } else if (baseSym in 'a'.code..'z'.code) {
                            tb.clear()
                            tb.put(2); tb.put(0); tb.put(0); tb.put(0) // ALPHABETIC
                            tb.put(1); tb.put(2); tb.putShort(2) // 1 group, width=2, nSyms=2
                            tb.putInt(baseSym)
                            tb.putInt(baseSym - 32)
                            payload.write(tmp, 0, 16)
                            totalSyms += 2
                        } else {
                            tb.clear()
                            tb.put(0); tb.put(0); tb.put(0); tb.put(0) // ONE_LEVEL
                            tb.put(1); tb.put(1); tb.putShort(1) // 1 group, width=1, nSyms=1
                            tb.putInt(baseSym)
                            payload.write(tmp, 0, 12)
                            totalSyms += 1
                        }
                    }
                }

                var outFirstModKey = 0
                var outNModKeys = 0
                var totalModKeys = 0
                if (wantModMap && modCount > 0) {
                    val modBindings = XKB_REAL_MOD_BINDINGS.filter { (kc, _) ->
                        kc in modFirst until (modFirst + modCount)
                    }
                    present = present or 0x0004
                    outFirstModKey = modFirst
                    outNModKeys = modCount
                    totalModKeys = modBindings.size
                    for ((kc, modBit) in modBindings) {
                        payload.write(kc)
                        payload.write(modBit)
                    }
                    val padBytes = pad4(modBindings.size * 2)
                    repeat(padBytes) { payload.write(0) }
                }

                val extra = payload.toByteArray()
                val reply = allocateReply(client.byteOrder, 40 + extra.size, seq, dataByte = 3)
                reply.put(10, minKc.toByte())
                reply.put(11, maxKc.toByte())
                reply.putShort(12, present.toShort())
                reply.put(14, firstType.toByte())
                reply.put(15, nTypes.toByte())
                reply.put(16, totalTypes.toByte())
                reply.put(17, outFirstKeySym.toByte())
                reply.putShort(18, totalSyms.toShort())
                reply.put(20, outNKeySyms.toByte())
                reply.put(31, outFirstModKey.toByte())
                reply.put(32, outNModKeys.toByte())
                reply.put(33, totalModKeys.toByte())
                if (extra.isNotEmpty()) {
                    reply.position(40)
                    reply.put(extra)
                }
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            10, 12, 13 -> { // XkbGetCompatMap / XkbGetIndicatorState / XkbGetIndicatorMap
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 3)
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            15 -> { // XkbGetNamedIndicator
                val atom = if (body.size >= 8) bb.getInt(4) else 0
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 3)
                reply.putInt(8, atom)
                reply.put(12, 0) // found = false
                reply.put(13, 0) // on = false
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            17 -> { // XkbGetNames (exact header offsets + ascending mask payload order)
                val reqWhich = if (body.size >= 8) bb.getInt(4) else 0
                val supportedMask = 0x027F // Keycodes|Geometry|Symbols|PhysSymbols|Types|Compat|KeyTypeNames|KeyNames
                val respWhich = reqWhich and supportedMask
                val minKc = 8
                val maxKc = 255
                val numKeys = maxKc - minKc + 1 // 248

                val payload = ByteArrayOutputStream()
                val atomBuf = ByteBuffer.allocate(4).order(client.byteOrder)
                fun writeAtom(name: String) {
                    atomBuf.clear()
                    atomBuf.putInt(ensureAtom(name))
                    payload.write(atomBuf.array())
                }

                if ((respWhich and 0x0001) != 0) writeAtom("evdev+aliases(qwerty)")
                if ((respWhich and 0x0002) != 0) writeAtom("pc(pc105)")
                if ((respWhich and 0x0004) != 0) writeAtom("pc+us+inet(evdev)")
                if ((respWhich and 0x0008) != 0) writeAtom("pc+us+inet(evdev)")
                if ((respWhich and 0x0010) != 0) writeAtom("complete")
                if ((respWhich and 0x0020) != 0) writeAtom("complete")
                val outNTypes = if ((respWhich and 0x0040) != 0) {
                    writeAtom("ONE_LEVEL")
                    writeAtom("TWO_LEVEL")
                    writeAtom("ALPHABETIC")
                    3
                } else 0
                var outFirstKey = 0
                var outNKeys = 0
                if ((respWhich and 0x0200) != 0) {
                    outFirstKey = minKc
                    outNKeys = numKeys
                    for (kc in minKc..maxKc) {
                        val name = xkbKeyNameForKeycode(kc)
                        val bytes = name.toByteArray(Charsets.ISO_8859_1)
                        for (i in 0 until 4) {
                            payload.write(if (i < bytes.size) bytes[i].toInt() and 0xFF else 0)
                        }
                    }
                }

                val extra = payload.toByteArray()
                val reply = allocateReply(client.byteOrder, 32 + extra.size, seq, dataByte = 3)
                reply.putInt(8, respWhich)
                reply.put(12, minKc.toByte())
                reply.put(13, maxKc.toByte())
                reply.put(14, outNTypes.toByte())
                reply.put(18, outFirstKey.toByte())
                reply.put(19, outNKeys.toByte())
                if (extra.isNotEmpty()) {
                    reply.position(32)
                    reply.put(extra)
                }
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            21 -> { // XkbPerClientFlags
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 3)
                reply.putInt(8, 0x1F) // supported flags
                reply.putInt(12, 0)   // current value
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
            23, 24, 25, 101 -> { // XkbListComponents / XkbGetKbdByName / XkbGetDeviceInfo / XkbGetGeometry
                val reply = allocateReply(client.byteOrder, 32, seq, dataByte = 3)
                sendReply(client, XKB_OPCODE, seq, reply.array())
            }
        }
    }

    private fun xkbKeyNameForKeycode(keycode: Int): String = when (keycode) {
        9 -> "ESC"
        22 -> "BKSP"
        23 -> "TAB"
        36 -> "RTRN"
        37 -> "LCTL"
        50 -> "LFSH"
        62 -> "RTSH"
        64 -> "LALT"
        65 -> "SPCE"
        66 -> "CAPS"
        67 -> "FK01"
        68 -> "FK02"
        69 -> "FK03"
        70 -> "FK04"
        71 -> "FK05"
        72 -> "FK06"
        73 -> "FK07"
        74 -> "FK08"
        75 -> "FK09"
        76 -> "FK10"
        95 -> "FK11"
        96 -> "FK12"
        105 -> "RCTL"
        108 -> "RALT"
        111 -> "UP"
        113 -> "LEFT"
        114 -> "RGHT"
        116 -> "DOWN"
        119 -> "DELE"
        133 -> "LWIN"
        else -> "K%03d".format(keycode)
    }

    private fun resolveWindowBackgroundPixmapLocked(win: XWindow): Bitmap? {
        val pid = win.backgroundPixmap
        if (pid <= 1) return null
        pixmaps[pid]?.bitmap?.takeUnless { it.isRecycled }?.let { return it }
        return win.backgroundPixmapBitmap?.takeUnless { it.isRecycled }
    }

    private fun resolveDrawableBitmap(drawableId: Int): Bitmap? {
        if (drawableId == ROOT_WINDOW_ID) return framebuffer.takeUnless { it.isRecycled }
        pixmaps[drawableId]?.let { pix ->
            val bmp = pix.bitmap.takeUnless { it.isRecycled } ?: return null
            if (pix.shmSegId != 0) {
                xShmEngine.syncPixmapFromShm(pix.shmSegId, pix.shmOffset, pix.width, pix.height, pix.depth, bmp)
            }
            return bmp
        }
        val win = windows[drawableId] ?: return null
        synchronized(fbLock) {
            val cur = win.backingBitmap
            if (cur == null || cur.isRecycled || cur.width != win.width || cur.height != win.height) {
                val nextBmp = safeCreateBitmap(win.width, win.height)
                if (nextBmp != null) {
                    val nextCanvas = Canvas(nextBmp)
                    val bgBmp = if (win.backgroundPixmap > 1) resolveWindowBackgroundPixmapLocked(win) else null
                    if (bgBmp != null) {
                        tileBitmapIntoRect(nextCanvas, bgBmp, 0, 0, win.width, win.height)
                    } else if (win.hasExplicitBackgroundPixel) {
                        val bgColor = if (win.depth == 32) {
                            win.backgroundPixel
                        } else {
                            win.backgroundPixel or (0xFF shl 24)
                        }
                        if (Color.alpha(bgColor) > 0) {
                            nextCanvas.drawColor(bgColor)
                        }
                    }
                    if (cur != null && !cur.isRecycled) {
                        val aspectFlipped = win.isDesktopWindow &&
                            ((cur.width > cur.height) != (win.width > win.height))
                        if (!aspectFlipped) {
                            nextCanvas.drawBitmap(cur, 0f, 0f, null)
                        }
                        cur.recycle()
                    }
                    win.backingBitmap = nextBmp
                    win.cachedCanvas = nextCanvas
                } else if (cur == null || cur.isRecycled) {
                    win.backingBitmap = null
                    win.cachedCanvas = null
                }
            }
            return win.backingBitmap?.takeUnless { it.isRecycled }
        }
    }

    private fun tileBitmapIntoRect(
        canvas: Canvas,
        tile: Bitmap,
        rectX: Int,
        rectY: Int,
        rectW: Int,
        rectH: Int,
        originX: Int = 0,
        originY: Int = 0
    ) {
        if (tile.isRecycled || tile.width <= 0 || tile.height <= 0 || rectW <= 0 || rectH <= 0) return
        val saveCount = canvas.save()
        try {
            canvas.clipRect(rectX, rectY, rectX + rectW, rectY + rectH)
            val tw = tile.width
            val th = tile.height
            if (tw >= rectW && th >= rectH && originX <= rectX && originY <= rectY) {
                canvas.drawBitmap(tile, originX.toFloat(), originY.toFloat(), null)
                return
            }
            val startX = originX + Math.floorDiv(rectX - originX, tw) * tw
            val startY = originY + Math.floorDiv(rectY - originY, th) * th
            var ty = startY
            while (ty < rectY + rectH) {
                var tx = startX
                while (tx < rectX + rectW) {
                    canvas.drawBitmap(tile, tx.toFloat(), ty.toFloat(), null)
                    tx += tw
                }
                ty += th
            }
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    private fun isOpaqueDepthDrawable(drawableId: Int): Boolean {
        if (drawableId == ROOT_WINDOW_ID) return true
        pixmaps[drawableId]?.let { return it.depth != 32 && it.depth != 8 && it.depth != 1 }
        windows[drawableId]?.let { return it.depth != 32 && it.depth != 8 && it.depth != 1 }
        return false
    }

    internal fun buildWindowTreeDiagSummary(): String {
        val mapped = ArrayList<String>()
        for (win in windows.values) {
            if (win.id == ROOT_WINDOW_ID || !win.mapped || win.inputOnly) continue
            if (mapped.size >= 16) break
            val pMapped = isWindowTreeMapped(win)
            val bmp = win.backingBitmap
            val hasBmp = bmp != null && !bmp.isRecycled
            var opaqueSamples = 0
            if (hasBmp && bmp.width > 0 && bmp.height > 0) {
                val sx = (bmp.width / 4).coerceAtLeast(1)
                val sy = (bmp.height / 4).coerceAtLeast(1)
                var y = 0
                while (y < bmp.height) {
                    var x = 0
                    while (x < bmp.width) {
                        val px = runCatching { bmp.getPixel(x, y) }.getOrDefault(0)
                        if (((px ushr 24) and 0xFF) > 0) opaqueSamples++
                        x += sx
                    }
                    y += sy
                }
            }
            val (absX, absY) = computeWindowAbsoluteOrigin(win.id)
            mapped.add(
                "0x${win.id.toString(16)}(p=0x${win.parentId.toString(16)},vis=$pMapped,${win.width}x${win.height}@${win.x},${win.y},abs=${absX},${absY},d=${win.depth},desk=${win.isDesktopWindow},dock=${win.isDockWindow},bmp=$hasBmp,opPx=$opaqueSamples)"
            )
        }
        val rootChildren = windows[ROOT_WINDOW_ID]?.children?.toList().orEmpty()
            .filter { cid -> windows[cid]?.inputOnly == false }
            .take(12)
            .mapNotNull { cid ->
                val cw = windows[cid] ?: return@mapNotNull null
                val cKids = cw.children.count()
                "0x${cw.id.toString(16)}(m=${cw.mapped},${cw.width}x${cw.height}@${cw.x},${cw.y},d=${cw.depth},kids=$cKids,desk=${cw.isDesktopWindow},dock=${cw.isDockWindow})"
            }
        return "[SNAPVM-X11-DIAG] fb=${framebuffer.width}x${framebuffer.height} extWm=$externalWmActive xRender=${xRenderEngine.totalRenderOps()} copyArea=${copyAreaCounter.get()} putImg=${putImageCounter.get()} polyFill=${polyFillCounter.get()} shm=${xShmEngine.totalShmBlits()} unhandled=${loggedUnhandledOpcodes.toList()} rootKids=[${rootChildren.joinToString("; ")}] mapped=[${mapped.joinToString("; ")}]"
    }

    private fun blitZPixmapDirectToDrawable(
        drawableId: Int,
        pixels: IntArray,
        srcW: Int,
        srcH: Int,
        dstX: Int,
        dstY: Int,
        alreadyOpaque: Boolean = false
    ) {
        var shouldNotifyRoot = false
        var shouldRecomposite = false
        synchronized(fbLock) {
            val targetBmp: Bitmap?
            var mappedWin: Boolean = false
            var targetOpaque = false
            if (drawableId == ROOT_WINDOW_ID) {
                targetBmp = framebuffer.takeUnless { it.isRecycled }
                shouldNotifyRoot = targetBmp != null
                targetOpaque = true
            } else {
                val pix = pixmaps[drawableId]
                if (pix != null) {
                    targetBmp = pix.bitmap.takeUnless { it.isRecycled }
                    targetOpaque = pix.depth != 32 && pix.depth != 8 && pix.depth != 1
                } else {
                    val win = windows[drawableId]
                    targetBmp = if (win != null) resolveDrawableBitmap(drawableId) else null
                    mappedWin = win != null && isWindowTreeMapped(win)
                    targetOpaque = win != null && win.depth != 32 && win.depth != 8 && win.depth != 1
                }
            }
            if (targetBmp != null && !targetBmp.isRecycled) {
                val clipDstX = dstX.coerceAtLeast(0)
                val clipDstY = dstY.coerceAtLeast(0)
                val clipRight = minOf(dstX + srcW, targetBmp.width)
                val clipBottom = minOf(dstY + srcH, targetBmp.height)
                val clipW = clipRight - clipDstX
                val clipH = clipBottom - clipDstY
                if (clipW > 0 && clipH > 0) {
                    val srcOffsetX = clipDstX - dstX
                    val srcOffsetY = clipDstY - dstY
                    if (targetOpaque && !alreadyOpaque) {
                        for (row in 0 until clipH) {
                            val rowStart = (srcOffsetY + row) * srcW + srcOffsetX
                            for (col in 0 until clipW) {
                                pixels[rowStart + col] = pixels[rowStart + col] or (0xFF shl 24)
                            }
                        }
                    }
                    targetBmp.setPixels(
                        pixels,
                        srcOffsetY * srcW + srcOffsetX,
                        srcW,
                        clipDstX,
                        clipDstY,
                        clipW,
                        clipH
                    )
                    if (drawableId == ROOT_WINDOW_ID) {
                        markDirtyRect(clipDstX, clipDstY, clipW, clipH)
                    } else if (mappedWin) {
                        val (absX, absY) = computeWindowAbsoluteOrigin(drawableId)
                        markDirtyRect(absX + clipDstX, absY + clipDstY, clipW, clipH)
                        shouldRecomposite = true
                    }
                }
            }
        }
        if (shouldNotifyRoot) {
            notifyFrameListeners()
        } else if (shouldRecomposite) {
            scheduleCoalescedRecomposite()
        }
    }

    private fun drawToDrawable(drawableId: Int, block: (Canvas) -> Unit) {
        var shouldNotifyRoot = false
        var shouldRecomposite = false
        synchronized(fbLock) {
            if (drawableId == ROOT_WINDOW_ID) {
                if (!framebuffer.isRecycled) {
                    block(fbCanvas)
                    shouldNotifyRoot = true
                }
            } else {
                val pix = pixmaps[drawableId]
                if (pix != null) {
                    if (!pix.bitmap.isRecycled) {
                        val canvas = pix.cachedCanvas ?: Canvas(pix.bitmap).also { pix.cachedCanvas = it }
                        block(canvas)
                    }
                } else {
                    val win = windows[drawableId]
                    val bmp = if (win != null) resolveDrawableBitmap(drawableId) else null
                    if (win != null && bmp != null && !bmp.isRecycled) {
                        val canvas = win.cachedCanvas ?: Canvas(bmp).also { win.cachedCanvas = it }
                        block(canvas)
                        if (isWindowTreeMapped(win)) {
                            shouldRecomposite = true
                        }
                    }
                }
            }
        }
        if (shouldNotifyRoot) {
            notifyFrameListeners()
        } else if (shouldRecomposite) {
            scheduleCoalescedRecomposite()
        }
    }

    private fun computeWindowAbsoluteOrigin(windowId: Int): Pair<Int, Int> {
        var cur = windows[windowId]
        var ax = 0
        var ay = 0
        var depth = 0
        while (cur != null && cur.id != ROOT_WINDOW_ID && depth < 16) {
            ax += cur.x
            ay += cur.y
            cur = windows[cur.parentId]
            depth++
        }
        return ax to ay
    }

    private fun isWindowTreeMapped(win: XWindow): Boolean {
        var cur: XWindow? = win
        var depth = 0
        while (cur != null && depth < 16) {
            if (!cur.mapped) return false
            if (cur.id == ROOT_WINDOW_ID) return true
            cur = windows[cur.parentId]
            depth++
        }
        return false
    }

    private fun applyGcClip(canvas: Canvas, gc: XGraphicsContext?): Int {
        val rects = gc?.clipRects ?: return -1
        val saveCount = canvas.save()
        if (rects.isEmpty()) {
            canvas.clipRect(0, 0, 0, 0)
        } else if (rects.size == 1) {
            canvas.clipRect(rects[0])
        } else {
            val union = Rect(rects[0])
            for (i in 1 until rects.size) {
                union.union(rects[i])
            }
            canvas.clipRect(union)
        }
        return saveCount
    }

    private fun applyWindowValueMask(
        win: XWindow,
        mask: Int,
        bb: ByteBuffer,
        client: X11ClientSession? = null
    ) {
        for (bit in 0..14) {
            if ((mask and (1 shl bit)) == 0 || bb.remaining() < 4) continue
            val value = bb.int
            when (bit) {
                0 -> { // CWBackPixmap (0=None, 1=ParentRelative, >1=Pixmap XID)
                    win.backgroundPixmap = value
                    win.hasExplicitBackgroundPixel = false
                    synchronized(fbLock) {
                        win.backgroundPixmapBitmap?.let { oldBg ->
                            if (!oldBg.isRecycled) oldBg.recycle()
                        }
                        win.backgroundPixmapBitmap = if (value > 1) {
                            pixmaps[value]?.bitmap?.takeUnless { it.isRecycled }?.let { src ->
                                runCatching { src.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                            }
                        } else {
                            null
                        }
                    }
                }
                1 -> { // CWBackPixel
                    val isWhite = (value and 0x00FFFFFF) == 0x00FFFFFF
                    win.backgroundPixel = if (isWhite && isDesktopShellWindowTitle(win.title)) {
                        Color.rgb(10, 20, 26)
                    } else {
                        value
                    }
                    win.backgroundPixmap = 0
                    synchronized(fbLock) {
                        win.backgroundPixmapBitmap?.let { oldBg ->
                            if (!oldBg.isRecycled) oldBg.recycle()
                        }
                        win.backgroundPixmapBitmap = null
                    }
                    win.hasExplicitBackgroundPixel = true
                }
                9 -> win.overrideRedirect = (value != 0)
                11 -> {
                    if (client != null) {
                        if (value == 0) {
                            win.clientEventMasks.remove(client)
                        } else {
                            win.clientEventMasks[client] = value
                        }
                        win.eventMask = win.clientEventMasks.values.fold(0) { acc, m -> acc or m }
                    } else {
                        win.eventMask = value
                    }
                }
            }
        }
    }

    private fun applyGcMask(gc: XGraphicsContext, mask: Int, bb: ByteBuffer) {
        for (bit in 0..22) {
            if ((mask and (1 shl bit)) == 0 || bb.remaining() < 4) continue
            val value = bb.int
            when (bit) {
                0 -> gc.function = value
                2 -> gc.foreground = value
                3 -> gc.background = value
                4 -> gc.lineWidth = value
                17 -> gc.clipOriginX = value
                18 -> gc.clipOriginY = value
                19 -> if (value == 0) gc.clipRects = null // GCClipMask = None clears clip rects
            }
        }
    }

    private fun writeSetupSuccessReply(client: X11ClientSession, resourceIdBase: Int, resourceIdMask: Int) {
        val vendor = "SnapVM Winlator XServer".toByteArray(Charsets.ISO_8859_1)
        val vendorPad = pad4(vendor.size)
        val numFormats = 4 // depth 1 + depth 8 (A8 for XRender) + depth 24 + depth 32

        val body = ByteArrayOutputStream()
        val hdr = ByteBuffer.allocate(32).order(client.byteOrder)
        hdr.putInt(11000000) // releaseNumber
        hdr.putInt(resourceIdBase)
        hdr.putInt(resourceIdMask)
        hdr.putInt(256) // motionBufferSize
        hdr.putShort(vendor.size.toShort())
        hdr.putShort(65535.toShort()) // maxRequestLength
        hdr.put(1) // numScreens
        hdr.put(numFormats.toByte())
        hdr.put(if (client.byteOrder == ByteOrder.LITTLE_ENDIAN) 0 else 1) // imageByteOrder
        hdr.put(if (client.byteOrder == ByteOrder.LITTLE_ENDIAN) 0 else 1) // bitmapBitOrder
        hdr.put(32) // bitmapScanlineUnit
        hdr.put(32) // bitmapScanlinePad
        hdr.put(8) // minKeycode
        hdr.put(255.toByte()) // maxKeycode
        hdr.putInt(0) // unused
        body.write(hdr.array())
        body.write(vendor)
        repeat(vendorPad) { body.write(0) }

        // PixmapFormat 1: depth=1, bpp=1, scanlinePad=32
        body.write(byteArrayOf(1, 1, 32, 0, 0, 0, 0, 0))
        // PixmapFormat 2: depth=8, bpp=8, scanlinePad=32 (Cairo/XRender A8 glyph & alpha masks)
        body.write(byteArrayOf(8, 8, 32, 0, 0, 0, 0, 0))
        // PixmapFormat 3: depth=24, bpp=32, scanlinePad=32
        body.write(byteArrayOf(24, 32, 32, 0, 0, 0, 0, 0))
        // PixmapFormat 4: depth=32, bpp=32, scanlinePad=32
        body.write(byteArrayOf(32, 32, 32, 0, 0, 0, 0, 0))

        // Screen structure (40 bytes) + Depth 1 (8) + Depth 8 (8) + Depth 24 (32) + Depth 32 (32) = 120 bytes
        val scr = ByteBuffer.allocate(120).order(client.byteOrder)
        scr.putInt(ROOT_WINDOW_ID)
        scr.putInt(DEFAULT_COLORMAP_ID)
        scr.putInt(0x00FFFFFF) // whitePixel
        scr.putInt(0x00000000) // blackPixel
        scr.putInt(0) // currentInputMasks
        scr.putShort(framebuffer.width.toShort())
        scr.putShort(framebuffer.height.toShort())
        scr.putShort((framebuffer.width * 254 / 960).coerceAtLeast(100).toShort()) // widthMm
        scr.putShort((framebuffer.height * 254 / 960).coerceAtLeast(80).toShort()) // heightMm
        scr.putShort(1) // minInstalledMaps
        scr.putShort(1) // maxInstalledMaps
        scr.putInt(TRUE_COLOR_VISUAL_ID)
        scr.put(0) // backingStores
        scr.put(0) // saveUnders
        scr.put(24) // rootDepth
        scr.put(4) // allowedDepths count (1, 8, 24, and 32)
        // Depth 1 entry (8 bytes, 0 visuals — monochrome pixmaps/cursors)
        scr.put(1) // depth
        scr.put(0) // unused
        scr.putShort(0) // visualsCount
        scr.putInt(0) // unused
        // Depth 8 entry (8 bytes, 0 visuals — A8 alpha masks for XRender)
        scr.put(8) // depth
        scr.put(0) // unused
        scr.putShort(0) // visualsCount
        scr.putInt(0) // unused
        // Depth 24 entry (8 bytes) + VisualType (24 bytes)
        scr.put(24) // depth
        scr.put(0) // unused
        scr.putShort(1) // visualsCount
        scr.putInt(0) // unused
        scr.putInt(TRUE_COLOR_VISUAL_ID)
        scr.put(4) // TrueColor class
        scr.put(8) // bitsPerRgbValue
        scr.putShort(256) // colormapEntries
        scr.putInt(0x00FF0000) // redMask
        scr.putInt(0x0000FF00) // greenMask
        scr.putInt(0x000000FF) // blueMask
        scr.putInt(0) // unused
        // Depth 32 entry (8 bytes) + ARGB VisualType (24 bytes)
        scr.put(32) // depth
        scr.put(0) // unused
        scr.putShort(1) // visualsCount
        scr.putInt(0) // unused
        scr.putInt(ARGB_VISUAL_ID)
        scr.put(4) // TrueColor class
        scr.put(8) // bitsPerRgbValue
        scr.putShort(256) // colormapEntries
        scr.putInt(0x00FF0000) // redMask
        scr.putInt(0x0000FF00) // greenMask
        scr.putInt(0x000000FF) // blueMask
        scr.putInt(0) // unused
        body.write(scr.array())

        val bodyBytes = body.toByteArray()
        val prefix = ByteBuffer.allocate(8).order(client.byteOrder)
        prefix.put(1) // Success
        prefix.put(0) // unused
        prefix.putShort(11) // major
        prefix.putShort(0) // minor
        prefix.putShort((bodyBytes.size / 4).toShort())

        val full = ByteArray(8 + bodyBytes.size)
        System.arraycopy(prefix.array(), 0, full, 0, 8)
        System.arraycopy(bodyBytes, 0, full, 8, bodyBytes.size)
        client.send(full)
    }

    private fun findSubstructureRedirectClient(parent: XWindow, requestingClient: X11ClientSession): X11ClientSession? {
        for ((subClient, mask) in parent.clientEventMasks) {
            if (subClient !== requestingClient &&
                !subClient.closed.get() &&
                (mask and SUBSTRUCTURE_REDIRECT_MASK) != 0
            ) {
                return subClient
            }
        }
        return null
    }

    private fun sendEventToSubscribers(
        win: XWindow,
        maskBit: Int,
        event32: ByteArray,
        excludeClient: X11ClientSession? = null
    ): Int {
        var delivered = 0
        for ((subClient, mask) in win.clientEventMasks) {
            if (subClient !== excludeClient && !subClient.closed.get() && (mask and maskBit) != 0) {
                subClient.sendEvent(event32)
                delivered++
            }
        }
        return delivered
    }

    private fun sendEventToWindow(win: XWindow, event32: ByteArray) {
        val owner = win.ownerClient
        if (owner != null && !owner.closed.get()) {
            owner.sendEvent(event32)
        } else {
            clients.forEach { c ->
                if (!c.closed.get()) {
                    c.sendEvent(event32)
                }
            }
        }
    }

    private fun buildPointerEvent(
        code: Int,
        detail: Int,
        timestamp: Int,
        root: Int,
        eventWin: Int,
        child: Int,
        rootX: Int,
        rootY: Int,
        eventX: Int,
        eventY: Int,
        state: Int
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(code.toByte())
        bb.put(detail.toByte())
        bb.putShort(0) // sequence filled lazily
        bb.putInt(timestamp)
        bb.putInt(root)
        bb.putInt(eventWin)
        bb.putInt(child)
        bb.putShort(rootX.toShort())
        bb.putShort(rootY.toShort())
        bb.putShort(eventX.toShort())
        bb.putShort(eventY.toShort())
        bb.putShort(state.toShort())
        bb.put(1) // sameScreen = true
        return bb.array()
    }

    /**
     * Builds an XInput 2.x GenericEvent (`type=35`, `extension=XI_OPCODE`, 84 bytes, `length=13` words)
     * for `XI_KeyPress(2)`, `XI_KeyRelease(3)`, `XI_ButtonPress(4)`, `XI_ButtonRelease(5)`, and `XI_Motion(6)`.
     */
    private fun buildXi2DeviceEvent(
        evtype: Int,
        deviceId: Int,
        timestamp: Int,
        detail: Int,
        root: Int,
        eventWin: Int,
        child: Int,
        rootX: Int,
        rootY: Int,
        eventX: Int,
        eventY: Int,
        state: Int,
        buttonMask: Int
    ): ByteArray {
        val bb = ByteBuffer.allocate(84).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(35.toByte())           // type = GenericEvent (XGE)
        bb.put(XI_OPCODE.toByte())    // extension = XInputExtension opcode
        bb.putShort(0)                // sequence (stamped by sendGenericEvent)
        bb.putInt(13)                 // length = (84 - 32) / 4 words
        bb.putShort(evtype.toShort()) // evtype (2..6)
        bb.putShort(deviceId.toShort())
        bb.putInt(timestamp)
        bb.putInt(detail)
        bb.putInt(root)
        bb.putInt(eventWin)
        bb.putInt(child)
        bb.putInt(rootX shl 16)       // root_x FP1616
        bb.putInt(rootY shl 16)       // root_y FP1616
        bb.putInt(eventX shl 16)      // event_x FP1616
        bb.putInt(eventY shl 16)      // event_y FP1616
        bb.putShort(1)                // buttons_len = 1 (4 bytes)
        bb.putShort(0)                // valuators_len = 0
        bb.putShort(deviceId.toShort()) // sourceid
        bb.putShort(0)                // pad0
        bb.putInt(0)                  // flags
        val effectiveMods = state and 0xFF
        bb.putInt(effectiveMods)      // mods.base
        bb.putInt(0)                  // mods.latched
        bb.putInt(0)                  // mods.locked
        bb.putInt(effectiveMods)      // mods.effective
        bb.putInt(0)                  // group (4x int8)
        var xiBtns = 0
        if ((buttonMask and 1) != 0) xiBtns = xiBtns or (1 shl 1)
        if ((buttonMask and 2) != 0) xiBtns = xiBtns or (1 shl 2)
        if ((buttonMask and 4) != 0) xiBtns = xiBtns or (1 shl 3)
        bb.putInt(xiBtns)
        return bb.array()
    }

    private fun buildCrossingEvent(
        code: Int,
        detail: Int,
        timestamp: Int,
        root: Int,
        eventWin: Int,
        child: Int,
        rootX: Int,
        rootY: Int,
        eventX: Int,
        eventY: Int,
        state: Int,
        mode: Int = 0
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(code.toByte())
        bb.put(detail.toByte())
        bb.putShort(0) // sequence stamped by sendEventToWindow
        bb.putInt(timestamp)
        bb.putInt(root)
        bb.putInt(eventWin)
        bb.putInt(child)
        bb.putShort(rootX.toShort())
        bb.putShort(rootY.toShort())
        bb.putShort(eventX.toShort())
        bb.putShort(eventY.toShort())
        bb.putShort(state.toShort())
        bb.put(mode.toByte())
        bb.put(3.toByte()) // sameScreen (1) | focus (2)
        return bb.array()
    }

    private fun scheduleDiagSummaryIfNeeded() {
        if (diagSummaryScheduled.compareAndSet(false, true)) {
            serverScope?.launch {
                delay(6_000L)
                var firstSummary: String? = null
                if (running.get()) {
                    firstSummary = buildWindowTreeDiagSummary()
                    onLog("SYSTEM", firstSummary)
                }
                delay(8_000L)
                if (running.get()) {
                    val secondSummary = buildWindowTreeDiagSummary()
                    if (secondSummary != firstSummary) {
                        onLog("SYSTEM", secondSummary)
                    }
                }
            }
        }
    }

    private fun buildVisibilityNotifyEvent(windowId: Int, state: Int = 0): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(15) // VisibilityNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(windowId)
        bb.put(state.toByte()) // 0 = VisibilityUnobscured
        return bb.array()
    }

    /**
     * Per Xorg `dix/window.c`: when a window becomes viewable (e.g. `xfwm4` maps a frame
     * containing an already-mapped `xfce4-panel`, `xfdesktop`, or app child), every mapped
     * InputOutput window in the subtree transitions `IsUnviewable -> IsViewable` and MUST
     * receive `VisibilityNotify(Unobscured)` (if subscribed) plus `Expose`.
     */
    private fun notifyNewlyViewableSubtree(
        rootOfSubtree: XWindow,
        depth: Int = 0,
        visited: MutableSet<Int> = HashSet()
    ) {
        if (depth > 12 || !visited.add(rootOfSubtree.id)) return
        if (!rootOfSubtree.mapped || rootOfSubtree.inputOnly) return
        if ((rootOfSubtree.eventMask and VISIBILITY_CHANGE_MASK) != 0) {
            sendEventToSubscribers(
                rootOfSubtree,
                VISIBILITY_CHANGE_MASK,
                buildVisibilityNotifyEvent(rootOfSubtree.id, state = 0)
            )
        }
        val exposeEv = buildExposeEvent(rootOfSubtree.id, 0, 0, rootOfSubtree.width, rootOfSubtree.height)
        sendEventToWindow(rootOfSubtree, exposeEv)
        sendEventToSubscribers(rootOfSubtree, EXPOSURE_MASK, exposeEv, excludeClient = rootOfSubtree.ownerClient)
        for (cid in rootOfSubtree.children.toList()) {
            val child = windows[cid] ?: continue
            if (child.mapped && !child.inputOnly) {
                notifyNewlyViewableSubtree(child, depth + 1, visited)
            }
        }
    }

    private fun buildExposeEvent(windowId: Int, x: Int, y: Int, w: Int, h: Int): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(12) // Expose
        bb.put(0)
        bb.putShort(0)
        bb.putInt(windowId)
        bb.putShort(x.toShort())
        bb.putShort(y.toShort())
        bb.putShort(w.toShort())
        bb.putShort(h.toShort())
        bb.putShort(0) // count = 0
        return bb.array()
    }

    private fun buildMapNotifyEvent(eventWin: Int, windowId: Int, overrideRedirect: Boolean = false): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(19) // MapNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(eventWin)
        bb.putInt(windowId)
        bb.put(if (overrideRedirect) 1 else 0)
        return bb.array()
    }

    private fun buildFocusInEvent(windowId: Int): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(9) // FocusIn
        bb.put(1) // NotifyNormal detail
        bb.putShort(0)
        bb.putInt(windowId)
        bb.put(0) // NotifyNormal mode
        return bb.array()
    }

    private fun buildFocusOutEvent(windowId: Int): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(10) // FocusOut
        bb.put(1) // NotifyNormal detail
        bb.putShort(0)
        bb.putInt(windowId)
        bb.put(0) // NotifyNormal mode
        return bb.array()
    }

    private fun buildClientMessageEvent(
        windowId: Int,
        messageTypeAtom: Int,
        data0: Int,
        data1: Int = 0
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(33) // ClientMessage
        bb.put(32) // format = 32-bit
        bb.putShort(0) // sequence stamped by sendEventToWindow
        bb.putInt(windowId)
        bb.putInt(messageTypeAtom)
        bb.putInt(data0)
        bb.putInt(data1)
        bb.putInt(0)
        bb.putInt(0)
        bb.putInt(0)
        return bb.array()
    }

    private fun buildUnmapNotifyEvent(eventWin: Int, windowId: Int): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(18) // UnmapNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(eventWin)
        bb.putInt(windowId)
        bb.put(0) // fromConfigure
        return bb.array()
    }

    private fun buildConfigureNotifyEvent(
        eventWin: Int,
        windowId: Int,
        aboveSibling: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        overrideRedirect: Boolean = false
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(22) // ConfigureNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(eventWin)
        bb.putInt(windowId)
        bb.putInt(aboveSibling)
        bb.putShort(x.toShort())
        bb.putShort(y.toShort())
        bb.putShort(w.toShort())
        bb.putShort(h.toShort())
        bb.putShort(0) // borderWidth
        bb.put(if (overrideRedirect) 1 else 0)
        return bb.array()
    }

    private fun buildPropertyNotifyEvent(windowId: Int, atomId: Int, deleted: Boolean): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(28) // PropertyNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(windowId)
        bb.putInt(atomId)
        bb.putInt((System.currentTimeMillis() and 0xFFFFFFFFL).toInt())
        bb.put(if (deleted) 1 else 0) // NewValue = 0, Deleted = 1
        return bb.array()
    }

    private fun buildCreateNotifyEvent(
        parentId: Int,
        windowId: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        overrideRedirect: Boolean
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(16) // CreateNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(parentId)
        bb.putInt(windowId)
        bb.putShort(x.toShort())
        bb.putShort(y.toShort())
        bb.putShort(w.toShort())
        bb.putShort(h.toShort())
        bb.putShort(0) // borderWidth
        bb.put(if (overrideRedirect) 1 else 0)
        return bb.array()
    }

    private fun buildDestroyNotifyEvent(eventWin: Int, windowId: Int): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(17) // DestroyNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(eventWin)
        bb.putInt(windowId)
        return bb.array()
    }

    private fun buildMapRequestEvent(parentId: Int, windowId: Int): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(20) // MapRequest
        bb.put(0)
        bb.putShort(0)
        bb.putInt(parentId)
        bb.putInt(windowId)
        return bb.array()
    }

    private fun buildReparentNotifyEvent(
        eventWin: Int,
        windowId: Int,
        parentId: Int,
        x: Int,
        y: Int,
        overrideRedirect: Boolean
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(21) // ReparentNotify
        bb.put(0)
        bb.putShort(0)
        bb.putInt(eventWin)
        bb.putInt(windowId)
        bb.putInt(parentId)
        bb.putShort(x.toShort())
        bb.putShort(y.toShort())
        bb.put(if (overrideRedirect) 1 else 0)
        return bb.array()
    }

    private fun buildConfigureRequestEvent(
        parentId: Int,
        windowId: Int,
        sibling: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        borderWidth: Int,
        valueMask: Int,
        stackMode: Int
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(23) // ConfigureRequest
        bb.put(stackMode.toByte())
        bb.putShort(0)
        bb.putInt(parentId)
        bb.putInt(windowId)
        bb.putInt(sibling)
        bb.putShort(x.toShort())
        bb.putShort(y.toShort())
        bb.putShort(w.toShort())
        bb.putShort(h.toShort())
        bb.putShort(borderWidth.toShort())
        bb.putShort(valueMask.toShort())
        return bb.array()
    }

    private fun buildRRScreenChangeNotifyEvent(
        width: Int,
        height: Int,
        widthMm: Int,
        heightMm: Int
    ): ByteArray {
        val ts = ((System.currentTimeMillis() and 0x7FFFFFFFL).toInt()).coerceAtLeast(1)
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(RANDR_EVENT_BASE.toByte()) // RRScreenChangeNotify
        bb.put(1) // rotation = RR_Rotate_0
        bb.putShort(0)
        bb.putInt(ts) // timestamp
        bb.putInt(ts) // configTimestamp
        bb.putInt(ROOT_WINDOW_ID)
        bb.putInt(ROOT_WINDOW_ID)
        bb.putShort(0) // sizeID
        bb.putShort(0) // subpixelOrder
        bb.putShort(width.toShort())
        bb.putShort(height.toShort())
        bb.putShort(widthMm.toShort())
        bb.putShort(heightMm.toShort())
        return bb.array()
    }

    private fun buildRRCrtcChangeNotifyEvent(width: Int, height: Int): ByteArray {
        val ts = ((System.currentTimeMillis() and 0x7FFFFFFFL).toInt()).coerceAtLeast(1)
        val bb = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        bb.put((RANDR_EVENT_BASE + 1).toByte()) // RRNotify
        bb.put(0) // subCode = RRNotify_CrtcChange
        bb.putShort(0)
        bb.putInt(ts)
        bb.putInt(ROOT_WINDOW_ID)
        bb.putInt(RR_CRTC_ID)
        bb.putInt(RR_MODE_ID)
        bb.putShort(1) // rotation = RR_Rotate_0
        bb.putShort(0) // pad
        bb.putShort(0) // x
        bb.putShort(0) // y
        bb.putShort(width.toShort())
        bb.putShort(height.toShort())
        return bb.array()
    }

    private fun allocateReply(order: ByteOrder, totalBytes: Int, seq: Int, dataByte: Int): ByteBuffer {
        val alignedTotal = ((totalBytes.coerceAtLeast(32) + 3) / 4) * 4
        val bb = ByteBuffer.allocate(alignedTotal).order(order)
        bb.put(0, 1) // Reply
        bb.put(1, dataByte.toByte())
        bb.putShort(2, (seq and 0xFFFF).toShort())
        bb.putInt(4, (alignedTotal - 32) / 4)
        return bb
    }

    private fun sendReply(client: X11ClientSession, opcode: Int, seq: Int, replyBytes: ByteArray) {
        val replyLenWords = if (replyBytes.size >= 8) {
            ByteBuffer.wrap(replyBytes, 4, 4).order(client.byteOrder).int
        } else {
            0
        }
        client.recordReply(opcode = opcode, seq = seq, replyLenWords = replyLenWords, bytesWritten = replyBytes.size)
        client.sendSequencedPacket(seq, replyBytes)
    }

    fun createdWindowCount(): Int = windowsCreatedLogged.get()

    fun mappedWindowCount(): Int = windowsMappedLogged.get()

    private fun seedPredefinedAtoms() {
        val standard = listOf(
            1 to "PRIMARY", 2 to "SECONDARY", 4 to "ATOM", 5 to "BITMAP", 6 to "CARDINAL",
            7 to "COLORMAP", 8 to "CURSOR", 19 to "INTEGER", 20 to "PIXMAP", 31 to "STRING",
            33 to "WINDOW", 35 to "WM_COMMAND", 36 to "WM_HINTS", 37 to "WM_CLIENT_MACHINE",
            38 to "WM_ICON_NAME", 39 to "WM_NAME", 40 to "WM_NORMAL_HINTS",
            67 to "WM_CLASS", 68 to "WM_TRANSIENT_FOR"
        )
        for ((id, name) in standard) {
            atomsById[id] = name
            atomsByName[name] = id
        }
        val ewmhNames = listOf(
            "CLIPBOARD",
            "TARGETS",
            "UTF8_STRING",
            "TEXT",
            "TIMESTAMP",
            "MULTIPLE",
            "_NET_SUPPORTED",
            "_NET_WORKAREA",
            "_GTK_WORKAREAS_D0",
            "_NET_DESKTOP_GEOMETRY",
            "_NET_NUMBER_OF_DESKTOPS",
            "_NET_CURRENT_DESKTOP",
            "_NET_ACTIVE_WINDOW",
            "_NET_CLIENT_LIST",
            "_NET_SUPPORTING_WM_CHECK",
            "_NET_WM_NAME",
            "_NET_WM_STRUT",
            "_NET_WM_STRUT_PARTIAL",
            "_NET_WM_STATE",
            "_NET_WM_STATE_FULLSCREEN",
            "_NET_WM_STATE_MAXIMIZED_VERT",
            "_NET_WM_STATE_MAXIMIZED_HORZ",
            "_NET_WM_STATE_ABOVE",
            "_NET_WM_STATE_BELOW",
            "_NET_WM_STATE_SKIP_TASKBAR",
            "_NET_WM_STATE_SKIP_PAGER",
            "_NET_WM_WINDOW_TYPE",
            "_NET_WM_WINDOW_TYPE_NORMAL",
            "_NET_WM_WINDOW_TYPE_DESKTOP",
            "_NET_WM_WINDOW_TYPE_DOCK",
            "_NET_WM_WINDOW_TYPE_DIALOG",
            "_NET_WM_WINDOW_TYPE_UTILITY",
            "_NET_WM_WINDOW_TYPE_POPUP_MENU",
            "_NET_WM_WINDOW_TYPE_DROPDOWN_MENU",
            "_NET_WM_WINDOW_TYPE_TOOLTIP",
            "_NET_WM_WINDOW_TYPE_COMBO",
            "_NET_WM_WINDOW_TYPE_MENU",
            "_NET_WM_WINDOW_TYPE_SPLASH",
            "_MOTIF_WM_HINTS",
            "WM_PROTOCOLS",
            "WM_DELETE_WINDOW",
            "WM_TAKE_FOCUS"
        )
        for (name in ewmhNames) {
            if (!atomsByName.containsKey(name)) {
                val id = nextAtomId.getAndIncrement()
                atomsByName[name] = id
                atomsById[id] = name
            }
        }
    }

    internal fun buildSelectionNotifyEvent(
        byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN,
        time: Int,
        requestor: Int,
        selection: Int,
        target: Int,
        property: Int
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(byteOrder)
        bb.put(31.toByte()) // SelectionNotify = 31
        bb.put(0.toByte())
        bb.putShort(0) // sequence filled by client.sendEvent
        bb.putInt(time)
        bb.putInt(requestor)
        bb.putInt(selection)
        bb.putInt(target)
        bb.putInt(property)
        return bb.array()
    }

    private fun packInt32ArrayLE(vararg values: Int): ByteArray {
        val bb = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) bb.putInt(v)
        return bb.array()
    }

    private fun updateRootActiveWindowProperty(wid: Int) {
        val root = windows[ROOT_WINDOW_ID] ?: return
        val windowType = atomsByName["WINDOW"] ?: 33
        atomsByName["_NET_ACTIVE_WINDOW"]?.let { atom ->
            root.properties[atom] = XProperty(windowType, 32, packInt32ArrayLE(wid))
        }
    }

    internal fun atomIdForName(name: String): Int? = atomsByName[name]

    internal fun rootWindowForTest(): XWindow? = windows[ROOT_WINDOW_ID]

    internal fun currentWorkArea(): WorkAreaRect {
        val struts = windows.values
            .filter { it.id != ROOT_WINDOW_ID && it.mapped && !it.minimized && (it.strutLeft > 0 || it.strutRight > 0 || it.strutTop > 0 || it.strutBottom > 0) }
            .map { intArrayOf(it.strutLeft, it.strutRight, it.strutTop, it.strutBottom) }
        return computeWorkArea(framebuffer.width, framebuffer.height, struts)
    }

    @Volatile
    private var netNumberOfDesktops: Int = 1

    internal fun recomputeRootWorkArea(notifyRootSubscribers: Boolean = false) {
        val root = windows[ROOT_WINDOW_ID] ?: return
        val cardinalType = atomsByName["CARDINAL"] ?: 6
        val wa = currentWorkArea()
        val count = netNumberOfDesktops.coerceIn(1, 16)
        val packed = IntArray(count * 4)
        for (i in 0 until count) {
            val base = i * 4
            packed[base] = wa.x
            packed[base + 1] = wa.y
            packed[base + 2] = wa.width
            packed[base + 3] = wa.height
        }
        val workAreaAtom = atomsByName["_NET_WORKAREA"]
        workAreaAtom?.let { atom ->
            root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(*packed))
        }
        atomsByName["_GTK_WORKAREAS_D0"]?.let { atom ->
            root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(wa.x, wa.y, wa.width, wa.height))
        }
        if (notifyRootSubscribers && workAreaAtom != null && (root.eventMask and PROPERTY_CHANGE_MASK) != 0) {
            sendEventToSubscribers(root, PROPERTY_CHANGE_MASK, buildPropertyNotifyEvent(root.id, workAreaAtom, deleted = false))
        }
    }

    private fun findTopLevelAncestorFrame(win: XWindow): XWindow? {
        if (win.id == ROOT_WINDOW_ID || win.parentId == ROOT_WINDOW_ID) return null
        var cur = windows[win.parentId]
        var depth = 0
        while (cur != null && cur.id != ROOT_WINDOW_ID && depth < 8) {
            if (cur.parentId == ROOT_WINDOW_ID) return cur
            cur = windows[cur.parentId]
            depth++
        }
        return null
    }

    private fun findShellDescendant(
        win: XWindow,
        desktopOnly: Boolean = false,
        dockOnly: Boolean = false,
        depth: Int = 0,
        visited: MutableSet<Int> = HashSet()
    ): XWindow? {
        if (depth > 4 || !visited.add(win.id)) return null
        for (cid in win.children) {
            val child = windows[cid] ?: continue
            val match = when {
                desktopOnly -> child.isDesktopWindow
                dockOnly -> child.isDockWindow
                else -> child.isDesktopWindow || child.isDockWindow
            }
            if (match) return child
            if (child.children.isNotEmpty()) {
                findShellDescendant(child, desktopOnly = desktopOnly, dockOnly = dockOnly, depth = depth + 1, visited = visited)?.let { return it }
            }
        }
        return null
    }

    internal fun enforceShellWindowGeometryAndStacking(
        win: XWindow,
        prevFbW: Int = 0,
        prevFbH: Int = 0
    ) {
        if (win.id == ROOT_WINDOW_ID) return
        val fbW = framebuffer.width
        val fbH = framebuffer.height
        // CRITICAL: A shell window (xfce4-panel / xfdesktop) reparented inside an xfwm4 wrapper frame
        // MUST stay at (0, 0) relative to its parent frame! Applying screen-edge offsets (e.g. fbH - h)
        // directly to a reparented child double-offsets it to 2*(fbH - h), completely off-screen.
        if (win.parentId != ROOT_WINDOW_ID && (win.isDesktopWindow || win.isDockWindow)) {
            win.x = 0
            win.y = 0
            val topFrame = findTopLevelAncestorFrame(win)
            if (topFrame != null) {
                if (win.isDockWindow && (topFrame.width <= 1 || topFrame.height <= 1) && win.width > 1 && win.height > 1) {
                    topFrame.width = win.width.coerceAtMost(fbW)
                    topFrame.height = win.height.coerceAtMost(fbH)
                }
                enforceShellWindowGeometryAndStacking(topFrame, prevFbW = prevFbW, prevFbH = prevFbH)
            }
            return
        }
        val wrappedDesktopChild = if (!win.isDesktopWindow && win.children.isNotEmpty()) {
            findShellDescendant(win, desktopOnly = true)
        } else null
        val wrappedDockChild = if (!win.isDockWindow && win.children.isNotEmpty()) {
            findShellDescendant(win, dockOnly = true)
        } else null
        val effectiveDesktop = win.isDesktopWindow || wrappedDesktopChild != null
        val effectiveDock = win.isDockWindow || wrappedDockChild != null
        val dockSrc = wrappedDockChild ?: win
        if (effectiveDesktop) {
            win.x = 0
            win.y = 0
            win.width = fbW
            win.height = fbH
            win.isMaximized = false
            wrappedDesktopChild?.let { child ->
                child.x = 0
                child.y = 0
                child.width = fbW
                child.height = fbH
                child.isMaximized = false
            }
            windows[ROOT_WINDOW_ID]?.let { rootWin ->
                reorderParentChildrenByLayer(rootWin)
            }
        } else if (effectiveDock) {
            if (wrappedDockChild != null && (win.width <= 1 || win.height <= 1) && wrappedDockChild.width > 1 && wrappedDockChild.height > 1) {
                win.width = wrappedDockChild.width.coerceAtMost(fbW)
                win.height = wrappedDockChild.height.coerceAtMost(fbH)
            }
            val wasFullWidth = prevFbW > 0 && (win.width >= prevFbW - 8 || dockSrc.width >= prevFbW - 8)
            val wasFullHeight = prevFbH > 0 && (win.height >= prevFbH - 8 || dockSrc.height >= prevFbH - 8)
            val wasAnchoredBottom = prevFbH > 0 && win.y + win.height >= prevFbH - 8
            if ((dockSrc.strutTop > 0 || dockSrc.strutBottom > 0 || wasAnchoredBottom) && wasFullWidth) {
                win.width = fbW
                wrappedDockChild?.width = fbW
            } else if (win.width > fbW) {
                win.width = fbW
                wrappedDockChild?.let { if (it.width > fbW) it.width = fbW }
            }
            if ((dockSrc.strutLeft > 0 || dockSrc.strutRight > 0) && wasFullHeight) {
                win.height = fbH
                wrappedDockChild?.height = fbH
            } else if (win.height > fbH) {
                win.height = fbH
                wrappedDockChild?.let { if (it.height > fbH) it.height = fbH }
            }
            when {
                dockSrc.strutTop > 0 -> {
                    win.y = 0
                    if (win.width >= fbW - 4) win.x = 0
                }
                dockSrc.strutBottom > 0 || wasAnchoredBottom -> {
                    win.y = (fbH - win.height).coerceAtLeast(0)
                    if (win.width >= fbW - 4) win.x = 0
                }
                dockSrc.strutLeft > 0 -> {
                    win.x = 0
                    if (win.height >= fbH - 4) win.y = 0
                }
                dockSrc.strutRight > 0 -> {
                    win.x = (fbW - win.width).coerceAtLeast(0)
                    if (win.height >= fbH - 4) win.y = 0
                }
            }
            win.x = win.x.coerceIn(0, (fbW - win.width).coerceAtLeast(0))
            win.y = win.y.coerceIn(0, (fbH - win.height).coerceAtLeast(0))
            wrappedDockChild?.let { child ->
                child.x = 0
                child.y = 0
                child.width = win.width
                child.height = win.height
            }
            windows[ROOT_WINDOW_ID]?.let { rootWin ->
                reorderParentChildrenByLayer(rootWin)
            }
        }
    }

    internal fun applyWindowProperty(
        win: XWindow,
        propertyAtom: Int,
        typeAtom: Int,
        format: Int,
        finalData: ByteArray,
        byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
    ): Boolean {
        win.properties[propertyAtom] = XProperty(typeAtom, format, finalData)
        val netWmNameAtom = atomsByName["_NET_WM_NAME"] ?: -1
        val netWmTypeAtom = atomsByName["_NET_WM_WINDOW_TYPE"] ?: -1
        val netWmStateAtom = atomsByName["_NET_WM_STATE"] ?: -1
        val netWmStrutAtom = atomsByName["_NET_WM_STRUT"] ?: -1
        val netWmStrutPartialAtom = atomsByName["_NET_WM_STRUT_PARTIAL"] ?: -1
        val motifHintsAtom = atomsByName["_MOTIF_WM_HINTS"] ?: -1
        val supportingWmCheckAtom = atomsByName["_NET_SUPPORTING_WM_CHECK"] ?: -1
        val netNumberOfDesktopsAtom = atomsByName["_NET_NUMBER_OF_DESKTOPS"] ?: -1
        val fullscreenStateAtom = atomsByName["_NET_WM_STATE_FULLSCREEN"] ?: -1
        val belowStateAtom = atomsByName["_NET_WM_STATE_BELOW"] ?: -1
        val aboveStateAtom = atomsByName["_NET_WM_STATE_ABOVE"] ?: -1
        val desktopTypeAtom = atomsByName["_NET_WM_WINDOW_TYPE_DESKTOP"] ?: -1
        val dockTypeAtom = atomsByName["_NET_WM_WINDOW_TYPE_DOCK"] ?: -1
        val splashTypeAtom = atomsByName["_NET_WM_WINDOW_TYPE_SPLASH"] ?: -1
        val dialogTypeAtom = atomsByName["_NET_WM_WINDOW_TYPE_DIALOG"] ?: -1
        val utilityTypeAtom = atomsByName["_NET_WM_WINDOW_TYPE_UTILITY"] ?: -1
        val popupTypeAtoms = listOfNotNull(
            atomsByName["_NET_WM_WINDOW_TYPE_POPUP_MENU"],
            atomsByName["_NET_WM_WINDOW_TYPE_DROPDOWN_MENU"],
            atomsByName["_NET_WM_WINDOW_TYPE_TOOLTIP"],
            atomsByName["_NET_WM_WINDOW_TYPE_COMBO"],
            atomsByName["_NET_WM_WINDOW_TYPE_MENU"]
        )
        var needsRecomposite = false
        when {
            win.id == ROOT_WINDOW_ID && supportingWmCheckAtom > 0 && propertyAtom == supportingWmCheckAtom && finalData.size >= 4 -> {
                val wmWinId = ByteBuffer.wrap(finalData).order(byteOrder).int
                externalWmActive = wmWinId != 0
                onLog("SYSTEM", "[SNAPVM-X11] External WM _NET_SUPPORTING_WM_CHECK=0x${wmWinId.toString(16)} (active=$externalWmActive)")
                needsRecomposite = true
            }
            win.id == ROOT_WINDOW_ID && netNumberOfDesktopsAtom > 0 && propertyAtom == netNumberOfDesktopsAtom && finalData.size >= 4 -> {
                val requested = ByteBuffer.wrap(finalData).order(byteOrder).int.coerceIn(1, 16)
                netNumberOfDesktops = requested
                recomputeRootWorkArea(notifyRootSubscribers = true)
            }
            propertyAtom == 39 || (netWmNameAtom > 0 && propertyAtom == netWmNameAtom) -> {
                val charset = if (typeAtom == 31) Charsets.ISO_8859_1 else Charsets.UTF_8
                val decodedTitle = String(finalData, charset).trimEnd('\u0000').trim()
                if (propertyAtom == netWmNameAtom) {
                    win.netWmName = decodedTitle
                } else {
                    win.wmName = decodedTitle
                }
                win.title = win.netWmName.ifBlank { win.wmName }
                needsRecomposite = true
                publishMappedWindowsSnapshot()
                maybeAutoBypassWineUacDialog(win)
            }
            propertyAtom == 68 && finalData.size >= 4 -> { // WM_TRANSIENT_FOR
                win.transientFor = ByteBuffer.wrap(finalData).order(byteOrder).int
                win.isDialogWindow = win.transientFor != 0
                needsRecomposite = true
            }
            netWmStateAtom > 0 && propertyAtom == netWmStateAtom -> {
                val tbb = ByteBuffer.wrap(finalData).order(byteOrder)
                var fs = false
                var below = false
                var above = false
                while (tbb.remaining() >= 4) {
                    val a = tbb.int
                    if (fullscreenStateAtom > 0 && a == fullscreenStateAtom) fs = true
                    if (belowStateAtom > 0 && a == belowStateAtom) below = true
                    if (aboveStateAtom > 0 && a == aboveStateAtom) above = true
                }
                win.isFullscreen = fs
                win.isBelowLayer = below
                if (above && !win.isDesktopWindow) win.alwaysOnTop = true
                windows[win.parentId]?.let { reorderParentChildrenByLayer(it) }
                needsRecomposite = true
            }
            netWmTypeAtom > 0 && propertyAtom == netWmTypeAtom -> {
                val tbb = ByteBuffer.wrap(finalData).order(byteOrder)
                var isDesktop = false
                var isDock = false
                var isSplash = false
                var isDlg = false
                var isPopup = false
                while (tbb.remaining() >= 4) {
                    val a = tbb.int
                    when {
                        desktopTypeAtom > 0 && a == desktopTypeAtom -> isDesktop = true
                        dockTypeAtom > 0 && a == dockTypeAtom -> isDock = true
                        splashTypeAtom > 0 && a == splashTypeAtom -> isSplash = true
                        (dialogTypeAtom > 0 && a == dialogTypeAtom) || (utilityTypeAtom > 0 && a == utilityTypeAtom) -> isDlg = true
                        popupTypeAtoms.contains(a) -> isPopup = true
                    }
                }
                win.isDesktopWindow = isDesktop
                win.isDockWindow = isDock
                win.isSplashWindow = isSplash
                win.isDialogWindow = isDlg || win.transientFor != 0
                win.isPopupOrMenu = isPopup
                enforceShellWindowGeometryAndStacking(win)
                if (isDock || isDesktop || isSplash) {
                    recomputeRootWorkArea()
                    publishMappedWindowsSnapshot()
                }
                needsRecomposite = true
            }
            (netWmStrutPartialAtom > 0 && propertyAtom == netWmStrutPartialAtom) ||
                (netWmStrutAtom > 0 && propertyAtom == netWmStrutAtom) -> {
                val quad = parseStrutQuad(finalData, byteOrder)
                if (quad != null) {
                    win.strutLeft = quad[0]
                    win.strutRight = quad[1]
                    win.strutTop = quad[2]
                    win.strutBottom = quad[3]
                    enforceShellWindowGeometryAndStacking(win)
                    recomputeRootWorkArea()
                    needsRecomposite = true
                }
            }
            motifHintsAtom > 0 && propertyAtom == motifHintsAtom -> {
                win.hasMotifNoDecorations = parseMotifNoDecorations(finalData, byteOrder)
                needsRecomposite = true
            }
        }
        return needsRecomposite
    }

    internal fun isWineUacDialogTitle(rawTitle: String): Boolean {
        val t = rawTitle.trim()
        if (t.isEmpty()) return false
        return t.equals("Run as", ignoreCase = true) ||
            t.equals("Run as...", ignoreCase = true) ||
            t.equals("User Account Control", ignoreCase = true)
    }

    private fun maybeAutoBypassWineUacDialog(win: XWindow) {
        if (externalWmActive) return
        if (win.id == ROOT_WINDOW_ID || !win.mapped || win.inputOnly) return
        if (win.isDesktopWindow || win.isDockWindow) return
        if (win.width !in 200..760 || win.height !in 110..520) return
        if (!isWineUacDialogTitle(win.title)) return
        if (!autoDismissedUacWindows.add(win.id)) return

        val wid = win.id
        serverScope?.launch {
            delay(280L)
            if (!running.get() || externalWmActive) return@launch
            val current = windows[wid] ?: return@launch
            if (!current.mapped || !isWineUacDialogTitle(current.title)) return@launch
            focusedWindowId = wid
            updateRootActiveWindowProperty(wid)
            sendEventToWindow(current, buildFocusInEvent(wid))
            onLog(
                "SYSTEM",
                "[SNAPVM-X11-UAC] Auto-bypassed Wine '${current.title}' dialog 0x${wid.toString(16)} (${current.width}x${current.height}) as current user"
            )
            injectKeyEvent(0xFF0D, true)
            delay(30L)
            injectKeyEvent(0xFF0D, false)
        }
    }

    internal fun clearWindowProperty(win: XWindow, propAtom: Int): XProperty? {
        val removed = win.properties.remove(propAtom) ?: return null
        val netWmNameAtom = atomsByName["_NET_WM_NAME"] ?: -1
        val netWmTypeAtom = atomsByName["_NET_WM_WINDOW_TYPE"] ?: -1
        val netWmStateAtom = atomsByName["_NET_WM_STATE"] ?: -1
        val netWmStrutAtom = atomsByName["_NET_WM_STRUT"] ?: -1
        val netWmStrutPartialAtom = atomsByName["_NET_WM_STRUT_PARTIAL"] ?: -1
        val motifHintsAtom = atomsByName["_MOTIF_WM_HINTS"] ?: -1
        val supportingWmCheckAtom = atomsByName["_NET_SUPPORTING_WM_CHECK"] ?: -1
        val netNumberOfDesktopsAtom = atomsByName["_NET_NUMBER_OF_DESKTOPS"] ?: -1
        when {
            win.id == ROOT_WINDOW_ID && supportingWmCheckAtom > 0 && propAtom == supportingWmCheckAtom -> {
                externalWmActive = false
            }
            win.id == ROOT_WINDOW_ID && netNumberOfDesktopsAtom > 0 && propAtom == netNumberOfDesktopsAtom -> {
                netNumberOfDesktops = 1
                recomputeRootWorkArea(notifyRootSubscribers = true)
            }
            propAtom == 39 -> {
                win.wmName = ""
                win.title = win.netWmName
                publishMappedWindowsSnapshot()
            }
            netWmNameAtom > 0 && propAtom == netWmNameAtom -> {
                win.netWmName = ""
                win.title = win.wmName
                publishMappedWindowsSnapshot()
            }
            propAtom == 68 -> {
                win.transientFor = 0
                win.isDialogWindow = false
            }
            netWmStateAtom > 0 && propAtom == netWmStateAtom -> {
                win.isFullscreen = false
                win.isBelowLayer = false
            }
            netWmTypeAtom > 0 && propAtom == netWmTypeAtom -> {
                win.isDesktopWindow = false
                win.isDockWindow = false
                win.isSplashWindow = false
                win.isDialogWindow = win.transientFor != 0
                win.isPopupOrMenu = false
                recomputeRootWorkArea()
                publishMappedWindowsSnapshot()
            }
            (netWmStrutAtom > 0 && propAtom == netWmStrutAtom) ||
                (netWmStrutPartialAtom > 0 && propAtom == netWmStrutPartialAtom) -> {
                win.strutLeft = 0
                win.strutRight = 0
                win.strutTop = 0
                win.strutBottom = 0
                recomputeRootWorkArea()
            }
            motifHintsAtom > 0 && propAtom == motifHintsAtom -> {
                win.hasMotifNoDecorations = false
            }
        }
        return removed
    }

    private fun populateRootEwmhProperties(root: XWindow) {
        val atomType = atomsByName["ATOM"] ?: 4
        val cardinalType = atomsByName["CARDINAL"] ?: 6
        val windowType = atomsByName["WINDOW"] ?: 33
        val supportedAtoms = listOf(
            "_NET_WORKAREA",
            "_GTK_WORKAREAS_D0",
            "_NET_DESKTOP_GEOMETRY",
            "_NET_NUMBER_OF_DESKTOPS",
            "_NET_CURRENT_DESKTOP",
            "_NET_ACTIVE_WINDOW",
            "_NET_CLIENT_LIST",
            "_NET_SUPPORTING_WM_CHECK",
            "_NET_WM_NAME",
            "_NET_WM_STRUT",
            "_NET_WM_STRUT_PARTIAL",
            "_NET_WM_STATE",
            "_NET_WM_STATE_FULLSCREEN",
            "_NET_WM_STATE_MAXIMIZED_VERT",
            "_NET_WM_STATE_MAXIMIZED_HORZ",
            "_NET_WM_STATE_ABOVE",
            "_NET_WM_STATE_BELOW",
            "_NET_WM_STATE_SKIP_TASKBAR",
            "_NET_WM_STATE_SKIP_PAGER",
            "_NET_WM_WINDOW_TYPE",
            "_NET_WM_WINDOW_TYPE_NORMAL",
            "_NET_WM_WINDOW_TYPE_DESKTOP",
            "_NET_WM_WINDOW_TYPE_DOCK",
            "_NET_WM_WINDOW_TYPE_SPLASH",
            "_NET_WM_WINDOW_TYPE_DIALOG",
            "_NET_WM_WINDOW_TYPE_UTILITY",
            "_NET_WM_WINDOW_TYPE_POPUP_MENU",
            "_NET_WM_WINDOW_TYPE_DROPDOWN_MENU",
            "_NET_WM_WINDOW_TYPE_TOOLTIP",
            "_NET_WM_WINDOW_TYPE_COMBO",
            "_NET_WM_WINDOW_TYPE_MENU",
            "_MOTIF_WM_HINTS"
        ).mapNotNull { atomsByName[it] }.toIntArray()
        atomsByName["_NET_SUPPORTED"]?.let { atom ->
            root.properties[atom] = XProperty(atomType, 32, packInt32ArrayLE(*supportedAtoms))
        }
        atomsByName["_NET_WORKAREA"]?.let { atom ->
            root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(0, 0, framebuffer.width, framebuffer.height))
        }
        atomsByName["_GTK_WORKAREAS_D0"]?.let { atom ->
            root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(0, 0, framebuffer.width, framebuffer.height))
        }
        atomsByName["_NET_DESKTOP_GEOMETRY"]?.let { atom ->
            root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(framebuffer.width, framebuffer.height))
        }
        atomsByName["_NET_NUMBER_OF_DESKTOPS"]?.let { atom ->
            root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(1))
        }
        atomsByName["_NET_CURRENT_DESKTOP"]?.let { atom ->
            root.properties[atom] = XProperty(cardinalType, 32, packInt32ArrayLE(0))
        }
        atomsByName["_NET_ACTIVE_WINDOW"]?.let { atom ->
            root.properties[atom] = XProperty(windowType, 32, packInt32ArrayLE(ROOT_WINDOW_ID))
        }
        atomsByName["_NET_CLIENT_LIST"]?.let { atom ->
            root.properties[atom] = XProperty(windowType, 32, ByteArray(0))
        }
        // Leave _NET_SUPPORTING_WM_CHECK unset on root until an external WM (e.g. xfwm4/openbox/marco) claims it
        val utf8Type = atomsByName["UTF8_STRING"] ?: 31
        atomsByName["_NET_WM_NAME"]?.let { atom ->
            root.properties[atom] = XProperty(utf8Type, 8, "SnapVM-XServer".toByteArray(Charsets.UTF_8))
        }
    }

    private fun vncMaskToX11State(vncMask: Int): Int {
        var s = keyModifierMask
        if ((vncMask and 1) != 0) s = s or (1 shl 8) // Button1Mask
        if ((vncMask and 2) != 0) s = s or (1 shl 9) // Button2Mask
        if ((vncMask and 4) != 0) s = s or (1 shl 10) // Button3Mask
        return s
    }

    internal fun keySymToModifierMaskBit(keySym: Int): Int = when (keySym) {
        0xFFE1, 0xFFE2 -> 0x01 // Shift_L, Shift_R -> ShiftMask
        0xFFE3, 0xFFE4 -> 0x04 // Control_L, Control_R -> ControlMask
        0xFFE9, 0xFFEA -> 0x08 // Alt_L, Alt_R -> Mod1Mask
        0xFFEB, 0xFFEC -> 0x40 // Super_L, Super_R -> Mod4Mask
        0xFE03 -> 0x80         // ISO_Level3_Shift (AltGr) -> Mod5Mask
        else -> 0
    }

    internal fun shiftedKeySymForUsLayout(baseSym: Int): Int = when (baseSym) {
        in 'a'.code..'z'.code -> baseSym - 32
        '1'.code -> '!'.code
        '2'.code -> '@'.code
        '3'.code -> '#'.code
        '4'.code -> '$'.code
        '5'.code -> '%'.code
        '6'.code -> '^'.code
        '7'.code -> '&'.code
        '8'.code -> '*'.code
        '9'.code -> '('.code
        '0'.code -> ')'.code
        '-'.code -> '_'.code
        '='.code -> '+'.code
        '['.code -> '{'.code
        ']'.code -> '}'.code
        '\\'.code -> '|'.code
        ';'.code -> ':'.code
        '\''.code -> '"'.code
        ','.code -> '<'.code
        '.'.code -> '>'.code
        '/'.code -> '?'.code
        '`'.code -> '~'.code
        else -> baseSym
    }

    internal fun keySymToX11Keycode(keySym: Int): Int = when (keySym) {
        0xFF1B -> 9   // Escape
        0xFF08 -> 22  // BackSpace
        0xFF09 -> 23  // Tab
        0xFF0D -> 36  // Return
        0xFFE3 -> 37  // Control_L
        0xFFE1 -> 50  // Shift_L
        0xFFE2 -> 62  // Shift_R
        0xFFE9 -> 64  // Alt_L
        0x0020 -> 65  // Space
        0xFFE5 -> 66  // Caps_Lock
        0xFFBE -> 67  // F1
        0xFFBF -> 68  // F2
        0xFFC0 -> 69  // F3
        0xFFC1 -> 70  // F4
        0xFFC2 -> 71  // F5
        0xFFC3 -> 72  // F6
        0xFFC4 -> 73  // F7
        0xFFC5 -> 74  // F8
        0xFFC6 -> 75  // F9
        0xFFC7 -> 76  // F10
        0xFF7F -> 77  // Num_Lock
        0xFF14 -> 78  // Scroll_Lock
        0xFE03 -> 92  // ISO_Level3_Shift (AltGr)
        0xFFC8 -> 95  // F11
        0xFFC9 -> 96  // F12
        0xFFE4 -> 105 // Control_R
        0xFF61 -> 107 // Print / Sys_Req
        0xFFEA -> 108 // Alt_R
        0xFF50 -> 110 // Home
        0xFF52 -> 111 // Up
        0xFF55 -> 112 // Page_Up
        0xFF51 -> 113 // Left
        0xFF53 -> 114 // Right
        0xFF57 -> 115 // End
        0xFF54 -> 116 // Down
        0xFF56 -> 117 // Page_Down
        0xFF63 -> 118 // Insert
        0xFFFF -> 119 // Delete
        0xFF13, 0xFF6B -> 127 // Pause / Break
        0xFFEB -> 133 // Super_L
        0xFFEC -> 134 // Super_R
        0xFF67 -> 135 // Menu
        else -> if (keySym in 0x21..0x7E) (140 + (keySym - 0x21)).coerceIn(140, 233) else 0
    }

    internal fun x11KeycodeToKeySym(keycode: Int): Int = when (keycode) {
        9 -> 0xFF1B   // Escape
        22 -> 0xFF08  // BackSpace
        23 -> 0xFF09  // Tab
        36 -> 0xFF0D  // Return
        37 -> 0xFFE3  // Control_L
        50 -> 0xFFE1  // Shift_L
        62 -> 0xFFE2  // Shift_R
        64 -> 0xFFE9  // Alt_L
        65 -> 0x0020  // Space
        66 -> 0xFFE5  // Caps_Lock
        67 -> 0xFFBE  // F1
        68 -> 0xFFBF  // F2
        69 -> 0xFFC0  // F3
        70 -> 0xFFC1  // F4
        71 -> 0xFFC2  // F5
        72 -> 0xFFC3  // F6
        73 -> 0xFFC4  // F7
        74 -> 0xFFC5  // F8
        75 -> 0xFFC6  // F9
        76 -> 0xFFC7  // F10
        77 -> 0xFF7F  // Num_Lock
        78 -> 0xFF14  // Scroll_Lock
        92 -> 0xFE03  // ISO_Level3_Shift (AltGr)
        95 -> 0xFFC8  // F11
        96 -> 0xFFC9  // F12
        105 -> 0xFFE4 // Control_R
        107 -> 0xFF61 // Print / Sys_Req
        108 -> 0xFFEA // Alt_R
        110 -> 0xFF50 // Home
        111 -> 0xFF52 // Up
        112 -> 0xFF55 // Page_Up
        113 -> 0xFF51 // Left
        114 -> 0xFF53 // Right
        115 -> 0xFF57 // End
        116 -> 0xFF54 // Down
        117 -> 0xFF56 // Page_Down
        118 -> 0xFF63 // Insert
        119 -> 0xFFFF // Delete
        127 -> 0xFF13 // Pause
        133 -> 0xFFEB // Super_L
        134 -> 0xFFEC // Super_R
        135 -> 0xFF67 // Menu
        else -> if (keycode in 140..233) (0x21 + (keycode - 140)) else 0
    }

    private fun readU16(dis: DataInputStream, order: ByteOrder): Int {
        val b0 = dis.readUnsignedByte()
        val b1 = dis.readUnsignedByte()
        return if (order == ByteOrder.LITTLE_ENDIAN) (b1 shl 8) or b0 else (b0 shl 8) or b1
    }

    private fun readI32(dis: DataInputStream, order: ByteOrder): Int {
        val b0 = dis.readUnsignedByte()
        val b1 = dis.readUnsignedByte()
        val b2 = dis.readUnsignedByte()
        val b3 = dis.readUnsignedByte()
        return if (order == ByteOrder.LITTLE_ENDIAN) {
            (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    private fun skipFully(dis: DataInputStream, n: Int) {
        var rem = n
        while (rem > 0) {
            val skipped = dis.skip(rem.toLong()).toInt()
            if (skipped <= 0) {
                if (dis.read() < 0) break
                rem--
            } else {
                rem -= skipped
            }
        }
    }

    private fun pad4(len: Int): Int = (4 - (len and 3)) and 3

    class X11ClientSession(
        val clientId: Int,
        val input: InputStream,
        private val output: OutputStream,
        private val closeAction: () -> Unit,
        val transportLabel: String = "TCP",
        val supportsMitShm: Boolean = false,
        val localSocket: LocalSocket? = null
    ) {
        var byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN
        @Volatile var xidSlot: Int = 0
        @Volatile var resourceIdBase: Int = 0
        @Volatile var resourceIdMask: Int = 0x001FFFFF
        val closed = AtomicBoolean(false)
        private val seqCounter = AtomicInteger(0)
        private val writeLock = Any()
        private var lastWrittenSeq: Int = 0
        private val recentOps = ArrayDeque<String>(24)
        private val recentReplies = ArrayDeque<String>(12)
        private var putImagePixels: IntArray = IntArray(0)

        fun acquirePutImageBuffer(size: Int): IntArray {
            if (putImagePixels.size < size) {
                putImagePixels = IntArray(size)
            }
            return putImagePixels
        }

        fun nextSequence(): Int = seqCounter.incrementAndGet()
        fun lastSequence(): Int = seqCounter.get()

        fun recordOp(opcode: Int, bodyLen: Int) {
            synchronized(recentOps) {
                if (recentOps.size >= 20) recentOps.removeFirst()
                recentOps.addLast("op$opcode(${bodyLen}B)")
            }
        }

        fun annotateLastOp(label: String) {
            synchronized(recentOps) {
                if (recentOps.isNotEmpty()) {
                    recentOps.removeLast()
                    recentOps.addLast(label)
                }
            }
        }

        fun recordReply(opcode: Int, seq: Int, replyLenWords: Int, bytesWritten: Int) {
            synchronized(recentReplies) {
                if (recentReplies.size >= 8) recentReplies.removeFirst()
                recentReplies.addLast("op$opcode(seq=$seq,len=${replyLenWords}w,${bytesWritten}B)")
            }
        }

        fun snapshotRecentOps(): String = synchronized(recentOps) {
            recentOps.joinToString(",")
        }

        fun snapshotRecentReplies(limit: Int = 5): String = synchronized(recentReplies) {
            recentReplies.takeLast(limit).joinToString(",")
        }

        fun send(bytes: ByteArray) {
            if (closed.get()) return
            synchronized(writeLock) {
                try {
                    output.write(bytes)
                    output.flush()
                } catch (_: IOException) {
                    close()
                }
            }
        }

        fun sendWithOptionalFd(bytes: ByteArray, fd: FileDescriptor?) {
            if (closed.get()) return
            synchronized(writeLock) {
                try {
                    if (fd != null) {
                        runCatching { localSocket?.setFileDescriptorsForSend(arrayOf(fd)) }
                    }
                    output.write(bytes)
                    output.flush()
                } catch (_: IOException) {
                    close()
                } finally {
                    if (fd != null) {
                        runCatching { localSocket?.setFileDescriptorsForSend(null) }
                    }
                }
            }
        }

        private fun stampSeqBytes(buf: ByteArray, seq: Int) {
            val s = seq and 0xFFFF
            if (byteOrder == ByteOrder.LITTLE_ENDIAN) {
                buf[2] = (s and 0xFF).toByte()
                buf[3] = ((s ushr 8) and 0xFF).toByte()
            } else {
                buf[2] = ((s ushr 8) and 0xFF).toByte()
                buf[3] = (s and 0xFF).toByte()
            }
        }

        private fun advanceLastWrittenSeqLocked(candidate: Int): Int {
            // Keep X11 event/reply sequence order strictly monotonic on the wire
            // (prevents xcb_xlib_threads_sequence_lost aborts across concurrent Wine/Box64 threads).
            if (candidate - lastWrittenSeq > 0) {
                lastWrittenSeq = candidate
            }
            return lastWrittenSeq
        }

        fun sendSequencedPacket(seq: Int, bytes: ByteArray, fd: FileDescriptor? = null) {
            if (closed.get()) return
            synchronized(writeLock) {
                try {
                    advanceLastWrittenSeqLocked(seq)
                    if (fd != null) {
                        runCatching { localSocket?.setFileDescriptorsForSend(arrayOf(fd)) }
                    }
                    output.write(bytes)
                    output.flush()
                } catch (_: IOException) {
                    close()
                } finally {
                    if (fd != null) {
                        runCatching { localSocket?.setFileDescriptorsForSend(null) }
                    }
                }
            }
        }

        fun sendEvent(event32: ByteArray) {
            if (closed.get() || event32.size < 32) return
            val copy = event32.copyOf(32)
            synchronized(writeLock) {
                if (closed.get()) return
                val seq = advanceLastWrittenSeqLocked(seqCounter.get())
                stampSeqBytes(copy, seq)
                try {
                    output.write(copy)
                    output.flush()
                } catch (_: IOException) {
                    close()
                }
            }
        }

        fun sendGenericEvent(eventBytes: ByteArray) {
            if (closed.get() || eventBytes.size < 32) return
            val copy = eventBytes.copyOf()
            synchronized(writeLock) {
                if (closed.get()) return
                val seq = advanceLastWrittenSeqLocked(seqCounter.get())
                stampSeqBytes(copy, seq)
                try {
                    output.write(copy)
                    output.flush()
                } catch (_: IOException) {
                    close()
                }
            }
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { closeAction() }
            }
        }
    }

    companion object {
        const val ROOT_WINDOW_ID = 0x00000040
        const val RR_CRTC_ID = 0x00000041
        const val RR_OUTPUT_ID = 0x00000042
        const val RR_MODE_ID = 0x00000043
        const val RR_CONFIG_TIMESTAMP = 1000
        const val TRUE_COLOR_VISUAL_ID = 0x00000021
        const val ARGB_VISUAL_ID = 0x00000022
        const val DEFAULT_COLORMAP_ID = 0x00000020
        const val BIG_REQUESTS_OPCODE = 133
        const val XC_MISC_OPCODE = 134
        const val XINERAMA_OPCODE = 135
        const val RANDR_OPCODE = 136
        const val RANDR_EVENT_BASE = 89
        const val RANDR_ERROR_BASE = 147
        const val XFIXES_OPCODE = 137
        const val XFIXES_EVENT_BASE = 91
        const val XFIXES_ERROR_BASE = 152
        const val SYNC_OPCODE = 138
        const val SYNC_EVENT_BASE = 93
        const val SYNC_ERROR_BASE = 157
        const val XI_OPCODE = 139
        const val XI_EVENT_BASE = 95
        const val XI_ERROR_BASE = 160
        const val RENDER_OPCODE = 140
        const val RENDER_EVENT_BASE = 97
        const val RENDER_ERROR_BASE = 165
        const val SHM_OPCODE = 141
        const val SHM_EVENT_BASE = 99
        const val SHM_ERROR_BASE = 172
        const val SHAPE_OPCODE = 142
        const val SHAPE_EVENT_BASE = 100
        const val SHAPE_ERROR_BASE = 175
        const val XRES_OPCODE = 143
        const val XRES_EVENT_BASE = 101
        const val XRES_ERROR_BASE = 176
        const val XKB_OPCODE = 144
        const val XKB_EVENT_BASE = 102
        const val XKB_ERROR_BASE = 177
        const val DPMS_OPCODE = 145
        const val DPMS_EVENT_BASE = 103
        const val DPMS_ERROR_BASE = 178
        val XKB_REAL_MOD_BINDINGS: List<Pair<Int, Int>> = listOf(
            37 to 0x04,  // Control_L -> ControlMask
            50 to 0x01,  // Shift_L -> ShiftMask
            62 to 0x01,  // Shift_R -> ShiftMask
            64 to 0x08,  // Alt_L -> Mod1Mask
            66 to 0x02,  // Caps_Lock -> LockMask
            105 to 0x04, // Control_R -> ControlMask
            108 to 0x08, // Alt_R -> Mod1Mask
            133 to 0x40  // Super_L -> Mod4Mask
        )
        const val X11_BUTTON_PRESS_MASK = 1 shl 2
        const val X11_BUTTON_RELEASE_MASK = 1 shl 3
        const val X11_ENTER_WINDOW_MASK = 1 shl 4
        const val X11_LEAVE_WINDOW_MASK = 1 shl 5
        const val X11_POINTER_MOTION_MASK = 1 shl 6
        const val X11_BUTTON1_MOTION_MASK = 1 shl 8
        const val X11_BUTTON2_MOTION_MASK = 1 shl 9
        const val X11_BUTTON3_MOTION_MASK = 1 shl 10
        const val X11_BUTTON_MOTION_MASK = 1 shl 13
        const val EXPOSURE_MASK = 1 shl 15
        const val VISIBILITY_CHANGE_MASK = 1 shl 16
        const val STRUCTURE_NOTIFY_MASK = 1 shl 17
        const val SUBSTRUCTURE_NOTIFY_MASK = 1 shl 19
        const val SUBSTRUCTURE_REDIRECT_MASK = 1 shl 20
        const val PROPERTY_CHANGE_MASK = 1 shl 22
        const val RANDR_ADVERTISED_MAJOR = 1
        const val RANDR_ADVERTISED_MINOR = 5
        const val XI2_ADVERTISED_MAJOR = 2
        const val XI2_ADVERTISED_MINOR = 2

        val SUPPORTED_EXTENSIONS: List<String> = listOf(
            "BIG-REQUESTS", "XC-MISC", "XINERAMA", "RANDR", "XFIXES", "SYNC", "XInputExtension", "RENDER", "SHAPE", "X-Resource", "DPMS"
        )

        fun hasXInput2Support(extensions: List<String> = SUPPORTED_EXTENSIONS): Boolean =
            extensions.any { it.equals("XInputExtension", ignoreCase = true) }

        fun isRandrVersionAtLeast(major: Int, minor: Int, reqMajor: Int = 1, reqMinor: Int = 5): Boolean =
            major > reqMajor || (major == reqMajor && minor >= reqMinor)

        fun chooseDialogUiBackend(xi2Available: Boolean, hasZenity: Boolean): String =
            if (xi2Available && hasZenity) "zenity" else "cli"

        fun resolveAdaptiveFrameIntervalNs(
            state: SnapVmAdaptiveGovernor.GovernorState = SnapVmAdaptiveGovernor.currentDecision.value.state,
            fpsCapOverride: Int = 0
        ): Long {
            val baseNs = when (state) {
                SnapVmAdaptiveGovernor.GovernorState.BURST -> 8_333_333L          // ~120 Hz snappy burst
                SnapVmAdaptiveGovernor.GovernorState.BALANCED -> 12_500_000L      // ~80 Hz fluid interactive
                SnapVmAdaptiveGovernor.GovernorState.THERMAL_SHIELD -> 33_333_333L // 30 Hz thermal cool
                SnapVmAdaptiveGovernor.GovernorState.ECO_IDLE -> 50_000_000L      // 20 Hz idle battery save
            }
            if (fpsCapOverride in 15..240) {
                val capNs = (1_000_000_000L / fpsCapOverride.toLong()).coerceIn(4_166_666L, 66_666_666L)
                return maxOf(baseNs, capNs)
            }
            return baseNs
        }

        fun computeFrameTimeMs(fps: Float, nowNs: Long, prevFrameNs: Long): Float = when {
            fps > 0.1f -> (1000f / fps).coerceIn(0.1f, 999f)
            prevFrameNs > 0L && nowNs > prevFrameNs -> ((nowNs - prevFrameNs) / 1_000_000f).coerceIn(0.1f, 999f)
            else -> 0f
        }

        data class WorkAreaRect(val x: Int, val y: Int, val width: Int, val height: Int)

        /**
         * Aggregates `_NET_WM_STRUT` / `_NET_WM_STRUT_PARTIAL` quads `[left, right, top, bottom]`
         * across mapped docks/panels to compute the usable root `_NET_WORKAREA`.
         */
        fun computeWorkArea(screenWidth: Int, screenHeight: Int, struts: List<IntArray>): WorkAreaRect {
            val safeW = screenWidth.coerceAtLeast(1)
            val safeH = screenHeight.coerceAtLeast(1)
            var left = 0
            var right = 0
            var top = 0
            var bottom = 0
            for (q in struts) {
                if (q.size < 4) continue
                left = maxOf(left, q[0].coerceIn(0, safeW / 3))
                right = maxOf(right, q[1].coerceIn(0, safeW / 3))
                top = maxOf(top, q[2].coerceIn(0, safeH / 3))
                bottom = maxOf(bottom, q[3].coerceIn(0, safeH / 3))
            }
            return WorkAreaRect(
                x = left,
                y = top,
                width = (safeW - left - right).coerceAtLeast(1),
                height = (safeH - top - bottom).coerceAtLeast(1)
            )
        }

        /** Parses the leading `[left, right, top, bottom]` CARD32s from `_NET_WM_STRUT` or `_NET_WM_STRUT_PARTIAL`. */
        fun parseStrutQuad(data: ByteArray, byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN): IntArray? {
            if (data.size < 16) return null
            val bb = ByteBuffer.wrap(data).order(byteOrder)
            return intArrayOf(
                bb.int.coerceAtLeast(0),
                bb.int.coerceAtLeast(0),
                bb.int.coerceAtLeast(0),
                bb.int.coerceAtLeast(0)
            )
        }

        /** Returns true when `_MOTIF_WM_HINTS` specifies `MWM_HINTS_DECORATIONS` (bit 1) with `decorations == 0`. */
        fun parseMotifNoDecorations(data: ByteArray, byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN): Boolean {
            if (data.size < 12) return false
            val bb = ByteBuffer.wrap(data).order(byteOrder)
            val flags = bb.int
            bb.int // functions
            val decorations = bb.int
            return (flags and 0x2) != 0 && decorations == 0
        }

        /** Z-order layer: 0 = desktop/below, 1 = normal, 2 = dock, 3 = always-on-top. */
        fun resolveWindowLayer(win: XWindow): Int = when {
            win.isDesktopWindow || win.isBelowLayer -> 0
            win.alwaysOnTop -> 3
            win.isDockWindow -> 2
            else -> 1
        }

        /** True when a window must stay frameless / unmanaged by window snapping & maximize. */
        fun isFramelessOrShellWindow(win: XWindow): Boolean =
            win.overrideRedirect ||
                win.isDesktopWindow ||
                win.isDockWindow ||
                win.isSplashWindow ||
                win.isPopupOrMenu ||
                win.hasMotifNoDecorations

        const val SNAPVM_TITLEBAR_HEIGHT = 28
        const val SNAPVM_CAPTION_BTN_WIDTH = 34

        /**
         * Returns true when [title] identifies the Wine virtual desktop shell container
         * (e.g. "SnapVM - Wine desktop") that should be hidden from the taskbar app-tab strip
         * and excluded from floating dialog titlebar decorations.
         */
        fun isDesktopShellWindowTitle(title: String): Boolean {
            val normalized = title.trim().lowercase(java.util.Locale.ROOT)
            if (normalized.isEmpty()) return false
            return normalized == "snapvm - wine desktop" ||
                normalized == "wine desktop" ||
                normalized.endsWith(" - wine desktop") ||
                normalized.endsWith("- wine desktop")
        }

        /**
         * Locates an extracted x86_64 glibc sysroot (containing `lib64/ld-linux-x86-64.so.2` or
         * `lib/x86_64-linux-gnu/libc.so.6`) used by Winlator-method Wine launches (`qemu-x86_64 -L <sysroot>`).
         */
        fun findGlibcSysroot(filesDir: File): File? {
            val candidates = listOf(
                File(filesDir, "winlator_sysroot_amd64"),
                File(filesDir, "rootfs/ubuntu_amd64"),
                File(filesDir, "wine_rootfs")
            )
            return candidates.firstOrNull { dir ->
                dir.isDirectory && (
                    File(dir, "lib64/ld-linux-x86-64.so.2").exists() ||
                        File(dir, "usr/lib64/ld-linux-x86-64.so.2").exists() ||
                        File(dir, "lib/x86_64-linux-gnu/ld-linux-x86-64.so.2").exists() ||
                        File(dir, "usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2").exists() ||
                        File(dir, "lib/x86_64-linux-gnu/libc.so.6").exists() ||
                        File(dir, "usr/lib/x86_64-linux-gnu/libc.so.6").exists()
                    )
            }
        }

        /**
         * Safely cleans up stale filesystem X11 Unix socket files (`.X11-unix/X<n>`) and X lock files
         * (`.X<n>-lock`) before X11 startup or on `Address already in use` retries, and ensures
         * `.X11-unix` exists inside app-owned tmp directories.
         */
        @JvmStatic
        fun cleanupStaleX11SocketsAndLocks(
            displayNumber: Int = 0,
            tmpDirs: List<File> = emptyList()
        ): List<String> {
            val removed = mutableListOf<String>()
            val candidateBases = (tmpDirs + File("/tmp")).distinctBy { dir ->
                runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            }
            for (baseDir in candidateBases) {
                val lockFile = File(baseDir, ".X$displayNumber-lock")
                val lockPath = lockFile.toPath()
                if (runCatching { lockFile.exists() || java.nio.file.Files.isSymbolicLink(lockPath) }.getOrDefault(false)) {
                    if (runCatching { java.nio.file.Files.deleteIfExists(lockPath) }.getOrDefault(false)) {
                        removed += lockFile.absolutePath
                    }
                }
                val x11Dir = File(baseDir, ".X11-unix")
                val x11SocketFile = File(x11Dir, "X$displayNumber")
                val sockPath = x11SocketFile.toPath()
                if (runCatching { x11SocketFile.exists() || java.nio.file.Files.isSymbolicLink(sockPath) }.getOrDefault(false)) {
                    if (runCatching { java.nio.file.Files.deleteIfExists(sockPath) }.getOrDefault(false)) {
                        removed += x11SocketFile.absolutePath
                    }
                }
                if (tmpDirs.any { it.absolutePath == baseDir.absolutePath }) {
                    runCatching {
                        x11Dir.mkdirs()
                        x11Dir.setReadable(true, false)
                        x11Dir.setWritable(true, false)
                        x11Dir.setExecutable(true, false)
                    }
                }
            }
            return removed
        }
    }

    data class X11TransportReadiness(
        val running: Boolean,
        val displayNumber: Int,
        val tcpListening: Boolean,
        val abstractUnixListening: Boolean,
        val filesystemUnixListening: Boolean,
        val filesystemUnixSocketPath: String?,
        val mitShmReady: Boolean,
        val syncExtensionSupported: Boolean = true,
        val shapeExtensionSupported: Boolean = true,
        val dpmsExtensionSupported: Boolean = true,
        val randrExtensionSupported: Boolean = true,
        val preferredDisplayEnv: String = ":$displayNumber"
    )
}
