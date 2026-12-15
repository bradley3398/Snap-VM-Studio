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
        BuiltinWineApp("write", "Windows Write", "Lightweight .rtf / .wri document editor", "write.exe", "write.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("notepad", "Notepad", "Fast plain-text editor", "notepad.exe", "notepad.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("calc", "Calculator", "Standard & scientific Windows calculator", "calc.exe", "calc.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("charmap", "Character Map", "Inspect Unicode glyphs & installed TrueType fonts", "charmap.exe", "charmap.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("iexplore", "Wine Gecko Browser", "Built-in lightweight HTML viewer", "iexplore.exe", "iexplore.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("clock", "Windows Clock", "Classic analog & digital desktop clock", "clock.exe", "clock.exe", SuiteGroup.PRODUCTIVITY, false),
        BuiltinWineApp("view", "Metafile Viewer", "Inspect Windows .wmf / .emf vector graphics", "view.exe", "view.exe", SuiteGroup.PRODUCTIVITY, false),

        // System & Control Panel
        BuiltinWineApp("winecfg", "Wine Configuration", "Windows version, drives, graphics & audio", "winecfg.exe", "winecfg.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("control", "Control Panel", "System settings & applets", "control.exe", "control.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("uninstaller", "Add / Remove Programs", "Uninstall Windows software cleanly", "uninstaller.exe", "uninstaller.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("appwiz_cpl", "Programs & Features", "Control Panel software manager (appwiz.cpl)", "control.exe", "control.exe appwiz.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("sysdm_cpl", "System Properties", "Computer name, env vars & hardware (sysdm.cpl)", "control.exe", "control.exe sysdm.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("desk_cpl", "Display Settings", "Desktop resolution & appearance (desk.cpl)", "control.exe", "control.exe desk.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("mmsys_cpl", "Sound & Audio", "Playback & capture device routing (mmsys.cpl)", "control.exe", "control.exe mmsys.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("main_cpl", "Mouse & Pointer", "Pointer speed & button configuration (main.cpl)", "control.exe", "control.exe main.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("timedate_cpl", "Date & Time", "Timezone & calendar settings (timedate.cpl)", "control.exe", "control.exe timedate.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("intl_cpl", "Region & Language", "Locale, currency & date formats (intl.cpl)", "control.exe", "control.exe intl.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("joy_cpl", "Game Controllers", "Test XInput & DirectInput gamepads", "control.exe", "control.exe joy.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("inet_cpl", "Internet Settings", "Proxy & TLS network configuration", "control.exe", "control.exe inetcpl.cpl", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("taskmgr", "Task Manager", "Inspect live Windows processes & CPU", "taskmgr.exe", "taskmgr.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("dxdiag", "DirectX Diagnostic", "Verify Direct3D, Vulkan & Audio", "dxdiag.exe", "dxdiag.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("msinfo32", "System Information", "Hardware resources, drivers & software summary", "msinfo32.exe", "msinfo32.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("winver", "Windows Version", "Display active Windows build & Wine version", "winver.exe", "winver.exe", SuiteGroup.SYSTEM_CONTROL, false),
        BuiltinWineApp("wineboot_reboot", "Restart Windows Session", "Clean simulated Windows reboot", "wineboot.exe", "wineboot.exe -r", SuiteGroup.SYSTEM_CONTROL, false),

        // Classic & Help
        BuiltinWineApp("winemine", "WineMine", "Classic Minesweeper puzzle game", "winemine.exe", "winemine.exe", SuiteGroup.CLASSIC_HELP, false),
        BuiltinWineApp("progman", "Program Manager", "Retro Windows 3.1/NT program launcher", "progman.exe", "progman.exe", SuiteGroup.CLASSIC_HELP, false),
        BuiltinWineApp("hh", "HTML Help Viewer", "Open .chm Windows help manuals", "hh.exe", "hh.exe", SuiteGroup.CLASSIC_HELP, false),
        BuiltinWineApp("winhlp32", "WinHelp32 Viewer", "Open legacy .hlp documentation", "winhlp32.exe", "winhlp32.exe", SuiteGroup.CLASSIC_HELP, false),

        // Developer Tools (Advanced Mode)
        BuiltinWineApp("wineconsole_cmd", "Command Prompt", "Interactive Windows console (wineconsole)", "wineconsole.exe", "wineconsole.exe cmd", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("cmd_shell", "CMD Shell", "Classic Windows command interpreter (cmd.exe)", "cmd.exe", "cmd.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("regedit", "Registry Editor", "Inspect & edit Windows registry hives", "regedit.exe", "regedit.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("oleview", "OLE/COM Object Viewer", "Inspect registered COM/ActiveX servers", "oleview.exe", "oleview.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("msiexec", "Windows Installer CLI", "Run .msi packages manually", "msiexec.exe", "msiexec.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("winedbg", "Wine Debugger", "Interactive crash & symbol debugger", "winedbg.exe", "winedbg.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("tasklist", "Task List CLI", "List active Windows PIDs & modules", "tasklist.exe", "cmd.exe /k tasklist.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("systeminfo", "System Info CLI", "Inspect OS build, CPU & memory details", "systeminfo.exe", "cmd.exe /k systeminfo.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("ipconfig", "IP Config CLI", "Inspect IPv4/IPv6 network adapters & DNS", "ipconfig.exe", "cmd.exe /k ipconfig.exe /all", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("netstat", "Netstat CLI", "Inspect active TCP/UDP sockets & ports", "netstat.exe", "cmd.exe /k netstat.exe -an", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("regsvr32", "DLL Registrar (regsvr32)", "Register or unregister ActiveX .dll/.ocx", "regsvr32.exe", "cmd.exe /k regsvr32.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("rundll32", "RunDLL32 Host", "Invoke exported Windows DLL entrypoints", "rundll32.exe", "cmd.exe /k rundll32.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("wscript", "Windows Script Host", "Run .vbs / .js / .wsf automation scripts", "wscript.exe", "wscript.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("cscript", "Console Script Host", "Run .vbs / .js scripts in console mode", "cscript.exe", "cmd.exe /k cscript.exe //?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("mshta", "HTML Application Host", "Launch Windows .hta desktop utilities", "mshta.exe", "mshta.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("certutil", "Certificate & Hash CLI", "Verify SHA256 hashes & X.509 certificates", "certutil.exe", "cmd.exe /k certutil.exe -?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("expand", "CAB Archive Expander", "Extract DirectX & Windows .cab files", "expand.exe", "cmd.exe /k expand.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("robocopy", "Robocopy File Sync", "Robust multi-directory file synchronization", "robocopy.exe", "cmd.exe /k robocopy.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("wmic", "WMI Diagnostics CLI", "Query Win32_VideoController & OS via WMI", "wmic.exe", "cmd.exe /k wmic.exe path win32_VideoController get Name,DriverVersion", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("where_cli", "Locate Binary (where)", "Resolve executables & DLLs in PATH", "where.exe", "cmd.exe /k where.exe cmd.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("findstr_cli", "Regex Search (findstr)", "Search text & logs inside Wine prefix", "findstr.exe", "cmd.exe /k findstr.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("attrib_cli", "File Attributes (attrib)", "View or toggle Read-Only/Hidden file flags", "attrib.exe", "cmd.exe /k attrib.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("fc_cli", "File Compare (fc)", "Diff two files or PE binaries byte-by-byte", "fc.exe", "cmd.exe /k fc.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("hostname_cli", "Host Name CLI", "Print active Windows computer hostname", "hostname.exe", "cmd.exe /k hostname.exe", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("whoami_cli", "WhoAmI Identity CLI", "Inspect current Windows user & privileges", "whoami.exe", "cmd.exe /k whoami.exe /all", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("net_cli", "Network Control (net)", "Inspect Windows shares, users & services", "net.exe", "cmd.exe /k net.exe help", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("netsh_cli", "Netsh CLI", "Inspect Winsock, firewall & adapter state", "netsh.exe", "cmd.exe /k netsh.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("ping_cli", "ICMP Ping CLI", "Test live IPv4/DNS reachability inside Wine", "ping.exe", "cmd.exe /k ping.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("route_cli", "Routing Table (route)", "Inspect guest IPv4 routing table", "route.exe", "cmd.exe /k route.exe print", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("tracert_cli", "Trace Route (tracert)", "Trace network hops from Wine prefix", "tracert.exe", "cmd.exe /k tracert.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("sc_cli", "Service Control (sc)", "Query or manage Windows NT services", "sc.exe", "cmd.exe /k sc.exe query", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("schtasks_cli", "Scheduled Tasks (schtasks)", "List or manage Windows scheduled jobs", "schtasks.exe", "cmd.exe /k schtasks.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("xcopy_cli", "Extended Copy (xcopy)", "Copy directory trees & attributes cleanly", "xcopy.exe", "cmd.exe /k xcopy.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("icacls_cli", "ACL Permissions (icacls)", "Inspect NTFS & Wine file access permissions", "icacls.exe", "cmd.exe /k icacls.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("fsutil_cli", "Filesystem Util (fsutil)", "Query drive free space & volume metadata", "fsutil.exe", "cmd.exe /k fsutil.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("sort_cli", "Stream Sort (sort)", "Sort stdin or text files inside CMD", "sort.exe", "cmd.exe /k sort.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("taskkill_cli", "Process Terminator (taskkill)", "Stop unresponsive Windows tasks by PID/name", "taskkill.exe", "cmd.exe /k taskkill.exe /?", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("tree_cli", "Directory Tree (tree)", "Render ASCII folder hierarchy of C:\\", "tree.com", "cmd.exe /k tree.com C:\\", SuiteGroup.DEVELOPER_TOOLS, false),
        BuiltinWineApp("chkdsk_cli", "Disk Check (chkdsk)", "Inspect virtual C: filesystem metadata", "chkdsk.exe", "cmd.exe /k chkdsk.exe /?", SuiteGroup.DEVELOPER_TOOLS, false)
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
