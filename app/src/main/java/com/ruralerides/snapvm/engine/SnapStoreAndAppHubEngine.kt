package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Section 6: SnapStore PRoot-Native Package Hub, One-Tap SnapDev Stacks,
 * Unified SnapOS App Drawer (Linux `.desktop` + Wine Start Menu),
 * Cross-World File Handler Routing (`.exe`/`.msi`/`.iso`/`.qcow2`/`.AppImage`),
 * and Pre-Trusted `~/Desktop/RuralErides.desktop` Shortcut Generator.
 */
object SnapStoreAndAppHubEngine {

    enum class UnifiedAppWorld(val label: String) {
        WINE_WINDOWS("Windows / Wine"),
        SNAPLINUX("SnapLinux"),
        QEMU_VM("QEMU VM"),
        SNAPSHELL("SnapShell")
    }

    enum class CrossWorldRouteTarget(val label: String) {
        WINE_CONTAINER("Open in Wine / Proton Container"),
        QEMU_ISO_BOOT("Mount / Boot in QEMU VM"),
        QEMU_DISK_ATTACH("Attach Virtual Disk in QEMU"),
        SNAPLINUX_APPIMAGE("Run via FUSE-less snap-appimage"),
        SNAPSHELL_INSPECT("Inspect in SnapShell Terminal")
    }

    data class SnapDevStack(
        val id: String,
        val title: String,
        val category: String,
        val summary: String,
        val packages: List<String>
    )

    data class CuratedLinuxApp(
        val id: String,
        val name: String,
        val category: String,
        val description: String,
        val aptPkg: String,
        val pacmanPkg: String,
        val apkPkg: String,
        val dnfPkg: String
    ) {
        fun packageNameFor(pm: SnapLinuxContainerEngine.PackageManagerKind): String = when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> aptPkg
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> pacmanPkg
            SnapLinuxContainerEngine.PackageManagerKind.APK -> apkPkg
            SnapLinuxContainerEngine.PackageManagerKind.DNF -> dnfPkg
        }
    }

    data class UnifiedAppEntry(
        val id: String,
        val name: String,
        val subtitle: String,
        val execCommand: String,
        val world: UnifiedAppWorld,
        val sourcePath: String
    )

    data class CrossWorldFilePlan(
        val fileName: String,
        val extension: String,
        val target: CrossWorldRouteTarget,
        val commandPreview: String
    )

    val SNAPDEV_STACKS: List<SnapDevStack> = listOf(
        SnapDevStack(
            id = "python_ai",
            title = "Python & Local AI Stack",
            category = "AI / Data",
            summary = "Python 3, pip, venv, git, cmake, and build tools for local inference & scripting.",
            packages = listOf("python3", "python3-pip", "python3-venv", "git", "cmake", "build-essential")
        ),
        SnapDevStack(
            id = "web_node",
            title = "Web & TypeScript Stack",
            category = "Web Dev",
            summary = "Node.js, npm, curl, jq, and ripgrep for full-stack JavaScript & TypeScript.",
            packages = listOf("nodejs", "npm", "curl", "jq", "ripgrep")
        ),
        SnapDevStack(
            id = "systems_c_rust",
            title = "Systems C/C++ & Rust Stack",
            category = "Systems",
            summary = "Clang, GCC, Ninja, GDB, pkg-config, and Rust toolchain prerequisites.",
            packages = listOf("clang", "gcc", "g++", "ninja-build", "gdb", "pkg-config", "cargo")
        ),
        SnapDevStack(
            id = "java_kotlin",
            title = "JVM & Android CLI Stack",
            category = "JVM / Mobile",
            summary = "OpenJDK 21, Gradle prerequisites, unzip, and git for Kotlin/Java builds.",
            packages = listOf("openjdk-21-jdk", "git", "unzip", "curl")
        ),
        SnapDevStack(
            id = "sec_re",
            title = "Diagnostics & NetOps Stack",
            category = "NetOps",
            summary = "nmap, tcpdump, strace, lsof, binutils, and Python networking utilities.",
            packages = listOf("nmap", "strace", "lsof", "binutils", "iproute2", "dnsutils")
        )
    )

    val CURATED_LINUX_APPS: List<CuratedLinuxApp> = listOf(
        CuratedLinuxApp("firefox", "Firefox ESR", "Browser", "Desktop web browser with full extension support.", "firefox-esr", "firefox", "firefox", "firefox"),
        CuratedLinuxApp("gimp", "GIMP", "Creative", "Open-source raster image editor.", "gimp", "gimp", "gimp", "gimp"),
        CuratedLinuxApp("libreoffice", "LibreOffice", "Productivity", "Complete desktop office suite.", "libreoffice", "libreoffice-still", "libreoffice", "libreoffice"),
        CuratedLinuxApp("vlc", "VLC Media Player", "Media", "Universal media player routed to PulseAudio.", "vlc", "vlc", "vlc", "vlc"),
        CuratedLinuxApp("blender", "Blender", "3D", "3D modeling & rendering studio.", "blender", "blender", "blender", "blender"),
        CuratedLinuxApp("geany", "Geany IDE", "Developer", "Fast lightweight GTK code editor & IDE.", "geany", "geany", "geany", "geany"),
        CuratedLinuxApp("htop", "htop Monitor", "System", "Interactive process & CPU cluster viewer.", "htop", "htop", "htop", "htop"),
        CuratedLinuxApp("tmux", "tmux Multiplexer", "Terminal", "Persistent terminal sessions & splits.", "tmux", "tmux", "tmux", "tmux")
    )

    fun buildInstallCommand(
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        packages: List<String>
    ): String {
        val clean = packages.map { it.trim() }.filter { it.matches(Regex("[a-zA-Z0-9.+@_-]+")) }
        if (clean.isEmpty()) return pm.updateCmd
        return "${pm.updateCmd} && ${pm.installPrefix} ${clean.joinToString(" ")}"
    }

    fun buildBrokenPackageRepairCommand(pm: SnapLinuxContainerEngine.PackageManagerKind): String =
        pm.repairCmd

    /**
     * Routes cross-world files (`.exe`, `.msi`, `.iso`, `.qcow2`, `.AppImage`) to the proper
     * SnapVM Studio engine cleanly.
     */
    fun resolveCrossWorldFileRoute(fileName: String, fullPath: String = fileName): CrossWorldFilePlan {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "exe" -> CrossWorldFilePlan(
                fileName = fileName,
                extension = ext,
                target = CrossWorldRouteTarget.WINE_CONTAINER,
                commandPreview = "snap-wine run \"$fullPath\""
            )
            "msi" -> CrossWorldFilePlan(
                fileName = fileName,
                extension = ext,
                target = CrossWorldRouteTarget.WINE_CONTAINER,
                commandPreview = "snap-wine msiexec /i \"$fullPath\""
            )
            "iso", "img" -> CrossWorldFilePlan(
                fileName = fileName,
                extension = ext,
                target = CrossWorldRouteTarget.QEMU_ISO_BOOT,
                commandPreview = "snap-vm boot-iso \"$fullPath\""
            )
            "qcow2", "vmdk", "vhdx", "vhd", "vdi", "raw" -> CrossWorldFilePlan(
                fileName = fileName,
                extension = ext,
                target = CrossWorldRouteTarget.QEMU_DISK_ATTACH,
                commandPreview = "snap-vm attach-disk \"$fullPath\""
            )
            "appimage" -> CrossWorldFilePlan(
                fileName = fileName,
                extension = ext,
                target = CrossWorldRouteTarget.SNAPLINUX_APPIMAGE,
                commandPreview = "snap-appimage \"$fullPath\""
            )
            else -> CrossWorldFilePlan(
                fileName = fileName,
                extension = ext,
                target = CrossWorldRouteTarget.SNAPSHELL_INSPECT,
                commandPreview = "file \"$fullPath\""
            )
        }
    }

    /**
     * Writes a pre-trusted `Desktop/RuralErides.desktop` shortcut inside a Linux container home
     * (linking cleanly to `https://www.youtube.com/@bradleycallison` with executable bit set).
     */
    fun writeTrustedRuralEridesDesktopEntry(linuxHomeDir: File): File {
        val desktopDir = File(linuxHomeDir, "Desktop").apply { mkdirs() }
        val file = File(desktopDir, "RuralErides.desktop")
        file.writeText(
            buildString {
                appendLine("[Desktop Entry]")
                appendLine("Version=1.0")
                appendLine("Type=Application")
                appendLine("Name=Rural Erides YouTube")
                appendLine("Comment=SnapVM Studio Official Channel (${AppBrandConfig.BRAND_ORG})")
                appendLine("Exec=xdg-open ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}")
                appendLine("Icon=web-browser")
                appendLine("Terminal=false")
                appendLine("Categories=Network;WebBrowser;")
                appendLine("X-SnapVM-Trusted=true")
            }
        )
        file.setExecutable(true, false)
        return file
    }

    /**
     * Scans SnapLinux `.desktop` files and Wine Start Menu entries into a single searchable
     * `SnapOS App Drawer` list strictly on `Dispatchers.IO`.
     */
    suspend fun scanUnifiedAppDrawer(filesDir: File): List<UnifiedAppEntry> = withContext(Dispatchers.IO) {
        val results = mutableListOf<UnifiedAppEntry>()

        // 1. Built-in SnapShell super-apps
        results += UnifiedAppEntry(
            id = "builtin_snapshell",
            name = "SnapShell Terminal",
            subtitle = "Self-contained POSIX shell & 18 snap-* super-commands",
            execCommand = "snap-doctor",
            world = UnifiedAppWorld.SNAPSHELL,
            sourcePath = "builtin://snapshell"
        )
        results += UnifiedAppEntry(
            id = "builtin_rural_erides",
            name = "Rural Erides (@bradleycallison)",
            subtitle = "Official SnapVM Studio creator channel",
            execCommand = "snap-open-android ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}",
            world = UnifiedAppWorld.SNAPSHELL,
            sourcePath = "builtin://rural"
        )

        // 2. SnapLinux `.desktop` entries across installed distros
        val linuxRoot = SnapLinuxContainerEngine.snapLinuxRoot(filesDir)
        linuxRoot.listFiles()?.filter { it.isDirectory }?.forEach { distroDir ->
            val appDirs = listOf(
                File(distroDir, "usr/share/applications"),
                File(distroDir, "root/Desktop")
            )
            appDirs.forEach { appDir ->
                appDir.listFiles()?.filter { it.isFile && it.name.endsWith(".desktop") }?.forEach { desktopFile ->
                    parseDesktopFile(desktopFile, distroDir.name)?.let { results += it }
                }
            }
        }

        // 3. Wine Start Menu `.lnk` / `.desktop` entries across wine_prefix_* directories
        filesDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("wine_prefix") }?.forEach { prefixDir ->
            val startMenuDirs = listOf(
                File(prefixDir, "drive_c/ProgramData/Microsoft/Windows/Start Menu/Programs"),
                File(prefixDir, "drive_c/users/Public/Desktop")
            )
            startMenuDirs.forEach { smDir ->
                if (!smDir.isDirectory) return@forEach
                smDir.walkTopDown().maxDepth(3)
                    .filter { it.isFile && (it.name.endsWith(".lnk", true) || it.name.endsWith(".exe", true)) }
                    .forEach { entryFile ->
                        val title = entryFile.nameWithoutExtension
                        results += UnifiedAppEntry(
                            id = "wine_${prefixDir.name}_${entryFile.name}",
                            name = title,
                            subtitle = "Windows App (${prefixDir.name})",
                            execCommand = entryFile.absolutePath,
                            world = UnifiedAppWorld.WINE_WINDOWS,
                            sourcePath = entryFile.absolutePath
                        )
                    }
            }
        }

        results.distinctBy { "${it.world.name}:${it.name.lowercase(Locale.ROOT)}" }
            .sortedWith(compareBy({ it.world.ordinal }, { it.name.lowercase(Locale.ROOT) }))
    }

    fun parseDesktopFile(file: File, distroLabel: String): UnifiedAppEntry? {
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        var name = ""
        var exec = ""
        var comment = ""
        var noDisplay = false
        for (line in lines) {
            val t = line.trim()
            when {
                t.startsWith("Name=") && name.isEmpty() -> name = t.substringAfter("Name=").trim()
                t.startsWith("Exec=") && exec.isEmpty() -> exec = t.substringAfter("Exec=").trim()
                t.startsWith("Comment=") && comment.isEmpty() -> comment = t.substringAfter("Comment=").trim()
                t.equals("NoDisplay=true", ignoreCase = true) -> noDisplay = true
            }
        }
        if (noDisplay || name.isBlank() || exec.isBlank()) return null
        return UnifiedAppEntry(
            id = "linux_${distroLabel}_${file.nameWithoutExtension}",
            name = name,
            subtitle = comment.ifBlank { "SnapLinux ($distroLabel)" },
            execCommand = exec,
            world = UnifiedAppWorld.SNAPLINUX,
            sourcePath = file.absolutePath
        )
    }
}
