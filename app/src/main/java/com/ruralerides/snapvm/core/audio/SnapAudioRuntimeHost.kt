package com.ruralerides.snapvm.core.audio

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Process-wide host for [SnapAudioEngine] (`snap_audio_aaudio.cpp` / `libsnapvm_core.so`).
 *
 * Routes BOTH **Wine/Linux audio** and **QEMU guest audio** through the lock-free AAudio ring
 * buffer over local Unix domain sockets (`filesDir/sockets/`), cutting latency to ~10–20 ms
 * and eliminating WAV-file polling crackle.
 *
 * Automatically falls back to low-latency `AudioTrack` on older API 24–29 devices or whenever
 * AAudio exclusive/shared open fails, while preserving `AudioDeviceCallback` Bluetooth/headphone
 * hot-swap recovery.
 */
object SnapAudioRuntimeHost {

    @Volatile
    private var engineInstance: SnapAudioEngine? = null

    fun decidePreferredBackend(
        sdkInt: Int,
        nativeLibraryLoaded: Boolean,
        aAudioAvailable: Boolean,
        preferExclusive: Boolean = true
    ): SnapAudioEngine.AudioBackendKind = when {
        sdkInt >= Build.VERSION_CODES.R && nativeLibraryLoaded && aAudioAvailable && preferExclusive ->
            SnapAudioEngine.AudioBackendKind.AAUDIO_EXCLUSIVE
        sdkInt >= Build.VERSION_CODES.O && nativeLibraryLoaded && aAudioAvailable ->
            SnapAudioEngine.AudioBackendKind.AAUDIO_SHARED
        else ->
            SnapAudioEngine.AudioBackendKind.AUDIOTRACK_LOW_LATENCY
    }

    @Synchronized
    fun ensureStarted(
        context: Context,
        sampleRateHz: Int = SnapAudioEngine.DEFAULT_SAMPLE_RATE,
        channels: Int = SnapAudioEngine.DEFAULT_CHANNELS,
        preferExclusive: Boolean = true
    ): SnapAudioEngine {
        val appCtx = context.applicationContext ?: context
        val existing = engineInstance
        if (existing != null) {
            if (!existing.state.value.running) {
                existing.start(
                    context = appCtx,
                    sampleRateHz = sampleRateHz,
                    channels = channels,
                    preferExclusive = preferExclusive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                )
            }
            return existing
        }
        val created = SnapAudioEngine(appCtx.filesDir)
        created.start(
            context = appCtx,
            sampleRateHz = sampleRateHz,
            channels = channels,
            preferExclusive = preferExclusive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        )
        engineInstance = created
        return created
    }

    fun sharedOrNull(): SnapAudioEngine? = engineInstance

    fun isNativeAAudioRingActive(): Boolean {
        val st = engineInstance?.state?.value ?: return false
        return st.running && (st.backend == SnapAudioEngine.AudioBackendKind.AAUDIO_EXCLUSIVE ||
            st.backend == SnapAudioEngine.AudioBackendKind.AAUDIO_SHARED)
    }

    fun writePcm16IfRunning(pcmBytes: ByteArray, offset: Int = 0, lengthBytes: Int = pcmBytes.size): Boolean {
        val eng = engineInstance ?: return false
        if (!eng.state.value.running || lengthBytes <= 0) return false
        val written = eng.writePcm16(pcmBytes, offset, lengthBytes)
        return written > 0
    }

    fun buildUnixSocketEnvOrFallback(filesDir: File, fallbackPulseTcp: String = "tcp:127.0.0.1:4713"): Map<String, String> {
        val eng = engineInstance
        return if (eng != null && eng.state.value.running) {
            eng.buildClientEnvironment()
        } else {
            linkedMapOf(
                "PULSE_SERVER" to fallbackPulseTcp,
                "SNAPVM_AUDIO_SOCKET" to File(filesDir, "sockets/snap-audio-pcm.sock").absolutePath
            )
        }
    }

    fun isAnyGuestAudioSessionActive(): Boolean {
        val displayActive = runCatching {
            com.ruralerides.snapvm.engine.SnapDisplayPortPool.activeSessions.value.isNotEmpty()
        }.getOrDefault(false)
        val serviceActive = runCatching {
            com.ruralerides.snapvm.service.SnapVmSessionService.telemetry.value.active
        }.getOrDefault(false)
        return displayActive || serviceActive
    }

    @Synchronized
    fun stop() {
        engineInstance?.stop()
        engineInstance = null
    }

    /**
     * Releases the active [SnapAudioEngine] (closing native AAudio/MmapPlayback handles and
     * calling `abandonAudioFocus()`) under a hard timeout so `onStop`, `onTrimMemory`, or
     * process background transitions can never block or leak an idle MMAP session.
     */
    fun stopWithTimeout(timeoutMs: Long = 1_500L): Boolean {
        val instanceToStop: SnapAudioEngine? = synchronized(this) {
            val current = engineInstance
            engineInstance = null
            current
        }
        if (instanceToStop == null) return true
        val latch = java.util.concurrent.CountDownLatch(1)
        val stopper = Thread({
            try {
                instanceToStop.stop()
            } catch (_: Throwable) {
            } finally {
                latch.countDown()
            }
        }, "snapvm-audio-stop").apply {
            isDaemon = true
            start()
        }
        val completed = runCatching {
            latch.await(timeoutMs.coerceIn(100L, 5_000L), java.util.concurrent.TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (!completed) {
            runCatching { stopper.interrupt() }
        }
        return completed
    }

    /**
     * Stops and releases audio with a hard timeout ONLY when no active VM/Wine/Linux session
     * or foreground session service requires guest audio playback.
     */
    fun stopIfIdleWithTimeout(timeoutMs: Long = 1_500L): Boolean {
        if (isAnyGuestAudioSessionActive()) return false
        return stopWithTimeout(timeoutMs)
    }
}
