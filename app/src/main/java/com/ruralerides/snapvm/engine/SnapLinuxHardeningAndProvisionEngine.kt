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
    const val WARM_BOOT_SCHEMA_VERSION = 3
    const val TIER_INSTALL_SCRIPT_GUEST_PATH = "/usr/local/bin/snap-tier-install.sh"
    const val QUICK_VIDEO_CODECS_INSTALL_GUEST_PATH = "/usr/local/bin/snap-install-video-codecs.sh"
    const val APT_PROOT_CONF_REL = "etc/apt/apt.conf.d/99snap-proot"
    const val POLICY_RC_D_REL = "usr/sbin/policy-rc.d"
    const val DPKG_NODOC_REL = "etc/dpkg/dpkg.cfg.d/99snap-nodoc"
    const val DPKG_PROOT_CONF_REL = "etc/dpkg/dpkg.cfg.d/99snap-proot"

    val PROOT_HOSTILE_POSTINST_SCRIPTS: List<String> = listOf(
        "udisks2.postinst",
        "udev.postinst",
        "systemd.postinst",
        "initramfs-tools.postinst",
        "initramfs-tools-core.postinst",
        "man-db.postinst",
        "fuse.postinst",
        "fuse3.postinst",
        "avahi-daemon.postinst",
        "rtkit.postinst",
        "plymouth.postinst",
        "plymouth-label.postinst",
        "polkitd.postinst",
        "upower.postinst",
        "bluez.postinst",
        "modemmanager.postinst",
        "ModemManager.postinst",
        "accountsservice.postinst",
        "cups-daemon.postinst",
        "gdm3.postinst",
        "sddm.postinst",
        "lightdm.postinst"
    )

    const val DEBIAN_PRIMARY_MIRROR = "http://deb.debian.org/debian"
    val DEBIAN_FALLBACK_MIRRORS: List<String> = listOf(
        "http://ftp.us.debian.org/debian"
    )
    const val UBUNTU_ARM64_PORTS_MIRROR = "http://ports.ubuntu.com/ubuntu-ports"
    val ARCH_ARM_OFFICIAL_MIRRORS: List<String> = listOf(
        "http://ca.us.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://fl.us.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://mi.us.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://va.us.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://de.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://de3.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://dk.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://fr.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://tw.mirror.archlinuxarm.org/\$arch/\$repo",
        "http://mirror.archlinuxarm.org/\$arch/\$repo"
    )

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

    const val ARCH_PROOT_IGNORE_PKGS: String =
        "linux-aarch64 linux-aarch64-headers linux-armv7 linux-armv7-headers linux-firmware mkinitcpio"

    data class ProotCapabilities(
        val supportsLink2Symlink: Boolean = true,
        val supportsKillOnExit: Boolean = true,
        val supportsSysvIpc: Boolean = false,
        val supportsShortL: Boolean = false,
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

    data class HealthAuditCheckItem(
        val id: String,
        val label: String,
        val passed: Boolean,
        val detail: String,
        val category: String
    )

    data class ContainerHealthAuditReport(
        val containerTitle: String,
        val distroId: String,
        val desktopProfileId: String,
        val checks: List<HealthAuditCheckItem>,
        val unconfiguredDpkgPackages: List<String>,
        val missingDeBinaries: List<String>,
        val checkedAtMs: Long = System.currentTimeMillis()
    ) {
        val passCount: Int get() = checks.count { it.passed }
        val failCount: Int get() = checks.count { !it.passed }
        val allPassed: Boolean get() = failCount == 0 && unconfiguredDpkgPackages.isEmpty()

        fun formatShareableReport(): String = buildString {
            appendLine("=== SnapVM Studio On-Phone Health Audit ===")
            appendLine("Container: $containerTitle ($distroId • $desktopProfileId)")
            appendLine("Summary: PASS=$passCount FAIL=$failCount")
            if (unconfiguredDpkgPackages.isNotEmpty()) {
                appendLine("Unconfigured dpkg packages: ${unconfiguredDpkgPackages.joinToString(", ")}")
            }
            if (missingDeBinaries.isNotEmpty()) {
                appendLine("Missing DE binaries: ${missingDeBinaries.joinToString(", ")}")
            }
            appendLine("------------------------------------------------------------")
            checks.forEach { item ->
                val tag = if (item.passed) "PASS" else "FAIL"
                appendLine("[$tag] ${item.category} / ${item.label}: ${item.detail}")
            }
        }
    }

    data class OrphanContainerEntry(
        val dirName: String,
        val directory: File,
        val reason: String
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
            description = "VLC, MPV, GIMP, Inkscape, Krita, Audacity, ffmpeg & HandBrake.",
            approxSizeLabel = "~580 MB",
            aptPackages = listOf("vlc", "mpv", "gimp", "inkscape", "krita", "audacity", "ffmpeg", "handbrake"),
            apkPackages = listOf("vlc", "mpv", "gimp", "inkscape", "audacity", "ffmpeg"),
            pacmanPackages = listOf("vlc", "mpv", "gimp", "inkscape", "krita", "audacity", "ffmpeg", "handbrake"),
            dnfPackages = listOf("vlc", "mpv", "gimp", "inkscape", "krita", "audacity", "ffmpeg")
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
     * Auto-probes the ARM64 `proot` binary once and caches whether `--link2symlink`,
     * `--kill-on-exit`, `--sysvipc`, and `-L` (Termux `proot-distro` flags) are supported.
     * Sets `LD_LIBRARY_PATH` to the binary's parent dir so bundled `libtalloc.so.2` resolves cleanly.
     */
    fun probeProotCapabilities(prootBinary: File): ProotCapabilities {
        val key = "${prootBinary.absolutePath}:${prootBinary.length()}"
        prootCapCache[key]?.let { return it }

        val probed = runCatching {
            if (!prootBinary.isFile || !prootBinary.canExecute()) {
                return@runCatching ProotCapabilities(
                    supportsLink2Symlink = true,
                    supportsKillOnExit = true,
                    supportsSysvIpc = false,
                    supportsShortL = false,
                    probedBinaryPath = prootBinary.absolutePath
                )
            }
            val pb = ProcessBuilder(prootBinary.absolutePath, "--help")
            prootBinary.parentFile?.takeIf { it.isDirectory }?.let { binDir ->
                pb.environment()["LD_LIBRARY_PATH"] = binDir.absolutePath
            }
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor(3, TimeUnit.SECONDS)
            if (proc.isAlive) proc.destroyForcibly()
            if (out.isBlank()) {
                ProotCapabilities(
                    supportsLink2Symlink = true,
                    supportsKillOnExit = true,
                    supportsSysvIpc = false,
                    supportsShortL = false,
                    probedBinaryPath = prootBinary.absolutePath
                )
            } else {
                val hasShortL = Regex("(?m)^\\s*-L(\\s|,|$)").containsMatchIn(out) ||
                    out.contains(" -L,") ||
                    out.contains("--link-check")
                ProotCapabilities(
                    supportsLink2Symlink = out.contains("--link2symlink") || out.contains("link2symlink"),
                    supportsKillOnExit = out.contains("--kill-on-exit") || out.contains("kill-on-exit"),
                    supportsSysvIpc = out.contains("--sysvipc") || out.contains("sysvipc"),
                    supportsShortL = hasShortL,
                    probedBinaryPath = prootBinary.absolutePath
                )
            }
        }.getOrDefault(
            ProotCapabilities(
                supportsLink2Symlink = true,
                supportsKillOnExit = true,
                supportsSysvIpc = false,
                supportsShortL = false,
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

        val osReleaseCodename = Regex("""(?:version_codename|ubuntu_codename)\s*=\s*["']?([a-z0-9_-]+)""")
            .find(osRelease)?.groupValues?.getOrNull(1)?.trim().orEmpty()

        val isUbuntu = osRelease.contains("id=ubuntu") || (!osRelease.contains("id=debian") && !osRelease.contains("id=kali") && lowId.contains("ubuntu"))
        val isKali = osRelease.contains("id=kali") || (!osRelease.contains("id=ubuntu") && !osRelease.contains("id=debian") && lowId.contains("kali"))

        return when {
            isUbuntu -> {
                val codename = when {
                    osReleaseCodename in setOf("resolute", "noble", "jammy", "plucky", "oracular") -> osReleaseCodename
                    osRelease.contains("resolute") -> "resolute"
                    osRelease.contains("noble") -> "noble"
                    osRelease.contains("jammy") -> "jammy"
                    lowId.contains("26_04") -> "resolute"
                    lowId.contains("22_04") -> "jammy"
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
                    osReleaseCodename in setOf("bookworm", "trixie", "forky", "bullseye", "sid") -> osReleaseCodename
                    osRelease.contains("bookworm") -> "bookworm"
                    osRelease.contains("trixie") -> "trixie"
                    osRelease.contains("forky") -> "forky"
                    lowId.contains("bookworm") || lowId.contains("debian_12") -> "bookworm"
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
        listOf("tmp", "tmp/.X11-unix", "tmp/.ICE-unix", "var/tmp", "dev/shm").forEach { rel ->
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
        listOf(
            "root/.config/glib-2.0/settings",
            "root/.config/gtk-3.0",
            "root/.cache/mesa_shader_cache",
            "root/.cache/fontconfig",
            "root/.local/share/applications",
            "root/.local/share/dbus-1/services",
            "root/Desktop",
            "root/Documents",
            "root/Downloads",
            "root/Music",
            "root/Pictures",
            "root/Videos",
            "root/SnapShared",
            "usr/share/fonts",
            "usr/share/icons"
        ).forEach { relDir ->
            val dir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "$relDir/.keep").parentFile
                ?: File(distroRoot, relDir)
            dir.mkdirs()
            runCatching { Os.chmod(dir.absolutePath, 0x1ED /* 0755 */) }
                .onFailure {
                    dir.setReadable(true, false)
                    dir.setWritable(true, true)
                    dir.setExecutable(true, false)
                }
        }

        // 1a. Pre-create /run/dbus, /var/run/dbus (when not symlinked), /run/user/0 (0700),
        // and PRoot-safe /usr/local/bin/ischroot & systemd-detect-virt shims (debian-noroot / proot-distro)
        val runDbusDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "run/dbus/.keep").parentFile
            ?: File(distroRoot, "run/dbus")
        runDbusDir.mkdirs()
        runCatching { Os.chmod(runDbusDir.absolutePath, 0x1ED /* 0755 */) }
        val varRunFile = File(distroRoot, "var/run")
        if (!Files.isSymbolicLink(varRunFile.toPath())) {
            val varRunDbus = RootfsSafeIo.resolveInsideRootfs(distroRoot, "var/run/dbus/.keep").parentFile
                ?: File(distroRoot, "var/run/dbus")
            varRunDbus.mkdirs()
            runCatching { Os.chmod(varRunDbus.absolutePath, 0x1ED /* 0755 */) }
        }
        val runUserRoot = RootfsSafeIo.resolveInsideRootfs(distroRoot, "run/user/0/.keep").parentFile
            ?: File(distroRoot, "run/user/0")
        runUserRoot.mkdirs()
        runCatching { Os.chmod(runUserRoot.absolutePath, 0x1C0 /* 0700 */) }
            .onFailure {
                runUserRoot.setReadable(true, true)
                runUserRoot.setWritable(true, true)
                runUserRoot.setExecutable(true, true)
            }
        val localBinDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "usr/local/bin/.keep").parentFile
            ?: File(distroRoot, "usr/local/bin").apply { mkdirs() }
        localBinDir.mkdirs()
        writeUnixFile(File(localBinDir, "ischroot"), "#!/bin/sh\nexit 0\n", executable = true)
        writeUnixFile(File(localBinDir, "systemd-detect-virt"), "#!/bin/sh\necho container\nexit 0\n", executable = true)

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

        // 1d-bis. Guarantee /etc/environment, /etc/protocols, and /etc/services for curl/python/node/apt inside stripped tarballs
        val etcEnvFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/environment")
        if (!etcEnvFile.isFile) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "etc/environment",
                "PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"\nLANG=\"C.UTF-8\"\nLC_ALL=\"C.UTF-8\"\nNO_AT_BRIDGE=\"1\"\n"
            )
        }
        val protocolsFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/protocols")
        if (!protocolsFile.isFile) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "etc/protocols",
                "ip\t0\tIP\nicmp\t1\tICMP\ntcp\t6\tTCP\nudp\t17\tUDP\nipv6\t41\tIPv6\nipv6-icmp\t58\tIPv6-ICMP\n"
            )
        }
        val servicesFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/services")
        if (!servicesFile.isFile) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "etc/services",
                "ssh\t22/tcp\ndomain\t53/tcp\ndomain\t53/udp\nhttp\t80/tcp\nhttps\t443/tcp\nx11\t6000/tcp\npulse-native\t4713/tcp\n"
            )
        }

        // 1e. Guarantee baseline XDG user-dirs, GTK3/GTK2 snappy/touch defaults, and MIME defaults
        val userDirsFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/user-dirs.dirs")
        if (!userDirsFile.isFile) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.config/user-dirs.dirs",
                """
                XDG_DESKTOP_DIR="${'$'}HOME/Desktop"
                XDG_DOWNLOAD_DIR="${'$'}HOME/Downloads"
                XDG_TEMPLATES_DIR="${'$'}HOME/Documents"
                XDG_PUBLICSHARE_DIR="${'$'}HOME/SnapShared"
                XDG_DOCUMENTS_DIR="${'$'}HOME/Documents"
                XDG_MUSIC_DIR="${'$'}HOME/Music"
                XDG_PICTURES_DIR="${'$'}HOME/Pictures"
                XDG_VIDEOS_DIR="${'$'}HOME/Videos"
                """.trimIndent() + "\n"
            )
        }
        val userDirsLocale = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/user-dirs.locale")
        if (!userDirsLocale.isFile) {
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/user-dirs.locale", "en_US\n")
        }
        val gtk3Settings = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/gtk-3.0/settings.ini")
        if (!gtk3Settings.isFile) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.config/gtk-3.0/settings.ini",
                """
                [Settings]
                gtk-enable-animations=0
                gtk-overlay-scrolling=1
                gtk-double-click-time=450
                gtk-double-click-distance=16
                gtk-xft-antialias=1
                gtk-xft-hinting=1
                gtk-xft-hintstyle=hintslight
                gtk-xft-rgba=rgb
                """.trimIndent() + "\n"
            )
        }
        val gtk2Rc = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.gtkrc-2.0")
        if (!gtk2Rc.isFile) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.gtkrc-2.0",
                "gtk-enable-animations=0\ngtk-double-click-time=450\ngtk-double-click-distance=16\n"
            )
        }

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
            val sbinDir = File(distroRoot, "sbin")
            if (sbinDir.isDirectory && !Files.isSymbolicLink(sbinDir.toPath())) {
                writeUnixFile(File(sbinDir, "policy-rc.d"), buildPolicyRcDScript(), executable = true)
            }

            // Skip slow man-db & doc indexing AND force non-interactive conffile preservation even on direct dpkg calls
            val dpkgCfgDir = File(distroRoot, "etc/dpkg/dpkg.cfg.d").apply { mkdirs() }
            writeUnixFile(
                File(dpkgCfgDir, "99snap-nodoc"),
                "path-exclude=/usr/share/man/*\npath-exclude=/usr/share/doc/*/changelog*\n"
            )
            writeUnixFile(
                File(dpkgCfgDir, "99snap-proot"),
                "force-confdef\nforce-confold\n"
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
            File(distroRoot, ".l2s").mkdirs()

            // Clear stale offline dpkg/apt/shadow locks and dangling pre-fix l2s_* symlinks from interrupted runs
            listOf(
                "var/lib/dpkg/lock",
                "var/lib/dpkg/lock-frontend",
                "var/lib/apt/lists/lock",
                "var/cache/apt/archives/lock",
                "etc/group.lock",
                "etc/gshadow.lock",
                "etc/passwd.lock",
                "etc/shadow.lock",
                "etc/.pwd.lock"
            ).forEach { relLock ->
                val lockPath = File(distroRoot, relLock).toPath()
                if (Files.isSymbolicLink(lockPath) || Files.exists(lockPath)) {
                    runCatching { Files.deleteIfExists(lockPath) }
                }
            }
            listOf("usr/bin", "bin", "sbin", "usr/sbin", "usr/lib/klibc/bin").forEach { binRel ->
                val binDir = File(distroRoot, binRel)
                if (binDir.isDirectory && !Files.isSymbolicLink(binDir.toPath())) {
                    binDir.listFiles()?.forEach { entry ->
                        val p = entry.toPath()
                        if (Files.isSymbolicLink(p) && !Files.exists(p)) {
                            val target = runCatching { Files.readSymbolicLink(p).toString() }.getOrDefault("")
                            if (target.contains("proot_tmp/l2s_") || entry.name.endsWith(".dpkg-new") || entry.name.endsWith(".dpkg-tmp")) {
                                runCatching { Files.deleteIfExists(p) }
                            }
                        }
                    }
                }
            }
        }

        // 4b. Arch Linux Pacman 7+ PRoot hardening (DisableSandbox, CheckSpace, SigLevel, IgnorePkg)
        hardenPacmanConfig(distroRoot)

        // 4c. Fedora / DNF PRoot hardening (tsflags=nocaps, assumeyes=True, skip_if_unavailable=True)
        if (pkgManager == SnapLinuxContainerEngine.PackageManagerKind.DNF || File(distroRoot, "etc/dnf/dnf.conf").isFile) {
            hardenDnfConfig(distroRoot)
        }

        // 4d. Alpine host-side community repository enablement
        if (pkgManager == SnapLinuxContainerEngine.PackageManagerKind.APK || File(distroRoot, "etc/apk/repositories").isFile) {
            hardenApkRepositories(distroRoot)
        }

        // 5. Mask FUSE/systemd-dependent xdg-desktop-portal / xdg-document-portal services & autostart
        applyProotPortalSuppression(distroRoot)

        // 6. Write PRoot-safe PulseAudio client.conf (autospawn=no, enable-shm=no) so libpulse never loops
        WineAudioBridgeServer.writeGuestPulseClientConf(distroRoot)
    }

    /**
     * Hardens `/etc/pacman.conf` for PRoot:
     * - Enables Pacman 7+ Landlock `DisableSandbox`
     * - Comments out `CheckSpace` (avoids bogus `statvfs` failures on Android filesystems)
     * - Sets `SigLevel = Never` and `LocalFileSigLevel = Optional` so Android PRoot's
     *   unwritable/uninitialized GPG keyring (`/etc/pacman.d/gnupg`) never aborts package
     *   commits with `error: keyring is not writable` / `required key missing from keyring`
     * - Cleans stale `/var/lib/pacman/db.lck` and `/etc/pacman.d/gnupg/S.*` sockets and ensures
     *   writable permissions on `/etc/pacman.d/gnupg`.
     * Returns `true` if `/etc/pacman.conf`, mirrorlist, or keyring hygiene was updated.
     */
    fun hardenPacmanConfig(distroRoot: File): Boolean {
        val conf = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/pacman.conf")
        if (!conf.isFile || Files.isSymbolicLink(conf.toPath())) return false
        val raw = runCatching { conf.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        val lines = raw.replace("\r\n", "\n").split("\n").toMutableList()
        var changed = false
        var hasDisableSandbox = false
        var hasGlobalSigLevelNever = false
        var hasIgnorePkg = false
        var optionsIdx = -1
        var currentSection = ""
        val requiredIgnorePkgs = ARCH_PROOT_IGNORE_PKGS.split(' ').filter { it.isNotBlank() }
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                currentSection = trimmed.lowercase(Locale.ROOT)
                if (currentSection == "[options]") {
                    optionsIdx = i
                }
            } else if (trimmed.equals("DisableSandbox", ignoreCase = true)) {
                hasDisableSandbox = true
            } else if (trimmed.equals("#DisableSandbox", ignoreCase = true)) {
                lines[i] = "DisableSandbox"
                hasDisableSandbox = true
                changed = true
            } else if (trimmed.equals("CheckSpace", ignoreCase = true)) {
                lines[i] = "#CheckSpace"
                changed = true
            } else if (currentSection == "[options]" && trimmed.startsWith("IgnorePkg", ignoreCase = true) && trimmed.contains("=")) {
                val existingPkgs = trimmed.substringAfter("=").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                val merged = (existingPkgs + requiredIgnorePkgs).distinct()
                if (merged.size != existingPkgs.size) {
                    lines[i] = "IgnorePkg = ${merged.joinToString(" ")}"
                    changed = true
                }
                hasIgnorePkg = true
            } else if (trimmed.startsWith("SigLevel", ignoreCase = true) && trimmed.contains("=")) {
                val value = trimmed.substringAfter("=").trim()
                if (!value.equals("Never", ignoreCase = true)) {
                    lines[i] = "SigLevel = Never"
                    changed = true
                }
                if (currentSection == "[options]") {
                    hasGlobalSigLevelNever = true
                }
            } else if (trimmed.startsWith("LocalFileSigLevel", ignoreCase = true) && trimmed.contains("=")) {
                val value = trimmed.substringAfter("=").trim()
                if (!value.equals("Optional", ignoreCase = true) && !value.equals("Never", ignoreCase = true)) {
                    lines[i] = "LocalFileSigLevel = Optional"
                    changed = true
                }
            }
        }
        if (!hasDisableSandbox) {
            if (optionsIdx >= 0) {
                lines.add(optionsIdx + 1, "DisableSandbox")
            } else {
                lines.add(0, "[options]")
                lines.add(1, "DisableSandbox")
                optionsIdx = 0
            }
            changed = true
        }
        if (!hasGlobalSigLevelNever) {
            val insertAt = if (optionsIdx >= 0) optionsIdx + 1 else 1
            lines.add(insertAt.coerceAtMost(lines.size), "SigLevel = Never")
            changed = true
        }
        if (!hasIgnorePkg) {
            val insertAt = if (optionsIdx >= 0) optionsIdx + 1 else 1
            lines.add(insertAt.coerceAtMost(lines.size), "IgnorePkg = $ARCH_PROOT_IGNORE_PKGS")
            changed = true
        }
        if (changed) {
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/pacman.conf", lines.joinToString("\n").trimEnd() + "\n")
        }

        // Clean stale pacman lock & gnupg sockets/locks + ensure writable gnupg dir inside PRoot
        var hygieneChanged = false
        val dbLock = RootfsSafeIo.resolveInsideRootfs(distroRoot, "var/lib/pacman/db.lck")
        if (dbLock.exists() && runCatching { dbLock.delete() }.getOrDefault(false)) {
            hygieneChanged = true
        }
        val gnupgDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/pacman.d/gnupg/.keep").parentFile
        if (gnupgDir != null) {
            if (!gnupgDir.isDirectory) {
                gnupgDir.mkdirs()
                hygieneChanged = true
            }
            runCatching { Os.chmod(gnupgDir.absolutePath, 0x1C0 /* 0700 */) }
                .onFailure {
                    gnupgDir.setReadable(true, true)
                    gnupgDir.setWritable(true, true)
                    gnupgDir.setExecutable(true, true)
                }
            gnupgDir.listFiles()?.forEach { child ->
                if (child.name.startsWith("S.") || child.name.endsWith(".lock")) {
                    if (runCatching { child.delete() }.getOrDefault(false)) hygieneChanged = true
                } else if (child.isFile) {
                    runCatching { child.setWritable(true, true) }
                }
            }
        }

        val mirrorChanged = ensureArchArmMirrorlist(distroRoot)
        return changed || hygieneChanged || mirrorChanged
    }

    /**
     * Hardens `/etc/dnf/dnf.conf` for Android PRoot (`proot-distro` Fedora pattern):
     * enables `tsflags=nocaps` (so RPM scriptlets calling `setcap` never fail in unprivileged PRoot),
     * `assumeyes=True`, `skip_if_unavailable=True`, `fastestmirror=True`, and `max_parallel_downloads=5`.
     */
    fun hardenDnfConfig(distroRoot: File): Boolean {
        val conf = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/dnf/dnf.conf")
        val existing = if (conf.isFile && !Files.isSymbolicLink(conf.toPath())) {
            runCatching { conf.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            "[main]\ngpgcheck=True\ninstallonly_limit=3\nclean_requirements_on_remove=True\n"
        }
        val lines = existing.replace("\r\n", "\n").split("\n").toMutableList()
        if (lines.none { it.trim().equals("[main]", ignoreCase = true) }) {
            lines.add(0, "[main]")
        }
        val desired = linkedMapOf(
            "assumeyes" to "True",
            "skip_if_unavailable" to "True",
            "fastestmirror" to "True",
            "max_parallel_downloads" to "5",
            "tsflags" to "nocaps"
        )
        var changed = !conf.isFile
        val seenKeys = mutableSetOf<String>()
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) continue
            val k = trimmed.substringBefore("=").trim().lowercase(Locale.ROOT)
            val v = trimmed.substringAfter("=").trim()
            val targetVal = desired[k] ?: continue
            seenKeys += k
            if (k == "tsflags") {
                val flags = v.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
                if (flags.none { it.equals("nocaps", ignoreCase = true) }) {
                    lines[i] = "tsflags=${(flags + "nocaps").joinToString(",")}"
                    changed = true
                }
            } else if (!v.equals(targetVal, ignoreCase = true)) {
                lines[i] = "$k=$targetVal"
                changed = true
            }
        }
        val mainIdx = lines.indexOfFirst { it.trim().equals("[main]", ignoreCase = true) }.coerceAtLeast(0)
        var insertOffset = mainIdx + 1
        desired.forEach { (k, v) ->
            if (k !in seenKeys) {
                lines.add(insertOffset.coerceAtMost(lines.size), "$k=$v")
                insertOffset++
                changed = true
            }
        }
        if (changed) {
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/dnf/dnf.conf", lines.joinToString("\n").trimEnd() + "\n")
        }
        val staleLock = RootfsSafeIo.resolveInsideRootfs(distroRoot, "var/cache/dnf/metadata_lock.pid")
        val removedLock = staleLock.exists() && runCatching { staleLock.delete() }.getOrDefault(false)
        return changed || removedLock
    }

    /**
     * Enables the Alpine `community` repository in `/etc/apk/repositories` host-side so direct
     * `apk add` commands (SnapStore / SnapShell / Desktop Provisioner) resolve GUI & workstation packages.
     */
    fun hardenApkRepositories(distroRoot: File): Boolean {
        val repoFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/apk/repositories")
        if (!repoFile.isFile || Files.isSymbolicLink(repoFile.toPath())) return false
        val raw = runCatching { repoFile.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        val updated = raw.replace(Regex("(?m)^#(https?://[^\\s]+/community)\\b"), "$1")
        if (updated == raw) return false
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/apk/repositories", updated)
        return true
    }

    /**
     * Ensures `/etc/pacman.d/mirrorlist` inside an Arch Linux ARM rootfs contains multiple official
     * Arch Linux ARM mirrors so Pacman automatically fails over when `mirror.archlinuxarm.org`
     * redirects to a lagging/404 mirror.
     */
    fun ensureArchArmMirrorlist(distroRoot: File): Boolean {
        val ml = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/pacman.d/mirrorlist")
        if (!ml.parentFile!!.exists() && !ml.isFile) return false
        val existing = if (ml.isFile && !Files.isSymbolicLink(ml.toPath())) {
            runCatching { ml.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
        val activeServers = existing.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("Server") && it.contains("=") }
            .toList()
        if (activeServers.size >= 3) return false
        val content = buildString {
            append("# Official Arch Linux ARM Multi-Mirror List (SnapVM Studio — 404 failover)\n")
            ARCH_ARM_OFFICIAL_MIRRORS.forEach { url ->
                append("Server = $url\n")
            }
        }
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/pacman.d/mirrorlist", content)
        return true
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
     * Tier 1: Minimal, verified required core desktop packages + universal GUI glue for fast,
     * bulletproof first boot across every supported distro and desktop profile.
     */
    fun tier1CoreDesktopPackages(
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        pm: SnapLinuxContainerEngine.PackageManagerKind
    ): List<String> = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT -> {
            val universalGui = listOf(
                "dbus-x11", "shared-mime-info", "desktop-file-utils", "xdg-utils", "xkb-data", "x11-xkb-utils",
                "hicolor-icon-theme", "adwaita-icon-theme", "librsvg2-common", "libgdk-pixbuf2.0-bin",
                "fontconfig", "fonts-dejavu-core", "fonts-liberation", "ca-certificates",
                "x11-xserver-utils", "tigervnc-standalone-server", "procps", "psmisc", "xclip",
                "mesa-utils", "libgl1-mesa-dri", "libegl-mesa0", "libgles2", "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools"
            )
            val qtXcbGlue = listOf(
                "breeze-icon-theme", "libxcb-cursor0", "libxcb-icccm4", "libxcb-image0",
                "libxcb-keysyms1", "libxcb-render-util0", "libxcb-xinerama0", "libxcb-xkb1",
                "libxkbcommon-x11-0"
            )
            when (desktopProfile) {
                SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> (listOf(
                    "xfce4", "xfce4-goodies", "xfwm4", "xfce4-panel", "xfdesktop4", "xfce4-terminal",
                    "xfce4-settings", "xfce4-session", "exo-utils", "thunar", "mousepad", "ristretto", "galculator"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> (listOf(
                    "lxqt", "openbox", "qterminal", "pcmanfm-qt", "featherpad", "lximage-qt",
                    "lxqt-archiver", "pavucontrol-qt"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> (listOf(
                    "mate-desktop-environment", "mate-desktop-environment-extras", "mate-terminal",
                    "caja", "pluma", "engrampa", "atril", "eom", "mate-calc", "mate-system-monitor"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> (listOf(
                    "kde-standard", "kde-plasma-desktop", "plasma-workspace-x11", "kwin-x11",
                    "konsole", "dolphin", "kate", "ark", "okular", "gwenview", "kcalc", "systemsettings"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> (listOf(
                    "openbox", "obconf", "tint2", "i3", "i3status", "i3lock", "suckless-tools",
                    "rofi", "xfce4-terminal", "thunar", "mousepad", "ristretto"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf(
                    "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                    "python3", "unzip", "zip", "tar", "gzip", "xz-utils", "file", "less",
                    "openssh-client", "iproute2", "build-essential", "ca-certificates", "procps", "psmisc"
                )
            }
        }
        SnapLinuxContainerEngine.PackageManagerKind.APK -> {
            val universalGui = listOf(
                "dbus-x11", "shared-mime-info", "desktop-file-utils", "xdg-utils", "xkeyboard-config",
                "hicolor-icon-theme", "adwaita-icon-theme", "librsvg", "gdk-pixbuf",
                "fontconfig", "font-dejavu", "font-liberation", "ca-certificates",
                "xrdb", "xrandr", "tigervnc", "procps", "psmisc", "xclip", "bash",
                "mesa-demos", "mesa-dri-gallium", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno", "mesa-vulkan-swrast", "vulkan-tools"
            )
            val qtXcbGlue = listOf(
                "breeze-icons", "xcb-util-cursor", "xcb-util-image", "xcb-util-keysyms",
                "xcb-util-wm", "xcb-util-renderutil", "libxkbcommon-x11", "qt6-qtbase-x11"
            )
            when (desktopProfile) {
                SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> (listOf(
                    "xfce4", "xfwm4", "xfce4-panel", "xfdesktop", "xfce4-terminal", "xfce4-settings",
                    "thunar", "mousepad", "ristretto", "galculator"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> (listOf(
                    "lxqt-session", "lxqt-panel", "lxqt-runner", "lxqt-config", "lxqt-themes",
                    "openbox", "qterminal", "pcmanfm-qt", "featherpad", "lximage-qt"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> (listOf(
                    "mate-desktop-environment", "mate-terminal", "caja", "pluma",
                    "engrampa", "atril", "eom", "mate-calc", "mate-system-monitor"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> (listOf(
                    "plasma-desktop", "plasma-workspace", "kwin", "kwin-x11",
                    "konsole", "dolphin", "kate", "ark", "okular", "gwenview", "kcalc"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> (listOf(
                    "openbox", "obconf", "tint2", "i3wm", "i3status", "i3lock", "dmenu",
                    "rofi", "xfce4-terminal", "thunar", "mousepad", "ristretto"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf(
                    "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                    "python3", "unzip", "zip", "tar", "gzip", "xz", "file", "less",
                    "openssh", "iproute2", "build-base", "ca-certificates", "procps", "psmisc"
                )
            }
        }
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> {
            val universalGui = listOf(
                "dbus", "shared-mime-info", "desktop-file-utils", "xdg-utils", "xkeyboard-config",
                "hicolor-icon-theme", "adwaita-icon-theme", "librsvg", "gdk-pixbuf2",
                "fontconfig", "ttf-dejavu", "ttf-liberation", "ca-certificates",
                "xorg-xrdb", "xorg-xrandr", "tigervnc", "procps-ng", "psmisc", "xclip",
                "mesa", "mesa-utils", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno", "vulkan-swrast", "vulkan-tools"
            )
            val qtXcbGlue = listOf(
                "breeze-icons", "xcb-util-cursor", "xcb-util-wm", "xcb-util-image",
                "xcb-util-keysyms", "xcb-util-renderutil", "libxkbcommon-x11"
            )
            when (desktopProfile) {
                SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> (listOf(
                    "xfce4", "xfce4-goodies", "xfce4-session", "xfwm4", "xfce4-panel", "xfdesktop",
                    "xfce4-terminal", "thunar", "mousepad", "ristretto", "galculator"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> (listOf(
                    "lxqt", "lxqt-session", "lxqt-panel", "openbox", "qterminal", "pcmanfm-qt",
                    "featherpad", "lximage-qt", "pavucontrol-qt"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> (listOf(
                    "mate", "mate-extra", "mate-session-manager", "marco", "mate-panel",
                    "mate-terminal", "caja", "pluma", "engrampa", "atril", "eom"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> (listOf(
                    "plasma", "plasma-desktop", "plasma-workspace", "plasma-x11-session", "kwin-x11",
                    "konsole", "dolphin", "kate", "ark", "okular", "gwenview", "kcalc"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> (listOf(
                    "openbox", "obconf", "tint2", "i3-wm", "i3status", "i3lock", "dmenu",
                    "rofi", "xfce4-terminal", "thunar", "mousepad", "ristretto"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf(
                    "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                    "python", "unzip", "zip", "tar", "gzip", "xz", "file", "less",
                    "openssh", "iproute2", "base-devel", "ca-certificates", "procps-ng", "psmisc"
                )
            }
        }
        SnapLinuxContainerEngine.PackageManagerKind.DNF -> {
            val universalGui = listOf(
                "dbus-x11", "shared-mime-info", "desktop-file-utils", "xdg-utils", "xkeyboard-config",
                "hicolor-icon-theme", "adwaita-icon-theme", "librsvg2", "gdk-pixbuf2",
                "fontconfig", "dejavu-sans-fonts", "liberation-fonts", "ca-certificates",
                "xrdb", "xrandr", "tigervnc-server-minimal", "procps-ng", "psmisc", "xclip",
                "glx-utils", "mesa-dri-drivers", "mesa-libEGL", "mesa-libGLES", "vulkan-loader", "mesa-vulkan-drivers", "vulkan-tools"
            )
            val qtXcbGlue = listOf(
                "breeze-icon-theme", "xcb-util-cursor", "xcb-util-wm", "xcb-util-image",
                "xcb-util-keysyms", "xcb-util-renderutil", "libxkbcommon-x11"
            )
            when (desktopProfile) {
                SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> (listOf(
                    "@xfce-desktop-environment", "xfce4-session", "xfwm4", "xfce4-panel", "xfdesktop",
                    "xfce4-terminal", "thunar", "mousepad", "ristretto", "galculator"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> (listOf(
                    "@lxqt-desktop-environment", "lxqt-session", "lxqt-panel",
                    "openbox", "qterminal", "pcmanfm-qt", "featherpad"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> (listOf(
                    "@mate-desktop-environment", "mate-session-manager", "marco", "mate-panel",
                    "mate-terminal", "caja", "pluma", "engrampa", "atril"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> (listOf(
                    "@kde-desktop-environment", "plasma-desktop", "plasma-workspace-x11", "kwin-x11",
                    "konsole", "dolphin", "kate", "ark", "okular", "gwenview", "kcalc"
                ) + universalGui + qtXcbGlue).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> (listOf(
                    "openbox", "obconf", "tint2", "i3", "i3status", "i3lock", "dmenu",
                    "rofi", "xfce4-terminal", "thunar", "mousepad", "ristretto"
                ) + universalGui).distinct()
                SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf(
                    "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                    "python3", "unzip", "zip", "tar", "gzip", "xz", "file", "less",
                    "openssh-clients", "iproute", "gcc", "make", "ca-certificates", "procps-ng", "psmisc"
                )
            }
        }
    }

    /**
     * Tier 2: Full desktop plumbing, icons, codecs, archives, GPU, audio, and CLI workstation tools
     * (installed resiliently so one unavailable candidate on a release never blocks boot).
     */
    fun tier2OptionalPlumbingPackages(
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile? = null
    ): List<String> = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT -> listOf(
            "x11-xserver-utils", "x11-utils", "xkb-data", "xdg-utils", "xdg-user-dirs", "locales",
            "desktop-file-utils", "shared-mime-info",
            "fontconfig", "fonts-dejavu-core", "fonts-liberation", "fonts-noto-core", "fonts-noto-color-emoji",
            "hicolor-icon-theme", "adwaita-icon-theme",
            "breeze-icon-theme", "librsvg2-common", "libgdk-pixbuf2.0-bin", "procps", "psmisc",
            "gvfs", "gvfs-backends",
            "libxcb-cursor0", "libxcb-xinerama0", "libxcb-icccm4", "libxcb-image0",
            "libxcb-keysyms1", "libxcb-render-util0", "libxcb-xkb1", "libxkbcommon-x11-0",
            "tumbler", "ffmpegthumbnailer", "poppler-utils", "webp-pixbuf-loader",
            "gnome-keyring", "libsecret-1-0",
            "xfce4-notifyd", "libnotify-bin", "libayatana-appindicator3-1", "xfce4-clipman",
            "rofi", "conky-std", "flameshot", "mousepad", "galculator", "geany",
            "mesa-utils", "libgl1-mesa-dri", "libglx-mesa0", "libegl-mesa0", "libgles2", "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools", "pulseaudio-utils", "libasound2-plugins", "pavucontrol",
            "ffmpeg", "unzip", "zip", "p7zip-full", "xz-utils", "zstd", "bzip2", "rsync",
            "tar", "file", "less", "nano", "vim", "tmux", "openssh-client", "iproute2", "pciutils", "usbutils",
            "htop", "btop", "ncdu", "ripgrep", "jq", "fastfetch", "git", "curl", "wget",
            "python3", "zenity", "wmctrl", "xdotool", "sct"
        )
        SnapLinuxContainerEngine.PackageManagerKind.APK -> listOf(
            "xrdb", "xrandr", "xprop", "xkeyboard-config", "xdg-utils", "xdg-user-dirs",
            "desktop-file-utils", "shared-mime-info",
            "fontconfig", "font-dejavu", "font-liberation", "font-noto", "font-noto-emoji",
            "hicolor-icon-theme", "adwaita-icon-theme",
            "breeze-icons", "librsvg", "gdk-pixbuf", "procps", "psmisc", "gvfs", "tumbler", "ffmpegthumbnailer",
            "xcb-util-cursor", "xcb-util-image", "xcb-util-keysyms", "xcb-util-wm",
            "xcb-util-renderutil", "libxkbcommon-x11", "qt6-qtbase-x11",
            "poppler-utils", "xfce4-notifyd", "libnotify",
            "xfce4-clipman-plugin", "rofi", "conky", "mousepad", "galculator", "geany",
            "mesa-demos", "mesa-dri-gallium", "mesa-gl", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno", "mesa-vulkan-swrast", "vulkan-tools", "pulseaudio-utils", "alsa-plugins-pulse", "pavucontrol",
            "ffmpeg", "unzip", "zip", "7zip", "xz", "zstd", "bzip2", "rsync",
            "tar", "file", "less", "nano", "vim", "tmux", "openssh", "iproute2", "pciutils", "usbutils",
            "htop", "btop", "ncdu", "ripgrep", "jq", "fastfetch", "git", "curl", "wget",
            "python3", "zenity", "wmctrl", "xdotool"
        )
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> listOf(
            "xorg-xrdb", "xorg-xrandr", "xorg-xprop", "xkeyboard-config", "xdg-utils", "xdg-user-dirs",
            "desktop-file-utils", "shared-mime-info",
            "fontconfig", "ttf-dejavu", "ttf-liberation", "noto-fonts", "noto-fonts-emoji",
            "hicolor-icon-theme", "adwaita-icon-theme",
            "breeze-icons", "librsvg", "gdk-pixbuf2", "procps-ng", "psmisc", "gvfs", "tumbler",
            "xcb-util-cursor", "xcb-util-wm", "xcb-util-image", "xcb-util-keysyms", "xcb-util-renderutil",
            "libxkbcommon-x11",
            "ffmpegthumbnailer", "poppler", "gnome-keyring",
            "xfce4-notifyd", "libnotify", "xfce4-clipman-plugin", "rofi", "conky",
            "flameshot", "mousepad", "galculator", "geany", "mesa", "mesa-utils", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno", "vulkan-swrast", "vulkan-tools",
            "libpulse", "alsa-plugins", "pavucontrol", "ffmpeg", "unzip", "zip", "7zip", "xz", "zstd", "bzip2", "rsync",
            "tar", "file", "less", "nano", "vim", "tmux", "openssh", "iproute2", "pciutils", "usbutils",
            "htop", "btop", "ncdu", "ripgrep", "jq", "fastfetch", "git", "curl", "wget", "python", "zenity", "wmctrl", "xdotool"
        )
        SnapLinuxContainerEngine.PackageManagerKind.DNF -> listOf(
            "xrandr", "xrdb", "xprop", "xkeyboard-config", "xdg-utils", "xdg-user-dirs",
            "desktop-file-utils", "shared-mime-info",
            "fontconfig", "dejavu-sans-fonts", "liberation-fonts", "google-noto-sans-fonts", "google-noto-emoji-color-fonts",
            "hicolor-icon-theme", "adwaita-icon-theme",
            "breeze-icon-theme", "librsvg2", "gdk-pixbuf2", "procps-ng", "psmisc", "gvfs", "tumbler",
            "xcb-util-cursor", "xcb-util-wm", "xcb-util-image", "xcb-util-keysyms", "xcb-util-renderutil",
            "libxkbcommon-x11",
            "poppler-utils", "gnome-keyring", "xfce4-notifyd",
            "libnotify", "rofi", "conky", "flameshot", "mousepad", "galculator", "geany",
            "glx-utils", "mesa-dri-drivers", "mesa-libGL", "mesa-libEGL", "mesa-libGLES", "vulkan-loader", "mesa-vulkan-drivers", "vulkan-tools", "pulseaudio-utils", "alsa-plugins-pulseaudio", "pavucontrol",
            "ffmpeg", "unzip", "zip", "p7zip", "xz", "zstd", "bzip2", "rsync",
            "tar", "file", "less", "nano", "vim", "tmux", "openssh-clients", "iproute", "pciutils", "usbutils",
            "htop", "btop", "ncdu", "ripgrep", "jq", "fastfetch", "git", "curl", "wget", "python3", "zenity", "wmctrl", "xdotool"
        )
    }

    const val QUICK_XORG_VNC_INSTALL_GUEST_PATH = "/usr/local/bin/snap-install-xorg-vnc.sh"

    /**
     * Checks whether the guest rootfs already contains a real upstream X.Org VNC server binary
     * (`Xtigervnc` or `Xvnc`).
     */
    fun hasNativeXorgVncBinary(distroRoot: File): Boolean =
        SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "Xtigervnc") ||
            SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "Xvnc")

    /**
     * Returns the official distro package name providing upstream X.Org `Xtigervnc`/`Xvnc`.
     */
    fun nativeXorgVncPackageName(pm: SnapLinuxContainerEngine.PackageManagerKind): String = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT -> "tigervnc-standalone-server"
        SnapLinuxContainerEngine.PackageManagerKind.APK -> "tigervnc"
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> "tigervnc"
        SnapLinuxContainerEngine.PackageManagerKind.DNF -> "tigervnc-server-minimal"
    }

    /**
     * Lightweight 1-package installer script used to upgrade already-provisioned Warm Boot
     * containers to the real upstream C X.Org (`Xtigervnc`/`Xvnc`) server without re-running full DE setup.
     */
    fun generateQuickXorgVncInstallScript(pm: SnapLinuxContainerEngine.PackageManagerKind): String = buildString {
        append("#!/bin/sh\n")
        append("# SnapVM Studio — Lightweight Native X.Org (Xtigervnc/Xvnc) Server Provisioner\n")
        append("set +e\n")
        append("export PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"\n")
        append("if command -v Xtigervnc >/dev/null 2>&1 || command -v Xvnc >/dev/null 2>&1; then\n")
        append("    echo \"[XORG-NATIVE] Xtigervnc/Xvnc already installed.\"\n")
        append("    exit 0\n")
        append("fi\n")
        append("echo \"[SNAP-STAGE:3] Installing Native X.Org Server (${nativeXorgVncPackageName(pm)})...\"\n")
        when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> {
                append("export DEBIAN_FRONTEND=noninteractive\n")
                append("export DEBCONF_NONINTERACTIVE_SEEN=true\n")
                append("export APT_LISTCHANGES_FRONTEND=none\n")
                append("mkdir -p /var/cache/apt/archives/partial /tmp /var/tmp /usr/sbin /etc/dpkg/dpkg.cfg.d 2>/dev/null || true\n")
                append("printf '#!/bin/sh\\nexit 101\\n' > /usr/sbin/policy-rc.d && chmod 0755 /usr/sbin/policy-rc.d 2>/dev/null || true\n")
                append("dpkg --configure -a --force-confdef --force-confold </dev/null >/dev/null 2>&1 || true\n")
                append("apt-get update -o Acquire::Retries=2 </dev/null || true\n")
                append("apt-get install -y --no-install-recommends -o Acquire::Retries=3 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold tigervnc-standalone-server x11-xserver-utils </dev/null\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.APK -> {
                append("apk update || true\n")
                append("apk add --no-cache tigervnc xrdb xrandr\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> {
                append("pacman -Sy --noconfirm --needed tigervnc xorg-xrdb xorg-xrandr\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.DNF -> {
                append("dnf install -y --setopt=install_weak_deps=False tigervnc-server-minimal xrdb xrandr\n")
            }
        }
        append("if command -v Xtigervnc >/dev/null 2>&1 || command -v Xvnc >/dev/null 2>&1; then\n")
        append("    echo \"[XORG-NATIVE] Upstream X.Org server ready: \$(command -v Xtigervnc || command -v Xvnc)\"\n")
        append("    exit 0\n")
        append("fi\n")
        append("echo \"[XORG-NATIVE WARN] Native X.Org package unavailable — will fall back to Embedded SNAPVM-X11.\"\n")
        append("exit 1\n")
    }

    fun writeQuickXorgVncInstallScript(
        distroRoot: File,
        pm: SnapLinuxContainerEngine.PackageManagerKind
    ): File = RootfsSafeIo.safeWriteRootfsText(
        rootfsDir = distroRoot,
        relativePath = QUICK_XORG_VNC_INSTALL_GUEST_PATH.trimStart('/'),
        content = generateQuickXorgVncInstallScript(pm),
        executable = true
    )

    /**
     * Checks whether the Linux container rootfs already has both FFmpeg (`libavcodec` for Firefox
     * H.264/AAC/VP9/AV1 HTML5 playback) and `mpv` (dedicated desktop video player).
     */
    fun hasVideoCodecStack(distroRoot: File): Boolean =
        SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "ffmpeg") &&
            SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "mpv")

    /**
     * Generates a lightweight, idempotent local video codec & player installer (`ffmpeg`, `mpv`,
     * and GStreamer/libavcodec extras) for already-provisioned Warm Boot containers.
     * Streaming web/YouTube video links use Android's hardware-accelerated sandboxed WebView offload.
     */
    fun generateQuickVideoCodecsInstallScript(pm: SnapLinuxContainerEngine.PackageManagerKind): String = buildString {
        append("#!/bin/sh\n")
        append("# SnapVM Studio — Browser & Desktop Video Codecs (FFmpeg + MPV + GStreamer)\n")
        append("set +e\n")
        append("export PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"\n")
        append("echo \"[SNAP-VIDEO] Checking Linux video codec stack (ffmpeg + mpv)...\"\n")
        when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> {
                append("export DEBIAN_FRONTEND=noninteractive\n")
                append("export DEBCONF_NONINTERACTIVE_SEEN=true\n")
                append("export APT_LISTCHANGES_FRONTEND=none\n")
                append("mkdir -p /var/cache/apt/archives/partial /tmp /var/tmp /usr/sbin 2>/dev/null || true\n")
                append("printf '#!/bin/sh\\nexit 101\\n' > /usr/sbin/policy-rc.d && chmod 0755 /usr/sbin/policy-rc.d 2>/dev/null || true\n")
                append("dpkg --configure -a --force-confdef --force-confold </dev/null >/dev/null 2>&1 || true\n")
                append("apt-get update -o Acquire::Retries=2 </dev/null || true\n")
                append("apt-get install -y --no-install-recommends -o Acquire::Retries=3 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold ffmpeg mpv libpulse0 </dev/null\n")
                append("for _opt in libavcodec-extra gstreamer1.0-libav gstreamer1.0-plugins-good; do\n")
                append("    apt-get install -y --no-install-recommends -o Acquire::Retries=2 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold \"\$_opt\" </dev/null >/dev/null 2>&1 || true\n")
                append("done\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.APK -> {
                append("apk update || true\n")
                append("apk add --no-cache ffmpeg mpv pulseaudio-libs || apk add --no-cache ffmpeg mpv\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> {
                append("pacman -Sy --noconfirm --needed ffmpeg mpv libpulse\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.DNF -> {
                append("dnf install -y --setopt=install_weak_deps=False ffmpeg-free mpv pulseaudio-libs || dnf install -y mpv\n")
            }
        }
        append("if command -v ffmpeg >/dev/null 2>&1 && command -v mpv >/dev/null 2>&1; then\n")
        append("    echo \"[SNAP-VIDEO] Video codecs ready: ffmpeg=\$(command -v ffmpeg) mpv=\$(command -v mpv)\"\n")
        append("    exit 0\n")
        append("fi\n")
        append("echo \"[SNAP-VIDEO WARN] Partial video codec install (check network/repo access).\"\n")
        append("exit 1\n")
    }

    fun writeQuickVideoCodecsInstallScript(
        distroRoot: File,
        pm: SnapLinuxContainerEngine.PackageManagerKind
    ): File = RootfsSafeIo.safeWriteRootfsText(
        rootfsDir = distroRoot,
        relativePath = QUICK_VIDEO_CODECS_INSTALL_GUEST_PATH.trimStart('/'),
        content = generateQuickVideoCodecsInstallScript(pm),
        executable = true
    )

    /**
     * POSIX `/bin/sh` snippet running all mandatory desktop cache rebuilds after package installation.
     */
    fun buildPostInstallCacheRebuildSnippet(): String = buildString {
        append("if command -v update-mime-database >/dev/null 2>&1; then update-mime-database /usr/share/mime >/dev/null 2>&1 || true; fi\n")
        append("if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database /usr/share/applications >/dev/null 2>&1 || true; fi\n")
        append("if command -v fc-cache >/dev/null 2>&1; then fc-cache -f >/dev/null 2>&1 || true; fi\n")
        append("if command -v gdk-pixbuf-query-loaders >/dev/null 2>&1; then gdk-pixbuf-query-loaders --update-cache >/dev/null 2>&1 || true; fi\n")
        append("for _pbl in /usr/lib/*/gdk-pixbuf-2.0/gdk-pixbuf-query-loaders; do\n")
        append("    if [ -x \"\$_pbl\" ]; then \"\$_pbl\" --update-cache >/dev/null 2>&1 || true; fi\n")
        append("done\n")
        append("if command -v gtk-update-icon-cache >/dev/null 2>&1; then\n")
        append("    for _theme_dir in /usr/share/icons/hicolor /usr/share/icons/Adwaita /usr/share/icons/breeze /usr/share/icons/SnapOS-Icons; do\n")
        append("        if [ -d \"\$_theme_dir\" ]; then gtk-update-icon-cache -f -t \"\$_theme_dir\" >/dev/null 2>&1 || true; fi\n")
        append("    done\n")
        append("fi\n")
    }

    /**
     * Android 14–17 `/proc` SELinux fallback (`proot-distro` + `debian-noroot` pattern):
     * probes which host `/proc` pseudo-files are readable and generates clean synthetic replacements
     * in `<containerDir>/fake_proc/` for any unreadable one so `htop`, `btop`, `ps`, `free`,
     * `libcap`, `dbus`, `Node/V8`, and XFCE monitors never crash with `Permission denied`.
     */
    fun prepareFakeProcBindings(containerDir: File): Map<String, File> {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val synthetic = linkedMapOf(
            "/proc/stat" to ("stat" to buildString {
                append("cpu  12000 0 8000 980000 100 0 0 0 0 0\n")
                for (i in 0 until cores) append("cpu$i 1500 0 1000 122500 12 0 0 0 0 0\n")
                append("intr 0\nctxt 50000\nbtime 1700000000\nprocesses 1000\nprocs_running 1\nprocs_blocked 0\n")
            }),
            "/proc/uptime" to ("uptime" to "3600.00 14400.00\n"),
            "/proc/loadavg" to ("loadavg" to "0.25 0.20 0.15 1/128 1234\n"),
            "/proc/vmstat" to ("vmstat" to "nr_free_pages 524288\nnr_active_anon 131072\nnr_inactive_anon 65536\npgpgin 1024\npgpgout 512\n"),
            "/proc/version" to ("version" to "Linux version 6.1.0-snapvm-arm64 (snapvm@android) #1 SMP PREEMPT\n"),
            "/proc/sys/kernel/cap_last_cap" to ("cap_last_cap" to "40\n"),
            "/proc/sys/vm/max_map_count" to ("max_map_count" to "262144\n")
        )
        val fakeDir = File(containerDir, "fake_proc")
        val binds = linkedMapOf<String, File>()
        synthetic.forEach { (guestProcPath, pair) ->
            val (localName, body) = pair
            val hostFile = File(guestProcPath)
            val readable = runCatching { hostFile.isFile && hostFile.canRead() && hostFile.bufferedReader().use { it.readLine() != null } }.getOrDefault(false)
            if (!readable) {
                fakeDir.mkdirs()
                val out = File(fakeDir, localName)
                writeUnixFile(out, body)
                binds[guestProcPath] = out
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
            tier2OptionalPlumbingPackages(pm, desktopProfile)
        } else {
            emptyList()
        }

        val script = when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> buildString {
                append("#!/bin/sh\n")
                append("# SnapVM Studio — Bulletproof 3-Tier Resilient APT Desktop Provisioner\n")
                append("set +e\n")
                append("export DEBIAN_FRONTEND=noninteractive\n")
                append("export DEBCONF_NONINTERACTIVE_SEEN=true\n")
                append("export APT_LISTCHANGES_FRONTEND=none\n")
                append("export NEEDRESTART_MODE=a\n")
                append("export UCF_FORCE_CONFFOLD=1\n")
                append("export PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"\n\n")

                append("echo \"[SNAP-STAGE:1] Preparing APT, DNS & self-healing locks...\"\n")
                append("mkdir -p /.l2s /var/cache/apt/archives/partial /tmp /var/tmp /dev/shm /usr/sbin /etc/dpkg/dpkg.cfg.d /root/.config/glib-2.0/settings\n")
                append("chmod 1777 /tmp /var/tmp /dev/shm 2>/dev/null || true\n")
                append("chmod 0755 /root/.config/glib-2.0/settings 2>/dev/null || true\n")
                append("printf '#!/bin/sh\\nexit 101\\n' > /usr/sbin/policy-rc.d && chmod 0755 /usr/sbin/policy-rc.d 2>/dev/null || true\n")
                append("printf 'force-confdef\\nforce-confold\\n' > /etc/dpkg/dpkg.cfg.d/99snap-proot 2>/dev/null || true\n\n")

                append("APT_UPDATE_OK=0\n")
                append("DPKG_OPTS=\"--force-confdef --force-confold\"\n")
                append("APT_OPTS=\"-y -o Acquire::Retries=3 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold\"\n\n")

                append("snap_recover_dpkg() {\n")
                append("    rm -f /etc/group.lock /etc/gshadow.lock /etc/passwd.lock /etc/shadow.lock /etc/.pwd.lock 2>/dev/null || true\n")
                append("    _dpkg_out=\"\$(dpkg --configure -a \$DPKG_OPTS </dev/null 2>&1)\"\n")
                append("    _dpkg_rc=\$?\n")
                append("    if [ -n \"\$_dpkg_out\" ]; then printf '%s\\n' \"\$_dpkg_out\"; fi\n")
                append("    if [ \"\$_dpkg_rc\" -eq 0 ] && [ -z \"\$(dpkg --audit 2>/dev/null)\" ]; then return 0; fi\n")
                append("    if printf '%s' \"\$_dpkg_out\" | grep -qE \"#padding|newline in field name|parsing file '/var/lib/dpkg/updates/|failed to remove my own update file\"; then\n")
                append("        echo \"[SnapLinux WARN] Purging corrupted /var/lib/dpkg/updates/* journal files (PRoot #padding recovery)...\"\n")
                append("        rm -f /var/lib/dpkg/updates/* 2>/dev/null || true\n")
                append("        mkdir -p /var/lib/dpkg/updates 2>/dev/null || true\n")
                append("        if dpkg --configure -a \$DPKG_OPTS </dev/null 2>&1 && [ -z \"\$(dpkg --audit 2>/dev/null)\" ]; then return 0; fi\n")
                append("    fi\n")
                append("    for _s in ${PROOT_HOSTILE_POSTINST_SCRIPTS.joinToString(" ")}; do\n")
                append("        _base=\"\${_s%.postinst}\"\n")
                append("        for _p in \"/var/lib/dpkg/info/\$_s\" /var/lib/dpkg/info/\"\$_base\":*.postinst; do\n")
                append("            if [ -f \"\$_p\" ]; then\n")
                append("                echo \"[SnapLinux WARN] Neutralizing PRoot-hostile maintainer script: \$_p\"\n")
                append("                printf '#!/bin/sh\\nexit 0\\n' > \"\$_p\" && chmod 0755 \"\$_p\" 2>/dev/null || true\n")
                append("            fi\n")
                append("        done\n")
                append("    done\n")
                append("    _attempt=1\n")
                append("    while [ \"\$_attempt\" -le 3 ]; do\n")
                append("        rm -f /etc/group.lock /etc/gshadow.lock /etc/passwd.lock /etc/shadow.lock /etc/.pwd.lock 2>/dev/null || true\n")
                append("        _retry_out=\"\$(dpkg --configure -a \$DPKG_OPTS </dev/null 2>&1)\"\n")
                append("        _retry_rc=\$?\n")
                append("        if [ -n \"\$_retry_out\" ]; then printf '%s\\n' \"\$_retry_out\"; fi\n")
                append("        if [ \"\$_retry_rc\" -ne 0 ] && printf '%s' \"\$_retry_out\" | grep -qE \"#padding|newline in field name|parsing file '/var/lib/dpkg/updates/|failed to remove my own update file\"; then\n")
                append("            rm -f /var/lib/dpkg/updates/* 2>/dev/null || true\n")
                append("            mkdir -p /var/lib/dpkg/updates 2>/dev/null || true\n")
                append("            dpkg --configure -a \$DPKG_OPTS </dev/null 2>&1 || true\n")
                append("        fi\n")
                append("        _reinst_pkgs=\"\$(dpkg-query -W -f='\${Package} \${db:Status-Status}\\n' 2>/dev/null | awk '\$2==\"half-installed\" {print \$1}' | tr '\\n' ' ')\"\n")
                append("        if [ -n \"\$_reinst_pkgs\" ] && [ \"\${APT_UPDATE_OK:-0}\" = \"1\" ]; then\n")
                append("            echo \"[SnapLinux WARN] Reinstalling half-installed packages: \$_reinst_pkgs\"\n")
                append("            apt-get install \$APT_OPTS --reinstall \$_reinst_pkgs </dev/null 2>&1 || true\n")
                append("        fi\n")
                append("        if [ \"\$_retry_rc\" -ne 0 ] || [ -n \"\$(dpkg --audit 2>/dev/null)\" ]; then\n")
                append("            apt-get install -f \$APT_OPTS </dev/null 2>&1 || true\n")
                append("        fi\n")
                append("        if dpkg --configure -a \$DPKG_OPTS </dev/null 2>&1 && [ -z \"\$(dpkg --audit 2>/dev/null)\" ]; then\n")
                append("            return 0\n")
                append("        fi\n")
                append("        sleep \"\$_attempt\"\n")
                append("        _attempt=\$((_attempt + 1))\n")
                append("    done\n")
                append("    return 1\n")
                append("}\n\n")

                append("# Safely clear stale dpkg/apt locks ONLY when no active apt/dpkg process is running\n")
                append("if ! pgrep -x apt-get >/dev/null 2>&1 && ! pgrep -x dpkg >/dev/null 2>&1 && ! pgrep -x apt >/dev/null 2>&1; then\n")
                append("    rm -f /var/lib/dpkg/lock /var/lib/dpkg/lock-frontend /var/lib/apt/lists/lock /var/cache/apt/archives/lock\n")
                append("fi\n")
                append("snap_recover_dpkg || true\n\n")

                append("# Update APT indices with automatic mirror fallback for Debian\n")
                append("if apt-get update </dev/null 2>&1; then\n")
                append("    APT_UPDATE_OK=1\n")
                append("else\n")
                val isDebian = !distroId.lowercase(Locale.ROOT).contains("ubuntu") &&
                    !distroId.lowercase(Locale.ROOT).contains("kali")
                if (isDebian) {
                    val lowDistro = distroId.lowercase(Locale.ROOT)
                    val debianSuite = if (lowDistro.contains("12") || lowDistro.contains("bookworm")) "bookworm" else "trixie"
                    append("    _deb_suite=\"$debianSuite\"\n")
                    append("    if [ -r /etc/os-release ]; then\n")
                    append("        _vc=\$(sed -n 's/^VERSION_CODENAME=//p' /etc/os-release 2>/dev/null | head -n1 | tr -cd 'a-z0-9_-')\n")
                    append("        [ -n \"\$_vc\" ] && _deb_suite=\"\$_vc\"\n")
                    append("    fi\n")
                    append("    echo \"[SnapLinux WARN] Primary Debian mirror failed; probing fallback mirrors (\$_deb_suite)...\"\n")
                    for (mirror in DEBIAN_FALLBACK_MIRRORS) {
                        append("    if [ \"\$APT_UPDATE_OK\" = \"0\" ]; then\n")
                        append("        echo \"[SnapLinux] Switching APT mirror -> $mirror (\$_deb_suite)\"\n")
                        append("        cat > /etc/apt/sources.list <<SNAP_EOF\n")
                        append("deb $mirror \$_deb_suite main contrib non-free-firmware\n")
                        append("deb $mirror \$_deb_suite-updates main contrib non-free-firmware\n")
                        append("deb http://security.debian.org/debian-security \$_deb_suite-security main contrib non-free-firmware\n")
                        append("SNAP_EOF\n")
                        append("        if apt-get update </dev/null 2>&1; then\n")
                        append("            APT_UPDATE_OK=1\n")
                        append("        fi\n")
                        append("    fi\n")
                    }
                } else {
                    append("    echo \"[SnapLinux WARN] Retrying apt-get update after DNS sync...\"\n")
                    append("    if apt-get update --fix-missing </dev/null 2>&1; then\n")
                    append("        APT_UPDATE_OK=1\n")
                    append("    fi\n")
                }
                append("fi\n")
                append("if [ \"\$APT_UPDATE_OK\" != \"1\" ]; then\n")
                append("    echo \"[SnapLinux ERROR] All APT mirrors failed during apt-get update.\"\n")
                append("    exit 10\n")
                append("fi\n\n")
                append("if [ -n \"\$(dpkg --audit 2>/dev/null)\" ] || grep -qE '^Status:.*(half-configured|half-installed|unpacked)' /var/lib/dpkg/status 2>/dev/null; then\n")
                append("    echo \"[SnapLinux WARN] Pre-existing broken dpkg state detected after apt-get update; repairing before Tier 1 install...\"\n")
                append("    snap_recover_dpkg || true\n")
                append("fi\n\n")

                append("apt_filter_avail() {\n")
                append("    apt-cache policy \"\$@\" 2>/dev/null | awk '\n")
                append("        /^[^[:space:]].*:$/ { p = \$1; sub(/:$/, \"\", p) }\n")
                append("        /Candidate:/ && \$2 != \"(none)\" && \$2 != \"\" && p != \"\" { print p; p = \"\" }\n")
                append("    '\n")
                append("}\n\n")
                append("echo \"[SNAP-STAGE:2] Installing Full Desktop Suite (${desktopProfile.label})...\"\n")
                append("TIER1_AVAIL=\$(apt_filter_avail ${tier1.joinToString(" ")} | tr '\\n' ' ')\n")
                append("if [ -n \"\$TIER1_AVAIL\" ]; then\n")
                append("    apt-get install \$APT_OPTS \$TIER1_AVAIL 2>&1\n")
                append("    T1_EXIT=\$?\n")
                append("    if [ \"\$T1_EXIT\" != \"0\" ]; then\n")
                append("        echo \"[SnapLinux WARN] Batch Tier 1 exited \$T1_EXIT; attempting self-heal + per-package install...\"\n")
                append("        snap_recover_dpkg || true\n")
                append("        for pkg in \$TIER1_AVAIL; do\n")
                append("            apt-get install \$APT_OPTS \"\$pkg\" 2>&1 || echo \"[SnapLinux WARN] Deferred package: \$pkg\"\n")
                append("        done\n")
                append("        snap_recover_dpkg || true\n")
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
                    append("        if apt-get install \$APT_OPTS \"\$br\" 2>&1; then\n")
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
                    append("    if ! apt-get install \$APT_OPTS \$TIER2_AVAIL 2>&1; then\n")
                    append("        echo \"[SnapLinux WARN] Tier 2 batch partial failure; installing individually...\"\n")
                    append("        snap_recover_dpkg || true\n")
                    append("        for pkg in \$TIER2_AVAIL; do\n")
                    append("            apt-get install \$APT_OPTS \"\$pkg\" 2>&1 || true\n")
                    append("        done\n")
                    append("    fi\n")
                    append("fi\n")
                }

                append("snap_recover_dpkg || true\n")
                append(buildPostInstallCacheRebuildSnippet())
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
                append("echo \"[SNAP-STAGE:1] Updating Alpine APK indices (with retry)...\"\n")
                append("APK_OK=0\n")
                append("for _try in 1 2 3; do\n")
                append("    if apk update 2>&1; then APK_OK=1; break; fi\n")
                append("    sleep \$_try\n")
                append("done\n")
                append("[ \"\$APK_OK\" = \"1\" ] || exit 10\n")
                append("echo \"[SNAP-STAGE:2] Installing Tier 1 Core Desktop (${desktopProfile.label})...\"\n")
                append("APK_T1_FOUND=\"\n\$(apk search -x ${tier1.joinToString(" ")} 2>/dev/null)\n\"\n")
                append("T1_AVAIL=\"\"\n")
                append("for pkg in ${tier1.joinToString(" ")}; do\n")
                append("    if apk_has_pkg \"\$APK_T1_FOUND\" \"\$pkg\"; then\n")
                append("        T1_AVAIL=\"\$T1_AVAIL \$pkg\"\n")
                append("    fi\n")
                append("done\n")
                append("if [ -z \"\$T1_AVAIL\" ]; then T1_AVAIL=\"${tier1.joinToString(" ")}\"; fi\n")
                append("if ! apk add --no-interactive \$T1_AVAIL 2>&1; then\n")
                append("    echo \"[SnapLinux WARN] Batched Tier 1 APK install returned warnings; retrying per-package...\"\n")
                append("    for pkg in \$T1_AVAIL; do\n")
                append("        apk add --no-interactive \"\$pkg\" 2>&1 || true\n")
                append("    done\n")
                append("fi\n")
                if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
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
                append(buildPostInstallCacheRebuildSnippet())
                append("exit 0\n")
            }

            SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> buildString {
                append("#!/bin/sh\n")
                append("set +e\n")
                append("if [ -f /etc/pacman.conf ]; then\n")
                append("    sed -i 's|^#DisableSandbox|DisableSandbox|; s|^CheckSpace|#CheckSpace|; s|^[[:space:]]*SigLevel[[:space:]]*=.*|SigLevel = Never|g; s|^[[:space:]]*LocalFileSigLevel[[:space:]]*=.*|LocalFileSigLevel = Optional|g' /etc/pacman.conf 2>/dev/null || true\n")
                append("    grep -q '^DisableSandbox' /etc/pacman.conf || sed -i '/^\\[options\\]/a DisableSandbox' /etc/pacman.conf 2>/dev/null || true\n")
                append("    grep -q '^SigLevel[[:space:]]*=[[:space:]]*Never' /etc/pacman.conf || sed -i '/^\\[options\\]/a SigLevel = Never' /etc/pacman.conf 2>/dev/null || true\n")
                append("    grep -q '^IgnorePkg[[:space:]]*=' /etc/pacman.conf || sed -i '/^\\[options\\]/a IgnorePkg = $ARCH_PROOT_IGNORE_PKGS' /etc/pacman.conf 2>/dev/null || true\n")
                append("fi\n")
                append("mkdir -p /etc/pacman.d/gnupg 2>/dev/null || true\n")
                append("rm -f /etc/pacman.d/gnupg/S.* /etc/pacman.d/gnupg/*.lock 2>/dev/null || true\n")
                append("chmod -R u+rwX /etc/pacman.d/gnupg 2>/dev/null || true\n")
                append("snap_ensure_arch_mirrors() {\n")
                append("    if [ -d /etc/pacman.d ]; then\n")
                append("        _srv_cnt=\$(grep -Ec '^[[:space:]]*Server[[:space:]]*=' /etc/pacman.d/mirrorlist 2>/dev/null || echo 0)\n")
                append("        if [ \"\$_srv_cnt\" -lt 3 ]; then\n")
                append("            cat > /etc/pacman.d/mirrorlist <<'SNAP_MIRROR_EOF'\n")
                append("# Official Arch Linux ARM Multi-Mirror List (SnapVM Studio — 404 failover)\n")
                ARCH_ARM_OFFICIAL_MIRRORS.forEach { url ->
                    append("Server = $url\n")
                }
                append("SNAP_MIRROR_EOF\n")
                append("            echo \"[SnapLinux] Enabled multi-mirror Arch Linux ARM failover list (${ARCH_ARM_OFFICIAL_MIRRORS.size} official mirrors).\"\n")
                append("        fi\n")
                append("    fi\n")
                append("}\n")
                append("snap_rotate_arch_mirror() {\n")
                append("    if [ -f /etc/pacman.d/mirrorlist ]; then\n")
                append("        _first=\$(grep -m1 -E '^[[:space:]]*Server[[:space:]]*=' /etc/pacman.d/mirrorlist 2>/dev/null || true)\n")
                append("        if [ -n \"\$_first\" ]; then\n")
                append("            awk -v first=\"\$_first\" '!dropped && \$0 == first { dropped=1; next } { print } END { print first }' /etc/pacman.d/mirrorlist > /etc/pacman.d/mirrorlist.tmp && mv -f /etc/pacman.d/mirrorlist.tmp /etc/pacman.d/mirrorlist\n")
                append("            echo \"[SnapLinux WARN] Rotated stale/404 Arch ARM mirror to end: \$_first\"\n")
                append("        fi\n")
                append("    fi\n")
                append("}\n")
                append("snap_ensure_arch_mirrors\n")
                append("echo \"[SNAP-STAGE:1] Force-syncing Pacman databases (multi-mirror retry)...\"\n")
                append("if ! pgrep -x pacman >/dev/null 2>&1; then rm -f /var/lib/pacman/db.lck; fi\n")
                append("PAC_OK=0\n")
                append("for _try in 1 2 3 4; do\n")
                append("    if pacman -Syy --noconfirm 2>&1; then PAC_OK=1; break; fi\n")
                append("    snap_rotate_arch_mirror\n")
                append("    sleep \$_try\n")
                append("done\n")
                append("[ \"\$PAC_OK\" = \"1\" ] || exit 10\n")
                append("PAC_INDEX=\"\n\$(pacman -Ssq 2>/dev/null; pacman -Sg 2>/dev/null | awk '{print \$1}' | sort -u)\n\"\n")
                append("pac_has_pkg() { case \"\$1\" in *\"\n\$2\n\"*) return 0 ;; *) return 1 ;; esac; }\n")
                append("echo \"[SNAP-STAGE:2] Installing Full Desktop Suite (${desktopProfile.label})...\"\n")
                append("T1_AVAIL=\"\"\n")
                append("for pkg in ${tier1.joinToString(" ")}; do\n")
                append("    if pac_has_pkg \"\$PAC_INDEX\" \"\$pkg\"; then T1_AVAIL=\"\$T1_AVAIL \$pkg\"; fi\n")
                append("done\n")
                append("if [ -z \"\$T1_AVAIL\" ]; then T1_AVAIL=\"${tier1.joinToString(" ")}\"; fi\n")
                append("pacman -S --noconfirm --needed \$T1_AVAIL --ask=4 --overwrite '*' 2>&1\n")
                if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                    append("if ! command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1; then\n")
                    append("    for _mtry in 1 2 3; do\n")
                    append("        echo \"[SnapLinux WARN] Rotating Arch ARM mirror and refreshing DB (attempt \$_mtry/3)...\"\n")
                    append("        snap_rotate_arch_mirror\n")
                    append("        pacman -Syy --noconfirm 2>&1 || true\n")
                    append("        PAC_INDEX=\"\n\$(pacman -Ssq 2>/dev/null; pacman -Sg 2>/dev/null | awk '{print \$1}' | sort -u)\n\"\n")
                    append("        T1_AVAIL=\"\"\n")
                    append("        for pkg in ${tier1.joinToString(" ")}; do\n")
                    append("            if pac_has_pkg \"\$PAC_INDEX\" \"\$pkg\"; then T1_AVAIL=\"\$T1_AVAIL \$pkg\"; fi\n")
                    append("        done\n")
                    append("        if [ -n \"\$T1_AVAIL\" ]; then pacman -S --noconfirm --needed \$T1_AVAIL --ask=4 --overwrite '*' 2>&1; fi\n")
                    append("        if command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1; then break; fi\n")
                    append("    done\n")
                    append("fi\n")
                    append("command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1 || exit 100\n")
                }
                if (includeTier2 && tier2.isNotEmpty()) {
                    append("echo \"[SNAP-STAGE:3] Resolving Browser & Full Plumbing (single batched Pacman install)...\"\n")
                    append("BROWSER_PKG=\"\"\n")
                    append("for br in ${BROWSER_PRIORITY_PACMAN.joinToString(" ")}; do\n")
                    append("    if pac_has_pkg \"\$PAC_INDEX\" \"\$br\"; then BROWSER_PKG=\"\$br\"; break; fi\n")
                    append("done\n")
                    append("TIER2_AVAIL=\"\$BROWSER_PKG\"\n")
                    append("for pkg in ${tier2.joinToString(" ")}; do\n")
                    append("    if pac_has_pkg \"\$PAC_INDEX\" \"\$pkg\"; then TIER2_AVAIL=\"\$TIER2_AVAIL \$pkg\"; fi\n")
                    append("done\n")
                    append("if [ -n \"\$TIER2_AVAIL\" ]; then\n")
                    append("    if ! pacman -S --noconfirm --needed \$TIER2_AVAIL --ask=4 --overwrite '*' 2>&1; then\n")
                    append("        for pkg in \$TIER2_AVAIL; do pacman -S --noconfirm --needed \"\$pkg\" --ask=4 --overwrite '*' 2>&1 || true; done\n")
                    append("    fi\n")
                    append("fi\n")
                }
                append(buildPostInstallCacheRebuildSnippet())
                append("exit 0\n")
            }

            SnapLinuxContainerEngine.PackageManagerKind.DNF -> buildString {
                append("#!/bin/sh\n")
                append("set +e\n")
                append("echo \"[SNAP-STAGE:1] Refreshing DNF metadata (with dnf5 compatibility)...\"\n")
                append("DNF_TOLERANT_FLAGS=\"--skip-broken\"\n")
                append("if dnf --version 2>/dev/null | grep -qiE 'dnf5|version 5\\.'; then\n")
                append("    if dnf install --help 2>/dev/null | grep -q -- '--skip-unavailable'; then\n")
                append("        DNF_TOLERANT_FLAGS=\"--skip-unavailable --skip-broken\"\n")
                append("    fi\n")
                append("else\n")
                append("    DNF_TOLERANT_FLAGS=\"--setopt=strict=0 --skip-broken\"\n")
                append("fi\n")
                append("DNF_OK=0\n")
                append("for _try in 1 2 3; do\n")
                append("    if dnf makecache -y 2>&1; then DNF_OK=1; break; fi\n")
                append("    sleep \$_try\n")
                append("done\n")
                append("[ \"\$DNF_OK\" = \"1\" ] || exit 10\n")
                append("echo \"[SNAP-STAGE:2] Installing Full Desktop Suite (${desktopProfile.label})...\"\n")
                append("dnf install -y --assumeyes --setopt=tsflags=nocaps \$DNF_TOLERANT_FLAGS ${tier1.joinToString(" ")} 2>&1\n")
                if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                    append("if ! command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1; then\n")
                    append("    echo \"[SnapLinux WARN] Batch DNF Tier 1 incomplete; installing explicit fallback DE packages...\"\n")
                    append("    for pkg in ${tier1.filterNot { it.startsWith("@") }.joinToString(" ")}; do\n")
                    append("        dnf install -y --assumeyes --setopt=tsflags=nocaps \$DNF_TOLERANT_FLAGS \"\$pkg\" 2>&1 || true\n")
                    append("    done\n")
                    append("fi\n")
                    append("command -v ${desktopProfile.binaryCheckName} >/dev/null 2>&1 || exit 100\n")
                }
                if (includeTier2 && tier2.isNotEmpty()) {
                    append("echo \"[SNAP-STAGE:3] Resolving Browser & Full Plumbing (single batched DNF install)...\"\n")
                    append("for br in ${BROWSER_PRIORITY_DNF.joinToString(" ")}; do\n")
                    append("    dnf install -y --assumeyes --setopt=tsflags=nocaps \"\$br\" 2>&1 && break\n")
                    append("done\n")
                    append("dnf install -y --assumeyes --setopt=tsflags=nocaps \$DNF_TOLERANT_FLAGS ${tier2.joinToString(" ")} 2>&1 || true\n")
                }
                append(buildPostInstallCacheRebuildSnippet())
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
     * Parses `/var/lib/dpkg/status` and returns package names in `half-configured` or `unpacked` state.
     */
    fun parseDpkgUnconfiguredPackages(distroRoot: File): List<String> {
        val statusFile = File(distroRoot, "var/lib/dpkg/status")
        if (!statusFile.isFile || Files.isSymbolicLink(statusFile.toPath())) return emptyList()
        val broken = mutableListOf<String>()
        var currentPkg = ""
        runCatching {
            statusFile.forEachLine(Charsets.UTF_8) { rawLine ->
                val line = rawLine.trimEnd()
                when {
                    line.isEmpty() -> currentPkg = ""
                    line.startsWith("Package:") -> currentPkg = line.removePrefix("Package:").trim()
                    line.startsWith("Status:") -> {
                        val st = line.removePrefix("Status:").trim().lowercase(Locale.ROOT)
                        if (currentPkg.isNotEmpty() && (st.contains("half-configured") || st.contains("unpacked"))) {
                            broken.add(currentPkg)
                        }
                    }
                }
            }
        }
        return broken.distinct()
    }

    fun requiredCoreBinariesForProfile(
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile
    ): List<String> = when (desktopProfile) {
        SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> listOf("startxfce4", "xfwm4", "xfce4-panel")
        SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> listOf("startlxqt", "openbox", "lxqt-panel")
        SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> listOf("mate-session", "marco", "mate-panel")
        SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> listOf("startplasma-x11", "kwin_x11", "plasmashell")
        SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> listOf("openbox")
        SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> listOf("sh", "git", "curl")
    }

    fun findGdkPixbufLoadersCache(distroRoot: File): File? {
        val candidates = listOf(
            File(distroRoot, "usr/lib/aarch64-linux-gnu/gdk-pixbuf-2.0"),
            File(distroRoot, "usr/lib/arm-linux-gnueabihf/gdk-pixbuf-2.0"),
            File(distroRoot, "usr/lib/x86_64-linux-gnu/gdk-pixbuf-2.0"),
            File(distroRoot, "usr/lib/gdk-pixbuf-2.0")
        )
        for (base in candidates) {
            if (!base.isDirectory) continue
            val hit = base.listFiles()?.firstOrNull { verDir ->
                verDir.isDirectory && File(verDir, "loaders.cache").let { it.isFile && it.length() > 0L }
            }
            if (hit != null) return File(hit, "loaders.cache")
        }
        return null
    }

    fun hasAnyDesktopIconTheme(distroRoot: File): Boolean =
        listOf("hicolor", "Adwaita", "breeze", "SnapOS-Icons").any { theme ->
            File(distroRoot, "usr/share/icons/$theme").isDirectory
        }

    fun hasFontconfigCache(distroRoot: File): Boolean {
        val fcDir = File(distroRoot, "var/cache/fontconfig")
        if (!fcDir.isDirectory) return false
        return fcDir.listFiles()?.any {
            it.isFile && (it.name.endsWith(".cache-9") || it.name.endsWith(".cache-8") || it.name.endsWith(".cache-7") || it.length() > 0L)
        } == true
    }

    /**
     * Complete on-phone integrity audit replacing external PC/ADB scripts.
     * Runs strictly on caller's background dispatcher (`Dispatchers.IO`).
     */
    fun auditRootfsIntegrity(
        distroRoot: File,
        distroId: String,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        pm: SnapLinuxContainerEngine.PackageManagerKind = SnapLinuxContainerEngine.detectPackageManager(distroRoot),
        containerTitle: String = distroRoot.parentFile?.name ?: distroRoot.name
    ): ContainerHealthAuditReport {
        val checks = mutableListOf<HealthAuditCheckItem>()
        fun addCheck(id: String, label: String, passed: Boolean, detail: String, category: String) {
            checks += HealthAuditCheckItem(id, label, passed, detail, category)
        }

        // 1. Core rootfs & /etc system files
        val etcDir = File(distroRoot, "etc")
        addCheck("rootfs_etc", "rootfs/etc directory", etcDir.isDirectory, if (etcDir.isDirectory) "present" else "missing", "System")
        listOf("resolv.conf", "hosts", "nsswitch.conf", "passwd", "group", "machine-id", "timezone").forEach { rel ->
            val f = File(distroRoot, "etc/$rel")
            val ok = f.isFile && f.length() > 0L
            addCheck("etc_$rel", "/etc/$rel", ok, if (ok) "${f.length()} B" else "missing or empty", "System")
        }

        // 2. DE core binaries & session launcher
        val missingBins = mutableListOf<String>()
        if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
            requiredCoreBinariesForProfile(desktopProfile).forEach { bin ->
                val present = SnapLinuxContainerEngine.hasGuestBinary(distroRoot, bin)
                if (!present) missingBins += bin
                addCheck("de_bin_$bin", bin, present, if (present) "installed" else "missing", "Desktop")
            }
            val hasDbus = SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "dbus-launch")
            addCheck("infra_dbus", "dbus-launch", hasDbus, if (hasDbus) "installed" else "missing", "GUI Infra")
            val hasXdgOpen = SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "xdg-open")
            addCheck("infra_xdg_open", "xdg-open", hasXdgOpen, if (hasXdgOpen) "installed" else "missing", "GUI Infra")
            val mimeCache = File(distroRoot, "usr/share/mime/mime.cache")
            addCheck("infra_mime_cache", "/usr/share/mime/mime.cache", mimeCache.isFile && mimeCache.length() > 0L, if (mimeCache.isFile) "${mimeCache.length()} B" else "missing", "GUI Infra")
            val xkbRules = File(distroRoot, "usr/share/X11/xkb/rules")
            addCheck("infra_xkb_rules", "/usr/share/X11/xkb/rules", xkbRules.isDirectory, if (xkbRules.isDirectory) "present" else "missing", "GUI Infra")
            val iconOk = hasAnyDesktopIconTheme(distroRoot)
            addCheck("infra_icon_theme", "Icon theme (hicolor/Adwaita/breeze)", iconOk, if (iconOk) "present" else "missing", "GUI Infra")
            val pixbufCache = findGdkPixbufLoadersCache(distroRoot)
            addCheck("infra_pixbuf_cache", "gdk-pixbuf loaders.cache", pixbufCache != null, pixbufCache?.name ?: "missing", "GUI Infra")
            val fcOk = hasFontconfigCache(distroRoot)
            addCheck("infra_fontconfig_cache", "fontconfig cache", fcOk, if (fcOk) "present" else "missing", "GUI Infra")
            val thumbFile = File(distroRoot, "usr/share/dbus-1/services/org.freedesktop.thumbnails.Thumbnailer1.service")
            val thumbOk = thumbFile.isFile && thumbFile.length() > 0L
            addCheck("infra_thumbnailer_dbus", "Thumbnailer1 D-Bus service", thumbOk, if (thumbOk) "configured" else "will auto-wire on boot", "GUI Infra")
        } else {
            requiredCoreBinariesForProfile(desktopProfile).forEach { bin ->
                val present = SnapLinuxContainerEngine.hasGuestBinary(distroRoot, bin)
                if (!present) missingBins += bin
                addCheck("cli_bin_$bin", bin, present, if (present) "installed" else "missing", "CLI Tools")
            }
        }

        // 3. Runtime config hygiene
        val pulseConf = File(distroRoot, "etc/pulse/client.conf")
        val pulseText = if (pulseConf.isFile) runCatching { pulseConf.readText() }.getOrDefault("") else ""
        val pulseOk = pulseText.contains("autospawn = no") && pulseText.contains("enable-shm = no")
        addCheck("cfg_pulse_client", "/etc/pulse/client.conf", pulseOk, if (pulseOk) "autospawn=no, enable-shm=no" else "missing or stale", "Runtime")

        val glibDir = File(distroRoot, "root/.config/glib-2.0/settings")
        addCheck("cfg_glib_settings", "/root/.config/glib-2.0/settings", glibDir.isDirectory, if (glibDir.isDirectory) "present" else "missing", "Runtime")

        val mimeApps = File(distroRoot, "root/.config/mimeapps.list")
        addCheck("cfg_mimeapps", "/root/.config/mimeapps.list", mimeApps.isFile && mimeApps.length() > 0L, if (mimeApps.isFile) "${mimeApps.length()} B" else "missing", "Runtime")

        val marker = File(distroRoot, WARM_BOOT_MARKER_GUEST_PATH.trimStart('/'))
        val props = readWarmBootProps(marker)
        val manifestVer = (props["MANIFEST_VERSION"] ?: props["schema"])?.toIntOrNull() ?: 0
        val manifestDe = props["DESKTOP_PROFILE_ID"] ?: props["de"] ?: ""
        val manifestOk = manifestVer >= WARM_BOOT_SCHEMA_VERSION && manifestDe.equals(desktopProfile.id, ignoreCase = true)
        addCheck(
            "cfg_warm_manifest",
            "/etc/snapos-desktop-ready",
            manifestOk,
            if (manifestOk) "v$manifestVer ($manifestDe)" else "stale/missing (v$manifestVer, de=$manifestDe)",
            "Runtime"
        )

        // 4. APT/dpkg status check
        val unconfigured = if (pm == SnapLinuxContainerEngine.PackageManagerKind.APT) {
            parseDpkgUnconfiguredPackages(distroRoot)
        } else {
            emptyList()
        }
        if (pm == SnapLinuxContainerEngine.PackageManagerKind.APT) {
            addCheck(
                "dpkg_status",
                "dpkg package state",
                unconfigured.isEmpty(),
                if (unconfigured.isEmpty()) "0 half-configured/unpacked" else "broken: ${unconfigured.take(8).joinToString(", ")}",
                "Packages"
            )
        }

        return ContainerHealthAuditReport(
            containerTitle = containerTitle,
            distroId = distroId,
            desktopProfileId = desktopProfile.id,
            checks = checks,
            unconfiguredDpkgPackages = unconfigured,
            missingDeBinaries = missingBins
        )
    }

    fun auditContainerIntegrity(
        instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance
    ): ContainerHealthAuditReport {
        val pm = SnapLinuxContainerEngine.detectPackageManager(instance.rootDir, instance.distro.pkgManager)
        return auditRootfsIntegrity(
            distroRoot = instance.rootDir,
            distroId = instance.distro.id,
            desktopProfile = instance.config.desktopProfile,
            pm = pm,
            containerTitle = instance.displayTitle
        )
    }

    private fun readWarmBootProps(marker: File): Map<String, String> {
        if (!marker.isFile) return emptyMap()
        return runCatching {
            marker.readLines().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    /**
     * Marks `/etc/snapos-desktop-ready` with a versioned, DE-aware manifest once post-install
     * integrity checks pass so future launches can safely warm-boot in ~2 seconds.
     */
    fun markDesktopWarmBootReady(
        distroRoot: File,
        distroId: String,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile
    ): File {
        val marker = File(distroRoot, WARM_BOOT_MARKER_GUEST_PATH.trimStart('/')).apply {
            parentFile?.mkdirs()
        }
        val ts = System.currentTimeMillis()
        val body = buildString {
            append("MANIFEST_VERSION=$WARM_BOOT_SCHEMA_VERSION\n")
            append("DISTRO_ID=$distroId\n")
            append("DESKTOP_PROFILE_ID=${desktopProfile.id}\n")
            append("TIMESTAMP=$ts\n")
            append("schema=$WARM_BOOT_SCHEMA_VERSION\n")
            append("distro=$distroId\n")
            append("de=${desktopProfile.id}\n")
            append("binary=${desktopProfile.binaryCheckName}\n")
            append("readyAtMs=$ts\n")
        }
        writeUnixFile(marker, body)
        return marker
    }

    fun clearWarmBootMarker(distroRoot: File) {
        val marker = File(distroRoot, WARM_BOOT_MARKER_GUEST_PATH.trimStart('/'))
        if (marker.exists()) runCatching { marker.delete() }
    }

    /**
     * Returns `true` ONLY when:
     * 1. `/etc/snapos-desktop-ready` matches `MANIFEST_VERSION` and [desktopProfile],
     * 2. Required DE core binaries AND universal GUI infrastructure files exist, AND
     * 3. `/var/lib/dpkg/status` has zero `half-configured` or `unpacked` packages.
     */
    fun isWarmBootReady(
        distroRoot: File,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile
    ): Boolean {
        val marker = File(distroRoot, WARM_BOOT_MARKER_GUEST_PATH.trimStart('/'))
        if (!marker.isFile) return false
        val props = readWarmBootProps(marker)
        val manifestVer = (props["MANIFEST_VERSION"] ?: props["schema"])?.toIntOrNull() ?: 0
        val manifestDe = props["DESKTOP_PROFILE_ID"] ?: props["de"] ?: ""
        if (manifestVer < WARM_BOOT_SCHEMA_VERSION || !manifestDe.equals(desktopProfile.id, ignoreCase = true)) {
            return false
        }
        if (desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
            if (requiredCoreBinariesForProfile(desktopProfile).any { !SnapLinuxContainerEngine.hasGuestBinary(distroRoot, it) }) {
                return false
            }
            if (parseDpkgUnconfiguredPackages(distroRoot).isNotEmpty()) return false
            return true
        }
        if (!SnapLinuxContainerEngine.hasGuestBinary(distroRoot, desktopProfile.binaryCheckName)) return false
        if (requiredCoreBinariesForProfile(desktopProfile).any { !SnapLinuxContainerEngine.hasGuestBinary(distroRoot, it) }) return false
        if (!SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "dbus-launch")) return false
        if (!SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "xdg-open")) return false
        if (!File(distroRoot, "usr/share/mime/mime.cache").let { it.isFile && it.length() > 0L }) return false
        if (!File(distroRoot, "usr/share/X11/xkb/rules").isDirectory) return false
        if (!hasAnyDesktopIconTheme(distroRoot)) return false
        if (findGdkPixbufLoadersCache(distroRoot) == null) return false
        if (!hasFontconfigCache(distroRoot)) return false
        if (parseDpkgUnconfiguredPackages(distroRoot).isNotEmpty()) return false
        return true
    }

    /**
     * Finds broken/empty leftover container directories missing `rootfs/etc` and `.snaplinux_meta`.
     */
    fun listOrphanContainers(filesDir: File): List<OrphanContainerEntry> {
        val containersRoot = File(filesDir, SnapLinuxContainerEngine.CONTAINERS_DIR_NAME)
        if (!containersRoot.isDirectory) return emptyList()
        return containersRoot.listFiles()?.filter { it.isDirectory }?.mapNotNull { cDir ->
            val rootfs = File(cDir, "rootfs")
            val hasValid = File(rootfs, "etc").isDirectory || File(rootfs, ".snaplinux_meta").isFile
            if (!hasValid) {
                OrphanContainerEntry(
                    dirName = cDir.name,
                    directory = cDir,
                    reason = "Missing rootfs/etc (interrupted install)"
                )
            } else null
        }.orEmpty()
    }

    /**
     * Safely deletes orphan container directories without following symlinks outside the container dir.
     */
    fun purgeOrphanContainers(filesDir: File): Int {
        var removed = 0
        listOrphanContainers(filesDir).forEach { entry ->
            if (runCatching { RootfsSafeIo.deleteDirectoryNoFollow(entry.directory) }.getOrDefault(false)) {
                removed++
            }
        }
        return removed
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
            "var/lib/apt/lists/lock",
            "var/lib/pacman/db.lck"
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

            val postAudit = auditRootfsIntegrity(
                distroRoot = root,
                distroId = instance.distro.id,
                desktopProfile = cfg.desktopProfile,
                pm = pm,
                containerTitle = instance.displayTitle
            )
            val coreReady = cfg.desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY ||
                (SnapLinuxContainerEngine.hasGuestBinary(root, cfg.desktopProfile.binaryCheckName) &&
                    postAudit.missingDeBinaries.isEmpty() &&
                    postAudit.unconfiguredDpkgPackages.isEmpty())
            val guiInfraReady = cfg.desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY ||
                postAudit.checks.filter { it.category == "GUI Infra" }.all { it.passed }
            if (coreReady && guiInfraReady) {
                markDesktopWarmBootReady(root, instance.distro.id, cfg.desktopProfile)
                onLogLine("[SnapRepair] Container '${instance.displayTitle}' repaired & verified (PASS=${postAudit.passCount}) — marked Ready • Warm Boot (user data untouched).")
                Result.success(res)
            } else if (coreReady) {
                clearWarmBootMarker(root)
                onLogLine("[SnapRepair WARN] Core DE binary ready, but ${postAudit.failCount} audit check(s) still need attention — warm-boot marker withheld until green.")
                Result.success(res)
            } else {
                clearWarmBootMarker(root)
                val why = buildList {
                    if (postAudit.missingDeBinaries.isNotEmpty()) add("missing=${postAudit.missingDeBinaries.joinToString(",")}")
                    if (postAudit.unconfiguredDpkgPackages.isNotEmpty()) add("unconfigured=${postAudit.unconfiguredDpkgPackages.take(5).joinToString(",")}")
                }.joinToString("; ")
                onLogLine("[SnapRepair ERROR] Repair finished (exit=${res.exitCode}), post-check failed ($why).")
                Result.failure(IllegalStateException("Repair completed (exit=${res.exitCode}), post-check failed ($why)."))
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
                append("export DEBCONF_NONINTERACTIVE_SEEN=true\n")
                append("export APT_LISTCHANGES_FRONTEND=none\n")
                append("export NEEDRESTART_MODE=a\n")
                append("export UCF_FORCE_CONFFOLD=1\n")
                append("apt-get update 2>&1 || true\n")
                append("AVAIL=\$(apt-cache policy ${pkgs.joinToString(" ")} 2>/dev/null | awk '/^[^[:space:]].*:$/ { p=\$1; sub(/:$/,\"\",p) } /Candidate:/ && \$2 != \"(none)\" && \$2 != \"\" && p != \"\" { print p; p=\"\" }' | tr '\\n' ' ')\n")
                append("if [ -n \"\$AVAIL\" ]; then\n")
                append("    apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold \$AVAIL 2>&1 || {\n")
                append("        for pkg in \$AVAIL; do\n")
                append("            apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold \"\$pkg\" 2>&1 || true\n")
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
                append("#!/bin/sh\nset +e\n")
                append("if [ -f /etc/pacman.conf ]; then\n")
                append("    sed -i 's|^#DisableSandbox|DisableSandbox|; s|^CheckSpace|#CheckSpace|; s|^[[:space:]]*SigLevel[[:space:]]*=.*|SigLevel = Never|g; s|^[[:space:]]*LocalFileSigLevel[[:space:]]*=.*|LocalFileSigLevel = Optional|g' /etc/pacman.conf 2>/dev/null || true\n")
                append("    grep -q '^DisableSandbox' /etc/pacman.conf || sed -i '/^\\[options\\]/a DisableSandbox' /etc/pacman.conf 2>/dev/null || true\n")
                append("    grep -q '^SigLevel[[:space:]]*=[[:space:]]*Never' /etc/pacman.conf || sed -i '/^\\[options\\]/a SigLevel = Never' /etc/pacman.conf 2>/dev/null || true\n")
                append("fi\n")
                append("if ! pgrep -x pacman >/dev/null 2>&1; then rm -f /var/lib/pacman/db.lck; fi\n")
                append("pacman -Sy --noconfirm 2>&1 || true\n")
                append("PAC_INDEX=\"\n\$(pacman -Ssq 2>/dev/null)\n\"\n")
                append("AVAIL=\"\"\n")
                append("for pkg in ${pkgs.joinToString(" ")}; do\n")
                append("    case \"\$PAC_INDEX\" in *\"\n\$pkg\n\"*) AVAIL=\"\$AVAIL \$pkg\" ;; esac\n")
                append("done\n")
                append("if [ -n \"\$AVAIL\" ]; then\n")
                append("    pacman -S --noconfirm --needed \$AVAIL --ask=4 --overwrite '*' 2>&1 || {\n")
                append("        for pkg in \$AVAIL; do pacman -S --noconfirm --needed \"\$pkg\" --ask=4 --overwrite '*' 2>&1 || true; done\n")
                append("    }\n")
                append("fi\nexit 0\n")
            }
            SnapLinuxContainerEngine.PackageManagerKind.DNF -> buildString {
                append("#!/bin/sh\nset +e\ndnf makecache -y 2>&1 || true\n")
                append("dnf install -y --assumeyes --setopt=tsflags=nocaps --setopt=strict=0 --skip-broken ${pkgs.joinToString(" ")} 2>&1 || true\n")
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

    /**
     * Generates a safe PRoot container pre-warming script to populate `ldconfig`,
     * `gio-querymodules`, `fc-cache -f`, and `gdk-pixbuf-query-loaders` caches before first launch.
     */
    fun buildProotPreWarmScript(): String = """
        #!/bin/sh
        set -eu
        export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
        command -v ldconfig >/dev/null 2>&1 && ldconfig || true
        if command -v gio-querymodules >/dev/null 2>&1; then
            for d in /usr/lib/*/gio/modules /usr/lib/gio/modules; do
                [ -d "${'$'}d" ] && gio-querymodules "${'$'}d" || true
            done
        fi
        command -v fc-cache >/dev/null 2>&1 && fc-cache -f || true
        if command -v gdk-pixbuf-query-loaders >/dev/null 2>&1; then
            gdk-pixbuf-query-loaders --update-cache 2>/dev/null || gdk-pixbuf-query-loaders >/dev/null 2>&1 || true
        fi
    """.trimIndent() + "\n"

    internal fun writeUnixFile(target: File, content: String, executable: Boolean = false) {
        RootfsSafeIo.safeWriteFileAtomic(
            target = target,
            content = content,
            backupBak = false,
            executable = executable
        )
    }
}
