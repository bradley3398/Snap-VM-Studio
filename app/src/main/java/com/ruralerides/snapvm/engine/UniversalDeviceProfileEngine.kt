package com.ruralerides.snapvm.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.util.Locale

/**
 * SnapVM Studio v79 — Universal Android Device Profile Engine.
 *
 * Adapts SnapVM Linux, SnapVM Compatibility Layer (Wine/Proton), and QEMU 11.2.0
 * automatically across Android 9.0 Pie (API 28) up through Android 16/17 (API 36/37+),
 * while keeping a defensive compatibility floor down to `minSdk = 24`:
 *   • Budget 3–4 GB RAM phones & tablets (`LITE` tier)
 *   • Mid-range 6–8 GB RAM devices (`STANDARD` tier)
 *   • 12–16+ GB RAM flagships (`ULTRA` tier)
 *   • Multi-ABI hosts: `arm64-v8a`, `x86_64`, and graceful `armeabi-v7a` capability gating
 *   • Universal GPU routing across Adreno, Mali/Immortalis, Samsung Xclipse (RDNA),
 *     PowerVR, and Intel/AMD GPUs without Adreno-only assumptions.
 */
object UniversalDeviceProfileEngine {

    const val PRIMARY_MIN_ANDROID_API = 28
    const val LEGACY_FLOOR_API = 24
    const val LATEST_TARGETED_OS_API = 37
    const val SUPPORTED_ANDROID_RANGE_LABEL = "Android 9.0 (API 28) – Android 16/17 (API 36–37+)"

    enum class AndroidOsGeneration(
        val id: String,
        val label: String,
        val shortBadge: String,
        val minApi: Int,
        val maxApi: Int,
        val capabilitiesSummary: String
    ) {
        LEGACY_PRE_PIE(
            id = "legacy_pre_pie",
            label = "Android 7.0–8.1 (Compatibility Floor)",
            shortBadge = "API 24–27",
            minApi = 24,
            maxApi = 27,
            capabilitiesSummary = "Legacy compatibility floor — ashmem IPC, SAF storage, sustained performance."
        ),
        ANDROID_9_PIE(
            id = "android_9_pie",
            label = "Android 9.0 Pie",
            shortBadge = "Android 9 (API 28)",
            minApi = 28,
            maxApi = 28,
            capabilitiesSummary = "DisplayCutout short-edges, ashmem IPC fallback, Legacy Bluetooth & SAF."
        ),
        ANDROID_10_11(
            id = "android_10_11",
            label = "Android 10–11",
            shortBadge = "Android 10–11",
            minApi = 29,
            maxApi = 30,
            capabilitiesSummary = "memfd IPC, Thermal Status & Headroom, WindowMetrics, Surface.setFrameRate."
        ),
        ANDROID_12_13(
            id = "android_12_13",
            label = "Android 12–13",
            shortBadge = "Android 12–13",
            minApi = 31,
            maxApi = 33,
            capabilitiesSummary = "ADPF PerformanceHint, VibratorManager haptics, GameManager, AGSL shaders, granular BT/Notif."
        ),
        ANDROID_14_15(
            id = "android_14_15",
            label = "Android 14–15",
            shortBadge = "Android 14–15",
            minApi = 34,
            maxApi = 35,
            capabilitiesSummary = "FGS SpecialUse, AVF/pKVM Tier 0, 16 KB page alignment, ARR frame pacing."
        ),
        ANDROID_16_17_LATEST(
            id = "android_16_17",
            label = "Android 16–17 (Latest)",
            shortBadge = "Android 16–17+",
            minApi = 36,
            maxApi = 99,
            capabilitiesSummary = "Live Updates ProgressStyle, AVF Ferrochrome terminal, Adaptive Desktop Mode."
        )
    }

    fun classifyAndroidOsGeneration(apiLevel: Int): AndroidOsGeneration = when {
        apiLevel >= 36 -> AndroidOsGeneration.ANDROID_16_17_LATEST
        apiLevel >= 34 -> AndroidOsGeneration.ANDROID_14_15
        apiLevel >= 31 -> AndroidOsGeneration.ANDROID_12_13
        apiLevel >= 29 -> AndroidOsGeneration.ANDROID_10_11
        apiLevel >= 28 -> AndroidOsGeneration.ANDROID_9_PIE
        else -> AndroidOsGeneration.LEGACY_PRE_PIE
    }

    enum class DevicePerformanceTier(
        val id: String,
        val displayName: String,
        val tbSizeMb: Int,
        val shaderCacheMb: Int,
        val recommendedDesktop: String,
        val translatorPreset: String,
        val singleEngineFocusEnforced: Boolean,
        val externalDisplayPresets: List<String>
    ) {
        LITE(
            id = "lite",
            displayName = "Lite (3–4 GB / Budget)",
            tbSizeMb = 128,
            shaderCacheMb = 64,
            recommendedDesktop = "LXQt",
            translatorPreset = "Conservative / Memory-Safe",
            singleEngineFocusEnforced = true,
            externalDisplayPresets = listOf("1280×720 (16:9)")
        ),
        STANDARD(
            id = "standard",
            displayName = "Standard (6–8 GB / Mid-Range)",
            tbSizeMb = 256,
            shaderCacheMb = 192,
            recommendedDesktop = "XFCE4",
            translatorPreset = "Balanced (Box64 / FEXCore)",
            singleEngineFocusEnforced = true,
            externalDisplayPresets = listOf("1280×720 (16:9)", "1920×1080 (16:9)")
        ),
        ULTRA(
            id = "ultra",
            displayName = "Ultra (12+ GB / Flagship)",
            tbSizeMb = 512,
            shaderCacheMb = 512,
            recommendedDesktop = "XFCE4",
            translatorPreset = "Turbo (Box64 Dynarec / FEXCore Multi-Thread)",
            singleEngineFocusEnforced = false,
            externalDisplayPresets = listOf(
                "1920×1080 (16:9)",
                "2560×1440 (16:9)",
                "3440×1440 (21:9 Ultrawide)"
            )
        )
    }

    enum class AbiRuntimeRoute(
        val abi: String,
        val packId: String,
        val isFull64BitSupported: Boolean,
        val summary: String
    ) {
        ARM64_V8A(
            abi = "arm64-v8a",
            packId = "snapvm-runtime-arm64-v8a",
            isFull64BitSupported = true,
            summary = "Full 64-bit ARM64 runtime: QEMU 11.2.0, SnapVM Linux, and ARM64EC Wine/Proton."
        ),
        X86_64(
            abi = "x86_64",
            packId = "snapvm-runtime-x86_64",
            isFull64BitSupported = true,
            summary = "Native 64-bit x86_64 runtime (Chromebooks / emulators): fast x86_64 QEMU 11.2.0 & native Linux guests."
        ),
        ARMEABI_V7A_LIMITED(
            abi = "armeabi-v7a",
            packId = "snapvm-runtime-armv7-lite",
            isFull64BitSupported = false,
            summary = "32-bit-only ARM device detected. Modern 64-bit Wine/Proton ARM64EC and 64-bit QEMU require an arm64-v8a host; lightweight diagnostics, remote VNC/RDP viewing, and legacy compatibility guidance remain active."
        ),
        UNSUPPORTED(
            abi = "unknown",
            packId = "snapvm-runtime-generic",
            isFull64BitSupported = false,
            summary = "Unrecognized CPU ABI. Safe fallback mode enabled."
        )
    }

    enum class UniversalGpuRoute(
        val id: String,
        val label: String,
        val usesTurnip: Boolean,
        val probesAdrenoKgsl: Boolean,
        val reason: String
    ) {
        ADRENO_TURNIP_ZINK(
            id = "turnip_zink",
            label = "Turnip Vulkan ICD + Zink (snap-gpu-run)",
            usesTurnip = true,
            probesAdrenoKgsl = true,
            reason = "Adreno GPU with readable /dev/kgsl-3d0 confirmed."
        ),
        NATIVE_VULKAN(
            id = "native_vulkan",
            label = "Native System Vulkan (Bionic ICD)",
            usesTurnip = false,
            probesAdrenoKgsl = false,
            reason = "Non-Adreno GPU routed safely through system Vulkan without probing KGSL."
        ),
        VIRGL_SOCKET(
            id = "virgl_verified",
            label = "VirGL / OpenGL ES Bridge (Verified Socket)",
            usesTurnip = false,
            probesAdrenoKgsl = false,
            reason = "Active VirGL server socket verified for safe hardware-accelerated GL."
        ),
        LLVMPIPE_SOFTWARE(
            id = "llvmpipe_sw",
            label = "LLVMpipe Software Rasterizer (Safe Fallback)",
            usesTurnip = false,
            probesAdrenoKgsl = false,
            reason = "Safe software rendering fallback (zero Adreno probe, crash-proof)."
        )
    }

    data class GpuRoutingDecision(
        val vendorFamily: UniversalDeviceProfiler.GpuVendorFamily,
        val route: UniversalGpuRoute,
        val environmentOverrides: Map<String, String>,
        val detailMessage: String
    )

    data class UniversalDeviceReport(
        val abiRoute: AbiRuntimeRoute,
        val supportedAbis: List<String>,
        val apiLevel: Int,
        val totalRamMb: Long,
        val availableRamMb: Long,
        val tier: DevicePerformanceTier,
        val recommendedQemuRamMb: Int,
        val recommendedVcpus: Int,
        val recommendedTbSizeMb: Int,
        val gpuDecision: GpuRoutingDecision,
        val avfTier0Available: Boolean,
        val downloadPackId: String,
        val hardwareSummaryLine: String,
        val capabilityBanner: String,
        val androidGeneration: AndroidOsGeneration = classifyAndroidOsGeneration(apiLevel)
    ) {
        fun toDiagnosticLogLine(): String = buildString {
            append("[SNAPVM-DEVICE] tier=${tier.name}")
            append(" abi=${abiRoute.abi}")
            append(" pack=$downloadPackId")
            append(" api=$apiLevel")
            append(" osBand=${androidGeneration.id}")
            append(" ram=${totalRamMb}MB(free=${availableRamMb}MB)")
            append(" qemuCap=${recommendedQemuRamMb}MB")
            append(" vcpus=$recommendedVcpus")
            append(" tb=${recommendedTbSizeMb}MB")
            append(" gpu=${gpuDecision.vendorFamily.name}->${gpuDecision.route.id}")
            append(" avf=$avfTier0Available")
            append(" desktop=${tier.recommendedDesktop}")
        }
    }

    /**
     * Pure, deterministic evaluator used both at runtime and in JVM unit tests.
     */
    fun evaluate(
        supportedAbis: List<String>,
        apiLevel: Int,
        totalRamMb: Long,
        availableRamMb: Long = (totalRamMb * 0.55).toLong(),
        gpuRendererRaw: String = "",
        gpuVendorRaw: String = "",
        kgslReadable: Boolean = false,
        virglSocketActive: Boolean = false,
        systemVulkanAvailable: Boolean = true,
        cpuTopology: UniversalDeviceProfiler.CpuClusterTopology? = null,
        totalCoreCount: Int = 8,
        avfTier0Available: Boolean = false
    ): UniversalDeviceReport {
        val abiRoute = selectAbiRoute(supportedAbis)
        val tier = classifyRamTier(totalRamMb)
        val safeTotalRam = totalRamMb.coerceAtLeast(1024L)
        val qemuRamMb = computeRecommendedQemuRamMb(safeTotalRam, tier)
        val recommendedVcpus = computeRecommendedVcpus(tier, cpuTopology, totalCoreCount)
        val gpuDecision = routeGpu(
            gpuRendererRaw = gpuRendererRaw,
            gpuVendorRaw = gpuVendorRaw,
            kgslReadable = kgslReadable,
            virglSocketActive = virglSocketActive,
            systemVulkanAvailable = systemVulkanAvailable
        )
        val banner = when {
            !abiRoute.isFull64BitSupported -> abiRoute.summary
            tier == DevicePerformanceTier.LITE ->
                "Lite Mode active (${"%.1f".format(Locale.US, safeTotalRam / 1024.0)} GB RAM): capped to ${qemuRamMb} MB QEMU, ${recommendedVcpus} vCPUs, TB ${tier.tbSizeMb} MB, ${tier.recommendedDesktop} recommended."
            tier == DevicePerformanceTier.ULTRA && avfTier0Available ->
                "Ultra Mode + AVF/pKVM Tier 0 detected: ${qemuRamMb} MB QEMU cap, ${recommendedVcpus} big-core vCPUs, TB ${tier.tbSizeMb} MB, 21:9 3440×1440 ready."
            tier == DevicePerformanceTier.ULTRA ->
                "Ultra Mode active: ${qemuRamMb} MB QEMU cap, ${recommendedVcpus} big-core vCPUs, TB ${tier.tbSizeMb} MB, Turbo translator ready."
            else ->
                "Standard Mode active: ${qemuRamMb} MB QEMU cap, ${recommendedVcpus} performance vCPUs, TB ${tier.tbSizeMb} MB, balanced presets."
        }
        val androidGeneration = classifyAndroidOsGeneration(apiLevel)
        val summaryLine = "${tier.displayName} • ${androidGeneration.shortBadge} • ${abiRoute.abi} • ${gpuDecision.vendorFamily.displayName} → ${gpuDecision.route.label}"
        return UniversalDeviceReport(
            abiRoute = abiRoute,
            supportedAbis = supportedAbis,
            apiLevel = apiLevel,
            totalRamMb = safeTotalRam,
            availableRamMb = availableRamMb.coerceAtLeast(0L),
            tier = tier,
            recommendedQemuRamMb = qemuRamMb,
            recommendedVcpus = recommendedVcpus,
            recommendedTbSizeMb = tier.tbSizeMb,
            gpuDecision = gpuDecision,
            avfTier0Available = avfTier0Available,
            downloadPackId = abiRoute.packId,
            hardwareSummaryLine = summaryLine,
            capabilityBanner = banner,
            androidGeneration = androidGeneration
        )
    }

    fun selectAbiRoute(supportedAbis: List<String>): AbiRuntimeRoute {
        val normalized = supportedAbis.map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }
        return when {
            normalized.contains("arm64-v8a") -> AbiRuntimeRoute.ARM64_V8A
            normalized.contains("x86_64") -> AbiRuntimeRoute.X86_64
            normalized.contains("armeabi-v7a") || normalized.contains("armeabi") -> AbiRuntimeRoute.ARMEABI_V7A_LIMITED
            else -> AbiRuntimeRoute.UNSUPPORTED
        }
    }

    fun classifyRamTier(totalRamMb: Long): DevicePerformanceTier = when {
        totalRamMb < 5120L -> DevicePerformanceTier.LITE      // <= ~4.9 GB (3–4 GB phones/tablets)
        totalRamMb < 10752L -> DevicePerformanceTier.STANDARD // 6–8 GB mid-range (and 10 GB)
        else -> DevicePerformanceTier.ULTRA                   // 12–16+ GB flagships
    }

    fun computeRecommendedQemuRamMb(totalRamMb: Long, tier: DevicePerformanceTier): Int {
        val safeTotal = totalRamMb.coerceAtLeast(1024L).toDouble()
        val raw = when (tier) {
            DevicePerformanceTier.LITE -> (safeTotal * 0.40).toInt().coerceAtMost(1536)
            DevicePerformanceTier.STANDARD -> (safeTotal * 0.55).toInt().coerceAtMost(4096)
            DevicePerformanceTier.ULTRA -> (safeTotal * 0.60).toInt().coerceAtMost(8192)
        }
        return ((raw / 256) * 256).coerceAtLeast(512)
    }

    fun computeRecommendedVcpus(
        tier: DevicePerformanceTier,
        cpuTopology: UniversalDeviceProfiler.CpuClusterTopology?,
        totalCoreCount: Int
    ): Int {
        val safeCores = totalCoreCount.coerceAtLeast(1)
        val bigCoreCount = cpuTopology?.let { (it.primeCores.size + it.performanceCores.size).takeIf { c -> c > 0 } }
            ?: (safeCores / 2).coerceAtLeast(2)
        return when (tier) {
            DevicePerformanceTier.LITE -> 2.coerceAtMost(safeCores)
            DevicePerformanceTier.STANDARD -> bigCoreCount.coerceIn(2, 4.coerceAtMost(safeCores))
            DevicePerformanceTier.ULTRA -> bigCoreCount.coerceIn(2, 8.coerceAtMost(safeCores))
        }
    }

    fun classifyGpuVendor(
        gpuRendererRaw: String,
        gpuVendorRaw: String = ""
    ): UniversalDeviceProfiler.GpuVendorFamily {
        val combined = "$gpuVendorRaw $gpuRendererRaw".lowercase(Locale.US)
        return when {
            "adreno" in combined -> {
                val model = Regex("adreno[^0-9]*([0-9]{3})").find(combined)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 700
                when {
                    model >= 800 -> UniversalDeviceProfiler.GpuVendorFamily.ADRENO_8XX
                    model >= 700 -> UniversalDeviceProfiler.GpuVendorFamily.ADRENO_7XX
                    else -> UniversalDeviceProfiler.GpuVendorFamily.ADRENO_6XX
                }
            }
            "xclipse" in combined || "rdna" in combined || "angle (amd" in combined ||
                ("samsung" in combined && "amd" in combined) ||
                Regex("""\b(s5e9925|s5e9945|s5e9955|s5e8845|s5e8855)\b""").containsMatchIn(combined) ->
                UniversalDeviceProfiler.GpuVendorFamily.SAMSUNG_XCLIPSE
            "powervr" in combined || "imagination" in combined || "rogue" in combined ||
                "bxm-" in combined || "dxt-" in combined ->
                UniversalDeviceProfiler.GpuVendorFamily.POWERVR
            "mali" in combined || "immortalis" in combined || "valhall" in combined ||
                "panfrost" in combined || "maleoon" in combined ->
                UniversalDeviceProfiler.GpuVendorFamily.MALI_VALHALL_IMMORTALIS
            "intel" in combined || "iris" in combined || "arc" in combined ||
                "uhd" in combined || "radeon" in combined ->
                UniversalDeviceProfiler.GpuVendorFamily.INTEL_ARC_HD
            else -> UniversalDeviceProfiler.GpuVendorFamily.GENERIC_UNKNOWN
        }
    }

    /**
     * Universal GPU Routing Matrix with strict zero-Adreno-assumption guarantees:
     * Non-Adreno GPUs (Mali, Immortalis, Xclipse, PowerVR, Intel/AMD) NEVER probe `/dev/kgsl-3d0`
     * or load Turnip ICDs.
     */
    fun routeGpu(
        gpuRendererRaw: String,
        gpuVendorRaw: String = "",
        kgslReadable: Boolean = false,
        virglSocketActive: Boolean = false,
        systemVulkanAvailable: Boolean = true
    ): GpuRoutingDecision {
        val family = classifyGpuVendor(gpuRendererRaw, gpuVendorRaw)
        return if (family.supportsTurnip) {
            when {
                kgslReadable -> GpuRoutingDecision(
                    vendorFamily = family,
                    route = UniversalGpuRoute.ADRENO_TURNIP_ZINK,
                    environmentOverrides = mapOf(
                        "SNAPVM_GPU_ROUTE" to "turnip_zink",
                        "GALLIUM_DRIVER" to "zink",
                        "MESA_LOADER_DRIVER_OVERRIDE" to "zink",
                        "TU_DEBUG" to "noconform"
                    ),
                    detailMessage = "${family.displayName}: Turnip Vulkan + Zink armed (/dev/kgsl-3d0 readable)."
                )
                virglSocketActive -> GpuRoutingDecision(
                    vendorFamily = family,
                    route = UniversalGpuRoute.VIRGL_SOCKET,
                    environmentOverrides = mapOf(
                        "SNAPVM_GPU_ROUTE" to "virgl_verified",
                        "GALLIUM_DRIVER" to "virpipe"
                    ),
                    detailMessage = "${family.displayName}: /dev/kgsl-3d0 blocked by SELinux — routed safely via verified VirGL socket."
                )
                else -> GpuRoutingDecision(
                    vendorFamily = family,
                    route = UniversalGpuRoute.LLVMPIPE_SOFTWARE,
                    environmentOverrides = mapOf(
                        "SNAPVM_GPU_ROUTE" to "llvmpipe_sw",
                        "GALLIUM_DRIVER" to "llvmpipe",
                        "LIBGL_ALWAYS_SOFTWARE" to "1"
                    ),
                    detailMessage = "${family.displayName}: /dev/kgsl-3d0 not readable — safe LLVMpipe fallback active."
                )
            }
        } else {
            when {
                virglSocketActive -> GpuRoutingDecision(
                    vendorFamily = family,
                    route = UniversalGpuRoute.VIRGL_SOCKET,
                    environmentOverrides = mapOf(
                        "SNAPVM_GPU_ROUTE" to "virgl_verified",
                        "GALLIUM_DRIVER" to "virpipe",
                        "SNAPVM_SKIP_KGSL_PROBE" to "1"
                    ),
                    detailMessage = "${family.displayName}: verified VirGL GLES bridge active (KGSL/Turnip skipped)."
                )
                systemVulkanAvailable -> GpuRoutingDecision(
                    vendorFamily = family,
                    route = UniversalGpuRoute.NATIVE_VULKAN,
                    environmentOverrides = mapOf(
                        "SNAPVM_GPU_ROUTE" to "native_vulkan",
                        "SNAPVM_SKIP_KGSL_PROBE" to "1"
                    ),
                    detailMessage = "${family.displayName}: native Bionic system Vulkan active (no Adreno/Turnip probe)."
                )
                else -> GpuRoutingDecision(
                    vendorFamily = family,
                    route = UniversalGpuRoute.LLVMPIPE_SOFTWARE,
                    environmentOverrides = mapOf(
                        "SNAPVM_GPU_ROUTE" to "llvmpipe_sw",
                        "GALLIUM_DRIVER" to "llvmpipe",
                        "LIBGL_ALWAYS_SOFTWARE" to "1",
                        "SNAPVM_SKIP_KGSL_PROBE" to "1"
                    ),
                    detailMessage = "${family.displayName}: safe LLVMpipe software rasterizer active."
                )
            }
        }
    }

    /**
     * Live runtime device inspection using Android `ActivityManager.MemoryInfo`,
     * `Build.SUPPORTED_ABIS`, `UniversalDeviceProfiler`, and `/dev/kgsl-3d0` readability check.
     */
    fun inspect(context: Context): UniversalDeviceReport {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamMb = if (memInfo.totalMem > 0L) memInfo.totalMem / (1024L * 1024L) else 4096L
        val availRamMb = if (memInfo.availMem > 0L) memInfo.availMem / (1024L * 1024L) else totalRamMb / 2L

        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val cpuTopology = runCatching { UniversalDeviceProfiler.probeCpuTopology() }.getOrNull()
        val totalCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val kgslFile = File("/dev/kgsl-3d0")
        val kgslReadable = kgslFile.exists() && kgslFile.canRead()
        val socHints = buildString {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                append(Build.SOC_MODEL).append(' ')
            }
            append(Build.HARDWARE).append(' ')
            append(Build.BOARD)
        }
        val (probedGlVendor, probedGlRenderer) = runCatching {
            UniversalDeviceProfiler.probeGlStringsSafely()
        }.getOrDefault("Unknown" to "Unknown")
        val hasLiveGlRenderer = probedGlRenderer.isNotBlank() && !probedGlRenderer.equals("Unknown", ignoreCase = true)
        val hasLiveGlVendor = probedGlVendor.isNotBlank() && !probedGlVendor.equals("Unknown", ignoreCase = true)
        val socLow = socHints.lowercase(Locale.US)
        val resolvedRenderer = when {
            hasLiveGlRenderer -> probedGlRenderer
            kgslFile.exists() && Regex("""\b(sm8750|sm8735|sm8850|qcs8750|sun|pakala)\b""").containsMatchIn(socLow) -> "Adreno (TM) 830"
            kgslFile.exists() && Regex("""\b(sm8650|sm8635)\b""").containsMatchIn(socLow) -> "Adreno (TM) 750"
            kgslFile.exists() && Regex("""\b(sm8550|sm7550|sm7675)\b""").containsMatchIn(socLow) -> "Adreno (TM) 740"
            kgslFile.exists() && Regex("""\b(sm8450|sm8475)\b""").containsMatchIn(socLow) -> "Adreno (TM) 730"
            kgslFile.exists() -> "Adreno"
            Regex("""\b(s5e9925|s5e9945|s5e9955|s5e8845|s5e8855|exynos\s*(?:2200|2400|2500|1480|1580))\b""").containsMatchIn(socLow) -> "Samsung Xclipse"
            Regex("""\b(mt6761|mt6762|mt6765|mt8168|sc9863a|laguna)\b""").containsMatchIn(socLow) -> "PowerVR"
            Regex("""\b(exynos|s5e\d+|mt6768|mt6785|mt6789|mt8781|mt68\d\d|mt69\d\d|mt81\d\d|dimensity|helio|tensor|gs101|gs201|zuma|zumapro|t606|t610|t612|t616|t618|t620|t700|t760|t820|kirin|unisoc)\b""").containsMatchIn(socLow) -> "Mali / Immortalis"
            else -> socHints
        }
        val resolvedVendor = if (hasLiveGlVendor) probedGlVendor else Build.MANUFACTURER.orEmpty()
        val virglSocketActive = File(context.cacheDir, "virgl_socket").exists() ||
            File(context.filesDir, "virgl_socket").exists()
        val hasAvf = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            (File("/dev/kvm").exists() || File("/apex/com.android.virt").isDirectory)
        val hasVulkan = runCatching {
            context.packageManager.hasSystemFeature("android.hardware.vulkan.level") ||
                context.packageManager.hasSystemFeature("android.hardware.vulkan.version")
        }.getOrDefault(false)

        return evaluate(
            supportedAbis = abis,
            apiLevel = Build.VERSION.SDK_INT,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            gpuRendererRaw = resolvedRenderer,
            gpuVendorRaw = resolvedVendor,
            kgslReadable = kgslReadable,
            virglSocketActive = virglSocketActive,
            systemVulkanAvailable = hasVulkan,
            cpuTopology = cpuTopology,
            totalCoreCount = totalCores,
            avfTier0Available = hasAvf
        )
    }
}
