package com.ruralerides.snapvm.core.linux

import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale

/**
 * Seamless Linux Desktop App Portal, Rootless Launcher & Bidirectional Clipboard/File Bridge
 * (`LinuxDesktopPortalBridge`).
 *
 * - Scans container rootfs `/usr/share/applications/` via the audited [SnapLinuxWorkstationToolsEngine]
 *   parser, categorizes GUI apps, and builds one-tap rootless single-app [LinuxContainerRuntime.LinuxLaunchPlan]
 *   instances with automatic Chromium/Electron & Firefox sandbox hardening.
 * - Manages atomic pinned custom shortcuts per container.
 * - Provides an atomic, UTF-8 size-capped (256 KiB) bidirectional Android <-> Linux clipboard bridge.
 * - Provides a traversal-proof zero-permission SAF file portal mapping host imports deterministically
 *   to `/root/SnapShared/<safeName>` inside the guest container.
 */
class LinuxDesktopPortalBridge(
    private val filesDir: File,
    private val storageManager: ContainerStorageManager = ContainerStorageManager(filesDir),
    private val runtime: LinuxContainerRuntime = LinuxContainerRuntime(filesDir, storageManager)
) {
    companion object {
        const val MAX_CLIPBOARD_BYTES = 256 * 1024 // 256 KiB cap against OOM / abuse
        private const val PORTAL_META_DIR = "snaplinux_portal"
        private const val CLIP_ANDROID_TO_LINUX = "clipboard_android_to_linux.txt"
        private const val CLIP_LINUX_TO_ANDROID = "clipboard_linux_to_android.txt"
    }

    enum class AppCategory(val label: String) {
        BROWSERS("Browsers"),
        DEVELOPMENT("Development"),
        GRAPHICS_MEDIA("Graphics & Media"),
        OFFICE("Office"),
        SYSTEM_UTILITIES("System & Utilities")
    }

    data class DiscoveredLinuxApp(
        val id: String,
        val name: String,
        val category: AppCategory,
        val iconName: String,
        val launchCommand: String,
        val workingDir: String,
        val isTerminal: Boolean,
        val requiresChromiumSandboxFlag: Boolean,
        val requiresFirefoxSandboxFlag: Boolean,
        val desktopFileRelativePath: String
    )

    data class PinnedLinuxShortcut(
        val id: String,
        val name: String,
        val command: String,
        val workingDir: String = "/root",
        val createdAtEpochMs: Long = System.currentTimeMillis()
    )

    data class PortalFileEntry(
        val fileName: String,
        val hostFile: File,
        val guestPath: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long
    )

    data class ClipboardSnapshot(
        val androidToLinuxText: String,
        val linuxToAndroidText: String,
        val androidUpdatedAtMs: Long,
        val linuxUpdatedAtMs: Long
    )

    private val portalDir: File = File(filesDir, PORTAL_META_DIR)
    private val ioLock = Any()

    init {
        portalDir.mkdirs()
    }

    /**
     * Discovers, validates, and categorizes all launchable GUI apps from an overlay-backed Linux container.
     */
    fun discoverContainerApps(containerId: String): List<DiscoveredLinuxApp> {
        val record = storageManager.getContainerRecord(containerId) ?: return emptyList()
        val byRelPath = linkedMapOf<String, DiscoveredLinuxApp>()
        val baseLayer = storageManager.getBaseLayer(record.baseLayerId)
        if (baseLayer != null) {
            discoverAppsInRootfs(File(baseLayer.rootPath)).forEach { app ->
                byRelPath[app.desktopFileRelativePath] = app
            }
        }
        discoverAppsInRootfs(File(record.upperPath)).forEach { app ->
            byRelPath[app.desktopFileRelativePath] = app
        }
        if (byRelPath.isEmpty()) {
            discoverAppsInRootfs(File(record.mergedPath)).forEach { app ->
                byRelPath[app.desktopFileRelativePath] = app
            }
        }
        return byRelPath.values
            .sortedWith(compareBy<DiscoveredLinuxApp> { it.category.ordinal }.thenBy { it.name.lowercase(Locale.US) })
    }

    fun discoverAppsInRootfs(rootfsDir: File): List<DiscoveredLinuxApp> {
        if (!rootfsDir.isDirectory) return emptyList()
        return SnapLinuxWorkstationToolsEngine.scanDesktopApps(rootfsDir)
            .map { entry ->
                DiscoveredLinuxApp(
                    id = entry.id,
                    name = entry.name,
                    category = classifyCategory(entry.categories, entry.name),
                    iconName = entry.iconName,
                    launchCommand = entry.buildLaunchCommand(),
                    workingDir = entry.workingDir.ifBlank { "/root" },
                    isTerminal = entry.isTerminal,
                    requiresChromiumSandboxFlag = entry.isChromiumOrElectron(),
                    requiresFirefoxSandboxFlag = entry.isFirefoxOrGecko(),
                    desktopFileRelativePath = entry.desktopFileRelativePath
                )
            }
            .sortedWith(compareBy<DiscoveredLinuxApp> { it.category.ordinal }.thenBy { it.name.lowercase(Locale.US) })
    }

    /**
     * Builds a one-tap rootless single-app launch plan wrapping [app.launchCommand] inside
     * [LinuxContainerRuntime.buildLaunchPlan] with full Wayland/Xlorie, PulseAudio, and Turnip GPU wiring.
     */
    fun buildSingleAppLaunchPlan(
        containerId: String,
        app: DiscoveredLinuxApp,
        prootBinary: File,
        displayHost: SnapDisplayHost,
        audioEngine: SnapAudioEngine,
        gpuDriverManager: GpuDriverManager,
        thermalState: SnapThermalGovernor.ThermalGovernorState? = null,
        gpuHardwareOverride: GpuDriverManager.GpuHardwareInfo? = null,
        gpuQuirksOverride: GpuDriverManager.GpuQuirkProfile? = null
    ): LinuxContainerRuntime.LinuxLaunchPlan {
        val baseProfile = runtime.loadProfile(containerId)
        val rootlessProfile = baseProfile.copy(
            sessionMode = LinuxContainerRuntime.DesktopSessionMode.ROOTLESS_SINGLE_APP
        )
        return runtime.buildLaunchPlan(
            containerId = containerId,
            guestCommand = listOf("/bin/sh", "-c", app.launchCommand),
            prootBinary = prootBinary,
            displayHost = displayHost,
            audioEngine = audioEngine,
            gpuDriverManager = gpuDriverManager,
            thermalState = thermalState,
            profileOverride = rootlessProfile,
            gpuHardwareOverride = gpuHardwareOverride,
            gpuQuirksOverride = gpuQuirksOverride,
            workingDirGuest = app.workingDir
        )
    }

    // --- Pinned Custom Shortcuts ---

    fun listPinnedShortcuts(containerId: String): List<PinnedLinuxShortcut> = synchronized(ioLock) {
        val file = shortcutsFile(containerId)
        if (!file.isFile) return@synchronized emptyList()
        runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").ifBlank { continue }
                    val name = o.optString("name", "").ifBlank { continue }
                    val cmd = o.optString("command", "").ifBlank { continue }
                    add(
                        PinnedLinuxShortcut(
                            id = id,
                            name = name,
                            command = cmd,
                            workingDir = o.optString("workingDir", "/root").ifBlank { "/root" },
                            createdAtEpochMs = o.optLong("createdAtEpochMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePinnedShortcut(containerId: String, shortcut: PinnedLinuxShortcut): List<PinnedLinuxShortcut> = synchronized(ioLock) {
        val clean = shortcut.copy(
            id = sanitizeId(shortcut.id.ifBlank { shortcut.name }),
            name = shortcut.name.trim().ifBlank { "Linux App" },
            command = shortcut.command.trim(),
            workingDir = shortcut.workingDir.trim().ifBlank { "/root" }
        )
        require(clean.command.isNotBlank()) { "Shortcut command must not be blank" }
        val updated = listPinnedShortcuts(containerId)
            .filterNot { it.id == clean.id } + clean
        writeShortcutsLocked(containerId, updated)
        updated
    }

    fun removePinnedShortcut(containerId: String, shortcutId: String): List<PinnedLinuxShortcut> = synchronized(ioLock) {
        val updated = listPinnedShortcuts(containerId).filterNot { it.id == shortcutId }
        writeShortcutsLocked(containerId, updated)
        updated
    }

    // --- Bidirectional Atomic Clipboard Bridge ---

    fun pushAndroidClipboardToLinux(text: String): String = synchronized(ioLock) {
        val sanitized = truncateUtf8Safely(text, MAX_CLIPBOARD_BYTES)
        writeTextAtomically(File(portalDir, CLIP_ANDROID_TO_LINUX), sanitized)
        sanitized
    }

    fun pushLinuxClipboardToAndroid(text: String): String = synchronized(ioLock) {
        val sanitized = truncateUtf8Safely(text, MAX_CLIPBOARD_BYTES)
        writeTextAtomically(File(portalDir, CLIP_LINUX_TO_ANDROID), sanitized)
        sanitized
    }

    fun readClipboardSnapshot(): ClipboardSnapshot = synchronized(ioLock) {
        val a2l = File(portalDir, CLIP_ANDROID_TO_LINUX)
        val l2a = File(portalDir, CLIP_LINUX_TO_ANDROID)
        ClipboardSnapshot(
            androidToLinuxText = if (a2l.isFile) runCatching { a2l.readText(Charsets.UTF_8) }.getOrDefault("") else "",
            linuxToAndroidText = if (l2a.isFile) runCatching { l2a.readText(Charsets.UTF_8) }.getOrDefault("") else "",
            androidUpdatedAtMs = if (a2l.isFile) a2l.lastModified() else 0L,
            linuxUpdatedAtMs = if (l2a.isFile) l2a.lastModified() else 0L
        )
    }

    // --- Zero-Permission Traversal-Proof Shared File Portal ---

    fun sanitizePortalFileName(rawName: String): String {
        val leaf = rawName.replace('\\', '/').substringAfterLast('/').trim()
        val stripped = leaf.replace(Regex("[^a-zA-Z0-9._\\- ]+"), "_").trim('.', ' ')
        if (stripped.isBlank() || stripped == "." || stripped == "..") {
            return "imported_${System.currentTimeMillis()}.bin"
        }
        return stripped.take(128)
    }

    fun importStreamIntoPortal(rawFileName: String, input: InputStream): PortalFileEntry = synchronized(ioLock) {
        val hostDir = runtime.getSharedPortalHostDir().canonicalFile
        val safeName = sanitizePortalFileName(rawFileName)
        val destFile = File(hostDir, safeName).canonicalFile
        if (!destFile.path.startsWith(hostDir.path + File.separator)) {
            throw SecurityException("Blocked portal path escape for filename: $rawFileName")
        }
        val tmp = File(hostDir, ".${safeName}.tmp.${Thread.currentThread().id}")
        FileOutputStream(tmp).use { fos ->
            input.copyTo(fos)
            fos.fd.sync()
        }
        if (!tmp.renameTo(destFile)) {
            tmp.copyTo(destFile, overwrite = true)
            tmp.delete()
        }
        PortalFileEntry(
            fileName = destFile.name,
            hostFile = destFile,
            guestPath = "${LinuxContainerRuntime.GUEST_SHARED_DIR}/${destFile.name}",
            sizeBytes = destFile.length(),
            lastModifiedMs = destFile.lastModified()
        )
    }

    fun listPortalFiles(): List<PortalFileEntry> = synchronized(ioLock) {
        val hostDir = runtime.getSharedPortalHostDir()
        hostDir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                PortalFileEntry(
                    fileName = f.name,
                    hostFile = f,
                    guestPath = "${LinuxContainerRuntime.GUEST_SHARED_DIR}/${f.name}",
                    sizeBytes = f.length(),
                    lastModifiedMs = f.lastModified()
                )
            }
            ?: emptyList()
    }

    fun deletePortalFile(fileName: String): Boolean = synchronized(ioLock) {
        val hostDir = runtime.getSharedPortalHostDir().canonicalFile
        val safeName = sanitizePortalFileName(fileName)
        val target = File(hostDir, safeName).canonicalFile
        if (!target.path.startsWith(hostDir.path + File.separator)) return@synchronized false
        target.isFile && target.delete()
    }

    private fun classifyCategory(categories: List<String>, name: String): AppCategory {
        val tokens = (categories + name).joinToString(" ").lowercase(Locale.US)
        return when {
            tokens.contains("webbrowser") || tokens.contains("firefox") || tokens.contains("chromium") || tokens.contains("browser") ->
                AppCategory.BROWSERS
            tokens.contains("development") || tokens.contains("ide") || tokens.contains("code") || tokens.contains("geany") || tokens.contains("terminal") ->
                AppCategory.DEVELOPMENT
            tokens.contains("graphics") || tokens.contains("audiovideo") || tokens.contains("gimp") || tokens.contains("vlc") || tokens.contains("blender") ->
                AppCategory.GRAPHICS_MEDIA
            tokens.contains("office") || tokens.contains("libreoffice") || tokens.contains("writer") || tokens.contains("calc") ->
                AppCategory.OFFICE
            else -> AppCategory.SYSTEM_UTILITIES
        }
    }

    private fun truncateUtf8Safely(text: String, maxBytes: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        var end = maxBytes
        // Back up past UTF-8 continuation bytes (10xxxxxx) so we never split a multi-byte codepoint
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return String(bytes, 0, end, Charsets.UTF_8)
    }

    private fun shortcutsFile(containerId: String): File =
        File(portalDir, "shortcuts_${sanitizeId(containerId)}.json")

    private fun writeShortcutsLocked(containerId: String, list: List<PinnedLinuxShortcut>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("command", s.command)
                    put("workingDir", s.workingDir)
                    put("createdAtEpochMs", s.createdAtEpochMs)
                }
            )
        }
        writeTextAtomically(shortcutsFile(containerId), arr.toString(2))
    }

    private fun sanitizeId(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9._-]+"), "_").trim('_', '.', '-').ifBlank { "shortcut" }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
