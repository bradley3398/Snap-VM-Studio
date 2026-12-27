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
    /**
     * Practical ESync floor after raising Android's soft `RLIMIT_NOFILE` up to `rlim_max`
     * via `setrlimit(RLIMIT_NOFILE)` (`nativeRaiseNoFileLimit`).
     */
    const val MIN_ESYNC_RAISED_NOFILE = 16_384L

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

    /**
     * ARM64 MIDR_EL1 CPU part IDs for genuinely low-power in-order LITTLE cores
     * (Cortex-A32/A35/A53/A55/A510/A520). Used alongside max clock and cpu_capacity
     * so modern all-big-core SoCs (e.g., Snapdragon 8 Elite 2+6 Oryon @ 4.32/3.53 GHz)
     * are NEVER misclassified as 2 Performance + 6 weak Efficiency cores.
     */
    private val KNOWN_LITTLE_CPU_PARTS: Set<String> = setOf(
        "0xd01", // Cortex-A32
        "0xd03", // Cortex-A53
        "0xd04", // Cortex-A35
        "0xd05", // Cortex-A55
        "0xd46", // Cortex-A510
        "0xd80"  // Cortex-A520
    )

    /**
     * Clock ceiling below which a slower cluster on a heterogeneous SoC is treated as
     * low-power LITTLE/Efficiency when no contradicting MIDR_EL1/capacity data exists.
     */
    const val EFFICIENCY_CLUSTER_MAX_KHZ = 2_200_000L

    data class CpuCoreInfo(
        val cpuIndex: Int,
        val maxFreqKhz: Long,
        val capacity: Int? = null,
        val cpuPartHex: String? = null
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

    fun isAndroidRuntime(): Boolean {
        val sdkInt = runCatching { android.os.Build.VERSION.SDK_INT }.getOrDefault(0)
        if (sdkInt > 0) return true
        val vmName = runCatching { System.getProperty("java.vm.name").orEmpty() }.getOrDefault("")
        val vendor = runCatching { System.getProperty("java.vendor").orEmpty() }.getOrDefault("")
        return vmName.contains("Dalvik", ignoreCase = true) ||
            vmName.contains("ART", ignoreCase = true) ||
            vendor.contains("Android", ignoreCase = true)
    }

    fun isAndroidSeccompActive(): Boolean {
        val onAndroid = isAndroidRuntime()
        return runCatching {
            val file = File("/proc/self/status")
            if (!file.isFile) return@runCatching onAndroid
            file.readLines().forEach { line ->
                if (line.startsWith("Seccomp:")) {
                    val mode = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    return@runCatching mode > 0
                }
            }
            onAndroid
        }.getOrDefault(onAndroid)
    }

    fun probeKernelSync(
        preferredOption: WineSyncPrimitiveOption = WineSyncPrimitiveOption.AUTO,
        ntsyncDeviceFile: File = File("/dev/ntsync"),
        procVersionText: String? = null,
        rlimitNoFileOverride: Long? = null,
        futexWaitvSyscallOverride: Boolean? = null
    ): SyncProbeResult {
        val hasNtsync = ntsyncDeviceFile.exists() && ntsyncDeviceFile.canRead() && ntsyncDeviceFile.canWrite()
        val kernelVer = procVersionText ?: readProcVersion()
        val seccompActive = isAndroidRuntime() || isAndroidSeccompActive()
        val liveSyscallProbe = futexWaitvSyscallOverride
            ?: if (seccompActive) {
                false
            } else if (procVersionText == null) {
                com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.probeFutexWaitvOrNull()
            } else {
                null
            }
        val hasFutexWaitv = if (seccompActive && futexWaitvSyscallOverride == null) false else (liveSyscallProbe ?: parseKernelSupportsFutexWaitv(kernelVer))
        val nofile = rlimitNoFileOverride ?: probeRlimitNoFile()
        val esyncEligible = nofile >= MIN_ESYNC_RAISED_NOFILE

        val selected = when (preferredOption) {
            WineSyncPrimitiveOption.SERVER -> ActiveSyncMode.SERVER
            WineSyncPrimitiveOption.ESYNC -> {
                if (esyncEligible) ActiveSyncMode.ESYNC else ActiveSyncMode.SERVER
            }
            WineSyncPrimitiveOption.FSYNC -> {
                when {
                    hasFutexWaitv -> ActiveSyncMode.FSYNC
                    esyncEligible -> ActiveSyncMode.ESYNC
                    else -> ActiveSyncMode.SERVER
                }
            }
            WineSyncPrimitiveOption.NTSYNC -> {
                when {
                    hasNtsync -> ActiveSyncMode.NTSYNC
                    hasFutexWaitv -> ActiveSyncMode.FSYNC
                    esyncEligible -> ActiveSyncMode.ESYNC
                    else -> ActiveSyncMode.SERVER
                }
            }
            WineSyncPrimitiveOption.AUTO -> {
                when {
                    hasNtsync -> ActiveSyncMode.NTSYNC
                    hasFutexWaitv -> ActiveSyncMode.FSYNC
                    esyncEligible -> ActiveSyncMode.ESYNC
                    else -> ActiveSyncMode.SERVER
                }
            }
        }

        val probeMethod = if (liveSyscallProbe != null) "syscall(__NR_futex_waitv)" else "kernel ${extractKernelVersionTag(kernelVer)}"
        val reason = when (selected) {
            ActiveSyncMode.NTSYNC -> "/dev/ntsync present on Android kernel"
            ActiveSyncMode.FSYNC -> "Live kernel verified futex_waitv ($probeMethod)"
            ActiveSyncMode.ESYNC -> "RLIMIT_NOFILE=$nofile >= $MIN_ESYNC_RAISED_NOFILE (eventfd active)"
            ActiveSyncMode.SERVER -> if (preferredOption == WineSyncPrimitiveOption.SERVER) {
                "Container configured for Wineserver sync (RLIMIT_NOFILE=$nofile; ESYNC=0)"
            } else if (esyncEligible) {
                "Kernel lacks ntsync/futex_waitv; using Wineserver sync (NOFILE=$nofile >= $MIN_ESYNC_RAISED_NOFILE; ESYNC=0)"
            } else {
                "Kernel lacks ntsync/futex_waitv and NOFILE=$nofile < $MIN_ESYNC_RAISED_NOFILE; forcing ESYNC=0"
            }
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
        env.remove("PROTON_NO_KERNEL_NTSYNC")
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
                env["WINEESYNC"] = if (probe.rlimitNoFile >= MIN_ESYNC_RAISED_NOFILE) "1" else "0"
                env["WINE_NTSYNC"] = "0"
                env["WINENTSYNC"] = "0"
                env["PROTON_NO_NTSYNC"] = "1"
                env["PROTON_NO_KERNEL_NTSYNC"] = "1"
            }
            ActiveSyncMode.ESYNC -> {
                env["PROTON_NO_FSYNC"] = "1"
                env["PROTON_NO_NTSYNC"] = "1"
                env["PROTON_NO_KERNEL_NTSYNC"] = "1"
                env["WINE_NTSYNC"] = "0"
                env["WINENTSYNC"] = "0"
                env["WINEFSYNC"] = "0"
                env["WINEESYNC"] = "1"
            }
            ActiveSyncMode.SERVER -> {
                env["PROTON_NO_FSYNC"] = "1"
                env["PROTON_NO_ESYNC"] = "1"
                env["PROTON_NO_NTSYNC"] = "1"
                env["PROTON_NO_KERNEL_NTSYNC"] = "1"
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
            env["PROTON_NO_KERNEL_NTSYNC"] = "1"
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
        freqOverridesKhz: Map<Int, Long>? = null,
        capacityOverrides: Map<Int, Int>? = null,
        cpuPartOverrides: Map<Int, String>? = null
    ): CpuTopologyResult {
        val coreMap = freqOverridesKhz ?: readSysfsCpuMaxFreqs()
        if (coreMap.isEmpty()) {
            val count = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val all = (0 until count).map { CpuCoreInfo(it, 2_000_000L) }
            val ids = all.map { it.cpuIndex }
            val recommended = if (ids.size >= 8) ids.drop(1) else ids
            return CpuTopologyResult(
                allCores = all,
                efficiencyCores = emptyList(),
                performanceCores = ids,
                primeCores = emptyList(),
                recommendedCores = recommended,
                wineCpuTopology = "${recommended.size}:${recommended.joinToString(",")}",
                affinityMask = buildBitmask(recommended),
                summary = "Uniform ${ids.size}-core topology -> pinning ${recommended.size}:${recommended.joinToString(",")}"
            )
        }

        val capMap = capacityOverrides ?: if (freqOverridesKhz == null) readSysfsCpuCapacities() else emptyMap()
        val partMap = cpuPartOverrides ?: if (freqOverridesKhz == null) readProcCpuInfoParts() else emptyMap()

        val sorted = coreMap.entries
            .sortedBy { it.key }
            .map { (idx, freq) ->
                CpuCoreInfo(
                    cpuIndex = idx,
                    maxFreqKhz = freq,
                    capacity = capMap[idx],
                    cpuPartHex = partMap[idx]?.lowercase(Locale.ROOT)
                )
            }
        val distinctFreqs = sorted.map { it.maxFreqKhz }.distinct().sorted()
        val maxCap = sorted.mapNotNull { it.capacity }.maxOrNull() ?: 0

        fun isGenuineLittleCore(core: CpuCoreInfo, minClusterFreq: Long, fasterClusterCount: Int): Boolean {
            val part = core.cpuPartHex
            if (part != null && part in KNOWN_LITTLE_CPU_PARTS) return true
            val cap = core.capacity
            if (cap != null && maxCap >= 900 && cap < 512) return true
            if (core.maxFreqKhz > minClusterFreq) return false
            // If a cluster is >= 2.2 GHz and NOT identified as a LITTLE part or low-capacity core,
            // it is an all-big-core Performance cluster (e.g. Snapdragon 8 Elite Oryon 3.53 GHz), NOT LITTLE!
            if (core.maxFreqKhz >= EFFICIENCY_CLUSTER_MAX_KHZ) return false
            return fasterClusterCount >= 2 || distinctFreqs.size >= 2
        }

        val efficiency = mutableListOf<Int>()
        val performance = mutableListOf<Int>()
        val prime = mutableListOf<Int>()

        when {
            distinctFreqs.size >= 3 -> {
                val minFreq = distinctFreqs.first()
                val maxFreq = distinctFreqs.last()
                val fasterCount = sorted.count { it.maxFreqKhz > minFreq }
                sorted.forEach { core ->
                    when {
                        core.maxFreqKhz == maxFreq -> prime += core.cpuIndex
                        isGenuineLittleCore(core, minFreq, fasterCount) -> efficiency += core.cpuIndex
                        else -> performance += core.cpuIndex
                    }
                }
            }
            distinctFreqs.size == 2 -> {
                val minFreq = distinctFreqs.first()
                val maxFreq = distinctFreqs.last()
                val fasterCount = sorted.count { it.maxFreqKhz > minFreq }
                val allBigTwoCluster = sorted.none { isGenuineLittleCore(it, minFreq, fasterCount) }
                sorted.forEach { core ->
                    if (allBigTwoCluster) {
                        if (core.maxFreqKhz == maxFreq) {
                            prime += core.cpuIndex
                        } else {
                            performance += core.cpuIndex
                        }
                    } else {
                        if (isGenuineLittleCore(core, minFreq, fasterCount)) {
                            efficiency += core.cpuIndex
                        } else {
                            performance += core.cpuIndex
                        }
                    }
                }
            }
            else -> {
                sorted.forEach { core ->
                    val part = core.cpuPartHex
                    val cap = core.capacity
                    if ((part != null && part in KNOWN_LITTLE_CPU_PARTS) ||
                        (cap != null && maxCap >= 900 && cap < 512)
                    ) {
                        efficiency += core.cpuIndex
                    } else {
                        performance += core.cpuIndex
                    }
                }
            }
        }

        val fastCores = (performance + prime).sorted()
        val recommended = when {
            // All-big-core 7+ core flagship (e.g. Snapdragon 8 Elite 2P+6Perf, Tensor G6 7-core,
            // Tensor G3 9-core, Dimensity 9400): give Wine/Box64/FEX/QEMU N-1 cores prioritizing
            // prime/big cores, reserving 1 lowest-indexed non-Prime core for Android UI/X11/audio.
            sorted.size >= 7 && fastCores.size == sorted.size -> {
                val reservedCore = performance.minOrNull() ?: fastCores.first()
                fastCores.filter { it != reservedCore }
            }
            // Heterogeneous 6/7/8/9/10-core SoCs where fastCores < 4 (e.g. 2P+4E, 1P+2M+4E Tensor G6):
            // pinning to <= 3 cores starves Wine/Box64/FEX; allocate N-1 cores, reserving core 0.
            sorted.size >= 6 && fastCores.size < 4 -> {
                val reservedCore = sorted.first().cpuIndex
                sorted.map { it.cpuIndex }.filter { it != reservedCore }
            }
            fastCores.size >= 2 -> fastCores
            else -> sorted.map { it.cpuIndex }
        }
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

    /**
     * Emits a concise, live-probed `[SNAPVM-DEVICE]` telemetry log line reporting the exact
     * kernel page size (`Os.sysconf(OsConstants._SC_PAGESIZE)` -> 4096 vs 16384), CPU core layout,
     * and classified mobile GPU family.
     */
    fun buildDeviceTelemetryLogLine(
        topology: CpuTopologyResult,
        gpuFamily: VulkanCapabilityProber.GpuFamily,
        gpuRenderer: String,
        pageSizeBytesOverride: Long? = null
    ): String {
        val pageSize = pageSizeBytesOverride ?: WineEngineFutureGuard.probeHostPageSizeBytes()
        val pageLabel = "${pageSize / 1024}KB"
        return "[SNAPVM-DEVICE] pageSize=$pageSize ($pageLabel) | cores=${topology.allCores.size} " +
            "| topology=${topology.wineCpuTopology} | gpuFamily=${gpuFamily.name} | renderer=${gpuRenderer.ifBlank { "unknown" }}"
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
                ?: runCatching { File(dir, "cpufreq/scaling_max_freq").readText().trim().toLong() }.getOrNull()
            if (freq != null && freq > 0L) {
                result[idx] = freq
            }
        }
        return result
    }

    fun readSysfsCpuCapacities(): Map<Int, Int> {
        val cpuRoot = File("/sys/devices/system/cpu")
        if (!cpuRoot.isDirectory) return emptyMap()
        val result = linkedMapOf<Int, Int>()
        val cpuRegex = Regex("^cpu(\\d+)$")
        cpuRoot.listFiles()?.forEach { dir ->
            val match = cpuRegex.matchEntire(dir.name) ?: return@forEach
            val idx = match.groupValues[1].toIntOrNull() ?: return@forEach
            val capFile = File(dir, "cpu_capacity")
            val cap = runCatching { capFile.takeIf { it.isFile && it.canRead() }?.readText()?.trim()?.toInt() }.getOrNull()
            if (cap != null && cap > 0) {
                result[idx] = cap
            }
        }
        return result
    }

    fun readProcCpuInfoParts(procCpuInfo: File = File("/proc/cpuinfo")): Map<Int, String> {
        if (!procCpuInfo.isFile || !procCpuInfo.canRead()) return emptyMap()
        return parseProcCpuInfoParts(runCatching { procCpuInfo.readText() }.getOrDefault(""))
    }

    fun parseProcCpuInfoParts(cpuInfoText: String): Map<Int, String> {
        if (cpuInfoText.isBlank()) return emptyMap()
        val result = linkedMapOf<Int, String>()
        var currentCpu: Int? = null
        cpuInfoText.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) {
                currentCpu = null
                return@forEach
            }
            val colon = line.indexOf(':')
            if (colon <= 0) return@forEach
            val key = line.substring(0, colon).trim().lowercase(Locale.ROOT)
            val value = line.substring(colon + 1).trim().lowercase(Locale.ROOT)
            when (key) {
                "processor" -> currentCpu = value.toIntOrNull()
                "cpu part" -> {
                    val idx = currentCpu
                    if (idx != null && value.startsWith("0x")) {
                        result[idx] = value
                    }
                }
            }
        }
        return result
    }

    fun probeRlimitNoFile(): Long {
        com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.raiseNoFileLimitOrNull()?.let { raised ->
            if (raised > 0L) return raised
        }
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

    /**
     * Ships a tiny executable POSIX `/system/bin/sh` `lscpu` shim inside `filesDir/snap_bin/lscpu`
     * that reads real `/proc/cpuinfo` and `/sys/devices/system/cpu` so Box64 / Wine child probes
     * NEVER spam `sh: lscpu: inaccessible or not found`.
     */
    fun ensurePosixLscpuShim(filesDir: File): File {
        val binDir = File(filesDir, "snap_bin").apply { mkdirs() }
        val shim = File(binDir, "lscpu")
        val archFallback = runCatching { android.os.Build.SUPPORTED_ABIS?.firstOrNull().orEmpty() }.getOrDefault("").let { abi ->
            when {
                abi.contains("arm64") -> "aarch64"
                abi.contains("armeabi") -> "armv7l"
                abi.contains("x86_64") -> "x86_64"
                abi.contains("x86") -> "i686"
                else -> "aarch64"
            }
        }
        val script = """
            #!/system/bin/sh
            CORES=0
            for _cpu_dir in /sys/devices/system/cpu/cpu[0-9]*; do
                [ -d "${'$'}_cpu_dir" ] && CORES=${'$'}((CORES + 1))
            done
            [ "${'$'}CORES" -le 0 ] && CORES=4
            ARCH=${'$'}(/system/bin/uname -m 2>/dev/null || /system/bin/toybox uname -m 2>/dev/null || uname -m 2>/dev/null)
            [ -z "${'$'}ARCH" ] && ARCH="$archFallback"
            MODEL=""
            if [ -r /proc/cpuinfo ]; then
                while IFS=: read -r _k _v; do
                    case "${'$'}_k" in
                        Hardware*|Model\ name*|model\ name*)
                            while [ "${'$'}_v" != "${'$'}{_v# }" ]; do _v="${'$'}{_v# }"; done
                            while [ "${'$'}_v" != "${'$'}{_v#	}" ]; do _v="${'$'}{_v#	}"; done
                            if [ -n "${'$'}_v" ]; then
                                MODEL="${'$'}_v"
                                break
                            fi
                            ;;
                    esac
                done < /proc/cpuinfo
            fi
            [ -z "${'$'}MODEL" ] && MODEL="ARM64 Processor"
            echo "Architecture:        ${'$'}ARCH"
            echo "Byte Order:          Little Endian"
            echo "CPU(s):              ${'$'}CORES"
            echo "On-line CPU(s) list: 0-${'$'}((CORES - 1))"
            echo "Thread(s) per core:  1"
            echo "Core(s) per socket:  ${'$'}CORES"
            echo "Socket(s):           1"
            echo "Model name:          ${'$'}MODEL"
            exit 0
        """.trimIndent() + "\n"
        if (!shim.isFile || runCatching { shim.readText() }.getOrNull() != script) {
            ContainerLockManager.atomicWriteText(shim, script, Charsets.UTF_8)
        }
        shim.setExecutable(true, false)
        shim.setReadable(true, false)
        // Ship POSIX toybox wrappers for wc, tr, cut, sed so Box64/Wine shell probes never fail on minimal PATHs
        for (tool in listOf("wc", "tr", "cut", "sed")) {
            val wrapper = File(binDir, tool)
            val body = """
                #!/system/bin/sh
                if [ -x /system/bin/$tool ]; then exec /system/bin/$tool "${'$'}@"; fi
                if [ -x /system/bin/toybox ]; then exec /system/bin/toybox $tool "${'$'}@"; fi
                if [ -x /system/xbin/$tool ]; then exec /system/xbin/$tool "${'$'}@"; fi
                exit 127
            """.trimIndent() + "\n"
            if (!wrapper.isFile || runCatching { wrapper.readText() }.getOrNull() != body) {
                ContainerLockManager.atomicWriteText(wrapper, body, Charsets.UTF_8)
            }
            wrapper.setExecutable(true, false)
            wrapper.setReadable(true, false)
        }
        return binDir
    }

    /**
     * Seeds idempotent clean-room WinSxS Common Controls v6.0 activation-context manifests
     * (`comctl32.dll` for x86 + amd64) inside `drive_c/windows/winsxs/manifests` to prevent
     * `commdlg` / `SXS` activation-context error `14001` on modern Windows installers and dialogs.
     */
    fun ensureWinSxSComctl32Manifest(prefixDir: File): Int {
        val manifestsDir = File(prefixDir, "drive_c/windows/winsxs/manifests").apply { mkdirs() }
        val x86Manifest = File(
            manifestsDir,
            "x86_microsoft.windows.common-controls_6595b64144ccf1df_6.0.2600.2982_none_deadbeef.manifest"
        )
        val amd64Manifest = File(
            manifestsDir,
            "amd64_microsoft.windows.common-controls_6595b64144ccf1df_6.0.2600.2982_none_deadbeef.manifest"
        )
        var written = 0
        fun writeIfMissing(target: File, arch: String) {
            if (target.isFile && target.length() > 64L) return
            val xml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <assembly xmlns="urn:schemas-microsoft-com:asm.v1" manifestVersion="1.0">
                  <assemblyIdentity type="win32" name="Microsoft.Windows.Common-Controls" version="6.0.2600.2982" processorArchitecture="$arch" publicKeyToken="6595b64144ccf1df"/>
                  <file name="comctl32.dll"/>
                </assembly>
            """.trimIndent() + "\n"
            ContainerLockManager.atomicWriteText(target, xml, Charsets.UTF_8)
            written++
        }
        writeIfMissing(x86Manifest, "x86")
        writeIfMissing(amd64Manifest, "amd64")
        return written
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
