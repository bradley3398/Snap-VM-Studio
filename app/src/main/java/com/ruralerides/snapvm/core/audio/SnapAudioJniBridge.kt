package com.ruralerides.snapvm.core.audio

/**
 * JNI bridge to `libsnapvm_core.so` (`snap_audio_aaudio.cpp`).
 *
 * Exposes Exclusive Low-Latency AAudio playback/capture locked to `2 * framesPerBurst`
 * and zero-copy `memfd` SPSC PCM ring draining.
 */
object SnapAudioJniBridge {

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("snapvm_core")
        true
    } catch (_: Throwable) {
        try {
            System.loadLibrary("snap_audio_aaudio")
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    external fun nativeIsAAudioAvailable(): Boolean

    @JvmStatic
    external fun nativeCreateEngine(): Long

    @JvmStatic
    external fun nativeDestroyEngine(handle: Long)

    @JvmStatic
    external fun nativeStartPlayback(
        handle: Long,
        sampleRate: Int,
        channels: Int,
        exclusive: Boolean
    ): Boolean

    @JvmStatic
    external fun nativeStartCapture(
        handle: Long,
        sampleRate: Int,
        channels: Int
    ): Boolean

    @JvmStatic
    external fun nativeWritePcm16(
        handle: Long,
        pcmBytes: ByteArray,
        offset: Int,
        lengthBytes: Int
    ): Int

    @JvmStatic
    external fun nativeReadCapturePcm16(
        handle: Long,
        outBytes: ByteArray,
        maxBytes: Int
    ): Int

    @JvmStatic
    external fun nativeAttachPcmRingFd(
        handle: Long,
        ringFd: Int,
        capacityBytes: Int
    ): Boolean

    @JvmStatic
    external fun nativeDrainPcmRingToPlayback(
        handle: Long,
        maxFrames: Int
    ): Int

    @JvmStatic
    external fun nativeSetGainAndMute(
        handle: Long,
        gain: Float,
        muted: Boolean
    )

    @JvmStatic
    external fun nativeGetXRunCount(handle: Long): Int

    @JvmStatic
    external fun nativeGetFramesPerBurst(handle: Long): Int

    @JvmStatic
    external fun nativeGetBufferSizeInFrames(handle: Long): Int

    @JvmStatic
    external fun nativeIsExclusiveMode(handle: Long): Boolean

    @JvmStatic
    external fun nativeIsOutputDisconnected(handle: Long): Boolean

    @JvmStatic
    external fun nativeRestartPlayback(handle: Long): Boolean

    @JvmStatic
    external fun nativeSetAttribution(handle: Long, packageName: String, attributionTag: String)
}
