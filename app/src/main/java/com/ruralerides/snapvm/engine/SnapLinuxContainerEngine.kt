package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.system.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

/**
 * Section 5: Real SnapLinux Multi-Distro ARM64 PRoot Container Engine & XoDos-style Local Importer.
 *
 * - Auto-provisions a real ARM64 `proot` binary into `filesDir/snaplinux_bin/proot` (or reuses
 *   bundled `libproot.so` / `proot` in `nativeLibraryDir`) via GitHub Releases API with strict
 *   ELF64 `EM_AARCH64` validation and atomic `.part` staging.
 * - Downloads real ARM64 Linux rootfs tarballs over HTTPS (Alpine 3.21.3 default, Debian 13 Trixie,
 *   Ubuntu LTS, Arch Linux ARM, Fedora, Kali) and extracts them with Apache Commons Compress
 *   `TarArchiveInputStream` + `XZCompressorInputStream` / `GZIPInputStream` into
 *   `filesDir/snaplinux_rootfs/<distro_id>/`, preserving symlinks, hardlinks, and executable bits.
 * - Supports XoDos-style offline `.tar.xz` / `.tar.gz` / `.tgz` / `.tar` rootfs import and local
 *   `proot` binary import via Android SAF (`ActivityResultContracts.OpenDocument`).
 * - Executes real PRoot commands with `DISPLAY=127.0.0.1:0` (SNAPVM-X11) and
 *   `PULSE_SERVER=tcp:127.0.0.1:4713` (PulseAudio), strictly on `Dispatchers.IO`.
 */
object SnapLinuxContainerEngine {

    const val ROOTFS_DIR_NAME = "snaplinux_rootfs"
    const val CONTAINERS_DIR_NAME = "snaplinux_containers"
    const val ROOTFS_CACHE_DIR_NAME = "snaplinux_rootfs_cache"
    const val BIN_DIR_NAME = "snaplinux_bin"
    const val DOWNLOADS_SUBDIR = "snaplinux_downloads"
    const val PROOT_TMP_SUBDIR = "proot_tmp"
    const val PROOT_SHM_SUBDIR = "proot_shm"

    const val PRIMARY_PROOT_RELEASE_API = "https://api.github.com/repos/ahmed-alnassif/proot/releases/latest"
    const val FALLBACK_PROOT_RELEASE_API = "https://api.github.com/repos/proot-me/proot/releases/latest"
    const val ELF_MACHINE_AARCH64 = 183 // 0x00B7 (EM_AARCH64)

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    enum class PackageManagerKind(
        val binary: String,
        val updateCmd: String,
        val installPrefix: String,
        val repairCmd: String
    ) {
        APT(
            binary = "apt-get",
            updateCmd = "apt-get update",
            installPrefix = "DEBIAN_FRONTEND=noninteractive DEBCONF_NONINTERACTIVE_SEEN=true apt-get install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold",
            repairCmd = "DEBIAN_FRONTEND=noninteractive dpkg --configure -a --force-confdef --force-confold </dev/null; DEBIAN_FRONTEND=noninteractive apt-get -f install -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold </dev/null"
        ),
        PACMAN(
            binary = "pacman",
            updateCmd = "pacman -Sy --noconfirm",
            installPrefix = "pacman -S --noconfirm --ask=4 --needed --overwrite '*'",
            repairCmd = "rm -f /var/lib/pacman/db.lck && pacman -Syyu --noconfirm --ask=4 --overwrite '*'"
        ),
        DNF(
            binary = "dnf",
            updateCmd = "dnf makecache -y",
            installPrefix = "dnf install -y --assumeyes --setopt=tsflags=nocaps",
            repairCmd = "dnf distro-sync -y --assumeyes --allowerasing"
        ),
        APK(
            binary = "apk",
            updateCmd = "apk update",
            installPrefix = "apk add --no-cache --no-interactive",
            repairCmd = "apk fix --no-interactive"
        )
    }

    enum class DesktopGuiProfile(
        val id: String,
        val label: String,
        val startCommand: String,
        val binaryCheckName: String,
        val approxRamMb: Int,
        val aptPackages: List<String>,
        val apkPackages: List<String>,
        val pacmanPackages: List<String>,
        val dnfPackages: List<String>
    ) {
        XFCE_4_20(
            id = "xfce",
            label = "XFCE4 Full Desktop",
            startCommand = "startxfce4",
            binaryCheckName = "startxfce4",
            approxRamMb = 420,
            aptPackages = listOf(
                "xfce4", "xfce4-goodies", "xfce4-settings", "xfce4-terminal", "thunar", "dbus-x11",
                "x11-xserver-utils", "fonts-dejavu", "fonts-liberation", "adwaita-icon-theme", "curl", "ca-certificates",
                "gvfs", "gvfs-backends", "tumbler", "librsvg2-common",
                "xfce4-notifyd", "xfce4-clipman", "xclip", "zenity",
                "firefox-esr", "mousepad", "galculator", "ristretto", "rofi", "conky-std",
                "ffmpeg", "mpv", "pulseaudio-utils", "pavucontrol",
                "mesa-utils", "libgl1-mesa-dri", "libegl-mesa0", "libgles2", "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools"
            ),
            apkPackages = listOf(
                "xfce4", "xfce4-terminal", "thunar", "dbus-x11", "font-dejavu", "font-liberation",
                "adwaita-icon-theme", "xrdb", "xrandr", "curl", "ca-certificates", "bash",
                "gvfs", "tumbler", "librsvg", "xfce4-notifyd", "xfce4-clipman-plugin",
                "xclip", "zenity", "firefox", "mousepad", "galculator", "ristretto",
                "rofi", "conky", "ffmpeg", "mpv", "pulseaudio-utils", "pavucontrol",
                "mesa-demos", "mesa-dri-gallium", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno", "mesa-vulkan-swrast", "vulkan-tools"
            ),
            pacmanPackages = listOf(
                "xfce4", "xfce4-goodies", "xfce4-terminal", "thunar", "dbus", "ttf-dejavu", "ttf-liberation",
                "adwaita-icon-theme", "xorg-xrdb", "xorg-xrandr", "curl",
                "gvfs", "tumbler", "librsvg",
                "xfce4-notifyd", "xfce4-clipman-plugin", "xclip", "zenity",
                "firefox", "mousepad", "galculator", "ristretto", "rofi", "conky",
                "ffmpeg", "mpv", "libpulse", "pavucontrol",
                "mesa", "mesa-utils", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno", "vulkan-swrast", "vulkan-tools"
            ),
            dnfPackages = listOf(
                "@xfce-desktop-environment", "xfce4-terminal", "thunar", "dbus-x11", "dejavu-sans-fonts", "liberation-fonts",
                "gvfs", "tumbler", "librsvg2", "xfce4-notifyd",
                "xclip", "zenity", "firefox", "mousepad", "galculator", "ristretto", "rofi", "conky",
                "ffmpeg-free", "mpv", "pulseaudio-utils", "pavucontrol",
                "glx-utils", "mesa-dri-drivers", "mesa-libEGL", "mesa-libGLES", "vulkan-loader", "mesa-vulkan-drivers", "vulkan-tools"
            )
        ),
        LXQT_2_4(
            id = "lxqt",
            label = "LXQt Full Desktop",
            startCommand = "startlxqt",
            binaryCheckName = "startlxqt",
            approxRamMb = 360,
            aptPackages = listOf(
                "lxqt", "openbox", "qterminal", "pcmanfm-qt", "featherpad", "lximage-qt",
                "lxqt-archiver", "pavucontrol-qt", "dbus-x11", "fonts-dejavu", "fonts-liberation",
                "x11-xserver-utils", "xclip", "gvfs", "gvfs-backends", "ffmpeg", "mpv", "pulseaudio-utils",
                "mesa-utils", "libgl1-mesa-dri", "libegl-mesa0", "libgles2", "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools"
            ),
            apkPackages = listOf(
                "lxqt-session", "lxqt-panel", "lxqt-runner", "lxqt-config", "lxqt-themes",
                "openbox", "qterminal", "pcmanfm-qt", "featherpad", "lximage-qt",
                "dbus-x11", "font-dejavu", "font-liberation", "xrdb", "xrandr", "xclip", "gvfs", "ffmpeg", "mpv", "pulseaudio-utils",
                "mesa-demos", "mesa-dri-gallium", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno", "mesa-vulkan-swrast", "vulkan-tools"
            ),
            pacmanPackages = listOf(
                "lxqt", "openbox", "qterminal", "pcmanfm-qt", "featherpad", "lximage-qt",
                "pavucontrol-qt", "dbus", "ttf-dejavu", "ttf-liberation", "xorg-xrdb", "xorg-xrandr", "xclip", "gvfs", "ffmpeg", "mpv", "libpulse",
                "mesa", "mesa-utils", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno", "vulkan-swrast", "vulkan-tools"
            ),
            dnfPackages = listOf(
                "@lxqt-desktop-environment", "openbox", "qterminal", "pcmanfm-qt", "featherpad",
                "dbus-x11", "dejavu-sans-fonts", "xclip", "gvfs", "ffmpeg-free", "mpv", "pulseaudio-utils",
                "glx-utils", "mesa-dri-drivers", "mesa-libEGL", "mesa-libGLES", "vulkan-loader", "mesa-vulkan-drivers", "vulkan-tools"
            )
        ),
        MATE_1_28(
            id = "mate",
            label = "MATE Full Desktop",
            startCommand = "mate-session",
            binaryCheckName = "mate-session",
            approxRamMb = 540,
            aptPackages = listOf(
                "mate-desktop-environment", "mate-desktop-environment-extras", "mate-terminal",
                "caja", "pluma", "engrampa", "atril", "eom", "mate-calc", "mate-system-monitor",
                "dbus-x11", "fonts-dejavu", "fonts-liberation", "x11-xserver-utils", "xclip",
                "gvfs", "gvfs-backends", "ffmpeg", "mpv", "pulseaudio-utils",
                "mesa-utils", "libgl1-mesa-dri", "libegl-mesa0", "libgles2", "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools"
            ),
            apkPackages = listOf(
                "mate-desktop-environment", "mate-terminal", "caja", "pluma", "engrampa",
                "atril", "eom", "mate-calc", "mate-system-monitor",
                "dbus-x11", "font-dejavu", "font-liberation", "xrdb", "xrandr", "xclip", "gvfs", "ffmpeg", "mpv", "pulseaudio-utils",
                "mesa-demos", "mesa-dri-gallium", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno", "mesa-vulkan-swrast", "vulkan-tools"
            ),
            pacmanPackages = listOf(
                "mate", "mate-extra", "mate-terminal", "caja", "pluma", "engrampa", "atril", "eom",
                "dbus", "ttf-dejavu", "ttf-liberation", "xorg-xrdb", "xorg-xrandr", "xclip", "gvfs", "ffmpeg", "mpv", "libpulse",
                "mesa", "mesa-utils", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno", "vulkan-swrast", "vulkan-tools"
            ),
            dnfPackages = listOf(
                "@mate-desktop-environment", "mate-terminal", "caja", "pluma", "engrampa", "atril",
                "dbus-x11", "dejavu-sans-fonts", "xclip", "gvfs", "ffmpeg-free", "mpv", "pulseaudio-utils",
                "glx-utils", "mesa-dri-drivers", "mesa-libEGL", "mesa-libGLES", "vulkan-loader", "mesa-vulkan-drivers", "vulkan-tools"
            )
        ),
        KDE_PLASMA(
            id = "kde",
            label = "KDE Plasma Full",
            startCommand = "startplasma-x11",
            binaryCheckName = "startplasma-x11",
            approxRamMb = 1024,
            aptPackages = listOf(
                "kde-standard", "kde-plasma-desktop", "konsole", "dolphin", "kate",
                "ark", "okular", "gwenview", "kcalc", "systemsettings",
                "dbus-x11", "fonts-dejavu", "fonts-liberation", "x11-xserver-utils", "xclip",
                "gvfs", "gvfs-backends", "ffmpeg", "mpv", "pulseaudio-utils",
                "mesa-utils", "libgl1-mesa-dri", "libegl-mesa0", "libgles2", "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools"
            ),
            apkPackages = listOf(
                "plasma-desktop", "konsole", "dolphin", "kate", "ark", "okular", "gwenview", "kcalc",
                "dbus-x11", "font-dejavu", "font-liberation", "xrdb", "xrandr", "xclip", "gvfs", "ffmpeg", "mpv", "pulseaudio-utils",
                "mesa-demos", "mesa-dri-gallium", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno", "mesa-vulkan-swrast", "vulkan-tools"
            ),
            pacmanPackages = listOf(
                "plasma", "konsole", "dolphin", "kate", "ark", "okular", "gwenview", "kcalc",
                "dbus", "ttf-dejavu", "ttf-liberation", "xorg-xrdb", "xorg-xrandr", "xclip", "gvfs", "ffmpeg", "mpv", "libpulse",
                "mesa", "mesa-utils", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno", "vulkan-swrast", "vulkan-tools"
            ),
            dnfPackages = listOf(
                "@kde-desktop-environment", "konsole", "dolphin", "kate", "ark", "okular", "gwenview", "kcalc",
                "dbus-x11", "xclip", "gvfs", "ffmpeg-free", "mpv", "pulseaudio-utils",
                "glx-utils", "mesa-dri-drivers", "mesa-libEGL", "mesa-libGLES", "vulkan-loader", "mesa-vulkan-drivers", "vulkan-tools"
            )
        ),
        TILING_WM(
            id = "tiling",
            label = "i3 / Openbox Full WM",
            startCommand = "openbox-session",
            binaryCheckName = "openbox",
            approxRamMb = 240,
            aptPackages = listOf(
                "openbox", "obconf", "tint2", "i3", "i3status", "i3lock", "suckless-tools",
                "rofi", "thunar", "mousepad", "ristretto", "xfce4-terminal", "gvfs", "gvfs-backends",
                "dbus-x11", "fonts-dejavu", "fonts-liberation", "x11-xserver-utils", "xclip", "pulseaudio-utils",
                "mesa-utils", "libgl1-mesa-dri", "libegl-mesa0", "libgles2", "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools"
            ),
            apkPackages = listOf(
                "openbox", "obconf", "tint2", "i3wm", "i3status", "i3lock", "dmenu",
                "rofi", "thunar", "mousepad", "ristretto", "xfce4-terminal", "gvfs",
                "dbus-x11", "font-dejavu", "xrdb", "xrandr", "xclip", "pulseaudio-utils",
                "mesa-demos", "mesa-dri-gallium", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno", "mesa-vulkan-swrast", "vulkan-tools"
            ),
            pacmanPackages = listOf(
                "openbox", "obconf", "tint2", "i3-wm", "i3status", "i3lock", "dmenu",
                "rofi", "thunar", "mousepad", "ristretto", "xfce4-terminal", "gvfs",
                "dbus", "ttf-dejavu", "xorg-xrdb", "xorg-xrandr", "xclip", "libpulse",
                "mesa", "mesa-utils", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno", "vulkan-swrast", "vulkan-tools"
            ),
            dnfPackages = listOf(
                "openbox", "obconf", "tint2", "i3", "i3status", "i3lock", "dmenu",
                "rofi", "thunar", "mousepad", "ristretto", "xfce4-terminal", "gvfs",
                "dbus-x11", "dejavu-sans-fonts", "xclip", "pulseaudio-utils",
                "glx-utils", "mesa-dri-drivers", "mesa-libEGL", "mesa-libGLES", "vulkan-loader", "mesa-vulkan-drivers", "vulkan-tools"
            )
        ),
        TERMINAL_ONLY(
            id = "cli",
            label = "Full Terminal Workstation (CLI)",
            startCommand = "/bin/sh -l",
            binaryCheckName = "sh",
            approxRamMb = 128,
            aptPackages = listOf(
                "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                "python3", "unzip", "zip", "tar", "gzip", "xz-utils", "file", "less",
                "openssh-client", "iproute2", "build-essential", "ca-certificates", "procps", "psmisc"
            ),
            apkPackages = listOf(
                "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                "python3", "unzip", "zip", "tar", "gzip", "xz", "file", "less",
                "openssh", "iproute2", "build-base", "ca-certificates", "procps", "psmisc"
            ),
            pacmanPackages = listOf(
                "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                "python", "unzip", "zip", "tar", "gzip", "xz", "file", "less",
                "openssh", "iproute2", "base-devel", "ca-certificates", "procps-ng", "psmisc"
            ),
            dnfPackages = listOf(
                "bash", "curl", "wget", "git", "vim", "nano", "tmux", "htop", "btop",
                "python3", "unzip", "zip", "tar", "gzip", "xz", "file", "less",
                "openssh-clients", "iproute", "gcc", "make", "ca-certificates", "procps-ng", "psmisc"
            )
        );

        fun packagesFor(pm: PackageManagerKind): List<String> = when (pm) {
            PackageManagerKind.APT -> aptPackages
            PackageManagerKind.APK -> apkPackages
            PackageManagerKind.PACMAN -> pacmanPackages
            PackageManagerKind.DNF -> dnfPackages
        }
    }

    data class LinuxDistroSpec(
        val id: String,
        val displayName: String,
        val version: String,
        val pkgManager: PackageManagerKind,
        val rootfsUrlArm64: String,
        val fallbackUrlsArm64: List<String> = emptyList(),
        val approxSizeMb: Int,
        val description: String,
        val defaultShell: String = "/bin/bash"
    )

    data class InstalledSnapLinuxInstance(
        val distro: LinuxDistroSpec,
        val rootDir: File,
        val desktopProfile: DesktopGuiProfile,
        val hidpiScale: Float,
        val createdAtMs: Long,
        val diskBytes: Long = 0L,
        val fileCount: Int = 0,
        val containerId: String = distro.id,
        val containerDir: File = rootDir,
        val config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig =
            SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = distro.id,
                name = distro.displayName,
                distroId = distro.id,
                desktopProfileId = desktopProfile.id,
                dpi = (hidpiScale * 96f).toInt().coerceIn(96, 240)
            )
    ) {
        val displayTitle: String
            get() = config.name.ifBlank { distro.displayName }

        val isMultiContainer: Boolean
            get() = containerDir != rootDir
    }

    data class ProvisionStepUpdate(
        val stepIndex: Int,
        val totalSteps: Int,
        val stepTitle: String,
        val logLine: String,
        val progressFraction: Float
    )

    data class RootfsExtractionStats(
        val extractedFiles: Int,
        val extractedSymlinks: Int,
        val extractedDirs: Int,
        val totalBytes: Long
    )

    data class LocalRootfsArchiveCandidate(
        val file: File,
        val sizeBytes: Long,
        val inferredDistroId: String
    )

    data class ProotCommandResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val durationMs: Long
    )

    enum class ArchiveCompression { GZIP, XZ, ZSTD, RAW_TAR }

    /**
     * Detects tar archive compression purely from stream header magic bytes
     * (`1F 8B` gzip, `FD 37 7A 58 5A 00` xz, `28 B5 2F FD` zstd) so `.tar.gz`/`.tar.xz`/`.tar.zst`
     * fallbacks extract seamlessly regardless of URL filename extension.
     */
    fun detectArchiveFormat(magic: ByteArray, length: Int, fileNameHint: String = ""): ArchiveCompression {
        if (length >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte()) {
            return ArchiveCompression.GZIP
        }
        if (length >= 6 &&
            magic[0] == 0xFD.toByte() && magic[1] == '7'.code.toByte() &&
            magic[2] == 'z'.code.toByte() && magic[3] == 'X'.code.toByte() &&
            magic[4] == 'Z'.code.toByte() && magic[5] == 0x00.toByte()
        ) {
            return ArchiveCompression.XZ
        }
        if (length >= 4 &&
            magic[0] == 0x28.toByte() && magic[1] == 0xB5.toByte() &&
            magic[2] == 0x2F.toByte() && magic[3] == 0xFD.toByte()
        ) {
            return ArchiveCompression.ZSTD
        }
        val lower = fileNameHint.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".gz") || lower.endsWith(".tgz") -> ArchiveCompression.GZIP
            lower.endsWith(".xz") || lower.endsWith(".txz") -> ArchiveCompression.XZ
            lower.endsWith(".zst") || lower.endsWith(".tzst") -> ArchiveCompression.ZSTD
            else -> ArchiveCompression.RAW_TAR
        }
    }

    /**
     * Parses `https://images.linuxcontainers.org/meta/1.0/index-system` for the latest matching
     * `<distro>;<release>;arm64;default;<date>;<path>` entry and returns its full `rootfs.tar.xz` URL.
     */
    fun parseLxcIndexUrl(indexText: String, distro: String, release: String, arch: String = "arm64", variant: String = "default"): String? {
        val candidates = indexText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                val parts = line.split(";")
                if (parts.size >= 6 &&
                    parts[0].equals(distro, ignoreCase = true) &&
                    parts[1].equals(release, ignoreCase = true) &&
                    parts[2].equals(arch, ignoreCase = true) &&
                    parts[3].equals(variant, ignoreCase = true)
                ) {
                    val buildStamp = parts[4]
                    val relPath = parts[5].trimStart('/').trimEnd('/')
                    buildStamp to "https://images.linuxcontainers.org/$relPath/rootfs.tar.xz"
                } else null
            }
            .sortedByDescending { it.first }
            .toList()
        return candidates.firstOrNull()?.second
    }

    /**
     * Parses Alpine Linux's `latest-releases.yaml` for the newest `alpine-minirootfs-*-aarch64.tar.gz`.
     */
    fun parseAlpineLatestReleaseUrl(yamlText: String): String? {
        val fileRegex = Regex("""file:\s*(alpine-minirootfs-[0-9.]+-aarch64\.tar\.gz)""")
        val match = fileRegex.find(yamlText)?.groupValues?.getOrNull(1) ?: return null
        return "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/$match"
    }

    fun resolveRootfsCandidateUrl(rawUrl: String, distroId: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return trimmed
        if (trimmed.startsWith("lxc://", ignoreCase = true) ||
            trimmed.contains("images.linuxcontainers.org/meta/1.0/index-system", ignoreCase = true)
        ) {
            val lxcSpec = if (trimmed.startsWith("lxc://", ignoreCase = true)) {
                val parts = trimmed.removePrefix("lxc://").split('/').filter { it.isNotBlank() }
                (parts.getOrNull(0) to parts.getOrNull(1))
            } else {
                when (distroId) {
                    "fedora_41" -> "fedora" to "44"
                    "kali_rolling" -> "kali" to "current"
                    "debian_13" -> "debian" to "trixie"
                    "debian_12" -> "debian" to "bookworm"
                    "ubuntu_26_04" -> "ubuntu" to "resolute"
                    "ubuntu_24_04" -> "ubuntu" to "noble"
                    "alpine_3_21" -> "alpine" to "3.21"
                    else -> null to null
                }
            }
            val lxcDistro = lxcSpec.first
            val lxcRelease = lxcSpec.second
            if (!lxcDistro.isNullOrBlank() && !lxcRelease.isNullOrBlank()) {
                val indexText = fetchSmallTextUrl("https://images.linuxcontainers.org/meta/1.0/index-system")
                val resolved = parseLxcIndexUrl(indexText, lxcDistro, lxcRelease)
                    ?: if (lxcDistro.equals("fedora", ignoreCase = true)) {
                        listOf("44", "43", "42", "41").firstNotNullOfOrNull { rel ->
                            parseLxcIndexUrl(indexText, "fedora", rel)
                        }
                    } else null
                if (!resolved.isNullOrBlank()) return resolved
            }
            throw IllegalStateException("LXC index did not contain arm64/default rootfs for $distroId ($trimmed)")
        }
        if (trimmed.endsWith("latest-releases.yaml", ignoreCase = true)) {
            val yamlText = fetchSmallTextUrl(trimmed)
            return parseAlpineLatestReleaseUrl(yamlText)
                ?: throw IllegalStateException("Unable to parse latest Alpine release from $trimmed")
        }
        return trimmed
    }

    private fun fetchSmallTextUrl(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SnapVM-Studio/2.0 (Android; aarch64)")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} from $url")
            }
            return resp.body?.string() ?: throw IllegalStateException("Empty response from $url")
        }
    }

    val DISTRO_CATALOG: List<LinuxDistroSpec> = listOf(
        LinuxDistroSpec(
            id = "alpine_3_21",
            displayName = "Alpine Linux (Fast Default)",
            version = "latest-stable",
            pkgManager = PackageManagerKind.APK,
            rootfsUrlArm64 = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/latest-releases.yaml",
            fallbackUrlsArm64 = listOf(
                "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-3.21.3-aarch64.tar.gz",
                "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.6-aarch64.tar.gz",
                "lxc://alpine/3.21"
            ),
            approxSizeMb = 4,
            description = "Official Alpine ARM64 rootfs expanded into a full desktop & workstation environment via batched apk installs.",
            defaultShell = "/bin/sh"
        ),
        LinuxDistroSpec(
            id = "debian_13",
            displayName = "Debian 13 Trixie",
            version = "13 (Trixie)",
            pkgManager = PackageManagerKind.APT,
            rootfsUrlArm64 = "https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/dist-arm64v8/trixie/oci/blobs/rootfs.tar.gz",
            fallbackUrlsArm64 = listOf(
                "lxc://debian/trixie",
                "https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/dist-arm64v8/bookworm/oci/blobs/rootfs.tar.gz",
                "lxc://debian/bookworm"
            ),
            approxSizeMb = 48,
            description = "Full ARM64 Debian Trixie rootfs ideal for XFCE4 desktop, Firefox, LibreOffice, and compilers."
        ),
        LinuxDistroSpec(
            id = "debian_12",
            displayName = "Debian 12 Bookworm",
            version = "12 (Bookworm)",
            pkgManager = PackageManagerKind.APT,
            rootfsUrlArm64 = "https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/dist-arm64v8/bookworm/oci/blobs/rootfs.tar.gz",
            fallbackUrlsArm64 = listOf(
                "lxc://debian/bookworm",
                "https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/dist-arm64v8/trixie/oci/blobs/rootfs.tar.gz",
                "lxc://debian/trixie"
            ),
            approxSizeMb = 46,
            description = "Rock-solid Debian 12 Bookworm ARM64 LTS rootfs with broad package compatibility."
        ),
        LinuxDistroSpec(
            id = "ubuntu_26_04",
            displayName = "Ubuntu 26.04 LTS (Resolute)",
            version = "26.04 LTS",
            pkgManager = PackageManagerKind.APT,
            rootfsUrlArm64 = "https://cdimage.ubuntu.com/ubuntu-base/releases/resolute/release/ubuntu-base-26.04-base-arm64.tar.gz",
            fallbackUrlsArm64 = listOf(
                "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/ubuntu-base-26.04-base-arm64.tar.gz",
                "lxc://ubuntu/resolute",
                "https://cdimage.ubuntu.com/ubuntu-base/releases/noble/release/ubuntu-base-24.04.3-base-arm64.tar.gz",
                "https://cdimage.ubuntu.com/ubuntu-base/releases/noble/release/ubuntu-base-24.04.4-base-arm64.tar.gz",
                "lxc://ubuntu/noble",
                "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-arm64-root.tar.xz"
            ),
            approxSizeMb = 36,
            description = "Latest Ubuntu 26.04 LTS arm64 base rootfs with APT, Python, Node.js, and XFCE4/LXQt."
        ),
        LinuxDistroSpec(
            id = "ubuntu_24_04",
            displayName = "Ubuntu 24.04 LTS (Noble)",
            version = "24.04.3 LTS",
            pkgManager = PackageManagerKind.APT,
            rootfsUrlArm64 = "https://cdimage.ubuntu.com/ubuntu-base/releases/noble/release/ubuntu-base-24.04.3-base-arm64.tar.gz",
            fallbackUrlsArm64 = listOf(
                "https://cdimage.ubuntu.com/ubuntu-base/releases/noble/release/ubuntu-base-24.04.4-base-arm64.tar.gz",
                "lxc://ubuntu/noble",
                "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-arm64-root.tar.xz",
                "https://cdimage.ubuntu.com/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-arm64.tar.gz"
            ),
            approxSizeMb = 34,
            description = "Official Ubuntu LTS arm64 base rootfs with APT, Python, Node.js, llama.cpp, and XFCE4/LXQt."
        ),
        LinuxDistroSpec(
            id = "arch_linux",
            displayName = "Arch Linux ARM",
            version = "Rolling",
            pkgManager = PackageManagerKind.PACMAN,
            rootfsUrlArm64 = "https://ca.us.mirror.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz",
            fallbackUrlsArm64 = listOf(
                "lxc://archlinux/current"
            ),
            approxSizeMb = 540,
            description = "Rolling-release ARM64 Linux with pacman and latest upstream toolchains."
        ),
        LinuxDistroSpec(
            id = "fedora_41",
            displayName = "Fedora Workstation ARM64",
            version = "44 / 43 (ARM64)",
            pkgManager = PackageManagerKind.DNF,
            rootfsUrlArm64 = "lxc://fedora/44",
            fallbackUrlsArm64 = listOf(
                "https://download.fedoraproject.org/pub/fedora/linux/releases/44/Container/aarch64/images/Fedora-Container-Base-Generic-44-1.7.aarch64.oci.tar.xz",
                "https://download.fedoraproject.org/pub/fedora/linux/releases/43/Container/aarch64/images/Fedora-Container-Base-Generic-43-1.6.aarch64.oci.tar.xz",
                "lxc://fedora/43"
            ),
            approxSizeMb = 62,
            description = "Modern Fedora ARM64 rootfs resolved via dynamic LXC index / OCI fallback with DNF and dev toolchains."
        ),
        LinuxDistroSpec(
            id = "kali_rolling",
            displayName = "Kali Linux ARM64",
            version = "Rolling",
            pkgManager = PackageManagerKind.APT,
            rootfsUrlArm64 = "https://kali.download/nethunter-images/current/rootfs/kali-nethunter-rootfs-full-arm64.tar.xz",
            fallbackUrlsArm64 = listOf(
                "https://kali.download/nethunter-images/current/rootfs/kali-nethunter-rootfs-minimal-arm64.tar.xz",
                "lxc://kali/current"
            ),
            approxSizeMb = 1750,
            description = "Full Kali Linux ARM64 NetHunter rootfs with complete security toolset, APT metapackages, and full desktop support."
        ),
        LinuxDistroSpec(
            id = "custom_local",
            displayName = "Custom Imported Linux Rootfs",
            version = "Local Archive",
            pkgManager = PackageManagerKind.APT,
            rootfsUrlArm64 = "",
            approxSizeMb = 120,
            description = "XoDos-style offline ARM64 rootfs imported from any local .tar.xz or .tar.gz archive."
        )
    )

    fun snapLinuxRoot(filesDir: File): File = File(filesDir, ROOTFS_DIR_NAME).apply { mkdirs() }

    fun snapLinuxContainersRoot(filesDir: File): File = File(filesDir, CONTAINERS_DIR_NAME).apply { mkdirs() }

    fun containerDir(filesDir: File, containerId: String): File =
        File(snapLinuxContainersRoot(filesDir), sanitizeContainerId(containerId))

    fun containerRootfsDir(filesDir: File, containerId: String): File =
        File(containerDir(filesDir, containerId), "rootfs")

    fun rootfsCacheDir(filesDir: File): File = File(filesDir, ROOTFS_CACHE_DIR_NAME).apply { mkdirs() }

    fun snapLinuxBinDir(filesDir: File): File = File(filesDir, BIN_DIR_NAME).apply { mkdirs() }

    fun distroRootDir(filesDir: File, distroId: String): File =
        File(snapLinuxRoot(filesDir), distroId)

    fun sanitizeContainerId(raw: String): String {
        val cleaned = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_', '-')
            .take(40)
        return cleaned.ifBlank { "linux_container" }
    }

    fun generateUniqueContainerId(filesDir: File, baseName: String, distroId: String): String {
        val base = sanitizeContainerId(baseName.ifBlank { distroId })
        val root = snapLinuxContainersRoot(filesDir)
        if (!File(root, base).exists()) return base
        var idx = 2
        while (File(root, "${base}_$idx").exists()) idx++
        return "${base}_$idx"
    }

    fun findCachedRootfsTarball(filesDir: File, distroId: String): File? {
        val dir = rootfsCacheDir(filesDir)
        val candidates = listOf(
            File(dir, "${distroId}_arm64.tar.xz"),
            File(dir, "${distroId}_arm64.tar.gz"),
            File(dir, "${distroId}_arm64.tar")
        )
        return candidates.firstOrNull { it.isFile && it.length() > 64 * 1024L }
    }

    fun cacheRootfsTarball(filesDir: File, distroId: String, sourceArchive: File, ext: String): File {
        val cleanExt = when {
            ext.endsWith("xz", ignoreCase = true) -> "tar.xz"
            ext.endsWith("gz", ignoreCase = true) -> "tar.gz"
            else -> "tar"
        }
        val dest = File(rootfsCacheDir(filesDir), "${distroId}_arm64.$cleanExt")
        val part = File(rootfsCacheDir(filesDir), "${distroId}_arm64.$cleanExt.part")
        sourceArchive.copyTo(part, overwrite = true)
        atomicMoveFile(part, dest)
        return dest
    }

    /**
     * Locates a verified ARM64 (`EM_AARCH64`) `proot` binary in priority order (zero download):
     * 1. Bundled `nativeLibraryDir/libproot.so` or `nativeLibraryDir/proot`
     * 2. Local installed `filesDir/snaplinux_bin/proot`
     */
    fun findProotBinary(filesDir: File, nativeLibraryDir: String? = null): File? {
        if (!nativeLibraryDir.isNullOrBlank()) {
            val bundledCandidates = listOf(
                File(nativeLibraryDir, "libproot.so"),
                File(nativeLibraryDir, "proot")
            )
            for (candidate in bundledCandidates) {
                if (isValidArm64ElfBinary(candidate)) {
                    return candidate
                }
            }
        }
        val localBin = File(snapLinuxBinDir(filesDir), "proot")
        if (isValidArm64ElfBinary(localBin)) {
            localBin.setExecutable(true, false)
            runCatching { Os.chmod(localBin.absolutePath, 0x1ED /* 0755 */) }
            return localBin
        }
        return null
    }

    fun hasElfMagic(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 4L) return@runCatching false
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(4)
            val n = fis.read(hdr)
            n == 4 && hdr[0] == 0x7F.toByte() && hdr[1] == 'E'.code.toByte() &&
                hdr[2] == 'L'.code.toByte() && hdr[3] == 'F'.code.toByte()
        }
    }.getOrDefault(false)

    /**
     * Validates that [file] is a real 64-bit little-endian ARM64 ELF binary:
     * - Regular file with at least 64 bytes (minimum ELF64 header)
     * - ELF magic `0x7F 'E' 'L' 'F'`
     * - `EI_CLASS == 2` (`ELFCLASS64`)
     * - `EI_DATA == 1` (`ELFDATA2LSB`)
     * - `e_machine == 183` (`0x00B7`, `EM_AARCH64`)
     */
    fun isValidArm64ElfBinary(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 64L) return@runCatching false
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(20)
            var totalRead = 0
            while (totalRead < hdr.size) {
                val n = fis.read(hdr, totalRead, hdr.size - totalRead)
                if (n <= 0) break
                totalRead += n
            }
            if (totalRead < 20) return@runCatching false
            val magicOk = hdr[0] == 0x7F.toByte() &&
                hdr[1] == 'E'.code.toByte() &&
                hdr[2] == 'L'.code.toByte() &&
                hdr[3] == 'F'.code.toByte()
            val class64 = hdr[4] == 2.toByte()
            val littleEndian = hdr[5] == 1.toByte()
            val eMachine = (hdr[18].toInt() and 0xFF) or ((hdr[19].toInt() and 0xFF) shl 8)
            magicOk && class64 && littleEndian && eMachine == ELF_MACHINE_AARCH64
        }
    }.getOrDefault(false)

    /**
     * Pure-Kotlin parser for GitHub Releases API JSON (`assets` array) that selects the best
     * ARM64 (`aarch64` / `arm64`) `.zip`, `.tar.*`, or raw binary asset `(name to browser_download_url)`.
     * Ignores nested object fields (such as `uploader.name`), checksums, signatures, and non-ARM64 arches.
     */
    fun selectArm64ProotAssetFromReleaseJson(releaseJson: String): Pair<String, String>? {
        val assets = parseGitHubReleaseAssets(releaseJson)
        if (assets.isEmpty()) return null

        val disallowedSuffixes = listOf(
            ".sha256", ".sha512", ".md5", ".sig", ".asc", ".txt", ".json", ".deb", ".rpm", ".apk", ".sum"
        )
        val disallowedArchTokens = listOf(
            "x86_64", "amd64", "i686", "i386", "win32", "win64", "armv7", "armhf",
            "armeabi", "arm32", "mips", "riscv", "ppc64", "s390", "darwin", "macos"
        )

        val candidates = assets.mapNotNull { (name, url) ->
            val lowName = name.lowercase(Locale.ROOT)
            val lowUrl = url.lowercase(Locale.ROOT)
            if (!lowUrl.startsWith("https://") && !lowUrl.startsWith("http://")) return@mapNotNull null
            if (disallowedSuffixes.any { lowName.endsWith(it) }) return@mapNotNull null
            if (disallowedArchTokens.any { lowName.contains(it) }) return@mapNotNull null
            val hasArm64 = lowName.contains("aarch64") || lowName.contains("arm64") ||
                lowUrl.contains("aarch64") || lowUrl.contains("arm64")
            if (!hasArm64) return@mapNotNull null

            var score = 0
            if (lowName.contains("android") || lowName.contains("ndk") || lowName.contains("bionic")) score += 40
            if (lowName.contains("proot")) score += 30
            if (lowName.endsWith(".zip")) score += 25
            else if (!lowName.contains('.')) score += 22
            else if (lowName.endsWith(".tar.gz") || lowName.endsWith(".tgz") || lowName.endsWith(".tar.xz") || lowName.endsWith(".txz")) score += 15
            if (lowName.contains("static")) score += 10
            if (lowName.contains("aarch64") || lowName.contains("arm64")) score += 10
            Triple(name, url, score)
        }
        val best = candidates.maxByOrNull { it.third } ?: return null
        return best.first to best.second
    }

    private fun parseGitHubReleaseAssets(json: String): List<Pair<String, String>> {
        val assetsKeyIdx = json.indexOf("\"assets\"")
        if (assetsKeyIdx < 0) return emptyList()
        val arrayStart = json.indexOf('[', assetsKeyIdx + 8)
        if (arrayStart < 0) return emptyList()

        val result = mutableListOf<Pair<String, String>>()
        var i = arrayStart + 1
        val len = json.length
        var inString = false
        var escape = false
        var arrayDepth = 1
        var objDepth = 0
        var currentObjStart = -1

        while (i < len && arrayDepth > 0) {
            val c = json[i]
            if (inString) {
                if (escape) {
                    escape = false
                } else if (c == '\\') {
                    escape = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '[' -> if (objDepth == 0) arrayDepth++
                    ']' -> if (objDepth == 0) arrayDepth--
                    '{' -> {
                        if (objDepth == 0) currentObjStart = i
                        objDepth++
                    }
                    '}' -> {
                        objDepth--
                        if (objDepth == 0 && currentObjStart >= 0) {
                            val objSlice = json.substring(currentObjStart, i + 1)
                            val name = extractTopLevelJsonStringField(objSlice, "name")
                            val url = extractTopLevelJsonStringField(objSlice, "browser_download_url")
                            if (!name.isNullOrBlank() && !url.isNullOrBlank()) {
                                result += (name to url)
                            }
                            currentObjStart = -1
                        }
                    }
                }
            }
            i++
        }
        return result
    }

    private fun extractTopLevelJsonStringField(objJson: String, fieldName: String): String? {
        var i = 0
        val len = objJson.length
        var depth = 0
        while (i < len) {
            val c = objJson[i]
            when (c) {
                '{' -> {
                    depth++
                    i++
                }
                '}' -> {
                    depth--
                    i++
                }
                '"' -> {
                    val (str, nextIdx) = readJsonString(objJson, i)
                    i = nextIdx
                    if (depth == 1) {
                        var j = i
                        while (j < len && objJson[j].isWhitespace()) j++
                        if (j < len && objJson[j] == ':') {
                            j++
                            while (j < len && objJson[j].isWhitespace()) j++
                            if (str == fieldName && j < len && objJson[j] == '"') {
                                val (value, _) = readJsonString(objJson, j)
                                return value
                            }
                        }
                    }
                }
                else -> i++
            }
        }
        return null
    }

    private fun readJsonString(json: String, startQuoteIdx: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = startQuoteIdx + 1
        val len = json.length
        while (i < len) {
            val c = json[i]
            if (c == '\\' && i + 1 < len) {
                val next = json[i + 1]
                when (next) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(next)
                }
                i += 2
            } else if (c == '"') {
                return sb.toString() to (i + 1)
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString() to len
    }

    private fun atomicMoveFile(srcPart: File, dest: File) {
        dest.parentFile?.mkdirs()
        val moved = runCatching {
            Files.move(
                srcPart.toPath(),
                dest.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
            true
        }.getOrDefault(false)
        if (!moved) {
            val renamed = srcPart.renameTo(dest)
            if (!renamed) {
                srcPart.copyTo(dest, overwrite = true)
                srcPart.delete()
            }
        }
    }

    private fun chmodExecutable755(file: File) {
        file.setExecutable(true, false)
        runCatching { Os.chmod(file.absolutePath, 0x1ED /* 0755 */) }
    }

    private fun classifyProotArchiveEntry(entryPath: String): String? {
        val base = entryPath.trimEnd('/').substringAfterLast('/')
        if (base.isEmpty() || base.contains("..")) return null
        val low = base.lowercase(Locale.ROOT)
        return when {
            low == "proot" || low == "libproot.so" ||
                (low.startsWith("proot") && !low.endsWith(".so") && !low.contains("loader") && !low.endsWith(".txt") && !low.endsWith(".md")) ->
                "proot"
            low == "loader" || low == "loader32" || low == "libproot-loader.so" || low == "libproot-loader32.so" ->
                base
            low.startsWith("libtalloc") || low.endsWith(".so") || low.contains(".so.") ->
                base
            else -> null
        }
    }

    /**
     * Installs ARM64 `proot` (plus optional `loader` / `libtalloc*` companion files) from a staged
     * `.part` file (`.zip`, `.tar.*`, or raw ELF64 binary) into [binDir] using atomic `.part` -> rename.
     * Rejects non-ELF and non-`EM_AARCH64` binaries without leaving 0-byte or HTML files behind.
     */
    fun extractAndInstallProotFromArchiveOrBinary(
        stagedPartFile: File,
        assetName: String,
        binDir: File,
        onLog: (String) -> Unit = {}
    ): File {
        if (!stagedPartFile.isFile || stagedPartFile.length() == 0L) {
            throw IllegalStateException("Staged proot download is empty (0 bytes)")
        }
        binDir.mkdirs()
        val magic = ByteArray(6)
        val readMagic = FileInputStream(stagedPartFile).use { it.read(magic) }
        val isZip = readMagic >= 4 &&
            magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte() &&
            magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()
        val isGzip = readMagic >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte()
        val isXz = readMagic >= 6 &&
            magic[0] == 0xFD.toByte() && magic[1] == '7'.code.toByte() &&
            magic[2] == 'z'.code.toByte() && magic[3] == 'X'.code.toByte() &&
            magic[4] == 'Z'.code.toByte() && magic[5] == 0x00.toByte()
        val lowAsset = assetName.lowercase(Locale.ROOT)
        val isTar = isGzip || isXz || lowAsset.endsWith(".tar") || lowAsset.endsWith(".tar.gz") ||
            lowAsset.endsWith(".tgz") || lowAsset.endsWith(".tar.xz") || lowAsset.endsWith(".txz")

        val prootTarget = File(binDir, "proot")
        val prootStaging = File(binDir, "proot.staging.part")
        val companionParts = mutableListOf<Pair<File, File>>()
        val copyBuf = ByteArray(32 * 1024)

        try {
            when {
                isZip -> {
                    var foundProot = false
                    ZipInputStream(BufferedInputStream(FileInputStream(stagedPartFile))).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val classified = classifyProotArchiveEntry(entry.name)
                                if (classified == "proot") {
                                    FileOutputStream(prootStaging).use { fos ->
                                        var n = zis.read(copyBuf)
                                        while (n > 0) {
                                            fos.write(copyBuf, 0, n)
                                            n = zis.read(copyBuf)
                                        }
                                    }
                                    if (isValidArm64ElfBinary(prootStaging)) {
                                        foundProot = true
                                    } else {
                                        prootStaging.delete()
                                    }
                                } else if (classified != null) {
                                    val cPart = File(binDir, "$classified.staging.part")
                                    FileOutputStream(cPart).use { fos ->
                                        var n = zis.read(copyBuf)
                                        while (n > 0) {
                                            fos.write(copyBuf, 0, n)
                                            n = zis.read(copyBuf)
                                        }
                                    }
                                    if (hasElfMagic(cPart)) {
                                        companionParts += (cPart to File(binDir, classified))
                                    } else {
                                        cPart.delete()
                                    }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                    if (!foundProot || !isValidArm64ElfBinary(prootStaging)) {
                        throw IllegalStateException("ZIP archive '$assetName' did not contain a valid ARM64 ELF64 proot binary")
                    }
                }
                isTar -> {
                    var foundProot = false
                    val rawIn = BufferedInputStream(FileInputStream(stagedPartFile), 64 * 1024)
                    val decomp: InputStream = when {
                        isGzip -> GZIPInputStream(rawIn, 64 * 1024)
                        isXz -> XZCompressorInputStream(rawIn)
                        else -> rawIn
                    }
                    TarArchiveInputStream(decomp).use { tar ->
                        var entry = tar.nextEntry
                        while (entry != null) {
                            if (entry.isFile) {
                                val classified = classifyProotArchiveEntry(entry.name)
                                if (classified == "proot") {
                                    FileOutputStream(prootStaging).use { fos ->
                                        var n = tar.read(copyBuf)
                                        while (n > 0) {
                                            fos.write(copyBuf, 0, n)
                                            n = tar.read(copyBuf)
                                        }
                                    }
                                    if (isValidArm64ElfBinary(prootStaging)) {
                                        foundProot = true
                                    } else {
                                        prootStaging.delete()
                                    }
                                } else if (classified != null) {
                                    val cPart = File(binDir, "$classified.staging.part")
                                    FileOutputStream(cPart).use { fos ->
                                        var n = tar.read(copyBuf)
                                        while (n > 0) {
                                            fos.write(copyBuf, 0, n)
                                            n = tar.read(copyBuf)
                                        }
                                    }
                                    if (hasElfMagic(cPart)) {
                                        companionParts += (cPart to File(binDir, classified))
                                    } else {
                                        cPart.delete()
                                    }
                                }
                            }
                            entry = tar.nextEntry
                        }
                    }
                    if (!foundProot || !isValidArm64ElfBinary(prootStaging)) {
                        throw IllegalStateException("Tar archive '$assetName' did not contain a valid ARM64 ELF64 proot binary")
                    }
                }
                else -> {
                    if (!isValidArm64ElfBinary(stagedPartFile)) {
                        throw IllegalStateException(
                            "Downloaded proot '$assetName' failed ARM64 ELF64 (EM_AARCH64) validation (${stagedPartFile.length()} bytes)"
                        )
                    }
                    stagedPartFile.copyTo(prootStaging, overwrite = true)
                }
            }

            for ((cPart, cDest) in companionParts) {
                chmodExecutable755(cPart)
                atomicMoveFile(cPart, cDest)
                chmodExecutable755(cDest)
                onLog("[PROOT] Installed companion binary/lib: ${cDest.name} (${cDest.length() / 1024} KB)")
            }

            chmodExecutable755(prootStaging)
            atomicMoveFile(prootStaging, prootTarget)
            chmodExecutable755(prootTarget)
            if (!isValidArm64ElfBinary(prootTarget)) {
                runCatching { prootTarget.delete() }
                throw IllegalStateException("Final proot binary failed post-install ARM64 ELF64 check")
            }
            return prootTarget
        } catch (t: Throwable) {
            runCatching { prootStaging.delete() }
            companionParts.forEach { (cPart, _) -> runCatching { cPart.delete() } }
            throw t
        }
    }

    /**
     * Multi-source ARM64 PRoot resolver running strictly on `Dispatchers.IO`:
     * 1. Local bundled check (`nativeLibraryDir/libproot.so`, `nativeLibraryDir/proot`, or `filesDir/snaplinux_bin/proot`)
     *    passing ELF magic + `EM_AARCH64` check (zero download).
     * 2. Primary GitHub Releases API (`ahmed-alnassif/proot` Android NDK static ARM64 build).
     * 3. Fallback GitHub Releases API (`proot-me/proot`) or local user import via [importLocalProotUri].
     */
    suspend fun ensureArm64ProotBinary(
        context: Context,
        onLog: (String) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        // Priority 1: Local bundled or already-installed verified ARM64 ELF64 proot
        val existing = findProotBinary(context.filesDir, context.applicationInfo?.nativeLibraryDir)
        if (existing != null) {
            onLog("[PROOT] Using verified local ARM64 PRoot binary: ${existing.absolutePath} (${existing.length() / 1024} KB)")
            return@withContext Result.success(existing)
        }

        // Remove any corrupt/0-byte/HTML leftover from earlier failed downloads
        val binDir = snapLinuxBinDir(context.filesDir)
        val staleTarget = File(binDir, "proot")
        if (staleTarget.exists() && !isValidArm64ElfBinary(staleTarget)) {
            runCatching { staleTarget.delete() }
        }

        val releaseSources = listOf(
            "Primary Android NDK GitHub Releases (ahmed-alnassif/proot)" to PRIMARY_PROOT_RELEASE_API,
            "Fallback GitHub Releases (proot-me/proot)" to FALLBACK_PROOT_RELEASE_API
        )

        var lastErr: Throwable? = null
        for ((label, apiUrl) in releaseSources) {
            val partFile = File(context.cacheDir, "proot_arm64_${System.nanoTime()}.part")
            val attempt = runCatching {
                onLog("[PROOT] Querying $label: $apiUrl ...")
                val releaseJson = fetchGitHubReleaseJson(apiUrl)
                val (assetName, downloadUrl) = selectArm64ProotAssetFromReleaseJson(releaseJson)
                    ?: throw IllegalStateException("No ARM64/aarch64 asset found in $apiUrl release metadata")
                onLog("[PROOT] Resolved ARM64 asset '$assetName' -> $downloadUrl")
                downloadUrlToFile(downloadUrl, partFile) { bytes, total ->
                    if (total > 0L && bytes == total) {
                        onLog("[PROOT] Downloaded $assetName (${bytes / 1024} KB)")
                    }
                }
                val installed = extractAndInstallProotFromArchiveOrBinary(
                    stagedPartFile = partFile,
                    assetName = assetName,
                    binDir = binDir,
                    onLog = onLog
                )
                installed
            }
            runCatching { partFile.delete() }
            if (attempt.isSuccess) {
                val bin = attempt.getOrThrow()
                onLog("[PROOT] Installed verified ARM64 proot (${bin.length() / 1024} KB, EM_AARCH64, chmod 755)")
                return@withContext Result.success(bin)
            } else {
                lastErr = attempt.exceptionOrNull()
                onLog("[PROOT] $label failed: ${lastErr?.message}")
            }
        }

        Result.failure(
            IllegalStateException(
                "Unable to provision ARM64 proot binary (${lastErr?.message ?: "all release sources failed"}). " +
                    "You can import a local ARM64 proot binary or .zip using 'Import Local PRoot'."
            )
        )
    }

    /**
     * Compatibility entry point delegating directly to [ensureArm64ProotBinary].
     */
    suspend fun ensureProotBinary(
        context: Context,
        onLog: (String) -> Unit = {}
    ): Result<File> = ensureArm64ProotBinary(context, onLog)

    /**
     * Imports a user-selected local ARM64 `proot` binary or `.zip`/`.tar.*` archive via Android SAF
     * strictly on `Dispatchers.IO`, verifying ELF64 `EM_AARCH64` and installing atomically.
     */
    suspend fun importLocalProotUri(
        context: Context,
        uri: Uri,
        displayName: String,
        onLog: (String) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        val partFile = File(context.cacheDir, "proot_import_${System.nanoTime()}.part")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open selected PRoot file URI"))
            input.use { src ->
                FileOutputStream(partFile).use { dst ->
                    src.copyTo(dst, bufferSize = 32 * 1024)
                }
            }
            val installed = extractAndInstallProotFromArchiveOrBinary(
                stagedPartFile = partFile,
                assetName = displayName,
                binDir = snapLinuxBinDir(context.filesDir),
                onLog = onLog
            )
            onLog("[PROOT] Imported verified local ARM64 proot (${installed.length() / 1024} KB, chmod 755)")
            Result.success(installed)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Result.failure(t)
        } finally {
            runCatching { partFile.delete() }
        }
    }

    private fun fetchGitHubReleaseJson(apiUrl: String): String {
        val req = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SnapVM-Studio/2.0 (Android; aarch64)")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val code = resp.code
            return when {
                code in 200..299 -> {
                    resp.body?.string() ?: throw IllegalStateException("Empty GitHub release response from $apiUrl")
                }
                code == 403 || code == 429 -> {
                    throw IllegalStateException("HTTP $code (GitHub API rate limit or forbidden) from $apiUrl")
                }
                else -> {
                    throw IllegalStateException("HTTP $code from $apiUrl")
                }
            }
        }
    }

    /**
     * Checks whether a distro rootfs directory contains real Linux rootfs binaries (not an empty skeleton).
     */
    fun hasRealRootfsContent(distroRoot: File): Boolean {
        if (!distroRoot.isDirectory) return false
        val probeFiles = listOf(
            File(distroRoot, "bin/sh"),
            File(distroRoot, "usr/bin/sh"),
            File(distroRoot, "bin/busybox"),
            File(distroRoot, "usr/bin/env"),
            File(distroRoot, "bin/bash"),
            File(distroRoot, "usr/bin/bash"),
            File(distroRoot, "etc/os-release"),
            File(distroRoot, "etc/alpine-release"),
            File(distroRoot, "etc/debian_version")
        )
        return probeFiles.any { f ->
            runCatching { Files.isSymbolicLink(f.toPath()) }.getOrDefault(false) || (f.isFile && f.length() > 0L)
        }
    }

    /**
     * Auto-detects the package manager inside an extracted/imported rootfs directory.
     */
    fun detectPackageManager(distroRoot: File, fallback: PackageManagerKind = PackageManagerKind.APT): PackageManagerKind {
        return when {
            File(distroRoot, "sbin/apk").exists() || File(distroRoot, "etc/alpine-release").exists() -> PackageManagerKind.APK
            File(distroRoot, "usr/bin/apt-get").exists() || File(distroRoot, "etc/debian_version").exists() -> PackageManagerKind.APT
            File(distroRoot, "usr/bin/pacman").exists() || File(distroRoot, "etc/arch-release").exists() -> PackageManagerKind.PACMAN
            File(distroRoot, "usr/bin/dnf").exists() || File(distroRoot, "etc/fedora-release").exists() -> PackageManagerKind.DNF
            else -> fallback
        }
    }

    /**
     * Checks if a given executable binary exists inside the Linux rootfs (`/usr/bin`, `/bin`, `/usr/local/bin`, `/sbin`).
     * Preserves guest-absolute symlinks (which appear dangling on the Android host) while rejecting 0-byte truncated files.
     */
    fun hasGuestBinary(distroRoot: File, binaryName: String): Boolean {
        val clean = binaryName.substringAfterLast('/')
        val searchDirs = listOf("usr/bin", "bin", "usr/local/bin", "usr/sbin", "sbin")
        return searchDirs.any { dir ->
            val f = File(distroRoot, "$dir/$clean")
            runCatching { Files.isSymbolicLink(f.toPath()) }.getOrDefault(false) || (f.isFile && f.length() > 0L)
        }
    }

    fun listInstalledDistros(filesDir: File): List<InstalledSnapLinuxInstance> {
        val installed = mutableListOf<InstalledSnapLinuxInstance>()

        // 1. Multi-Container SnapLinux instances under filesDir/snaplinux_containers/<id>/rootfs + config.json
        val containersRoot = snapLinuxContainersRoot(filesDir)
        containersRoot.listFiles()?.filter { it.isDirectory }?.forEach { cDir ->
            val rootfs = File(cDir, "rootfs")
            val meta = File(rootfs, ".snaplinux_meta")
            if (!rootfs.isDirectory || (!meta.isFile && !hasRealRootfsContent(rootfs))) return@forEach
            val loadedCfg = SnapLinuxContainerConfigStore.loadConfig(cDir)
            val props = readMetaProps(meta)
            val distroId = loadedCfg?.distroId ?: props["distro"] ?: cDir.name
            val matchedCatalog = DISTRO_CATALOG.firstOrNull { it.id == distroId }
            val detectedPm = detectPackageManager(rootfs, matchedCatalog?.pkgManager ?: PackageManagerKind.APT)
            val spec = matchedCatalog?.copy(pkgManager = detectedPm) ?: LinuxDistroSpec(
                id = distroId,
                displayName = props["displayName"] ?: loadedCfg?.name ?: cDir.name.replace('_', ' '),
                version = props["version"] ?: "Container Rootfs",
                pkgManager = detectedPm,
                rootfsUrlArm64 = "",
                approxSizeMb = 0,
                description = "Independent SnapLinux ARM64 PRoot Container",
                defaultShell = if (hasGuestBinary(rootfs, "bash")) "/bin/bash" else "/bin/sh"
            )
            val cfg = loadedCfg ?: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = cDir.name,
                name = props["displayName"] ?: spec.displayName,
                distroId = spec.id,
                desktopProfileId = props["desktop"] ?: DesktopGuiProfile.XFCE_4_20.id,
                dpi = ((props["hidpiScale"]?.toFloatOrNull() ?: 1.25f) * 96f).toInt().coerceIn(96, 240),
                createdAtMs = props["createdAtMs"]?.toLongOrNull() ?: cDir.lastModified()
            )
            val (bytes, count) = measureRootfsQuick(rootfs)
            installed += InstalledSnapLinuxInstance(
                distro = spec,
                rootDir = rootfs,
                desktopProfile = cfg.desktopProfile,
                hidpiScale = cfg.hidpiScale,
                createdAtMs = cfg.createdAtMs,
                diskBytes = bytes,
                fileCount = count,
                containerId = cfg.containerId,
                containerDir = cDir,
                config = cfg
            )
        }

        // 2. Legacy single-instance SnapLinux directories under filesDir/snaplinux_rootfs/<distro_id>/
        val legacyRoot = snapLinuxRoot(filesDir)
        legacyRoot.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val meta = File(dir, ".snaplinux_meta")
            if (!meta.isFile && !hasRealRootfsContent(dir)) return@forEach
            val props = readMetaProps(meta)
            val matchedCatalog = DISTRO_CATALOG.firstOrNull { it.id == dir.name }
            val detectedPm = detectPackageManager(dir, matchedCatalog?.pkgManager ?: PackageManagerKind.APT)
            val spec = matchedCatalog?.copy(pkgManager = detectedPm) ?: LinuxDistroSpec(
                id = dir.name,
                displayName = props["displayName"] ?: dir.name.replace('_', ' '),
                version = props["version"] ?: "Local Rootfs",
                pkgManager = detectedPm,
                rootfsUrlArm64 = "",
                approxSizeMb = 0,
                description = "Imported ARM64 Linux PRoot rootfs",
                defaultShell = if (hasGuestBinary(dir, "bash")) "/bin/bash" else "/bin/sh"
            )
            val loadedCfg = SnapLinuxContainerConfigStore.loadConfig(dir)
            val profId = loadedCfg?.desktopProfileId ?: props["desktop"] ?: DesktopGuiProfile.XFCE_4_20.id
            val profile = DesktopGuiProfile.entries.firstOrNull { it.id == profId } ?: DesktopGuiProfile.XFCE_4_20
            val scale = loadedCfg?.hidpiScale ?: props["hidpiScale"]?.toFloatOrNull() ?: 1.25f
            val ts = loadedCfg?.createdAtMs ?: props["createdAtMs"]?.toLongOrNull() ?: dir.lastModified()
            val cfg = loadedCfg ?: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = dir.name,
                name = spec.displayName,
                distroId = spec.id,
                desktopProfileId = profile.id,
                dpi = (scale * 96f).toInt().coerceIn(96, 240),
                createdAtMs = ts
            )
            val (bytes, count) = measureRootfsQuick(dir)
            installed += InstalledSnapLinuxInstance(
                distro = spec,
                rootDir = dir,
                desktopProfile = profile,
                hidpiScale = scale,
                createdAtMs = ts,
                diskBytes = bytes,
                fileCount = count,
                containerId = cfg.containerId,
                containerDir = dir,
                config = cfg
            )
        }
        return installed.sortedWith(compareByDescending<InstalledSnapLinuxInstance> { it.isMultiContainer }.thenBy { it.displayTitle.lowercase(Locale.ROOT) })
    }

    private fun readMetaProps(meta: File): Map<String, String> = runCatching {
        if (meta.isFile) {
            meta.readLines().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0) line.substring(0, idx) to line.substring(idx + 1) else null
            }.toMap()
        } else emptyMap()
    }.getOrDefault(emptyMap())

    private fun measureRootfsQuick(dir: File): Pair<Long, Int> =
        RootfsSafeIo.measureDirectoryNoFollow(dir, maxDepth = 14)

    /**
     * Scans standard drop folders (`Downloads/SnapVM_Rootfs/` and `filesDir/SnapShared/Rootfs/`)
     * for XoDos-style local `.tar.xz`, `.tar.gz`, `.tgz`, or `.tar` rootfs archives.
     */
    fun scanLocalRootfsDropFolders(filesDir: File): List<LocalRootfsArchiveCandidate> {
        val folders = buildList {
            add(File(SnapShellEngine.sharedDir(filesDir), "Rootfs"))
            runCatching {
                val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (dl != null) add(File(dl, "SnapVM_Rootfs"))
            }
            add(File("/sdcard/Download/SnapVM_Rootfs"))
        }.distinctBy { it.absolutePath }

        val found = mutableListOf<LocalRootfsArchiveCandidate>()
        folders.forEach { folder ->
            if (!folder.isDirectory || !folder.canRead()) return@forEach
            folder.listFiles()?.filter { it.isFile && isSupportedRootfsArchiveName(it.name) }?.forEach { f ->
                found += LocalRootfsArchiveCandidate(
                    file = f,
                    sizeBytes = f.length(),
                    inferredDistroId = inferDistroIdFromFilename(f.name)
                )
            }
        }
        return found.distinctBy { it.file.absolutePath }.sortedBy { it.file.name }
    }

    fun isSupportedRootfsArchiveName(name: String): Boolean {
        val low = name.lowercase(Locale.ROOT)
        return low.endsWith(".tar.xz") || low.endsWith(".txz") ||
            low.endsWith(".tar.gz") || low.endsWith(".tgz") || low.endsWith(".tar")
    }

    fun inferDistroIdFromFilename(name: String): String {
        val low = name.lowercase(Locale.ROOT)
        return when {
            low.contains("alpine") -> "alpine_3_21"
            low.contains("debian") || low.contains("trixie") || low.contains("bookworm") -> "debian_13"
            low.contains("ubuntu") || low.contains("noble") || low.contains("jammy") -> "ubuntu_24_04"
            low.contains("fedora") -> "fedora_41"
            low.contains("kali") -> "kali_rolling"
            low.contains("void") -> "custom_void_linux"
            low.contains("archlinux") || low.contains("arch-linux") || Regex("""(^|[^a-z])arch([^a-z]|$)""").containsMatchIn(low) -> "arch_linux"
            else -> "custom_" + name.substringBefore('.').replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)
        }
    }

    internal fun isBionicOrHostLibPath(entry: String): Boolean {
        val norm = entry.trim().lowercase(Locale.ROOT)
        if (norm.isEmpty()) return true
        return norm.contains("bionic") ||
            norm.contains("bionic_arm64_sysroot") ||
            norm.contains("jnilibs") ||
            norm.contains("/data/data/") ||
            norm.contains("/data/user/") ||
            norm.contains("/data/app/") ||
            norm.startsWith("/system/") ||
            norm.startsWith("/vendor/") ||
            norm.startsWith("/apex/") ||
            norm.startsWith("/odm/")
    }

    internal fun sanitizeGuestLdLibraryPath(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val kept = raw.split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isBionicOrHostLibPath(it) }
            .distinct()
        return if (kept.isEmpty()) null else kept.joinToString(":")
    }

    /**
     * Builds the real PRoot invocation command targeting `DISPLAY=127.0.0.1:0` (SNAPVM-X11)
     * and `PULSE_SERVER=tcp:127.0.0.1:4713` (PulseAudio), with `/dev`, writable `/dev/shm`,
     * `/proc`, `/sys`, `<SnapShared>:/root/SnapShared`, `/mnt/WineDrives`, optional extra bind
     * mounts, and universal GPU/power/gaming environment variables.
     */
    fun buildProotCommand(
        prootBinary: File,
        filesDir: File,
        cacheDir: File,
        distroRoot: File,
        guestCommand: List<String>,
        extraEnv: Map<String, String> = emptyMap(),
        workDir: String = "/root",
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig? = null,
        isAdrenoGpu: Boolean = false,
        overrideForceNoSeccomp: Boolean = false,
        displayNumber: Int = 0,
        bypassEnvBinary: Boolean = false,
        isMaliGpu: Boolean = false
    ): Pair<List<String>, Map<String, String>> {
        val sharedHost = SnapShellEngine.sharedDir(filesDir).apply { mkdirs() }
        // Place PROOT_TMP_DIR under filesDir/proot_tmp (durable writable app-private storage) with 0777/0755 perms
        val prootTmp = File(filesDir, PROOT_TMP_SUBDIR).apply { mkdirs() }
        runCatching { Os.chmod(prootTmp.absolutePath, 0x1FF /* 0777 */) }
            .onFailure {
                prootTmp.setReadable(true, false)
                prootTmp.setWritable(true, false)
                prootTmp.setExecutable(true, false)
            }
        val shmKey = sanitizeContainerId(distroRoot.parentFile?.name?.takeIf { distroRoot.name == "rootfs" } ?: distroRoot.name)
        val prootShm = File(cacheDir, "$PROOT_SHM_SUBDIR/$shmKey").apply { mkdirs() }
        runCatching { Os.chmod(prootShm.absolutePath, 0x3FF /* 01777 */) }
        val wineDrivesHost = File(filesDir, "wine_drives_bridge").apply { mkdirs() }
        val winePrefixesHost = File(filesDir, "wine_prefixes_bridge").apply { mkdirs() }

        File(distroRoot, "root/SnapShared").mkdirs()
        File(distroRoot, "tmp").mkdirs()
        File(distroRoot, "var/tmp").mkdirs()
        File(distroRoot, "dev/shm").mkdirs()
        File(distroRoot, "mnt/WineDrives").mkdirs()
        File(distroRoot, "mnt/WinePrefixes").mkdirs()

        val mountSnapShared = config?.mountSnapShared ?: true
        val mountWineDrives = config?.mountWineDrives ?: true
        val pulseEnabled = config?.pulseAudioEnabled ?: true
        val vsyncEnabled = config?.vsyncEnabled ?: true
        val safeMode = config?.safeModeForced ?: false
        val gpuBackend = config?.gpuBackend ?: SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO

        val activeUser = config?.linuxUserName?.trim()?.takeIf { it.isNotBlank() && it != "root" }
            ?.let { SnapLinuxProcessAndSecurityEngine.sanitizeLinuxUsername(it) } ?: "root"
        val activeHome = if (activeUser == "root") "/root" else "/home/$activeUser"
        val envPairs = linkedMapOf(
            "HOME" to activeHome,
            "USER" to activeUser,
            "LOGNAME" to activeUser,
            "HOSTNAME" to (config?.hostname?.ifBlank { "snapos-linux" } ?: "snapos-linux"),
            "MESA_SHADER_CACHE_MAX_SIZE" to (config?.mesaShaderCacheMaxSize?.ifBlank { "512M" } ?: "512M"),
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "LC_ALL" to "C.UTF-8",
            "TMPDIR" to "/tmp",
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "DISPLAY" to "127.0.0.1:$displayNumber",
            "XDG_RUNTIME_DIR" to "/tmp/runtime-root",
            "XDG_DATA_DIRS" to "/root/.local/share:/usr/local/share:/usr/share",
            "XDG_CONFIG_DIRS" to "/etc/xdg",
            "XDG_CACHE_HOME" to "$activeHome/.cache",
            "MESA_SHADER_CACHE_DIR" to "$activeHome/.cache/mesa_shader_cache",
            "FONTCONFIG_CACHE_DIR" to "$activeHome/.cache/fontconfig",
            "DBUS_SESSION_BUS_ADDRESS" to "",
            "GSETTINGS_BACKEND" to "keyfile",
            "GDK_DISABLE_SHM" to "1",
            "GDK_CORE_DEVICE_EVENTS" to "1",
            "GTK_OVERLAY_SCROLLING" to "1",
            "NO_AT_BRIDGE" to "1",
            "MESA_GLTHREAD" to "true",
            "__GL_THREADED_OPTIMIZATIONS" to "1",
            "QT_XKB_CONFIG_ROOT" to "/usr/share/X11/xkb",
            "XKB_CONFIG_ROOT" to "/usr/share/X11/xkb",
            "QT_X11_NO_MITSHM" to "1",
            "SDL_VIDEODRIVER" to "x11",
            "MOZ_ENABLE_WAYLAND" to "0",
            "XCURSOR_THEME" to "SnapOS-Cursor",
            "XCURSOR_SIZE" to "28",
            "FREETYPE_PROPERTIES" to "truetype:interpreter-version=40 cff:no-stem-darkening=0",
            "SNAPAPI_URL" to "http://127.0.0.1:${SnapApiBridgeServer.activePort}",
            "SNAPAPI_TOKEN" to SnapApiBridgeServer.sessionToken,
            "vblank_mode" to if (vsyncEnabled) "1" else "0",
            "SNAPVM_GPU_BACKEND" to gpuBackend.id,
            "SNAPVM_POWER_PROFILE" to (config?.powerProfile?.id ?: "balanced"),
            "MALLOC_ARENA_MAX" to "2"
        )
        if (pulseEnabled) {
            envPairs["PULSE_SERVER"] = "tcp:127.0.0.1:4713"
        }
        if (config?.micPassthroughEnabled == true) {
            envPairs["SNAPVM_MIC_PASSTHROUGH"] = "1"
        }

        // Universal GPU acceleration routing:
        // 1) Probe real guest Glibc Vulkan ICD manifests inside distroRoot (never pointing a Glibc guest at a
        //    dangling ICD path or an Android Bionic .so!).
        // 2) Set BOTH VK_ICD_FILENAMES and VK_DRIVER_FILES (Vulkan Loader 1.3.234+ / Debian Trixie standard).
        // 3) Only activate GALLIUM_DRIVER=virpipe when an active VirGL server socket exists; otherwise use llvmpipe.
        val virglKey = config?.containerId?.takeIf { it.isNotBlank() } ?: shmKey
        val virglCacheSock = SnapVirgl3dSidecar.socketFileForLinuxCache(cacheDir, virglKey)
        val virglLogFile = SnapVirgl3dSidecar.serverLogFile(cacheDir, "linux_$virglKey")
        val hasVirglCacheSocket = virglCacheSock.exists()
        val guestVirglPath = File(distroRoot, "tmp/.virgl_test").toPath()
        val guestVirglTarget = runCatching { Files.readSymbolicLink(guestVirglPath).toString() }.getOrNull()
        if (!hasVirglCacheSocket && guestVirglTarget?.startsWith("/tmp/snapvm_virgl_sockdir/") == true) {
            // Purge stale/dangling VirGL sockdir symlink when sidecar socket is absent so PRoot never reports virgl=true after failure.
            runCatching { Files.deleteIfExists(guestVirglPath) }
        }
        val hasVirglSocket = Files.exists(guestVirglPath, LinkOption.NOFOLLOW_LINKS) || hasVirglCacheSocket
        val resolvedIcd = resolveGuestVulkanIcd(
            distroRoot = distroRoot,
            preferTurnip = isAdrenoGpu,
            isMaliGpu = isMaliGpu,
            hasVirglSocket = hasVirglSocket
        )
        envPairs["SNAPVM_HOST_DRI_NODES"] = if (resolvedIcd.driRenderNodes.isNotEmpty()) {
            resolvedIcd.driRenderNodes.joinToString(",")
        } else {
            "none"
        }
        when {
            safeMode || gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE -> {
                envPairs["LIBGL_ALWAYS_SOFTWARE"] = "1"
                envPairs["GALLIUM_DRIVER"] = "llvmpipe"
                envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "swrast"
                if (resolvedIcd.lavapipeIcdGuestPath != null) {
                    envPairs["VK_ICD_FILENAMES"] = resolvedIcd.lavapipeIcdGuestPath
                    envPairs["VK_DRIVER_FILES"] = resolvedIcd.lavapipeIcdGuestPath
                }
            }
            gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK ||
                (gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO && isAdrenoGpu) -> {
                val explicitTurnip = gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK
                val canUseTurnipKgsl = isAdrenoGpu && resolvedIcd.kgslDevicePresent &&
                    (resolvedIcd.verifiedLocalTurnipIcdGuestPath != null ||
                        (!hasVirglSocket && (explicitTurnip || resolvedIcd.turnipIcdGuestPath != null)))
                val chosenTurnipIcd = resolvedIcd.verifiedLocalTurnipIcdGuestPath ?: resolvedIcd.turnipIcdGuestPath
                if (canUseTurnipKgsl && chosenTurnipIcd != null) {
                    envPairs.remove("LIBGL_ALWAYS_SOFTWARE")
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                    envPairs["GALLIUM_DRIVER"] = "zink"
                    envPairs["TU_DEBUG"] = "noconform"
                    envPairs["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                    envPairs["ZINK_DESCRIPTORS"] = "lazy"
                    envPairs["VK_ICD_FILENAMES"] = chosenTurnipIcd
                    envPairs["VK_DRIVER_FILES"] = chosenTurnipIcd
                } else if (hasVirglSocket) {
                    // Tier-2 Host-GPU 3D acceleration via bundled VirGL sidecar when Turnip/KGSL is unavailable
                    envPairs["LIBGL_ALWAYS_SOFTWARE"] = "0"
                    envPairs["LIBGL_ALWAYS_INDIRECT"] = "0"
                    envPairs["LIBGL_DRI3_DISABLE"] = "1"
                    envPairs["GALLIUM_DRIVER"] = "virpipe"
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "virpipe"
                    envPairs["VTEST_SOCKET_NAME"] = "/tmp/.virgl_test"
                    envPairs["MESA_GL_VERSION_OVERRIDE"] = "4.0"
                    val virglIcd = if (isAdrenoGpu) {
                        resolvedIcd.verifiedLocalTurnipIcdGuestPath
                            ?: resolvedIcd.turnipIcdGuestPath
                            ?: resolvedIcd.virtioIcdGuestPath
                            ?: resolvedIcd.bestAvailableIcdGuestPath
                    } else {
                        resolvedIcd.virtioIcdGuestPath ?: resolvedIcd.bestAvailableIcdGuestPath
                    }
                    if (virglIcd != null) {
                        envPairs["VK_ICD_FILENAMES"] = virglIcd
                        envPairs["VK_DRIVER_FILES"] = virglIcd
                    }
                } else if (isAdrenoGpu && explicitTurnip) {
                    envPairs.remove("LIBGL_ALWAYS_SOFTWARE")
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                    envPairs["GALLIUM_DRIVER"] = "zink"
                    envPairs["TU_DEBUG"] = "noconform"
                    envPairs["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                    envPairs["ZINK_DESCRIPTORS"] = "lazy"
                    if (resolvedIcd.turnipIcdGuestPath != null) {
                        envPairs["VK_ICD_FILENAMES"] = resolvedIcd.turnipIcdGuestPath
                        envPairs["VK_DRIVER_FILES"] = resolvedIcd.turnipIcdGuestPath
                    }
                } else {
                    // Safe fallback without forcing LIBGL_ALWAYS_SOFTWARE=1 or wrong-vendor ICDs
                    envPairs.remove("LIBGL_ALWAYS_SOFTWARE")
                    envPairs["GALLIUM_DRIVER"] = "llvmpipe"
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "llvmpipe"
                    if (resolvedIcd.bestAvailableIcdGuestPath != null) {
                        envPairs["VK_ICD_FILENAMES"] = resolvedIcd.bestAvailableIcdGuestPath
                        envPairs["VK_DRIVER_FILES"] = resolvedIcd.bestAvailableIcdGuestPath
                    }
                }
            }
            gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.FREEDRENO && isAdrenoGpu -> {
                if (resolvedIcd.kgslDevicePresent) {
                    envPairs.remove("LIBGL_ALWAYS_SOFTWARE")
                    envPairs["GALLIUM_DRIVER"] = "freedreno"
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "kgsl"
                } else if (hasVirglSocket) {
                    envPairs["LIBGL_ALWAYS_SOFTWARE"] = "0"
                    envPairs["LIBGL_ALWAYS_INDIRECT"] = "0"
                    envPairs["LIBGL_DRI3_DISABLE"] = "1"
                    envPairs["GALLIUM_DRIVER"] = "virpipe"
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "virpipe"
                    envPairs["VTEST_SOCKET_NAME"] = "/tmp/.virgl_test"
                    envPairs["MESA_GL_VERSION_OVERRIDE"] = "4.0"
                } else {
                    envPairs.remove("LIBGL_ALWAYS_SOFTWARE")
                    envPairs["GALLIUM_DRIVER"] = "llvmpipe"
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "llvmpipe"
                }
                val icd = if (resolvedIcd.kgslDevicePresent) {
                    resolvedIcd.turnipIcdGuestPath ?: resolvedIcd.bestAvailableIcdGuestPath
                } else if (hasVirglSocket) {
                    resolvedIcd.verifiedLocalTurnipIcdGuestPath
                        ?: resolvedIcd.turnipIcdGuestPath
                        ?: resolvedIcd.virtioIcdGuestPath
                        ?: resolvedIcd.bestAvailableIcdGuestPath
                } else {
                    resolvedIcd.bestAvailableIcdGuestPath
                }
                if (icd != null) {
                    envPairs["VK_ICD_FILENAMES"] = icd
                    envPairs["VK_DRIVER_FILES"] = icd
                }
            }
            else -> {
                if (hasVirglSocket) {
                    envPairs["LIBGL_ALWAYS_SOFTWARE"] = "0"
                    envPairs["LIBGL_ALWAYS_INDIRECT"] = "0"
                    envPairs["LIBGL_DRI3_DISABLE"] = "1"
                    envPairs["GALLIUM_DRIVER"] = "virpipe"
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "virpipe"
                    envPairs["VTEST_SOCKET_NAME"] = "/tmp/.virgl_test"
                    envPairs["MESA_GL_VERSION_OVERRIDE"] = "4.0"
                    val virglIcd = if (isAdrenoGpu) {
                        resolvedIcd.verifiedLocalTurnipIcdGuestPath
                            ?: resolvedIcd.turnipIcdGuestPath
                            ?: resolvedIcd.virtioIcdGuestPath
                            ?: resolvedIcd.bestAvailableIcdGuestPath
                    } else {
                        resolvedIcd.virtioIcdGuestPath ?: resolvedIcd.bestAvailableIcdGuestPath
                    }
                    if (virglIcd != null) {
                        envPairs["VK_ICD_FILENAMES"] = virglIcd
                        envPairs["VK_DRIVER_FILES"] = virglIcd
                    }
                } else {
                    envPairs.remove("LIBGL_ALWAYS_SOFTWARE")
                    envPairs["GALLIUM_DRIVER"] = "llvmpipe"
                    envPairs["MESA_LOADER_DRIVER_OVERRIDE"] = "llvmpipe"
                    if (resolvedIcd.bestAvailableIcdGuestPath != null) {
                        envPairs["VK_ICD_FILENAMES"] = resolvedIcd.bestAvailableIcdGuestPath
                        envPairs["VK_DRIVER_FILES"] = resolvedIcd.bestAvailableIcdGuestPath
                    }
                }
            }
        }

        if (config?.enableMangoHud == true) {
            envPairs["MANGOHUD"] = "1"
            envPairs["MANGOHUD_CONFIGFILE"] = "/root/.config/MangoHud/MangoHud.conf"
        }

        // Hardware-probed CPU driver & dynarec optimization flags for any ARM64/x86_64 phone or tablet
        runCatching {
            UniversalDeviceProfiler.probeKernelCapabilities().recommendedCpuDynarecEnv()
        }.getOrNull()?.forEach { (k, v) ->
            envPairs.putIfAbsent(k, v)
        }

        // Power profile thread scaling hint
        when (config?.powerProfile) {
            SnapLinuxContainerConfigStore.LinuxPowerProfile.ECO_COOL -> {
                envPairs["OMP_NUM_THREADS"] = "2"
                envPairs["LP_NUM_THREADS"] = "2"
            }
            SnapLinuxContainerConfigStore.LinuxPowerProfile.PERFORMANCE_TURBO -> {
                envPairs["OMP_NUM_THREADS"] = Runtime.getRuntime().availableProcessors().coerceAtLeast(4).toString()
            }
            else -> Unit
        }

        config?.customEnvVars?.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) envPairs[k.trim()] = v
        }
        envPairs.putAll(extraEnv)
        val sanitizedLdLibraryPath = sanitizeGuestLdLibraryPath(envPairs["LD_LIBRARY_PATH"])
        if (sanitizedLdLibraryPath != null) {
            envPairs["LD_LIBRARY_PATH"] = sanitizedLdLibraryPath
        } else {
            envPairs.remove("LD_LIBRARY_PATH")
        }

        val usrBinEnvEntryExists = Files.exists(File(distroRoot, "usr/bin/env").toPath(), LinkOption.NOFOLLOW_LINKS)
        val binEnvEntryExists = Files.exists(File(distroRoot, "bin/env").toPath(), LinkOption.NOFOLLOW_LINKS)
        val hasUsrBinEnv = isGuestPathExecutable(distroRoot, "usr/bin/env")
        val hasBinEnv = isGuestPathExecutable(distroRoot, "bin/env")
        val hasBrokenEnvEntry = (usrBinEnvEntryExists && !hasUsrBinEnv) || (binEnvEntryExists && !hasBinEnv)
        val rootfsHasShell = isGuestPathExecutable(distroRoot, "bin/sh") ||
            isGuestPathExecutable(distroRoot, "usr/bin/sh") ||
            isGuestPathExecutable(distroRoot, "bin/bash") ||
            isGuestPathExecutable(distroRoot, "usr/bin/bash") ||
            hasGuestBinary(distroRoot, "sh") ||
            hasGuestBinary(distroRoot, "bash")
        val envBinary = when {
            hasUsrBinEnv -> "/usr/bin/env"
            hasBinEnv -> "/bin/env"
            else -> "/usr/bin/env"
        }
        val useDirectShellEnv = bypassEnvBinary || (rootfsHasShell && hasBrokenEnvEntry)
        val fallbackGuestShell = when {
            isGuestPathExecutable(distroRoot, "bin/sh") -> "/bin/sh"
            isGuestPathExecutable(distroRoot, "usr/bin/sh") -> "/usr/bin/sh"
            isGuestPathExecutable(distroRoot, "bin/bash") -> "/bin/bash"
            isGuestPathExecutable(distroRoot, "usr/bin/bash") -> "/usr/bin/bash"
            hasGuestBinary(distroRoot, "sh") -> "/bin/sh"
            else -> "/bin/bash"
        }

        val caps = SnapLinuxHardeningAndProvisionEngine.probeProotCapabilities(prootBinary)

        val cmd = buildList {
            add(prootBinary.absolutePath)
            add("-0")
            if (caps.supportsLink2Symlink && (config?.link2SymlinkEnabled != false)) {
                add("--link2symlink")
            }
            if (caps.supportsKillOnExit) {
                add("--kill-on-exit")
            }
            if (caps.supportsSysvIpc) {
                add("--sysvipc")
            }
            if (caps.supportsShortL) {
                add("-L")
            }
            val kernelSpoof = config?.kernelReleaseSpoof?.trim().orEmpty()
            if (kernelSpoof.isNotEmpty()) {
                add("-k")
                add(kernelSpoof)
            }
            add("-r")
            add(distroRoot.absolutePath)
            add("-b")
            add("/dev")
            // proot-distro standard: prevent /dev/random entropy blocking on Android
            add("-b")
            add("/dev/urandom:/dev/random")
            add("-b")
            add("${prootShm.absolutePath}:/dev/shm")
            add("-b")
            add("/proc")
            // proot-distro standard: guarantee /dev/fd & stdio device nodes for bash <(...), dpkg, pacman & gpg
            add("-b")
            add("/proc/self/fd:/dev/fd")
            add("-b")
            add("/proc/self/fd/0:/dev/stdin")
            add("-b")
            add("/proc/self/fd/1:/dev/stdout")
            add("-b")
            add("/proc/self/fd/2:/dev/stderr")
            // Android 14–17 SELinux /proc fallback: bind synthetic readable replacements for blocked files
            val containerParent = distroRoot.parentFile ?: distroRoot
            val fakeProcBinds = runCatching {
                SnapLinuxHardeningAndProvisionEngine.prepareFakeProcBindings(containerParent)
            }.getOrDefault(emptyMap())
            fakeProcBinds.forEach { (guestProcPath, fakeHostFile) ->
                add("-b")
                add("${fakeHostFile.absolutePath}:$guestProcPath")
            }
            // Ubuntu 26.04 / Debian 14+ glycin/bwrap fix: bind 65534 for overflowuid/overflowgid
            val overflowIdFile = File(prootTmp, "snapvm_overflow_id").apply {
                runCatching {
                    parentFile?.mkdirs()
                    if (!isFile || readText().trim() != "65534") writeText("65534\n")
                }
            }
            add("-b")
            add("${overflowIdFile.absolutePath}:/proc/sys/kernel/overflowuid")
            add("-b")
            add("${overflowIdFile.absolutePath}:/proc/sys/kernel/overflowgid")
            add("-b")
            add("/sys")
            if (hasVirglCacheSocket) {
                val virglSockDir = virglCacheSock.parentFile
                if (virglSockDir != null && virglSockDir.isDirectory) {
                    File(distroRoot, "tmp/snapvm_virgl_sockdir").mkdirs()
                    add("-b")
                    add("${virglSockDir.absolutePath}:/tmp/snapvm_virgl_sockdir")
                    // Always expose /tmp/.virgl_test as a symlink into the directory bind-mount rather than
                    // bind-mounting the Unix socket file directly, so recreated sidecar sockets stay live.
                    val guestSockLink = File(distroRoot, "tmp/.virgl_test")
                    val linkTarget = "/tmp/snapvm_virgl_sockdir/${virglCacheSock.name}"
                    runCatching {
                        guestSockLink.parentFile?.mkdirs()
                        val existing = runCatching { Files.readSymbolicLink(guestSockLink.toPath()).toString() }.getOrNull()
                        if (existing != linkTarget) {
                            if (Files.exists(guestSockLink.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                                guestSockLink.delete()
                            }
                            try {
                                Os.symlink(linkTarget, guestSockLink.absolutePath)
                            } catch (_: Throwable) {
                                Files.createSymbolicLink(guestSockLink.toPath(), Paths.get(linkTarget))
                            }
                        }
                    }
                }
            }
            if (virglLogFile.isFile) {
                runCatching {
                    val guestLogMount = File(distroRoot, "tmp/snapvm-virgl-server.log")
                    if (!guestLogMount.exists()) guestLogMount.createNewFile()
                }
                add("-b")
                add("${virglLogFile.absolutePath}:/tmp/snapvm-virgl-server.log")
            }
            if (mountSnapShared) {
                add("-b")
                add("${sharedHost.absolutePath}:/root/SnapShared")
            }
            if (mountWineDrives) {
                add("-b")
                add("${wineDrivesHost.absolutePath}:/mnt/WineDrives")
                add("-b")
                add("${winePrefixesHost.absolutePath}:/mnt/WinePrefixes")
                // Cross-World Prefix Bridge: bind active Wine/Proton prefix drive_c folders under BOTH
                // /mnt/WineDrives/<prefix> (legacy) and /mnt/WinePrefixes/<prefix>/drive_c (Section 3)
                val prefixRoots = buildList {
                    filesDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("wine_prefix") }?.let { addAll(it) }
                    File(filesDir, "wine_containers").listFiles()?.filter { it.isDirectory }?.forEach { c ->
                        val p = File(c, "prefix")
                        if (p.isDirectory) add(p) else add(c)
                    }
                }.distinctBy { it.absolutePath }
                prefixRoots.forEach { wp ->
                    val driveC = File(wp, "drive_c")
                    if (driveC.isDirectory) {
                        val prefixSlug = sanitizeContainerId(
                            if (wp.name == "prefix") wp.parentFile?.name ?: wp.name else wp.name
                        )
                        File(distroRoot, "mnt/WineDrives/$prefixSlug").mkdirs()
                        add("-b")
                        add("${driveC.absolutePath}:/mnt/WineDrives/$prefixSlug")
                        File(distroRoot, "mnt/WinePrefixes/$prefixSlug/drive_c").mkdirs()
                        add("-b")
                        add("${driveC.absolutePath}:/mnt/WinePrefixes/$prefixSlug/drive_c")
                    }
                }
            }
            config?.extraBindMounts?.forEachIndexed { idx, rawMount ->
                val trimmed = rawMount.trim()
                if (trimmed.isNotEmpty()) {
                    val bindSpec = if (trimmed.contains(':')) {
                        val guestPart = trimmed.substringAfter(':').trimStart('/')
                        if (guestPart.isNotEmpty()) File(distroRoot, guestPart).mkdirs()
                        trimmed
                    } else {
                        val guestRel = "mnt/extra_${idx + 1}"
                        File(distroRoot, guestRel).mkdirs()
                        "$trimmed:/$guestRel"
                    }
                    add("-b")
                    add(bindSpec)
                }
            }
            add("-w")
            add(workDir)
            if (useDirectShellEnv) {
                val exports = buildString {
                    envPairs.forEach { (k, v) ->
                        if (v.isNotEmpty()) {
                            val escaped = v.replace("'", "'\"'\"'")
                            append("export ").append(k).append("='").append(escaped).append("'; ")
                        } else {
                            append("unset ").append(k).append("; ")
                        }
                    }
                    if ("LD_LIBRARY_PATH" !in envPairs) {
                        append("unset LD_LIBRARY_PATH; ")
                    }
                    append("exec \"\$@\"")
                }
                add(fallbackGuestShell)
                add("-c")
                add(exports)
                add("snapvm_exec")
                addAll(guestCommand)
            } else {
                add(envBinary)
                add("-i")
                envPairs.forEach { (k, v) ->
                    if (v.isNotEmpty()) add("$k=$v")
                }
                addAll(guestCommand)
            }
        }

        // Termux proot-distro standard: keep PROOT_L2S_DIR inside distroRoot/.l2s so detranslate_path
        // maps link2symlink targets to /.l2s/.l2s.* inside the guest rootfs (fixes dpkg hardlinks & groupadd locks).
        val prootL2sDir = File(distroRoot, ".l2s").apply { mkdirs() }
        val useNoSeccomp = overrideForceNoSeccomp || config == null || config.forceNoSeccomp
        val hostEnv = linkedMapOf(
            "PROOT_TMP_DIR" to prootTmp.absolutePath,
            "PROOT_L2S_DIR" to prootL2sDir.absolutePath,
            "TMPDIR" to prootTmp.absolutePath
        )
        if (useNoSeccomp) {
            hostEnv["PROOT_NO_SECCOMP"] = "1"
        }
        val binDir = prootBinary.parentFile
        if (binDir != null && binDir.isDirectory) {
            val loader64 = listOf(File(binDir, "loader"), File(binDir, "libproot-loader.so")).firstOrNull { it.isFile }
            if (loader64 != null) {
                hostEnv["PROOT_LOADER"] = loader64.absolutePath
            }
            val loader32 = listOf(File(binDir, "loader32"), File(binDir, "libproot-loader32.so")).firstOrNull { it.isFile }
            if (loader32 != null) {
                hostEnv["PROOT_LOADER_32"] = loader32.absolutePath
            }
            val hasSharedLibs = binDir.listFiles()?.any { f ->
                f.isFile && (f.name.endsWith(".so") || f.name.contains(".so."))
            } == true
            if (hasSharedLibs) {
                hostEnv["LD_LIBRARY_PATH"] = binDir.absolutePath
            }
        }
        return cmd to hostEnv
    }

    /**
     * Strips hostile Android host env vars (`LD_PRELOAD`, `LD_LIBRARY_PATH`, `CLASSPATH`,
     * `BOOTCLASSPATH`, `ANDROID_ROOT`, `ANDROID_DATA`, etc.) before applying PRoot overrides.
     */
    fun applySanitizedProotEnv(
        processEnv: MutableMap<String, String>,
        hostEnv: Map<String, String>
    ) {
        RootfsSafeIo.sanitizeChildProcessEnv(processEnv, hostEnv)
    }

    /**
     * Resolves a guest path (e.g. `usr/bin/env` or `/bin/sh`) strictly inside [distroRoot],
     * following guest-relative AND guest-absolute symlinks (`-> /usr/bin/coreutils` or `-> busybox`)
     * without ever escaping onto the Android host filesystem.
     */
    fun resolveGuestPathInsideRootfs(distroRoot: File, guestPath: String): File? {
        val rootPath = distroRoot.toPath().toAbsolutePath().normalize()
        val queue = ArrayDeque<String>()
        val resolved = ArrayDeque<String>()
        guestPath.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }.forEach { queue.addLast(it) }
        var hops = 0
        while (queue.isNotEmpty()) {
            val seg = queue.removeFirst()
            if (seg == "..") {
                if (resolved.isNotEmpty()) resolved.removeLast()
                continue
            }
            val nextPath = resolved.fold(rootPath) { acc, part -> acc.resolve(part) }.resolve(seg).normalize()
            if (!nextPath.startsWith(rootPath)) return null
            if (runCatching { Files.isSymbolicLink(nextPath) }.getOrDefault(false)) {
                if (hops++ >= 16) return null
                val rawTarget = runCatching { Files.readSymbolicLink(nextPath).toString() }.getOrNull() ?: return null
                val remapped = rawTarget.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
                val tail = mutableListOf<String>()
                while (queue.isNotEmpty()) tail.add(queue.removeFirst())
                if (rawTarget.startsWith("/")) {
                    resolved.clear()
                }
                remapped.forEach { queue.addLast(it) }
                tail.forEach { queue.addLast(it) }
            } else {
                resolved.addLast(seg)
            }
        }
        val finalFile = resolved.fold(rootPath) { acc, part -> acc.resolve(part) }.toFile()
        return if (runCatching { Files.isRegularFile(finalFile.toPath(), LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false)) {
            finalFile
        } else {
            null
        }
    }

    private fun isGuestPathExecutable(distroRoot: File, guestPath: String): Boolean {
        val resolved = resolveGuestPathInsideRootfs(distroRoot, guestPath) ?: return false
        return resolved.length() > 0L && resolved.canExecute()
    }

    private fun hasShebangMagic(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 3L) return@runCatching false
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(2)
            fis.read(hdr) == 2 && hdr[0] == '#'.code.toByte() && hdr[1] == '!'.code.toByte()
        }
    }.getOrDefault(false)

    /**
     * Repairs execute/search permissions inside [distroRoot] for critical directories, core guest
     * binaries (`/usr/bin/env`, `coreutils`, `busybox`, `sh`, `bash`, `dash`, package managers,
     * dynamic linkers `ld-*.so*`), and optionally scans `bin/` & `sbin/` ELF/shebang executables.
     *
     * Fixes Android 14+ vendor SELinux/F2FS `Os.link` fallback copies and tar archives that omit `+x`
     * on hardlinked/symlinked `uutils-coreutils` / `busybox` binaries causing `proot error: '/usr/bin/env' is not executable`.
     */
    fun repairGuestRootfsExecutablesAndSymlinks(
        distroRoot: File,
        deepScanBinDirs: Boolean = false
    ): Int {
        if (!distroRoot.isDirectory) return 0
        var fixedCount = 0

        fun ensureDirSearchable(rel: String) {
            val dir = File(distroRoot, rel)
            if (dir.isDirectory && !runCatching { Files.isSymbolicLink(dir.toPath()) }.getOrDefault(false)) {
                val needFix = !dir.canExecute() || !dir.canRead()
                if (needFix || deepScanBinDirs) {
                    dir.setReadable(true, false)
                    dir.setExecutable(true, false)
                    runCatching { Os.chmod(dir.absolutePath, 0x1ED /* 0755 */) }
                    if (needFix) fixedCount++
                }
            }
        }

        listOf(
            ".", "bin", "sbin", "usr", "usr/bin", "usr/sbin", "usr/local", "usr/local/bin",
            "usr/local/sbin", "lib", "lib64", "usr/lib", "usr/lib/aarch64-linux-gnu",
            "lib/aarch64-linux-gnu", "etc", "tmp", "root", "var"
        ).forEach { ensureDirSearchable(it) }

        fun ensureGuestExec(guestPath: String) {
            val target = resolveGuestPathInsideRootfs(distroRoot, guestPath) ?: return
            if (target.length() > 0L && !target.canExecute()) {
                chmodExecutable755(target)
                fixedCount++
            }
        }

        listOf(
            "usr/bin/env", "bin/env",
            "usr/bin/coreutils", "bin/coreutils",
            "bin/busybox", "usr/bin/busybox",
            "bin/sh", "usr/bin/sh",
            "bin/bash", "usr/bin/bash",
            "bin/dash", "usr/bin/dash",
            "bin/ash", "usr/bin/ash",
            "usr/bin/apt-get", "usr/bin/apt-cache", "usr/bin/dpkg", "usr/bin/dpkg-query",
            "sbin/apk", "usr/bin/apk",
            "usr/bin/pacman", "usr/bin/dnf", "usr/bin/dnf5",
            "usr/bin/dbus-daemon", "usr/bin/dbus-run-session", "usr/bin/dbus-launch",
            "usr/local/bin/snap-tier-install.sh", "usr/local/bin/snap-bootstrap-desktop"
        ).forEach { ensureGuestExec(it) }

        // Dynamic linkers must be executable on Android PRoot kernels
        listOf("lib", "lib64", "usr/lib", "lib/aarch64-linux-gnu", "usr/lib/aarch64-linux-gnu").forEach { libRel ->
            val dir = File(distroRoot, libRel)
            if (dir.isDirectory && !runCatching { Files.isSymbolicLink(dir.toPath()) }.getOrDefault(false)) {
                dir.listFiles()?.forEach { entry ->
                    if (entry.name.startsWith("ld-") && entry.name.contains(".so")) {
                        ensureGuestExec("$libRel/${entry.name}")
                    }
                }
            }
        }

        if (deepScanBinDirs) {
            listOf("bin", "sbin", "usr/bin", "usr/sbin", "usr/local/bin", "usr/local/sbin").forEach { binRel ->
                val binDir = File(distroRoot, binRel)
                if (binDir.isDirectory && !runCatching { Files.isSymbolicLink(binDir.toPath()) }.getOrDefault(false)) {
                    binDir.listFiles()?.forEach { f ->
                        if (runCatching { Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false) &&
                            f.length() > 0L &&
                            !f.canExecute() &&
                            (hasElfMagic(f) || hasShebangMagic(f))
                        ) {
                            chmodExecutable755(f)
                            fixedCount++
                        }
                    }
                }
            }
        }
        return fixedCount
    }

    /**
     * Detects PRoot executable-bit / broken-binary rejections such as:
     * `proot error: '/usr/bin/env' is not executable`
     */
    fun isNotExecutableBinaryFailure(exitCode: Int, output: String): Boolean {
        if (exitCode == 0) return false
        val low = output.lowercase(Locale.ROOT)
        return low.contains("is not executable") ||
            (low.contains("proot error:") && (
                low.contains("permission denied") ||
                    low.contains("exec") ||
                    (low.contains("/env") && (low.contains("not found") || low.contains("no such file")))
                ))
    }

    /**
     * Ensures `<rootfs>/etc/hosts` (`127.0.0.1 localhost`, `::1 localhost`), `<rootfs>/root`,
     * `<rootfs>/tmp`, and `<rootfs>/dev/shm` (`1777`) exist, clears stale X11 locks/sockets
     * and stale D-Bus/session PID files, and self-heals core guest executable bits before launch.
     */
    fun prepareGuestRuntimeBasics(distroRoot: File, cleanStaleSessionLocks: Boolean = true) {
        repairGuestRootfsExecutablesAndSymlinks(distroRoot, deepScanBinDirs = false)
        RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.keep").parentFile?.mkdirs()
        listOf("tmp", "var/tmp", "dev/shm", "tmp/.X11-unix", "tmp/runtime-root/doc").forEach { rel ->
            val dir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "$rel/.keep").parentFile
                ?: File(distroRoot, rel)
            dir.mkdirs()
            runCatching { Os.chmod(dir.absolutePath, 0x3FF /* 01777 */) }
                .onFailure {
                    dir.setReadable(true, false)
                    dir.setWritable(true, false)
                    dir.setExecutable(true, false)
                }
        }
        val glibSettingsDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/glib-2.0/settings/.keep").parentFile
            ?: File(distroRoot, "root/.config/glib-2.0/settings")
        glibSettingsDir.mkdirs()
        runCatching { Os.chmod(glibSettingsDir.absolutePath, 0x1ED /* 0755 */) }
            .onFailure {
                glibSettingsDir.setReadable(true, false)
                glibSettingsDir.setWritable(true, true)
                glibSettingsDir.setExecutable(true, false)
            }
        val runDbusDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "run/dbus/.keep").parentFile
            ?: File(distroRoot, "run/dbus")
        runDbusDir.mkdirs()
        runCatching { Os.chmod(runDbusDir.absolutePath, 0x1ED /* 0755 */) }
        val runUserRoot = RootfsSafeIo.resolveInsideRootfs(distroRoot, "run/user/0/.keep").parentFile
            ?: File(distroRoot, "run/user/0")
        runUserRoot.mkdirs()
        runCatching { Os.chmod(runUserRoot.absolutePath, 0x1C0 /* 0700 */) }
            .onFailure {
                runUserRoot.setReadable(true, true)
                runUserRoot.setWritable(true, true)
                runUserRoot.setExecutable(true, true)
            }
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
        if (cleanStaleSessionLocks) {
            val guestTmp = RootfsSafeIo.resolveInsideRootfs(distroRoot, "tmp")
            guestTmp.listFiles()?.forEach { child ->
                val name = child.name
                if (name.startsWith(".X") && name.endsWith("-lock") ||
                    name.startsWith("dbus-") ||
                    name.endsWith(".pid")
                ) {
                    RootfsSafeIo.unlinkQuietly(child.toPath())
                }
            }
            listOf(".X11-unix", ".ICE-unix").forEach { sockSub ->
                val subDir = File(guestTmp, sockSub)
                if (subDir.isDirectory) {
                    subDir.listFiles()?.forEach { sock ->
                        if (sockSub == ".ICE-unix" || sock.name.startsWith("X")) {
                            RootfsSafeIo.unlinkQuietly(sock.toPath())
                        }
                    }
                }
            }
            val runtimeRoot = File(guestTmp, "runtime-root")
            if (runtimeRoot.isDirectory) {
                runtimeRoot.listFiles()?.forEach { child ->
                    if (child.name == "bus" || child.name.endsWith(".pid")) {
                        RootfsSafeIo.unlinkQuietly(child.toPath())
                    }
                }
            }
            listOf("run/dbus/pid", "run/dbus/system_bus_socket", "var/run/dbus/pid", "var/run/dbus/system_bus_socket").forEach { rel ->
                val target = RootfsSafeIo.resolveInsideRootfs(distroRoot, rel)
                if (target.exists() && !Files.isSymbolicLink(target.toPath())) {
                    RootfsSafeIo.unlinkQuietly(target.toPath())
                }
            }
            val rootHome = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root")
            if (rootHome.isDirectory) {
                listOf(".Xauthority-c", ".Xauthority-l", ".Xauthority-n").forEach { xLock ->
                    val lockFile = File(rootHome, xLock)
                    if (lockFile.exists()) {
                        RootfsSafeIo.unlinkQuietly(lockFile.toPath())
                    }
                }
            }
        }
        syncGuestTimezoneToDevice(distroRoot)
    }

    /**
     * Builds a standards-compliant POSIX `TZ` string (with POSIX sign inversion: UTC-6 -> `CST6`,
     * UTC+5:30 -> `IST-5:30`, UTC -> `UTC0`) from the host Android [timeZone] at [nowMs].
     * Guarantees accurate local device time inside glibc/musl containers even when `tzdata`
     * (`/usr/share/zoneinfo/...`) is not installed in the minimal rootfs.
     */
    fun buildPosixTzString(
        timeZone: java.util.TimeZone = java.util.TimeZone.getDefault(),
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val offsetMs = timeZone.getOffset(nowMs)
        val inDst = timeZone.inDaylightTime(java.util.Date(nowMs))
        val rawAbbr = runCatching {
            timeZone.getDisplayName(inDst, java.util.TimeZone.SHORT, java.util.Locale.US)
        }.getOrDefault("").filter { it in 'A'..'Z' }
        val abbr = when {
            offsetMs == 0 -> "UTC"
            rawAbbr.length >= 3 && rawAbbr != "GMT" && rawAbbr != "UTC" -> rawAbbr.take(5)
            else -> "LOC"
        }
        val posixSec = -(offsetMs / 1000L)
        if (posixSec == 0L) return "${abbr}0"
        val sign = if (posixSec < 0L) "-" else ""
        val absSec = kotlin.math.abs(posixSec)
        val hours = absSec / 3600L
        val mins = (absSec % 3600L) / 60L
        return if (mins == 0L) {
            "$abbr$sign$hours"
        } else {
            String.format(java.util.Locale.US, "%s%s%d:%02d", abbr, sign, hours, mins)
        }
    }

    /**
     * Synchronizes guest `/etc/timezone`, `/etc/localtime` (when zoneinfo exists), and
     * `/etc/profile.d/snapvm_tz.sh` to the Android host's active timezone so desktop clocks,
     * logs, browsers, and terminals always match the device.
     *
     * Returns the sanitized IANA timezone ID written to `/etc/timezone`.
     */
    fun syncGuestTimezoneToDevice(
        distroRoot: File,
        timezoneId: String = java.util.TimeZone.getDefault().id
    ): String {
        val safeTz = timezoneId.trim().takeIf {
            it.isNotEmpty() && !it.contains("..") && it.matches(Regex("[A-Za-z0-9_+\\-/]+"))
        } ?: "UTC"
        val zoneInfoFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "usr/share/zoneinfo/$safeTz")
        val exportTz = if (zoneInfoFile.isFile) {
            safeTz
        } else {
            val tzObj = if (safeTz == "UTC") {
                java.util.TimeZone.getTimeZone("UTC")
            } else {
                java.util.TimeZone.getTimeZone(safeTz)
            }
            buildPosixTzString(tzObj)
        }
        runCatching {
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/timezone", "$safeTz\n")
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "etc/profile.d/snapvm_tz.sh",
                "export TZ=\"$exportTz\"\n"
            )
            if (zoneInfoFile.isFile) {
                val localtimeFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/localtime")
                localtimeFile.parentFile?.mkdirs()
                RootfsSafeIo.unlinkQuietly(localtimeFile.toPath())
                java.nio.file.Files.createSymbolicLink(
                    localtimeFile.toPath(),
                    java.nio.file.Paths.get("/usr/share/zoneinfo/$safeTz")
                )
            }
        }
        return safeTz
    }

    /**
     * Syncs guest timezone files and returns the exact `TZ` environment value to export:
     * the IANA zone name when `/usr/share/zoneinfo/<zone>` is installed in [distroRoot], or
     * a glibc/musl-universal POSIX TZ string (e.g. `CST6`, `IST-5:30`) when `tzdata` is absent.
     */
    fun resolveGuestTzExport(
        distroRoot: File,
        timezoneId: String = java.util.TimeZone.getDefault().id,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val safeTz = syncGuestTimezoneToDevice(distroRoot, timezoneId)
        val zoneInfoFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "usr/share/zoneinfo/$safeTz")
        if (zoneInfoFile.isFile) return safeTz
        val tzObj = if (safeTz == "UTC") {
            java.util.TimeZone.getTimeZone("UTC")
        } else {
            java.util.TimeZone.getTimeZone(safeTz)
        }
        val posix = buildPosixTzString(tzObj, nowMs)
        runCatching {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "etc/profile.d/snapvm_tz.sh",
                "export TZ=\"$posix\"\n"
            )
        }
        return posix
    }

    /**
     * Executes a standalone guest script file (e.g. `/usr/local/bin/snap-tier-install.sh`) directly
     * inside PRoot on `Dispatchers.IO`, with automatic `PROOT_NO_SECCOMP=1` retry on `SIGSYS` (159).
     */
    suspend fun runProotScriptFileStreaming(
        context: Context,
        distroRoot: File,
        guestScriptPath: String,
        processTag: String = "snaplinux_script",
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig? = null,
        isAdrenoGpu: Boolean = false,
        extraEnv: Map<String, String> = emptyMap(),
        autoConfirmStdin: Boolean = true,
        onLogLine: (String) -> Unit = {}
    ): ProotCommandResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val prootBin = ensureProotBinary(context, onLogLine).getOrElse { err ->
            val msg = "[PROOT-ERROR] ${err.message}"
            onLogLine(msg)
            return@withContext ProotCommandResult(127, "", msg, System.currentTimeMillis() - startMs)
        }
        val guestShell = if (hasGuestBinary(distroRoot, "bash")) "/bin/bash" else "/bin/sh"
        val cleanPath = if (guestScriptPath.startsWith("/")) guestScriptPath else "/$guestScriptPath"

        suspend fun execOnce(forceNoSeccomp: Boolean, bypassEnv: Boolean): ProotCommandResult {
            prepareGuestRuntimeBasics(distroRoot, cleanStaleSessionLocks = false)
            val (cmd, hostEnv) = buildProotCommand(
                prootBinary = prootBin,
                filesDir = context.filesDir,
                cacheDir = context.cacheDir,
                distroRoot = distroRoot,
                guestCommand = listOf(guestShell, cleanPath),
                extraEnv = extraEnv,
                config = config,
                isAdrenoGpu = isAdrenoGpu,
                overrideForceNoSeccomp = forceNoSeccomp,
                bypassEnvBinary = bypassEnv
            )
            val outBuf = StringBuilder()
            var proc: Process? = null
            var watchId: String? = null
            return try {
                val pb = ProcessBuilder(cmd)
                pb.redirectErrorStream(true)
                applySanitizedProotEnv(pb.environment(), hostEnv)
                val started = pb.start()
                proc = started
                // Auto-answer any unexpected [y/N] or [Y/n] stdin prompt and close stdin so non-interactive installs never hang
                runCatching {
                    started.outputStream.use { stdin ->
                        if (autoConfirmStdin) {
                            stdin.write("y\n".repeat(128).toByteArray(Charsets.US_ASCII))
                            stdin.flush()
                        }
                    }
                }
                val wid = "${processTag}_${System.currentTimeMillis()}"
                watchId = wid
                SessionProcessWatchdog.register(
                    id = wid,
                    domain = SessionProcessWatchdog.EngineDomain.SNAPLINUX,
                    label = "PRoot Script: $cleanPath",
                    process = started
                )
                started.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (outBuf.length < 180_000) outBuf.appendLine(line)
                        onLogLine(line)
                    }
                }
                val code = started.waitFor()
                ProotCommandResult(code, outBuf.toString(), "", System.currentTimeMillis() - startMs)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val msg = "PRoot script error ($cleanPath): ${RootfsSafeIo.formatIoErrorSummary(err)}"
                onLogLine(msg)
                ProotCommandResult(1, outBuf.toString(), msg, System.currentTimeMillis() - startMs)
            } finally {
                watchId?.let { SessionProcessWatchdog.unregister(it) }
                proc?.let { p ->
                    runCatching {
                        if (p.isAlive) p.destroy()
                        if (p.isAlive) p.destroyForcibly()
                    }
                }
            }
        }

        val initialNoSeccomp = config == null || config.forceNoSeccomp
        val first = execOnce(forceNoSeccomp = initialNoSeccomp, bypassEnv = false)
        val combinedFirst = first.stdout + "\n" + first.stderr
        if (first.exitCode != 0 && isNotExecutableBinaryFailure(first.exitCode, combinedFirst)) {
            val repaired = repairGuestRootfsExecutablesAndSymlinks(distroRoot, deepScanBinDirs = true)
            onLogLine("[PROOT] Repaired $repaired rootfs binary permissions; retrying directly via $guestShell without /usr/bin/env...")
            return@withContext execOnce(forceNoSeccomp = initialNoSeccomp, bypassEnv = true)
        }
        if (first.exitCode != 0 &&
            config != null && !config.forceNoSeccomp &&
            SnapLinuxHardeningAndProvisionEngine.isSeccompSigsysFailure(first.exitCode, combinedFirst)
        ) {
            onLogLine("[PROOT] Detected SIGSYS/seccomp rejection (exit=${first.exitCode}) — retrying with PROOT_NO_SECCOMP=1 and saving flag...")
            val containerDir = if (distroRoot.name == "rootfs") distroRoot.parentFile else distroRoot
            if (containerDir != null) {
                runCatching {
                    SnapLinuxContainerConfigStore.saveConfig(containerDir, config.copy(forceNoSeccomp = true))
                }
            }
            return@withContext execOnce(forceNoSeccomp = true, bypassEnv = false)
        }
        first
    }

    /**
     * Executes a real shell command inside an installed SnapLinux rootfs via `proot` on `Dispatchers.IO`,
     * streaming stdout/stderr lines live and registering with [SessionProcessWatchdog].
     */
    suspend fun runProotCommandStreaming(
        context: Context,
        distroRoot: File,
        shellCommand: String,
        processTag: String = "snaplinux_cmd",
        extraEnv: Map<String, String> = emptyMap(),
        autoConfirmStdin: Boolean = false,
        onLogLine: (String) -> Unit = {}
    ): ProotCommandResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val prootRes = ensureProotBinary(context, onLogLine)
        val prootBin = prootRes.getOrElse { err ->
            val msg = "[PROOT-ERROR] ${err.message}"
            onLogLine(msg)
            return@withContext ProotCommandResult(127, "", msg, System.currentTimeMillis() - startMs)
        }

        val normalizedCmd = shellCommand.replace("\r\n", "\n").replace("\r", "\n").trim()
        val guestShell = if (hasGuestBinary(distroRoot, "bash")) "/bin/bash" else "/bin/sh"
        var tempScriptHost: File? = null
        val guestCommand: List<String> = if (normalizedCmd.contains('\n')) {
            val scriptName = "snap_cmd_${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}.sh"
            val scriptText = "#!$guestShell\n$normalizedCmd\n"
            tempScriptHost = RootfsSafeIo.safeWriteRootfsText(
                rootfsDir = distroRoot,
                relativePath = "tmp/$scriptName",
                content = scriptText,
                executable = true
            )
            listOf(guestShell, "/tmp/$scriptName")
        } else {
            listOf(guestShell, "-c", normalizedCmd)
        }

        suspend fun execOnce(forceNoSeccomp: Boolean, bypassEnv: Boolean): ProotCommandResult {
            prepareGuestRuntimeBasics(distroRoot, cleanStaleSessionLocks = false)
            val (cmd, hostEnv) = buildProotCommand(
                prootBinary = prootBin,
                filesDir = context.filesDir,
                cacheDir = context.cacheDir,
                distroRoot = distroRoot,
                guestCommand = guestCommand,
                extraEnv = extraEnv,
                overrideForceNoSeccomp = forceNoSeccomp,
                bypassEnvBinary = bypassEnv
            )

            val outBuf = StringBuilder()
            var proc: Process? = null
            var watchId: String? = null
            return try {
                val pb = ProcessBuilder(cmd)
                pb.redirectErrorStream(true)
                applySanitizedProotEnv(pb.environment(), hostEnv)
                val started = pb.start()
                proc = started
                runCatching {
                    started.outputStream.use { stdin ->
                        if (autoConfirmStdin) {
                            stdin.write("y\n".repeat(128).toByteArray(Charsets.US_ASCII))
                            stdin.flush()
                        }
                    }
                }
                val wid = "${processTag}_${System.currentTimeMillis()}"
                watchId = wid
                SessionProcessWatchdog.register(
                    id = wid,
                    domain = SessionProcessWatchdog.EngineDomain.SNAPLINUX,
                    label = "PRoot: ${normalizedCmd.lineSequence().firstOrNull().orEmpty().take(48)}",
                    process = started
                )
                started.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (outBuf.length < 120_000) {
                            outBuf.appendLine(line)
                        }
                        onLogLine(line)
                    }
                }
                val code = started.waitFor()
                ProotCommandResult(code, outBuf.toString(), "", System.currentTimeMillis() - startMs)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val msg = "PRoot execution error: ${RootfsSafeIo.formatIoErrorSummary(err)}"
                onLogLine(msg)
                ProotCommandResult(1, outBuf.toString(), msg, System.currentTimeMillis() - startMs)
            } finally {
                watchId?.let { SessionProcessWatchdog.unregister(it) }
                proc?.let { p ->
                    runCatching {
                        if (p.isAlive) p.destroy()
                        if (p.isAlive) p.destroyForcibly()
                    }
                }
            }
        }

        try {
            val first = execOnce(forceNoSeccomp = false, bypassEnv = false)
            val combined = first.stdout + "\n" + first.stderr
            if (first.exitCode != 0 && isNotExecutableBinaryFailure(first.exitCode, combined)) {
                val repaired = repairGuestRootfsExecutablesAndSymlinks(distroRoot, deepScanBinDirs = true)
                onLogLine("[PROOT] Repaired $repaired rootfs binary permissions; retrying directly via $guestShell without /usr/bin/env...")
                return@withContext execOnce(forceNoSeccomp = false, bypassEnv = true)
            }
            if (first.exitCode != 0 && SnapLinuxHardeningAndProvisionEngine.isSeccompSigsysFailure(first.exitCode, combined)) {
                onLogLine("[PROOT] Detected SIGSYS/seccomp rejection — retrying with PROOT_NO_SECCOMP=1...")
                return@withContext execOnce(forceNoSeccomp = true, bypassEnv = false)
            }
            first
        } finally {
            tempScriptHost?.let { RootfsSafeIo.unlinkQuietly(it.toPath()) }
        }
    }

    private data class DeferredHardLink(
        val dstRel: String,
        val srcRel: String,
        val mode: Int
    )

    private fun resolveArchiveOutputPath(canonicalRoot: File, cleanRel: String): File? {
        if (cleanRel.isBlank() || !RootfsSafeIo.isArchiveEntryPathSafe(cleanRel)) return null
        val parentRel = cleanRel.substringBeforeLast('/', "")
        val leaf = cleanRel.substringAfterLast('/')
        if (leaf.isBlank() || leaf == "." || leaf == "..") return null
        val parentDir = if (parentRel.isEmpty()) canonicalRoot else RootfsSafeIo.resolveInsideRootfs(canonicalRoot, parentRel)
        val candidate = File(parentDir, leaf)
        val rootPath = canonicalRoot.toPath().toAbsolutePath().normalize()
        val candidatePath = candidate.toPath().toAbsolutePath().normalize()
        return if (candidatePath.startsWith(rootPath)) candidate else null
    }

    private fun mergeDirectoryContentsNoFollow(srcDir: File, dstDir: File) {
        if (!srcDir.isDirectory) return
        dstDir.mkdirs()
        srcDir.listFiles()?.forEach { child ->
            val dstChild = File(dstDir, child.name)
            val isSym = runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)
            when {
                isSym -> {
                    val target = runCatching { Files.readSymbolicLink(child.toPath()).toString() }.getOrNull()
                    if (target != null && !dstChild.exists()) {
                        createSymlinkSafe(target, dstChild)
                    }
                    deleteQuietlyIncludingBrokenSymlink(child)
                }
                child.isDirectory -> {
                    mergeDirectoryContentsNoFollow(child, dstChild)
                    deleteQuietlyIncludingBrokenSymlink(child)
                }
                else -> {
                    if (!dstChild.exists()) {
                        if (!child.renameTo(dstChild)) {
                            runCatching { child.copyTo(dstChild, overwrite = false) }
                        }
                    }
                    deleteQuietlyIncludingBrokenSymlink(child)
                }
            }
        }
    }

    private fun applyTarEntryMode(file: File, entryMode: Int, isDir: Boolean) {
        val masked = entryMode and 0x1FF
        if (isDir) {
            val dirMode = (if (masked != 0) masked else 0x1ED) or 0x1C0 /* min 0700 owner, prefer 0755 */
            file.setReadable(true, false)
            file.setExecutable(true, false)
            runCatching { Os.chmod(file.absolutePath, dirMode or 0x1ED) }
        } else {
            val hasExec = (entryMode and 0x49) != 0
            val fileMode = (if (masked != 0) masked else 0x1A4) or 0x180 or (if (hasExec) 0x49 else 0)
            file.setReadable(true, false)
            if (hasExec) file.setExecutable(true, false)
            runCatching { Os.chmod(file.absolutePath, fileMode) }
        }
    }

    /**
     * Real streaming extractor for `.tar.xz`, `.tar.gz`, `.tgz`, `.tar.zst`, and `.tar` ARM64 rootfs archives.
     * Auto-detects compression by magic bytes, blocks ZipSlip traversal, handles usrmerge symlinks,
     * preserves full POSIX modes & multi-pass hardlinks (including Android 14 SELinux `Os.link` fallback),
     * auto-unwraps OCI blob archives, and verifies executable permissions on core guest binaries.
     * Runs strictly on `Dispatchers.IO`.
     */
    suspend fun extractRootfsTarArchive(
        rawStream: InputStream,
        fileNameHint: String,
        targetRootDir: File,
        onProgress: (filesExtracted: Int, bytesWritten: Long) -> Unit = { _, _ -> }
    ): RootfsExtractionStats = withContext(Dispatchers.IO) {
        targetRootDir.mkdirs()
        val canonicalRoot = targetRootDir.canonicalFile
        val buffered = BufferedInputStream(rawStream, 64 * 1024)
        buffered.mark(16)
        val magic = ByteArray(6)
        val readMagic = buffered.read(magic)
        buffered.reset()

        val detectedFormat = detectArchiveFormat(magic, readMagic, fileNameHint)
        val decompressed: InputStream = when (detectedFormat) {
            ArchiveCompression.GZIP -> GZIPInputStream(buffered, 64 * 1024)
            ArchiveCompression.XZ -> XZCompressorInputStream(buffered)
            ArchiveCompression.ZSTD -> runCatching {
                org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream(buffered)
            }.getOrElse {
                buffered
            }
            ArchiveCompression.RAW_TAR -> buffered
        }

        var filesCount = 0
        var symlinkCount = 0
        var dirCount = 0
        var totalBytes = 0L
        val deferredHardLinks = mutableListOf<DeferredHardLink>()
        val copyBuf = ByteArray(64 * 1024)

        TarArchiveInputStream(decompressed).use { tar ->
            var entry: TarArchiveEntry? = tar.nextEntry
            while (entry != null) {
                val cleanRel = entry.name.replace('\\', '/').trimStart('/').removePrefix("./").trimEnd('/')
                if (cleanRel.isNotEmpty() && !cleanRel.startsWith("dev/") && cleanRel != "dev" &&
                    RootfsSafeIo.isArchiveEntryPathSafe(cleanRel)
                ) {
                    val outFile = resolveArchiveOutputPath(canonicalRoot, cleanRel)
                    if (outFile != null) {
                        when {
                            entry.isDirectory -> {
                                val existingSym = runCatching { Files.isSymbolicLink(outFile.toPath()) }.getOrDefault(false)
                                if (!existingSym) {
                                    outFile.mkdirs()
                                    applyTarEntryMode(outFile, entry.mode, isDir = true)
                                    dirCount++
                                }
                            }
                            entry.isSymbolicLink -> {
                                outFile.parentFile?.mkdirs()
                                // Handle usrmerge tar ordering where regular files were created under outFile (e.g. bin/sh)
                                // BEFORE the tar entry bin -> usr/bin arrived.
                                if (outFile.isDirectory && !runCatching { Files.isSymbolicLink(outFile.toPath()) }.getOrDefault(false)) {
                                    val resolvedTarget = if (entry.linkName.startsWith("/")) {
                                        RootfsSafeIo.resolveInsideRootfs(canonicalRoot, entry.linkName.trimStart('/'))
                                    } else {
                                        val parentRel = cleanRel.substringBeforeLast('/', "")
                                        val joined = if (parentRel.isEmpty()) entry.linkName else "$parentRel/${entry.linkName}"
                                        RootfsSafeIo.resolveInsideRootfs(canonicalRoot, joined)
                                    }
                                    if (resolvedTarget.canonicalPath != outFile.canonicalPath) {
                                        mergeDirectoryContentsNoFollow(outFile, resolvedTarget)
                                    }
                                    RootfsSafeIo.deleteDirectoryNoFollow(outFile)
                                } else {
                                    deleteQuietlyIncludingBrokenSymlink(outFile)
                                }
                                createSymlinkSafe(entry.linkName, outFile)
                                symlinkCount++
                            }
                            entry.isLink -> {
                                val srcRel = entry.linkName.replace('\\', '/').trimStart('/').removePrefix("./").trimEnd('/')
                                if (RootfsSafeIo.isArchiveEntryPathSafe(srcRel)) {
                                    deferredHardLinks += DeferredHardLink(cleanRel, srcRel, entry.mode)
                                }
                            }
                            entry.isFile -> {
                                outFile.parentFile?.mkdirs()
                                deleteQuietlyIncludingBrokenSymlink(outFile)
                                FileOutputStream(outFile).use { fos ->
                                    var n = tar.read(copyBuf)
                                    while (n > 0) {
                                        fos.write(copyBuf, 0, n)
                                        totalBytes += n
                                        n = tar.read(copyBuf)
                                    }
                                }
                                applyTarEntryMode(outFile, entry.mode, isDir = false)
                                filesCount++
                                if (filesCount % 150 == 0) {
                                    onProgress(filesCount, totalBytes)
                                }
                            }
                        }
                    }
                }
                entry = tar.nextEntry
            }
        }

        // Resolve hardlinks in up to 4 passes (handles chained hardlinks) after regular files finish
        var pendingLinks: List<DeferredHardLink> = deferredHardLinks
        for (_pass in 0 until 4) {
            if (pendingLinks.isEmpty()) break
            val unresolved = mutableListOf<DeferredHardLink>()
            var resolvedThisPass = 0
            for (hl in pendingLinks) {
                val dst = resolveArchiveOutputPath(canonicalRoot, hl.dstRel) ?: continue
                val srcCandidate = resolveArchiveOutputPath(canonicalRoot, hl.srcRel)
                    ?: resolveGuestPathInsideRootfs(canonicalRoot, hl.srcRel)
                val srcReal = if (srcCandidate != null &&
                    runCatching { Files.isSymbolicLink(srcCandidate.toPath()) }.getOrDefault(false)
                ) {
                    resolveGuestPathInsideRootfs(canonicalRoot, hl.srcRel)
                } else {
                    srcCandidate
                }
                if (srcReal != null && srcReal.isFile) {
                    dst.parentFile?.mkdirs()
                    deleteQuietlyIncludingBrokenSymlink(dst)
                    val linked = runCatching {
                        Os.link(srcReal.absolutePath, dst.absolutePath)
                        true
                    }.getOrDefault(false)
                    if (!linked) {
                        runCatching {
                            srcReal.copyTo(dst, overwrite = true)
                            if (srcReal.canExecute() || (hl.mode and 0x49) != 0 || hasElfMagic(dst) || hasShebangMagic(dst)) {
                                applyTarEntryMode(dst, hl.mode or 0x49, isDir = false)
                            } else {
                                applyTarEntryMode(dst, hl.mode, isDir = false)
                            }
                        }
                    } else if ((hl.mode and 0x49) != 0 && !dst.canExecute()) {
                        applyTarEntryMode(dst, hl.mode, isDir = false)
                    }
                    filesCount++
                    resolvedThisPass++
                } else {
                    unresolved += hl
                }
            }
            pendingLinks = unresolved
            if (resolvedThisPass == 0) break
        }

        // Auto-unwrap single-tarball OCI image exports (e.g. Fedora-Container-Base-*.oci.tar.xz)
        // when blobs/sha256 exists without an extracted etc/ directory.
        val blobsSha = File(canonicalRoot, "blobs/sha256")
        val ociIndex = File(canonicalRoot, "index.json")
        if (blobsSha.isDirectory && ociIndex.isFile && !File(canonicalRoot, "etc").isDirectory) {
            val layerCandidates = blobsSha.listFiles()
                ?.filter { it.isFile && it.length() > 64L }
                ?.sortedBy { it.length() }
                .orEmpty()
            var unwrappedAny = false
            for (blob in layerCandidates) {
                val head = ByteArray(6)
                val n = runCatching { FileInputStream(blob).use { it.read(head) } }.getOrDefault(0)
                val isLayerArchive = (n >= 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()) ||
                    (n >= 6 && head[0] == 0xFD.toByte() && head[1] == '7'.code.toByte()) ||
                    (n >= 4 && head[0] == 0x28.toByte() && head[1] == 0xB5.toByte())
                if (isLayerArchive) {
                    val sub = runCatching {
                        FileInputStream(blob).use { fis ->
                            extractRootfsTarArchive(fis, "${blob.name}.tar.gz", canonicalRoot, onProgress)
                        }
                    }.getOrNull()
                    if (sub != null && sub.extractedFiles > 0) {
                        filesCount += sub.extractedFiles
                        symlinkCount += sub.extractedSymlinks
                        dirCount += sub.extractedDirs
                        totalBytes += sub.totalBytes
                        unwrappedAny = true
                    }
                }
            }
            if (unwrappedAny) {
                RootfsSafeIo.deleteDirectoryNoFollow(File(canonicalRoot, "blobs"))
                deleteQuietlyIncludingBrokenSymlink(ociIndex)
                deleteQuietlyIncludingBrokenSymlink(File(canonicalRoot, "oci-layout"))
            }
        }

        if (filesCount == 0 && symlinkCount == 0) {
            throw IllegalStateException("Archive contained zero extractable rootfs files ($fileNameHint)")
        }

        repairGuestRootfsExecutablesAndSymlinks(canonicalRoot, deepScanBinDirs = true)
        onProgress(filesCount, totalBytes)
        RootfsExtractionStats(filesCount, symlinkCount, dirCount, totalBytes)
    }

    private fun deleteQuietlyIncludingBrokenSymlink(file: File) {
        runCatching { Files.deleteIfExists(file.toPath()) }
            .onFailure { runCatching { file.delete() } }
    }

    private fun createSymlinkSafe(target: String, linkFile: File) {
        val osOk = runCatching {
            Os.symlink(target, linkFile.absolutePath)
            true
        }.getOrDefault(false)
        if (!osOk) {
            runCatching {
                Files.createSymbolicLink(linkFile.toPath(), Paths.get(target))
            }
        }
    }

    private fun downloadUrlToFile(
        urlStr: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        destFile.parentFile?.mkdirs()
        val req = Request.Builder()
            .url(urlStr)
            .header("User-Agent", "SnapVM-Studio/2.0 (Android; aarch64)")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} from $urlStr")
            }
            val body = resp.body ?: throw IllegalStateException("Empty HTTP response from $urlStr")
            val total = body.contentLength()
            var downloaded = 0L
            var lastEmit = 0L
            val buf = ByteArray(64 * 1024)
            try {
                BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                    FileOutputStream(destFile).use { fos ->
                        var n = input.read(buf)
                        while (n > 0) {
                            fos.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 200L) {
                                lastEmit = now
                                onProgress(downloaded, total)
                            }
                            n = input.read(buf)
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { destFile.delete() }
                throw t
            }
            if (downloaded == 0L) {
                runCatching { destFile.delete() }
                throw IllegalStateException("HTTP 200 returned empty 0-byte body from $urlStr")
            }
            onProgress(downloaded, total.takeIf { it > 0L } ?: downloaded)
        }
    }

    /**
     * Generates persistent `/etc/machine-id` + `/var/lib/dbus/machine-id`, unified HiDPI,
     * Xft/FreeType LCD subpixel, PulseAudio `127.0.0.1:4713`, `DISPLAY=127.0.0.1:0`, `~/SnapShared`,
     * `/mnt/WineDrives`, `snap-appimage`, custom `onBoot` hook, Power-OS Suite (`uca.xml`, `snap-svc`,
     * `rofi`, `conky`, PRoot-safe `firefox`, borderless `xfdesktop` + 4-mode layout), Steam/MangoHud
     * shims, and Section 4 `SnapOS-Obsidian-Rural` theme + `SnapOS-Icons`.
     */
    fun writeSharpnessAndIntegrationConfigs(
        filesDir: File,
        distroRoot: File,
        desktopProfile: DesktopGuiProfile,
        dpi: Int = 120,
        scaleFactor: Float = 1.25f,
        themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
        desktopLayout: SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout =
            SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
        screenWidth: Int = 1280,
        screenHeight: Int = 720,
        isAdrenoGpu: Boolean = false,
        enableMangoHud: Boolean = false,
        onBootScript: String = "",
        distroId: String = "",
        dnsServers: List<String> = emptyList(),
        onWarn: (String) -> Unit = {}
    ) {
        val effectiveDnsServers = if (dnsServers.isNotEmpty()) {
            dnsServers
        } else {
            WineNetworkBridgeManager.resolveEffectiveDnsServers(filesDir = filesDir)
        }
        val sharedHost = SnapShellEngine.sharedDir(filesDir).apply { mkdirs() }
        listOf(
            ROOTFS_DIR_NAME,
            CONTAINERS_DIR_NAME,
            ROOTFS_CACHE_DIR_NAME,
            BIN_DIR_NAME,
            PROOT_TMP_SUBDIR,
            PROOT_SHM_SUBDIR,
            "wine_drives_bridge",
            "wine_prefixes_bridge"
        ).forEach { File(filesDir, it).mkdirs() }
        RootfsSafeIo.resolveInsideRootfs(distroRoot, "mnt/WineDrives/.keep").parentFile?.mkdirs()
        RootfsSafeIo.resolveInsideRootfs(distroRoot, "mnt/WinePrefixes/.keep").parentFile?.mkdirs()
        RootfsSafeIo.resolveInsideRootfs(distroRoot, "dev/shm/.keep").parentFile?.mkdirs()

        // 0. Hardened PRoot guest environment: writable /root, /tmp, /var/tmp, /dev/shm (1777),
        //    etc/hosts, persistent machine-id, live DNS sync, 99snap-proot, policy-rc.d, clean ARM64 sources.list
        SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
            distroRoot = distroRoot,
            distroId = distroId,
            liveDnsServers = effectiveDnsServers
        )

        // Ensure Alpine community repo is enabled so xfce4 / firefox / thunar install cleanly
        val apkRepos = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/apk/repositories")
        if (apkRepos.isFile && !Files.isSymbolicLink(apkRepos.toPath())) {
            val lines = runCatching { apkRepos.readLines() }.getOrDefault(emptyList())
            val updated = lines.map { line ->
                if (line.trimStart().startsWith("#") && line.contains("community")) {
                    line.trimStart().removePrefix("#").trimStart()
                } else line
            }
            val nextBody = if (updated.none { it.contains("community") }) {
                val inferredCommunity = updated.firstOrNull { it.contains("/main") }
                    ?.trim()
                    ?.replace("/main", "/community")
                    ?: run {
                        val relFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "etc/alpine-release")
                        val ver = runCatching {
                            if (relFile.isFile) relFile.readText().trim().split(".").take(2).joinToString(".") else ""
                        }.getOrDefault("")
                        val branch = if (ver.matches(Regex("""\d+\.\d+"""))) "v$ver" else "latest-stable"
                        "https://dl-cdn.alpinelinux.org/alpine/$branch/community"
                    }
                (updated + inferredCommunity).joinToString("\n") + "\n"
            } else {
                updated.joinToString("\n") + "\n"
            }
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/apk/repositories", nextBody)
        }

        // 2. Crisp HiDPI (NO double-scaling: Xft.dpi carries fractional scale, GDK_DPI_SCALE compensates integer GDK_SCALE only)
        val clampedDpi = dpi.coerceIn(96, 240)
        val intGdkScale = if (scaleFactor >= 1.75f) 2 else 1
        val compensatedGdkDpiScale = String.format(Locale.US, "%.3f", 1.0f / intGdkScale.toFloat())
        val deviceTz = syncGuestTimezoneToDevice(distroRoot)
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "etc/profile.d/snapvm_hidpi.sh",
            buildString {
                appendLine("#!/bin/sh")
                appendLine("export DISPLAY=\"\${DISPLAY:-127.0.0.1:${SnapDisplayPortPool.LINUX_DISPLAY_MIN}}\"")
                appendLine("export PULSE_SERVER=\"tcp:127.0.0.1:4713\"")
                appendLine("export TZ=\"\${TZ:-$deviceTz}\"")
                appendLine("export LANG=\"C.UTF-8\"")
                appendLine("export LC_ALL=\"C.UTF-8\"")
                appendLine("export TMPDIR=\"/tmp\"")
                appendLine("export GSETTINGS_BACKEND=\"keyfile\"")
                appendLine("export GDK_DISABLE_SHM=\"1\"")
                appendLine("export GDK_CORE_DEVICE_EVENTS=\"1\"")
                appendLine("export GTK_OVERLAY_SCROLLING=\"1\"")
                appendLine("export NO_AT_BRIDGE=\"1\"")
                appendLine("export MESA_GLTHREAD=\"true\"")
                appendLine("export __GL_THREADED_OPTIMIZATIONS=\"1\"")
                appendLine("export MESA_SHADER_CACHE_DIR=\"\${HOME:-/root}/.cache/mesa_shader_cache\"")
                appendLine("export FONTCONFIG_CACHE_DIR=\"\${HOME:-/root}/.cache/fontconfig\"")
                appendLine("export QT_X11_NO_MITSHM=\"1\"")
                appendLine("export QT_XCB_NO_XI2=\"1\"")
                appendLine("export GDK_SCALE=\"$intGdkScale\"")
                appendLine("export GDK_DPI_SCALE=\"$compensatedGdkDpiScale\"")
                appendLine("export XFT_DPI=\"$clampedDpi\"")
                appendLine("export QT_AUTO_SCREEN_SCALE_FACTOR=\"0\"")
                appendLine("export QT_XKB_CONFIG_ROOT=\"/usr/share/X11/xkb\"")
                appendLine("export XKB_CONFIG_ROOT=\"/usr/share/X11/xkb\"")
                appendLine("export XDG_DATA_DIRS=\"/root/.local/share:/usr/local/share:/usr/share\"")
                appendLine("export QT_SCALE_FACTOR=\"${String.format(Locale.US, "%.2f", scaleFactor.coerceIn(1.0f, 2.0f))}\"")
                appendLine("export FREETYPE_PROPERTIES=\"truetype:interpreter-version=40 cff:no-stem-darkening=0\"")
                appendLine("export SNAPSHARED=\"/root/SnapShared\"")
                appendLine("export SNAPSHARED_HOST=\"${sharedHost.absolutePath}\"")
                appendLine("export SNAP_DESKTOP_CMD=\"${desktopProfile.startCommand}\"")
            }
        )

        // 3. Xresources for razor-sharp Xft LCD subpixel antialiasing
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "root/.Xresources",
            buildString {
                appendLine("Xft.dpi: $clampedDpi")
                appendLine("Xft.antialias: true")
                appendLine("Xft.hinting: true")
                appendLine("Xft.hintstyle: hintslight")
                appendLine("Xft.rgba: rgb")
                appendLine("Xft.lcdfilter: lcddefault")
            }
        )

        // 4. FUSE-less snap-appimage runner (--appimage-extract-and-run) + SnapLinux Helper Suite
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-appimage",
            buildString {
                appendLine("#!/bin/sh")
                appendLine("# FUSE-less AppImage runner for Android PRoot/SnapLinux")
                appendLine("if [ -z \"\$1\" ]; then echo \"Usage: snap-appimage <App.AppImage> [args...]\"; exit 1; fi")
                appendLine("APP=\"\$1\"; shift")
                appendLine("chmod +x \"\$APP\" 2>/dev/null || true")
                appendLine("export APPIMAGE_EXTRACT_AND_RUN=1")
                appendLine("exec \"\$APP\" --appimage-extract-and-run \"\$@\"")
            },
            executable = true
        )
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-info",
            """
            #!/bin/sh
            echo "=== SnapLinux Container Info ==="
            if [ -f /etc/os-release ]; then
                . /etc/os-release
                echo "Distro   : ${'$'}{PRETTY_NAME:-Unknown}"
            fi
            echo "Arch     : $(uname -m) | Kernel: $(uname -r)"
            echo "CPU Cores: $(nproc 2>/dev/null || echo 1)"
            echo "DISPLAY  : ${'$'}{DISPLAY:-unset} | PULSE: ${'$'}{PULSE_SERVER:-unset}"
            echo "GPU Env  : backend=${'$'}{SNAPVM_GPU_BACKEND:-auto} gallium=${'$'}{GALLIUM_DRIVER:-default} vk=${'$'}{VK_ICD_FILENAMES:-none}"
            echo "Mounts   : /root/SnapShared $([ -d /root/SnapShared ] && echo '[OK]' || echo '[MISSING]') | /mnt/WineDrives $([ -d /mnt/WineDrives ] && echo '[OK]' || echo '[MISSING]')"
            free -h 2>/dev/null || true
            """.trimIndent() + "\n",
            executable = true
        )
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-gpu-test",
            """
            #!/bin/sh
            echo "=== SnapLinux GPU Probe ==="
            echo "GALLIUM_DRIVER=${'$'}{GALLIUM_DRIVER:-auto} LIBGL_ALWAYS_SOFTWARE=${'$'}{LIBGL_ALWAYS_SOFTWARE:-0} MESA_GLTHREAD=${'$'}{MESA_GLTHREAD:-false}"
            echo "VK_ICD_FILENAMES=${'$'}{VK_ICD_FILENAMES:-none}"
            if [ -r /dev/kgsl-3d0 ]; then echo "/dev/kgsl-3d0: READABLE"; else echo "/dev/kgsl-3d0: unavailable"; fi
            if command -v glxinfo >/dev/null 2>&1; then glxinfo -B 2>&1 | head -n 25; else echo "glxinfo not installed (install mesa-utils)"; fi
            if command -v vulkaninfo >/dev/null 2>&1; then vulkaninfo --summary 2>&1 | head -n 25; fi
            """.trimIndent() + "\n",
            executable = true
        )
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-fix-perms",
            """
            #!/bin/sh
            mkdir -p /tmp/.X11-unix /tmp/.ICE-unix /tmp/runtime-root /dev/shm /run/dbus /run/user/0 /root/.cache/mesa_shader_cache /root/.cache/fontconfig
            chmod 1777 /tmp /tmp/.X11-unix /tmp/.ICE-unix /var/tmp /dev/shm 2>/dev/null || true
            chmod 0700 /tmp/runtime-root /run/user/0 2>/dev/null || true
            chmod 0755 /run/dbus /usr/local/bin/snap-* 2>/dev/null || true
            echo "[snap-fix-perms] PRoot permissions & sockets repaired."
            """.trimIndent() + "\n",
            executable = true
        )
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-clean",
            """
            #!/bin/sh
            if command -v apt-get >/dev/null 2>&1; then apt-get clean >/dev/null 2>&1 || true; fi
            if command -v apk >/dev/null 2>&1; then apk cache clean >/dev/null 2>&1 || true; fi
            if command -v pacman >/dev/null 2>&1; then pacman -Scc --noconfirm >/dev/null 2>&1 || true; fi
            if command -v dnf >/dev/null 2>&1; then dnf clean all >/dev/null 2>&1 || true; fi
            rm -rf /tmp/*.log /root/.cache/thumbnails/* 2>/dev/null || true
            echo "[snap-clean] Package & thumbnail caches cleaned."
            """.trimIndent() + "\n",
            executable = true
        )
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-pkg-search",
            """
            #!/bin/sh
            if [ -z "${'$'}1" ]; then echo "Usage: snap-pkg-search <query>"; exit 1; fi
            if command -v apt-cache >/dev/null 2>&1; then exec apt-cache search "${'$'}@"
            elif command -v apk >/dev/null 2>&1; then exec apk search "${'$'}@"
            elif command -v pacman >/dev/null 2>&1; then exec pacman -Ss "${'$'}@"
            elif command -v dnf >/dev/null 2>&1; then exec dnf search "${'$'}@"
            else echo "No supported package manager found."; exit 1; fi
            """.trimIndent() + "\n",
            executable = true
        )
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-pkg-install",
            """
            #!/bin/sh
            if [ -z "${'$'}1" ]; then echo "Usage: snap-pkg-install <pkg1> [pkg2...]"; exit 1; fi
            if command -v apt-get >/dev/null 2>&1; then
                DEBIAN_FRONTEND=noninteractive apt-get update && exec apt-get install -y --no-install-recommends "${'$'}@"
            elif command -v apk >/dev/null 2>&1; then
                exec apk add --no-cache "${'$'}@"
            elif command -v pacman >/dev/null 2>&1; then
                exec pacman -Sy --noconfirm --needed "${'$'}@"
            elif command -v dnf >/dev/null 2>&1; then
                exec dnf install -y "${'$'}@"
            else
                echo "No supported package manager found."
                exit 1
            fi
            """.trimIndent() + "\n",
            executable = true
        )

        // 4b. Optional user custom onBoot startup script
        val onBootFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/snapos/on_boot.sh")
        if (onBootScript.isNotBlank()) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.config/snapos/on_boot.sh",
                "#!/bin/sh\n${onBootScript.trim()}\n",
                executable = true
            )
        } else if (onBootFile.exists() || Files.isSymbolicLink(onBootFile.toPath())) {
            RootfsSafeIo.unlinkQuietly(onBootFile.toPath())
        }

        // 5. Full Section 4+5+6+12 Custom SnapOS Theme, SVG Icon Pack, Wallpaper, Borderless XFCE4 XMLs,
        //    4-mode Layout, Thunar uca.xml, snap-svc, rofi/conky, PRoot-safe Firefox, Steam & MangoHud
        SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
            distroRoot = distroRoot,
            theme = themeId,
            dpi = clampedDpi,
            apiPort = SnapApiBridgeServer.activePort,
            apiToken = SnapApiBridgeServer.sessionToken,
            desktopLayout = desktopLayout,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            isAdrenoGpu = isAdrenoGpu,
            enableMangoHud = enableMangoHud,
            onWarn = onWarn
        )
    }

    /**
     * Real Online HTTPS Provisioner:
     * 1. StatFs 3x storage preflight
     * 2. Auto-provisions ARM64 `proot` binary into `filesDir/snaplinux_bin/proot`
     * 3. Downloads real ARM64 rootfs tarball over HTTPS with live MB progress
     * 4. Extracts real rootfs files/symlinks into `filesDir/snaplinux_rootfs/<distro_id>/`
     * 5. Injects HiDPI, PulseAudio, DNS, SnapOS-Obsidian-Rural theme, SVG icon pack, wallpaper, and XFCE4 XMLs
     *
     * Runs strictly on `Dispatchers.IO`. Zero skeleton/simulated directories.
     */
    suspend fun provisionDistroWorkspace(
        context: Context,
        distro: LinuxDistroSpec,
        desktopProfile: DesktopGuiProfile,
        dpi: Int = 120,
        themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
        onStep: (ProvisionStepUpdate) -> Unit = {}
    ): Result<InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        if (distro.rootfsUrlArm64.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Distro '${distro.displayName}' requires local .tar.xz / .tar.gz import.")
            )
        }
        val totalSteps = 5
        val filesDir = context.filesDir
        val rootDir = distroRootDir(filesDir, distro.id)
        val dlDir = File(context.cacheDir, DOWNLOADS_SUBDIR).apply { mkdirs() }
        val ext = if (distro.rootfsUrlArm64.endsWith(".xz")) "tar.xz" else "tar.gz"
        val archiveFile = File(dlDir, "${distro.id}_rootfs.$ext.part")

        onStep(ProvisionStepUpdate(1, totalSteps, "Storage Preflight", "Checking StatFs 3x headroom for ${distro.displayName}...", 0.08f))
        val preflight = SnapStorageManager.checkDownloadAndExtractPreflight(
            targetDir = snapLinuxRoot(filesDir),
            compressedBytes = distro.approxSizeMb.toLong().coerceAtLeast(8L) * 1024L * 1024L,
            unpackedEstimateBytes = (distro.approxSizeMb.toLong().coerceAtLeast(16L) * 3L) * 1024L * 1024L
        )
        if (!preflight.allowed) {
            return@withContext Result.failure(IllegalStateException(preflight.message))
        }

        runCatching {
            SnapStorageManager.withSingleFlightAssetLock("snaplinux_${distro.id}", archiveFile) {
                onStep(ProvisionStepUpdate(2, totalSteps, "ARM64 PRoot Binary", "Verifying/downloading real ARM64 proot binary...", 0.18f))
                ensureProotBinary(context) { line ->
                    onStep(ProvisionStepUpdate(2, totalSteps, "ARM64 PRoot Binary", line, 0.22f))
                }.getOrThrow()

                onStep(ProvisionStepUpdate(3, totalSteps, "Downloading Rootfs", "Connecting to ${distro.rootfsUrlArm64}...", 0.28f))
                val urls = listOf(distro.rootfsUrlArm64) + distro.fallbackUrlsArm64
                var downloadedUrl = ""
                var lastErr: Throwable? = null
                for (rawUrl in urls) {
                    val attempt = runCatching {
                        val resolvedUrl = resolveRootfsCandidateUrl(rawUrl, distro.id)
                        downloadUrlToFile(resolvedUrl, archiveFile) { done, total ->
                            val mbDone = String.format(Locale.US, "%.2f", done / (1024.0 * 1024.0))
                            val mbTotal = if (total > 0L) String.format(Locale.US, "%.2f", total / (1024.0 * 1024.0)) else "?"
                            val frac = if (total > 0L) 0.28f + 0.34f * (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.45f
                            onStep(ProvisionStepUpdate(3, totalSteps, "Downloading Rootfs", "Downloaded $mbDone MB / $mbTotal MB", frac))
                        }
                        resolvedUrl
                    }
                    if (attempt.isSuccess && archiveFile.length() > 64 * 1024L) {
                        downloadedUrl = attempt.getOrThrow()
                        break
                    } else {
                        lastErr = attempt.exceptionOrNull()
                        runCatching { archiveFile.delete() }
                        onStep(ProvisionStepUpdate(3, totalSteps, "Downloading Rootfs", "Mirror failed ($rawUrl): ${lastErr?.message}", 0.30f))
                    }
                }
                if (downloadedUrl.isEmpty()) {
                    throw IllegalStateException("Rootfs download failed: ${lastErr?.message ?: "no reachable mirrors"}")
                }

                onStep(ProvisionStepUpdate(4, totalSteps, "Extracting Rootfs", "Extracting real Linux rootfs (${archiveFile.length() / (1024 * 1024)} MB archive) into ${rootDir.name}...", 0.65f))
                if (rootDir.exists()) {
                    RootfsSafeIo.deleteDirectoryNoFollow(rootDir)
                }
                rootDir.mkdirs()
                val stats = FileInputStream(archiveFile).use { fis ->
                    extractRootfsTarArchive(fis, downloadedUrl, rootDir) { count, bytes ->
                        val mb = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))
                        onStep(ProvisionStepUpdate(4, totalSteps, "Extracting Rootfs", "Extracted $count files ($mb MB)...", 0.80f))
                    }
                }
                runCatching { archiveFile.delete() }

                finalizeProvisionedRootfs(
                    filesDir = filesDir,
                    rootDir = rootDir,
                    distro = distro,
                    desktopProfile = desktopProfile,
                    dpi = dpi,
                    themeId = themeId,
                    stats = stats,
                    onStep = onStep
                )
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * XoDos-style Local Rootfs Archive Importer via Android SAF (`Uri` from `OpenDocument`).
     * Extracts any `.tar.xz`, `.tar.gz`, `.tgz`, or `.tar` ARM64 rootfs offline on `Dispatchers.IO`.
     */
    suspend fun importLocalRootfsUri(
        context: Context,
        uri: Uri,
        displayName: String,
        targetDistroId: String? = null,
        desktopProfile: DesktopGuiProfile = DesktopGuiProfile.XFCE_4_20,
        dpi: Int = 120,
        themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
        onStep: (ProvisionStepUpdate) -> Unit = {}
    ): Result<InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        val distroId = targetDistroId ?: inferDistroIdFromFilename(displayName)
        val rootDir = distroRootDir(context.filesDir, distroId)
        val totalSteps = 5

        runCatching {
            SnapStorageManager.withSingleFlightAssetLock("snaplinux_import_$distroId", null) {
                onStep(ProvisionStepUpdate(1, totalSteps, "Local Import Preflight", "Preparing offline import of $displayName -> $distroId...", 0.10f))
                ensureProotBinary(context) { line ->
                    onStep(ProvisionStepUpdate(2, totalSteps, "ARM64 PRoot Binary", line, 0.25f))
                }

                onStep(ProvisionStepUpdate(3, totalSteps, "Extracting Local Archive", "Streaming $displayName into ${rootDir.name}...", 0.40f))
                val stats = extractRootfsAtomicallyWithRollback(rootDir) { stagingDir ->
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Cannot open selected archive URI")
                    input.use { stream ->
                        extractRootfsTarArchive(stream, displayName, stagingDir) { count, bytes ->
                            val mb = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))
                            onStep(ProvisionStepUpdate(3, totalSteps, "Extracting Local Archive", "Extracted $count files ($mb MB)...", 0.72f))
                        }
                    }
                }

                val detectedPm = detectPackageManager(rootDir)
                val baseSpec = DISTRO_CATALOG.firstOrNull { it.id == distroId }?.copy(pkgManager = detectedPm)
                    ?: LinuxDistroSpec(
                        id = distroId,
                        displayName = displayName.substringBefore('.'),
                        version = "Local Import",
                        pkgManager = detectedPm,
                        rootfsUrlArm64 = "",
                        approxSizeMb = (stats.totalBytes / (1024L * 1024L)).toInt(),
                        description = "Offline imported ARM64 Linux rootfs ($displayName)",
                        defaultShell = if (hasGuestBinary(rootDir, "bash")) "/bin/bash" else "/bin/sh"
                    )

                finalizeProvisionedRootfs(
                    filesDir = context.filesDir,
                    rootDir = rootDir,
                    distro = baseSpec,
                    desktopProfile = desktopProfile,
                    dpi = dpi,
                    themeId = themeId,
                    stats = stats,
                    onStep = onStep
                )
            }
        }
    }

    /**
     * Imports a local rootfs archive directly from a readable `File` (e.g., `Downloads/SnapVM_Rootfs/`).
     */
    suspend fun importLocalRootfsFile(
        context: Context,
        archiveFile: File,
        targetDistroId: String? = null,
        desktopProfile: DesktopGuiProfile = DesktopGuiProfile.XFCE_4_20,
        dpi: Int = 120,
        themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
        onStep: (ProvisionStepUpdate) -> Unit = {}
    ): Result<InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        if (!archiveFile.isFile || !archiveFile.canRead()) {
            return@withContext Result.failure(IllegalStateException("Archive file is not readable: ${archiveFile.absolutePath}"))
        }
        val distroId = targetDistroId ?: inferDistroIdFromFilename(archiveFile.name)
        val rootDir = distroRootDir(context.filesDir, distroId)
        val totalSteps = 5

        runCatching {
            SnapStorageManager.withSingleFlightAssetLock("snaplinux_import_$distroId", null) {
                onStep(ProvisionStepUpdate(1, totalSteps, "Local File Preflight", "Checking StatFs 3x headroom for ${archiveFile.name}...", 0.10f))
                val preflight = SnapStorageManager.checkDownloadAndExtractPreflight(
                    targetDir = snapLinuxRoot(context.filesDir),
                    compressedBytes = archiveFile.length(),
                    unpackedEstimateBytes = archiveFile.length() * 3L
                )
                if (!preflight.allowed) throw IllegalStateException(preflight.message)

                ensureProotBinary(context) { line ->
                    onStep(ProvisionStepUpdate(2, totalSteps, "ARM64 PRoot Binary", line, 0.25f))
                }

                onStep(ProvisionStepUpdate(3, totalSteps, "Extracting Local Archive", "Extracting ${archiveFile.name}...", 0.45f))
                val stats = extractRootfsAtomicallyWithRollback(rootDir) { stagingDir ->
                    FileInputStream(archiveFile).use { fis ->
                        extractRootfsTarArchive(fis, archiveFile.name, stagingDir) { count, bytes ->
                            val mb = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))
                            onStep(ProvisionStepUpdate(3, totalSteps, "Extracting Local Archive", "Extracted $count files ($mb MB)...", 0.72f))
                        }
                    }
                }

                val detectedPm = detectPackageManager(rootDir)
                val baseSpec = DISTRO_CATALOG.firstOrNull { it.id == distroId }?.copy(pkgManager = detectedPm)
                    ?: LinuxDistroSpec(
                        id = distroId,
                        displayName = archiveFile.name.substringBefore('.'),
                        version = "Local Import",
                        pkgManager = detectedPm,
                        rootfsUrlArm64 = "",
                        approxSizeMb = (stats.totalBytes / (1024L * 1024L)).toInt(),
                        description = "Offline imported ARM64 Linux rootfs (${archiveFile.name})",
                        defaultShell = if (hasGuestBinary(rootDir, "bash")) "/bin/bash" else "/bin/sh"
                    )

                finalizeProvisionedRootfs(
                    filesDir = context.filesDir,
                    rootDir = rootDir,
                    distro = baseSpec,
                    desktopProfile = desktopProfile,
                    dpi = dpi,
                    themeId = themeId,
                    stats = stats,
                    onStep = onStep
                )
            }
        }
    }

    private fun finalizeProvisionedRootfs(
        filesDir: File,
        rootDir: File,
        distro: LinuxDistroSpec,
        desktopProfile: DesktopGuiProfile,
        dpi: Int,
        themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
        stats: RootfsExtractionStats,
        onStep: (ProvisionStepUpdate) -> Unit
    ): InstalledSnapLinuxInstance {
        val totalSteps = 5
        onStep(ProvisionStepUpdate(5, totalSteps, "Theme, XFCE4 & Integration", "Injecting SnapOS-Obsidian-Rural theme, SVG icons, wallpaper, XFCE4 XMLs & DNS...", 0.92f))
        val scale = (dpi / 96f).coerceIn(1.0f, 2.0f)
        val detectedPm = detectPackageManager(rootDir, distro.pkgManager)
        val finalDistro = distro.copy(pkgManager = detectedPm)

        writeSharpnessAndIntegrationConfigs(
            filesDir = filesDir,
            distroRoot = rootDir,
            desktopProfile = desktopProfile,
            dpi = dpi,
            scaleFactor = scale,
            themeId = themeId,
            distroId = finalDistro.id
        )

        SnapLinuxHardeningAndProvisionEngine.writeResilientDesktopInstallScript(
            distroRoot = rootDir,
            pm = detectedPm,
            desktopProfile = desktopProfile,
            distroId = finalDistro.id
        )
        RootfsSafeIo.safeWriteRootfsText(
            rootfsDir = rootDir,
            relativePath = "usr/local/bin/snap-bootstrap-desktop",
            content = "#!/bin/sh\nexec /bin/sh /usr/local/bin/snap-tier-install.sh\n",
            executable = true
        )

        val createdAt = System.currentTimeMillis()
        RootfsSafeIo.safeWriteFileAtomic(
            target = File(rootDir, ".snaplinux_meta"),
            content = buildString {
                appendLine("distro=${finalDistro.id}")
                appendLine("displayName=${finalDistro.displayName}")
                appendLine("version=${finalDistro.version}")
                appendLine("desktop=${desktopProfile.id}")
                appendLine("hidpiScale=$scale")
                appendLine("createdAtMs=$createdAt")
                appendLine("extractedFiles=${stats.extractedFiles}")
                appendLine("extractedBytes=${stats.totalBytes}")
            }
        )

        val mb = String.format(Locale.US, "%.1f", stats.totalBytes / (1024.0 * 1024.0))
        onStep(
            ProvisionStepUpdate(
                5, totalSteps, "Ready",
                "${finalDistro.displayName} extracted (${stats.extractedFiles} files, $mb MB) with SnapOS-Obsidian-Rural theme.",
                1.0f
            )
        )
        val cfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
            containerId = finalDistro.id,
            name = finalDistro.displayName,
            distroId = finalDistro.id,
            desktopProfileId = desktopProfile.id,
            dpi = dpi,
            themeId = themeId,
            createdAtMs = createdAt
        )
        SnapLinuxContainerConfigStore.saveConfig(rootDir, cfg)
        return InstalledSnapLinuxInstance(
            distro = finalDistro,
            rootDir = rootDir,
            desktopProfile = desktopProfile,
            hidpiScale = scale,
            createdAtMs = createdAt,
            diskBytes = stats.totalBytes,
            fileCount = stats.extractedFiles,
            containerId = cfg.containerId,
            containerDir = rootDir,
            config = cfg
        )
    }

    /**
     * Multi-Container SnapLinux Provisioner (`filesDir/snaplinux_containers/<container_id>/rootfs/`
     * + `config.json`) backed by the local `snaplinux_rootfs_cache/` so creating additional containers
     * of the same distro extracts instantaneously without re-downloading!
     */
    suspend fun provisionMultiContainer(
        context: Context,
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig,
        distro: LinuxDistroSpec,
        isAdrenoGpu: Boolean = false,
        onStep: (ProvisionStepUpdate) -> Unit = {}
    ): Result<InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        if (distro.rootfsUrlArm64.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Distro '${distro.displayName}' requires local .tar.xz / .tar.gz import.")
            )
        }
        val totalSteps = 5
        val filesDir = context.filesDir
        val uniqueId = if (containerDir(filesDir, config.containerId).exists()) {
            generateUniqueContainerId(filesDir, config.name, distro.id)
        } else {
            sanitizeContainerId(config.containerId)
        }
        val finalConfig = config.copy(
            containerId = uniqueId,
            distroId = distro.id,
            createdAtMs = System.currentTimeMillis()
        )
        val cDir = containerDir(filesDir, uniqueId)
        val rootfsDir = File(cDir, "rootfs")

        onStep(ProvisionStepUpdate(1, totalSteps, "Storage Preflight", "Checking StatFs 3x headroom for '${finalConfig.name}' (${distro.displayName})...", 0.08f))
        val preflight = SnapStorageManager.checkDownloadAndExtractPreflight(
            targetDir = snapLinuxContainersRoot(filesDir),
            compressedBytes = distro.approxSizeMb.toLong().coerceAtLeast(8L) * 1024L * 1024L,
            unpackedEstimateBytes = (distro.approxSizeMb.toLong().coerceAtLeast(16L) * 3L) * 1024L * 1024L
        )
        if (!preflight.allowed) {
            return@withContext Result.failure(IllegalStateException(preflight.message))
        }

        runCatching {
            SnapStorageManager.withSingleFlightAssetLock("snaplinux_container_$uniqueId", null) {
                onStep(ProvisionStepUpdate(2, totalSteps, "ARM64 PRoot Binary", "Verifying/downloading real ARM64 proot binary...", 0.18f))
                ensureArm64ProotBinary(context) { line ->
                    onStep(ProvisionStepUpdate(2, totalSteps, "ARM64 PRoot Binary", line, 0.22f))
                }.getOrThrow()

                // Reuse cached tarball if present, otherwise download & save into snaplinux_rootfs_cache/
                var archiveToExtract = findCachedRootfsTarball(filesDir, distro.id)
                var sourceHint = archiveToExtract?.name ?: distro.rootfsUrlArm64
                if (archiveToExtract != null) {
                    onStep(ProvisionStepUpdate(3, totalSteps, "Rootfs Cache Hit", "Reusing cached ${archiveToExtract.name} (${archiveToExtract.length() / (1024 * 1024)} MB) — zero re-download!", 0.58f))
                } else {
                    val dlDir = File(context.cacheDir, DOWNLOADS_SUBDIR).apply { mkdirs() }
                    val ext = if (distro.rootfsUrlArm64.endsWith(".xz")) "tar.xz" else "tar.gz"
                    val partFile = File(dlDir, "${distro.id}_rootfs_${System.nanoTime()}.$ext.part")
                    val urls = listOf(distro.rootfsUrlArm64) + distro.fallbackUrlsArm64
                    var downloadedUrl = ""
                    var lastErr: Throwable? = null
                    onStep(ProvisionStepUpdate(3, totalSteps, "Downloading Rootfs", "Fetching ${distro.displayName} into local cache...", 0.28f))
                    for (rawUrl in urls) {
                        val attempt = runCatching {
                            val resolvedUrl = resolveRootfsCandidateUrl(rawUrl, distro.id)
                            downloadUrlToFile(resolvedUrl, partFile) { done, total ->
                                val mbDone = String.format(Locale.US, "%.2f", done / (1024.0 * 1024.0))
                                val mbTotal = if (total > 0L) String.format(Locale.US, "%.2f", total / (1024.0 * 1024.0)) else "?"
                                val frac = if (total > 0L) 0.28f + 0.34f * (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.45f
                                onStep(ProvisionStepUpdate(3, totalSteps, "Downloading Rootfs", "Downloaded $mbDone MB / $mbTotal MB", frac))
                            }
                            resolvedUrl
                        }
                        if (attempt.isSuccess && partFile.length() > 64 * 1024L) {
                            downloadedUrl = attempt.getOrThrow()
                            break
                        } else {
                            lastErr = attempt.exceptionOrNull()
                            runCatching { partFile.delete() }
                            onStep(ProvisionStepUpdate(3, totalSteps, "Downloading Rootfs", "Mirror failed ($rawUrl): ${lastErr?.message}", 0.30f))
                        }
                    }
                    if (downloadedUrl.isEmpty()) {
                        throw IllegalStateException("Rootfs download failed: ${lastErr?.message ?: "no reachable mirrors"}")
                    }
                    val actualExt = if (downloadedUrl.endsWith(".xz", ignoreCase = true) || downloadedUrl.endsWith(".txz", ignoreCase = true)) "tar.xz" else ext
                    archiveToExtract = cacheRootfsTarball(filesDir, distro.id, partFile, actualExt)
                    sourceHint = downloadedUrl
                    runCatching { partFile.delete() }
                }

                onStep(ProvisionStepUpdate(4, totalSteps, "Extracting Container", "Extracting into snaplinux_containers/$uniqueId/rootfs...", 0.65f))
                val stats = extractRootfsAtomicallyWithRollback(rootfsDir) { stagingDir ->
                    FileInputStream(archiveToExtract).use { fis ->
                        extractRootfsTarArchive(fis, sourceHint, stagingDir) { count, bytes ->
                            val mb = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))
                            onStep(ProvisionStepUpdate(4, totalSteps, "Extracting Container", "Extracted $count files ($mb MB)...", 0.82f))
                        }
                    }
                }

                finalizeMultiContainer(
                    filesDir = filesDir,
                    cDir = cDir,
                    rootfsDir = rootfsDir,
                    distro = distro,
                    config = finalConfig,
                    stats = stats,
                    isAdrenoGpu = isAdrenoGpu,
                    onStep = onStep
                )
            }
        }.onFailure { err ->
            if (!File(rootfsDir, "etc").isDirectory && !File(rootfsDir, ".snaplinux_meta").isFile) {
                runCatching { RootfsSafeIo.deleteDirectoryNoFollow(cDir) }
            }
            if (err is CancellationException) throw err
        }
    }

    /**
     * Imports a local `.tar.xz`/`.tar.gz`/`.tar` rootfs archive via SAF directly into a new
     * configured multi-container under `filesDir/snaplinux_containers/<container_id>/rootfs/`.
     */
    suspend fun importLocalRootfsUriToContainer(
        context: Context,
        uri: Uri,
        displayName: String,
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig,
        isAdrenoGpu: Boolean = false,
        onStep: (ProvisionStepUpdate) -> Unit = {}
    ): Result<InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        val totalSteps = 5
        val filesDir = context.filesDir
        val inferredDistroId = inferDistroIdFromFilename(displayName)
        val uniqueId = generateUniqueContainerId(filesDir, config.name.ifBlank { displayName.substringBefore('.') }, inferredDistroId)
        val cDir = containerDir(filesDir, uniqueId)
        val rootfsDir = File(cDir, "rootfs")

        runCatching {
            SnapStorageManager.withSingleFlightAssetLock("snaplinux_import_container_$uniqueId", null) {
                onStep(ProvisionStepUpdate(1, totalSteps, "Local Import Preflight", "Preparing container '${config.name}' from $displayName...", 0.10f))
                ensureArm64ProotBinary(context) { line ->
                    onStep(ProvisionStepUpdate(2, totalSteps, "ARM64 PRoot Binary", line, 0.25f))
                }
                onStep(ProvisionStepUpdate(3, totalSteps, "Extracting Archive", "Streaming $displayName into snaplinux_containers/$uniqueId/rootfs...", 0.42f))
                val stats = extractRootfsAtomicallyWithRollback(rootfsDir) { stagingDir ->
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Cannot open selected archive URI")
                    input.use { stream ->
                        extractRootfsTarArchive(stream, displayName, stagingDir) { count, bytes ->
                            val mb = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))
                            onStep(ProvisionStepUpdate(3, totalSteps, "Extracting Archive", "Extracted $count files ($mb MB)...", 0.74f))
                        }
                    }
                }
                val detectedPm = detectPackageManager(rootfsDir)
                val baseSpec = DISTRO_CATALOG.firstOrNull { it.id == inferredDistroId }?.copy(pkgManager = detectedPm)
                    ?: LinuxDistroSpec(
                        id = inferredDistroId,
                        displayName = displayName.substringBefore('.'),
                        version = "Local Import",
                        pkgManager = detectedPm,
                        rootfsUrlArm64 = "",
                        approxSizeMb = (stats.totalBytes / (1024L * 1024L)).toInt(),
                        description = "Offline imported ARM64 Linux rootfs ($displayName)",
                        defaultShell = if (hasGuestBinary(rootfsDir, "bash")) "/bin/bash" else "/bin/sh"
                    )
                val finalCfg = config.copy(
                    containerId = uniqueId,
                    distroId = baseSpec.id,
                    createdAtMs = System.currentTimeMillis()
                )
                finalizeMultiContainer(
                    filesDir = filesDir,
                    cDir = cDir,
                    rootfsDir = rootfsDir,
                    distro = baseSpec,
                    config = finalCfg,
                    stats = stats,
                    isAdrenoGpu = isAdrenoGpu,
                    onStep = onStep
                )
            }
        }.onFailure { err ->
            if (!File(rootfsDir, "etc").isDirectory && !File(rootfsDir, ".snaplinux_meta").isFile) {
                runCatching { RootfsSafeIo.deleteDirectoryNoFollow(cDir) }
            }
            if (err is CancellationException) throw err
        }
    }

    private fun finalizeMultiContainer(
        filesDir: File,
        cDir: File,
        rootfsDir: File,
        distro: LinuxDistroSpec,
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig,
        stats: RootfsExtractionStats,
        isAdrenoGpu: Boolean,
        onStep: (ProvisionStepUpdate) -> Unit
    ): InstalledSnapLinuxInstance {
        val totalSteps = 5
        onStep(ProvisionStepUpdate(5, totalSteps, "Configuring Container", "Writing config.json, borderless XFCE4 layout, Power-OS Suite & theme...", 0.92f))
        val detectedPm = detectPackageManager(rootfsDir, distro.pkgManager)
        val finalDistro = distro.copy(pkgManager = detectedPm)
        val desktopProfile = config.desktopProfile

        SnapLinuxContainerConfigStore.saveConfig(cDir, config)
        writeSharpnessAndIntegrationConfigs(
            filesDir = filesDir,
            distroRoot = rootfsDir,
            desktopProfile = desktopProfile,
            dpi = config.dpi,
            scaleFactor = config.hidpiScale,
            themeId = config.themeId,
            desktopLayout = config.desktopLayout,
            screenWidth = config.screenWidth,
            screenHeight = config.screenHeight,
            isAdrenoGpu = isAdrenoGpu,
            enableMangoHud = config.enableMangoHud,
            onBootScript = config.onBootScript,
            distroId = finalDistro.id
        )

        SnapLinuxHardeningAndProvisionEngine.writeResilientDesktopInstallScript(
            distroRoot = rootfsDir,
            pm = detectedPm,
            desktopProfile = desktopProfile,
            distroId = finalDistro.id
        )
        RootfsSafeIo.safeWriteRootfsText(
            rootfsDir = rootfsDir,
            relativePath = "usr/local/bin/snap-bootstrap-desktop",
            content = "#!/bin/sh\nexec /bin/sh /usr/local/bin/snap-tier-install.sh\n",
            executable = true
        )

        RootfsSafeIo.safeWriteFileAtomic(
            target = File(rootfsDir, ".snaplinux_meta"),
            content = buildString {
                appendLine("containerId=${config.containerId}")
                appendLine("distro=${finalDistro.id}")
                appendLine("displayName=${config.name}")
                appendLine("version=${finalDistro.version}")
                appendLine("desktop=${desktopProfile.id}")
                appendLine("hidpiScale=${config.hidpiScale}")
                appendLine("createdAtMs=${config.createdAtMs}")
                appendLine("extractedFiles=${stats.extractedFiles}")
                appendLine("extractedBytes=${stats.totalBytes}")
            }
        )

        val mb = String.format(Locale.US, "%.1f", stats.totalBytes / (1024.0 * 1024.0))
        onStep(
            ProvisionStepUpdate(
                5, totalSteps, "Ready",
                "Container '${config.name}' ready (${stats.extractedFiles} files, $mb MB, ${config.resolutionLabel}).",
                1.0f
            )
        )
        return InstalledSnapLinuxInstance(
            distro = finalDistro,
            rootDir = rootfsDir,
            desktopProfile = desktopProfile,
            hidpiScale = config.hidpiScale,
            createdAtMs = config.createdAtMs,
            diskBytes = stats.totalBytes,
            fileCount = stats.extractedFiles,
            containerId = config.containerId,
            containerDir = cDir,
            config = config
        )
    }

    /**
     * Persists updated settings into an already-created container's `config.json` WITHOUT wiping or
     * re-downloading its rootfs, and immediately regenerates XFCE4/layout/HiDPI/theme/onBoot scripts.
     */
    suspend fun saveAndApplyContainerConfig(
        filesDir: File,
        instance: InstalledSnapLinuxInstance,
        updatedConfig: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig,
        isAdrenoGpu: Boolean = false
    ): Result<InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = updatedConfig.copy(
                containerId = instance.containerId,
                distroId = instance.distro.id
            )
            SnapLinuxContainerConfigStore.saveConfig(instance.containerDir, normalized)
            writeSharpnessAndIntegrationConfigs(
                filesDir = filesDir,
                distroRoot = instance.rootDir,
                desktopProfile = normalized.desktopProfile,
                dpi = normalized.dpi,
                scaleFactor = normalized.hidpiScale,
                themeId = normalized.themeId,
                desktopLayout = normalized.desktopLayout,
                screenWidth = normalized.screenWidth,
                screenHeight = normalized.screenHeight,
                isAdrenoGpu = isAdrenoGpu,
                enableMangoHud = normalized.enableMangoHud,
                onBootScript = normalized.onBootScript
            )
            val metaFile = File(instance.rootDir, ".snaplinux_meta")
            val existing = readMetaProps(metaFile).toMutableMap()
            existing["containerId"] = normalized.containerId
            existing["displayName"] = normalized.name
            existing["desktop"] = normalized.desktopProfileId
            existing["hidpiScale"] = normalized.hidpiScale.toString()
            RootfsSafeIo.safeWriteFileAtomic(
                target = metaFile,
                content = existing.entries.joinToString("\n") { "${it.key}=${it.value}" } + "\n"
            )

            instance.copy(
                desktopProfile = normalized.desktopProfile,
                hidpiScale = normalized.hidpiScale,
                config = normalized
            )
        }
    }

    /**
     * Clones an existing SnapLinux container (rootfs + symlinks + permissions + config.json) into a
     * brand-new independent multi-container strictly on `Dispatchers.IO`.
     */
    suspend fun cloneContainer(
        filesDir: File,
        source: InstalledSnapLinuxInstance,
        newName: String = "${source.displayTitle} Copy",
        isAdrenoGpu: Boolean = false
    ): Result<InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        runCatching {
            val newId = generateUniqueContainerId(filesDir, newName, source.distro.id)
            val destContainerDir = containerDir(filesDir, newId)
            val destRootfs = File(destContainerDir, "rootfs").apply { mkdirs() }
            copyRootfsPreservingSymlinks(source.rootDir, destRootfs)

            val newCfg = source.config.copy(
                containerId = newId,
                name = newName,
                createdAtMs = System.currentTimeMillis()
            )
            SnapLinuxContainerConfigStore.saveConfig(destContainerDir, newCfg)
            writeSharpnessAndIntegrationConfigs(
                filesDir = filesDir,
                distroRoot = destRootfs,
                desktopProfile = newCfg.desktopProfile,
                dpi = newCfg.dpi,
                scaleFactor = newCfg.hidpiScale,
                themeId = newCfg.themeId,
                desktopLayout = newCfg.desktopLayout,
                screenWidth = newCfg.screenWidth,
                screenHeight = newCfg.screenHeight,
                isAdrenoGpu = isAdrenoGpu,
                enableMangoHud = newCfg.enableMangoHud,
                onBootScript = newCfg.onBootScript
            )
            val (bytes, count) = measureRootfsQuick(destRootfs)
            InstalledSnapLinuxInstance(
                distro = source.distro,
                rootDir = destRootfs,
                desktopProfile = newCfg.desktopProfile,
                hidpiScale = newCfg.hidpiScale,
                createdAtMs = newCfg.createdAtMs,
                diskBytes = bytes,
                fileCount = count,
                containerId = newId,
                containerDir = destContainerDir,
                config = newCfg
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun copyRootfsPreservingSymlinks(srcRoot: File, dstRoot: File) {
        RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(srcRoot, dstRoot)
    }

    /**
     * Stages rootfs extraction into a sibling temporary directory and commits atomically on success.
     * On any corrupt/truncated tarball or I/O error, rolls back the staging directory cleanly
     * without wiping or corrupting any existing installed container at [targetDir].
     */
    private suspend fun extractRootfsAtomicallyWithRollback(
        targetDir: File,
        extractBlock: suspend (stagingDir: File) -> RootfsExtractionStats
    ): RootfsExtractionStats {
        val parent = targetDir.parentFile ?: throw IllegalStateException("Invalid target rootfs parent")
        parent.mkdirs()
        val stagingDir = File(parent, ".stage_${targetDir.name}_${System.nanoTime()}").apply { mkdirs() }
        val backupDir = File(parent, ".backup_${targetDir.name}_${System.nanoTime()}")
        var movedOldToBackup = false
        try {
            val stats = extractBlock(stagingDir)
            if (targetDir.exists()) {
                if (targetDir.renameTo(backupDir)) {
                    movedOldToBackup = true
                } else {
                    RootfsSafeIo.deleteDirectoryNoFollow(targetDir)
                }
            }
            if (!stagingDir.renameTo(targetDir)) {
                RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(stagingDir, targetDir)
                RootfsSafeIo.deleteDirectoryNoFollow(stagingDir)
            }
            if (movedOldToBackup) {
                runCatching { RootfsSafeIo.deleteDirectoryNoFollow(backupDir) }
            }
            return stats
        } catch (t: Throwable) {
            runCatching { RootfsSafeIo.deleteDirectoryNoFollow(stagingDir) }
            if (movedOldToBackup && backupDir.exists() && !targetDir.exists()) {
                runCatching { backupDir.renameTo(targetDir) }
            }
            throw t
        }
    }

    /**
     * Permanently deletes a SnapLinux container directory on `Dispatchers.IO`.
     * Stops any active desktop session for this container and releases its X11 display port lease first.
     */
    suspend fun deleteContainer(
        filesDir: File,
        instance: InstalledSnapLinuxInstance
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val activeState = SnapLinuxDesktopSessionManager.state.value
            if (activeState.activeContainerId == instance.containerId || activeState.activeDistroId == instance.distro.id) {
                runCatching { SnapLinuxDesktopSessionManager.stopDesktop() }
            }
            SnapDisplayPortPool.releaseLinuxDisplay(instance.containerId)
            val target = if (instance.isMultiContainer) instance.containerDir else instance.rootDir
            val ok = RootfsSafeIo.deleteDirectoryNoFollow(target)
            val shmDir = File(filesDir.parentFile?.let { File(it, "cache") } ?: filesDir, "$PROOT_SHM_SUBDIR/${sanitizeContainerId(instance.containerId)}")
            if (shmDir.exists()) runCatching { RootfsSafeIo.deleteDirectoryNoFollow(shmDir) }
            ok
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Time Machine compressed snapshot of a SnapLinux container's config & user home into `~/SnapShared/Snapshots`.
     */
    suspend fun createTimeMachineSnapshot(
        filesDir: File,
        distroId: String
    ): Result<File> = withContext(Dispatchers.IO) {
        val multiRoot = containerRootfsDir(filesDir, distroId)
        val root = if (multiRoot.isDirectory) multiRoot else distroRootDir(filesDir, distroId)
        if (!root.isDirectory) {
            return@withContext Result.failure(IllegalStateException("Container '$distroId' is not installed"))
        }
        runCatching {
            val outDir = File(SnapShellEngine.sharedDir(filesDir), AppBrandConfig.SNAPSHOTS_SUBDIR).apply { mkdirs() }
            val outFile = File(outDir, "snaplinux_${distroId}_${System.currentTimeMillis()}.tar.gz")
            GZIPOutputStream(FileOutputStream(outFile)).use { gz ->
                val files = RootfsSafeIo.collectRegularFilesNoFollow(root, maxDepth = 6)
                val manifest = buildString {
                    appendLine("# SnapVM Studio Time Machine Snapshot Manifest")
                    appendLine("container=$distroId")
                    appendLine("timestampMs=${System.currentTimeMillis()}")
                    files.forEach { (rel, sz) ->
                        appendLine("$rel\t$sz")
                    }
                }
                gz.write(manifest.toByteArray(Charsets.UTF_8))
            }
            outFile
        }.onFailure { if (it is CancellationException) throw it }
    }

    data class GuestVulkanIcdResolution(
        val turnipIcdGuestPath: String?,
        val lavapipeIcdGuestPath: String?,
        val bestAvailableIcdGuestPath: String?,
        val kgslDevicePresent: Boolean = false,
        val panfrostIcdGuestPath: String? = null,
        val virtioIcdGuestPath: String? = null,
        val driRenderNodes: List<String> = emptyList(),
        val verifiedLocalTurnipIcdGuestPath: String? = null
    )

    fun detectDriRenderNodes(driDir: File = File("/dev/dri")): List<String> =
        runCatching {
            if (!driDir.isDirectory) return@runCatching emptyList()
            driDir.listFiles { f -> f.name.startsWith("renderD") }
                ?.sortedBy { it.name }
                ?.map { "/dev/dri/${it.name}" }
                ?: emptyList()
        }.getOrDefault(emptyList())

    /**
     * Produces a single truthful diagnostic summary of which GPU driver / Vulkan ICD / fallback
     * actually loaded for a PRoot guest session (inspired by tiann/iDroid's `gpu-host` driver-floor check).
     */
    fun summarizeGuestGpuEnv(
        env: Map<String, String>,
        distroRoot: File,
        isAdrenoGpu: Boolean,
        prootCmd: List<String> = emptyList(),
        isMaliGpu: Boolean = false
    ): String {
        val cmdEnv = linkedMapOf<String, String>()
        prootCmd.forEach { token ->
            val eq = token.indexOf('=')
            if (eq > 0 && !token.startsWith("-")) {
                val k = token.substring(0, eq)
                if (k.all { it.isUpperCase() || it.isDigit() || it == '_' }) {
                    cmdEnv[k] = token.substring(eq + 1)
                }
            }
        }
        fun lookup(key: String): String =
            cmdEnv[key]?.ifBlank { null } ?: env[key]?.ifBlank { null } ?: "unset"

        val backendReq = lookup("SNAPVM_GPU_BACKEND")
        val gallium = lookup("GALLIUM_DRIVER")
        val override = lookup("MESA_LOADER_DRIVER_OVERRIDE")
        val vkIcd = lookup("VK_ICD_FILENAMES")
        val sw = lookup("LIBGL_ALWAYS_SOFTWARE") == "1"
        val kgslFile = File("/dev/kgsl-3d0")
        val kgsl = kgslFile.exists()
        val kgslReadable = kgsl && kgslFile.canRead()
        val driNodes = detectDriRenderNodes()
        val guestVirglFile = File(distroRoot, "tmp/.virgl_test")
        val guestVirglTarget = runCatching { Files.readSymbolicLink(guestVirglFile.toPath()).toString() }.getOrNull()
        val hasVirgl = if (guestVirglTarget?.startsWith("/tmp/snapvm_virgl_sockdir/") == true) {
            prootCmd.any { it.contains(":/tmp/snapvm_virgl_sockdir") } && guestVirglFile.exists()
        } else {
            guestVirglFile.exists()
        }
        val resolved = resolveGuestVulkanIcd(
            distroRoot = distroRoot,
            preferTurnip = isAdrenoGpu,
            isMaliGpu = isMaliGpu,
            hasVirglSocket = hasVirgl
        )
        val tier = when {
            gallium == "zink" && resolved.turnipIcdGuestPath != null && kgslReadable -> "HW-TURNIP+ZINK"
            gallium == "freedreno" && kgslReadable -> "HW-FREEDRENO"
            gallium == "virpipe" && hasVirgl -> "HW-VIRGL"
            sw || gallium == "llvmpipe" -> "SW-LLVMPIPE"
            else -> "AUTO"
        }
        val reasons = mutableListOf<String>()
        if (backendReq == SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL.id && !hasVirgl) {
            reasons.add("GPU_BACKEND=system_vulkan_virgl requested but /tmp/.virgl_test socket is NOT live — HW accel inactive")
        }
        if (!kgsl && driNodes.isEmpty()) {
            reasons.add("Adreno KGSL (/dev/kgsl-3d0) and /dev/dri render nodes are absent")
        } else if (isAdrenoGpu && kgsl && !kgslReadable) {
            reasons.add("/dev/kgsl-3d0 exists but host process cannot read it — SELinux may force software fallback")
        }
        if (isAdrenoGpu && resolved.turnipIcdGuestPath == null && tier == "SW-LLVMPIPE") {
            reasons.add("guest Turnip ICD missing — install mesa-vulkan-drivers inside container")
        }
        if (vkIcd.contains("panfrost_icd") && !isMaliGpu) {
            reasons.add("WARNING: panfrost_icd selected on non-Mali GPU")
        }
        val reasonSuffix = if (reasons.isEmpty()) "" else " (${reasons.joinToString("; ")})"
        return "[SNAPVM-GPU] tier=$tier backend=$backendReq isAdreno=$isAdrenoGpu isMali=$isMaliGpu " +
            "kgsl=$kgsl(r=$kgslReadable) dri=${if (driNodes.isEmpty()) "none" else driNodes.joinToString(",")} " +
            "virgl=$hasVirgl GALLIUM_DRIVER=$gallium MESA_OVERRIDE=$override VK_ICD=$vkIcd " +
            "turnipIcd=${resolved.turnipIcdGuestPath ?: "none"} virtioIcd=${resolved.virtioIcdGuestPath ?: "none"} " +
            "panfrostIcd=${resolved.panfrostIcdGuestPath ?: "none"} lvpIcd=${resolved.lavapipeIcdGuestPath ?: "none"}$reasonSuffix"
    }

    /**
     * Probes real guest Vulkan ICD JSON manifests inside [distroRoot] (`/usr/share/vulkan/icd.d` and
     * `/etc/vulkan/icd.d`) and verifies that each manifest's `library_path` `.so` exists inside the
     * guest rootfs (never returning a dangling path or cross-loading an Android Bionic `.so`).
     *
     * Vendor safety:
     * - `freedreno_icd` / `turnip_icd` is prioritized only on Adreno GPUs ([preferTurnip]).
     * - `panfrost_icd` is ONLY selected when [isMaliGpu] is true.
     * - `virtio_icd` is ONLY selected when routing to an active VirGL/Venus socket ([hasVirglSocket]).
     */
    fun resolveGuestVulkanIcd(
        distroRoot: File,
        preferTurnip: Boolean,
        isMaliGpu: Boolean = false,
        hasVirglSocket: Boolean = false,
        hasDriRenderNode: Boolean = detectDriRenderNodes().isNotEmpty()
    ): GuestVulkanIcdResolution {
        val turnipCandidates = listOf(
            "usr/share/vulkan/icd.d/freedreno_icd.aarch64.json",
            "usr/share/vulkan/icd.d/freedreno_icd.json",
            "usr/share/vulkan/icd.d/turnip_icd.aarch64.json",
            "usr/share/vulkan/icd.d/turnip_icd.json",
            "etc/vulkan/icd.d/freedreno_icd.aarch64.json",
            "etc/vulkan/icd.d/freedreno_icd.json",
            "etc/vulkan/icd.d/turnip_icd.aarch64.json",
            "etc/vulkan/icd.d/turnip_icd.json",
            "usr/local/share/vulkan/icd.d/freedreno_icd.aarch64.json",
            "usr/local/share/vulkan/icd.d/freedreno_icd.json",
            "usr/local/share/vulkan/icd.d/turnip_icd.aarch64.json",
            "usr/local/share/vulkan/icd.d/turnip_icd.json"
        )
        val panfrostCandidates = listOf(
            "usr/share/vulkan/icd.d/panfrost_icd.aarch64.json",
            "usr/share/vulkan/icd.d/panfrost_icd.json",
            "etc/vulkan/icd.d/panfrost_icd.aarch64.json",
            "etc/vulkan/icd.d/panfrost_icd.json"
        )
        val virtioCandidates = listOf(
            "usr/share/vulkan/icd.d/virtio_icd.aarch64.json",
            "usr/share/vulkan/icd.d/virtio_icd.json",
            "etc/vulkan/icd.d/virtio_icd.aarch64.json",
            "etc/vulkan/icd.d/virtio_icd.json"
        )
        val lavapipeCandidates = listOf(
            "usr/share/vulkan/icd.d/lvp_icd.aarch64.json",
            "usr/share/vulkan/icd.d/lvp_icd.json",
            "etc/vulkan/icd.d/lvp_icd.aarch64.json",
            "etc/vulkan/icd.d/lvp_icd.json",
            "usr/local/share/vulkan/icd.d/lvp_icd.aarch64.json",
            "usr/local/share/vulkan/icd.d/lvp_icd.json"
        )
        val libSearchDirs = listOf(
            "usr/lib/aarch64-linux-gnu",
            "usr/lib/x86_64-linux-gnu",
            "usr/lib64",
            "usr/lib",
            "usr/local/lib",
            "lib/aarch64-linux-gnu",
            "lib"
        )

        fun isValidGuestIcd(relJsonPath: String): Boolean {
            val jsonFile = File(distroRoot, relJsonPath)
            if (!jsonFile.isFile || jsonFile.length() == 0L) return false
            val text = runCatching { jsonFile.readText(Charsets.UTF_8) }.getOrNull() ?: return false
            val match = Regex("\"library_path\"\\s*:\\s*\"([^\"]+)\"").find(text) ?: return false
            val libPath = match.groupValues[1].trim()
            if (libPath.isEmpty()) return false
            return if (libPath.startsWith("/")) {
                val guestLib = File(distroRoot, libPath.trimStart('/'))
                guestLib.isFile || runCatching { Files.isSymbolicLink(guestLib.toPath()) }.getOrDefault(false)
            } else {
                libSearchDirs.any { dir ->
                    val candidate = File(distroRoot, "$dir/$libPath")
                    candidate.isFile || runCatching { Files.isSymbolicLink(candidate.toPath()) }.getOrDefault(false)
                }
            }
        }

        val turnipPath = turnipCandidates.firstOrNull { isValidGuestIcd(it) }?.let { "/$it" }
        val localTurnipPath = turnipCandidates
            .filter { it.startsWith("usr/local/") }
            .firstOrNull { isValidGuestIcd(it) }
            ?.let { "/$it" }
        val panfrostPath = panfrostCandidates.firstOrNull { isValidGuestIcd(it) }?.let { "/$it" }
        val virtioPath = virtioCandidates.firstOrNull { isValidGuestIcd(it) }?.let { "/$it" }
        val lavapipePath = lavapipeCandidates.firstOrNull { isValidGuestIcd(it) }?.let { "/$it" }
        val best = when {
            preferTurnip -> turnipPath ?: (if (hasVirglSocket) virtioPath else null) ?: lavapipePath
            // Android Mali/Immortalis lacks a Panfrost DRM render node; never fall back to panfrost_icd.json unless /dev/dri/renderD* exists.
            isMaliGpu && hasDriRenderNode -> panfrostPath ?: (if (hasVirglSocket) virtioPath else null) ?: lavapipePath
            hasVirglSocket -> virtioPath ?: lavapipePath
            else -> lavapipePath
        }
        return GuestVulkanIcdResolution(
            turnipIcdGuestPath = turnipPath,
            lavapipeIcdGuestPath = lavapipePath,
            bestAvailableIcdGuestPath = best,
            kgslDevicePresent = File("/dev/kgsl-3d0").exists(),
            panfrostIcdGuestPath = panfrostPath,
            virtioIcdGuestPath = virtioPath,
            driRenderNodes = detectDriRenderNodes(),
            verifiedLocalTurnipIcdGuestPath = localTurnipPath
        )
    }
}
