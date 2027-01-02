package com.ruralerides.snapvm.engine

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class HwBridgeIoDisposition {
    BENIGN_STARTUP_WAIT,
    BENIGN_SHUTDOWN,
    REAL_ERROR
}

enum class HwBridgeConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class HwBridgeFrame(
    val msgType: Int,
    val flags: Int = 0,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HwBridgeFrame) return false
        return msgType == other.msgType && flags == other.flags && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = msgType
        result = 31 * result + flags
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/**
 * Rootless Host <-> Guest Hardware Bridge framing protocol (`com.snapvm.hwbridge.0`).
 *
 * Wire header (12 bytes, little-endian):
 * - `uint32` magic = `"SHWB"` (`0x53, 0x48, 0x57, 0x42`)
 * - `uint8`  version = `1`
 * - `uint8`  msgType (`0x01` host info, `0x02` battery, `0x03` clipboard host->guest,
 *            `0x04` gamepad XInput 20-byte LE packet, `0x05` clipboard guest->host, `0x7F` heartbeat)
 * - `uint16` flags = `0`
 * - `uint32` payloadLength (`0..MAX_PAYLOAD_BYTES`)
 */
object SnapHwBridgeProtocol {
    val MAGIC = byteArrayOf('S'.code.toByte(), 'H'.code.toByte(), 'W'.code.toByte(), 'B'.code.toByte())
    const val HEADER_BYTES = 12
    const val PROTOCOL_VERSION = 1
    const val MAX_PAYLOAD_BYTES = 32 * 1024
    const val MAX_CLIPBOARD_BYTES = 16 * 1024

    const val MSG_HOST_INFO = 0x01
    const val MSG_BATTERY = 0x02
    const val MSG_CLIPBOARD_SET = 0x03
    const val MSG_GAMEPAD_XINPUT = 0x04
    const val MSG_CLIPBOARD_GUEST = 0x05
    const val MSG_HEARTBEAT = 0x7F

    const val PORT_NAME = "com.snapvm.hwbridge.0"
    const val CHARDEV_ID = "hwbridge0"

    fun encodeFrame(msgType: Int, payload: ByteArray, flags: Int = 0): ByteArray {
        require(msgType in 0..0xFF) { "Invalid hwbridge msgType: $msgType" }
        require(payload.size <= MAX_PAYLOAD_BYTES) {
            "hwbridge payload too large: ${payload.size} > $MAX_PAYLOAD_BYTES"
        }
        val frame = ByteArray(HEADER_BYTES + payload.size)
        System.arraycopy(MAGIC, 0, frame, 0, 4)
        val header = ByteBuffer.wrap(frame, 4, 8).order(ByteOrder.LITTLE_ENDIAN)
        header.put(PROTOCOL_VERSION.toByte())
        header.put(msgType.toByte())
        header.putShort((flags and 0xFFFF).toShort())
        header.putInt(payload.size)
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, frame, HEADER_BYTES, payload.size)
        }
        return frame
    }

    fun readFrame(input: InputStream): HwBridgeFrame {
        val headerBuf = readExact(input, HEADER_BYTES)
        for (i in 0 until 4) {
            if (headerBuf[i] != MAGIC[i]) {
                throw IOException("Invalid hwbridge frame magic byte at index $i")
            }
        }
        val meta = ByteBuffer.wrap(headerBuf, 4, 8).order(ByteOrder.LITTLE_ENDIAN)
        val version = meta.get().toInt() and 0xFF
        if (version != PROTOCOL_VERSION) {
            throw IOException("Unsupported hwbridge protocol version=$version")
        }
        val msgType = meta.get().toInt() and 0xFF
        val flags = meta.short.toInt() and 0xFFFF
        val payloadLen = meta.int
        if (payloadLen < 0 || payloadLen > MAX_PAYLOAD_BYTES) {
            throw IOException("Invalid hwbridge payload length=$payloadLen (max=$MAX_PAYLOAD_BYTES)")
        }
        val payload = if (payloadLen > 0) readExact(input, payloadLen) else ByteArray(0)
        return HwBridgeFrame(msgType = msgType, flags = flags, payload = payload)
    }

    fun encodeHostInfoFrame(
        summary: SnapRealFirmwareEngine.HostHardwareSplashSummary,
        appVersion: String = "79.0.0"
    ): ByteArray {
        val json = buildString {
            append('{')
            append("\"deviceModel\":\"").append(escapeJsonString(summary.deviceModel)).append("\",")
            append("\"socModel\":\"").append(escapeJsonString(summary.socModel)).append("\",")
            append("\"gpu\":\"").append(escapeJsonString(summary.gpuSummary)).append("\",")
            append("\"totalRamMb\":").append(summary.totalRamMb).append(',')
            append("\"availableRamMb\":").append(summary.availableRamMb).append(',')
            append("\"appVersion\":\"").append(escapeJsonString(appVersion)).append('"')
            append('}')
        }
        return encodeFrame(MSG_HOST_INFO, json.toByteArray(Charsets.UTF_8))
    }

    fun encodeBatteryFrame(snapshot: HostBatterySnapshot): ByteArray {
        val json = buildString {
            append('{')
            append("\"levelPercent\":").append(snapshot.levelPercent).append(',')
            append("\"isCharging\":").append(snapshot.isCharging).append(',')
            append("\"plugSource\":\"").append(escapeJsonString(snapshot.plugSourceLabel)).append("\",")
            append("\"temperatureC\":").append(snapshot.temperatureC).append(',')
            append("\"timestampMs\":").append(snapshot.lastSyncedAtMs)
            append('}')
        }
        return encodeFrame(MSG_BATTERY, json.toByteArray(Charsets.UTF_8))
    }

    private fun escapeJsonString(raw: String): String = buildString(raw.length + 8) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(String.format("\\u%04x", ch.code)) else append(ch)
            }
        }
    }

    fun encodeClipboardFrame(text: String): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_CLIPBOARD_BYTES) {
            "Clipboard payload exceeds ${MAX_CLIPBOARD_BYTES} bytes (${bytes.size})"
        }
        return encodeFrame(MSG_CLIPBOARD_SET, bytes)
    }

    fun encodeGamepadXInputFrame(state: SnapGamepadXInputBridge.XInputSlotState): ByteArray {
        val wire = state.toWirePacket()
        require(wire.size == SnapGamepadXInputBridge.XINPUT_PACKET_BYTES) {
            "Unexpected XInput packet size: ${wire.size}"
        }
        return encodeFrame(MSG_GAMEPAD_XINPUT, wire)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(buf, offset, count - offset)
            if (n < 0) throw EOFException("hwbridge EOF after $offset/$count bytes")
            offset += n
        }
        return buf
    }
}

/**
 * Rootless `AF_UNIX` client connecting to QEMU's `hwbridge_vm_<id>.sock` (`com.snapvm.hwbridge.0`).
 *
 * Bridges host hardware summary, live battery telemetry, clipboard text, and 20-byte LE XInput
 * gamepad packets into guests with bounded framing and explicit error reporting.
 */
class SnapHwBridgeClient(
    private val isPeerAlive: () -> Boolean = { true },
    private val peerExitGraceMs: Long = GUEST_SHUTDOWN_GRACE_MS
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val shuttingDown = AtomicBoolean(false)
    private val everConnected = AtomicBoolean(false)
    private val writeLock = Any()

    private val _connectionState = MutableStateFlow(HwBridgeConnectionState.DISCONNECTED)
    val connectionState: StateFlow<HwBridgeConnectionState> = _connectionState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _txFrames = AtomicLong(0L)
    val txFrames: Long get() = _txFrames.get()

    private val _rxFrames = AtomicLong(0L)
    val rxFrames: Long get() = _rxFrames.get()

    private val _errorCount = AtomicLong(0L)
    val errorCount: Long get() = _errorCount.get()

    @Volatile
    private var socket: LocalSocket? = null
    @Volatile
    private var outputStream: OutputStream? = null
    private var readerJob: Job? = null
    private var logFn: ((String, String) -> Unit)? = null

    fun start(
        socketPath: String,
        hostSummary: SnapRealFirmwareEngine.HostHardwareSplashSummary? = null,
        initialBattery: HostBatterySnapshot? = null,
        onGuestClipboard: ((String) -> Unit)? = null,
        onLog: ((String, String) -> Unit)? = null
    ) {
        stop()
        logFn = onLog
        running.set(true)
        shuttingDown.set(false)
        everConnected.set(false)
        _lastError.value = null
        _connectionState.value = HwBridgeConnectionState.CONNECTING

        readerJob = scope.launch {
            var attempt = 0
            var loggedStartupWait = false
            while (running.get() && !shuttingDown.get()) {
                val localSock = LocalSocket()
                try {
                    localSock.connect(LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM))
                    socket = localSock
                    outputStream = localSock.outputStream
                    attempt = 0
                    everConnected.set(true)
                    _connectionState.value = HwBridgeConnectionState.CONNECTED
                    _lastError.value = null
                    logFn?.invoke("SYSTEM", "[SNAPVM-HWBRIDGE] connected port=${SnapHwBridgeProtocol.PORT_NAME} sock=$socketPath")

                    hostSummary?.let { sendRawFrame(SnapHwBridgeProtocol.encodeHostInfoFrame(it)) }
                    initialBattery?.let { sendRawFrame(SnapHwBridgeProtocol.encodeBatteryFrame(it)) }

                    val input = localSock.inputStream
                    while (running.get() && !shuttingDown.get()) {
                        val frame = SnapHwBridgeProtocol.readFrame(input)
                        _rxFrames.incrementAndGet()
                        when (frame.msgType) {
                            SnapHwBridgeProtocol.MSG_CLIPBOARD_GUEST -> {
                                val text = String(frame.payload, Charsets.UTF_8)
                                if (text.isNotEmpty()) {
                                    onGuestClipboard?.invoke(text)
                                }
                            }
                            SnapHwBridgeProtocol.MSG_HEARTBEAT -> {
                                sendRawFrame(SnapHwBridgeProtocol.encodeFrame(SnapHwBridgeProtocol.MSG_HEARTBEAT, ByteArray(0)))
                            }
                        }
                    }
                } catch (eof: EOFException) {
                    if (running.get()) {
                        when (resolveDisconnectDisposition(eof, everConnected.get(), shuttingDown.get(), isPeerAlive, peerExitGraceMs)) {
                            HwBridgeIoDisposition.BENIGN_SHUTDOWN -> {
                                val reason = if (shuttingDown.get()) "shutdown" else "QEMU exit"
                                logFn?.invoke("SYSTEM", "[SNAPVM-HWBRIDGE] peer closed cleanly during $reason (${eof.message})")
                                break
                            }
                            else -> recordError("Peer closed hwbridge socket: ${eof.message}")
                        }
                    }
                } catch (io: IOException) {
                    if (running.get()) {
                        when (resolveDisconnectDisposition(io, everConnected.get(), shuttingDown.get(), isPeerAlive, peerExitGraceMs)) {
                            HwBridgeIoDisposition.BENIGN_SHUTDOWN -> {
                                val reason = if (shuttingDown.get()) "shutdown" else "QEMU exit"
                                logFn?.invoke("SYSTEM", "[SNAPVM-HWBRIDGE] disconnected cleanly during $reason (${io.message})")
                                break
                            }
                            HwBridgeIoDisposition.BENIGN_STARTUP_WAIT -> {
                                attempt++
                                if (!loggedStartupWait) {
                                    loggedStartupWait = true
                                    logFn?.invoke("SYSTEM", "[SNAPVM-HWBRIDGE] waiting for QEMU to bind socket (ENOENT)...")
                                }
                                val backoffMs = (250L * attempt.coerceAtMost(8)).coerceAtMost(2000L)
                                delay(backoffMs)
                            }
                            HwBridgeIoDisposition.REAL_ERROR -> {
                                attempt++
                                val backoffMs = (250L * attempt.coerceAtMost(8)).coerceAtMost(2000L)
                                if (attempt == 1 || attempt % 5 == 0) {
                                    recordError("hwbridge connect/io error (attempt=$attempt): ${io.message}")
                                }
                                delay(backoffMs)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (running.get() && !shuttingDown.get()) {
                        recordError("hwbridge unexpected error: ${e.message}")
                        delay(1000L)
                    }
                } finally {
                    synchronized(writeLock) {
                        outputStream = null
                    }
                    runCatching { localSock.close() }
                    socket = null
                }
            }
            _connectionState.value = HwBridgeConnectionState.DISCONNECTED
        }
    }

    fun markShuttingDown() {
        shuttingDown.set(true)
    }

    fun clearShuttingDown() {
        shuttingDown.set(false)
    }

    companion object {
        internal const val GUEST_SHUTDOWN_GRACE_MS = 450L

        internal fun isPeerDisconnectThrowable(throwable: Throwable): Boolean {
            val msg = throwable.message?.lowercase(Locale.ROOT).orEmpty()
            return throwable is EOFException ||
                msg.contains("econnreset") ||
                msg.contains("connection reset") ||
                msg.contains("broken pipe") ||
                msg.contains("epipe") ||
                msg.contains("eof")
        }

        internal fun classifyIoFailure(
            throwable: Throwable,
            everConnected: Boolean,
            isShuttingDown: Boolean,
            peerExited: Boolean = false
        ): HwBridgeIoDisposition {
            if (isShuttingDown) {
                return HwBridgeIoDisposition.BENIGN_SHUTDOWN
            }
            val msg = throwable.message?.lowercase(Locale.ROOT).orEmpty()
            if (everConnected && peerExited && isPeerDisconnectThrowable(throwable)) {
                return HwBridgeIoDisposition.BENIGN_SHUTDOWN
            }
            if (!everConnected && (msg.contains("enoent") || msg.contains("no such file or directory"))) {
                return HwBridgeIoDisposition.BENIGN_STARTUP_WAIT
            }
            return HwBridgeIoDisposition.REAL_ERROR
        }

        /**
         * Avoids logging spurious `[STDERR] hwbridge connect/io error` during a guest-initiated
         * QEMU shutdown race (e.g. socket reset 389ms before `waitpid` exits) by waiting
         * [graceMs] and re-checking [isPeerAlive] before classifying as [HwBridgeIoDisposition.REAL_ERROR].
         */
        internal suspend fun resolveDisconnectDisposition(
            throwable: Throwable,
            everConnected: Boolean,
            isShuttingDown: Boolean,
            isPeerAlive: () -> Boolean,
            graceMs: Long = GUEST_SHUTDOWN_GRACE_MS
        ): HwBridgeIoDisposition {
            val initial = classifyIoFailure(
                throwable = throwable,
                everConnected = everConnected,
                isShuttingDown = isShuttingDown,
                peerExited = !isPeerAlive()
            )
            if (initial == HwBridgeIoDisposition.REAL_ERROR &&
                everConnected &&
                !isShuttingDown &&
                isPeerDisconnectThrowable(throwable) &&
                graceMs > 0L
            ) {
                delay(graceMs)
                return classifyIoFailure(
                    throwable = throwable,
                    everConnected = true,
                    isShuttingDown = isShuttingDown,
                    peerExited = !isPeerAlive()
                )
            }
            return initial
        }
    }

    fun sendBatterySnapshot(snapshot: HostBatterySnapshot): Boolean {
        return try {
            sendRawFrame(SnapHwBridgeProtocol.encodeBatteryFrame(snapshot))
        } catch (e: Exception) {
            recordError("hwbridge battery encode failed: ${e.message}")
            false
        }
    }

    fun sendClipboardText(text: String): Boolean {
        return try {
            sendRawFrame(SnapHwBridgeProtocol.encodeClipboardFrame(text))
        } catch (e: Exception) {
            recordError("hwbridge clipboard encode failed: ${e.message}")
            false
        }
    }

    fun sendGamepadPacket(state: SnapGamepadXInputBridge.XInputSlotState): Boolean {
        return try {
            sendRawFrame(SnapHwBridgeProtocol.encodeGamepadXInputFrame(state))
        } catch (e: Exception) {
            recordError("hwbridge gamepad encode failed: ${e.message}")
            false
        }
    }

    private fun sendRawFrame(frame: ByteArray): Boolean {
        val os = synchronized(writeLock) { outputStream } ?: return false
        return try {
            synchronized(writeLock) {
                os.write(frame)
                os.flush()
            }
            _txFrames.incrementAndGet()
            true
        } catch (io: IOException) {
            when (classifyIoFailure(io, everConnected.get(), shuttingDown.get())) {
                HwBridgeIoDisposition.BENIGN_SHUTDOWN -> {
                    logFn?.invoke("SYSTEM", "[SNAPVM-HWBRIDGE] tx skipped during shutdown (${io.message})")
                }
                else -> recordError("hwbridge tx failed: ${io.message}")
            }
            false
        }
    }

    private fun recordError(message: String) {
        _errorCount.incrementAndGet()
        _lastError.value = message
        if (_connectionState.value != HwBridgeConnectionState.CONNECTED) {
            _connectionState.value = HwBridgeConnectionState.ERROR
        }
        logFn?.invoke("STDERR", "[SNAPVM-HWBRIDGE] $message")
    }

    fun stop() {
        running.set(false)
        readerJob?.cancel()
        readerJob = null
        synchronized(writeLock) {
            outputStream = null
        }
        socket?.let { sock ->
            socket = null
            runCatching { sock.close() }
        }
        _connectionState.value = HwBridgeConnectionState.DISCONNECTED
    }
}
