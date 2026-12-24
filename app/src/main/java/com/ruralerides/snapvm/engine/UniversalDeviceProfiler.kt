package com.ruralerides.snapvm.engine

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Universal Android Hardware Abstraction & Capability Profiler for SnapVM Studio v2.0.
 *
 * Dynamically discovers CPU topology (E / P / Prime cores via sysfs `cpuinfo_max_freq`
 * and `cpu_capacity`), ARM64 hardware capabilities (`ssbs`, `atomics`, `aes`, `asimd`),
 * kernel sync primitives (`esync`/`fsync`/`ntsync`), page size (4KB vs 16KB),
 * GPU vendor routing (Adreno 6xx/7xx/8xx vs Mali/Immortalis/Xclipse/PowerVR/Intel),
 * RAM tiering (`<=6GB` / `8GB` / `12GB+`), and OEM Phantom Process Killer guidance.
 *
 * NEVER hardcodes CPU core indices (like `6,7`) or forces Adreno/Turnip on non-Adreno GPUs.
 */
object UniversalDeviceProfiler {

    enum class CpuCoreTier { EFFICIENCY, PERFORMANCE, PRIME }

    enum class GpuVendorFamily(val displayName: String, val supportsTurnip: Boolean) {
        ADRENO_6XX("Qualcomm Adreno 6xx", true),
        ADRENO_7XX("Qualcomm Adreno 7xx", true),
        ADRENO_8XX("Qualcomm Adreno 8xx", true),
        MALI_VALHALL_IMMORTALIS("ARM Mali / Immortalis", false),
        SAMSUNG_XCLIPSE("Samsung Xclipse (RDNA)", false),
        POWERVR("Imagination PowerVR", false),
        INTEL_ARC_HD("Intel Integrated GPU", false),
        GENERIC_UNKNOWN("Generic Android GPU", false)
    }

    enum class RecommendedGpuDriverPath(val label: String) {
        TURNIP_ZINK_DXVK("Turnip Vulkan + Zink / DXVK"),
        VORTEK_WRAPPER("Vortek / System Vulkan ICD"),
        NATIVE_VULKAN_ZINK("Native System Vulkan + Zink"),
        VIRGL_OPENGL("VirGL / OpenGL ES Bridge"),
        LLVMPIPE_SAFE("llvmpipe Software Rasterizer (Safe Mode)")
    }

    enum class RamTier(
        val label: String,
        val defaultWineRamMb: Int,
        val defaultQemuRamMb: Int,
        val maxRecommendedLocalAiGb: Int
    ) {
        LOW_6GB_OR_LESS("<= 6 GB RAM", 2048, 2048, 2),
        MID_8GB("8 GB RAM", 4096, 3072, 4),
        HIGH_12GB_PLUS("12 GB+ RAM", 6144, 6144, 8)
    }

    data class CpuCoreInfo(
        val index: Int,
        val maxFreqKhz: Long,
        val capacity: Int,
        val tier: CpuCoreTier
    )

    data class CpuClusterTopology(
        val totalCores: Int,
        val cores: List<CpuCoreInfo>,
        val efficiencyCores: List<Int>,
        val performanceCores: List<Int>,
        val primeCores: List<Int>
    ) {
        val performanceAndPrimeMask: String
            get() = (primeCores + performanceCores).distinct().sorted().joinToString(",")
                .ifBlank { (0 until totalCores.coerceAtLeast(1)).joinToString(",") }

        val efficiencyMask: String
            get() = efficiencyCores.sorted().joinToString(",")
                .ifBlank { (0 until (totalCores / 2).coerceAtLeast(1)).joinToString(",") }

        val allCoresMask: String
            get() = (0 until totalCores.coerceAtLeast(1)).joinToString(",")

        fun summary(): String =
            "${totalCores}c (Prime:${primeCores.size} Perf:${performanceCores.size} Eff:${efficiencyCores.size})"
    }

    data class KernelCapabilitySnapshot(
        val pageSizeBytes: Long,
        val is16KbPageDevice: Boolean,
        val hasArm64Ssbs: Boolean,
        val hasArm64Atomics: Boolean,
        val hasArm64Aes: Boolean,
        val supportsEsync: Boolean,
        val supportsFsync: Boolean,
        val supportsNtsync: Boolean,
        val abiList: List<String>,
        val cpuFeaturesLine: String,
        val hasArm64Fp16: Boolean = false,
        val hasArm64Dotprod: Boolean = false,
        val hasArm64I8mm: Boolean = false,
        val hasArm64Sve: Boolean = false,
        val hasArm64Sve2: Boolean = false,
        val hasArm64Bf16: Boolean = false,
        val hasArm64Bti: Boolean = false,
        val hasArm64Pac: Boolean = false,
        val hasArm64Crc32: Boolean = false,
        val hasArm64Pmull: Boolean = false,
        val hasArm64Sha2: Boolean = false,
        val hasArm64Lrcpc: Boolean = false,
        val hasArm64Jscvt: Boolean = false,
        val kernelRelease: String = ""
    ) {
        /**
         * Builds hardware-matched Box64 / FEXCore / FFmpeg CPU dynarec hints strictly from
         * the live `/proc/cpuinfo` feature flags reported by this device.
         */
        fun recommendedCpuDynarecEnv(): Map<String, String> = buildMap {
            val isArm64 = abiList.any { it.equals("arm64-v8a", ignoreCase = true) }
            if (isArm64) {
                put("BOX64_DYNAREC", "1")
                put("BOX64_DYNAREC_SAFEFLAGS", if (hasArm64Ssbs) "1" else "2")
                put("BOX64_DYNAREC_STRONGMEM", if (hasArm64Lrcpc) "1" else "2")
                put("BOX64_DYNAREC_FASTNAN", "1")
                put("BOX64_DYNAREC_FASTROUND", "1")
                put("BOX64_DYNAREC_BIGBLOCK", if (hasArm64Atomics && hasArm64Fp16) "2" else "1")
                put("BOX64_DYNAREC_BLEEDING_EDGE", "0")
                put("SNAPVM_CPU_VECTOR_TIER", when {
                    hasArm64Sve2 -> "SVE2"
                    hasArm64Sve -> "SVE"
                    hasArm64I8mm || hasArm64Dotprod -> "ARMv8.2-DotProd"
                    hasArm64Fp16 -> "ARMv8.2-FP16"
                    else -> "ARMv8-NEON"
                })
                if (hasArm64Aes && hasArm64Pmull && hasArm64Sha2) {
                    put("SNAPVM_CPU_CRYPTO_HW", "1")
                }
            } else if (abiList.any { it.equals("x86_64", ignoreCase = true) }) {
                put("SNAPVM_CPU_VECTOR_TIER", "x86_64-native")
            } else {
                put("SNAPVM_CPU_VECTOR_TIER", "ARMv7-lite")
            }
        }
    }

    data class OemPhantomKillerGuide(
        val manufacturer: String,
        val riskLevel: String,
        val title: String,
        val steps: List<String>,
        val adbCommandHint: String
    )

    data class UniversalDeviceProfile(
        val manufacturer: String,
        val model: String,
        val sdkInt: Int,
        val totalRamMb: Long,
        val ramTier: RamTier,
        val cpuTopology: CpuClusterTopology,
        val kernel: KernelCapabilitySnapshot,
        val gpuRendererRaw: String,
        val gpuVendorRaw: String,
        val gpuVendorFamily: GpuVendorFamily,
        val recommendedGpuPath: RecommendedGpuDriverPath,
        val allowTurnipSsboEmulation: Boolean,
        val oemGuide: OemPhantomKillerGuide
    ) {
        fun shortBadge(): String =
            "${gpuVendorFamily.displayName} • ${cpuTopology.summary()} • ${ramTier.label} • ${kernel.pageSizeBytes / 1024}KB"
    }

    suspend fun probeDevice(context: Context): UniversalDeviceProfile = withContext(Dispatchers.IO) {
        val topology = probeCpuTopology()
        val kernel = probeKernelCapabilities()
        val (gpuVendor, gpuRenderer) = probeGlStringsSafely()
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
        val vendorFamily = classifyGpuVendorFamily(gpuVendor, gpuRenderer, Build.HARDWARE, socModel)
        val totalRamMb = readTotalRamMb(context)
        val ramTier = classifyRamTier(totalRamMb)
        val recommendedPath = selectRecommendedGpuPath(vendorFamily, kernel.is16KbPageDevice)
        val manufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "Android" }
        val model = Build.MODEL.orEmpty().ifBlank { "Device" }

        UniversalDeviceProfile(
            manufacturer = manufacturer,
            model = model,
            sdkInt = Build.VERSION.SDK_INT,
            totalRamMb = totalRamMb,
            ramTier = ramTier,
            cpuTopology = topology,
            kernel = kernel,
            gpuRendererRaw = gpuRenderer,
            gpuVendorRaw = gpuVendor,
            gpuVendorFamily = vendorFamily,
            recommendedGpuPath = recommendedPath,
            allowTurnipSsboEmulation = vendorFamily.supportsTurnip,
            oemGuide = buildOemPhantomKillerGuide(manufacturer, Build.VERSION.SDK_INT)
        )
    }

    /**
     * Pure deterministic clustering helper (also directly unit-testable without sysfs).
     */
    fun clusterCpuFrequencies(
        maxFreqKhzByCore: Map<Int, Long>,
        capacityByCore: Map<Int, Int> = emptyMap()
    ): CpuClusterTopology {
        if (maxFreqKhzByCore.isEmpty()) {
            val fallback = listOf(CpuCoreInfo(0, 2_000_000L, 1024, CpuCoreTier.PERFORMANCE))
            return CpuClusterTopology(1, fallback, emptyList(), listOf(0), emptyList())
        }
        val sortedCores = maxFreqKhzByCore.keys.sorted()
        val distinctFreqs = maxFreqKhzByCore.values.filter { it > 0L }.distinct().sorted()

        val infos = sortedCores.map { idx ->
            val freq = maxFreqKhzByCore[idx] ?: 0L
            val cap = capacityByCore[idx] ?: 512
            val tier = when {
                distinctFreqs.size >= 3 -> {
                    val highest = distinctFreqs.last()
                    val lowest = distinctFreqs.first()
                    when {
                        freq >= highest -> CpuCoreTier.PRIME
                        freq <= lowest -> CpuCoreTier.EFFICIENCY
                        else -> CpuCoreTier.PERFORMANCE
                    }
                }
                distinctFreqs.size == 2 -> {
                    val highest = distinctFreqs.last()
                    val lowest = distinctFreqs.first()
                    val highCount = maxFreqKhzByCore.values.count { it >= highest }
                    val lowHasLittleCap = capacityByCore.isNotEmpty() &&
                        sortedCores.any { c -> (maxFreqKhzByCore[c] ?: 0L) <= lowest && (capacityByCore[c] ?: 1024) < 512 }
                    val isAllBigPrimePerf = !lowHasLittleCap && (
                        (lowest >= WineSyncAndTopologyEngine.EFFICIENCY_CLUSTER_MAX_KHZ) ||
                        (highCount <= 2 && highest >= 3_000_000L && lowest >= 2_000_000L)
                    )
                    if (isAllBigPrimePerf) {
                        if (freq >= highest) CpuCoreTier.PRIME else CpuCoreTier.PERFORMANCE
                    } else {
                        if (freq >= highest) CpuCoreTier.PERFORMANCE else CpuCoreTier.EFFICIENCY
                    }
                }
                else -> {
                    if (cap >= 900) CpuCoreTier.PRIME
                    else if (cap <= 450 && capacityByCore.isNotEmpty()) CpuCoreTier.EFFICIENCY
                    else CpuCoreTier.PERFORMANCE
                }
            }
            CpuCoreInfo(index = idx, maxFreqKhz = freq, capacity = cap, tier = tier)
        }

        return CpuClusterTopology(
            totalCores = infos.size,
            cores = infos,
            efficiencyCores = infos.filter { it.tier == CpuCoreTier.EFFICIENCY }.map { it.index },
            performanceCores = infos.filter { it.tier == CpuCoreTier.PERFORMANCE }.map { it.index },
            primeCores = infos.filter { it.tier == CpuCoreTier.PRIME }.map { it.index }
        )
    }

    fun probeCpuTopology(sysCpuRoot: File = File("/sys/devices/system/cpu")): CpuClusterTopology {
        val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val freqs = linkedMapOf<Int, Long>()
        val caps = linkedMapOf<Int, Int>()
        for (i in 0 until coreCount) {
            val freqFile = File(sysCpuRoot, "cpu$i/cpufreq/cpuinfo_max_freq")
            val freq = runCatching { freqFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()
                ?: runCatching {
                    File(sysCpuRoot, "cpu$i/cpufreq/scaling_max_freq").takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                }.getOrNull()
                ?: 2_000_000L
            val cap = runCatching {
                File(sysCpuRoot, "cpu$i/cpu_capacity").takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
            }.getOrNull()
            freqs[i] = freq
            if (cap != null) caps[i] = cap
        }
        return clusterCpuFrequencies(freqs, caps)
    }

    fun probeKernelCapabilities(
        procCpuInfo: File = File("/proc/cpuinfo"),
        devNtsync: File = File("/dev/ntsync")
    ): KernelCapabilitySnapshot {
        val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }
            .getOrDefault(4096L)
            .coerceAtLeast(4096L)
        val cpuInfoText = runCatching {
            if (procCpuInfo.isFile && procCpuInfo.canRead()) procCpuInfo.readText() else ""
        }.getOrDefault("")
        val featuresLine = cpuInfoText.lineSequence()
            .firstOrNull { it.startsWith("Features", ignoreCase = true) || it.startsWith("flags", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
            .orEmpty()
        val featureTokens = featuresLine.lowercase(Locale.ROOT).split(Regex("\\s+")).toSet()
        val hasSsbs = "ssbs" in featureTokens
        val hasAtomics = "atomics" in featureTokens || "lse" in featureTokens
        val hasAes = "aes" in featureTokens
        val hasFp16 = "fphp" in featureTokens || "asimdhp" in featureTokens || "fp16" in featureTokens
        val hasDotprod = "asimddp" in featureTokens || "dotprod" in featureTokens
        val hasI8mm = "i8mm" in featureTokens
        val hasSve = "sve" in featureTokens
        val hasSve2 = "sve2" in featureTokens
        val hasBf16 = "bf16" in featureTokens || "ebf16" in featureTokens
        val hasBti = "bti" in featureTokens
        val hasPac = "paca" in featureTokens || "pacg" in featureTokens
        val hasCrc32 = "crc32" in featureTokens
        val hasPmull = "pmull" in featureTokens
        val hasSha2 = "sha2" in featureTokens || "sha256" in featureTokens
        val hasLrcpc = "lrcpc" in featureTokens || "ilrcpc" in featureTokens
        val hasJscvt = "jscvt" in featureTokens

        // Check kernel release for futex2/fsync support (>= 5.16) and /dev/ntsync availability
        val kernelVer = runCatching { Os.uname().release }.getOrDefault("")
        val (kMajor, kMinor) = parseKernelMajorMinor(kernelVer)
        val supportsNtsync = devNtsync.exists() && devNtsync.canRead()
        val supportsFsync = (kMajor > 5) || (kMajor == 5 && kMinor >= 16)
        // Android typically limits RLIMIT_NOFILE unless raised, so report esync conservatively
        val supportsEsync = File("/proc/self/limits").let { f ->
            runCatching {
                if (!f.isFile) false
                else {
                    val line = f.readLines().firstOrNull { it.startsWith("Max open files") } ?: ""
                    val nums = Regex("\\d+").findAll(line).mapNotNull { it.value.toLongOrNull() }.toList()
                    (nums.firstOrNull() ?: 0L) >= 65536L
                }
            }.getOrDefault(false)
        }

        val abis = runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())
        return KernelCapabilitySnapshot(
            pageSizeBytes = pageSize,
            is16KbPageDevice = pageSize >= 16384L,
            hasArm64Ssbs = hasSsbs,
            hasArm64Atomics = hasAtomics,
            hasArm64Aes = hasAes,
            supportsEsync = supportsEsync,
            supportsFsync = supportsFsync,
            supportsNtsync = supportsNtsync,
            abiList = abis,
            cpuFeaturesLine = featuresLine,
            hasArm64Fp16 = hasFp16,
            hasArm64Dotprod = hasDotprod,
            hasArm64I8mm = hasI8mm,
            hasArm64Sve = hasSve,
            hasArm64Sve2 = hasSve2,
            hasArm64Bf16 = hasBf16,
            hasArm64Bti = hasBti,
            hasArm64Pac = hasPac,
            hasArm64Crc32 = hasCrc32,
            hasArm64Pmull = hasPmull,
            hasArm64Sha2 = hasSha2,
            hasArm64Lrcpc = hasLrcpc,
            hasArm64Jscvt = hasJscvt,
            kernelRelease = kernelVer
        )
    }

    fun parseKernelMajorMinor(release: String): Pair<Int, Int> {
        val m = Regex("""(\d+)\.(\d+)""").find(release) ?: return 0 to 0
        return (m.groupValues[1].toIntOrNull() ?: 0) to (m.groupValues[2].toIntOrNull() ?: 0)
    }

    fun classifyGpuVendorFamily(
        vendor: String,
        renderer: String,
        hardware: String = "",
        socModel: String = ""
    ): GpuVendorFamily {
        val combined = "$vendor $renderer $hardware $socModel".lowercase(Locale.ROOT)
        return when {
            combined.contains("adreno") -> {
                when {
                    Regex("""adreno[^0-9]*8\d\d""").containsMatchIn(combined) ||
                        combined.contains("8 elite") || combined.contains("sm8750") ||
                        combined.contains("sm8735") || combined.contains("sm8850") -> GpuVendorFamily.ADRENO_8XX
                    Regex("""adreno[^0-9]*7\d\d""").containsMatchIn(combined) ||
                        combined.contains("sm8450") || combined.contains("sm8475") ||
                        combined.contains("sm8550") || combined.contains("sm8650") ||
                        combined.contains("sm8635") || combined.contains("sm7550") ||
                        combined.contains("sm7675") -> GpuVendorFamily.ADRENO_7XX
                    else -> GpuVendorFamily.ADRENO_6XX
                }
            }
            combined.contains("xclipse") || combined.contains("rdna") ||
                Regex("""\b(s5e9925|s5e9945|s5e9955|s5e8845|s5e8855|exynos\s*(?:2200|2400|2500|1480|1580))\b""").containsMatchIn(combined) ->
                GpuVendorFamily.SAMSUNG_XCLIPSE
            combined.contains("powervr") || combined.contains("imagination") ||
                combined.contains("rogue") || combined.contains("bxm-") ||
                combined.contains("dxt-") ||
                Regex("""\b(ge83\d\d|mt6761|mt6762|mt6765|mt8168|sc9863a|laguna)\b""").containsMatchIn(combined) ->
                GpuVendorFamily.POWERVR
            combined.contains("immortalis") || combined.contains("mali") ||
                combined.contains("valhall") || combined.contains("panfrost") ||
                combined.contains("maleoon") ||
                Regex("""\b(mt6768|mt6785|mt6789|mt8781|mt68\d\d|mt69\d\d|mt81\d\d|dimensity|gs101|gs201|zuma|zumapro|t606|t610|t612|t616|t618|t620|t700|t760|t820)\b""").containsMatchIn(combined) ->
                GpuVendorFamily.MALI_VALHALL_IMMORTALIS
            combined.contains("intel") || combined.contains("iris") ||
                combined.contains("amd radeon") || combined.contains("radeon") ->
                GpuVendorFamily.INTEL_ARC_HD
            else -> GpuVendorFamily.GENERIC_UNKNOWN
        }
    }

    fun selectRecommendedGpuPath(
        vendorFamily: GpuVendorFamily,
        is16KbPageDevice: Boolean
    ): RecommendedGpuDriverPath {
        return when (vendorFamily) {
            GpuVendorFamily.ADRENO_6XX,
            GpuVendorFamily.ADRENO_7XX -> RecommendedGpuDriverPath.TURNIP_ZINK_DXVK
            GpuVendorFamily.ADRENO_8XX -> {
                // Adreno 8xx supports newer Turnip builds or Vortek/System Vulkan fallback cleanly
                if (is16KbPageDevice) RecommendedGpuDriverPath.TURNIP_ZINK_DXVK
                else RecommendedGpuDriverPath.TURNIP_ZINK_DXVK
            }
            GpuVendorFamily.SAMSUNG_XCLIPSE,
            GpuVendorFamily.MALI_VALHALL_IMMORTALIS -> RecommendedGpuDriverPath.NATIVE_VULKAN_ZINK
            GpuVendorFamily.POWERVR,
            GpuVendorFamily.INTEL_ARC_HD -> RecommendedGpuDriverPath.VIRGL_OPENGL
            GpuVendorFamily.GENERIC_UNKNOWN -> RecommendedGpuDriverPath.LLVMPIPE_SAFE
        }
    }

    fun classifyRamTier(totalRamMb: Long): RamTier = when {
        totalRamMb >= 10_500L -> RamTier.HIGH_12GB_PLUS
        totalRamMb >= 7_000L -> RamTier.MID_8GB
        else -> RamTier.LOW_6GB_OR_LESS
    }

    fun buildOemPhantomKillerGuide(manufacturer: String, sdkInt: Int): OemPhantomKillerGuide {
        val m = manufacturer.lowercase(Locale.ROOT)
        val adbHint = "adb shell \"/system/bin/device_config set_sync_disabled_for_tests persistent; " +
            "/system/bin/device_config put activity_manager max_phantom_processes 2147483647\""
        return when {
            m.contains("samsung") -> OemPhantomKillerGuide(
                manufacturer = "Samsung",
                riskLevel = "Medium",
                title = "Samsung One UI — Disable Child Process Restrictions",
                steps = listOf(
                    "Open Settings -> Developer Options -> Enable 'Disable child process restrictions' (Android 14+).",
                    "Open Settings -> Apps -> SnapVM Studio -> Battery -> Select 'Unrestricted'.",
                    "In Device Care -> Battery -> Background usage limits -> Add SnapVM Studio to 'Never auto sleeping apps'."
                ),
                adbCommandHint = adbHint
            )
            m.contains("google") -> OemPhantomKillerGuide(
                manufacturer = "Google Pixel",
                riskLevel = "Low",
                title = "Pixel / AOSP — Disable Child Process Restrictions",
                steps = listOf(
                    "Open Settings -> System -> Developer Options -> Enable 'Disable child process restrictions'.",
                    "Open Settings -> Apps -> SnapVM Studio -> App battery usage -> Allow background usage -> 'Unrestricted'."
                ),
                adbCommandHint = adbHint
            )
            m.contains("oneplus") || m.contains("oppo") || m.contains("realme") -> OemPhantomKillerGuide(
                manufacturer = "OnePlus / OPPO / Realme",
                riskLevel = "High",
                title = "OxygenOS / ColorOS — Prevent Background Container Kills",
                steps = listOf(
                    "Settings -> Developer Options -> Enable 'Disable child process restrictions'.",
                    "App Info -> Battery Usage -> Enable 'Allow background activity' and 'Allow auto-launch'.",
                    "Lock SnapVM Studio in Recents (tap 3 dots -> Lock) to prevent aggressive memory sweeps."
                ),
                adbCommandHint = adbHint
            )
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemPhantomKillerGuide(
                manufacturer = "Xiaomi / Redmi / POCO",
                riskLevel = "High",
                title = "HyperOS / MIUI — Disable Phantom Killer & Battery Saver",
                steps = listOf(
                    "Settings -> Developer Options -> Enable 'Disable child process restrictions'.",
                    "App Info -> Battery Saver -> Set to 'No restrictions' and enable 'Autostart'.",
                    "In Security App -> Boost Speed -> Lock SnapVM Studio in memory."
                ),
                adbCommandHint = adbHint
            )
            m.contains("onn") || m.contains("walmart") || m.contains("lenovo") || m.contains("tcl") || m.contains("amazon") -> OemPhantomKillerGuide(
                manufacturer = manufacturer,
                riskLevel = "Medium",
                title = "$manufacturer Tablet / Android — Keep Linux & Audio Alive",
                steps = listOf(
                    "Open Settings -> System -> Developer Options -> Enable 'Disable child process restrictions' (Android 14+).",
                    "Open Settings -> Apps -> SnapVM Studio -> App battery usage -> Select 'Unrestricted'.",
                    "If present, disable DuraSpeed (MediaTek tablets) or add SnapVM Studio to DuraSpeed allow-list so background sessions are never paused."
                ),
                adbCommandHint = adbHint
            )
            m.contains("honor") || m.contains("huawei") -> OemPhantomKillerGuide(
                manufacturer = manufacturer,
                riskLevel = "High",
                title = "MagicOS / EMUI — Manual Launch & Battery Override",
                steps = listOf(
                    "Open Settings -> Battery -> App launch -> SnapVM Studio -> Toggle OFF automatic management and enable Auto-launch, Secondary launch, and Run in background.",
                    "Open Settings -> Developer Options -> Enable 'Disable child process restrictions' (Android 14+)."
                ),
                adbCommandHint = adbHint
            )
            m.contains("vivo") || m.contains("iqoo") -> OemPhantomKillerGuide(
                manufacturer = manufacturer,
                riskLevel = "High",
                title = "FuntouchOS / OriginOS — High Background Power Usage",
                steps = listOf(
                    "Settings -> Apps -> SnapVM Studio -> Battery -> Select 'Unrestricted' / 'High background power consumption'.",
                    "Settings -> System -> Developer Options -> Enable 'Disable child process restrictions'."
                ),
                adbCommandHint = adbHint
            )
            m.contains("nothing") || m.contains("motorola") || m.contains("asus") || m.contains("sony") || m.contains("nokia") || m.contains("zte") -> OemPhantomKillerGuide(
                manufacturer = manufacturer,
                riskLevel = "Low",
                title = "$manufacturer — Unrestricted Background Execution",
                steps = listOf(
                    "Settings -> Developer Options -> Enable 'Disable child process restrictions' (Android ${sdkInt.coerceAtLeast(31)}+).",
                    "App Info -> Battery -> Set to 'Unrestricted'."
                ),
                adbCommandHint = adbHint
            )
            else -> OemPhantomKillerGuide(
                manufacturer = manufacturer.ifBlank { "Android" },
                riskLevel = "Medium",
                title = "Universal Android — Child Process & Battery Guidance",
                steps = listOf(
                    "Enable Developer Options -> Toggle ON 'Disable child process restrictions' (Android 14+).",
                    "Set SnapVM Studio battery optimization to 'Unrestricted' so Wine/QEMU/SnapLinux child processes stay alive.",
                    "On Android 12–13 without the Developer toggle, run the ADB command once from a PC or Wireless ADB."
                ),
                adbCommandHint = adbHint
            )
        }
    }

    private fun readTotalRamMb(context: Context): Long {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            if (mi.totalMem > 0L) mi.totalMem / (1024L * 1024L) else 8192L
        }.getOrDefault(8192L)
    }

    private val eglProbeLock = Any()

    @Volatile
    private var eglProbeAttempted: Boolean = false

    @Volatile
    private var cachedGlStrings: Pair<String, String>? = null

    internal fun probeGlStringsSafely(): Pair<String, String> {
        cachedGlStrings?.let { return it }
        val kgslModel = runCatching {
            val f = File("/sys/class/kgsl/kgsl-3d0/gpu_model")
            if (f.exists() && f.canRead()) f.readText().trim().takeIf { it.isNotBlank() } else null
        }.getOrNull()
        if (!kgslModel.isNullOrBlank()) {
            val resolved = "Qualcomm" to kgslModel
            cachedGlStrings = resolved
            eglProbeAttempted = true
            return resolved
        }
        if (eglProbeAttempted) return cachedGlStrings ?: ("Unknown" to "Unknown")

        return synchronized(eglProbeLock) {
            cachedGlStrings?.let { return@synchronized it }
            if (eglProbeAttempted) return@synchronized ("Unknown" to "Unknown")
            var vendor = "Unknown"
            var renderer = "Unknown"
            var dpy: android.opengl.EGLDisplay? = null
            var ctx: android.opengl.EGLContext? = null
            var surf: android.opengl.EGLSurface? = null
            try {
                dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (dpy != null && dpy != EGL14.EGL_NO_DISPLAY) {
                    val version = IntArray(2)
                    if (EGL14.eglInitialize(dpy, version, 0, version, 1)) {
                        val attribs = intArrayOf(
                            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                            EGL14.EGL_NONE
                        )
                        val configs = arrayOfNulls<EGLConfig>(1)
                        val numConfig = IntArray(1)
                        if (EGL14.eglChooseConfig(dpy, attribs, 0, configs, 0, 1, numConfig, 0) &&
                            numConfig[0] > 0 && configs[0] != null
                        ) {
                            val cfg = configs[0]!!
                            ctx = EGL14.eglCreateContext(
                                dpy, cfg, EGL14.EGL_NO_CONTEXT,
                                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
                            )
                            surf = EGL14.eglCreatePbufferSurface(
                                dpy, cfg,
                                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
                            )
                            if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT &&
                                surf != null && surf != EGL14.EGL_NO_SURFACE &&
                                EGL14.eglMakeCurrent(dpy, surf, surf, ctx)
                            ) {
                                vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty().ifBlank { "Unknown" }
                                renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty().ifBlank { "Unknown" }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                vendor = "Unknown"
                renderer = "Unknown"
            } finally {
                // CRITICAL: NEVER call EGL14.eglTerminate(EGL_DEFAULT_DISPLAY); it corrupts Android HWUI.
                if (dpy != null && dpy != EGL14.EGL_NO_DISPLAY) {
                    runCatching {
                        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    }
                    if (surf != null && surf != EGL14.EGL_NO_SURFACE) {
                        runCatching { EGL14.eglDestroySurface(dpy, surf) }
                    }
                    if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) {
                        runCatching { EGL14.eglDestroyContext(dpy, ctx) }
                    }
                }
                runCatching { EGL14.eglReleaseThread() }
                val result = vendor to renderer
                if (result.first != "Unknown" || result.second != "Unknown") {
                    cachedGlStrings = result
                }
                eglProbeAttempted = true
            }
            cachedGlStrings ?: (vendor to renderer)
        }
    }
}
