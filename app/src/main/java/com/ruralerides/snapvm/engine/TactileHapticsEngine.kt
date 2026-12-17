package com.ruralerides.snapvm.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.sin

/**
 * Custom Tactile Haptics Engine using Android `VibrationEffect.Composition` primitives
 * (`PRIMITIVE_CLICK`, `PRIMITIVE_TICK`, `PRIMITIVE_THUD`) for crisp mechanical virtual keyboard
 * clicks, gamepad overlay triggers, and VM boot pulses, with graceful fallbacks on older APIs.
 */
class TactileHapticsEngine(context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    var enabled: Boolean = true

    private val vibrator: Vibrator? by lazy {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun hasHardwareVibrator(): Boolean {
        return try {
            vibrator?.hasVibrator() == true
        } catch (_: Throwable) {
            false
        }
    }

    fun supportsCompositionPrimitives(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val v = vibrator ?: return false
            v.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                VibrationEffect.Composition.PRIMITIVE_TICK
            )
        } catch (_: Throwable) {
            false
        }
    }

    /** Crisp mechanical keycap click for virtual keyboard & Quick-Combo taps. */
    fun performKeyClick() {
        if (!enabled) return
        val v = vibrator ?: return
        if (!hasHardwareVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
            ) {
                val effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f)
                    .compose()
                v.vibrate(effect)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(14L, 120))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(14L)
            }
        } catch (_: Throwable) {
        }
    }

    /** Snappy tactile trigger for touch gamepad buttons & D-pad edges. */
    fun performGamepadTrigger(heavy: Boolean = false) {
        if (!enabled) return
        val v = vibrator ?: return
        if (!hasHardwareVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val prim = if (heavy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD)
                ) {
                    VibrationEffect.Composition.PRIMITIVE_THUD
                } else if (v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
                    VibrationEffect.Composition.PRIMITIVE_TICK
                } else {
                    -1
                }
                if (prim >= 0) {
                    val effect = VibrationEffect.startComposition()
                        .addPrimitive(prim, if (heavy) 0.90f else 0.65f)
                        .compose()
                    v.vibrate(effect)
                    return
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(if (heavy) 24L else 12L, if (heavy) 180 else 110))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(if (heavy) 24L else 12L)
            }
        } catch (_: Throwable) {
        }
    }

    /** Distinctive double-stage tactile pulse when a VM boots or resumes cleanly. */
    fun performVmBootPulse() {
        if (!enabled) return
        val v = vibrator ?: return
        if (!hasHardwareVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                v.areAllPrimitivesSupported(
                    VibrationEffect.Composition.PRIMITIVE_THUD,
                    VibrationEffect.Composition.PRIMITIVE_CLICK
                )
            ) {
                val effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.65f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.95f, 70)
                    .compose()
                v.vibrate(effect)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                v.areAllPrimitivesSupported(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    VibrationEffect.Composition.PRIMITIVE_CLICK
                )
            ) {
                val effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.9f, 65)
                    .compose()
                v.vibrate(effect)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 28L, 55L, 22L), intArrayOf(0, 140, 0, 210), -1))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(45L)
            }
        } catch (_: Throwable) {
        }
    }
}

/**
 * Per-VM synthesized startup chimes using pure PCM harmonic chords over Android AudioTrack
 * (zero bundled binary audio assets required).
 */
enum class VmStartupChime(
    val id: String,
    val label: String,
    val chordFrequenciesHz: List<Double>,
    val durationMs: Int
) {
    NONE("NONE", "Silent", emptyList(), 0),
    MAC_CHIME("MAC_CHIME", "Classic F-Major Chime", listOf(174.61, 220.0, 261.63, 349.23, 523.25), 720),
    WIN95_CHORD("WIN95_CHORD", "90s Synth Chord", listOf(246.94, 329.63, 415.30, 493.88, 659.25), 680),
    XP_WELCOME("XP_WELCOME", "Luna Warm Triad", listOf(293.66, 369.99, 440.0, 587.33), 580),
    CYBER_PULSE("CYBER_PULSE", "SnapVM Cyber Pulse", listOf(261.63, 392.0, 523.25, 783.99), 420);

    companion object {
        fun fromId(id: String?): VmStartupChime {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: NONE
        }
    }
}

object VmStartupChimePlayer {
    fun playAsync(chimeId: String?) {
        val chime = VmStartupChime.fromId(chimeId)
        if (chime == VmStartupChime.NONE || chime.chordFrequenciesHz.isEmpty()) return
        Thread {
            try {
                val sampleRate = 22050
                val sampleCount = ((sampleRate * chime.durationMs) / 1000).coerceAtLeast(1024)
                val pcm = ShortArray(sampleCount)
                val freqs = chime.chordFrequenciesHz
                val norm = 0.24 / freqs.size.coerceAtLeast(1)
                for (i in 0 until sampleCount) {
                    val t = i.toDouble() / sampleRate.toDouble()
                    val progress = i.toDouble() / sampleCount.toDouble()
                    val attack = (progress / 0.06).coerceAtMost(1.0)
                    val decay = ((1.0 - progress) * (1.0 - progress)).coerceIn(0.0, 1.0)
                    val env = attack * decay
                    var sample = 0.0
                    for (f in freqs) {
                        sample += sin(2.0 * PI * f * t)
                    }
                    val scaled = (sample * norm * env * Short.MAX_VALUE).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    pcm[i] = scaled.toShort()
                }
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(pcm.size * 2)
                var track: AudioTrack? = null
                try {
                    track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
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
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                    if (track.state == AudioTrack.STATE_INITIALIZED) {
                        track.write(pcm, 0, pcm.size)
                        track.play()
                        Thread.sleep(chime.durationMs.toLong() + 120L)
                    }
                } finally {
                    track?.let { t ->
                        runCatching {
                            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                                t.stop()
                            }
                        }
                        runCatching { t.release() }
                    }
                }
            } catch (_: Throwable) {
            }
        }.apply {
            isDaemon = true
            start()
        }
    }
}
