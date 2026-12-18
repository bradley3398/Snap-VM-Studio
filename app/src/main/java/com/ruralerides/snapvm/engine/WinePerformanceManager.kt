package com.ruralerides.snapvm.engine

import android.content.Context
import org.json.JSONObject
import java.io.File

data class WinePerformanceConfig(
    val dynarecEnabled: Boolean = true,
    val dynarecBigBlock: Int = 2, // 0=off, 1=conservative, 2=aggressive
    val dynarecStrongMem: Int = 1, // 0=off, 1=normal, 2=strict
    val dynarecSafeFlags: Int = 1, // 0=off, 1=on
    val box64Log: Int = 1, // 0=none, 1=info, 2=debug
    val dxvkHud: String = "fps,gpuload", // off, fps, full, etc.
    val cpuAffinityMask: String = "0xf", // default all 4 cores
    val gpuDriverPreset: String = "turnip_adreno"
)

object WinePerformanceManager {
    private const val PREFS_NAME = "snapvm_wine_performance_prefs"
    private const val KEY_CONFIG = "wine_perf_config_json"

    fun loadConfig(context: Context): WinePerformanceConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_CONFIG, null) ?: return WinePerformanceConfig()
        return runCatching {
            val json = JSONObject(jsonStr)
            WinePerformanceConfig(
                dynarecEnabled = json.optBoolean("dynarecEnabled", true),
                dynarecBigBlock = json.optInt("dynarecBigBlock", 2),
                dynarecStrongMem = json.optInt("dynarecStrongMem", 1),
                dynarecSafeFlags = json.optInt("dynarecSafeFlags", 1),
                box64Log = if (json.has("box64Log")) json.optInt("box64Log", 1) else json.optInt("dynarecLog", 1),
                dxvkHud = json.optString("dxvkHud", "fps,gpuload"),
                cpuAffinityMask = json.optString("cpuAffinityMask", "0xf"),
                gpuDriverPreset = json.optString("gpuDriverPreset", "turnip_adreno")
            )
        }.getOrDefault(WinePerformanceConfig())
    }

    fun saveConfig(context: Context, config: WinePerformanceConfig) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = JSONObject().apply {
            put("dynarecEnabled", config.dynarecEnabled)
            put("dynarecBigBlock", config.dynarecBigBlock)
            put("dynarecStrongMem", config.dynarecStrongMem)
            put("dynarecSafeFlags", config.dynarecSafeFlags)
            put("box64Log", config.box64Log)
            put("dxvkHud", config.dxvkHud)
            put("cpuAffinityMask", config.cpuAffinityMask)
            put("gpuDriverPreset", config.gpuDriverPreset)
        }
        prefs.edit().putString(KEY_CONFIG, json.toString()).apply()
    }

    fun applyToEnvironment(config: WinePerformanceConfig, envMap: MutableMap<String, String>) {
        envMap["BOX64_DYNAREC"] = if (config.dynarecEnabled) "1" else "0"
        envMap["BOX64_DYNAREC_BIGBLOCK"] = config.dynarecBigBlock.toString()
        envMap["BOX64_DYNAREC_STRONGMEM"] = config.dynarecStrongMem.toString()
        envMap["BOX64_DYNAREC_SAFEFLAGS"] = config.dynarecSafeFlags.toString()
        envMap["BOX64_LOG"] = config.box64Log.toString()
        if (config.dxvkHud.isNotBlank() && config.dxvkHud != "off") {
            envMap["DXVK_HUD"] = config.dxvkHud
        } else {
            envMap.remove("DXVK_HUD")
        }
        if (config.cpuAffinityMask.isNotBlank()) {
            envMap["BOX64_CPUAFFINITY"] = config.cpuAffinityMask
        }
    }

    fun applyRuntimeSpeedups(
        envMap: MutableMap<String, String>,
        pacerMode: SnapVmFramePacer.PacerMode = SnapVmFramePacer.PacerMode.ADAPTIVE,
        batteryTempC: Float = 34f
    ) {
        envMap.putIfAbsent("DXVK_STATE_CACHE", "1")
        envMap.putIfAbsent("DXVK_LOG_LEVEL", "none")
        envMap.putIfAbsent("VKD3D_DEBUG", "none")
        envMap.putIfAbsent("MESA_SHADER_CACHE_DISABLE", "false")
        SnapVmFramePacer.buildEnvOverrides(pacerMode, batteryTempC).forEach { (k, v) ->
            envMap.putIfAbsent(k, v)
        }
    }
}
