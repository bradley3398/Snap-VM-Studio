package com.ruralerides.snapvm.engine

enum class AudioLatencyMode(val id: String, val label: String, val subtitle: String) {
    AAUDIO_MMAP_EXCLUSIVE(
        id = "AAUDIO_MMAP_EXCLUSIVE",
        label = "AAudio MMAP Exclusive (48 kHz)",
        subtitle = "Zero-copy 48 kHz native burst frames (96/192) with automatic AudioTrack fallback"
    ),
    LOW_LATENCY(
        id = "LOW_LATENCY",
        label = "Low Latency",
        subtitle = "Minimal buffer for snappy click/game SFX"
    ),
    SMOOTH_ANTI_CRACKLE(
        id = "SMOOTH_ANTI_CRACKLE",
        label = "Smooth / Anti-Crackle",
        subtitle = "Larger PCM ring buffer to stop stuttering under heavy CPU load"
    );

    companion object {
        const val NATIVE_MMAP_SAMPLE_RATE_HZ: Int = 48_000
        const val DEFAULT_FRAMES_PER_BURST: Int = 96

        fun fromId(raw: String?): AudioLatencyMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AAUDIO_MMAP_EXCLUSIVE

        /**
         * Pass 5 #4: Computes a double-buffered MMAP ring buffer (`2 * framesPerBurst * bytesPerFrame`)
         * tuned for 48 kHz stereo 16-bit PCM (`bytesPerFrame = 4`).
         */
        fun computeMmapExclusiveRingBufferBytes(
            framesPerBurst: Int = DEFAULT_FRAMES_PER_BURST,
            bytesPerFrame: Int = 4
        ): Int {
            val safeFrames = framesPerBurst.coerceIn(48, 512)
            return safeFrames * 2 * bytesPerFrame.coerceAtLeast(2)
        }

        /**
         * Pass 2 #4: Builds ALSA / PulseAudio buffer latency environment variables (10..90 ms).
         */
        fun buildAlsaPulseLatencyEnvironment(latencyMs: Int): Map<String, String> {
            val clampedMs = latencyMs.coerceIn(10, 90)
            val fragBytes = (48_000 * 4 * clampedMs) / 1000
            return mapOf(
                "PULSE_LATENCY_MSEC" to clampedMs.toString(),
                "ALSA_PERIOD_TIME_US" to (clampedMs * 1000 / 2).toString(),
                "ALSA_BUFFER_TIME_US" to (clampedMs * 1000).toString(),
                "SNAPVM_PULSE_FRAGMENT_SIZE_BYTES" to fragBytes.toString()
            )
        }
    }
}
