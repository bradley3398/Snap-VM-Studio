package com.ruralerides.snapvm.engine

import java.io.File
import java.util.Locale

/**
 * Single Source of Truth for Wine Tools, built-in Windows/Wine system utilities,
 * `dxdiag.exe /t` report export & structured parsing, quick prefix repair utilities,
 * and 1-tap Web App browser launching with strict browser resolution priority.
 */
object WineToolsLauncher {

    enum class WineSystemTool(
        val id: String,
        val title: String,
        val subtitle: String,
        val command: String,
        val category: String
    ) {
        DXDIAG(
            id = "dxdiag",
            title = "DirectX Diagnostics",
            subtitle = "Inspect Display, Sound, Input, Turnip/DXVK & Direct3D status",
            command = "dxdiag.exe",
            category = "Diagnostics"
        ),
        WINECFG(
            id = "winecfg",
            title = "Wine Configuration",
            subtitle = "Windows version, DLL overrides, audio, drives & graphics",
            command = "winecfg.exe",
            category = "System"
        ),
        TASKMGR(
            id = "taskmgr",
            title = "Task Manager",
            subtitle = "View and terminate running Windows .exe processes",
            command = "taskmgr.exe",
            category = "System"
        ),
        UNINSTALLER(
            id = "uninstaller",
            title = "Add / Remove Programs",
            subtitle = "Manage installed Windows apps, Wine Mono & Wine Gecko",
            command = "uninstaller.exe",
            category = "Applications"
        ),
        CONTROL(
            id = "control",
            title = "Control Panel",
            subtitle = "Windows system settings & Wine applets",
            command = "control.exe",
            category = "System"
        ),
        JOY_CPL(
            id = "joy_cpl",
            title = "Game Controllers",
            subtitle = "Test & calibrate connected XInput / DirectInput controllers",
            command = "control.exe joy.cpl",
            category = "Diagnostics"
        ),
        REGEDIT(
            id = "regedit",
            title = "Registry Editor",
            subtitle = "Inspect and edit HKCU\\Software\\Wine and HKLM keys",
            command = "regedit.exe",
            category = "System"
        ),
        CMD(
            id = "cmd",
            title = "Command Prompt",
            subtitle = "Open Windows cmd.exe terminal shell",
            command = "wineconsole.exe cmd",
            category = "System"
        ),
        WINEFILE(
            id = "winefile",
            title = "File Manager",
            subtitle = "Browse C:\\, E:\\, and Z:\\ inside Wine",
            command = "winefile.exe",
            category = "Files & Apps"
        ),
        NOTEPAD(
            id = "notepad",
            title = "Notepad",
            subtitle = "Lightweight plain text & INI/config editor",
            command = "notepad.exe",
            category = "Files & Apps"
        ),
        WORDPAD(
            id = "wordpad",
            title = "WordPad",
            subtitle = "Rich text & RTF document editor",
            command = "wordpad.exe",
            category = "Files & Apps"
        ),
        CLOCK(
            id = "clock",
            title = "Clock",
            subtitle = "Classic built-in Wine desktop clock",
            command = "clock.exe",
            category = "Files & Apps"
        ),
        WINEMINE(
            id = "winemine",
            title = "Minesweeper",
            subtitle = "Classic built-in Wine Minesweeper game",
            command = "winemine.exe",
            category = "Files & Apps"
        )
    }

    enum class QuickPrefixUtility(
        val id: String,
        val title: String,
        val subtitle: String
    ) {
        RESTART_EXPLORER(
            id = "restart_explorer",
            title = "Restart Explorer",
            subtitle = "Reloads explorer.exe virtual desktop & taskbar"
        ),
        REPAIR_REGISTRY_DXDIAGN(
            id = "repair_registry_dxdiagn",
            title = "Repair Registry & dxdiagn.dll",
            subtitle = "Runs wineboot -u and regsvr32 /s dxdiagn.dll shell32.dll ole32.dll d3d11.dll"
        ),
        OPEN_DRIVE_C(
            id = "open_drive_c",
            title = "Open C:\\ in File Manager",
            subtitle = "Opens winefile.exe directly at C:\\"
        ),
        OPEN_DRIVE_E(
            id = "open_drive_e",
            title = "Open E:\\ in File Manager",
            subtitle = "Opens winefile.exe directly at E:\\ (SnapVM_Apps)"
        ),
        FORCE_KILL_HUNG_APPS(
            id = "force_kill_hung_apps",
            title = "Force Kill Hung Apps",
            subtitle = "Runs wineserver -k and cleanly restarts the Wine desktop"
        )
    }

    data class DxDiagStructuredReport(
        val reportFile: File,
        val operatingSystem: String,
        val processor: String,
        val memory: String,
        val directXVersion: String,
        val displayAdapter: String,
        val displayMemory: String,
        val rendererStack: String,
        val directDrawStatus: String,
        val direct3DStatus: String,
        val soundDevice: String,
        val rawText: String
    )

    data class WebAppShortcut(
        val id: String,
        val title: String,
        val url: String,
        val iconKey: String,
        val subtitle: String
    )

    data class ResolvedWindowsBrowser(
        val exeName: String,
        val displayName: String,
        val guestExePath: String
    )

    sealed class WebAppLaunchResolution {
        data class Ready(
            val shortcut: WebAppShortcut,
            val browser: ResolvedWindowsBrowser,
            val guestCommand: String
        ) : WebAppLaunchResolution()

        data class InstallPromptRequired(
            val shortcut: WebAppShortcut
        ) : WebAppLaunchResolution()
    }

    const val DXDIAG_REPORT_WIN_PATH = "C:\\dxdiag_report.txt"
    const val DXDIAG_REPORT_CMD = "dxdiag.exe /t C:\\dxdiag_report.txt"

    val CORE_DXDIAG_REPAIR_DLLS: List<String> = listOf(
        "dxdiagn.dll",
        "shell32.dll",
        "ole32.dll",
        "oleaut32.dll",
        "shdocvw.dll",
        "d3d11.dll"
    )

    val BROWSER_PRIORITY_ORDER: List<String> = listOf(
        "firefox.exe",
        "chrome.exe",
        "supermium.exe",
        "palemoon.exe",
        "k-meleon.exe"
    )

    val WEB_APP_SHORTCUTS: List<WebAppShortcut> = listOf(
        WebAppShortcut(
            id = "youtube",
            title = "YouTube",
            url = "https://www.youtube.com",
            iconKey = "youtube",
            subtitle = "Videos & music in Firefox 115 ESR"
        ),
        WebAppShortcut(
            id = "youtube_music",
            title = "YouTube Music",
            url = "https://music.youtube.com",
            iconKey = "music",
            subtitle = "Streaming audio via Wine bridge"
        ),
        WebAppShortcut(
            id = "google_search",
            title = "Google Search",
            url = "https://www.google.com",
            iconKey = "search",
            subtitle = "Web search inside Windows"
        ),
        WebAppShortcut(
            id = "github",
            title = "GitHub",
            url = "https://github.com",
            iconKey = "code",
            subtitle = "Repositories & releases"
        ),
        WebAppShortcut(
            id = "twitch",
            title = "Twitch",
            url = "https://www.twitch.tv",
            iconKey = "live_tv",
            subtitle = "Live streams"
        ),
        WebAppShortcut(
            id = "wikipedia",
            title = "Wikipedia",
            url = "https://www.wikipedia.org",
            iconKey = "menu_book",
            subtitle = "Free encyclopedia"
        )
    )

    fun allSystemTools(prefixDir: File? = null, wineRoot: File? = null): List<WineSystemTool> {
        if (prefixDir == null) return WineSystemTool.entries
        val sys32 = File(prefixDir, "drive_c/windows/system32")
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64")
        return WineSystemTool.entries.filter { tool ->
            val exeName = tool.command.split(' ').firstOrNull().orEmpty()
                .replace('\\', '/').substringAfterLast('/').lowercase(Locale.ROOT)
            if (exeName.isBlank()) return@filter true
            val existsInSys32 = File(sys32, exeName).isFile
            val existsInSysWow = File(syswow64, exeName).isFile
            val existsInWineLib = wineRoot != null && (
                File(wineRoot, "lib/wine/x86_64-windows/$exeName").isFile ||
                File(wineRoot, "lib64/wine/x86_64-windows/$exeName").isFile ||
                File(wineRoot, "lib/wine/aarch64-windows/$exeName").isFile ||
                File(wineRoot, "lib64/wine/aarch64-windows/$exeName").isFile ||
                File(wineRoot, "lib/wine/i386-windows/$exeName").isFile ||
                File(wineRoot, "bin/$exeName").isFile
            )
            existsInSys32 || existsInSysWow || existsInWineLib ||
                tool == WineSystemTool.CMD || tool == WineSystemTool.JOY_CPL
        }
    }

    fun toolCommand(tool: WineSystemTool): String = tool.command

    fun dxdiagReportFile(prefixDir: File): File = File(prefixDir, "drive_c/dxdiag_report.txt")

    fun buildRestartExplorerCommand(config: WineContainerConfig? = null): String {
        val parts = config?.screenSize?.lowercase(Locale.ROOT)?.split('x')
        val w = parts?.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it >= 640 } ?: 1280
        val h = parts?.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it >= 480 } ?: 720
        return "explorer.exe /desktop=SnapVMDesktop,${w}x${h}"
    }

    fun buildOpenDriveCommand(driveLetter: Char): String {
        val upper = driveLetter.uppercaseChar()
        return "winefile.exe $upper:\\"
    }

    fun parseDxDiagReport(
        prefixDir: File,
        config: WineContainerConfig? = null
    ): DxDiagStructuredReport? {
        val driveC = File(prefixDir, "drive_c")
        val reportFile = driveC.listFiles()?.firstOrNull {
            it.isFile && it.name.equals("dxdiag_report.txt", ignoreCase = true)
        } ?: dxdiagReportFile(prefixDir)
        if (!reportFile.isFile || reportFile.length() <= 8L) return null

        val raw = runCatching { reportFile.readText(Charsets.UTF_8) }.getOrElse {
            runCatching { reportFile.readText(Charsets.ISO_8859_1) }.getOrNull()
        }?.trim() ?: return null
        if (raw.isEmpty()) return null

        fun findKey(vararg prefixes: String): String {
            for (line in raw.lineSequence()) {
                val t = line.trim()
                for (prefix in prefixes) {
                    if (t.startsWith(prefix, ignoreCase = true)) {
                        val afterColon = t.substringAfter(':', "").trim()
                        if (afterColon.isNotEmpty()) return afterColon
                    }
                }
            }
            return "Unknown"
        }

        fun findKeyInSection(sectionKeyword: String, vararg prefixes: String): String {
            var inSection = false
            for (line in raw.lineSequence()) {
                val t = line.trim()
                if (!inSection) {
                    if (t.contains(sectionKeyword, ignoreCase = true)) {
                        inSection = true
                    }
                    continue
                }
                if (t.startsWith("---") && !t.contains(sectionKeyword, ignoreCase = true)) {
                    // Wait for the next heading line after a separator bar; skip bare separator lines
                    continue
                }
                for (prefix in prefixes) {
                    if (t.startsWith(prefix, ignoreCase = true)) {
                        val afterColon = t.substringAfter(':', "").trim()
                        if (afterColon.isNotEmpty()) return afterColon
                    }
                }
            }
            return "Unknown"
        }

        val rendererFromConfig = config?.let {
            val driverLabel = when (it.effectiveGpuDriverSource()) {
                WineGpuDriverSource.BUNDLED_TURNIP_A8XX,
                WineGpuDriverSource.CUSTOM_TURNIP -> "Turnip Vulkan"
                WineGpuDriverSource.SYSTEM_VULKAN -> "System Vulkan"
                WineGpuDriverSource.LLVMPIPE_CPU -> "CPU llvmpipe"
            }
            val wrapperLabel = when (it.dxWrapper) {
                WineDxWrapperOption.DXVK_GPLASYNC,
                WineDxWrapperOption.DXVK_SAREK,
                WineDxWrapperOption.DXVK_STANDARD -> "DXVK"
                WineDxWrapperOption.VKD3D_PROTON -> "DXVK + VKD3D-Proton"
                WineDxWrapperOption.WINED3D_VULKAN -> "WineD3D Vulkan"
                WineDxWrapperOption.WINED3D_OPENGL -> "WineD3D OpenGL"
                WineDxWrapperOption.CNC_DDRAW -> "CNC-DDraw + WineD3D"
                WineDxWrapperOption.DGVOODOO2_WRAPPER -> "dgVoodoo2 + DXVK"
            }
            "$driverLabel + $wrapperLabel"
        } ?: "Turnip / DXVK or WineD3D"

        val displayAdapter = findKey("Card name", "Device Name", "Display Device")
        val displayDriver = findKey("Driver Name", "Driver Version")
        val rendererSummary = if (displayDriver != "Unknown") {
            "$rendererFromConfig ($displayDriver)"
        } else {
            rendererFromConfig
        }
        val soundDevice = findKeyInSection("Sound Devices", "Description", "Sound Device", "Device Name")
            .takeUnless { it == "Unknown" }
            ?: findKey("Sound Device", "Description")

        return DxDiagStructuredReport(
            reportFile = reportFile,
            operatingSystem = findKey("Operating System"),
            processor = findKey("Processor"),
            memory = findKey("Memory"),
            directXVersion = findKey("DirectX Version"),
            displayAdapter = displayAdapter,
            displayMemory = findKey("Display Memory", "Dedicated Memory"),
            rendererStack = rendererSummary,
            directDrawStatus = findKey("DirectDraw Acceleration", "DDraw Status"),
            direct3DStatus = findKey("Direct3D Acceleration", "D3D Status", "D3D9 Status", "AGP Texture Acceleration"),
            soundDevice = soundDevice,
            rawText = raw
        )
    }

    /**
     * Resolves an installed Windows browser inside [prefixDir] following strict priority:
     * `firefox.exe` -> `chrome.exe` -> `supermium.exe` -> `palemoon.exe` -> `k-meleon.exe`.
     */
    fun resolveInstalledWindowsBrowser(prefixDir: File): ResolvedWindowsBrowser? {
        if (!prefixDir.isDirectory) return null
        val driveC = File(prefixDir, "drive_c")
        if (!driveC.isDirectory) return null

        val knownSubpaths = listOf(
            "Program Files/Mozilla Firefox/firefox.exe",
            "Program Files (x86)/Mozilla Firefox/firefox.exe",
            "Program Files/Google/Chrome/Application/chrome.exe",
            "Program Files (x86)/Google/Chrome/Application/chrome.exe",
            "Program Files/Supermium/supermium.exe",
            "Program Files/Supermium/chrome.exe",
            "Program Files (x86)/Supermium/supermium.exe",
            "Program Files/Pale Moon/palemoon.exe",
            "Program Files (x86)/Pale Moon/palemoon.exe",
            "Program Files/K-Meleon/k-meleon.exe",
            "Program Files (x86)/K-Meleon/k-meleon.exe"
        )

        val candidatesByExe = linkedMapOf<String, String>()
        for (rel in knownSubpaths) {
            val file = File(driveC, rel)
            if (file.isFile && file.length() > 0L) {
                val exeKey = file.name.lowercase(Locale.ROOT)
                val winPath = "C:\\" + rel.replace('/', '\\')
                candidatesByExe.putIfAbsent(exeKey, winPath)
            }
        }

        // Also scan AppData/Local browser installs (Chrome/Supermium/Firefox user installs)
        val usersDir = File(driveC, "users")
        if (usersDir.isDirectory) {
            usersDir.listFiles()?.filter { it.isDirectory }?.forEach { userDir ->
                val userAppBrowsers = listOf(
                    "AppData/Local/Mozilla Firefox/firefox.exe",
                    "AppData/Local/Google/Chrome/Application/chrome.exe",
                    "AppData/Local/Supermium/Application/chrome.exe",
                    "AppData/Local/Supermium/Application/supermium.exe"
                )
                for (sub in userAppBrowsers) {
                    val f = File(userDir, sub)
                    if (f.isFile && f.length() > 0L) {
                        val relFromDriveC = "users/${userDir.name}/$sub"
                        candidatesByExe.putIfAbsent(
                            f.name.lowercase(Locale.ROOT),
                            "C:\\" + relFromDriveC.replace('/', '\\')
                        )
                    }
                }
            }
        }

        // Also consult installed-apps scanner for custom install directories under Program Files
        val discovered = runCatching {
            WineInstalledAppsScanner.discoverInstalledApps(prefixDir)
        }.getOrDefault(emptyList())
        for (app in discovered) {
            val exeFileName = app.guestCommand.trim()
                .removeSurrounding("\"")
                .replace('\\', '/')
                .substringAfterLast('/')
                .lowercase(Locale.ROOT)
            if (exeFileName in BROWSER_PRIORITY_ORDER) {
                candidatesByExe.putIfAbsent(exeFileName, app.guestCommand.trim().removeSurrounding("\""))
            }
        }

        for (exeKey in BROWSER_PRIORITY_ORDER) {
            val path = candidatesByExe[exeKey] ?: continue
            val label = when (exeKey) {
                "firefox.exe" -> "Mozilla Firefox"
                "chrome.exe" -> "Google Chrome"
                "supermium.exe" -> "Supermium Browser"
                "palemoon.exe" -> "Pale Moon"
                "k-meleon.exe" -> "K-Meleon"
                else -> exeKey
            }
            return ResolvedWindowsBrowser(
                exeName = exeKey,
                displayName = label,
                guestExePath = path
            )
        }
        return null
    }

    fun resolveWebAppLaunch(
        prefixDir: File,
        shortcut: WebAppShortcut
    ): WebAppLaunchResolution {
        val browser = resolveInstalledWindowsBrowser(prefixDir)
            ?: return WebAppLaunchResolution.InstallPromptRequired(shortcut)
        val quotedPath = "\"${browser.guestExePath}\""
        val quotedUrl = "\"${shortcut.url}\""
        return WebAppLaunchResolution.Ready(
            shortcut = shortcut,
            browser = browser,
            guestCommand = "$quotedPath $quotedUrl"
        )
    }

    fun buildBrowserLaunchCommandForUrl(
        prefixDir: File,
        url: String,
        appName: String = "Web App"
    ): WebAppLaunchResolution {
        val synthetic = WebAppShortcut(
            id = "custom_${appName.lowercase(Locale.ROOT).replace(' ', '_')}",
            title = appName,
            url = url,
            iconKey = "public",
            subtitle = url
        )
        return resolveWebAppLaunch(prefixDir, synthetic)
    }
}
