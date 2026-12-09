package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import org.tukaani.xz.XZInputStream
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType

enum class VmAssetCategory(val displayTitle: String) {
    WINDOWS_PREMADE("Windows & Win32 VMs"),
    READY_TO_BOOT_QCOW2("Pre-Installed Disks (QCOW2)"),
    PROTECTED_AVF_PVM("Protected AVF EL2 (pVM)"),
    GUI_FAST("Instant-Boot Mini GUIs"),
    ARM64_FULL_GUI("ARM64 Linux Desktops"),
    X86_FULL_GUI("x86_64 PC Desktops"),
    SERVER_SECURITY_CLI("Security, Kali & Servers"),
    FIRMWARE_DRIVERS("Firmware & Drivers")
}

/**
 * Identifiers for downloadable Pre-Built OS VMs and non-executable firmware & driver assets
 * stored in `context.filesDir/assets/`.
 */
enum class VmAssetId(
    val fileName: String,
    val title: String,
    val subtitle: String,
    val defaultUrl: String,
    val fallbackUrl: String? = null,
    val expectedSha256: String = "",
    val category: VmAssetCategory = VmAssetCategory.FIRMWARE_DRIVERS,
    val targetArch: String = "",
    val hasGuiDesktop: Boolean = false,
    val approximateSizeLabel: String = "",
    val desktopEnvironment: String = ""
) {
    // 0. Pre-Made Windows & Win32/NT Compatible Desktop VMs
    REACTOS_WIN_LIVE_GUI_ISO(
        fileName = "ReactOS-0.4.15-Live.iso",
        title = "ReactOS 0.4.15 Windows NT Live Desktop (Instant Boot)",
        subtitle = "Pre-made open-source Windows NT/2003/7 binary-compatible Live GUI OS (.exe & Win32 apps, Explorer shell, Wine/DirectX) — boots straight to a classic Windows desktop with zero install.",
        defaultUrl = "https://sourceforge.net/projects/reactos/files/ReactOS/0.4.15/ReactOS-0.4.15-release-1-gd23fc4b-x86-Live.zip/download",
        fallbackUrl = "https://sourceforge.net/projects/reactos/files/ReactOS/0.4.14/ReactOS-0.4.14-release-105-g9254442-Live.zip/download",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "i386",
        hasGuiDesktop = true,
        approximateSizeLabel = "~105 MB",
        desktopEnvironment = "Windows Explorer GUI"
    ),
    WIN11_ENTERPRISE_EVAL_X64_ISO(
        fileName = "Win11_Enterprise_Eval_x64.iso",
        title = "Windows 11 Enterprise 24H2 x64 (Official Microsoft Eval)",
        subtitle = "Official Microsoft Evaluation Center 90-day Windows 11 Enterprise 64-bit ISO with pre-tuned Q35 + NVMe + TPM 2.0 + VirtIO hardware profile.",
        defaultUrl = "https://go.microsoft.com/fwlink/?linkid=2289029",
        fallbackUrl = "https://go.microsoft.com/fwlink/p/?LinkID=2195404",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~6.2 GB",
        desktopEnvironment = "Windows 11 Fluent GUI"
    ),
    WIN10_ENTERPRISE_LTSC_EVAL_X64_ISO(
        fileName = "Win10_Enterprise_LTSC_Eval_x64.iso",
        title = "Windows 10 Enterprise LTSC x64 (Official Microsoft Eval)",
        subtitle = "Lightweight official Microsoft Windows 10 Enterprise LTSC 64-bit Evaluation ISO — no bloatware, fast boot, and full Win32/DirectX desktop compatibility.",
        defaultUrl = "https://go.microsoft.com/fwlink/p/?LinkID=2195174",
        fallbackUrl = "https://go.microsoft.com/fwlink/p/?LinkID=2195404",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~4.7 GB",
        desktopEnvironment = "Windows 10 Desktop GUI"
    ),
    WIN_SERVER_2022_EVAL_X64_ISO(
        fileName = "Windows_Server_2022_Eval_x64.iso",
        title = "Windows Server 2022 Desktop Experience x64 (Microsoft Eval)",
        subtitle = "Official Microsoft Windows Server 2022 64-bit Evaluation ISO with full Windows Desktop Experience GUI, Hyper-V enlightenments & e1000e networking.",
        defaultUrl = "https://go.microsoft.com/fwlink/p/?LinkID=2195280",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~4.9 GB",
        desktopEnvironment = "Windows Server Desktop GUI"
    ),
    WINDOWS_PE_HIRE_RESCUE_X64_ISO(
        fileName = "HBCD_PE_x64.iso",
        title = "Hiren's BootCD PE x64 (Pre-Made Windows 11/10 Live Desktop)",
        subtitle = "Pre-built bootable Windows 10/11 Preinstallation Environment (WinPE x64) — boots straight into a live Windows desktop in RAM with Explorer, network, browser & diagnostic tools.",
        defaultUrl = "https://www.hirensbootcd.org/files/HBCD_PE_x64.iso",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.9 GB",
        desktopEnvironment = "Live Windows PE Desktop"
    ),
    REACTOS_WIN_INSTALLER_ISO(
        fileName = "ReactOS-0.4.15-Boot.iso",
        title = "ReactOS 0.4.15 Windows NT Persistent Disk Installer",
        subtitle = "Install a persistent Windows NT-compatible OS onto a 32 GB QCOW2/VHD drive in under 3 minutes with AC97 audio & VMware SVGA/VESA graphics.",
        defaultUrl = "https://sourceforge.net/projects/reactos/files/ReactOS/0.4.15/ReactOS-0.4.15-release-1-gd23fc4b-x86-Iso.zip/download",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "i386",
        hasGuiDesktop = true,
        approximateSizeLabel = "~130 MB",
        desktopEnvironment = "Windows Classic GUI"
    ),
    FREEDOS_13_LIVE_CD_ISO(
        fileName = "FD13LIVE.iso",
        title = "FreeDOS 1.3 LiveCD + Classic DOS Games & GUI (i386)",
        subtitle = "Pre-made MS-DOS / Windows 3.x compatible Live OS with OpenGEM graphical desktop, SoundBlaster 16 / AdLib OPL2 audio, and classic DOS applications.",
        defaultUrl = "https://www.ibiblio.org/pub/micro/pc-stuff/freedos/files/distributions/1.3/official/FD13-LiveCD.zip",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "i386",
        hasGuiDesktop = true,
        approximateSizeLabel = "~405 MB",
        desktopEnvironment = "OpenGEM / DOS Shell"
    ),

    // 1. Instant & Fast GUI Desktops
    TINYCORE_PURE64_GUI_ISO(
        fileName = "TinyCorePure64-current.iso",
        title = "TinyCorePure64 16.x Linux GUI",
        subtitle = "Instant-boot 64-bit X11/FLWM graphical desktop with Terminal, Editor & App Store — runs smoothly on any phone.",
        defaultUrl = "https://distro.ibiblio.org/tinycorelinux/16.x/x86_64/release/TinyCorePure64-current.iso",
        fallbackUrl = "https://distro.ibiblio.org/tinycorelinux/15.x/x86_64/release/TinyCorePure64-current.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~40 MB",
        desktopEnvironment = "FLWM X11 GUI"
    ),
    KOLIBRIOS_INSTANT_GUI_ISO(
        fileName = "kolibri.iso",
        title = "KolibriOS Instant Assembly GUI Desktop (Boots in 2 Seconds)",
        subtitle = "Ultra-fast 100% x86 Assembly graphical desktop OS with 3D demos, Doom/Quake engine, file manager, text editor, and media player in just 45 MB.",
        defaultUrl = "https://builds.kolibrios.org/eng/kolibri.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "i386",
        hasGuiDesktop = true,
        approximateSizeLabel = "~45 MB",
        desktopEnvironment = "Kolibri Native GUI"
    ),
    SLAX_DEBIAN_FAST_GUI_ISO(
        fileName = "slax-64bit-debian-12.2.0.iso",
        title = "Slax Linux 12.2 Pocket Debian GUI Desktop (x86_64)",
        subtitle = "Compact pre-made Debian-based modular live graphical desktop with Fluxbox window manager, Chromium/terminal support, and apt package manager.",
        defaultUrl = "https://ftp.fi.muni.cz/pub/linux/slax/Slax-12.x/slax-64bit-debian-12.2.0.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~270 MB",
        desktopEnvironment = "Slax Fluxbox GUI"
    ),
    PUPPY_LINUX_BOOKWORM_GUI_ISO(
        fileName = "BookwormPup64_10.0.8.iso",
        title = "BookwormPup64 10.0.8 Puppy Linux Desktop (x86_64)",
        subtitle = "Famous pre-made lightweight Puppy Linux desktop running entirely in RAM with JWM/ROX desktop, Synaptic package manager & full suite of apps.",
        defaultUrl = "https://distro.ibiblio.org/puppylinux/puppy-bookwormpup/BookwormPup64/10.0.8/BookwormPup64_10.0.8.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~760 MB",
        desktopEnvironment = "Puppy JWM Desktop"
    ),
    HAIKU_R1B5_X64_GUI_ISO(
        fileName = "haiku-r1beta5-x86_64-anyboot.iso",
        title = "Haiku OS R1/Beta5 Desktop (x86_64)",
        subtitle = "Open-source BeOS-inspired graphical desktop OS — fast native C++ GUI, WebPositive browser & media stack.",
        defaultUrl = "https://s3.wasabisys.com/haiku-release/r1beta5/haiku-r1beta5-x86_64-anyboot.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~1.4 GB",
        desktopEnvironment = "Haiku Desktop GUI"
    ),

    // 2. Full-Size Native ARM64 Desktop GUI VMs
    DEBIAN_LIVE_LXQT_ARM64_ISO(
        fileName = "debian-live-12.8.0-arm64-lxqt.iso",
        title = "Debian 12 Live LXQt Desktop ARM64",
        subtitle = "Official pre-made Debian ARM64 Live Graphical Desktop ISO with LXQt window manager, Firefox ESR & native ARM64 speed.",
        defaultUrl = "https://cdimage.debian.org/debian-cd/current-live/arm64/iso-hybrid/debian-live-12.8.0-arm64-lxqt.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.1 GB",
        desktopEnvironment = "Debian ARM64 LXQt"
    ),
    DEBIAN_LIVE_XFCE_ARM64_ISO(
        fileName = "debian-live-12.8.0-arm64-xfce.iso",
        title = "Debian 12 Live XFCE4 Desktop ARM64",
        subtitle = "Official pre-made Debian ARM64 Live DVD with full XFCE4 graphical desktop, LibreOffice, and Firefox ESR.",
        defaultUrl = "https://cdimage.debian.org/debian-cd/current-live/arm64/iso-hybrid/debian-live-12.8.0-arm64-xfce.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.2 GB",
        desktopEnvironment = "Debian ARM64 XFCE4"
    ),
    FEDORA_LXQT_ARM64_ISO(
        fileName = "Fedora-LXQt-Live-43-1.6.aarch64.iso",
        title = "Fedora 43 LXQt Desktop ARM64 Live",
        subtitle = "Fast native ARM64 Linux desktop with LXQt GUI, file manager, web browser & terminal — tuned for mobile ARM64 UEFI.",
        defaultUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/Spins/aarch64/iso/Fedora-LXQt-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.0 GB",
        desktopEnvironment = "LXQt Desktop GUI"
    ),
    FEDORA_XFCE_ARM64_ISO(
        fileName = "Fedora-Xfce-Live-43-1.6.aarch64.iso",
        title = "Fedora 43 XFCE Desktop ARM64 Live",
        subtitle = "Full native ARM64 XFCE4 workstation environment with live desktop session and VirtIO graphics support.",
        defaultUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/Spins/aarch64/iso/Fedora-Xfce-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.5 GB",
        desktopEnvironment = "XFCE4 Desktop GUI"
    ),
    FEDORA_KDE_PLASMA_ARM64_ISO(
        fileName = "Fedora-KDE-Live-43-1.6.aarch64.iso",
        title = "Fedora 43 KDE Plasma 6 Desktop ARM64 Live",
        subtitle = "Modern KDE Plasma 6 graphical desktop for ARM64 with Windows-style taskbar, Dolphin file manager, and VirGL 3D support.",
        defaultUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/Spins/aarch64/iso/Fedora-KDE-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.7 GB",
        desktopEnvironment = "KDE Plasma 6 GUI"
    ),
    FEDORA_WORKSTATION_ARM64_ISO(
        fileName = "Fedora-Workstation-Live-43-1.6.aarch64.iso",
        title = "Fedora 43 Workstation ARM64 (GNOME)",
        subtitle = "Full-size official Fedora ARM64 Workstation Live DVD featuring GNOME Shell graphical desktop.",
        defaultUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/Workstation/aarch64/iso/Fedora-Workstation-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.4 GB",
        desktopEnvironment = "GNOME Workstation GUI"
    ),
    OPENSUSE_TUMBLEWEED_XFCE_ARM64_ISO(
        fileName = "openSUSE-Tumbleweed-XFCE-Live-aarch64-Current.iso",
        title = "openSUSE Tumbleweed XFCE Live ARM64",
        subtitle = "Pre-made rolling-release openSUSE ARM64 Live XFCE graphical desktop with YaST control center and zypper.",
        defaultUrl = "https://download.opensuse.org/ports/aarch64/tumbleweed/iso/openSUSE-Tumbleweed-XFCE-Live-aarch64-Current.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~1.1 GB",
        desktopEnvironment = "openSUSE XFCE GUI"
    ),
    UBUNTU_DESKTOP_ARM64_ISO(
        fileName = "ubuntu-24.04.5-desktop-arm64.iso",
        title = "Ubuntu 24.04.5 LTS Desktop ARM64",
        subtitle = "Full-size Canonical Ubuntu ARM64 Desktop ISO with GNOME UI, snaps, and hardware VirtIO drivers.",
        defaultUrl = "https://cdimage.ubuntu.com/ubuntu/releases/noble/release/ubuntu-24.04.5-desktop-arm64.iso",
        fallbackUrl = "https://cdimage.ubuntu.com/releases/noble/release/ubuntu-24.04.5-desktop-arm64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.7 GB",
        desktopEnvironment = "Ubuntu GNOME GUI"
    ),

    // 3. Full-Size x86_64 PC Desktop GUI VMs
    LINUX_MINT_CINNAMON_X64_ISO(
        fileName = "linuxmint-22-cinnamon-64bit.iso",
        title = "Linux Mint 22 Cinnamon Desktop (x86_64 Windows-Like UI)",
        subtitle = "Pre-made Windows 7-style Cinnamon graphical desktop with Start Menu, taskbar, Firefox, and multimedia codecs.",
        defaultUrl = "https://mirrors.edge.kernel.org/linuxmint/stable/22/linuxmint-22-cinnamon-64bit.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.9 GB",
        desktopEnvironment = "Mint Cinnamon GUI"
    ),
    ZORIN_OS_CORE_X64_ISO(
        fileName = "Zorin-OS-17.2-Core-64-bit.iso",
        title = "Zorin OS 17.2 Core (Windows 11 / 7 Styled Desktop x86_64)",
        subtitle = "Polished Windows-styled graphical desktop environment designed for Windows users with Wine/Win32 app support.",
        defaultUrl = "https://mirrors.edge.kernel.org/zorinos-isos/17/Zorin-OS-17.2-Core-64-bit.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.5 GB",
        desktopEnvironment = "Zorin Windows-Like GUI"
    ),
    DEBIAN_LIVE_LXQT_X64_ISO(
        fileName = "debian-live-13.8.0-amd64-lxqt.iso",
        title = "Debian 13 Live LXQt Desktop (x86_64)",
        subtitle = "Lightweight full Debian PC Live DVD with LXQt graphical desktop and broad x86_64 software compatibility.",
        defaultUrl = "https://cdimage.debian.org/debian-cd/current-live/amd64/iso-hybrid/debian-live-13.8.0-amd64-lxqt.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.7 GB",
        desktopEnvironment = "Debian LXQt GUI"
    ),
    DEBIAN_LIVE_XFCE_X64_ISO(
        fileName = "debian-live-13.8.0-amd64-xfce.iso",
        title = "Debian 13 Live XFCE Desktop (x86_64)",
        subtitle = "Full Debian Live PC DVD with classic XFCE4 graphical desktop, Firefox ESR, and office suite.",
        defaultUrl = "https://cdimage.debian.org/debian-cd/current-live/amd64/iso-hybrid/debian-live-13.8.0-amd64-xfce.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.6 GB",
        desktopEnvironment = "Debian XFCE4 GUI"
    ),
    UBUNTU_DESKTOP_X64_ISO(
        fileName = "ubuntu-24.04.5.1-desktop-amd64.iso",
        title = "Ubuntu 24.04.5 LTS Desktop (x86_64 PC)",
        subtitle = "Full-size 64-bit PC Ubuntu Desktop image translated dynamically on ARM64 via QEMU MTTCG.",
        defaultUrl = "https://releases.ubuntu.com/noble/ubuntu-24.04.5.1-desktop-amd64.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~5.8 GB",
        desktopEnvironment = "Ubuntu PC GNOME GUI"
    ),
    LINUX_MINT_XFCE_X64_ISO(
        fileName = "linuxmint-22-xfce-64bit.iso",
        title = "Linux Mint 22 XFCE Lightweight Desktop (x86_64)",
        subtitle = "Fast, low-overhead XFCE desktop edition of Linux Mint 22 with full browser, terminal, and flatpak app store.",
        defaultUrl = "https://mirrors.edge.kernel.org/linuxmint/stable/22/linuxmint-22-xfce-64bit.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.7 GB",
        desktopEnvironment = "Mint XFCE GUI"
    ),
    XUBUNTU_2404_X64_ISO(
        fileName = "xubuntu-24.04.2-desktop-amd64.iso",
        title = "Xubuntu 24.04 LTS Desktop (x86_64 XFCE)",
        subtitle = "Official Ubuntu flavor with sleek XFCE4 desktop — boots fast and renders smoothly at 60-144 Hz under QEMU.",
        defaultUrl = "https://cdimage.ubuntu.com/xubuntu/releases/24.04/release/xubuntu-24.04.2-desktop-amd64.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.9 GB",
        desktopEnvironment = "Xubuntu XFCE4 GUI"
    ),
    LUBUNTU_2404_X64_ISO(
        fileName = "lubuntu-24.04.2-desktop-amd64.iso",
        title = "Lubuntu 24.04 LTS LXQt Desktop (x86_64)",
        subtitle = "Lightweight Qt-powered Lubuntu graphical desktop tuned for fast x86_64 emulation and low RAM usage.",
        defaultUrl = "https://cdimage.ubuntu.com/lubuntu/releases/24.04/release/lubuntu-24.04.2-desktop-amd64.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.2 GB",
        desktopEnvironment = "Lubuntu LXQt GUI"
    ),
    FREEBSD_14_X64_ISO(
        fileName = "FreeBSD-14.2-RELEASE-amd64-disc1.iso",
        title = "FreeBSD 14.2 RELEASE (x86_64 UNIX Workstation)",
        subtitle = "Official FreeBSD 14.2 64-bit UNIX disc1 installer with ZFS, DTrace, and pkg ports ecosystem.",
        defaultUrl = "https://download.freebsd.org/releases/amd64/amd64/ISO-IMAGES/14.2/FreeBSD-14.2-RELEASE-amd64-disc1.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~1.1 GB",
        desktopEnvironment = "FreeBSD 14 x64"
    ),

    // 4. Pre-Installed Ready-to-Boot QCOW2 Disks (Zero Installer Wait)
    DEBIAN_NOCLOUD_ARM64_QCOW2(
        fileName = "debian-12-nocloud-arm64.qcow2",
        title = "Debian 12 ARM64 Pre-Installed Ready-to-Boot QCOW2",
        subtitle = "Pre-made Debian 12 ARM64 VirtIO disk image — boots straight to root login (`root` with no password) with zero OS installer wait.",
        defaultUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-arm64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~391 MB",
        desktopEnvironment = "Pre-Installed QCOW2"
    ),
    DEBIAN_NOCLOUD_X64_QCOW2(
        fileName = "debian-12-nocloud-amd64.qcow2",
        title = "Debian 12 x86_64 Pre-Installed Ready-to-Boot QCOW2",
        subtitle = "Pre-made 64-bit PC Debian 12 QCOW2 hard drive — boots straight to root login (`root`, no password) without running an installer.",
        defaultUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-amd64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~415 MB",
        desktopEnvironment = "Pre-Installed PC QCOW2"
    ),
    FEDORA_CLOUD_BASE_ARM64_QCOW2(
        fileName = "Fedora-Cloud-Base-Generic-41-1.4.aarch64.qcow2",
        title = "Fedora 41 ARM64 Pre-Installed Ready-to-Boot QCOW2",
        subtitle = "Pre-installed Fedora 41 ARM64 VirtIO QCOW2 disk image ready for instant UEFI boot on Snapdragon ARM64.",
        defaultUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/41/Cloud/aarch64/images/Fedora-Cloud-Base-Generic-41-1.4.aarch64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~460 MB",
        desktopEnvironment = "Pre-Installed QCOW2"
    ),
    UBUNTU_CLOUD_ARM64_IMG(
        fileName = "noble-server-cloudimg-arm64.img",
        title = "Ubuntu 24.04 LTS ARM64 Pre-Installed QCOW2 Disk",
        subtitle = "Official Canonical pre-built Ubuntu 24.04 Noble ARM64 QCOW2 virtual disk image with VirtIO drivers pre-loaded.",
        defaultUrl = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-arm64.img",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~610 MB",
        desktopEnvironment = "Pre-Installed QCOW2"
    ),
    UBUNTU_CLOUD_X64_IMG(
        fileName = "noble-server-cloudimg-amd64.img",
        title = "Ubuntu 24.04 LTS x86_64 Pre-Installed Ready-to-Boot QCOW2",
        subtitle = "Official Canonical pre-built Ubuntu 24.04 Noble 64-bit PC QCOW2 virtual disk image with VirtIO & AHCI drivers pre-installed.",
        defaultUrl = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-amd64.img",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~640 MB",
        desktopEnvironment = "Pre-Installed PC QCOW2"
    ),
    ALPINE_NOCLOUD_ARM64_QCOW2(
        fileName = "nocloud_alpine-3.21.2-aarch64-uefi-tiny-r0.qcow2",
        title = "Alpine Linux 3.21 ARM64 Pre-Installed Instant QCOW2",
        subtitle = "Ultra-fast pre-installed Alpine ARM64 UEFI QCOW2 hard drive — boots to root login in under 3 seconds.",
        defaultUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/cloud/nocloud_alpine-3.21.2-aarch64-uefi-tiny-r0.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~110 MB",
        desktopEnvironment = "Instant Boot QCOW2"
    ),
    ALMALINUX_9_ARM64_QCOW2(
        fileName = "AlmaLinux-9-GenericCloud-latest.aarch64.qcow2",
        title = "AlmaLinux 9 ARM64 Pre-Installed Cloud QCOW2",
        subtitle = "Enterprise RHEL-compatible AlmaLinux 9 ARM64 QCOW2 image with VirtIO storage/network drivers pre-loaded.",
        defaultUrl = "https://repo.almalinux.org/almalinux/9/cloud/aarch64/images/AlmaLinux-9-GenericCloud-latest.aarch64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~560 MB",
        desktopEnvironment = "AlmaLinux 9 QCOW2"
    ),
    ROCKY_9_ARM64_QCOW2(
        fileName = "Rocky-9-GenericCloud.aarch64.qcow2",
        title = "Rocky Linux 9 ARM64 Pre-Installed Cloud QCOW2",
        subtitle = "Official Rocky Linux 9 ARM64 GenericCloud QCOW2 virtual hard drive — boots cleanly on ARM64 UEFI.",
        defaultUrl = "https://download.rockylinux.org/pub/rocky/9/images/aarch64/Rocky-9-GenericCloud-Base.latest.aarch64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~610 MB",
        desktopEnvironment = "Rocky 9 QCOW2"
    ),
    FREEBSD_14_ARM64_QCOW2(
        fileName = "FreeBSD-14.2-RELEASE-arm64-aarch64-BASIC-CLOUDINIT-ufs.qcow2.xz",
        title = "FreeBSD 14.2 ARM64 CloudInit Image (.qcow2.xz)",
        subtitle = "Official FreeBSD 14.2 native ARM64 pre-installed disk image with pkg, ZFS/UFS and e1000e/VirtIO support.",
        defaultUrl = "https://download.freebsd.org/releases/VM-IMAGES/14.2-RELEASE/aarch64/Latest/FreeBSD-14.2-RELEASE-arm64-aarch64-BASIC-CLOUDINIT-ufs.qcow2.xz",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~380 MB",
        desktopEnvironment = "FreeBSD 14 ARM64"
    ),

    // 4b. Protected AVF EL2 (pVM) & Ferrochrome ARM64 Linux Distros
    AVF_FERROCHROME_DEBIAN_PVM(
        fileName = "ferrochrome-debian-arm64-images.tar.gz",
        title = "Google Ferrochrome Debian 12 ARM64 (Android Terminal pVM)",
        subtitle = "Official Google AVF Ferrochrome Debian ARM64 bundle (images.tar.gz) — auto-unpacks kernel, bootloader, config & disk into pvm_images/ for EL2 crosvm or QEMU 11.1.4.",
        defaultUrl = "https://dl.google.com/android/ferrochrome/latest/aarch64/images.tar.gz",
        fallbackUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-arm64.raw",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~550 MB",
        desktopEnvironment = "Ferrochrome Debian pVM"
    ),
    AVF_MICRODROID_ALPINE_PVM(
        fileName = "alpine-minirootfs-3.21.3-aarch64.tar.gz",
        title = "Alpine Linux 3.21.3 ARM64 Protected pVM RootFS",
        subtitle = "Compact ~3.8 MB Alpine ARM64 MiniRootFS unpacked automatically into pvm_images/ for Protected Microdroid EL2 & PRoot native Linux.",
        defaultUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-3.21.3-aarch64.tar.gz",
        fallbackUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-3.21.2-aarch64.tar.gz",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~3.8 MB",
        desktopEnvironment = "Protected Microdroid + Alpine"
    ),
    AVF_MICRODROID_UBUNTU_PVM(
        fileName = "ubuntu-base-24.04.2-base-arm64.tar.gz",
        title = "Ubuntu 24.04.2 LTS ARM64 Protected pVM RootFS",
        subtitle = "Official Canonical Ubuntu 24.04.2 Noble ARM64 base rootfs (~30 MB) unpacked into pvm_images/ for Protected Microdroid EL2 & PRoot native ARM64.",
        defaultUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.2-base-arm64.tar.gz",
        fallbackUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.1-base-arm64.tar.gz",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~30 MB",
        desktopEnvironment = "Protected Microdroid + Ubuntu"
    ),
    AVF_DEBIAN_12_RAW_PVM(
        fileName = "debian-12-nocloud-arm64.raw",
        title = "Debian 12 Bookworm ARM64 Raw Disk (AVF Direct / QEMU)",
        subtitle = "Uncompressed sparse .raw ARM64 disk image for non-protected AVF EL2 (`vm run`) or automatic QEMU 11.1.4 VirtIO bridging on pVM-only ROMs.",
        defaultUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-arm64.raw",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~2.0 GB",
        desktopEnvironment = "Debian 12 ARM64 RAW"
    ),

    // 5. Security, Kali & Server VMs
    KALI_LINUX_ARM64_ISO(
        fileName = "kali-linux-2026.3-installer-arm64.iso",
        title = "Kali Linux 2026.3 ARM64 (XFCE / KDE)",
        subtitle = "Full-size official Offensive Security Kali Linux ARM64 image with penetration testing suite & desktop.",
        defaultUrl = "https://cdimage.kali.org/current/kali-linux-2026.3-installer-arm64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.8 GB",
        desktopEnvironment = "Kali XFCE / CLI"
    ),
    KALI_LIVE_X64_ISO(
        fileName = "kali-linux-2024.4-live-amd64.iso",
        title = "Kali Linux Live XFCE Desktop (x86_64 No-Install Live)",
        subtitle = "Pre-made bootable Kali Linux Live x86_64 DVD — boots directly into the full Kali XFCE graphical desktop.",
        defaultUrl = "https://cdimage.kali.org/current/kali-linux-2024.4-live-amd64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~4.2 GB",
        desktopEnvironment = "Kali Live XFCE GUI"
    ),
    ARCH_LINUX_X64_ISO(
        fileName = "archlinux-x86_64.iso",
        title = "Arch Linux Latest Release (x86_64)",
        subtitle = "Official rolling-release Arch Linux 64-bit bootable image with archinstall guided desktop installer.",
        defaultUrl = "https://geo.mirror.pkgbuild.com/iso/latest/archlinux-x86_64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~1.1 GB",
        desktopEnvironment = "Arch Linux Live"
    ),
    UBUNTU_SERVER_ARM64_ISO(
        fileName = "ubuntu-24.04.5-live-server-arm64.iso",
        title = "Ubuntu 24.04.5 LTS Live Server ARM64",
        subtitle = "Full official Ubuntu ARM64 server installer with cloud-init, Docker, SSH & KVM tooling.",
        defaultUrl = "https://cdimage.ubuntu.com/ubuntu/releases/noble/release/ubuntu-24.04.5-live-server-arm64.iso",
        fallbackUrl = "https://cdimage.ubuntu.com/releases/noble/release/ubuntu-24.04.5-live-server-arm64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~3.6 GB",
        desktopEnvironment = "Ubuntu Server CLI"
    ),
    ALPINE_VIRT_ARM64_ISO(
        fileName = "alpine-virt-3.21.3-aarch64.iso",
        title = "Alpine Linux 3.21 ARM64 Virt",
        subtitle = "Ultra-lightweight ARM64 Linux kernel tuned for QEMU VirtIO — boots in seconds at peak TCG speed.",
        defaultUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-virt-3.21.3-aarch64.iso",
        fallbackUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-virt-3.21.0-aarch64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~76 MB",
        desktopEnvironment = "Minimal CLI"
    ),
    GPARTED_LIVE_X64_ISO(
        fileName = "gparted-live-1.7.0-1-amd64.iso",
        title = "GParted Live 1.7 Partition & Rescue Desktop (x86_64)",
        subtitle = "Bootable Linux graphical disk partitioning & recovery suite — resize QCOW2 partitions, NTFS/EXT4/FAT32 volumes.",
        defaultUrl = "https://downloads.sourceforge.net/gparted/gparted-live-1.7.0-1-amd64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~520 MB",
        desktopEnvironment = "GParted Fluxbox GUI"
    ),

    // 5. UEFI Firmware, SeaBIOS & VirtIO Driver ISOs
    ARM64_UEFI_FIRMWARE(
        fileName = "QEMU_EFI.fd",
        title = "ARM64 UEFI Firmware (TianoCore EDK2 Release)",
        subtitle = "Zero-debug EDK2 AArch64 Release UEFI firmware for fastest ARM64 Linux/Windows POST (-bios / pflash)",
        defaultUrl = "https://retrage.github.io/edk2-nightly/bin/RELEASEAARCH64_QEMU_EFI.fd",
        fallbackUrl = "https://raw.githubusercontent.com/qemu/qemu/master/pc-bios/edk2-aarch64-code.fd.bz2"
    ),
    ARM64_UEFI_VARS(
        fileName = "QEMU_VARS.fd",
        title = "ARM64 UEFI NVRAM Variable Store (64 MiB pflash)",
        subtitle = "TianoCore EDK2 AArch64 writable NVRAM template for persistent Windows 11 & Linux UEFI boot entries",
        defaultUrl = "https://retrage.github.io/edk2-nightly/bin/RELEASEAARCH64_QEMU_VARS.fd",
        fallbackUrl = "https://raw.githubusercontent.com/qemu/qemu/master/pc-bios/edk2-arm-vars.fd.bz2"
    ),
    ARM32_UEFI_FIRMWARE(
        fileName = "ARM32_QEMU_EFI.fd",
        title = "ARM32 / ARMv7 UEFI Firmware (EDK2 ArmVirt)",
        subtitle = "Open-source TianoCore EDK2 32-bit ARM UEFI firmware for lightweight ARMv7 virtual machines",
        defaultUrl = "https://retrage.github.io/edk2-nightly/bin/RELEASEARM_QEMU_EFI.fd",
        fallbackUrl = "https://raw.githubusercontent.com/qemu/qemu/master/pc-bios/edk2-arm-code.fd.bz2"
    ),
    QUBE_ARM_EFI_FIRMWARE(
        fileName = "QUBE_ARM_EFI.fd",
        title = "QubeVM ARM64 EDK2 UEFI Firmware (QUBE_ARM_EFI.fd)",
        subtitle = "Custom EDK2 AArch64 UEFI image from rhn-1k/QubeVM tuned for QEMU 11.1.x ARM64 virtual machines",
        defaultUrl = "https://raw.githubusercontent.com/rhn-1k/QubeVM/main/qube-android-lib/src/main/assets/roms/QUBE_ARM_EFI.fd"
    ),
    QUBE_ARM_VARS_FIRMWARE(
        fileName = "QUBE_ARM_VARS.fd",
        title = "QubeVM ARM64 NVRAM Variable Store (QUBE_ARM_VARS.fd)",
        subtitle = "64 MiB AArch64 NVRAM template from rhn-1k/QubeVM paired with QUBE_ARM_EFI.fd for pflash BootOrder persistence",
        defaultUrl = "https://raw.githubusercontent.com/rhn-1k/QubeVM/main/qube-android-lib/src/main/assets/roms/QUBE_ARM_VARS.fd"
    ),
    QUBE_X86_EFI_FIRMWARE(
        fileName = "QUBE_x86_EFI.fd",
        title = "QubeVM x86_64 EDK2 UEFI Firmware (QUBE_x86_EFI.fd)",
        subtitle = "OVMF x86_64 EDK2 UEFI image from rhn-1k/QubeVM for QEMU 11.1.x Q35 & PC virtual machines",
        defaultUrl = "https://raw.githubusercontent.com/rhn-1k/QubeVM/main/qube-android-lib/src/main/assets/roms/QUBE_x86_EFI.fd",
        expectedSha256 = "4d8946b7d5cc723d21f6d1c45f77b4cac97d6024fe5393b5f306f1d8d8062fcf"
    ),
    X86_64_UEFI_FIRMWARE(
        fileName = "OVMF.fd",
        title = "x86_64 UEFI Firmware (OVMF.fd)",
        subtitle = "EDK2 OVMF X64 UEFI firmware for 64-bit x86_64 PC/Q35 virtual machines (-bios)",
        defaultUrl = "https://retrage.github.io/edk2-nightly/bin/RELEASEX64_OVMF.fd"
    ),
    SEABIOS_FIRMWARE(
        fileName = "bios-256k.bin",
        title = "Legacy PC SeaBIOS Firmware (bios-256k.bin)",
        subtitle = "Open-source SeaBIOS legacy x86/i386 & Q35 MBR BIOS ROM (-bios)",
        defaultUrl = "https://raw.githubusercontent.com/qemu/qemu/master/pc-bios/bios-256k.bin",
        fallbackUrl = "https://gitlab.com/qemu-project/qemu/-/raw/master/pc-bios/bios-256k.bin"
    ),
    VIRTIO_WIN_DRIVER_ISO(
        fileName = "virtio-win.iso",
        title = "Fedora VirtIO Windows Driver ISO (virtio-win.iso)",
        subtitle = "Official Fedora open-source VirtIO storage, network (NetKVM), GPU, and audio drivers for Windows guests",
        defaultUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win.iso",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win.iso"
    ),
    EIGHTY_SIX_BOX_ROM_SET(
        fileName = "86box-roms-v4.2.zip",
        title = "86Box Machine & Video ROM Set (v4.2)",
        subtitle = "Official 86Box cycle-accurate BIOS ROMs (Socket 7, 486, Pentium MMX, Voodoo 1/2/3, Sound Blaster 16) extracted into 86box/roms/.",
        defaultUrl = "https://github.com/86Box/roms/releases/download/v4.2/86Box-roms-4.2.zip",
        fallbackUrl = "https://raw.githubusercontent.com/86Box/roms/master/README.md"
    ),
    PCEM_ROM_SET(
        fileName = "pcem-roms-v17.zip",
        title = "PCem v17 Vintage PC BIOS & Peripheral ROM Set",
        subtitle = "Complete IBM PC/XT/AT, 386/486/Pentium, 3dfx Voodoo & Sound Blaster ROM set extracted into pcem/roms/.",
        defaultUrl = "https://github.com/sarah-walker-pcem/pcem/archive/refs/tags/v17.zip"
    ),
    WINE_BOX64_MINIMAL_ROOTFS(
        fileName = "wine-9.0-amd64.tar.xz",
        title = "Wine 9.0 & Box64 Windows Container Runtime",
        subtitle = "Official Kron4ek Wine 9.0 amd64 rootfs (bin/wine, bin/wineserver, lib/wine, drive_c) to run Windows .exe & PC games directly on Android with Turnip/DXVK.",
        defaultUrl = "https://github.com/Kron4ek/Wine-Builds/releases/download/9.0/wine-9.0-amd64.tar.xz",
        fallbackUrl = "https://github.com/Kron4ek/Wine-Builds/releases/download/10.0/wine-10.0-amd64-wow64.tar.xz",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~52 MB",
        desktopEnvironment = "Wine Desktop / Shell"
    ),
    WINLATOR_GLIBC_SYSROOT_AMD64(
        fileName = "ubuntu-base-22.04.5-base-amd64.tar.gz",
        title = "Winlator x86_64 glibc Sysroot (Ubuntu Base)",
        subtitle = "Official Ubuntu Base amd64 glibc rootfs (/lib64/ld-linux-x86-64.so.2, libc, libX11 deps) required by Winlator-method Wine 9.0 launches on Android.",
        defaultUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-amd64.tar.gz",
        fallbackUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.1-base-amd64.tar.gz",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~29 MB",
        desktopEnvironment = "Winlator X11 glibc Sysroot"
    );

    val isDownloadableVm: Boolean
        get() = category != VmAssetCategory.FIRMWARE_DRIVERS

    companion object {
        val downloadableVmEntries: List<VmAssetId>
            get() = entries.filter { it.isDownloadableVm }

        val firmwareAndDriverEntries: List<VmAssetId>
            get() = entries.filter { !it.isDownloadableVm }
    }
}

enum class AssetDownloadPhase {
    NOT_DOWNLOADED,
    DOWNLOADING,
    PAUSED,
    VERIFYING_SHA256,
    VERIFIED_READY,
    HASH_MISMATCH,
    ERROR
}

data class ManagedVmAssetState(
    val assetId: VmAssetId,
    val localFilePath: String,
    val downloadUrl: String,
    val expectedSha256: String,
    val computedSha256: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val phase: AssetDownloadPhase = AssetDownloadPhase.NOT_DOWNLOADED,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val isReadyForVm: Boolean
        get() = phase == AssetDownloadPhase.VERIFIED_READY && File(localFilePath).exists()
}

/**
 * Google Play Feature Delivery (`SplitInstallManager`) & W^X compliance status for optional
 * on-demand native engine modules (`:engine_arm64`, `:engine_x86_64`).
 */
enum class OnDemandModuleInstallState {
    INSTALLED_IN_NATIVE_LIB_DIR,
    AVAILABLE_ON_DEMAND,
    REQUESTING_SPLIT_INSTALL,
    REQUIRES_PLAY_STORE_OR_CI_APK
}

data class OnDemandEngineModuleStatus(
    val moduleName: String,
    val displayTitle: String,
    val targetBinaryName: String,
    val nativeBinaryPath: String,
    val binaryExistsInNativeDir: Boolean,
    val state: OnDemandModuleInstallState,
    val statusDetail: String
)

/**
 * Real OkHttp streaming Asset Downloader with live byte-level progress, SHA-256 verification,
 * and Google Play Feature Delivery (`SplitInstallManager`) reflection bridge.
 *
 * Compliant with Android W^X (`SELinux app_data_file` noexec rules): only non-executable data assets
 * (`QEMU_EFI.fd`, `OVMF.fd`, `virtio-win.iso`) are downloaded into `context.filesDir/assets/`, while
 * executable `.so` engines reside exclusively in `context.applicationInfo.nativeLibraryDir`.
 */
class VmAssetDownloadManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun executeHttpsSafe(rawUrl: String, rangeStartBytes: Long = 0L): okhttp3.Response {
        var currentUrl = forceHttpsUrl(rawUrl)
        var hops = 0
        while (hops < 10) {
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "SnapVM-Studio-Android/2.0 (OpenSource-QEMU-Frontend)")
                .header("Accept", "*/*")
                .get()
            if (rangeStartBytes > 0L) {
                reqBuilder.header("Range", "bytes=$rangeStartBytes-")
            }
            val request = reqBuilder.build()
            val response = okHttpClient.newCall(request).execute()
            val code = response.code
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) {
                    throw java.io.IOException("HTTP $code redirect missing Location header")
                }
                val resolved = request.url.resolve(location)?.toString() ?: location
                currentUrl = forceHttpsUrl(resolved)
                hops++
                continue
            }
            return response
        }
        throw java.io.IOException("Too many HTTP redirects (>10) for $rawUrl")
    }

    /**
     * Dynamically resolves the latest live Kron4ek Wine-Builds amd64 .tar.xz download URL via
     * GitHub's official Releases API so Wine runtime downloads never fail if static tags change.
     */
    private fun resolveLatestKron4ekWineUrl(): String? = runCatching {
        val req = Request.Builder()
            .url("https://api.github.com/repos/Kron4ek/Wine-Builds/releases/latest")
            .header("User-Agent", "SnapVM-Studio-Android/2.0")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body?.string() ?: return@runCatching null
            val json = org.json.JSONObject(body)
            val assets = json.optJSONArray("assets") ?: return@runCatching null
            var wow64Url: String? = null
            var amd64Url: String? = null
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                val name = item.optString("name", "").lowercase()
                val dl = item.optString("browser_download_url", "")
                if (dl.startsWith("https://") && name.endsWith(".tar.xz")) {
                    if (name.contains("amd64-wow64") && !name.contains("tkg") && !name.contains("staging")) {
                        wow64Url = dl
                    } else if (name.endsWith("-amd64.tar.xz") && !name.contains("tkg") && !name.contains("staging")) {
                        amd64Url = dl
                    }
                }
            }
            amd64Url ?: wow64Url
        }
    }.getOrNull()

    private fun forceHttpsUrl(url: String): String {
        val trimmed = url.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
    }

    val assetsDir: File = File(context.filesDir, "assets").apply { mkdirs() }

    private val activeDownloadJobs = mutableMapOf<VmAssetId, Job>()
    private val pendingCompletionCallbacks = mutableMapOf<VmAssetId, MutableList<(ManagedVmAssetState) -> Unit>>()
    private val downloadLock = Any()
    private val pausedAssetIds = java.util.Collections.synchronizedSet(mutableSetOf<VmAssetId>())

    private val _assetsState = MutableStateFlow<Map<VmAssetId, ManagedVmAssetState>>(emptyMap())
    val assetsState: StateFlow<Map<VmAssetId, ManagedVmAssetState>> = _assetsState.asStateFlow()

    private val _onDemandModules = MutableStateFlow<List<OnDemandEngineModuleStatus>>(emptyList())
    val onDemandModules: StateFlow<List<OnDemandEngineModuleStatus>> = _onDemandModules.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            refreshLocalAssetInventory()
            refreshOnDemandModuleStatuses()
        }
    }

    fun refreshLocalAssetInventory() {
        val currentMap = _assetsState.value
        val updated = mutableMapOf<VmAssetId, ManagedVmAssetState>()

        for (asset in VmAssetId.entries) {
            val file = File(assetsDir, asset.fileName)
            val existingState = currentMap[asset]
            if (existingState?.phase == AssetDownloadPhase.DOWNLOADING) {
                updated[asset] = existingState
                continue
            }

            if (file.exists() && file.length() > 0L) {
                val sha256 = existingState?.computedSha256 ?: computeFileSha256(file)
                val expected = existingState?.expectedSha256 ?: asset.expectedSha256
                val hashMatches = expected.isBlank() || expected.equals(sha256, ignoreCase = true)
                updated[asset] = ManagedVmAssetState(
                    assetId = asset,
                    localFilePath = file.absolutePath,
                    downloadUrl = existingState?.downloadUrl ?: asset.defaultUrl,
                    expectedSha256 = expected,
                    computedSha256 = sha256,
                    downloadedBytes = file.length(),
                    totalBytes = file.length(),
                    phase = if (hashMatches) AssetDownloadPhase.VERIFIED_READY else AssetDownloadPhase.HASH_MISMATCH,
                    errorMessage = if (hashMatches) null else "SHA-256 mismatch (expected $expected, got $sha256)"
                )
            } else {
                val partFile = File(assetsDir, "${asset.fileName}.part")
                if (partFile.exists() && partFile.length() > 0L) {
                    updated[asset] = ManagedVmAssetState(
                        assetId = asset,
                        localFilePath = file.absolutePath,
                        downloadUrl = existingState?.downloadUrl ?: asset.defaultUrl,
                        expectedSha256 = existingState?.expectedSha256 ?: asset.expectedSha256,
                        computedSha256 = null,
                        downloadedBytes = partFile.length(),
                        totalBytes = existingState?.totalBytes ?: -1L,
                        phase = AssetDownloadPhase.PAUSED,
                        errorMessage = null
                    )
                } else {
                    updated[asset] = ManagedVmAssetState(
                        assetId = asset,
                        localFilePath = file.absolutePath,
                        downloadUrl = existingState?.downloadUrl ?: asset.defaultUrl,
                        expectedSha256 = existingState?.expectedSha256 ?: asset.expectedSha256,
                        computedSha256 = null,
                        downloadedBytes = 0L,
                        totalBytes = -1L,
                        phase = AssetDownloadPhase.NOT_DOWNLOADED
                    )
                }
            }
        }
        _assetsState.value = updated
    }

    fun updateAssetUrlOrExpectedSha(assetId: VmAssetId, customUrl: String, expectedSha256: String) {
        _assetsState.update { current ->
            val prev = current[assetId] ?: return@update current
            current + (assetId to prev.copy(
                downloadUrl = customUrl.trim().ifBlank { assetId.defaultUrl },
                expectedSha256 = expectedSha256.trim().lowercase()
            ))
        }
    }

    /**
     * Streams the requested firmware or driver ISO over HTTPS via OkHttp into `context.filesDir/assets/`,
     * computes its SHA-256 digest on the fly, updates byte-level progress, and verifies integrity.
     */
    private fun notifyCompletionCallbacks(assetId: VmAssetId, finalState: ManagedVmAssetState) {
        val callbacks = synchronized(downloadLock) {
            activeDownloadJobs.remove(assetId)
            pendingCompletionCallbacks.remove(assetId)?.toList().orEmpty()
        }
        callbacks.forEach { cb -> runCatching { cb(finalState) } }
    }

    /**
     * If [assetId] already has a complete valid `.tar.xz` or `.tar.gz` archive on disk in [assetsDir],
     * extracts it immediately into its target directory (e.g. `wine_rootfs` or `winlator_sysroot_amd64`)
     * without re-downloading.
     */
    fun extractExistingAssetIfPresent(assetId: VmAssetId): Boolean {
        val targetFile = File(assetsDir, assetId.fileName)
        if (!targetFile.exists() || targetFile.length() <= 0L) return false
        val isArchive = isXzFile(targetFile) || isGzipFile(targetFile)
        if (!isArchive) return false
        unpackTarGzForAssetIfNeeded(assetId, targetFile)
        return true
    }

    fun downloadAsset(
        assetId: VmAssetId,
        resumeIfPossible: Boolean = true,
        onComplete: ((ManagedVmAssetState) -> Unit)? = null
    ) {
        pausedAssetIds.remove(assetId)
        synchronized(downloadLock) {
            val existingJob = activeDownloadJobs[assetId]
            if (existingJob != null && existingJob.isActive) {
                if (onComplete != null) {
                    pendingCompletionCallbacks.getOrPut(assetId) { mutableListOf() }.add(onComplete)
                }
                return
            }
            if (onComplete != null) {
                pendingCompletionCallbacks.getOrPut(assetId) { mutableListOf() }.add(onComplete)
            }
        }

        val job = scope.launch(Dispatchers.IO) {
            val current = _assetsState.value[assetId] ?: ManagedVmAssetState(
                assetId = assetId,
                localFilePath = File(assetsDir, assetId.fileName).absolutePath,
                downloadUrl = assetId.defaultUrl,
                expectedSha256 = assetId.expectedSha256
            )
            val targetFile = File(assetsDir, assetId.fileName)
            val tempFile = File(assetsDir, "${assetId.fileName}.part")
            val existingPartialBytes = if (resumeIfPossible && tempFile.exists() && tempFile.length() > 0L) {
                tempFile.length()
            } else {
                if (tempFile.exists()) tempFile.delete()
                0L
            }

            updateState(
                assetId,
                current.copy(
                    downloadedBytes = existingPartialBytes,
                    totalBytes = current.totalBytes,
                    computedSha256 = null,
                    phase = AssetDownloadPhase.DOWNLOADING,
                    errorMessage = null
                )
            )

            try {
                // Build ordered mirror candidates (auto-heal legacy broken -x86_64.tar.xz Wine URLs too)
                val normalizedPrimary = if (assetId == VmAssetId.WINE_BOX64_MINIMAL_ROOTFS &&
                    current.downloadUrl.contains("wine-9.0-x86_64.tar.xz")
                ) {
                    assetId.defaultUrl
                } else {
                    current.downloadUrl
                }
                val candidateUrls = mutableListOf(normalizedPrimary)
                if (!assetId.fallbackUrl.isNullOrBlank() && assetId.fallbackUrl !in candidateUrls) {
                    candidateUrls.add(assetId.fallbackUrl)
                }
                if (assetId == VmAssetId.WINE_BOX64_MINIMAL_ROOTFS) {
                    val v922 = "https://github.com/Kron4ek/Wine-Builds/releases/download/9.22/wine-9.22-amd64.tar.xz"
                    if (v922 !in candidateUrls) candidateUrls.add(v922)
                }

                var activeResponse: okhttp3.Response? = null
                var lastHttpCode = 0
                var lastHttpMsg = "Connection failed"
                for (candidate in candidateUrls) {
                    var resp = runCatching { executeHttpsSafe(candidate, rangeStartBytes = existingPartialBytes) }.getOrNull()
                    if (resp != null && resp.code == 416) {
                        resp.close()
                        if (tempFile.exists()) tempFile.delete()
                        resp = runCatching { executeHttpsSafe(candidate, rangeStartBytes = 0L) }.getOrNull()
                    }
                    if (resp != null && resp.isSuccessful) {
                        activeResponse = resp
                        break
                    } else if (resp != null) {
                        lastHttpCode = resp.code
                        lastHttpMsg = resp.message
                        resp.close()
                    }
                }

                // Live GitHub Releases API fallback if all static Wine mirrors returned non-2xx
                if (activeResponse == null && assetId == VmAssetId.WINE_BOX64_MINIMAL_ROOTFS) {
                    val liveUrl = resolveLatestKron4ekWineUrl()
                    if (!liveUrl.isNullOrBlank()) {
                        val resp = runCatching { executeHttpsSafe(liveUrl, rangeStartBytes = 0L) }.getOrNull()
                        if (resp != null && resp.isSuccessful) {
                            if (tempFile.exists()) tempFile.delete()
                            activeResponse = resp
                        } else if (resp != null) {
                            lastHttpCode = resp.code
                            lastHttpMsg = resp.message
                            resp.close()
                        }
                    }
                }

                if (activeResponse == null) {
                    val failState = current.copy(
                        phase = AssetDownloadPhase.ERROR,
                        errorMessage = if (lastHttpCode > 0) "HTTP $lastHttpCode: $lastHttpMsg" else lastHttpMsg
                    )
                    updateState(assetId, failState)
                    notifyCompletionCallbacks(assetId, failState)
                    return@launch
                }

                activeResponse.use { res ->
                    if (!res.isSuccessful) {
                        val failState = current.copy(
                            phase = AssetDownloadPhase.ERROR,
                            errorMessage = "HTTP ${res.code}: ${res.message}"
                        )
                        updateState(assetId, failState)
                        notifyCompletionCallbacks(assetId, failState)
                        return@use
                    }

                    val body = res.body
                    if (body == null) {
                        val failState = current.copy(
                            phase = AssetDownloadPhase.ERROR,
                            errorMessage = "Empty HTTP response body"
                        )
                        updateState(assetId, failState)
                        notifyCompletionCallbacks(assetId, failState)
                        return@use
                    }

                    val isResumed206 = res.code == 206 && existingPartialBytes > 0L
                    if (!isResumed206 && tempFile.exists() && existingPartialBytes > 0L) {
                        tempFile.delete()
                    }
                    val baseOffset = if (isResumed206) existingPartialBytes else 0L
                    val bodyLen = body.contentLength()
                    val totalExpectedBytes = if (bodyLen > 0L) baseOffset + bodyLen else -1L
                    var bytesReadTotal = baseOffset
                    var lastEmitTime = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile, isResumed206).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                if (!isActive) throw CancellationException("Download cancelled")
                                output.write(buffer, 0, read)
                                bytesReadTotal += read

                                val now = System.currentTimeMillis()
                                if (now - lastEmitTime >= 80L) {
                                    lastEmitTime = now
                                    updateState(
                                        assetId,
                                        current.copy(
                                            downloadedBytes = bytesReadTotal,
                                            totalBytes = totalExpectedBytes,
                                            phase = AssetDownloadPhase.DOWNLOADING,
                                            errorMessage = null
                                        )
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    updateState(
                        assetId,
                        current.copy(
                            downloadedBytes = bytesReadTotal,
                            totalBytes = if (totalExpectedBytes > 0) totalExpectedBytes else bytesReadTotal,
                            phase = AssetDownloadPhase.VERIFYING_SHA256
                        )
                    )

                    val actualSha256 = computeFileSha256(tempFile)
                    val expectedSha = (_assetsState.value[assetId]?.expectedSha256 ?: "").trim().lowercase()

                    if (expectedSha.isNotEmpty() && !expectedSha.equals(actualSha256, ignoreCase = true)) {
                        tempFile.delete()
                        val mismatchState = current.copy(
                            downloadedBytes = bytesReadTotal,
                            totalBytes = bytesReadTotal,
                            computedSha256 = actualSha256,
                            phase = AssetDownloadPhase.HASH_MISMATCH,
                            errorMessage = "SHA-256 verification failed! Expected $expectedSha but computed $actualSha256"
                        )
                        updateState(assetId, mismatchState)
                        notifyCompletionCallbacks(assetId, mismatchState)
                        return@use
                    }

                    if (targetFile.exists()) targetFile.delete()
                    val unpackedFromZip = unpackZipDiskIfNeeded(tempFile, targetFile)
                    if (unpackedFromZip) {
                        tempFile.delete()
                    } else {
                        val renamed = tempFile.renameTo(targetFile)
                        if (!renamed) {
                            tempFile.copyTo(targetFile, overwrite = true)
                            tempFile.delete()
                        }
                    }
                    unpackTarGzForAssetIfNeeded(assetId, targetFile)

                    val verifiedState = current.copy(
                        localFilePath = targetFile.absolutePath,
                        downloadedBytes = targetFile.length(),
                        totalBytes = targetFile.length(),
                        computedSha256 = actualSha256,
                        phase = AssetDownloadPhase.VERIFIED_READY,
                        errorMessage = null
                    )
                    updateState(assetId, verifiedState)
                    notifyCompletionCallbacks(assetId, verifiedState)
                }
            } catch (ce: CancellationException) {
                synchronized(downloadLock) {
                    activeDownloadJobs.remove(assetId)
                    pendingCompletionCallbacks.remove(assetId)
                }
                if (pausedAssetIds.remove(assetId) && tempFile.exists()) {
                    val savedBytes = tempFile.length()
                    val prevTotal = _assetsState.value[assetId]?.totalBytes ?: current.totalBytes
                    updateState(
                        assetId,
                        current.copy(
                            downloadedBytes = savedBytes,
                            totalBytes = prevTotal,
                            phase = AssetDownloadPhase.PAUSED,
                            errorMessage = null
                        )
                    )
                } else {
                    tempFile.delete()
                    updateState(
                        assetId,
                        current.copy(
                            downloadedBytes = 0L,
                            phase = AssetDownloadPhase.NOT_DOWNLOADED,
                            errorMessage = "Download cancelled"
                        )
                    )
                }
            } catch (e: Exception) {
                val errState = current.copy(
                    downloadedBytes = if (tempFile.exists()) tempFile.length() else 0L,
                    phase = AssetDownloadPhase.ERROR,
                    errorMessage = e.message ?: e.javaClass.simpleName
                )
                updateState(assetId, errState)
                notifyCompletionCallbacks(assetId, errState)
            }
        }
        synchronized(downloadLock) {
            activeDownloadJobs[assetId] = job
        }
    }

    fun pauseDownload(assetId: VmAssetId) {
        pausedAssetIds.add(assetId)
        synchronized(downloadLock) {
            activeDownloadJobs.remove(assetId)?.cancel()
            pendingCompletionCallbacks.remove(assetId)
        }
    }

    fun cancelDownload(assetId: VmAssetId) {
        pausedAssetIds.remove(assetId)
        synchronized(downloadLock) {
            activeDownloadJobs.remove(assetId)?.cancel()
            pendingCompletionCallbacks.remove(assetId)
        }
        val partFile = File(assetsDir, "${assetId.fileName}.part")
        if (partFile.exists()) partFile.delete()
        refreshLocalAssetInventory()
    }

    fun deleteDownloadedAsset(assetId: VmAssetId) {
        cancelDownload(assetId)
        val file = File(assetsDir, assetId.fileName)
        if (file.exists()) file.delete()
        val unpackedDir = pvmImageDir(context.filesDir, assetId)
        if (unpackedDir.exists()) unpackedDir.deleteRecursively()
        refreshLocalAssetInventory()
    }

    /**
     * Checks `context.applicationInfo.nativeLibraryDir` for `:engine_arm64` (`libqemu-system-aarch64.so`)
     * and `:engine_x86_64` (`libqemu-system-x86_64.so`) and bridges with Google Play Feature Delivery
     * (`com.google.android.play.core.splitinstall.SplitInstallManagerFactory`) when available.
     */
    fun refreshOnDemandModuleStatuses() {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val arm64Bin = File(nativeDir, "libqemu-system-aarch64.so")
        val x8664Bin = File(nativeDir, "libqemu-system-x86_64.so")

        val installedPlayModules = queryPlaySplitInstallInstalledModules()

        val arm64ValidElf = QemuVirtualizationEngine.isValidElfBinary(arm64Bin)
        val x8664ValidElf = QemuVirtualizationEngine.isValidElfBinary(x8664Bin)

        val arm64Installed = arm64ValidElf || installedPlayModules.contains("engine_arm64")
        val x8664Installed = x8664ValidElf || installedPlayModules.contains("engine_x86_64")

        val arm64Module = OnDemandEngineModuleStatus(
            moduleName = "engine_arm64",
            displayTitle = ":engine_arm64 (QEMU AArch64 + Termux Deps)",
            targetBinaryName = "libqemu-system-aarch64.so",
            nativeBinaryPath = arm64Bin.absolutePath,
            binaryExistsInNativeDir = arm64ValidElf,
            state = if (arm64Installed) {
                OnDemandModuleInstallState.INSTALLED_IN_NATIVE_LIB_DIR
            } else {
                OnDemandModuleInstallState.AVAILABLE_ON_DEMAND
            },
            statusDetail = if (arm64ValidElf) {
                "Verified ELF binary in nativeLibraryDir (W^X SELinux compliant)"
            } else {
                "Not in nativeLibraryDir — request Play Feature Delivery (:engine_arm64) or build via GitHub Actions APK workflow"
            }
        )

        val x8664Module = OnDemandEngineModuleStatus(
            moduleName = "engine_x86_64",
            displayTitle = ":engine_x86_64 (QEMU x86_64 + MTTCG/KVM)",
            targetBinaryName = "libqemu-system-x86_64.so",
            nativeBinaryPath = x8664Bin.absolutePath,
            binaryExistsInNativeDir = x8664ValidElf,
            state = if (x8664Installed) {
                OnDemandModuleInstallState.INSTALLED_IN_NATIVE_LIB_DIR
            } else {
                OnDemandModuleInstallState.AVAILABLE_ON_DEMAND
            },
            statusDetail = if (x8664ValidElf) {
                "Verified ELF binary in nativeLibraryDir (W^X SELinux compliant)"
            } else {
                "Not in nativeLibraryDir — request Play Feature Delivery (:engine_x86_64) or build via GitHub Actions APK workflow"
            }
        )

        _onDemandModules.value = listOf(arm64Module, x8664Module)
    }

    /**
     * Initiates an on-demand dynamic feature module request via Google Play Feature Delivery
     * (`SplitInstallManager.startInstall(SplitInstallRequest)`), falling back gracefully with
     * diagnostic feedback when running outside a Play Store App Bundle install session.
     */
    fun requestOnDemandEngineModule(
        moduleName: String,
        onStatusMessage: (String) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            _onDemandModules.update { list ->
                list.map {
                    if (it.moduleName == moduleName) {
                        it.copy(
                            state = OnDemandModuleInstallState.REQUESTING_SPLIT_INSTALL,
                            statusDetail = "Requesting SplitInstallManager.startInstall(:$moduleName)..."
                        )
                    } else {
                        it
                    }
                }
            }

            try {
                val factoryClass = Class.forName("com.google.android.play.core.splitinstall.SplitInstallManagerFactory")
                val createMethod = factoryClass.getMethod("create", Context::class.java)
                val manager = createMethod.invoke(null, context)

                val reqBuilderClass = Class.forName("com.google.android.play.core.splitinstall.SplitInstallRequest")
                val newBuilderMethod = reqBuilderClass.getMethod("newBuilder")
                val builder = newBuilderMethod.invoke(null)
                val addModuleMethod = builder.javaClass.getMethod("addModule", String::class.java)
                addModuleMethod.invoke(builder, moduleName)
                val buildMethod = builder.javaClass.getMethod("build")
                val request = buildMethod.invoke(builder)

                val startInstallMethod = manager.javaClass.getMethod("startInstall", reqBuilderClass)
                startInstallMethod.invoke(manager, request)

                onStatusMessage("Submitted Play Feature Delivery request for :$moduleName")
            } catch (_: ClassNotFoundException) {
                val msg = "Play Feature Delivery (: $moduleName): Standalone APK install detected. To bundle pre-built Termux ARM64 .so engines directly into nativeLibraryDir, run .github/workflows/build-apk.yml."
                _onDemandModules.update { list ->
                    list.map {
                        if (it.moduleName == moduleName) {
                            it.copy(
                                state = OnDemandModuleInstallState.REQUIRES_PLAY_STORE_OR_CI_APK,
                                statusDetail = msg
                            )
                        } else {
                            it
                        }
                    }
                }
                onStatusMessage(msg)
            } catch (e: Exception) {
                val msg = "SplitInstallManager request for :$moduleName returned: ${e.message ?: e.javaClass.simpleName}"
                _onDemandModules.update { list ->
                    list.map {
                        if (it.moduleName == moduleName) {
                            it.copy(
                                state = OnDemandModuleInstallState.REQUIRES_PLAY_STORE_OR_CI_APK,
                                statusDetail = msg
                            )
                        } else {
                            it
                        }
                    }
                }
                onStatusMessage(msg)
            }
        }
    }

    private fun queryPlaySplitInstallInstalledModules(): Set<String> {
        return try {
            val factoryClass = Class.forName("com.google.android.play.core.splitinstall.SplitInstallManagerFactory")
            val createMethod = factoryClass.getMethod("create", Context::class.java)
            val manager = createMethod.invoke(null, context)
            val getInstalledMethod = manager.javaClass.getMethod("getInstalledModules")
            @Suppress("UNCHECKED_CAST")
            (getInstalledMethod.invoke(manager) as? Set<String>) ?: emptySet()
        } catch (_: Throwable) {
            emptySet()
        }
    }

    private fun unpackZipDiskIfNeeded(tempFile: File, targetFile: File): Boolean {
        if (!tempFile.exists() || tempFile.length() < 16L) return false
        val header = ByteArray(4)
        try {
            FileInputStream(tempFile).use { fis ->
                if (fis.read(header) != 4) return false
            }
        } catch (_: Exception) {
            return false
        }
        // Standard PKZIP magic bytes: 0x50 ('P'), 0x4B ('K'), 0x03, 0x04
        val isZip = header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
        if (!isZip) return false

        val destDir = when {
            targetFile.name.contains("86box-roms", ignoreCase = true) -> File(context.filesDir, "86box/roms").apply { mkdirs() }
            targetFile.name.contains("pcem-roms", ignoreCase = true) -> File(context.filesDir, "pcem/roms").apply { mkdirs() }
            targetFile.name.contains("wine-rootfs", ignoreCase = true) -> File(context.filesDir, "wine_rootfs").apply { mkdirs() }
            else -> null
        }

        if (destDir != null) {
            return try {
                java.util.zip.ZipInputStream(FileInputStream(tempFile)).use { zis ->
                    var entry = zis.nextEntry
                    val buf = ByteArray(64 * 1024)
                    while (entry != null) {
                        val outFile = File(destDir, entry.name)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                var r: Int
                                while (zis.read(buf).also { r = it } != -1) {
                                    fos.write(buf, 0, r)
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                tempFile.copyTo(targetFile, overwrite = true)
                true
            } catch (_: Exception) {
                false
            }
        }

        return try {
            java.util.zip.ZipInputStream(FileInputStream(tempFile)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val lower = entry.name.lowercase()
                    if (!entry.isDirectory && (
                            lower.endsWith(".iso") ||
                                lower.endsWith(".qcow2") ||
                                lower.endsWith(".img") ||
                                lower.endsWith(".vhd") ||
                                lower.endsWith(".vdi") ||
                                lower.endsWith(".vmdk")
                            )
                    ) {
                        FileOutputStream(targetFile).use { fos ->
                            val buf = ByteArray(64 * 1024)
                            var r: Int
                            while (zis.read(buf).also { r = it } != -1) {
                                fos.write(buf, 0, r)
                            }
                        }
                        zis.closeEntry()
                        return true
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun unpackTarGzForAssetIfNeeded(assetId: VmAssetId, archiveFile: File) {
        if (!archiveFile.exists()) return
        val isGz = isGzipFile(archiveFile)
        val isXz = isXzFile(archiveFile)
        if (!isGz && !isXz) return
        val destDir = when (assetId) {
            VmAssetId.WINE_BOX64_MINIMAL_ROOTFS -> File(context.filesDir, "wine_rootfs").apply { mkdirs() }
            VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64 -> File(context.filesDir, "winlator_sysroot_amd64").apply { mkdirs() }
            else -> pvmImageDir(context.filesDir, assetId).apply { mkdirs() }
        }
        if (isXz) {
            unpackTarXzToDirectory(archiveFile, destDir)
        } else {
            unpackTarGzToDirectory(archiveFile, destDir)
        }
        if (assetId == VmAssetId.WINE_BOX64_MINIMAL_ROOTFS) {
            runCatching {
                val profile = DeviceHardwareProfiler.getOrProbeProfile(context)
                UniversalAutoConfigEngine.autoConfigureWineEnvironment(context, profile, WineEnvironmentType.SOFTWARE)
                UniversalAutoConfigEngine.autoConfigureWineEnvironment(context, profile, WineEnvironmentType.GAMING)
            }
        }
    }

    private fun updateState(assetId: VmAssetId, newState: ManagedVmAssetState) {
        _assetsState.update { current ->
            current + (assetId to newState)
        }
    }

    data class TarExtractResult(
        val extractedFileCount: Int,
        val primaryDiskImage: File? = null,
        val kernelFile: File? = null,
        val initrdFile: File? = null,
        val bootloaderFile: File? = null,
        val vmConfigJson: File? = null
    )

    data class ProtectedVmTarget(
        val primaryPath: String,
        val displayName: String,
        val format: String,
        val sizeBytes: Long,
        val kernelPath: String? = null,
        val initrdPath: String? = null,
        val bootloaderPath: String? = null,
        val isRootfsDirectory: Boolean = false
    )

    companion object {
        fun computeFileSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(16 * 1024)
                var r: Int
                while (fis.read(buf).also { r = it } != -1) {
                    digest.update(buf, 0, r)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun pvmSlugForAsset(assetId: VmAssetId): String = when (assetId) {
            VmAssetId.AVF_FERROCHROME_DEBIAN_PVM -> "ferrochrome_debian_arm64"
            VmAssetId.AVF_MICRODROID_ALPINE_PVM -> "alpine_pvm_arm64"
            VmAssetId.AVF_MICRODROID_UBUNTU_PVM -> "ubuntu_pvm_arm64"
            VmAssetId.AVF_DEBIAN_12_RAW_PVM -> "debian12_raw_arm64"
            else -> assetId.name.lowercase()
        }

        fun pvmImageDir(filesDir: File, assetId: VmAssetId): File =
            File(File(filesDir, "pvm_images"), pvmSlugForAsset(assetId))

        fun isGzipFile(file: File): Boolean {
            if (!file.exists() || file.length() < 4L) return false
            return runCatching {
                FileInputStream(file).use { fis ->
                    val b0 = fis.read()
                    val b1 = fis.read()
                    b0 == 0x1F && b1 == 0x8B
                }
            }.getOrDefault(false)
        }

        fun isXzFile(file: File): Boolean {
            if (!file.exists() || file.length() < 6L) return false
            return runCatching {
                FileInputStream(file).use { fis ->
                    val magic = ByteArray(6)
                    val read = fis.read(magic)
                    read == 6 &&
                        magic[0] == 0xFD.toByte() &&
                        magic[1] == 0x37.toByte() &&
                        magic[2] == 0x7A.toByte() &&
                        magic[3] == 0x58.toByte() &&
                        magic[4] == 0x5A.toByte() &&
                        magic[5] == 0x00.toByte()
                }
            }.getOrDefault(false)
        }

        /**
         * Pure-Kotlin POSIX ustar / GNU LongName / PAX `.tar.gz` extractor with strict
         * path-traversal protection (`canonicalPath` must remain inside `destDir`).
         */
        fun unpackTarGzToDirectory(archiveFile: File, destDir: File): TarExtractResult {
            if (!archiveFile.exists() || !isGzipFile(archiveFile)) {
                return TarExtractResult(extractedFileCount = 0)
            }
            return GZIPInputStream(FileInputStream(archiveFile).buffered(64 * 1024)).use { tarIn ->
                unpackTarStreamToDirectory(tarIn, destDir)
            }
        }

        /**
         * Pure-Kotlin POSIX ustar / GNU LongName / PAX `.tar.xz` extractor (via `org.tukaani.xz.XZInputStream`)
         * used for Kron4ek Wine 9.0 builds and XZ-compressed Linux rootfs archives.
         */
        fun unpackTarXzToDirectory(archiveFile: File, destDir: File): TarExtractResult {
            if (!archiveFile.exists() || !isXzFile(archiveFile)) {
                return TarExtractResult(extractedFileCount = 0)
            }
            return XZInputStream(FileInputStream(archiveFile).buffered(64 * 1024)).use { tarIn ->
                unpackTarStreamToDirectory(tarIn, destDir)
            }
        }

        internal fun unpackTarStreamToDirectory(tarIn: java.io.InputStream, destDir: File): TarExtractResult {
            destDir.mkdirs()
            val canonicalDestDir = destDir.canonicalFile
            val baseCanonical = canonicalDestDir.path
            var extractedCount = 0
            val extractedFiles = mutableListOf<File>()

            runCatching {
                val header = ByteArray(512)
                val copyBuf = ByteArray(64 * 1024)
                var pendingLongName: String? = null
                var pendingLongLink: String? = null
                val basePath = canonicalDestDir.toPath().normalize().toAbsolutePath()

                while (readExactTarBytes(tarIn, header, 512)) {
                    if (header.all { it == 0.toByte() }) break

                    val rawHeaderName = readTarString(header, 0, 100)
                    val prefix = readTarString(header, 345, 155)
                    val defaultName = if (prefix.isNotBlank()) "$prefix/$rawHeaderName" else rawHeaderName
                    val entryName = (pendingLongName ?: defaultName).trim()
                    val headerLinkTarget = (pendingLongLink ?: readTarString(header, 157, 100)).trim()
                    pendingLongName = null
                    pendingLongLink = null

                    val entrySize = parseTarSize(header)
                    val typeFlag = header[156].toInt().toChar()

                    when (typeFlag) {
                        'L' -> {
                            val nameBytes = readExactAllocatedBytes(tarIn, entrySize)
                            pendingLongName = String(nameBytes, Charsets.UTF_8).trimEnd('\u0000', '\n', '\r')
                            skipTarPadding(tarIn, entrySize)
                        }
                        'K' -> {
                            val linkBytes = readExactAllocatedBytes(tarIn, entrySize)
                            pendingLongLink = String(linkBytes, Charsets.UTF_8).trimEnd('\u0000', '\n', '\r')
                            skipTarPadding(tarIn, entrySize)
                        }
                        'x', 'g' -> {
                            val paxBytes = readExactAllocatedBytes(tarIn, entrySize)
                            val paxText = String(paxBytes, Charsets.UTF_8)
                            if (typeFlag == 'x') {
                                extractPaxPathAttribute(paxText)?.let { pendingLongName = it }
                                extractPaxLinkpathAttribute(paxText)?.let { pendingLongLink = it }
                            }
                            skipTarPadding(tarIn, entrySize)
                        }
                        '5' -> {
                            val outDir = resolveSafeTarDestination(canonicalDestDir, baseCanonical, entryName)
                            outDir?.mkdirs()
                            skipFully(tarIn, entrySize)
                            skipTarPadding(tarIn, entrySize)
                        }
                        '1' -> {
                            val outLink = resolveSafeTarDestination(canonicalDestDir, baseCanonical, entryName)
                            val srcTarget = resolveSafeTarDestination(canonicalDestDir, baseCanonical, headerLinkTarget)
                            if (outLink != null && srcTarget != null && srcTarget.exists()) {
                                runCatching {
                                    outLink.parentFile?.mkdirs()
                                    if (outLink.exists() || java.nio.file.Files.isSymbolicLink(outLink.toPath())) {
                                        java.nio.file.Files.deleteIfExists(outLink.toPath())
                                    }
                                    srcTarget.copyTo(outLink, overwrite = true)
                                    if (srcTarget.canExecute()) outLink.setExecutable(true, false)
                                }
                            }
                            skipFully(tarIn, entrySize)
                            skipTarPadding(tarIn, entrySize)
                        }
                        '2' -> {
                            val outLink = resolveSafeTarDestination(canonicalDestDir, baseCanonical, entryName)
                            if (outLink != null && headerLinkTarget.isNotBlank()) {
                                runCatching {
                                    outLink.parentFile?.mkdirs()
                                    val parentPath = outLink.parentFile!!.toPath().toAbsolutePath().normalize()
                                    val targetAbsPath = if (headerLinkTarget.startsWith("/")) {
                                        basePath.resolve(headerLinkTarget.trimStart('/')).normalize()
                                    } else {
                                        parentPath.resolve(headerLinkTarget).normalize()
                                    }
                                    if (targetAbsPath.startsWith(basePath)) {
                                        val safeRelativeTarget = parentPath.relativize(targetAbsPath)
                                        java.nio.file.Files.deleteIfExists(outLink.toPath())
                                        runCatching {
                                            java.nio.file.Files.createSymbolicLink(outLink.toPath(), safeRelativeTarget)
                                        }.onFailure {
                                            runCatching {
                                                android.system.Os.symlink(safeRelativeTarget.toString(), outLink.absolutePath)
                                            }
                                        }
                                    }
                                }
                            }
                            skipFully(tarIn, entrySize)
                            skipTarPadding(tarIn, entrySize)
                        }
                        '0', '\u0000' -> {
                            val outFile = resolveSafeTarDestination(canonicalDestDir, baseCanonical, entryName)
                            if (outFile == null || entryName.isBlank()) {
                                skipFully(tarIn, entrySize)
                                skipTarPadding(tarIn, entrySize)
                            } else {
                                outFile.parentFile?.mkdirs()
                                if (java.nio.file.Files.isSymbolicLink(outFile.toPath())) {
                                    java.nio.file.Files.deleteIfExists(outFile.toPath())
                                }
                                FileOutputStream(outFile).use { fos ->
                                    var remaining = entrySize
                                    while (remaining > 0L) {
                                        val chunk = minOf(remaining, copyBuf.size.toLong()).toInt()
                                        val read = tarIn.read(copyBuf, 0, chunk)
                                        if (read <= 0) break
                                        fos.write(copyBuf, 0, read)
                                        remaining -= read
                                    }
                                }
                                if (entryName.contains("/bin/") ||
                                    entryName.startsWith("bin/") ||
                                    entryName.contains("ld-linux") ||
                                    entryName.endsWith(".so") ||
                                    entryName.contains(".so.")
                                ) {
                                    runCatching { outFile.setExecutable(true, false) }
                                }
                                skipTarPadding(tarIn, entrySize)
                                extractedCount++
                                extractedFiles.add(outFile)
                            }
                        }
                        else -> {
                            skipFully(tarIn, entrySize)
                            skipTarPadding(tarIn, entrySize)
                        }
                    }
                }
            }

            val detected = inspectExtractedPvmDirectory(destDir, extractedFiles)
            return detected.copy(extractedFileCount = extractedCount)
        }

        fun inspectExtractedPvmDirectory(
            destDir: File,
            knownFiles: List<File>? = null
        ): TarExtractResult {
            val allFiles = knownFiles ?: if (destDir.exists()) {
                destDir.walkTopDown().filter { it.isFile }.toList()
            } else {
                emptyList()
            }
            val diskCandidates = allFiles.filter { f ->
                val low = f.name.lowercase()
                low.endsWith(".raw") ||
                    low.endsWith(".img") ||
                    low.endsWith(".qcow2") ||
                    low == "root_part" ||
                    low == "rootfs.img"
            }
            val primaryDisk = diskCandidates.maxByOrNull { it.length() }
            val kernelFile = allFiles.firstOrNull { f ->
                val low = f.name.lowercase()
                low == "kernel" || low == "vmlinuz" || low.startsWith("vmlinux") || low.startsWith("image") && !low.endsWith(".tar.gz")
            }
            val initrdFile = allFiles.firstOrNull { f ->
                val low = f.name.lowercase()
                low.contains("initrd") || low.contains("initramfs")
            }
            val bootloaderFile = allFiles.firstOrNull { f ->
                val low = f.name.lowercase()
                low.endsWith(".fd") || low == "u-boot.bin" || low == "uboot.bin" || low == "efi_part"
            }
            val vmCfg = allFiles.firstOrNull { it.name.equals("vm_config.json", ignoreCase = true) }

            return TarExtractResult(
                extractedFileCount = allFiles.size,
                primaryDiskImage = primaryDisk,
                kernelFile = kernelFile,
                initrdFile = initrdFile,
                bootloaderFile = bootloaderFile,
                vmConfigJson = vmCfg
            )
        }

        fun resolveProtectedVmPrimaryTarget(
            filesDir: File,
            assetId: VmAssetId,
            downloadedFile: File
        ): ProtectedVmTarget {
            val destDir = pvmImageDir(filesDir, assetId)
            val isGzip = isGzipFile(downloadedFile)
            if (isGzip) {
                val existingList = if (destDir.exists()) destDir.walkTopDown().filter { it.isFile }.toList() else emptyList()
                val extractRes = if (existingList.isEmpty()) {
                    unpackTarGzToDirectory(downloadedFile, destDir)
                } else {
                    inspectExtractedPvmDirectory(destDir, existingList)
                }
                val disk = extractRes.primaryDiskImage
                if (disk != null && disk.exists() && disk.length() > 0L) {
                    val fmt = when {
                        disk.name.endsWith(".qcow2", ignoreCase = true) -> "QCOW2"
                        disk.name.endsWith(".img", ignoreCase = true) -> "IMG"
                        else -> "RAW"
                    }
                    return ProtectedVmTarget(
                        primaryPath = disk.absolutePath,
                        displayName = disk.name,
                        format = fmt,
                        sizeBytes = disk.length(),
                        kernelPath = extractRes.kernelFile?.absolutePath,
                        initrdPath = extractRes.initrdFile?.absolutePath,
                        bootloaderPath = extractRes.bootloaderFile?.absolutePath,
                        isRootfsDirectory = false
                    )
                }
                if (destDir.exists() && (destDir.listFiles()?.isNotEmpty() == true)) {
                    val totalSize = destDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    return ProtectedVmTarget(
                        primaryPath = destDir.absolutePath,
                        displayName = "${destDir.name}/ (RootFS)",
                        format = "ROOTFS",
                        sizeBytes = totalSize.coerceAtLeast(downloadedFile.length()),
                        kernelPath = extractRes.kernelFile?.absolutePath,
                        initrdPath = extractRes.initrdFile?.absolutePath,
                        bootloaderPath = extractRes.bootloaderFile?.absolutePath,
                        isRootfsDirectory = true
                    )
                }
            }

            val fmt = when {
                downloadedFile.extension.equals("iso", ignoreCase = true) -> "ISO"
                downloadedFile.extension.equals("img", ignoreCase = true) -> "IMG"
                downloadedFile.extension.equals("raw", ignoreCase = true) -> "RAW"
                downloadedFile.extension.equals("qcow2", ignoreCase = true) -> "QCOW2"
                else -> "RAW"
            }
            return ProtectedVmTarget(
                primaryPath = downloadedFile.absolutePath,
                displayName = downloadedFile.name,
                format = fmt,
                sizeBytes = downloadedFile.length(),
                isRootfsDirectory = downloadedFile.isDirectory
            )
        }

        private fun resolveSafeTarDestination(destDir: File, baseCanonical: String, rawEntryName: String): File? {
            val normalized = rawEntryName.trim().replace('\\', '/')
            val segments = normalized.split('/').filter { it.isNotEmpty() && it != "." }
            if (segments.isEmpty() || segments.any { it == ".." }) return null
            val candidate = File(destDir, segments.joinToString(File.separator))
            val canonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
            return if (canonical == baseCanonical || canonical.startsWith(baseCanonical + File.separator)) {
                candidate
            } else {
                null
            }
        }

        private fun readExactTarBytes(input: java.io.InputStream, buf: ByteArray, len: Int): Boolean {
            var offset = 0
            while (offset < len) {
                val read = input.read(buf, offset, len - offset)
                if (read < 0) return false
                offset += read
            }
            return true
        }

        private fun readExactAllocatedBytes(input: java.io.InputStream, size: Long): ByteArray {
            val safeSize = size.coerceIn(0L, 1024L * 1024L).toInt()
            val out = ByteArray(safeSize)
            readExactTarBytes(input, out, safeSize)
            if (size > safeSize) {
                skipFully(input, size - safeSize)
            }
            return out
        }

        private fun skipFully(input: java.io.InputStream, count: Long) {
            var remaining = count
            val discard = ByteArray(16 * 1024)
            while (remaining > 0L) {
                val read = input.read(discard, 0, minOf(remaining, discard.size.toLong()).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }

        private fun skipTarPadding(input: java.io.InputStream, size: Long) {
            val rem = (size % 512L).toInt()
            if (rem != 0) {
                skipFully(input, (512 - rem).toLong())
            }
        }

        private fun readTarString(header: ByteArray, offset: Int, length: Int): String {
            var end = offset
            val limit = (offset + length).coerceAtMost(header.size)
            while (end < limit && header[end] != 0.toByte()) end++
            return String(header, offset, end - offset, Charsets.UTF_8).trim()
        }

        private fun parseTarSize(header: ByteArray): Long {
            val first = header[124].toInt() and 0xFF
            if ((first and 0x80) != 0) {
                var size = (first and 0x7F).toLong()
                for (i in 125 until 136) {
                    size = (size shl 8) or (header[i].toInt() and 0xFF).toLong()
                }
                return size.coerceAtLeast(0L)
            }
            val oct = readTarString(header, 124, 12).trim()
            if (oct.isEmpty()) return 0L
            return oct.toLongOrNull(8) ?: 0L
        }

        private fun extractPaxPathAttribute(paxText: String): String? {
            paxText.lineSequence().forEach { line ->
                val idx = line.indexOf(" path=")
                if (idx >= 0) {
                    return line.substring(idx + 6).trim().takeIf { it.isNotEmpty() }
                }
            }
            return null
        }

        private fun extractPaxLinkpathAttribute(paxText: String): String? {
            paxText.lineSequence().forEach { line ->
                val idx = line.indexOf(" linkpath=")
                if (idx >= 0) {
                    return line.substring(idx + 10).trim().takeIf { it.isNotEmpty() }
                }
            }
            return null
        }
    }
}
