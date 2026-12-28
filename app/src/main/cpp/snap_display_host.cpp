#include <jni.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <android/rect.h>
#include <android/log.h>
#include <dlfcn.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <vector>
#include <algorithm>
#include "snap_spsc_ipc.h"

#define LOG_TAG "SNAPVM-DISPLAY-JNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// Dynamic AHardwareBuffer symbols (API 26+ safe while preserving minSdk=24)
struct SnapAHardwareBuffer;
struct SnapAHardwareBufferDesc {
    uint32_t width;
    uint32_t height;
    uint32_t layers;
    uint32_t format;
    uint64_t usage;
    uint32_t stride;
    uint32_t rfu0;
    uint64_t rfu1;
};

constexpr uint32_t SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM = 1;
constexpr uint64_t SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN = (3ULL << 4);
constexpr uint64_t SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE = (1ULL << 8);

using FnAhbAllocate = int (*)(const SnapAHardwareBufferDesc*, SnapAHardwareBuffer**);
using FnAhbRelease = void (*)(SnapAHardwareBuffer*);
using FnAhbLock = int (*)(SnapAHardwareBuffer*, uint64_t, int32_t, const ARect*, void**);
using FnAhbUnlock = int (*)(SnapAHardwareBuffer*, int32_t*);
using FnAhbDescribe = void (*)(const SnapAHardwareBuffer*, SnapAHardwareBufferDesc*);
using FnAhbSendHandle = int (*)(const SnapAHardwareBuffer*, int);
using FnAhbRecvHandle = int (*)(int, SnapAHardwareBuffer**);

struct AhbApi {
    FnAhbAllocate allocate = nullptr;
    FnAhbRelease release = nullptr;
    FnAhbLock lock = nullptr;
    FnAhbUnlock unlock = nullptr;
    FnAhbDescribe describe = nullptr;
    FnAhbSendHandle sendHandleToUnixSocket = nullptr;
    FnAhbRecvHandle recvHandleFromUnixSocket = nullptr;
    bool ready = false;

    void initOnce() {
        static std::once_flag flag;
        std::call_once(flag, [this]() {
            void* handle = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
            if (!handle) return;
            allocate = reinterpret_cast<FnAhbAllocate>(dlsym(handle, "AHardwareBuffer_allocate"));
            release = reinterpret_cast<FnAhbRelease>(dlsym(handle, "AHardwareBuffer_release"));
            lock = reinterpret_cast<FnAhbLock>(dlsym(handle, "AHardwareBuffer_lock"));
            unlock = reinterpret_cast<FnAhbUnlock>(dlsym(handle, "AHardwareBuffer_unlock"));
            describe = reinterpret_cast<FnAhbDescribe>(dlsym(handle, "AHardwareBuffer_describe"));
            sendHandleToUnixSocket = reinterpret_cast<FnAhbSendHandle>(dlsym(handle, "AHardwareBuffer_sendHandleToUnixSocket"));
            recvHandleFromUnixSocket = reinterpret_cast<FnAhbRecvHandle>(dlsym(handle, "AHardwareBuffer_recvHandleFromUnixSocket"));
            ready = (allocate && release && lock && unlock && describe);
        });
    }
};

AhbApi gAhbApi;

struct NativeDisplayContext {
    std::mutex lock;
    ANativeWindow* window = nullptr;
    SnapAHardwareBuffer* stagingAhb = nullptr;
    int width = 1280;
    int height = 720;
    bool needsFullFlush = false;

    // Shared memfd SPSC rings mapped once (zero per-frame payload copies)
    snapvm::ipc::DamageRing* damageRing = nullptr;
    size_t damageRingBytes = 0;
    snapvm::ipc::InputRing* inputRing = nullptr;
    size_t inputRingBytes = 0;

    // Hardware cursor overlay (prevents drag/resize flicker when composited natively)
    std::vector<uint32_t> cursorPixels;
    int cursorWidth = 0;
    int cursorHeight = 0;
    int cursorHotX = 0;
    int cursorHotY = 0;
    int cursorX = 0;
    int cursorY = 0;
    bool cursorVisible = false;

    void releaseRingsLocked() {
        if (damageRing && damageRingBytes > 0) {
            munmap(damageRing, damageRingBytes);
            damageRing = nullptr;
            damageRingBytes = 0;
        }
        if (inputRing && inputRingBytes > 0) {
            munmap(inputRing, inputRingBytes);
            inputRing = nullptr;
            inputRingBytes = 0;
        }
    }

    void releaseAhbLocked() {
        if (stagingAhb && gAhbApi.release) {
            gAhbApi.release(stagingAhb);
            stagingAhb = nullptr;
        }
    }

    void ensureAhbLocked(int w, int h) {
        gAhbApi.initOnce();
        if (!gAhbApi.ready || w <= 0 || h <= 0) return;
        if (stagingAhb) {
            SnapAHardwareBufferDesc desc{};
            gAhbApi.describe(stagingAhb, &desc);
            if (static_cast<int>(desc.width) == w && static_cast<int>(desc.height) == h) {
                return;
            }
            releaseAhbLocked();
        }
        SnapAHardwareBufferDesc req{};
        req.width = static_cast<uint32_t>(w);
        req.height = static_cast<uint32_t>(h);
        req.layers = 1;
        req.format = SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
        req.usage = SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
        SnapAHardwareBuffer* allocated = nullptr;
        if (gAhbApi.allocate(&req, &allocated) == 0 && allocated != nullptr) {
            stagingAhb = allocated;
        }
    }

    void compositeCursorLocked(uint32_t* dstRgba, int dstStridePixels, int dstW, int dstH) {
        if (!cursorVisible || cursorWidth <= 0 || cursorHeight <= 0 || cursorPixels.empty()) return;
        const int drawX = cursorX - cursorHotX;
        const int drawY = cursorY - cursorHotY;
        for (int cy = 0; cy < cursorHeight; ++cy) {
            const int ty = drawY + cy;
            if (ty < 0 || ty >= dstH) continue;
            uint32_t* dstRow = dstRgba + (ty * dstStridePixels);
            const uint32_t* srcRow = cursorPixels.data() + (cy * cursorWidth);
            for (int cx = 0; cx < cursorWidth; ++cx) {
                const int tx = drawX + cx;
                if (tx < 0 || tx >= dstW) continue;
                const uint32_t src = srcRow[cx];
                const uint32_t sa = (src >> 24) & 0xFFu;
                if (sa == 0) continue;
                if (sa == 255) {
                    dstRow[tx] = src;
                } else {
                    const uint32_t dst = dstRow[tx];
                    const uint32_t invA = 255u - sa;
                    const uint32_t r = (((src & 0xFFu) * sa) + ((dst & 0xFFu) * invA)) / 255u;
                    const uint32_t g = ((((src >> 8) & 0xFFu) * sa) + (((dst >> 8) & 0xFFu) * invA)) / 255u;
                    const uint32_t b = ((((src >> 16) & 0xFFu) * sa) + (((dst >> 16) & 0xFFu) * invA)) / 255u;
                    dstRow[tx] = 0xFF000000u | (b << 16) | (g << 8) | r;
                }
            }
        }
    }

    bool ensureGeometryLocked(int srcW, int srcH) {
        if (!window || srcW <= 0 || srcH <= 0) return false;
        if (width != srcW || height != srcH) {
            const int oldW = width;
            const int oldH = height;
            width = srcW;
            height = srcH;
            ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_RGBA_8888);
            ensureAhbLocked(width, height);
            shadowRgba.assign(static_cast<size_t>(width) * static_cast<size_t>(height), 0xFF000000u);
            needsFullFlush = true;
            LOGI("Display geometry resize %dx%d -> %dx%d format=RGBA_8888", oldW, oldH, width, height);
        }
        return true;
    }

    static bool clampDirtyRect(int rx, int ry, int rw, int rh, int maxW, int maxH, ARect& out) {
        if (maxW <= 0 || maxH <= 0 || rw <= 0 || rh <= 0) return false;
        const int64_t x0 = std::max<int64_t>(0, rx);
        const int64_t y0 = std::max<int64_t>(0, ry);
        const int64_t x1 = std::min<int64_t>(maxW, static_cast<int64_t>(rx) + rw);
        const int64_t y1 = std::min<int64_t>(maxH, static_cast<int64_t>(ry) + rh);
        if (x1 <= x0 || y1 <= y0) return false;
        out.left = static_cast<int32_t>(x0);
        out.top = static_cast<int32_t>(y0);
        out.right = static_cast<int32_t>(x1);
        out.bottom = static_cast<int32_t>(y1);
        return true;
    }

    static inline uint32_t swizzleBgraToRgba(uint32_t bgra) {
        // Little-endian memory layout: BGRA (B=byte0, G=byte1, R=byte2, A=byte3) -> RGBA (R=byte0, G=byte1, B=byte2, A=byte3)
        return (bgra & 0xFF00FF00u) | ((bgra & 0x00FF0000u) >> 16) | ((bgra & 0x000000FFu) << 16) | 0xFF000000u;
    }

    static inline uint32_t expandRgb565ToRgba(uint16_t px) {
        const uint32_t r = (static_cast<uint32_t>(px >> 11) & 0x1Fu);
        const uint32_t g = (static_cast<uint32_t>(px >> 5) & 0x3Fu);
        const uint32_t b = (static_cast<uint32_t>(px) & 0x1Fu);
        const uint32_t r8 = (r << 3) | (r >> 2);
        const uint32_t g8 = (g << 2) | (g >> 4);
        const uint32_t b8 = (b << 3) | (b >> 2);
        return 0xFF000000u | (b8 << 16) | (g8 << 8) | r8;
    }

    // Shadow framebuffer used for partial dirty-rect / CopyRect incremental updates without full-frame re-uploads
    std::vector<uint32_t> shadowRgba;

    void ensureShadowLocked(int w, int h) {
        const size_t needed = static_cast<size_t>(std::max(1, w)) * static_cast<size_t>(std::max(1, h));
        if (shadowRgba.size() != needed) {
            shadowRgba.assign(needed, 0xFF000000u);
        }
    }

    bool flushShadowRectLocked(const ARect* dirtyRect) {
        if (!window || shadowRgba.empty()) return false;
        ARect rect{};
        if (dirtyRect != nullptr &&
            clampDirtyRect(dirtyRect->left, dirtyRect->top,
                           dirtyRect->right - dirtyRect->left,
                           dirtyRect->bottom - dirtyRect->top,
                           width, height, rect)) {
            // Keep dirty rect valid for partial lock
        } else {
            rect = ARect{0, 0, width, height};
        }

        ANativeWindow_Buffer outBuf{};
        ARect lockBounds = rect;
        if (ANativeWindow_lock(window, &outBuf, &lockBounds) != 0) {
            return false;
        }
        auto* dstBase = reinterpret_cast<uint32_t*>(outBuf.bits);
        const int copyTop = std::max(0, std::min<int>(lockBounds.top, outBuf.height));
        const int copyBottom = std::max(copyTop, std::min<int>(lockBounds.bottom, std::min(height, outBuf.height)));
        const int copyLeft = std::max(0, std::min<int>(lockBounds.left, outBuf.width));
        const int copyRight = std::max(copyLeft, std::min<int>(lockBounds.right, std::min(width, outBuf.width)));
        const size_t rowBytes = static_cast<size_t>(copyRight - copyLeft) * 4u;

        if (rowBytes > 0) {
            for (int row = copyTop; row < copyBottom; ++row) {
                std::memcpy(
                    dstBase + (static_cast<size_t>(row) * static_cast<size_t>(outBuf.stride)) + copyLeft,
                    shadowRgba.data() + (static_cast<size_t>(row) * static_cast<size_t>(width)) + copyLeft,
                    rowBytes
                );
            }
        }
        compositeCursorLocked(dstBase, outBuf.stride, outBuf.width, outBuf.height);
        ANativeWindow_unlockAndPost(window);
        return true;
    }

    bool presentRgbaLocked(const uint8_t* srcRgba, int srcW, int srcH, int srcStrideBytes) {
        return presentRgbaRegionLocked(srcRgba, srcW, srcH, srcStrideBytes, 0, 0, srcW, srcH);
    }

    bool presentRgbaRegionLocked(
        const uint8_t* srcRgba,
        int srcW,
        int srcH,
        int srcStrideBytes,
        int dirtyX,
        int dirtyY,
        int dirtyW,
        int dirtyH
    ) {
        if (!ensureGeometryLocked(srcW, srcH) || !srcRgba || srcStrideBytes < srcW * 4) return false;
        ARect rect{};
        if (!clampDirtyRect(dirtyX, dirtyY, dirtyW, dirtyH, srcW, srcH, rect)) {
            rect = ARect{0, 0, srcW, srcH};
        }
        const bool isPartial = !(rect.left == 0 && rect.top == 0 && rect.right == srcW && rect.bottom == srcH);
        if (isPartial) {
            ensureShadowLocked(srcW, srcH);
            const size_t rowBytes = static_cast<size_t>(rect.right - rect.left) * 4u;
            for (int row = rect.top; row < rect.bottom; ++row) {
                std::memcpy(
                    reinterpret_cast<uint8_t*>(shadowRgba.data() + (static_cast<size_t>(row) * static_cast<size_t>(srcW)) + rect.left),
                    srcRgba + (static_cast<size_t>(row) * static_cast<size_t>(srcStrideBytes)) + (static_cast<size_t>(rect.left) * 4u),
                    rowBytes
                );
            }
            if (needsFullFlush) {
                needsFullFlush = false;
                return flushShadowRectLocked(nullptr);
            }
            return flushShadowRectLocked(&rect);
        }
        needsFullFlush = false;

        ANativeWindow_Buffer outBuf{};
        if (ANativeWindow_lock(window, &outBuf, nullptr) != 0) {
            return false;
        }
        auto* dstBase = reinterpret_cast<uint8_t*>(outBuf.bits);
        const int dstStrideBytes = outBuf.stride * 4;
        const int copyRows = std::min(srcH, outBuf.height);
        const int copyColsBytes = std::min(srcW, outBuf.width) * 4;

        for (int row = 0; row < copyRows; ++row) {
            std::memcpy(
                dstBase + (static_cast<size_t>(row) * static_cast<size_t>(dstStrideBytes)),
                srcRgba + (static_cast<size_t>(row) * static_cast<size_t>(srcStrideBytes)),
                static_cast<size_t>(copyColsBytes)
            );
        }
        compositeCursorLocked(reinterpret_cast<uint32_t*>(outBuf.bits), outBuf.stride, outBuf.width, outBuf.height);
        ANativeWindow_unlockAndPost(window);
        return true;
    }

    bool presentBgraRegionLocked(
        const uint8_t* srcBgra,
        int srcW,
        int srcH,
        int srcStrideBytes,
        int dstX,
        int dstY,
        int regionW,
        int regionH
    ) {
        if (!window || !srcBgra || srcW <= 0 || srcH <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 4) {
            return false;
        }
        ensureGeometryLocked(srcW, srcH);
        ensureShadowLocked(srcW, srcH);
        ARect rect{};
        if (!clampDirtyRect(dstX, dstY, regionW, regionH, srcW, srcH, rect)) return false;

        const int copyW = rect.right - rect.left;
        const int copyH = rect.bottom - rect.top;
        for (int r = 0; r < copyH; ++r) {
            const auto* srcRow = reinterpret_cast<const uint32_t*>(
                srcBgra + (static_cast<size_t>(r) * static_cast<size_t>(srcStrideBytes))
            );
            uint32_t* dstRow = shadowRgba.data() + (static_cast<size_t>(rect.top + r) * static_cast<size_t>(width)) + rect.left;
            for (int c = 0; c < copyW; ++c) {
                dstRow[c] = swizzleBgraToRgba(srcRow[c]);
            }
        }
        if (needsFullFlush) {
            needsFullFlush = false;
            return flushShadowRectLocked(nullptr);
        }
        return flushShadowRectLocked(&rect);
    }

    bool presentRgb565RegionLocked(
        const uint8_t* src565,
        int srcW,
        int srcH,
        int srcStrideBytes,
        int dstX,
        int dstY,
        int regionW,
        int regionH
    ) {
        if (!window || !src565 || srcW <= 0 || srcH <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 2) {
            return false;
        }
        ensureGeometryLocked(srcW, srcH);
        ensureShadowLocked(srcW, srcH);
        ARect rect{};
        if (!clampDirtyRect(dstX, dstY, regionW, regionH, srcW, srcH, rect)) return false;

        const int copyW = rect.right - rect.left;
        const int copyH = rect.bottom - rect.top;
        for (int r = 0; r < copyH; ++r) {
            const auto* srcRow = reinterpret_cast<const uint16_t*>(
                src565 + (static_cast<size_t>(r) * static_cast<size_t>(srcStrideBytes))
            );
            uint32_t* dstRow = shadowRgba.data() + (static_cast<size_t>(rect.top + r) * static_cast<size_t>(width)) + rect.left;
            for (int c = 0; c < copyW; ++c) {
                dstRow[c] = expandRgb565ToRgba(srcRow[c]);
            }
        }
        if (needsFullFlush) {
            needsFullFlush = false;
            return flushShadowRectLocked(nullptr);
        }
        return flushShadowRectLocked(&rect);
    }

    bool copyRectLocked(int srcX, int srcY, int dstX, int dstY, int copyW, int copyH) {
        if (!window || shadowRgba.empty() || copyW <= 0 || copyH <= 0) return false;
        // Clamp both source and destination bounds safely
        const int sx0 = std::max(0, srcX);
        const int sy0 = std::max(0, srcY);
        const int dx0 = std::max(0, dstX);
        const int dy0 = std::max(0, dstY);
        const int actualW = std::min(copyW, std::min(width - sx0, width - dx0));
        const int actualH = std::min(copyH, std::min(height - sy0, height - dy0));
        if (actualW <= 0 || actualH <= 0) return false;

        const size_t rowBytes = static_cast<size_t>(actualW) * 4u;
        if (dy0 > sy0) {
            for (int r = actualH - 1; r >= 0; --r) {
                std::memmove(
                    shadowRgba.data() + (static_cast<size_t>(dy0 + r) * static_cast<size_t>(width)) + dx0,
                    shadowRgba.data() + (static_cast<size_t>(sy0 + r) * static_cast<size_t>(width)) + sx0,
                    rowBytes
                );
            }
        } else {
            for (int r = 0; r < actualH; ++r) {
                std::memmove(
                    shadowRgba.data() + (static_cast<size_t>(dy0 + r) * static_cast<size_t>(width)) + dx0,
                    shadowRgba.data() + (static_cast<size_t>(sy0 + r) * static_cast<size_t>(width)) + sx0,
                    rowBytes
                );
            }
        }
        ARect dirty{dx0, dy0, dx0 + actualW, dy0 + actualH};
        return flushShadowRectLocked(&dirty);
    }
};

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeCreateHost(
    JNIEnv*, jclass, jint width, jint height
) {
    auto* ctx = new NativeDisplayContext();
    ctx->width = std::max(1, static_cast<int>(width));
    ctx->height = std::max(1, static_cast<int>(height));
    gAhbApi.initOnce();
    LOGI("Created native display host %dx%d (AHB=%d, pageSize=%zu)",
         ctx->width, ctx->height, gAhbApi.ready ? 1 : 0, snapvm::ipc::runtimePageSize());
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeDestroyHost(
    JNIEnv*, jclass, jlong handle
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        ctx->releaseRingsLocked();
        ctx->releaseAhbLocked();
        if (ctx->window) {
            ANativeWindow_release(ctx->window);
            ctx->window = nullptr;
        }
    }
    delete ctx;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeBindSurface(
    JNIEnv* env, jclass, jlong handle, jobject surface, jint width, jint height
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (ctx->window) {
        ANativeWindow_release(ctx->window);
        ctx->window = nullptr;
    }
    if (!surface) return JNI_TRUE;
    ctx->window = ANativeWindow_fromSurface(env, surface);
    if (!ctx->window) {
        LOGE("ANativeWindow_fromSurface returned null");
        return JNI_FALSE;
    }
    ctx->width = std::max(1, static_cast<int>(width));
    ctx->height = std::max(1, static_cast<int>(height));
    ctx->needsFullFlush = true;
    ANativeWindow_setBuffersGeometry(ctx->window, ctx->width, ctx->height, WINDOW_FORMAT_RGBA_8888);
    ctx->ensureAhbLocked(ctx->width, ctx->height);
    LOGI("Bound surface %dx%d format=RGBA_8888", ctx->width, ctx->height);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentRgbaDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer, jint width, jint height, jint strideBytes
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || width <= 0 || height <= 0 || strideBytes < width * 4) return JNI_FALSE;
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(strideBytes) * static_cast<uint64_t>(height);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentRgbaLocked(src, width, height, strideBytes) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentShmFd(
    JNIEnv*, jclass, jlong handle, jint shmFd, jint offsetBytes, jint width, jint height, jint strideBytes
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || shmFd < 0 || offsetBytes < 0 || width <= 0 || height <= 0 || strideBytes < width * 4) {
        return JNI_FALSE;
    }
    const uint64_t frameBytes = static_cast<uint64_t>(strideBytes) * static_cast<uint64_t>(height);
    const uint64_t totalSize64 = static_cast<uint64_t>(offsetBytes) + frameBytes;
    if (totalSize64 == 0ULL || totalSize64 > (512ULL * 1024ULL * 1024ULL)) {
        return JNI_FALSE;
    }
    const size_t totalSize = static_cast<size_t>(totalSize64);
    if (!snapvm::ipc::validateFdMinSize(shmFd, totalSize)) {
        LOGE("nativePresentShmFd rejected undersized FD (required=%zu)", totalSize);
        return JNI_FALSE;
    }
    void* mapped = mmap(nullptr, totalSize, PROT_READ, MAP_SHARED, shmFd, 0);
    if (mapped == MAP_FAILED) {
        return JNI_FALSE;
    }
    bool ok = false;
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        ok = ctx->presentRgbaLocked(
            reinterpret_cast<const uint8_t*>(mapped) + offsetBytes,
            width,
            height,
            strideBytes
        );
    }
    munmap(mapped, totalSize);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeUpdateCursor(
    JNIEnv* env, jclass, jlong handle, jintArray rgbaPixels, jint w, jint h, jint hotX, jint hotY, jint x, jint y, jboolean visible
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    std::lock_guard<std::mutex> guard(ctx->lock);
    ctx->cursorX = x;
    ctx->cursorY = y;
    ctx->cursorHotX = hotX;
    ctx->cursorHotY = hotY;
    ctx->cursorVisible = (visible == JNI_TRUE);
    if (rgbaPixels != nullptr && w > 0 && h > 0 && w <= 512 && h <= 512) {
        const jsize len = env->GetArrayLength(rgbaPixels);
        const int64_t pixelCount = static_cast<int64_t>(w) * static_cast<int64_t>(h);
        if (static_cast<int64_t>(len) >= pixelCount) {
            ctx->cursorWidth = w;
            ctx->cursorHeight = h;
            ctx->cursorPixels.resize(static_cast<size_t>(pixelCount));
            env->GetIntArrayRegion(rgbaPixels, 0, static_cast<jsize>(pixelCount), reinterpret_cast<jint*>(ctx->cursorPixels.data()));
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                ctx->cursorWidth = 0;
                ctx->cursorHeight = 0;
                ctx->cursorPixels.clear();
            }
        }
    }
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeSupportsHardwareBuffer(
    JNIEnv*, jclass
) {
    gAhbApi.initOnce();
    return gAhbApi.ready ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeGetHostPageSize(
    JNIEnv*, jclass
) {
    return static_cast<jint>(snapvm::ipc::runtimePageSize());
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeCreateSharedRingFd(
    JNIEnv* env, jclass, jstring name, jint minBytes
) {
    const char* cname = name ? env->GetStringUTFChars(name, nullptr) : "snapvm_ring";
    const int fd = snapvm::ipc::createMemfd(cname, static_cast<size_t>(std::max(4096, static_cast<int>(minBytes))));
    if (name && cname) env->ReleaseStringUTFChars(name, cname);
    return static_cast<jint>(fd);
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeSendFdOverUnixSocket(
    JNIEnv*, jclass, jint sockFd, jint fdToSend, jint tag
) {
    return snapvm::ipc::sendFdOverUnixSocket(sockFd, fdToSend, static_cast<uint32_t>(tag)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeRecvFdOverUnixSocket(
    JNIEnv*, jclass, jint sockFd
) {
    uint32_t tag = 0;
    return static_cast<jint>(snapvm::ipc::recvFdOverUnixSocket(sockFd, &tag));
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeDupFdCloexec(
    JNIEnv*, jclass, jint fd
) {
    return static_cast<jint>(snapvm::ipc::dupFdCloexec(fd));
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeAttachDamageRingFd(
    JNIEnv*, jclass, jlong handle, jint ringFd
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || ringFd < 0) return JNI_FALSE;
    const size_t bytes = snapvm::ipc::alignToRuntimePage(sizeof(snapvm::ipc::DamageRing));
    if (bytes == 0U || !snapvm::ipc::validateFdMinSize(ringFd, bytes)) {
        LOGE("nativeAttachDamageRingFd rejected undersized FD (required=%zu)", bytes);
        return JNI_FALSE;
    }
    void* mem = mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, ringFd, 0);
    if (mem == MAP_FAILED) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (ctx->damageRing && ctx->damageRingBytes > 0) {
        munmap(ctx->damageRing, ctx->damageRingBytes);
    }
    ctx->damageRing = reinterpret_cast<snapvm::ipc::DamageRing*>(mem);
    ctx->damageRingBytes = bytes;
    ctx->damageRing->initIfNeeded();
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePushDamageEvent(
    JNIEnv*, jclass, jlong handle, jint x, jint y, jint w, jint h, jint frameSeq
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (!ctx->damageRing) return JNI_FALSE;
    snapvm::ipc::DamageEvent ev{x, y, w, h, static_cast<uint32_t>(frameSeq), 0U};
    return ctx->damageRing->push(ev) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePopDamageEvent(
    JNIEnv* env, jclass, jlong handle, jintArray outFiveInts
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !outFiveInts || env->GetArrayLength(outFiveInts) < 5) return JNI_FALSE;
    snapvm::ipc::DamageEvent ev{};
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        if (!ctx->damageRing || !ctx->damageRing->pop(ev)) return JNI_FALSE;
    }
    jint vals[5] = {ev.x, ev.y, ev.width, ev.height, static_cast<jint>(ev.frameSeq)};
    env->SetIntArrayRegion(outFiveInts, 0, 5, vals);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeAttachInputRingFd(
    JNIEnv*, jclass, jlong handle, jint ringFd
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || ringFd < 0) return JNI_FALSE;
    const size_t bytes = snapvm::ipc::alignToRuntimePage(sizeof(snapvm::ipc::InputRing));
    if (bytes == 0U || !snapvm::ipc::validateFdMinSize(ringFd, bytes)) {
        LOGE("nativeAttachInputRingFd rejected undersized FD (required=%zu)", bytes);
        return JNI_FALSE;
    }
    void* mem = mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, ringFd, 0);
    if (mem == MAP_FAILED) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (ctx->inputRing && ctx->inputRingBytes > 0) {
        munmap(ctx->inputRing, ctx->inputRingBytes);
    }
    ctx->inputRing = reinterpret_cast<snapvm::ipc::InputRing*>(mem);
    ctx->inputRingBytes = bytes;
    ctx->inputRing->initIfNeeded();
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePushInputEvent(
    JNIEnv*, jclass, jlong handle, jint type, jint code, jint x, jint y, jint value
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (!ctx->inputRing) return JNI_FALSE;
    snapvm::ipc::InputEvent ev{type, code, x, y, value, 0U};
    return ctx->inputRing->push(ev) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePopInputEvent(
    JNIEnv* env, jclass, jlong handle, jintArray outFiveInts
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !outFiveInts || env->GetArrayLength(outFiveInts) < 5) return JNI_FALSE;
    snapvm::ipc::InputEvent ev{};
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        if (!ctx->inputRing || !ctx->inputRing->pop(ev)) return JNI_FALSE;
    }
    jint vals[5] = {ev.type, ev.code, ev.x, ev.y, ev.value};
    env->SetIntArrayRegion(outFiveInts, 0, 5, vals);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentRgbaRegionDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer,
    jint width, jint height, jint strideBytes,
    jint dirtyX, jint dirtyY, jint dirtyW, jint dirtyH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || width <= 0 || height <= 0 || strideBytes < width * 4) return JNI_FALSE;
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(strideBytes) * static_cast<uint64_t>(height);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentRgbaRegionLocked(src, width, height, strideBytes, dirtyX, dirtyY, dirtyW, dirtyH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentBgraRegionDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer,
    jint fbWidth, jint fbHeight, jint srcStrideBytes,
    jint dstX, jint dstY, jint regionW, jint regionH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || fbWidth <= 0 || fbHeight <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 4) {
        return JNI_FALSE;
    }
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(srcStrideBytes) * static_cast<uint64_t>(regionH);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentBgraRegionLocked(src, fbWidth, fbHeight, srcStrideBytes, dstX, dstY, regionW, regionH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentRgb565RegionDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer,
    jint fbWidth, jint fbHeight, jint srcStrideBytes,
    jint dstX, jint dstY, jint regionW, jint regionH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || fbWidth <= 0 || fbHeight <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 2) {
        return JNI_FALSE;
    }
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(srcStrideBytes) * static_cast<uint64_t>(regionH);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentRgb565RegionLocked(src, fbWidth, fbHeight, srcStrideBytes, dstX, dstY, regionW, regionH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentArgbIntsRegion(
    JNIEnv* env, jclass, jlong handle, jintArray argbPixels,
    jint fbWidth, jint fbHeight,
    jint dirtyX, jint dirtyY, jint dirtyW, jint dirtyH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !argbPixels || fbWidth <= 0 || fbHeight <= 0) return JNI_FALSE;
    const jsize len = env->GetArrayLength(argbPixels);
    const uint64_t expectedPixels = static_cast<uint64_t>(fbWidth) * static_cast<uint64_t>(fbHeight);
    if (len <= 0 || static_cast<uint64_t>(len) < expectedPixels) return JNI_FALSE;

    jint* raw = env->GetIntArrayElements(argbPixels, nullptr);
    if (!raw) return JNI_FALSE;
    bool ok = false;
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        ARect clamped{};
        if (NativeDisplayContext::clampDirtyRect(dirtyX, dirtyY, dirtyW, dirtyH, fbWidth, fbHeight, clamped)) {
            const int copyW = clamped.right - clamped.left;
            const int copyH = clamped.bottom - clamped.top;
            const auto* regionStart = reinterpret_cast<const uint8_t*>(
                raw + (static_cast<size_t>(clamped.top) * static_cast<size_t>(fbWidth)) + static_cast<size_t>(clamped.left)
            );
            ok = ctx->presentBgraRegionLocked(
                regionStart,
                fbWidth,
                fbHeight,
                fbWidth * 4,
                clamped.left,
                clamped.top,
                copyW,
                copyH
            );
        }
    }
    env->ReleaseIntArrayElements(argbPixels, raw, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeCopyRect(
    JNIEnv*, jclass, jlong handle, jint srcX, jint srcY, jint dstX, jint dstY, jint copyW, jint copyH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->copyRectLocked(srcX, srcY, dstX, dstY, copyW, copyH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeIsAhbZeroCopyReady(
    JNIEnv*, jclass, jlong handle
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return (ctx->stagingAhb != nullptr && ctx->window != nullptr) ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
