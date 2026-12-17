package com.ruralerides.snapvm.engine

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.util.Locale

/**
 * Probes Android kernel synchronization primitives (`NTSYNC`, `FSYNC`, `ESYNC`, `SERVER`)
 * and parses big.LITTLE CPU frequencies to emit optimal `WINE_CPU_TOPOLOGY` and memory/IPC flags.
 */
object WineSyncAndTopologyEngine {

    const val MIN_ESYNC_NOFILE = 524_288L

    enum class ActiveSyncMode(val id: String, val label: String) {
        NTSYNC("ntsync", "NTSync (/dev/ntsync)"),
        FSYNC("fsync", "FSync (futex_waitv)"),
        ESYNC("esync", "ESync (eventfd)"),
        SERVER("server", "Wineserver (Safe Fallback)")
    }

    data class SyncProbeResult(
        val activeMode: ActiveSyncMode,
        val hasNtsyncDevice: Boolean,
        val hasFutexWaitv: Boolean,
        val rlimitNoFile: Long,
        val reason: String
    )

    data class CpuCoreInfo(
        val cpuIndex: Int,
        val maxFreqKhz: Long
    )

    data class CpuTopologyResult(
        val allCores: List<CpuCoreInfo>,
        val efficiencyCores: List<Int>,
        val performanceCores: List<Int>,
        val primeCores: List<Int>,
        val recommendedCores: List<Int>,
        val wineCpuTopology: String,
        val affinityMask: Int,
        val summary: String
    )

    fun probeKernelSync(
        preferredOption: WineSyncPrimitiveOption = WineSyncPrimitiveOption.AUTO,
        ntsyncDeviceFile: File = File("/dev/ntsync"),
        procVersionText: String? = null,
        rlimitNoFileOverride: Long? = null
    ): SyncProbeResult {
        val hasNtsync = ntsyncDeviceFile.exists() && ntsyncDeviceFile.canRead() && ntsyncDeviceFile.canWrite()
        val kernelVer = procVersionText ?: readProcVersion()
        val hasFutexWaitv = parseKernelSupportsFutexWaitv(kernelVer)
        val nofile = rlimitNoFileOverride ?: probeRlimitNoFile()

        val selected = when (preferredOption) {
            WineSyncPrimitiveOption.SERVER -> ActiveSyncMode.SERVER
            WineSyncPrimitiveOption.ESYNC -> {
                if (nofile >= MIN_ESYNC_NOFILE) ActiveSyncMode.ESYNC else ActiveSyncMode.SERVER
            }
            WineSyncPrimitiveOption.FSYNC -> {
                when {
                    hasFutexWaitv -> ActiveSyncMode.FSYNC
                    nofile >= MIN_ESYNC_NOFILE -> ActiveSyncMode.ESYNC
                    else -> ActiveSyncMode.SERVER
                }
            }
            WineSyncPrimitiveOption.NTSYNC -> {
                when {
                    hasNtsync -> ActiveSyncMode.NTSYNC
                    hasFutexWaitv -> ActiveSyncMode.FSYNC
                    nofile >= MIN_ESYNC_NOFILE -> ActiveSyncMode.ESYNC
                    else -> ActiveSyncMode.SERVER
                }
            }
            WineSyncPrimitiveOption.AUTO -> {
                when {
                    hasNtsync -> ActiveSyncMode.NTSYNC
                    hasFutexWaitv -> ActiveSyncMode.FSYNC
                    nofile >= MIN_ESYNC_NOFILE -> ActiveSyncMode.ESYNC
                    else -> ActiveSyncMode.SERVER
                }
            }
        }

        val reason = when (selected) {
            ActiveSyncMode.NTSYNC -> "/dev/ntsync present on Android kernel"
            ActiveSyncMode.FSYNC -> "Kernel supports futex_waitv (${extractKernelVersionTag(kernelVer)})"
            ActiveSyncMode.ESYNC -> "RLIMIT_NOFILE=$nofile >= $MIN_ESYNC_NOFILE"
            ActiveSyncMode.SERVER -> "Kernel lacks ntsync/futex_waitv and NOFILE=$nofile < $MIN_ESYNC_NOFILE; forcing ESYNC=0"
        }

        return SyncProbeResult(
            activeMode = selected,
            hasNtsyncDevice = hasNtsync,
            hasFutexWaitv = hasFutexWaitv,
            rlimitNoFile = nofile,
            reason = reason
        )
    }

    fun applySyncEnvironment(
        probe: SyncProbeResult,
        env: MutableMap<String, String>,
        enableLargeAddressAware: Boolean = true,
        enableStagingSharedMemory: Boolean = true,
        enableStagingWriteCopy: Boolean = true
    ) {
        env.remove("WINE_NTSYNC")
        env.remove("WINENTSYNC")
        env.remove("PROTON_NO_NTSYNC")
        env.remove("WINEFSYNC")
        env.remove("WINEESYNC")
        env.remove("PROTON_NO_FSYNC")
        env.remove("PROTON_NO_ESYNC")

        when (probe.activeMode) {
            ActiveSyncMode.NTSYNC -> {
                env["WINE_NTSYNC"] = "1"
                env["WINENTSYNC"] = "1"
                env["WINEFSYNC"] = "0"
                env["WINEESYNC"] = "0"
                env["PROTON_NO_FSYNC"] = "1"
                env["PROTON_NO_ESYNC"] = "1"
            }
            ActiveSyncMode.FSYNC -> {
                env["WINEFSYNC"] = "1"
                env["WINEESYNC"] = if (probe.rlimitNoFile >= MIN_ESYNC_NOFILE) "1" else "0"
                env["WINE_NTSYNC"] = "0"
                env["WINENTSYNC"] = "0"
                env["PROTON_NO_NTSYNC"] = "1"
            }
            ActiveSyncMode.ESYNC -> {
                env["PROTON_NO_FSYNC"] = "1"
                env["PROTON_NO_NTSYNC"] = "1"
                env["WINE_NTSYNC"] = "0"
                env["WINENTSYNC"] = "0"
                env["WINEFSYNC"] = "0"
                env["WINEESYNC"] = "1"
            }
            ActiveSyncMode.SERVER -> {
                env["PROTON_NO_FSYNC"] = "1"
                env["PROTON_NO_ESYNC"] = "1"
                env["PROTON_NO_NTSYNC"] = "1"
                env["WINEFSYNC"] = "0"
                env["WINEESYNC"] = "0"
                env["WINE_NTSYNC"] = "0"
                env["WINENTSYNC"] = "0"
            }
        }
        if (env["WINEESYNC"] == "0" && probe.activeMode != ActiveSyncMode.NTSYNC) {
            env["WINENTSYNC"] = "0"
            env["WINE_NTSYNC"] = "0"
            env["PROTON_NO_NTSYNC"] = "1"
        }

        if (probe.activeMode == ActiveSyncMode.NTSYNC ||
            probe.activeMode == ActiveSyncMode.FSYNC ||
            probe.activeMode == ActiveSyncMode.ESYNC
        ) {
            env["SNAPVM_KERNEL_SYNC_VERIFIED"] = "1"
        } else {
            env.remove("SNAPVM_KERNEL_SYNC_VERIFIED")
        }

        if (enableLargeAddressAware) {
            env["WINE_LARGE_ADDRESS_AWARE"] = "1"
        }
        // Android / Bionic lacks SysV /dev/shm POSIX shared-memory semantics needed by
        // STAGING_SHARED_MEMORY=1; always disable it to prevent Wine/Proton IPC crashes.
        env["STAGING_SHARED_MEMORY"] = "0"
        if (enableStagingWriteCopy) {
            env["STAGING_WRITECOPY"] = "1"
        }
    }

    fun probeCpuTopology(
        freqOverridesKhz: Map<Int, Long>? = null
    ): CpuTopologyResult {
        val coreMap = freqOverridesKhz ?: readSysfsCpuMaxFreqs()
        if (coreMap.isEmpty()) {
            val count = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val all = (0 until count).map { CpuCoreInfo(it, 2_000_000L) }
            val ids = all.map { it.cpuIndex }
            return CpuTopologyResult(
                allCores = all,
                efficiencyCores = emptyList(),
                performanceCores = ids,
                primeCores = emptyList(),
                recommendedCores = ids,
                wineCpuTopology = "${ids.size}:${ids.joinToString(",")}",
                affinityMask = buildBitmask(ids),
                summary = "Uniform ${ids.size}-core topology"
            )
        }

        val sorted = coreMap.entries
            .sortedBy { it.key }
            .map { CpuCoreInfo(it.key, it.value) }
        val distinctFreqs = sorted.map { it.maxFreqKhz }.distinct().sorted()

        val efficiency = mutableListOf<Int>()
        val performance = mutableListOf<Int>()
        val prime = mutableListOf<Int>()

        when {
            distinctFreqs.size >= 3 -> {
                val minFreq = distinctFreqs.first()
                val maxFreq = distinctFreqs.last()
                sorted.forEach { core ->
                    when (core.maxFreqKhz) {
                        minFreq -> efficiency += core.cpuIndex
                        maxFreq -> prime += core.cpuIndex
                        else -> performance += core.cpuIndex
                    }
                }
            }
            distinctFreqs.size == 2 -> {
                val minFreq = distinctFreqs.first()
                sorted.forEach { core ->
                    if (core.maxFreqKhz == minFreq) {
                        efficiency += core.cpuIndex
                    } else {
                        performance += core.cpuIndex
                    }
                }
            }
            else -> {
                sorted.forEach { performance += it.cpuIndex }
            }
        }

        val fastCores = (performance + prime).sorted()
        val recommended = if (fastCores.size >= 2) fastCores else sorted.map { it.cpuIndex }
        val topo = "${recommended.size}:${recommended.joinToString(",")}"
        val summary = buildString {
            append("${sorted.size} cores (")
            if (prime.isNotEmpty()) append("${prime.size}P+ ")
            if (performance.isNotEmpty()) append("${performance.size}Perf ")
            if (efficiency.isNotEmpty()) append("${efficiency.size}Eff")
            append(") -> pinning $topo")
        }.replace(" )", ")")

        return CpuTopologyResult(
            allCores = sorted,
            efficiencyCores = efficiency.sorted(),
            performanceCores = performance.sorted(),
            primeCores = prime.sorted(),
            recommendedCores = recommended,
            wineCpuTopology = topo,
            affinityMask = buildBitmask(recommended),
            summary = summary
        )
    }

    fun applyCpuTopologyEnvironment(
        topology: CpuTopologyResult,
        env: MutableMap<String, String>,
        pinBigCores: Boolean = true
    ) {
        if (pinBigCores && topology.wineCpuTopology.isNotBlank()) {
            env["WINE_CPU_TOPOLOGY"] = topology.wineCpuTopology
        } else {
            env.remove("WINE_CPU_TOPOLOGY")
        }
    }

    fun readSysfsCpuMaxFreqs(): Map<Int, Long> {
        val cpuRoot = File("/sys/devices/system/cpu")
        if (!cpuRoot.isDirectory) return emptyMap()
        val result = linkedMapOf<Int, Long>()
        val cpuRegex = Regex("^cpu(\\d+)$")
        cpuRoot.listFiles()?.forEach { dir ->
            val match = cpuRegex.matchEntire(dir.name) ?: return@forEach
            val idx = match.groupValues[1].toIntOrNull() ?: return@forEach
            val maxFreqFile = File(dir, "cpufreq/cpuinfo_max_freq")
            val freq = runCatching { maxFreqFile.readText().trim().toLong() }.getOrNull()
            if (freq != null && freq > 0L) {
                result[idx] = freq
            }
        }
        return result
    }

    fun probeRlimitNoFile(): Long {
        val limitsFile = File("/proc/self/limits")
        if (limitsFile.isFile) {
            runCatching {
                limitsFile.readLines().forEach { line ->
                    if (line.startsWith("Max open files", ignoreCase = true)) {
                        val nums = Regex("\\d+").findAll(line).mapNotNull { it.value.toLongOrNull() }.toList()
                        if (nums.isNotEmpty()) return nums.first()
                    }
                }
            }
        }
        return runCatching {
            val sc = Os.sysconf(OsConstants._SC_OPEN_MAX)
            if (sc > 0L) sc else 4096L
        }.getOrDefault(4096L)
    }

    fun parseKernelSupportsFutexWaitv(procVersion: String): Boolean {
        val match = Regex("""Linux version (\d+)\.(\d+)""", RegexOption.IGNORE_CASE).find(procVersion)
            ?: Regex("""(\d+)\.(\d+)""").find(procVersion)
            ?: return false
        val major = match.groupValues[1].toIntOrNull() ?: return false
        val minor = match.groupValues[2].toIntOrNull() ?: return false
        return major > 5 || (major == 5 && minor >= 16)
    }

    private fun extractKernelVersionTag(procVersion: String): String =
        Regex("""(\d+\.\d+(?:\.\d+)?)""").find(procVersion)?.groupValues?.getOrNull(1) ?: "unknown"

    private fun readProcVersion(): String =
        runCatching { File("/proc/version").readText().trim() }
            .getOrDefault(System.getProperty("os.version") ?: "")

    private fun buildBitmask(cores: List<Int>): Int {
        var mask = 0
        cores.forEach { c ->
            if (c in 0..30) mask = mask or (1 shl c)
        }
        return if (mask == 0) 0xFF else mask
    }
}
