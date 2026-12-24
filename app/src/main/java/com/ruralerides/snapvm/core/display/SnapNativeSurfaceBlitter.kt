package com.ruralerides.snapvm.core.display

import android.graphics.Bitmap
import android.view.Surface
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Shared Lorie/Termux-X11-style C/JNI display blitter facade used uniformly across
 * **Wine**, **SnapLinux**, and **QEMU**.
 *
 * When `libsnapvm_core.so` is compiled and loaded, frames route straight through
 * `ANativeWindow` + `AHardwareBuffer` with native dirty-rect locking, BGRA→RGBA /
 * RGB565→RGBA expansion, MIT-SHM FD presentation, CopyRect scrolling, and alpha-blended
 * hardware cursor compositing — eliminating per-frame Kotlin `Bitmap` copies and GC churn.
 *
 * When `libsnapvm_core.so` is unavailable (e.g., JVM unit tests or non-NDK builds),
 * reports [BlitterBackend.JVM_HARDWARE_CANVAS] cleanly and preserves clamped dirty-rect math.
 */
class SnapNativeSurfaceBlitter(
    initialWidth: Int = 1280,
    initialHeight: Int = 720
) : AutoCloseable {

    enum class BlitterBackend(val label: String) {
        NATIVE_ANATIVEWINDOW_AHB("Native C++ ANativeWindow + AHardwareBuffer"),
        NATIVE_ANATIVEWINDOW("Native C++ ANativeWindow Dirty-Rect"),
        JVM_HARDWARE_CANVAS("Hardware Canvas Fallback")
    }

    data class ClampedRect(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int
    ) {
        val right: Int get() = left + width
        val bottom: Int get() = top + height
    }

    companion object {
        /**
         * Overflow-safe dirty rectangle clamp matching `NativeDisplayContext::clampDirtyRect`.
         */
        fun clampRect(x: Int, y: Int, w: Int, h: Int, maxW: Int, maxH: Int): ClampedRect? {
            if (maxW <= 0 || maxH <= 0 || w <= 0 || h <= 0) return null
            val x0 = max(0L, x.toLong())
            val y0 = max(0L, y.toLong())
            val x1 = min(maxW.toLong(), x.toLong() + w.toLong())
            val y1 = min(maxH.toLong(), y.toLong() + h.toLong())
            if (x1 <= x0 || y1 <= y0) return null
            return ClampedRect(
                left = x0.toInt(),
                top = y0.toInt(),
                width = (x1 - x0).toInt(),
                height = (y1 - y0).toInt()
            )
        }
    }

    private var nativeHandle: Long = if (NativeDisplayJniBridge.isNativeLoaded) {
        runCatching { NativeDisplayJniBridge.nativeCreateHost(max(1, initialWidth), max(1, initialHeight)) }
            .getOrDefault(0L)
    } else {
        0L
    }

    @Volatile
    private var width: Int = max(1, initialWidth)

    @Volatile
    private var height: Int = max(1, initialHeight)

    @Volatile
    private var surfaceBound: Boolean = false

    val isNativeActive: Boolean
        get() = NativeDisplayJniBridge.isNativeLoaded && nativeHandle != 0L

    fun activeBackend(): BlitterBackend = when {
        isNativeActive && runCatching { NativeDisplayJniBridge.nativeIsAhbZeroCopyReady(nativeHandle) }.getOrDefault(false) ->
            BlitterBackend.NATIVE_ANATIVEWINDOW_AHB
        isNativeActive -> BlitterBackend.NATIVE_ANATIVEWINDOW
        else -> BlitterBackend.JVM_HARDWARE_CANVAS
    }

    fun bindSurface(surface: Surface?, fbWidth: Int = width, fbHeight: Int = height): Boolean {
        width = max(1, fbWidth)
        height = max(1, fbHeight)
        surfaceBound = (surface != null)
        if (!isNativeActive) return false
        return runCatching {
            NativeDisplayJniBridge.nativeBindSurface(nativeHandle, surface, width, height)
        }.getOrDefault(false)
    }

    fun presentRgbaDirect(
        buffer: ByteBuffer,
        fbWidth: Int,
        fbHeight: Int,
        strideBytes: Int = fbWidth * 4,
        dirtyX: Int = 0,
        dirtyY: Int = 0,
        dirtyW: Int = fbWidth,
        dirtyH: Int = fbHeight
    ): Boolean {
        if (!isNativeActive || !surfaceBound) return false
        val rect = clampRect(dirtyX, dirtyY, dirtyW, dirtyH, fbWidth, fbHeight) ?: return false
        return NativeDisplayJniBridge.nativePresentRgbaRegionDirect(
            nativeHandle, buffer, fbWidth, fbHeight, strideBytes,
            rect.left, rect.top, rect.width, rect.height
        )
    }

    fun presentBgraRegionDirect(
        buffer: ByteBuffer,
        fbWidth: Int,
        fbHeight: Int,
        srcStrideBytes: Int,
        dstX: Int,
        dstY: Int,
        regionW: Int,
        regionH: Int
    ): Boolean {
        if (!isNativeActive || !surfaceBound) return false
        val rect = clampRect(dstX, dstY, regionW, regionH, fbWidth, fbHeight) ?: return false
        return NativeDisplayJniBridge.nativePresentBgraRegionDirect(
            nativeHandle, buffer, fbWidth, fbHeight, srcStrideBytes,
            rect.left, rect.top, rect.width, rect.height
        )
    }

    fun presentRgb565RegionDirect(
        buffer: ByteBuffer,
        fbWidth: Int,
        fbHeight: Int,
        srcStrideBytes: Int,
        dstX: Int,
        dstY: Int,
        regionW: Int,
        regionH: Int
    ): Boolean {
        if (!isNativeActive || !surfaceBound) return false
        val rect = clampRect(dstX, dstY, regionW, regionH, fbWidth, fbHeight) ?: return false
        return NativeDisplayJniBridge.nativePresentRgb565RegionDirect(
            nativeHandle, buffer, fbWidth, fbHeight, srcStrideBytes,
            rect.left, rect.top, rect.width, rect.height
        )
    }

    fun presentBitmap(
        bitmap: Bitmap,
        dirtyX: Int = 0,
        dirtyY: Int = 0,
        dirtyW: Int = bitmap.width,
        dirtyH: Int = bitmap.height
    ): Boolean {
        if (!isNativeActive || !surfaceBound || bitmap.isRecycled) return false
        val w = bitmap.width
        val h = bitmap.height
        val rect = clampRect(dirtyX, dirtyY, dirtyW, dirtyH, w, h) ?: return false
        if (bitmap.config == Bitmap.Config.ARGB_8888) {
            val buf = ByteBuffer.allocateDirect(bitmap.byteCount)
            bitmap.copyPixelsToBuffer(buf)
            buf.rewind()
            return NativeDisplayJniBridge.nativePresentRgbaRegionDirect(
                nativeHandle, buf, w, h, bitmap.rowBytes,
                rect.left, rect.top, rect.width, rect.height
            )
        }
        return false
    }

    fun presentShmFd(
        shmFd: Int,
        offsetBytes: Int,
        fbWidth: Int,
        fbHeight: Int,
        strideBytes: Int
    ): Boolean {
        if (!isNativeActive || !surfaceBound || shmFd < 0) return false
        return NativeDisplayJniBridge.nativePresentShmFd(
            nativeHandle, shmFd, offsetBytes, fbWidth, fbHeight, strideBytes
        )
    }

    fun copyRect(srcX: Int, srcY: Int, dstX: Int, dstY: Int, copyW: Int, copyH: Int): Boolean {
        if (!isNativeActive || !surfaceBound || copyW <= 0 || copyH <= 0) return false
        return NativeDisplayJniBridge.nativeCopyRect(nativeHandle, srcX, srcY, dstX, dstY, copyW, copyH)
    }

    fun updateCursor(
        rgbaPixels: IntArray?,
        cursorW: Int,
        cursorH: Int,
        hotX: Int,
        hotY: Int,
        x: Int,
        y: Int,
        visible: Boolean
    ) {
        if (!isNativeActive) return
        NativeDisplayJniBridge.nativeUpdateCursor(nativeHandle, rgbaPixels, cursorW, cursorH, hotX, hotY, x, y, visible)
    }

    override fun close() {
        val h = nativeHandle
        nativeHandle = 0L
        surfaceBound = false
        if (h != 0L && NativeDisplayJniBridge.isNativeLoaded) {
            runCatching { NativeDisplayJniBridge.nativeDestroyHost(h) }
        }
    }
}
