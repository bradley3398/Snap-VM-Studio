package com.ruralerides.snapvm.core.wine

import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Zero-Config Wine Prefix Bootstrapper & Launch Composer (`WinePrefixBootstrapper`).
 *
 * Strictly obeys `ARCHITECTURE_RULES.md` (zero third-party shell-script helpers, zero pre-boot `.reg` file writes):
 * 1. Auto-provisions new Wine prefixes on top of [ContainerStorageManager]'s deduplicated
 *    read-only base layer + lightweight writable `upper/` overlay storage.
 * 2. Prepares Windows prefix layout (`drive_c/windows/{system32,syswow64,Fonts}`,
 *    `shader_cache/{dxvk,vkd3d}`) and silent non-conflicting `WINEDLLOVERRIDES` covering:
 *    - DXVK (`d3d8,d3d9,d3d10core,d3d11,dxgi`) & VKD3D-Proton (`d3d12,d3d12core`)
 *    - VC++ Runtime hooks (`vcruntime140,vcruntime140_1,msvcp140,ucrtbase,concrt140`)
 *    - Wine Mono & Wine Gecko cache provisioning (`WINE_MONO_CACHE_DIR`, `WINE_GECKO_CACHE_DIR`)
 *    - Core fonts directory wiring (`WINE_FONT_DIR`, `FONTCONFIG_PATH`)
 * 3. Integrates [SnapAudioEngine] (AAudio low-latency Unix socket / Pulse routing) and
 *    [SnapGamepadXInputBridge] (4-slot XInput controller mapping) directly into the launch plan.
 */
class WinePrefixBootstrapper(
    private val filesDir: File,
    private val storageManager: ContainerStorageManager = ContainerStorageManager(filesDir),
    private val runtimeManager: WineRuntimeManager = WineRuntimeManager(filesDir, storageManager),
    private val profileEngine: WineProfileEngine = WineProfileEngine(filesDir)
) {
    companion object {
        const val DEFAULT_BASE_LAYER_ID = "wine_prefix_skeleton_base"

        val SILENT_DXVK_VKD3D_OVERRIDES = linkedMapOf(
            "d3d8" to "n,b",
            "d3d9" to "n,b",
            "d3d10core" to "n,b",
            "d3d11" to "n,b",
            "dxgi" to "n,b",
            "d3d12" to "n,b",
            "d3d12core" to "n,b",
            "d3dcompiler_47" to "n,b"
        )

        val SILENT_VCPP_RUNTIME_OVERRIDES = linkedMapOf(
            "vcruntime140" to "n,b",
            "vcruntime140_1" to "n,b",
            "msvcp140" to "n,b",
            "msvcp140_1" to "n,b",
            "concrt140" to "n,b",
            "ucrtbase" to "n,b"
        )

        val SILENT_MONO_GECKO_OVERRIDES = linkedMapOf(
            "mscoree" to "n,b",
            "mshtml" to "n,b"
        )
    }

    data class ProvisionedPrefix(
        val containerId: String,
        val displayName: String,
        val baseLayerId: String,
        val overlayRecord: ContainerStorageManager.ContainerOverlayRecord,
        val prefixDir: File,
        val upperDir: File,
        val fontsDir: File,
        val monoCacheDir: File,
        val geckoCacheDir: File,
        val dxvkShaderCacheDir: File,
        val vkd3dShaderCacheDir: File,
        val mergedDllOverrides: String,
        val bootstrappedAtEpochMs: Long
    )

    data class WineLaunchSpec(
        val containerId: String,
        val executablePath: String,
        val argv: List<String>,
        val env: Map<String, String>,
        val prefixDir: File,
        val displayMode: WineProfileEngine.WineDisplayDriverMode,
        val translatorMode: WineRuntimeManager.WineTranslatorMode,
        val affinity: WineProfileEngine.CpuAffinitySpec,
        val runtimeId: String?
    )

    private val sharedCachesRoot: File = File(filesDir, "wine_shared_caches")
    private val monoCacheDir: File = File(sharedCachesRoot, "mono")
    private val geckoCacheDir: File = File(sharedCachesRoot, "gecko")
    private val coreFontsCacheDir: File = File(sharedCachesRoot, "fonts")

    init {
        monoCacheDir.mkdirs()
        geckoCacheDir.mkdirs()
        coreFontsCacheDir.mkdirs()
    }

    /**
     * Auto-provisions (or opens an existing) deduplicated Wine prefix backed by
     * [ContainerStorageManager]'s read-only base + writable `upper/` overlay architecture.
     */
    fun provisionPrefix(
        containerId: String,
        displayName: String = containerId,
        runtime: WineRuntimeManager.InstalledWineRuntime? = runtimeManager.getActiveRuntime(),
        enableDxvkVkd3d: Boolean = true,
        enableVcppHooks: Boolean = true,
        enableMonoGecko: Boolean = true,
        existingCustomOverrides: String? = null
    ): ProvisionedPrefix {
        val baseLayerId = resolveOrCreateBaseLayerId(runtime)

        val record = storageManager.getContainerRecord(containerId)
            ?: storageManager.createOverlayContainer(
                containerId = containerId,
                displayName = displayName,
                baseLayerId = baseLayerId
            )

        val mergedPrefixDir = File(record.mergedPath).apply { mkdirs() }
        val upperDir = File(record.upperPath).apply { mkdirs() }

        // Provision clean directory skeleton inside upper/ & merged/ (ZERO pre-boot .reg writes!)
        val requiredSubDirs = listOf(
            "drive_c/windows/system32",
            "drive_c/windows/syswow64",
            "drive_c/windows/Fonts",
            "drive_c/users/steamuser/Documents",
            "drive_c/users/steamuser/AppData/Local",
            "drive_c/users/steamuser/AppData/Roaming",
            "dosdevices",
            "shader_cache/dxvk",
            "shader_cache/vkd3d"
        )
        for (sub in requiredSubDirs) {
            File(upperDir, sub).mkdirs()
            File(mergedPrefixDir, sub).mkdirs()
        }

        // Mirror any bundled core fonts into prefix Fonts/ inside upper/ without mutating base layer
        val prefixFontsDir = File(mergedPrefixDir, "drive_c/windows/Fonts")
        val upperFontsDir = File(upperDir, "drive_c/windows/Fonts")
        coreFontsCacheDir.listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true) || it.name.endsWith(".ttc", true)) }
            ?.forEach { fontFile ->
                val upperFont = File(upperFontsDir, fontFile.name)
                if (!upperFont.exists()) {
                    storageManager.writeOverlayFile(
                        containerId = record.containerId,
                        relativePath = "drive_c/windows/Fonts/${fontFile.name}",
                        content = fontFile.readBytes()
                    )
                }
            }

        val mergedOverrides = mergeDllOverrides(
            enableDxvkVkd3d = enableDxvkVkd3d,
            enableVcppHooks = enableVcppHooks,
            enableMonoGecko = enableMonoGecko,
            existingOverrides = existingCustomOverrides
        )

        val now = System.currentTimeMillis()
        val stampJson = JSONObject().apply {
            put("containerId", record.containerId)
            put("displayName", displayName)
            put("baseLayerId", baseLayerId)
            put("enableDxvkVkd3d", enableDxvkVkd3d)
            put("enableVcppHooks", enableVcppHooks)
            put("enableMonoGecko", enableMonoGecko)
            put("mergedDllOverrides", mergedOverrides)
            put("bootstrappedAtEpochMs", now)
        }.toString(2)
        storageManager.writeOverlayFile(
            containerId = record.containerId,
            relativePath = ".snapvm_prefix_bootstrap.json",
            content = stampJson.toByteArray(Charsets.UTF_8)
        )

        return ProvisionedPrefix(
            containerId = record.containerId,
            displayName = displayName,
            baseLayerId = baseLayerId,
            overlayRecord = record,
            prefixDir = mergedPrefixDir,
            upperDir = upperDir,
            fontsDir = prefixFontsDir,
            monoCacheDir = monoCacheDir,
            geckoCacheDir = geckoCacheDir,
            dxvkShaderCacheDir = File(mergedPrefixDir, "shader_cache/dxvk"),
            vkd3dShaderCacheDir = File(mergedPrefixDir, "shader_cache/vkd3d"),
            mergedDllOverrides = mergedOverrides,
            bootstrappedAtEpochMs = now
        )
    }

    /**
     * Composes a complete, ready-to-execute [WineLaunchSpec] integrating all Phase 1 & Phase 2
     * subsystems:
     * - [WineRuntimeManager] (Bionic Proton 11 ARM64EC + FEXCore / WowBox64 + FEX DiskCache)
     * - [WineProfileEngine] (FEX TSO/x87/Oryon/Sync/Affinity + Native Wayland / X11 toggle)
     * - [SnapDisplayHost] (zero-copy Wayland / Xlorie Unix socket env)
     * - [SnapAudioEngine] (AAudio low-latency Unix socket / Pulse env)
     * - [GpuDriverManager] (Turnip / Zink / Vortek + silicon quirk matrix)
     * - [SnapGamepadXInputBridge] (4-slot XInput bridge env & connected slot count)
     * - [SnapThermalGovernor] (dynamic shader compile thread & FPS throttling)
     */
    fun buildLaunchSpec(
        containerId: String,
        executablePath: String,
        executableArgs: List<String> = emptyList(),
        displayHost: SnapDisplayHost,
        audioEngine: SnapAudioEngine,
        gpuDriverManager: GpuDriverManager,
        gamepadBridge: SnapGamepadXInputBridge,
        thermalState: SnapThermalGovernor.ThermalGovernorState? = null,
        runtimeOverride: WineRuntimeManager.InstalledWineRuntime? = null,
        profileOverride: WineProfileEngine.PerAppWineFexProfile? = null,
        is32BitWorkload: Boolean = false,
        customOverrides: String? = null,
        gpuHardwareOverride: GpuDriverManager.GpuHardwareInfo? = null,
        gpuQuirksOverride: GpuDriverManager.GpuQuirkProfile? = null,
        cpuSysfsRoot: File = File("/sys/devices/system/cpu"),
        ntsyncDeviceFile: File = File("/dev/ntsync")
    ): WineLaunchSpec {
        val runtime = runtimeOverride ?: runtimeManager.getActiveRuntime()
        val provisioned = provisionPrefix(
            containerId = containerId,
            runtime = runtime,
            existingCustomOverrides = customOverrides
        )
        val profile = profileOverride ?: profileEngine.loadOrDefaultAppProfile(containerId, executablePath)
        val settings = profileEngine.loadContainerSettings(containerId)
        val preferWowBox64 = profile.preferWowBox64For32Bit || settings.preferWowBox64For32Bit ||
            runtimeManager.state.value.fexConfig.preferWowBox64For32Bit

        val fexConfig = runtimeManager.state.value.fexConfig.copy(
            preferWowBox64For32Bit = preferWowBox64
        )

        val env = linkedMapOf<String, String>()
        env["WINEPREFIX"] = provisioned.prefixDir.absolutePath
        env["WINEARCH"] = "win64"
        env["WINE_MONO_CACHE_DIR"] = provisioned.monoCacheDir.absolutePath
        env["WINE_GECKO_CACHE_DIR"] = provisioned.geckoCacheDir.absolutePath
        env["WINE_FONT_DIR"] = provisioned.fontsDir.absolutePath
        env["WINEDLLOVERRIDES"] = provisioned.mergedDllOverrides
        env["SNAPVM_OVERLAY_UPPER_DIR"] = provisioned.upperDir.absolutePath
        env["SNAPVM_BASE_LAYER_ID"] = provisioned.baseLayerId

        // 1. FEX 2603+ + Bionic Proton ARM64EC runtime env
        env.putAll(
            runtimeManager.buildFexRuntimeEnvironment(
                runtime = runtime,
                fexConfig = fexConfig,
                is32BitWorkload = is32BitWorkload
            )
        )

        // 2. Per-app FEXCore / Wayland vs X11 / Sync / Affinity / GPU Quirk / Thermal env
        val resolvedProfile = profileEngine.buildProfileEnvironment(
            containerId = containerId,
            prefixDir = provisioned.prefixDir,
            profile = profile,
            displayHost = displayHost,
            gpuDriverManager = gpuDriverManager,
            thermalState = thermalState,
            containerSettingsOverride = settings,
            gpuHardwareOverride = gpuHardwareOverride,
            gpuQuirksOverride = gpuQuirksOverride,
            cpuSysfsRoot = cpuSysfsRoot,
            ntsyncDeviceFile = ntsyncDeviceFile
        )
        env.putAll(resolvedProfile.env)

        // 3. SnapAudioEngine exclusive low-latency Unix socket audio routing
        env.putAll(audioEngine.buildClientEnvironment())
        env["AUDIODRIVER"] = "pulse"
        env["WINE_AUDIO_DRIVER"] = "pulse"

        // 4. SnapGamepadXInputBridge 4-slot XInput integration
        val connectedControllers = gamepadBridge.slotStates.value.count { it.connected }
        env["SNAPVM_XINPUT_ENABLED"] = "1"
        env["SNAPVM_XINPUT_MAX_SLOTS"] = SnapGamepadXInputBridge.MAX_SLOTS.toString()
        env["SNAPVM_XINPUT_CONNECTED_SLOTS"] = connectedControllers.toString()
        env["SNAPVM_XINPUT_PACKET_BYTES"] = SnapGamepadXInputBridge.XINPUT_PACKET_BYTES.toString()
        env["WINE_XINPUT_BRIDGE"] = "snapvm"
        env["SDL_GAMECONTROLLER_USE_BUTTON_LABELS"] = "0"

        val wineBin = runtime?.wineBinaryPath ?: "wine"
        val translatorMode = runtime?.resolveTranslatorMode(is32BitWorkload, preferWowBox64)
            ?: if (is32BitWorkload && preferWowBox64) {
                WineRuntimeManager.WineTranslatorMode.WOWBOX64_32BIT_FALLBACK
            } else {
                WineRuntimeManager.WineTranslatorMode.FEXCORE_ARM64EC
            }

        val argv = buildList {
            addAll(resolvedProfile.affinity.tasksetPrefix)
            add(wineBin)
            add(executablePath)
            addAll(executableArgs)
        }

        return WineLaunchSpec(
            containerId = provisioned.containerId,
            executablePath = executablePath,
            argv = argv,
            env = env,
            prefixDir = provisioned.prefixDir,
            displayMode = resolvedProfile.effectiveDisplayMode,
            translatorMode = translatorMode,
            affinity = resolvedProfile.affinity,
            runtimeId = runtime?.runtimeId
        )
    }

    /**
     * Merges silent DXVK/VKD3D, VC++, Mono/Gecko, and user custom `WINEDLLOVERRIDES` entries
     * without duplicates, letting explicit user overrides win on collisions.
     */
    fun mergeDllOverrides(
        enableDxvkVkd3d: Boolean = true,
        enableVcppHooks: Boolean = true,
        enableMonoGecko: Boolean = true,
        existingOverrides: String? = null
    ): String {
        val merged = linkedMapOf<String, String>()
        if (enableDxvkVkd3d) merged.putAll(SILENT_DXVK_VKD3D_OVERRIDES)
        if (enableVcppHooks) merged.putAll(SILENT_VCPP_RUNTIME_OVERRIDES)
        if (enableMonoGecko) merged.putAll(SILENT_MONO_GECKO_OVERRIDES)

        if (!existingOverrides.isNullOrBlank()) {
            existingOverrides.split(';').forEach { segment ->
                val trimmed = segment.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val names = trimmed.substring(0, eq).split(',')
                    val mode = trimmed.substring(eq + 1).trim()
                    names.forEach { rawName ->
                        val key = rawName.trim().lowercase(Locale.US).removeSuffix(".dll")
                        if (key.isNotEmpty() && mode.isNotEmpty()) {
                            merged[key] = mode
                        }
                    }
                }
            }
        }
        return merged.entries.joinToString(";") { (k, v) -> "$k=$v" }
    }

    private fun resolveOrCreateBaseLayerId(runtime: WineRuntimeManager.InstalledWineRuntime?): String {
        if (runtime != null && storageManager.getBaseLayer(runtime.baseLayerId) != null) {
            return runtime.baseLayerId
        }
        if (storageManager.getBaseLayer(DEFAULT_BASE_LAYER_ID) != null) {
            return DEFAULT_BASE_LAYER_ID
        }
        val skeletonDir = File(sharedCachesRoot, "prefix_skeleton_seed").apply {
            mkdirs()
            File(this, "drive_c/windows/system32").mkdirs()
            File(this, "drive_c/windows/syswow64").mkdirs()
            File(this, "drive_c/windows/Fonts").mkdirs()
            val marker = File(this, "drive_c/windows/.snapvm_proton_base")
            if (!marker.exists()) {
                FileOutputStream(marker).use { fos ->
                    fos.write("snapvm-proton-arm64ec-base-v1\n".toByteArray(Charsets.UTF_8))
                    fos.fd.sync()
                }
            }
        }
        val registered = storageManager.registerReadOnlyBaseLayer(
            layerId = DEFAULT_BASE_LAYER_ID,
            displayName = "SnapVM Proton ARM64EC Prefix Base",
            kind = ContainerStorageManager.LayerKind.WINE_PROTON_RUNTIME,
            sourceDir = skeletonDir
        )
        return registered.layerId
    }
}
