package com.ruralerides.snapvm.engine

import java.io.File

data class InstalledWineApp(
    val id: String,
    val title: String,
    val guestCommand: String,
    val sourceLabel: String,
    val iconPath: String? = null
)

/**
 * Bulletproof 3-layer installed Windows application scanner for SnapVM Studio's Start Menu:
 *  - Layer 1: Pure-Kotlin Wine Registry `Uninstall` key parser (`system.reg` + `user.reg`, 64-bit & Wow6432Node)
 *  - Layer 2: Recursive Start Menu & Desktop `.lnk` shortcut parser
 *  - Layer 3: `Program Files`, `Program Files (x86)`, `AppData\Local\Programs`, and known app install paths
 *
 * Strictly excludes uninstallers, updaters, crash reporters, helpers, and `E:\` raw installers.
 */
object WineInstalledAppsScanner {

    private val EXCLUDE_EXACT_PREFIXES = listOf(
        "unins", "uninstall", "setup", "updater", "update", "crashreporter",
        "maintenanceservice", "elevation_service", "notification_helper",
        "chrome_proxy", "vcredist", "dxsetup", "redist",
        "openal-info", "makemhr", "alsoft-config", "cnc-ddraw", "config", "info"
    )

    private val KNOWN_RELATIVE_APP_PATHS: List<Pair<String, String>> = listOf(
        "Google Chrome" to "drive_c/Program Files/Google/Chrome/Application/chrome.exe",
        "Google Chrome" to "drive_c/Program Files (x86)/Google/Chrome/Application/chrome.exe",
        "Mozilla Firefox" to "drive_c/Program Files/Mozilla Firefox/firefox.exe",
        "Mozilla Firefox" to "drive_c/Program Files (x86)/Mozilla Firefox/firefox.exe",
        "Pale Moon" to "drive_c/Program Files/Pale Moon/palemoon.exe",
        "K-Meleon" to "drive_c/Program Files/K-Meleon/k-meleon.exe",
        "K-Meleon" to "drive_c/Program Files (x86)/K-Meleon/k-meleon.exe",
        "Supermium" to "drive_c/Program Files/Supermium/chrome.exe",
        "ONLYOFFICE Desktop Editors" to "drive_c/Program Files/ONLYOFFICE/DesktopEditors/DesktopEditors.exe",
        "Steam" to "drive_c/Program Files (x86)/Steam/steam.exe",
        "Steam" to "drive_c/Program Files/Steam/steam.exe",
        "VLC Media Player" to "drive_c/Program Files/VideoLAN/VLC/vlc.exe",
        "VLC Media Player" to "drive_c/Program Files (x86)/VideoLAN/VLC/vlc.exe",
        "Notepad++" to "drive_c/Program Files/Notepad++/notepad++.exe",
        "Notepad++" to "drive_c/Program Files (x86)/Notepad++/notepad++.exe",
        "7-Zip File Manager" to "drive_c/Program Files/7-Zip/7zFM.exe",
        "7-Zip File Manager" to "drive_c/Program Files (x86)/7-Zip/7zFM.exe",
        "SumatraPDF" to "drive_c/Program Files/SumatraPDF/SumatraPDF.exe",
        "IrfanView" to "drive_c/Program Files/IrfanView/i_view64.exe",
        "FileZilla" to "drive_c/Program Files/FileZilla FTP Client/filezilla.exe"
    )

    fun discoverInstalledApps(prefixDir: File): List<InstalledWineApp> {
        if (!prefixDir.isDirectory) return emptyList()
        val discovered = LinkedHashMap<String, InstalledWineApp>()

        // Layer 1: Registry Uninstall Subkeys (highest priority for friendly DisplayName)
        parseRegistryUninstall(prefixDir, discovered)

        // Layer 2: Start Menu & Desktop .lnk Shortcuts
        parseLnkShortcuts(prefixDir, discovered)

        // Layer 3: Known Paths + General Program Files / AppData\Local\Programs Scan
        scanKnownAndProgramFolders(prefixDir, discovered)

        return discovered.values.sortedBy { it.title.lowercase() }
    }

    private fun parseRegistryUninstall(prefixDir: File, outMap: MutableMap<String, InstalledWineApp>) {
        val regFiles = listOf(File(prefixDir, "system.reg"), File(prefixDir, "user.reg"))
        for (reg in regFiles) {
            if (!reg.isFile) continue
            runCatching {
                var inUninstallKey = false
                var displayName = ""
                var displayIcon = ""
                var installLocation = ""

                fun flushCurrent() {
                    if (inUninstallKey && displayName.isNotBlank()) {
                        addAppFromUninstall(prefixDir, displayName, displayIcon, installLocation, outMap)
                    }
                }

                reg.forEachLine(Charsets.UTF_8) { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("[") && trimmed.contains("]")) {
                        flushCurrent()
                        val keyHeader = trimmed.substringAfter('[').substringBefore(']').lowercase()
                        inUninstallKey = keyHeader.contains("currentversion\\\\uninstall\\\\") ||
                            keyHeader.contains("currentversion\\uninstall\\")
                        displayName = ""
                        displayIcon = ""
                        installLocation = ""
                    } else if (inUninstallKey && trimmed.contains("=")) {
                        val parts = trimmed.split("=", limit = 2)
                        val k = parts[0].trim().removeSurrounding("\"").lowercase()
                        val v = unescapeRegString(parts[1].trim().removeSurrounding("\""))
                        when (k) {
                            "displayname" -> displayName = v
                            "displayicon" -> displayIcon = v
                            "installlocation" -> installLocation = v
                        }
                    }
                }
                flushCurrent()
            }
        }
    }

    private fun unescapeRegString(raw: String): String =
        raw.replace("\\\\", "\\").replace("\\\"", "\"").trim()

    private fun addAppFromUninstall(
        prefixDir: File,
        name: String,
        icon: String,
        location: String,
        outMap: MutableMap<String, InstalledWineApp>
    ) {
        if (isExcludedTitleOrFile(name)) return

        var resolvedExeWinPath: String? = null

        // 1. Check DisplayIcon first (strip ",0" icon index suffix)
        if (icon.isNotBlank()) {
            val cleanedIcon = icon.substringBefore(',').trim().removeSurrounding("\"")
            if (cleanedIcon.lowercase().endsWith(".exe")) {
                val fileName = cleanedIcon.replace('\\', '/').substringAfterLast('/')
                if (!isExcludedTitleOrFile(fileName) && !isInstallerDrivePath(cleanedIcon)) {
                    resolvedExeWinPath = cleanedIcon
                }
            }
        }

        // 2. Fallback: scan InstallLocation directory for primary .exe
        if (resolvedExeWinPath == null && location.isNotBlank()) {
            val locDir = resolveWindowsPathInPrefix(prefixDir, location)
            if (locDir != null && locDir.isDirectory) {
                val exeCandidates = locDir.listFiles()
                    ?.filter { it.isFile && it.name.lowercase().endsWith(".exe") && !isExcludedTitleOrFile(it.name) }
                    .orEmpty()
                val preferred = exeCandidates.firstOrNull { cand ->
                    name.lowercase().contains(cand.nameWithoutExtension.lowercase())
                } ?: exeCandidates.firstOrNull()
                if (preferred != null) {
                    resolvedExeWinPath = windowsPathFromUnix(prefixDir, preferred)
                }
            }
        }

        if (resolvedExeWinPath != null && !isInstallerDrivePath(resolvedExeWinPath)) {
            val normKey = normalizeWinPathKey(resolvedExeWinPath)
            outMap[normKey] = InstalledWineApp(
                id = "reg_${normKey.hashCode().toUInt().toString(16)}",
                title = name.trim(),
                guestCommand = resolvedExeWinPath,
                sourceLabel = "Installed Apps",
                iconPath = icon.takeIf { it.isNotBlank() }
            )
        }
    }

    private fun parseLnkShortcuts(prefixDir: File, outMap: MutableMap<String, InstalledWineApp>) {
        val searchDirs = mutableListOf(
            File(prefixDir, "drive_c/ProgramData/Microsoft/Windows/Start Menu/Programs"),
            File(prefixDir, "drive_c/users/Public/Desktop"),
            File(prefixDir, "drive_c/users/Public/Start Menu/Programs")
        )
        File(prefixDir, "drive_c/users").listFiles()?.filter { it.isDirectory }?.forEach { userDir ->
            searchDirs.add(File(userDir, "AppData/Roaming/Microsoft/Windows/Start Menu/Programs"))
            searchDirs.add(File(userDir, "Start Menu/Programs"))
            searchDirs.add(File(userDir, "Desktop"))
        }

        searchDirs.forEach { dir ->
            if (dir.isDirectory) {
                walkLnkFiles(dir, depth = 0) { lnkFile ->
                    val target = WineShortcutStore.parseWindowsLnkTarget(lnkFile) ?: return@walkLnkFiles
                    if (!target.lowercase().endsWith(".exe")) return@walkLnkFiles
                    if (isInstallerDrivePath(target)) return@walkLnkFiles
                    val targetName = target.replace('\\', '/').substringAfterLast('/')
                    val title = lnkFile.nameWithoutExtension.trim()
                    if (title.isEmpty() || isExcludedTitleOrFile(targetName) || isExcludedTitleOrFile(title)) {
                        return@walkLnkFiles
                    }
                    val normKey = normalizeWinPathKey(target)
                    val existing = outMap[normKey]
                    if (existing == null) {
                        outMap[normKey] = InstalledWineApp(
                            id = "lnk_${normKey.hashCode().toUInt().toString(16)}",
                            title = title,
                            guestCommand = target,
                            sourceLabel = "Start Menu"
                        )
                    }
                }
            }
        }
    }

    private fun walkLnkFiles(dir: File, depth: Int, onLnk: (File) -> Unit) {
        if (depth > 5) return
        dir.listFiles()?.forEach { file ->
            if (file.isDirectory) {
                walkLnkFiles(file, depth + 1, onLnk)
            } else if (file.name.lowercase().endsWith(".lnk")) {
                onLnk(file)
            }
        }
    }

    private fun scanKnownAndProgramFolders(prefixDir: File, outMap: MutableMap<String, InstalledWineApp>) {
        // Known browser & app paths (including user-scoped Chrome)
        KNOWN_RELATIVE_APP_PATHS.forEach { (friendlyTitle, relPath) ->
            val candidate = File(prefixDir, relPath)
            if (candidate.isFile) {
                val winPath = windowsPathFromUnix(prefixDir, candidate)
                val normKey = normalizeWinPathKey(winPath)
                if (!outMap.containsKey(normKey)) {
                    outMap[normKey] = InstalledWineApp(
                        id = "known_${normKey.hashCode().toUInt().toString(16)}",
                        title = friendlyTitle,
                        guestCommand = winPath,
                        sourceLabel = "Installed Apps"
                    )
                }
            }
        }
        File(prefixDir, "drive_c/users").listFiles()?.filter { it.isDirectory }?.forEach { userDir ->
            val userChrome = File(userDir, "AppData/Local/Google/Chrome/Application/chrome.exe")
            if (userChrome.isFile) {
                val winPath = windowsPathFromUnix(prefixDir, userChrome)
                val normKey = normalizeWinPathKey(winPath)
                if (!outMap.containsKey(normKey)) {
                    outMap[normKey] = InstalledWineApp(
                        id = "known_${normKey.hashCode().toUInt().toString(16)}",
                        title = "Google Chrome",
                        guestCommand = winPath,
                        sourceLabel = "Installed Apps"
                    )
                }
            }
        }

        val rootDirs = mutableListOf(
            File(prefixDir, "drive_c/Program Files"),
            File(prefixDir, "drive_c/Program Files (x86)")
        )
        File(prefixDir, "drive_c/users").listFiles()?.filter { it.isDirectory }?.forEach { userDir ->
            rootDirs.add(File(userDir, "AppData/Local/Programs"))
        }

        val skippedSystemFolders = setOf(
            "common files", "internet explorer", "windows media player", "windows nt", "wine", "microsoft"
        )
        rootDirs.forEach { root ->
            if (!root.isDirectory) return@forEach
            root.listFiles()?.filter { it.isDirectory }?.forEach { appFolder ->
                if (skippedSystemFolders.contains(appFolder.name.lowercase())) return@forEach
                scanAppFolderForPrimaryExe(prefixDir, appFolder, depth = 0, outMap = outMap)
            }
        }
    }

    private fun scanAppFolderForPrimaryExe(
        prefixDir: File,
        folder: File,
        depth: Int,
        outMap: MutableMap<String, InstalledWineApp>
    ) {
        if (depth > 2) return
        val files = folder.listFiles() ?: return
        val exes = files.filter {
            it.isFile && it.name.lowercase().endsWith(".exe") && !isExcludedTitleOrFile(it.name)
        }
        exes.forEach { exe ->
            val winPath = windowsPathFromUnix(prefixDir, exe)
            val normKey = normalizeWinPathKey(winPath)
            if (!outMap.containsKey(normKey)) {
                val folderTitle = folder.name.replace('_', ' ').trim()
                val title = if (exes.size == 1 && folderTitle.length >= 2) {
                    folderTitle
                } else {
                    exe.nameWithoutExtension.replace('_', ' ').replace('-', ' ').trim()
                }
                outMap[normKey] = InstalledWineApp(
                    id = "prog_${normKey.hashCode().toUInt().toString(16)}",
                    title = title,
                    guestCommand = winPath,
                    sourceLabel = "Program Files"
                )
            }
        }
        if (depth < 2) {
            files.filter { it.isDirectory }.forEach { sub ->
                scanAppFolderForPrimaryExe(prefixDir, sub, depth + 1, outMap)
            }
        }
    }

    fun isExcludedTitleOrFile(raw: String): Boolean {
        val clean = raw.trim().lowercase().removeSuffix(".exe")
        if (clean.isEmpty()) return true
        return EXCLUDE_EXACT_PREFIXES.any { token ->
            clean.startsWith(token) || clean.contains(token)
        }
    }

    private fun isInstallerDrivePath(winPath: String): Boolean {
        val low = winPath.trim().replace('/', '\\').lowercase()
        return low.startsWith("e:\\") || low.contains("\\snapvm_apps\\")
    }

    private fun normalizeWinPathKey(winPath: String): String =
        winPath.trim().removeSurrounding("\"").replace('/', '\\').lowercase()

    private fun resolveWindowsPathInPrefix(prefixDir: File, winPath: String): File? {
        val clean = winPath.trim().removeSurrounding("\"").replace('\\', '/')
        return when {
            clean.startsWith("C:/", ignoreCase = true) -> File(prefixDir, "drive_c/${clean.substring(3)}")
            clean.startsWith("c:/", ignoreCase = true) -> File(prefixDir, "drive_c/${clean.substring(3)}")
            else -> null
        }
    }

    private fun windowsPathFromUnix(prefixDir: File, file: File): String {
        val driveC = File(prefixDir, "drive_c")
        val normalized = file.absolutePath.replace('\\', '/')
        val driveCPrefix = driveC.absolutePath.replace('\\', '/').trimEnd('/') + "/"
        if (normalized.startsWith(driveCPrefix)) {
            val rel = normalized.substring(driveCPrefix.length)
            return "C:\\${rel.replace('/', '\\')}"
        }
        val idx = normalized.indexOf("drive_c/")
        if (idx >= 0) {
            return "C:\\${normalized.substring(idx + "drive_c/".length).replace('/', '\\')}"
        }
        return file.absolutePath
    }
}
