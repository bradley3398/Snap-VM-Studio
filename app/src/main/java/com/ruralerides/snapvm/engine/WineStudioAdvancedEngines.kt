package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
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

    fun savePinnedShortcuts(filesDir: File, containerId: Int, pins: List<WineShortcutPin>): Boolean =
        ContainerLockManager.withSyncContainerLock(containerId) {
            runCatching {
                val file = shortcutsFile(filesDir, containerId)
                file.parentFile?.mkdirs()
                val arr = JSONArray()
                pins.forEach { arr.put(it.toJson()) }
                ContainerLockManager.unlinkBeforeWrite(file)
                ContainerLockManager.atomicWriteText(file, arr.toString(2), StandardCharsets.UTF_8)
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
            ContainerLockManager.unlinkBeforeWrite(batFile)
            ContainerLockManager.atomicWriteText(batFile, batContent, StandardCharsets.UTF_8)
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

// Note: WineAppProfileOverride and WineAppProfileStore are declared in WineAppProfileStore.kt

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

// ============================================================================
// 4. Wine Registry Guard (Time-Machine Checkpoints & Instant Recovery)
// ============================================================================

data class WineRegistryCheckpoint(
    val dir: File,
    val name: String,
    val reason: String,
    val createdAtMs: Long,
    val systemRegBytes: Long,
    val formattedTime: String
)

/**
 * Instant Wine Registry Time-Machine (<prefixDir>/.reg_backups/reg_<timestamp>_<reason>/).
 * Snapshots healthy `system.reg` (> 50 KB + `#arch=win64`), `user.reg`, and `userdef.reg`
 * before risky MSI/setup installers, auto-retains the latest 5 checkpoints, and instantly
 * restores the newest healthy checkpoint whenever a registry file becomes 0-byte or corrupt.
 */
object WineRegistryGuard {

    const val BACKUPS_DIR_NAME = ".reg_backups"
    const val MAX_CHECKPOINTS = 5
    const val MIN_HEALTHY_SYSTEM_REG_BYTES = 51_200L // > 50 KB
    const val LOG_PREFIX = "[WINE-REG-GUARD]"

    private val HIVE_FILES = listOf("system.reg", "user.reg", "userdef.reg")

    fun backupsRootDir(prefixDir: File): File = File(prefixDir, BACKUPS_DIR_NAME)

    fun isHealthyCheckpointDir(checkpointDir: File): Boolean {
        if (!checkpointDir.isDirectory) return false
        val sysReg = File(checkpointDir, "system.reg")
        return sysReg.isFile &&
            sysReg.length() > MIN_HEALTHY_SYSTEM_REG_BYTES &&
            WineContainerConfigStore.hasArchWin64Header(sysReg)
    }

    fun isInstallerCommand(guestCommand: String, framework: WinePeFramework? = null): Boolean {
        if (framework == WinePeFramework.INSTALLER) return true
        val low = guestCommand.trim().lowercase(Locale.ROOT)
        if (low.isEmpty()) return false
        return low.contains(".msi") ||
            low.contains("msiexec") ||
            low.contains("setup") ||
            low.contains("install") ||
            low.contains("redist") ||
            low.contains("vcredist")
    }

    fun snapshotIfHealthy(
        prefixDir: File,
        reason: String,
        onLog: ((String, String) -> Unit)? = null
    ): File? = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        runCatching {
            val sysReg = File(prefixDir, "system.reg")
            if (!sysReg.isFile ||
                sysReg.length() <= MIN_HEALTHY_SYSTEM_REG_BYTES ||
                !WineContainerConfigStore.hasArchWin64Header(sysReg)
            ) {
                return@runCatching null
            }
            val cleanReason = reason
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9_-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
                .take(32)
                .ifBlank { "checkpoint" }

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val root = backupsRootDir(prefixDir).apply { mkdirs() }
            var dest = File(root, "reg_${stamp}_$cleanReason")
            var suffix = 1
            while (dest.exists()) {
                dest = File(root, "reg_${stamp}_${suffix++}_$cleanReason")
            }
            if (!dest.mkdirs()) return@runCatching null

            var copiedAny = false
            HIVE_FILES.forEach { hiveName ->
                val src = File(prefixDir, hiveName)
                if (src.isFile && src.length() > 0L) {
                    if (ContainerLockManager.atomicCopy(src, File(dest, hiveName))) {
                        if (hiveName == "system.reg") copiedAny = true
                    }
                }
            }
            if (!copiedAny || !isHealthyCheckpointDir(dest)) {
                runCatching { WineContainerConfigStore.deleteDirectorySymlinkSafe(dest) }
                return@runCatching null
            }
            trimOldCheckpoints(prefixDir, MAX_CHECKPOINTS)
            onLog?.invoke("SYSTEM", "$LOG_PREFIX Saved registry checkpoint ${dest.name}")
            dest
        }.getOrElse { err ->
            onLog?.invoke("SYSTEM", "[WINE-GUARD-WARN] WineRegistryGuard skipped: ${err.message ?: err.javaClass.simpleName}")
            null
        }
    }

    fun listCheckpoints(
        prefixDir: File,
        onLog: ((String, String) -> Unit)? = null
    ): List<WineRegistryCheckpoint> = runCatching {
        val root = backupsRootDir(prefixDir)
        if (!root.isDirectory || Files.isSymbolicLink(root.toPath())) return@runCatching emptyList()
        val displayFmt = SimpleDateFormat("MMM dd, HH:mm:ss", Locale.US)
        root.listFiles()
            ?.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && isHealthyCheckpointDir(it) }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            ?.map { dir ->
                val reason = when {
                    dir.name.startsWith("reg_") -> {
                        val parts = dir.name.removePrefix("reg_").split('_')
                        if (parts.size > 3) parts.drop(3).joinToString("_") else dir.name
                    }
                    dir.name.startsWith("ckpt_") -> "auto_checkpoint"
                    dir.name.startsWith("snap_") -> "redundancy_snapshot"
                    else -> dir.name
                }
                val sysReg = File(dir, "system.reg")
                val mtime = dir.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                WineRegistryCheckpoint(
                    dir = dir,
                    name = dir.name,
                    reason = reason.ifBlank { "installer" },
                    createdAtMs = mtime,
                    systemRegBytes = sysReg.length(),
                    formattedTime = displayFmt.format(Date(mtime))
                )
            }
            .orEmpty()
    }.getOrElse { err ->
        onLog?.invoke("SYSTEM", "[WINE-GUARD-WARN] WineRegistryGuard skipped: ${err.message ?: err.javaClass.simpleName}")
        emptyList()
    }

    fun restoreCheckpoint(
        prefixDir: File,
        checkpointDir: File,
        onLog: ((String, String) -> Unit)? = null
    ): Boolean = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        runCatching {
            if (!isHealthyCheckpointDir(checkpointDir)) return@runCatching false
            prefixDir.mkdirs()
            HIVE_FILES.forEach { hiveName ->
                val src = File(checkpointDir, hiveName)
                if (src.isFile && src.length() > 0L) {
                    val dest = File(prefixDir, hiveName)
                    ContainerLockManager.unlinkBeforeWrite(dest)
                    ContainerLockManager.atomicCopy(src, dest)
                }
            }
            listOf(".update-timestamp", "system.reg.tmp", "user.reg.tmp", "userdef.reg.tmp").forEach { tmp ->
                runCatching { File(prefixDir, tmp).takeIf { it.isFile }?.delete() }
            }
            WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        }.getOrElse { err ->
            onLog?.invoke("SYSTEM", "[WINE-GUARD-WARN] WineRegistryGuard skipped: ${err.message ?: err.javaClass.simpleName}")
            false
        }
    }

    fun autoRestoreIfCorrupt(
        prefixDir: File,
        onLog: ((String, String) -> Unit)? = null
    ): String? = runCatching {
        val corruptReason = WineContainerConfigStore.detectCorruptOrMismatched64BitPrefix(prefixDir)
        val sysMissingOrTooSmall = !WineContainerConfigStore.hasValid64BitSystemReg(
            prefixDir,
            minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
        )
        if (corruptReason == null && !sysMissingOrTooSmall) return@runCatching null

        val newestHealthy = listCheckpoints(prefixDir, onLog).firstOrNull() ?: return@runCatching null
        if (!restoreCheckpoint(prefixDir, newestHealthy.dir, onLog)) return@runCatching null
        onLog?.invoke(
            "SYSTEM",
            "$LOG_PREFIX Auto-restored healthy registry checkpoint ${newestHealthy.name}"
        )
        newestHealthy.name
    }.getOrElse { err ->
        onLog?.invoke("SYSTEM", "[WINE-GUARD-WARN] WineRegistryGuard skipped: ${err.message ?: err.javaClass.simpleName}")
        null
    }

    private fun trimOldCheckpoints(prefixDir: File, maxToKeep: Int) {
        WineEngineFutureGuard.pruneRegBackups(backupsRootDir(prefixDir), maxToKeep)
    }
}

// ============================================================================
// 5. Wine Smoke Test Runner (7-Point Container Health & Diagnostics)
// ============================================================================

enum class SmokeCheckStatus {
    PASS,
    WARN,
    FAIL
}

enum class SmokeFixAction {
    NONE,
    REPAIR_PREFIX,
    FIX_BROWSERS,
    OPEN_BINARIES,
    CREATE_CHECKPOINT
}

data class SmokeCheckItem(
    val id: String,
    val title: String,
    val status: SmokeCheckStatus,
    val detail: String,
    val fixAction: SmokeFixAction = SmokeFixAction.NONE,
    val fixLabel: String? = null
)

data class SmokeTestReport(
    val containerId: Int,
    val checkedAtFormatted: String,
    val items: List<SmokeCheckItem>,
    val summaryText: String
) {
    val passCount: Int get() = items.count { it.status == SmokeCheckStatus.PASS }
    val warnCount: Int get() = items.count { it.status == SmokeCheckStatus.WARN }
    val failCount: Int get() = items.count { it.status == SmokeCheckStatus.FAIL }
}

/**
 * Non-destructive 7-point Container Health & Smoke Test runner:
 * 1. Android App Signing Key Integrity
 * 2. 64-bit Prefix Registry (`system.reg` `#arch=win64` > 50 KB + `user.reg` + `dosdevices/c:`)
 * 3. Vulkan Loader & Turnip ICD Pairing (never Khronos loader with `icd=none`)
 * 4. PulseAudio Loopback Audio Bridge + `asound.conf`
 * 5. Networking & HTTPS / TLS (`ca-certificates.crt`, `resolv.conf`, `hosts`, TLS libs)
 * 6. Fonts & Text (`fonts.conf`, `drive_c/windows/Fonts/`, `FontSubstitutes`)
 * 7. Registry Checkpoints Backup Guard (`.reg_backups`)
 */
object WineSmokeTestRunner {

    fun runHealthCheck(
        context: Context,
        filesDir: File = context.filesDir,
        prefixDir: File,
        containerId: Int,
        config: WineContainerConfig? = null,
        nativeLibraryDir: String = context.applicationInfo?.nativeLibraryDir.orEmpty(),
        signingCertSha256Override: String? = null
    ): SmokeTestReport {
        val effectiveConfig = config ?: WineContainerConfig(containerId = containerId)
        val browserReport = WineBrowserReadinessManager.auditSafely(
            filesDir = filesDir,
            prefixDir = prefixDir,
            containerId = containerId,
            nativeLibraryDir = nativeLibraryDir,
            config = effectiveConfig
        )

        // 1. Android Signing Key Integrity
        val signingCheck = runCatching {
            val sha256 = signingCertSha256Override ?: readPackageSigningSha256(context)
            if (!sha256.isNullOrBlank()) {
                val shortFp = sha256.chunked(8).take(4).joinToString(":")
                SmokeCheckItem(
                    id = "SIGNING_KEY",
                    title = "App Signing Certificate",
                    status = SmokeCheckStatus.PASS,
                    detail = "Verified APK signing certificate (SHA-256 $shortFp…)"
                )
            } else {
                SmokeCheckItem(
                    id = "SIGNING_KEY",
                    title = "App Signing Certificate",
                    status = SmokeCheckStatus.WARN,
                    detail = "Signing certificate unreadable in current runtime context"
                )
            }
        }.getOrElse { err ->
            SmokeCheckItem(
                id = "SIGNING_KEY",
                title = "App Signing Certificate",
                status = SmokeCheckStatus.WARN,
                detail = "Certificate check skipped (${err.message ?: err.javaClass.simpleName})"
            )
        }

        // 2. 64-bit Prefix Registry Health
        val sysReg = File(prefixDir, "system.reg")
        val userReg = File(prefixDir, "user.reg")
        val dosC = File(prefixDir, "dosdevices/c:")
        val hasValid64 = WineContainerConfigStore.hasValid64BitSystemReg(
            prefixDir,
            minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
        )
        val hasDosC = Files.isSymbolicLink(dosC.toPath()) || dosC.exists()
        val registryCheck = when {
            hasValid64 && userReg.isFile && userReg.length() > 0L && hasDosC -> SmokeCheckItem(
                id = "REGISTRY_64BIT",
                title = "64-bit Prefix Registry",
                status = SmokeCheckStatus.PASS,
                detail = "system.reg=${sysReg.length() / 1024L} KB (#arch=win64) • user.reg=${userReg.length() / 1024L} KB • c: linked"
            )
            sysReg.isFile && sysReg.length() > 0L -> SmokeCheckItem(
                id = "REGISTRY_64BIT",
                title = "64-bit Prefix Registry",
                status = SmokeCheckStatus.FAIL,
                detail = "Incomplete or mismatched registry (system.reg=${sysReg.length() / 1024L} KB, c:=${if (hasDosC) "OK" else "MISSING"})",
                fixAction = SmokeFixAction.REPAIR_PREFIX,
                fixLabel = "Repair Prefix"
            )
            else -> SmokeCheckItem(
                id = "REGISTRY_64BIT",
                title = "64-bit Prefix Registry",
                status = SmokeCheckStatus.WARN,
                detail = "Prefix not booted yet (system.reg initializes on first Start, or tap Repair Prefix)",
                fixAction = SmokeFixAction.REPAIR_PREFIX,
                fixLabel = "Prepare Prefix"
            )
        }

        // 3. Vulkan Loader & Turnip ICD Pairing
        val effectiveSource = effectiveConfig.effectiveGpuDriverSource()
        val khronos = VulkanLoaderManager.findKhronosLoader(filesDir)
        val resolvedGpu = TurnipDriverManager.resolveVulkanIcdAndLdPaths(filesDir, nativeLibraryDir, effectiveConfig)
        val icdPath = resolvedGpu.icdJsonPath
        val icdValid = icdPath != null && File(icdPath).isFile && runCatching {
            val obj = JSONObject(File(icdPath).readText(Charsets.UTF_8))
            val lib = obj.optJSONObject("ICD")?.optString("library_path")
            !lib.isNullOrBlank() && File(lib).isFile
        }.getOrDefault(false)
        val sysVulkan = VulkanLoaderManager.ensureSystemLoader(filesDir) != null ||
            File("/system/lib64/libvulkan.so").exists()
        val wantsTurnip = effectiveSource == WineGpuDriverSource.BUNDLED_TURNIP_A8XX ||
            effectiveSource == WineGpuDriverSource.CUSTOM_TURNIP
        val vulkanCheck = when {
            effectiveSource == WineGpuDriverSource.LLVMPIPE_CPU -> SmokeCheckItem(
                id = "VULKAN_LOADER",
                title = "Vulkan & GPU Pipeline",
                status = SmokeCheckStatus.PASS,
                detail = "Software LLVMpipe mode active"
            )
            wantsTurnip && khronos != null && icdValid -> SmokeCheckItem(
                id = "VULKAN_LOADER",
                title = "Vulkan & GPU Pipeline",
                status = SmokeCheckStatus.PASS,
                detail = "Khronos Bionic loader paired with Turnip ICD (${File(icdPath!!).name})"
            )
            wantsTurnip && khronos != null && !icdValid -> SmokeCheckItem(
                id = "VULKAN_LOADER",
                title = "Vulkan & GPU Pipeline",
                status = if (sysVulkan) SmokeCheckStatus.WARN else SmokeCheckStatus.FAIL,
                detail = if (sysVulkan) {
                    "Khronos loader present but Turnip ICD missing; safe system fallback active"
                } else {
                    "Khronos loader present with missing Turnip ICD & no system Vulkan"
                },
                fixAction = SmokeFixAction.OPEN_BINARIES,
                fixLabel = "GPU / Binaries"
            )
            sysVulkan -> SmokeCheckItem(
                id = "VULKAN_LOADER",
                title = "Vulkan & GPU Pipeline",
                status = if (wantsTurnip) SmokeCheckStatus.WARN else SmokeCheckStatus.PASS,
                detail = if (wantsTurnip) {
                    "Using System Vulkan fallback (download Khronos loader & Turnip for Adreno ICD)"
                } else {
                    "System Vulkan loader ready"
                },
                fixAction = if (wantsTurnip) SmokeFixAction.OPEN_BINARIES else SmokeFixAction.NONE,
                fixLabel = if (wantsTurnip) "Get Khronos" else null
            )
            else -> SmokeCheckItem(
                id = "VULKAN_LOADER",
                title = "Vulkan & GPU Pipeline",
                status = SmokeCheckStatus.FAIL,
                detail = "No usable Vulkan loader or Turnip ICD found",
                fixAction = SmokeFixAction.OPEN_BINARIES,
                fixLabel = "Open Binaries"
            )
        }

        // 4. Audio Bridge
        val asoundFile = File(filesDir, "wine_audio/asound.conf")
        val bridgeRunning = WineAudioBridgeServer.isRunning()
        val audioCheck = when {
            bridgeRunning && asoundFile.isFile -> SmokeCheckItem(
                id = "AUDIO_BRIDGE",
                title = "Wine Audio Bridge",
                status = SmokeCheckStatus.PASS,
                detail = "PulseAudio loopback active at ${WineAudioBridgeServer.currentServerEndpoint()} & asound.conf ready"
            )
            bridgeRunning || asoundFile.isFile -> SmokeCheckItem(
                id = "AUDIO_BRIDGE",
                title = "Wine Audio Bridge",
                status = SmokeCheckStatus.WARN,
                detail = "bridge=${if (bridgeRunning) "ON" else "IDLE"} • asound.conf=${if (asoundFile.isFile) "OK" else "MISSING"}",
                fixAction = SmokeFixAction.FIX_BROWSERS,
                fixLabel = "Start Audio"
            )
            else -> SmokeCheckItem(
                id = "AUDIO_BRIDGE",
                title = "Wine Audio Bridge",
                status = SmokeCheckStatus.WARN,
                detail = "Audio bridge starts automatically on container boot (or tap Fix All)",
                fixAction = SmokeFixAction.FIX_BROWSERS,
                fixLabel = "Start Audio"
            )
        }

        // 5. Network & HTTPS / TLS
        val tlsOk = browserReport?.tlsOk == true
        val tlsCheck = if (tlsOk) {
            SmokeCheckItem(
                id = "NETWORK_TLS",
                title = "Network, DNS & HTTPS CA",
                status = SmokeCheckStatus.PASS,
                detail = "CA bundle, resolv.conf, hosts (localhost), and GnuTLS/OpenSSL libraries present"
            )
        } else {
            val missingSummary = buildString {
                if (browserReport?.caBundlePresent != true) append("ca-certs ")
                if (browserReport?.resolvConfPresent != true) append("resolv.conf ")
                if (browserReport?.hostsLocalhostPresent != true) append("hosts ")
                val libs = browserReport?.missingTlsLibs.orEmpty()
                if (libs.isNotEmpty()) append(libs.take(3).joinToString(","))
            }.trim().ifBlank { "TLS dependencies incomplete" }
            SmokeCheckItem(
                id = "NETWORK_TLS",
                title = "Network, DNS & HTTPS CA",
                status = SmokeCheckStatus.FAIL,
                detail = "Missing: $missingSummary",
                fixAction = SmokeFixAction.FIX_BROWSERS,
                fixLabel = "Fix Network"
            )
        }

        // 6. Fonts & Text Rendering
        val fontsOk = browserReport?.fontsOk == true
        val fontCount = browserReport?.fontCount ?: 0
        val fontsCheck = if (fontsOk) {
            SmokeCheckItem(
                id = "FONTS_TEXT",
                title = "Fonts & UI Text",
                status = SmokeCheckStatus.PASS,
                detail = "$fontCount Windows fonts, fontconfig, and FontSubstitutes verified"
            )
        } else {
            SmokeCheckItem(
                id = "FONTS_TEXT",
                title = "Fonts & UI Text",
                status = if (fontCount > 0) SmokeCheckStatus.WARN else SmokeCheckStatus.FAIL,
                detail = "fonts=$fontCount • fontconfig=${if (browserReport?.fontconfigReady == true) "OK" else "MISSING"} • substitutes=${if (browserReport?.fontSubstitutesPresent == true) "OK" else "PENDING"}",
                fixAction = SmokeFixAction.FIX_BROWSERS,
                fixLabel = "Fix Fonts"
            )
        }

        // 7. Registry Checkpoints Backup Guard
        val checkpoints = WineRegistryGuard.listCheckpoints(prefixDir)
        val backupCheck = if (checkpoints.isNotEmpty()) {
            SmokeCheckItem(
                id = "REG_BACKUPS",
                title = "Registry Backup Guard",
                status = SmokeCheckStatus.PASS,
                detail = "${checkpoints.size} healthy checkpoint(s) stored (latest: ${checkpoints.first().formattedTime})"
            )
        } else {
            SmokeCheckItem(
                id = "REG_BACKUPS",
                title = "Registry Backup Guard",
                status = SmokeCheckStatus.WARN,
                detail = if (hasValid64) {
                    "Prefix healthy, but no registry checkpoint saved yet"
                } else {
                    "Waiting for initial 64-bit boot before creating first checkpoint"
                },
                fixAction = if (hasValid64) SmokeFixAction.CREATE_CHECKPOINT else SmokeFixAction.NONE,
                fixLabel = if (hasValid64) "Save Backup" else null
            )
        }

        val items = listOf(
            signingCheck,
            registryCheck,
            vulkanCheck,
            audioCheck,
            tlsCheck,
            fontsCheck,
            backupCheck
        )
        val checkedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val summary = buildString {
            appendLine("=== SnapVM Container #$containerId Health & Smoke Test ===")
            appendLine("Checked: $checkedAt")
            appendLine("Driver: ${effectiveConfig.effectiveGpuDriverSource().label} | Wrapper: ${effectiveConfig.dxWrapper.label} | WinVer: ${effectiveConfig.windowsVersion}")
            appendLine("Bypass All Shims (Raw Launch): ${if (effectiveConfig.bypassAllShims) "ON" else "OFF"} | Crash Dialogs Suppressed: ${effectiveConfig.suppressCrashDialog}")
            appendLine()
            items.forEach { item ->
                appendLine("[${item.status.name}] ${item.title}: ${item.detail}")
            }
            browserReport?.logLine?.let {
                appendLine()
                appendLine(it)
            }
        }
        return SmokeTestReport(
            containerId = containerId,
            checkedAtFormatted = checkedAt,
            items = items,
            summaryText = summary
        )
    }

    @Suppress("DEPRECATION")
    private fun readPackageSigningSha256(context: Context): String? {
        val pm = context.packageManager ?: return null
        val pkgName = context.packageName
        val rawCertBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = info.signingInfo
            val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo?.signingCertificateHistory
            }
            sigs?.firstOrNull()?.toByteArray()
        } else {
            val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
            info.signatures?.firstOrNull()?.toByteArray()
        }
        if (rawCertBytes == null || rawCertBytes.isEmpty()) return null
        val cert = runCatching {
            val cf = CertificateFactory.getInstance("X.509")
            cf.generateCertificate(ByteArrayInputStream(rawCertBytes)) as? X509Certificate
        }.getOrNull()
        val encoded = cert?.encoded ?: rawCertBytes
        val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
        return digest.joinToString("") { "%02X".format(Locale.US, it) }
    }
}

