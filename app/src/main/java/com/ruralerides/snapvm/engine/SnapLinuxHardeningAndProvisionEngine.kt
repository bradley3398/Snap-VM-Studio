package com.ruralerides.snapvm.engine

import android.content.Context
import android.system.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Flagship PRoot, APT/DPKG, Mirror-Fallback, 3-Tier Resilient Fast-Boot Installer,
 * Warm-Boot Readiness, Health Badge, Non-Destructive Repair, Post-Boot Feature Pack Queue,
 * and Startup Orphan Scrubber Engine for SnapLinux.
 *
 * Strictly executes all filesystem, network, and PRoot operations on `Dispatchers.IO`.
 */
object SnapLinuxHardeningAndProvisionEngine {

    const val WARM_BOOT_MARKER_GUEST_PATH = "/etc/snapos-desktop-ready"
    const val WARM_BOOT_SCHEMA_VERSION = 2
    const val TIER_INSTALL_SCRIPT_GUEST_PATH = "/usr/local/bin/snap-tier-install.sh"
    const val APT_PROOT_CONF_REL = "etc/apt/apt.conf.d/99snap-proot"
    const val POLICY_RC_D_REL = "usr/sbin/policy-rc.d"
    const val DPKG_NODOC_REL = "etc/dpkg/dpkg.cfg.d/99snap-nodoc"

    const val DEBIAN_PRIMARY_MIRROR = "http://deb.debian.org/debian"
    val DEBIAN_FALLBACK_MIRRORS: List<String> = listOf(
        "http://ftp.us.debian.org/debian"
    )
    const val UBUNTU_ARM64_PORTS_MIRROR = "http://ports.ubuntu.com/ubuntu-ports"

    val BROWSER_PRIORITY_APT: List<String> = listOf(
        "firefox-esr",
        "firefox",
        "chromium",
        "falkon",
        "epiphany-browser"
    )

    val BROWSER_PRIORITY_APK: List<String> = listOf("firefox", "chromium", "falkon")
    val BROWSER_PRIORITY_PACMAN: List<String> = listOf("firefox", "chromium", "falkon")
    val BROWSER_PRIORITY_DNF: List<String> = listOf("firefox", "chromium", "falkon")

    data class ProotCapabilities(
        val supportsLink2Symlink: Boolean = true,
        val supportsKillOnExit: Boolean = true,
        val probedBinaryPath: String = ""
    )

    enum class ContainerHealthStatus(val badgeLabel: String) {
        READY_WARM_BOOT("Ready • Warm Boot"),
        NEEDS_SETUP("Needs Setup"),
        NEEDS_REPAIR("Needs Repair")
    }

    data class ContainerHealthSummary(
        val status: ContainerHealthStatus,
        val badges: List<String>,
        val activeGpuLabel: String,
        val diskBytes: Long,
        val warmBootReady: Boolean,
        val steamReady: Boolean,
        val safeMode: Boolean,
        val hasStaleLockOrError: Boolean
    )

    data class FeaturePackSpec(
        val id: String,
        val title: String,
        val category: String,
        val description: String,
        val approxSizeLabel: String,
        val aptPackages: List<String>,
        val apkPackages: List<String>,
        val pacmanPackages: List<String>,
        val dnfPackages: List<String>,
        val isSteamGamingPack: Boolean = false
    ) {
        fun packagesFor(pm: SnapLinuxContainerEngine.PackageManagerKind): List<String> = when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> aptPackages
            SnapLinuxContainerEngine.PackageManagerKind.APK -> apkPackages
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> pacmanPackages
            SnapLinuxContainerEngine.PackageManagerKind.DNF -> dnfPackages
        }
    }

    data class FeaturePackQueueState(
        val activePackId: String? = null,
        val activePackTitle: String = "",
        val queuedPackIds: List<String> = emptyList(),
        val completedPackIds: Set<String> = emptySet(),
        val statusMessage: String = "",
        val progressFraction: Float = 0f,
        val liveLogs: List<String> = emptyList()
    )

    data class OrphanScrubReport(
        val removedPartFiles: Int,
        val removedZeroByteFiles: Int,
        val removedExpiredLocks: Int,
        val freedBytes: Long
    )

    /**
     * Tier 3 — 6 One-Tap Post-Boot Feature Packs (installed asynchronously via non-blocking background queue).
     */
    val FEATURE_PACKS: List<FeaturePackSpec> = listOf(
        FeaturePackSpec(
            id = "office_docs",
            title = "Office & Docs Pack",
            category = "Productivity",
            description = "LibreOffice Suite, PDF Viewer (Evince/Atril), qpdf, Tesseract OCR & Meld Diff.",
            approxSizeLabel = "~420 MB",
            aptPackages = listOf("libreoffice", "evince", "atril", "qpdf", "tesseract-ocr", "meld"),
            apkPackages = listOf("libreoffice", "evince", "qpdf", "tesseract-ocr", "meld"),
            pacmanPackages = listOf("libreoffice-still", "evince", "qpdf", "tesseract", "meld"),
            dnfPackages = listOf("libreoffice", "evince", "qpdf", "tesseract", "meld")
        ),
        FeaturePackSpec(
            id = "creator_media",
            title = "Creator & Media Pack",
            category = "Creative",
            description = "VLC, MPV, GIMP, Inkscape, Krita, Audacity, ffmpeg, yt-dlp & HandBrake.",
            approxSizeLabel = "~580 MB",
            aptPackages = listOf("vlc", "mpv", "gimp", "inkscape", "krita", "audacity", "ffmpeg", "yt-dlp", "handbrake"),
            apkPackages = listOf("vlc", "mpv", "gimp", "inkscape", "audacity", "ffmpeg", "yt-dlp"),
            pacmanPackages = listOf("vlc", "mpv", "gimp", "inkscape", "krita", "audacity", "ffmpeg", "yt-dlp", "handbrake"),
            dnfPackages = listOf("vlc", "mpv", "gimp", "inkscape", "krita", "audacity", "ffmpeg", "yt-dlp")
        ),
        FeaturePackSpec(
            id = "developer_pro",
            title = "Developer Pro Pack",
            category = "Developer",
            description = "VS Code/Code-OSS, Node.js/npm, Python pip/venv, GCC/Clang/CMake/GDB, Rust/Cargo, OpenJDK, ripgrep, fzf, bat, eza, tmux, sqlite3 & jq.",
            approxSizeLabel = "~650 MB",
            aptPackages = listOf(
                "code-oss", "geany", "nodejs", "npm", "python3-pip", "python3-venv",
                "build-essential", "clang", "cmake", "gdb", "cargo", "openjdk-21-jdk",
                "ripgrep", "fzf", "bat", "eza", "tmux", "sqlite3", "jq"
            ),
            apkPackages = listOf(
                "code-oss", "geany", "nodejs", "npm", "py3-pip", "build-base",
                "clang", "cmake", "gdb", "cargo", "openjdk21-jdk",
                "ripgrep", "fzf", "bat", "eza", "tmux", "sqlite", "jq"
            ),
            pacmanPackages = listOf(
                "code", "geany", "nodejs", "npm", "python-pip", "base-devel",
                "clang", "cmake", "gdb", "rust", "jdk21-openjdk",
                "ripgrep", "fzf", "bat", "eza", "tmux", "sqlite", "jq"
            ),
            dnfPackages = listOf(
                "code", "geany", "nodejs", "npm", "python3-pip", "gcc-c++", "make",
                "clang", "cmake", "gdb", "cargo", "java-21-openjdk-devel",
                "ripgrep", "fzf", "bat", "tmux", "sqlite", "jq"
            )
        ),
        FeaturePackSpec(
            id = "steam_gaming",
            title = "Steam & Linux Gaming Pack",
            category = "Gaming",
            description = "64-bit steam.deb + Box64/Box86 + MangoHud + Vulkan/Mesa + SDL2/OpenAL + PRoot-safe snap-steam.",
            approxSizeLabel = "~340 MB",
            aptPackages = listOf("box64", "box86", "mangohud", "mesa-vulkan-drivers", "vulkan-tools", "libsdl2-2.0-0", "libopenal1"),
            apkPackages = listOf("mangohud", "vulkan-tools", "sdl2", "openal-soft"),
            pacmanPackages = listOf("box64", "mangohud", "vulkan-tools", "sdl2", "openal"),
            dnfPackages = listOf("mangohud", "vulkan-tools", "SDL2", "openal-soft"),
            isSteamGamingPack = true
        ),
        FeaturePackSpec(
            id = "retro_emulation",
            title = "Retro & Indie Emulation Pack",
            category = "Gaming",
            description = "RetroArch, DOSBox-X/DOSBox, ScummVM, PPSSPP, Lutris & Heroic (availability-filtered).",
            approxSizeLabel = "~290 MB",
            aptPackages = listOf("retroarch", "dosbox-x", "dosbox", "scummvm", "ppsspp", "lutris", "heroic"),
            apkPackages = listOf("retroarch", "dosbox", "scummvm", "ppsspp"),
            pacmanPackages = listOf("retroarch", "dosbox", "scummvm", "ppsspp", "lutris"),
            dnfPackages = listOf("retroarch", "dosbox", "scummvm", "ppsspp", "lutris")
        ),
        FeaturePackSpec(
            id = "network_server",
            title = "Networking & Remote Server Pack",
            category = "Server / NetOps",
            description = "Dropbear/OpenSSH (:2222), x11vnc/TigerVNC, Syncthing, aria2, rclone, nmap, iperf3 & mtr.",
            approxSizeLabel = "~140 MB",
            aptPackages = listOf("dropbear", "openssh-server", "x11vnc", "tigervnc-standalone-server", "syncthing", "aria2", "rclone", "nmap", "iperf3", "mtr-tiny"),
            apkPackages = listOf("dropbear", "openssh", "x11vnc", "syncthing", "aria2", "rclone", "nmap", "iperf3", "mtr"),
            pacmanPackages = listOf("dropbear", "openssh", "x11vnc", "tigervnc", "syncthing", "aria2", "rclone", "nmap", "iperf3", "mtr"),
            dnfPackages = listOf("openssh-server", "x11vnc", "tigervnc-server", "syncthing", "aria2", "rclone", "nmap", "iperf3", "mtr")
        )
    )

    private val prootCapCache = ConcurrentHashMap<String, ProotCapabilities>()
    private val queueExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        val summary = RootfsSafeIo.formatIoErrorSummary(throwable)
        val cur = _packQueueState.value
        _packQueueState.value = cur.copy(
            activePackId = null,
            activePackTitle = "",
            statusMessage = "Feature pack failed: $summary",
            liveLogs = (cur.liveLogs + "[FeaturePack ERROR] $summary").takeLast(120)
        )
    }
    private val queueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + queueExceptionHandler)
    private val _packQueueState = MutableStateFlow(FeaturePackQueueState())
    val packQueueState: StateFlow<FeaturePackQueueState> = _packQueueState.asStateFlow()

    /**
     * Auto-probes the ARM64 `proot` binary once and caches whether `--link2symlink` and
     * `--kill-on-exit` are supported. Safe on Android devices and JVM tests.
     */
    fun probeProotCapabilities(prootBinary: File): ProotCapabilities {
        val key = "${prootBinary.absolutePath}:${prootBinary.length()}"
        prootCapCache[key]?.let { return it }

        val probed = runCatching {
            if (!prootBinary.isFile || !prootBinary.canExecute()) {
                return@runCatching ProotCapabilities(
                    supportsLink2Symlink = true,
                    supportsKillOnExit = true,
                    probedBinaryPath = prootBinary.absolutePath
                )
            }
            val pb = ProcessBuilder(prootBinary.absolutePath, "--help")
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor(3, TimeUnit.SECONDS)
            if (proc.isAlive) proc.destroyForcibly()
            if (out.isBlank()) {
                ProotCapabilities(
                    supportsLink2Symlink = true,
                    supportsKillOnExit = true,
                    probedBinaryPath = prootBinary.absolutePath
                )
            } else {
                ProotCapabilities(
                    supportsLink2Symlink = out.contains("--link2symlink") || out.contains("link2symlink"),
                    supportsKillOnExit = out.contains("--kill-on-exit") || out.contains("kill-on-exit"),
                    probedBinaryPath = prootBinary.absolutePath
                )
            }
        }.getOrDefault(
            ProotCapabilities(
                supportsLink2Symlink = true,
                supportsKillOnExit = true,
                probedBinaryPath = prootBinary.absolutePath
            )
        )
        prootCapCache[key] = probed
        return probed
    }

    /**
     * Detects whether a `proot` exit code indicates an Android 14/15/16 seccomp-bpf `SIGSYS` kill
     * (exit 159 = 128 + 31, or -31 / seccomp error output) so callers can auto-retry with `PROOT_NO_SECCOMP=1`.
     */
    fun isSeccompSigsysFailure(exitCode: Int, output: String = ""): Boolean =
        exitCode == 159 || exitCode == -31 ||
            output.contains("Bad system call", ignoreCase = true) ||
            output.contains("SIGSYS", ignoreCase = true)

    /**
     * Generates `/etc/apt/apt.conf.d/99snap-proot` hardening APT & DPKG for Android PRoot.
     */
    fun buildAptProotHardeningConf(keepDownloadedCache: Boolean = true): String = buildString {
        append("APT::Sandbox::User \"root\";\n")
        append("Acquire::Retries \"4\";\n")
        append("Acquire::http::Timeout \"30\";\n")
        append("Acquire::https::Timeout \"30\";\n")
        append("Acquire::ForceIPv4 \"true\";\n")
        append("Acquire::Queue-Mode \"host\";\n")
        append("Dpkg::Options:: \"--force-confdef\";\n")
        append("Dpkg::Options:: \"--force-confold\";\n")
        if (keepDownloadedCache) {
            append("APT::Keep-Downloaded-Packages \"true\";\n")
        }
    }

    /**
     * Generates `/usr/sbin/policy-rc.d` (`exit 101`) so Debian/Ubuntu post-install maintainer scripts
     * never fail trying to invoke `systemd` or `invoke-rc.d` inside PRoot.
     */
    fun buildPolicyRcDScript(): String = "#!/bin/sh\nexit 101\n"

    /**
     * Generates clean official ARM64 APT sources for Debian 13 (Trixie), Debian 12 (Bookworm),
     * or Ubuntu ARM64 (`ports.ubuntu.com`, NEVER x86 `archive.ubuntu.com`).
     */
    fun buildCleanAptSourcesList(
        distroId: String,
        distroRoot: File? = null,
        debianMirrorOverride: String = DEBIAN_PRIMARY_MIRROR
    ): String {
        val osRelease = distroRoot?.let { root ->
            runCatching { File(root, "etc/os-release").takeIf { it.isFile }?.readText() }.getOrNull()
        }.orEmpty().lowercase(Locale.ROOT)
        val lowId = distroId.lowercase(Locale.ROOT)

        val isUbuntu = lowId.contains("ubuntu") || osRelease.contains("id=ubuntu")
        val isKali = lowId.contains("kali") || osRelease.contains("id=kali")

        return when {
            isUbuntu -> {
                val codename = when {
                    osRelease.contains("resolute") || lowId.contains("26_04") -> "resolute"
                    osRelease.contains("jammy") || lowId.contains("22_04") -> "jammy"
                    else -> "noble"
                }
                buildString {
                    append("# Official Ubuntu ARM64 Sources (SnapVM Studio — ports.ubuntu.com)\n")
                    append("deb $UBUNTU_ARM64_PORTS_MIRROR $codename main restricted universe multiverse\n")
                    append("deb $UBUNTU_ARM64_PORTS_MIRROR $codename-updates main restricted universe multiverse\n")
                    append("deb $UBUNTU_ARM64_PORTS_MIRROR $codename-security main restricted universe multiverse\n")
                }
            }
            isKali -> {
                buildString {
                    append("# Official Kali Rolling ARM64 Sources (SnapVM Studio)\n")
                    append("deb http://http.kali.org/kali kali-rolling main contrib non-free non-free-firmware\n")
                }
            }
            else -> {
                val suite = when {
                    osRelease.contains("bookworm") || lowId.contains("bookworm") || lowId.contains("debian_12") -> "bookworm"
                    else -> "trixie"
                }
                val mirror = debianMirrorOverride.trimEnd('/')
                buildString {
                    append("# Official Debian $suite ARM64 Sources (SnapVM Studio)\n")
                    append("deb $mirror $suite main contrib non-free non-free-firmware\n")
                    append("deb $mirror $suite-updates main contrib non-free non-free-firmware\n")
                    append("deb http://security.debian.org/debian-security $suite-security main contrib non-free non-free-firmware\n")
                }
            }
        }
    }

    /**
     * Prepares all PRoot-hardened directories, permissions (`1777` on `/tmp`, `/var/tmp`, `/dev/shm`),
     * persistent `machine-id`, live DNS `resolv.conf`, APT `99snap-proot`, `policy-rc.d`,
     * clean official ARM64 `sources.list` (removing conflicting DEB822 `.sources`), and nodoc guard.
     */
    fun prepareHardenedGuestEnvironment(
        distroRoot: File,
        distroId: String,
        pkgManager: SnapLinuxContainerEngine.PackageManagerKind =
            SnapLinuxContainerEngine.detectPackageManager(distroRoot),
        liveDnsServers: List<String> = emptyList()
    ) {
        // 1. Writable /root, /tmp, /var/tmp, /dev/shm (chmod 1777 on tmp/shm)
        RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.keep").parentFile?.mkdirs()
        listOf("tmp", "var/tmp", "dev/shm").forEach { rel ->
            val dir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "$rel/.keep").parentFile
                ?: File(distroRoot, rel).apply { mkdirs() }
            dir.mkdirs()
            runCatching { Os.chmod(dir.absolutePath, 0x3FF /* 01777 */) }
                .onFailure {
                    dir.setReadable(true, false)
                    dir.setWritable(true, false)
                    dir.setExecutable(true, false)
                }
        }
        val runtimeRoot = RootfsSafeIo.resolveInsideRootfs(distroRoot, "tmp/runtime-root/.keep").parentFile
            ?: File(distroRoot, "tmp/runtime-root").apply { mkdirs() }
        runtimeRoot.mkdirs()
        runCatching { Os.chmod(runtimeRoot.absolutePath, 0x1C0 /* 0700 */) }
            .onFailure {
                runtimeRoot.setReadable(true, true)
                runtimeRoot.setWritable(true, true)
                runtimeRoot.setExecutable(true, true)
            }

        // 1b. Guarantee valid /etc/hosts (prevents X11/D-Bus/XFCE loopback lookup stalls)
        val etcDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/.keep").parentFile
            ?: File(distroRoot, "etc").apply { mkdirs() }
        val hostsFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/hosts")
        val existingHosts = runCatching {
            if (hostsFile.isFile && !Files.isSymbolicLink(hostsFile.toPath())) hostsFile.readText() else ""
        }.getOrDefault("")
        if (!existingHosts.contains("127.0.0.1") || !existingHosts.contains("localhost")) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "etc/hosts",
                "127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n"
            )
        }

        // 1c. Guarantee clean /etc/nsswitch.conf so glibc apps never stall waiting on systemd-resolved
        val nssFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/nsswitch.conf")
        val existingNss = runCatching {
            if (nssFile.isFile && !Files.isSymbolicLink(nssFile.toPath())) nssFile.readText() else ""
        }.getOrDefault("")
        if (!existingNss.contains("hosts:") || existingNss.contains("resolve")) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "etc/nsswitch.conf",
                "passwd: files\ngroup: files\nshadow: files\nhosts: files dns\nnetworks: files\nprotocols: files\nservices: files\nethers: files\nrpc: files\n"
            )
        }

        // 1d. Ensure baseline /etc/passwd, /etc/group, /etc/mtab, and /etc/ssl/certs exist
        val passwdFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/passwd")
        if (!passwdFile.isFile) {
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/passwd", "root:x:0:0:root:/root:/bin/sh\nnobody:x:65534:65534:nobody:/nonexistent:/usr/sbin/nologin\n")
        }
        val groupFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/group")
        if (!groupFile.isFile) {
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/group", "root:x:0:\nnogroup:x:65534:\n")
        }
        val mtabFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/mtab")
        if (!mtabFile.exists()) {
            runCatching { RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/mtab", "rootfs / rootfs rw 0 0\n") }
        }
        val tzFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/timezone")
        if (!tzFile.isFile) {
            runCatching { SnapLinuxContainerEngine.syncGuestTimezoneToDevice(distroRoot) }
        }
        RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/ssl/certs/.keep").parentFile?.mkdirs()
        // 1e. Guarantee baseline MIME defaults so xdg-open / gio open / exo-open never stall or misfire
        val mimeAppsFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/mimeapps.list")
        if (!mimeAppsFile.isFile) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.config/mimeapps.list",
                """
                [Default Applications]
                x-scheme-handler/http=firefox.desktop
                x-scheme-handler/https=firefox.desktop
                text/html=firefox.desktop
                application/xhtml+xml=firefox.desktop
                inode/directory=thunar.desktop
                text/plain=mousepad.desktop
                """.trimIndent() + "\n"
            )
        }

        // 2. Persistent /etc/machine-id & /var/lib/dbus/machine-id
        val etcMachineId = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/machine-id")
        val existingId = runCatching {
            if (etcMachineId.isFile && !Files.isSymbolicLink(etcMachineId.toPath())) etcMachineId.readText().trim() else null
        }.getOrNull()
        val machineId = if (!existingId.isNullOrBlank() && existingId.length == 32) {
            existingId
        } else {
            java.util.UUID.randomUUID().toString().replace("-", "")
        }
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/machine-id", "$machineId\n")
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "var/lib/dbus/machine-id", "$machineId\n")

        // 3. Reliable /etc/resolv.conf with live host/VPN DNS + Cloudflare/Google/Quad9 fallback
        // (Replaces dangling Debian/Ubuntu symlink -> /run/systemd/resolve/stub-resolv.conf safely!)
        val dnsList = (liveDnsServers + listOf("1.1.1.1", "8.8.8.8", "9.9.9.9"))
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("127.") && it != "::1" }
            .distinct()
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "etc/resolv.conf",
            buildString {
                append("# Synced by SnapVM Studio AndroidHostDnsSync\n")
                dnsList.forEach { ns -> append("nameserver $ns\n") }
            }
        )

        // 4. APT / DPKG PRoot hardening (Debian / Ubuntu / Kali)
        if (pkgManager == SnapLinuxContainerEngine.PackageManagerKind.APT) {
            val aptConfDir = File(distroRoot, "etc/apt/apt.conf.d").apply { mkdirs() }
            writeUnixFile(File(aptConfDir, "99snap-proot"), buildAptProotHardeningConf(keepDownloadedCache = true))

            val policyRcD = File(distroRoot, POLICY_RC_D_REL).apply { parentFile?.mkdirs() }
            writeUnixFile(policyRcD, buildPolicyRcDScript(), executable = true)

            // Skip slow man-db & doc indexing during provisioning
            val dpkgCfgDir = File(distroRoot, "etc/dpkg/dpkg.cfg.d").apply { mkdirs() }
            writeUnixFile(
                File(dpkgCfgDir, "99snap-nodoc"),
                "path-exclude=/usr/share/man/*\npath-exclude=/usr/share/doc/*/changelog*\n"
            )

            // Remove conflicting DEB822 debian.sources / ubuntu.sources before writing clean sources.list
            val sourcesD = File(distroRoot, "etc/apt/sources.list.d")
            if (sourcesD.isDirectory) {
                listOf("debian.sources", "ubuntu.sources").forEach { name ->
                    val f = File(sourcesD, name)
                    if (f.exists()) runCatching { f.delete() }
                }
            }
            val aptDir = File(distroRoot, "etc/apt").apply { mkdirs() }
            writeUnixFile(File(aptDir, "sources.list"), buildCleanAptSourcesList(distroId, distroRoot))
            File(distroRoot, "var/cache/apt/archives/partial").mkdirs()

            // Clear stale offline dpkg/apt lock files left behind by interrupted provisioning runs
            listOf(
                "var/lib/dpkg/lock",
                "var/lib/dpkg/lock-frontend",
                "var/lib/apt/lists/lock",
                "var/cache/apt/archives/lock"
            ).forEach { relLock ->
                val lockFile = File(distroRoot, relLock)
                if (lockFile.exists()) runCatching { lockFile.delete() }
            }
        }

        // 5. Mask FUSE/systemd-dependent xdg-desktop-portal / xdg-document-portal services & autostart
        applyProotPortalSuppression(distroRoot)

        // 6. Write PRoot-safe PulseAudio client.conf (autospawn=no, enable-shm=no) so libpulse never loops
        WineAudioBridgeServer.writeGuestPulseClientConf(distroRoot)
    }

    /**
     * Suppresses `xdg-document-portal` (FUSE mount `/tmp/runtime-root/doc`), `xdg-desktop-portal`,
     * and `xdg-desktop-portal-gtk` autostart + D-Bus activation inside PRoot where FUSE and
     * `systemd-logind` are unavailable.
     *
     * Safe for warm boot and `Repair Container`. Returns `true` if any file was updated/masked.
     */
    fun applyProotPortalSuppression(distroRoot: File): Boolean {
        var changed = false
        val hiddenAutostart = """
            [Desktop Entry]
            Type=Application
            Name=Portal Suppressed in SnapLinux PRoot
            Hidden=true
            NoDisplay=true
            X-GNOME-Autostart-enabled=false
        """.trimIndent() + "\n"

        val portalAutostartNames = listOf(
            "xdg-desktop-portal.desktop",
            "xdg-desktop-portal-gtk.desktop",
            "xdg-document-portal.desktop"
        )
        portalAutostartNames.forEach { name ->
            val rel = "root/.config/autostart/$name"
            val f = RootfsSafeIo.resolveInsideRootfs(distroRoot, rel)
            val cur = runCatching { if (f.isFile) f.readText(Charsets.UTF_8) else "" }.getOrDefault("")
            if (cur != hiddenAutostart) {
                RootfsSafeIo.safeWriteRootfsText(distroRoot, rel, hiddenAutostart)
                changed = true
            }
            val etcAutostart = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/xdg/autostart/$name")
            if (etcAutostart.isFile && !Files.isSymbolicLink(etcAutostart.toPath())) {
                val etcDisabled = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/xdg/autostart/$name.snapvm-disabled")
                if (!etcDisabled.exists() && runCatching { etcAutostart.renameTo(etcDisabled) }.getOrDefault(false)) {
                    changed = true
                }
            }
        }

        val portalServices = listOf(
            "org.freedesktop.portal.Documents.service",
            "org.freedesktop.portal.Desktop.service",
            "org.freedesktop.impl.portal.desktop.gtk.service"
        )
        portalServices.forEach { svc ->
            val svcFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "usr/share/dbus-1/services/$svc")
            if (svcFile.isFile && !Files.isSymbolicLink(svcFile.toPath())) {
                val disabled = RootfsSafeIo.resolveInsideRootfs(distroRoot, "usr/share/dbus-1/services/$svc.snapvm-disabled")
                runCatching {
                    if (disabled.exists()) disabled.delete()
                    if (svcFile.renameTo(disabled)) changed = true
                }
            }
        }

        val staleDocMount = RootfsSafeIo.resolveInsideRootfs(distroRoot, "tmp/runtime-root/doc")
        if (staleDocMount.exists() || Files.isSymbolicLink(staleDocMount.toPath())) {
            RootfsSafeIo.deleteDirectoryNoFollow(staleDocMount)
            changed = true
        }
        return changed
    }

    /**
     * Tier 1: Minimal, verified required core desktop packages for fast, bulletproof first boot.
     */
    fun tier1CoreDesktopPackages(
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        pm: SnapLinuxContainerEngine.PackageManagerKind
    ): List<String> = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT -> when (desktopProfile) {
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> listOf(
                "xfce4", "xfwm4", "xfce4-panel", "xfdesktop4", "xfce4-terminal", "xfce4-settings",
                "exo-utils", "thunar", "dbus-x11", "librsvg2-common", "fonts-dejavu", "xclip", "ca-certificates"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> listOf(
                "lxqt-core", "openbox", "qterminal", "dbus-x11", "fonts-dejavu", "xclip", "ca-certificates", "xkb-data",
                "libxcb-cursor0", "libxcb-xinerama0", "libxcb-icccm4", "libxcb-image0",
                "libxcb-keysyms1", "libxcb-render-util0", "libxkbcommon-x11-0"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> listOf(
                "mate-desktop-environment-core", "mate-terminal", "dbus-x11", "fonts-dejavu", "xclip", "ca-certificates"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> listOf(
                "kde-plasma-desktop", "konsole", "dbus-x11", "fonts-dejavu", "xclip", "ca-certificates", "xkb-data",
                "libxcb-cursor0", "libxcb-xinerama0", "libxcb-icccm4", "libxcb-image0",
                "libxcb-keysyms1", "libxcb-render-util0", "libxkbcommon-x11-0"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> listOf(
                "openbox", "i3", "xfce4-terminal", "dbus-x11", "fonts-dejavu", "xclip", "ca-certificates"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf(
                "bash", "curl", "git", "nano", "ca-certificates"
            )
        }
        SnapLinuxContainerEngine.PackageManagerKind.APK -> when (desktopProfile) {
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> listOf(
                "xfce4", "xfwm4", "xfce4-panel", "xfdesktop", "xfce4-terminal",
                "thunar", "dbus-x11", "librsvg", "font-dejavu", "xclip", "ca-certificates", "bash"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> listOf(
                "lxqt-session", "openbox", "qterminal", "dbus-x11", "font-dejavu", "xclip", "ca-certificates", "bash", "xkeyboard-config",
                "xcb-util-cursor", "xcb-util-image", "xcb-util-keysyms", "xcb-util-wm",
                "xcb-util-renderutil", "libxkbcommon-x11", "qt6-qtbase-x11"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> listOf(
                "mate-desktop-environment", "mate-terminal", "dbus-x11", "font-dejavu", "xclip", "ca-certificates", "bash"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> listOf(
                "plasma-desktop", "konsole", "dbus-x11", "font-dejavu", "xclip", "ca-certificates", "bash", "xkeyboard-config",
                "xcb-util-cursor", "xcb-util-image", "xcb-util-keysyms", "xcb-util-wm",
                "xcb-util-renderutil", "libxkbcommon-x11", "qt6-qtbase-x11"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> listOf(
                "openbox", "i3wm", "xfce4-terminal", "dbus-x11", "font-dejavu", "xclip", "ca-certificates", "bash"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf(
                "bash", "curl", "git", "nano", "ca-certificates"
            )
        }
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> when (desktopProfile) {
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> listOf(
                "xfce4", "xfce4-terminal", "thunar", "dbus", "librsvg", "ttf-dejavu", "xclip"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> listOf(
                "lxqt", "openbox", "qterminal", "dbus", "ttf-dejavu", "xclip", "xkeyboard-config", "xcb-util-cursor", "libxkbcommon-x11"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> listOf(
                "mate", "mate-terminal", "dbus", "ttf-dejavu", "xclip"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> listOf(
                "plasma-desktop", "konsole", "dbus", "ttf-dejavu", "xclip", "xkeyboard-config", "xcb-util-cursor", "libxkbcommon-x11"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> listOf(
                "openbox", "i3-wm", "xfce4-terminal", "dbus", "ttf-dejavu", "xclip"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf("bash", "curl", "git", "nano")
        }
        SnapLinuxContainerEngine.PackageManagerKind.DNF -> when (desktopProfile) {
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> listOf(
                "@xfce-desktop-environment", "xfce4-terminal", "thunar", "dbus-x11", "librsvg2", "dejavu-sans-fonts", "xclip"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> listOf(
                "@lxqt-desktop-environment", "dbus-x11", "dejavu-sans-fonts", "xclip", "xkeyboard-config", "xcb-util-cursor", "libxkbcommon-x11"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> listOf(
                "@mate-desktop-environment", "dbus-x11", "dejavu-sans-fonts", "xclip"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> listOf(
                "@kde-desktop-environment", "konsole", "dbus-x11", "xclip", "xkeyboard-config", "xcb-util-cursor", "libxkbcommon-x11"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> listOf(
                "openbox", "i3", "xfce4-terminal", "dbus-x11", "dejavu-sans-fonts", "xclip"
            )
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf("bash", "curl", "git", "nano")
        }
    }

    /**
     * Tier 2: Pre-filtered optional desktop, plumbing, GPU, audio, and CLI power tools
     * (never crashes boot if a single candidate is absent on a distro/release).
     */
    fun tier2OptionalPlumbingPackages(pm: SnapLinuxContainerEngine.PackageManagerKind): List<String> = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT -> listOf(
            "x11-xserver-utils", "xkb-data", "xdg-utils", "desktop-file-utils", "fontconfig", "hicolor-icon-theme", "adwaita-icon-theme", "gvfs", "gvfs-backends",
            "libxcb-cursor0", "libxcb-xinerama0", "libxcb-icccm4", "libxcb-image0",
            "libxcb-keysyms1", "libxcb-render-util0", "libxkbcommon-x11-0",
            "tumbler", "ffmpegthumbnailer", "poppler-utils", "webp-pixbuf-loader",
            "gnome-keyring", "libsecret-1-0",
            "xfce4-notifyd", "libnotify-bin", "libayatana-appindicator3-1", "xfce4-clipman",
            "rofi", "conky-std", "flameshot", "mousepad", "galculator", "geany",
            "mesa-utils", "vulkan-tools", "pulseaudio-utils", "pavucontrol",
            "ffmpeg", "htop", "btop", "fastfetch", "git", "curl", "wget",
            "python3", "zenity", "wmctrl", "xdotool", "sct"
        )
        SnapLinuxContainerEngine.PackageManagerKind.APK -> listOf(
            "xrdb", "xrandr", "xkeyboard-config", "xdg-utils", "desktop-file-utils", "fontconfig", "hicolor-icon-theme", "adwaita-icon-theme", "gvfs", "tumbler", "ffmpegthumbnailer",
            "xcb-util-cursor", "xcb-util-image", "xcb-util-keysyms", "xcb-util-wm",
            "xcb-util-renderutil", "libxkbcommon-x11", "qt6-qtbase-x11",
            "poppler-utils", "xfce4-notifyd", "libnotify",
            "xfce4-clipman-plugin", "rofi", "conky", "mousepad", "galculator", "geany",
            "mesa-demos", "vulkan-tools", "pulseaudio-utils", "pavucontrol",
            "ffmpeg", "htop", "btop", "fastfetch", "git", "curl", "wget",
            "python3", "zenity", "wmctrl", "xdotool"
        )
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> listOf(
            "xorg-xrdb", "xorg-xrandr", "xkeyboard-config", "xdg-utils", "desktop-file-utils", "fontconfig", "hicolor-icon-theme", "adwaita-icon-theme", "gvfs", "tumbler",
            "xcb-util-cursor", "libxkbcommon-x11",
            "ffmpegthumbnailer", "poppler", "gnome-keyring",
            "xfce4-notifyd", "libnotify", "xfce4-clipman-plugin", "rofi", "conky",
            "flameshot", "mousepad", "galculator", "geany", "mesa-utils", "vulkan-tools",
            "libpulse", "pavucontrol", "ffmpeg", "htop", "btop", "fastfetch",
            "git", "curl", "wget", "python", "zenity", "wmctrl", "xdotool"
        )
        SnapLinuxContainerEngine.PackageManagerKind.DNF -> listOf(
            "xrandr", "xrdb", "xkeyboard-config", "xdg-utils", "desktop-file-utils", "fontconfig", "hicolor-icon-theme", "adwaita-icon-theme", "gvfs", "tumbler",
            "xcb-util-cursor", "libxkbcommon-x11",
            "poppler-utils", "gnome-keyring", "xfce4-notifyd",
            "libnotify", "rofi", "conky", "flameshot", "mousepad", "galculator", "geany",
            "glx-utils", "vulkan-tools", "pulseaudio-utils", "pavucontrol",
            "ffmpeg", "htop", "btop", "fastfetch", "git", "curl", "wget",
            "python3", "zenity", "wmctrl", "xdotool"
        )
    }

    /**
     * Android 14–17 `/proc` SELinux fallback: probes which host `/proc` pseudo-files are readable
     * and generates clean synthetic replacements in `<containerDir>/fake_proc/` for any unreadable one
     * so `htop`, `btop`, `ps`, `free`, and XFCE monitors never crash with `Permission denied`.
     */
    fun prepareFakeProcBindings(containerDir: File): Map<String, File> {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val synthetic = mapOf(
            "stat" to buildString {
                append("cpu  12000 0 8000 980000 100 0 0 0 0 0\n")
                for (i in 0 until cores) append("cpu$i 1500 0 1000 122500 12 0 0 0 0 0\n")
                append("intr 0\nctxt 50000\nbtime 1700000000\nprocesses 1000\nprocs_running 1\nprocs_blocked 0\n")
            },
            "uptime" to "3600.00 14400.00\n",
            "loadavg" to "0.25 0.20 0.15 1/128 1234\n",
            "vmstat" to "nr_free_pages 524288\nnr_active_anon 131072\nnr_inactive_anon 65536\npgpgin 1024\npgpgout 512\n",
            "version" to "Linux version 6.1.0-snapvm-arm64 (snapvm@android) #1 SMP PREEMPT\n"
        )
        val fakeDir = File(containerDir, "fake_proc")
        val binds = linkedMapOf<String, File>()
        synthetic.forEach { (name, body) ->
            val hostFile = File("/proc/$name")
            val readable = runCatching { hostFile.isFile && hostFile.canRead() && hostFile.bufferedReader().use { it.readLine() != null } }.getOrDefault(false)
            if (!readable) {
                fakeDir.mkdirs()
                val out = File(fakeDir, name)
                writeUnixFile(out, body)
                binds["/proc/$name"] = out
            }
        }
        return binds
    }

    /**
     * Generates a standalone, strict Unix-LF (`\n`) 3-tier resilient desktop provisioning script
     * written to `<rootfs>/usr/local/bin/snap-tier-install.sh`:
     * - Self-heals stale locks ONLY when no active apt/dpkg PID is running
     * - Preserves `/var/cache/apt/archives/` across retries
     * - Runs `apt-get update` with official Debian mirror fallback (`deb.debian.org` -> `ftp.us.debian.org`)
     * - Installs Tier 1 required core desktop first (fast boot)
     * - Dynamically resolves the best available web browser (`firefox-esr -> firefox -> chromium -> falkon -> epiphany-browser`)
     * - Pre-filters all Tier 2 optional plumbing packages via `apt-cache show` and installs resiliently (`|| true`)
     *   so ONE missing package NEVER fails provisioning with `exit=100`!
     */
    fun generateResilientDesktopInstallScript(
        distroId: String,
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        includeTier2: Boolean = true
    ): String {
        val tier1 = tier1CoreDesktopPackages(desktopProfile, pm)
        val tier2 = if (includeTier2 && desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
            tier2OptionalPlumbingPackages(pm)
        } else {
            emptyList()
        }

        val script = when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> buildString {
                append("#!/bin/sh\n")
                append("# SnapVM Studio — Bulletproof 3-Tier Resilient APT Desktop Provisioner\n")
                append("set +e\n")
                append("export DEBIAN_FRONTEND=noninteractive\n")
                append("export NEEDRESTART_MODE=a\n")
                append("export UCF_FORCE_CONFFOLD=1\n")
                append("export PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"\n\n")

                append("echo \"[SNAP-STAGE:1] Preparing APT, DNS & self-healing locks...\"\n")
                append("mkdir -p /var/cache/apt/archives/partial /tmp /var/tmp /dev/shm\n")
                append("chmod 1777 /tmp /var/tmp /dev/shm 2>/dev/null || true\n\n")

                append("# Safely clear stale dpkg/apt locks ONLY when no active apt/dpkg process is running\n")
                append("if ! pgrep -x apt-get >/dev/null 2>&1 && ! pgrep -x dpkg >/dev/null 2>&1 && ! pgrep -x apt >/dev/null 2>&1; then\n")
                append("    rm -f /var/lib/dpkg/lock /var/lib/dpkg/lock-frontend /var/lib/apt/lists/lock /var/cache/apt/archives/lock\n")
                append("fi\n")
                append("dpkg --configure -a 2>&1 || true\n")
                append("apt-get install -f -y 2>&1 || true\n\n")

                append("# Update APT indices with automatic mirror fallback for Debian\n")
                append("APT_UPDATE_OK=0\n")
                append("if apt-get update 2>&1; then\n")
                append("    APT_UPDATE_OK=1\n")
                append("else\n")
                val isDebian = !distroId.lowercase(Locale.ROOT).contains("ubuntu") &&
                    !distroId.lowercase(Locale.ROOT).contains("kali")
                if (isDebian) {
                    val lowDistro = distroId.lowercase(Locale.ROOT)
                    val debianSuite = if (lowDistro.contains("12") || lowDistro.contains("bookworm")) "bookworm" else "trixie"
                    append("    echo \"[SnapLinux WARN] Primary Debian mirror failed; probing fallback mirrors ($debianSuite)...\"\n")
                    for (mirror in DEBIAN_FALLBACK_MIRRORS) {
                        append("    if [ \"\$APT_UPDATE_OK\" = \"0\" ]; then\n")
                        append("        echo \"[SnapLinux] Switching APT mirror -> $mirror ($debianSuite)\"\n")
                        append("        cat > /etc/apt/sources.list <<'SNAP_EOF'\n")
                        append("deb $mirror $debianSuite main contrib non-free-firmware\n")
                        append("deb $mirror $debianSuite-updates main contrib non-free-firmware\n")
                        append("deb http://security.debian.org/debian-security $debianSuite-security main contrib non-free-firmware\n")
                        append("SNAP_EOF\n")
                        append("        if apt-get update 2>&1; then\n")
                        append("            APT_UPDATE_OK=1\n")
                        append("        fi\n")
                        append("    fi\n")
                    }
                } else {
                    append("    echo \"[SnapLinux WARN] Retrying apt-get update after DNS sync...\"\n")
                    append("    if apt-get update --fix-missing 2>&1; then\n")
                    append("        APT_UPDATE_OK=1\n")
                    append("    fi\n")
                }
                append("fi\n")
                append("if [ \"\$APT_UPDATE_OK\" != \"1\" ]; then\n")
                append("    echo \"[SnapLinux ERROR] All APT mirrors failed during apt-get update.\"\n")
                append("    exit 10\n")
                append("fi\n\n")

                append("apt_filter_avail() {\n")
                append("    apt-cache policy \"\$@\" 2>/dev/null | awk '\n")
                append("        /^[^[:space:]].*:$/ { p = \$1; sub(/:$/, \"\", p) }\n")
                append("        /Candidate:/ && \$2 != \"(none)\" && \$2 != \"\" && p != \"\" { print p; p = \"\" }\n")
                append("    '\n")
                append("}\n\n")

                append("echo \"[SNAP-STAGE:2] Installing Tier 1 Core Desktop (${desktopProfile.label})...\"\n")
                append("TIER1_AVAIL=\$(apt_filter_avail ${tier1.joinToString(" ")} | tr '\\n' ' ')\n")
                append("if [ -n \"\$TIER1_AVAIL\" ]; then\n")
                append("    apt-get install -y --no-install-recommends \$TIER1_AVAIL 2>&1\n")
                append("    T1_EXIT=\$?\n")
                append("    if [ \"\$T1_EXIT\" != \"0\" ]; then\n")
                append("        echo \"[SnapLinux WARN] Batch Tier 1 exited \$T1_EXIT; attempting self-heal + per-package install...\"\n")
                append("        dpkg --configure -a 2>&1 || true\n")
                append("        apt-get install -f -y 2>&1 || true\n")
                append("        for pkg in \$TIER1_AVAIL; do\n")
                append("            apt-get install -y --no-install-recommends \"\$pkg\" 2>&1 || echo \"[SnapLinux WARN] Deferred package: \$pkg\"\n")
                append("        done\n")
                append("    fi\n")
                append("fi\n\n")

                if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                    append("if ! command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1; then\n")
                    append("    echo \"[SnapLinux ERROR] Required desktop binary '${desktopProfile.binaryCheckName}' missing after Tier 1 install.\"\n")
                    append("    exit 100\n")
                    append("fi\n\n")
                }

                if (includeTier2 && desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                    append("echo \"[SNAP-STAGE:3] Resolving Web Browser & Filtered Plumbing (Tier 2)...\"\n")
                    append("BROWSER_INSTALLED=\"\"\n")
                    append("BROWSER_AVAIL=\$(apt_filter_avail ${BROWSER_PRIORITY_APT.joinToString(" ")})\n")
                    append("for br in ${BROWSER_PRIORITY_APT.joinToString(" ")}; do\n")
                    append("    if printf '%s\\n' \"\$BROWSER_AVAIL\" | grep -qx \"\$br\"; then\n")
                    append("        echo \"[SnapLinux] Resolved browser candidate: \$br\"\n")
                    append("        if apt-get install -y --no-install-recommends \"\$br\" 2>&1; then\n")
                    append("            BROWSER_INSTALLED=\"\$br\"\n")
                    append("            break\n")
                    append("        else\n")
                    append("            echo \"[SnapLinux WARN] Browser \$br install failed; trying next fallback...\"\n")
                    append("        fi\n")
                    append("    fi\n")
                    append("done\n")
                    append("if [ -n \"\$BROWSER_INSTALLED\" ]; then\n")
                    append("    echo \"[SnapLinux] Web browser ready: \$BROWSER_INSTALLED\"\n")
                    append("else\n")
                    append("    echo \"[SnapLinux WARN] No browser candidate available in current APT repo; continuing desktop boot.\"\n")
                    append("fi\n\n")

                    append("TIER2_AVAIL=\$(apt_filter_avail ${tier2.joinToString(" ")} | tr '\\n' ' ')\n")
                    append("if [ -n \"\$TIER2_AVAIL\" ]; then\n")
                    append("    if ! apt-get install -y --no-install-recommends \$TIER2_AVAIL 2>&1; then\n")
                    append("        echo \"[SnapLinux WARN] Tier 2 batch partial failure; installing individually...\"\n")
                    append("        for pkg in \$TIER2_AVAIL; do\n")
                    append("            apt-get install -y --no-install-recommends \"\$pkg\" 2>&1 || true\n")
                    append("        done\n")
                    append("    fi\n")
                    append("fi\n")
                }

                append("if command -v fc-cache >/dev/null 2>&1; then fc-cache -f >/dev/null 2>&1 || true; fi\n")
                append("if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database /usr/share/applications >/dev/null 2>&1 || true; fi\n")
                append("echo \"[SnapLinux] 3-Tier provisioning completed cleanly.\"\n")
                append("exit 0\n")
            }

            SnapLinuxContainerEngine.PackageManagerKind.APK -> buildString {
                append("#!/bin/sh\n")
                append("set +e\n")
                append("if [ -f /etc/apk/repositories ]; then\n")
                append("    sed -i 's|^#\\(https\\?://.*/community\\)|\\1|' /etc/apk/repositories 2>/dev/null || true\n")
                append("fi\n")
                append("apk_has_pkg() {\n")
                append("    case \"\$1\" in\n")
                append("        *\"\n\${2}-\"[0-9]*|*\"\n\${2}\n\"*) return 0 ;;\n")
                append("        *) return 1 ;;\n")
                append("    esac\n")
                append("}\n")
                append("echo \"[SNAP-STAGE:1] Updating Alpine APK indices (single fetch)...\"\n")
                append("apk update 2>&1 || exit 10\n")
                append("echo \"[SNAP-STAGE:2] Installing Tier 1 Core Desktop (${desktopProfile.label})...\"\n")
                append("apk add --no-interactive ${tier1.joinToString(" ")} 2>&1\n")
                if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                    append("if ! command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1; then\n")
                    append("    APK_T1_FOUND=\"\n\$(apk search -x ${tier1.joinToString(" ")} 2>/dev/null)\n\"\n")
                    append("    T1_AVAIL=\"\"\n")
                    append("    for pkg in ${tier1.joinToString(" ")}; do\n")
                    append("        if apk_has_pkg \"\$APK_T1_FOUND\" \"\$pkg\"; then\n")
                    append("            T1_AVAIL=\"\$T1_AVAIL \$pkg\"\n")
                    append("        fi\n")
                    append("    done\n")
                    append("    if [ -n \"\$T1_AVAIL\" ]; then apk add --no-interactive \$T1_AVAIL 2>&1; fi\n")
                    append("fi\n")
                    append("command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1 || exit 100\n")
                }
                if (includeTier2 && tier2.isNotEmpty()) {
                    append("echo \"[SNAP-STAGE:3] Pre-filtering Browser & Tier 2 Plumbing (single batched APK install)...\"\n")
                    val allTier2Candidates = (BROWSER_PRIORITY_APK + tier2).distinct().joinToString(" ")
                    append("APK_T2_FOUND=\"\n\$(apk search -x $allTier2Candidates 2>/dev/null)\n\"\n")
                    append("BROWSER_PKG=\"\"\n")
                    append("for br in ${BROWSER_PRIORITY_APK.joinToString(" ")}; do\n")
                    append("    if apk_has_pkg \"\$APK_T2_FOUND\" \"\$br\"; then\n")
                    append("        BROWSER_PKG=\"\$br\"\n")
                    append("        break\n")
                    append("    fi\n")
                    append("done\n")
                    append("TIER2_AVAIL=\"\$BROWSER_PKG\"\n")
                    append("TIER2_SKIPPED=\"\"\n")
                    append("for pkg in ${tier2.joinToString(" ")}; do\n")
                    append("    if apk_has_pkg \"\$APK_T2_FOUND\" \"\$pkg\"; then\n")
                    append("        TIER2_AVAIL=\"\$TIER2_AVAIL \$pkg\"\n")
                    append("    else\n")
                    append("        TIER2_SKIPPED=\"\$TIER2_SKIPPED \$pkg\"\n")
                    append("    fi\n")
                    append("done\n")
                    append("if [ -n \"\$TIER2_SKIPPED\" ]; then\n")
                    append("    echo \"[SnapLinux] Optional Alpine packages unavailable in repo (skipped):\$TIER2_SKIPPED\"\n")
                    append("fi\n")
                    append("if [ -n \"\$TIER2_AVAIL\" ]; then\n")
                    append("    if ! apk add --no-interactive \$TIER2_AVAIL 2>&1; then\n")
                    append("        echo \"[SnapLinux WARN] Batched Tier 2 install returned warnings; retrying individually...\"\n")
                    append("        for pkg in \$TIER2_AVAIL; do\n")
                    append("            apk add --no-interactive \"\$pkg\" 2>&1 || true\n")
                    append("        done\n")
                    append("    fi\n")
                    append("fi\n")
                }
                append("if command -v fc-cache >/dev/null 2>&1; then fc-cache -f >/dev/null 2>&1 || true; fi\n")
                append("if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database /usr/share/applications >/dev/null 2>&1 || true; fi\n")
                append("exit 0\n")
            }

            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> buildString {
                append("#!/bin/sh\n")
                append("set +e\n")
                append("echo \"[SNAP-STAGE:1] Syncing Pacman databases...\"\n")
                append("if ! pgrep -x pacman >/dev/null 2>&1; then rm -f /var/lib/pacman/db.lck; fi\n")
                append("pacman -Sy --noconfirm 2>&1 || exit 10\n")
                append("PAC_INDEX=\"\n\$(pacman -Ssq 2>/dev/null)\n\"\n")
                append("pac_has_pkg() { case \"\$1\" in *\"\n\$2\n\"*) return 0 ;; *) return 1 ;; esac; }\n")
                append("echo \"[SNAP-STAGE:2] Installing Tier 1 Core Desktop (${desktopProfile.label})...\"\n")
                append("pacman -S --noconfirm --needed ${tier1.joinToString(" ")} 2>&1\n")
                if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                    append("if ! command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1; then\n")
                    append("    T1_AVAIL=\"\"\n")
                    append("    for pkg in ${tier1.joinToString(" ")}; do\n")
                    append("        if pac_has_pkg \"\$PAC_INDEX\" \"\$pkg\"; then T1_AVAIL=\"\$T1_AVAIL \$pkg\"; fi\n")
                    append("    done\n")
                    append("    if [ -n \"\$T1_AVAIL\" ]; then pacman -S --noconfirm --needed \$T1_AVAIL 2>&1; fi\n")
                    append("fi\n")
                    append("command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1 || exit 100\n")
                }
                if (includeTier2 && tier2.isNotEmpty()) {
                    append("echo \"[SNAP-STAGE:3] Resolving Browser & Filtered Plumbing (single batched Pacman install)...\"\n")
                    append("BROWSER_PKG=\"\"\n")
                    append("for br in ${BROWSER_PRIORITY_PACMAN.joinToString(" ")}; do\n")
                    append("    if pac_has_pkg \"\$PAC_INDEX\" \"\$br\"; then BROWSER_PKG=\"\$br\"; break; fi\n")
                    append("done\n")
                    append("TIER2_AVAIL=\"\$BROWSER_PKG\"\n")
                    append("for pkg in ${tier2.joinToString(" ")}; do\n")
                    append("    if pac_has_pkg \"\$PAC_INDEX\" \"\$pkg\"; then TIER2_AVAIL=\"\$TIER2_AVAIL \$pkg\"; fi\n")
                    append("done\n")
                    append("if [ -n \"\$TIER2_AVAIL\" ]; then\n")
                    append("    if ! pacman -S --noconfirm --needed \$TIER2_AVAIL 2>&1; then\n")
                    append("        for pkg in \$TIER2_AVAIL; do pacman -S --noconfirm --needed \"\$pkg\" 2>&1 || true; done\n")
                    append("    fi\n")
                    append("fi\n")
                }
                append("if command -v fc-cache >/dev/null 2>&1; then fc-cache -f >/dev/null 2>&1 || true; fi\n")
                append("if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database /usr/share/applications >/dev/null 2>&1 || true; fi\n")
                append("exit 0\n")
            }

            SnapLinuxContainerEngine.PackageManagerKind.DNF -> buildString {
                append("#!/bin/sh\n")
                append("set +e\n")
                append("echo \"[SNAP-STAGE:1] Refreshing DNF metadata...\"\n")
                append("dnf makecache -y 2>&1 || exit 10\n")
                append("echo \"[SNAP-STAGE:2] Installing Tier 1 Core Desktop (${desktopProfile.label})...\"\n")
                append("dnf install -y --setopt=strict=0 --skip-broken --setopt=install_weak_deps=False ${tier1.joinToString(" ")} 2>&1\n")
                if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                    append("command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1 || exit 100\n")
                }
                if (includeTier2 && tier2.isNotEmpty()) {
                    append("echo \"[SNAP-STAGE:3] Resolving Browser & Filtered Plumbing (single batched DNF install)...\"\n")
                    append("for br in ${BROWSER_PRIORITY_DNF.joinToString(" ")}; do\n")
                    append("    dnf install -y --setopt=install_weak_deps=False \"\$br\" 2>&1 && break\n")
                    append("done\n")
                    append("dnf install -y --setopt=strict=0 --skip-broken --setopt=install_weak_deps=False ${tier2.joinToString(" ")} 2>&1 || true\n")
                }
                append("if command -v fc-cache >/dev/null 2>&1; then fc-cache -f >/dev/null 2>&1 || true; fi\n")
                append("if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database /usr/share/applications >/dev/null 2>&1 || true; fi\n")
                append("exit 0\n")
            }
        }
        return script.replace("\r\n", "\n").replace("\r", "\n")
    }

    fun writeResilientDesktopInstallScript(
        distroRoot: File,
        distroId: String,
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        includeTier2: Boolean = true
    ): File {
        val target = File(distroRoot, TIER_INSTALL_SCRIPT_GUEST_PATH.trimStart('/')).apply {
            parentFile?.mkdirs()
        }
        val content = generateResilientDesktopInstallScript(distroId, pm, desktopProfile, includeTier2)
        writeUnixFile(target, content, executable = true)
        return target
    }

    /**
     * Marks `/etc/snapos-desktop-ready` once Tier 1 core desktop binaries are verified so subsequent
     * launches skip APT completely and warm-boot into Pure Fullscreen in ~2 seconds.
     */
    fun markDesktopWarmBootReady(
        distroRoot: File,
        distroId: String,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile
    ): File {
        val marker = File(distroRoot, WARM_BOOT_MARKER_GUEST_PATH.trimStart('/')).apply {
            parentFile?.mkdirs()
        }
        val body = buildString {
            append("schema=$WARM_BOOT_SCHEMA_VERSION\n")
            append("distro=$distroId\n")
            append("de=${desktopProfile.id}\n")
            append("binary=${desktopProfile.binaryCheckName}\n")
            append("readyAtMs=${System.currentTimeMillis()}\n")
        }
        writeUnixFile(marker, body)
        return marker
    }

    fun clearWarmBootMarker(distroRoot: File) {
        val marker = File(distroRoot, WARM_BOOT_MARKER_GUEST_PATH.trimStart('/'))
        if (marker.exists()) runCatching { marker.delete() }
    }

    /**
     * Returns `true` when `/etc/snapos-desktop-ready` matches [desktopProfile] AND the core DE binary
     * is present in the rootfs, enabling instant 2-second warm boot with zero APT network calls.
     */
    fun isWarmBootReady(
        distroRoot: File,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile
    ): Boolean {
        if (desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
            return SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "sh")
        }
        val hasBin = SnapLinuxContainerEngine.hasGuestBinary(distroRoot, desktopProfile.binaryCheckName)
        if (!hasBin) return false
        val marker = File(distroRoot, WARM_BOOT_MARKER_GUEST_PATH.trimStart('/'))
        if (!marker.isFile) return false
        val props = runCatching {
            marker.readLines().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
            }.toMap()
        }.getOrDefault(emptyMap())
        val schemaOk = (props["schema"]?.toIntOrNull() ?: 0) >= WARM_BOOT_SCHEMA_VERSION
        val deMatches = props["de"].equals(desktopProfile.id, ignoreCase = true)
        return schemaOk && deMatches
    }

    /**
     * Computes real health status & live display badges for a SnapLinux container card.
     */
    fun computeContainerHealth(
        instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        isAdrenoGpu: Boolean = false
    ): ContainerHealthSummary {
        val root = instance.rootDir
        val cfg = instance.config
        val warmReady = isWarmBootReady(root, cfg.desktopProfile)
        val hasBin = cfg.desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY ||
            SnapLinuxContainerEngine.hasGuestBinary(root, cfg.desktopProfile.binaryCheckName)
        val hasStaleLock = listOf(
            "var/lib/dpkg/lock",
            "var/lib/dpkg/lock-frontend",
            "var/lib/apt/lists/lock"
        ).any { File(root, it).isFile }
        val steamReady = SnapLinuxContainerEngine.hasGuestBinary(root, "steam") ||
            File(root, "usr/lib/steam/bin_steam.sh").exists()

        val status = when {
            warmReady && !hasStaleLock -> ContainerHealthStatus.READY_WARM_BOOT
            hasStaleLock && !warmReady -> ContainerHealthStatus.NEEDS_REPAIR
            !hasBin -> ContainerHealthStatus.NEEDS_SETUP
            else -> ContainerHealthStatus.READY_WARM_BOOT
        }

        val gpuLabel = when {
            cfg.safeModeForced || cfg.gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE -> "llvmpipe"
            (cfg.gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK ||
                cfg.gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO) && isAdrenoGpu -> "Turnip+Zink"
            cfg.gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.FREEDRENO && isAdrenoGpu -> "Freedreno"
            else -> "VirGL"
        }

        val badges = buildList {
            add(status.badgeLabel)
            if (cfg.safeModeForced) add("Safe Mode")
            if (steamReady) add("Steam Ready")
            if (cfg.isMasterTemplateSource) add("Template")
            add(gpuLabel)
        }

        return ContainerHealthSummary(
            status = status,
            badges = badges,
            activeGpuLabel = gpuLabel,
            diskBytes = instance.diskBytes,
            warmBootReady = warmReady,
            steamReady = steamReady,
            safeMode = cfg.safeModeForced,
            hasStaleLockOrError = hasStaleLock
        )
    }

    /**
     * Non-destructive `Repair Container` action:
     * Preserves `/root` and `~/SnapShared`, clears stale locks, refreshes `99snap-proot` + `policy-rc.d`
     * + `resolv.conf` + clean ARM64 sources, fixes `/tmp` & `/dev/shm` (`1777`), runs `dpkg --configure -a`
     * & `apt-get install -f -y`, installs any missing Tier 1/2 packages, and regenerates
     * `snap-desktop-session.sh` + Cyber Obsidian theme XMLs.
     */
    suspend fun repairContainer(
        context: Context,
        instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        isAdrenoGpu: Boolean = false,
        onLogLine: (String) -> Unit = {}
    ): Result<SnapLinuxContainerEngine.ProotCommandResult> = withContext(Dispatchers.IO) {
        try {
            val root = instance.rootDir
            val cfg = instance.config
            val pm = SnapLinuxContainerEngine.detectPackageManager(root, instance.distro.pkgManager)
            onLogLine("[SnapRepair] Starting non-destructive repair for '${instance.displayTitle}' (${pm.binary})...")

            val liveDns = runCatching { AndroidHostDnsSync.readActiveHostDnsServers(context) }.getOrDefault(emptyList())
            prepareHardenedGuestEnvironment(
                distroRoot = root,
                distroId = instance.distro.id,
                pkgManager = pm,
                liveDnsServers = liveDns
            )
            onLogLine("[SnapRepair] Refreshed 99snap-proot, policy-rc.d (exit 101), resolv.conf, etc/hosts, ARM64 sources & 1777 permissions.")

            writeResilientDesktopInstallScript(
                distroRoot = root,
                distroId = instance.distro.id,
                pm = pm,
                desktopProfile = cfg.desktopProfile,
                includeTier2 = true
            )
            val res = SnapLinuxContainerEngine.runProotScriptFileStreaming(
                context = context,
                distroRoot = root,
                guestScriptPath = TIER_INSTALL_SCRIPT_GUEST_PATH,
                processTag = "snaplinux_repair_${instance.containerId}",
                config = cfg,
                isAdrenoGpu = isAdrenoGpu,
                onLogLine = onLogLine
            )

            // Regenerate Cyber Obsidian theme XMLs, Power-OS Suite & standalone snap-desktop-session.sh
            SnapLinuxContainerEngine.writeSharpnessAndIntegrationConfigs(
                filesDir = context.filesDir,
                distroRoot = root,
                desktopProfile = cfg.desktopProfile,
                dpi = cfg.dpi,
                scaleFactor = cfg.hidpiScale,
                themeId = cfg.themeId,
                desktopLayout = cfg.desktopLayout,
                screenWidth = cfg.screenWidth,
                screenHeight = cfg.screenHeight,
                isAdrenoGpu = isAdrenoGpu,
                enableMangoHud = cfg.enableMangoHud,
                onBootScript = cfg.onBootScript,
                onWarn = onLogLine
            )
            if (cfg.desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4) {
                runCatching { SnapLinuxDesktopSessionManager.writeLxqtSessionConfig(root) }
            }
            if (runCatching { SnapLinuxPowerOsSuiteEngine.ensureValidThunarCustomActionsXml(File(root, "root")) }.getOrDefault(false)) {
                onLogLine("[SnapRepair] Rewrote malformed or missing /root/.config/Thunar/uca.xml.")
            }
            if (runCatching { applyProotPortalSuppression(root) }.getOrDefault(false)) {
                onLogLine("[SnapRepair] Suppressed xdg-desktop-portal / xdg-document-portal FUSE & D-Bus activation.")
            }
            if (runCatching {
                    SnapLinuxPowerOsSuiteEngine.sanitizeXfcePanelXmlIfNeeded(
                        distroRoot = root,
                        layout = cfg.desktopLayout,
                        screenWidth = cfg.screenWidth,
                        screenHeight = cfg.screenHeight
                    )
                }.getOrDefault(false)
            ) {
                onLogLine("[SnapRepair] Stripped PRoot-incompatible XFCE actions plugin from xfce4-panel.xml.")
            }
            if (runCatching { SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(root) }.getOrDefault(false)) {
                onLogLine("[SnapRepair] Repaired xfce4-desktop.xml with monitorSnapVM-0 wallpaper & icon binding.")
            }
            SnapLinuxDesktopSessionManager.writeDesktopSessionScript(
                distroRoot = root,
                desktopProfile = cfg.desktopProfile,
                config = cfg,
                enableConkyHud = cfg.enableConkyHud,
                isAdrenoGpu = isAdrenoGpu,
                dpi = cfg.dpi,
                scaleFactor = cfg.hidpiScale
            )

            val coreReady = cfg.desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY ||
                SnapLinuxContainerEngine.hasGuestBinary(root, cfg.desktopProfile.binaryCheckName)
            if (coreReady) {
                markDesktopWarmBootReady(root, instance.distro.id, cfg.desktopProfile)
                onLogLine("[SnapRepair] Container '${instance.displayTitle}' repaired & marked Ready • Warm Boot (user data untouched).")
                Result.success(res)
            } else {
                onLogLine("[SnapRepair ERROR] Repair finished (exit=${res.exitCode}), but '${cfg.desktopProfile.binaryCheckName}' is still missing.")
                Result.failure(IllegalStateException("Repair completed (exit=${res.exitCode}), core binary missing."))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val summary = RootfsSafeIo.formatIoErrorSummary(t)
            onLogLine("[SnapRepair ERROR] $summary")
            Result.failure(IllegalStateException(summary, t))
        }
    }

    /**
     * Enqueues a Tier 3 Post-Boot Feature Pack on a non-blocking background queue (`Dispatchers.IO`),
     * streaming live progress and firing a `snap-notify` alert when finished.
     */
    fun enqueueFeaturePack(
        context: Context,
        container: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        pack: FeaturePackSpec,
        isAdrenoGpu: Boolean = false
    ) {
        val current = _packQueueState.value
        if (current.activePackId == pack.id || pack.id in current.queuedPackIds) return
        val nextQueue = current.queuedPackIds + pack.id
        _packQueueState.value = current.copy(
            queuedPackIds = nextQueue,
            statusMessage = if (current.activePackId == null) "Starting ${pack.title}..." else "Queued ${pack.title} (${nextQueue.size} pending)"
        )
        if (current.activePackId == null) {
            drainFeaturePackQueue(context.applicationContext, container, isAdrenoGpu)
        }
    }

    private fun drainFeaturePackQueue(
        appContext: Context,
        container: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        isAdrenoGpu: Boolean
    ) {
        queueScope.launch {
            while (true) {
                val cur = _packQueueState.value
                val nextId = cur.queuedPackIds.firstOrNull() ?: break
                val pack = FEATURE_PACKS.firstOrNull { it.id == nextId }
                val remaining = cur.queuedPackIds.drop(1)
                if (pack == null) {
                    _packQueueState.value = cur.copy(queuedPackIds = remaining)
                    continue
                }
                _packQueueState.value = cur.copy(
                    activePackId = pack.id,
                    activePackTitle = pack.title,
                    queuedPackIds = remaining,
                    progressFraction = 0.12f,
                    statusMessage = "Installing ${pack.title} in ${container.displayTitle}...",
                    liveLogs = (cur.liveLogs + "[FeaturePack] Starting ${pack.title}...").takeLast(120)
                )

                val pm = SnapLinuxContainerEngine.detectPackageManager(container.rootDir, container.distro.pkgManager)
                val liveDns = runCatching { AndroidHostDnsSync.readActiveHostDnsServers(appContext) }.getOrDefault(emptyList())
                prepareHardenedGuestEnvironment(container.rootDir, container.distro.id, pm, liveDns)

                val onLine: (String) -> Unit = { line ->
                    val st = _packQueueState.value
                    _packQueueState.value = st.copy(
                        progressFraction = (st.progressFraction + 0.015f).coerceAtMost(0.92f),
                        liveLogs = (st.liveLogs + line).takeLast(120)
                    )
                }

                val ok = if (pack.isSteamGamingPack && pm == SnapLinuxContainerEngine.PackageManagerKind.APT) {
                    SnapLinuxSteamAndGamingEngine.provisionSteamInContainer(
                        context = appContext,
                        container = container,
                        isAdrenoGpu = isAdrenoGpu,
                        onLogLine = onLine
                    ).isSuccess
                } else {
                    val scriptPath = writeFeaturePackInstallScript(container.rootDir, pm, pack)
                    val res = SnapLinuxContainerEngine.runProotScriptFileStreaming(
                        context = appContext,
                        distroRoot = container.rootDir,
                        guestScriptPath = scriptPath,
                        processTag = "snap_pack_${pack.id}",
                        config = container.config,
                        isAdrenoGpu = isAdrenoGpu,
                        onLogLine = onLine
                    )
                    res.exitCode == 0
                }

                // Trigger in-guest snap-notify alert cleanly
                runCatching {
                    val notifyTitle = if (ok) "${pack.title} Ready" else "${pack.title} Completed with Warnings"
                    SnapApiBridgeServer.dispatchDesktopNotification(
                        context = appContext,
                        title = notifyTitle,
                        message = "Installed in ${container.displayTitle}"
                    )
                }

                val after = _packQueueState.value
                _packQueueState.value = after.copy(
                    activePackId = null,
                    activePackTitle = "",
                    completedPackIds = if (ok) after.completedPackIds + pack.id else after.completedPackIds,
                    progressFraction = 1.0f,
                    statusMessage = if (ok) "${pack.title} installed cleanly." else "${pack.title} finished with partial skips.",
                    liveLogs = (after.liveLogs + "[FeaturePack] Finished ${pack.title} (ok=$ok).").takeLast(120)
                )
            }
        }
    }

    fun writeFeaturePackInstallScript(
        distroRoot: File,
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        pack: FeaturePackSpec
    ): String {
        val guestPath = "/tmp/snap_pack_${pack.id}.sh"
        val hostFile = File(distroRoot, guestPath.trimStart('/')).apply { parentFile?.mkdirs() }
        val pkgs = pack.packagesFor(pm)
        val body = when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> buildString {
                append("#!/bin/sh\n")
                append("set +e\n")
                append("export DEBIAN_FRONTEND=noninteractive\n")
                append("export NEEDRESTART_MODE=a\n")
                append("export UCF_FORCE_CONFFOLD=1\n")
                append("apt-get update 2>&1 || true\n")
                append("AVAIL=\$(apt-cache policy ${pkgs.joinToString(" ")} 2>/dev/null | awk '/^[^[:space:]].*:$/ { p=\$1; sub(/:$/,\"\",p) } /Candidate:/ && \$2 != \"(none)\" && \$2 != \"\" && p != \"\" { print p; p=\"\" }' | tr '\\n' ' ')\n")
                append("if [ -n \"\$AVAIL\" ]; then\n")
                append("    apt-get install -y --no-install-recommends \$AVAIL 2>&1 || {\n")
                append("        for pkg in \$AVAIL; do\n")
                append("            apt-get install -y --no-install-recommends \"\$pkg\" 2>&1 || true\n")
                append("        done\n")
                append("    }\n")
                append("fi\n")
                append("exit 0\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.APK -> buildString {
                append("#!/bin/sh\nset +e\n")
                append("if [ -f /etc/apk/repositories ]; then\n")
                append("    sed -i 's|^#\\(https\\?://.*/community\\)|\\1|' /etc/apk/repositories 2>/dev/null || true\n")
                append("fi\n")
                append("apk_has_pkg() {\n")
                append("    case \"\$1\" in\n")
                append("        *\"\n\${2}-\"[0-9]*|*\"\n\${2}\n\"*) return 0 ;;\n")
                append("        *) return 1 ;;\n")
                append("    esac\n")
                append("}\n")
                append("apk update 2>&1 || true\n")
                append("APK_FOUND=\"\n\$(apk search -x ${pkgs.joinToString(" ")} 2>/dev/null)\n\"\n")
                append("AVAIL=\"\"\n")
                append("SKIPPED=\"\"\n")
                append("for pkg in ${pkgs.joinToString(" ")}; do\n")
                append("    if apk_has_pkg \"\$APK_FOUND\" \"\$pkg\"; then\n")
                append("        AVAIL=\"\$AVAIL \$pkg\"\n")
                append("    else\n")
                append("        SKIPPED=\"\$SKIPPED \$pkg\"\n")
                append("    fi\n")
                append("done\n")
                append("if [ -n \"\$SKIPPED\" ]; then echo \"[SnapLinux] Optional Alpine packages unavailable (skipped):\$SKIPPED\"; fi\n")
                append("if [ -n \"\$AVAIL\" ]; then apk add --no-interactive \$AVAIL 2>&1 || true; fi\nexit 0\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> buildString {
                append("#!/bin/sh\nset +e\npacman -Sy --noconfirm 2>&1 || true\n")
                append("PAC_INDEX=\"\n\$(pacman -Ssq 2>/dev/null)\n\"\n")
                append("AVAIL=\"\"\n")
                append("for pkg in ${pkgs.joinToString(" ")}; do\n")
                append("    case \"\$PAC_INDEX\" in *\"\n\$pkg\n\"*) AVAIL=\"\$AVAIL \$pkg\" ;; esac\n")
                append("done\n")
                append("if [ -n \"\$AVAIL\" ]; then\n")
                append("    pacman -S --noconfirm --needed \$AVAIL 2>&1 || {\n")
                append("        for pkg in \$AVAIL; do pacman -S --noconfirm --needed \"\$pkg\" 2>&1 || true; done\n")
                append("    }\n")
                append("fi\nexit 0\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.DNF -> buildString {
                append("#!/bin/sh\nset +e\ndnf makecache -y 2>&1 || true\n")
                append("dnf install -y --setopt=strict=0 --skip-broken --setopt=install_weak_deps=False ${pkgs.joinToString(" ")} 2>&1 || true\n")
                append("exit 0\n")
            }
        }
        writeUnixFile(hostFile, body, executable = true)
        return guestPath
    }

    /**
     * Startup Orphan Scrubber: safely removes abandoned `.part` staging files, expired `.lock` files,
     * and zero-byte broken downloads on app startup (`Dispatchers.IO`).
     */
    suspend fun scrubStartupOrphans(
        filesDir: File,
        cacheDir: File,
        minAgeMs: Long = 10 * 60 * 1000L
    ): OrphanScrubReport = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var parts = 0
        var zeroBytes = 0
        var locks = 0
        var freed = 0L

        val scanRoots = listOf(
            cacheDir,
            File(filesDir, SnapLinuxContainerEngine.ROOTFS_CACHE_DIR_NAME),
            File(filesDir, SnapLinuxContainerEngine.BIN_DIR_NAME),
            File(filesDir, "downloads")
        ).filter { it.isDirectory }

        scanRoots.forEach { root ->
            runCatching {
                Files.walkFileTree(
                    root.toPath(),
                    emptySet(),
                    4,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            if (attrs.isSymbolicLink || !attrs.isRegularFile) return FileVisitResult.CONTINUE
                            val f = file.toFile()
                            val age = (now - f.lastModified()).coerceAtLeast(0L)
                            when {
                                f.name.endsWith(".part") && age >= minAgeMs -> {
                                    val sz = attrs.size()
                                    if (runCatching { Files.deleteIfExists(file); true }.getOrDefault(false)) {
                                        parts++
                                        freed += sz
                                    }
                                }
                                f.name.endsWith(".lock") && age >= minAgeMs -> {
                                    if (runCatching { Files.deleteIfExists(file); true }.getOrDefault(false)) locks++
                                }
                                attrs.size() == 0L && (
                                    f.name.endsWith(".tar.xz") ||
                                        f.name.endsWith(".tar.gz") ||
                                        f.name.endsWith(".zip") ||
                                        f.name.endsWith(".deb") ||
                                        f.name.endsWith(".iso")
                                    ) && age >= minAgeMs -> {
                                    if (runCatching { Files.deleteIfExists(file); true }.getOrDefault(false)) zeroBytes++
                                }
                            }
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                            FileVisitResult.CONTINUE
                    }
                )
            }
        }
        val containersRoot = File(filesDir, SnapLinuxContainerEngine.CONTAINERS_DIR_NAME)
        if (containersRoot.isDirectory) {
            containersRoot.listFiles()?.filter { it.isDirectory }?.forEach { cDir ->
                val rootfs = File(cDir, "rootfs")
                val hasValidRootfs = File(rootfs, "etc").isDirectory || File(rootfs, ".snaplinux_meta").isFile
                val age = (now - cDir.lastModified()).coerceAtLeast(0L)
                if (!hasValidRootfs && age >= minAgeMs) {
                    runCatching {
                        if (RootfsSafeIo.deleteDirectoryNoFollow(cDir)) {
                            parts++
                        }
                    }
                }
            }
        }
        OrphanScrubReport(parts, zeroBytes, locks, freed)
    }

    internal fun writeUnixFile(target: File, content: String, executable: Boolean = false) {
        RootfsSafeIo.safeWriteFileAtomic(
            target = target,
            content = content,
            backupBak = false,
            executable = executable
        )
    }
}
