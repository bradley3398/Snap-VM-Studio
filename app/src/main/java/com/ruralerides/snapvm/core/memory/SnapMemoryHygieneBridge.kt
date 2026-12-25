package com.ruralerides.snapvm.core.memory

import android.content.ComponentCallbacks2
import android.system.Os
import android.system.OsConstants

/**
 * Native Scudo allocator & ZRAM memory hygiene controller (`snap_memory_hygiene.cpp`).
 *
 * - Queries exact host page size at runtime (`sysconf(_SC_PAGESIZE)` — 4096 or 16384 on Android 16).
 * - Triggers `mallopt(M_DECAY_TIME, 0)` on worker idle and `mallopt(M_PURGE, 0)` on session
 *   shutdown / `ComponentCallbacks2.onTrimMemory` to prevent lingering RSS from provoking `lmkd`.
 * - Provides reusable >64 KB virtual reservations that immediately zero + `MADV_DONTNEED` physical
 *   pages upon release.
 */
object SnapMemoryHygieneBridge {

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("snapvm_core")
        true
    } catch (_: Throwable) {
        false
    }

    @JvmStatic
    external fun nativeGetRuntimePageSize(): Int

    @JvmStatic
    external fun nativeHintScudoDecayNow(): Boolean

    @JvmStatic
    external fun nativePurgeScudoPages(): Boolean

    @JvmStatic
    external fun nativeReserveReusableBuffer(minSizeBytes: Long): Long

    @JvmStatic
    external fun nativeReleaseBufferPagesDontNeed(bufferHandle: Long): Boolean

    @JvmStatic
    external fun nativeFreeReusableBuffer(bufferHandle: Long)

    /**
     * Executes a real Linux `syscall(__NR_futex_waitv, nullptr, 0, 0, nullptr, 0)` probe:
     * returns `true` iff the kernel returns `-1` with `errno == EINVAL` (syscall present and
     * permitted by seccomp), and `false` on `ENOSYS` or seccomp denial.
     */
    @JvmStatic
    external fun nativeProbeFutexWaitv(): Boolean

    /**
     * Calls `getrlimit(RLIMIT_NOFILE)` + `setrlimit(RLIMIT_NOFILE)` to raise the current process
     * soft FD limit up to `rlim_max` (clamped at 1,048,576) so Wine ESync / eventfd can run
     * safely on Android kernels lacking `futex_waitv` or `/dev/ntsync`.
     */
    @JvmStatic
    external fun nativeRaiseNoFileLimit(): Long

    fun probeFutexWaitvOrNull(): Boolean? {
        if (com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine.isAndroidRuntime() ||
            com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine.isAndroidSeccompActive()
        ) {
            return false
        }
        if (!isNativeLoaded) return null
        return runCatching { nativeProbeFutexWaitv() }.getOrNull()
    }

    fun raiseNoFileLimitOrNull(): Long? {
        if (!isNativeLoaded) return null
        return runCatching { nativeRaiseNoFileLimit() }.getOrNull()?.takeIf { it > 0L }
    }

    fun runtimePageSizeBytes(): Int {
        if (isNativeLoaded) {
            val nativePs = runCatching { nativeGetRuntimePageSize() }.getOrDefault(0)
            if (nativePs >= 4096) return nativePs
        }
        return runCatching {
            Os.sysconf(OsConstants._SC_PAGESIZE).toInt()
        }.getOrDefault(4096).coerceAtLeast(4096)
    }

    fun alignToRuntimePage(bytes: Long): Long {
        val ps = runtimePageSizeBytes().toLong()
        if (bytes <= 0L) return ps
        return ((bytes + ps - 1L) / ps) * ps
    }

    fun onWorkerIdle() {
        if (isNativeLoaded) {
            runCatching { nativeHintScudoDecayNow() }
        }
    }

    fun onSessionShutdown() {
        if (isNativeLoaded) {
            runCatching { nativePurgeScudoPages() }
        }
    }

    fun onTrimMemory(level: Int) {
        if (!isNativeLoaded) return
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                runCatching { nativePurgeScudoPages() }
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                runCatching { nativeHintScudoDecayNow() }
            }
        }
    }
}
