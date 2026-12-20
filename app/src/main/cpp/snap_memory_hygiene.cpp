#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <malloc.h>
#include <sys/mman.h>
#include <unistd.h>
#include <cstdint>
#include <cstring>
#include <mutex>
#include "snap_spsc_ipc.h"

#define LOG_TAG "SNAPVM-MEM-HYGIENE"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

#ifndef M_DECAY_TIME
#define M_DECAY_TIME (-100)
#endif

#ifndef M_PURGE
#define M_PURGE (-101)
#endif

namespace {

using FnMallopt = int (*)(int, int);

FnMallopt resolveMallopt() {
    static std::once_flag flag;
    static FnMallopt fn = nullptr;
    std::call_once(flag, []() {
        fn = reinterpret_cast<FnMallopt>(dlsym(RTLD_DEFAULT, "mallopt"));
    });
    return fn;
}

struct ReusableMmapBuffer {
    void* addr = nullptr;
    size_t sizeBytes = 0U;
};

} // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativeGetRuntimePageSize(JNIEnv*, jclass) {
    return static_cast<jint>(snapvm::ipc::runtimePageSize());
}

/**
 * Triggers Android Scudo allocator aggressive decay (`M_DECAY_TIME = 0`) when worker threads go idle.
 */
JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativeHintScudoDecayNow(JNIEnv*, jclass) {
#if defined(__BIONIC__)
    const FnMallopt malloptFn = resolveMallopt();
    if (!malloptFn) return JNI_FALSE;
    const int rc = malloptFn(M_DECAY_TIME, 0);
    return (rc == 1) ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

/**
 * Triggers Android Scudo allocator immediate page purge (`M_PURGE`) on session shutdown or
 * `ComponentCallbacks2.onTrimMemory` so lingering RSS does not provoke `lmkd`.
 */
JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativePurgeScudoPages(JNIEnv*, jclass) {
#if defined(__BIONIC__)
    const FnMallopt malloptFn = resolveMallopt();
    if (!malloptFn) return JNI_FALSE;
    const int rc = malloptFn(M_PURGE, 0);
    LOGI("Scudo M_PURGE invoked (rc=%d, pageSize=%zu)", rc, snapvm::ipc::runtimePageSize());
    return (rc == 1) ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

/**
 * Allocates a page-aligned (>64 KB) virtual address reservation backed by anonymous mmap.
 */
JNIEXPORT jlong JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativeReserveReusableBuffer(
    JNIEnv*, jclass, jlong minSizeBytes
) {
    if (minSizeBytes <= 0L) return 0L;
    const size_t aligned = snapvm::ipc::alignToRuntimePage(static_cast<size_t>(minSizeBytes));
    if (aligned == 0U) return 0L;
    void* mem = mmap(nullptr, aligned, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (mem == MAP_FAILED) return 0L;
    auto* holder = new ReusableMmapBuffer{mem, aligned};
    return reinterpret_cast<jlong>(holder);
}

/**
 * Keeps the virtual address reservation intact for reuse while immediately zeroing pages for
 * ZRAM compressibility and calling `madvise(..., MADV_DONTNEED)` to return physical RAM to Android.
 */
JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativeReleaseBufferPagesDontNeed(
    JNIEnv*, jclass, jlong bufferHandle
) {
    auto* holder = reinterpret_cast<ReusableMmapBuffer*>(bufferHandle);
    if (!holder || !holder->addr || holder->sizeBytes == 0U) return JNI_FALSE;
    if (holder->sizeBytes > 65536U) {
        std::memset(holder->addr, 0, holder->sizeBytes);
        const int rc = madvise(holder->addr, holder->sizeBytes, MADV_DONTNEED);
        return (rc == 0) ? JNI_TRUE : JNI_FALSE;
    }
    std::memset(holder->addr, 0, holder->sizeBytes);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativeFreeReusableBuffer(
    JNIEnv*, jclass, jlong bufferHandle
) {
    auto* holder = reinterpret_cast<ReusableMmapBuffer*>(bufferHandle);
    if (!holder) return;
    if (holder->addr && holder->sizeBytes > 0U) {
        std::memset(holder->addr, 0, holder->sizeBytes);
        madvise(holder->addr, holder->sizeBytes, MADV_DONTNEED);
        munmap(holder->addr, holder->sizeBytes);
    }
    delete holder;
}

} // extern "C"
