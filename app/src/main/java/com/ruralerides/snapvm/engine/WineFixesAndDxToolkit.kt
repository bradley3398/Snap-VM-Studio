package com.ruralerides.snapvm.engine

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live DirectX Diagnostics (`dxdiag`), DirectX DLL Matrix Audit, Renderer Switcher,
 * and 1-Tap Real Wine Prefix Fixes Toolkit.
 *
 * Every operation reads or modifies real files inside `<prefixDir>` (`user.reg`, `system.reg`,
 * `dxvk.conf`, `drive_c/windows/system32`, `drive_c/windows/syswow64`, `drive_c/dxdiag_report.txt`)
 * and `<filesDir>` (downloaded DXVK / DXVK-GPLAsync / VKD3D-Proton / D8VK / CNC-DDraw / FAudio packs).
 */
object WineFixesAndDxToolkit {

    data class DxDllAuditEntry(
        val dllName: String,
        val apiLabel: String,
        val inSystem32: Boolean,
        val inSyswow64: Boolean,
        val system32SizeKb: Long,
        val overrideMode: String,
        val nativePackAvailable: Boolean,
        val nativePackSource: String
    ) {
        val isHealthy: Boolean
            get() = inSystem32 || inSyswow64 || overrideMode == "builtin" || overrideMode == "b"
    }

    data class ParsedDxDiagReport(
        val reportFilePath: String,
        val lastModifiedMs: Long,
        val directXVersion: String,
        val operatingSystem: String,
        val processor: String,
        val memory: String,
        val displayCardName: String,
        val displayMemory: String,
        val displayDriver: String,
        val soundDevice: String,
        val rawExcerpt: String
    )

    data class DxDiagSnapshot(
        val containerName: String,
        val windowsVersion: String,
        val activeGraphicsDriver: String,
        val activeDxWrapper: String,
        val activeRendererBackend: String,
        val spoofedGpuName: String,
        val videoMemoryMb: Int,
        val dxvkAsyncEnabled: Boolean,
        val dxvkConfExists: Boolean,
        val dxvkConfPreview: String,
        val systemRegKb: Long,
        val userRegKb: Long,
        val installedPacks: List<String>,
        val dllMatrix: List<DxDllAuditEntry>,
        val parsedDxDiagReport: ParsedDxDiagReport?,
        val registryBackupCount: Int,
        val latestBackupLabel: String?
    )

    data class DxToolAction(
        val id: String,
        val title: String,
        val subtitle: String,
        val command: String,
        val category: String,
        val badge: String
    )

    enum class DxRendererPreset(
        val id: String,
        val title: String,
        val subtitle: String,
        val wrapper: WineDxWrapperOption,
        val backend: String,
        val dllOverrides: Map<String, String>
    ) {
        DXVK_GPLASYNC_RECOMMENDED(
            id = "dxvk_gplasync",
            title = "DXVK-GPLAsync 2.x (Recommended)",
            subtitle = "Zero-stutter DirectX 8/9/10/11 over Vulkan 1.3 with async shader compilation",
            wrapper = WineDxWrapperOption.DXVK_GPLASYNC,
            backend = "vulkan",
            dllOverrides = linkedMapOf(
                "d3d8" to "native,builtin",
                "d3d9" to "native,builtin",
                "d3d10core" to "native,builtin",
                "d3d11" to "native,builtin",
                "dxgi" to "native,builtin"
            )
        ),
        DXVK_LEGACY_COMPAT(
            id = "dxvk_legacy",
            title = "DXVK 1.10.3 / Sarek (Vulkan 1.1 Safe)",
            subtitle = "Maximum compatibility for older Adreno 6xx, Mali & Vulkan 1.1 GPUs",
            wrapper = WineDxWrapperOption.DXVK_SAREK,
            backend = "vulkan",
            dllOverrides = linkedMapOf(
                "d3d9" to "native,builtin",
                "d3d10core" to "native,builtin",
                "d3d11" to "native,builtin",
                "dxgi" to "native,builtin"
            )
        ),
        VKD3D_PROTON_DX12(
            id = "vkd3d_dx12",
            title = "VKD3D-Proton DX12 + DXVK",
            subtitle = "Full DirectX 12 (d3d12/d3d12core) + DX9–11 Vulkan translation stack",
            wrapper = WineDxWrapperOption.VKD3D_PROTON,
            backend = "vulkan",
            dllOverrides = linkedMapOf(
                "d3d9" to "native,builtin",
                "d3d10core" to "native,builtin",
                "d3d11" to "native,builtin",
                "d3d12" to "native,builtin",
                "d3d12core" to "native,builtin",
                "dxgi" to "native,builtin"
            )
        ),
        WINED3D_VULKAN(
            id = "wined3d_vulkan",
            title = "WineD3D Vulkan (Built-in)",
            subtitle = "Wine's native Vulkan D3D backend — balanced for productivity & mixed 2D/3D apps",
            wrapper = WineDxWrapperOption.WINED3D_VULKAN,
            backend = "vulkan",
            dllOverrides = linkedMapOf(
                "d3d9" to "builtin",
                "d3d10core" to "builtin",
                "d3d11" to "builtin",
                "dxgi" to "builtin"
            )
        ),
        WINED3D_OPENGL_SAFE(
            id = "wined3d_gl",
            title = "WineD3D OpenGL (Safe Mode)",
            subtitle = "Built-in OpenGL Direct3D renderer — safest fallback for installers & Office",
            wrapper = WineDxWrapperOption.WINED3D_OPENGL,
            backend = "gl",
            dllOverrides = linkedMapOf(
                "d3d8" to "builtin",
                "d3d9" to "builtin",
                "d3d10core" to "builtin",
                "d3d11" to "builtin",
                "dxgi" to "builtin"
            )
        ),
        CLASSIC_DDRAW_D8VK(
            id = "classic_ddraw",
            title = "CNC-DDraw + D8VK (Retro 90s/2000s)",
            subtitle = "Fixes DirectDraw 1–7 & Direct3D 8 classic Windows 95/98/XP titles",
            wrapper = WineDxWrapperOption.CNC_DDRAW,
            backend = "gl",
            dllOverrides = linkedMapOf(
                "ddraw" to "native,builtin",
                "d3d8" to "native,builtin",
                "d3dimm" to "native,builtin"
            )
        )
    }

    enum class WineQuickFixId(
        val title: String,
        val subtitle: String,
        val category: String
    ) {
        DEPLOY_INSTALLED_DX_DLLS(
            title = "Deploy Downloaded DirectX & Audio DLLs",
            subtitle = "Copies installed DXVK / DXVK-GPLAsync / VKD3D / D8VK / CNC-DDraw / NVAPI / OpenAL DLLs into this prefix",
            category = "DirectX & GPU"
        ),
        FIX_BLACK_SCREEN_DDRAW(
            title = "Fix Black Screen & DirectDraw Flicker",
            subtitle = "Enables FBO offscreen rendering, disables StrictDrawOrdering, and tunes DirectDraw/D3D registry keys",
            category = "DirectX & GPU"
        ),
        FIX_AUDIO_CRACKLING(
            title = "Fix Audio Crackling & Missing Sound",
            subtitle = "Locks DirectSound 48 kHz / 60 ms buffer, configures PulseAudio/ALSA & XAudio2/OpenAL overrides",
            category = "Audio & Input"
        ),
        FIX_MISSING_FONTS_UI(
            title = "Fix Missing Fonts & Garbled UI Text",
            subtitle = "Applies Microsoft FontSubstitutes (Segoe UI, Arial, Tahoma, Calibri, CJK) and ClearType smoothing",
            category = "UI & Compatibility"
        ),
        FIX_HTTPS_TLS_NETWORK(
            title = "Fix HTTPS / TLS & Online Login Errors",
            subtitle = "Enables TLS 1.2/1.3 SecureProtocols, clears Offline Mode, and configures Schannel/WinHTTP overrides",
            category = "Network & Launchers"
        ),
        FIX_MOUSE_CAPTURE_3D(
            title = "Fix 3D Game Mouse Lock & Camera Spin",
            subtitle = "Sets GrabFullscreen=Y, UseTakeFocus=Y, and DirectInput MouseWarpOverride=force",
            category = "Audio & Input"
        ),
        FIX_HIGH_RAM_LAA_VRAM(
            title = "Unlock 4 GB+ VRAM & Large Address Aware",
            subtitle = "Enables LAA + Box64 MMAP32 and sets 4096 MB VRAM reporting in dxvk.conf & Direct3D registry",
            category = "Performance"
        ),
        FIX_DOTNET_COM_INSTALLERS(
            title = "Repair .NET / Mono, COM & Installer Locks",
            subtitle = "Clears stale Windows Temp/.lock files, suppresses WineDbg crash popups & restores OLE/Mono/Gecko overrides",
            category = "UI & Compatibility"
        ),
        CLEAN_SHADER_CACHES_OPTIMIZE_DXVK(
            title = "Rebuild Shader Caches & DXVK Async Tuning",
            subtitle = "Clears corrupted DXVK/Mesa/VKD3D shader caches and rewrites clean async dxvk.conf",
            category = "Performance"
        ),
        BACKUP_REGISTRY_HIVES(
            title = "Backup Prefix Registry (system/user.reg)",
            subtitle = "Saves a timestamped snapshot of system.reg, user.reg, and userdef.reg before making tweaks",
            category = "Maintenance"
        ),
        RESTORE_LATEST_REGISTRY_BACKUP(
            title = "Restore Latest Registry Backup",
            subtitle = "Rolls back system.reg, user.reg, and userdef.reg from the newest prefix registry backup",
            category = "Maintenance"
        )
    }

    data class WineFixResult(
        val success: Boolean,
        val title: String,
        val summary: String,
        val updatedConfig: WineContainerConfig? = null
    )

    val DX_TOOL_ACTIONS: List<DxToolAction> = listOf(
        DxToolAction(
            id = "dxdiag_gui",
            title = "DirectX Diagnostic Tool (dxdiag.exe)",
            subtitle = "Launch full Windows DirectX 9/10/11/12, Display, Sound & Input inspector",
            command = "dxdiag.exe",
            category = "DirectX",
            badge = "GUI"
        ),
        DxToolAction(
            id = "dxdiag_export",
            title = "Generate Live dxdiag Report (/t C:\\dxdiag_report.txt)",
            subtitle = "Runs dxdiag.exe silently and exports a real report readable right inside this sheet",
            command = "dxdiag.exe /t C:\\dxdiag_report.txt",
            category = "DirectX",
            badge = "EXPORT"
        ),
        DxToolAction(
            id = "wmic_gpu",
            title = "DirectX GPU & VRAM Probe (wmic)",
            subtitle = "Queries Win32_VideoController adapter name, reported VRAM & driver version",
            command = "cmd.exe /k wmic path win32_VideoController get Name,AdapterRAM,DriverVersion",
            category = "DirectX",
            badge = "PROBE"
        ),
        DxToolAction(
            id = "winecfg",
            title = "Wine Configuration (winecfg.exe)",
            subtitle = "Configure Windows version, DLL overrides, Graphics DPI, Drives & Audio",
            command = "winecfg.exe",
            category = "Core Tools",
            badge = "CONFIG"
        ),
        DxToolAction(
            id = "joy_cpl",
            title = "Game Controllers & DirectInput (joy.cpl)",
            subtitle = "Test connected Bluetooth/USB gamepads, triggers, and XInput axes",
            command = "control.exe joy.cpl",
            category = "DirectX",
            badge = "INPUT"
        ),
        DxToolAction(
            id = "mmsys_cpl",
            title = "DirectSound & Audio Settings (mmsys.cpl)",
            subtitle = "Verify Wine PulseAudio / ALSA output devices & test playback",
            command = "control.exe mmsys.cpl",
            category = "DirectX",
            badge = "AUDIO"
        ),
        DxToolAction(
            id = "desk_cpl",
            title = "Display & Resolution Properties (desk.cpl)",
            subtitle = "Inspect desktop display adapter, color depth & Windows visual themes",
            command = "control.exe desk.cpl",
            category = "DirectX",
            badge = "DISPLAY"
        ),
        DxToolAction(
            id = "regedit",
            title = "Registry Editor (regedit.exe)",
            subtitle = "Browse and edit HKCU\\Software\\Wine, Direct3D & Installed Software keys",
            command = "regedit.exe",
            category = "Core Tools",
            badge = "ADMIN"
        ),
        DxToolAction(
            id = "taskmgr",
            title = "Windows Task Manager (taskmgr.exe)",
            subtitle = "Inspect active Wine Windows processes, threads, and kill hung apps",
            command = "taskmgr.exe",
            category = "Core Tools",
            badge = "MONITOR"
        ),
        DxToolAction(
            id = "oleview",
            title = "OLE / COM & DirectShow Viewer (oleview.exe)",
            subtitle = "Inspect registered COM classes, ActiveX controls & DirectShow filters",
            command = "oleview.exe",
            category = "Diagnostics",
            badge = "COM"
        ),
        DxToolAction(
            id = "env_dump",
            title = "Wine / Box64 / Vulkan Env Dump (cmd set)",
            subtitle = "Show live WINEDLLOVERRIDES, DXVK, MESA, VK_ICD & BOX64 variables",
            command = "cmd.exe /k set",
            category = "Diagnostics",
            badge = "CLI"
        ),
        DxToolAction(
            id = "wineboot_update",
            title = "Refresh Prefix & DLLs (wineboot -u)",
            subtitle = "Safely re-syncs Wine prefix system DLLs, registry hives & shell folders",
            command = "wineboot.exe -u",
            category = "Core Tools",
            badge = "REPAIR"
        ),
        DxToolAction(
            id = "appwiz_cpl",
            title = "Programs & Features (appwiz.cpl)",
            subtitle = "Manage installed Windows applications, MSI packages & Wine Mono/Gecko",
            command = "control.exe appwiz.cpl",
            category = "Core Tools",
            badge = "APPS"
        ),
        DxToolAction(
            id = "systeminfo",
            title = "Windows System Info (systeminfo.exe)",
            subtitle = "Full Windows NT version, memory, hotfix & architecture summary",
            command = "cmd.exe /k systeminfo.exe",
            category = "Diagnostics",
            badge = "CLI"
        )
    )

    private val CORE_DX_DLL_SPECS: List<Pair<String, String>> = listOf(
        "d3d8.dll" to "Direct3D 8 (D8VK / DXVK)",
        "d3d9.dll" to "Direct3D 9 (DXVK / WineD3D)",
        "d3d10core.dll" to "Direct3D 10 Core (DXVK)",
        "d3d11.dll" to "Direct3D 11 (DXVK)",
        "d3d12.dll" to "Direct3D 12 (VKD3D-Proton)",
        "d3d12core.dll" to "Direct3D 12 Core (VKD3D)",
        "dxgi.dll" to "DXGI Adapter / Swapchain",
        "ddraw.dll" to "DirectDraw 2D (CNC-DDraw)",
        "d3dcompiler_43.dll" to "HLSL Compiler 43",
        "d3dcompiler_47.dll" to "HLSL Compiler 47",
        "d3dx9_43.dll" to "D3DX9 Extensions",
        "xaudio2_7.dll" to "XAudio2 2.7 (FAudio)",
        "xinput1_3.dll" to "XInput 1.3 Gamepad",
        "xinput1_4.dll" to "XInput 1.4 Gamepad",
        "openal32.dll" to "OpenAL 3D Audio",
        "nvapi64.dll" to "DXVK-NVAPI (64-bit)",
        "vulkan-1.dll" to "Windows Vulkan Loader",
        "opengl32.dll" to "OpenGL / Zink Bridge"
    )

    private val NATIVE_PACK_DIRS: List<Pair<String, String>> = listOf(
        "wine_dxvk_gplasync" to "DXVK-GPLAsync",
        "wine_dxvk_sarek" to "DXVK-Sarek (Vulkan 1.1)",
        "wine_dxvk" to "DXVK 2.5.3",
        "wine_dxvk_legacy" to "DXVK 1.10.3 Legacy",
        "wine_vkd3d" to "VKD3D-Proton DX12",
        "wine_d7vk" to "D7VK (D3D3–7 Vulkan)",
        "wine_d8vk_ddraw" to "CNC-DDraw / D8VK",
        "wine_dxvk_nvapi" to "DXVK-NVAPI",
        "wine_faudio_openal" to "FAudio / OpenAL",
        "wine_zink_mesa" to "Mesa Zink GL",
        "wine_turnip_a8xx" to "Turnip A8xx Vulkan ICD",
        "wine_turnip_vk" to "Turnip Vulkan ICD"
    )

    fun inspectDirectXEnvironment(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig
    ): DxDiagSnapshot {
        val sys32 = File(prefixDir, "drive_c/windows/system32")
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64")

        val installedPackNames = mutableListOf<String>()
        val availablePackDlls = mutableMapOf<String, String>()
        NATIVE_PACK_DIRS.forEach { (dirName, label) ->
            val dir = File(filesDir, dirName)
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                val files = dir.walkTopDown()
                    .onEnter { !Files.isSymbolicLink(it.toPath()) }
                    .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.length() > 1024L }
                    .toList()
                if (files.isNotEmpty()) {
                    installedPackNames.add(label)
                    files.filter { it.name.endsWith(".dll", ignoreCase = true) }.forEach { dll ->
                        availablePackDlls.putIfAbsent(dll.name.lowercase(Locale.ROOT), label)
                    }
                }
            }
        }

        val effectiveOverrides = buildEffectiveOverridesMap(config)
        val dllMatrix = CORE_DX_DLL_SPECS.map { (dllName, apiLabel) ->
            val f64 = findFileCaseInsensitive(sys32, dllName)
            val f32 = findFileCaseInsensitive(syswow64, dllName)
            val key = WineDllCatalog.normalizeOverrideKey(dllName)
            val overrideMode = effectiveOverrides[key] ?: "builtin"
            val packSource = availablePackDlls[dllName.lowercase(Locale.ROOT)] ?: ""
            DxDllAuditEntry(
                dllName = dllName,
                apiLabel = apiLabel,
                inSystem32 = f64 != null,
                inSyswow64 = f32 != null,
                system32SizeKb = (f64?.length() ?: 0L) / 1024L,
                overrideMode = overrideMode,
                nativePackAvailable = packSource.isNotEmpty(),
                nativePackSource = packSource
            )
        }

        val dxvkConfFile = File(prefixDir, "dxvk.conf")
        val dxvkConfText = if (dxvkConfFile.isFile) {
            runCatching { dxvkConfFile.readText() }.getOrDefault("")
        } else {
            ""
        }
        val sysReg = File(prefixDir, "system.reg")
        val userReg = File(prefixDir, "user.reg")
        val card = config.gpuSpoofCard()

        val reportFile = findFileCaseInsensitive(File(prefixDir, "drive_c"), "dxdiag_report.txt")
        val parsedReport = reportFile?.let { parseDxDiagReportFile(it) }

        val backupDirs = listOf(
            File(prefixDir, "snapvm_reg_backups"),
            File(prefixDir, WineEngineFutureGuard.REG_BACKUPS_DIR_NAME)
        ).flatMap { root ->
            root.listFiles()
                ?.filter { it.isDirectory && (File(it, "user.reg").isFile || File(it, "system.reg").isFile) }
                .orEmpty()
        }.sortedByDescending { it.lastModified() }

        return DxDiagSnapshot(
            containerName = config.name,
            windowsVersion = config.windowsVersion,
            activeGraphicsDriver = config.graphicsDriver.label,
            activeDxWrapper = config.dxWrapper.label,
            activeRendererBackend = config.d3dRendererBackend,
            spoofedGpuName = card.name,
            videoMemoryMb = config.videoMemorySizeMb,
            dxvkAsyncEnabled = dxvkConfText.contains("dxvk.enableAsync = True", ignoreCase = true) ||
                config.dxWrapper == WineDxWrapperOption.DXVK_GPLASYNC,
            dxvkConfExists = dxvkConfFile.isFile,
            dxvkConfPreview = dxvkConfText.lines().filter { it.isNotBlank() }.take(10).joinToString("\n"),
            systemRegKb = if (sysReg.isFile) sysReg.length() / 1024L else 0L,
            userRegKb = if (userReg.isFile) userReg.length() / 1024L else 0L,
            installedPacks = installedPackNames,
            dllMatrix = dllMatrix,
            parsedDxDiagReport = parsedReport,
            registryBackupCount = backupDirs.size,
            latestBackupLabel = backupDirs.firstOrNull()?.name
        )
    }

    fun parseDxDiagReportFile(reportFile: File): ParsedDxDiagReport? {
        if (!reportFile.isFile || reportFile.length() <= 16L) return null
        val text = runCatching { reportFile.readText(Charsets.UTF_8) }.getOrElse {
            runCatching { reportFile.readText(Charsets.ISO_8859_1) }.getOrNull()
        } ?: return null
        if (text.isBlank()) return null

        fun extractValue(vararg keys: String): String {
            for (line in text.lineSequence()) {
                val trimmed = line.trim()
                for (key in keys) {
                    if (trimmed.startsWith(key, ignoreCase = true)) {
                        val value = trimmed.substringAfter(':', "").trim()
                        if (value.isNotEmpty()) return value
                    }
                }
            }
            return "Unknown"
        }

        return ParsedDxDiagReport(
            reportFilePath = reportFile.absolutePath,
            lastModifiedMs = reportFile.lastModified(),
            directXVersion = extractValue("DirectX Version"),
            operatingSystem = extractValue("Operating System"),
            processor = extractValue("Processor"),
            memory = extractValue("Memory"),
            displayCardName = extractValue("Card name", "Device Name"),
            displayMemory = extractValue("Display Memory", "Dedicated Memory"),
            displayDriver = extractValue("Driver Name", "Driver Version"),
            soundDevice = extractValue("Description"),
            rawExcerpt = text.lines().take(40).joinToString("\n")
        )
    }

    fun applyDxRendererPreset(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        preset: DxRendererPreset
    ): WineFixResult {
        val mergedOverrides = LinkedHashMap(config.customDllOverrides)
        preset.dllOverrides.forEach { (k, v) -> mergedOverrides[k] = v }

        val updatedConfig = config.copy(
            dxWrapper = preset.wrapper,
            d3dRendererBackend = preset.backend,
            customDllOverrides = mergedOverrides
        )

        var deployedCount = 0
        when (preset) {
            DxRendererPreset.DXVK_GPLASYNC_RECOMMENDED -> {
                deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_gplasync"), prefixDir)
                if (deployedCount == 0) {
                    deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                }
            }
            DxRendererPreset.DXVK_LEGACY_COMPAT -> {
                deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_sarek"), prefixDir)
                if (deployedCount == 0) {
                    deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_legacy"), prefixDir)
                }
                if (deployedCount == 0) {
                    deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                }
            }
            DxRendererPreset.VKD3D_PROTON_DX12 -> {
                deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_gplasync"), prefixDir)
                    .takeIf { it > 0 } ?: deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_vkd3d"), prefixDir)
            }
            DxRendererPreset.CLASSIC_DDRAW_D8VK -> {
                deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_d7vk"), prefixDir)
                deployedCount += deployPackDllsIntoPrefix(File(filesDir, "wine_d8vk_ddraw"), prefixDir)
            }
            DxRendererPreset.WINED3D_VULKAN,
            DxRendererPreset.WINED3D_OPENGL_SAFE -> Unit
        }

        WineContainerConfigStore.save(filesDir, updatedConfig)
        WineContainerConfigStore.applyConfigToPrefix(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = updatedConfig,
            context = null,
            writeUserReg = true
        )

        val deployNote = if (deployedCount > 0) {
            " Deployed $deployedCount native DLL(s) into system32/syswow64."
        } else if (preset == DxRendererPreset.WINED3D_VULKAN || preset == DxRendererPreset.WINED3D_OPENGL_SAFE) {
            " Using built-in WineD3D libraries."
        } else {
            " Overrides & dxvk.conf updated (download matching pack in Binaries tab if not yet installed)."
        }

        return WineFixResult(
            success = true,
            title = "Applied ${preset.title}",
            summary = "Saved container config, dxvk.conf, and user.reg.$deployNote",
            updatedConfig = updatedConfig
        )
    }

    fun applyWineFix(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        fixId: WineQuickFixId
    ): WineFixResult {
        prefixDir.mkdirs()
        File(prefixDir, "drive_c/windows/system32").mkdirs()
        File(prefixDir, "drive_c/windows/syswow64").mkdirs()

        return when (fixId) {
            WineQuickFixId.DEPLOY_INSTALLED_DX_DLLS -> {
                val packOrder = listOf(
                    "wine_dxvk_legacy",
                    "wine_dxvk_sarek",
                    "wine_dxvk",
                    "wine_dxvk_gplasync",
                    "wine_vkd3d",
                    "wine_d7vk",
                    "wine_d8vk_ddraw",
                    "wine_dxvk_nvapi",
                    "wine_faudio_openal"
                )
                val deployedNames = LinkedHashSet<String>()
                var totalCopied = 0
                packOrder.forEach { dirName ->
                    val copied = deployPackDllsIntoPrefixCollectNames(File(filesDir, dirName), prefixDir)
                    totalCopied += copied.size
                    deployedNames.addAll(copied)
                }
                val mergedOverrides = LinkedHashMap(config.customDllOverrides)
                deployedNames.forEach { dllName ->
                    val key = WineDllCatalog.normalizeOverrideKey(dllName)
                    if (key.isNotEmpty()) {
                        mergedOverrides[key] = "native,builtin"
                    }
                }
                val updated = config.copy(customDllOverrides = mergedOverrides)
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                if (totalCopied > 0) {
                    WineFixResult(
                        success = true,
                        title = fixId.title,
                        summary = "Deployed $totalCopied native DLL file(s) (${deployedNames.take(6).joinToString(", ")}) and updated WINEDLLOVERRIDES.",
                        updatedConfig = updated
                    )
                } else {
                    WineFixResult(
                        success = false,
                        title = fixId.title,
                        summary = "No downloaded DXVK/VKD3D/D8VK/OpenAL packs found yet. Download packs in the Wine Binaries tab first.",
                        updatedConfig = updated
                    )
                }
            }

            WineQuickFixId.FIX_BLACK_SCREEN_DDRAW -> {
                val mergedOverrides = LinkedHashMap(config.customDllOverrides).apply {
                    put("ddraw", "native,builtin")
                }
                val updated = config.copy(
                    offscreenRenderingMode = "fbo",
                    strictShaderMath = false,
                    alwaysOffscreen = true,
                    csmtEnabled = true,
                    customDllOverrides = mergedOverrides
                )
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                appendRegistrySectionIfMissing(
                    File(prefixDir, "user.reg"),
                    "[Software\\\\Wine\\\\Direct3D]",
                    listOf(
                        "\"UseGLSL\"=\"enabled\"",
                        "\"DirectDrawRenderer\"=\"opengl\"",
                        "\"OffscreenRenderingMode\"=\"fbo\"",
                        "\"StrictDrawOrdering\"=\"disabled\"",
                        "\"AlwaysOffscreen\"=\"enabled\""
                    )
                )
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Applied FBO offscreen rendering, UseGLSL=enabled, AlwaysOffscreen=enabled, and ddraw override.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.FIX_AUDIO_CRACKLING -> {
                val mergedOverrides = LinkedHashMap(config.customDllOverrides).apply {
                    put("dsound", "builtin")
                    put("xaudio2_7", "native,builtin")
                    put("xaudio2_8", "builtin")
                    put("xaudio2_9", "builtin")
                    put("openal32", "native,builtin")
                }
                val updated = config.copy(
                    audioDriver = WineAudioDriverOption.PULSE_AAUDIO,
                    audioSampleRateHz = 48000,
                    audioBufferMs = 60,
                    customDllOverrides = mergedOverrides
                )
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                appendRegistrySectionIfMissing(
                    File(prefixDir, "user.reg"),
                    "[Software\\\\Wine\\\\DirectSound]",
                    listOf(
                        "\"DefaultSampleRate\"=\"48000\"",
                        "\"DefaultBitsPerSample\"=\"16\"",
                        "\"HelBuflen\"=\"4096\"",
                        "\"SndQueueMax\"=\"28\""
                    )
                )
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Locked audio to 48000 Hz / 60 ms PulseAudio-AAudio with clean DirectSound, XAudio2 & OpenAL overrides.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.FIX_MISSING_FONTS_UI -> {
                val updated = config.copy(clearTypeSubpixelEnabled = true)
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                WineSoftwareHubCatalog.applyCoreFontSubstitutes(prefixDir)
                val extraFontSubstitutes = listOf(
                    "\"MS Sans Serif\"=\"DejaVu Sans\"",
                    "\"Microsoft Sans Serif\"=\"DejaVu Sans\"",
                    "\"Segoe UI Semibold\"=\"DejaVu Sans\"",
                    "\"Meiryo\"=\"Noto Sans CJK JP\"",
                    "\"Microsoft YaHei\"=\"Noto Sans CJK SC\"",
                    "\"Malgun Gothic\"=\"Noto Sans CJK KR\"",
                    "\"SimSun\"=\"Noto Serif CJK SC\""
                )
                listOf(File(prefixDir, "system.reg"), File(prefixDir, "user.reg")).forEach { regFile ->
                    appendRegistrySectionIfMissing(
                        regFile,
                        "[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\FontSubstitutes]",
                        extraFontSubstitutes
                    )
                }
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Applied Microsoft + CJK FontSubstitutes to system.reg & user.reg and enabled ClearType subpixel rendering.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.FIX_HTTPS_TLS_NETWORK -> {
                val mergedOverrides = LinkedHashMap(config.customDllOverrides).apply {
                    put("winhttp", "builtin")
                    put("wininet", "builtin")
                    put("crypt32", "builtin")
                    put("secur32", "builtin")
                    put("ws2_32", "builtin")
                }
                val updated = config.copy(customDllOverrides = mergedOverrides)
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                appendRegistrySectionIfMissing(
                    File(prefixDir, "user.reg"),
                    "[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings]",
                    listOf(
                        "\"SecureProtocols\"=dword:00000a80",
                        "\"GlobalUserOffline\"=dword:00000000",
                        "\"EnableHttp1_1\"=dword:00000001",
                        "\"ProxyEnable\"=dword:00000000"
                    )
                )
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Enabled TLS 1.2/1.3 SecureProtocols, cleared Offline Mode, and enforced native Wine Schannel/WinHTTP stack.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.FIX_MOUSE_CAPTURE_3D -> {
                val updated = config.copy(
                    captureMouseInFullscreen = true,
                    mouseWarpOverride = "force"
                )
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                appendRegistrySectionIfMissing(
                    File(prefixDir, "user.reg"),
                    "[Software\\\\Wine\\\\X11 Driver]",
                    listOf(
                        "\"GrabFullscreen\"=\"Y\"",
                        "\"UseTakeFocus\"=\"Y\""
                    )
                )
                appendRegistrySectionIfMissing(
                    File(prefixDir, "user.reg"),
                    "[Software\\\\Wine\\\\DirectInput]",
                    listOf("\"MouseWarpOverride\"=\"force\"")
                )
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Enabled GrabFullscreen=Y, UseTakeFocus=Y, and DirectInput MouseWarpOverride=force.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.FIX_HIGH_RAM_LAA_VRAM -> {
                val targetVram = config.videoMemorySizeMb.coerceAtLeast(4096)
                val updated = config.copy(
                    enableLargeAddressAware = true,
                    box64Mmap32 = true,
                    videoMemorySizeMb = targetVram
                )
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Enabled Large Address Aware, Box64 MMAP32, and ${targetVram} MB reported GPU VRAM in dxvk.conf & registry.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.FIX_DOTNET_COM_INSTALLERS -> {
                var cleanedTempFiles = 0
                val tempDirs = mutableListOf(File(prefixDir, "drive_c/windows/temp"))
                File(prefixDir, "drive_c/users").listFiles()
                    ?.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }
                    ?.forEach { userDir ->
                        tempDirs.add(File(userDir, "Temp"))
                        tempDirs.add(File(userDir, "AppData/Local/Temp"))
                    }
                tempDirs.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }.forEach { tDir ->
                    tDir.listFiles()?.forEach { f ->
                        if (f.name.endsWith(".lock", ignoreCase = true) || f.name.endsWith(".tmp", ignoreCase = true)) {
                            if (runCatching { WineContainerConfigStore.deleteDirectorySymlinkSafe(f); !f.exists() }.getOrDefault(false)) {
                                cleanedTempFiles++
                            }
                        }
                    }
                }
                val mergedOverrides = LinkedHashMap(config.customDllOverrides).apply {
                    put("mscoree", "builtin")
                    put("mshtml", "builtin")
                    put("ole32", "builtin")
                    put("oleaut32", "builtin")
                    put("gdiplus", "native,builtin")
                    put("riched20", "native,builtin")
                }
                val updated = config.copy(
                    productivityCompatFixesEnabled = true,
                    customDllOverrides = mergedOverrides
                )
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                appendRegistrySectionIfMissing(
                    File(prefixDir, "user.reg"),
                    "[Software\\\\Wine\\\\WineDbg]",
                    listOf("\"ShowCrashDialog\"=dword:00000000")
                )
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Cleaned $cleanedTempFiles stale temp/lock file(s), restored Mono/Gecko/OLE/GDI+ overrides, and silenced crash dialogs.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.CLEAN_SHADER_CACHES_OPTIMIZE_DXVK -> {
                var removedCaches = 0
                val cacheCandidates = listOf(
                    File(prefixDir, "dxvk_cache"),
                    File(prefixDir, "mesa_shader_cache"),
                    File(prefixDir, "vkd3d_cache"),
                    File(filesDir, "mesa_shader_cache")
                )
                cacheCandidates.forEach { dir ->
                    if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                        dir.listFiles()?.forEach { child ->
                            if (runCatching { WineContainerConfigStore.deleteDirectorySymlinkSafe(child); !child.exists() }.getOrDefault(false)) {
                                removedCaches++
                            }
                        }
                    }
                }
                prefixDir.listFiles()?.filter {
                    !Files.isSymbolicLink(it.toPath()) && it.isFile &&
                        (it.name.endsWith(".dxvk-cache", ignoreCase = true) || it.name.endsWith(".foz", ignoreCase = true))
                }?.forEach { f ->
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        removedCaches++
                    }
                }
                val updated = config.copy(dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC)
                WineContainerConfigStore.save(filesDir, updated)
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, updated, null, writeUserReg = true)
                WineFixResult(
                    success = true,
                    title = fixId.title,
                    summary = "Cleared $removedCaches shader cache artifact(s) and rewrote async DXVK pipeline config.",
                    updatedConfig = updated
                )
            }

            WineQuickFixId.BACKUP_REGISTRY_HIVES -> {
                ContainerLockManager.withSyncPrefixLock(prefixDir) {
                    if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                        return@withSyncPrefixLock WineFixResult(
                            success = false,
                            title = fixId.title,
                            summary = "No healthy Win64 system.reg (>= 50 KB #arch=win64) found yet. Launch the container once first."
                        )
                    }
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
                    val backupsRoot = File(prefixDir, WineEngineFutureGuard.REG_BACKUPS_DIR_NAME).apply { mkdirs() }
                    val backupDir = File(backupsRoot, "reg_${stamp}_manual").apply { mkdirs() }
                    var copied = 0
                    listOf("system.reg", "user.reg", "userdef.reg", "dxvk.conf").forEach { name ->
                        val src = File(prefixDir, name)
                        if (src.isFile && src.length() > 0L && ContainerLockManager.atomicCopy(src, File(backupDir, name))) {
                            copied++
                        }
                    }
                    if (copied == 0 || !WineEngineFutureGuard.hasHealthyWin64SystemReg(backupDir)) {
                        WineContainerConfigStore.deleteDirectorySymlinkSafe(backupDir)
                        WineFixResult(
                            success = false,
                            title = fixId.title,
                            summary = "Failed to capture a verified Win64 registry snapshot."
                        )
                    } else {
                        WineEngineFutureGuard.pruneRegBackups(backupsRoot)
                        WineFixResult(
                            success = true,
                            title = fixId.title,
                            summary = "Saved $copied registry/config file(s) to .reg_backups/${backupDir.name}."
                        )
                    }
                }
            }

            WineQuickFixId.RESTORE_LATEST_REGISTRY_BACKUP -> {
                ContainerLockManager.withSyncPrefixLock(prefixDir) {
                    val latest = listOf(
                        File(prefixDir, WineEngineFutureGuard.REG_BACKUPS_DIR_NAME),
                        File(prefixDir, "snapvm_reg_backups")
                    ).flatMap { root ->
                        root.listFiles()
                            ?.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && WineEngineFutureGuard.hasHealthyWin64SystemReg(it) }
                            .orEmpty()
                    }.maxByOrNull { it.lastModified() }
                    if (latest == null) {
                        WineFixResult(
                            success = false,
                            title = fixId.title,
                            summary = "No healthy Win64 registry backup found for this container yet. Create a backup first."
                        )
                    } else {
                        var restored = 0
                        listOf("system.reg", "user.reg", "userdef.reg", "dxvk.conf").forEach { name ->
                            val src = File(latest, name)
                            if (src.isFile && src.length() > 0L) {
                                val dest = File(prefixDir, name)
                                ContainerLockManager.unlinkBeforeWrite(dest)
                                if (ContainerLockManager.atomicCopy(src, dest)) {
                                    restored++
                                }
                            }
                        }
                        WineFixResult(
                            success = restored > 0 && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir),
                            title = fixId.title,
                            summary = "Restored $restored verified file(s) from backup ${latest.name}."
                        )
                    }
                }
            }
        }
    }

    internal fun deployPackDllsIntoPrefix(
        packDir: File,
        prefixDir: File,
        skipFileNames: Set<String> = emptySet()
    ): Int = deployPackDllsIntoPrefixCollectNames(packDir, prefixDir, skipFileNames).size

    private fun deployPackDllsIntoPrefixCollectNames(
        packDir: File,
        prefixDir: File,
        skipFileNames: Set<String> = emptySet()
    ): List<String> {
        if (!packDir.isDirectory || Files.isSymbolicLink(packDir.toPath())) return emptyList()
        val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
        val deployed = mutableListOf<String>()
        val normalizedSkips = skipFileNames.map { it.lowercase(Locale.ROOT) }.toSet()

        packDir.walkTopDown()
            .onEnter { !Files.isSymbolicLink(it.toPath()) }
            .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.name.endsWith(".dll", ignoreCase = true) && it.length() > 1024L }
            .forEach { dll ->
                if (dll.name.lowercase(Locale.ROOT) in normalizedSkips) {
                    return@forEach
                }
                val peMachine = WineEngineFutureGuard.inspectPeMachine(dll)
                if (peMachine == WineEngineFutureGuard.PE_MACHINE_ARM64) {
                    return@forEach
                }
                val parentLow = dll.parentFile?.name?.lowercase(Locale.ROOT).orEmpty()
                val pathLow = dll.absolutePath.lowercase(Locale.ROOT)
                val targetDirs: List<File> = when (peMachine) {
                    WineEngineFutureGuard.PE_MACHINE_AMD64 -> listOf(sys32)
                    WineEngineFutureGuard.PE_MACHINE_I386 -> listOf(syswow64)
                    else -> when {
                        parentLow in setOf("x64", "win64", "amd64", "x86_64", "system32") ||
                            pathLow.contains("/x64/") || pathLow.contains("/win64/") -> listOf(sys32)
                        parentLow in setOf("x32", "x86", "win32", "i386", "syswow64") ||
                            pathLow.contains("/x32/") || pathLow.contains("/x86/") || pathLow.contains("/win32/") -> listOf(syswow64)
                        else -> listOf(syswow64, sys32)
                    }
                }
                var anyCopied = false
                targetDirs.forEach { targetDir ->
                    if (ProtonRuntimeAuditor.installDllSymlinkSafe(dll, File(targetDir, dll.name))) {
                        anyCopied = true
                    }
                }
                if (anyCopied) {
                    deployed.add(dll.name)
                }
            }
        return deployed
    }

    private fun buildEffectiveOverridesMap(config: WineContainerConfig): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        // Parse wrapper overrides like "d3d9,d3d10core,d3d11,dxgi=n,b"
        config.dxWrapper.dllOverrides.split(';').forEach { segment ->
            val parts = segment.split('=')
            if (parts.size == 2) {
                val mode = parts[1].trim()
                parts[0].split(',').forEach { dll ->
                    val k = WineDllCatalog.normalizeOverrideKey(dll)
                    if (k.isNotEmpty()) map[k] = mode
                }
            }
        }
        config.customDllOverrides.forEach { (k, v) ->
            val norm = WineDllCatalog.normalizeOverrideKey(k)
            if (norm.isNotEmpty()) map[norm] = v
        }
        return map
    }

    private fun findFileCaseInsensitive(dir: File, targetName: String): File? {
        if (!dir.isDirectory) return null
        val exact = File(dir, targetName)
        if (exact.isFile) return exact
        return dir.listFiles()?.firstOrNull { it.isFile && it.name.equals(targetName, ignoreCase = true) }
    }

    private fun appendRegistrySectionIfMissing(
        regFile: File,
        sectionHeader: String,
        entries: List<String>
    ) {
        val prefixDir = regFile.parentFile ?: return
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return@withSyncPrefixLock
            if (!regFile.isFile || regFile.length() == 0L) return@withSyncPrefixLock
            val lines = runCatching { regFile.readLines(StandardCharsets.UTF_8).toMutableList() }
                .getOrNull() ?: return@withSyncPrefixLock

            val targetSectionName = sectionHeader.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
            var sectionStart = -1
            var sectionEnd = lines.size
            for (i in lines.indices) {
                val trimmed = lines[i].trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val headerName = trimmed.substringAfter("[").substringBefore("]").lowercase(Locale.ROOT)
                    if (sectionStart < 0 && headerName == targetSectionName) {
                        sectionStart = i
                    } else if (sectionStart >= 0) {
                        sectionEnd = i
                        break
                    }
                }
            }

            var changed = false
            if (sectionStart < 0) {
                lines.add("")
                lines.add("$sectionHeader ${System.currentTimeMillis() / 1000L}")
                entries.forEach { lines.add(it) }
                changed = entries.isNotEmpty()
            } else {
                for (entry in entries) {
                    val keyPrefix = entry.substringBefore('=') + "="
                    var existingIdx = -1
                    for (i in (sectionStart + 1) until sectionEnd) {
                        if (lines[i].trim().startsWith(keyPrefix, ignoreCase = true)) {
                            existingIdx = i
                            break
                        }
                    }
                    if (existingIdx < 0) {
                        var insertAt = sectionEnd
                        while (insertAt > sectionStart + 1 && lines[insertAt - 1].isBlank()) {
                            insertAt--
                        }
                        lines.add(insertAt, entry)
                        sectionEnd++
                        changed = true
                    }
                }
            }
            if (changed) {
                ContainerLockManager.unlinkBeforeWrite(regFile)
                ContainerLockManager.atomicWriteText(regFile, lines.joinToString("\n") + "\n")
            }
        }
    }
}
