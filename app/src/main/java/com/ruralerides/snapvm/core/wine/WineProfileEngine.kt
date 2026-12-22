package com.ruralerides.snapvm.core.wine

import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Granular Per-App FEXCore, Sync, Display Driver & CPU Affinity Profile Engine (`WineProfileEngine`).
 *
 * Manages:
 * 1. Per-container **Native Wayland (`winewayland.drv`)** default with one-tap **Xlorie/X11**
 *    (`winex11.drv`) fallback for legacy Windows apps.
 * 2. Per-executable atomic JSON profiles covering:
 *    - Granular FEXCore memory model: `FEX_TSOENABLED`, `FEX_VECTORTSOENABLED`,
 *      `FEX_MEMCPYSETTSOENABLED`, `FEX_HALFBARRIERTSOENABLED`.
 *    - Execution optimizers: `FEX_X87REDUCEDPRECISION`, `FEX_MULTIBLOCK`, `FEX_SMCCHECKS`,
 *      optional `FEX_JITFEATURES=enablex87fip`, and Qualcomm Oryon RNG workaround.
 *    - Sync & scheduling: `esync` / `fsync` / `ntsync` (with `/dev/ntsync` probe + safe fallback),
 *      `WINE_FAST_YIELD=1`, and dynamic Prime/Performance CPU core affinity masks probed from sysfs.
 *    - Persistent per-prefix DXVK / VKD3D-Proton shader and Vulkan GPL async pipeline caches,
 *      integrated directly with [GpuDriverManager] and [SnapThermalGovernor].
 */
class WineProfileEngine(
    private val filesDir: File
) {
    companion object {
        private const val PROFILES_ROOT_DIR = "wine_phase2_profiles"
        private const val CONTAINER_SETTINGS_FILE = "container_settings.json"
        private const val DEFAULT_NTSYNC_PATH = "/dev/ntsync"

        /**
         * Returns clean Box64 Dynarec environment variables for the requested [TranslatorPerfTier].
         * Keeps FEXCore and Box64 cleanly aligned on Safe / Balanced / Turbo presets instead of
         * dozens of cryptic, conflicting overrides.
         */
        fun buildBox64PresetEnv(tier: TranslatorPerfTier): Map<String, String> = when (tier) {
            TranslatorPerfTier.SAFE -> linkedMapOf(
                "BOX64_DYNAREC_STRONGMEM" to "2",
                "BOX64_DYNAREC_BIGBLOCK" to "0",
                "BOX64_DYNAREC_SAFEFLAGS" to "2",
                "BOX64_DYNAREC_FASTNAN" to "0",
                "BOX64_DYNAREC_FASTROUND" to "0"
            )
            TranslatorPerfTier.BALANCED -> linkedMapOf(
                "BOX64_DYNAREC_STRONGMEM" to "1",
                "BOX64_DYNAREC_BIGBLOCK" to "1",
                "BOX64_DYNAREC_SAFEFLAGS" to "1",
                "BOX64_DYNAREC_FASTNAN" to "1",
                "BOX64_DYNAREC_FASTROUND" to "1"
            )
            TranslatorPerfTier.TURBO -> linkedMapOf(
                "BOX64_DYNAREC_STRONGMEM" to "0",
                "BOX64_DYNAREC_BIGBLOCK" to "3",
                "BOX64_DYNAREC_SAFEFLAGS" to "0",
                "BOX64_DYNAREC_FASTNAN" to "1",
                "BOX64_DYNAREC_FASTROUND" to "1"
            )
        }

        /**
         * Applies a clean Safe / Balanced / Turbo preset onto a [PerAppWineFexProfile], updating
         * FEXCore TSO / Multiblock / SMC flags and persisting the selected [TranslatorPerfTier].
         */
        fun applyTranslatorPreset(
            profile: PerAppWineFexProfile,
            tier: TranslatorPerfTier
        ): PerAppWineFexProfile = when (tier) {
            TranslatorPerfTier.SAFE -> profile.copy(
                translatorPerfTier = TranslatorPerfTier.SAFE,
                fexTsoEnabled = true,
                fexVectorTsoEnabled = true,
                fexMemcpySetTsoEnabled = true,
                fexHalfBarrierTsoEnabled = false,
                fexX87ReducedPrecision = false,
                fexMultiblock = false,
                fexSmcChecks = FexSmcChecksMode.FULL
            )
            TranslatorPerfTier.BALANCED -> profile.copy(
                translatorPerfTier = TranslatorPerfTier.BALANCED,
                fexTsoEnabled = true,
                fexVectorTsoEnabled = false,
                fexMemcpySetTsoEnabled = false,
                fexHalfBarrierTsoEnabled = true,
                fexX87ReducedPrecision = true,
                fexMultiblock = true,
                fexSmcChecks = FexSmcChecksMode.MTRACK
            )
            TranslatorPerfTier.TURBO -> profile.copy(
                translatorPerfTier = TranslatorPerfTier.TURBO,
                fexTsoEnabled = false,
                fexVectorTsoEnabled = false,
                fexMemcpySetTsoEnabled = false,
                fexHalfBarrierTsoEnabled = true,
                fexX87ReducedPrecision = true,
                fexMultiblock = true,
                fexSmcChecks = FexSmcChecksMode.NONE
            )
        }

        /**
         * Protects Wine's builtin `winevulkan` and `vulkan-1` bridge from accidentally being
         * disabled (`=d`) or replaced by incompatible desktop native DLLs when Vulkan/DXVK is used.
         */
        fun ensureBuiltinVulkanOverrides(rawOverrides: String?): String {
            val entries = linkedMapOf<String, String>()
            rawOverrides.orEmpty().split(';').forEach { token ->
                val trimmed = token.trim()
                if (trimmed.isEmpty()) return@forEach
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val key = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) {
                        entries[key] = value
                    }
                }
            }
            listOf("winevulkan", "vulkan-1").forEach { vkKey ->
                val existing = entries.entries.firstOrNull {
                    it.key.equals(vkKey, ignoreCase = true) ||
                        it.key.equals("$vkKey.dll", ignoreCase = true)
                }
                if (existing == null) {
                    entries[vkKey] = "b"
                } else if (existing.value.equals("d", ignoreCase = true) ||
                    existing.value.equals("n", ignoreCase = true)
                ) {
                    entries[existing.key] = "b"
                }
            }
            return entries.entries.joinToString(";") { "${it.key}=${it.value}" }
        }

        private fun collectManagedCacheDirs(filesDir: File, cacheDir: File? = null): List<File> {
            val candidates = linkedSetOf<File>()
            listOf(
                File(filesDir, "mesa_shader_cache"),
                File(filesDir, "shader_cache"),
                File(filesDir, "shader_caches"),
                File(filesDir, "ufs4_shader_cache"),
                File(filesDir, "fex_disk_cache"),
                File(filesDir, "box64_jit_cache")
            ).forEach { candidates += it }
            cacheDir?.let { candidates += File(it, "mesa_shader_cache") }

            listOf("wine_containers", "wine_prefixes", "wine_phase2_prefixes").forEach { rootName ->
                val root = File(filesDir, rootName)
                if (root.isDirectory) {
                    root.listFiles()?.filter { it.isDirectory }?.forEach { prefix ->
                        listOf("shader_cache", ".shader_cache", "mesa_shader_cache").forEach { sub ->
                            val subDir = File(prefix, sub)
                            if (subDir.exists()) candidates += subDir
                        }
                    }
                }
            }
            return candidates.toList()
        }

        fun measureAllTranslatorAndShaderCacheBytes(
            filesDir: File,
            cacheDir: File? = null
        ): Long {
            var total = 0L
            collectManagedCacheDirs(filesDir, cacheDir).forEach { dir ->
                if (!dir.exists()) return@forEach
                dir.walkTopDown().forEach { f ->
                    if (f.isFile) total += f.length()
                }
            }
            return total
        }

        /**
         * Deletes real cached shader & translator files across DXVK, VKD3D-Proton, Mesa,
         * FEX DiskCache, and Box64 JIT cache directories on fast internal storage while keeping
         * parent directories intact for immediate reuse.
         */
        fun clearAllTranslatorAndShaderCaches(
            filesDir: File,
            cacheDir: File? = null
        ): TranslatorCacheClearResult {
            var filesDeleted = 0
            var bytesReclaimed = 0L
            val clearedDirs = mutableListOf<String>()
            collectManagedCacheDirs(filesDir, cacheDir).forEach { dir ->
                if (!dir.exists()) return@forEach
                var dirTouched = false
                dir.walkBottomUp().forEach { entry ->
                    if (entry == dir) return@forEach
                    if (entry.isFile) {
                        val sz = entry.length()
                        if (entry.delete()) {
                            filesDeleted++
                            bytesReclaimed += sz
                            dirTouched = true
                        }
                    } else if (entry.isDirectory) {
                        entry.delete()
                    }
                }
                if (dirTouched) {
                    clearedDirs += dir.name
                }
            }
            return TranslatorCacheClearResult(
                filesDeleted = filesDeleted,
                bytesReclaimed = bytesReclaimed,
                directoriesCleared = clearedDirs
            )
        }
    }

    enum class TranslatorPerfTier(
        val id: String,
        val label: String,
        val summary: String
    ) {
        SAFE(
            id = "safe",
            label = "Safe",
            summary = "Strict TSO + Full SMC + Box64 StrongMem=2 / BigBlock=0"
        ),
        BALANCED(
            id = "balanced",
            label = "Balanced",
            summary = "Half-Barrier TSO + MTrack SMC + Box64 StrongMem=1 / BigBlock=1"
        ),
        TURBO(
            id = "turbo",
            label = "Turbo",
            summary = "Relaxed TSO + MultiBlock + SMC=None + Box64 StrongMem=0 / BigBlock=3"
        )
    }

    data class TranslatorCacheClearResult(
        val filesDeleted: Int,
        val bytesReclaimed: Long,
        val directoriesCleared: List<String>
    )

    enum class WineDisplayDriverMode(
        val id: String,
        val driverName: String,
        val label: String,
        val hostProtocol: SnapDisplayHost.DisplayProtocol
    ) {
        WAYLAND(
            id = "wayland",
            driverName = "winewayland.drv",
            label = "Native Wayland (winewayland.drv)",
            hostProtocol = SnapDisplayHost.DisplayProtocol.WAYLAND
        ),
        X11_XLORIE(
            id = "x11",
            driverName = "winex11.drv",
            label = "Xlorie / X11 Fallback (winex11.drv)",
            hostProtocol = SnapDisplayHost.DisplayProtocol.XLORIE_X11
        )
    }

    enum class WineSyncMode(val id: String, val label: String) {
        ESYNC("esync", "ESync (eventfd)"),
        FSYNC("fsync", "FSync (futex2)"),
        NTSYNC("ntsync", "NTSync (/dev/ntsync)")
    }

    enum class FexSmcChecksMode(val value: String, val label: String) {
        NONE("none", "None (Max FPS)"),
        MTRACK("mtrack", "MTrack (Balanced)"),
        FULL("full", "Full (Strict SMC)")
    }

    enum class CpuAffinityMode(val id: String, val label: String) {
        AUTO_PRIME_PERF("prime_perf", "Prime + Performance Cores"),
        PRIME_ONLY("prime_only", "Prime Core(s) Only"),
        ALL_CORES("all_cores", "All CPU Cores"),
        CUSTOM_MASK("custom", "Custom Hex Mask")
    }

    data class CpuClusterTopology(
        val allCoreIds: List<Int>,
        val primeCoreIds: List<Int>,
        val performanceCoreIds: List<Int>,
        val efficiencyCoreIds: List<Int>,
        val maxFreqKhzByCore: Map<Int, Long>
    ) {
        val primeAndPerfCoreIds: List<Int>
            get() = (primeCoreIds + performanceCoreIds).distinct().sorted().ifEmpty { allCoreIds }

        fun summaryLabel(): String =
            "Prime:${primeCoreIds.joinToString(",")} • Perf:${performanceCoreIds.joinToString(",")} • Eff:${efficiencyCoreIds.joinToString(",")}"
    }

    data class CpuAffinitySpec(
        val mode: CpuAffinityMode,
        val coreIds: List<Int>,
        val hexMask: String,
        val coreListSpec: String,
        val tasksetPrefix: List<String>
    )

    data class ContainerWineSettings(
        val containerId: String,
        val displayDriverMode: WineDisplayDriverMode = WineDisplayDriverMode.WAYLAND,
        val preferWowBox64For32Bit: Boolean = false,
        val persistentShaderCacheEnabled: Boolean = true,
        val gplAsyncCacheEnabled: Boolean = true
    )

    data class PerAppWineFexProfile(
        val executableKey: String,
        val displayName: String,
        // Granular FEX Memory Model
        val fexTsoEnabled: Boolean = true,
        val fexVectorTsoEnabled: Boolean = false,
        val fexMemcpySetTsoEnabled: Boolean = false,
        val fexHalfBarrierTsoEnabled: Boolean = true,
        // Execution Optimizers
        val fexX87ReducedPrecision: Boolean = true,
        val fexMultiblock: Boolean = true,
        val fexSmcChecks: FexSmcChecksMode = FexSmcChecksMode.MTRACK,
        val fexEnableX87Fip: Boolean = false,
        val qualcommOryonRngWorkaround: Boolean = false,
        // Sync & Scheduling
        val syncMode: WineSyncMode = WineSyncMode.FSYNC,
        val wineFastYield: Boolean = true,
        val cpuAffinityMode: CpuAffinityMode = CpuAffinityMode.AUTO_PRIME_PERF,
        val customAffinityHexMask: String = "",
        // Optional per-app display driver override (null = inherit container default Wayland/X11)
        val displayDriverOverride: WineDisplayDriverMode? = null,
        // Shader / GPL async cache
        val dxvkStateCacheEnabled: Boolean = true,
        val dxvkGplAsyncCacheEnabled: Boolean = true,
        val vkd3dShaderCacheEnabled: Boolean = true,
        val preferWowBox64For32Bit: Boolean = false,
        val translatorPerfTier: TranslatorPerfTier = TranslatorPerfTier.BALANCED
    )

    data class ResolvedProfileLaunchEnv(
        val effectiveDisplayMode: WineDisplayDriverMode,
        val effectiveSyncMode: WineSyncMode,
        val ntsyncFellBackToFsync: Boolean,
        val affinity: CpuAffinitySpec,
        val dxvkCacheDir: File,
        val vkd3dCacheDir: File,
        val env: Map<String, String>
    )

    private val profilesRoot: File = File(filesDir, PROFILES_ROOT_DIR)
    private val ioLock = Any()

    init {
        profilesRoot.mkdirs()
    }

    fun normalizeExecutableKey(raw: String): String {
        val trimmed = raw.trim().replace('\\', '/').substringAfterLast('/')
        val clean = trimmed.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9._-]+"), "_")
            .trim('_', '.')
        return clean.ifBlank { "default.exe" }
    }

    private fun containerDir(containerId: String): File {
        val safe = containerId.lowercase(Locale.US).replace(Regex("[^a-z0-9._-]+"), "_").ifBlank { "default" }
        return File(profilesRoot, safe).apply { mkdirs() }
    }

    fun loadContainerSettings(containerId: String): ContainerWineSettings = synchronized(ioLock) {
        val file = File(containerDir(containerId), CONTAINER_SETTINGS_FILE)
        if (!file.isFile) {
            return@synchronized ContainerWineSettings(containerId = containerId)
        }
        runCatching {
            val o = JSONObject(file.readText())
            val driver = runCatching {
                WineDisplayDriverMode.valueOf(o.optString("displayDriverMode", WineDisplayDriverMode.WAYLAND.name))
            }.getOrDefault(WineDisplayDriverMode.WAYLAND)
            ContainerWineSettings(
                containerId = containerId,
                displayDriverMode = driver,
                preferWowBox64For32Bit = o.optBoolean("preferWowBox64For32Bit", false),
                persistentShaderCacheEnabled = o.optBoolean("persistentShaderCacheEnabled", true),
                gplAsyncCacheEnabled = o.optBoolean("gplAsyncCacheEnabled", true)
            )
        }.getOrDefault(ContainerWineSettings(containerId = containerId))
    }

    fun saveContainerSettings(settings: ContainerWineSettings): ContainerWineSettings = synchronized(ioLock) {
        val payload = JSONObject().apply {
            put("containerId", settings.containerId)
            put("displayDriverMode", settings.displayDriverMode.name)
            put("preferWowBox64For32Bit", settings.preferWowBox64For32Bit)
            put("persistentShaderCacheEnabled", settings.persistentShaderCacheEnabled)
            put("gplAsyncCacheEnabled", settings.gplAsyncCacheEnabled)
        }.toString(2)
        writeTextAtomically(File(containerDir(settings.containerId), CONTAINER_SETTINGS_FILE), payload)
        settings
    }

    /**
     * One-tap container toggle between Native Wayland (`winewayland.drv`) and embedded
     * Xlorie/X11 (`winex11.drv`) fallback.
     */
    fun setContainerDisplayDriver(containerId: String, mode: WineDisplayDriverMode): ContainerWineSettings {
        val current = loadContainerSettings(containerId)
        return saveContainerSettings(current.copy(displayDriverMode = mode))
    }

    fun saveAppProfile(containerId: String, profile: PerAppWineFexProfile): PerAppWineFexProfile = synchronized(ioLock) {
        val key = normalizeExecutableKey(profile.executableKey)
        val normalized = profile.copy(
            executableKey = key,
            displayName = profile.displayName.ifBlank { key }
        )
        val file = File(containerDir(containerId), "app_$key.json")
        writeTextAtomically(file, serializeProfile(normalized))
        normalized
    }

    fun loadAppProfile(containerId: String, executableInput: String): PerAppWineFexProfile? = synchronized(ioLock) {
        val key = normalizeExecutableKey(executableInput)
        val file = File(containerDir(containerId), "app_$key.json")
        if (!file.isFile) return@synchronized null
        runCatching { parseProfile(file.readText()) }.getOrNull()
    }

    fun loadOrDefaultAppProfile(containerId: String, executableInput: String): PerAppWineFexProfile {
        val key = normalizeExecutableKey(executableInput)
        return loadAppProfile(containerId, key) ?: PerAppWineFexProfile(
            executableKey = key,
            displayName = executableInput.trim().ifBlank { key }
        )
    }

    fun listAppProfiles(containerId: String): List<PerAppWineFexProfile> = synchronized(ioLock) {
        val dir = containerDir(containerId)
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("app_") && it.name.endsWith(".json") }
            ?.mapNotNull { file -> runCatching { parseProfile(file.readText()) }.getOrNull() }
            ?.sortedBy { it.executableKey }
            ?: emptyList()
    }

    fun deleteAppProfile(containerId: String, executableInput: String): Boolean = synchronized(ioLock) {
        val key = normalizeExecutableKey(executableInput)
        val file = File(containerDir(containerId), "app_$key.json")
        file.isFile && file.delete()
    }

    /**
     * Dynamically probes real CPU frequency clusters from `/sys/devices/system/cpu/cpuN/cpufreq/`
     * to separate Prime, Performance, and Efficiency cores for affinity pinning.
     * Accepts [cpuSysfsRoot] for deterministic verification against real sysfs directory layouts.
     */
    fun probeCpuTopology(cpuSysfsRoot: File = File("/sys/devices/system/cpu")): CpuClusterTopology {
        val freqMap = linkedMapOf<Int, Long>()
        val cpuRegex = Regex("^cpu(\\d+)$")
        if (cpuSysfsRoot.isDirectory) {
            cpuSysfsRoot.listFiles()
                ?.mapNotNull { dir ->
                    if (!dir.isDirectory) return@mapNotNull null
                    val id = cpuRegex.matchEntire(dir.name)?.groupValues?.get(1)?.toIntOrNull()
                        ?: return@mapNotNull null
                    id to dir
                }
                ?.sortedBy { it.first }
                ?.forEach { (cpuId, dir) ->
                    val maxFreqFile = File(dir, "cpufreq/cpuinfo_max_freq")
                    val scalingFile = File(dir, "cpufreq/scaling_max_freq")
                    val freq = readLongOrNull(maxFreqFile) ?: readLongOrNull(scalingFile) ?: 0L
                    freqMap[cpuId] = freq
                }
        }

        if (freqMap.isEmpty()) {
            val count = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
            for (i in 0 until count) {
                freqMap[i] = 2_000_000L
            }
        }

        val allIds = freqMap.keys.sorted()
        val distinctFreqs = freqMap.values.filter { it > 0L }.distinct().sortedDescending()

        val primeIds: List<Int>
        val perfIds: List<Int>
        val effIds: List<Int>

        when {
            distinctFreqs.size >= 3 -> {
                val primeFreq = distinctFreqs[0]
                val effFreq = distinctFreqs.last()
                primeIds = allIds.filter { freqMap[it] == primeFreq }
                effIds = allIds.filter { freqMap[it] == effFreq }
                perfIds = allIds.filter { it !in primeIds && it !in effIds }
            }
            distinctFreqs.size == 2 -> {
                val highFreq = distinctFreqs[0]
                val lowFreq = distinctFreqs[1]
                val highCores = allIds.filter { freqMap[it] == highFreq }
                primeIds = highCores.takeLast(1)
                perfIds = highCores.dropLast(1).ifEmpty { highCores }
                effIds = allIds.filter { freqMap[it] == lowFreq }
            }
            else -> {
                // Uniform or unreadable cpufreq: treat upper half as Prime/Perf
                val split = (allIds.size / 2).coerceAtLeast(1)
                primeIds = allIds.takeLast(1)
                perfIds = allIds.drop(allIds.size - split).ifEmpty { allIds }
                effIds = allIds.filter { it !in perfIds }
            }
        }

        return CpuClusterTopology(
            allCoreIds = allIds,
            primeCoreIds = primeIds,
            performanceCoreIds = perfIds,
            efficiencyCoreIds = effIds,
            maxFreqKhzByCore = freqMap
        )
    }

    /**
     * Resolves an exact hex CPU affinity bitmask and `taskset` prefix for [mode] against [topology].
     */
    fun computeCpuAffinity(
        mode: CpuAffinityMode,
        topology: CpuClusterTopology,
        customHexMask: String = ""
    ): CpuAffinitySpec {
        val coreIds: List<Int> = when (mode) {
            CpuAffinityMode.AUTO_PRIME_PERF -> topology.primeAndPerfCoreIds
            CpuAffinityMode.PRIME_ONLY -> topology.primeCoreIds.ifEmpty { topology.allCoreIds.takeLast(1) }
            CpuAffinityMode.ALL_CORES -> topology.allCoreIds
            CpuAffinityMode.CUSTOM_MASK -> {
                val parsed = parseHexMask(customHexMask)
                if (parsed > 0L) {
                    topology.allCoreIds.filter { id -> id < 63 && ((parsed ushr id) and 1L) == 1L }
                        .ifEmpty { topology.primeAndPerfCoreIds }
                } else {
                    topology.primeAndPerfCoreIds
                }
            }
        }.distinct().sorted()

        var bitmask = 0L
        for (id in coreIds) {
            if (id in 0..62) {
                bitmask = bitmask or (1L shl id)
            }
        }
        if (bitmask == 0L) bitmask = 1L

        val hex = "0x${bitmask.toString(16)}"
        val listSpec = formatCoreRanges(coreIds)
        return CpuAffinitySpec(
            mode = mode,
            coreIds = coreIds,
            hexMask = hex,
            coreListSpec = listSpec,
            tasksetPrefix = listOf("taskset", hex)
        )
    }

    /**
     * Builds the complete, conflict-free per-app launch environment combining:
     * - FEXCore TSO / x87 / Multiblock / SMC / JITFeatures / Oryon RNG workaround
     * - ESync / FSync / NTSync (with real `/dev/ntsync` probe) + `WINE_FAST_YIELD=1`
     * - Native Wayland (`winewayland.drv`) vs Xlorie/X11 (`winex11.drv`) via [SnapDisplayHost]
     * - Persistent per-prefix DXVK / VKD3D-Proton shader & GPL async pipeline caches
     * - Silicon quirk environment from [GpuDriverManager]
     * - Thermal shader-thread & FPS cap throttling from [SnapThermalGovernor]
     */
    fun buildProfileEnvironment(
        containerId: String,
        prefixDir: File,
        profile: PerAppWineFexProfile,
        displayHost: SnapDisplayHost,
        gpuDriverManager: GpuDriverManager,
        thermalState: SnapThermalGovernor.ThermalGovernorState? = null,
        containerSettingsOverride: ContainerWineSettings? = null,
        gpuHardwareOverride: GpuDriverManager.GpuHardwareInfo? = null,
        gpuQuirksOverride: GpuDriverManager.GpuQuirkProfile? = null,
        cpuSysfsRoot: File = File("/sys/devices/system/cpu"),
        ntsyncDeviceFile: File = File(DEFAULT_NTSYNC_PATH)
    ): ResolvedProfileLaunchEnv {
        val settings = containerSettingsOverride ?: loadContainerSettings(containerId)
        val effectiveDisplay = profile.displayDriverOverride ?: settings.displayDriverMode
        val env = linkedMapOf<String, String>()

        // 1. Display Driver: Native Wayland default (winewayland.drv) vs Xlorie/X11 fallback (winex11.drv)
        val displayEnv = displayHost.buildClientEnvironment(effectiveDisplay.hostProtocol)
        env.putAll(displayEnv)
        when (effectiveDisplay) {
            WineDisplayDriverMode.WAYLAND -> {
                env["WINE_GRAPHICS_DRIVER"] = "wayland"
                env["SNAPVM_WINE_DISPLAY_DRV"] = WineDisplayDriverMode.WAYLAND.driverName
                // Ensure Wine selects winewayland.drv cleanly over X11
                env.remove("DISPLAY")
            }
            WineDisplayDriverMode.X11_XLORIE -> {
                env["WINE_GRAPHICS_DRIVER"] = "x11"
                env["SNAPVM_WINE_DISPLAY_DRV"] = WineDisplayDriverMode.X11_XLORIE.driverName
                // Remove WAYLAND_DISPLAY so Wine falls back cleanly to winex11.drv / Xlorie
                env.remove("WAYLAND_DISPLAY")
            }
        }

        // 2. GPU Driver Manager + Silicon Quirk Matrix (wired to matching Wayland vs X11 driver slot)
        val targetGpuRuntime = if (effectiveDisplay == WineDisplayDriverMode.WAYLAND) {
            GpuDriverManager.TargetRuntime.WINE_WAYLAND
        } else {
            GpuDriverManager.TargetRuntime.WINE_X11
        }
        env.putAll(
            gpuDriverManager.buildRuntimeEnvironment(
                target = targetGpuRuntime,
                hardwareOverride = gpuHardwareOverride,
                quirksOverride = gpuQuirksOverride
            )
        )

        // 3. Granular FEXCore Memory Model
        env["FEX_TSOENABLED"] = boolFlag(profile.fexTsoEnabled)
        env["FEX_VECTORTSOENABLED"] = boolFlag(profile.fexVectorTsoEnabled)
        env["FEX_MEMCPYSETTSOENABLED"] = boolFlag(profile.fexMemcpySetTsoEnabled)
        env["FEX_HALFBARRIERTSOENABLED"] = boolFlag(profile.fexHalfBarrierTsoEnabled)

        // 4. FEXCore Execution Optimizers
        env["FEX_X87REDUCEDPRECISION"] = boolFlag(profile.fexX87ReducedPrecision)
        env["FEX_MULTIBLOCK"] = boolFlag(profile.fexMultiblock)
        env["FEX_SMCCHECKS"] = profile.fexSmcChecks.value
        if (profile.fexEnableX87Fip) {
            env["FEX_JITFEATURES"] = "enablex87fip"
        }
        if (profile.qualcommOryonRngWorkaround) {
            env["FEX_DISABLE_RNDR"] = "1"
            env["FEX_ORYON_RNG_WORKAROUND"] = "1"
            env["FEX_HIDEHYPERVISORBIT"] = "1"
        }

        // 4b. Clean Box64 Dynarec preset aligned with Safe / Balanced / Turbo tier
        env.putAll(buildBox64PresetEnv(profile.translatorPerfTier))
        env["SNAPVM_TRANSLATOR_TIER"] = profile.translatorPerfTier.id
        // Protect builtin winevulkan & vulkan-1 bridge whenever Vulkan/DXVK is active
        env["WINEDLLOVERRIDES"] = ensureBuiltinVulkanOverrides(env["WINEDLLOVERRIDES"])

        // 5. Sync Primitives (esync / fsync / ntsync with kernel probe) + WINE_FAST_YIELD
        var fellBack = false
        val resolvedSync = when (profile.syncMode) {
            WineSyncMode.NTSYNC -> {
                if (ntsyncDeviceFile.exists()) {
                    WineSyncMode.NTSYNC
                } else {
                    fellBack = true
                    WineSyncMode.FSYNC
                }
            }
            else -> profile.syncMode
        }
        env["WINEESYNC"] = if (resolvedSync == WineSyncMode.ESYNC) "1" else "0"
        env["WINEFSYNC"] = if (resolvedSync == WineSyncMode.FSYNC) "1" else "0"
        env["WINENTSYNC"] = if (resolvedSync == WineSyncMode.NTSYNC) "1" else "0"
        if (fellBack) {
            env["SNAPVM_NTSYNC_FALLBACK"] = "fsync"
        }
        if (profile.wineFastYield) {
            env["WINE_FAST_YIELD"] = "1"
        }

        // 6. Dynamic CPU Core Affinity (Prime / Performance clusters)
        val topology = probeCpuTopology(cpuSysfsRoot)
        val affinity = computeCpuAffinity(profile.cpuAffinityMode, topology, profile.customAffinityHexMask)
        env["SNAPVM_CPU_AFFINITY_MASK"] = affinity.hexMask
        env["SNAPVM_CPU_AFFINITY_CORES"] = affinity.coreListSpec

        // 7. Persistent Per-Prefix DXVK / VKD3D-Proton / Mesa Shader & Translator JIT Caches
        // Stored on fast internal app storage (`filesDir`) to avoid external/SAF I/O stalls.
        val shaderRoot = File(prefixDir, "shader_cache").apply { mkdirs() }
        val dxvkCacheDir = File(shaderRoot, "dxvk").apply { mkdirs() }
        val vkd3dCacheDir = File(shaderRoot, "vkd3d").apply { mkdirs() }
        val mesaFallbackCacheDir = File(shaderRoot, "mesa").apply { mkdirs() }
        val fexDiskCacheDir = File(filesDir, "fex_disk_cache").apply { mkdirs() }
        val box64JitCacheDir = File(filesDir, "box64_jit_cache").apply { mkdirs() }

        val enableStateCache = settings.persistentShaderCacheEnabled && profile.dxvkStateCacheEnabled
        env["DXVK_STATE_CACHE"] = if (enableStateCache) "1" else "0"
        env["DXVK_STATE_CACHE_PATH"] = dxvkCacheDir.absolutePath

        val enableGplAsync = settings.gplAsyncCacheEnabled && profile.dxvkGplAsyncCacheEnabled
        env["DXVK_GPLASYNCCACHE"] = if (enableGplAsync) "1" else "0"
        env["DXVK_ASYNC"] = if (enableGplAsync) "1" else "0"

        if (settings.persistentShaderCacheEnabled && profile.vkd3dShaderCacheEnabled) {
            env["VKD3D_SHADER_CACHE_PATH"] = vkd3dCacheDir.absolutePath
            if (enableGplAsync) {
                env["VKD3D_CONFIG"] = "pipeline_library_app_feature"
            }
        }
        // Preserve per-driver isolated MESA_SHADER_CACHE_DIR set by GpuDriverManager if present
        env.putIfAbsent("MESA_SHADER_CACHE_DIR", mesaFallbackCacheDir.absolutePath)
        env["MESA_SHADER_CACHE_DISABLE"] = if (settings.persistentShaderCacheEnabled) "0" else "1"
        env.putIfAbsent("FEX_DISKCACHE_PATH", fexDiskCacheDir.absolutePath)
        env.putIfAbsent("BOX64_DYNAREC_CACHE_DIR", box64JitCacheDir.absolutePath)

        // 8. Thermal Governor Integration (shader compilation thread cap + optional thermal FPS cap)
        if (thermalState != null) {
            val threads = thermalState.recommendedShaderThreads.coerceIn(1, 8)
            env["DXVK_NUM_COMPILER_THREADS"] = threads.toString()
            env["VKD3D_WORKER_THREADS"] = threads.toString()
            env["SNAPVM_THERMAL_TIER"] = thermalState.tier.name
            thermalState.recommendedFpsCap?.let { cap ->
                if (cap > 0) env["DXVK_FRAME_RATE"] = cap.toString()
            }
        }

        return ResolvedProfileLaunchEnv(
            effectiveDisplayMode = effectiveDisplay,
            effectiveSyncMode = resolvedSync,
            ntsyncFellBackToFsync = fellBack,
            affinity = affinity,
            dxvkCacheDir = dxvkCacheDir,
            vkd3dCacheDir = vkd3dCacheDir,
            env = env
        )
    }

    private fun serializeProfile(p: PerAppWineFexProfile): String = JSONObject().apply {
        put("executableKey", p.executableKey)
        put("displayName", p.displayName)
        put("fexTsoEnabled", p.fexTsoEnabled)
        put("fexVectorTsoEnabled", p.fexVectorTsoEnabled)
        put("fexMemcpySetTsoEnabled", p.fexMemcpySetTsoEnabled)
        put("fexHalfBarrierTsoEnabled", p.fexHalfBarrierTsoEnabled)
        put("fexX87ReducedPrecision", p.fexX87ReducedPrecision)
        put("fexMultiblock", p.fexMultiblock)
        put("fexSmcChecks", p.fexSmcChecks.name)
        put("fexEnableX87Fip", p.fexEnableX87Fip)
        put("qualcommOryonRngWorkaround", p.qualcommOryonRngWorkaround)
        put("syncMode", p.syncMode.name)
        put("wineFastYield", p.wineFastYield)
        put("cpuAffinityMode", p.cpuAffinityMode.name)
        put("customAffinityHexMask", p.customAffinityHexMask)
        put("displayDriverOverride", p.displayDriverOverride?.name ?: JSONObject.NULL)
        put("dxvkStateCacheEnabled", p.dxvkStateCacheEnabled)
        put("dxvkGplAsyncCacheEnabled", p.dxvkGplAsyncCacheEnabled)
        put("vkd3dShaderCacheEnabled", p.vkd3dShaderCacheEnabled)
        put("preferWowBox64For32Bit", p.preferWowBox64For32Bit)
        put("translatorPerfTier", p.translatorPerfTier.name)
    }.toString(2)

    private fun parseProfile(raw: String): PerAppWineFexProfile {
        val o = JSONObject(raw)
        val overrideStr = if (o.isNull("displayDriverOverride")) null else o.optString("displayDriverOverride", "").ifBlank { null }
        return PerAppWineFexProfile(
            executableKey = o.getString("executableKey"),
            displayName = o.optString("displayName", o.getString("executableKey")),
            fexTsoEnabled = o.optBoolean("fexTsoEnabled", true),
            fexVectorTsoEnabled = o.optBoolean("fexVectorTsoEnabled", false),
            fexMemcpySetTsoEnabled = o.optBoolean("fexMemcpySetTsoEnabled", false),
            fexHalfBarrierTsoEnabled = o.optBoolean("fexHalfBarrierTsoEnabled", true),
            fexX87ReducedPrecision = o.optBoolean("fexX87ReducedPrecision", true),
            fexMultiblock = o.optBoolean("fexMultiblock", true),
            fexSmcChecks = runCatching {
                FexSmcChecksMode.valueOf(o.optString("fexSmcChecks", FexSmcChecksMode.MTRACK.name))
            }.getOrDefault(FexSmcChecksMode.MTRACK),
            fexEnableX87Fip = o.optBoolean("fexEnableX87Fip", false),
            qualcommOryonRngWorkaround = o.optBoolean("qualcommOryonRngWorkaround", false),
            syncMode = runCatching {
                WineSyncMode.valueOf(o.optString("syncMode", WineSyncMode.FSYNC.name))
            }.getOrDefault(WineSyncMode.FSYNC),
            wineFastYield = o.optBoolean("wineFastYield", true),
            cpuAffinityMode = runCatching {
                CpuAffinityMode.valueOf(o.optString("cpuAffinityMode", CpuAffinityMode.AUTO_PRIME_PERF.name))
            }.getOrDefault(CpuAffinityMode.AUTO_PRIME_PERF),
            customAffinityHexMask = o.optString("customAffinityHexMask", ""),
            displayDriverOverride = overrideStr?.let {
                runCatching { WineDisplayDriverMode.valueOf(it) }.getOrNull()
            },
            dxvkStateCacheEnabled = o.optBoolean("dxvkStateCacheEnabled", true),
            dxvkGplAsyncCacheEnabled = o.optBoolean("dxvkGplAsyncCacheEnabled", true),
            vkd3dShaderCacheEnabled = o.optBoolean("vkd3dShaderCacheEnabled", true),
            preferWowBox64For32Bit = o.optBoolean("preferWowBox64For32Bit", false),
            translatorPerfTier = runCatching {
                TranslatorPerfTier.valueOf(o.optString("translatorPerfTier", TranslatorPerfTier.BALANCED.name))
            }.getOrDefault(TranslatorPerfTier.BALANCED)
        )
    }

    private fun readLongOrNull(file: File): Long? {
        if (!file.isFile || !file.canRead()) return null
        return runCatching { file.readText().trim().toLongOrNull() }.getOrNull()
    }

    private fun parseHexMask(raw: String): Long {
        val cleaned = raw.trim().removePrefix("0x").removePrefix("0X")
        if (cleaned.isEmpty()) return 0L
        return runCatching { cleaned.toLong(16) }.getOrDefault(0L)
    }

    private fun formatCoreRanges(sortedIds: List<Int>): String {
        if (sortedIds.isEmpty()) return "0"
        val parts = mutableListOf<String>()
        var start = sortedIds[0]
        var prev = sortedIds[0]
        for (i in 1 until sortedIds.size) {
            val cur = sortedIds[i]
            if (cur == prev + 1) {
                prev = cur
            } else {
                parts += if (start == prev) "$start" else "$start-$prev"
                start = cur
                prev = cur
            }
        }
        parts += if (start == prev) "$start" else "$start-$prev"
        return parts.joinToString(",")
    }

    private fun boolFlag(value: Boolean): String = if (value) "1" else "0"

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
