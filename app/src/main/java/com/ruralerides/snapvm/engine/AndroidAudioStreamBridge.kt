package com.ruralerides.snapvm.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile

/**
 * Real-time Android AudioTrack bridge for QEMU's native `wav` audiodev
 * (`-audiodev wav,id=snd0,path=<file>,out.fixed-settings=on,out.frequency=48000,out.channels=2,out.format=s16,out.mixing-engine=on`).
 *
 * Key reliability guarantees on modern Android (including Samsung One UI / Pixel / Bluetooth):
 * - Lazily creates & starts `AudioTrack` only once actual guest PCM bytes arrive (never starves
 *   in AudioFlinger during 30–90s Windows/Linux boots).
 * - Parses sample rate and channel count directly from QEMU's 44-byte RIFF WAV header (defaulting
 *   to 48 kHz 16-bit stereo) so playback speed/pitch is always exact.
 * - Automatically falls back from `PERFORMANCE_MODE_LOW_LATENCY` to `PERFORMANCE_MODE_NONE` if the
 *   device rejects fast-track creation.
 * - Detects `AudioTrack.write` errors (`ERROR_DEAD_OBJECT`, audio route switches) and transparently
 *   rebuilds the `AudioTrack` without dropping audio permanently.
 * - Pauses `AudioTrack` cleanly during extended guest silence and wakes immediately on new PCM data.
 */
class AndroidAudioStreamBridge(private val scope: CoroutineScope) {

    companion object {
        const val SAMPLE_RATE_HZ = 44100
        const val CHANNELS = 2
        const val BYTES_PER_FRAME = CHANNELS * 2 // 16-bit stereo = 4 bytes/frame
        private const val WAV_HEADER_BYTES = 44L
        private const val IDLE_PAUSE_MS = 2500L

        fun cleanupStaleWavFiles(runtimeDir: File, keepFile: File? = null): Int {
            if (!runtimeDir.exists() || !runtimeDir.isDirectory) return 0
            val keepCanonical = keepFile?.let { keep -> runCatching { keep.canonicalPath }.getOrElse { keep.absolutePath } }
            var removed = 0
            runtimeDir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val lower = f.name.lowercase()
                val isAudioArtifact = (lower.startsWith("vm_") && lower.endsWith("_live.wav")) ||
                    (lower.startsWith("snapvm_audio_") && lower.endsWith(".wav"))
                if (!isAudioArtifact) return@forEach
                val canon = runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
                if (keepCanonical != null && canon == keepCanonical) return@forEach
                if (runCatching { f.delete() }.getOrDefault(false)) removed++
            }
            return removed
        }
    }

    private data class WavFormatInfo(
        val sampleRateHz: Int = SAMPLE_RATE_HZ,
        val channels: Int = CHANNELS,
        val bytesPerFrame: Int = BYTES_PER_FRAME
    )

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _volume = MutableStateFlow(1.0f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _latencyMode = MutableStateFlow(AudioLatencyMode.SMOOTH_ANTI_CRACKLE)
    val latencyMode: StateFlow<AudioLatencyMode> = _latencyMode.asStateFlow()

    private val _pttMicActive = MutableStateFlow(false)
    val pttMicActive: StateFlow<Boolean> = _pttMicActive.asStateFlow()

    private var streamJob: Job? = null
    private var currentWavFile: File? = null
    private var lastLogCallback: ((String) -> Unit)? = null
    @Volatile
    private var activeTrackRef: AudioTrack? = null
    @Volatile
    private var deleteWavOnStreamExit = false

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        applyCurrentGain(activeTrackRef)
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        _isMuted.value = next
        applyCurrentGain(activeTrackRef)
        return next
    }

    fun setVolume(gain: Float) {
        val clamped = gain.coerceIn(0f, 1f)
        _volume.value = clamped
        applyCurrentGain(activeTrackRef)
    }

    fun setPttMicActive(active: Boolean) {
        _pttMicActive.value = active
    }

    fun setLatencyMode(mode: AudioLatencyMode) {
        if (_latencyMode.value == mode) return
        _latencyMode.value = mode
        val wav = currentWavFile
        if (_isStreaming.value && wav != null) {
            startStreaming(wav, lastLogCallback)
        }
    }

    private fun applyCurrentGain(track: AudioTrack?) {
        val t = track ?: return
        try {
            val effective = if (_isMuted.value) 0f else (_volume.value * AudioTrack.getMaxVolume())
            t.setVolume(effective)
        } catch (_: Exception) {
        }
    }

    private fun parseWavHeader(raf: RandomAccessFile): WavFormatInfo {
        return try {
            if (raf.length() < WAV_HEADER_BYTES) return WavFormatInfo()
            val hdr = ByteArray(44)
            raf.seek(0L)
            val n = raf.read(hdr)
            if (n < 44) return WavFormatInfo()
            val isRiff = hdr[0] == 'R'.code.toByte() && hdr[1] == 'I'.code.toByte() &&
                hdr[2] == 'F'.code.toByte() && hdr[3] == 'F'.code.toByte()
            if (!isRiff) return WavFormatInfo()
            val channels = ((hdr[23].toInt() and 0xFF) shl 8) or (hdr[22].toInt() and 0xFF)
            val rate = ((hdr[27].toInt() and 0xFF) shl 24) or
                ((hdr[26].toInt() and 0xFF) shl 16) or
                ((hdr[25].toInt() and 0xFF) shl 8) or
                (hdr[24].toInt() and 0xFF)
            val bits = ((hdr[35].toInt() and 0xFF) shl 8) or (hdr[34].toInt() and 0xFF)
            val safeChannels = if (channels in 1..2) channels else CHANNELS
            val safeRate = if (rate in 8000..192000) rate else SAMPLE_RATE_HZ
            val safeBytesPerSample = if (bits == 8 || bits == 16) bits / 8 else 2
            WavFormatInfo(
                sampleRateHz = safeRate,
                channels = safeChannels,
                bytesPerFrame = (safeChannels * safeBytesPerSample).coerceAtLeast(2)
            )
        } catch (_: Exception) {
            WavFormatInfo()
        }
    }

    private fun createAudioTrack(
        fmt: WavFormatInfo,
        isSmooth: Boolean
    ): Pair<AudioTrack, Int> {
        val channelMask = if (fmt.channels == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val minBufBytes = AudioTrack.getMinBufferSize(
            fmt.sampleRateHz,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val trackBufBytes = if (isSmooth) {
            (minBufBytes * 6).coerceAtLeast(32768)
        } else {
            (minBufBytes * 3).coerceAtLeast(16384)
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(fmt.sampleRateHz)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(channelMask)
            .build()

        fun buildWithPerfMode(perfMode: Int): AudioTrack {
            val builder = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(trackBufBytes)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(perfMode)
            }
            return builder.build()
        }

        val preferredMode = if (isSmooth) {
            AudioTrack.PERFORMANCE_MODE_NONE
        } else {
            AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
        }
        var track = try {
            buildWithPerfMode(preferredMode)
        } catch (_: Exception) {
            buildWithPerfMode(AudioTrack.PERFORMANCE_MODE_NONE)
        }
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            try {
                track.release()
            } catch (_: Exception) {
            }
            track = buildWithPerfMode(AudioTrack.PERFORMANCE_MODE_NONE)
        }
        applyCurrentGain(track)
        return track to trackBufBytes
    }

    private fun releaseTrackQuietly(track: AudioTrack?) {
        if (track == null) return
        if (activeTrackRef === track) activeTrackRef = null
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
                track.flush()
                track.stop()
            }
        } catch (_: Exception) {
        }
        try {
            track.release()
        } catch (_: Exception) {
        }
    }

    fun startStreaming(wavFile: File, onLog: ((String) -> Unit)? = null) {
        stopStreamingInternal(deleteWav = false)
        currentWavFile = wavFile
        lastLogCallback = onLog
        val selectedLatency = _latencyMode.value

        streamJob = scope.launch(Dispatchers.IO) {
            runCatching {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            }
            var audioTrack: AudioTrack? = null
            var raf: RandomAccessFile? = null
            try {
                val isSmooth = selectedLatency == AudioLatencyMode.SMOOTH_ANTI_CRACKLE
                _isStreaming.value = true
                onLog?.invoke("[AUDIO] Live Android speaker bridge armed (${selectedLatency.label}) — waiting for guest audio stream...")

                // Wait for QEMU to create the WAV file and begin writing PCM audio frames.
                while (isActive && (!wavFile.exists() || wavFile.length() <= WAV_HEADER_BYTES)) {
                    delay(80L)
                }
                if (!isActive) return@launch

                raf = RandomAccessFile(wavFile, "r")
                var fmt = parseWavHeader(raf)
                val maxDriftBytes = if (isSmooth) {
                    (fmt.sampleRateHz * fmt.bytesPerFrame).toLong()
                } else {
                    (fmt.sampleRateHz * fmt.bytesPerFrame) / 2L
                }

                var readOffset = WAV_HEADER_BYTES
                val initialLen = raf.length()
                if (initialLen > WAV_HEADER_BYTES + 16384L) {
                    readOffset = alignFrameOffset(initialLen - 8192L, fmt.bytesPerFrame)
                }
                raf.seek(readOffset)

                val (createdTrack, bufBytes) = createAudioTrack(fmt, isSmooth)
                audioTrack = createdTrack
                activeTrackRef = createdTrack
                audioTrack.play()
                onLog?.invoke(
                    "[AUDIO] Connected to guest PCM output (${fmt.sampleRateHz}Hz ${fmt.channels}ch, buf=${bufBytes / 1024}KB)"
                )

                val chunkBuf = ByteArray(if (isSmooth) 16384 else 4096)
                var lastPcmWriteMs = System.currentTimeMillis()
                var trackPausedForIdle = false

                while (isActive) {
                    var fileLen = try {
                        raf?.length() ?: 0L
                    } catch (_: Exception) {
                        0L
                    }

                    // Reopen if QEMU recreated/truncated the WAV file (e.g. guest reboot or HDA reset)
                    if (raf == null || fileLen < readOffset) {
                        if (!wavFile.exists()) {
                            delay(80L)
                            continue
                        }
                        val diskLen = wavFile.length()
                        try {
                            raf?.close()
                        } catch (_: Exception) {
                        }
                        if (diskLen >= WAV_HEADER_BYTES) {
                            raf = RandomAccessFile(wavFile, "r")
                            val refreshedFmt = parseWavHeader(raf)
                            if (refreshedFmt != fmt) {
                                fmt = refreshedFmt
                                releaseTrackQuietly(audioTrack)
                                val (rebuilt, _) = createAudioTrack(fmt, isSmooth)
                                audioTrack = rebuilt
                                activeTrackRef = rebuilt
                                trackPausedForIdle = false
                            }
                            fileLen = raf.length()
                            readOffset = WAV_HEADER_BYTES
                            raf.seek(readOffset)
                        } else {
                            delay(50L)
                            continue
                        }
                    }

                    val activeRaf = raf
                    val available = fileLen - readOffset
                    if (available >= fmt.bytesPerFrame) {
                        if (available > maxDriftBytes) {
                            val anchorTail = if (isSmooth) 16384L else 8192L
                            readOffset = alignFrameOffset(fileLen - anchorTail, fmt.bytesPerFrame)
                            activeRaf.seek(readOffset)
                        }
                        val toRead = minOf(chunkBuf.size.toLong(), fileLen - readOffset).toInt()
                        val alignedToRead = toRead - (toRead % fmt.bytesPerFrame)
                        if (alignedToRead > 0) {
                            val read = activeRaf.read(chunkBuf, 0, alignedToRead)
                            if (read > 0) {
                                readOffset += read
                                val alignedWrite = read - (read % fmt.bytesPerFrame)
                                if (!_isMuted.value && _volume.value > 0.01f && alignedWrite > 0) {
                                    if (com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.isNativeAAudioRingActive() &&
                                        com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.writePcm16IfRunning(chunkBuf, 0, alignedWrite)
                                    ) {
                                        lastPcmWriteMs = System.currentTimeMillis()
                                    } else {
                                        var track = audioTrack
                                        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                                            releaseTrackQuietly(track)
                                            val (rebuilt, _) = createAudioTrack(fmt, isSmooth)
                                            audioTrack = rebuilt
                                            activeTrackRef = rebuilt
                                            track = rebuilt
                                            trackPausedForIdle = false
                                        }
                                        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                            applyCurrentGain(track)
                                            track.play()
                                            trackPausedForIdle = false
                                        }
                                        val written = track.write(chunkBuf, 0, alignedWrite, AudioTrack.WRITE_BLOCKING)
                                        if (written < 0) {
                                            // Recover transparently from AudioTrack ERROR_DEAD_OBJECT / route change
                                            onLog?.invoke("[AUDIO] AudioTrack reset (code=$written) — recreating output stream...")
                                            releaseTrackQuietly(track)
                                            val (rebuilt, _) = createAudioTrack(fmt, isSmooth = true)
                                            audioTrack = rebuilt
                                            activeTrackRef = rebuilt
                                            rebuilt.play()
                                            rebuilt.write(chunkBuf, 0, alignedWrite, AudioTrack.WRITE_BLOCKING)
                                            trackPausedForIdle = false
                                        } else if (written < alignedWrite && written > 0) {
                                            val remaining = alignedWrite - written
                                            val tailWritten = track.write(chunkBuf, written, remaining, AudioTrack.WRITE_BLOCKING)
                                            if (tailWritten < 0) {
                                                releaseTrackQuietly(track)
                                                audioTrack = null
                                            }
                                        }
                                        lastPcmWriteMs = System.currentTimeMillis()
                                    }
                                }
                            }
                        }
                    } else {
                        val idleMs = System.currentTimeMillis() - lastPcmWriteMs
                        val track = audioTrack
                        if (!trackPausedForIdle && idleMs > IDLE_PAUSE_MS && track != null && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            try {
                                track.pause()
                                track.flush()
                                trackPausedForIdle = true
                            } catch (_: Exception) {
                            }
                        }
                        delay(if (isSmooth) 6L else 4L)
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    onLog?.invoke("[AUDIO] Stream ended: ${e.message ?: e.javaClass.simpleName}")
                }
            } finally {
                _isStreaming.value = false
                try {
                    raf?.close()
                } catch (_: Exception) {
                }
                releaseTrackQuietly(audioTrack)
                if (deleteWavOnStreamExit) {
                    try {
                        if (wavFile.exists()) wavFile.delete()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    fun stopStreaming() {
        stopStreamingInternal(deleteWav = true)
    }

    private fun stopStreamingInternal(deleteWav: Boolean) {
        deleteWavOnStreamExit = deleteWav
        val oldJob = streamJob
        streamJob = null
        val wavToDelete = if (deleteWav) currentWavFile else null
        if (deleteWav) {
            currentWavFile = null
        }
        releaseTrackQuietly(activeTrackRef)
        _isStreaming.value = false
        oldJob?.cancel()
        if (deleteWav && wavToDelete != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { oldJob?.join() }
                runCatching {
                    if (wavToDelete.exists()) wavToDelete.delete()
                }
            }
        }
    }

    private fun alignFrameOffset(offset: Long, bytesPerFrame: Int): Long {
        val bpf = bytesPerFrame.coerceAtLeast(2)
        val clamped = offset.coerceAtLeast(WAV_HEADER_BYTES)
        val delta = clamped - WAV_HEADER_BYTES
        return WAV_HEADER_BYTES + (delta - (delta % bpf))
    }
}
