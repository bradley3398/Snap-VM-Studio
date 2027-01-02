package com.ruralerides.snapvm.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.ruralerides.snapvm.engine.HardwarePointerCaptureController
import com.ruralerides.snapvm.engine.SnapQgeDisplayClient
import com.ruralerides.snapvm.engine.TouchInputCalibration
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.viewmodel.CursorInputMode
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * SDL2-style Hardware-Accelerated Android `SurfaceView` display surface.
 *
 * Blits incoming QEMU framebuffer bitmaps straight onto SurfaceFlinger via `lockHardwareCanvas()`
 * on the background render callback — completely bypassing Jetpack Compose's main-thread layout &
 * recomposition loop for maximum frame rate (60–120 Hz) and lowest input latency.
 */
class NativeDisplaySurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {

    private val drawLock = Any()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val bgPaint = Paint().apply { color = Color.BLACK }
    private val ringOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 0, 0, 0)
        style = Paint.Style.STROKE
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val srcRect = Rect()
    private val dstRect = Rect()
    private val cursorArrowPath = android.graphics.Path()
    private var lastCursorArrowDensity: Float = -1f
    private var lastCursorArrowX: Float = Float.NaN
    private var lastCursorArrowY: Float = Float.NaN

    @Volatile
    private var surfaceReady: Boolean = false

    @Volatile
    private var latestBitmap: Bitmap? = null

    @Volatile
    private var scalingMode: ResolutionScalingMode = ResolutionScalingMode.FIT_ASPECT

    @Volatile
    private var cursorMode: CursorInputMode = CursorInputMode.DIRECT_TOUCH

    @Volatile
    private var trackpadX: Float = 0f

    @Volatile
    private var trackpadY: Float = 0f

    @Volatile
    private var trackpadDragging: Boolean = false

    @Volatile
    private var activeButtonMask: Int = 0

    @Volatile
    private var targetRefreshHz: Int = 60

    @Volatile
    private var renderScale: Float = 1.0f

    @Volatile
    private var layoutWidth: Int = 0

    @Volatile
    private var layoutHeight: Int = 0

    @Volatile
    private var zoomScale: Float = 1.0f

    @Volatile
    private var panOffsetX: Float = 0f

    @Volatile
    private var panOffsetY: Float = 0f

    @Volatile
    private var showPrecisionCrosshair: Boolean = false

    @Volatile
    private var h264HardwareDecodeActive: Boolean = false

    @Volatile
    private var h264VideoWidth: Int = 1280

    @Volatile
    private var h264VideoHeight: Int = 720

    @Volatile
    private var lastRenderedFbW: Int = 0

    @Volatile
    private var lastRenderedFbH: Int = 0

    @Volatile
    private var lastRenderedConfig: Bitmap.Config? = null

    @Volatile
    private var lastSurfaceW: Int = 0

    @Volatile
    private var lastSurfaceH: Int = 0

    private var attachedClient: VncClient? = null
    private var attachedXServer: WinlatorXServer? = null
    private var attachedH264Bridge: com.ruralerides.snapvm.engine.HardwareH264DisplayBridge? = null
    @Volatile
    private var attachedQgeClient: SnapQgeDisplayClient? = null
    @Volatile
    private var qgeChoreographerRunning: Boolean = false
    @Volatile
    private var lastQgePresentNs: Long = 0L
    @Volatile
    private var lastQgeFbW: Int = 0
    @Volatile
    private var lastQgeFbH: Int = 0
    @Volatile
    private var qgeForceRedraw: Boolean = true
    @Volatile
    private var qgeSurfaceBoundForAhb: Boolean = false
    @Volatile
    private var qgeBoundSurface: Surface? = null
    @Volatile
    private var qgeBoundSurfaceW: Int = 0
    @Volatile
    private var qgeBoundSurfaceH: Int = 0
    @Volatile
    private var surfaceUsedFor2dCanvas: Surface? = null
    private val qgeResumeGate = QgeSurfaceResumeGate()
    @Volatile
    private var qgeLastCopiedSeq: Int = 0
    private var qgeShmBitmap: Bitmap? = null
    private val qgeShmRenderScheduled = AtomicBoolean(false)
    @Volatile
    var onFramebufferSizeChanged: ((Int, Int) -> Unit)? = null
    private val renderScheduled = AtomicBoolean(false)
    @Volatile
    private var renderReleased = false
    private val executorLock = Any()
    @Volatile
    private var renderExecutor: ExecutorService = createRenderExecutor()

    private fun bindSurfaceForQgeAhbIfNeeded(qge: SnapQgeDisplayClient, fbW: Int, fbH: Int): Boolean {
        val activeSurface = holder.surface?.takeIf { it.isValid } ?: return false
        if (qgeSurfaceBoundForAhb && qgeBoundSurface === activeSurface) {
            return true
        }
        // Only clear parent Surface if a prior 2D canvas blit drew onto this exact Surface instance;
        // a brand-new Surface arriving on surfaceCreated() stays untouched by lockHardwareCanvas().
        if (surfaceUsedFor2dCanvas === activeSurface) {
            synchronized(drawLock) {
                if (surfaceReady && !qgeSurfaceBoundForAhb && surfaceUsedFor2dCanvas === activeSurface) {
                    clearSurfaceToBlackLocked()
                }
                surfaceUsedFor2dCanvas = null
            }
        }
        val ok = qge.bindSurface(activeSurface, fbW.coerceAtLeast(1), fbH.coerceAtLeast(1))
        qgeSurfaceBoundForAhb = ok
        qgeBoundSurface = if (ok) activeSurface else null
        return ok
    }

    private fun unbindQgeAhbSurfaceIfBound(qge: SnapQgeDisplayClient, forceUnbind: Boolean = false) {
        if (forceUnbind || qgeSurfaceBoundForAhb || qgeBoundSurface != null) {
            qge.bindSurface(null, 1, 1)
        }
        qgeSurfaceBoundForAhb = false
        qgeBoundSurface = null
        qgeBoundSurfaceW = 0
        qgeBoundSurfaceH = 0
    }

    private val qgeFrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!qgeChoreographerRunning || renderReleased) return
            val qge = attachedQgeClient
            if (qge == null) {
                qgeChoreographerRunning = false
                return
            }
            val minIntervalNs = (1_000_000_000L / targetRefreshHz.coerceIn(30, 240).toLong())
            if (surfaceReady && qge.isConnected) {
                val qgeState = qge.state.value
                val fbW = qgeState.fbWidth
                val fbH = qgeState.fbHeight
                if (fbW > 0 && fbH > 0 && (fbW != lastQgeFbW || fbH != lastQgeFbH)) {
                    lastQgeFbW = fbW
                    lastQgeFbH = fbH
                    qgeForceRedraw = true
                    onFramebufferSizeChanged?.invoke(fbW, fbH)
                }
                if (!qgeState.isZeroCopyAhb) {
                    // 2D-memfd path: keep CPU copy pacing gated to targetRefreshHz
                    if ((frameTimeNanos - lastQgePresentNs) >= (minIntervalNs * 75L / 100L)) {
                        if (qgeSurfaceBoundForAhb || qgeBoundSurface != null) {
                            unbindQgeAhbSurfaceIfBound(qge)
                            qgeForceRedraw = true
                        }
                        if (fbW > 0 && fbH > 0 && qgeState.frameSeq > 0 &&
                            (qgeForceRedraw || qgeState.frameSeq != qgeLastCopiedSeq)
                        ) {
                            if (requestQgeShmRender(qge)) {
                                lastQgePresentNs = frameTimeNanos
                            }
                        }
                    }
                } else {
                    // True 3D-AHB path: commit every newly arrived AHB frame and cursor update
                    // immediately on every Choreographer VSync (zero 75% cadence skipping, full 120 Hz cursor).
                    if (!bindSurfaceForQgeAhbIfNeeded(qge, fbW, fbH)) {
                        if (qgeChoreographerRunning && !renderReleased) {
                            runCatching { Choreographer.getInstance().postFrameCallback(this) }
                        }
                        return
                    }
                    val vp = computeNormalizedAhbViewportRect(
                        layoutWidth = layoutWidth.takeIf { it > 0 } ?: width,
                        layoutHeight = layoutHeight.takeIf { it > 0 } ?: height,
                        surfaceWidth = lastSurfaceW,
                        surfaceHeight = lastSurfaceH,
                        fbWidth = fbW,
                        fbHeight = fbH,
                        scalingMode = scalingMode,
                        zoomScale = zoomScale,
                        panOffsetX = panOffsetX,
                        panOffsetY = panOffsetY
                    )
                    val presented = qge.presentPendingFrame(
                        vp.left,
                        vp.top,
                        vp.right,
                        vp.bottom
                    )
                    if (presented > 0) {
                        lastQgePresentNs = frameTimeNanos
                        val latestState = qge.state.value
                        if (latestState.fbWidth > 0 && latestState.fbHeight > 0 &&
                            (latestState.fbWidth != lastQgeFbW || latestState.fbHeight != lastQgeFbH)
                        ) {
                            lastQgeFbW = latestState.fbWidth
                            lastQgeFbH = latestState.fbHeight
                            onFramebufferSizeChanged?.invoke(latestState.fbWidth, latestState.fbHeight)
                        }
                    }
                }
            }
            if (qgeChoreographerRunning && !renderReleased) {
                runCatching { Choreographer.getInstance().postFrameCallback(this) }
            }
        }
    }

    private fun reapplyQgeAhbFrameNow(qge: SnapQgeDisplayClient, forceReapply: Boolean = true): Boolean {
        if (renderReleased || !surfaceReady || !qge.isConnected || !qge.state.value.isZeroCopyAhb) {
            return false
        }
        val (fbW, fbH) = qge.currentFramebufferSize()
        if (fbW <= 0 || fbH <= 0) return false
        val activeSurface = holder.surface?.takeIf { it.isValid } ?: return false
        if (!bindSurfaceForQgeAhbIfNeeded(qge, fbW, fbH)) return false
        val frameRect = runCatching { holder.surfaceFrame }.getOrNull()
        val effectiveSurfaceW = lastSurfaceW.takeIf { it > 0 }
            ?: frameRect?.width()?.takeIf { it > 0 }
            ?: 0
        val effectiveSurfaceH = lastSurfaceH.takeIf { it > 0 }
            ?: frameRect?.height()?.takeIf { it > 0 }
            ?: 0
        val targetW = effectiveSurfaceW.takeIf { it > 0 } ?: layoutWidth.takeIf { it > 0 } ?: width
        val targetH = effectiveSurfaceH.takeIf { it > 0 } ?: layoutHeight.takeIf { it > 0 } ?: height
        val vp = computeNormalizedAhbViewportRect(
            layoutWidth = layoutWidth.takeIf { it > 0 } ?: width,
            layoutHeight = layoutHeight.takeIf { it > 0 } ?: height,
            surfaceWidth = effectiveSurfaceW,
            surfaceHeight = effectiveSurfaceH,
            fbWidth = fbW,
            fbHeight = fbH,
            scalingMode = scalingMode,
            zoomScale = zoomScale,
            panOffsetX = panOffsetX,
            panOffsetY = panOffsetY
        )
        val presented = if (forceReapply && qge.state.value.frameSeq > 0) {
            qge.reapplyLastFrame(vp.left, vp.top, vp.right, vp.bottom)
        } else {
            qge.presentPendingFrame(vp.left, vp.top, vp.right, vp.bottom)
        }
        if (presented > 0) {
            qgeBoundSurfaceW = targetW
            qgeBoundSurfaceH = targetH
            qgeResumeGate.markReapplied(activeSurface, targetW, targetH)
            lastQgePresentNs = System.nanoTime()
            qgeForceRedraw = false
            return true
        }
        // If native safely tripped 3D->2D fallback during resume recreation, immediately render 2D-memfd.
        if (!qge.state.value.isZeroCopyAhb && qge.isConnected) {
            unbindQgeAhbSurfaceIfBound(qge, forceUnbind = true)
            qgeForceRedraw = true
            requestQgeShmRender(qge)
        }
        return false
    }

    fun onViewerPaused() {
        qgeResumeGate.onPauseOrHide()
    }

    fun onViewerResumed() {
        if (!isAttachedToWindow || renderReleased || !surfaceReady) return
        val qge = attachedQgeClient
        if (qge != null) {
            val activeSurface = holder.surface?.takeIf { it.isValid }
            if (qge.isConnected && qgeResumeGate.onResumeOrShow(activeSurface)) {
                qgeForceRedraw = true
                lastQgePresentNs = 0L
                if (qge.state.value.isZeroCopyAhb) {
                    reapplyQgeAhbFrameNow(qge, forceReapply = true)
                } else {
                    unbindQgeAhbSurfaceIfBound(qge)
                    qgeResumeGate.markReapplied(activeSurface, lastSurfaceW, lastSurfaceH)
                    requestQgeShmRender(qge)
                }
            }
            startQgeChoreographer()
            return
        }
        if (!h264HardwareDecodeActive) {
            attachedClient?.latestNativeBitmap()?.let { latestBitmap = it }
            attachedXServer?.latestNativeBitmap()?.let { latestBitmap = it }
            requestRender()
        }
    }

    private fun requestQgeShmRender(qge: SnapQgeDisplayClient): Boolean {
        if (renderReleased || !surfaceReady || h264HardwareDecodeActive) return false
        if (qgeShmRenderScheduled.compareAndSet(false, true)) {
            val result = runCatching {
                ensureRenderExecutor().execute {
                    try {
                        renderQgeShmFrameInternal(qge)
                    } finally {
                        qgeShmRenderScheduled.set(false)
                    }
                }
            }
            if (result.isFailure) {
                qgeShmRenderScheduled.set(false)
                return false
            }
            return true
        }
        return false
    }

    private fun renderQgeShmFrameInternal(qge: SnapQgeDisplayClient) {
        if (renderReleased || !surfaceReady || h264HardwareDecodeActive) return
        if (!qge.isConnected || qge.state.value.isZeroCopyAhb) return
        synchronized(drawLock) {
            if (renderReleased || !surfaceReady || h264HardwareDecodeActive) return
            if (!qge.isConnected || qge.state.value.isZeroCopyAhb) return
            val cached = qge.state.value
            val fbW = cached.fbWidth
            val fbH = cached.fbHeight
            if (fbW <= 0 || fbH <= 0) return
            var bmp = qgeShmBitmap
            if (bmp == null || bmp.isRecycled || bmp.width != fbW || bmp.height != fbH) {
                runCatching { bmp?.recycle() }
                bmp = runCatching { Bitmap.createBitmap(fbW, fbH, Bitmap.Config.ARGB_8888) }.getOrNull()
                qgeShmBitmap = bmp
                qgeForceRedraw = true
            }
            if (bmp == null || bmp.isRecycled) return
            val force = qgeForceRedraw
            val copiedSeq = qge.copyLatestShmInto(bmp, forceCopy = force)
            if (copiedSeq > 0) {
                qgeLastCopiedSeq = copiedSeq
                qgeForceRedraw = false
                latestBitmap = bmp
                drawBitmapToSurfaceLocked(bmp)
            } else if (force && qgeLastCopiedSeq > 0) {
                qgeForceRedraw = false
                latestBitmap = bmp
                drawBitmapToSurfaceLocked(bmp)
            } else if (force && qgeLastCopiedSeq == 0) {
                clearSurfaceToBlackLocked()
            }
        }
    }

    private fun clearSurfaceToBlackLocked() {
        if (qgeSurfaceBoundForAhb) return
        val surface = holder.surface
        if (surface == null || !surface.isValid) return
        var canvas: Canvas? = null
        try {
            canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                holder.lockHardwareCanvas()
            } else {
                holder.lockCanvas()
            }
        } catch (_: Exception) {
            canvas = try {
                holder.lockCanvas()
            } catch (_: Exception) {
                null
            }
        }
        if (canvas == null) return
        surfaceUsedFor2dCanvas = surface
        try {
            canvas.drawColor(Color.BLACK)
        } finally {
            try {
                holder.unlockCanvasAndPost(canvas)
            } catch (_: Exception) {
            }
        }
    }

    private fun startQgeChoreographer() {
        if (qgeChoreographerRunning || renderReleased) return
        qgeChoreographerRunning = true
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            runCatching { Choreographer.getInstance().postFrameCallback(qgeFrameCallback) }
        } else {
            post {
                if (qgeChoreographerRunning && !renderReleased) {
                    runCatching { Choreographer.getInstance().postFrameCallback(qgeFrameCallback) }
                }
            }
        }
    }

    private fun stopQgeChoreographer() {
        qgeChoreographerRunning = false
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            runCatching { Choreographer.getInstance().removeFrameCallback(qgeFrameCallback) }
        } else {
            post {
                runCatching { Choreographer.getInstance().removeFrameCallback(qgeFrameCallback) }
            }
        }
    }

    private fun createRenderExecutor(): ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            runCatching {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
            }
            runnable.run()
        }, "SnapVM-SurfaceRender").apply { isDaemon = true }
    }

    private fun ensureRenderExecutor(): ExecutorService = synchronized(executorLock) {
        val current = renderExecutor
        if (current.isShutdown || current.isTerminated) {
            createRenderExecutor().also { renderExecutor = it }
        } else {
            current
        }
    }

    private val frameListener = VncClient.NativeFrameListener { bmp, w, h ->
        if (isQgeZeroCopyActive()) return@NativeFrameListener
        val resized = (w != lastRenderedFbW || h != lastRenderedFbH)
        latestBitmap = bmp
        if (!h264HardwareDecodeActive && (resized || surfaceReady)) {
            requestRender()
        }
    }

    private val xServerNativeListener = WinlatorXServer.NativeFrameListener { bmp, _, _ ->
        latestBitmap = bmp
        if (!h264HardwareDecodeActive) {
            requestRender()
        }
    }

    private val h264StateCallback: (Boolean, Int, Int) -> Unit = { active, w, h ->
        val wasActive = h264HardwareDecodeActive
        h264HardwareDecodeActive = active
        if (w > 0 && h > 0) {
            h264VideoWidth = w
            h264VideoHeight = h
        }
        if (wasActive && !active && surfaceReady) {
            // Automatic fallback from H.264 MediaCodec to VNC/RDP canvas rendering
            requestRender()
        }
    }

    val captureController = HardwarePointerCaptureController(this)

    init {
        captureController.install()
        holder.setFormat(android.graphics.PixelFormat.RGBX_8888)
        holder.addCallback(this)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        captureController.onWindowFocusChanged(hasWindowFocus)
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        super.onPointerCaptureChange(hasCapture)
        captureController.onPointerCaptureChange(hasCapture)
    }

    override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
        if (captureController.handleKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        return captureController.handleTouchEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (captureController.handleGenericMotionEvent(event)) return true
        return super.onGenericMotionEvent(event)
    }

    fun attachClient(client: VncClient) {
        if (attachedXServer != null) detachXServer()
        if (attachedClient === client) {
            attachedQgeClient?.setVncAttachedState(true)
            return
        }
        attachedClient?.removeNativeFrameListener(frameListener)
        attachedClient = client
        client.addNativeFrameListener(frameListener)
        attachedQgeClient?.setVncAttachedState(true)
    }

    fun detachClient() {
        attachedClient?.removeNativeFrameListener(frameListener)
        attachedClient = null
        attachedQgeClient?.setVncAttachedState(false)
    }

    fun attachXServer(xServer: WinlatorXServer?) {
        if (xServer == null) {
            detachXServer()
            return
        }
        if (attachedClient != null) detachClient()
        if (attachedXServer === xServer) return
        attachedXServer?.removeNativeFrameListener(xServerNativeListener)
        attachedXServer = xServer
        xServer.addNativeFrameListener(xServerNativeListener)
        xServer.latestNativeBitmap()?.let { latestBitmap = it }
        if (surfaceReady && !h264HardwareDecodeActive) {
            requestRender()
        }
    }

    fun detachXServer() {
        attachedXServer?.removeNativeFrameListener(xServerNativeListener)
        attachedXServer = null
    }

    fun updateFilterQuality(linearFilter: Boolean) {
        val currentlyLinear = bitmapPaint.isFilterBitmap
        if (currentlyLinear != linearFilter) {
            bitmapPaint.isFilterBitmap = linearFilter
            if (surfaceReady && !h264HardwareDecodeActive) {
                if (isQgeZeroCopyActive()) {
                    qgeForceRedraw = true
                    lastQgePresentNs = 0L
                } else {
                    requestRender()
                }
            }
        }
    }

    fun attachH264Bridge(bridge: com.ruralerides.snapvm.engine.HardwareH264DisplayBridge?) {
        if (attachedH264Bridge === bridge) return
        attachedH264Bridge?.bindSurface(null)
        attachedH264Bridge = bridge
        if (bridge != null) {
            val activeSurface = if (surfaceReady) holder.surface?.takeIf { it.isValid } else null
            bridge.bindSurface(
                surface = activeSurface,
                width = layoutWidth.takeIf { it > 0 } ?: 1280,
                height = layoutHeight.takeIf { it > 0 } ?: 720,
                onDecodeStateChanged = h264StateCallback
            )
            h264HardwareDecodeActive = bridge.isHardwareDecodingActive
        } else {
            h264HardwareDecodeActive = false
        }
    }

    fun detachH264Bridge() {
        attachedH264Bridge?.bindSurface(null)
        attachedH264Bridge = null
        h264HardwareDecodeActive = false
    }

    fun attachQgeClient(client: SnapQgeDisplayClient?) {
        if (attachedQgeClient === client) {
            client?.setVncAttachedState(attachedClient != null)
            return
        }
        attachedQgeClient?.let { unbindQgeAhbSurfaceIfBound(it) }
        qgeLastCopiedSeq = 0
        lastQgePresentNs = 0L
        qgeForceRedraw = true
        synchronized(drawLock) {
            if (client != null || latestBitmap === qgeShmBitmap) {
                latestBitmap = null
            }
            runCatching { qgeShmBitmap?.recycle() }
            qgeShmBitmap = null
        }
        attachedQgeClient = client
        val shouldRestore = qgeResumeGate.onAttachClient(client)
        if (client != null) {
            client.setVncAttachedState(attachedClient != null)
            if (shouldRestore && surfaceReady && client.isConnected) {
                if (client.state.value.isZeroCopyAhb) {
                    reapplyQgeAhbFrameNow(client, forceReapply = true)
                } else {
                    qgeResumeGate.markReapplied(holder.surface?.takeIf { it.isValid }, lastSurfaceW, lastSurfaceH)
                    requestQgeShmRender(client)
                }
            }
            targetRefreshHz = client.state.value.targetRefreshHz.coerceIn(30, 144)
            startQgeChoreographer()
        } else {
            stopQgeChoreographer()
            attachedClient?.latestNativeBitmap()?.let { latestBitmap = it }
            if (surfaceReady && !h264HardwareDecodeActive) {
                requestRender()
            }
        }
    }

    fun detachQgeClient() {
        stopQgeChoreographer()
        attachedQgeClient?.let { unbindQgeAhbSurfaceIfBound(it, forceUnbind = true) }
        qgeResumeGate.onDetachClient()
        qgeLastCopiedSeq = 0
        lastQgePresentNs = 0L
        qgeForceRedraw = true
        synchronized(drawLock) {
            if (latestBitmap === qgeShmBitmap) {
                latestBitmap = null
            }
            runCatching { qgeShmBitmap?.recycle() }
            qgeShmBitmap = null
        }
        attachedQgeClient = null
    }

    fun isQgeZeroCopyActive(): Boolean = attachedQgeClient?.isConnected == true

    fun isH264HardwareDecodeActive(): Boolean = h264HardwareDecodeActive

    fun currentH264BridgeMode(): com.ruralerides.snapvm.engine.H264BridgeMode =
        attachedH264Bridge?.mode?.value ?: com.ruralerides.snapvm.engine.H264BridgeMode.IDLE

    fun updateOverlayState(
        scaling: ResolutionScalingMode,
        cursor: CursorInputMode,
        cursorX: Float,
        cursorY: Float,
        dragging: Boolean,
        buttonMask: Int,
        zoom: Float = 1.0f,
        panX: Float = 0f,
        panY: Float = 0f,
        precisionCrosshair: Boolean = false
    ) {
        val clampedZoom = zoom.coerceIn(TouchInputCalibration.MIN_ZOOM, TouchInputCalibration.MAX_ZOOM)
        val changed = scaling != scalingMode ||
            cursor != cursorMode ||
            cursorX != trackpadX ||
            cursorY != trackpadY ||
            dragging != trackpadDragging ||
            buttonMask != activeButtonMask ||
            clampedZoom != zoomScale ||
            panX != panOffsetX ||
            panY != panOffsetY ||
            precisionCrosshair != showPrecisionCrosshair
        scalingMode = scaling
        cursorMode = cursor
        trackpadX = cursorX
        trackpadY = cursorY
        trackpadDragging = dragging
        activeButtonMask = buttonMask
        zoomScale = clampedZoom
        panOffsetX = panX
        panOffsetY = panY
        showPrecisionCrosshair = precisionCrosshair
        if (changed && surfaceReady && !h264HardwareDecodeActive) {
            if (isQgeZeroCopyActive()) {
                qgeForceRedraw = true
                lastQgePresentNs = 0L
            } else {
                requestRender()
            }
        }
    }

    @Volatile
    private var arrSyncEnabled: Boolean = true

    fun updateTargetRefreshRate(
        fpsHz: Int,
        arrEnabled: Boolean = arrSyncEnabled,
        pushToQge: Boolean = false
    ) {
        val clamped = fpsHz.coerceIn(30, 240)
        val changed = clamped != targetRefreshHz || arrEnabled != arrSyncEnabled
        if (!changed) return
        targetRefreshHz = clamped
        arrSyncEnabled = arrEnabled
        if (pushToQge) {
            // Phase 4 Item 3a: snapvm_qge.c now supports 15..240 Hz (4 ms floor).
            attachedQgeClient?.setRefreshRate(clamped)
        }
        if (surfaceReady) {
            applySurfaceFrameRate()
        }
    }

    fun updateRenderScale(scale: Float) {
        val normalized = if (scale <= 0.85f) 0.75f else 1.0f
        if (normalized == renderScale) return
        renderScale = normalized
        applySurfaceResolutionScale()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            layoutWidth = w
            layoutHeight = h
            applySurfaceResolutionScale()
        }
    }

    private fun applySurfaceResolutionScale() {
        val w = layoutWidth
        val h = layoutHeight
        if (w <= 0 || h <= 0) return
        try {
            if (renderScale < 0.99f) {
                val scaledW = (w * renderScale).roundToInt().coerceAtLeast(320)
                val scaledH = (h * renderScale).roundToInt().coerceAtLeast(180)
                holder.setFixedSize(scaledW, scaledH)
            } else {
                holder.setSizeFromLayout()
            }
        } catch (_: Exception) {
        }
    }

    private fun applySurfaceFrameRate() {
        val hzInt = targetRefreshHz.coerceIn(30, 240)
        attachedQgeClient?.setDisplayFrameRateHint(hzInt, arrSyncEnabled)
        val surface = holder.surface ?: return
        if (!surface.isValid) return
        val hz = hzInt.toFloat()
        val compatibility = if (attachedQgeClient != null) {
            Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
        } else {
            Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val strategy = if (arrSyncEnabled) {
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
                } else {
                    Surface.CHANGE_FRAME_RATE_ALWAYS
                }
                surface.setFrameRate(
                    hz,
                    compatibility,
                    strategy
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                surface.setFrameRate(hz, compatibility)
            }
        } catch (_: Exception) {
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        applySurfaceResolutionScale()
        applySurfaceFrameRate()
        attachedH264Bridge?.bindSurface(
            surface = holder.surface?.takeIf { it.isValid },
            width = layoutWidth.takeIf { it > 0 } ?: 1280,
            height = layoutHeight.takeIf { it > 0 } ?: 720,
            onDecodeStateChanged = h264StateCallback
        )
        attachedQgeClient?.let { qge ->
            qgeForceRedraw = true
            qgeSurfaceBoundForAhb = false
            qgeBoundSurface = null
            qgeBoundSurfaceW = 0
            qgeBoundSurfaceH = 0
            val activeSurface = holder.surface?.takeIf { it.isValid }
            if (qgeResumeGate.onSurfaceCreated(activeSurface) && qge.isConnected) {
                if (qge.state.value.isZeroCopyAhb) {
                    reapplyQgeAhbFrameNow(qge, forceReapply = true)
                } else {
                    val targetW = lastSurfaceW.takeIf { it > 0 } ?: layoutWidth
                    val targetH = lastSurfaceH.takeIf { it > 0 } ?: layoutHeight
                    qgeResumeGate.markReapplied(activeSurface, targetW, targetH)
                    requestQgeShmRender(qge)
                }
            }
            startQgeChoreographer()
        }
        if (!isQgeZeroCopyActive()) {
            attachedClient?.latestNativeBitmap()?.let { latestBitmap = it }
        }
        attachedXServer?.latestNativeBitmap()?.let { latestBitmap = it }
        if (!h264HardwareDecodeActive && !isQgeZeroCopyActive()) {
            requestRender()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceReady = width > 0 && height > 0
        if (width != lastSurfaceW || height != lastSurfaceH) {
            runCatching {
                android.util.Log.i(
                    "SNAPVM-DISPLAY",
                    "surfaceChanged ${lastSurfaceW}x${lastSurfaceH} -> ${width}x${height} format=$format h264=$h264HardwareDecodeActive qge=${isQgeZeroCopyActive()}"
                )
            }
            lastSurfaceW = width
            lastSurfaceH = height
        }
        if (surfaceReady) {
            applySurfaceFrameRate()
            val activeSurface = holder.surface?.takeIf { it.isValid }
            attachedH264Bridge?.bindSurface(
                surface = activeSurface,
                width = width,
                height = height,
                onDecodeStateChanged = h264StateCallback
            )
            attachedQgeClient?.let { qge ->
                if (qge.isConnected && qgeResumeGate.onSurfaceChanged(activeSurface, width, height)) {
                    qgeForceRedraw = true
                    if (qge.state.value.isZeroCopyAhb) {
                        reapplyQgeAhbFrameNow(qge, forceReapply = true)
                    } else {
                        unbindQgeAhbSurfaceIfBound(qge)
                        qgeResumeGate.markReapplied(activeSurface, width, height)
                        requestQgeShmRender(qge)
                    }
                }
                startQgeChoreographer()
            }
        }
        if (!h264HardwareDecodeActive && !isQgeZeroCopyActive()) {
            requestRender()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Android SurfaceHolder contract requires all drawing threads and native ASurfaceControl/ANativeWindow
        // holders to release synchronously BEFORE surfaceDestroyed() returns; otherwise Android 17 SurfaceFlinger
        // sees a dangling ANativeWindow/child SurfaceControl on background->foreground return.
        stopQgeChoreographer()
        synchronized(drawLock) {
            surfaceReady = false
            surfaceUsedFor2dCanvas = null
        }
        qgeResumeGate.onSurfaceDestroyed()
        // Unconditionally call nativeBindSurface(null) synchronously under native mutex before returning.
        attachedQgeClient?.let { unbindQgeAhbSurfaceIfBound(it, forceUnbind = true) }
        attachedH264Bridge?.bindSurface(null)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == android.view.View.VISIBLE) {
            if (!renderReleased && surfaceReady) {
                post { onViewerResumed() }
            }
        } else {
            onViewerPaused()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        synchronized(executorLock) {
            if (renderReleased) {
                renderReleased = false
                renderScheduled.set(false)
                qgeShmRenderScheduled.set(false)
                ensureRenderExecutor()
            }
        }
    }

    override fun onDetachedFromWindow() {
        releaseRenderer()
        super.onDetachedFromWindow()
    }

    fun releaseRenderer() {
        renderReleased = true
        captureController.releaseCapture()
        stopQgeChoreographer()
        synchronized(drawLock) {
            surfaceReady = false
            surfaceUsedFor2dCanvas = null
            if (latestBitmap === qgeShmBitmap) {
                latestBitmap = null
            }
            runCatching { qgeShmBitmap?.recycle() }
            qgeShmBitmap = null
        }
        renderScheduled.set(false)
        qgeShmRenderScheduled.set(false)
        detachQgeClient()
        detachH264Bridge()
        detachClient()
        detachXServer()
        synchronized(executorLock) {
            runCatching { renderExecutor.shutdownNow() }
        }
    }

    fun requestRender() {
        if (renderReleased || !surfaceReady || h264HardwareDecodeActive || isQgeZeroCopyActive()) return
        if (renderScheduled.compareAndSet(false, true)) {
            runCatching {
                ensureRenderExecutor().execute {
                    renderScheduled.set(false)
                    renderFrameInternal()
                }
            }.onFailure {
                renderScheduled.set(false)
            }
        }
    }

    fun renderFrameNow() {
        requestRender()
    }

    private fun renderFrameInternal() {
        if (renderReleased || !surfaceReady || h264HardwareDecodeActive || isQgeZeroCopyActive()) return

        synchronized(drawLock) {
            if (renderReleased || !surfaceReady || h264HardwareDecodeActive || isQgeZeroCopyActive()) return
            var bmp = latestBitmap
            if (bmp == null || bmp.isRecycled) {
                bmp = attachedXServer?.latestNativeBitmap()
                if (bmp != null && !bmp.isRecycled) {
                    latestBitmap = bmp
                }
            }
            if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return
            drawBitmapToSurfaceLocked(bmp)
        }
    }

    private fun drawBitmapToSurfaceLocked(bmp: Bitmap) {
        if (qgeSurfaceBoundForAhb) return
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return
        val surface = holder.surface
        if (surface == null || !surface.isValid) return

        var canvas: Canvas? = null
        try {
            canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                holder.lockHardwareCanvas()
            } else {
                holder.lockCanvas()
            }
        } catch (_: Exception) {
            canvas = try {
                holder.lockCanvas()
            } catch (_: Exception) {
                null
            }
        }
        if (canvas == null) return
        surfaceUsedFor2dCanvas = surface

            try {
                val cw = canvas.width.toFloat()
                val ch = canvas.height.toFloat()
                if (cw <= 0f || ch <= 0f) return

                val fw = bmp.width
                val fh = bmp.height
                val layoutW = layoutWidth.takeIf { it > 0 }?.toFloat() ?: cw
                val layoutH = layoutHeight.takeIf { it > 0 }?.toFloat() ?: ch
                val scaledPanX = panOffsetX * (cw / layoutW)
                val scaledPanY = panOffsetY * (ch / layoutH)
                val vp = TouchInputCalibration.computeDisplayViewportRect(
                    canvasWidth = cw,
                    canvasHeight = ch,
                    fbWidth = fw,
                    fbHeight = fh,
                    scalingMode = scalingMode,
                    zoomScale = zoomScale,
                    panX = scaledPanX,
                    panY = scaledPanY
                )
                dstRect.set(
                    vp.left.roundToInt(),
                    vp.top.roundToInt(),
                    vp.right.roundToInt().coerceAtLeast(vp.left.roundToInt() + 1),
                    vp.bottom.roundToInt().coerceAtLeast(vp.top.roundToInt() + 1)
                )
                if (fw != lastRenderedFbW || fh != lastRenderedFbH || bmp.config != lastRenderedConfig) {
                    runCatching {
                        android.util.Log.i(
                            "SNAPVM-DISPLAY",
                            "fbResize ${lastRenderedFbW}x${lastRenderedFbH} -> ${fw}x${fh} " +
                                "stride=${bmp.rowBytes} fmt=${bmp.config} surface=${cw.toInt()}x${ch.toInt()} dst=$dstRect"
                        )
                    }
                    lastRenderedFbW = fw
                    lastRenderedFbH = fh
                    lastRenderedConfig = bmp.config
                }
                val dstL = dstRect.left.toFloat()
                val dstT = dstRect.top.toFloat()
                val dstR = dstRect.right.toFloat()
                val dstB = dstRect.bottom.toFloat()
                if (dstT > 0f) canvas.drawRect(0f, 0f, cw, dstT, bgPaint)
                if (dstB < ch) canvas.drawRect(0f, dstB, cw, ch, bgPaint)
                if (dstL > 0f) canvas.drawRect(0f, dstT.coerceAtLeast(0f), dstL, dstB.coerceAtMost(ch), bgPaint)
                if (dstR < cw) canvas.drawRect(dstR, dstT.coerceAtLeast(0f), cw, dstB.coerceAtMost(ch), bgPaint)
                if (bmp.isRecycled) return
                srcRect.set(0, 0, fw, fh)
                try {
                    canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
                } catch (_: RuntimeException) {
                    return
                }

                if (showPrecisionCrosshair || cursorMode == CursorInputMode.TRACKPAD_RELATIVE || activeButtonMask != 0) {
                    val density = resources.displayMetrics.density
                    val maxFbX = (fw - 1).coerceAtLeast(1).toFloat()
                    val maxFbY = (fh - 1).coerceAtLeast(1).toFloat()
                    val cx = vp.left + (trackpadX.coerceIn(0f, maxFbX) / maxFbX) * vp.width
                    val cy = vp.top + (trackpadY.coerceIn(0f, maxFbY) / maxFbY) * vp.height
                    val isLeftDown = trackpadDragging || (activeButtonMask and 1) != 0
                    val isRightDown = (activeButtonMask and 4) != 0
                    val ringColor = when {
                        isRightDown -> Color.rgb(0xFF, 0xAB, 0x00)
                        isLeftDown -> Color.rgb(0x00, 0xE6, 0x76)
                        else -> Color.rgb(0x00, 0xE5, 0xFF)
                    }
                    ringOutlinePaint.strokeWidth = 2.5f * density
                    ringPaint.strokeWidth = 1.8f * density
                    ringPaint.color = ringColor
                    dotPaint.color = ringColor

                    if (showPrecisionCrosshair) {
                        val arm = 12f * density
                        canvas.drawLine(cx - arm, cy, cx - 3f * density, cy, ringPaint)
                        canvas.drawLine(cx + 3f * density, cy, cx + arm, cy, ringPaint)
                        canvas.drawLine(cx, cy - arm, cx, cy - 3f * density, ringPaint)
                        canvas.drawLine(cx, cy + 3f * density, cx, cy + arm, ringPaint)
                    }
                    // Crisp OS-style arrow pointer anchored precisely at hotspot (cx, cy)
                    if (density != lastCursorArrowDensity || cx != lastCursorArrowX || cy != lastCursorArrowY) {
                        cursorArrowPath.rewind()
                        cursorArrowPath.moveTo(cx, cy)
                        cursorArrowPath.lineTo(cx, cy + 16f * density)
                        cursorArrowPath.lineTo(cx + 4.5f * density, cy + 12f * density)
                        cursorArrowPath.lineTo(cx + 8f * density, cy + 18f * density)
                        cursorArrowPath.lineTo(cx + 10.5f * density, cy + 16.5f * density)
                        cursorArrowPath.lineTo(cx + 7f * density, cy + 10.5f * density)
                        cursorArrowPath.lineTo(cx + 12f * density, cy + 10f * density)
                        cursorArrowPath.close()
                        lastCursorArrowDensity = density
                        lastCursorArrowX = cx
                        lastCursorArrowY = cy
                    }
                    ringOutlinePaint.strokeWidth = 3f * density
                    canvas.drawPath(cursorArrowPath, ringOutlinePaint)
                    dotPaint.color = if (isLeftDown || isRightDown) ringColor else Color.WHITE
                    canvas.drawPath(cursorArrowPath, dotPaint)
                    ringOutlinePaint.strokeWidth = 2.2f * density
                    ringPaint.color = ringColor
                    canvas.drawCircle(cx, cy, 4.5f * density, ringOutlinePaint)
                    canvas.drawCircle(cx, cy, 3.8f * density, ringPaint)
                }
            } finally {
                try {
                    holder.unlockCanvasAndPost(canvas)
                } catch (_: Exception) {
                }
            }
    }

    data class NormalizedAhbViewport(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    internal class QgeSurfaceResumeGate {
        private var attachedClient: Any? = null
        private var boundSurfaceToken: Any? = null
        private var boundWidth: Int = 0
        private var boundHeight: Int = 0
        private var pausedOrDestroyed: Boolean = false
        private var reappliedForCurrentSurface: Boolean = false

        fun onAttachClient(client: Any?): Boolean {
            if (client == null) {
                attachedClient = null
                boundSurfaceToken = null
                boundWidth = 0
                boundHeight = 0
                reappliedForCurrentSurface = false
                return false
            }
            if (attachedClient === client) {
                return false
            }
            attachedClient = client
            reappliedForCurrentSurface = false
            return boundSurfaceToken != null
        }

        fun onDetachClient() {
            attachedClient = null
            boundSurfaceToken = null
            boundWidth = 0
            boundHeight = 0
            reappliedForCurrentSurface = false
        }

        fun onSurfaceCreated(surfaceToken: Any?): Boolean {
            boundSurfaceToken = surfaceToken
            boundWidth = 0
            boundHeight = 0
            pausedOrDestroyed = false
            reappliedForCurrentSurface = false
            return attachedClient != null && surfaceToken != null
        }

        fun onSurfaceChanged(surfaceToken: Any?, width: Int, height: Int): Boolean {
            if (surfaceToken == null || width <= 0 || height <= 0 || attachedClient == null) {
                return false
            }
            val surfaceChanged = surfaceToken !== boundSurfaceToken
            val dimsChanged = width != boundWidth || height != boundHeight
            boundSurfaceToken = surfaceToken
            boundWidth = width
            boundHeight = height
            if (surfaceChanged || dimsChanged || pausedOrDestroyed || !reappliedForCurrentSurface) {
                pausedOrDestroyed = false
                return true
            }
            return false
        }

        fun onSurfaceDestroyed() {
            boundSurfaceToken = null
            boundWidth = 0
            boundHeight = 0
            pausedOrDestroyed = true
            reappliedForCurrentSurface = false
        }

        fun onPauseOrHide() {
            pausedOrDestroyed = true
        }

        fun onResumeOrShow(surfaceToken: Any?): Boolean {
            if (surfaceToken == null || attachedClient == null) {
                return false
            }
            val surfaceChanged = surfaceToken !== boundSurfaceToken
            if (!pausedOrDestroyed && !surfaceChanged && reappliedForCurrentSurface) {
                return false
            }
            boundSurfaceToken = surfaceToken
            pausedOrDestroyed = false
            return true
        }

        fun markReapplied(surfaceToken: Any?, width: Int, height: Int) {
            boundSurfaceToken = surfaceToken
            if (width > 0) boundWidth = width
            if (height > 0) boundHeight = height
            reappliedForCurrentSurface = true
            pausedOrDestroyed = false
        }
    }

    companion object {
        /**
         * Computes the child ASurfaceControl destination rect in SurfaceView surface-buffer
         * coordinates, scaling [panOffsetX]/[panOffsetY] whenever [renderScale] < 1.0f shrinks
         * [surfaceWidth]x[surfaceHeight] relative to [layoutWidth]x[layoutHeight].
         */
        fun computeNormalizedAhbViewportRect(
            layoutWidth: Int,
            layoutHeight: Int,
            surfaceWidth: Int,
            surfaceHeight: Int,
            fbWidth: Int,
            fbHeight: Int,
            scalingMode: ResolutionScalingMode,
            zoomScale: Float = 1.0f,
            panOffsetX: Float = 0f,
            panOffsetY: Float = 0f
        ): NormalizedAhbViewport {
            val safeFbW = fbWidth.coerceAtLeast(1)
            val safeFbH = fbHeight.coerceAtLeast(1)
            val targetW = surfaceWidth.takeIf { it > 0 }?.toFloat()
                ?: layoutWidth.takeIf { it > 0 }?.toFloat()
                ?: safeFbW.toFloat()
            val targetH = surfaceHeight.takeIf { it > 0 }?.toFloat()
                ?: layoutHeight.takeIf { it > 0 }?.toFloat()
                ?: safeFbH.toFloat()
            val baseLayoutW = layoutWidth.takeIf { it > 0 }?.toFloat() ?: targetW
            val baseLayoutH = layoutHeight.takeIf { it > 0 }?.toFloat() ?: targetH
            val scaledPanX = panOffsetX * (targetW / baseLayoutW)
            val scaledPanY = panOffsetY * (targetH / baseLayoutH)
            val vp = TouchInputCalibration.computeDisplayViewportRect(
                canvasWidth = targetW,
                canvasHeight = targetH,
                fbWidth = safeFbW,
                fbHeight = safeFbH,
                scalingMode = scalingMode,
                zoomScale = zoomScale,
                panX = scaledPanX,
                panY = scaledPanY
            )
            val left = vp.left.roundToInt()
            val top = vp.top.roundToInt()
            val right = vp.right.roundToInt().coerceAtLeast(left + 1)
            val bottom = vp.bottom.roundToInt().coerceAtLeast(top + 1)
            return NormalizedAhbViewport(left = left, top = top, right = right, bottom = bottom)
        }
    }
}

/**
 * Pass 2 #5 & Pass 6 #1: Zero-Copy `AHardwareBuffer` (`VK_KHR_external_memory_android_hardware_buffer`)
 * X11 DRI3 and Native Wayland (`xdg-shell v3` + `winewayland.drv`) display bridge with automatic
 * MIT-SHM fallback.
 */
enum class ContainerDisplayProtocolMode(val id: String, val label: String) {
    WAYLAND_XDG_SHELL_V3("WAYLAND_XDG_SHELL_V3", "Native Wayland (xdg-shell v3 + winewayland.drv)"),
    X11_DRI3_AHB("X11_DRI3_AHB", "Zero-Copy X11 DRI3 (AHardwareBuffer)"),
    MIT_SHM_FALLBACK("MIT_SHM_FALLBACK", "MIT-SHM Shared Memory Fallback")
}

object ZeroCopyContainerDisplayBridge {
    fun selectOptimalProtocol(
        requestedMode: String,
        supportsAhbExternalMemory: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    ): ContainerDisplayProtocolMode {
        if (!supportsAhbExternalMemory) return ContainerDisplayProtocolMode.MIT_SHM_FALLBACK
        return when {
            requestedMode.contains("WAYLAND", ignoreCase = true) ->
                ContainerDisplayProtocolMode.WAYLAND_XDG_SHELL_V3
            requestedMode.contains("DRI3", ignoreCase = true) ||
                requestedMode.contains("AHB", ignoreCase = true) ->
                ContainerDisplayProtocolMode.X11_DRI3_AHB
            requestedMode.contains("SHM", ignoreCase = true) ->
                ContainerDisplayProtocolMode.MIT_SHM_FALLBACK
            else -> ContainerDisplayProtocolMode.WAYLAND_XDG_SHELL_V3
        }
    }
}

