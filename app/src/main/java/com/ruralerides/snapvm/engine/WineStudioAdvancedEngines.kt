package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale

// ============================================================================
// 1. Desktop Shortcuts & Pinned .exe / .lnk App Launcher Store
// ============================================================================

data class WineShortcutPin(
    val id: String,
    val title: String,
    val guestCommand: String,
    val sourceLabel: String = "Pinned",
    val category: String = "Pinned",
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("guestCommand", guestCommand)
        put("sourceLabel", sourceLabel)
        put("category", category)
        put("createdAtMs", createdAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): WineShortcutPin? {
            val cmd = obj.optString("guestCommand", "").trim()
            if (cmd.isEmpty()) return null
            val title = obj.optString("title", "").trim().ifEmpty {
                cmd.substringAfterLast('\\').substringAfterLast('/').substringBeforeLast('.').ifBlank { cmd }
            }
            val id = obj.optString("id", "").trim().ifEmpty {
                "pin_${cmd.lowercase(Locale.ROOT).hashCode().toUInt()}"
            }
            return WineShortcutPin(
                id = id,
                title = title,
                guestCommand = cmd,
                sourceLabel = obj.optString("sourceLabel", "Pinned"),
                category = obj.optString("category", "Pinned"),
                createdAtMs = obj.optLong("createdAtMs", 0L)
            )
        }
    }
}

data class WineDiscoveredShortcut(
    val title: String,
    val guestCommand: String,
    val sourceLabel: String,
    val sourceFile: File
)

object WineShortcutStore {
    private val LAUNCHABLE_EXTENSIONS = setOf("exe", "msi", "bat", "cmd", "lnk", "com", "reg")
    private val WINDOWS_PATH_REGEX = Regex("""[A-Za-z]:\\[^\u0000-\u001F"*<>?|]{2,220}\.(exe|msi|bat|cmd|com)""", RegexOption.IGNORE_CASE)

    fun shortcutsFile(filesDir: File, containerId: Int): File =
        File(filesDir, "wine_shortcuts_vm_${containerId}.json")

    fun loadPinnedShortcuts(filesDir: File, containerId: Int): List<WineShortcutPin> {
        val file = shortcutsFile(filesDir, containerId)
        if (!file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(StandardCharsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    WineShortcutPin.fromJson(item)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePinnedShortcuts(filesDir: File, containerId: Int, pins: List<WineShortcutPin>): Boolean {
        return runCatching {
            val file = shortcutsFile(filesDir, containerId)
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            pins.forEach { arr.put(it.toJson()) }
            file.writeText(arr.toString(2), StandardCharsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    fun pinShortcut(filesDir: File, containerId: Int, pin: WineShortcutPin): List<WineShortcutPin> {
        val existing = loadPinnedShortcuts(filesDir, containerId).toMutableList()
        val normalizedCmd = pin.guestCommand.trim().lowercase(Locale.ROOT)
        existing.removeAll { it.id == pin.id || it.guestCommand.trim().lowercase(Locale.ROOT) == normalizedCmd }
        existing.add(0, pin)
        savePinnedShortcuts(filesDir, containerId, existing)
        return existing
    }

    fun unpinShortcut(filesDir: File, containerId: Int, pinIdOrCommand: String): List<WineShortcutPin> {
        val target = pinIdOrCommand.trim().lowercase(Locale.ROOT)
        val remaining = loadPinnedShortcuts(filesDir, containerId).filterNot {
            it.id.equals(pinIdOrCommand, ignoreCase = true) ||
                it.guestCommand.trim().lowercase(Locale.ROOT) == target
        }
        savePinnedShortcuts(filesDir, containerId, remaining)
        return remaining
    }

    /**
     * Parses a binary Windows Shell Link (`.lnk`) file and extracts its embedded ASCII or UTF-16LE
     * Windows executable target path (e.g., `C:\Program Files\App\app.exe`).
     */
    fun parseWindowsLnkTarget(lnkFile: File): String? {
        if (!lnkFile.isFile || lnkFile.length() < 4L || lnkFile.length() > 512L * 1024L) return null
        return runCatching {
            val bytes = lnkFile.readBytes()
            val ascii = String(bytes, StandardCharsets.ISO_8859_1)
            WINDOWS_PATH_REGEX.find(ascii)?.value?.trim()?.takeIf { it.isNotBlank() }?.let { return@runCatching it }
            val utf16 = String(bytes, StandardCharsets.UTF_16LE)
            WINDOWS_PATH_REGEX.find(utf16)?.value?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /**
     * Symlink-safe scan of Desktop, Start Menu, `E:\` (`drive_c/SnapVM_Apps`), and Program Files
     * inside [prefixDir] to surface `.lnk`, `.exe`, `.msi`, and `.bat` apps for 1-tap pinning.
     */
    fun discoverPrefixShortcuts(prefixDir: File): List<WineDiscoveredShortcut> {
        val driveC = File(prefixDir, "drive_c")
        if (!driveC.isDirectory) return emptyList()

        val roots = listOf(
            "E:\\" to File(driveC, "SnapVM_Apps"),
            "Desktop" to File(driveC, "users/Public/Desktop"),
            "User Desktop" to File(driveC, "users/root/Desktop"),
            "Start Menu" to File(driveC, "ProgramData/Microsoft/Windows/Start Menu"),
            "Program Files" to File(driveC, "Program Files"),
            "Program Files (x86)" to File(driveC, "Program Files (x86)")
        )

        val discovered = LinkedHashMap<String, WineDiscoveredShortcut>()
        val skipNames = setOf("unins000.exe", "uninstall.exe", "uninst.exe", "maintenancetool.exe")

        for ((label, root) in roots) {
            if (!root.isDirectory || Files.isSymbolicLink(root.toPath())) continue
            val maxDepth = if (label.startsWith("Program Files")) 3 else 4
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.add(root to 0)
            var visited = 0
            while (stack.isNotEmpty() && visited < 400) {
                val (dir, depth) = stack.removeFirst()
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (Files.isSymbolicLink(child.toPath())) continue
                    visited++
                    if (child.isDirectory) {
                        if (depth < maxDepth && child.name != "dosdevices") {
                            stack.add(child to (depth + 1))
                        }
                    } else if (child.isFile) {
                        val ext = child.extension.lowercase(Locale.ROOT)
                        if (ext !in LAUNCHABLE_EXTENSIONS) continue
                        val lowerName = child.name.lowercase(Locale.ROOT)
                        if (lowerName in skipNames) continue
                        val guestCmd = if (ext == "lnk") {
                            parseWindowsLnkTarget(child) ?: hostFileToWindowsPath(driveC, child)
                        } else {
                            hostFileToWindowsPath(driveC, child)
                        }
                        val key = guestCmd.lowercase(Locale.ROOT)
                        if (!discovered.containsKey(key)) {
                            discovered[key] = WineDiscoveredShortcut(
                                title = child.nameWithoutExtension.ifBlank { child.name },
                                guestCommand = guestCmd,
                                sourceLabel = "$label • ${child.name}",
                                sourceFile = child
                            )
                        }
                    }
                }
            }
        }
        return discovered.values.sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    /**
     * Writes a real `.bat` shortcut onto the Wine Public Desktop (`C:\users\Public\Desktop`)
     * so Wine's desktop and file manager can launch the pinned app natively too.
     */
    fun createDesktopBatShortcut(prefixDir: File, title: String, targetCommand: String): File? {
        val cleanName = WinePrefixFileBrowser.sanitizeFileName(title) ?: return null
        val desktopDir = File(prefixDir, "drive_c/users/Public/Desktop")
        return runCatching {
            desktopDir.mkdirs()
            val batFile = File(desktopDir, "$cleanName.bat")
            val escaped = targetCommand.trim()
            val batContent = buildString {
                appendLine("@echo off")
                if (escaped.endsWith(".msi", ignoreCase = true)) {
                    appendLine("start \"\" msiexec /i \"$escaped\"")
                } else {
                    appendLine("start \"\" \"$escaped\"")
                }
            }
            batFile.writeText(batContent, StandardCharsets.UTF_8)
            batFile
        }.getOrNull()
    }

    private fun hostFileToWindowsPath(driveC: File, file: File): String {
        val snapApps = File(driveC, "SnapVM_Apps")
        val fileCanonical = runCatching { file.canonicalFile }.getOrDefault(file)
        val snapCanonical = runCatching { snapApps.canonicalFile }.getOrDefault(snapApps)
        if (fileCanonical.path.startsWith(snapCanonical.path + File.separator)) {
            val rel = fileCanonical.path.removePrefix(snapCanonical.path + File.separator).replace('/', '\\')
            return "E:\\$rel"
        }
        val driveCanonical = runCatching { driveC.canonicalFile }.getOrDefault(driveC)
        val rel = fileCanonical.path.removePrefix(driveCanonical.path + File.separator).replace('/', '\\')
        return "C:\\$rel"
    }
}

// ============================================================================
// 2. Live Wine /proc Process Inspector & Killer
// ============================================================================

data class WineRunningProcessInfo(
    val pid: Int,
    val imageName: String,
    val commandLine: String,
    val rssMb: Int,
    val threads: Int,
    val stateCode: String,
    val isCoreDaemon: Boolean
)

object WineProcessInspector {
    private val WINE_PROCESS_MARKERS = listOf(
        "wineserver", "wineboot", "explorer.exe", "services.exe", "winedevice.exe",
        "rpcss.exe", "plugplay.exe", "svchost.exe", "winefile.exe", "taskmgr.exe",
        "winecfg.exe", "cmd.exe", "notepad.exe", "msiexec.exe", "rundll32.exe",
        "libbox64.so", "libfex", "/bin/wine", "wine64", ".exe"
    )
    private val CORE_DAEMON_NAMES = setOf(
        "wineserver", "explorer.exe", "services.exe", "winedevice.exe", "rpcss.exe", "plugplay.exe"
    )

    /**
     * Scans Linux `/proc/<pid>` entries belonging to this app's UID and matching [prefixDir]
     * (via `WINEPREFIX=` in `/proc/<pid>/environ`) or active Wine/Box64 markers in `/proc/<pid>/cmdline`.
     */
    fun listPrefixProcesses(
        prefixDir: File,
        procRoot: File = File("/proc")
    ): List<WineRunningProcessInfo> {
        if (!procRoot.isDirectory) return emptyList()
        val myPid = runCatching { android.os.Process.myPid() }.getOrDefault(-1)
        val prefixCanonical = runCatching { prefixDir.canonicalPath }.getOrDefault(prefixDir.absolutePath)
        val prefixAbs = prefixDir.absolutePath
        val results = mutableListOf<WineRunningProcessInfo>()

        val entries = procRoot.listFiles() ?: return emptyList()
        for (pidDir in entries) {
            val pid = pidDir.name.toIntOrNull() ?: continue
            if (pid <= 1 || pid == myPid) continue

            val cmdBytes = runCatching { File(pidDir, "cmdline").readBytes() }.getOrNull() ?: continue
            if (cmdBytes.isEmpty()) continue
            val cmdLine = cmdBytes
                .map { if (it == 0.toByte()) ' ' else it.toInt().toChar() }
                .joinToString("")
                .trim()
            if (cmdLine.isEmpty()) continue

            val envBytes = runCatching { File(pidDir, "environ").readBytes() }.getOrNull()
            val envText = envBytes?.let { bytes ->
                String(bytes, StandardCharsets.ISO_8859_1)
            }.orEmpty()

            val matchesPrefix = envText.contains("WINEPREFIX=$prefixAbs") ||
                envText.contains("WINEPREFIX=$prefixCanonical") ||
                cmdLine.contains(prefixDir.name)

            val lowerCmd = cmdLine.lowercase(Locale.ROOT)
            val isWineMarker = WINE_PROCESS_MARKERS.any { lowerCmd.contains(it) }
            if (!matchesPrefix && !(envText.isEmpty() && isWineMarker)) continue
            if (!isWineMarker && !matchesPrefix) continue

            val statusText = runCatching { File(pidDir, "status").readText() }.getOrDefault("")
            val rssKb = parseStatusLong(statusText, "VmRSS:")
            val threads = parseStatusLong(statusText, "Threads:").toInt().coerceAtLeast(1)
            val stateCode = parseStatusField(statusText, "State:").take(1).ifBlank { "R" }
            val imageName = extractDisplayImageName(cmdLine)
            val isCore = CORE_DAEMON_NAMES.any { imageName.equals(it, ignoreCase = true) }

            results.add(
                WineRunningProcessInfo(
                    pid = pid,
                    imageName = imageName,
                    commandLine = cmdLine,
                    rssMb = (rssKb / 1024L).toInt().coerceAtLeast(0),
                    threads = threads,
                    stateCode = stateCode,
                    isCoreDaemon = isCore
                )
            )
        }
        return results.sortedWith(compareBy<WineRunningProcessInfo> { it.isCoreDaemon }.thenByDescending { it.rssMb })
    }

    fun extractDisplayImageName(cmdLine: String): String {
        val tokens = cmdLine.split(Regex("\\s+")).filter { it.isNotBlank() }
        val exeToken = tokens.lastOrNull { tok ->
            val lower = tok.lowercase(Locale.ROOT).trim('"', '\'')
            lower.endsWith(".exe") || lower.endsWith(".msi") || lower.endsWith(".bat")
        }
        if (exeToken != null) {
            return exeToken.trim('"', '\'').substringAfterLast('\\').substringAfterLast('/')
        }
        val wineserverTok = tokens.firstOrNull { it.contains("wineserver", ignoreCase = true) }
        if (wineserverTok != null) return "wineserver"
        val wineTok = tokens.firstOrNull { it.endsWith("/wine") || it.endsWith("/wine64") }
        if (wineTok != null) return wineTok.substringAfterLast('/')
        return tokens.firstOrNull()?.substringAfterLast('/')?.substringAfterLast('\\') ?: "wine-process"
    }

    fun killProcessByPid(pid: Int, forceKill: Boolean = false): Boolean {
        if (pid <= 1) return false
        return runCatching {
            val sig = if (forceKill) 9 else 15
            android.system.Os.kill(pid, sig)
            true
        }.getOrElse {
            runCatching {
                android.os.Process.killProcess(pid)
                true
            }.getOrDefault(false)
        }
    }

    private fun parseStatusLong(statusText: String, key: String): Long {
        val line = statusText.lineSequence().firstOrNull { it.startsWith(key) } ?: return 0L
        return line.removePrefix(key).trim().substringBefore(' ').toLongOrNull() ?: 0L
    }

    private fun parseStatusField(statusText: String, key: String): String {
        val line = statusText.lineSequence().firstOrNull { it.startsWith(key) } ?: return ""
        return line.removePrefix(key).trim()
    }
}

// ============================================================================
// 3. Per-App DPI, Resolution, Box64 & DXVK Profile Overrides
// ============================================================================

data class WineAppProfileOverride(
    val executableKey: String,
    val displayName: String,
    val dpiScale: Int? = null,
    val resolution: String? = null,
    val box64Preset: WinlatorBox64Preset? = null,
    val dxWrapper: WineDxWrapperOption? = null,
    val fpsLimit: Int? = null,
    val extraEnvVars: Map<String, String> = emptyMap()
) {
    fun normalizedKey(): String = normalizeExecutableKey(executableKey)

    fun toJson(): JSONObject = JSONObject().apply {
        put("executableKey", normalizedKey())
        put("displayName", displayName)
        if (dpiScale != null) put("dpiScale", dpiScale)
        if (!resolution.isNullOrBlank()) put("resolution", resolution)
        if (box64Preset != null) put("box64Preset", box64Preset.id)
        if (dxWrapper != null) put("dxWrapper", dxWrapper.id)
        if (fpsLimit != null) put("fpsLimit", fpsLimit)
        if (extraEnvVars.isNotEmpty()) {
            put("extraEnvVars", JSONObject().apply {
                extraEnvVars.forEach { (k, v) -> put(k, v) }
            })
        }
    }

    companion object {
        fun normalizeExecutableKey(raw: String): String {
            return raw.trim()
                .trim('"', '\'')
                .substringAfterLast('\\')
                .substringAfterLast('/')
                .substringBefore(' ')
                .lowercase(Locale.ROOT)
        }

        fun fromJson(obj: JSONObject): WineAppProfileOverride? {
            val rawKey = obj.optString("executableKey", "").trim()
            val key = normalizeExecutableKey(rawKey)
            if (key.isEmpty()) return null
            val envObj = obj.optJSONObject("extraEnvVars")
            val envMap = buildMap {
                if (envObj != null) {
                    val keys = envObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, envObj.optString(k, ""))
                    }
                }
            }
            return WineAppProfileOverride(
                executableKey = key,
                displayName = obj.optString("displayName", key).ifBlank { key },
                dpiScale = if (obj.has("dpiScale")) obj.optInt("dpiScale") else null,
                resolution = obj.optString("resolution", "").ifBlank { null },
                box64Preset = obj.optString("box64Preset", "").ifBlank { null }?.let { WinlatorBox64Preset.fromId(it) },
                dxWrapper = obj.optString("dxWrapper", "").ifBlank { null }?.let { WineDxWrapperOption.fromId(it) },
                fpsLimit = if (obj.has("fpsLimit")) obj.optInt("fpsLimit") else null,
                extraEnvVars = envMap
            )
        }
    }
}

object WineAppProfileStore {
    fun profilesFile(filesDir: File, containerId: Int): File =
        File(filesDir, "wine_app_profiles_vm_${containerId}.json")

    fun loadProfiles(filesDir: File, containerId: Int): List<WineAppProfileOverride> {
        val file = profilesFile(filesDir, containerId)
        if (!file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(StandardCharsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    WineAppProfileOverride.fromJson(item)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveProfiles(filesDir: File, containerId: Int, profiles: List<WineAppProfileOverride>): Boolean {
        return runCatching {
            val file = profilesFile(filesDir, containerId)
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            profiles.forEach { arr.put(it.toJson()) }
            file.writeText(arr.toString(2), StandardCharsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    fun upsertProfile(
        filesDir: File,
        containerId: Int,
        profile: WineAppProfileOverride
    ): List<WineAppProfileOverride> {
        val normalized = profile.copy(executableKey = profile.normalizedKey())
        val updated = loadProfiles(filesDir, containerId)
            .filterNot { it.normalizedKey() == normalized.executableKey }
            .toMutableList()
        updated.add(0, normalized)
        saveProfiles(filesDir, containerId, updated)
        return updated
    }

    fun deleteProfile(
        filesDir: File,
        containerId: Int,
        executableKey: String
    ): List<WineAppProfileOverride> {
        val key = WineAppProfileOverride.normalizeExecutableKey(executableKey)
        val remaining = loadProfiles(filesDir, containerId).filterNot { it.normalizedKey() == key }
        saveProfiles(filesDir, containerId, remaining)
        return remaining
    }

    fun findOverrideForCommand(
        profiles: List<WineAppProfileOverride>,
        guestCommand: String
    ): WineAppProfileOverride? {
        if (profiles.isEmpty() || guestCommand.isBlank()) return null
        val tokens = guestCommand.split(Regex("\\s+")).filter { it.isNotBlank() }
        val candidateKeys = buildList {
            tokens.forEach { tok ->
                val norm = WineAppProfileOverride.normalizeExecutableKey(tok)
                if (norm.isNotEmpty()) add(norm)
            }
            add(WineAppProfileOverride.normalizeExecutableKey(guestCommand))
        }.distinct()
        return profiles.firstOrNull { profile ->
            val key = profile.normalizedKey()
            candidateKeys.any { it == key }
        }
    }

    /**
     * Merges a per-app override into a child Wine launch environment map (Box64 Dynarec flags,
     * DXVK/VKD3D overrides, FPS cap, and custom variables).
     */
    fun applyProfileToLaunchEnv(
        env: MutableMap<String, String>,
        profile: WineAppProfileOverride
    ) {
        profile.box64Preset?.let { preset ->
            env.putAll(preset.envVars)
        }
        profile.dxWrapper?.let { dx ->
            val currentOverrides = env["WINEDLLOVERRIDES"].orEmpty()
            val extra = dx.dllOverrides
            if (extra.isNotBlank()) {
                env["WINEDLLOVERRIDES"] = if (currentOverrides.isBlank()) extra else "$currentOverrides;$extra"
            }
        }
        profile.fpsLimit?.let { cap ->
            if (cap > 0) env["DXVK_FRAME_RATE"] = cap.toString() else env.remove("DXVK_FRAME_RATE")
        }
        profile.dpiScale?.let { dpi ->
            env["SNAPVM_APP_DPI"] = dpi.toString()
        }
        profile.resolution?.let { res ->
            env["SNAPVM_APP_RES"] = res
        }
        profile.extraEnvVars.forEach { (k, v) ->
            val cleanKey = k.trim()
            if (cleanKey.isNotEmpty()) env[cleanKey] = v.trim()
        }
    }

    /**
     * Applies per-app Wine registry defaults (`[Software\\Wine\\AppDefaults\\<exe>\\...]`)
     * directly into `<prefixDir>/user.reg` so Wine honors per-app DPI and resolution natively.
     */
    fun applyProfilesToUserReg(prefixDir: File, profiles: List<WineAppProfileOverride>): Boolean {
        if (profiles.isEmpty()) return true
        val userReg = File(prefixDir, "user.reg")
        return runCatching {
            val existing = if (userReg.isFile) userReg.readText(StandardCharsets.UTF_8) else "WINE REGISTRY Version 2\n"
            val cleaned = stripPreviousAppDefaultsBlock(existing)
            val block = buildString {
                appendLine()
                appendLine("; --- SNAPVM_APP_PROFILES_BEGIN ---")
                profiles.forEach { profile ->
                    val exe = profile.normalizedKey()
                    if (exe.isBlank()) return@forEach
                    profile.resolution?.takeIf { it.contains("x", ignoreCase = true) }?.let { res ->
                        appendLine("[Software\\\\Wine\\\\AppDefaults\\\\$exe\\\\X11 Driver]")
                        appendLine("\"Desktop\"=\"$res\"")
                        appendLine()
                    }
                    profile.dpiScale?.takeIf { it in 72..240 }?.let { dpi ->
                        val hex = String.format(Locale.US, "%08x", dpi)
                        appendLine("[Software\\\\Wine\\\\AppDefaults\\\\$exe\\\\Fonts]")
                        appendLine("\"LogPixels\"=dword:$hex")
                        appendLine()
                    }
                }
                appendLine("; --- SNAPVM_APP_PROFILES_END ---")
            }
            userReg.parentFile?.mkdirs()
            userReg.writeText(cleaned.trimEnd() + "\n" + block, StandardCharsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    private fun stripPreviousAppDefaultsBlock(text: String): String {
        val startIdx = text.indexOf("; --- SNAPVM_APP_PROFILES_BEGIN ---")
        if (startIdx < 0) return text
        val endMarker = "; --- SNAPVM_APP_PROFILES_END ---"
        val endIdx = text.indexOf(endMarker, startIdx)
        return if (endIdx >= 0) {
            text.removeRange(startIdx, endIdx + endMarker.length)
        } else {
            text.substring(0, startIdx)
        }
    }
}

// ============================================================================
// 4. Built-in Wine Prefix File Browser & Android Storage Transfer Engine
// ============================================================================

data class WinePrefixFileEntry(
    val file: File,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val windowsPath: String,
    val isLaunchable: Boolean
)

enum class WineBrowserRoot(val label: String, val driveLetter: String) {
    DRIVE_E("E:\\ SnapVM Apps", "E:"),
    DRIVE_C("C:\\ Drive", "C:"),
    DESKTOP("Desktop", "C:"),
    PROGRAM_FILES("Program Files", "C:"),
    DRIVE_D("D:\\ Downloads", "D:")
}

object WinePrefixFileBrowser {
    private val LAUNCHABLE_EXTS = setOf("exe", "msi", "bat", "cmd", "reg", "lnk", "com")

    fun resolveRootDir(filesDir: File, prefixDir: File, root: WineBrowserRoot): File {
        val target = when (root) {
            WineBrowserRoot.DRIVE_E -> File(prefixDir, "drive_c/SnapVM_Apps")
            WineBrowserRoot.DRIVE_C -> File(prefixDir, "drive_c")
            WineBrowserRoot.DESKTOP -> File(prefixDir, "drive_c/users/Public/Desktop")
            WineBrowserRoot.PROGRAM_FILES -> File(prefixDir, "drive_c/Program Files")
            WineBrowserRoot.DRIVE_D -> {
                val publicDl = File("/storage/emulated/0/Download")
                if (publicDl.exists() && publicDl.canRead() && publicDl.list() != null) {
                    publicDl
                } else {
                    File(filesDir, "shared_downloads")
                }
            }
        }
        if (!target.exists()) runCatching { target.mkdirs() }
        return target
    }

    fun listDirectory(
        rootDir: File,
        currentDir: File,
        rootKind: WineBrowserRoot
    ): List<WinePrefixFileEntry> {
        if (!isWithinRoot(rootDir, currentDir) || !currentDir.isDirectory) return emptyList()
        val children = currentDir.listFiles() ?: return emptyList()
        return children
            .filter { !Files.isSymbolicLink(it.toPath()) }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
            .map { child ->
                val ext = child.extension.lowercase(Locale.ROOT)
                WinePrefixFileEntry(
                    file = child,
                    name = child.name,
                    isDirectory = child.isDirectory,
                    sizeBytes = if (child.isFile) child.length() else 0L,
                    lastModifiedMs = child.lastModified(),
                    windowsPath = toWindowsPath(rootDir, child, rootKind),
                    isLaunchable = child.isFile && ext in LAUNCHABLE_EXTS
                )
            }
    }

    fun toWindowsPath(rootDir: File, target: File, rootKind: WineBrowserRoot): String {
        val rootCan = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
        val targetCan = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        val rel = targetCan.removePrefix(rootCan).trimStart(File.separatorChar).replace('/', '\\')
        val basePrefix = when (rootKind) {
            WineBrowserRoot.DRIVE_E -> "E:\\"
            WineBrowserRoot.DRIVE_C -> "C:\\"
            WineBrowserRoot.DESKTOP -> "C:\\users\\Public\\Desktop\\"
            WineBrowserRoot.PROGRAM_FILES -> "C:\\Program Files\\"
            WineBrowserRoot.DRIVE_D -> "D:\\"
        }
        return if (rel.isEmpty()) basePrefix else "$basePrefix$rel"
    }

    fun isWithinRoot(rootDir: File, candidate: File): Boolean = runCatching {
        val rootCan = rootDir.canonicalPath
        val candCan = candidate.canonicalPath
        candCan == rootCan || candCan.startsWith(rootCan + File.separator)
    }.getOrDefault(false)

    fun createSubfolder(parentDir: File, folderName: String): File? {
        val safe = sanitizeFileName(folderName) ?: return null
        val target = File(parentDir, safe)
        return if (target.exists() || target.mkdirs()) target else null
    }

    fun deleteEntrySafely(rootDir: File, entry: File): Boolean {
        if (!isWithinRoot(rootDir, entry)) return false
        if (runCatching { entry.canonicalPath == rootDir.canonicalPath }.getOrDefault(true)) return false
        if (Files.isSymbolicLink(entry.toPath())) return runCatching { Files.deleteIfExists(entry.toPath()) }.getOrDefault(false)
        return if (entry.isDirectory) {
            runCatching { WineContainerConfigStore.deleteDirectorySymlinkSafe(entry); !entry.exists() }.getOrDefault(false)
        } else {
            runCatching { entry.delete() }.getOrDefault(false)
        }
    }

    fun importFromStream(targetDir: File, fileName: String, input: InputStream): File? {
        val safe = sanitizeFileName(fileName) ?: return null
        return runCatching {
            targetDir.mkdirs()
            val outFile = File(targetDir, safe)
            FileOutputStream(outFile).use { fos ->
                input.copyTo(fos)
            }
            outFile
        }.getOrNull()
    }

    fun exportToStream(sourceFile: File, output: OutputStream): Boolean {
        if (!sourceFile.isFile) return false
        return runCatching {
            FileInputStream(sourceFile).use { fis ->
                fis.copyTo(output)
            }
            true
        }.getOrDefault(false)
    }

    fun sanitizeFileName(raw: String): String? {
        val cleaned = raw.trim()
            .replace('/', '_')
            .replace('\\', '_')
            .replace("..", "")
            .replace(Regex("[\u0000-\u001F:*?\"<>|]"), "_")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }
}
