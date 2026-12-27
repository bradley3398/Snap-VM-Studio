package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.util.Locale

/**
 * Probes host GPU family, Vulkan API version & live extensions, auto-gates `leegao`-style
 * BCn/Mali/depth-format wrapper controls, routes Direct3D 1–12 translators cleanly, and
 * atomically generates tailored `<prefixDir>/dxvk.conf` + `.shader_cache/` configs.
 */
object VulkanCapabilityProber {

    enum class GpuFamily(val label: String, val isAdreno: Boolean, val needsSoftwareBcn: Boolean) {
        ADRENO_8XX("Qualcomm Adreno 8xx (8 Elite)", true, false),
        ADRENO_710_720("Qualcomm Adreno 710/720", true, false),
        ADRENO_7XX("Qualcomm Adreno 7xx", true, false),
        ADRENO_6XX("Qualcomm Adreno 6xx", true, false),
        MALI_IMMORTALIS("ARM Mali / Immortalis", false, true),
        XCLIPSE_RDNA("Samsung Xclipse RDNA", false, true),
        POWERVR("Imagination PowerVR", false, true),
        MALEOON("Huawei Maleoon", false, true),
        UNKNOWN("Generic Mobile GPU", false, false)
    }

    enum class DepthFormatReduction(val id: String, val label: String) {
        OFF("off", "Off (Native)"),
        SAFE("safe", "Safe (D24S8 -> D32)"),
        AGGRESSIVE("aggressive", "Aggressive (Force 16/24-bit)");

        companion object {
            fun fromId(raw: String?): DepthFormatReduction =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: OFF
        }
    }

    enum class D3dTranslatorRoute(val id: String, val label: String) {
        D7VK("d7vk", "D7VK (D3D1-7 -> Vulkan)"),
        CNC_DDRAW("cnc_ddraw", "CNC-DDraw (DirectDraw 2D)"),
        DXVK_MODERN("dxvk_modern", "DXVK 2.7/3.x (Vulkan 1.3+)"),
        DXVK_ZINK("dxvk_zink", "DXVK + Zink (Vulkan 1.3 + GL 4.6)"),
        DXVK_SAREK("dxvk_sarek", "DXVK-Sarek (Vulkan 1.1 Safe)"),
        VKD3D_PROTON("vkd3d_proton", "VKD3D-Proton (D3D12 -> Vulkan 1.3)"),
        WINED3D_OPENGL("wined3d_opengl", "WineD3D OpenGL Fallback")
    }

    data class VulkanCapabilities(
        val gpuRendererName: String,
        val gpuFamily: GpuFamily,
        val vulkanApiMajor: Int,
        val vulkanApiMinor: Int,
        val hasGraphicsPipelineLibrary: Boolean,
        val hasRobustness2: Boolean,
        val hasPushDescriptor: Boolean,
        val hasMapMemoryPlaced: Boolean,
        val hasMutableDescriptorType: Boolean,
        val hasUpdateAfterBind: Boolean,
        val pageSizeBytes: Long
    ) {
        val isVulkan14Capable: Boolean
            get() = vulkanApiMajor > 1 || (vulkanApiMajor == 1 && vulkanApiMinor >= 4)

        val isVulkan13OrHigher: Boolean
            get() = vulkanApiMajor > 1 || (vulkanApiMajor == 1 && vulkanApiMinor >= 3)

        val isVulkan11OrHigher: Boolean
            get() = vulkanApiMajor > 1 || (vulkanApiMajor == 1 && vulkanApiMinor >= 1)

        val supportsVkd3dProton: Boolean
            get() = isVulkan13OrHigher &&
                hasRobustness2 &&
                hasPushDescriptor &&
                hasUpdateAfterBind
    }

    data class BcnWrapperPolicy(
        val disableBcnEnvValue: String?,
        val enableSpecConstantWorkaround: Boolean,
        val depthFormatReduction: DepthFormatReduction,
        val summary: String
    )

    data class D3dRoutingDecision(
        val d3d1To7: D3dTranslatorRoute,
        val d3d8To11: D3dTranslatorRoute,
        val d3d12: D3dTranslatorRoute,
        val dllOverrides: String,
        val summary: String
    )

    data class VulkanHandoffDecision(
        val check7Passed: Boolean,
        val activeD3dRoute: D3dTranslatorRoute,
        val useZinkOpenGlOverVulkan: Boolean,
        val circuitBreakerTripped: Boolean,
        val envOverrides: Map<String, String>,
        val summary: String
    )

    /**
     * Adreno 830 / 8xx (Snapdragon 8 Elite) requires Turnip v26.1+ / Gen8 (A8XX) or OEM Vulkan ICD.
     * Legacy Turnip v24/v25 drivers built for Adreno 6xx/7xx crash on Gen8 hardware.
     */
    fun isTurnipDriverCompatible(gpuFamily: GpuFamily, driverTag: String): Boolean {
        val low = driverTag.lowercase(Locale.ROOT)
        if (low.contains("system") || low.contains("vortek") || low.contains("oem") || low.contains("adreno_proprietary")) {
            return true
        }
        return when (gpuFamily) {
            GpuFamily.ADRENO_8XX -> {
                low.contains("a8xx") ||
                    low.contains("gen8") ||
                    low.contains("830") ||
                    low.contains("8xx") ||
                    low.contains("26.1") ||
                    low.contains("26.2") ||
                    low.contains("v26") ||
                    low.contains("sysmem")
            }
            GpuFamily.ADRENO_710_720 -> {
                // Adreno 710/720 defaults to System Vulkan; Turnip requires Mesa 26.1+ / unified opt-in.
                low.contains("26.1") ||
                    low.contains("26.2") ||
                    low.contains("v26") ||
                    low.contains("unified") ||
                    low.contains("a710") ||
                    low.contains("a720")
            }
            GpuFamily.ADRENO_7XX, GpuFamily.ADRENO_6XX -> true
            GpuFamily.MALI_IMMORTALIS, GpuFamily.XCLIPSE_RDNA, GpuFamily.POWERVR, GpuFamily.MALEOON -> !low.contains("turnip")
            GpuFamily.UNKNOWN -> true
        }
    }

    const val VENDOR_ID_QUALCOMM = 0x5143
    const val VENDOR_ID_ARM = 0x13B5
    const val VENDOR_ID_SAMSUNG = 0x144D
    const val VENDOR_ID_AMD = 0x1002
    const val VENDOR_ID_IMAGINATION = 0x1010
    const val VENDOR_ID_HUAWEI = 0x19E5

    data class NativeVulkanProbeSnapshot(
        val available: Boolean,
        val deviceName: String,
        val vendorId: Int?,
        val apiMajor: Int,
        val apiMinor: Int,
        val extensions: Set<String>
    )

    private val ADRENO_8XX_REGEX = Regex("""\badreno\s*(?:\(tm\))?\s*(?:8[1-5]\d|8\d\d|8xx)\b""")
    private val ADRENO_710_720_REGEX = Regex("""\badreno\s*(?:\(tm\))?\s*(?:710|720)\b""")
    private val ADRENO_7XX_REGEX = Regex("""\badreno\s*(?:\(tm\))?\s*(?:7\d\d|7xx)\b""")
    private val ADRENO_8XX_PLATFORM_REGEX = Regex("""\b(sm8750|sm8850|qcs8750|sun|pakala)\b""")
    private val ADRENO_710_720_PLATFORM_REGEX = Regex("""\b(sm7435|sm6450)\b""")
    private val ADRENO_7XX_PLATFORM_REGEX = Regex("""\b(sm8650|sm8550|sm8450|kalama|pineapple)\b""")
    private val POWERVR_REGEX = Regex("""\b(powervr|imagination|rogue|bxs|bxm|dxt-48-1536|dxt-\d+|tensor\s*g[56])\b""")
    private val MALEOON_REGEX = Regex("""\b(maleoon|kirin\s*90[012]\d)\b""")
    private val XCLIPSE_RT_GUARD_REGEX = Regex("""\bxclipse\s*(?:950|960)\b""")

    fun parseNativeVulkanProbeJson(json: String?): NativeVulkanProbeSnapshot? {
        if (json.isNullOrBlank()) return null
        val available = Regex(""""available"\s*:\s*(true|false)""").find(json)?.groupValues?.get(1) == "true"
        if (!available) return null
        val deviceName = Regex(""""deviceName"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json)
            ?.groupValues?.get(1)
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")
            .orEmpty()
        val vendorId = Regex(""""vendorId"\s*:\s*(\d+)""").find(json)?.groupValues?.get(1)?.toIntOrNull()
        val apiMatch = Regex(""""apiVersion"\s*:\s*"(\d+)\.(\d+)""").find(json)
        val apiMajor = apiMatch?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val apiMinor = apiMatch?.groupValues?.get(2)?.toIntOrNull() ?: 1
        val extArray = Regex(""""extensions"\s*:\s*\[([^\]]*)]""").find(json)?.groupValues?.get(1).orEmpty()
        val exts = Regex(""""([^"]+)"""").findAll(extArray).map { it.groupValues[1] }.toSet()
        return NativeVulkanProbeSnapshot(
            available = true,
            deviceName = deviceName,
            vendorId = vendorId,
            apiMajor = apiMajor,
            apiMinor = apiMinor,
            extensions = exts
        )
    }

    /**
     * Classifies the host GPU with exact Khronos/PCI `vendorID` authority first
     * (`0x5143` Qualcomm Adreno, `0x13B5` ARM Mali/Immortalis, `0x144D`/`0x1002` Samsung Xclipse/AMD,
     * `0x1010` PowerVR), then falls back to `GL_RENDERER` / SoC platform strings and `/dev/kgsl-3d0`.
     */
    fun classifyGpuFamilyFromVendorAndName(
        vendorId: Int?,
        rendererOrHardware: String,
        hasKgsl3d0: Boolean = false
    ): GpuFamily {
        val byName = classifyGpuFamily(rendererOrHardware)
        return when (vendorId) {
            VENDOR_ID_QUALCOMM -> {
                if (byName.isAdreno) byName else GpuFamily.ADRENO_7XX
            }
            VENDOR_ID_ARM -> GpuFamily.MALI_IMMORTALIS
            VENDOR_ID_SAMSUNG, VENDOR_ID_AMD -> GpuFamily.XCLIPSE_RDNA
            VENDOR_ID_IMAGINATION -> GpuFamily.POWERVR
            VENDOR_ID_HUAWEI -> GpuFamily.MALEOON
            else -> {
                if (byName != GpuFamily.UNKNOWN) byName
                else if (hasKgsl3d0) GpuFamily.ADRENO_7XX
                else GpuFamily.UNKNOWN
            }
        }
    }

    fun classifyGpuFamily(rendererOrHardware: String): GpuFamily {
        val low = rendererOrHardware.lowercase(Locale.ROOT)
        return when {
            // Check Adreno 8xx / Snapdragon 8 Elite FIRST so Build.HARDWARE="qcom" NEVER
            // shadows SM8750 / SM8850 / QCS8750 / sun / pakala / Adreno (TM) 830!
            ADRENO_8XX_REGEX.containsMatchIn(low) ||
                low.contains("sm8750") ||
                low.contains("sm8850") ||
                low.contains("qcs8750") ||
                low.contains("8 elite") ||
                ADRENO_8XX_PLATFORM_REGEX.containsMatchIn(low) ->
                GpuFamily.ADRENO_8XX

            ADRENO_710_720_REGEX.containsMatchIn(low) ||
                ADRENO_710_720_PLATFORM_REGEX.containsMatchIn(low) ->
                GpuFamily.ADRENO_710_720

            ADRENO_7XX_REGEX.containsMatchIn(low) ||
                ADRENO_7XX_PLATFORM_REGEX.containsMatchIn(low) ->
                GpuFamily.ADRENO_7XX

            low.contains("adreno") ->
                GpuFamily.ADRENO_6XX
            low.contains("mali") || low.contains("immortalis") ->
                GpuFamily.MALI_IMMORTALIS
            low.contains("xclipse") || low.contains("rdna") ->
                GpuFamily.XCLIPSE_RDNA
            POWERVR_REGEX.containsMatchIn(low) ->
                GpuFamily.POWERVR
            MALEOON_REGEX.containsMatchIn(low) ->
                GpuFamily.MALEOON
            low.contains("qcom") ->
                GpuFamily.ADRENO_7XX
            else -> GpuFamily.UNKNOWN
        }
    }

    fun probeHostCapabilities(
        context: Context? = null,
        rendererOverride: String? = null,
        nativeVulkanJsonOverride: String? = null
    ): VulkanCapabilities {
        val nativeProbe = parseNativeVulkanProbeJson(
            nativeVulkanJsonOverride
                ?: if (rendererOverride == null) {
                    runCatching { com.ruralerides.snapvm.core.gpu.GpuVulkanJniProbe.probeRawJsonOrNull() }.getOrNull()
                } else {
                    null
                }
        )
        val hasKgsl3d0 = rendererOverride == null && runCatching { File("/dev/kgsl-3d0").exists() }.getOrDefault(false)
        val nativeName = nativeProbe?.deviceName
        val renderer = when {
            rendererOverride != null -> rendererOverride
            !nativeName.isNullOrBlank() -> "$nativeName ${detectHostGpuString()}".trim()
            else -> detectHostGpuString()
        }
        val family = classifyGpuFamilyFromVendorAndName(
            vendorId = nativeProbe?.vendorId,
            rendererOrHardware = renderer,
            hasKgsl3d0 = hasKgsl3d0
        )
        val pageSize = WineEngineFutureGuard.probeHostPageSizeBytes()

        var vkMajor = nativeProbe?.apiMajor ?: 1
        var vkMinor = nativeProbe?.apiMinor ?: 1
        if (nativeProbe == null) {
            if (context != null) {
                val pm = context.packageManager
                val hasVk14 = Build.VERSION.SDK_INT >= 35 &&
                    pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x00404000)
                val hasVk13 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x00403000)
                val hasVk11 = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x00401000)
                vkMinor = when {
                    hasVk14 -> 4
                    hasVk13 -> 3
                    hasVk11 -> 1
                    else -> 0
                }
            } else {
                vkMinor = when (family) {
                    GpuFamily.ADRENO_8XX -> 4
                    GpuFamily.ADRENO_7XX, GpuFamily.XCLIPSE_RDNA -> 3
                    else -> 1
                }
            }
        }

        val isVk13 = vkMajor > 1 || (vkMajor == 1 && vkMinor >= 3)
        val exts = nativeProbe?.extensions.orEmpty()
        val hasGpl = if (nativeProbe != null && exts.isNotEmpty()) {
            "VK_EXT_graphics_pipeline_library" in exts
        } else {
            isVk13 && (family.isAdreno || family == GpuFamily.XCLIPSE_RDNA || family == GpuFamily.MALI_IMMORTALIS)
        }
        val hasRobust2 = if (nativeProbe != null && exts.isNotEmpty()) {
            "VK_EXT_robustness2" in exts
        } else {
            isVk13 && (family.isAdreno || family == GpuFamily.XCLIPSE_RDNA)
        }
        val hasPushDesc = if (nativeProbe != null && exts.isNotEmpty()) {
            "VK_KHR_push_descriptor" in exts || isVk13
        } else {
            isVk13
        }
        val hasMapPlaced = if (nativeProbe != null && exts.isNotEmpty()) {
            "VK_EXT_map_memory_placed" in exts
        } else {
            isVk13 && (family == GpuFamily.ADRENO_8XX || family == GpuFamily.ADRENO_7XX)
        }
        val hasMutableDesc = if (nativeProbe != null && exts.isNotEmpty()) {
            "VK_EXT_mutable_descriptor_type" in exts
        } else {
            isVk13 && family.isAdreno
        }
        val hasUpdateAfterBind = if (nativeProbe != null && exts.isNotEmpty()) {
            "VK_EXT_descriptor_indexing" in exts || isVk13
        } else {
            isVk13
        }

        return VulkanCapabilities(
            gpuRendererName = nativeProbe?.deviceName?.takeIf { it.isNotBlank() } ?: renderer,
            gpuFamily = family,
            vulkanApiMajor = vkMajor,
            vulkanApiMinor = vkMinor,
            hasGraphicsPipelineLibrary = hasGpl,
            hasRobustness2 = hasRobust2,
            hasPushDescriptor = hasPushDesc,
            hasMapMemoryPlaced = hasMapPlaced,
            hasMutableDescriptorType = hasMutableDesc,
            hasUpdateAfterBind = hasUpdateAfterBind,
            pageSizeBytes = pageSize
        )
    }

    /**
     * Auto-gates `leegao`-style BCn wrapper controls:
     * - Qualcomm Adreno: ALWAYS sets `DISABLE_BCN=all` (native hardware BCn; software BCn wastes FPS).
     * - Mali / Xclipse / PowerVR: enables BCn transcoding and optional Mali spec-constant black-screen fix.
     */
    fun computeBcnWrapperPolicy(
        gpuFamily: GpuFamily,
        enableMaliSpecConstantFix: Boolean = true,
        depthFormatReduction: DepthFormatReduction = DepthFormatReduction.OFF,
        useMesaRadvXclipse: Boolean = false
    ): BcnWrapperPolicy {
        return when {
            gpuFamily.isAdreno -> BcnWrapperPolicy(
                disableBcnEnvValue = "all",
                enableSpecConstantWorkaround = false,
                depthFormatReduction = depthFormatReduction,
                summary = "${gpuFamily.label} hardware BCn active (DISABLE_BCN=all)"
            )
            gpuFamily == GpuFamily.XCLIPSE_RDNA -> {
                val disableBcn = if (useMesaRadvXclipse) "all" else "bc1,bc2,bc3"
                val detail = if (useMesaRadvXclipse) {
                    "Samsung Xclipse Mesa RADV: native BCn (DISABLE_BCN=all)"
                } else {
                    "Samsung Xclipse stock Vulkan: BC1-BC3 native, BC4-BC7 virtualized (DISABLE_BCN=bc1,bc2,bc3)"
                }
                BcnWrapperPolicy(
                    disableBcnEnvValue = disableBcn,
                    enableSpecConstantWorkaround = false,
                    depthFormatReduction = depthFormatReduction,
                    summary = detail
                )
            }
            gpuFamily.needsSoftwareBcn -> {
                val specFix = enableMaliSpecConstantFix && gpuFamily == GpuFamily.MALI_IMMORTALIS
                BcnWrapperPolicy(
                    disableBcnEnvValue = null,
                    enableSpecConstantWorkaround = specFix,
                    depthFormatReduction = depthFormatReduction,
                    summary = buildString {
                        append("${gpuFamily.label}: software BCn transcoding enabled")
                        if (specFix) append(" + Mali spec-constant fix")
                        if (depthFormatReduction != DepthFormatReduction.OFF) append(" + depth=${depthFormatReduction.id}")
                    }
                )
            }
            else -> BcnWrapperPolicy(
                disableBcnEnvValue = null,
                enableSpecConstantWorkaround = false,
                depthFormatReduction = depthFormatReduction,
                summary = "Default Vulkan wrapper pass-through"
            )
        }
    }

    fun applyBcnWrapperEnvironment(policy: BcnWrapperPolicy, env: MutableMap<String, String>) {
        if (policy.disableBcnEnvValue != null) {
            env["DISABLE_BCN"] = policy.disableBcnEnvValue
        } else {
            env.remove("DISABLE_BCN")
        }
        if (policy.enableSpecConstantWorkaround) {
            env["DISABLE_SPEC_COMPOSITE_CONSTANTS"] = "1"
        } else {
            env.remove("DISABLE_SPEC_COMPOSITE_CONSTANTS")
        }
        if (policy.depthFormatReduction != DepthFormatReduction.OFF) {
            env["WRAPPER_REDUCE_DEPTH_FORMAT"] = policy.depthFormatReduction.id
        } else {
            env.remove("WRAPPER_REDUCE_DEPTH_FORMAT")
        }
    }

    /**
     * Applies universal per-GPU Vulkan/DXVK/VKD3D quirk guards across all 7 mobile GPU families:
     * - Adreno 730-750 (`ADRENO_7XX`): optional `tu_enable_ssbo_emulation` toggle for high-SSBO D3D11/12 titles.
     * - Adreno 710/720 (`ADRENO_710_720`): System Vulkan default, opt-in Mesa 26.1+ Turnip flag.
     * - Mali/Immortalis: hide `VK_EXT_extended_dynamic_state*` pre-DXVK-2 and prefer DXVK `1.10.3`/`2.4.1`.
     * - Samsung Xclipse RDNA: stock Vulkan `DISABLE_BCN=bc1,bc2,bc3` vs Mesa RADV `DISABLE_BCN=all` +
     *   forced Ray Tracing OFF (`RADV_PERFTEST=nort`, `DXVK_ENABLE_RAY_TRACING=0`) on Xclipse 950/960.
     * - Imagination PowerVR (`DXT-48-1536`/Tensor G5/G6/GE8320/BXM): wrapper BCn virtualization/CPU fallback flag.
     * - Huawei Maleoon (`910/920/920A/935`) & ANY Vulkan `< 1.3` GPU: auto-cap DXVK to `1.10.3`/WineD3D and
     *   disable VKD3D-Proton (`d3d12,d3d12core=b`, `SNAPVM_VKD3D_DISABLED=1`).
     */
    fun applyUniversalGpuQuirksEnv(
        caps: VulkanCapabilities,
        env: MutableMap<String, String>,
        enableAdreno7xxSsboEmulation: Boolean = false,
        useMesaRadvXclipse: Boolean = false,
        enableAdreno710TurnipOptIn: Boolean = false,
        hideMaliExtendedDynamicState: Boolean = true
    ) {
        env["SNAPVM_GPU_FAMILY"] = caps.gpuFamily.name
        val bcnPolicy = computeBcnWrapperPolicy(
            gpuFamily = caps.gpuFamily,
            useMesaRadvXclipse = useMesaRadvXclipse
        )
        applyBcnWrapperEnvironment(bcnPolicy, env)

        when (caps.gpuFamily) {
            GpuFamily.ADRENO_7XX -> {
                if (enableAdreno7xxSsboEmulation) {
                    env["TU_ENABLE_SSBO_EMULATION"] = "true"
                    env["tu_enable_ssbo_emulation"] = "true"
                } else {
                    env.remove("TU_ENABLE_SSBO_EMULATION")
                    env.remove("tu_enable_ssbo_emulation")
                }
            }
            GpuFamily.ADRENO_710_720 -> {
                env["SNAPVM_ADRENO_710_720_MODE"] = if (enableAdreno710TurnipOptIn) "turnip_26_1_opt_in" else "system_vulkan"
            }
            GpuFamily.MALI_IMMORTALIS -> {
                if (hideMaliExtendedDynamicState) {
                    env["WRAPPER_HIDE_EXTENSIONS"] =
                        "VK_EXT_extended_dynamic_state,VK_EXT_extended_dynamic_state2,VK_EXT_extended_dynamic_state3"
                }
                env.putIfAbsent("SNAPVM_PREFERRED_DXVK", "1.10.3,2.4.1")
            }
            GpuFamily.XCLIPSE_RDNA -> {
                val rendererLow = caps.gpuRendererName.lowercase(Locale.ROOT)
                val isXclipse950Or960 = XCLIPSE_RT_GUARD_REGEX.containsMatchIn(rendererLow)
                if (useMesaRadvXclipse || isXclipse950Or960) {
                    env["RADV_PERFTEST"] = "nort"
                    env["DXVK_ENABLE_RAY_TRACING"] = "0"
                    env["VKD3D_CONFIG"] = "no_dxr"
                }
            }
            GpuFamily.POWERVR -> {
                env["SNAPVM_POWERVR_BCN_MODE"] = "wrapper_virtualized_or_cpu_fallback"
            }
            GpuFamily.MALEOON -> {
                env["SNAPVM_DXVK_MAX_VERSION"] = "1.10.3"
                env["SNAPVM_VKD3D_DISABLED"] = "1"
                env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    env["WINEDLLOVERRIDES"],
                    "d3d12,d3d12core=b"
                )
            }
            else -> Unit
        }

        // Auto-cap DXVK to 1.10.3/WineD3D and disable VKD3D-Proton on ANY Vulkan < 1.3 GPU.
        if (!caps.isVulkan13OrHigher) {
            env["SNAPVM_DXVK_MAX_VERSION"] = "1.10.3"
            env["SNAPVM_VKD3D_DISABLED"] = "1"
            env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                env["WINEDLLOVERRIDES"],
                "d3d12,d3d12core=b"
            )
        }
    }

    fun resolveD3dRouting(
        caps: VulkanCapabilities,
        requestedWrapper: WineDxWrapperOption,
        vulkanAvailable: Boolean,
        box64ModernOrFex: Boolean = true,
        circuitBreakerTripped: Boolean = false
    ): D3dRoutingDecision {
        if (circuitBreakerTripped ||
            !vulkanAvailable ||
            requestedWrapper == WineDxWrapperOption.WINED3D_OPENGL ||
            !caps.isVulkan11OrHigher
        ) {
            val reason = if (circuitBreakerTripped) {
                "WineD3D OpenGL fallback (GPU Circuit Breaker tripped)"
            } else {
                "WineD3D OpenGL fallback (Vulkan unavailable or WineD3D requested)"
            }
            return D3dRoutingDecision(
                d3d1To7 = D3dTranslatorRoute.CNC_DDRAW,
                d3d8To11 = D3dTranslatorRoute.WINED3D_OPENGL,
                d3d12 = D3dTranslatorRoute.WINED3D_OPENGL,
                dllOverrides = WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES,
                summary = reason
            )
        }

        val d3d1To7 = if (requestedWrapper == WineDxWrapperOption.CNC_DDRAW) {
            D3dTranslatorRoute.CNC_DDRAW
        } else {
            D3dTranslatorRoute.D7VK
        }

        val d3d8To11 = when {
            requestedWrapper == WineDxWrapperOption.DXVK_SAREK -> D3dTranslatorRoute.DXVK_SAREK
            caps.gpuFamily == GpuFamily.MALEOON || !caps.isVulkan13OrHigher -> D3dTranslatorRoute.DXVK_SAREK
            caps.isVulkan13OrHigher && box64ModernOrFex -> D3dTranslatorRoute.DXVK_MODERN
            else -> D3dTranslatorRoute.DXVK_SAREK
        }

        val d3d12 = if (caps.supportsVkd3dProton && caps.gpuFamily != GpuFamily.MALEOON) {
            D3dTranslatorRoute.VKD3D_PROTON
        } else {
            D3dTranslatorRoute.WINED3D_OPENGL
        }

        val overrides = buildString {
            append(if (d3d1To7 == D3dTranslatorRoute.CNC_DDRAW) "ddraw=n,b;" else "ddraw,d3dimm=n,b;")
            append("d3d8,d3d9,d3d10core,d3d11,dxgi=n,b;")
            if (d3d12 == D3dTranslatorRoute.VKD3D_PROTON) {
                append("d3d12,d3d12core=n,b")
            } else {
                append("d3d12,d3d12core=b")
            }
        }

        return D3dRoutingDecision(
            d3d1To7 = d3d1To7,
            d3d8To11 = d3d8To11,
            d3d12 = d3d12,
            dllOverrides = overrides,
            summary = "D3D1-7=${d3d1To7.label} | D3D8-11=${d3d8To11.label} | D3D12=${d3d12.label}"
        )
    }

    /**
     * Unified Check #7 -> Check #8 Vulkan/DXVK + Zink Handoff with automated GpuCircuitBreaker.
     * - Verifies Vulkan >= 1.1 and Turnip compatibility (Adreno 830 gated to v26.1+/Gen8).
     * - When Vulkan 1.3+ is healthy and the circuit breaker is clear, upgrades Direct3D + OpenGL
     *   to DXVK_ZINK (DXVK + Mesa Zink over Vulkan with mailbox WSI).
     * - When tripped or incompatible, cleanly drops to safe WineD3D OpenGL.
     */
    fun resolveVulkanHandoff(
        context: Context? = null,
        containerId: Int = 1,
        caps: VulkanCapabilities,
        requestedWrapper: WineDxWrapperOption,
        vulkanAvailable: Boolean,
        turnipDriverTag: String = "turnip_a8xx_v26.1",
        armCircuitBreaker: Boolean = false
    ): VulkanHandoffDecision {
        val tripped = context != null && GpuCircuitBreaker.isTripped(context, containerId)
        val driverCompatible = isTurnipDriverCompatible(caps.gpuFamily, turnipDriverTag)
        val check7Ok = vulkanAvailable && caps.isVulkan11OrHigher && driverCompatible && !tripped

        if (!check7Ok || requestedWrapper == WineDxWrapperOption.WINED3D_OPENGL) {
            val env = linkedMapOf(
                "PROTON_USE_WINED3D" to "1",
                "WINE_D3D_CONFIG" to "renderer=gl",
                "WINEDLLOVERRIDES" to WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES
            )
            val reason = when {
                tripped -> "Circuit breaker tripped -> safe WineD3D OpenGL fallback"
                !driverCompatible -> "Incompatible driver '$turnipDriverTag' for ${caps.gpuFamily.label} -> WineD3D OpenGL"
                !vulkanAvailable -> "Vulkan unavailable -> WineD3D OpenGL"
                else -> "WineD3D OpenGL selected"
            }
            return VulkanHandoffDecision(
                check7Passed = false,
                activeD3dRoute = D3dTranslatorRoute.WINED3D_OPENGL,
                useZinkOpenGlOverVulkan = false,
                circuitBreakerTripped = tripped,
                envOverrides = env,
                summary = reason
            )
        }

        if (armCircuitBreaker && context != null) {
            GpuCircuitBreaker.armVulkanLaunch(context, containerId)
        }

        val useZink = caps.isVulkan13OrHigher && requestedWrapper != WineDxWrapperOption.DXVK_SAREK
        val activeRoute = if (useZink) D3dTranslatorRoute.DXVK_ZINK else D3dTranslatorRoute.DXVK_SAREK
        val bcnPolicy = computeBcnWrapperPolicy(caps.gpuFamily)
        val env = linkedMapOf(
            "MESA_VK_WSI_PRESENT_MODE" to "mailbox",
            "DXVK_ASYNC" to "1"
        )
        if (useZink) {
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["GALLIUM_DRIVER"] = "zink"
            env["ZINK_DESCRIPTORS"] = "lazy"
        }
        applyBcnWrapperEnvironment(bcnPolicy, env)

        return VulkanHandoffDecision(
            check7Passed = true,
            activeD3dRoute = activeRoute,
            useZinkOpenGlOverVulkan = useZink,
            circuitBreakerTripped = false,
            envOverrides = env,
            summary = "Check #7->#8 Handoff: ${activeRoute.label} (${bcnPolicy.summary})"
        )
    }

    /**
     * Enables Wine 10/11 & Proton 10/11 Vulkan 1.4 dynamic state extensions (reducing shader stutter)
     * and X11 child-window Vulkan presentation when Check #7 confirms hardware Vulkan support.
     */
    fun applyVulkan14AndX11ChildWindowEnv(
        caps: VulkanCapabilities,
        check7Passed: Boolean,
        env: MutableMap<String, String>,
        forceSafeMode: Boolean = false
    ) {
        if (!check7Passed || forceSafeMode || !caps.isVulkan11OrHigher) {
            env.remove("SNAPVM_VK_DYNAMIC_STATE")
            env.remove("WINE_VK_DYNAMIC_STATE")
            env.remove("SNAPVM_X11_CHILD_VULKAN")
            env.remove("WINE_VK_CHILD_WINDOW")
            env.remove("SNAPVM_VK_API_TARGET")
            return
        }
        env["SNAPVM_VK_DYNAMIC_STATE"] = "1"
        env["WINE_VK_DYNAMIC_STATE"] = if (caps.isVulkan13OrHigher) "1" else "0"
        env["SNAPVM_X11_CHILD_VULKAN"] = "1"
        env["WINE_VK_CHILD_WINDOW"] = "1"
        if (caps.isVulkan14Capable) {
            env["SNAPVM_VK_API_TARGET"] = "1.4"
        }
        env.putIfAbsent("MESA_VK_WSI_PRESENT_MODE", "mailbox")
    }

    fun writeTailoredDxvkConf(
        prefixDir: File,
        caps: VulkanCapabilities,
        performanceCores: Int = 4,
        enableAsync: Boolean = true,
        maxFrameLatency: Int = 1
    ): File {
        val compilerThreads = (performanceCores - 1).coerceIn(1, 4)
        val gplSetting = if (caps.hasGraphicsPipelineLibrary) "Auto" else "False"
        val shaderCacheDir = File(prefixDir, ".shader_cache").apply { mkdirs() }
        val text = buildString {
            appendLine("# Auto-generated by SnapVM Studio VulkanCapabilityProber")
            appendLine("dxvk.enableGraphicsPipelineLibrary = $gplSetting")
            appendLine("dxvk.enableAsync = ${if (enableAsync) "True" else "False"}")
            appendLine("dxvk.numCompilerThreads = $compilerThreads")
            appendLine("dxgi.maxFrameLatency = ${maxFrameLatency.coerceIn(1, 4)}")
            appendLine("d3d9.maxFrameLatency = ${maxFrameLatency.coerceIn(1, 4)}")
            if (caps.gpuFamily == GpuFamily.MALI_IMMORTALIS) {
                appendLine("dxvk.allowFse = False")
                appendLine("d3d11.cachedDynamicResources = a")
            }
            if (caps.gpuFamily == GpuFamily.ADRENO_8XX) {
                appendLine("dxvk.zeroMappedMemory = True")
            }
            appendLine("# Shader cache path: ${shaderCacheDir.absolutePath}")
        }
        val confFile = File(prefixDir, "dxvk.conf")
        ContainerLockManager.atomicWriteText(confFile, text)
        return confFile
    }

    fun getShaderCacheDir(prefixDir: File): File =
        File(prefixDir, ".shader_cache").apply { mkdirs() }

    internal fun readSystemProperty(key: String): String? = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val getMethod = clazz.getMethod("get", String::class.java, String::class.java)
        (getMethod.invoke(null, key, "") as? String)?.trim()?.takeIf {
            it.isNotBlank() && !it.equals("unknown", ignoreCase = true)
        }
    }.getOrNull()

    private fun detectHostGpuString(): String {
        val eglRenderer = runCatching { VulkanDriverManager.queryEglGlRendererString() }.getOrNull()
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null
        val boardPlatform = readSystemProperty("ro.board.platform")
        val propSocModel = readSystemProperty("ro.soc.model")
        val props = listOf(
            eglRenderer,
            socModel,
            propSocModel,
            boardPlatform,
            Build.BOARD,
            Build.HARDWARE,
            Build.MODEL
        ).filter { !it.isNullOrBlank() && !it.equals("unknown", ignoreCase = true) }
            .distinct()
        return props.joinToString(" ").ifBlank { "Generic Mobile GPU" }
    }
}
