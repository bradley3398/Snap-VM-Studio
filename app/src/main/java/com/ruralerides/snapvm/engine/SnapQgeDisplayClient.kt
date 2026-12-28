package com.ruralerides.snapvm.engine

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
    private val connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    private val onStatusLog: (String) -> Unit = {},
    private val onFallbackToVnc: (String) -> Unit = {}
) {
    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 4500L
        val SUPPORTED_REFRESH_RATES_HZ = listOf(30, 60, 90, 120)

        fun normalizeRefreshRateHz(hz: Int): Int {
            return when {
                hz <= 38 -> 30
                hz <= 75 -> 60
                hz <= 105 -> 90
                else -> 120
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(
        SnapQgeDisplayState(targetRefreshHz = normalizeRefreshRateHz(initialRefreshHz))
    )
    val state: StateFlow<SnapQgeDisplayState> = _state.asStateFlow()

    private val hostLock = Any()
    @Volatile
    private var nativeHandle: Long = 0L
    @Volatile
    private var lastPointerX: Int = 0
    @Volatile
    private var lastPointerY: Int = 0
    @Volatile
    private var lastButtonMask: Int = 0
    @Volatile
    private var surfaceBound: Boolean = false
    private val fallbackFired = AtomicBoolean(false)
    private var monitorJob: Job? = null

    val isConnected: Boolean
        get() = _state.value.connected && !_state.value.fallbackTriggered

    fun start(initialWidth: Int = 1280, initialHeight: Int = 720): Boolean {
        if (!NativeDisplayJniBridge.isNativeLoaded) {
            triggerFallback("libsnapvm_core.so not loaded — falling back to VNC")
            return false
        }
        val sockFile = File(socketPath)
        runCatching { sockFile.parentFile?.mkdirs() }
        synchronized(hostLock) {
            if (nativeHandle != 0L) {
                NativeDisplayJniBridge.nativeDestroyHost(nativeHandle)
                nativeHandle = 0L
            }
            val handle = runCatching {
                NativeDisplayJniBridge.nativeCreateHost(
                    initialWidth.coerceAtLeast(320),
                    initialHeight.coerceAtLeast(240)
                )
            }.getOrDefault(0L)
            if (handle == 0L) {
                triggerFallback("nativeCreateHost failed — falling back to VNC")
                return false
            }
            val started = runCatching {
                NativeDisplayJniBridge.nativeQgeStartServer(handle, socketPath)
            }.getOrDefault(false)
            if (!started) {
                NativeDisplayJniBridge.nativeDestroyHost(handle)
                triggerFallback("SnapQGE AF_UNIX socket bind failed ($socketPath) — falling back to VNC")
                return false
            }
            nativeHandle = handle
        }
        fallbackFired.set(false)
        _state.value = _state.value.copy(
            active = true,
            connected = false,
            fallbackTriggered = false,
            fallbackReason = null
        )
        onStatusLog("[SNAPVM-QGE] Listening for zero-copy frames on $socketPath (${_state.value.targetRefreshHz} Hz)")
        startMonitorLoop()
        return true
    }

    private fun startMonitorLoop() {
        monitorJob?.cancel()
        val startedAtMs = System.currentTimeMillis()
        monitorJob = scope.launch {
            val pollBuf = IntArray(5)
            var lastLoggedW = 0
            var lastLoggedH = 0
            var lastLoggedAhb = false
            var announcedConnect = false

            while (isActive && nativeHandle != 0L) {
                val handle = nativeHandle
                if (handle == 0L) break
                val ok = runCatching {
                    NativeDisplayJniBridge.nativeQgePollState(handle, pollBuf)
                }.getOrDefault(false)
                if (ok) {
                    val conn = pollBuf[0] != 0
                    val w = pollBuf[1]
                    val h = pollBuf[2]
                    val seq = pollBuf[3]
                    val isAhb = pollBuf[4] != 0
                    if (conn && !announcedConnect) {
                        announcedConnect = true
                        onStatusLog("[SNAPVM-QGE] Zero-copy native display connected (QEMU child process isolated)")
                        setRefreshRate(_state.value.targetRefreshHz)
                    }
                    if (w > 0 && h > 0 && (w != lastLoggedW || h != lastLoggedH || isAhb != lastLoggedAhb)) {
                        val modeLabel = if (isAhb) "3D-AHB-ZeroCopy" else "2D-memfd-ZeroCopy"
                        onStatusLog("[SNAPVM-QGE] Active frame geometry ${w}x${h} path=$modeLabel")
                        lastLoggedW = w
                        lastLoggedH = h
                        lastLoggedAhb = isAhb
                    }
                    _state.value = _state.value.copy(
                        connected = conn,
                        fbWidth = w,
                        fbHeight = h,
                        frameSeq = seq,
                        isZeroCopyAhb = isAhb
                    )
                    if (!conn && !announcedConnect &&
                        System.currentTimeMillis() - startedAtMs >= connectTimeoutMs
                    ) {
                        triggerFallback(
                            "SnapQGE socket timed out after ${connectTimeoutMs}ms (binary may be stock QEMU) — switching to VNC"
                        )
                        break
                    }
                }
                delay(50L)
            }
        }
    }

    private fun triggerFallback(reason: String) {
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
        synchronized(hostLock) {
            val handle = nativeHandle
            if (handle == 0L) return false
            val ok = runCatching {
                NativeDisplayJniBridge.nativeBindSurface(
                    handle,
                    surface,
                    width.coerceAtLeast(1),
                    height.coerceAtLeast(1)
                )
            }.getOrDefault(false)
            surfaceBound = (surface != null && ok)
            return ok
        }
    }

    fun presentPendingFrame(dstLeft: Int, dstTop: Int, dstRight: Int, dstBottom: Int): Int {
        val handle = nativeHandle
        if (handle == 0L || !surfaceBound || !isConnected) return 0
        return runCatching {
            NativeDisplayJniBridge.nativeQgePresentPending(handle, dstLeft, dstTop, dstRight, dstBottom)
        }.getOrDefault(0)
    }

    fun currentFramebufferSize(): Pair<Int, Int> {
        val st = _state.value
        val w = st.fbWidth.takeIf { it > 0 } ?: 1280
        val h = st.fbHeight.takeIf { it > 0 } ?: 720
        return w to h
    }

    fun sendPointerEvent(buttonMask: Int, x: Int, y: Int): Boolean {
        val handle = nativeHandle
        if (handle == 0L || !isConnected) return false
        val (fbW, fbH) = currentFramebufferSize()
        val cx = x.coerceIn(0, (fbW - 1).coerceAtLeast(0))
        val cy = y.coerceIn(0, (fbH - 1).coerceAtLeast(0))
        lastPointerX = cx
        lastPointerY = cy
        lastButtonMask = buttonMask
        return runCatching {
            NativeDisplayJniBridge.nativeQgeSendPointer(handle, cx, cy, fbW, fbH, buttonMask, false)
        }.getOrDefault(false)
    }

    fun sendRelativePointer(dx: Int, dy: Int, buttonMask: Int = lastButtonMask): Boolean {
        val handle = nativeHandle
        if (handle == 0L || !isConnected) return false
        lastButtonMask = buttonMask
        return runCatching {
            NativeDisplayJniBridge.nativeQgeSendPointer(handle, dx, dy, 0, 0, buttonMask, true)
        }.getOrDefault(false)
    }

    fun setPointerButtonState(buttonBit: Int, pressed: Boolean): Boolean {
        val next = if (pressed) lastButtonMask or buttonBit else lastButtonMask and buttonBit.inv()
        return sendPointerEvent(next, lastPointerX, lastPointerY)
    }

    fun sendKeyEvent(keysym: Int, down: Boolean): Boolean {
        val handle = nativeHandle
        if (handle == 0L || !isConnected) return false
        return runCatching {
            NativeDisplayJniBridge.nativeQgeSendKey(handle, keysym, down)
        }.getOrDefault(false)
    }

    fun setRefreshRate(hz: Int) {
        val normalized = normalizeRefreshRateHz(hz)
        _state.value = _state.value.copy(targetRefreshHz = normalized)
        val handle = nativeHandle
        if (handle != 0L && isConnected) {
            runCatching { NativeDisplayJniBridge.nativeQgeSetRefreshRate(handle, normalized) }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
        synchronized(hostLock) {
            surfaceBound = false
            val handle = nativeHandle
            nativeHandle = 0L
            if (handle != 0L) {
                runCatching { NativeDisplayJniBridge.nativeQgeStopServer(handle) }
                runCatching { NativeDisplayJniBridge.nativeDestroyHost(handle) }
            }
        }
        _state.value = _state.value.copy(active = false, connected = false)
    }
}
