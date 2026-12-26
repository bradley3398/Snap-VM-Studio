package com.ruralerides.snapvm.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Universal Linux App Layer & First-Class Desktop Environment Adapters.
 *
 * Eliminates Debian/XFCE-only assumptions across SnapVM Studio's Linux container stack:
 *  - Auto-detects distro family, C library (`glibc` vs `musl`), and package manager
 *    (`apt-get`, `pacman`, `apk`, `dnf`, `zypper`, `xbps-install`, or `custom/unknown`)
 *    from any container rootfs—including user-imported tarballs.
 *  - Provides first-class session descriptors, D-Bus `Thumbnailer1.service` wiring,
 *    and compositor/WM hardening for XFCE4, LXQt, MATE, Openbox, KDE Plasma (X11),
 *    Cinnamon, and i3.
 *  - Performs pure-Kotlin ELF64 `DT_NEEDED` audits and a 6-Check Pre-Launch Preflight.
 *  - Provisions custom non-root Linux user accounts with passwordless (`NOPASSWD:ALL`)
 *    or passworded authentication and username auto-fill support.
 */
object SnapLinuxUniversalAdapters {

    enum class DistroFamily(val id: String, val displayName: String) {
        DEBIAN_UBUNTU_KALI("debian_family", "Debian / Ubuntu / Kali"),
        ARCH_LINUX("arch", "Arch Linux ARM"),
        ALPINE_MUSL("alpine", "Alpine Linux (musl)"),
        FEDORA_RHEL("fedora", "Fedora / RHEL"),
        OPENSUSE("opensuse", "openSUSE"),
        VOID_LINUX("void", "Void Linux"),
        CUSTOM_UNKNOWN("custom", "Custom / Unknown Linux")
    }

    enum class LibcKind(val id: String, val dynamicLoaderName: String) {
        GLIBC("glibc", "ld-linux-aarch64.so.1"),
        MUSL("musl", "ld-musl-aarch64.so.1"),
        UNKNOWN("unknown", "")
    }

    enum class UniversalPackageManager(
        val id: String,
        val binaryName: String,
        val updateCommand: String,
        val installCommandPrefix: String,
        val repairCommand: String,
        val nonInteractiveEnv: Map<String, String>
    ) {
        APT(
            id = "apt",
            binaryName = "apt-get",
            updateCommand = "apt-get update -o Acquire::Retries=3",
            installCommandPrefix = "DEBIAN_FRONTEND=noninteractive DEBCONF_NONINTERACTIVE_SEEN=true apt-get install -y --no-install-recommends -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold",
            repairCommand = "DEBIAN_FRONTEND=noninteractive dpkg --configure -a --force-confdef --force-confold </dev/null; DEBIAN_FRONTEND=noninteractive apt-get -f install -y </dev/null",
            nonInteractiveEnv = mapOf(
                "DEBIAN_FRONTEND" to "noninteractive",
                "DEBCONF_NONINTERACTIVE_SEEN" to "true",
                "UCF_FORCE_CONFFOLD" to "1"
            )
        ),
        PACMAN(
            id = "pacman",
            binaryName = "pacman",
            updateCommand = "pacman -Sy --noconfirm",
            installCommandPrefix = "pacman -S --noconfirm --ask=4 --needed --overwrite '*'",
            repairCommand = "rm -f /var/lib/pacman/db.lck && pacman -Syyu --noconfirm --ask=4 --overwrite '*'",
            nonInteractiveEnv = emptyMap()
        ),
        APK(
            id = "apk",
            binaryName = "apk",
            updateCommand = "apk update",
            installCommandPrefix = "apk add --no-cache --no-interactive",
            repairCommand = "apk fix --no-interactive",
            nonInteractiveEnv = emptyMap()
        ),
        DNF(
            id = "dnf",
            binaryName = "dnf",
            updateCommand = "dnf makecache -y",
            installCommandPrefix = "dnf install -y --assumeyes --setopt=tsflags=nocaps",
            repairCommand = "dnf distro-sync -y --assumeyes --allowerasing",
            nonInteractiveEnv = emptyMap()
        ),
        ZYPPER(
            id = "zypper",
            binaryName = "zypper",
            updateCommand = "zypper --non-interactive --no-gpg-checks refresh",
            installCommandPrefix = "zypper --non-interactive --no-gpg-checks install --no-recommends",
            repairCommand = "zypper --non-interactive verify",
            nonInteractiveEnv = emptyMap()
        ),
        XBPS(
            id = "xbps",
            binaryName = "xbps-install",
            updateCommand = "xbps-install -S",
            installCommandPrefix = "xbps-install -Sy",
            repairCommand = "xbps-pkgdb -a",
            nonInteractiveEnv = emptyMap()
        ),
        CUSTOM_MANUAL(
            id = "custom",
            binaryName = "",
            updateCommand = "true",
            installCommandPrefix = "true",
            repairCommand = "true",
            nonInteractiveEnv = emptyMap()
        )
    }

    data class DistroRuntimeProfile(
        val family: DistroFamily,
        val prettyName: String,
        val osReleaseId: String,
        val libc: LibcKind,
        val packageManager: UniversalPackageManager,
        val defaultShell: String,
        val isCustomOrReadOnly: Boolean
    )

    data class DesktopEnvironmentDescriptor(
        val id: String,
        val displayName: String,
        val launchCommand: String,
        val primaryBinary: String,
        val windowManagerBinary: String,
        val panelBinary: String,
        val fileManagerBinary: String,
        val terminalBinary: String,
        val requiresDbusSession: Boolean,
        val requiresThumbnailerService: Boolean,
        val sessionEnv: Map<String, String>,
        val preLaunchHardeningSnippet: String
    )

    data class ElfNeededAuditResult(
        val binaryPath: String,
        val exists: Boolean,
        val isArm64Elf: Boolean,
        val neededLibs: List<String>,
        val missingLibs: List<String>
    ) {
        val healthy: Boolean get() = exists && isArm64Elf && missingLibs.isEmpty()
    }

    data class PreflightCheckItem(
        val index: Int,
        val name: String,
        val passed: Boolean,
        val detail: String
    )

    val DEBIAN_13_REQUIRED_GLIBC_RUNTIME_PACKAGES: List<String> = listOf(
        "libgl1-mesa-dri",
        "libglx-mesa0",
        "libegl-mesa0",
        "libgles2",
        "mesa-vulkan-drivers",
        "mesa-utils",
        "vulkan-tools",
        "dbus-x11",
        "x11-xkb-utils",
        "xkb-data",
        "xclip",
        "ca-certificates",
        "fonts-dejavu-core",
        "pulseaudio-utils"
    )

    data class DebianGlibcRuntimeAudit(
        val dpkgStatusPresent: Boolean,
        val presentPackages: List<String>,
        val missingPackages: List<String>
    ) {
        val totalCount: Int get() = DEBIAN_13_REQUIRED_GLIBC_RUNTIME_PACKAGES.size
        val presentCount: Int get() = presentPackages.size
        val allPresent: Boolean get() = missingPackages.isEmpty()
    }

    data class SixCheckPreflightReport(
        val distroProfile: DistroRuntimeProfile,
        val desktopDescriptor: DesktopEnvironmentDescriptor,
        val checks: List<PreflightCheckItem>,
        val missingGlibcRuntimePackages: List<String> = emptyList(),
        val glibcRuntimePresentCount: Int = 0,
        val glibcRuntimeTotalCount: Int = DEBIAN_13_REQUIRED_GLIBC_RUNTIME_PACKAGES.size,
        val dpkgStatusPresent: Boolean = false
    ) {
        val passedCount: Int get() = checks.count { it.passed }
        val totalCount: Int get() = checks.size
        val scorePercent: Int get() = if (totalCount == 0) 0 else (passedCount * 100) / totalCount
        val isReady: Boolean get() = passedCount >= 5
    }

    /**
     * Parses Debian/Ubuntu/Kali `var/lib/dpkg/status` inside [rootDir] and reports which of the
     * 14 required Debian 13 glibc GUI/GPU/X11/audio packages (`DEBIAN_13_REQUIRED_GLIBC_RUNTIME_PACKAGES`)
     * are installed (`Status: install ok installed`).
     */
    fun auditDebianGlibcRuntimePackages(rootDir: File): DebianGlibcRuntimeAudit {
        val statusFile = File(rootDir, "var/lib/dpkg/status")
        if (!statusFile.isFile) {
            return DebianGlibcRuntimeAudit(
                dpkgStatusPresent = false,
                presentPackages = emptyList(),
                missingPackages = emptyList()
            )
        }
        val installed = hashSetOf<String>()
        runCatching {
            var currentPkg: String? = null
            var isInstalled = false
            statusFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    when {
                        line.isBlank() -> {
                            if (currentPkg != null && isInstalled) {
                                installed += currentPkg!!
                            }
                            currentPkg = null
                            isInstalled = false
                        }
                        line.startsWith("Package:") -> {
                            currentPkg = line.substringAfter("Package:").trim()
                        }
                        line.startsWith("Status:") -> {
                            val status = line.substringAfter("Status:").trim()
                            isInstalled = status.contains("installed") && !status.contains("not-installed") && !status.contains("deinstall")
                        }
                    }
                }
                if (currentPkg != null && isInstalled) {
                    installed += currentPkg
                }
            }
        }
        val present = DEBIAN_13_REQUIRED_GLIBC_RUNTIME_PACKAGES.filter { it in installed }
        val missing = DEBIAN_13_REQUIRED_GLIBC_RUNTIME_PACKAGES.filter { it !in installed }
        return DebianGlibcRuntimeAudit(
            dpkgStatusPresent = true,
            presentPackages = present,
            missingPackages = missing
        )
    }

    /**
     * Auto-detects distro family, C library (`glibc` vs `musl`), and package manager directly
     * from any extracted Linux rootfs directory (including custom user-imported tarballs).
     */
    fun detectDistroRuntime(rootDir: File): DistroRuntimeProfile {
        val osReleaseMap = parseOsRelease(File(rootDir, "etc/os-release"))
        val osId = (osReleaseMap["ID"] ?: "").lowercase()
        val idLike = (osReleaseMap["ID_LIKE"] ?: "").lowercase()
        val prettyName = osReleaseMap["PRETTY_NAME"]
            ?.takeIf { it.isNotBlank() }
            ?: osReleaseMap["NAME"]?.takeIf { it.isNotBlank() }
            ?: "Linux Container"

        val hasMusl = hasAnyFile(
            rootDir,
            "lib/ld-musl-aarch64.so.1",
            "usr/lib/ld-musl-aarch64.so.1",
            "lib/libc.musl-aarch64.so.1"
        )
        val hasGlibc = hasAnyFile(
            rootDir,
            "lib/ld-linux-aarch64.so.1",
            "usr/lib/ld-linux-aarch64.so.1",
            "lib/aarch64-linux-gnu/ld-linux-aarch64.so.1",
            "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
        )
        val libc = when {
            hasMusl && !hasGlibc -> LibcKind.MUSL
            hasGlibc -> LibcKind.GLIBC
            hasMusl -> LibcKind.MUSL
            osId == "alpine" -> LibcKind.MUSL
            else -> LibcKind.UNKNOWN
        }

        val pm = detectPackageManager(rootDir, osId, idLike)

        val family = when {
            osId in setOf("debian", "ubuntu", "kali", "raspbian", "linuxmint", "pop") ||
                idLike.contains("debian") || idLike.contains("ubuntu") ||
                pm == UniversalPackageManager.APT -> DistroFamily.DEBIAN_UBUNTU_KALI
            osId in setOf("arch", "archarm", "manjaro", "endeavouros") ||
                idLike.contains("arch") ||
                pm == UniversalPackageManager.PACMAN -> DistroFamily.ARCH_LINUX
            osId == "alpine" || libc == LibcKind.MUSL ||
                pm == UniversalPackageManager.APK -> DistroFamily.ALPINE_MUSL
            osId in setOf("fedora", "rhel", "centos", "rocky", "almalinux") ||
                idLike.contains("fedora") || idLike.contains("rhel") ||
                pm == UniversalPackageManager.DNF -> DistroFamily.FEDORA_RHEL
            osId.startsWith("opensuse") || osId == "sles" ||
                idLike.contains("suse") ||
                pm == UniversalPackageManager.ZYPPER -> DistroFamily.OPENSUSE
            osId == "void" || pm == UniversalPackageManager.XBPS -> DistroFamily.VOID_LINUX
            else -> DistroFamily.CUSTOM_UNKNOWN
        }

        val defaultShell = when {
            hasAnyFile(rootDir, "bin/bash", "usr/bin/bash") -> "/bin/bash"
            hasAnyFile(rootDir, "bin/ash", "usr/bin/ash") -> "/bin/ash"
            else -> "/bin/sh"
        }

        return DistroRuntimeProfile(
            family = family,
            prettyName = prettyName,
            osReleaseId = osId.ifBlank { family.id },
            libc = libc,
            packageManager = pm,
            defaultShell = defaultShell,
            isCustomOrReadOnly = (family == DistroFamily.CUSTOM_UNKNOWN || pm == UniversalPackageManager.CUSTOM_MANUAL)
        )
    }

    private fun detectPackageManager(
        rootDir: File,
        osId: String,
        idLike: String
    ): UniversalPackageManager {
        val candidates = listOf(
            UniversalPackageManager.APT to listOf("usr/bin/apt-get", "bin/apt-get"),
            UniversalPackageManager.PACMAN to listOf("usr/bin/pacman", "bin/pacman"),
            UniversalPackageManager.APK to listOf("sbin/apk", "usr/sbin/apk", "usr/bin/apk"),
            UniversalPackageManager.DNF to listOf("usr/bin/dnf", "usr/bin/dnf5", "bin/dnf"),
            UniversalPackageManager.ZYPPER to listOf("usr/bin/zypper", "bin/zypper"),
            UniversalPackageManager.XBPS to listOf("usr/bin/xbps-install", "bin/xbps-install")
        )
        for ((pm, paths) in candidates) {
            if (paths.any { File(rootDir, it).exists() }) return pm
        }
        return when {
            osId in setOf("debian", "ubuntu", "kali") || idLike.contains("debian") -> UniversalPackageManager.APT
            osId in setOf("arch", "archarm") || idLike.contains("arch") -> UniversalPackageManager.PACMAN
            osId == "alpine" -> UniversalPackageManager.APK
            osId in setOf("fedora", "rhel", "rocky") || idLike.contains("fedora") -> UniversalPackageManager.DNF
            osId.startsWith("opensuse") || idLike.contains("suse") -> UniversalPackageManager.ZYPPER
            osId == "void" -> UniversalPackageManager.XBPS
            else -> UniversalPackageManager.CUSTOM_MANUAL
        }
    }

    /**
     * Generates distro-specific PRoot hardening shell commands for any detected [DistroRuntimeProfile].
     */
    fun buildDistroHardeningCommands(profile: DistroRuntimeProfile): String = when (profile.family) {
        DistroFamily.DEBIAN_UBUNTU_KALI -> """
            export DEBIAN_FRONTEND=noninteractive
            export DEBCONF_NONINTERACTIVE_SEEN=true
            mkdir -p /usr/sbin /usr/bin
            printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d && chmod 0755 /usr/sbin/policy-rc.d
            printf '#!/bin/sh\nexit 0\n' > /usr/bin/ischroot && chmod 0755 /usr/bin/ischroot
            rm -f /var/lib/dpkg/lock* /var/cache/apt/archives/lock /var/lib/apt/lists/lock 2>/dev/null || true
        """.trimIndent()

        DistroFamily.ARCH_LINUX -> """
            rm -f /var/lib/pacman/db.lck 2>/dev/null || true
            if [ -f /etc/pacman.conf ]; then
              sed -i 's/^CheckSpace/#CheckSpace/' /etc/pacman.conf || true
              grep -q '^DisableSandbox' /etc/pacman.conf || sed -i '/^\[options\]/a DisableSandbox' /etc/pacman.conf || true
              sed -i 's/^SigLevel.*/SigLevel = Never/' /etc/pacman.conf || true
              grep -q '^IgnorePkg' /etc/pacman.conf || sed -i '/^\[options\]/a IgnorePkg = linux* systemd-sysvcompat' /etc/pacman.conf || true
            fi
        """.trimIndent()

        DistroFamily.ALPINE_MUSL -> """
            if [ -f /etc/apk/repositories ]; then
              sed -i 's|^#\(https\?://.*/community\)|\1|g' /etc/apk/repositories || true
            fi
            mkdir -p /run/dbus /tmp/.X11-unix /dev/shm
            chmod 1777 /tmp /tmp/.X11-unix /dev/shm 2>/dev/null || true
        """.trimIndent()

        DistroFamily.FEDORA_RHEL -> """
            mkdir -p /etc/dnf
            if [ -f /etc/dnf/dnf.conf ]; then
              grep -q '^tsflags=' /etc/dnf/dnf.conf || echo 'tsflags=nocaps' >> /etc/dnf/dnf.conf
              grep -q '^assumeyes=' /etc/dnf/dnf.conf || echo 'assumeyes=True' >> /etc/dnf/dnf.conf
            fi
        """.trimIndent()

        DistroFamily.OPENSUSE -> """
            mkdir -p /etc/zypp /run/dbus
            chmod 1777 /tmp 2>/dev/null || true
        """.trimIndent()

        DistroFamily.VOID_LINUX -> """
            mkdir -p /var/db/xbps /run/dbus
            chmod 1777 /tmp 2>/dev/null || true
        """.trimIndent()

        DistroFamily.CUSTOM_UNKNOWN -> """
            # Graceful custom/read-only distro mode — skip package manager mutations
            mkdir -p /tmp/.X11-unix /run/dbus 2>/dev/null || true
            chmod 1777 /tmp/.X11-unix 2>/dev/null || true
        """.trimIndent()
    }

    /**
     * First-class registry of all 7 supported Desktop Environments (plus CLI fallback).
     */
    val ALL_DESKTOP_DESCRIPTORS: List<DesktopEnvironmentDescriptor> = listOf(
        DesktopEnvironmentDescriptor(
            id = "xfce",
            displayName = "XFCE4 Full Desktop",
            launchCommand = "startxfce4",
            primaryBinary = "startxfce4",
            windowManagerBinary = "xfwm4",
            panelBinary = "xfce4-panel",
            fileManagerBinary = "thunar",
            terminalBinary = "xfce4-terminal",
            requiresDbusSession = true,
            requiresThumbnailerService = true,
            sessionEnv = mapOf(
                "XDG_CURRENT_DESKTOP" to "XFCE",
                "DESKTOP_SESSION" to "xfce",
                "GDK_BACKEND" to "x11",
                "NO_AT_BRIDGE" to "1"
            ),
            preLaunchHardeningSnippet = "xfconf-query -c xfwm4 -p /general/use_compositing -s false 2>/dev/null || true"
        ),
        DesktopEnvironmentDescriptor(
            id = "lxqt",
            displayName = "LXQt Full Desktop",
            launchCommand = "startlxqt",
            primaryBinary = "startlxqt",
            windowManagerBinary = "openbox",
            panelBinary = "lxqt-panel",
            fileManagerBinary = "pcmanfm-qt",
            terminalBinary = "qterminal",
            requiresDbusSession = true,
            requiresThumbnailerService = true,
            sessionEnv = mapOf(
                "XDG_CURRENT_DESKTOP" to "LXQt",
                "DESKTOP_SESSION" to "lxqt",
                "QT_QPA_PLATFORM" to "xcb",
                "QT_X11_NO_MITSHM" to "0"
            ),
            preLaunchHardeningSnippet = "mkdir -p ~/.config/lxqt ~/.config/openbox"
        ),
        DesktopEnvironmentDescriptor(
            id = "mate",
            displayName = "MATE Full Desktop",
            launchCommand = "mate-session",
            primaryBinary = "mate-session",
            windowManagerBinary = "marco",
            panelBinary = "mate-panel",
            fileManagerBinary = "caja",
            terminalBinary = "mate-terminal",
            requiresDbusSession = true,
            requiresThumbnailerService = true,
            sessionEnv = mapOf(
                "XDG_CURRENT_DESKTOP" to "MATE",
                "DESKTOP_SESSION" to "mate",
                "GDK_BACKEND" to "x11",
                "NO_AT_BRIDGE" to "1"
            ),
            preLaunchHardeningSnippet = "gsettings set org.mate.Marco.general compositing-manager false 2>/dev/null || true"
        ),
        DesktopEnvironmentDescriptor(
            id = "openbox",
            displayName = "Openbox Full Desktop",
            launchCommand = "openbox-session",
            primaryBinary = "openbox-session",
            windowManagerBinary = "openbox",
            panelBinary = "tint2",
            fileManagerBinary = "thunar",
            terminalBinary = "xfce4-terminal",
            requiresDbusSession = true,
            requiresThumbnailerService = true,
            sessionEnv = mapOf(
                "XDG_CURRENT_DESKTOP" to "OPENBOX",
                "DESKTOP_SESSION" to "openbox",
                "GDK_BACKEND" to "x11"
            ),
            preLaunchHardeningSnippet = "mkdir -p ~/.config/openbox ~/.config/tint2"
        ),
        DesktopEnvironmentDescriptor(
            id = "kde",
            displayName = "KDE Plasma (X11 Session)",
            launchCommand = "startplasma-x11",
            primaryBinary = "startplasma-x11",
            windowManagerBinary = "kwin_x11",
            panelBinary = "plasmashell",
            fileManagerBinary = "dolphin",
            terminalBinary = "konsole",
            requiresDbusSession = true,
            requiresThumbnailerService = true,
            sessionEnv = mapOf(
                "XDG_CURRENT_DESKTOP" to "KDE",
                "DESKTOP_SESSION" to "plasma",
                "KDE_FULL_SESSION" to "true",
                "QT_QPA_PLATFORM" to "xcb",
                "KWIN_COMPOSE" to "N"
            ),
            preLaunchHardeningSnippet = "mkdir -p ~/.config && printf '[Compositing]\\nEnabled=false\\nBackend=XRender\\n' > ~/.config/kwinrc"
        ),
        DesktopEnvironmentDescriptor(
            id = "cinnamon",
            displayName = "Cinnamon Desktop (2D/X11)",
            launchCommand = "cinnamon-session-cinnamon2d",
            primaryBinary = "cinnamon-session",
            windowManagerBinary = "cinnamon",
            panelBinary = "cinnamon",
            fileManagerBinary = "nemo",
            terminalBinary = "gnome-terminal",
            requiresDbusSession = true,
            requiresThumbnailerService = true,
            sessionEnv = mapOf(
                "XDG_CURRENT_DESKTOP" to "X-Cinnamon",
                "DESKTOP_SESSION" to "cinnamon2d",
                "GDK_BACKEND" to "x11"
            ),
            preLaunchHardeningSnippet = "gsettings set org.cinnamon desktop-effects false 2>/dev/null || true"
        ),
        DesktopEnvironmentDescriptor(
            id = "i3",
            displayName = "i3 Tiling Window Manager",
            launchCommand = "i3",
            primaryBinary = "i3",
            windowManagerBinary = "i3",
            panelBinary = "i3bar",
            fileManagerBinary = "thunar",
            terminalBinary = "xfce4-terminal",
            requiresDbusSession = true,
            requiresThumbnailerService = false,
            sessionEnv = mapOf(
                "XDG_CURRENT_DESKTOP" to "i3",
                "DESKTOP_SESSION" to "i3",
                "GDK_BACKEND" to "x11"
            ),
            preLaunchHardeningSnippet = "mkdir -p ~/.config/i3"
        )
    )

    fun resolveDesktopAdapter(profileIdOrName: String): DesktopEnvironmentDescriptor {
        val low = profileIdOrName.trim().lowercase()
        return when {
            low.contains("lxqt") -> ALL_DESKTOP_DESCRIPTORS.first { it.id == "lxqt" }
            low.contains("mate") -> ALL_DESKTOP_DESCRIPTORS.first { it.id == "mate" }
            low.contains("kde") || low.contains("plasma") -> ALL_DESKTOP_DESCRIPTORS.first { it.id == "kde" }
            low.contains("cinnamon") -> ALL_DESKTOP_DESCRIPTORS.first { it.id == "cinnamon" }
            low == "i3" || low.contains("i3wm") -> ALL_DESKTOP_DESCRIPTORS.first { it.id == "i3" }
            low.contains("openbox") || low.contains("tiling") -> ALL_DESKTOP_DESCRIPTORS.first { it.id == "openbox" }
            else -> ALL_DESKTOP_DESCRIPTORS.first { it.id == "xfce" }
        }
    }

    /**
     * Installs `org.freedesktop.thumbnails.Thumbnailer1.service` inside `<rootDir>/usr/share/dbus-1/services/`
     * (pointing to real `tumblerd` when present, or a clean non-blocking fallback) so file managers
     * (Thunar, PCManFM-Qt, Caja, Dolphin, Nemo) never stall on missing thumbnailer D-Bus activation.
     */
    fun ensureThumbnailerDbusService(rootDir: File): File {
        val servicesDir = File(rootDir, "usr/share/dbus-1/services")
        servicesDir.mkdirs()
        val serviceFile = File(servicesDir, "org.freedesktop.thumbnails.Thumbnailer1.service")
        val tumblerdCandidates = listOf(
            "usr/lib/aarch64-linux-gnu/tumbler-1/tumblerd",
            "usr/lib/tumbler-1/tumblerd",
            "usr/libexec/tumblerd"
        )
        val resolvedExec = tumblerdCandidates.firstOrNull { File(rootDir, it).exists() }
            ?.let { "/$it" }
            ?: "/bin/true"
        val content = buildString {
            appendLine("[D-BUS Service]")
            appendLine("Name=org.freedesktop.thumbnails.Thumbnailer1")
            appendLine("Exec=$resolvedExec")
        }
        serviceFile.writeText(content, Charsets.UTF_8)
        return serviceFile
    }

    /**
     * Pure-Kotlin ELF64 `DT_NEEDED` shared-library inspector for ARM64 binaries inside a Linux rootfs.
     * Verifies both `EM_AARCH64` architecture and that every required `.so` exists in standard rootfs paths.
     */
    fun auditElf64NeededLibs(rootDir: File, relativeBinaryPath: String): ElfNeededAuditResult {
        val cleanRel = relativeBinaryPath.trimStart('/')
        val binFile = File(rootDir, cleanRel)
        if (!binFile.isFile || binFile.length() < 64L) {
            return ElfNeededAuditResult(relativeBinaryPath, exists = false, isArm64Elf = false, emptyList(), emptyList())
        }
        return runCatching {
            val bytes = binFile.readBytes()
            if (bytes.size < 64 ||
                bytes[0] != 0x7F.toByte() ||
                bytes[1] != 'E'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() ||
                bytes[3] != 'F'.code.toByte() ||
                bytes[4] != 2.toByte()
            ) {
                return@runCatching ElfNeededAuditResult(relativeBinaryPath, exists = true, isArm64Elf = false, emptyList(), emptyList())
            }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val eMachine = bb.getShort(18).toInt() and 0xFFFF
            if (eMachine != 183) { // EM_AARCH64
                return@runCatching ElfNeededAuditResult(relativeBinaryPath, exists = true, isArm64Elf = false, emptyList(), emptyList())
            }
            val eShoff = bb.getLong(40).toInt()
            val eShentsize = bb.getShort(58).toInt() and 0xFFFF
            val eShnum = bb.getShort(60).toInt() and 0xFFFF

            var dynOff = -1
            var dynSize = 0
            var dynstrOff = -1
            for (i in 0 until eShnum) {
                val off = eShoff + i * eShentsize
                if (off < 0 || off + 44 > bytes.size) break
                val shType = bb.getInt(off + 4)
                if (shType == 6) { // SHT_DYNAMIC
                    dynOff = bb.getLong(off + 24).toInt()
                    dynSize = bb.getLong(off + 32).toInt()
                    val shLink = bb.getInt(off + 40)
                    val strOff = eShoff + shLink * eShentsize
                    if (strOff >= 0 && strOff + 32 <= bytes.size) {
                        dynstrOff = bb.getLong(strOff + 24).toInt()
                    }
                    break
                }
            }

            val needed = mutableListOf<String>()
            if (dynOff >= 0 && dynstrOff >= 0) {
                var p = dynOff
                val end = minOf(bytes.size - 16, dynOff + dynSize)
                while (p <= end) {
                    val tag = bb.getLong(p)
                    val value = bb.getLong(p + 8)
                    if (tag == 0L) break
                    if (tag == 1L) { // DT_NEEDED
                        val start = dynstrOff + value.toInt()
                        if (start in 0 until bytes.size) {
                            var nul = start
                            while (nul < bytes.size && bytes[nul] != 0.toByte()) nul++
                            needed += String(bytes, start, nul - start, Charsets.UTF_8)
                        }
                    }
                    p += 16
                }
            }

            val searchDirs = listOf(
                File(rootDir, "lib"),
                File(rootDir, "usr/lib"),
                File(rootDir, "lib/aarch64-linux-gnu"),
                File(rootDir, "usr/lib/aarch64-linux-gnu"),
                File(rootDir, "lib64"),
                File(rootDir, "usr/lib64")
            )
            val missing = needed.filter { lib ->
                !lib.startsWith("ld-linux") &&
                    !lib.startsWith("ld-musl") &&
                    searchDirs.none { dir -> File(dir, lib).exists() }
            }
            ElfNeededAuditResult(
                binaryPath = relativeBinaryPath,
                exists = true,
                isArm64Elf = true,
                neededLibs = needed,
                missingLibs = missing
            )
        }.getOrElse {
            ElfNeededAuditResult(relativeBinaryPath, exists = true, isArm64Elf = false, emptyList(), emptyList())
        }
    }

    /**
     * Generates a safe shell provisioning block for custom Linux user accounts supporting
     * both passwordless (`NOPASSWD:ALL` + unlocked empty password) and passworded logins,
     * plus Thunar UCA #13 hygiene (`uca.xml`) and auto-fill profile metadata.
     */
    fun buildUserAccountProvisionScript(
        username: String,
        passwordless: Boolean,
        password: String? = null,
        autoFillUsername: Boolean = true,
        profile: DistroRuntimeProfile
    ): String {
        val cleanUser = username.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "").ifBlank { "root" }
        val homeDir = if (cleanUser == "root") "/root" else "/home/$cleanUser"
        return buildString {
            appendLine("# SnapVM Universal Linux User Account Provisioning")
            appendLine("export SNAPVM_LINUX_USER='$cleanUser'")
            appendLine("export SNAPVM_LINUX_PASSWORDLESS='${if (passwordless) "1" else "0"}'")
            appendLine("export SNAPVM_LINUX_AUTOFILL_USER='${if (autoFillUsername) "1" else "0"}'")
            if (cleanUser != "root") {
                if (profile.family == DistroFamily.ALPINE_MUSL) {
                    appendLine("id -u '$cleanUser' >/dev/null 2>&1 || adduser -D -s '${profile.defaultShell}' '$cleanUser'")
                } else {
                    appendLine("id -u '$cleanUser' >/dev/null 2>&1 || useradd -m -s '${profile.defaultShell}' '$cleanUser'")
                }
                appendLine("mkdir -p /etc/sudoers.d '$homeDir'")
                if (passwordless) {
                    appendLine("passwd -d '$cleanUser' >/dev/null 2>&1 || true")
                    appendLine("printf '%s ALL=(ALL:ALL) NOPASSWD:ALL\\n' '$cleanUser' > '/etc/sudoers.d/90-snapvm-$cleanUser'")
                    appendLine("chmod 0440 '/etc/sudoers.d/90-snapvm-$cleanUser'")
                } else {
                    val escapedPw = (password ?: "").replace("'", "'\"'\"'")
                    if (escapedPw.isNotEmpty()) {
                        appendLine("printf '%s:%s\\n' '$cleanUser' '$escapedPw' | chpasswd >/dev/null 2>&1 || true")
                    }
                    appendLine("printf '%s ALL=(ALL:ALL) ALL\\n' '$cleanUser' > '/etc/sudoers.d/90-snapvm-$cleanUser'")
                    appendLine("chmod 0440 '/etc/sudoers.d/90-snapvm-$cleanUser'")
                }
            }
            // Ensure UCA #13 (Thunar custom actions XML) is valid & UTF-8 clean
            appendLine("mkdir -p '$homeDir/.config/Thunar'")
            appendLine("if [ ! -f '$homeDir/.config/Thunar/uca.xml' ]; then")
            appendLine("  printf '<?xml version=\"1.0\" encoding=\"UTF-8\"?>\\n<actions>\\n  <action><icon>utilities-terminal</icon><name>Open Terminal Here</name><unique-id>1300000000000001-1</unique-id><command>exo-open --working-directory %%f --launch TerminalEmulator</command><description>Open terminal in directory</description><patterns>*</patterns><directories/></action>\\n</actions>\\n' > '$homeDir/.config/Thunar/uca.xml'")
            appendLine("fi")
        }
    }

    /**
     * Runs the 6-Check Pre-Launch Preflight directly against a container rootfs on disk.
     */
    fun runSixCheckPreflight(
        rootDir: File,
        desktopProfileId: String,
        username: String = "root",
        passwordless: Boolean = true
    ): SixCheckPreflightReport {
        val distro = detectDistroRuntime(rootDir)
        val de = resolveDesktopAdapter(desktopProfileId)

        val check1Pass = hasAnyFile(rootDir, "bin/sh", "usr/bin/sh") && distro.libc != LibcKind.UNKNOWN
        val check1 = PreflightCheckItem(
            index = 1,
            name = "Rootfs & Dynamic Loader",
            passed = check1Pass,
            detail = "${distro.prettyName} | libc=${distro.libc.id} | shell=${distro.defaultShell}"
        )

        val check2Pass = when (distro.family) {
            DistroFamily.DEBIAN_UBUNTU_KALI -> File(rootDir, "usr/sbin/policy-rc.d").isFile
            DistroFamily.ARCH_LINUX -> !File(rootDir, "var/lib/pacman/db.lck").exists()
            DistroFamily.ALPINE_MUSL -> File(rootDir, "etc/apk/repositories").isFile
            else -> true
        }
        val check2 = PreflightCheckItem(
            index = 2,
            name = "Distro Hardening & PkgMgr",
            passed = check2Pass,
            detail = "family=${distro.family.id} pm=${distro.packageManager.id}"
        )

        val primaryRel = listOf("usr/bin/${de.primaryBinary}", "bin/${de.primaryBinary}")
            .firstOrNull { File(rootDir, it).exists() }
        val elfAudit = primaryRel?.let { auditElf64NeededLibs(rootDir, it) }
        val check3Pass = primaryRel != null && (elfAudit == null || !elfAudit.isArm64Elf || elfAudit.missingLibs.isEmpty())
        val check3 = PreflightCheckItem(
            index = 3,
            name = "Desktop Binary & ELF Links",
            passed = check3Pass,
            detail = if (primaryRel == null) {
                "Missing ${de.primaryBinary} (will auto-provision)"
            } else if (elfAudit != null && elfAudit.missingLibs.isNotEmpty()) {
                "Missing libs: ${elfAudit.missingLibs.take(3).joinToString(",")}"
            } else {
                "${de.displayName} (/$primaryRel OK)"
            }
        )

        val hasThumbnailer = !de.requiresThumbnailerService ||
            File(rootDir, "usr/share/dbus-1/services/org.freedesktop.thumbnails.Thumbnailer1.service").isFile
        val hasMachineId = File(rootDir, "etc/machine-id").isFile || File(rootDir, "var/lib/dbus/machine-id").isFile
        val check4 = PreflightCheckItem(
            index = 4,
            name = "D-Bus & Thumbnailer Service",
            passed = hasThumbnailer && hasMachineId,
            detail = "machineId=$hasMachineId thumbnailer=$hasThumbnailer"
        )

        val resolv = File(rootDir, "etc/resolv.conf")
        val hasDns = resolv.isFile && resolv.length() > 8L
        val hasX11Tmp = File(rootDir, "tmp").isDirectory
        val check5 = PreflightCheckItem(
            index = 5,
            name = "Live DNS & X11 IPC Dirs",
            passed = hasDns && hasX11Tmp,
            detail = "resolvConf=$hasDns tmpDir=$hasX11Tmp"
        )

        val cleanUser = username.trim().ifBlank { "root" }
        val userPass = cleanUser == "root" ||
            File(rootDir, "etc/passwd").takeIf { it.isFile }?.readText()?.contains("$cleanUser:") == true
        val check6 = PreflightCheckItem(
            index = 6,
            name = "User Account & Sudoers",
            passed = userPass,
            detail = "user=$cleanUser passwordless=$passwordless"
        )

        val glibcAudit = if (distro.family == DistroFamily.DEBIAN_UBUNTU_KALI) {
            auditDebianGlibcRuntimePackages(rootDir)
        } else {
            DebianGlibcRuntimeAudit(false, emptyList(), emptyList())
        }

        return SixCheckPreflightReport(
            distroProfile = distro,
            desktopDescriptor = de,
            checks = listOf(check1, check2, check3, check4, check5, check6),
            missingGlibcRuntimePackages = glibcAudit.missingPackages,
            glibcRuntimePresentCount = glibcAudit.presentCount,
            glibcRuntimeTotalCount = glibcAudit.totalCount,
            dpkgStatusPresent = glibcAudit.dpkgStatusPresent
        )
    }

    private fun parseOsRelease(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val out = linkedMapOf<String, String>()
        runCatching {
            file.readLines(Charsets.UTF_8).forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val eq = line.indexOf('=')
                if (eq > 0) {
                    val key = line.substring(0, eq).trim()
                    val value = line.substring(eq + 1).trim().removeSurrounding("\"").removeSurrounding("'")
                    out[key] = value
                }
            }
        }
        return out
    }

    private fun hasAnyFile(rootDir: File, vararg relativePaths: String): Boolean =
        relativePaths.any { File(rootDir, it).exists() }
}
