package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import android.view.Surface
import com.ruralerides.snapvm.core.display.NativeDisplayJniBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock

data class SnapQgeDisplayState(
    val active: Boolean = false,
    val connected: Boolean = false,
    val fbWidth: Int = 0,
    val fbHeight: Int = 0,
    val frameSeq: Int = 0,
    val isZeroCopyAhb: Boolean = false,
    val targetRefreshHz: Int = 60,
    val fallbackTriggered: Boolean = false,
    val fallbackReason: String? = null
)

/**
 * Crash-isolated QGE-style zero-copy native display client (`SnapQGE`).
 *
 * Bridges the isolated QEMU child process (`ui/snapqge.c` + `vmware_vga_dxvk_wsi.c`) to
 * `libsnapvm_core.so` (`snap_display_host.cpp`) over a dedicated local AF_UNIX socket:
 * - Receives double-buffered `memfd` frames for 2D/SeaBIOS/VGA/WDDM cpu-shadow surfaces.
 * - Receives GPU `AHardwareBuffer` handles for zero-copy `ASurfaceTransaction_setBuffer` presentation.
 * - Routes pointer & keyboard input directly to QEMU's main loop.
 * - Automatically invokes [onFallbackToVnc] if the native library is unavailable or QEMU
 *   does not connect to the QGE socket within [connectTimeoutMs] (e.g., stock non-VMVGA binary).
 */
class SnapQgeDisplayClient(
    private val socketPath: String,
    initialRefreshHz: Int = 60,
    private val ahbDirectEnabled: Boolean = true,
    private val connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    private val onStatusLog: (String) -> Unit = {},
    private val onFramebufferResized: ((Int, Int) -> Unit)? = null,
    private val onAhbWatchdogFallback: (String) -> Unit = {},
    private val onFallbackToVnc: (String) -> Unit = {}
) {
    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 4500L
        const val RESUME_REAPPLY_LOG_MIN_INTERVAL_MS = 1000L
        val SUPPORTED_REFRESH_RATES_HZ = listOf(30, 60, 90, 120)

        fun shouldLogResumeReapply(
            seq: Int,
            lastLoggedSeq: Int,
            nowMs: Long,
            lastLoggedMs: Long,
            minIntervalMs: Long = RESUME_REAPPLY_LOG_MIN_INTERVAL_MS
        ): Boolean {
            if (seq <= 0) return false
            if (lastLoggedMs <= 0L) return true
            if (seq != lastLoggedSeq) return true
            return (nowMs - lastLoggedMs) >= minIntervalMs
        }

        fun normalizeRefreshRateHz(hz: Int): Int {
            return when {
                hz <= 38 -> 30
                hz <= 75 -> 60
                hz <= 105 -> 90
                else -> 120
            }
        }

        /**
         * Normalizes non-explicit legacy 120 Hz defaults down to 60 Hz while preserving
         * explicit user selections made in the Live Tuner or VM settings.
         */
        fun normalizeDefaultRefreshRateHz(hz: Int, isExplicitUserChoice: Boolean): Int {
            val normalized = normalizeRefreshRateHz(hz)
            return if (!isExplicitUserChoice && normalized >= 120) 60 else normalized
        }

        /**
         * Resolves the launch target refresh rate across global VNC prefs, VM metadata, and the
         * per-VM Live Tuner config. Non-explicit launches are normalized down from 120/144 Hz to
         * 60 Hz until the user explicitly chooses a higher rate in the Live Tuner.
         */
        fun resolveLaunchRefreshRateHz(
            savedGlobalDefaultFps: Int?,
            vmTargetRefreshHz: Int,
            tunerRefreshHz: Int,
            refreshHzExplicit: Boolean
        ): Int {
            if (refreshHzExplicit) {
                return normalizeRefreshRateHz(tunerRefreshHz)
            }
            val candidate = savedGlobalDefaultFps ?: vmTargetRefreshHz
            return normalizeDefaultRefreshRateHz(candidate, isExplicitUserChoice = false)
        }

        /**
         * Resolves the active framebuffer dimensions for touch/trackpad coordinate calibration,
         * prioritizing Wine X11, then live SnapQGE (even across 640x480 -> 720x400 -> 1024x768 -> 1280x720
         * mode switches), and finally VNC.
         */
        fun resolveActiveFramebufferSize(
            wineWidth: Int,
            wineHeight: Int,
            qgeConnected: Boolean,
            qgeWidth: Int,
            qgeHeight: Int,
            vncWidth: Int,
            vncHeight: Int
        ): Pair<Int, Int> {
            return when {
                wineWidth > 0 && wineHeight > 0 -> wineWidth to wineHeight
                qgeConnected && qgeWidth > 0 && qgeHeight > 0 -> qgeWidth to qgeHeight
                vncWidth > 0 && vncHeight > 0 -> vncWidth to vncHeight
                else -> 0 to 0
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(
        SnapQgeDisplayState(targetRefreshHz = normalizeRefreshRateHz(initialRefreshHz))
    )
    val state: StateFlow<SnapQgeDisplayState> = _state.asStateFlow()

    private val hostRwLock = ReentrantReadWriteLock()
    private val surfaceBindLock = Any()
    private val pollLock = Any()
    private val pollScratch = IntArray(5)
    private val diagScratch = IntArray(7)
    private val shmInfoScratch = IntArray(6)
    @Volatile
    private var diagPollCounter: Int = 0
    @Volatile
    private var nativeHandle: Long = 0L

    private inline fun <T> withNativeHandle(defaultValue: T, block: (Long) -> T): T {
        val readLock = hostRwLock.readLock()
        readLock.lock()
        return try {
            val handle = nativeHandle
            if (handle == 0L) defaultValue else block(handle)
        } finally {
            readLock.unlock()
        }
    }
    @Volatile
    private var lastPointerX: Int = 0
    @Volatile
    private var lastPointerY: Int = 0
    @Volatile
    private var lastButtonMask: Int = 0
    @Volatile
    private var surfaceBound: Boolean = false
    @Volatile
    private var lastReportedFbW: Int = 0
    @Volatile
    private var lastReportedFbH: Int = 0
    @Volatile
    private var lastLoggedPathAhb: Boolean? = null
    @Volatile
    private var initialFallbackWidth: Int = 1280
    @Volatile
    private var initialFallbackHeight: Int = 720
    private val announcedConnect = AtomicBoolean(false)
    private val loggedFirstInput = AtomicBoolean(false)
    private val fallbackFired = AtomicBoolean(false)
    private val loggedHostFirstFrame = AtomicBoolean(false)
    private val loggedHostNonZeroFrame = AtomicBoolean(false)
    @Volatile
    private var lastLoggedHostPresentMode: Int = -1
    @Volatile
    private var lastLoggedResumeReapplySeq: Int = -1
    @Volatile
    private var lastLoggedResumeReapplyMs: Long = 0L
    @Volatile
    private var vncFallbackAttached: Boolean = false
    @Volatile
    private var stoppedByCaller: Boolean = false
    private var monitorJob: Job? = null

    val isConnected: Boolean
        get() = !stoppedByCaller && _state.value.connected && !_state.value.fallbackTriggered

    fun setVncAttachedState(attached: Boolean) {
        vncFallbackAttached = attached
    }

    fun activeOwnerLabel(): String = when {
        !isConnected -> "VNC_FALLBACK"
        _state.value.isZeroCopyAhb -> "QGE_3D_AHB"
        else -> "QGE_2D_MEMFD"
    }

    fun activeBackendBadgeLabel(): String = when {
        !isConnected -> "VNC Fallback"
        _state.value.isZeroCopyAhb -> "QGE 3D-AHB"
        else -> "QGE 2D-memfd"
    }

    private fun hostPresentModeLabel(mode: Int): String = when (mode) {
        1 -> "2D_BITMAP_HW"
        2 -> "2D_SC_AHB"
        3 -> "2D_ANW"
        4 -> "3D_SC_AHB"
        else -> "none"
    }

    private fun logHostDiagIfMilestone(handle: Long, forceLog: Boolean = false, phase: String = "frame_active") {
        if (!forceLog && loggedHostFirstFrame.get() && loggedHostNonZeroFrame.get() && lastLoggedHostPresentMode > 0) {
            diagPollCounter = (diagPollCounter + 1) and 0x7FFF
            if ((diagPollCounter and 0x1F) != 0) return
        }
        val presentedSeq: Int
        val shmRecv: Int
        val ahbRecv: Int
        val hostNz: Int
        val hostRgb: Int
        val presentMode: Int
        val lastErr: Int
        synchronized(pollLock) {
            val ok = withNativeHandle(false) { currentHandle ->
                if (currentHandle != handle) {
                    false
                } else {
                    runCatching {
                        NativeDisplayJniBridge.nativeQgeGetDiag(currentHandle, diagScratch)
                    }.getOrDefault(false)
                }
            }
            if (!ok) return
            presentedSeq = diagScratch[0]
            shmRecv = diagScratch[1]
            ahbRecv = diagScratch[2]
            hostNz = diagScratch[3]
            hostRgb = diagScratch[4]
            presentMode = diagScratch[5]
            lastErr = diagScratch[6]
        }
        val st = _state.value

        val firstPresented = presentedSeq > 0 && loggedHostFirstFrame.compareAndSet(false, true)
        val firstNonZero = hostNz > 0 && presentedSeq > 0 && loggedHostNonZeroFrame.compareAndSet(false, true)
        val modeChanged = presentedSeq > 0 && presentMode != 0 && presentMode != lastLoggedHostPresentMode
        if (forceLog || firstPresented || firstNonZero || modeChanged) {
            if (presentedSeq > 0 && presentMode != 0) {
                lastLoggedHostPresentMode = presentMode
            }
            val rgbHex = (hostRgb.toLong() and 0x00FFFFFFL).toString(16).padStart(6, '0')
            val backend = if (isConnected) "QGE" else "VNC_FALLBACK"
            val owner = activeOwnerLabel()
            val vncFlag = if (vncFallbackAttached) 1 else 0
            onStatusLog(
                "[SNAPVM-QGE-HOST] $phase backend=$backend owner=$owner vncAttached=$vncFlag " +
                    "seq=${st.frameSeq} presented=$presentedSeq " +
                    "${st.fbWidth}x${st.fbHeight} shmRecv=$shmRecv ahbRecv=$ahbRecv " +
                    "shmNz=$hostNz/256 firstRgb=0x$rgbHex mode=${hostPresentModeLabel(presentMode)} err=$lastErr"
            )
        }
    }

    fun logPostResumeSummary(phase: String = "post_screen_on") {
        val handle = nativeHandle
        if (handle != 0L) {
            logHostDiagIfMilestone(handle, forceLog = true, phase = phase)
        } else {
            val st = _state.value
            val owner = activeOwnerLabel()
            val backend = if (isConnected) "QGE" else "VNC_FALLBACK"
            val vncFlag = if (vncFallbackAttached) 1 else 0
            onStatusLog(
                "[SNAPVM-QGE-HOST] $phase backend=$backend owner=$owner vncAttached=$vncFlag " +
                    "seq=${st.frameSeq} presented=0 ${st.fbWidth}x${st.fbHeight} shmRecv=0 ahbRecv=0 " +
                    "shmNz=0/256 firstRgb=0x000000 mode=none err=0"
            )
        }
    }

    fun start(initialWidth: Int = 1280, initialHeight: Int = 720): Boolean {
        initialFallbackWidth = initialWidth.coerceAtLeast(320)
        initialFallbackHeight = initialHeight.coerceAtLeast(240)
        if (!NativeDisplayJniBridge.isNativeLoaded) {
            triggerFallback("libsnapvm_core.so not loaded — falling back to VNC")
            return false
        }
        val sockFile = File(socketPath)
        runCatching { sockFile.parentFile?.mkdirs() }
        var startFailureReason: String? = null
        val writeLock = hostRwLock.writeLock()
        writeLock.lock()
        try {
            if (nativeHandle != 0L) {
                runCatching { NativeDisplayJniBridge.nativeQgeStopServer(nativeHandle) }
                runCatching { NativeDisplayJniBridge.nativeDestroyHost(nativeHandle) }
                nativeHandle = 0L
                surfaceBound = false
            }
            val handle = runCatching {
                NativeDisplayJniBridge.nativeCreateHost(
                    initialWidth.coerceAtLeast(320),
                    initialHeight.coerceAtLeast(240)
                )
            }.getOrDefault(0L)
            if (handle == 0L) {
                startFailureReason = "nativeCreateHost failed — falling back to VNC"
            } else {
                runCatching {
                    NativeDisplayJniBridge.nativeQgeSetAhbEnabled(handle, ahbDirectEnabled)
                }
                val started = runCatching {
                    NativeDisplayJniBridge.nativeQgeStartServer(handle, socketPath)
                }.getOrDefault(false)
                if (!started) {
                    runCatching { NativeDisplayJniBridge.nativeDestroyHost(handle) }
                    startFailureReason = "SnapQGE AF_UNIX socket bind failed ($socketPath) — falling back to VNC"
                } else {
                    nativeHandle = handle
                }
            }
        } finally {
            writeLock.unlock()
        }
        if (startFailureReason != null) {
            triggerFallback(startFailureReason)
            return false
        }
        stoppedByCaller = false
        fallbackFired.set(false)
        announcedConnect.set(false)
        loggedFirstInput.set(false)
        loggedHostFirstFrame.set(false)
        loggedHostNonZeroFrame.set(false)
        lastLoggedHostPresentMode = -1
        lastLoggedResumeReapplySeq = -1
        lastLoggedResumeReapplyMs = 0L
        lastReportedFbW = 0
        lastReportedFbH = 0
        lastLoggedPathAhb = null
        _state.value = _state.value.copy(
            active = true,
            connected = false,
            fallbackTriggered = false,
            fallbackReason = null
        )
        val ahbLabel = if (ahbDirectEnabled) "3D Direct (AHB) + 2D-memfd" else "2D-memfd Safe"
        onStatusLog("[SNAPVM-QGE] Listening for zero-copy frames on $socketPath (${_state.value.targetRefreshHz} Hz, mode=$ahbLabel)")
        startMonitorLoop()
        return true
    }

    private fun pollAndPublishNativeState(handle: Long, pollBuf: IntArray): Boolean {
        if (stoppedByCaller) return false
        val ok = withNativeHandle(false) { currentHandle ->
            if (currentHandle != handle) {
                false
            } else {
                runCatching {
                    NativeDisplayJniBridge.nativeQgePollState(currentHandle, pollBuf)
                }.getOrDefault(false)
            }
        }
        if (!ok || stoppedByCaller) return false

        val conn = pollBuf[0] != 0
        val w = pollBuf[1]
        val h = pollBuf[2]
        val seq = pollBuf[3]
        val isAhb = pollBuf[4] != 0

        if (conn && announcedConnect.compareAndSet(false, true)) {
            onStatusLog("[SNAPVM-QGE] Zero-copy native display connected (QEMU child process isolated)")
            setRefreshRate(_state.value.targetRefreshHz)
        }
        val watchdogReason = withNativeHandle<String?>(null) { currentHandle ->
            if (currentHandle != handle) {
                null
            } else {
                runCatching {
                    NativeDisplayJniBridge.nativeQgeConsumeFallbackReason(currentHandle)
                }.getOrNull()
            }
        }
        if (!watchdogReason.isNullOrBlank() && !stoppedByCaller) {
            onStatusLog("[SNAPVM-QGE] AHB fallback -> 2D-memfd (reason=$watchdogReason)")
            onAhbWatchdogFallback(watchdogReason)
        }
        val resized = w > 0 && h > 0 && (w != lastReportedFbW || h != lastReportedFbH)
        val pathChanged = w > 0 && h > 0 && isAhb != lastLoggedPathAhb
        if (resized || pathChanged) {
            val modeLabel = if (isAhb) "3D-AHB-ZeroCopy" else "2D-memfd-ZeroCopy"
            if (pathChanged) {
                onStatusLog("[SNAPVM-QGE] Active frame path -> $modeLabel (${w}x${h})")
            } else {
                onStatusLog("[SNAPVM-QGE] Active frame geometry ${w}x${h} path=$modeLabel")
            }
            lastReportedFbW = w
            lastReportedFbH = h
            lastLoggedPathAhb = isAhb
        }
        val prev = _state.value
        if (prev.connected != conn || prev.fbWidth != w || prev.fbHeight != h ||
            prev.frameSeq != seq || prev.isZeroCopyAhb != isAhb
        ) {
            _state.value = prev.copy(
                connected = conn,
                fbWidth = w,
                fbHeight = h,
                frameSeq = seq,
                isZeroCopyAhb = isAhb
            )
        }
        if (resized) {
            onFramebufferResized?.invoke(w, h)
        }
        if (conn && seq > 0) {
            logHostDiagIfMilestone(handle, forceLog = false)
        }
        return true
    }

    private fun startMonitorLoop() {
        monitorJob?.cancel()
        val startedAtMs = System.currentTimeMillis()
        monitorJob = scope.launch {
            runCatching {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
            }
            val pollBuf = IntArray(5)

            while (isActive && !stoppedByCaller && nativeHandle != 0L) {
                val handle = nativeHandle
                if (handle == 0L || stoppedByCaller) break
                if (pollAndPublishNativeState(handle, pollBuf)) {
                    val conn = pollBuf[0] != 0
                    if (!conn && !stoppedByCaller && !announcedConnect.get() &&
                        System.currentTimeMillis() - startedAtMs >= connectTimeoutMs
                    ) {
                        triggerFallback(
                            "SnapQGE socket timed out after ${connectTimeoutMs}ms (binary may be stock QEMU) — switching to VNC"
                        )
                        break
                    }
                }
                val pollDelayMs = when {
                    !announcedConnect.get() -> 16L
                    _state.value.targetRefreshHz >= 90 -> 8L
                    _state.value.targetRefreshHz >= 60 -> 10L
                    else -> 16L
                }
                delay(pollDelayMs)
            }
        }
    }

    private fun triggerFallback(reason: String) {
        if (stoppedByCaller) return
        if (fallbackFired.compareAndSet(false, true)) {
            _state.value = _state.value.copy(
                active = false,
                connected = false,
                fallbackTriggered = true,
                fallbackReason = reason
            )
            onStatusLog("[SNAPVM-QGE] $reason")
            onFallbackToVnc(reason)
        }
    }

    fun bindSurface(surface: Surface?, width: Int, height: Int): Boolean {
        if (surface != null && !surface.isValid) {
            return false
        }
        synchronized(surfaceBindLock) {
            return withNativeHandle(false) { handle ->
                val ok = runCatching {
                    NativeDisplayJniBridge.nativeBindSurface(
                        handle,
                        surface,
                        width.coerceAtLeast(1),
                        height.coerceAtLeast(1)
                    )
                }.getOrDefault(false)
                surfaceBound = (surface != null && ok)
                ok
            }
        }
    }

    fun presentPendingFrame(dstLeft: Int, dstTop: Int, dstRight: Int, dstBottom: Int): Int {
        if (!surfaceBound || !isConnected) return 0
        var activeHandle = 0L
        val presented = withNativeHandle(0) { handle ->
            if (!surfaceBound || !isConnected) {
                0
            } else {
                activeHandle = handle
                runCatching {
                    NativeDisplayJniBridge.nativeQgePresentPending(handle, dstLeft, dstTop, dstRight, dstBottom)
                }.getOrDefault(0)
            }
        }
        if (activeHandle != 0L && presented > 0) {
            synchronized(pollLock) {
                pollAndPublishNativeState(activeHandle, pollScratch)
            }
            logHostDiagIfMilestone(activeHandle, forceLog = false)
        }
        return presented
    }

    fun reapplyLastFrame(dstLeft: Int, dstTop: Int, dstRight: Int, dstBottom: Int): Int {
        if (!surfaceBound || !isConnected) return 0
        var activeHandle = 0L
        val presented = withNativeHandle(0) { handle ->
            if (!surfaceBound || !isConnected) {
                0
            } else {
                activeHandle = handle
                runCatching {
                    NativeDisplayJniBridge.nativeQgeReapplyLastFrame(handle, dstLeft, dstTop, dstRight, dstBottom)
                }.getOrDefault(0)
            }
        }
        if (activeHandle != 0L) {
            synchronized(pollLock) {
                pollAndPublishNativeState(activeHandle, pollScratch)
            }
            if (presented > 0) {
                val nowMs = System.currentTimeMillis()
                val shouldLogResume = synchronized(pollLock) {
                    val allow = shouldLogResumeReapply(
                        seq = presented,
                        lastLoggedSeq = lastLoggedResumeReapplySeq,
                        nowMs = nowMs,
                        lastLoggedMs = lastLoggedResumeReapplyMs
                    )
                    if (allow) {
                        lastLoggedResumeReapplySeq = presented
                        lastLoggedResumeReapplyMs = nowMs
                    }
                    allow
                }
                if (shouldLogResume) {
                    logHostDiagIfMilestone(activeHandle, forceLog = true, phase = "resume_reapply")
                }
            }
        }
        return presented
    }

    /**
     * Copies the latest 2D-memfd RGBA frame directly into a reusable [Bitmap] (`ARGB_8888`)
     * so `NativeDisplaySurfaceView` can present it through `holder.lockHardwareCanvas()` without
     * child `ASurfaceControl` occlusion or `ANativeWindow_lock` producer conflicts on Android 17.
     */
    fun copyLatestShmInto(targetBitmap: Bitmap, forceCopy: Boolean = false): Int {
        if (!isConnected || targetBitmap.isRecycled) return 0
        var activeHandle = 0L
        val seq = synchronized(pollLock) {
            withNativeHandle(0) { handle ->
                if (targetBitmap.isRecycled) {
                    0
                } else {
                    activeHandle = handle
                    runCatching {
                        NativeDisplayJniBridge.nativeQgeCopyLatestShmToBitmap(handle, targetBitmap, forceCopy, shmInfoScratch)
                    }.getOrDefault(0)
                }
            }
        }
        if (seq > 0 && activeHandle != 0L) {
            synchronized(pollLock) {
                pollAndPublishNativeState(activeHandle, pollScratch)
            }
            logHostDiagIfMilestone(activeHandle, forceLog = false)
        }
        return seq
    }

    fun currentFramebufferSize(): Pair<Int, Int> {
        val handle = nativeHandle
        if (handle != 0L && _state.value.active) {
            synchronized(pollLock) {
                pollAndPublishNativeState(handle, pollScratch)
            }
        }
        val st = _state.value
        val w = st.fbWidth.takeIf { it > 0 } ?: initialFallbackWidth
        val h = st.fbHeight.takeIf { it > 0 } ?: initialFallbackHeight
        return w to h
    }

    /**
     * Flushes pending AHardwareBuffer slots and releases SurfaceControl on the Android host
     * BEFORE dispatching QMP `system_reset`, preventing any race against freed guest buffers.
     */
    fun notifyVmResetDrain() {
        val drained = withNativeHandle(false) { handle ->
            runCatching {
                NativeDisplayJniBridge.nativeQgeFlushForVmReset(handle)
                true
            }.getOrDefault(false)
        }
        if (!drained) return
        lastLoggedPathAhb = null
        onStatusLog("[SNAPVM-QGE] Drained host AHB/SurfaceControl state prior to VM reset")
    }

    fun sendPointerEvent(buttonMask: Int, x: Int, y: Int): Boolean {
        if (!isConnected) return false
        val (fbW, fbH) = currentFramebufferSize()
        val cx = x.coerceIn(0, (fbW - 1).coerceAtLeast(0))
        val cy = y.coerceIn(0, (fbH - 1).coerceAtLeast(0))
        lastPointerX = cx
        lastPointerY = cy
        lastButtonMask = buttonMask
        val sent = withNativeHandle(false) { handle ->
            runCatching {
                NativeDisplayJniBridge.nativeQgeSendPointer(handle, cx, cy, fbW, fbH, buttonMask, false)
            }.getOrDefault(false)
        }
        if (sent && loggedFirstInput.compareAndSet(false, true)) {
            onStatusLog("[SNAPVM-QGE-INPUT] host pointer routed (abs ${cx},${cy} in ${fbW}x${fbH}, btn=0x${buttonMask.toString(16)})")
        }
        return sent
    }

    fun sendRelativePointer(dx: Int, dy: Int, buttonMask: Int = lastButtonMask): Boolean {
        if (!isConnected) return false
        lastButtonMask = buttonMask
        val sent = withNativeHandle(false) { handle ->
            runCatching {
                NativeDisplayJniBridge.nativeQgeSendPointer(handle, dx, dy, 0, 0, buttonMask, true)
            }.getOrDefault(false)
        }
        if (sent && loggedFirstInput.compareAndSet(false, true)) {
            onStatusLog("[SNAPVM-QGE-INPUT] host pointer routed (rel ${dx},${dy}, btn=0x${buttonMask.toString(16)})")
        }
        return sent
    }

    fun setPointerButtonState(buttonBit: Int, pressed: Boolean): Boolean {
        val next = if (pressed) lastButtonMask or buttonBit else lastButtonMask and buttonBit.inv()
        return sendPointerEvent(next, lastPointerX, lastPointerY)
    }

    fun sendKeyEvent(keysym: Int, down: Boolean): Boolean {
        if (!isConnected) return false
        return withNativeHandle(false) { handle ->
            runCatching {
                NativeDisplayJniBridge.nativeQgeSendKey(handle, keysym, down)
            }.getOrDefault(false)
        }
    }

    fun setRefreshRate(hz: Int) {
        val qgePacketHz = if (hz > 120) hz.coerceIn(30, 240) else normalizeRefreshRateHz(hz)
        val stateHz = normalizeRefreshRateHz(hz)
        _state.value = _state.value.copy(targetRefreshHz = if (hz > 120) qgePacketHz else stateHz)
        if (isConnected) {
            withNativeHandle(false) { handle ->
                runCatching { NativeDisplayJniBridge.nativeQgeSetRefreshRate(handle, qgePacketHz) }.getOrDefault(false)
            }
        }
    }

    /**
     * Propagates the active Android display frame-rate hint (`30..240 Hz`) directly onto
     * the child `"SnapQGE"` and `"SnapQGE-Cursor"` `ASurfaceControl` layers so Samsung LTPO
     * panels stay locked to smooth 60/120/240 Hz pacing.
     */
    fun setDisplayFrameRateHint(hz: Int, seamlessOnly: Boolean = true) {
        val clamped = hz.coerceIn(30, 240)
        withNativeHandle(Unit) { handle ->
            runCatching {
                NativeDisplayJniBridge.nativeQgeSetDisplayFrameRateHint(handle, clamped, seamlessOnly)
            }
        }
    }

    /**
     * Switches between `3D-AHB -> 2D-memfd` (auto) and `2D-memfd Safe` live at runtime
     * without restarting the isolated QEMU child process.
     */
    fun setAhbDirectEnabledLive(enabled: Boolean): Boolean {
        var activeHandle = 0L
        val ok = withNativeHandle(false) { handle ->
            activeHandle = handle
            runCatching {
                NativeDisplayJniBridge.nativeQgeSetAhbEnabled(handle, enabled)
                true
            }.getOrDefault(false)
        }
        if (ok && activeHandle != 0L) {
            lastLoggedPathAhb = null
            loggedHostFirstFrame.set(false)
            loggedHostNonZeroFrame.set(false)
            lastLoggedHostPresentMode = -1
            onStatusLog(
                "[SNAPVM-QGE] Live display path switched -> " +
                    if (enabled) "Auto (3D-AHB -> 2D-memfd)" else "2D-memfd Safe"
            )
            pollAndPublishNativeState(activeHandle, IntArray(5))
        }
        return ok
    }

    /**
     * Immediately re-polls native framebuffer dimensions and dispatches [onFramebufferResized]
     * so Direct Touch / Trackpad coordinate calibration snaps into alignment right away.
     */
    fun resyncFramebufferGeometry(): Pair<Int, Int> {
        val handle = nativeHandle
        if (handle != 0L) {
            lastReportedFbW = 0
            lastReportedFbH = 0
            pollAndPublishNativeState(handle, IntArray(5))
        }
        val size = currentFramebufferSize()
        if (size.first > 0 && size.second > 0) {
            onFramebufferResized?.invoke(size.first, size.second)
        }
        return size
    }

    fun stop() {
        stoppedByCaller = true
        monitorJob?.cancel()
        monitorJob = null
        val writeLock = hostRwLock.writeLock()
        writeLock.lock()
        try {
            surfaceBound = false
            val handle = nativeHandle
            nativeHandle = 0L
            if (handle != 0L) {
                runCatching { NativeDisplayJniBridge.nativeQgeStopServer(handle) }
                runCatching { NativeDisplayJniBridge.nativeDestroyHost(handle) }
            }
        } finally {
            writeLock.unlock()
        }
        _state.value = _state.value.copy(active = false, connected = false)
    }
}
