#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <malloc.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <cstdint>
#include <cstring>
#include <mutex>
#include "snap_spsc_ipc.h"

#define LOG_TAG "SNAPVM-MEM-HYGIENE"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

#ifndef __NR_futex_waitv
#if defined(__aarch64__) || defined(__x86_64__)
#define __NR_futex_waitv 449
#endif
#endif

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
        const int rc = madvise(holder->addr, holder->sizeBytes, MADV_DONTNEED);
        if (rc == 0) return JNI_TRUE;
        std::memset(holder->addr, 0, holder->sizeBytes);
        return JNI_FALSE;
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
        madvise(holder->addr, holder->sizeBytes, MADV_DONTNEED);
        munmap(holder->addr, holder->sizeBytes);
    }
    delete holder;
}

static bool isSeccompActive() {
    FILE* f = fopen("/proc/self/status", "r");
    if (!f) return true;
    char buf[256];
    bool active = false;
    while (fgets(buf, sizeof(buf), f)) {
        if (strncmp(buf, "Seccomp:", 8) == 0) {
            int mode = 0;
            if (sscanf(buf + 8, "%d", &mode) == 1) {
                if (mode > 0) {
                    active = true;
                }
            }
            break;
        }
    }
    fclose(f);
    return active;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativeProbeFutexWaitv(
    JNIEnv*, jclass
) {
#if defined(__ANDROID__)
    // Android app processes run under seccomp-bpf (Seccomp: 2) which kills the process with
    // SIGSYS on syscall 449 (__NR_futex_waitv). Never invoke futex_waitv on Android.
    return JNI_FALSE;
#else
    if (isSeccompActive()) {
        return JNI_FALSE;
    }
#if defined(__NR_futex_waitv)
    errno = 0;
    const long rc = syscall(__NR_futex_waitv, nullptr, 0U, 0U, nullptr, 0);
    // Kernel returns -1 with EINVAL when futex_waitv exists and rejected our null probe args;
    // returns ENOSYS when absent or EPERM when blocked by seccomp.
    return (rc == -1 && errno == EINVAL) ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
#endif
}

JNIEXPORT jlong JNICALL
Java_com_ruralerides_snapvm_core_memory_SnapMemoryHygieneBridge_nativeRaiseNoFileLimit(
    JNIEnv*, jclass
) {
    struct rlimit rl{};
    if (getrlimit(RLIMIT_NOFILE, &rl) != 0) {
        return -1L;
    }
    const rlim_t maxCap = static_cast<rlim_t>(1048576ULL);
    rlim_t desired = rl.rlim_max;
    if (desired == RLIM_INFINITY || desired > maxCap) {
        desired = maxCap;
    }
    if (desired > rl.rlim_cur) {
        struct rlimit updated = rl;
        updated.rlim_cur = desired;
        if (setrlimit(RLIMIT_NOFILE, &updated) == 0) {
            rl.rlim_cur = desired;
            LOGI("Raised RLIMIT_NOFILE soft limit to %llu (hard=%llu)",
                 static_cast<unsigned long long>(rl.rlim_cur),
                 static_cast<unsigned long long>(rl.rlim_max));
        }
    }
    return static_cast<jlong>(rl.rlim_cur);
}

} // extern "C"
