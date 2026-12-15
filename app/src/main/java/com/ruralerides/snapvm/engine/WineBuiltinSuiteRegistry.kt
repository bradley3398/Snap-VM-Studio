package com.ruralerides.snapvm.engine

import java.io.File

/**
 * Dynamically probes `<prefixDir>/drive_c/windows/system32/`, `syswow64/`, and the active
 * Wine/Proton runtime's `x86_64-windows/` + `i386-windows/` directories to expose ONLY
 * official Wine-dev GUI apps actually present on disk (automatically hiding absent binaries).
 */
object WineBuiltinSuiteRegistry {

    enum class SuiteGroup(val title: String, val requiresAdvancedMode: Boolean = false) {
        PRODUCTIVITY("Productivity"),
        SYSTEM_CONTROL("System & Control Panel"),
        CLASSIC_HELP("Classic & Help"),
        DEVELOPER_TOOLS("Developer Tools", requiresAdvancedMode = true)
    }

    data class BuiltinWineApp(
        val id: String,
        val displayName: String,
        val subtitle: String,
        val binaryName: String,
        val launchCommand: String,
        val group: SuiteGroup,
        val isInstalledOnDisk: Boolean
    )

    private val CATALOG = listOf(
        // Productivity
        BuiltinWineApp("winefile", "Wine File Manager", "Classic split-pane Windows file browser", "winefile.exe", "winefile.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("explorer", "Windows Explorer", "Browse C:, D:, E: folders and desktop", "explorer.exe", "explorer.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("wordpad", "WordPad", "Rich-text document editor", "wordpad.exe", "wordpad.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("notepad", "Notepad", "Fast plain-text editor", "notepad.exe", "notepad.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("iexplore", "Wine Gecko Browser", "Built-in lightweight HTML viewer", "iexplore.exe", "iexplore.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("clock", "Windows Clock", "Classic analog & digital desktop clock", "clock.exe", "clock.exe", SuiteGroup.PRODUCTIVITY, false),

        // System & Control Panel
        BuiltinWineApp("winecfg", "Wine Configuration", "Windows version, drives, graphics & audio", "winecfg.exe", "winecfg.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("control", "Control Panel", "System settings & applets", "control.exe", "control.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("uninstaller", "Add / Remove Programs", "Uninstall Windows software cleanly", "uninstaller.exe", "uninstaller.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("joy_cpl", "Game Controllers", "Test XInput & DirectInput gamepads", "control.exe", "control.exe joy.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("inet_cpl", "Internet Settings", "Proxy & TLS network configuration", "control.exe", "control.exe inetcpl.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("taskmgr", "Task Manager", "Inspect live Windows processes & CPU", "taskmgr.exe", "taskmgr.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("dxdiag", "DirectX Diagnostic", "Verify Direct3D, Vulkan & Audio", "dxdiag.exe", "dxdiag.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("wineboot_reboot", "Restart Windows Session", "Clean simulated Windows reboot", "wineboot.exe", "wineboot.exe -r", SuiteGroup.SYSTEM_CONTROL, false),

        // Classic & Help
        BuiltinWineApp("winemine", "WineMine", "Classic Minesweeper puzzle game", "winemine.exe", "winemine.exe", SuiteGroup.CLASSIC_HELP, false),
        BuiltinWineApp("progman", "Program Manager", "Retro Windows 3.1/NT program launcher", "progman.exe", "progman.exe", SuiteGroup.CLASSIC_HELP, false),
        BuiltinWineApp("hh", "HTML Help Viewer", "Open .chm Windows help manuals", "hh.exe", "hh.exe", SuiteGroup.CLASSIC_HELP, false),
        BuiltinWineApp("winhlp32", "WinHelp32 Viewer", "Open legacy .hlp documentation", "winhlp32.exe", "winhlp32.exe", SuiteGroup.CLASSIC_HELP, false),

        // Developer Tools (Advanced Mode)
        BuiltinWineApp("wineconsole_cmd", "Command Prompt", "Interactive Windows console (wineconsole)", "wineconsole.exe", "wineconsole.exe cmd", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("regedit", "Registry Editor", "Inspect & edit Windows registry hives", "regedit.exe", "regedit.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("oleview", "OLE/COM Object Viewer", "Inspect registered COM/ActiveX servers", "oleview.exe", "oleview.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("msiexec", "Windows Installer CLI", "Run .msi packages manually", "msiexec.exe", "msiexec.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("winedbg", "Wine Debugger", "Interactive crash & symbol debugger", "winedbg.exe", "winedbg.exe", SuiteGroup.DEVELOPER_TOOLS, false)
    )

    fun discoverAvailableApps(
        prefixDir: File?,
        wineRoot: File?,
        includeAdvancedMode: Boolean = false
    ): List<BuiltinWineApp> {
        val searchDirs = buildList {
            if (prefixDir != null) {
                add(File(prefixDir, "drive_c/windows/system32"))
                add(File(prefixDir, "drive_c/windows/syswow64"))
            }
            if (wineRoot != null) {
                add(File(wineRoot, "lib/wine/x86_64-windows"))
                add(File(wineRoot, "lib/wine/i386-windows"))
                add(File(wineRoot, "lib/wine/aarch64-windows"))
            }
        }.filter { it.isDirectory }

        fun binaryExists(exeName: String): Boolean = searchDirs.any { dir ->
            val f = File(dir, exeName)
            f.isFile && f.length() > 0L
        }

        return CATALOG
            .filter { includeAdvancedMode || !it.group.requiresAdvancedMode }
            .mapNotNull { entry ->
                val present = binaryExists(entry.binaryName)
                if (present) entry.copy(isInstalledOnDisk = true) else null
            }
    }

    fun groupByCategory(apps: List<BuiltinWineApp>): Map<SuiteGroup, List<BuiltinWineApp>> =
        SuiteGroup.entries
            .mapNotNull { group ->
                val items = apps.filter { it.group == group }
                if (items.isNotEmpty()) group to items else null
            }
            .toMap()
}
