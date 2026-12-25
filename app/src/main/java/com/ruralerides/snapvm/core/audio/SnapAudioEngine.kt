package com.ruralerides.snapvm.core.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import com.ruralerides.snapvm.core.display.NativeDisplayJniBridge
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Unified Exclusive Low-Latency Native Audio Subsystem (`SnapAudioEngine`).
 *
 * Upgrades and unifies audio transport for **Wine**, **Linux PulseAudio/PipeWire**, and
 * **QEMU `virtio-sound`** over private app-scoped Unix domain sockets (`filesDir/sockets/`)
 * with optional shared `memfd` SPSC PCM rings (`SCM_RIGHTS`)—eliminating hardcoded conflicting
 * TCP port collisions while remaining compatible with existing `WineAudioBridgeServer` controls.
 *
 * Playback backend priority:
 * 1. Native C++ AAudio (`PerformanceMode::LowLatency`, `SharingMode::Exclusive` with fallback
 *    to `Shared`, buffer size locked post-open to `2 * framesPerBurst`).
 * 2. Android `AudioTrack` (`PERFORMANCE_MODE_LOW_LATENCY`, `USAGE_GAME`, `2 * burst` buffer).
 */
class SnapAudioEngine(
    private val filesDir: File
) {
    companion object {
        private const val TAG = "SNAPVM-AUDIO-ENGINE"
        const val ATTRIBUTION_TAG_AUDIO = "snapvm_audio"
        const val DEFAULT_SAMPLE_RATE = 48000
        const val DEFAULT_CHANNELS = 2
        const val DEFAULT_RING_CAPACITY_BYTES = 65536 // 64 KiB power-of-two ring (~341 ms @ 48kHz stereo)
        private const val MAGIC_PCM_RING = 0x53415544 // 'SAUD'

        /**
         * Returns a Context bound to the manifest-declared `<attribution android:tag="snapvm_audio">`
         * on API 30+ so AppOps audio focus and AAudio/AudioTrack/AudioRecord calls never log
         * `attributionTag  not declared in manifest`.
         */
        fun attributedContext(context: Context): Context {
            val base = context.applicationContext ?: context
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { base.createAttributionContext(ATTRIBUTION_TAG_AUDIO) }.getOrDefault(base)
            } else {
                base
            }
        }
    }

    enum class AudioBackendKind(val label: String) {
        AAUDIO_EXCLUSIVE("AAudio Exclusive (MMAP Fast Path)"),
        AAUDIO_SHARED("AAudio Shared Low-Latency"),
        AUDIOTRACK_LOW_LATENCY("Android AudioTrack Low-Latency"),
        IDLE("Idle")
    }

    enum class AudioFocusState(val label: String) {
        UNREQUESTED("Not Requested"),
        GRANTED("Focus Granted"),
        DUCKED("Ducked (25%)"),
        TRANSIENT_LOSS("Paused (Transient Loss)"),
        LOST("Focus Lost")
    }

    data class AudioEngineState(
        val running: Boolean = false,
        val backend: AudioBackendKind = AudioBackendKind.IDLE,
        val sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
        val channels: Int = DEFAULT_CHANNELS,
        val framesPerBurst: Int = 192,
        val bufferSizeInFrames: Int = 384,
        val estimatedLatencyMs: Float = 8.0f,
        val xRunCount: Int = 0,
        val gain: Float = 1.0f,
        val muted: Boolean = false,
        val micCaptureEnabled: Boolean = false,
        val micCaptureActive: Boolean = false,
        val audioFocus: AudioFocusState = AudioFocusState.UNREQUESTED,
        val playbackSocketPath: String = "",
        val pulseSocketPath: String = "",
        val virtioSoundSocketPath: String = "",
        val memfdRingActive: Boolean = false,
        val activeClients: Int = 0,
        val routeChangeCount: Int = 0,
        val lastError: String? = null
    )

    val socketsDir: File = File(filesDir, "sockets")
    val playbackSocketFile: File = File(socketsDir, "snap-audio-pcm.sock")
    val pulseSocketFile: File = File(socketsDir, "snap-pulse.sock")
    val virtioSoundSocketFile: File = File(socketsDir, "snap-virtio-snd.sock")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningFlag = AtomicBoolean(false)
    private val micRunningFlag = AtomicBoolean(false)

    private val pcmRingFdLock = Any()
    private var nativeHandle: Long = 0L
    private var pcmRingFd: Int = -1
    private var audioTrack: AudioTrack? = null
    private var audioRecord: AudioRecord? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var duckMultiplier: Float = 1.0f

    private val lifecycleLock = Any()
    private val routeRecoveryInFlight = AtomicBoolean(false)
    private val knownSinkDeviceIds = mutableSetOf<Int>()
    private var appContext: Context? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var noisyReceiver: BroadcastReceiver? = null
    private var unixServerSocket: LocalServerSocket? = null
    private var serverJob: Job? = null
    private var telemetryJob: Job? = null
    private var ringDrainJob: Job? = null

    private val _state = MutableStateFlow(
        AudioEngineState(
            playbackSocketPath = playbackSocketFile.absolutePath,
            pulseSocketPath = pulseSocketFile.absolutePath,
            virtioSoundSocketPath = virtioSoundSocketFile.absolutePath
        )
    )
    val state: StateFlow<AudioEngineState> = _state.asStateFlow()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                duckMultiplier = 1.0f
                applyEffectiveGain()
                _state.update { it.copy(audioFocus = AudioFocusState.GRANTED) }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                duckMultiplier = 0.25f
                applyEffectiveGain()
                _state.update { it.copy(audioFocus = AudioFocusState.DUCKED) }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                duckMultiplier = 0.0f
                applyEffectiveGain()
                _state.update { it.copy(audioFocus = AudioFocusState.TRANSIENT_LOSS) }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                duckMultiplier = 0.0f
                applyEffectiveGain()
                _state.update { it.copy(audioFocus = AudioFocusState.LOST) }
            }
        }
    }

    fun start(
        context: Context? = null,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = DEFAULT_CHANNELS,
        preferExclusive: Boolean = true,
        enableMicCapture: Boolean = false
    ): Boolean {
        val safeRate = sampleRateHz.coerceIn(16000, 96000)
        val safeCh = channels.coerceIn(1, 2)
        socketsDir.mkdirs()

        synchronized(lifecycleLock) {
            if (runningFlag.get()) {
                if (enableMicCapture && context != null) {
                    startMicCaptureIfPermitted(context, safeRate)
                }
                return true
            }

            val attributedCtx = context?.let { attributedContext(it) }
            if (attributedCtx != null) {
                appContext = attributedCtx
                requestAudioFocus(attributedCtx)
            }

            var backend = AudioBackendKind.AUDIOTRACK_LOW_LATENCY
            var burst = 192
            var bufFrames = 384
            var ringReady = false

            val nativeOpened = if (SnapAudioJniBridge.isNativeLoaded && runCatching { SnapAudioJniBridge.nativeIsAAudioAvailable() }.getOrDefault(false)) {
                nativeHandle = SnapAudioJniBridge.nativeCreateEngine()
                if (nativeHandle != 0L) {
                    val pkgName = attributedCtx?.packageName ?: appContext?.packageName.orEmpty()
                    runCatching {
                        SnapAudioJniBridge.nativeSetAttribution(nativeHandle, pkgName, ATTRIBUTION_TAG_AUDIO)
                    }
                }
                if (nativeHandle != 0L && SnapAudioJniBridge.nativeStartPlayback(nativeHandle, safeRate, safeCh, preferExclusive)) {
                    burst = max(64, SnapAudioJniBridge.nativeGetFramesPerBurst(nativeHandle))
                    bufFrames = max(burst * 2, SnapAudioJniBridge.nativeGetBufferSizeInFrames(nativeHandle))
                    val exclusiveActual = SnapAudioJniBridge.nativeIsExclusiveMode(nativeHandle)
                    backend = if (exclusiveActual) AudioBackendKind.AAUDIO_EXCLUSIVE else AudioBackendKind.AAUDIO_SHARED

                    if (NativeDisplayJniBridge.isNativeLoaded) {
                        val pageAlignedRingBytes = com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
                            .alignToRuntimePage(DEFAULT_RING_CAPACITY_BYTES.toLong() + 1024L).toInt()
                        synchronized(pcmRingFdLock) {
                            pcmRingFd = NativeDisplayJniBridge.nativeCreateSharedRingFd(
                                "snap_pcm_ring",
                                pageAlignedRingBytes
                            )
                            if (pcmRingFd >= 0) {
                                ringReady = SnapAudioJniBridge.nativeAttachPcmRingFd(
                                    nativeHandle,
                                    pcmRingFd,
                                    DEFAULT_RING_CAPACITY_BYTES
                                )
                            }
                        }
                    }
                    true
                } else {
                    if (nativeHandle != 0L) {
                        SnapAudioJniBridge.nativeDestroyEngine(nativeHandle)
                        nativeHandle = 0L
                    }
                    false
                }
            } else {
                false
            }

            if (!nativeOpened) {
                val fallbackInfo = openLowLatencyAudioTrack(safeRate, safeCh)
                burst = fallbackInfo.first
                bufFrames = fallbackInfo.second
                backend = AudioBackendKind.AUDIOTRACK_LOW_LATENCY
            }

            runningFlag.set(true)
            val latencyMs = (bufFrames.toFloat() / safeRate.toFloat()) * 1000f
            _state.update {
                it.copy(
                    running = true,
                    backend = backend,
                    sampleRateHz = safeRate,
                    channels = safeCh,
                    framesPerBurst = burst,
                    bufferSizeInFrames = bufFrames,
                    estimatedLatencyMs = (latencyMs * 10f).roundToInt() / 10f,
                    memfdRingActive = ringReady,
                    micCaptureEnabled = enableMicCapture,
                    lastError = null
                )
            }
            applyEffectiveGain()
            // Register route-change monitors AFTER playback opens and snapshot existing output IDs
            // so Android's sticky initial onAudioDevicesAdded callback never double-opens s#1 -> s#2.
            attributedCtx?.let { registerRouteChangeMonitorsLocked(it) }
            startUnixAudioListener()
            if (ringReady) {
                startRingDrainLoop(burst)
            }
            startTelemetryLoop()
            if (enableMicCapture && attributedCtx != null) {
                startMicCaptureIfPermitted(attributedCtx, safeRate)
            }
            return true
        }
    }

    private fun openLowLatencyAudioTrack(sampleRateHz: Int, channels: Int): Pair<Int, Int> {
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBytes = runCatching {
            AudioTrack.getMinBufferSize(sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        }.getOrDefault(1536).coerceAtLeast(1536)
        val frameBytes = channels * 2
        val burstFrames = max(192, (minBytes / frameBytes) / 2)
        val targetBufferFrames = burstFrames * 2

        runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val fmt = AudioFormat.Builder()
                .setSampleRate(sampleRateHz)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(channelMask)
                .build()
            val builder = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(max(minBytes, targetBufferFrames * frameBytes))
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext?.let { builder.setContext(attributedContext(it)) }
            }
            val track = builder.build()
            track.play()
            audioTrack = track
        }.onFailure { err ->
            Log.w(TAG, "AudioTrack open deferred (likely unit test host): ${err.message}")
        }
        return burstFrames to targetBufferFrames
    }

    private fun startUnixAudioListener() {
        val socketName = "snapvm_audio_${socketsDir.absolutePath.hashCode().toUInt()}"
        serverJob = scope.launch {
            val server = runCatching { LocalServerSocket(socketName) }.getOrNull() ?: return@launch
            unixServerSocket = server
            while (runningFlag.get()) {
                val client: LocalSocket = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                _state.update { it.copy(activeClients = it.activeClients + 1) }
                launch {
                    try {
                        serveAudioClient(client)
                    } finally {
                        _state.update { it.copy(activeClients = max(0, it.activeClients - 1)) }
                        runCatching { client.close() }
                    }
                }
            }
        }
    }

    private fun serveAudioClient(client: LocalSocket) {
        // Send zero-copy memfd PCM ring FD over SCM_RIGHTS once on connect (race-free F_DUPFD_CLOEXEC)
        if (NativeDisplayJniBridge.isNativeLoaded) {
            var dupPfd: ParcelFileDescriptor? = null
            try {
                val dupRaw = synchronized(pcmRingFdLock) {
                    if (pcmRingFd >= 0) NativeDisplayJniBridge.nativeDupFdCloexec(pcmRingFd) else -1
                }
                if (dupRaw >= 0) {
                    dupPfd = ParcelFileDescriptor.adoptFd(dupRaw)
                    client.setFileDescriptorsForSend(arrayOf(dupPfd.fileDescriptor))
                    val hdr = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(MAGIC_PCM_RING)
                        .putInt(_state.value.sampleRateHz)
                        .putInt(_state.value.channels)
                        .putInt(DEFAULT_RING_CAPACITY_BYTES)
                        .array()
                    client.outputStream.write(hdr)
                    client.outputStream.flush()
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { dupPfd?.close() }
            }
        }

        // Also support raw PCM-16 streaming directly over the Unix socket for PulseAudio/PipeWire/virtio-sound
        val input = client.inputStream
        val buf = ByteArray(4096)
        while (runningFlag.get()) {
            val read = try {
                input.read(buf)
            } catch (_: Throwable) {
                -1
            }
            if (read <= 0) break
            writePcm16(buf, 0, read)
        }
    }

    private fun startRingDrainLoop(burstFrames: Int) {
        ringDrainJob?.cancel()
        ringDrainJob = scope.launch {
            while (runningFlag.get() && nativeHandle != 0L) {
                val drained = SnapAudioJniBridge.nativeDrainPcmRingToPlayback(nativeHandle, burstFrames * 2)
                if (drained <= 0) {
                    delay(2L)
                }
            }
        }
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            while (runningFlag.get()) {
                if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L &&
                    SnapAudioJniBridge.nativeIsOutputDisconnected(nativeHandle)
                ) {
                    handleAudioRouteChanged("AAudio disconnect callback")
                }
                val xruns = if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L) {
                    SnapAudioJniBridge.nativeGetXRunCount(nativeHandle)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching { audioTrack?.underrunCount ?: 0 }.getOrDefault(0)
                } else {
                    0
                }
                _state.update { it.copy(xRunCount = xruns) }
                delay(1000L)
            }
        }
    }

    /**
     * Handles Bluetooth/USB-C/headphone connect or disconnect events safely off the audio
     * callback thread by re-opening AAudio (or the fallback AudioTrack) without deadlock.
     *
     * Single-flight guarded via [routeRecoveryInFlight] + [lifecycleLock] so a burst of
     * route events (e.g., Bluetooth profile switch + ACTION_AUDIO_BECOMING_NOISY) can never
     * race two MMAP endpoints concurrently.
     */
    fun handleAudioRouteChanged(reason: String = "audio route change"): Boolean {
        if (!runningFlag.get()) return false
        if (!routeRecoveryInFlight.compareAndSet(false, true)) {
            Log.d(TAG, "Coalesced concurrent audio route recovery ($reason) while recovery is already in flight")
            return false
        }
        return try {
            synchronized(lifecycleLock) {
                if (!runningFlag.get()) return@synchronized false
                val rate = _state.value.sampleRateHz
                val ch = _state.value.channels
                var burst = _state.value.framesPerBurst
                var bufFrames = _state.value.bufferSizeInFrames
                var backend = _state.value.backend
                var ok = false

                if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L) {
                    ok = SnapAudioJniBridge.nativeRestartPlayback(nativeHandle)
                    if (ok) {
                        burst = max(64, SnapAudioJniBridge.nativeGetFramesPerBurst(nativeHandle))
                        bufFrames = max(burst * 2, SnapAudioJniBridge.nativeGetBufferSizeInFrames(nativeHandle))
                        backend = if (SnapAudioJniBridge.nativeIsExclusiveMode(nativeHandle)) {
                            AudioBackendKind.AAUDIO_EXCLUSIVE
                        } else {
                            AudioBackendKind.AAUDIO_SHARED
                        }
                    }
                }
                if (!ok) {
                    runCatching {
                        audioTrack?.pause()
                        audioTrack?.flush()
                        audioTrack?.release()
                    }
                    audioTrack = null
                    val fallbackInfo = openLowLatencyAudioTrack(rate, ch)
                    burst = fallbackInfo.first
                    bufFrames = fallbackInfo.second
                    backend = AudioBackendKind.AUDIOTRACK_LOW_LATENCY
                    ok = true
                }
                val latencyMs = (bufFrames.toFloat() / max(1, rate).toFloat()) * 1000f
                _state.update {
                    it.copy(
                        backend = backend,
                        framesPerBurst = burst,
                        bufferSizeInFrames = bufFrames,
                        estimatedLatencyMs = (latencyMs * 10f).roundToInt() / 10f,
                        routeChangeCount = it.routeChangeCount + 1,
                        lastError = null
                    )
                }
                applyEffectiveGain()
                Log.i(TAG, "Audio stream recovered after $reason -> ${backend.label} (burst=$burst, buf=$bufFrames)")
                ok
            }
        } finally {
            routeRecoveryInFlight.set(false)
        }
    }

    private fun registerRouteChangeMonitorsLocked(ctx: Context) {
        unregisterRouteChangeMonitorsLocked()
        val attributed = attributedContext(ctx)
        val am = attributed.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            knownSinkDeviceIds.clear()
            runCatching {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .filter { it.isSink }
                    .forEach { knownSinkDeviceIds.add(it.id) }
            }
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    val sinks = addedDevices?.filter { it.isSink }.orEmpty()
                    if (sinks.isEmpty() || !runningFlag.get()) return
                    val hasGenuinelyNewSink = synchronized(lifecycleLock) {
                        var addedAny = false
                        for (dev in sinks) {
                            if (knownSinkDeviceIds.add(dev.id)) {
                                addedAny = true
                            }
                        }
                        addedAny
                    }
                    if (hasGenuinelyNewSink && runningFlag.get()) {
                        scope.launch { handleAudioRouteChanged("output device added") }
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    val sinks = removedDevices?.filter { it.isSink }.orEmpty()
                    if (sinks.isEmpty() || !runningFlag.get()) return
                    synchronized(lifecycleLock) {
                        for (dev in sinks) {
                            knownSinkDeviceIds.remove(dev.id)
                        }
                    }
                    if (runningFlag.get()) {
                        scope.launch { handleAudioRouteChanged("output device removed") }
                    }
                }
            }
            audioDeviceCallback = cb
            runCatching { am.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper())) }
        }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && runningFlag.get()) {
                    scope.launch { handleAudioRouteChanged("ACTION_AUDIO_BECOMING_NOISY") }
                }
            }
        }
        noisyReceiver = rx
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                attributed.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                attributed.registerReceiver(rx, filter)
            }
        }
    }

    private fun unregisterRouteChangeMonitorsLocked() {
        val am = audioManager
        val cb = audioDeviceCallback
        if (am != null && cb != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching { am.unregisterAudioDeviceCallback(cb) }
        }
        audioDeviceCallback = null
        knownSinkDeviceIds.clear()
        val ctx = appContext
        val rx = noisyReceiver
        if (ctx != null && rx != null) {
            runCatching { ctx.unregisterReceiver(rx) }
        }
        noisyReceiver = null
    }

    fun writePcm16(pcmBytes: ByteArray, offset: Int = 0, lengthBytes: Int = pcmBytes.size): Int {
        if (!runningFlag.get() || lengthBytes <= 0) return 0
        if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L) {
            return SnapAudioJniBridge.nativeWritePcm16(nativeHandle, pcmBytes, offset, lengthBytes)
        }
        val track = audioTrack ?: return 0
        val effectiveGain = if (_state.value.muted) 0f else (_state.value.gain * duckMultiplier)
        if (effectiveGain <= 0.001f) return lengthBytes
        val slice = if (offset == 0 && lengthBytes == pcmBytes.size && effectiveGain in 0.995f..1.005f) {
            pcmBytes
        } else {
            scalePcm16Copy(pcmBytes, offset, lengthBytes, effectiveGain)
        }
        return runCatching {
            track.write(slice, 0, slice.size, AudioTrack.WRITE_NON_BLOCKING)
        }.getOrDefault(0)
    }

    internal fun scalePcm16Copy(src: ByteArray, offset: Int, length: Int, gain: Float): ByteArray {
        val alignedLen = length and 0x7FFFFFFE
        val out = ByteArray(alignedLen)
        val clampedGain = gain.coerceIn(0f, 1.5f)
        var i = 0
        while (i + 1 < alignedLen) {
            val lo = src[offset + i].toInt() and 0xFF
            val hi = src[offset + i + 1].toInt()
            val sample = (hi shl 8) or lo
            val scaled = (sample * clampedGain).roundToInt().coerceIn(-32768, 32767)
            out[i] = (scaled and 0xFF).toByte()
            out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    fun startMicCaptureIfPermitted(context: Context, sampleRateHz: Int = _state.value.sampleRateHz): Boolean {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (!granted) {
            _state.update {
                it.copy(
                    micCaptureEnabled = false,
                    micCaptureActive = false,
                    lastError = "RECORD_AUDIO permission required for microphone capture"
                )
            }
            return false
        }
        if (micRunningFlag.compareAndSet(false, true)) {
            var opened = false
            if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L) {
                opened = SnapAudioJniBridge.nativeStartCapture(nativeHandle, sampleRateHz, 1)
            }
            if (!opened) {
                val minBuf = runCatching {
                    AudioRecord.getMinBufferSize(
                        sampleRateHz,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    )
                }.getOrDefault(2048).coerceAtLeast(2048)
                runCatching {
                    val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        AudioRecord.Builder()
                            .setContext(attributedContext(context))
                            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setSampleRate(sampleRateHz)
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                    .build()
                            )
                            .setBufferSizeInBytes(minBuf * 2)
                            .build()
                    } else {
                        AudioRecord(
                            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                            sampleRateHz,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            minBuf * 2
                        )
                    }
                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        rec.startRecording()
                        audioRecord = rec
                        opened = true
                    } else {
                        rec.release()
                    }
                }
            }
            _state.update { it.copy(micCaptureEnabled = true, micCaptureActive = opened) }
            WineAudioBridgeServer.setMicPassthrough(opened)
            return opened
        }
        return _state.value.micCaptureActive
    }

    fun readMicCapturePcm16(outBuf: ByteArray, maxBytes: Int = outBuf.size): Int {
        if (!micRunningFlag.get() || maxBytes <= 0) return 0
        if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L) {
            return SnapAudioJniBridge.nativeReadCapturePcm16(nativeHandle, outBuf, maxBytes)
        }
        val rec = audioRecord ?: return 0
        return runCatching { rec.read(outBuf, 0, maxBytes) }.getOrDefault(0)
    }

    fun stopMicCapture() {
        micRunningFlag.set(false)
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        _state.update { it.copy(micCaptureEnabled = false, micCaptureActive = false) }
        WineAudioBridgeServer.setMicPassthrough(false)
    }

    fun setGain(gain: Float) {
        val clamped = gain.coerceIn(0f, 1.5f)
        _state.update { it.copy(gain = clamped) }
        applyEffectiveGain()
    }

    fun setMuted(muted: Boolean) {
        _state.update { it.copy(muted = muted) }
        applyEffectiveGain()
    }

    private fun applyEffectiveGain() {
        val s = _state.value
        val effective = if (s.muted) 0f else (s.gain * duckMultiplier)
        if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L) {
            SnapAudioJniBridge.nativeSetGainAndMute(nativeHandle, effective, s.muted || effective <= 0.001f)
        }
        runCatching {
            audioTrack?.setVolume(effective.coerceIn(0f, 1f))
        }
    }

    private fun requestAudioFocus(context: Context) {
        val attributed = attributedContext(context)
        val am = attributed.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = am
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        _state.update {
            it.copy(audioFocus = if (granted) AudioFocusState.GRANTED else AudioFocusState.LOST)
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusListener) }
        }
        focusRequest = null
        _state.update { it.copy(audioFocus = AudioFocusState.UNREQUESTED) }
    }

    /**
     * Produces Unix-socket environment variables for Wine, PulseAudio/PipeWire, and QEMU
     * `virtio-sound` clients (zero conflicting hardcoded TCP ports).
     */
    fun buildClientEnvironment(): Map<String, String> = linkedMapOf(
        "SNAPVM_AUDIO_SOCKET" to playbackSocketFile.absolutePath,
        "PULSE_SERVER" to "unix:${pulseSocketFile.absolutePath}",
        "PIPEWIRE_REMOTE" to pulseSocketFile.absolutePath,
        "SNAPVM_VIRTIO_SND_SOCKET" to virtioSoundSocketFile.absolutePath,
        "SNAPVM_AUDIO_RATE" to _state.value.sampleRateHz.toString(),
        "SNAPVM_AUDIO_CHANNELS" to _state.value.channels.toString(),
        "SNAPVM_AUDIO_BURST_FRAMES" to _state.value.framesPerBurst.toString()
    )

    fun stop() {
        synchronized(lifecycleLock) {
            runningFlag.set(false)
            stopMicCapture()
            ringDrainJob?.cancel()
            telemetryJob?.cancel()
            serverJob?.cancel()
            runCatching { unixServerSocket?.close() }
            unixServerSocket = null

            if (SnapAudioJniBridge.isNativeLoaded && nativeHandle != 0L) {
                SnapAudioJniBridge.nativeDestroyEngine(nativeHandle)
                nativeHandle = 0L
            }
            synchronized(pcmRingFdLock) {
                if (pcmRingFd >= 0) {
                    runCatching { ParcelFileDescriptor.adoptFd(pcmRingFd).close() }
                    pcmRingFd = -1
                }
            }
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.release()
            }
            audioTrack = null
            unregisterRouteChangeMonitorsLocked()
            abandonAudioFocus()
            _state.update {
                it.copy(
                    running = false,
                    backend = AudioBackendKind.IDLE,
                    activeClients = 0,
                    memfdRingActive = false
                )
            }
        }
    }
}
