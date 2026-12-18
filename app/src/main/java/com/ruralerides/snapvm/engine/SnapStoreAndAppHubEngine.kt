package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Section 6: Real SnapStore PRoot-Native Package Hub, One-Tap SnapDev Stacks,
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
        val packages: List<String>,
        val apkPackages: List<String> = packages,
        val pacmanPackages: List<String> = packages,
        val dnfPackages: List<String> = packages
    ) {
        fun packagesFor(pm: SnapLinuxContainerEngine.PackageManagerKind): List<String> = when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> packages
            SnapLinuxContainerEngine.PackageManagerKind.APK -> apkPackages
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> pacmanPackages
            SnapLinuxContainerEngine.PackageManagerKind.DNF -> dnfPackages
        }
    }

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
            packages = listOf("python3", "python3-pip", "python3-venv", "git", "cmake", "build-essential"),
            apkPackages = listOf("python3", "py3-pip", "git", "cmake", "build-base"),
            pacmanPackages = listOf("python", "python-pip", "git", "cmake", "base-devel"),
            dnfPackages = listOf("python3", "python3-pip", "git", "cmake", "gcc-c++", "make")
        ),
        SnapDevStack(
            id = "web_node",
            title = "Web & TypeScript Stack",
            category = "Web Dev",
            summary = "Node.js, npm, curl, jq, and ripgrep for full-stack JavaScript & TypeScript.",
            packages = listOf("nodejs", "npm", "curl", "jq", "ripgrep"),
            apkPackages = listOf("nodejs", "npm", "curl", "jq", "ripgrep"),
            pacmanPackages = listOf("nodejs", "npm", "curl", "jq", "ripgrep"),
            dnfPackages = listOf("nodejs", "npm", "curl", "jq", "ripgrep")
        ),
        SnapDevStack(
            id = "systems_c_rust",
            title = "Systems C/C++ & Rust Stack",
            category = "Systems",
            summary = "Clang, GCC, Ninja, GDB, pkg-config, and build toolchain prerequisites.",
            packages = listOf("clang", "gcc", "g++", "ninja-build", "gdb", "pkg-config", "cargo"),
            apkPackages = listOf("clang", "gcc", "g++", "ninja", "gdb", "pkgconf", "cargo"),
            pacmanPackages = listOf("clang", "gcc", "ninja", "gdb", "pkgconf", "rust"),
            dnfPackages = listOf("clang", "gcc", "gcc-c++", "ninja-build", "gdb", "pkgconf", "cargo")
        ),
        SnapDevStack(
            id = "java_kotlin",
            title = "JVM & Android CLI Stack",
            category = "JVM / Mobile",
            summary = "OpenJDK 21, unzip, curl, and git for Kotlin/Java builds.",
            packages = listOf("openjdk-21-jdk", "git", "unzip", "curl"),
            apkPackages = listOf("openjdk21-jdk", "git", "unzip", "curl"),
            pacmanPackages = listOf("jdk21-openjdk", "git", "unzip", "curl"),
            dnfPackages = listOf("java-21-openjdk-devel", "git", "unzip", "curl")
        ),
        SnapDevStack(
            id = "sec_re",
            title = "Diagnostics & NetOps Stack",
            category = "NetOps",
            summary = "nmap, strace, lsof, binutils, and networking utilities.",
            packages = listOf("nmap", "strace", "lsof", "binutils", "iproute2", "dnsutils"),
            apkPackages = listOf("nmap", "strace", "lsof", "binutils", "iproute2", "bind-tools"),
            pacmanPackages = listOf("nmap", "strace", "lsof", "binutils", "iproute2", "bind"),
            dnfPackages = listOf("nmap", "strace", "lsof", "binutils", "iproute", "bind-utils")
        )
    )

    val CURATED_LINUX_APPS: List<CuratedLinuxApp> = listOf(
        // Browsers & Productivity
        CuratedLinuxApp("firefox", "Firefox", "Browser", "Desktop web browser with PRoot-safe sandbox wrapper & extensions.", "firefox-esr", "firefox", "firefox", "firefox"),
        CuratedLinuxApp("chromium", "Chromium", "Browser", "Open-source Chromium browser for web apps & devtools.", "chromium", "chromium", "chromium", "chromium"),
        CuratedLinuxApp("libreoffice", "LibreOffice", "Productivity", "Complete desktop office suite (Writer, Calc, Impress).", "libreoffice", "libreoffice-still", "libreoffice", "libreoffice"),
        CuratedLinuxApp("obsidian_notes", "Mousepad & Notes", "Productivity", "Fast distraction-free desktop text & markdown editor.", "mousepad", "mousepad", "mousepad", "mousepad"),
        // Developer & Creative
        CuratedLinuxApp("vscode", "VS Code / Code-OSS", "Developer", "Full desktop code editor & integrated terminal.", "code-oss", "code", "code-oss", "code"),
        CuratedLinuxApp("geany", "Geany IDE", "Developer", "Fast lightweight GTK code editor & IDE.", "geany", "geany", "geany", "geany"),
        CuratedLinuxApp("gimp", "GIMP", "Creative", "Open-source raster image & photo editor.", "gimp", "gimp", "gimp", "gimp"),
        CuratedLinuxApp("inkscape", "Inkscape", "Creative", "Professional SVG vector graphics editor.", "inkscape", "inkscape", "inkscape", "inkscape"),
        CuratedLinuxApp("krita", "Krita", "Creative", "Digital painting and illustration studio.", "krita", "krita", "krita", "krita"),
        CuratedLinuxApp("blender", "Blender 3D", "Creative", "3D modeling, animation, and rendering suite.", "blender", "blender", "blender", "blender"),
        CuratedLinuxApp("audacity", "Audacity", "Creative", "Multi-track audio editor routed to PulseAudio.", "audacity", "audacity", "audacity", "audacity"),
        CuratedLinuxApp("vlc", "VLC Media Player", "Media", "Universal media player routed to PulseAudio 127.0.0.1:4713.", "vlc", "vlc", "vlc", "vlc"),
        // Gaming & Emulators
        CuratedLinuxApp("steam_box64", "Steam (64-bit + Box64)", "Gaming", "64-bit Steam runtime with Box64/Box86 & MangoHud (glibc Debian/Ubuntu).", "box64", "box64", "mangohud", "mangohud"),
        CuratedLinuxApp("mangohud", "MangoHud Overlay", "Gaming", "Live FPS, frametime & thermal HUD for OpenGL/Vulkan games.", "mangohud", "mangohud", "mangohud", "mangohud"),
        CuratedLinuxApp("lutris", "Lutris Game Hub", "Gaming", "Unified Linux & Wine game library manager.", "lutris", "lutris", "lutris", "lutris"),
        CuratedLinuxApp("retroarch", "RetroArch", "Gaming", "Multi-system retro emulator frontend with libretro cores.", "retroarch", "retroarch", "retroarch", "retroarch"),
        CuratedLinuxApp("ppsspp", "PPSSPP (PSP)", "Gaming", "High-speed Sony PSP emulator for ARM64 Linux.", "ppsspp", "ppsspp", "ppsspp", "ppsspp"),
        CuratedLinuxApp("dolphin_emu", "Dolphin (GC/Wii)", "Gaming", "Nintendo GameCube & Wii emulator.", "dolphin-emu", "dolphin-emu", "dolphin-emu", "dolphin-emu"),
        CuratedLinuxApp("dosbox_x", "DOSBox-X", "Gaming", "Classic DOS & Windows 9x retro PC emulator.", "dosbox", "dosbox", "dosbox", "dosbox"),
        CuratedLinuxApp("scummvm", "ScummVM", "Gaming", "Classic point-and-click adventure game engine.", "scummvm", "scummvm", "scummvm", "scummvm"),
        // System & Terminal
        CuratedLinuxApp("htop", "htop Monitor", "System", "Interactive process & CPU cluster viewer.", "htop", "htop", "htop", "htop"),
        CuratedLinuxApp("tmux", "tmux Multiplexer", "Terminal", "Persistent terminal sessions & splits.", "tmux", "tmux", "tmux", "tmux"),
        CuratedLinuxApp("rofi", "Rofi App Launcher", "System", "Keyboard-driven application & command palette.", "rofi", "rofi", "rofi", "rofi"),
        CuratedLinuxApp("conky", "Conky Desktop HUD", "System", "Transparent desktop telemetry overlay.", "conky-std", "conky", "conky", "conky")
    )

    fun buildInstallCommand(
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        packages: List<String>
    ): String {
        val clean = packages.map { it.trim() }.filter { it.matches(Regex("[a-zA-Z0-9.+@_-]+")) }
        if (clean.isEmpty()) return pm.updateCmd
        return "${pm.updateCmd} && ${pm.installPrefix} ${clean.joinToString(" ")}"
    }

    fun buildRemoveCommand(
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        packages: List<String>
    ): String {
        val clean = packages.map { it.trim() }.filter { it.matches(Regex("[a-zA-Z0-9.+@_-]+")) }
        if (clean.isEmpty()) return "true"
        return when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT ->
                "DEBIAN_FRONTEND=noninteractive apt-get remove -y ${clean.joinToString(" ")} && apt-get autoremove -y"
            SnapLinuxContainerEngine.PackageManagerKind.APK ->
                "apk del ${clean.joinToString(" ")}"
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN ->
                "pacman -Rs --noconfirm ${clean.joinToString(" ")}"
            SnapLinuxContainerEngine.PackageManagerKind.DNF ->
                "dnf remove -y ${clean.joinToString(" ")}"
        }
    }

    fun buildUpdateAllCommand(pm: SnapLinuxContainerEngine.PackageManagerKind): String = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT ->
            "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y"
        SnapLinuxContainerEngine.PackageManagerKind.APK ->
            "apk update && apk upgrade"
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN ->
            "pacman -Syu --noconfirm"
        SnapLinuxContainerEngine.PackageManagerKind.DNF ->
            "dnf upgrade -y"
    }

    fun buildBrokenPackageRepairCommand(pm: SnapLinuxContainerEngine.PackageManagerKind): String =
        pm.repairCmd

    /**
     * Executes a real package installation inside the selected SnapLinux PRoot rootfs on `Dispatchers.IO`,
     * streaming live package manager output line-by-line.
     */
    suspend fun installPackagesInDistro(
        context: Context,
        distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        packages: List<String>,
        itemTitle: String,
        onLogLine: (String) -> Unit
    ): SnapLinuxContainerEngine.ProotCommandResult = withContext(Dispatchers.IO) {
        val pm = SnapLinuxContainerEngine.detectPackageManager(distro.rootDir, distro.distro.pkgManager)
        val cmd = buildInstallCommand(pm, packages)
        onLogLine("[SnapStore] Installing '$itemTitle' in ${distro.displayTitle} (${pm.binary})...")
        onLogLine("[SnapStore] $ $cmd")
        val res = SnapLinuxContainerEngine.runProotCommandStreaming(
            context = context,
            distroRoot = distro.rootDir,
            shellCommand = cmd,
            processTag = "snapstore_install_${itemTitle.take(16)}",
            onLogLine = onLogLine
        )
        if (res.exitCode == 0) {
            onLogLine("[SnapStore] Installed '$itemTitle' cleanly in ${res.durationMs / 1000}s.")
        } else {
            onLogLine("[SnapStore ERROR] Install '$itemTitle' exited with code ${res.exitCode}.")
        }
        res
    }

    suspend fun removePackagesInDistro(
        context: Context,
        distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        packages: List<String>,
        itemTitle: String,
        onLogLine: (String) -> Unit
    ): SnapLinuxContainerEngine.ProotCommandResult = withContext(Dispatchers.IO) {
        val pm = SnapLinuxContainerEngine.detectPackageManager(distro.rootDir, distro.distro.pkgManager)
        val cmd = buildRemoveCommand(pm, packages)
        onLogLine("[SnapStore] Removing '$itemTitle' from ${distro.displayTitle} (${pm.binary})...")
        onLogLine("[SnapStore] $ $cmd")
        SnapLinuxContainerEngine.runProotCommandStreaming(
            context = context,
            distroRoot = distro.rootDir,
            shellCommand = cmd,
            processTag = "snapstore_remove_${itemTitle.take(16)}",
            onLogLine = onLogLine
        )
    }

    suspend fun updateAllPackagesInDistro(
        context: Context,
        distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        onLogLine: (String) -> Unit
    ): SnapLinuxContainerEngine.ProotCommandResult = withContext(Dispatchers.IO) {
        val pm = SnapLinuxContainerEngine.detectPackageManager(distro.rootDir, distro.distro.pkgManager)
        val cmd = buildUpdateAllCommand(pm)
        onLogLine("[SnapStore] Updating all packages in ${distro.displayTitle} (${pm.binary})...")
        onLogLine("[SnapStore] $ $cmd")
        SnapLinuxContainerEngine.runProotCommandStreaming(
            context = context,
            distroRoot = distro.rootDir,
            shellCommand = cmd,
            processTag = "snapstore_update_all",
            onLogLine = onLogLine
        )
    }

    suspend fun repairPackagesInDistro(
        context: Context,
        distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        onLogLine: (String) -> Unit
    ): SnapLinuxContainerEngine.ProotCommandResult = withContext(Dispatchers.IO) {
        val pm = SnapLinuxContainerEngine.detectPackageManager(distro.rootDir, distro.distro.pkgManager)
        val cmd = buildBrokenPackageRepairCommand(pm)
        onLogLine("[SnapStore] Running broken-package repair in ${distro.displayTitle} (${pm.binary})...")
        onLogLine("[SnapStore] $ $cmd")
        SnapLinuxContainerEngine.runProotCommandStreaming(
            context = context,
            distroRoot = distro.rootDir,
            shellCommand = cmd,
            processTag = "snapstore_repair",
            onLogLine = onLogLine
        )
    }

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
     * (linking cleanly to `https://www.youtube.com/@bradleycallison` with `Icon=rural-erides` & `chmod +x`).
     */
    fun writeTrustedRuralEridesDesktopEntry(linuxHomeDir: File): File {
        val desktopDir = File(linuxHomeDir, "Desktop").apply { mkdirs() }
        val file = File(desktopDir, "RuralErides.desktop")
        file.writeText(
            buildString {
                appendLine("[Desktop Entry]")
                appendLine("Version=1.0")
                appendLine("Type=Application")
                appendLine("Name=Rural Erides")
                appendLine("Comment=SnapVM Studio Official Channel (${AppBrandConfig.BRAND_ORG})")
                appendLine("Exec=snap-open-android ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}")
                appendLine("Icon=rural-erides")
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

        results += UnifiedAppEntry(
            id = "builtin_snapshell",
            name = "SnapShell Terminal",
            subtitle = "Interactive POSIX & PRoot terminal with super-commands",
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

        val linuxRootsToScan = buildList {
            SnapLinuxContainerEngine.snapLinuxContainersRoot(filesDir).listFiles()
                ?.filter { it.isDirectory }
                ?.forEach { cDir ->
                    val rootfs = File(cDir, "rootfs")
                    if (rootfs.isDirectory) add(cDir.name to rootfs)
                }
            SnapLinuxContainerEngine.snapLinuxRoot(filesDir).listFiles()
                ?.filter { it.isDirectory }
                ?.forEach { distroDir -> add(distroDir.name to distroDir) }
        }
        linuxRootsToScan.forEach { (label, distroDir) ->
            val appDirs = listOf(
                File(distroDir, "usr/share/applications"),
                File(distroDir, "root/Desktop")
            )
            appDirs.forEach { appDir ->
                appDir.listFiles()?.filter { it.isFile && it.name.endsWith(".desktop") }?.forEach { desktopFile ->
                    parseDesktopFile(desktopFile, label)?.let { results += it }
                }
            }
        }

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
