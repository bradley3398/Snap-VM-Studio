package com.ruralerides.snapvm.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

data class UsbOtgDeviceInfo(
    val deviceId: Int,
    val deviceName: String,
    val productName: String,
    val manufacturerName: String,
    val vendorId: Int,
    val productId: Int,
    val deviceClass: Int,
    val classLabel: String,
    val interfaceCount: Int,
    val hasPermission: Boolean
) {
    val vidPidHex: String
        get() = String.format(Locale.US, "%04X:%04X", vendorId, productId)

    val displayLabel: String
        get() = "$productName ($vidPidHex)"
}

/**
 * Inspects real connected USB OTG peripherals via Android [UsbManager] and manages
 * explicit OS permission grants for non-root OTG passthrough diagnostics & HID forwarding.
 */
class UsbOtgHelper(private val context: Context) {

    companion object {
        const val ACTION_USB_PERMISSION = "com.ruralerides.snapvm.USB_PERMISSION"

        fun usbClassLabel(deviceClass: Int): String = when (deviceClass) {
            UsbConstants.USB_CLASS_PER_INTERFACE -> "Interface-Defined (HID/Game/Composite)"
            UsbConstants.USB_CLASS_AUDIO -> "USB Audio"
            UsbConstants.USB_CLASS_COMM -> "CDC / Serial"
            UsbConstants.USB_CLASS_HID -> "HID (Gamepad/Keyboard/Mouse)"
            UsbConstants.USB_CLASS_MASS_STORAGE -> "Mass Storage (UASP/BOT)"
            UsbConstants.USB_CLASS_HUB -> "USB Hub"
            UsbConstants.USB_CLASS_VIDEO -> "UVC Video"
            UsbConstants.USB_CLASS_WIRELESS_CONTROLLER -> "Wireless Controller"
            UsbConstants.USB_CLASS_VENDOR_SPEC -> "Vendor-Specific"
            else -> "Class $deviceClass"
        }
    }

    private val appContext: Context = context.applicationContext ?: context
    private val usbManager: UsbManager? =
        appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val activeReceivers = ConcurrentHashMap<Int, Pair<BroadcastReceiver, Runnable>>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun release() {
        val snapshot = activeReceivers.keys.toList()
        for (id in snapshot) {
            activeReceivers.remove(id)?.let { (rx, timeoutRunnable) ->
                mainHandler.removeCallbacks(timeoutRunnable)
                runCatching { appContext.unregisterReceiver(rx) }
            }
        }
    }

    fun enumerateDevices(): List<UsbOtgDeviceInfo> {
        val mgr = usbManager ?: return emptyList()
        return mgr.deviceList.values
            .sortedBy { it.deviceId }
            .map { dev -> toDeviceInfo(mgr, dev) }
    }

    private fun toDeviceInfo(mgr: UsbManager, dev: UsbDevice): UsbOtgDeviceInfo {
        val prod = dev.productName?.takeIf { it.isNotBlank() } ?: "USB Device (${dev.deviceId})"
        val mfg = dev.manufacturerName?.takeIf { it.isNotBlank() } ?: "Unknown Vendor"
        val primaryClass = if (dev.deviceClass == UsbConstants.USB_CLASS_PER_INTERFACE && dev.interfaceCount > 0) {
            dev.getInterface(0).interfaceClass
        } else {
            dev.deviceClass
        }
        return UsbOtgDeviceInfo(
            deviceId = dev.deviceId,
            deviceName = dev.deviceName,
            productName = prod,
            manufacturerName = mfg,
            vendorId = dev.vendorId,
            productId = dev.productId,
            deviceClass = primaryClass,
            classLabel = usbClassLabel(primaryClass),
            interfaceCount = dev.interfaceCount,
            hasPermission = mgr.hasPermission(dev)
        )
    }

    fun requestUsbPermission(deviceId: Int, onResult: (Boolean) -> Unit): Boolean {
        val mgr = usbManager ?: return false
        val target = mgr.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: return false
        if (mgr.hasPermission(target)) {
            onResult(true)
            return true
        }
        // Clean up any stale pending permission receiver for this device first.
        activeReceivers.remove(deviceId)?.let { (oldRx, oldTimeout) ->
            mainHandler.removeCallbacks(oldTimeout)
            runCatching { appContext.unregisterReceiver(oldRx) }
        }
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(appContext, deviceId, intent, flags)
        val completed = AtomicBoolean(false)
        lateinit var timeoutRunnable: Runnable
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, rxIntent: Intent?) {
                if (rxIntent?.action == ACTION_USB_PERMISSION) {
                    if (!completed.compareAndSet(false, true)) return
                    activeReceivers.remove(deviceId)
                    mainHandler.removeCallbacks(timeoutRunnable)
                    runCatching { appContext.unregisterReceiver(this) }
                    val granted = rxIntent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    onResult(granted || mgr.hasPermission(target))
                }
            }
        }
        timeoutRunnable = Runnable {
            if (completed.compareAndSet(false, true)) {
                activeReceivers.remove(deviceId)
                runCatching { appContext.unregisterReceiver(receiver) }
                onResult(mgr.hasPermission(target))
            }
        }
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(receiver, filter)
            }
            true
        }.getOrDefault(false)
        if (!registered) {
            onResult(false)
            return false
        }
        activeReceivers[deviceId] = receiver to timeoutRunnable
        mainHandler.postDelayed(timeoutRunnable, 60_000L)
        val requested = runCatching {
            mgr.requestPermission(target, pi)
            true
        }.getOrDefault(false)
        if (!requested) {
            if (completed.compareAndSet(false, true)) {
                activeReceivers.remove(deviceId)
                mainHandler.removeCallbacks(timeoutRunnable)
                runCatching { appContext.unregisterReceiver(receiver) }
            }
            onResult(false)
            return false
        }
        return true
    }

    fun requestPermissionForDevice(
        deviceId: Int,
        onResult: (UsbOtgDeviceInfo, Boolean) -> Unit
    ): Boolean {
        val mgr = usbManager ?: return false
        val target = mgr.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: return false
        val info = toDeviceInfo(mgr, target)
        return requestUsbPermission(deviceId) { granted ->
            onResult(info, granted)
        }
    }

    /**
     * Opens an already-permitted Android USB device via [UsbManager.openDevice] and returns
     * its connection + raw file descriptor for `libusb_wrap_sys_device()` (never scans `/dev/bus/usb`).
     */
    fun openDeviceFd(deviceId: Int): Pair<android.hardware.usb.UsbDeviceConnection?, Int> {
        val mgr = usbManager ?: return null to -1
        val target = mgr.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: return null to -1
        if (!mgr.hasPermission(target)) return null to -1
        val conn = runCatching { mgr.openDevice(target) }.getOrNull() ?: return null to -1
        return conn to conn.fileDescriptor
    }
}

/**
 * Opt-in descriptor for one attached Android USB OTG device forwarded to QEMU via
 * `-chardev socket` + `-device usb-redir`. Non-USB launches keep this list empty.
 */
data class AttachedUsbRedirDevice(
    val deviceId: Int,
    val vidPidHex: String,
    val socketPath: String,
    val displayLabel: String
)

/**
 * JNI wrapper around `app/src/main/cpp/snap_usbredir_bridge.cpp` (`libsnapvm_core.so`).
 * Enforces `LIBUSB_OPTION_NO_DEVICE_DISCOVERY` before `libusb_init()` and `libusb_wrap_sys_device()`
 * for unrooted Android USB OTG redirection.
 */
object SnapUsbRedirNativeBridge {
    private val loadAttempted = AtomicBoolean(false)
    @Volatile
    private var loaded: Boolean = false
    @Volatile
    private var loadError: String? = null

    fun ensureLoaded(): Boolean {
        if (loadAttempted.compareAndSet(false, true)) {
            runCatching {
                System.loadLibrary("snapvm_core")
                loaded = true
            }.onFailure { err ->
                loadError = "Failed to load libsnapvm_core.so: ${err.message}"
                loaded = false
            }
        }
        return loaded
    }

    fun getLoadError(): String? = loadError

    fun startBridge(socketPath: String, androidUsbFd: Int, label: String): Result<Long> {
        if (!ensureLoaded()) {
            return Result.failure(IllegalStateException(loadError ?: "snapvm_core unavailable"))
        }
        val handle = nativeStartBridge(socketPath, androidUsbFd, label)
        if (handle == 0L) {
            return Result.failure(IllegalStateException("nativeStartBridge returned 0 for $label (fd=$androidUsbFd)"))
        }
        val err = nativeGetLastError(handle)
        if (err.isNotBlank() && !nativeIsRunning(handle)) {
            nativeStopBridge(handle)
            return Result.failure(IllegalStateException(err))
        }
        return Result.success(handle)
    }

    fun getLastError(handle: Long): String = if (loaded && handle != 0L) nativeGetLastError(handle) else ""

    fun isRunning(handle: Long): Boolean = loaded && handle != 0L && nativeIsRunning(handle)

    fun stopBridge(handle: Long) {
        if (loaded && handle != 0L) {
            nativeStopBridge(handle)
        }
    }

    external fun nativeStartBridge(socketPath: String, androidUsbFd: Int, label: String): Long
    external fun nativeGetLastError(handle: Long): String
    external fun nativeIsRunning(handle: Long): Boolean
    external fun nativeStopBridge(handle: Long)
}

/**
 * Stateless + stateful mapper converting virtual on-screen gamepad controls and physical
 * Android USB OTG / Bluetooth game controller inputs into RFB X11 keysyms & pointer deltas.
 */
class GamepadControllerMapper(
    private val sendKey: (keysym: Int, down: Boolean) -> Unit,
    private val sendMouseDelta: (dx: Float, dy: Float) -> Unit,
    private val sendMouseButton: (buttonBit: Int, down: Boolean) -> Unit
) {
    private val activeKeys = mutableSetOf<Int>()

    companion object {
        const val KEY_W = 0x0077
        const val KEY_A = 0x0061
        const val KEY_S = 0x0073
        const val KEY_D = 0x0064
        const val KEY_E = 0x0065
        const val KEY_F = 0x0066
        const val KEY_SPACE = 0x0020
        const val KEY_SHIFT_L = 0xFFE1
        const val KEY_CTRL_L = 0xFFE3
        const val KEY_ENTER = 0xFF0D
        const val KEY_ESC = 0xFF1B
        const val KEY_TAB = 0xFF09
        const val KEY_UP = 0xFF52
        const val KEY_DOWN = 0xFF54
        const val KEY_LEFT = 0xFF51
        const val KEY_RIGHT = 0xFF53

        fun mapPhysicalKeyCodeToKeysym(keyCode: Int, useWasd: Boolean = true): Int? = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (useWasd) KEY_W else KEY_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> if (useWasd) KEY_S else KEY_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> if (useWasd) KEY_A else KEY_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (useWasd) KEY_D else KEY_RIGHT
            KeyEvent.KEYCODE_BUTTON_A -> KEY_SPACE
            KeyEvent.KEYCODE_BUTTON_B -> KEY_CTRL_L
            KeyEvent.KEYCODE_BUTTON_X -> KEY_E
            KeyEvent.KEYCODE_BUTTON_Y -> KEY_F
            KeyEvent.KEYCODE_BUTTON_L1 -> KEY_SHIFT_L
            KeyEvent.KEYCODE_BUTTON_START -> KEY_ESC
            KeyEvent.KEYCODE_BUTTON_SELECT -> KEY_TAB
            KeyEvent.KEYCODE_BUTTON_THUMBL -> KEY_SHIFT_L
            KeyEvent.KEYCODE_BUTTON_THUMBR -> KEY_CTRL_L
            else -> null
        }

        fun axisToDirections(axisX: Float, axisY: Float, deadzone: Float = 0.35f): Int {
            var mask = 0
            if (axisX < -deadzone) mask = mask or 1 // left
            if (axisX > deadzone) mask = mask or 2  // right
            if (axisY < -deadzone) mask = mask or 4 // up
            if (axisY > deadzone) mask = mask or 8  // down
            return mask
        }
    }

    fun setVirtualKeyState(keysym: Int, down: Boolean) {
        if (down) {
            if (activeKeys.add(keysym)) sendKey(keysym, true)
        } else {
            if (activeKeys.remove(keysym)) sendKey(keysym, false)
        }
    }

    fun handlePhysicalKeyEvent(event: KeyEvent, useWasd: Boolean = true): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BUTTON_R1) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                sendMouseButton(1, true)
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                sendMouseButton(1, false)
                return true
            }
        }
        if (code == KeyEvent.KEYCODE_BUTTON_R2 || code == KeyEvent.KEYCODE_BUTTON_L2) {
            val btnBit = if (code == KeyEvent.KEYCODE_BUTTON_R2) 4 else 1
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                sendMouseButton(btnBit, true)
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                sendMouseButton(btnBit, false)
                return true
            }
        }
        val sym = mapPhysicalKeyCodeToKeysym(code, useWasd) ?: return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) setVirtualKeyState(sym, true)
                true
            }
            KeyEvent.ACTION_UP -> {
                setVirtualKeyState(sym, false)
                true
            }
            else -> false
        }
    }

    private var leftTriggerActive = false
    private var rightTriggerActive = false

    fun handlePhysicalMotionEvent(event: MotionEvent, useWasd: Boolean = true): Boolean {
        fun safeAxis(axis: Int): Float = event.getAxisValue(axis).let { if (it.isFinite()) it else 0f }
        val lsX = safeAxis(MotionEvent.AXIS_X)
        val lsY = safeAxis(MotionEvent.AXIS_Y)
        val hatX = safeAxis(MotionEvent.AXIS_HAT_X)
        val hatY = safeAxis(MotionEvent.AXIS_HAT_Y)
        val effectiveX = if (abs(hatX) > abs(lsX)) hatX else lsX
        val effectiveY = if (abs(hatY) > abs(lsY)) hatY else lsY

        val mask = axisToDirections(effectiveX, effectiveY)
        setVirtualKeyState(if (useWasd) KEY_A else KEY_LEFT, (mask and 1) != 0)
        setVirtualKeyState(if (useWasd) KEY_D else KEY_RIGHT, (mask and 2) != 0)
        setVirtualKeyState(if (useWasd) KEY_W else KEY_UP, (mask and 4) != 0)
        setVirtualKeyState(if (useWasd) KEY_S else KEY_DOWN, (mask and 8) != 0)

        val rsX = safeAxis(MotionEvent.AXIS_Z)
        val rsY = safeAxis(MotionEvent.AXIS_RZ)
        if (abs(rsX) > 0.18f || abs(rsY) > 0.18f) {
            sendMouseDelta(rsX * 14f, rsY * 14f)
        }

        val lt = maxOf(safeAxis(MotionEvent.AXIS_LTRIGGER), safeAxis(MotionEvent.AXIS_BRAKE))
        val rt = maxOf(safeAxis(MotionEvent.AXIS_RTRIGGER), safeAxis(MotionEvent.AXIS_GAS))
        val ltNow = lt > 0.35f
        val rtNow = rt > 0.35f
        if (ltNow != leftTriggerActive) {
            leftTriggerActive = ltNow
            sendMouseButton(1, ltNow)
        }
        if (rtNow != rightTriggerActive) {
            rightTriggerActive = rtNow
            sendMouseButton(4, rtNow)
        }
        return true
    }

    fun releaseAll() {
        val snapshot = activeKeys.toList()
        activeKeys.clear()
        snapshot.forEach { sendKey(it, false) }
        if (leftTriggerActive) {
            leftTriggerActive = false
            sendMouseButton(1, false)
        }
        if (rightTriggerActive) {
            rightTriggerActive = false
            sendMouseButton(4, false)
        }
    }
}

/**
 * Live Android Microphone Audio Input Bridge using [AudioRecord] (16 kHz / 16-bit mono PCM).
 * Strictly gated on user opt-in and Android runtime `RECORD_AUDIO` permission.
 */
class AndroidAudioInputBridge(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel.asStateFlow()
    val inputLevel: StateFlow<Float> get() = micLevel

    private val _capturedBytes = MutableStateFlow(0L)
    val capturedBytes: StateFlow<Long> = _capturedBytes.asStateFlow()

    private val _statusText = MutableStateFlow("Microphone off (tap to enable opt-in capture)")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private var captureJob: Job? = null

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun startCapture(outputPcmFile: File? = null): Boolean {
        if (!hasRecordAudioPermission()) {
            _statusText.value = "Microphone permission required"
            return false
        }
        if (_isCapturing.value) return true

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (e: Exception) {
            _statusText.value = "AudioRecord unavailable: ${e.message ?: e.javaClass.simpleName}"
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            _statusText.value = "AudioRecord failed to initialize"
            return false
        }

        val targetFile = outputPcmFile ?: File(
            File(context.cacheDir, "audio"),
            "snapvm_mic_in.pcm"
        )

        _isCapturing.value = true
        _capturedBytes.value = 0L
        _statusText.value = "Live Mic 16kHz PCM (${targetFile.name})"

        captureJob = scope.launch(Dispatchers.IO) {
            val shortBuf = ShortArray(minBuf / 2)
            val byteBuf = ByteArray(shortBuf.size * 2)
            var rollingWritten = 0L
            var out: FileOutputStream? = null
            try {
                targetFile.parentFile?.mkdirs()
                if (runCatching { Files.isSymbolicLink(targetFile.toPath()) }.getOrDefault(false)) {
                    targetFile.delete()
                }
                var stream = FileOutputStream(targetFile, false)
                out = stream
                recorder.startRecording()
                while (isActive && _isCapturing.value) {
                    val readSamples = recorder.read(shortBuf, 0, shortBuf.size)
                    if (readSamples > 0) {
                        var sumSq = 0.0
                        for (i in 0 until readSamples) {
                            val s = shortBuf[i].toInt()
                            sumSq += s.toDouble() * s.toDouble()
                            byteBuf[i * 2] = (s and 0xFF).toByte()
                            byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                        }
                        val rms = sqrt(sumSq / readSamples) / 32768.0
                        _micLevel.value = (rms.toFloat() * 3.5f).coerceIn(0f, 1f)
                        val bytesNow = readSamples * 2
                        stream.write(byteBuf, 0, bytesNow)
                        rollingWritten += bytesNow
                        _capturedBytes.value += bytesNow
                        if (rollingWritten >= 1024L * 1024L) {
                            // Keep rolling buffer capped at 1 MB so cache never bloats
                            stream.close()
                            stream = FileOutputStream(targetFile, false)
                            out = stream
                            rollingWritten = 0L
                        }
                    }
                }
            } catch (e: Exception) {
                _statusText.value = "Mic stream stopped: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                try {
                    recorder.stop()
                } catch (_: Exception) {
                }
                try {
                    recorder.release()
                } catch (_: Exception) {
                }
                try {
                    out?.close()
                } catch (_: Exception) {
                }
                _micLevel.value = 0f
                _isCapturing.value = false
            }
        }
        return true
    }

    fun stopCapture() {
        _isCapturing.value = false
        captureJob?.cancel()
        captureJob = null
        _micLevel.value = 0f
        _statusText.value = "Microphone off"
    }
}
