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

    bool presentRgbaLocked(const uint8_t* srcRgba, int srcW, int srcH, int srcStrideBytes) {
        if (!window || !srcRgba || srcW <= 0 || srcH <= 0) return false;
        if (width != srcW || height != srcH) {
            width = srcW;
            height = srcH;
            ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_RGBA_8888);
            ensureAhbLocked(width, height);
        }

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
                dstBase + (row * dstStrideBytes),
                srcRgba + (row * srcStrideBytes),
                static_cast<size_t>(copyColsBytes)
            );
        }
        compositeCursorLocked(reinterpret_cast<uint32_t*>(outBuf.bits), outBuf.stride, outBuf.width, outBuf.height);
        ANativeWindow_unlockAndPost(window);
        return true;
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
    ANativeWindow_setBuffersGeometry(ctx->window, ctx->width, ctx->height, WINDOW_FORMAT_RGBA_8888);
    ctx->ensureAhbLocked(ctx->width, ctx->height);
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

} // extern "C"
