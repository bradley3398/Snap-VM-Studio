package com.ruralerides.snapvm.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Real native Android PCM PC Speaker synthesizer hooked into SnapCore-x86 PIT Channel 2 (0x42/0x43)
 * and PPI Port 0x61. Generates genuine POST beeps on SnapUEFI boot and live square-wave tones for
 * guest x86 programs, with instant toolbar Mute control.
 */
class SnapCorePcSpeakerAudio(private val scope: CoroutineScope) {
    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isHardwareEnabled = MutableStateFlow(true)
    val isHardwareEnabled: StateFlow<Boolean> = _isHardwareEnabled.asStateFlow()

    private val _activeFrequencyHz = MutableStateFlow(0)
    val activeFrequencyHz: StateFlow<Int> = _activeFrequencyHz.asStateFlow()

    private var toneJob: Job? = null
    private var beepJob: Job? = null

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        if (muted) stopContinuousTone()
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        setMuted(next)
        return next
    }

    fun setHardwareEnabled(enabled: Boolean) {
        _isHardwareEnabled.value = enabled
        if (!enabled) stopContinuousTone()
    }

    /**
     * Plays an authentic short motherboard POST beep (880 Hz, 90ms) when SnapUEFI completes POST.
     */
    fun playPostBeep() {
        if (_isMuted.value || !_isHardwareEnabled.value) return
        beepJob?.cancel()
        beepJob = scope.launch(Dispatchers.IO) {
            playPcmSquareBurst(frequencyHz = 880, durationMs = 95, amplitude = 3600)
        }
    }

    /**
     * Called directly from SnapCoreX86Cpu whenever Port 0x61 speaker gate or PIT Channel 2 divisor changes.
     */
    fun onSpeakerStateChanged(speakerOn: Boolean, frequencyHz: Int) {
        if (!speakerOn || frequencyHz < 30 || frequencyHz > 14_000 || _isMuted.value || !_isHardwareEnabled.value) {
            stopContinuousTone()
            return
        }
        val clampedHz = frequencyHz.coerceIn(40, 12_000)
        if (_activeFrequencyHz.value == clampedHz && toneJob?.isActive == true) return
        _activeFrequencyHz.value = clampedHz
        toneJob?.cancel()
        toneJob = scope.launch(Dispatchers.IO) {
            runContinuousToneLoop(clampedHz)
        }
    }

    fun stopAll() {
        beepJob?.cancel()
        beepJob = null
        stopContinuousTone()
    }

    private fun stopContinuousTone() {
        toneJob?.cancel()
        toneJob = null
        _activeFrequencyHz.value = 0
    }

    private suspend fun runContinuousToneLoop(initialFreqHz: Int) {
        val sampleRate = 22050
        val minBuf = runCatching {
            AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
        }.getOrDefault(2048).coerceAtLeast(2048)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return

        try {
            track.play()
            val chunk = ShortArray(512)
            var phase = 0.0
            while (kotlin.coroutines.coroutineContext.isActive && !_isMuted.value && _isHardwareEnabled.value) {
                val freq = _activeFrequencyHz.value.takeIf { it > 0 } ?: initialFreqHz
                val step = freq.toDouble() / sampleRate.toDouble()
                for (i in chunk.indices) {
                    chunk[i] = if (phase < 0.5) 3200 else -3200
                    phase += step
                    if (phase >= 1.0) phase -= 1.0
                }
                track.write(chunk, 0, chunk.size)
            }
        } catch (_: Throwable) {
            // Ignore audio hardware focus interruptions on headless/emulated devices
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private suspend fun playPcmSquareBurst(frequencyHz: Int, durationMs: Int, amplitude: Short) {
        val sampleRate = 22050
        val sampleCount = ((sampleRate * durationMs) / 1000).coerceAtLeast(256)
        val pcm = ShortArray(sampleCount)
        val step = frequencyHz.toDouble() / sampleRate.toDouble()
        var phase = 0.0
        for (i in pcm.indices) {
            // Smooth 5ms fade-out envelope so the POST beep sounds crisp without clicks
            val env = if (i > sampleCount - 110) {
                ((sampleCount - i).toFloat() / 110f).coerceIn(0f, 1f)
            } else {
                1f
            }
            val sample = if (phase < 0.5) amplitude.toFloat() else -amplitude.toFloat()
            pcm[i] = (sample * env).toInt().toShort()
            phase += step
            if (phase >= 1.0) phase -= 1.0
        }

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: return

        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            delay(durationMs.toLong() + 30L)
        } catch (_: Throwable) {
            // Safe fallback when AudioTrack is unavailable
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}
