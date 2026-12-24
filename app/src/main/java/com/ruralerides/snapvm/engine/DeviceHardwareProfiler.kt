package com.ruralerides.snapvm.engine

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.opengl.EGL14
import android.opengl.GLES20
import android.os.Build
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Pass 10 #1: Universal Device Hardware & Capability Profiler.
 * Probes and caches the host Android device's real CPU topology, GPU/Vulkan stack,
 * memory/storage tier, virtualization tier (KVM / AVF / QEMU TCG), display refresh modes,
 * and AAudio MMAP low-latency audio capabilities without requiring root.
 */
enum class HostCpuTopologyClass(val displayName: String) {
    ALL_BIG("All-Big (Oryon / Dimensity 9300+)"),
    BIG_LITTLE("big.LITTLE (Prime + Perf + Efficiency)"),
    BUDGET_ENTRY("Budget / Entry ARM64"),
    NATIVE_X86_64("Native x86_64 (Chromebook / Desktop)")
}

enum class HostGpuFamily(val displayName: String) {
    ADRENO_8XX("Qualcomm Adreno 8xx (Gen 8)"),
    ADRENO_7XX("Qualcomm Adreno 7xx (Gen 7)"),
    ADRENO_6XX("Qualcomm Adreno 6xx (Gen 6)"),
    ARM_MALI_IMMORTALIS("ARM Mali / Immortalis"),
    SAMSUNG_XCLIPSE_RDNA("Samsung Xclipse (AMD RDNA)"),
    POWERVR("Imagination PowerVR"),
    OTHER_SOFTWARE("Other / System Software Renderer")
}

enum class HostRamTier(val displayName: String, val minTotalRamMb: Long) {
    LOW_4_6GB("Low (4–6 GB RAM)", 0L),
    MID_8GB("Mid (8 GB RAM)", 6_800L),
    FLAGSHIP_12GB("Flagship (12 GB RAM)", 10_500L),
    ULTRA_16GB_PLUS("Ultra (16 GB+ RAM)", 14_500L)
}

enum class HostVirtualizationTier(val displayName: String, val shortBadge: String) {
    TIER_1_NATIVE_KVM("Tier 1: Native KVM (/dev/kvm)", "Tier 1: Native KVM"),
    TIER_2_NON_PROTECTED_AVF("Tier 2: Non-Protected AVF (EL2)", "Tier 2: Non-Protected AVF"),
    TIER_3_PROTECTED_AVF_ONLY("Tier 3: Protected AVF (Microdroid EL2)", "Tier 3: Protected AVF"),
    TIER_4_USERSPACE_QEMU_TCG_ONLY("Tier 4: Userspace / QEMU MTTCG", "Tier 4: QEMU TCG / Userspace")
}

data class HostCpuFeatureFlags(
    val hasAsimd: Boolean = true,
    val hasAtomicsLse: Boolean = false,
    val hasPac: Boolean = false,
    val hasSsbs: Boolean = false,
    val hasSve: Boolean = false
)

data class DeviceHardwareProfile(
    val deviceModel: String,
    val socModel: String,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val coreCount: Int,
    val bigCoreIndices: List<Int>,
    val littleCoreIndices: List<Int>,
    val clusterMaxFreqKhz: List<Long>,
    val cpuTopology: HostCpuTopologyClass,
    val cpuFeatures: HostCpuFeatureFlags,
    val glRenderer: String,
    val glVendor: String,
    val gpuFamily: HostGpuFamily,
    val vulkanApiVersion: String,
    val supportsAhbExternalMemory: Boolean,
    val supportsNativeBcnCompression: Boolean,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val ramTier: HostRamTier,
    val virtualizationTier: HostVirtualizationTier,
    val supportedRefreshRatesHz: List<Int>,
    val supportsLtpoVariableRefresh: Boolean,
    val nativeAudioSampleRateHz: Int,
    val nativeAudioFramesPerBurst: Int,
    val supportsLowLatencyAAudioMmap: Boolean,
    val probedTimestampMs: Long = System.currentTimeMillis()
) {
    val isQualcommAdreno: Boolean
        get() = gpuFamily == HostGpuFamily.ADRENO_8XX ||
            gpuFamily == HostGpuFamily.ADRENO_7XX ||
            gpuFamily == HostGpuFamily.ADRENO_6XX

    fun toSummaryHeadline(): String {
        val ramGb = ((totalRamMb + 512) / 1024).coerceAtLeast(2)
        return "$socModel • ${gpuFamily.displayName} • ${ramGb} GB RAM • ${virtualizationTier.shortBadge}"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceModel", deviceModel)
        put("socModel", socModel)
        put("primaryAbi", primaryAbi)
        put("supportedAbis", JSONArray(supportedAbis))
        put("coreCount", coreCount)
        put("bigCoreIndices", JSONArray(bigCoreIndices))
        put("littleCoreIndices", JSONArray(littleCoreIndices))
        put("clusterMaxFreqKhz", JSONArray(clusterMaxFreqKhz))
        put("cpuTopology", cpuTopology.name)
        put("hasAsimd", cpuFeatures.hasAsimd)
        put("hasAtomicsLse", cpuFeatures.hasAtomicsLse)
        put("hasPac", cpuFeatures.hasPac)
        put("hasSsbs", cpuFeatures.hasSsbs)
        put("hasSve", cpuFeatures.hasSve)
        put("glRenderer", glRenderer)
        put("glVendor", glVendor)
        put("gpuFamily", gpuFamily.name)
        put("vulkanApiVersion", vulkanApiVersion)
        put("supportsAhbExternalMemory", supportsAhbExternalMemory)
        put("supportsNativeBcnCompression", supportsNativeBcnCompression)
        put("totalRamMb", totalRamMb)
        put("availableRamMb", availableRamMb)
        put("ramTier", ramTier.name)
        put("virtualizationTier", virtualizationTier.name)
        put("supportedRefreshRatesHz", JSONArray(supportedRefreshRatesHz))
        put("supportsLtpoVariableRefresh", supportsLtpoVariableRefresh)
        put("nativeAudioSampleRateHz", nativeAudioSampleRateHz)
        put("nativeAudioFramesPerBurst", nativeAudioFramesPerBurst)
        put("supportsLowLatencyAAudioMmap", supportsLowLatencyAAudioMmap)
        put("probedTimestampMs", probedTimestampMs)
    }

    companion object {
        fun fromJson(json: JSONObject): DeviceHardwareProfile {
            fun JSONArray?.toStringList(): List<String> {
                if (this == null) return emptyList()
                return (0 until length()).map { optString(it) }
            }
            fun JSONArray?.toIntList(): List<Int> {
                if (this == null) return emptyList()
                return (0 until length()).map { optInt(it) }
            }
            fun JSONArray?.toLongList(): List<Long> {
                if (this == null) return emptyList()
                return (0 until length()).map { optLong(it) }
            }

            return DeviceHardwareProfile(
                deviceModel = json.optString("deviceModel", Build.MODEL ?: "Android Device"),
                socModel = json.optString("socModel", "Generic ARM64 SoC"),
                primaryAbi = json.optString("primaryAbi", "arm64-v8a"),
                supportedAbis = json.optJSONArray("supportedAbis").toStringList().ifEmpty { listOf("arm64-v8a") },
                coreCount = json.optInt("coreCount", 8),
                bigCoreIndices = json.optJSONArray("bigCoreIndices").toIntList(),
                littleCoreIndices = json.optJSONArray("littleCoreIndices").toIntList(),
                clusterMaxFreqKhz = json.optJSONArray("clusterMaxFreqKhz").toLongList(),
                cpuTopology = runCatching {
                    HostCpuTopologyClass.valueOf(json.optString("cpuTopology"))
                }.getOrDefault(HostCpuTopologyClass.BIG_LITTLE),
                cpuFeatures = HostCpuFeatureFlags(
                    hasAsimd = json.optBoolean("hasAsimd", true),
                    hasAtomicsLse = json.optBoolean("hasAtomicsLse", true),
                    hasPac = json.optBoolean("hasPac", false),
                    hasSsbs = json.optBoolean("hasSsbs", false),
                    hasSve = json.optBoolean("hasSve", false)
                ),
                glRenderer = json.optString("glRenderer", "Unknown GPU"),
                glVendor = json.optString("glVendor", "Unknown Vendor"),
                gpuFamily = runCatching {
                    HostGpuFamily.valueOf(json.optString("gpuFamily"))
                }.getOrDefault(HostGpuFamily.OTHER_SOFTWARE),
                vulkanApiVersion = json.optString("vulkanApiVersion", "1.3"),
                supportsAhbExternalMemory = json.optBoolean("supportsAhbExternalMemory", true),
                supportsNativeBcnCompression = json.optBoolean("supportsNativeBcnCompression", false),
                totalRamMb = json.optLong("totalRamMb", 8192L),
                availableRamMb = json.optLong("availableRamMb", 4096L),
                ramTier = runCatching {
                    HostRamTier.valueOf(json.optString("ramTier"))
                }.getOrDefault(HostRamTier.MID_8GB),
                virtualizationTier = runCatching {
                    HostVirtualizationTier.valueOf(json.optString("virtualizationTier"))
                }.getOrDefault(HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY),
                supportedRefreshRatesHz = json.optJSONArray("supportedRefreshRatesHz").toIntList().ifEmpty { listOf(60) },
                supportsLtpoVariableRefresh = json.optBoolean("supportsLtpoVariableRefresh", false),
                nativeAudioSampleRateHz = json.optInt("nativeAudioSampleRateHz", 48000),
                nativeAudioFramesPerBurst = json.optInt("nativeAudioFramesPerBurst", 192),
                supportsLowLatencyAAudioMmap = json.optBoolean("supportsLowLatencyAAudioMmap", true),
                probedTimestampMs = json.optLong("probedTimestampMs", System.currentTimeMillis())
            )
        }
    }
}

object DeviceHardwareProfiler {
    private const val PREFS_NAME = "snapvm_device_hardware_profiler"
    private const val KEY_CACHED_PROFILE_JSON = "cached_hardware_profile_v1"

    @Volatile
    private var inMemoryProfile: DeviceHardwareProfile? = null

    fun getOrProbeProfile(context: Context, forceRescan: Boolean = false): DeviceHardwareProfile {
        if (!forceRescan) {
            inMemoryProfile?.let { return it }
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val cachedJson = prefs.getString(KEY_CACHED_PROFILE_JSON, null)
            if (!cachedJson.isNullOrBlank()) {
                runCatching {
                    val parsed = DeviceHardwareProfile.fromJson(JSONObject(cachedJson))
                    inMemoryProfile = parsed
                    return parsed
                }
            }
        }
        return probeAndCacheProfile(context)
    }

    fun probeAndCacheProfile(context: Context): DeviceHardwareProfile {
        val supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty().ifEmpty { listOf("arm64-v8a") }
        val primaryAbi = supportedAbis.first()
        val socModel = readSocModel()
        val cpuInfoText = runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("")
        val cpuFeatures = parseCpuFeatures(cpuInfoText)
        val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val perCoreFreqsKhz = readPerCoreMaxFreqsKhz(coreCount)

        val (topology, bigCores, littleCores) = classifyCpuTopology(
            primaryAbi = primaryAbi,
            socModel = socModel,
            coreCount = coreCount,
            perCoreMaxFreqKhz = perCoreFreqsKhz
        )

        val (glRenderer, glVendor) = queryEglRendererAndVendor(socModel)
        val gpuFamily = classifyGpuFamily(glRenderer = glRenderer, glVendor = glVendor, socModel = socModel)
        val (totalRamMb, availRamMb) = readMemoryMb(context)
        val ramTier = classifyRamTier(totalRamMb)
        val virtTier = probeVirtualizationTier(context)
        val (refreshRates, isLtpo) = queryDisplayRefreshCapabilities(context)
        val (sampleRateHz, framesPerBurst, hasLowLatencyMmap) = queryAudioCapabilities(context)

        val vulkanApiVersion = when (gpuFamily) {
            HostGpuFamily.ADRENO_8XX,
            HostGpuFamily.ADRENO_7XX,
            HostGpuFamily.ARM_MALI_IMMORTALIS,
            HostGpuFamily.SAMSUNG_XCLIPSE_RDNA -> "1.3"
            HostGpuFamily.ADRENO_6XX,
            HostGpuFamily.POWERVR -> "1.1"
            HostGpuFamily.OTHER_SOFTWARE -> "1.1"
        }

        val supportsNativeBcn = gpuFamily == HostGpuFamily.ADRENO_8XX ||
            gpuFamily == HostGpuFamily.ADRENO_7XX ||
            gpuFamily == HostGpuFamily.SAMSUNG_XCLIPSE_RDNA ||
            primaryAbi.contains("x86")

        val profile = DeviceHardwareProfile(
            deviceModel = "${Build.MANUFACTURER ?: ""} ${Build.MODEL ?: "Android"}".trim(),
            socModel = socModel,
            primaryAbi = primaryAbi,
            supportedAbis = supportedAbis,
            coreCount = coreCount,
            bigCoreIndices = bigCores,
            littleCoreIndices = littleCores,
            clusterMaxFreqKhz = perCoreFreqsKhz.distinct().sorted(),
            cpuTopology = topology,
            cpuFeatures = cpuFeatures,
            glRenderer = glRenderer,
            glVendor = glVendor,
            gpuFamily = gpuFamily,
            vulkanApiVersion = vulkanApiVersion,
            supportsAhbExternalMemory = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
            supportsNativeBcnCompression = supportsNativeBcn,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            ramTier = ramTier,
            virtualizationTier = virtTier,
            supportedRefreshRatesHz = refreshRates,
            supportsLtpoVariableRefresh = isLtpo,
            nativeAudioSampleRateHz = sampleRateHz,
            nativeAudioFramesPerBurst = framesPerBurst,
            supportsLowLatencyAAudioMmap = hasLowLatencyMmap
        )

        inMemoryProfile = profile
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_PROFILE_JSON, profile.toJson().toString())
                .apply()
        }
        return profile
    }

    internal fun parseCpuFeatures(cpuInfoText: String): HostCpuFeatureFlags {
        val lower = cpuInfoText.lowercase()
        val featuresLine = lower.lines()
            .firstOrNull { it.startsWith("features") || it.startsWith("flags") }
            ?: lower
        val tokens = featuresLine.split(Regex("[\\s,:]+")).toSet()
        return HostCpuFeatureFlags(
            hasAsimd = "asimd" in tokens || "neon" in tokens || tokens.isEmpty(),
            hasAtomicsLse = "atomics" in tokens || "lse" in tokens,
            hasPac = "paca" in tokens || "pacg" in tokens,
            hasSsbs = "ssbs" in tokens,
            hasSve = "sve" in tokens || "sve2" in tokens
        )
    }

    internal fun classifyCpuTopology(
        primaryAbi: String,
        socModel: String,
        coreCount: Int,
        perCoreMaxFreqKhz: List<Long>
    ): Triple<HostCpuTopologyClass, List<Int>, List<Int>> {
        if (primaryAbi.contains("x86")) {
            val allIndices = (0 until coreCount).toList()
            return Triple(HostCpuTopologyClass.NATIVE_X86_64, allIndices, emptyList())
        }

        val socLower = socModel.lowercase()
        val isKnownAllBigSoc = socLower.contains("sm8750") ||
            socLower.contains("sm8850") ||
            socLower.contains("8 elite") ||
            socLower.contains("oryon") ||
            socLower.contains("mt6989") ||
            socLower.contains("mt6991") ||
            socLower.contains("mt6993") ||
            socLower.contains("dimensity 9300") ||
            socLower.contains("dimensity 9400") ||
            socLower.contains("dimensity 9500")

        val validFreqs = perCoreMaxFreqKhz.filter { it > 0L }
        if (isKnownAllBigSoc) {
            val allIndices = (0 until coreCount).toList()
            return Triple(HostCpuTopologyClass.ALL_BIG, allIndices, emptyList())
        }

        if (validFreqs.isNotEmpty()) {
            val maxFreq = validFreqs.maxOrNull() ?: 0L
            val minFreq = validFreqs.minOrNull() ?: 0L

            if (maxFreq in 1L..2_250_000L || coreCount <= 4) {
                val big = perCoreMaxFreqKhz.indices.filter { perCoreMaxFreqKhz[it] >= maxFreq * 0.85 }
                val little = perCoreMaxFreqKhz.indices.filter { it !in big }
                return Triple(
                    HostCpuTopologyClass.BUDGET_ENTRY,
                    big.ifEmpty { (0 until coreCount).toList() },
                    little
                )
            }

            if (minFreq >= 2_600_000L && maxFreq >= 3_200_000L) {
                val allIndices = (0 until coreCount).toList()
                return Triple(HostCpuTopologyClass.ALL_BIG, allIndices, emptyList())
            }

            val thresholdKhz = (minFreq + (maxFreq - minFreq) * 0.35).toLong()
            val bigIndices = perCoreMaxFreqKhz.indices.filter { perCoreMaxFreqKhz[it] > thresholdKhz }
            val littleIndices = perCoreMaxFreqKhz.indices.filter { perCoreMaxFreqKhz[it] <= thresholdKhz }
            if (bigIndices.isNotEmpty() && littleIndices.isNotEmpty()) {
                return Triple(HostCpuTopologyClass.BIG_LITTLE, bigIndices, littleIndices)
            }
        }

        val defaultBig = if (coreCount >= 8) (4 until coreCount).toList() else (0 until coreCount).toList()
        val defaultLittle = if (coreCount >= 8) (0 until 4).toList() else emptyList()
        return Triple(HostCpuTopologyClass.BIG_LITTLE, defaultBig, defaultLittle)
    }

    internal fun classifyGpuFamily(
        glRenderer: String,
        glVendor: String,
        socModel: String
    ): HostGpuFamily {
        val combined = "$glRenderer $glVendor $socModel".lowercase()
        val adreno8xxRegex = Regex("""\badreno\s*(?:\(tm\))?\s*(?:8\d\d|8xx)\b""")
        val adreno7xxRegex = Regex("""\badreno\s*(?:\(tm\))?\s*(?:7\d\d|7xx)\b""")
        val adreno8xxPlatformRegex = Regex("""\b(sm8750|sm8735|sm8850|qcs8750|sun|pakala)\b""")
        val adreno7xxPlatformRegex = Regex("""\b(sm8650|sm8635|sm8550|sm8450|sm8475|sm7550|sm7675|kalama|pineapple)\b""")
        val xclipsePlatformRegex = Regex("""\b(s5e9925|s5e9945|s5e9955|s5e8845|s5e8855|exynos\s*(?:2200|2400|2500|1480|1580))\b""")
        val powerVrPlatformRegex = Regex("""\b(mt6761|mt6762|mt6765|mt8168|sc9863a|laguna)\b""")
        val maliPlatformRegex = Regex("""\b(mt6768|mt6785|mt6789|mt8781|mt68\d\d|mt69\d\d|mt81\d\d|helio|dimensity|tensor|gs101|gs201|zuma|zumapro|t606|t610|t612|t616|t618|t620|t700|t760|t820|unisoc|kirin|exynos|s5e\d+)\b""")
        return when {
            adreno8xxRegex.containsMatchIn(combined) ||
                combined.contains("sm8750") ||
                combined.contains("qcs8750") ||
                combined.contains("8 elite") ||
                adreno8xxPlatformRegex.containsMatchIn(combined) -> HostGpuFamily.ADRENO_8XX

            adreno7xxRegex.containsMatchIn(combined) ||
                adreno7xxPlatformRegex.containsMatchIn(combined) -> HostGpuFamily.ADRENO_7XX

            combined.contains("adreno") -> HostGpuFamily.ADRENO_6XX

            combined.contains("xclipse") || xclipsePlatformRegex.containsMatchIn(combined) ->
                HostGpuFamily.SAMSUNG_XCLIPSE_RDNA

            combined.contains("powervr") || combined.contains("rogue") ||
                combined.contains("img ") || powerVrPlatformRegex.containsMatchIn(combined) ->
                HostGpuFamily.POWERVR

            combined.contains("immortalis") || combined.contains("mali") ||
                combined.contains("maleoon") || maliPlatformRegex.containsMatchIn(combined) ->
                HostGpuFamily.ARM_MALI_IMMORTALIS

            else -> HostGpuFamily.OTHER_SOFTWARE
        }
    }

    internal fun classifyRamTier(totalRamMb: Long): HostRamTier = when {
        totalRamMb >= HostRamTier.ULTRA_16GB_PLUS.minTotalRamMb -> HostRamTier.ULTRA_16GB_PLUS
        totalRamMb >= HostRamTier.FLAGSHIP_12GB.minTotalRamMb -> HostRamTier.FLAGSHIP_12GB
        totalRamMb >= HostRamTier.MID_8GB.minTotalRamMb -> HostRamTier.MID_8GB
        else -> HostRamTier.LOW_4_6GB
    }

    private fun readSocModel(): String {
        val sdkSoc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL?.takeIf { it.isNotBlank() && !it.equals(Build.UNKNOWN, ignoreCase = true) }
        } else null
        val boardPlatform = VulkanCapabilityProber.readSystemProperty("ro.board.platform")
        val propSoc = VulkanCapabilityProber.readSystemProperty("ro.soc.model")
        val parts = listOfNotNull(
            sdkSoc,
            propSoc,
            boardPlatform,
            Build.BOARD?.takeIf { it.isNotBlank() && !it.equals(Build.UNKNOWN, ignoreCase = true) },
            Build.HARDWARE?.takeIf { it.isNotBlank() && !it.equals(Build.UNKNOWN, ignoreCase = true) }
        ).distinct()
        return parts.joinToString(" ").ifBlank { "ARM64 SoC" }
    }

    private fun readPerCoreMaxFreqsKhz(coreCount: Int): List<Long> {
        return (0 until coreCount).map { coreIdx ->
            val maxFreqFile = File("/sys/devices/system/cpu/cpu$coreIdx/cpufreq/cpuinfo_max_freq")
            val scalingMaxFile = File("/sys/devices/system/cpu/cpu$coreIdx/cpufreq/scaling_max_freq")
            runCatching {
                when {
                    maxFreqFile.canRead() -> maxFreqFile.readText().trim().toLong()
                    scalingMaxFile.canRead() -> scalingMaxFile.readText().trim().toLong()
                    else -> 0L
                }
            }.getOrDefault(0L)
        }
    }

    private val eglProbeLock = Any()
    @Volatile
    private var eglProbeAttempted: Boolean = false
    @Volatile
    private var cachedEglRendererVendor: Pair<String, String>? = null

    private fun queryEglRendererAndVendor(socModel: String): Pair<String, String> {
        // Prefer kernel KGSL sysfs first so Qualcomm devices never touch process-wide EGL_DEFAULT_DISPLAY
        val kgslModel = runCatching {
            val f = File("/sys/class/kgsl/kgsl-3d0/gpu_model")
            if (f.exists() && f.canRead()) f.readText().trim().takeIf { it.isNotBlank() } else null
        }.getOrNull()
        if (!kgslModel.isNullOrBlank()) {
            return kgslModel to "Qualcomm"
        }

        val eglPair = synchronized(eglProbeLock) {
            if (eglProbeAttempted) return@synchronized cachedEglRendererVendor
            var found: Pair<String, String>? = null
            var display: android.opengl.EGLDisplay? = null
            var surface: android.opengl.EGLSurface? = null
            var ctx: android.opengl.EGLContext? = null
            try {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (display != null && display != EGL14.EGL_NO_DISPLAY) {
                    val version = IntArray(2)
                    if (EGL14.eglInitialize(display, version, 0, version, 1)) {
                        val configAttribs = intArrayOf(
                            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                            EGL14.EGL_NONE
                        )
                        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
                        val numConfigs = IntArray(1)
                        if (EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) &&
                            numConfigs[0] > 0 && configs[0] != null
                        ) {
                            val surfaceAttribs = intArrayOf(
                                EGL14.EGL_WIDTH, 1,
                                EGL14.EGL_HEIGHT, 1,
                                EGL14.EGL_NONE
                            )
                            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttribs, 0)
                            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                            ctx = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
                            if (surface != null && surface != EGL14.EGL_NO_SURFACE &&
                                ctx != null && ctx != EGL14.EGL_NO_CONTEXT &&
                                EGL14.eglMakeCurrent(display, surface, surface, ctx)
                            ) {
                                val renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
                                val vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty()
                                if (renderer.isNotBlank()) {
                                    found = renderer to vendor.ifBlank { "GPU Vendor" }
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                found = null
            } finally {
                // CRITICAL: NEVER call EGL14.eglTerminate(EGL_DEFAULT_DISPLAY); doing so destroys
                // Android HWUI's process-wide EGLDisplay and triggers native SIGABRT/SIGSEGV crashes.
                if (display != null && display != EGL14.EGL_NO_DISPLAY) {
                    runCatching {
                        EGL14.eglMakeCurrent(
                            display,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_CONTEXT
                        )
                    }
                    if (surface != null && surface != EGL14.EGL_NO_SURFACE) {
                        runCatching { EGL14.eglDestroySurface(display, surface) }
                    }
                    if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) {
                        runCatching { EGL14.eglDestroyContext(display, ctx) }
                    }
                }
                runCatching { EGL14.eglReleaseThread() }
                cachedEglRendererVendor = found
                eglProbeAttempted = true
            }
            found
        }
        if (eglPair != null) return eglPair

        val socLower = socModel.lowercase()
        return when {
            socLower.contains("sm8750") || socLower.contains("sm8850") || socLower.contains("8 elite") -> "Adreno (TM) 830" to "Qualcomm"
            socLower.contains("sm8650") || socLower.contains("sm8635") -> "Adreno (TM) 750" to "Qualcomm"
            socLower.contains("sm8550") -> "Adreno (TM) 740" to "Qualcomm"
            socLower.contains("sm8450") || socLower.contains("sm8475") -> "Adreno (TM) 730" to "Qualcomm"
            Regex("""\b(s5e9925|s5e9945|s5e9955|s5e8845|s5e8855|exynos\s*(?:2200|2400|2500|1480|1580))\b""").containsMatchIn(socLower) -> "Samsung Xclipse" to "Samsung"
            Regex("""\b(mt6761|mt6762|mt6765|mt8168|sc9863a|laguna)\b""").containsMatchIn(socLower) -> "PowerVR" to "Imagination"
            socLower.contains("tensor") -> "Mali-G715 Immortalis" to "ARM"
            socLower.contains("mt69") || socLower.contains("dimensity 9") -> "Immortalis-G720" to "ARM"
            socLower.contains("mt6768") || socLower.contains("mt6785") || socLower.contains("mt6789") || socLower.contains("mt8781") || socLower.contains("helio") -> "Mali-G57" to "ARM"
            socLower.contains("exynos") || socLower.contains("s5e") -> "Mali" to "ARM"
            else -> "Android Vulkan GPU ($socModel)" to (Build.HARDWARE ?: "Vendor")
        }
    }

    private fun readMemoryMb(context: Context): Pair<Long, Long> {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(2048L)
            val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(512L)
            totalMb to availMb
        }.getOrDefault(8192L to 4096L)
    }

    private fun probeVirtualizationTier(context: Context): HostVirtualizationTier {
        val kvmFile = File("/dev/kvm")
        if (kvmFile.exists() && kvmFile.canRead() && kvmFile.canWrite()) {
            return HostVirtualizationTier.TIER_1_NATIVE_KVM
        }
        val pm = context.packageManager
        val hasAvfFeature = pm.hasSystemFeature("android.software.virtualization_framework")
        val hasGunyah = File("/dev/gunyah").exists()
        if (hasAvfFeature || Build.VERSION.SDK_INT >= 34) {
            return if (kvmFile.exists()) {
                HostVirtualizationTier.TIER_2_NON_PROTECTED_AVF
            } else if (hasAvfFeature || hasGunyah) {
                HostVirtualizationTier.TIER_3_PROTECTED_AVF_ONLY
            } else {
                HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY
            }
        }
        return HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY
    }

    private fun queryDisplayRefreshCapabilities(context: Context): Pair<List<Int>, Boolean> {
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
            val display = dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
                ?: return@runCatching listOf(60) to false
            val rates = display.supportedModes
                .map { kotlin.math.round(it.refreshRate).toInt() }
                .distinct()
                .sorted()
                .ifEmpty { listOf(60) }
            val maxRate = rates.maxOrNull() ?: 60
            val minRate = rates.minOrNull() ?: 60
            val supportsLtpo = maxRate >= 120 && (rates.size >= 3 || minRate <= 48)
            rates to supportsLtpo
        }.getOrDefault(listOf(60) to false)
    }

    private fun queryAudioCapabilities(context: Context): Triple<Int, Int, Boolean> {
        return runCatching {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val sr = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
                ?.toIntOrNull() ?: 48000
            val fpb = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
                ?.toIntOrNull() ?: 192
            val hasLowLatency = context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY) ||
                fpb <= 192
            Triple(sr, fpb, hasLowLatency)
        }.getOrDefault(Triple(48000, 192, true))
    }
}
