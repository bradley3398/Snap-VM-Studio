package com.ruralerides.snapvm.engine

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Lightweight off-main-thread startup & runtime self-check with atomic diagnostic counters.
 *
 * Verifies seccomp/SIGSYS posture, `libpenguin.so` availability, and `config.json -> .bak`
 * recovery events without ever throwing or crashing release builds. Emits structured logcat
 * summaries under [TAG] (`SNAPVM-SELFCHECK`).
 */
object SnapStartupSelfCheck {

    const val TAG = "SNAPVM-SELFCHECK"

    data class SelfCheckReport(
        val seccompMode: Int = -1,
        val sigsysGuardSafe: Boolean = true,
        val libpenguinPresent: Boolean = false,
        val libpenguinLoadable: Boolean = false,
        val sigsysSeccompRiskCount: Int = 0,
        val libpenguinDlopenMissCount: Int = 0,
        val configBackupRecoveryCount: Int = 0,
        val probeRuns: Int = 0
    )

    private val sigsysSeccompRiskCounter = AtomicInteger(0)
    private val libpenguinDlopenMissCounter = AtomicInteger(0)
    private val configBackupRecoveryCounter = AtomicInteger(0)
    private val probeRunCounter = AtomicInteger(0)
    private val lastReportRef = AtomicReference(SelfCheckReport())

    fun sigsysSeccompRiskCount(): Int = sigsysSeccompRiskCounter.get()
    fun libpenguinDlopenMissCount(): Int = libpenguinDlopenMissCounter.get()
    fun configBackupRecoveryCount(): Int = configBackupRecoveryCounter.get()
    fun lastReport(): SelfCheckReport = lastReportRef.get()

    internal fun resetCountersForTest() {
        sigsysSeccompRiskCounter.set(0)
        libpenguinDlopenMissCounter.set(0)
        configBackupRecoveryCounter.set(0)
        probeRunCounter.set(0)
        lastReportRef.set(SelfCheckReport())
    }

    /**
     * Parses `Seccomp:\t<N>` from `/proc/self/status` (`0`=disabled, `1`=strict, `2`=filter).
     */
    fun parseSeccompMode(procStatusText: String?): Int {
        if (procStatusText.isNullOrBlank()) return -1
        for (line in procStatusText.lineSequence()) {
            if (line.startsWith("Seccomp:")) {
                return line.substringAfter(':').trim().toIntOrNull() ?: -1
            }
        }
        return -1
    }

    /**
     * Called by [SnapLinuxContainerConfigStore.loadConfig] whenever a corrupt or truncated
     * `config.json` automatically recovers from `config.json.bak`.
     */
    fun recordConfigBackupRecovery(containerId: String) {
        val count = configBackupRecoveryCounter.incrementAndGet()
        runCatching {
            Log.w(TAG, "config_bak_recovery container=$containerId totalRecoveries=$count")
        }
    }

    /**
     * Runs a fast, non-throwing off-main-thread diagnostic self-check on startup.
     * Safe to invoke from `Dispatchers.IO`; never calls restricted syscalls (`futex_waitv` / 449).
     */
    fun runStartupProbe(context: Context): SelfCheckReport {
        val runs = probeRunCounter.incrementAndGet()
        val procStatus = runCatching { File("/proc/self/status").readText() }.getOrNull()
        val seccompMode = parseSeccompMode(procStatus)

        // Verify kernel sync probe short-circuits safely under Android seccomp filter mode
        val syncProbe = runCatching { WineSyncAndTopologyEngine.probeKernelSync() }.getOrNull()
        val sigsysSafe = !(seccompMode == 2 && syncProbe?.hasFutexWaitv == true)
        if (!sigsysSafe) {
            sigsysSeccompRiskCounter.incrementAndGet()
        }

        // Check libpenguin.so presence in nativeLibraryDir without crashing if optional or absent
        val nativeLibDir = runCatching { context.applicationInfo?.nativeLibraryDir }.getOrNull()
        val penguinFile = nativeLibDir?.let { File(it, "libpenguin.so") }
        val libpenguinPresent = penguinFile?.isFile == true
        val libpenguinLoadable = if (libpenguinPresent) {
            runCatching {
                System.load(penguinFile!!.absolutePath)
                true
            }.getOrElse { false }
        } else {
            false
        }
        if (libpenguinPresent && !libpenguinLoadable) {
            libpenguinDlopenMissCounter.incrementAndGet()
        }

        val report = SelfCheckReport(
            seccompMode = seccompMode,
            sigsysGuardSafe = sigsysSafe,
            libpenguinPresent = libpenguinPresent,
            libpenguinLoadable = libpenguinLoadable,
            sigsysSeccompRiskCount = sigsysSeccompRiskCounter.get(),
            libpenguinDlopenMissCount = libpenguinDlopenMissCounter.get(),
            configBackupRecoveryCount = configBackupRecoveryCounter.get(),
            probeRuns = runs
        )
        lastReportRef.set(report)
        runCatching {
            val penguinNote = if (!libpenguinPresent) "optional-absent" else if (libpenguinLoadable) "loaded" else "dlopen-failed"
            Log.i(
                TAG,
                "probe#$runs seccomp=$seccompMode sigsysSafe=$sigsysSafe " +
                    "sigsysRiskCount=${report.sigsysSeccompRiskCount} " +
                    "libpenguin=$penguinNote libpenguinPresent=$libpenguinPresent libpenguinLoadable=$libpenguinLoadable " +
                    "libpenguinMissCount=${report.libpenguinDlopenMissCount} " +
                    "configBakRecoveries=${report.configBackupRecoveryCount}"
            )
        }
        return report
    }
}
