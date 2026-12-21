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
        ),
        SnapDevStack(
            id = "devops_cloud",
            title = "DevOps, Git & Containers CLI",
            category = "DevOps",
            summary = "OpenSSH, rsync, tmux, jq, yq/python-yaml, and archive tooling for remote servers.",
            packages = listOf("openssh-client", "rsync", "tmux", "jq", "unzip", "tar", "wget", "ca-certificates"),
            apkPackages = listOf("openssh-client", "rsync", "tmux", "jq", "unzip", "tar", "wget", "ca-certificates"),
            pacmanPackages = listOf("openssh", "rsync", "tmux", "jq", "unzip", "tar", "wget", "ca-certificates"),
            dnfPackages = listOf("openssh-clients", "rsync", "tmux", "jq", "unzip", "tar", "wget", "ca-certificates")
        ),
        SnapDevStack(
            id = "data_science",
            title = "Data Science & Math Stack",
            category = "AI / Data",
            summary = "NumPy, SciPy, Matplotlib, SQLite CLI, and scientific Python utilities.",
            packages = listOf("python3-numpy", "python3-scipy", "python3-matplotlib", "sqlite3", "jq"),
            apkPackages = listOf("py3-numpy", "py3-scipy", "sqlite", "jq"),
            pacmanPackages = listOf("python-numpy", "python-scipy", "python-matplotlib", "sqlite", "jq"),
            dnfPackages = listOf("python3-numpy", "python3-scipy", "python3-matplotlib", "sqlite", "jq")
        ),
        SnapDevStack(
            id = "creator_media",
            title = "Creator Media & FFmpeg Studio",
            category = "Creative",
            summary = "FFmpeg, ImageMagick, GIMP, Inkscape, and Audacity for full media production.",
            packages = listOf("ffmpeg", "imagemagick", "gimp", "inkscape", "audacity"),
            apkPackages = listOf("ffmpeg", "imagemagick", "gimp", "inkscape", "audacity"),
            pacmanPackages = listOf("ffmpeg", "imagemagick", "gimp", "inkscape", "audacity"),
            dnfPackages = listOf("ffmpeg", "ImageMagick", "gimp", "inkscape", "audacity")
        ),
        SnapDevStack(
            id = "database_sql",
            title = "Database & API Testing Stack",
            category = "Backend",
            summary = "SQLite, PostgreSQL & MariaDB clients, curl, httpie, and jq.",
            packages = listOf("sqlite3", "postgresql-client", "default-mysql-client", "curl", "httpie", "jq"),
            apkPackages = listOf("sqlite", "postgresql-client", "mariadb-client", "curl", "jq"),
            pacmanPackages = listOf("sqlite", "postgresql-libs", "mariadb-clients", "curl", "httpie", "jq"),
            dnfPackages = listOf("sqlite", "postgresql", "mariadb", "curl", "httpie", "jq")
        ),
        SnapDevStack(
            id = "writing_docs",
            title = "Docs, PDF & Publishing Stack",
            category = "Productivity",
            summary = "Pandoc, LibreOffice, Evince PDF viewer, and spelling dictionaries.",
            packages = listOf("pandoc", "libreoffice", "evince", "hunspell", "mousepad"),
            apkPackages = listOf("pandoc", "libreoffice", "evince", "hunspell", "mousepad"),
            pacmanPackages = listOf("pandoc", "libreoffice-still", "evince", "hunspell", "mousepad"),
            dnfPackages = listOf("pandoc", "libreoffice", "evince", "hunspell", "mousepad")
        ),
        SnapDevStack(
            id = "retro_gaming",
            title = "Retro Gaming & Emulation Pack",
            category = "Gaming",
            summary = "RetroArch, DOSBox, ScummVM, PPSSPP, and MangoHud performance overlay.",
            packages = listOf("retroarch", "dosbox", "scummvm", "ppsspp", "mangohud"),
            apkPackages = listOf("retroarch", "dosbox", "scummvm", "ppsspp", "mangohud"),
            pacmanPackages = listOf("retroarch", "dosbox", "scummvm", "ppsspp", "mangohud"),
            dnfPackages = listOf("retroarch", "dosbox", "scummvm", "ppsspp", "mangohud")
        )
    )

    val CURATED_LINUX_APPS: List<CuratedLinuxApp> = listOf(
        // Browsers
        CuratedLinuxApp("firefox", "Firefox", "Browser", "Desktop web browser with PRoot-safe sandbox wrapper & extensions.", "firefox-esr", "firefox", "firefox", "firefox"),
        CuratedLinuxApp("chromium", "Chromium", "Browser", "Open-source Chromium browser for web apps & devtools.", "chromium", "chromium", "chromium", "chromium"),
        CuratedLinuxApp("falkon", "Falkon Browser", "Browser", "Lightweight Qt WebEngine desktop browser.", "falkon", "falkon", "falkon", "falkon"),
        CuratedLinuxApp("midori", "Epiphany / Web", "Browser", "Clean GNOME Web browser tuned for low RAM.", "epiphany-browser", "epiphany", "epiphany", "epiphany"),
        CuratedLinuxApp("lynx", "Lynx Text Browser", "Browser", "Ultra-fast terminal web browser for docs & SSH sessions.", "lynx", "lynx", "lynx", "lynx"),
        // Productivity
        CuratedLinuxApp("libreoffice", "LibreOffice", "Productivity", "Complete desktop office suite (Writer, Calc, Impress).", "libreoffice", "libreoffice-still", "libreoffice", "libreoffice"),
        CuratedLinuxApp("abiword", "AbiWord", "Productivity", "Fast lightweight word processor for documents & RTF.", "abiword", "abiword", "abiword", "abiword"),
        CuratedLinuxApp("gnumeric", "Gnumeric", "Productivity", "Lightweight high-precision desktop spreadsheet.", "gnumeric", "gnumeric", "gnumeric", "gnumeric"),
        CuratedLinuxApp("obsidian_notes", "Mousepad & Notes", "Productivity", "Fast distraction-free desktop text & markdown editor.", "mousepad", "mousepad", "mousepad", "mousepad"),
        CuratedLinuxApp("calibre", "Calibre E-Books", "Productivity", "E-book library manager, converter, and reader.", "calibre", "calibre", "calibre", "calibre"),
        CuratedLinuxApp("evince", "Evince PDF Viewer", "Productivity", "Fast GNOME PDF, PostScript, and DjVu document reader.", "evince", "evince", "evince", "evince"),
        CuratedLinuxApp("okular", "Okular Document Viewer", "Productivity", "Annotatable multi-format PDF, EPUB & comic viewer.", "okular", "okular", "okular", "okular"),
        CuratedLinuxApp("keepassxc", "KeePassXC Vault", "Productivity", "Cross-platform offline password & passkey manager.", "keepassxc", "keepassxc", "keepassxc", "keepassxc"),
        CuratedLinuxApp("thunderbird", "Thunderbird Mail", "Productivity", "Full-featured desktop email, calendar, and RSS client.", "thunderbird", "thunderbird", "thunderbird", "thunderbird"),
        // Developer
        CuratedLinuxApp("vscode", "VS Code / Code-OSS", "Developer", "Full desktop code editor & integrated terminal.", "code-oss", "code", "code-oss", "code"),
        CuratedLinuxApp("geany", "Geany IDE", "Developer", "Fast lightweight GTK code editor & IDE.", "geany", "geany", "geany", "geany"),
        CuratedLinuxApp("neovim", "Neovim", "Developer", "Modern hyper-extensible modal terminal editor.", "neovim", "neovim", "neovim", "neovim"),
        CuratedLinuxApp("emacs", "GNU Emacs", "Developer", "Classic extensible text editor, Org-mode & Lisp IDE.", "emacs-nox", "emacs", "emacs", "emacs"),
        CuratedLinuxApp("thonny", "Thonny Python IDE", "Developer", "Beginner-friendly Python IDE with step debugger.", "thonny", "thonny", "thonny", "thonny"),
        CuratedLinuxApp("meld", "Meld Diff Tool", "Developer", "Visual file, directory & Git three-way diff/merge tool.", "meld", "meld", "meld", "meld"),
        CuratedLinuxApp("sqlitebrowser", "DB Browser for SQLite", "Developer", "Visual GUI editor for inspecting & querying SQLite databases.", "sqlitebrowser", "sqlitebrowser", "sqlitebrowser", "sqlitebrowser"),
        CuratedLinuxApp("gitg", "Gitg GUI", "Developer", "Lightweight graphical Git history & commit viewer.", "gitg", "gitg", "gitg", "gitg"),
        CuratedLinuxApp("gdb_tools", "GDB Debugger", "Developer", "GNU source-level debugger for C, C++, and Rust.", "gdb", "gdb", "gdb", "gdb"),
        // Creative
        CuratedLinuxApp("gimp", "GIMP", "Creative", "Open-source raster image & photo editor.", "gimp", "gimp", "gimp", "gimp"),
        CuratedLinuxApp("inkscape", "Inkscape", "Creative", "Professional SVG vector graphics editor.", "inkscape", "inkscape", "inkscape", "inkscape"),
        CuratedLinuxApp("krita", "Krita", "Creative", "Digital painting and illustration studio.", "krita", "krita", "krita", "krita"),
        CuratedLinuxApp("blender", "Blender 3D", "Creative", "3D modeling, animation, and rendering suite.", "blender", "blender", "blender", "blender"),
        CuratedLinuxApp("darktable", "Darktable RAW", "Creative", "Non-destructive photography workflow & RAW developer.", "darktable", "darktable", "darktable", "darktable"),
        CuratedLinuxApp("rawtherapee", "RawTherapee", "Creative", "High-precision RAW image processing workstation.", "rawtherapee", "rawtherapee", "rawtherapee", "rawtherapee"),
        CuratedLinuxApp("shotcut", "Shotcut Video Editor", "Creative", "Non-linear multi-track video editing studio.", "shotcut", "shotcut", "shotcut", "shotcut"),
        CuratedLinuxApp("kdenlive", "Kdenlive", "Creative", "Full-featured KDE multi-track video editor.", "kdenlive", "kdenlive", "kdenlive", "kdenlive"),
        CuratedLinuxApp("audacity", "Audacity", "Creative", "Multi-track audio editor routed to PulseAudio.", "audacity", "audacity", "audacity", "audacity"),
        CuratedLinuxApp("lmms", "LMMS Music Studio", "Creative", "Open-source digital audio workstation (DAW) & synths.", "lmms", "lmms", "lmms", "lmms"),
        CuratedLinuxApp("musescore", "MuseScore", "Creative", "Music notation, sheet score editor & MIDI playback.", "musescore3", "musescore", "musescore", "musescore"),
        CuratedLinuxApp("fontforge", "FontForge", "Creative", "Vector font editor for TTF, OTF, and WOFF typefaces.", "fontforge", "fontforge", "fontforge", "fontforge"),
        // Media
        CuratedLinuxApp("vlc", "VLC Media Player", "Media", "Universal media player routed to PulseAudio 127.0.0.1:4713.", "vlc", "vlc", "vlc", "vlc"),
        CuratedLinuxApp("mpv", "MPV Player", "Media", "Minimalist hardware-friendly video & stream player.", "mpv", "mpv", "mpv", "mpv"),
        CuratedLinuxApp("ffmpeg", "FFmpeg CLI", "Media", "Swiss-army video, audio & streaming transcoding suite.", "ffmpeg", "ffmpeg", "ffmpeg", "ffmpeg"),
        CuratedLinuxApp("handbrake", "HandBrake", "Media", "Open-source video transcoder with presets.", "handbrake", "handbrake", "handbrake", "handbrake"),
        CuratedLinuxApp("obs_studio", "OBS Studio", "Media", "Screen recording, scene composition & streaming.", "obs-studio", "obs-studio", "obs-studio", "obs-studio"),
        CuratedLinuxApp("rhythmbox", "Rhythmbox Music", "Media", "Classic desktop music library, podcast & radio player.", "rhythmbox", "rhythmbox", "rhythmbox", "rhythmbox"),
        // Gaming & Emulators
        CuratedLinuxApp("steam_box64", "Steam (64-bit + Box64)", "Gaming", "64-bit Steam runtime with Box64/Box86 & MangoHud (glibc Debian/Ubuntu).", "box64", "box64", "mangohud", "mangohud"),
        CuratedLinuxApp("mangohud", "MangoHud Overlay", "Gaming", "Live FPS, frametime & thermal HUD for OpenGL/Vulkan games.", "mangohud", "mangohud", "mangohud", "mangohud"),
        CuratedLinuxApp("lutris", "Lutris Game Hub", "Gaming", "Unified Linux & Wine game library manager.", "lutris", "lutris", "lutris", "lutris"),
        CuratedLinuxApp("retroarch", "RetroArch", "Gaming", "Multi-system retro emulator frontend with libretro cores.", "retroarch", "retroarch", "retroarch", "retroarch"),
        CuratedLinuxApp("ppsspp", "PPSSPP (PSP)", "Gaming", "High-speed Sony PSP emulator for ARM64 Linux.", "ppsspp", "ppsspp", "ppsspp", "ppsspp"),
        CuratedLinuxApp("dolphin_emu", "Dolphin (GC/Wii)", "Gaming", "Nintendo GameCube & Wii emulator.", "dolphin-emu", "dolphin-emu", "dolphin-emu", "dolphin-emu"),
        CuratedLinuxApp("dosbox_x", "DOSBox-X", "Gaming", "Classic DOS & Windows 9x retro PC emulator.", "dosbox", "dosbox", "dosbox", "dosbox"),
        CuratedLinuxApp("scummvm", "ScummVM", "Gaming", "Classic point-and-click adventure game engine.", "scummvm", "scummvm", "scummvm", "scummvm"),
        CuratedLinuxApp("mednafen", "Mednafen Multi-Emu", "Gaming", "Accurate multi-console emulator (PSX, GBA, SNES, NES).", "mednafen", "mednafen", "mednafen", "mednafen"),
        CuratedLinuxApp("minetest", "Luanti / Minetest", "Gaming", "Open-source voxel sandbox game engine & multiplayer.", "minetest", "minetest", "minetest", "minetest"),
        CuratedLinuxApp("openttd", "OpenTTD", "Gaming", "Classic transport tycoon simulation & online multiplayer.", "openttd", "openttd", "openttd", "openttd"),
        CuratedLinuxApp("supertuxkart", "SuperTuxKart", "Gaming", "3D arcade kart racing game with controller support.", "supertuxkart", "supertuxkart", "supertuxkart", "supertuxkart"),
        CuratedLinuxApp("wesnoth", "Battle for Wesnoth", "Gaming", "Turn-based fantasy strategy game with campaigns.", "wesnoth", "wesnoth", "wesnoth", "wesnoth"),
        // AI / Science & Engineering
        CuratedLinuxApp("octave", "GNU Octave", "AI / Science", "MATLAB-compatible numerical computing & plotting.", "octave", "octave", "octave", "octave"),
        CuratedLinuxApp("r_lang", "R Statistical Engine", "AI / Science", "Statistical analysis, modeling & plotting runtime.", "r-base", "r", "R", "R"),
        CuratedLinuxApp("kicad", "KiCad EDA", "AI / Science", "Schematic capture & multi-layer PCB design suite.", "kicad", "kicad", "kicad", "kicad"),
        CuratedLinuxApp("freecad", "FreeCAD", "AI / Science", "Parametric 3D CAD modeler for engineering & 3D printing.", "freecad", "freecad", "freecad", "freecad"),
        CuratedLinuxApp("qgis", "QGIS Desktop", "AI / Science", "Open-source Geographic Information System (GIS) mapping.", "qgis", "qgis", "qgis", "qgis"),
        // Comms & Net
        CuratedLinuxApp("remmina", "Remmina Remote Desktop", "Comms & Net", "RDP, VNC, SPICE, and SSH remote desktop client.", "remmina", "remmina", "remmina", "remmina"),
        CuratedLinuxApp("filezilla", "FileZilla FTP/SFTP", "Comms & Net", "Graphical FTP, FTPS, and SFTP file transfer client.", "filezilla", "filezilla", "filezilla", "filezilla"),
        CuratedLinuxApp("wireshark", "Wireshark Analyzer", "Comms & Net", "Deep packet inspection & network protocol analyzer.", "wireshark", "wireshark-qt", "wireshark", "wireshark"),
        CuratedLinuxApp("qbittorrent", "qBittorrent", "Comms & Net", "Lightweight open-source BitTorrent client.", "qbittorrent", "qbittorrent", "qbittorrent", "qbittorrent"),
        CuratedLinuxApp("transmission", "Transmission", "Comms & Net", "Minimal GTK torrent client with low CPU footprint.", "transmission-gtk", "transmission-gtk", "transmission-gtk", "transmission-gtk"),
        CuratedLinuxApp("hexchat", "HexChat IRC", "Comms & Net", "Clean multi-server IRC chat client.", "hexchat", "hexchat", "hexchat", "hexchat"),
        // System & Terminal
        CuratedLinuxApp("htop", "htop Monitor", "System", "Interactive process & CPU cluster viewer.", "htop", "htop", "htop", "htop"),
        CuratedLinuxApp("btop", "btop++ Monitor", "System", "Modern resource monitor for CPU, RAM, disk & network.", "btop", "btop", "btop", "btop"),
        CuratedLinuxApp("tmux", "tmux Multiplexer", "Terminal", "Persistent terminal sessions & splits.", "tmux", "tmux", "tmux", "tmux"),
        CuratedLinuxApp("alacritty", "Alacritty Terminal", "Terminal", "Fast GPU-friendly modern terminal emulator.", "alacritty", "alacritty", "alacritty", "alacritty"),
        CuratedLinuxApp("fish", "Fish Shell", "Terminal", "Friendly interactive shell with smart autosuggestions.", "fish", "fish", "fish", "fish"),
        CuratedLinuxApp("zsh", "Zsh Shell", "Terminal", "Extensible Z shell with powerful completion & scripting.", "zsh", "zsh", "zsh", "zsh"),
        CuratedLinuxApp("mc", "Midnight Commander", "Terminal", "Classic dual-pane terminal file manager.", "mc", "mc", "mc", "mc"),
        CuratedLinuxApp("ncdu", "ncdu Disk Analyzer", "System", "Fast interactive terminal disk usage analyzer.", "ncdu", "ncdu", "ncdu", "ncdu"),
        CuratedLinuxApp("bleachbit", "BleachBit Cleaner", "System", "Reclaim disk space by clearing caches & temp files.", "bleachbit", "bleachbit", "bleachbit", "bleachbit"),
        CuratedLinuxApp("rofi", "Rofi App Launcher", "System", "Keyboard-driven application & command palette.", "rofi", "rofi", "rofi", "rofi"),
        CuratedLinuxApp("conky", "Conky Desktop HUD", "System", "Transparent desktop telemetry overlay.", "conky-std", "conky", "conky", "conky"),
        CuratedLinuxApp("neofetch", "Neofetch / Info", "Terminal", "CLI system info badge showing distro, kernel & RAM.", "neofetch", "fastfetch", "neofetch", "fastfetch")
    )

    private val SAFE_PACKAGE_REGEX = Regex("[a-zA-Z0-9.+@_-]+")

    fun parseCustomPackageNames(rawInput: String): List<String> =
        rawInput
            .split(Regex("[\\s,;]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() && SAFE_PACKAGE_REGEX.matches(it) && !it.startsWith("-") }
            .distinct()

    private val CURATED_APP_SEARCH_INDEX: List<Pair<CuratedLinuxApp, String>> by lazy {
        CURATED_LINUX_APPS.map { app ->
            app to buildString {
                append(app.name).append(' ')
                append(app.description).append(' ')
                append(app.category).append(' ')
                append(app.aptPkg).append(' ')
                append(app.pacmanPkg).append(' ')
                append(app.apkPkg).append(' ')
                append(app.dnfPkg)
            }.lowercase(Locale.ROOT)
        }
    }

    private val DEV_STACK_SEARCH_INDEX: List<Pair<SnapDevStack, String>> by lazy {
        SNAPDEV_STACKS.map { stack ->
            stack to buildString {
                append(stack.title).append(' ')
                append(stack.category).append(' ')
                append(stack.summary).append(' ')
                stack.packages.forEach { append(it).append(' ') }
            }.lowercase(Locale.ROOT)
        }
    }

    fun filterCuratedApps(
        query: String,
        category: String = "All"
    ): List<CuratedLinuxApp> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty() && category == "All") return CURATED_LINUX_APPS
        val out = ArrayList<CuratedLinuxApp>(CURATED_LINUX_APPS.size)
        for ((app, haystack) in CURATED_APP_SEARCH_INDEX) {
            if ((category == "All" || app.category == category) && (q.isEmpty() || haystack.contains(q))) {
                out.add(app)
            }
        }
        return out
    }

    fun filterDevStacks(query: String): List<SnapDevStack> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return SNAPDEV_STACKS
        val out = ArrayList<SnapDevStack>(SNAPDEV_STACKS.size)
        for ((stack, haystack) in DEV_STACK_SEARCH_INDEX) {
            if (haystack.contains(q)) out.add(stack)
        }
        return out
    }

    fun buildInstallCommand(
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        packages: List<String>
    ): String {
        val clean = packages.map { it.trim() }.filter { SAFE_PACKAGE_REGEX.matches(it) && !it.startsWith("-") }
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
                "DEBIAN_FRONTEND=noninteractive DEBCONF_NONINTERACTIVE_SEEN=true apt-get remove -y ${clean.joinToString(" ")} && DEBIAN_FRONTEND=noninteractive apt-get autoremove -y"
            SnapLinuxContainerEngine.PackageManagerKind.APK ->
                "apk del --no-interactive ${clean.joinToString(" ")}"
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN ->
                "pacman -Rs --noconfirm ${clean.joinToString(" ")}"
            SnapLinuxContainerEngine.PackageManagerKind.DNF ->
                "dnf remove -y --assumeyes ${clean.joinToString(" ")}"
        }
    }

    fun buildUpdateAllCommand(pm: SnapLinuxContainerEngine.PackageManagerKind): String = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT ->
            "apt-get update && DEBIAN_FRONTEND=noninteractive DEBCONF_NONINTERACTIVE_SEEN=true apt-get upgrade -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"
        SnapLinuxContainerEngine.PackageManagerKind.APK ->
            "apk update && apk upgrade --no-interactive"
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN ->
            "pacman -Syu --noconfirm --ask=4 --overwrite '*'"
        SnapLinuxContainerEngine.PackageManagerKind.DNF ->
            "dnf upgrade -y --assumeyes"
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
            autoConfirmStdin = true,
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
            autoConfirmStdin = true,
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
            autoConfirmStdin = true,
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
            autoConfirmStdin = true,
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
