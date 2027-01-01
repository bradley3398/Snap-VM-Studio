package com.ruralerides.snapvm.core.display

import android.view.Surface
import java.nio.ByteBuffer

/**
 * JNI bridge to `libsnapvm_core.so` (`snap_display_host.cpp`).
 *
 * When compiled with the Android NDK, provides zero-copy `ANativeWindow` / `AHardwareBuffer`
 * presentation, hardware cursor compositing, `memfd_create` + `SCM_RIGHTS` FD passing, and
 * lock-free SPSC damage/input rings. Falls back cleanly when the native `.so` is absent.
 */
object NativeDisplayJniBridge {

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("snapvm_core")
        true
    } catch (_: Throwable) {
        try {
            System.loadLibrary("snap_display_host")
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    external fun nativeCreateHost(width: Int, height: Int): Long

    @JvmStatic
    external fun nativeDestroyHost(handle: Long)

    @JvmStatic
    external fun nativeBindSurface(handle: Long, surface: Surface?, width: Int, height: Int): Boolean

    @JvmStatic
    external fun nativePresentRgbaDirect(
        handle: Long,
        directByteBuffer: ByteBuffer,
        width: Int,
        height: Int,
        strideBytes: Int
    ): Boolean

    @JvmStatic
    external fun nativePresentShmFd(
        handle: Long,
        shmFd: Int,
        offsetBytes: Int,
        width: Int,
        height: Int,
        strideBytes: Int
    ): Boolean

    @JvmStatic
    external fun nativeUpdateCursor(
        handle: Long,
        rgbaPixels: IntArray?,
        w: Int,
        h: Int,
        hotX: Int,
        hotY: Int,
        x: Int,
        y: Int,
        visible: Boolean
    )

    @JvmStatic
    external fun nativeSupportsHardwareBuffer(): Boolean

    @JvmStatic
    external fun nativeGetHostPageSize(): Int

    @JvmStatic
    external fun nativeCreateSharedRingFd(name: String, minBytes: Int): Int

    @JvmStatic
    external fun nativeSendFdOverUnixSocket(sockFd: Int, fdToSend: Int, tag: Int): Boolean

    @JvmStatic
    external fun nativeRecvFdOverUnixSocket(sockFd: Int): Int

    @JvmStatic
    external fun nativeDupFdCloexec(fd: Int): Int

    @JvmStatic
    external fun nativeAttachDamageRingFd(handle: Long, ringFd: Int): Boolean

    @JvmStatic
    external fun nativePushDamageEvent(
        handle: Long,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        frameSeq: Int
    ): Boolean

    @JvmStatic
    external fun nativePopDamageEvent(handle: Long, outFiveInts: IntArray): Boolean

    @JvmStatic
    external fun nativeAttachInputRingFd(handle: Long, ringFd: Int): Boolean

    @JvmStatic
    external fun nativePushInputEvent(
        handle: Long,
        type: Int,
        code: Int,
        x: Int,
        y: Int,
        value: Int
    ): Boolean

    @JvmStatic
    external fun nativePopInputEvent(handle: Long, outFiveInts: IntArray): Boolean

    @JvmStatic
    external fun nativePresentRgbaRegionDirect(
        handle: Long,
        directByteBuffer: ByteBuffer,
        width: Int,
        height: Int,
        strideBytes: Int,
        dirtyX: Int,
        dirtyY: Int,
        dirtyW: Int,
        dirtyH: Int
    ): Boolean

    @JvmStatic
    external fun nativePresentBgraRegionDirect(
        handle: Long,
        directByteBuffer: ByteBuffer,
        fbWidth: Int,
        fbHeight: Int,
        srcStrideBytes: Int,
        dstX: Int,
        dstY: Int,
        regionW: Int,
        regionH: Int
    ): Boolean

    @JvmStatic
    external fun nativePresentRgb565RegionDirect(
        handle: Long,
        directByteBuffer: ByteBuffer,
        fbWidth: Int,
        fbHeight: Int,
        srcStrideBytes: Int,
        dstX: Int,
        dstY: Int,
        regionW: Int,
        regionH: Int
    ): Boolean

    @JvmStatic
    external fun nativePresentArgbIntsRegion(
        handle: Long,
        argbPixels: IntArray,
        fbWidth: Int,
        fbHeight: Int,
        dirtyX: Int,
        dirtyY: Int,
        dirtyW: Int,
        dirtyH: Int
    ): Boolean

    @JvmStatic
    external fun nativeCopyRect(
        handle: Long,
        srcX: Int,
        srcY: Int,
        dstX: Int,
        dstY: Int,
        copyW: Int,
        copyH: Int
    ): Boolean

    @JvmStatic
    external fun nativeIsAhbZeroCopyReady(handle: Long): Boolean

    @JvmStatic
    external fun nativeQgeStartServer(handle: Long, socketPath: String): Boolean

    @JvmStatic
    external fun nativeQgeStopServer(handle: Long)

    @JvmStatic
    external fun nativeQgePresentPending(
        handle: Long,
        dstLeft: Int,
        dstTop: Int,
        dstRight: Int,
        dstBottom: Int
    ): Int

    @JvmStatic
    external fun nativeQgeReapplyLastFrame(
        handle: Long,
        dstLeft: Int,
        dstTop: Int,
        dstRight: Int,
        dstBottom: Int
    ): Int

    @JvmStatic
    external fun nativeQgePollState(handle: Long, outFiveInts: IntArray): Boolean

    @JvmStatic
    external fun nativeQgeSendPointer(
        handle: Long,
        x: Int,
        y: Int,
        fbW: Int,
        fbH: Int,
        buttonMask: Int,
        isRelative: Boolean
    ): Boolean

    @JvmStatic
    external fun nativeQgeSendKey(handle: Long, keysym: Int, down: Boolean): Boolean

    @JvmStatic
    external fun nativeQgeSetRefreshRate(handle: Long, hz: Int): Boolean

    @JvmStatic
    external fun nativeQgeSetDisplayFrameRateHint(handle: Long, hz: Int, seamlessOnly: Boolean)

    @JvmStatic
    external fun nativeQgeSetAhbEnabled(handle: Long, enabled: Boolean)

    @JvmStatic
    external fun nativeQgeConsumeFallbackReason(handle: Long): String?

    @JvmStatic
    external fun nativeQgeCopyLatestShmToBitmap(
        handle: Long,
        bitmap: android.graphics.Bitmap,
        forceCopy: Boolean,
        outSixInts: IntArray
    ): Int

    @JvmStatic
    external fun nativeQgeGetDiag(handle: Long, outSevenInts: IntArray): Boolean

    @JvmStatic
    external fun nativeQgeFlushForVmReset(handle: Long)

    @JvmStatic
    external fun nativePurgeUiHeapPages(): Boolean
}
