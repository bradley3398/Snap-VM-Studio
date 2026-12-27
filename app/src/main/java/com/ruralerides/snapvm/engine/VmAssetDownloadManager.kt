package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.StatFs
import android.system.Os
import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

enum class VmAssetCategory(val displayTitle: String) {
    WINDOWS_PREMADE("Windows & ReactOS"),
    READY_TO_BOOT_QCOW2("Ready-to-Boot Cloud Disks"),
    PROTECTED_AVF_PVM("Protected AVF / Microdroid pVMs"),
    GUI_FAST("Fast Live GUI Desktops"),
    ARM64_FULL_GUI("ARM64 Native Desktops"),
    X86_FULL_GUI("x86_64 PC Desktops"),
    SERVER_SECURITY_CLI("Security, Recovery & CLI"),
    FIRMWARE_DRIVERS("Firmware, Drivers & Runtimes")
}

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
    // ── Windows & ReactOS ────────────────────────────────────────────────────────────────────────
    REACTOS_WIN_LIVE_GUI_ISO(
        fileName = "ReactOS-0.4.14-Live.iso",
        title = "ReactOS 0.4.14 Live GUI (Windows-Compatible)",
        subtitle = "Open-source Windows NT binary-compatible live desktop ISO",
        defaultUrl = "https://github.com/reactos/reactos/releases/download/0.4.15-release/ReactOS-0.4.15-release-1-gdbb43bbaeb2-x86-live.zip",
        fallbackUrl = "https://iso.reactos.org/livecd/reactos-livecd-0.4.10-dev-124-g2dfe5e3-x86-gcc-lin-dbg.7z",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~110 MB",
        desktopEnvironment = "Win32 Explorer"
    ),
    WIN11_ENTERPRISE_EVAL_X64_ISO(
        fileName = "Win11_Enterprise_Eval_x64.iso",
        title = "Windows 11 Enterprise 26H2 Evaluation (x64)",
        subtitle = "Official Microsoft 90-day 26H2 evaluation ISO (install with VirtIO-Win drivers; import Arm64/IoT LTSC ISOs from microsoft.com/evalcenter)",
        defaultUrl = "https://go.microsoft.com/fwlink/?LinkId=2382600&clcid=0x409&culture=en-us&country=us",
        fallbackUrl = "https://go.microsoft.com/fwlink/?linkid=2289029&clcid=0x409&culture=en-us&country=us",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~6.2 GB",
        desktopEnvironment = "Windows 11 Shell"
    ),
    WIN11_LTSC_2024_EVAL_X64_ISO(
        fileName = "Win11_LTSC_2024_Eval_x64.iso",
        title = "Windows 11 Enterprise LTSC 2024 Eval (x64)",
        subtitle = "Official Microsoft 90-day LTSC 2024 (24H2) lightweight evaluation ISO — ideal for low-overhead VMs",
        defaultUrl = "https://go.microsoft.com/fwlink/?linkid=2289029&clcid=0x409&culture=en-us&country=us",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~4.8 GB",
        desktopEnvironment = "Windows 11 LTSC"
    ),
    WIN10_ENTERPRISE_LTSC_EVAL_X64_ISO(
        fileName = "Win10_LTSC_Eval_x64.iso",
        title = "Windows 10 Enterprise LTSC Evaluation (x64)",
        subtitle = "Lightweight Microsoft LTSC evaluation ISO for low-overhead VM execution",
        defaultUrl = "https://software-static.download.prss.microsoft.com/pr/download/19044.1288.211006-0501.21h2_release_svc_refresh_CLIENT_LTSC_EVAL_x64FRE_en-us.iso",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~4.6 GB",
        desktopEnvironment = "Windows 10 LTSC"
    ),
    WIN_SERVER_2022_EVAL_X64_ISO(
        fileName = "WinServer2022_Eval_x64.iso",
        title = "Windows Server 2022 Evaluation (x64)",
        subtitle = "Official Microsoft Server 2022 Desktop Experience evaluation ISO",
        defaultUrl = "https://software-static.download.prss.microsoft.com/sg/download/888969d5-f34g-4e03-ac9d-1f9786c66749/SERVER_EVAL_x64FRE_en-us.iso",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~5.1 GB",
        desktopEnvironment = "Windows Server"
    ),
    WINDOWS_PE_HIRE_RESCUE_X64_ISO(
        fileName = "HBCD_PE_x64.iso",
        title = "Hiren's BootCD PE x64 (Windows 11 PE)",
        subtitle = "Live Windows PE rescue desktop environment with pre-installed utilities",
        defaultUrl = "https://www.hirensbootcd.org/files/HBCD_PE_x64.iso",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.1 GB",
        desktopEnvironment = "Windows PE"
    ),
    REACTOS_WIN_INSTALLER_ISO(
        fileName = "ReactOS-0.4.14-BootCD.iso",
        title = "ReactOS 0.4.14 BootCD Installer",
        subtitle = "Installable open-source Windows NT environment to virtual disk",
        defaultUrl = "https://github.com/reactos/reactos/releases/download/0.4.15-release/ReactOS-0.4.15-release-1-gdbb43bbaeb2-x86-iso.zip",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~120 MB",
        desktopEnvironment = "Win32 Explorer"
    ),
    FREEDOS_13_LIVE_CD_ISO(
        fileName = "FD13LIVE.iso",
        title = "FreeDOS 1.3 LiveCD",
        subtitle = "Classic DOS live CD for retro PC software and BIOS tooling",
        defaultUrl = "https://www.ibiblio.org/pub/micro/pc-stuff/freedos/files/distributions/1.3/official/FD13-LiveCD.zip",
        category = VmAssetCategory.WINDOWS_PREMADE,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~400 MB",
        desktopEnvironment = "FreeDOS CLI"
    ),

    // ── Fast Live GUI Desktops ───────────────────────────────────────────────────────────────────
    TINYCORE_PURE64_GUI_ISO(
        fileName = "TinyCorePure64-current.iso",
        title = "TinyCore Pure64 GUI",
        subtitle = "Ultra-lightweight 64-bit Linux desktop (~35 MB) that boots in seconds",
        defaultUrl = "https://distro.ibiblio.org/tinycorelinux/15.x/x86_64/release/TinyCorePure64-current.iso",
        fallbackUrl = "https://distro.ibiblio.org/tinycorelinux/16.x/x86_64/release/TinyCorePure64-current.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~35 MB",
        desktopEnvironment = "FLWM GUI"
    ),
    KOLIBRIOS_INSTANT_GUI_ISO(
        fileName = "kolibri.iso",
        title = "KolibriOS Instant GUI",
        subtitle = "Assembly-written graphical OS (~15 MB) with instant boot",
        defaultUrl = "https://builds.kolibrios.org/en_US/latest-iso.7z",
        fallbackUrl = "https://builds.kolibrios.org/en_US/latest-img.7z",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~15 MB",
        desktopEnvironment = "Kolibri GUI"
    ),
    SLAX_DEBIAN_FAST_GUI_ISO(
        fileName = "slax-64bit-debian.iso",
        title = "Slax Debian 64-bit Fast GUI",
        subtitle = "Compact Debian-based live Fluxbox desktop ISO",
        defaultUrl = "https://ftp.sh.cvut.cz/slax/Slax-12.x/slax-64bit-debian-12.2.0.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~310 MB",
        desktopEnvironment = "Fluxbox GUI"
    ),
    PUPPY_LINUX_BOOKWORM_GUI_ISO(
        fileName = "BookwormPup64.iso",
        title = "BookwormPup64 (Puppy Linux)",
        subtitle = "Fast RAM-resident Debian Bookworm graphical desktop",
        defaultUrl = "https://distro.ibiblio.org/puppylinux/puppy-bookwormpup/BookwormPup64/10.0.8/BookwormPup64_10.0.8.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~610 MB",
        desktopEnvironment = "JWM / ROX"
    ),
    HAIKU_R1B5_X64_GUI_ISO(
        fileName = "haiku-r1beta5-x86_64-anyboot.iso",
        title = "Haiku R1/beta5 (x86_64)",
        subtitle = "BeOS-inspired responsive desktop operating system",
        defaultUrl = "https://s3.wasabisys.com/haiku-release/r1beta5/haiku-r1beta5-x86_64-anyboot.iso",
        category = VmAssetCategory.GUI_FAST,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~1.4 GB",
        desktopEnvironment = "Haiku Tracker"
    ),

    // ── ARM64 Native Desktops ────────────────────────────────────────────────────────────────────
    FEDORA_LXQT_ARM64_ISO(
        fileName = "Fedora-LXQt-Live-aarch64.iso",
        title = "Fedora LXQt Live (ARM64)",
        subtitle = "Native ARM64 Fedora desktop with lightweight LXQt UI (auto-resolves latest release)",
        defaultUrl = "https://download.fedoraproject.org/pub/fedora/linux/releases/45/Spins/aarch64/iso/Fedora-LXQt-Live-45-1.4.aarch64.iso",
        fallbackUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/Spins/aarch64/iso/Fedora-LXQt-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~1.9 GB",
        desktopEnvironment = "LXQt"
    ),
    FEDORA_XFCE_ARM64_ISO(
        fileName = "Fedora-Xfce-Live-aarch64.iso",
        title = "Fedora XFCE Live (ARM64)",
        subtitle = "Native ARM64 Fedora desktop with XFCE (auto-resolves latest release)",
        defaultUrl = "https://download.fedoraproject.org/pub/fedora/linux/releases/45/Spins/aarch64/iso/Fedora-Xfce-Live-45-1.4.aarch64.iso",
        fallbackUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/Spins/aarch64/iso/Fedora-Xfce-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.0 GB",
        desktopEnvironment = "XFCE"
    ),
    FEDORA_KDE_PLASMA_ARM64_ISO(
        fileName = "Fedora-KDE-Live-aarch64.iso",
        title = "Fedora KDE Plasma Live (ARM64)",
        subtitle = "Full KDE Plasma desktop running natively on ARM64 (auto-resolves latest release)",
        defaultUrl = "https://download.fedoraproject.org/pub/fedora/linux/releases/45/KDE/aarch64/iso/Fedora-KDE-Desktop-Live-45-1.4.aarch64.iso",
        fallbackUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/KDE/aarch64/iso/Fedora-KDE-Desktop-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.5 GB",
        desktopEnvironment = "KDE Plasma"
    ),
    FEDORA_WORKSTATION_ARM64_ISO(
        fileName = "Fedora-Workstation-Live-aarch64.iso",
        title = "Fedora Workstation GNOME (ARM64)",
        subtitle = "Flagship native ARM64 GNOME desktop live ISO (auto-resolves latest release)",
        defaultUrl = "https://download.fedoraproject.org/pub/fedora/linux/releases/45/Workstation/aarch64/iso/Fedora-Workstation-Live-45-1.4.aarch64.iso",
        fallbackUrl = "https://dl.fedoraproject.org/pub/fedora/linux/releases/43/Workstation/aarch64/iso/Fedora-Workstation-Live-43-1.6.aarch64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.3 GB",
        desktopEnvironment = "GNOME"
    ),
    UBUNTU_DESKTOP_ARM64_ISO(
        fileName = "ubuntu-24.04-desktop-arm64.iso",
        title = "Ubuntu 24.04 LTS Desktop (ARM64)",
        subtitle = "Official Ubuntu ARM64 graphical desktop installer ISO (auto-resolves latest point release)",
        defaultUrl = "https://cdimage.ubuntu.com/releases/noble/release/ubuntu-24.04.5-desktop-arm64.iso",
        fallbackUrl = "https://cdimage.ubuntu.com/releases/noble/release/ubuntu-24.04.3-desktop-arm64.iso",
        category = VmAssetCategory.ARM64_FULL_GUI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.1 GB",
        desktopEnvironment = "GNOME"
    ),

    // ── x86_64 PC Desktops ───────────────────────────────────────────────────────────────────────
    LINUX_MINT_CINNAMON_X64_ISO(
        fileName = "linuxmint-22.3-cinnamon-64bit.iso",
        title = "Linux Mint 22.3 Cinnamon (x64)",
        subtitle = "Windows-familiar desktop environment for x86_64 VMs",
        defaultUrl = "https://mirrors.edge.kernel.org/linuxmint/stable/22.3/linuxmint-22.3-cinnamon-64bit.iso",
        fallbackUrl = "https://mirrors.edge.kernel.org/linuxmint/stable/22.2/linuxmint-22.2-cinnamon-64bit.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.9 GB",
        desktopEnvironment = "Cinnamon"
    ),
    ZORIN_OS_CORE_X64_ISO(
        fileName = "Zorin-OS-17.3-Core-64-bit.iso",
        title = "Zorin OS 17 Core (x64)",
        subtitle = "Polished Windows-style Linux desktop distribution",
        defaultUrl = "https://mirrors.edge.kernel.org/zorinos-isos/17/Zorin-OS-17.3-Core-64-bit.iso",
        fallbackUrl = "https://mirrors.edge.kernel.org/zorinos-isos/17/Zorin-OS-17.2-Core-64-bit.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.4 GB",
        desktopEnvironment = "Zorin Desktop"
    ),
    DEBIAN_LIVE_LXQT_X64_ISO(
        fileName = "debian-live-amd64-lxqt.iso",
        title = "Debian Live LXQt (x64)",
        subtitle = "Fast official Debian live desktop with LXQt (auto-resolves current-live ISO)",
        defaultUrl = "https://cdimage.debian.org/debian-cd/current-live/amd64/iso-hybrid/debian-live-13.8.0-amd64-lxqt.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.8 GB",
        desktopEnvironment = "LXQt"
    ),
    DEBIAN_LIVE_XFCE_X64_ISO(
        fileName = "debian-live-amd64-xfce.iso",
        title = "Debian Live XFCE (x64)",
        subtitle = "Stable official Debian live XFCE desktop (auto-resolves current-live ISO)",
        defaultUrl = "https://cdimage.debian.org/debian-cd/current-live/amd64/iso-hybrid/debian-live-13.8.0-amd64-xfce.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.9 GB",
        desktopEnvironment = "XFCE"
    ),
    UBUNTU_DESKTOP_X64_ISO(
        fileName = "ubuntu-24.04-desktop-amd64.iso",
        title = "Ubuntu 24.04 LTS Desktop (x64)",
        subtitle = "Official 64-bit PC Ubuntu GNOME desktop ISO (auto-resolves latest point release)",
        defaultUrl = "https://releases.ubuntu.com/24.04/ubuntu-24.04.5.1-desktop-amd64.iso",
        fallbackUrl = "https://releases.ubuntu.com/24.04/ubuntu-24.04.4-desktop-amd64.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~5.8 GB",
        desktopEnvironment = "GNOME"
    ),
    LINUX_MINT_XFCE_X64_ISO(
        fileName = "linuxmint-22.3-xfce-64bit.iso",
        title = "Linux Mint 22.3 XFCE (x64)",
        subtitle = "Lightweight Linux Mint desktop for snappy TCG emulation",
        defaultUrl = "https://mirrors.edge.kernel.org/linuxmint/stable/22.3/linuxmint-22.3-xfce-64bit.iso",
        fallbackUrl = "https://mirrors.edge.kernel.org/linuxmint/stable/22.2/linuxmint-22.2-xfce-64bit.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~2.8 GB",
        desktopEnvironment = "XFCE"
    ),
    XUBUNTU_2404_X64_ISO(
        fileName = "xubuntu-24.04-desktop-amd64.iso",
        title = "Xubuntu 24.04 LTS (x64)",
        subtitle = "Ubuntu 24.04 with lightweight XFCE desktop (auto-resolves latest point release)",
        defaultUrl = "https://cdimage.ubuntu.com/xubuntu/releases/24.04/release/xubuntu-24.04.5-desktop-amd64.iso",
        fallbackUrl = "https://cdimage.ubuntu.com/xubuntu/releases/24.04/release/xubuntu-24.04.4-desktop-amd64.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.9 GB",
        desktopEnvironment = "XFCE"
    ),
    LUBUNTU_2404_X64_ISO(
        fileName = "lubuntu-24.04-desktop-amd64.iso",
        title = "Lubuntu 24.04 LTS (x64)",
        subtitle = "Ubuntu 24.04 with ultra-light LXQt desktop (auto-resolves latest point release)",
        defaultUrl = "https://cdimage.ubuntu.com/lubuntu/releases/24.04/release/lubuntu-24.04.5-desktop-amd64.iso",
        fallbackUrl = "https://cdimage.ubuntu.com/lubuntu/releases/24.04/release/lubuntu-24.04.4-desktop-amd64.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.1 GB",
        desktopEnvironment = "LXQt"
    ),
    FREEBSD_14_X64_ISO(
        fileName = "FreeBSD-RELEASE-amd64-disc1.iso",
        title = "FreeBSD RELEASE (x64)",
        subtitle = "Unix workstation & server OS for x86_64 VMs (auto-resolves latest RELEASE ISO)",
        defaultUrl = "https://download.freebsd.org/releases/amd64/amd64/ISO-IMAGES/15.2/FreeBSD-15.2-RELEASE-amd64-disc1.iso",
        fallbackUrl = "https://download.freebsd.org/releases/amd64/amd64/ISO-IMAGES/14.5/FreeBSD-14.5-RELEASE-amd64-disc1.iso",
        category = VmAssetCategory.X86_FULL_GUI,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~1.1 GB",
        desktopEnvironment = "FreeBSD CLI"
    ),

    // ── Ready-to-Boot Cloud Disks (QCOW2 / IMG) ──────────────────────────────────────────────────
    DEBIAN_NOCLOUD_ARM64_QCOW2(
        fileName = "debian-12-nocloud-arm64.qcow2",
        title = "Debian 12 NoCloud (ARM64 QCOW2)",
        subtitle = "Instant-boot pre-installed ARM64 Debian 12 disk image (root passwordless)",
        defaultUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-arm64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~350 MB",
        desktopEnvironment = "Serial Console"
    ),
    DEBIAN_NOCLOUD_X64_QCOW2(
        fileName = "debian-12-nocloud-amd64.qcow2",
        title = "Debian 12 NoCloud (x64 QCOW2)",
        subtitle = "Instant-boot pre-installed x86_64 Debian 12 disk image",
        defaultUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-amd64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~360 MB",
        desktopEnvironment = "Serial Console"
    ),
    FEDORA_CLOUD_BASE_ARM64_QCOW2(
        fileName = "Fedora-Cloud-Base-Generic.aarch64.qcow2",
        title = "Fedora Cloud Base (ARM64 QCOW2)",
        subtitle = "Ready-to-boot Fedora ARM64 QCOW2 disk image (auto-resolves latest release)",
        defaultUrl = "https://download.fedoraproject.org/pub/fedora/linux/releases/45/Cloud/aarch64/images/Fedora-Cloud-Base-Generic-45-1.4.aarch64.qcow2",
        fallbackUrl = "https://archives.fedoraproject.org/pub/archive/fedora/linux/releases/41/Cloud/aarch64/images/Fedora-Cloud-Base-Generic-41-1.4.aarch64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~420 MB",
        desktopEnvironment = "Serial Console"
    ),
    UBUNTU_CLOUD_ARM64_IMG(
        fileName = "noble-server-cloudimg-arm64.img",
        title = "Ubuntu 24.04 Cloud Image (ARM64)",
        subtitle = "Pre-installed Ubuntu 24.04 LTS ARM64 QCOW2 cloud disk",
        defaultUrl = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-arm64.img",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~590 MB",
        desktopEnvironment = "Serial Console"
    ),
    UBUNTU_CLOUD_X64_IMG(
        fileName = "noble-server-cloudimg-amd64.img",
        title = "Ubuntu 24.04 Cloud Image (x64)",
        subtitle = "Pre-installed Ubuntu 24.04 LTS x86_64 QCOW2 cloud disk",
        defaultUrl = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-amd64.img",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~600 MB",
        desktopEnvironment = "Serial Console"
    ),
    ALPINE_NOCLOUD_ARM64_QCOW2(
        fileName = "nocloud_alpine-aarch64-uefi-tiny.qcow2",
        title = "Alpine Linux UEFI (ARM64 QCOW2)",
        subtitle = "Ultra-compact instant-boot ARM64 UEFI QCOW2 image (~65 MB, auto-resolves latest)",
        defaultUrl = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/cloud/alpine-3.25.0-aarch64-cloudinit-r0.qcow2",
        fallbackUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/cloud/alpine-3.21.10-aarch64-uefi-cloudinit-r0.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~65 MB",
        desktopEnvironment = "Serial Console"
    ),
    ALMALINUX_9_ARM64_QCOW2(
        fileName = "AlmaLinux-9-GenericCloud-latest.aarch64.qcow2",
        title = "AlmaLinux 9 Cloud (ARM64 QCOW2)",
        subtitle = "RHEL-compatible enterprise ARM64 QCOW2 image",
        defaultUrl = "https://repo.almalinux.org/almalinux/9/cloud/aarch64/images/AlmaLinux-9-GenericCloud-latest.aarch64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~560 MB",
        desktopEnvironment = "Serial Console"
    ),
    ROCKY_9_ARM64_QCOW2(
        fileName = "Rocky-9-GenericCloud.latest.aarch64.qcow2",
        title = "Rocky Linux 9 Cloud (ARM64 QCOW2)",
        subtitle = "Enterprise ARM64 Rocky Linux QCOW2 image",
        defaultUrl = "https://dl.rockylinux.org/pub/rocky/9/images/aarch64/Rocky-9-GenericCloud.latest.aarch64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~560 MB",
        desktopEnvironment = "Serial Console"
    ),
    FREEBSD_14_ARM64_QCOW2(
        fileName = "FreeBSD-RELEASE-arm64-aarch64-BASIC-CLOUDINIT-ufs.qcow2.xz",
        title = "FreeBSD CloudInit (ARM64 QCOW2)",
        subtitle = "Pre-installed ARM64 FreeBSD disk image (auto-resolves latest RELEASE)",
        defaultUrl = "https://download.freebsd.org/releases/VM-IMAGES/15.2-RELEASE/aarch64/Latest/FreeBSD-15.2-RELEASE-arm64-aarch64-BASIC-CLOUDINIT-ufs.qcow2.xz",
        fallbackUrl = "https://download.freebsd.org/releases/VM-IMAGES/14.5-RELEASE/aarch64/Latest/FreeBSD-14.5-RELEASE-arm64-aarch64-BASIC-CLOUDINIT-ufs.qcow2.xz",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~420 MB",
        desktopEnvironment = "Serial Console"
    ),

    // ── Protected AVF / Microdroid pVMs (4 ARM64 entries) ────────────────────────────────────────
    AVF_FERROCHROME_DEBIAN_PVM(
        fileName = "ferrochrome-debian-aarch64.tar.gz",
        title = "AVF Ferrochrome Debian (ARM64 pVM)",
        subtitle = "Android AVF / Ferrochrome Debian ARM64 payload for Gunyah/pKVM EL2",
        defaultUrl = "https://dl.google.com/android/ferrochrome/latest/aarch64/images.tar.gz",
        fallbackUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-arm64.raw",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~650 MB",
        desktopEnvironment = "Ferrochrome Wayland"
    ),
    AVF_MICRODROID_ALPINE_PVM(
        fileName = "alpine-minirootfs-3.21.3-aarch64.tar.gz",
        title = "AVF Microdroid Alpine RootFS (ARM64 pVM)",
        subtitle = "Minimal ARM64 Alpine Linux rootfs paired with signed APEX Microdroid EL2",
        defaultUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-3.21.3-aarch64.tar.gz",
        fallbackUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.6-aarch64.tar.gz",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~4 MB",
        desktopEnvironment = "Microdroid EL2"
    ),
    AVF_MICRODROID_UBUNTU_PVM(
        fileName = "ubuntu-base-24.04-base-arm64.tar.gz",
        title = "AVF Microdroid Ubuntu Base (ARM64 pVM)",
        subtitle = "Official Ubuntu 24.04 ARM64 base rootfs for Microdroid EL2 vsock bridge",
        defaultUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz",
        fallbackUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/22.04/release/ubuntu-base-22.04.5-base-arm64.tar.gz",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~30 MB",
        desktopEnvironment = "Microdroid EL2"
    ),
    AVF_DEBIAN_12_RAW_PVM(
        fileName = "debian-12-nocloud-arm64.raw",
        title = "AVF Debian 12 Raw Disk (ARM64 pVM)",
        subtitle = "Direct raw ARM64 Debian 12 disk image for AVF crosvm / Ferrochrome EL2",
        defaultUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-nocloud-arm64.raw",
        fallbackUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-generic-arm64.raw",
        category = VmAssetCategory.PROTECTED_AVF_PVM,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~2.0 GB",
        desktopEnvironment = "AVF crosvm"
    ),

    // ── Security, Recovery & CLI ─────────────────────────────────────────────────────────────────
    KALI_LINUX_ARM64_ISO(
        fileName = "kali-linux-installer-arm64.iso",
        title = "Kali Linux Current (ARM64)",
        subtitle = "Native ARM64 offensive security & penetration testing distribution (auto-resolves latest)",
        defaultUrl = "https://cdimage.kali.org/current/kali-linux-2026.4-installer-arm64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "aarch64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~3.6 GB",
        desktopEnvironment = "XFCE Security"
    ),
    KALI_LIVE_X64_ISO(
        fileName = "kali-linux-installer-amd64.iso",
        title = "Kali Linux Current (x64)",
        subtitle = "Bootable x86_64 Kali Linux security suite installer (auto-resolves latest)",
        defaultUrl = "https://cdimage.kali.org/current/kali-linux-2026.4-installer-amd64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~4.3 GB",
        desktopEnvironment = "XFCE Security"
    ),
    ARCH_LINUX_X64_ISO(
        fileName = "archlinux-x86_64.iso",
        title = "Arch Linux Rolling (x64)",
        subtitle = "Minimalist rolling-release Linux live environment",
        defaultUrl = "https://geo.mirror.pkgbuild.com/iso/latest/archlinux-x86_64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~1.1 GB",
        desktopEnvironment = "Arch CLI"
    ),
    ALPINE_VIRT_ARM64_ISO(
        fileName = "alpine-virt-aarch64.iso",
        title = "Alpine Linux Virt (ARM64)",
        subtitle = "Lightweight virtualization-optimized ARM64 live ISO (~60 MB, auto-resolves latest)",
        defaultUrl = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/alpine-virt-3.25.0-aarch64.iso",
        fallbackUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-virt-3.21.0-aarch64.iso",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~60 MB",
        desktopEnvironment = "Alpine CLI"
    ),
    GPARTED_LIVE_X64_ISO(
        fileName = "gparted-live-amd64.iso",
        title = "GParted Live Rescue (x64)",
        subtitle = "Partition editor and disk recovery live GUI ISO",
        defaultUrl = "https://sourceforge.net/projects/gparted/files/gparted-live-stable/1.6.0-10/gparted-live-1.6.0-10-amd64.iso/download",
        fallbackUrl = "https://sourceforge.net/projects/gparted/files/latest/download",
        category = VmAssetCategory.SERVER_SECURITY_CLI,
        targetArch = "x86_64",
        hasGuiDesktop = true,
        approximateSizeLabel = "~510 MB",
        desktopEnvironment = "Fluxbox / GParted"
    ),

    // ── Firmware & Drivers ───────────────────────────────────────────────────────────────────────
    ARM64_UEFI_FIRMWARE(
        fileName = "QEMU_EFI.fd",
        title = "EDK2 ARM64 UEFI Firmware (QEMU_EFI.fd)",
        subtitle = "Official 64-bit ARM UEFI firmware required for booting ARM64 OS images",
        defaultUrl = "https://releases.linaro.org/components/kernel/uefi-linaro/latest/release/qemu64/QEMU_EFI.fd",
        fallbackUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEAARCH64_QEMU_EFI.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "2 MB"
    ),
    ARM64_UEFI_VARS(
        fileName = "QEMU_VARS.fd",
        title = "EDK2 ARM64 UEFI NVRAM Variables (QEMU_VARS.fd)",
        subtitle = "Persistent UEFI boot variable store for ARM64 VMs",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEAARCH64_QEMU_VARS.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "64 MB"
    ),
    ARM32_UEFI_FIRMWARE(
        fileName = "QEMU_EFI_ARM32.fd",
        title = "EDK2 ARM32 UEFI Firmware",
        subtitle = "32-bit ARM UEFI firmware for armhf guest VMs",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEARM_QEMU_EFI.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "arm",
        approximateSizeLabel = "2 MB"
    ),
    QUBE_ARM_EFI_FIRMWARE(
        fileName = "QUBE_ARM_EFI.fd",
        title = "EDK2 ARM64 Alt UEFI (Release)",
        subtitle = "Alternative EDK2 ARM64 release code image for compatibility",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEAARCH64_QEMU_EFI.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "2 MB"
    ),
    QUBE_ARM_VARS_FIRMWARE(
        fileName = "QUBE_ARM_VARS.fd",
        title = "EDK2 ARM64 Alt NVRAM Vars",
        subtitle = "Alternative EDK2 ARM64 NVRAM vars store",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEAARCH64_QEMU_VARS.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "64 MB"
    ),
    QUBE_X86_EFI_FIRMWARE(
        fileName = "OVMF_CODE_4M.fd",
        title = "EDK2 x86_64 OVMF UEFI Firmware",
        subtitle = "64-bit PC UEFI firmware for Windows 10/11 & Linux x86_64 VMs",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEX64_OVMF_CODE.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "4 MB"
    ),
    X86_64_UEFI_FIRMWARE(
        fileName = "OVMF_X64.fd",
        title = "OVMF x86_64 Unified UEFI Firmware",
        subtitle = "Unified OVMF firmware image for x86_64 UEFI VMs",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEX64_OVMF.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "4 MB"
    ),
    SEABIOS_FIRMWARE(
        fileName = "bios-256k.bin",
        title = "SeaBIOS Legacy x86 Firmware",
        subtitle = "Legacy PC BIOS ROM for DOS, ReactOS & MBR x86_64 guests",
        defaultUrl = "https://github.com/qemu/qemu/raw/master/pc-bios/bios-256k.bin",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "256 KB"
    ),
    VIRTIO_WIN_DRIVER_ISO(
        fileName = "virtio-win.iso",
        title = "Fedora VirtIO-Win Guest Drivers ISO (Latest)",
        subtitle = "Paravirtualized storage, GPU, network & audio drivers for Windows VMs (auto-resolves latest/stable)",
        defaultUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win.iso",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win.iso",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~700 MB"
    ),
    OVMF_SECBOOT_CODE_X64(
        fileName = "OVMF_CODE_4M.secboot.fd",
        title = "EDK2 OVMF Secure Boot CODE (x86_64)",
        subtitle = "Secure Boot enabled UEFI firmware code for Windows 11 + TPM 2.0 VMs",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEX64_OVMF_CODE.fd",
        fallbackUrl = "https://github.com/qemu/qemu/raw/master/pc-bios/edk2-x86_64-secure-code.fd.bz2",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "4 MB"
    ),
    OVMF_SECBOOT_VARS_X64(
        fileName = "OVMF_VARS_4M.fd",
        title = "EDK2 OVMF NVRAM VARS Template (x86_64)",
        subtitle = "Writable UEFI NVRAM variable store paired with OVMF Secure Boot CODE",
        defaultUrl = "https://github.com/retrage/edk2-nightly/raw/master/bin/RELEASEX64_OVMF_VARS.fd",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "540 KB"
    ),
    SPICE_QXL_GUEST_TOOLS(
        fileName = "spice-guest-tools-latest.exe",
        title = "SPICE & QXL Windows Guest Tools",
        subtitle = "QXL graphics driver, seamless mouse, dynamic resolution resize & two-way clipboard for Windows VMs",
        defaultUrl = "https://www.spice-space.org/download/windows/spice-guest-tools/spice-guest-tools-latest.exe",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~140 MB"
    ),
    QEMU_GUEST_AGENT_WIN_MSI(
        fileName = "qemu-ga-x86_64.msi",
        title = "QEMU Guest Agent (Windows x64 MSI)",
        subtitle = "Enables live QMP guest ping, host clock sync, clean ACPI shutdown & memory freeze/thaw",
        defaultUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-qemu-ga/qemu-ga-x86_64.msi",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win-gt-x64.msi",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~6 MB"
    ),
    DEBIAN_CLOUD_ARM64_QCOW2(
        fileName = "debian-12-genericcloud-arm64.qcow2",
        title = "Debian 12 GenericCloud (ARM64 QCOW2)",
        subtitle = "Fast-booting official Debian ARM64 cloud disk image ready for instant QEMU/AVF launch",
        defaultUrl = "https://cloud.debian.org/images/cloud/bookworm/latest/debian-12-genericcloud-arm64.qcow2",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "aarch64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~330 MB",
        desktopEnvironment = "Debian Cloud"
    ),
    UBUNTU_CLOUD_X64_QCOW2(
        fileName = "ubuntu-24.04-minimal-cloudimg-amd64.img",
        title = "Ubuntu 24.04 Minimal Cloud (x86_64 QCOW2)",
        subtitle = "Fast-booting Ubuntu 24.04 LTS minimal cloud disk image for instant x86_64 QEMU boot",
        defaultUrl = "https://cloud-images.ubuntu.com/minimal/releases/noble/release/ubuntu-24.04-minimal-cloudimg-amd64.img",
        category = VmAssetCategory.READY_TO_BOOT_QCOW2,
        targetArch = "x86_64",
        hasGuiDesktop = false,
        approximateSizeLabel = "~290 MB",
        desktopEnvironment = "Ubuntu Minimal"
    ),

    // ── Wine Mode Runtime & Binary Packs ─────────────────────────────────────────────────────────
    WINE_VANILLA_BIONIC_ROOTFS(
        fileName = "Wine-Bionic-x86_64.wcp",
        title = "Android Bionic Vanilla Wine 11 / 10 (x86_64 .wcp)",
        subtitle = "Latest live Android Bionic x86_64 Vanilla Wine 11 / 10 (.wcp) without Steam/Gamescope winex11 patches",
        defaultUrl = "https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/wine-9.20.wcp",
        fallbackUrl = null,
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~65 MB"
    ),
    WINE_BOX64_MINIMAL_ROOTFS(
        fileName = "Proton-10-9-Bionic-x86_64.wcp",
        title = "Android Bionic Proton 10 / 9.0 (x86_64)",
        subtitle = "Verified Android Bionic Proton 10 / 9.0 x86_64 (.wcp) — strictly excludes Proton 11 builds",
        defaultUrl = "https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/Proton.9.0-x86_64.wcp",
        fallbackUrl = null,
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~85 MB"
    ),
    PROTON_11_X86_64_ROOTFS(
        fileName = "Proton-11-Bionic-x86_64.wcp.xz",
        title = "Android Bionic Proton 11 (x86_64 Latest)",
        subtitle = "Dedicated side-by-side Proton 11 x86_64 .wcp auto-resolved live from GameNative/proton-wine",
        defaultUrl = "https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-x86_64.wcp.xz",
        fallbackUrl = "https://github.com/GameNative/proton-wine/releases/latest/download/proton-11.0-3-x86_64.wcp",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~95 MB"
    ),
    PROTON_11_ARM64EC_ROOTFS(
        fileName = "Proton-11-Bionic-arm64ec.wcp.xz",
        title = "Android Bionic Proton 11 ARM64EC (Native FEXCore)",
        subtitle = "Native ARM64EC Proton 11 .wcp running native ARM64 Wine + FEXCore for top speed & battery efficiency",
        defaultUrl = "https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-arm64ec.wcp.xz",
        fallbackUrl = "https://github.com/GameNative/proton-wine/releases/latest/download/proton-11.0-3-arm64ec.wcp",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~98 MB"
    ),
    WINLATOR_GLIBC_SYSROOT_AMD64(
        fileName = "bionic-arm64-sysroot.pkg",
        title = "Android Bionic ARM64 Sysroot (X11 / Font / TLS)",
        subtitle = "Live Termux aarch64 X11, FreeType, Fontconfig, libpng & zlib libraries wrapped natively by Box64",
        defaultUrl = "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages.gz",
        fallbackUrl = "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~12 MB"
    ),
    BOX64_ARM64_BINARY(
        fileName = "box64-android-arm64.wcp",
        title = "Box64 ARM64 Dynarec Binary (Android Bionic)",
        subtitle = "Native Android Bionic ARM64 x86_64-to-ARM64 Dynarec translator (libbox64.so)",
        defaultUrl = "https://github.com/StevenMXZ/Winlator-Contents/raw/main/Box64/box64-0.4.4.wcp",
        fallbackUrl = "https://github.com/StevenMXZ/Winlator-Contents/raw/main/Box64/box64-0.3.5.wcp",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~3 MB"
    ),
    FEX_EMU_ARM64_BINARY(
        fileName = "fex-emu-arm64.wcp",
        title = "FEX-Emu ARM64 Interpreter Binary",
        subtitle = "Optional ARM64 FEX x86_64 user-mode translator (libFEXInterpreter.so)",
        defaultUrl = "https://github.com/StevenMXZ/Winlator-Contents/raw/main/FEXCore/2609.wcp",
        fallbackUrl = "https://github.com/StevenMXZ/Winlator-Contents/raw/main/FEXCore/2508.1.wcp",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~6 MB"
    ),
    BOX86_ARM32_WOW64_BINARY(
        fileName = "box86-arm32-android.deb",
        title = "Box86 ARM32 Legacy x86 Helper",
        subtitle = "32-bit x86 translator package for legacy 32-bit Win32 compatibility",
        defaultUrl = "https://raw.githubusercontent.com/ryanfortner/box86-debs/master/debian/box86-android_0.3.9+20261021.bb716a2-1_armhf.deb",
        fallbackUrl = "https://raw.githubusercontent.com/xDoge26/proot-setup/main/Packages/box86-android_0.3.0-1_armhf.deb",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "arm",
        approximateSizeLabel = "~3 MB"
    ),
    WINE_MONO_PACKAGE(
        fileName = "wine-mono-11.3.0-x86.msi",
        title = "Wine Mono 11.3 (.NET Framework Runtime)",
        subtitle = "Open-source .NET runtime required by C# / WPF Windows apps in Wine (auto-resolves latest)",
        defaultUrl = "https://dl.winehq.org/wine/wine-mono/11.3.0/wine-mono-11.3.0-x86.msi",
        fallbackUrl = "https://dl.winehq.org/wine/wine-mono/9.4.0/wine-mono-9.4.0-x86.msi",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~54 MB"
    ),
    WINE_GECKO_PACKAGE(
        fileName = "wine-gecko-2.47.4-x86_64.msi",
        title = "Wine Gecko 2.47.4 x86_64 (64-bit MSHTML Engine)",
        subtitle = "Official 64-bit Mozilla Gecko engine for Windows launchers & installers embedding MSHTML",
        defaultUrl = "https://dl.winehq.org/wine/wine-gecko/2.47.4/wine-gecko-2.47.4-x86_64.msi",
        fallbackUrl = "https://dl.winehq.org/wine/wine-gecko/2.47.3/wine-gecko-2.47.3-x86_64.msi",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~53 MB"
    ),
    WINE_GECKO_X86_PACKAGE(
        fileName = "wine-gecko-2.47.4-x86.msi",
        title = "Wine Gecko 2.47.4 x86 (32-bit WoW64 MSHTML)",
        subtitle = "Official 32-bit Mozilla Gecko MSI required by 32-bit Windows installers, CHM help & older apps",
        defaultUrl = "https://dl.winehq.org/wine/wine-gecko/2.47.4/wine-gecko-2.47.4-x86.msi",
        fallbackUrl = "https://dl.winehq.org/wine/wine-gecko/2.47.3/wine-gecko-2.47.3-x86.msi",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86",
        approximateSizeLabel = "~52 MB"
    ),
    FEXCORE_ARM64EC_DLL_PACK(
        fileName = "fexcore-arm64ec-dlls.wcp",
        title = "FEXCore ARM64EC / WoW64 DLL Pack (.wcp)",
        subtitle = "Live-resolved libarm64ecfex.dll, libwow64fex.dll & companion .so for native ARM64EC Proton 11",
        defaultUrl = "https://github.com/StevenMXZ/Winlator-Contents/raw/main/FEXCore/2609.wcp",
        fallbackUrl = "https://github.com/StevenMXZ/Winlator-Contents/raw/main/FEXCore/2508.1.wcp",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~8 MB"
    ),
    TURNIP_A8XX_ADRENO_PACK(
        fileName = "turnip-a8xx-adreno-vulkan.zip",
        title = "Mesa Turnip A8xx Vulkan .so Driver (Adreno 8xx / 8 Elite)",
        subtitle = "Live AdrenoTools Turnip A8xx driver pack (Adreno 810/825/830/840/850) from whitebelyash & Banners-Turnip",
        defaultUrl = "https://github.com/whitebelyash/AdrenoToolsDrivers/releases",
        fallbackUrl = "https://github.com/The412Banner/Banners-Turnip/releases",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~5 MB"
    ),
    WINE_CORE_FONTS_PACK(
        fileName = "core-windows-fonts-ttf.zip",
        title = "Core Windows Fonts Pack (Liberation / DejaVu / Arial / Times / Courier)",
        subtitle = "Open-source metric-compatible TTF fonts wired into C:\\windows\\Fonts & Fontconfig for crisp UI text",
        defaultUrl = "https://github.com/dejavu-fonts/dejavu-fonts/releases/download/version_2_37/dejavu-fonts-ttf-2.37.zip",
        fallbackUrl = "https://deb.debian.org/debian/dists/stable/main/binary-all/Packages.gz",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~6 MB"
    ),
    GSTREAMER_CODECS_AMD64(
        fileName = "wine-codecs-drivers.pkg",
        title = "Wine Multimedia Codecs & Graphics Drivers",
        subtitle = "GStreamer audio/video codecs, OpenAL & WIC imaging runtime pack",
        defaultUrl = "https://deb.debian.org/debian/dists/bookworm/main/binary-amd64/Packages.gz",
        fallbackUrl = "https://deb.debian.org/debian/dists/stable/main/binary-amd64/Packages.gz",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~14 MB"
    ),
    DXVK_VULKAN_D3D_PACK(
        fileName = "dxvk-2.5.3.tar.gz",
        title = "DXVK 2.5.3 (DirectX 9/10/11 to Vulkan)",
        subtitle = "Official DXVK DLLs for high-FPS Vulkan translation in Wine containers",
        defaultUrl = "https://github.com/doitsujin/dxvk/releases/download/v2.5.3/dxvk-2.5.3.tar.gz",
        fallbackUrl = "https://github.com/doitsujin/dxvk/releases/download/v2.4.1/dxvk-2.4.1.tar.gz",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~11 MB"
    ),
    VKD3D_PROTON_DX12(
        fileName = "vkd3d-proton-2.14.1.tar.zst",
        title = "VKD3D-Proton 2.14 (DirectX 12 to Vulkan)",
        subtitle = "DirectX 12 to Vulkan translation layer DLLs for modern Windows titles",
        defaultUrl = "https://github.com/HansKristian-Work/vkd3d-proton/releases/download/v2.14.1/vkd3d-proton-2.14.1.tar.zst",
        fallbackUrl = "https://github.com/HansKristian-Work/vkd3d-proton/releases/download/v2.13/vkd3d-proton-2.13.tar.zst",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~4 MB"
    ),
    DXVK_GPLASYNC_PACK(
        fileName = "dxvk-gplasync-v2.5.3-1.tar.gz",
        title = "DXVK-GPLAsync 2.5.3 (Zero-Stutter Async D3D8–11)",
        subtitle = "Async pipeline-compiling DXVK fork eliminating shader compile stutter on Vulkan 1.3",
        defaultUrl = "https://gitlab.com/Ph42oN/dxvk-gplasync/-/raw/main/releases/dxvk-gplasync-v2.5.3-1.tar.gz",
        fallbackUrl = "https://github.com/doitsujin/dxvk/releases/download/v2.5.3/dxvk-2.5.3.tar.gz",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~11 MB"
    ),
    DXVK_LEGACY_1103_PACK(
        fileName = "dxvk-1.10.3.tar.gz",
        title = "DXVK 1.10.3 Legacy (Vulkan 1.1 / Adreno 6xx & Mali)",
        subtitle = "Rock-solid DXVK 1.10.3 build requiring only Vulkan 1.1 for older Snapdragon & Mali GPUs",
        defaultUrl = "https://github.com/doitsujin/dxvk/releases/download/v1.10.3/dxvk-1.10.3.tar.gz",
        fallbackUrl = "https://github.com/doitsujin/dxvk/releases/download/v1.10.1/dxvk-1.10.1.tar.gz",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~9 MB"
    ),
    DXVK_NVAPI_PACK(
        fileName = "dxvk-nvapi-v0.9.0.tar.gz",
        title = "DXVK-NVAPI (NVAPI / GPU Feature Spoof DLLs)",
        subtitle = "Provides native nvapi.dll, nvapi64.dll & nvofapi64.dll for AAA DirectX games probing NVIDIA APIs",
        defaultUrl = "https://github.com/jp7677/dxvk-nvapi/releases/download/v0.9.0/dxvk-nvapi-v0.9.0.tar.gz",
        fallbackUrl = "https://github.com/jp7677/dxvk-nvapi/releases/download/v0.8.0/dxvk-nvapi-v0.8.0.tar.gz",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~2 MB"
    ),
    D8VK_CNC_DDRAW_PACK(
        fileName = "cnc-ddraw-latest.zip",
        title = "CNC-DDraw Classic DirectDraw 1–7 Wrapper (ddraw.dll)",
        subtitle = "Fixes black screens, palette glitches & scaling in 1995–2004 DirectDraw classics (StarCraft, Red Alert, Diablo II)",
        defaultUrl = "https://github.com/FunkyFr3sh/cnc-ddraw/releases/latest/download/cnc-ddraw.zip",
        fallbackUrl = "https://github.com/FunkyFr3sh/cnc-ddraw/releases/download/v6.6.0.0/cnc-ddraw.zip",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~2 MB"
    ),
    FAUDIO_OPENAL_PACK(
        fileName = "openal-soft-1.24.2-bin.zip",
        title = "OpenAL Soft 3D Audio DLL Pack (OpenAL32.dll)",
        subtitle = "Official 32-bit & 64-bit OpenAL Soft spatial audio DLLs fixing missing game & emulator audio",
        defaultUrl = "https://openal-soft.org/openal-binaries/openal-soft-1.24.2-bin.zip",
        fallbackUrl = "https://openal-soft.org/openal-binaries/openal-soft-1.23.1-bin.zip",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~3 MB"
    ),
    TURNIP_MESA_VK_PACK(
        fileName = "turnip-adreno-vulkan.zip",
        title = "Mesa Freedreno Turnip Vulkan ICD Pack (Adreno 6xx/7xx)",
        subtitle = "Open-source Mesa Turnip Vulkan 1.3 driver package resolved live from AdrenoTools GitHub releases",
        defaultUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases",
        fallbackUrl = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~4 MB"
    ),
    DXVK_SAREK_PACK(
        fileName = "dxvk-sarek-latest.tar.gz",
        title = "DXVK-Sarek (Modern Vulkan 1.1 for Mali & Older Adreno)",
        subtitle = "Actively maintained Vulkan 1.1/1.2 DXVK fork (D3D3–11) ideal for MediaTek Mali & non-1.3 GPUs",
        defaultUrl = "https://github.com/pythonlover02/DXVK-Sarek/releases/latest",
        fallbackUrl = "https://github.com/doitsujin/dxvk/releases/download/v1.10.3/dxvk-1.10.3.tar.gz",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~10 MB"
    ),
    D7VK_PACK(
        fileName = "d7vk-latest.tar.gz",
        title = "D7VK (Classic Direct3D 3/5/6/7 to Vulkan)",
        subtitle = "Dedicated Vulkan translation layer for classic DirectDraw & Direct3D 1–7 games under Wine/Proton",
        defaultUrl = "https://github.com/WinterSnowfall/d7vk/releases/latest",
        fallbackUrl = "https://github.com/FunkyFr3sh/cnc-ddraw/releases/latest/download/cnc-ddraw.zip",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~3 MB"
    ),
    ZINK_MESA_GL_PACK(
        fileName = "mesa3d-opengl-win64.7z",
        title = "Mesa3D OpenGL / Zink & Software GL Pack (opengl32.dll)",
        subtitle = "Desktop OpenGL 4.6 Mesa3D library pack resolved live from mesa-dist-win for Blender, Krita & CAD",
        defaultUrl = "https://github.com/pal1000/mesa-dist-win/releases/download/24.3.2/mesa3d-24.3.2-release-msvc.7z",
        fallbackUrl = "https://github.com/pal1000/mesa-dist-win/releases/download/24.2.7/mesa3d-24.2.7-release-msvc.7z",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "x86_64",
        approximateSizeLabel = "~44 MB"
    ),
    VULKAN_VALIDATION_LAYERS(
        fileName = "vulkan-validation-layers_1.4.370_aarch64.deb",
        title = "Vulkan Validation Layers (USE_VVL=1 Diagnostics)",
        subtitle = "Optional on-demand Khronos validation layer (libVkLayer_khronos_validation.so) for debugging untested GPUs",
        defaultUrl = "https://packages.termux.dev/apt/termux-main/pool/main/v/vulkan-validation-layers/vulkan-validation-layers_1.4.370_aarch64.deb",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~5 MB"
    ),
    WINE_FFMPEG_MEDIA(
        fileName = "ffmpeg_9.1-6_aarch64.deb",
        title = "Wine FFmpeg Media Pack (winedmo / mfplat)",
        subtitle = "Optional on-demand FFmpeg shared libs (libavcodec/libavformat/libswscale) for Windows game cutscenes without GStreamer",
        defaultUrl = "https://packages.termux.dev/apt/termux-main/pool/main/f/ffmpeg/ffmpeg_9.1-6_aarch64.deb",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "aarch64",
        approximateSizeLabel = "~12 MB"
    ),
    WINE_CA_CERTS(
        fileName = "ca-certificates_1:2026.12.03_all.deb",
        title = "Mozilla Root CA Bundle (Wine HTTPS)",
        subtitle = "On-demand TLS root certificate bundle update for Wine Bionic HTTPS launchers and installers",
        defaultUrl = "https://packages.termux.dev/apt/termux-main/pool/main/c/ca-certificates/ca-certificates_1:2026.12.03_all.deb",
        category = VmAssetCategory.FIRMWARE_DRIVERS,
        targetArch = "all",
        approximateSizeLabel = "~102 KB"
    );

    val isWineTranslatorBinary: Boolean
        get() = this == BOX64_ARM64_BINARY ||
            this == FEX_EMU_ARM64_BINARY ||
            this == BOX86_ARM32_WOW64_BINARY

    val isWineAsset: Boolean
        get() = this == WINE_VANILLA_BIONIC_ROOTFS ||
            this == WINE_BOX64_MINIMAL_ROOTFS ||
            this == PROTON_11_X86_64_ROOTFS ||
            this == PROTON_11_ARM64EC_ROOTFS ||
            this == WINLATOR_GLIBC_SYSROOT_AMD64 ||
            isWineTranslatorBinary ||
            this == WINE_MONO_PACKAGE ||
            this == WINE_GECKO_PACKAGE ||
            this == WINE_GECKO_X86_PACKAGE ||
            this == FEXCORE_ARM64EC_DLL_PACK ||
            this == TURNIP_A8XX_ADRENO_PACK ||
            this == WINE_CORE_FONTS_PACK ||
            this == GSTREAMER_CODECS_AMD64 ||
            this == DXVK_VULKAN_D3D_PACK ||
            this == VKD3D_PROTON_DX12 ||
            this == DXVK_GPLASYNC_PACK ||
            this == DXVK_SAREK_PACK ||
            this == DXVK_LEGACY_1103_PACK ||
            this == DXVK_NVAPI_PACK ||
            this == D8VK_CNC_DDRAW_PACK ||
            this == D7VK_PACK ||
            this == FAUDIO_OPENAL_PACK ||
            this == TURNIP_MESA_VK_PACK ||
            this == ZINK_MESA_GL_PACK ||
            this == VULKAN_VALIDATION_LAYERS ||
            this == WINE_FFMPEG_MEDIA ||
            this == WINE_CA_CERTS

    val isDownloadableVm: Boolean
        get() = !isWineAsset && category != VmAssetCategory.FIRMWARE_DRIVERS

    companion object {
        val downloadableVmEntries: List<VmAssetId>
            get() = entries.filter { it.isDownloadableVm }

        val firmwareAndDriverEntries: List<VmAssetId>
            get() = entries.filter { it.category == VmAssetCategory.FIRMWARE_DRIVERS && !it.isWineAsset }

        val wineRuntimeEntries: List<VmAssetId>
            get() = entries.filter { it.isWineAsset }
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
    val errorMessage: String? = null,
    val statusMessage: String? = null
) {
    val isReadyForVm: Boolean
        get() = phase == AssetDownloadPhase.VERIFIED_READY && localFilePath.isNotBlank()

    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

enum class OnDemandModuleInstallState {
    INSTALLED_IN_NATIVE_LIB_DIR,
    NOT_INSTALLED,
    DOWNLOADING,
    ERROR
}

data class OnDemandEngineModuleStatus(
    val moduleName: String,
    val displayTitle: String,
    val targetBinaryName: String,
    val binaryExistsInNativeDir: Boolean,
    val state: OnDemandModuleInstallState,
    val statusDetail: String
)

data class TarExtractResult(
    val extractedFileCount: Int,
    val primaryDiskImage: File? = null,
    val kernelFile: File? = null,
    val initrdFile: File? = null,
    val bootloaderFile: File? = null
)

data class ProtectedVmTarget(
    val primaryPath: String,
    val displayName: String,
    val format: String,
    val sizeBytes: Long,
    val isRootfsDirectory: Boolean,
    val kernelPath: String? = null,
    val initrdPath: String? = null,
    val bootloaderPath: String? = null
)

class VmAssetDownloadManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    val assetsDir: File = File(context.filesDir, "assets").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("snapvm_asset_downloads", Context.MODE_PRIVATE)
    private val activeJobs = ConcurrentHashMap<VmAssetId, Job>()
    var runtimeLogCallback: ((stream: String, line: String) -> Unit)? = null

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Executes [initialRequest] while explicitly resolving 301/302/303/307/308 redirects
     * across hosts/CDNs (including GitHub Release asset S3/Azure CDN redirects and Debian mirrors).
     */
    private fun executeWithManualRedirects(initialRequest: Request, maxHops: Int = 8): okhttp3.Response {
        var currentReq = initialRequest
        var hop = 0
        while (true) {
            val resp = httpClient.newCall(currentReq).execute()
            val code = resp.code
            if (code !in listOf(301, 302, 303, 307, 308) || hop >= maxHops) {
                return resp
            }
            val location = resp.header("Location")?.trim()
            val resolvedUrl = if (!location.isNullOrBlank()) currentReq.url.resolve(location) else null
            resp.close()
            if (resolvedUrl == null) {
                throw IOException("HTTP $code redirect missing valid Location header")
            }
            val nextBuilder = currentReq.newBuilder().url(resolvedUrl)
            if (code == 303) {
                nextBuilder.removeHeader("Range")
            }
            currentReq = nextBuilder.build()
            hop++
        }
    }

    private val _assetsState = MutableStateFlow<Map<VmAssetId, ManagedVmAssetState>>(emptyMap())
    val assetsState: StateFlow<Map<VmAssetId, ManagedVmAssetState>> = _assetsState.asStateFlow()

    private val _onDemandModules = MutableStateFlow<List<OnDemandEngineModuleStatus>>(emptyList())
    val onDemandModules: StateFlow<List<OnDemandEngineModuleStatus>> = _onDemandModules.asStateFlow()

    init {
        sharedInstance = this
        refreshLocalAssetInventory()
        refreshOnDemandModuleStatuses()
    }

    private fun updateState(assetId: VmAssetId, state: ManagedVmAssetState) {
        _assetsState.value = _assetsState.value.toMutableMap().apply {
            put(assetId, state)
        }
    }

    fun refreshLocalAssetInventory() {
        val currentMap = _assetsState.value
        val updated = linkedMapOf<VmAssetId, ManagedVmAssetState>()
        for (assetId in VmAssetId.entries) {
            val existing = currentMap[assetId]
            if (existing != null && (existing.phase == AssetDownloadPhase.DOWNLOADING || existing.phase == AssetDownloadPhase.VERIFYING_SHA256)) {
                updated[assetId] = existing
                continue
            }
            val rawSavedUrl = prefs.getString("url_${assetId.name}", null)?.takeIf { it.isNotBlank() } ?: assetId.defaultUrl
            val savedUrl = if (rawSavedUrl.contains("Pi-Apps-Coders.github.io", ignoreCase = true) ||
                rawSavedUrl.contains("ryanfortner/box86-debs", ignoreCase = true)
            ) {
                assetId.defaultUrl
            } else rawSavedUrl
            val savedSha = prefs.getString("sha_${assetId.name}", null) ?: assetId.expectedSha256
            val targetFile = File(assetsDir, assetId.fileName)
            val partFile = File(assetsDir, "${assetId.fileName}.part")

            val isVerifiedReady = when (assetId) {
                VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64 ->
                    WinlatorSysrootProvisioner.isBionicArm64SysrootInstalled(context.filesDir) &&
                        Box64WineRootfsHelper.isGlibcSysrootReady(context.filesDir)
                VmAssetId.WINE_VANILLA_BIONIC_ROOTFS ->
                    Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, BionicWineRuntimeOption.VANILLA_WINE)
                VmAssetId.WINE_BOX64_MINIMAL_ROOTFS ->
                    Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, BionicWineRuntimeOption.PROTON_9_0)
                VmAssetId.PROTON_11_X86_64_ROOTFS ->
                    Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, BionicWineRuntimeOption.PROTON_11_X64)
                VmAssetId.PROTON_11_ARM64EC_ROOTFS ->
                    Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, BionicWineRuntimeOption.PROTON_11_ARM64EC)
                VmAssetId.BOX64_ARM64_BINARY -> {
                    val nativeDir = context.applicationInfo?.nativeLibraryDir.orEmpty()
                    val (b1, ok1) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeDir, context.filesDir, "libbox64.so")
                    val (b2, ok2) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeDir, context.filesDir, "libwowbox64.so")
                    (ok1 && ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(b1)) ||
                        (ok2 && ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(b2))
                }
                VmAssetId.FEX_EMU_ARM64_BINARY -> {
                    val nativeDir = context.applicationInfo?.nativeLibraryDir.orEmpty()
                    val (f1, ok1) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeDir, context.filesDir, "libFEXInterpreter.so")
                    val (f2, ok2) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeDir, context.filesDir, "libfex_emu.so")
                    val fexcoreDllsReady = File(context.filesDir, "wine_fexcore_dlls").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any {
                            it.isFile && it.length() > 1024L && (
                                it.name.equals("libarm64ecfex.dll", ignoreCase = true) ||
                                    it.name.equals("libwow64fex.dll", ignoreCase = true) ||
                                    it.name.endsWith(".dll", ignoreCase = true) ||
                                    it.name.endsWith(".so", ignoreCase = true)
                                )
                        }
                    }
                    (ok1 && ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(f1)) ||
                        (ok2 && ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(f2)) ||
                        fexcoreDllsReady
                }
                VmAssetId.BOX86_ARM32_WOW64_BINARY ->
                    File(File(context.filesDir, "engines"), "libbox86.so").let { it.exists() && it.length() > 4096L }
                VmAssetId.WINE_MONO_PACKAGE ->
                    File(context.filesDir, "wine_rootfs/share/wine/mono").listFiles()?.any { it.name.endsWith(".msi", ignoreCase = true) && it.length() > 1024L } == true
                VmAssetId.WINE_GECKO_PACKAGE ->
                    File(context.filesDir, "wine_rootfs/share/wine/gecko").listFiles()?.any {
                        it.name.endsWith(".msi", ignoreCase = true) &&
                            it.name.contains("x86_64", ignoreCase = true) &&
                            it.length() > 1024L
                    } == true
                VmAssetId.WINE_GECKO_X86_PACKAGE ->
                    File(context.filesDir, "wine_rootfs/share/wine/gecko").listFiles()?.any {
                        it.name.endsWith(".msi", ignoreCase = true) &&
                            !it.name.contains("x86_64", ignoreCase = true) &&
                            it.length() > 1024L
                    } == true
                VmAssetId.FEXCORE_ARM64EC_DLL_PACK ->
                    File(context.filesDir, "wine_fexcore_dlls").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any {
                            it.isFile && it.length() > 1024L && (
                                it.name.equals("libarm64ecfex.dll", ignoreCase = true) ||
                                    it.name.equals("libwow64fex.dll", ignoreCase = true) ||
                                    it.name.equals("box64cpu.dll", ignoreCase = true)
                                )
                        }
                    }
                VmAssetId.TURNIP_A8XX_ADRENO_PACK ->
                    File(context.filesDir, "wine_turnip_a8xx").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.endsWith(".so", ignoreCase = true) || it.name.endsWith(".json", ignoreCase = true)) }
                    }
                VmAssetId.WINE_CORE_FONTS_PACK ->
                    File(context.filesDir, "wine_core_fonts").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.endsWith(".ttf", ignoreCase = true) || it.name.endsWith(".otf", ignoreCase = true)) && it.length() > 1024L }
                    }
                VmAssetId.DXVK_VULKAN_D3D_PACK ->
                    File(context.filesDir, "wine_dxvk").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.equals("d3d11.dll", ignoreCase = true) || it.name.equals("d3d9.dll", ignoreCase = true)) }
                    }
                VmAssetId.VKD3D_PROTON_DX12 ->
                    File(context.filesDir, "wine_vkd3d").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.equals("d3d12.dll", ignoreCase = true) || it.name.equals("d3d12core.dll", ignoreCase = true)) }
                    }
                VmAssetId.DXVK_GPLASYNC_PACK ->
                    File(context.filesDir, "wine_dxvk_gplasync").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.equals("d3d11.dll", ignoreCase = true) || it.name.equals("d3d9.dll", ignoreCase = true)) }
                    }
                VmAssetId.DXVK_SAREK_PACK ->
                    File(context.filesDir, "wine_dxvk_sarek").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.equals("d3d11.dll", ignoreCase = true) || it.name.equals("d3d9.dll", ignoreCase = true)) }
                    }
                VmAssetId.DXVK_LEGACY_1103_PACK ->
                    File(context.filesDir, "wine_dxvk_legacy").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.equals("d3d11.dll", ignoreCase = true) || it.name.equals("d3d9.dll", ignoreCase = true)) }
                    }
                VmAssetId.DXVK_NVAPI_PACK ->
                    File(context.filesDir, "wine_dxvk_nvapi").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.equals("nvapi64.dll", ignoreCase = true) || it.name.equals("nvapi.dll", ignoreCase = true)) }
                    }
                VmAssetId.D8VK_CNC_DDRAW_PACK ->
                    File(context.filesDir, "wine_d8vk_ddraw").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && it.name.equals("ddraw.dll", ignoreCase = true) }
                    }
                VmAssetId.D7VK_PACK ->
                    File(context.filesDir, "wine_d7vk").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.equals("ddraw.dll", ignoreCase = true) || it.name.equals("d3d7.dll", ignoreCase = true)) }
                    }
                VmAssetId.FAUDIO_OPENAL_PACK ->
                    File(context.filesDir, "wine_faudio_openal").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
                    }
                VmAssetId.TURNIP_MESA_VK_PACK ->
                    File(context.filesDir, "wine_turnip_vk").let { dir ->
                        dir.isDirectory && dir.walkTopDown().any { it.isFile && (it.name.endsWith(".so", ignoreCase = true) || it.name.endsWith(".json", ignoreCase = true)) }
                    }
                VmAssetId.ZINK_MESA_GL_PACK ->
                    (targetFile.exists() && targetFile.length() > 1024L) ||
                        File(context.filesDir, "wine_zink_mesa").let { dir ->
                            dir.isDirectory && dir.walkTopDown().any { it.isFile && it.length() > 1024L }
                        }
                VmAssetId.GSTREAMER_CODECS_AMD64 ->
                    (targetFile.exists() && targetFile.length() > 0L) ||
                        WinlatorSysrootProvisioner.areWineCodecsAndDriversInstalled(File(context.filesDir, "bionic_arm64_sysroot"))
                else -> targetFile.exists() && targetFile.length() > 0L
            }

            val phase = when {
                isVerifiedReady -> AssetDownloadPhase.VERIFIED_READY
                partFile.exists() && partFile.length() > 0L -> AssetDownloadPhase.PAUSED
                else -> AssetDownloadPhase.NOT_DOWNLOADED
            }
            val localPath = when {
                assetId == VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64 && isVerifiedReady ->
                    File(context.filesDir, "bionic_arm64_sysroot").absolutePath
                assetId == VmAssetId.WINE_VANILLA_BIONIC_ROOTFS && isVerifiedReady ->
                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.VANILLA_WINE).absolutePath
                assetId == VmAssetId.WINE_BOX64_MINIMAL_ROOTFS && isVerifiedReady ->
                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.PROTON_9_0).absolutePath
                assetId == VmAssetId.PROTON_11_X86_64_ROOTFS && isVerifiedReady ->
                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.PROTON_11_X64).absolutePath
                assetId == VmAssetId.PROTON_11_ARM64EC_ROOTFS && isVerifiedReady ->
                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.PROTON_11_ARM64EC).absolutePath
                targetFile.exists() -> targetFile.absolutePath
                else -> targetFile.absolutePath
            }
            val bytes = when {
                targetFile.exists() -> targetFile.length()
                partFile.exists() -> partFile.length()
                isVerifiedReady -> 1L
                else -> 0L
            }
            updated[assetId] = ManagedVmAssetState(
                assetId = assetId,
                localFilePath = localPath,
                downloadUrl = savedUrl,
                expectedSha256 = savedSha,
                computedSha256 = existing?.computedSha256,
                downloadedBytes = bytes,
                totalBytes = if (isVerifiedReady) bytes.coerceAtLeast(1L) else existing?.totalBytes ?: -1L,
                phase = phase,
                errorMessage = existing?.takeIf { phase == AssetDownloadPhase.ERROR }?.errorMessage,
                statusMessage = null
            )
        }
        _assetsState.value = updated
    }

    fun updateAssetUrlOrExpectedSha(assetId: VmAssetId, customUrl: String, expectedSha256: String) {
        val cleanUrl = customUrl.trim().ifBlank { assetId.defaultUrl }
        val cleanSha = expectedSha256.trim()
        prefs.edit()
            .putString("url_${assetId.name}", cleanUrl)
            .putString("sha_${assetId.name}", cleanSha)
            .apply()
        val prev = _assetsState.value[assetId] ?: ManagedVmAssetState(
            assetId = assetId,
            localFilePath = File(assetsDir, assetId.fileName).absolutePath,
            downloadUrl = cleanUrl,
            expectedSha256 = cleanSha
        )
        updateState(assetId, prev.copy(downloadUrl = cleanUrl, expectedSha256 = cleanSha))
    }

    fun downloadAsset(
        assetId: VmAssetId,
        resumeIfPossible: Boolean = true,
        explicitUrlOverride: String? = null,
        explicitVersionLabel: String? = null,
        onComplete: ((ManagedVmAssetState) -> Unit)? = null
    ) {
        val targetSlot = when (assetId) {
            VmAssetId.WINE_VANILLA_BIONIC_ROOTFS -> BionicWineRuntimeOption.VANILLA_WINE
            VmAssetId.WINE_BOX64_MINIMAL_ROOTFS -> BionicWineRuntimeOption.PROTON_9_0
            VmAssetId.PROTON_11_X86_64_ROOTFS -> BionicWineRuntimeOption.PROTON_11_X64
            VmAssetId.PROTON_11_ARM64EC_ROOTFS -> BionicWineRuntimeOption.PROTON_11_ARM64EC
            else -> null
        }
        val remoteFileNamePreview = explicitUrlOverride?.substringAfterLast('/')?.substringBefore('?')
            ?.takeIf { it.isNotBlank() && (it.endsWith(".wcp") || it.endsWith(".xz") || it.endsWith(".zst") || it.endsWith(".gz") || it.endsWith(".zip")) }
        val existingStatePreview = _assetsState.value[assetId]
        val existingFileNamePreview = existingStatePreview?.downloadUrl?.substringAfterLast('/')?.substringBefore('?')
            ?.takeIf { it.isNotBlank() }
            ?: assetId.fileName
        val reqUrlPreview = explicitUrlOverride ?: existingStatePreview?.downloadUrl ?: assetId.defaultUrl
        val isSameRuntimeInFlight = targetSlot != null &&
            activeJobs[assetId]?.isActive == true &&
            (existingStatePreview?.phase == AssetDownloadPhase.DOWNLOADING ||
                existingStatePreview?.phase == AssetDownloadPhase.VERIFYING_SHA256) &&
            (existingStatePreview.downloadUrl.equals(reqUrlPreview, ignoreCase = true) ||
                (remoteFileNamePreview != null && existingFileNamePreview.equals(remoteFileNamePreview, ignoreCase = true)))
        if (isSameRuntimeInFlight) {
            runtimeLogCallback?.invoke(
                "SYSTEM",
                "[RUNTIME-CATALOG] SKIP_DUPLICATE_INFLIGHT (asset=${assetId.name}, file=${remoteFileNamePreview ?: existingFileNamePreview})"
            )
            return
        }
        activeJobs.remove(assetId)?.cancel()
        if (targetSlot != null && !activeExtractionSlots.add(targetSlot)) {
            val err = "Runtime slot ${targetSlot.label} extraction is already active. Concurrent extractions blocked."
            runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED (lock: $err)")
            val fail = (_assetsState.value[assetId] ?: ManagedVmAssetState(
                assetId = assetId,
                localFilePath = File(assetsDir, assetId.fileName).absolutePath,
                downloadUrl = assetId.defaultUrl,
                expectedSha256 = assetId.expectedSha256
            )).copy(
                phase = AssetDownloadPhase.ERROR,
                errorMessage = err,
                statusMessage = null
            )
            updateState(assetId, fail)
            onComplete?.invoke(fail)
            return
        }
        val remoteFileName = explicitUrlOverride?.substringAfterLast('/')?.substringBefore('?')
            ?.takeIf { it.isNotBlank() && (it.endsWith(".wcp") || it.endsWith(".xz") || it.endsWith(".zst") || it.endsWith(".gz") || it.endsWith(".zip")) }
        val actualFileName = remoteFileName ?: assetId.fileName
        val targetFile = File(assetsDir, actualFileName)
        val partFile = File(assetsDir, "$actualFileName.part")
        val rawCurrent = _assetsState.value[assetId] ?: ManagedVmAssetState(
            assetId = assetId,
            localFilePath = targetFile.absolutePath,
            downloadUrl = assetId.defaultUrl,
            expectedSha256 = assetId.expectedSha256
        )
        val current = if (rawCurrent.downloadUrl.contains("Pi-Apps-Coders.github.io", ignoreCase = true) ||
            rawCurrent.downloadUrl.contains("ryanfortner/box86-debs", ignoreCase = true)
        ) {
            rawCurrent.copy(downloadUrl = assetId.defaultUrl)
        } else rawCurrent

        updateState(
            assetId,
            current.copy(
                phase = AssetDownloadPhase.DOWNLOADING,
                errorMessage = null,
                statusMessage = "Connecting..."
            )
        )

        val job = scope.launch(Dispatchers.IO) {
            try {
                // Dedicated live Termux aarch64 Android Bionic sysroot provisioner
                if (assetId == VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64) {
                    val totalPkgs = WinlatorSysrootProvisioner.BIONIC_ARM64_SYSROOT_PACKAGES.size.toLong().coerceAtLeast(1L)
                    var pkgIndex = 0L
                    val provRes = WinlatorSysrootProvisioner.ensureBionicArm64SysrootProvisioned(context.filesDir) { status ->
                        val stepMatch = Regex("""\((\d+)/(\d+)\)""").find(status)
                        val curStep = stepMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
                        val totStep = stepMatch?.groupValues?.getOrNull(2)?.toLongOrNull() ?: totalPkgs
                        if (curStep != null) {
                            pkgIndex = curStep.coerceIn(0L, totStep)
                        }
                        updateState(
                            assetId,
                            current.copy(
                                downloadUrl = assetId.defaultUrl,
                                downloadedBytes = pkgIndex,
                                totalBytes = totStep,
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = status
                            )
                        )
                    }
                    if (provRes.isSuccess) {
                        WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(
                            context.filesDir,
                            context.applicationInfo?.nativeLibraryDir.orEmpty()
                        )
                        val fileCount = provRes.getOrDefault(0)
                        runCatching {
                            targetFile.writeText("bionic-arm64-sysroot:files=$fileCount\n")
                        }
                        val sha = computeFileSha256(targetFile)
                        val verifiedState = current.copy(
                            localFilePath = File(context.filesDir, "bionic_arm64_sysroot").absolutePath,
                            downloadUrl = assetId.defaultUrl,
                            downloadedBytes = totalPkgs,
                            totalBytes = totalPkgs,
                            computedSha256 = sha,
                            phase = AssetDownloadPhase.VERIFIED_READY,
                            errorMessage = null,
                            statusMessage = "Installed $fileCount Bionic ARM64 library files"
                        )
                        updateState(assetId, verifiedState)
                        onComplete?.invoke(verifiedState)
                    } else {
                        val err = provRes.exceptionOrNull()
                        if (err is CancellationException) throw err
                        val failState = current.copy(
                            phase = AssetDownloadPhase.ERROR,
                            errorMessage = err?.message ?: "Failed to provision Android Bionic ARM64 Sysroot",
                            statusMessage = null
                        )
                        updateState(assetId, failState)
                        onComplete?.invoke(failState)
                    }
                    return@launch
                }

                // Special live packages for codecs/vkd3d if triggered directly
                if (assetId == VmAssetId.GSTREAMER_CODECS_AMD64) {
                    val codecsDir = File(context.filesDir, "wine_codecs_amd64")
                    val res = WinlatorSysrootProvisioner.ensureWineCodecsAndDriversProvisioned(codecsDir) { msg ->
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                statusMessage = msg,
                                errorMessage = null
                            )
                        )
                    }
                    if (res.isSuccess) {
                        WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
                        targetFile.writeText("codecs:${res.getOrDefault(0)}\n")
                        val done = current.copy(
                            localFilePath = targetFile.absolutePath,
                            downloadedBytes = targetFile.length().coerceAtLeast(1L),
                            totalBytes = targetFile.length().coerceAtLeast(1L),
                            computedSha256 = computeFileSha256(targetFile),
                            phase = AssetDownloadPhase.VERIFIED_READY,
                            errorMessage = null,
                            statusMessage = null
                        )
                        updateState(assetId, done)
                        onComplete?.invoke(done)
                    } else {
                        WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
                        val fail = current.copy(
                            phase = AssetDownloadPhase.ERROR,
                            errorMessage = res.exceptionOrNull()?.message ?: "Codecs provisioning failed",
                            statusMessage = null
                        )
                        updateState(assetId, fail)
                        onComplete?.invoke(fail)
                    }
                    return@launch
                }

                val urlsToTry = if (!explicitUrlOverride.isNullOrBlank()) {
                    listOf(explicitUrlOverride.trim())
                } else when (assetId) {
                    VmAssetId.BOX64_ARM64_BINARY -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live Android Bionic Box64 catalogs..."
                            )
                        )
                        val resolved = resolveBox64LiveUrls()
                        if (resolved.isEmpty()) {
                            throw IOException("No live Android Bionic Box64 .wcp release found in Winlator catalogs")
                        }
                        resolved
                    }
                    VmAssetId.WINE_VANILLA_BIONIC_ROOTFS -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live Android Bionic Vanilla Wine 11 / 10 .wcp catalogs..."
                            )
                        )
                        val resolved = resolveVanillaWineBionicLiveUrls()
                        val candidates = (resolved + listOfNotNull(assetId.defaultUrl))
                            .map { it.trim() }
                            .filter {
                                (it.startsWith("http://") || it.startsWith("https://")) &&
                                    matchesRuntimeSlotMajorVersion(BionicWineRuntimeOption.VANILLA_WINE, it)
                            }
                            .distinct()
                            .take(6)
                        if (candidates.isEmpty()) {
                            throw IOException("No live Android Bionic Vanilla Wine x86_64 .wcp release found (Proton builds excluded)")
                        }
                        candidates
                    }
                    VmAssetId.WINE_BOX64_MINIMAL_ROOTFS -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live Android Bionic Proton 10 / 9.0 catalogs (excluding Proton 11)..."
                            )
                        )
                        val resolved = resolveProtonBionicLiveUrls(allowedMajors = setOf(10, 9))
                        val candidates = (resolved + listOfNotNull(assetId.defaultUrl))
                            .map { it.trim() }
                            .filter {
                                (it.startsWith("http://") || it.startsWith("https://")) &&
                                    matchesRuntimeSlotMajorVersion(BionicWineRuntimeOption.PROTON_9_0, it)
                            }
                            .distinct()
                        if (candidates.isEmpty()) {
                            throw IOException("No live Android Bionic Proton 10 / 9.0 x86_64 .wcp release found (Proton 11 builds excluded — pick a specific version or import a local .wcp)")
                        }
                        candidates
                    }
                    VmAssetId.FEX_EMU_ARM64_BINARY,
                    VmAssetId.FEXCORE_ARM64EC_DLL_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live FEXCore ARM64EC / WoW64 .wcp catalogs..."
                            )
                        )
                        val catalogFex = resolveLiveFexCoreWcpUrlsFromCatalogs()
                        val releaseFex = resolveGitHubReleaseAssetUrls(
                            repos = listOf(
                                "StevenMXZ/Winlator-Contents",
                                "The412Banner/Nightlies",
                                "Xnick417x/winlator-nightly-wcp",
                                "Arihany/WinlatorWCPHub",
                                "K11MCH1/Winlator101"
                            ),
                            perPage = 15,
                            maxResults = 10
                        ) { name -> isStrictFexCoreDllPackName(name) }
                        (catalogFex + releaseFex + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl))
                            .map { it.trim() }
                            .filter { (it.startsWith("http://") || it.startsWith("https://")) && !it.endsWith("contents.json", ignoreCase = true) }
                            .distinct()
                    }
                    VmAssetId.TURNIP_MESA_VK_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live AdrenoTools Turnip Vulkan releases..."
                            )
                        )
                        val resolved = resolveGitHubReleaseAssetUrls(
                            repos = listOf(
                                "StevenMXZ/Adreno-Tools-Drivers",
                                "The412Banner/Banners-Turnip",
                                "whitebelyash/AdrenoToolsDrivers",
                                "K11MCH1/AdrenoToolsDrivers"
                            ),
                            perPage = 12,
                            maxResults = 8
                        ) { name ->
                            val low = name.lowercase()
                            low.endsWith(".zip") &&
                                (low.contains("turnip") || low.contains("mesa") || low.contains("freedreno") || low.contains("adreno")) &&
                                !low.contains("source")
                        }
                        if (resolved.isEmpty()) {
                            throw IOException("No live AdrenoTools Turnip .zip release found on GitHub (check internet or GitHub API rate limit)")
                        }
                        resolved
                    }
                    VmAssetId.TURNIP_A8XX_ADRENO_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live Adreno 8xx (A8xx) Turnip Vulkan .so releases..."
                            )
                        )
                        val resolved = resolveGitHubReleaseAssetUrls(
                            repos = listOf(
                                "whitebelyash/AdrenoToolsDrivers",
                                "The412Banner/Banners-Turnip",
                                "StevenMXZ/Adreno-Tools-Drivers",
                                "K11MCH1/AdrenoToolsDrivers"
                            ),
                            perPage = 12,
                            maxResults = 8
                        ) { name ->
                            val low = name.lowercase()
                            low.endsWith(".zip") &&
                                (low.contains("a8xx") || low.contains("8xx") || low.contains("830") || low.contains("turnip")) &&
                                !low.contains("source")
                        }
                        if (resolved.isEmpty()) {
                            throw IOException("No live Turnip A8xx AdrenoTools .zip release found on GitHub")
                        }
                        resolved
                    }
                    VmAssetId.WINE_CORE_FONTS_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Resolving Core Windows Fonts (Liberation / Debian / DejaVu)..."
                            )
                        )
                        val liveLib = resolveGitHubReleaseAssetUrls(
                            repos = listOf("liberationfonts/liberation-fonts", "notofonts/latin-greek-cyrillic"),
                            perPage = 8,
                            maxResults = 6
                        ) { name ->
                            val low = name.lowercase()
                            !low.contains("source") &&
                                (low.contains("liberation") || low.contains("ttf") || low.contains("notosans")) &&
                                (low.endsWith(".tar.gz") || low.endsWith(".tar.xz") || low.endsWith(".zip"))
                        }
                        val debLib = resolveDebianPoolDebUrls(
                            packageNames = listOf("fonts-liberation2", "fonts-liberation", "fonts-dejavu-core")
                        )
                        (liveLib + debLib + listOfNotNull(assetId.defaultUrl))
                            .filterNot { it.endsWith("Packages.gz", ignoreCase = true) || it.endsWith("/releases", ignoreCase = true) }
                            .distinct()
                    }
                    VmAssetId.ZINK_MESA_GL_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live Mesa3D Windows OpenGL releases..."
                            )
                        )
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("pal1000/mesa-dist-win"),
                            perPage = 8,
                            maxResults = 6
                        ) { name ->
                            val low = name.lowercase()
                            low.startsWith("mesa3d-") &&
                                low.contains("release-msvc") &&
                                (low.endsWith(".7z") || low.endsWith(".zip"))
                        }
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.DXVK_NVAPI_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live DXVK-NVAPI GitHub releases..."
                            )
                        )
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("jp7677/dxvk-nvapi"),
                            perPage = 6,
                            maxResults = 4
                        ) { name ->
                            val low = name.lowercase()
                            low.startsWith("dxvk-nvapi-") && low.endsWith(".tar.gz")
                        }
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.D8VK_CNC_DDRAW_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying live CNC-DDraw GitHub releases..."
                            )
                        )
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("FunkyFr3sh/cnc-ddraw"),
                            perPage = 5,
                            maxResults = 4
                        ) { name ->
                            val low = name.lowercase()
                            low == "cnc-ddraw.zip" || (low.contains("cnc-ddraw") && low.endsWith(".zip"))
                        }
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FAUDIO_OPENAL_PACK -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Querying official OpenAL Soft binary releases..."
                            )
                        )
                        val live = resolveOpenAlSoftLiveUrls()
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.PROTON_11_X86_64_ROOTFS -> {
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf(
                                "GameNative/proton-wine",
                                "AndreVto/proton-wine",
                                "Arihany/WinlatorWCPHub",
                                "The412Banner/Nightlies",
                                "StevenMXZ/Winlator-Contents"
                            ),
                            perPage = 8,
                            maxResults = 6
                        ) { name ->
                            val low = name.lowercase()
                            val major = extractProtonMajorVersion(name)
                            low.contains("proton") &&
                                major != null && major >= 11 &&
                                low.contains("x86_64") &&
                                !low.contains("arm64ec") &&
                                !low.contains("arm64") &&
                                !low.contains("aarch64") &&
                                (low.endsWith(".wcp") || low.endsWith(".wcp.xz") || low.endsWith(".wcp.zst") || low.endsWith(".tar.xz"))
                        }
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl))
                            .filterNot { it.endsWith(".json", ignoreCase = true) }
                            .filter { matchesRuntimeSlotMajorVersion(BionicWineRuntimeOption.PROTON_11_X64, it) }
                            .distinct()
                    }
                    VmAssetId.PROTON_11_ARM64EC_ROOTFS -> {
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf(
                                "GameNative/proton-wine",
                                "AndreVto/proton-wine",
                                "Arihany/WinlatorWCPHub",
                                "The412Banner/Nightlies",
                                "K11MCH1/Winlator101"
                            ),
                            perPage = 8,
                            maxResults = 6
                        ) { name ->
                            val low = name.lowercase()
                            val major = extractProtonMajorVersion(name)
                            low.contains("proton") &&
                                major != null && major >= 11 &&
                                low.contains("arm64ec") &&
                                (low.endsWith(".wcp") || low.endsWith(".wcp.xz") || low.endsWith(".wcp.zst") || low.endsWith(".tar.xz"))
                        }
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl))
                            .filterNot { it.endsWith(".json", ignoreCase = true) }
                            .filter { matchesRuntimeSlotMajorVersion(BionicWineRuntimeOption.PROTON_11_ARM64EC, it) }
                            .distinct()
                    }
                    VmAssetId.DXVK_SAREK_PACK -> {
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("pythonlover02/DXVK-Sarek"),
                            perPage = 6,
                            maxResults = 4
                        ) { name ->
                            val low = name.lowercase()
                            low.contains("sarek") && (low.endsWith(".tar.gz") || low.endsWith(".tar.xz")) && !low.contains("async-source")
                        }
                        (live + listOfNotNull(assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.D7VK_PACK -> {
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("WinterSnowfall/d7vk"),
                            perPage = 6,
                            maxResults = 4
                        ) { name ->
                            val low = name.lowercase()
                            low.contains("d7vk") && (low.endsWith(".tar.gz") || low.endsWith(".zip") || low.endsWith(".tar.xz"))
                        }
                        (live + listOfNotNull(assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.DXVK_GPLASYNC_PACK -> {
                        val liveFallback = resolveGitHubReleaseAssetUrls(
                            repos = listOf("doitsujin/dxvk"),
                            perPage = 5,
                            maxResults = 3
                        ) { name ->
                            val low = name.lowercase()
                            low.startsWith("dxvk-") && low.endsWith(".tar.gz") && !low.contains("native")
                        }
                        (listOfNotNull(assetId.defaultUrl) + liveFallback + listOfNotNull(assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.DXVK_VULKAN_D3D_PACK -> {
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("doitsujin/dxvk"),
                            perPage = 5,
                            maxResults = 3
                        ) { name ->
                            val low = name.lowercase()
                            low.startsWith("dxvk-") && low.endsWith(".tar.gz") && !low.contains("native")
                        }
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.VKD3D_PROTON_DX12 -> {
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("HansKristian-Work/vkd3d-proton"),
                            perPage = 5,
                            maxResults = 3
                        ) { name ->
                            val low = name.lowercase()
                            low.startsWith("vkd3d-proton-") && low.endsWith(".tar.zst")
                        }
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.DXVK_LEGACY_1103_PACK -> {
                        val live = resolveGitHubReleaseAssetUrls(
                            repos = listOf("doitsujin/dxvk"),
                            perPage = 12,
                            maxResults = 3
                        ) { name ->
                            val low = name.lowercase()
                            low.startsWith("dxvk-1.") && low.endsWith(".tar.gz") && !low.contains("native")
                        }
                        (listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl) + live).distinct()
                    }
                    VmAssetId.BOX86_ARM32_WOW64_BINARY -> {
                        updateState(
                            assetId,
                            current.copy(
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = null,
                                statusMessage = "Resolving Box86 ARM32 package mirrors..."
                            )
                        )
                        val live = resolveBox86LiveUrls()
                        val candidates = (live + listOfNotNull(
                            assetId.defaultUrl,
                            assetId.fallbackUrl,
                            "https://raw.githubusercontent.com/xDoge26/proot-setup/main/Packages/box86-android_0.3.0-1_armhf.deb",
                            "https://github.com/xDoge26/proot-setup/raw/main/Packages/box86-android_0.3.0-1_armhf.deb"
                        )).map { it.trim() }.filter { url ->
                            url.isNotBlank() &&
                                !url.contains("Pi-Apps-Coders.github.io", ignoreCase = true)
                        }.distinct()
                        candidates
                    }
                    VmAssetId.WINE_MONO_PACKAGE -> {
                        val live = resolveWineMonoLiveUrls()
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.WINE_GECKO_PACKAGE -> {
                        val live = resolveWineGeckoLiveUrls(isX64 = true)
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.WINE_GECKO_X86_PACKAGE -> {
                        val live = resolveWineGeckoLiveUrls(isX64 = false)
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.UBUNTU_DESKTOP_ARM64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.ubuntu.com/releases/24.04/release/",
                            Regex("""ubuntu-24\.04(?:\.[0-9]+)?-desktop-arm64\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.UBUNTU_DESKTOP_X64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://releases.ubuntu.com/24.04/",
                            Regex("""ubuntu-24\.04(?:\.[0-9]+)?-desktop-amd64\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.XUBUNTU_2404_X64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.ubuntu.com/xubuntu/releases/24.04/release/",
                            Regex("""xubuntu-24\.04(?:\.[0-9]+)?-desktop-amd64\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.LUBUNTU_2404_X64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.ubuntu.com/lubuntu/releases/24.04/release/",
                            Regex("""lubuntu-24\.04(?:\.[0-9]+)?-desktop-amd64\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.AVF_MICRODROID_UBUNTU_PVM -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/",
                            Regex("""ubuntu-base-24\.04(?:\.[0-9]+)?-base-arm64\.tar\.gz""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.DEBIAN_LIVE_LXQT_X64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.debian.org/debian-cd/current-live/amd64/iso-hybrid/",
                            Regex("""debian-live-[0-9.]+-amd64-lxqt\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.DEBIAN_LIVE_XFCE_X64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.debian.org/debian-cd/current-live/amd64/iso-hybrid/",
                            Regex("""debian-live-[0-9.]+-amd64-xfce\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.KALI_LINUX_ARM64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.kali.org/current/",
                            Regex("""kali-linux-[0-9.]+-installer-arm64\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.KALI_LIVE_X64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://cdimage.kali.org/current/",
                            Regex("""kali-linux-[0-9.]+-live-amd64\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.ALPINE_VIRT_ARM64_ISO -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/",
                            Regex("""alpine-virt-[0-9.]+-aarch64\.iso""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.ALPINE_NOCLOUD_ARM64_QCOW2 -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/cloud/",
                            Regex("""nocloud_alpine-[0-9.]+-aarch64-uefi-tiny-r[0-9]+\.qcow2""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.AVF_MICRODROID_ALPINE_PVM -> {
                        val live = resolveLiveDirectoryAssetUrls(
                            "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/",
                            Regex("""alpine-minirootfs-[0-9.]+-aarch64\.tar\.gz""", RegexOption.IGNORE_CASE)
                        )
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FEDORA_LXQT_ARM64_ISO -> {
                        val live = resolveFedoraLatestArm64Urls("Spins", "iso", Regex("""Fedora-LXQt-Live[^"']*aarch64[^"']*\.iso""", RegexOption.IGNORE_CASE))
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FEDORA_XFCE_ARM64_ISO -> {
                        val live = resolveFedoraLatestArm64Urls("Spins", "iso", Regex("""Fedora-Xfce-Live[^"']*aarch64[^"']*\.iso""", RegexOption.IGNORE_CASE))
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FEDORA_KDE_PLASMA_ARM64_ISO -> {
                        val live = resolveFedoraLatestArm64Urls("KDE", "iso", Regex("""Fedora-KDE[^"']*Live[^"']*aarch64[^"']*\.iso""", RegexOption.IGNORE_CASE)) +
                            resolveFedoraLatestArm64Urls("Spins", "iso", Regex("""Fedora-KDE[^"']*Live[^"']*aarch64[^"']*\.iso""", RegexOption.IGNORE_CASE))
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FEDORA_WORKSTATION_ARM64_ISO -> {
                        val live = resolveFedoraLatestArm64Urls("Workstation", "iso", Regex("""Fedora-Workstation-Live[^"']*aarch64[^"']*\.iso""", RegexOption.IGNORE_CASE))
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FEDORA_CLOUD_BASE_ARM64_QCOW2 -> {
                        val live = resolveFedoraLatestArm64Urls("Cloud", "images", Regex("""Fedora-Cloud-Base-Generic[^"']*aarch64\.qcow2""", RegexOption.IGNORE_CASE))
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FREEBSD_14_X64_ISO -> {
                        val live = resolveFreeBsdLiveUrls(isArm64Qcow2 = false)
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    VmAssetId.FREEBSD_14_ARM64_QCOW2 -> {
                        val live = resolveFreeBsdLiveUrls(isArm64Qcow2 = true)
                        (live + listOfNotNull(assetId.defaultUrl, assetId.fallbackUrl)).distinct()
                    }
                    else -> buildList {
                        val rawPrimary = current.downloadUrl.ifBlank { assetId.defaultUrl }
                        val primary = if (rawPrimary.contains("Pi-Apps-Coders.github.io", ignoreCase = true) ||
                            rawPrimary.contains("ryanfortner/box86-debs", ignoreCase = true)
                        ) {
                            assetId.defaultUrl
                        } else rawPrimary
                        add(primary)
                        assetId.fallbackUrl?.takeIf { it.isNotBlank() && it != primary }?.let { add(it) }
                    }
                }

                var lastError: Throwable? = null
                var downloadedOk = false
                var extractionFailures = 0
                val maxExtractionFailures = 4
                var abortRetryLoop = false

                for ((urlIdx, url) in urlsToTry.withIndex()) {
                    val isMultiCandidate = urlsToTry.size > 1
                    val assetLabel = url.substringAfterLast('/').substringBefore('?').ifBlank { assetId.fileName }
                    val mirrorStatusLabel = if (isMultiCandidate) {
                        "Downloading $assetLabel (${urlIdx + 1}/${urlsToTry.size})..."
                    } else null
                    try {
                        val canResume = resumeIfPossible && !isMultiCandidate
                        val existingBytes = if (canResume && partFile.exists()) partFile.length() else 0L
                        if (!canResume && partFile.exists()) {
                            partFile.delete()
                        }
                        if (isMultiCandidate) {
                            updateState(
                                assetId,
                                current.copy(
                                    downloadUrl = url,
                                    downloadedBytes = 0L,
                                    totalBytes = -1L,
                                    phase = AssetDownloadPhase.DOWNLOADING,
                                    errorMessage = null,
                                    statusMessage = mirrorStatusLabel
                                )
                            )
                        }
                        val reqBuilder = Request.Builder()
                            .url(url)
                            .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                        if (existingBytes > 0L) {
                            reqBuilder.header("Range", "bytes=$existingBytes-")
                        }

                        var resp = executeWithManualRedirects(reqBuilder.build())
                        if (resp.code == 416 && existingBytes > 0L) {
                            val cr = resp.header("Content-Range").orEmpty()
                            val serverTotal = cr.substringAfter('/', "").toLongOrNull()
                            resp.close()
                            if (serverTotal != null && serverTotal > 0L && existingBytes == serverTotal) {
                                // Already downloaded in full
                                resp = executeWithManualRedirects(
                                    Request.Builder()
                                        .url(url)
                                        .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                                        .head()
                                        .build()
                                )
                            } else {
                                runCatching { partFile.delete() }
                                resp = executeWithManualRedirects(
                                    Request.Builder()
                                        .url(url)
                                        .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                                        .build()
                                )
                            }
                        }

                        resp.use { activeResp ->
                            if (!activeResp.isSuccessful && activeResp.code != 206) {
                                throw IOException("HTTP ${activeResp.code} downloading ${assetId.fileName}")
                            }
                            val contentType = activeResp.header("Content-Type").orEmpty().lowercase()
                            if (contentType.contains("text/html")) {
                                throw IOException("Mirror returned HTML webpage instead of ${assetId.fileName}")
                            }
                            if (activeResp.request.method.equals("HEAD", ignoreCase = true) && partFile.isFile && partFile.length() > 0L) {
                                // Already completed from HTTP 416 exact-size match
                            } else {
                                val body = activeResp.body ?: throw IOException("Empty HTTP response for ${assetId.fileName}")
                                val appendMode = activeResp.code == 206 && existingBytes > 0L && partFile.isFile
                                val contentLen = body.contentLength()
                                val totalBytes = ResumableHttpDownloader.parseTotalLengthFromResponse(
                                    contentRange = activeResp.header("Content-Range"),
                                    segmentLength = contentLen,
                                    appendMode = appendMode,
                                    existingBytes = existingBytes
                                )

                                var written = if (appendMode) existingBytes else 0L
                                if (!appendMode && partFile.exists()) partFile.delete()
                                partFile.parentFile?.mkdirs()

                                RandomAccessFile(partFile, "rw").use { raf ->
                                    if (appendMode) {
                                        raf.seek(existingBytes)
                                    } else {
                                        raf.setLength(0L)
                                    }
                                    val buf = ByteArray(64 * 1024)
                                    var lastEmitMs = 0L
                                    body.byteStream().use { input ->
                                        while (true) {
                                            val read = input.read(buf)
                                            if (read <= 0) break
                                            raf.write(buf, 0, read)
                                            written += read
                                            val now = System.currentTimeMillis()
                                            if (now - lastEmitMs >= 150L) {
                                                lastEmitMs = now
                                                updateState(
                                                    assetId,
                                                    current.copy(
                                                        downloadUrl = url,
                                                        downloadedBytes = written,
                                                        totalBytes = totalBytes,
                                                        phase = AssetDownloadPhase.DOWNLOADING,
                                                        errorMessage = null,
                                                        statusMessage = mirrorStatusLabel
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                                if (totalBytes > 0L && written != totalBytes) {
                                    throw IOException("Incomplete download for ${assetId.fileName}: received $written of $totalBytes bytes")
                                }
                            }

                            validateDownloadedArchivePayload(partFile, assetId.fileName)?.let { badReason ->
                                runCatching { partFile.delete() }
                                throw IOException(badReason)
                            }

                            if (targetFile.exists()) targetFile.delete()
                            if (!partFile.renameTo(targetFile)) {
                                partFile.copyTo(targetFile, overwrite = true)
                                partFile.delete()
                            }

                            val magic = detectArchiveFormat(targetFile)
                            val remoteName = url.substringAfterLast('/').substringBefore('?').ifBlank { targetFile.name }
                            runtimeLogCallback?.invoke(
                                "SYSTEM",
                                "[RUNTIME-CATALOG] DOWNLOAD_OK (file=$remoteName, bytes=${targetFile.length()}, magic=${magic.description})"
                            )

                            updateState(
                                assetId,
                                current.copy(
                                    localFilePath = targetFile.absolutePath,
                                    downloadUrl = url,
                                    downloadedBytes = targetFile.length(),
                                    totalBytes = targetFile.length().coerceAtLeast(1L),
                                    phase = AssetDownloadPhase.VERIFYING_SHA256,
                                    errorMessage = null,
                                    statusMessage = "Extracting & verifying..."
                                )
                            )

                            val computedSha = computeFileSha256(targetFile)
                            val expectedSha = current.expectedSha256.trim().lowercase()
                            if (expectedSha.isNotEmpty() && !computedSha.equals(expectedSha, ignoreCase = true)) {
                                val mismatch = current.copy(
                                    localFilePath = targetFile.absolutePath,
                                    downloadUrl = url,
                                    downloadedBytes = targetFile.length(),
                                    totalBytes = targetFile.length(),
                                    computedSha256 = computedSha,
                                    phase = AssetDownloadPhase.HASH_MISMATCH,
                                    errorMessage = "SHA-256 mismatch (expected ${expectedSha.take(12)}..., got ${computedSha.take(12)}...)",
                                    statusMessage = null
                                )
                                updateState(assetId, mismatch)
                                onComplete?.invoke(mismatch)
                                downloadedOk = true
                                return@use
                            }

                            try {
                                postProcessDownloadedAsset(assetId, targetFile, explicitVersionLabel ?: remoteName)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (ex: Throwable) {
                                runCatching { targetFile.delete() }
                                extractionFailures++
                                lastError = ex
                                val msg = ex.message.orEmpty()
                                val isMislabeledArch = msg.contains("Rejected ARM64", ignoreCase = true) ||
                                    msg.contains("Rejected x86_64", ignoreCase = true)
                                val displayMsg = if (isMislabeledArch && urlIdx >= urlsToTry.lastIndex) {
                                    "$msg — the upstream archive '$remoteName' appears mislabeled. Pick another release version or use the matching architecture slot."
                                } else {
                                    msg
                                }
                                if (displayMsg != msg) {
                                    lastError = java.io.IOException(displayMsg, ex)
                                }
                                runtimeLogCallback?.invoke(
                                    "STDERR",
                                    "[RUNTIME-CATALOG] REJECTED_MIRROR (${urlIdx + 1}/${urlsToTry.size}, $remoteName): $displayMsg"
                                )
                                val isFatalDiskError = msg.contains("No space left", ignoreCase = true) ||
                                    msg.contains("ENOSPC", ignoreCase = true) ||
                                    msg.contains("already active", ignoreCase = true)
                                if (isFatalDiskError || extractionFailures >= maxExtractionFailures || urlIdx >= urlsToTry.lastIndex) {
                                    abortRetryLoop = true
                                } else {
                                    updateState(
                                        assetId,
                                        current.copy(
                                            downloadUrl = url,
                                            downloadedBytes = 0L,
                                            totalBytes = -1L,
                                            phase = AssetDownloadPhase.DOWNLOADING,
                                            errorMessage = null,
                                            statusMessage = "Mirror ${urlIdx + 1}/${urlsToTry.size} incompatible — trying next..."
                                        )
                                    )
                                }
                                return@use
                            }

                            val finalPath = when (assetId) {
                                VmAssetId.WINE_VANILLA_BIONIC_ROOTFS -> {
                                    Box64WineRootfsHelper.setInstalledVersionLabel(
                                        context,
                                        BionicWineRuntimeOption.VANILLA_WINE,
                                        explicitVersionLabel ?: url.substringAfterLast('/').substringBefore('?')
                                    )
                                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.VANILLA_WINE).absolutePath
                                }
                                VmAssetId.WINE_BOX64_MINIMAL_ROOTFS -> {
                                    Box64WineRootfsHelper.setInstalledVersionLabel(
                                        context,
                                        BionicWineRuntimeOption.PROTON_9_0,
                                        explicitVersionLabel ?: url.substringAfterLast('/').substringBefore('?')
                                    )
                                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.PROTON_9_0).absolutePath
                                }
                                VmAssetId.PROTON_11_X86_64_ROOTFS -> {
                                    Box64WineRootfsHelper.setInstalledVersionLabel(
                                        context,
                                        BionicWineRuntimeOption.PROTON_11_X64,
                                        explicitVersionLabel ?: url.substringAfterLast('/').substringBefore('?')
                                    )
                                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.PROTON_11_X64).absolutePath
                                }
                                VmAssetId.PROTON_11_ARM64EC_ROOTFS -> {
                                    Box64WineRootfsHelper.setInstalledVersionLabel(
                                        context,
                                        BionicWineRuntimeOption.PROTON_11_ARM64EC,
                                        explicitVersionLabel ?: url.substringAfterLast('/').substringBefore('?')
                                    )
                                    Box64WineRootfsHelper.runtimeDir(context.filesDir, BionicWineRuntimeOption.PROTON_11_ARM64EC).absolutePath
                                }
                                else -> targetFile.absolutePath
                            }

                            val verified = current.copy(
                                localFilePath = finalPath,
                                downloadUrl = url,
                                downloadedBytes = targetFile.length(),
                                totalBytes = targetFile.length().coerceAtLeast(1L),
                                computedSha256 = computedSha,
                                phase = AssetDownloadPhase.VERIFIED_READY,
                                errorMessage = null,
                                statusMessage = null
                            )
                            updateState(assetId, verified)
                            onComplete?.invoke(verified)
                            downloadedOk = true
                        }
                        if (downloadedOk || abortRetryLoop) break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Throwable) {
                        lastError = e
                    }
                }

                if (!downloadedOk) {
                    val err = formatUserFriendlyDownloadError(lastError, assetId)
                    runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED (download: $err)")
                    val fail = current.copy(
                        phase = AssetDownloadPhase.ERROR,
                        errorMessage = err,
                        statusMessage = null
                    )
                    updateState(assetId, fail)
                    onComplete?.invoke(fail)
                }
            } catch (_: CancellationException) {
                // Handled by pauseDownload / cancelDownload
            } catch (t: Throwable) {
                val err = formatUserFriendlyDownloadError(t, assetId)
                runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED ($err)")
                val fail = current.copy(
                    phase = AssetDownloadPhase.ERROR,
                    errorMessage = err,
                    statusMessage = null
                )
                updateState(assetId, fail)
                onComplete?.invoke(fail)
            } finally {
                targetSlot?.let { activeExtractionSlots.remove(it) }
                activeJobs.remove(assetId)
            }
        }
        activeJobs[assetId] = job
    }

    private fun extractAndVerifyBionicWineRootfs(
        archiveFile: File,
        runtimeOption: BionicWineRuntimeOption,
        explicitUserChoice: Boolean = (runtimeOption == BionicWineRuntimeOption.VANILLA_WINE),
        slotLockAlreadyAcquired: Boolean = false,
        versionHint: String? = null
    ): File {
        val acquiredHere = if (!slotLockAlreadyAcquired) {
            if (!activeExtractionSlots.add(runtimeOption)) {
                throw IOException("Runtime slot ${runtimeOption.label} extraction is already active. Concurrent extractions blocked.")
            }
            true
        } else false
        val wineBase = File(context.filesDir, "wine_rootfs").apply { mkdirs() }
        runCatching { File(wineBase, "wine-9.21-amd64-wow64").deleteRecursively() }

        val stageDir = File(wineBase, "${runtimeOption.dirName}_staging_${System.currentTimeMillis()}").apply {
            if (exists()) runCatching { deleteRecursively() }
            mkdirs()
        }
        val destDir = Box64WineRootfsHelper.runtimeDir(context.filesDir, runtimeOption)
        try {
            val isX64SlotPrecheck = runtimeOption == BionicWineRuntimeOption.VANILLA_WINE ||
                runtimeOption == BionicWineRuntimeOption.PROTON_9_0 ||
                runtimeOption == BionicWineRuntimeOption.PROTON_11_X64
            val archiveNameLow = archiveFile.name.lowercase()
            if (isX64SlotPrecheck && (archiveNameLow.contains("arm64ec") || archiveNameLow.contains("aarch64"))) {
                throw IOException("Rejected ARM64 / ARM64EC archive '${archiveFile.name}' before extraction for x86_64 slot '${runtimeOption.label}'")
            }
            if (runtimeOption == BionicWineRuntimeOption.PROTON_11_ARM64EC &&
                (archiveNameLow.contains("x86_64") || archiveNameLow.contains("amd64")) &&
                !archiveNameLow.contains("arm64ec")
            ) {
                throw IOException("Rejected x86_64 archive '${archiveFile.name}' before extraction for ARM64EC slot '${runtimeOption.label}'")
            }
            unpackArchiveToDirectory(archiveFile, stageDir)

            val detectedRoot = Box64WineRootfsHelper.findTrueWineRoot(stageDir, maxDepth = 4)
            WineEngineFutureGuard.ensureWine64Alias(detectedRoot)

            // Reject mismatched Proton/Vanilla major versions before touching the live slot
            val profileVersion = runCatching {
                val pFile = File(detectedRoot, "profile.json").takeIf { it.isFile }
                    ?: File(stageDir, "profile.json").takeIf { it.isFile }
                if (pFile != null) {
                    val obj = JSONObject(pFile.readText())
                    listOf(obj.optString("type", ""), obj.optString("versionName", ""), obj.optString("description", ""))
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                } else ""
            }.getOrDefault("")
            val combinedVersionHint = listOfNotNull(versionHint, profileVersion, archiveFile.name)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            detectSlotVersionMismatch(runtimeOption, combinedVersionHint)?.let { mismatchErr ->
                runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED (version_mismatch: $mismatchErr)")
                stageDir.deleteRecursively()
                throw IOException(mismatchErr)
            }

            WineRuntimeElfValidator.inspectWinePackCompatibility(detectedRoot).getOrThrow()

            val rawProfileJson = runCatching {
                val pFile = File(detectedRoot, "profile.json").takeIf { it.isFile }
                    ?: File(stageDir, "profile.json").takeIf { it.isFile }
                pFile?.readText()
            }.getOrNull()
            val archReport = WineEngineFutureGuard.inspectWineArchiveArch(detectedRoot, rawProfileJson)
            runtimeLogCallback?.invoke("SYSTEM", "${archReport.summary} | archive=${archiveFile.name}")
            val isX64Slot = runtimeOption == BionicWineRuntimeOption.VANILLA_WINE ||
                runtimeOption == BionicWineRuntimeOption.PROTON_9_0 ||
                runtimeOption == BionicWineRuntimeOption.PROTON_11_X64
            if (isX64Slot && archReport.effectiveArch == "ARM64" && !archReport.hasX64Dirs) {
                val err = "Rejected ARM64 / ARM64EC binaries in x86_64 runtime slot '${runtimeOption.label}' (detected wineArch=ARM64, ${archReport.summary})"
                runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED (extraction: $err)")
                stageDir.deleteRecursively()
                throw IOException(err)
            }
            if (runtimeOption == BionicWineRuntimeOption.PROTON_11_ARM64EC && archReport.effectiveArch == "x86_64") {
                val err = "Rejected x86_64 binaries in ARM64EC runtime slot '${runtimeOption.label}' (detected wineArch=x86_64, ${archReport.summary})"
                runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED (extraction: $err)")
                stageDir.deleteRecursively()
                throw IOException(err)
            }

            if (!Box64WineRootfsHelper.hasRealWineElfBinaries(detectedRoot, runtimeOption)) {
                val extractedFiles = stageDir.walkTopDown().filter { it.isFile }.count()
                val topLevel = stageDir.listFiles()?.take(10)?.map { it.name } ?: emptyList()
                val binDir = File(detectedRoot, "bin")
                val binEntries = binDir.listFiles()?.map { it.name } ?: emptyList()
                val testWine = File(binDir, "wine").takeIf { it.exists() } ?: File(binDir, "wine64")
                val wineExists = testWine.exists()
                val wineIsSymlink = runCatching { java.nio.file.Files.isSymbolicLink(testWine.toPath()) }.getOrDefault(false)
                val wineSize = runCatching { testWine.length() }.getOrDefault(-1L)
                val magicHex = if (wineExists) {
                    runCatching {
                        testWine.inputStream().use { s ->
                            val b = ByteArray(4)
                            val n = s.read(b)
                            b.take(maxOf(0, n)).joinToString("") { "%02X".format(it) }
                        }
                    }.getOrDefault("none")
                } else "none"
                val machine = WineEngineFutureGuard.getElfMachine(testWine)
                val eMachineStr = WineEngineFutureGuard.getElfMachineName(machine)
                val ptInterpStr = WineRuntimeElfValidator.readElfInterpreter(testWine) ?: "none"
                val diag = "extractedFiles=$extractedFiles topLevel=$topLevel binEntries=$binEntries wineCheck=(exists=$wineExists, isSymlink=$wineIsSymlink, size=$wineSize, magicHex=$magicHex, eMachine=$eMachineStr, ptInterp=$ptInterpStr)"
                val err = "Archive ${archiveFile.name} did not contain valid Android Bionic wine/wine64 ELF binaries in root '${detectedRoot.name}': $diag"
                runtimeLogCallback?.invoke("SYSTEM", "[RUNTIME-CATALOG] FAILED ($err)")
                stageDir.deleteRecursively()
                throw IOException(err)
            }

            val validationRes = Box64WineRootfsHelper.validateStagedWineRootfs(detectedRoot, runtimeOption)
            if (validationRes.isFailure) {
                val err = validationRes.exceptionOrNull()?.message ?: "Staging validation failed"
                android.util.Log.e("SnapVM", "[WINE-STAGING-ERROR] $err — preserving existing live slot at ${destDir.absolutePath}")
                stageDir.deleteRecursively()
                throw IOException(err)
            }

            if (destDir.exists()) runCatching { destDir.deleteRecursively() }
            if (detectedRoot != stageDir) {
                if (!detectedRoot.renameTo(destDir)) {
                    destDir.mkdirs()
                    detectedRoot.copyRecursively(destDir, overwrite = true)
                }
            } else {
                if (!stageDir.renameTo(destDir)) {
                    destDir.mkdirs()
                    stageDir.copyRecursively(destDir, overwrite = true)
                }
            }

            WineEngineFutureGuard.ensureWine64Alias(destDir)

            destDir.walkTopDown()
                .filter { it.isDirectory && it.name == "x86_64-linux-gnu" }
                .forEach { runCatching { it.deleteRecursively() } }

            destDir.walkTopDown()
                .filter { it.isFile && (it.parentFile?.name == "bin" || it.name.endsWith(".so")) }
                .forEach { runCatching { it.setExecutable(true, false) } }

            val activeWine = File(destDir, "bin/wine").takeIf { it.isFile } ?: File(destDir, "bin/wine64")
            val machine = WineEngineFutureGuard.getElfMachine(activeWine)
            runtimeLogCallback?.invoke(
                "SYSTEM",
                "[RUNTIME-CATALOG] EXTRACT_OK (root=${destDir.name}, bin=${activeWine.name}, e_machine=${WineEngineFutureGuard.getElfMachineName(machine)})"
            )

            if (runtimeOption == BionicWineRuntimeOption.VANILLA_WINE || explicitUserChoice) {
                Box64WineRootfsHelper.setSelectedBionicRuntime(
                    context = context,
                    option = runtimeOption,
                    explicitUserChoice = explicitUserChoice
                )
            } else if (!Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, BionicWineRuntimeOption.VANILLA_WINE)) {
                Box64WineRootfsHelper.setSelectedBionicRuntime(
                    context = context,
                    option = runtimeOption,
                    explicitUserChoice = false
                )
            }
            WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
            return destDir
        } catch (t: Throwable) {
            runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED (extraction: ${t.message})")
            throw t
        } finally {
            if (acquiredHere) {
                activeExtractionSlots.remove(runtimeOption)
            }
            if (stageDir.exists()) {
                runCatching { stageDir.deleteRecursively() }
            }
        }
    }

    fun downloadRuntimeReleaseVersion(
        release: WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption,
        forceRedownload: Boolean = false,
        onComplete: ((ManagedVmAssetState) -> Unit)? = null
    ) {
        val currentState = _assetsState.value[release.assetId]
        val archiveFile = File(assetsDir, release.fileName.ifBlank { release.assetId.fileName })
        val fallbackArchiveFile = File(assetsDir, release.assetId.fileName)
        val archiveExistsOnDisk = (archiveFile.isFile && archiveFile.length() > 1024L) ||
            (fallbackArchiveFile.isFile && fallbackArchiveFile.length() > 1024L)
        val rootfsReady = Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, release.targetSlot)
        val installedLabel = Box64WineRootfsHelper.getInstalledVersionLabel(context, release.targetSlot)
        when (
            evaluateRuntimeDownloadGuard(
                currentPhase = currentState?.phase,
                currentDownloadUrl = currentState?.downloadUrl,
                requestedDownloadUrl = release.downloadUrl,
                isJobActive = activeJobs[release.assetId]?.isActive == true,
                isSlotExtracting = activeExtractionSlots.contains(release.targetSlot),
                requestedFileName = release.fileName,
                archiveExistsOnDisk = archiveExistsOnDisk,
                rootfsAlreadyReady = rootfsReady,
                installedVersionLabel = installedLabel,
                requestedVersionLabel = release.versionLabel,
                forceRedownload = forceRedownload
            )
        ) {
            RuntimeDownloadGuardDecision.SKIP_IN_FLIGHT -> {
                runtimeLogCallback?.invoke(
                    "SYSTEM",
                    "[RUNTIME-CATALOG] SKIP_DUPLICATE_INFLIGHT (slot=${release.targetSlot.label}, asset=${release.assetId.name}, file=${release.fileName})"
                )
                return
            }
            RuntimeDownloadGuardDecision.SKIP_ALREADY_ACTIVATED -> {
                runtimeLogCallback?.invoke(
                    "SYSTEM",
                    "[RUNTIME-CATALOG] SKIP_ALREADY_ACTIVE (slot=${release.targetSlot.label}, version=${release.versionLabel}, file=${release.fileName})"
                )
                Box64WineRootfsHelper.setSelectedBionicRuntime(
                    context = context,
                    option = release.targetSlot,
                    explicitUserChoice = true
                )
                Box64WineRootfsHelper.setInstalledVersionLabel(
                    context = context,
                    option = release.targetSlot,
                    versionLabel = release.versionLabel
                )
                val readyState = (currentState ?: ManagedVmAssetState(
                    assetId = release.assetId,
                    localFilePath = archiveFile.absolutePath,
                    downloadUrl = release.downloadUrl,
                    expectedSha256 = release.assetId.expectedSha256
                )).copy(phase = AssetDownloadPhase.VERIFIED_READY, errorMessage = null)
                onComplete?.invoke(readyState)
                return
            }
            RuntimeDownloadGuardDecision.PROCEED -> Unit
        }
        val mismatch = detectSlotVersionMismatch(release.targetSlot, "${release.versionLabel} ${release.fileName}")
        if (mismatch != null) {
            runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] BLOCKED_SLOT_ROUTE ($mismatch)")
            val blocked = (currentState ?: ManagedVmAssetState(
                assetId = release.assetId,
                localFilePath = File(assetsDir, release.assetId.fileName).absolutePath,
                downloadUrl = release.downloadUrl,
                expectedSha256 = release.assetId.expectedSha256
            )).copy(
                phase = AssetDownloadPhase.ERROR,
                errorMessage = mismatch,
                statusMessage = null
            )
            onComplete?.invoke(blocked)
            return
        }
        val expectedArch = if (release.targetSlot == BionicWineRuntimeOption.PROTON_11_ARM64EC) "ARM64 / ARM64EC" else "x86_64"
        val tab = release.track.title
        runtimeLogCallback?.invoke("SYSTEM", "[RUNTIME-CATALOG] SLOT_ROUTE (tab=$tab, targetSlot=${release.targetSlot.label}, expectedArch=$expectedArch, asset=${release.assetId.name})")

        downloadAsset(
            assetId = release.assetId,
            resumeIfPossible = false,
            onComplete = { state ->
                if (state.phase == AssetDownloadPhase.VERIFIED_READY) {
                    Box64WineRootfsHelper.setSelectedBionicRuntime(
                        context = context,
                        option = release.targetSlot,
                        explicitUserChoice = true
                    )
                    Box64WineRootfsHelper.setInstalledVersionLabel(
                        context = context,
                        option = release.targetSlot,
                        versionLabel = release.versionLabel
                    )
                } else if (state.phase == AssetDownloadPhase.ERROR) {
                    val err = state.errorMessage ?: "Unknown error"
                    runtimeLogCallback?.invoke("STDERR", "[RUNTIME-CATALOG] FAILED (download: $err)")
                }
                onComplete?.invoke(state)
            },
            explicitUrlOverride = release.downloadUrl,
            explicitVersionLabel = release.versionLabel
        )
    }

    suspend fun importLocalWineWcpArchive(
        uri: android.net.Uri,
        targetRuntime: BionicWineRuntimeOption = BionicWineRuntimeOption.VANILLA_WINE
    ): Result<File> = withContext(Dispatchers.IO) {
        val assetId = when (targetRuntime) {
            BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
            BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
            BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
            BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
        }
        val current = _assetsState.value[assetId] ?: ManagedVmAssetState(
            assetId = assetId,
            localFilePath = File(assetsDir, assetId.fileName).absolutePath,
            downloadUrl = assetId.defaultUrl,
            expectedSha256 = assetId.expectedSha256
        )
        updateState(
            assetId,
            current.copy(
                phase = AssetDownloadPhase.VERIFYING_SHA256,
                errorMessage = null,
                statusMessage = "Importing local ${targetRuntime.label} archive..."
            )
        )
        runCatching {
            val destArchive = File(assetsDir, assetId.fileName)
            val tmpArchive = File(assetsDir, "${assetId.fileName}.import_tmp")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmpArchive).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: throw IOException("Unable to open selected Wine archive stream")
                if (tmpArchive.length() <= 1024L) {
                    throw IOException("Selected Wine archive is empty or corrupted")
                }
                val installedDir = extractAndVerifyBionicWineRootfs(
                    archiveFile = tmpArchive,
                    runtimeOption = targetRuntime,
                    explicitUserChoice = true
                )
                if (destArchive.exists()) destArchive.delete()
                tmpArchive.renameTo(destArchive)
                val ready = current.copy(
                    localFilePath = installedDir.absolutePath,
                    downloadedBytes = destArchive.length().coerceAtLeast(1L),
                    totalBytes = destArchive.length().coerceAtLeast(1L),
                    computedSha256 = computeFileSha256(destArchive),
                    phase = AssetDownloadPhase.VERIFIED_READY,
                    errorMessage = null,
                    statusMessage = null
                )
                updateState(assetId, ready)
                installedDir
            } finally {
                if (tmpArchive.exists()) runCatching { tmpArchive.delete() }
            }
        }.onFailure { err ->
            updateState(
                assetId,
                current.copy(
                    phase = AssetDownloadPhase.ERROR,
                    errorMessage = err.message ?: "Failed to import local Wine archive",
                    statusMessage = null
                )
            )
        }
    }

    private fun postProcessDownloadedAsset(
        assetId: VmAssetId,
        targetFile: File,
        versionHint: String? = null
    ) {
        when (assetId) {
            VmAssetId.WINE_VANILLA_BIONIC_ROOTFS -> {
                extractAndVerifyBionicWineRootfs(
                    archiveFile = targetFile,
                    runtimeOption = BionicWineRuntimeOption.VANILLA_WINE,
                    explicitUserChoice = true,
                    slotLockAlreadyAcquired = true,
                    versionHint = versionHint
                )
            }

            VmAssetId.WINE_BOX64_MINIMAL_ROOTFS -> {
                extractAndVerifyBionicWineRootfs(
                    archiveFile = targetFile,
                    runtimeOption = BionicWineRuntimeOption.PROTON_9_0,
                    explicitUserChoice = false,
                    slotLockAlreadyAcquired = true,
                    versionHint = versionHint
                )
            }

            VmAssetId.PROTON_11_X86_64_ROOTFS -> {
                extractAndVerifyBionicWineRootfs(
                    archiveFile = targetFile,
                    runtimeOption = BionicWineRuntimeOption.PROTON_11_X64,
                    explicitUserChoice = true,
                    slotLockAlreadyAcquired = true,
                    versionHint = versionHint
                )
            }

            VmAssetId.PROTON_11_ARM64EC_ROOTFS -> {
                extractAndVerifyBionicWineRootfs(
                    archiveFile = targetFile,
                    runtimeOption = BionicWineRuntimeOption.PROTON_11_ARM64EC,
                    explicitUserChoice = true,
                    slotLockAlreadyAcquired = true,
                    versionHint = versionHint
                )
            }

            VmAssetId.BOX64_ARM64_BINARY,
            VmAssetId.FEX_EMU_ARM64_BINARY,
            VmAssetId.BOX86_ARM32_WOW64_BINARY -> {
                val res = extractTranslatorBinaryToEngines(context.filesDir, assetId, targetFile)
                if (res.isFailure) {
                    throw res.exceptionOrNull() ?: IOException("Failed to extract ${assetId.title}")
                }
            }

            VmAssetId.WINE_MONO_PACKAGE -> {
                val monoDir = File(context.filesDir, "wine_rootfs/share/wine/mono").apply { mkdirs() }
                targetFile.copyTo(File(monoDir, targetFile.name), overwrite = true)
                WineMonoGeckoProvisioner.deployMonoAndGecko(context.filesDir)
            }

            VmAssetId.WINE_GECKO_PACKAGE,
            VmAssetId.WINE_GECKO_X86_PACKAGE -> {
                val geckoDir = File(context.filesDir, "wine_rootfs/share/wine/gecko").apply { mkdirs() }
                targetFile.copyTo(File(geckoDir, targetFile.name), overwrite = true)
                WineMonoGeckoProvisioner.deployMonoAndGecko(context.filesDir)
            }

            VmAssetId.FEXCORE_ARM64EC_DLL_PACK -> {
                val installedDlls = extractAndInstallFexCoreDllPack(
                    archiveFile = targetFile,
                    filesDir = context.filesDir,
                    onLog = { stream, line -> runtimeLogCallback?.invoke(stream, line) }
                )
                runtimeLogCallback?.invoke(
                    "SYSTEM",
                    "[WINE-FEX-EXTRACT] Installed ${installedDlls.size} FEXCore PE DLL(s): ${installedDlls.joinToString { "${it.name}(${it.length()}B)" }}"
                )
            }

            VmAssetId.TURNIP_A8XX_ADRENO_PACK -> {
                val outDir = File(context.filesDir, "wine_turnip_a8xx").apply { mkdirs() }
                if (targetFile.name.endsWith(".zip", ignoreCase = true)) {
                    TurnipDriverManager.importAdrenoToolsZipFile(context.filesDir, targetFile, targetFile.name).getOrThrow()
                }
                unpackArchiveToDirectory(targetFile, outDir)
                val soFiles = outDir.walkTopDown()
                    .filter { it.isFile && it.name.endsWith(".so", ignoreCase = true) && TurnipDriverManager.isArm64ElfBinary(it) }
                    .toList()
                val primarySo = soFiles.firstOrNull { it.name.startsWith("libvulkan_freedreno") }
                    ?: soFiles.firstOrNull { it.name.startsWith("vulkan.") }
                    ?: soFiles.firstOrNull()
                    ?: throw IOException("Turnip driver pack contained no valid ARM64 Vulkan .so binary")
                val alignCheck = QemuElf16KbInspector.inspectElfLoadAlignment(primarySo)
                if (alignCheck.segmentCount > 0 && !alignCheck.is16KbAligned) {
                    runCatching { outDir.deleteRecursively() }
                    throw IOException("Turnip driver ${primarySo.name} is not 16 KB page-aligned (p_align=0x${alignCheck.minLoadAlignment.toString(16)})")
                }
                TurnipDriverManager.writeFreedrenoIcdJson(outDir, primarySo)
                runCatching {
                    val driverDir = File(TurnipDriverManager.gpuDriversRootDir(context.filesDir), "turnip_a8xx_pack").apply { mkdirs() }
                    primarySo.copyTo(File(driverDir, primarySo.name), overwrite = true)
                    TurnipDriverManager.writeFreedrenoIcdJson(driverDir, File(driverDir, primarySo.name))
                }
            }

            VmAssetId.WINE_CORE_FONTS_PACK -> {
                val fontsDir = File(context.filesDir, "wine_core_fonts").apply { mkdirs() }
                unpackArchiveToDirectory(targetFile, fontsDir)
                val sysFonts = File(context.filesDir, "bionic_arm64_sysroot/usr/share/fonts").apply { mkdirs() }
                val extractedFonts = fontsDir.walkTopDown()
                    .filter { it.isFile && (it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true)) && it.length() > 1024L }
                    .toList()
                if (extractedFonts.isEmpty()) {
                    throw IOException("Downloaded font pack did not contain valid .ttf/.otf font files")
                }
                extractedFonts.forEach { font ->
                    runCatching { font.copyTo(File(sysFonts, font.name), overwrite = true) }
                    if (font.parentFile != fontsDir) {
                        runCatching { font.copyTo(File(fontsDir, font.name), overwrite = true) }
                    }
                }
                val prefixesDir = File(context.filesDir, "wine_prefixes")
                if (prefixesDir.isDirectory) {
                    prefixesDir.listFiles { d -> d.isDirectory }?.forEach { prefixDir ->
                        val winFonts = File(prefixDir, "drive_c/windows/Fonts")
                        if (winFonts.isDirectory || File(prefixDir, "drive_c/windows").isDirectory) {
                            winFonts.mkdirs()
                            extractedFonts.forEach { font ->
                                runCatching {
                                    val dst = File(winFonts, font.name)
                                    if (!dst.exists() || dst.length() != font.length()) {
                                        font.copyTo(dst, overwrite = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            VmAssetId.DXVK_VULKAN_D3D_PACK -> {
                val dxvkDir = File(context.filesDir, "wine_dxvk").apply { mkdirs() }
                unpackArchiveToDirectory(targetFile, dxvkDir)
                val x64Out = File(dxvkDir, "x64").apply { mkdirs() }
                val x32Out = File(dxvkDir, "x32").apply { mkdirs() }
                dxvkDir.walkTopDown().filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }.forEach { dll ->
                    when (dll.parentFile?.name?.lowercase()) {
                        "x64" -> if (dll.parentFile != x64Out) runCatching { dll.copyTo(File(x64Out, dll.name), overwrite = true) }
                        "x32", "x86" -> if (dll.parentFile != x32Out) runCatching { dll.copyTo(File(x32Out, dll.name), overwrite = true) }
                    }
                }
                WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
            }

            VmAssetId.VKD3D_PROTON_DX12 -> {
                val vkd3dDir = File(context.filesDir, "wine_vkd3d").apply { mkdirs() }
                unpackArchiveToDirectory(targetFile, vkd3dDir)
                val x64Out = File(vkd3dDir, "x64").apply { mkdirs() }
                val x86Out = File(vkd3dDir, "x86").apply { mkdirs() }
                vkd3dDir.walkTopDown().filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }.forEach { dll ->
                    when (dll.parentFile?.name?.lowercase()) {
                        "x64" -> if (dll.parentFile != x64Out) runCatching { dll.copyTo(File(x64Out, dll.name), overwrite = true) }
                        "x86", "x32" -> if (dll.parentFile != x86Out) runCatching { dll.copyTo(File(x86Out, dll.name), overwrite = true) }
                    }
                }
                WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
            }

            VmAssetId.DXVK_GPLASYNC_PACK,
            VmAssetId.DXVK_SAREK_PACK,
            VmAssetId.DXVK_LEGACY_1103_PACK,
            VmAssetId.DXVK_NVAPI_PACK -> {
                val destName = when (assetId) {
                    VmAssetId.DXVK_GPLASYNC_PACK -> "wine_dxvk_gplasync"
                    VmAssetId.DXVK_SAREK_PACK -> "wine_dxvk_sarek"
                    VmAssetId.DXVK_LEGACY_1103_PACK -> "wine_dxvk_legacy"
                    else -> "wine_dxvk_nvapi"
                }
                val outDir = File(context.filesDir, destName).apply { mkdirs() }
                unpackArchiveToDirectory(targetFile, outDir)
                val x64Out = File(outDir, "x64").apply { mkdirs() }
                val x32Out = File(outDir, "x32").apply { mkdirs() }
                outDir.walkTopDown().filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }.forEach { dll ->
                    when (dll.parentFile?.name?.lowercase()) {
                        "x64" -> if (dll.parentFile != x64Out) runCatching { dll.copyTo(File(x64Out, dll.name), overwrite = true) }
                        "x32", "x86" -> if (dll.parentFile != x32Out) runCatching { dll.copyTo(File(x32Out, dll.name), overwrite = true) }
                    }
                }
            }

            VmAssetId.D8VK_CNC_DDRAW_PACK -> {
                val outDir = File(context.filesDir, "wine_d8vk_ddraw").apply { mkdirs() }
                unpackArchiveToDirectory(targetFile, outDir)
            }

            VmAssetId.D7VK_PACK -> {
                val outDir = File(context.filesDir, "wine_d7vk").apply { mkdirs() }
                unpackArchiveToDirectory(targetFile, outDir)
                val x64Out = File(outDir, "x64").apply { mkdirs() }
                val x32Out = File(outDir, "x32").apply { mkdirs() }
                outDir.walkTopDown().filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }.forEach { dll ->
                    when (dll.parentFile?.name?.lowercase()) {
                        "x64" -> if (dll.parentFile != x64Out) runCatching { dll.copyTo(File(x64Out, dll.name), overwrite = true) }
                        "x32", "x86" -> if (dll.parentFile != x32Out) runCatching { dll.copyTo(File(x32Out, dll.name), overwrite = true) }
                        else -> if (dll.parentFile == outDir) runCatching { dll.copyTo(File(x32Out, dll.name), overwrite = true) }
                    }
                }
            }

            VmAssetId.FAUDIO_OPENAL_PACK -> {
                val outDir = File(context.filesDir, "wine_faudio_openal").apply { mkdirs() }
                unpackArchiveToDirectory(targetFile, outDir)
                val x64Out = File(outDir, "x64").apply { mkdirs() }
                val x32Out = File(outDir, "x32").apply { mkdirs() }
                outDir.walkTopDown().filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }.forEach { dll ->
                    val p = dll.parentFile?.name?.lowercase().orEmpty()
                    val targetName = if (dll.name.equals("soft_oal.dll", ignoreCase = true)) "OpenAL32.dll" else dll.name
                    when {
                        p.contains("64") -> runCatching { dll.copyTo(File(x64Out, targetName), overwrite = true) }
                        p.contains("32") || p.contains("86") -> runCatching { dll.copyTo(File(x32Out, targetName), overwrite = true) }
                    }
                }
            }

            VmAssetId.TURNIP_MESA_VK_PACK -> {
                val outDir = File(context.filesDir, "wine_turnip_vk").apply { mkdirs() }
                if (targetFile.name.endsWith(".zip", ignoreCase = true)) {
                    runCatching {
                        TurnipDriverManager.importAdrenoToolsZipFile(context.filesDir, targetFile, targetFile.name)
                    }
                }
                unpackArchiveToDirectory(targetFile, outDir)
                val soFiles = outDir.walkTopDown().filter { it.isFile && it.name.endsWith(".so", ignoreCase = true) }.toList()
                val primarySo = soFiles.firstOrNull { it.name.startsWith("libvulkan_freedreno") }
                    ?: soFiles.firstOrNull { it.name.startsWith("vulkan.") }
                    ?: soFiles.firstOrNull()
                if (primarySo != null) {
                    TurnipDriverManager.writeFreedrenoIcdJson(outDir, primarySo)
                    runCatching {
                        val driverDir = File(TurnipDriverManager.gpuDriversRootDir(context.filesDir), "turnip_adreno_pack").apply { mkdirs() }
                        primarySo.copyTo(File(driverDir, primarySo.name), overwrite = true)
                        TurnipDriverManager.writeFreedrenoIcdJson(driverDir, File(driverDir, primarySo.name))
                    }
                }
            }

            VmAssetId.ZINK_MESA_GL_PACK -> {
                val outDir = File(context.filesDir, "wine_zink_mesa").apply { mkdirs() }
                targetFile.copyTo(File(outDir, targetFile.name), overwrite = true)
                if (targetFile.name.endsWith(".zip", ignoreCase = true) ||
                    targetFile.name.endsWith(".tar.gz", ignoreCase = true) ||
                    targetFile.name.endsWith(".tar.zst", ignoreCase = true)
                ) {
                    runCatching { unpackArchiveToDirectory(targetFile, outDir) }
                }
            }

            VmAssetId.AVF_FERROCHROME_DEBIAN_PVM,
            VmAssetId.AVF_MICRODROID_ALPINE_PVM,
            VmAssetId.AVF_MICRODROID_UBUNTU_PVM -> {
                if (isGzipFile(targetFile)) {
                    val slugDir = pvmImageDir(context.filesDir, assetId)
                    unpackTarGzToDirectory(targetFile, slugDir)
                }
            }

            else -> Unit
        }
        if (assetId.isWineAsset) {
            WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
        }
    }

    fun pauseDownload(assetId: VmAssetId) {
        activeJobs.remove(assetId)?.cancel()
        val prev = _assetsState.value[assetId] ?: return
        val partFile = File(assetsDir, "${assetId.fileName}.part")
        updateState(
            assetId,
            prev.copy(
                downloadedBytes = if (partFile.exists()) partFile.length() else prev.downloadedBytes,
                phase = AssetDownloadPhase.PAUSED,
                statusMessage = null
            )
        )
    }

    fun cancelDownload(assetId: VmAssetId) {
        activeJobs.remove(assetId)?.cancel()
        runCatching { File(assetsDir, "${assetId.fileName}.part").delete() }
        val prev = _assetsState.value[assetId] ?: return
        updateState(
            assetId,
            prev.copy(
                downloadedBytes = 0L,
                totalBytes = -1L,
                phase = AssetDownloadPhase.NOT_DOWNLOADED,
                errorMessage = null,
                statusMessage = null
            )
        )
    }

    fun deleteDownloadedAsset(assetId: VmAssetId) {
        activeJobs.remove(assetId)?.cancel()
        runCatching { File(assetsDir, assetId.fileName).delete() }
        runCatching { File(assetsDir, "${assetId.fileName}.part").delete() }

        when (assetId) {
            VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64 -> {
                runCatching { File(context.filesDir, "bionic_arm64_sysroot").deleteRecursively() }
                runCatching { File(context.filesDir, "winlator_sysroot_amd64").deleteRecursively() }
            }
            VmAssetId.WINE_VANILLA_BIONIC_ROOTFS -> {
                Box64WineRootfsHelper.deleteInstalledRuntime(context.filesDir, BionicWineRuntimeOption.VANILLA_WINE)
            }
            VmAssetId.WINE_BOX64_MINIMAL_ROOTFS -> {
                Box64WineRootfsHelper.deleteInstalledRuntime(context.filesDir, BionicWineRuntimeOption.PROTON_9_0)
            }
            VmAssetId.PROTON_11_X86_64_ROOTFS -> {
                Box64WineRootfsHelper.deleteInstalledRuntime(context.filesDir, BionicWineRuntimeOption.PROTON_11_X64)
            }
            VmAssetId.PROTON_11_ARM64EC_ROOTFS -> {
                Box64WineRootfsHelper.deleteInstalledRuntime(context.filesDir, BionicWineRuntimeOption.PROTON_11_ARM64EC)
            }
            VmAssetId.BOX64_ARM64_BINARY -> {
                runCatching { File(File(context.filesDir, "engines"), "libbox64.so").delete() }
            }
            VmAssetId.FEX_EMU_ARM64_BINARY -> {
                runCatching { File(File(context.filesDir, "engines"), "libFEXInterpreter.so").delete() }
                runCatching { File(File(context.filesDir, "engines"), "libfex_emu.so").delete() }
                runCatching { File(context.filesDir, "wine_fexcore_dlls").deleteRecursively() }
            }
            VmAssetId.BOX86_ARM32_WOW64_BINARY -> {
                runCatching { File(File(context.filesDir, "engines"), "libbox86.so").delete() }
            }
            VmAssetId.WINE_MONO_PACKAGE -> {
                runCatching { File(context.filesDir, "wine_rootfs/share/wine/mono").deleteRecursively() }
            }
            VmAssetId.WINE_GECKO_PACKAGE -> {
                File(context.filesDir, "wine_rootfs/share/wine/gecko").listFiles()
                    ?.filter { it.name.contains("x86_64", ignoreCase = true) }
                    ?.forEach { runCatching { it.delete() } }
            }
            VmAssetId.WINE_GECKO_X86_PACKAGE -> {
                File(context.filesDir, "wine_rootfs/share/wine/gecko").listFiles()
                    ?.filter { !it.name.contains("x86_64", ignoreCase = true) }
                    ?.forEach { runCatching { it.delete() } }
            }
            VmAssetId.FEXCORE_ARM64EC_DLL_PACK -> {
                runCatching { File(context.filesDir, "wine_fexcore_dlls").deleteRecursively() }
            }
            VmAssetId.TURNIP_A8XX_ADRENO_PACK -> {
                runCatching { File(context.filesDir, "wine_turnip_a8xx").deleteRecursively() }
            }
            VmAssetId.WINE_CORE_FONTS_PACK -> {
                runCatching { File(context.filesDir, "wine_core_fonts").deleteRecursively() }
            }
            VmAssetId.DXVK_VULKAN_D3D_PACK -> {
                runCatching { File(context.filesDir, "wine_dxvk").deleteRecursively() }
            }
            VmAssetId.VKD3D_PROTON_DX12 -> {
                runCatching { File(context.filesDir, "wine_vkd3d").deleteRecursively() }
            }
            VmAssetId.DXVK_GPLASYNC_PACK -> {
                runCatching { File(context.filesDir, "wine_dxvk_gplasync").deleteRecursively() }
            }
            VmAssetId.DXVK_LEGACY_1103_PACK -> {
                runCatching { File(context.filesDir, "wine_dxvk_legacy").deleteRecursively() }
            }
            VmAssetId.DXVK_NVAPI_PACK -> {
                runCatching { File(context.filesDir, "wine_dxvk_nvapi").deleteRecursively() }
            }
            VmAssetId.D8VK_CNC_DDRAW_PACK -> {
                runCatching { File(context.filesDir, "wine_d8vk_ddraw").deleteRecursively() }
            }
            VmAssetId.DXVK_SAREK_PACK -> {
                runCatching { File(context.filesDir, "wine_dxvk_sarek").deleteRecursively() }
            }
            VmAssetId.D7VK_PACK -> {
                runCatching { File(context.filesDir, "wine_d7vk").deleteRecursively() }
            }
            VmAssetId.FAUDIO_OPENAL_PACK -> {
                runCatching { File(context.filesDir, "wine_faudio_openal").deleteRecursively() }
            }
            VmAssetId.TURNIP_MESA_VK_PACK -> {
                runCatching { File(context.filesDir, "wine_turnip_vk").deleteRecursively() }
            }
            VmAssetId.ZINK_MESA_GL_PACK -> {
                runCatching { File(context.filesDir, "wine_zink_mesa").deleteRecursively() }
            }
            else -> {
                if (assetId.category == VmAssetCategory.PROTECTED_AVF_PVM) {
                    runCatching { pvmImageDir(context.filesDir, assetId).deleteRecursively() }
                }
            }
        }

        val prev = _assetsState.value[assetId] ?: ManagedVmAssetState(
            assetId = assetId,
            localFilePath = File(assetsDir, assetId.fileName).absolutePath,
            downloadUrl = assetId.defaultUrl,
            expectedSha256 = assetId.expectedSha256
        )
        updateState(
            assetId,
            prev.copy(
                downloadedBytes = 0L,
                totalBytes = -1L,
                computedSha256 = null,
                phase = AssetDownloadPhase.NOT_DOWNLOADED,
                errorMessage = null,
                statusMessage = null
            )
        )
    }

    fun refreshOnDemandModuleStatuses() {
        val nativeDirPath = context.applicationInfo?.nativeLibraryDir.orEmpty()
        val nativeDir = if (nativeDirPath.isNotBlank()) File(nativeDirPath) else null
        val specs = listOf(
            Triple("qemu_aarch64", "QEMU ARM64 Engine", "libqemu-system-aarch64.so"),
            Triple("qemu_x86_64", "QEMU x86_64 Engine", "libqemu-system-x86_64.so"),
            Triple("virgl_renderer", "VirGL 3D Renderer Server", "libvirgl_test_server.so")
        )
        _onDemandModules.value = specs.map { (mod, title, bin) ->
            val exists = nativeDir != null && File(nativeDir, bin).let { it.exists() && it.length() > 4096L }
            OnDemandEngineModuleStatus(
                moduleName = mod,
                displayTitle = title,
                targetBinaryName = bin,
                binaryExistsInNativeDir = exists,
                state = if (exists) OnDemandModuleInstallState.INSTALLED_IN_NATIVE_LIB_DIR else OnDemandModuleInstallState.NOT_INSTALLED,
                statusDetail = if (exists) {
                    "Bundled and verified in nativeLibraryDir ($bin)"
                } else {
                    "Not bundled in current APK split ($bin)"
                }
            )
        }
    }

    fun requestOnDemandEngineModule(moduleName: String, onStatus: (String) -> Unit) {
        refreshOnDemandModuleStatuses()
        val match = _onDemandModules.value.firstOrNull { it.moduleName == moduleName }
        if (match?.binaryExistsInNativeDir == true) {
            onStatus("${match.displayTitle} is already installed in nativeLibraryDir.")
        } else {
            onStatus("Module '$moduleName' requires a Play Feature Delivery build or bundled jniLibs.")
        }
    }

    private fun resolveBox64LiveUrls(): List<String> {
        val bionicPreferred = LinkedHashSet<String>()
        val generalBox64 = LinkedHashSet<String>()

        fun classifyAndAdd(url: String, label: String) {
            val cleanUrl = url.trim()
            if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return
            val lowerUrl = cleanUrl.lowercase()
            val lowerLabel = label.lowercase()
            val combined = "$lowerUrl $lowerLabel"
            if (!combined.contains("box64")) return
            if (combined.contains("wowbox64") || combined.contains("wow64")) return
            if (lowerUrl.endsWith(".json") || lowerUrl.endsWith(".txt") || lowerUrl.endsWith(".md") || lowerUrl.endsWith(".sha256")) return
            val isArchive = lowerUrl.endsWith(".wcp") ||
                lowerUrl.endsWith(".wcp.xz") ||
                lowerUrl.endsWith(".wcp.zst") ||
                lowerUrl.endsWith(".tzst") ||
                lowerUrl.endsWith(".tar.xz") ||
                lowerUrl.endsWith(".tar.zst") ||
                lowerUrl.endsWith(".tar.gz") ||
                lowerUrl.endsWith(".so")
            if (!isArchive) return
            if (combined.contains("glibc") && !combined.contains("bionic")) return
            if (combined.contains("bionic") || combined.contains("android") || combined.contains("termux")) {
                bionicPreferred.add(cleanUrl)
            } else {
                generalBox64.add(cleanUrl)
            }
        }

        val catalogUrls = listOf(
            "https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json",
            "https://raw.githubusercontent.com/Xnick417x/winlator-nightly-wcp/refs/heads/main/contents.json",
            "https://raw.githubusercontent.com/The412Banner/winlator-contents/main/contents.json"
        )
        for (catalogUrl in catalogUrls) {
            runCatching {
                val req = Request.Builder()
                    .url(catalogUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    val arr = JSONArray(text)
                    val matched = mutableListOf<Pair<String, String>>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val type = obj.optString("type", "")
                        val verName = obj.optString("verName", "")
                        val channel = obj.optString("channel", "")
                        val remoteUrl = obj.optString("remoteUrl", "").ifBlank { obj.optString("url", "") }
                        if (type.equals("Box64", ignoreCase = true) && remoteUrl.isNotBlank()) {
                            matched.add(remoteUrl to "$type $verName $channel")
                        }
                    }
                    // Newest entries are often at the end or beginning; check newest first
                    matched.asReversed().forEach { (u, lbl) -> classifyAndAdd(u, lbl) }
                }
            }
        }

        val releaseApis = listOf(
            "https://api.github.com/repos/StevenMXZ/Winlator-Contents/releases?per_page=10",
            "https://api.github.com/repos/The412Banner/Nightlies/releases?per_page=10",
            "https://api.github.com/repos/K11MCH1/Winlator101/releases?per_page=10"
        )
        for (apiUrl in releaseApis) {
            if (bionicPreferred.size >= 4) break
            runCatching {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .header("Accept", "application/vnd.github+json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    val releases = JSONArray(text)
                    for (r in 0 until releases.length()) {
                        val rel = releases.optJSONObject(r) ?: continue
                        val relName = rel.optString("name", "") + " " + rel.optString("tag_name", "")
                        val assets = rel.optJSONArray("assets") ?: continue
                        for (a in 0 until assets.length()) {
                            val asset = assets.optJSONObject(a) ?: continue
                            val name = asset.optString("name", "")
                            val dl = asset.optString("browser_download_url", "")
                            if (dl.isNotBlank()) {
                                classifyAndAdd(dl, "$relName $name")
                            }
                        }
                    }
                }
            }
        }

        return (bionicPreferred.toList() + generalBox64.toList()).distinct().take(12)
    }

    /**
     * Queries GitHub Releases API across [repos] in order and returns live `browser_download_url`
     * candidates whose asset filename satisfies [assetMatcher]. If GitHub REST API is rate-limited
     * (HTTP 403/429), automatically falls back to scraping the public GitHub HTML releases &
     * expanded_assets pages so downloads keep working cleanly.
     */
    private fun resolveGitHubReleaseAssetUrls(
        repos: List<String>,
        perPage: Int = 10,
        maxResults: Int = 6,
        assetMatcher: (String) -> Boolean
    ): List<String> {
        val urls = LinkedHashSet<String>()
        for (repo in repos) {
            if (urls.size >= maxResults) break
            var apiSucceeded = false
            runCatching {
                val req = Request.Builder()
                    .url("https://api.github.com/repos/$repo/releases?per_page=$perPage")
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .header("Accept", "application/vnd.github+json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    apiSucceeded = true
                    val releases = JSONArray(text)
                    for (r in 0 until releases.length()) {
                        if (urls.size >= maxResults) break
                        val rel = releases.optJSONObject(r) ?: continue
                        val assets = rel.optJSONArray("assets") ?: continue
                        for (a in 0 until assets.length()) {
                            if (urls.size >= maxResults) break
                            val asset = assets.optJSONObject(a) ?: continue
                            val name = asset.optString("name", "")
                            val dl = asset.optString("browser_download_url", "").trim()
                            if (dl.startsWith("https://") && assetMatcher(name)) {
                                urls.add(dl)
                            }
                        }
                    }
                }
            }
            if (!apiSucceeded || urls.isEmpty()) {
                resolveGitHubReleaseHtmlAssetUrls(repo, maxResults - urls.size, assetMatcher).forEach { dl ->
                    if (urls.size < maxResults) urls.add(dl)
                }
            }
        }
        return urls.toList()
    }

    private fun resolveGitHubReleaseHtmlAssetUrls(
        repo: String,
        limit: Int,
        assetMatcher: (String) -> Boolean
    ): List<String> {
        if (limit <= 0) return emptyList()
        val found = LinkedHashSet<String>()
        val pagesToScan = ArrayDeque<String>().apply {
            add("https://github.com/$repo/releases")
            add("https://github.com/$repo/releases/latest")
        }
        val scanned = HashSet<String>()
        val downloadRegex = Regex(
            """href=["']((?:https://github\.com)?/$repo/releases/download/[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val expandedAssetsRegex = Regex(
            """(?:src|href)=["']((?:https://github\.com)?/$repo/releases/expanded_assets/[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        while (pagesToScan.isNotEmpty() && found.size < limit && scanned.size < 6) {
            val pageUrl = pagesToScan.removeFirst()
            if (!scanned.add(pageUrl)) continue
            runCatching {
                val req = Request.Builder()
                    .url(pageUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/134.0.0.0 Mobile Safari/537.36")
                    .build()
                executeWithManualRedirects(req).use { resp ->
                    if (!resp.isSuccessful) return@use
                    val finalUrl = resp.request.url.toString()
                    if (finalUrl.contains("/releases/tag/")) {
                        val tag = finalUrl.substringAfter("/releases/tag/").substringBefore('?').substringBefore('#')
                        if (tag.isNotBlank()) {
                            pagesToScan.add("https://github.com/$repo/releases/expanded_assets/$tag")
                        }
                    }
                    val html = resp.body?.string().orEmpty()
                    downloadRegex.findAll(html).forEach { m ->
                        val raw = m.groupValues[1]
                        val fullUrl = if (raw.startsWith("https://")) raw else "https://github.com$raw"
                        val fileName = fullUrl.substringAfterLast('/').substringBefore('?')
                        if (assetMatcher(fileName) && found.size < limit) {
                            found.add(fullUrl)
                        }
                    }
                    expandedAssetsRegex.findAll(html).take(2).forEach { m ->
                        val raw = m.groupValues[1]
                        val fullUrl = if (raw.startsWith("https://")) raw else "https://github.com$raw"
                        if (fullUrl !in scanned) pagesToScan.add(fullUrl)
                    }
                }
            }
        }
        return found.toList()
    }

    /**
     * Resolves current `.deb` download URLs from Debian `stable/main/binary-all/Packages.gz`
     * so packages like `fonts-liberation2` and `fonts-liberation` never break on version bumps.
     */
    private fun resolveDebianPoolDebUrls(packageNames: List<String>): List<String> {
        if (packageNames.isEmpty()) return emptyList()
        val wanted = packageNames.map { it.lowercase() }.toSet()
        val byPkg = LinkedHashMap<String, String>()
        val mirrorRoots = listOf(
            "https://deb.debian.org/debian",
            "https://ftp.debian.org/debian"
        )
        for (mirror in mirrorRoots) {
            if (byPkg.size >= wanted.size) break
            runCatching {
                val req = Request.Builder()
                    .url("$mirror/dists/stable/main/binary-all/Packages.gz")
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .build()
                executeWithManualRedirects(req).use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body ?: return@use
                    GZIPInputStream(BufferedInputStream(body.byteStream())).bufferedReader().use { reader ->
                        var curPkg = ""
                        var curFilename = ""
                        reader.forEachLine { line ->
                            if (line.isBlank()) {
                                val key = curPkg.lowercase()
                                if (key in wanted && curFilename.endsWith(".deb", ignoreCase = true) && !byPkg.containsKey(key)) {
                                    byPkg[key] = "$mirror/${curFilename.trimStart('/')}"
                                }
                                curPkg = ""
                                curFilename = ""
                            } else if (line.startsWith("Package: ")) {
                                curPkg = line.removePrefix("Package: ").trim()
                            } else if (line.startsWith("Filename: ")) {
                                curFilename = line.removePrefix("Filename: ").trim()
                            }
                        }
                        val lastKey = curPkg.lowercase()
                        if (lastKey in wanted && curFilename.endsWith(".deb", ignoreCase = true) && !byPkg.containsKey(lastKey)) {
                            byPkg[lastKey] = "$mirror/${curFilename.trimStart('/')}"
                        }
                    }
                }
            }
        }
        return packageNames.mapNotNull { byPkg[it.lowercase()] }.distinct()
    }

    private fun resolveWineGeckoLiveUrls(isX64: Boolean): List<String> {
        val base = "https://dl.winehq.org/wine/wine-gecko/"
        val versions = mutableListOf<String>()
        runCatching {
            val req = Request.Builder()
                .url(base)
                .header("User-Agent", "SnapVM-Studio/1.0")
                .build()
            executeWithManualRedirects(req).use { resp ->
                if (!resp.isSuccessful) return@use
                val html = resp.body?.string().orEmpty()
                Regex("""href=["']([0-9]+\.[0-9]+(?:\.[0-9]+)?)/["']""").findAll(html).forEach { m ->
                    versions.add(m.groupValues[1])
                }
            }
        }
        val archSuffix = if (isX64) "x86_64" else "x86"
        return versions.distinct()
            .sortedWith(compareByDescending<String> { v ->
                val parts = v.split('.').map { it.toIntOrNull() ?: 0 }
                parts.getOrElse(0) { 0 } * 1_000_000 + parts.getOrElse(1) { 0 } * 1_000 + parts.getOrElse(2) { 0 }
            })
            .take(3)
            .map { v -> "${base}${v}/wine-gecko-${v}-${archSuffix}.msi" }
    }

    /**
     * Resolves the newest official prebuilt Windows binary `.zip` packages from
     * `https://openal-soft.org/openal-binaries/` (OpenAL Soft hosts Windows zips on its own CDN).
     */
    private fun resolveOpenAlSoftLiveUrls(): List<String> {
        val baseUrl = "https://openal-soft.org/openal-binaries/"
        val found = mutableListOf<String>()
        runCatching {
            val req = Request.Builder()
                .url(baseUrl)
                .header("User-Agent", "SnapVM-Studio/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val html = resp.body?.string().orEmpty()
                val regex = Regex("""href="(openal-soft-[0-9]+\.[0-9]+\.[0-9]+-bin\.zip)"""", RegexOption.IGNORE_CASE)
                regex.findAll(html).forEach { m ->
                    found.add(baseUrl + m.groupValues[1])
                }
            }
        }
        return found.distinct().asReversed().take(4)
    }

    /**
     * Parses an Apache/Nginx HTML directory index at [directoryUrl] and returns matching absolute
     * file URLs (newest-first) matching [filenameRegex]. Eliminates 404s when distros rotate point releases.
     */
    private fun resolveLiveDirectoryAssetUrls(
        directoryUrl: String,
        filenameRegex: Regex
    ): List<String> {
        val base = if (directoryUrl.endsWith("/")) directoryUrl else "$directoryUrl/"
        val found = mutableListOf<String>()
        runCatching {
            val req = Request.Builder()
                .url(base)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/134.0.0.0 Mobile Safari/537.36")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val html = resp.body?.string().orEmpty()
                val hrefRegex = Regex("""href=["']([^"'?#]+)["']""", RegexOption.IGNORE_CASE)
                hrefRegex.findAll(html).forEach { m ->
                    val rawHref = m.groupValues[1].trim()
                    val candidateName = rawHref.substringAfterLast('/')
                    if (filenameRegex.matches(candidateName) &&
                        !candidateName.endsWith(".sha256", ignoreCase = true) &&
                        !candidateName.endsWith(".sig", ignoreCase = true) &&
                        !candidateName.endsWith(".torrent", ignoreCase = true) &&
                        !candidateName.endsWith(".zsync", ignoreCase = true)
                    ) {
                        val resolved = when {
                            rawHref.startsWith("https://") || rawHref.startsWith("http://") -> rawHref
                            rawHref.startsWith("/") -> base.substringBefore("://") + "://" + base.substringAfter("://").substringBefore('/') + rawHref
                            else -> base + rawHref
                        }
                        found.add(resolved)
                    }
                }
            }
        }
        return found.distinct().asReversed().take(3)
    }

    private fun resolveBox86LiveUrls(): List<String> {
        val out = mutableListOf<String>()
        val pkgSources = listOf(
            "https://raw.githubusercontent.com/ryanfortner/box86-debs/master/debian/Packages",
            "https://api.github.com/repos/ryanfortner/box86-debs/contents/debian"
        )
        for (pkgUrl in pkgSources) {
            runCatching {
                val req = Request.Builder()
                    .url(pkgUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val regex = Regex("""box86-android_[0-9a-zA-Z.+~_-]+_armhf\.deb""")
                    val matches = regex.findAll(body).map { it.value }.distinct().toList()
                    matches.asReversed().take(3).forEach { debName ->
                        out.add("https://raw.githubusercontent.com/ryanfortner/box86-debs/master/debian/$debName")
                    }
                }
            }
            if (out.isNotEmpty()) break
        }
        return out.distinct()
    }

    private fun resolveWineMonoLiveUrls(): List<String> {
        val base = "https://dl.winehq.org/wine/wine-mono/"
        val versions = mutableListOf<String>()
        runCatching {
            val req = Request.Builder()
                .url(base)
                .header("User-Agent", "SnapVM-Studio/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val html = resp.body?.string().orEmpty()
                Regex("""href=["']([0-9]+\.[0-9]+\.[0-9]+)/["']""").findAll(html).forEach { m ->
                    versions.add(m.groupValues[1])
                }
            }
        }
        return versions.distinct()
            .sortedWith(compareByDescending<String> { v ->
                val parts = v.split('.').map { it.toIntOrNull() ?: 0 }
                parts.getOrElse(0) { 0 } * 1_000_000 + parts.getOrElse(1) { 0 } * 1_000 + parts.getOrElse(2) { 0 }
            })
            .take(3)
            .map { v -> "${base}${v}/wine-mono-${v}-x86.msi" }
    }

    private fun resolveFedoraLatestArm64Urls(
        variantDir: String,
        leafDir: String,
        filenameRegex: Regex
    ): List<String> {
        val root = "https://download.fedoraproject.org/pub/fedora/linux/releases/"
        val releases = mutableListOf<Int>()
        runCatching {
            val req = Request.Builder()
                .url(root)
                .header("User-Agent", "SnapVM-Studio/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val html = resp.body?.string().orEmpty()
                Regex("""href=["']([0-9]{2,3})/["']""").findAll(html).forEach { m ->
                    m.groupValues[1].toIntOrNull()?.let { releases.add(it) }
                }
            }
        }
        val ordered = releases.distinct().sortedDescending().take(2)
        val results = mutableListOf<String>()
        for (rel in ordered) {
            val dirUrl = "${root}${rel}/${variantDir}/aarch64/${leafDir}/"
            results.addAll(resolveLiveDirectoryAssetUrls(dirUrl, filenameRegex))
            if (results.isNotEmpty()) break
        }
        return results.distinct().take(3)
    }

    private fun resolveFreeBsdLiveUrls(isArm64Qcow2: Boolean): List<String> {
        return if (isArm64Qcow2) {
            val root = "https://download.freebsd.org/releases/VM-IMAGES/"
            val rels = mutableListOf<String>()
            runCatching {
                val req = Request.Builder().url(root).header("User-Agent", "SnapVM-Studio/1.0").build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val html = resp.body?.string().orEmpty()
                    Regex("""href=["']([0-9]+\.[0-9]+-RELEASE)/["']""").findAll(html).forEach { m ->
                        rels.add(m.groupValues[1])
                    }
                }
            }
            val ordered = rels.distinct().sortedByDescending { rel ->
                val nums = rel.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
                nums.getOrElse(0) { 0 } * 100 + nums.getOrElse(1) { 0 }
            }.take(2)
            val found = mutableListOf<String>()
            for (rel in ordered) {
                found.addAll(
                    resolveLiveDirectoryAssetUrls(
                        "${root}${rel}/aarch64/Latest/",
                        Regex("""FreeBSD-[0-9.]+-RELEASE-arm64-aarch64-BASIC-CLOUDINIT-ufs\.qcow2\.xz""", RegexOption.IGNORE_CASE)
                    )
                )
            }
            found.distinct().take(3)
        } else {
            val root = "https://download.freebsd.org/releases/ISO-IMAGES/"
            val legacyRoot = "https://download.freebsd.org/releases/amd64/amd64/ISO-IMAGES/"
            val rels = mutableListOf<String>()
            var activeRoot = root
            for (candidateRoot in listOf(root, legacyRoot)) {
                runCatching {
                    val req = Request.Builder().url(candidateRoot).header("User-Agent", "SnapVM-Studio/1.0").build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val html = resp.body?.string().orEmpty()
                        val matches = Regex("""href=["']([0-9]+\.[0-9]+)/["']""").findAll(html).map { it.groupValues[1] }.toList()
                        if (matches.isNotEmpty()) {
                            activeRoot = candidateRoot
                            rels.addAll(matches)
                        }
                    }
                }
                if (rels.isNotEmpty()) break
            }
            val ordered = rels.distinct().sortedByDescending { rel ->
                val nums = rel.split('.').map { it.toIntOrNull() ?: 0 }
                nums.getOrElse(0) { 0 } * 100 + nums.getOrElse(1) { 0 }
            }.take(2)
            val found = mutableListOf<String>()
            for (rel in ordered) {
                found.addAll(
                    resolveLiveDirectoryAssetUrls(
                        "${activeRoot}${rel}/",
                        Regex("""FreeBSD-[0-9.]+-RELEASE-amd64-disc1\.iso""", RegexOption.IGNORE_CASE)
                    )
                )
            }
            found.distinct().take(3)
        }
    }

    private fun scoreWineOrProtonArchiveVersion(url: String, label: String): Int {
        val text = "$url $label".lowercase()
        val match = Regex("""(?:proton|wine|ge)[^0-9]{0,10}(\d{1,2})(?:\.(\d{1,2}))?""").find(text)
            ?: Regex("""\b(\d{1,2})\.(\d{1,2})\b""").find(text)
        val major = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val minor = match?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
        val modernTierBonus = when {
            major >= 11 -> 180
            major == 10 -> 120
            else -> 0
        }
        val versionScore = (major * 100) + minor + modernTierBonus
        val bionicScore = if (text.contains("bionic") || text.contains("cmod") || text.contains(".wcp")) 30 else 0
        val archScore = if (text.contains("x86_64") || text.contains("amd64")) 25 else if (text.contains("x64")) 15 else 0
        return versionScore + bionicScore + archScore
    }

    private fun resolveProtonBionicLiveUrls(allowedMajors: Set<Int>? = null): List<String> {
        val protonPreferred = LinkedHashMap<String, Int>()
        val protonFallback = LinkedHashMap<String, Int>()

        fun classifyAndAdd(url: String, label: String, explicitType: String = "") {
            val cleanUrl = url.trim()
            if (
                !isCompatibleBionicX64WineArchive(
                    url = cleanUrl,
                    label = label,
                    explicitType = explicitType,
                    requireProton = true,
                    requiredProtonMajors = allowedMajors
                )
            ) return
            val lowerUrl = cleanUrl.lowercase()
            val combined = "$lowerUrl ${label.lowercase()} ${explicitType.lowercase()}"
            val major = extractProtonMajorVersion(combined) ?: 0
            val score = if (allowedMajors != null && allowedMajors == setOf(10, 9)) {
                // Strongly prefer Proton 10 over 9 when querying the Proton 10 / 9.0 slot (11 is excluded above)
                (if (major == 10) 1200 else 900) +
                    (if (lowerUrl.endsWith(".wcp") || lowerUrl.endsWith(".wcp.xz") || lowerUrl.endsWith(".wcp.zst")) 30 else 0) +
                    (if (combined.contains("x86_64") || combined.contains("amd64")) 25 else 0)
            } else {
                scoreWineOrProtonArchiveVersion(cleanUrl, label)
            }
            val isBionic = combined.contains("bionic") || combined.contains("android") || combined.contains("cmod") ||
                lowerUrl.endsWith(".wcp") || lowerUrl.endsWith(".wcp.xz") || lowerUrl.endsWith(".wcp.zst")
            val targetMap = if (isBionic) protonPreferred else protonFallback
            val prev = targetMap[cleanUrl]
            if (prev == null || score > prev) {
                targetMap[cleanUrl] = score
            }
        }

        val catalogUrls = listOf(
            "https://raw.githubusercontent.com/Xnick417x/winlator-nightly-wcp/refs/heads/main/contents.json",
            "https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json",
            "https://raw.githubusercontent.com/The412Banner/winlator-contents/main/contents.json"
        )
        for (catalogUrl in catalogUrls) {
            runCatching {
                val req = Request.Builder()
                    .url(catalogUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    val arr = JSONArray(text)
                    val matched = mutableListOf<Triple<String, String, String>>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val type = obj.optString("type", "")
                        val verName = obj.optString("verName", "")
                        val channel = obj.optString("channel", "")
                        val remoteUrl = obj.optString("remoteUrl", "").ifBlank { obj.optString("url", "") }
                        val combinedInfo = "$type $verName $channel $remoteUrl"
                        if ((type.contains("Wine", ignoreCase = true) || type.contains("Proton", ignoreCase = true) ||
                                combinedInfo.contains("proton", ignoreCase = true)) && remoteUrl.isNotBlank()
                        ) {
                            matched.add(Triple(remoteUrl, "$type $verName $channel", type))
                        }
                    }
                    matched.asReversed().forEach { (u, lbl, tp) -> classifyAndAdd(u, lbl, tp) }
                }
            }
        }

        val releaseApis = listOf(
            "https://api.github.com/repos/GameNative/proton-wine/releases?per_page=15",
            "https://api.github.com/repos/StevenMXZ/Winlator-Contents/releases?per_page=15",
            "https://api.github.com/repos/Arihany/WinlatorWCPHub/releases?per_page=12",
            "https://api.github.com/repos/The412Banner/Nightlies/releases?per_page=12",
            "https://api.github.com/repos/Xnick417x/winlator-nightly-wcp/releases?per_page=15",
            "https://api.github.com/repos/K11MCH1/Winlator101/releases?per_page=12"
        )
        for (apiUrl in releaseApis) {
            runCatching {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .header("Accept", "application/vnd.github+json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    val releases = JSONArray(text)
                    for (r in 0 until releases.length()) {
                        val rel = releases.optJSONObject(r) ?: continue
                        val relName = rel.optString("name", "") + " " + rel.optString("tag_name", "")
                        val assets = rel.optJSONArray("assets") ?: continue
                        for (a in 0 until assets.length()) {
                            val asset = assets.optJSONObject(a) ?: continue
                            val name = asset.optString("name", "")
                            val dl = asset.optString("browser_download_url", "")
                            if (dl.isNotBlank()) {
                                classifyAndAdd(dl, "$relName $name")
                            }
                        }
                    }
                }
            }
        }

        val orderedPreferred = protonPreferred.entries.sortedByDescending { it.value }.map { it.key }
        val orderedFallback = protonFallback.entries.sortedByDescending { it.value }.map { it.key }
        return (orderedPreferred + orderedFallback).distinct().take(12)
    }

    private fun resolveVanillaWineBionicLiveUrls(): List<String> {
        val vanillaBionicPreferred = LinkedHashMap<String, Int>()
        val bionicWineFallback = LinkedHashMap<String, Int>()

        fun classifyAndAdd(url: String, label: String, explicitType: String = "") {
            val cleanUrl = url.trim()
            if (!isCompatibleBionicX64WineArchive(cleanUrl, label, explicitType, requireProton = false)) return
            val lowerUrl = cleanUrl.lowercase()
            val combined = "$lowerUrl ${label.lowercase()} ${explicitType.lowercase()}"
            val isBionic = combined.contains("bionic") || combined.contains("android") || combined.contains("cmod") ||
                lowerUrl.endsWith(".wcp") || lowerUrl.endsWith(".wcp.xz") || lowerUrl.endsWith(".wcp.zst")
            val score = scoreWineOrProtonArchiveVersion(cleanUrl, label)
            val targetMap = if (isBionic) vanillaBionicPreferred else bionicWineFallback
            val prev = targetMap[cleanUrl]
            if (prev == null || score > prev) targetMap[cleanUrl] = score
        }

        val catalogUrls = listOf(
            "https://raw.githubusercontent.com/Xnick417x/winlator-nightly-wcp/refs/heads/main/contents.json",
            "https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json",
            "https://raw.githubusercontent.com/The412Banner/winlator-contents/main/contents.json"
        )
        for (catalogUrl in catalogUrls) {
            runCatching {
                val req = Request.Builder()
                    .url(catalogUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    val arr = JSONArray(text)
                    val matched = mutableListOf<Triple<String, String, String>>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val type = obj.optString("type", "")
                        val verName = obj.optString("verName", "")
                        val channel = obj.optString("channel", "")
                        val remoteUrl = obj.optString("remoteUrl", "").ifBlank { obj.optString("url", "") }
                        if (type.equals("Wine", ignoreCase = true) && remoteUrl.isNotBlank()) {
                            matched.add(Triple(remoteUrl, "$type $verName $channel", type))
                        }
                    }
                    matched.asReversed().forEach { (u, lbl, tp) -> classifyAndAdd(u, lbl, tp) }
                }
            }
        }

        val releaseApis = listOf(
            "https://api.github.com/repos/Xnick417x/winlator-nightly-wcp/releases?per_page=15",
            "https://api.github.com/repos/StevenMXZ/Winlator-Contents/releases?per_page=15",
            "https://api.github.com/repos/Arihany/WinlatorWCPHub/releases?per_page=12",
            "https://api.github.com/repos/The412Banner/Nightlies/releases?per_page=12",
            "https://api.github.com/repos/K11MCH1/Winlator101/releases?per_page=10"
        )
        for (apiUrl in releaseApis) {
            if (vanillaBionicPreferred.size >= 8) break
            runCatching {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .header("Accept", "application/vnd.github+json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    val releases = JSONArray(text)
                    for (r in 0 until releases.length()) {
                        val rel = releases.optJSONObject(r) ?: continue
                        val relName = rel.optString("name", "") + " " + rel.optString("tag_name", "")
                        val assets = rel.optJSONArray("assets") ?: continue
                        for (a in 0 until assets.length()) {
                            val asset = assets.optJSONObject(a) ?: continue
                            val name = asset.optString("name", "")
                            val dl = asset.optString("browser_download_url", "")
                            if (dl.isNotBlank()) {
                                classifyAndAdd(dl, "$relName $name")
                            }
                        }
                    }
                }
            }
        }

        val orderedPreferred = vanillaBionicPreferred.entries.sortedByDescending { it.value }.map { it.key }
        val orderedFallback = bionicWineFallback.entries.sortedByDescending { it.value }.map { it.key }
        return (orderedPreferred + orderedFallback).distinct().take(12)
    }

    /**
     * Queries Winlator `contents.json` catalogs specifically for `type == "FEXCore"` entries
     * (newest first), excluding Unix-only `.so` packs that omit Windows PE `libarm64ecfex.dll`.
     */
    private fun resolveLiveFexCoreWcpUrlsFromCatalogs(): List<String> {
        val catalogUrls = listOf(
            "https://raw.githubusercontent.com/The412Banner/winlator-contents/main/contents.json",
            "https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json",
            "https://raw.githubusercontent.com/Xnick417x/winlator-nightly-wcp/refs/heads/main/contents.json"
        )
        val found = linkedSetOf<String>()
        for (catalogUrl in catalogUrls) {
            runCatching {
                val req = Request.Builder()
                    .url(catalogUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val text = resp.body?.string()?.trim().orEmpty()
                    if (!text.startsWith("[")) return@use
                    val arr = JSONArray(text)
                    val entries = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val type = obj.optString("type", "").trim()
                        val verName = obj.optString("verName", "").trim().lowercase()
                        val remoteUrl = obj.optString("remoteUrl", "").ifBlank { obj.optString("url", "") }.trim()
                        val lowUrl = remoteUrl.lowercase()
                        val isUnixOnly = verName.contains("unix") || lowUrl.contains("-unix") || lowUrl.contains("_unix") || lowUrl.contains("rootfs")
                        if (type.equals("FEXCore", ignoreCase = true) &&
                            (remoteUrl.startsWith("https://") || remoteUrl.startsWith("http://")) &&
                            !isUnixOnly
                        ) {
                            entries += remoteUrl
                        }
                    }
                    // Catalogs typically append newer builds at the tail; prefer newest first.
                    entries.asReversed().forEach { found.add(it) }
                }
            }
        }
        return found.toList()
    }

    companion object {
        @Volatile
        private var sharedInstance: VmAssetDownloadManager? = null

        val activeExtractionSlots = java.util.Collections.synchronizedSet(mutableSetOf<BionicWineRuntimeOption>())

        enum class RuntimeDownloadGuardDecision {
            PROCEED,
            SKIP_IN_FLIGHT,
            SKIP_ALREADY_ACTIVATED
        }

        fun evaluateRuntimeDownloadGuard(
            currentPhase: AssetDownloadPhase?,
            currentDownloadUrl: String?,
            requestedDownloadUrl: String,
            isJobActive: Boolean,
            isSlotExtracting: Boolean,
            requestedFileName: String,
            archiveExistsOnDisk: Boolean,
            rootfsAlreadyReady: Boolean,
            installedVersionLabel: String?,
            requestedVersionLabel: String,
            forceRedownload: Boolean = false
        ): RuntimeDownloadGuardDecision {
            val reqFileNorm = requestedFileName.trim().lowercase()
            val curFileNorm = currentDownloadUrl.orEmpty()
                .substringAfterLast('/')
                .substringBefore('?')
                .trim()
                .lowercase()
            val sameUrlOrFile = (currentDownloadUrl != null &&
                currentDownloadUrl.equals(requestedDownloadUrl, ignoreCase = true)) ||
                (reqFileNorm.isNotEmpty() && curFileNorm.isNotEmpty() && reqFileNorm == curFileNorm)

            // 1. Deduplicate any in-flight download, SHA verification, or extraction for the same slot/archive.
            val activePhase = currentPhase == AssetDownloadPhase.DOWNLOADING ||
                currentPhase == AssetDownloadPhase.VERIFYING_SHA256
            if ((isJobActive && activePhase && sameUrlOrFile) || (isSlotExtracting && sameUrlOrFile)) {
                return RuntimeDownloadGuardDecision.SKIP_IN_FLIGHT
            }

            // 2. Skip redundant re-download when archive + rootfs + matching version are already activated.
            if (!forceRedownload &&
                rootfsAlreadyReady &&
                archiveExistsOnDisk &&
                currentPhase == AssetDownloadPhase.VERIFIED_READY &&
                (sameUrlOrFile || (!installedVersionLabel.isNullOrBlank() &&
                    installedVersionLabel.equals(requestedVersionLabel, ignoreCase = true)))
            ) {
                return RuntimeDownloadGuardDecision.SKIP_ALREADY_ACTIVATED
            }
            return RuntimeDownloadGuardDecision.PROCEED
        }

        /**
         * Extracts the Proton major version (e.g., `9`, `10`, `11`, `12`) from an archive filename,
         * release tag, or profile description. Returns `null` for non-Proton or unversioned strings.
         */
        fun extractProtonMajorVersion(text: String): Int? {
            val low = text.lowercase()
            if (!low.contains("proton") && !low.contains("wine-ge") && !low.contains("ge-proton")) {
                return null
            }
            val direct = Regex("""(?:proton|wine-ge|ge-proton)[^0-9]{0,12}(\d{1,2})(?:\.\d+)?""")
                .find(low)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
            if (direct != null && direct in 4..20) return direct
            val fallbackVer = Regex("""\b(9|10|11|12|13)\.\d+\b""")
                .find(low)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
            return fallbackVer
        }

        /**
         * Verifies whether an archive URL, label, or version tag belongs to [slot]'s major line.
         * Guarantees Proton 11 builds NEVER enter the Proton 10 / 9.0 slot and Proton never enters Vanilla Wine.
         */
        fun matchesRuntimeSlotMajorVersion(slot: BionicWineRuntimeOption, text: String): Boolean {
            val low = text.lowercase()
            val isProton = low.contains("proton") || low.contains("ge-proton") || low.contains("wine-ge")
            val major = extractProtonMajorVersion(low)
            return when (slot) {
                BionicWineRuntimeOption.VANILLA_WINE -> !isProton
                BionicWineRuntimeOption.PROTON_9_0 -> isProton && (major == 9 || major == 10)
                BionicWineRuntimeOption.PROTON_11_X64 -> isProton && (major != null && major >= 11) &&
                    !low.contains("arm64ec") && !low.contains("aarch64")
                BionicWineRuntimeOption.PROTON_11_ARM64EC -> isProton && (major != null && major >= 11) &&
                    low.contains("arm64ec")
            }
        }

        /**
         * Returns a clear user-facing mismatch message if [versionOrArchiveText] belongs to a different
         * major line than [slot], or `null` when compatible or indeterminate.
         */
        fun detectSlotVersionMismatch(slot: BionicWineRuntimeOption, versionOrArchiveText: String?): String? {
            val raw = versionOrArchiveText?.trim().orEmpty()
            if (raw.isEmpty()) return null
            val low = raw.lowercase()
            val isProton = low.contains("proton") || low.contains("ge-proton") || low.contains("wine-ge")
            val major = extractProtonMajorVersion(low)
            return when (slot) {
                BionicWineRuntimeOption.VANILLA_WINE -> {
                    if (isProton) "Mismatch: '$raw' is a Proton build, not Vanilla Wine." else null
                }
                BionicWineRuntimeOption.PROTON_9_0 -> {
                    if (isProton && major != null && major >= 11) {
                        "Mismatch: '$raw' is Proton $major, not Proton 10 / 9.0. Install Proton 11 builds into the Proton 11 slot instead."
                    } else if (!isProton && low.contains("wine") && !low.contains("proton-wine")) {
                        "Mismatch: '$raw' appears to be Vanilla Wine, not Proton 10 / 9.0."
                    } else {
                        null
                    }
                }
                BionicWineRuntimeOption.PROTON_11_X64,
                BionicWineRuntimeOption.PROTON_11_ARM64EC -> {
                    if (isProton && major != null && major in 1..10) {
                        "Mismatch: '$raw' is Proton $major, not Proton 11. Install Proton 10 / 9.0 builds into the Proton 10 / 9.0 slot instead."
                    } else if (!isProton && low.contains("wine") && !low.contains("proton-wine")) {
                        "Mismatch: '$raw' appears to be Vanilla Wine, not Proton 11."
                    } else {
                        null
                    }
                }
            }
        }

        /**
         * Strict URL/label classifier for Android Bionic x86_64 Wine & Proton runtime archives.
         * Rejects ARM64/aarch64/ARM64EC builds, ambiguous wow64 packs without explicit x86_64/amd64,
         * glibc-only builds, and non-Wine component packs so x86_64 slots never download incompatible
         * binaries that fail extraction and cause retry loops.
         */
        internal fun isCompatibleBionicX64WineArchive(
            url: String,
            label: String,
            explicitType: String = "",
            requireProton: Boolean,
            requiredProtonMajors: Set<Int>? = null
        ): Boolean {
            val cleanUrl = url.trim()
            if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return false
            val lowerUrl = cleanUrl.lowercase()
            if (lowerUrl.endsWith(".json") || lowerUrl.endsWith(".txt") || lowerUrl.endsWith(".md") || lowerUrl.endsWith(".sha256")) {
                return false
            }
            val isArchive = lowerUrl.endsWith(".wcp") ||
                lowerUrl.endsWith(".wcp.xz") ||
                lowerUrl.endsWith(".wcp.zst") ||
                lowerUrl.endsWith(".tzst") ||
                lowerUrl.endsWith(".tar.xz") ||
                lowerUrl.endsWith(".tar.zst") ||
                lowerUrl.endsWith(".tar.gz")
            if (!isArchive) return false

            val combined = "$lowerUrl ${label.lowercase()} ${explicitType.lowercase()}"
            if (combined.contains("box64") || combined.contains("dxvk") || combined.contains("vkd3d") ||
                combined.contains("turnip") || combined.contains("fexcore") || combined.contains("wowbox")
            ) {
                return false
            }
            if (combined.contains("glibc") && !combined.contains("bionic")) return false

            // Hard-reject ARM64 / ARM64EC binaries from x86_64 runtime slots
            if (combined.contains("arm64ec") || combined.contains("arm64") || combined.contains("aarch64")) {
                return false
            }

            val hasExplicitX64 = combined.contains("x86_64") || combined.contains("amd64") || combined.contains("x64")
            // Reject ambiguous wow64 builds that don't explicitly state x86_64/amd64 (many are ARM64EC)
            if (combined.contains("wow64") && !hasExplicitX64) return false

            val isProton = combined.contains("proton") || explicitType.contains("Proton", ignoreCase = true)
            return if (requireProton) {
                val matchesProton = isProton || combined.contains("wine-ge") || combined.contains("ge-proton")
                if (!matchesProton) return false
                if (requiredProtonMajors != null) {
                    val major = extractProtonMajorVersion(combined)
                    major != null && major in requiredProtonMajors
                } else {
                    true
                }
            } else {
                val looksWine = explicitType.equals("Wine", ignoreCase = true) ||
                    combined.contains("wine") || combined.contains("ge")
                looksWine && !isProton
            }
        }

        /**
         * Strict filename matcher for FEXCore ARM64EC / WoW64 PE DLL archives (`.wcp`/`.tar.xz`/`.zip`).
         * Rejects non-FEXCore `*-arm64ec.wcp` archives (DXVK, VKD3D, Wine, Proton, Box64, Turnip)
         * and Unix-only `.so` packs (`*-unix.wcp`, `rootfs`).
         */
        fun isStrictFexCoreDllPackName(fileName: String): Boolean {
            val low = fileName.trim().lowercase()
            val hasArchiveExt = low.endsWith(".wcp") ||
                low.endsWith(".wcp.xz") ||
                low.endsWith(".wcp.zst") ||
                low.endsWith(".tar.xz") ||
                low.endsWith(".tar.zst") ||
                low.endsWith(".zip")
            if (!hasArchiveExt) return false
            if (!low.contains("fex")) return false
            val blockedTokens = listOf(
                "proton", "wine", "dxvk", "vkd3d", "turnip", "box64",
                "rootfs", "-unix", "_unix", "gstreamer", "mono", "gecko"
            )
            return blockedTokens.none { low.contains(it) }
        }

        private fun hasPeMzMagic(file: File): Boolean {
            if (!file.isFile || file.length() < 64L) return false
            return runCatching {
                FileInputStream(file).use { fis ->
                    val b0 = fis.read()
                    val b1 = fis.read()
                    b0 == 0x4D && b1 == 0x5A // 'M', 'Z'
                }
            }.getOrDefault(false)
        }

        /**
         * Extracts a FEXCore ARM64EC / WoW64 archive (including one level of nested archives if present),
         * validates that real Windows PE (`MZ`) FEXCore emulator DLLs (`libarm64ecfex.dll` / `libwow64fex.dll` /
         * `box64cpu.dll`) were extracted, and wires them into `wine_fexcore_dlls/system32`, `engines/fexcore_dlls`,
         * every installed ARM64EC Wine runtime slot, and every Wine prefix registry.
         *
         * Throws [IOException] (and removes the invalid archive) if 0 FEXCore PE DLLs are found so
         * [downloadAsset] automatically fails over to the next candidate mirror.
         */
        fun extractAndInstallFexCoreDllPack(
            archiveFile: File,
            filesDir: File,
            onLog: ((stream: String, line: String) -> Unit)? = null
        ): List<File> {
            val stageDir = File(filesDir, "wine_fexcore_stage_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                unpackArchiveToDirectory(archiveFile, stageDir)
                fun findCandidateDlls(root: File): List<File> =
                    root.walkTopDown().filter { f ->
                        val low = f.name.lowercase()
                        f.isFile && low.endsWith(".dll") &&
                            (low.contains("fex") || low.contains("arm64ec") || low.contains("wow64") || low.contains("box64cpu")) &&
                            hasPeMzMagic(f)
                    }.toList()

                var foundDlls = findCandidateDlls(stageDir)
                if (foundDlls.isEmpty()) {
                    // Some .wcp packages wrap a nested .tar.xz / .tzst / .tar.zst / .zip payload.
                    val nestedArchives = stageDir.walkTopDown().filter { f ->
                        f.isFile && f.length() > 64L && detectArchiveFormat(f) != ArchiveFormat.UNKNOWN
                    }.toList()
                    nestedArchives.forEachIndexed { idx, nested ->
                        val nestedOut = File(stageDir, "nested_$idx").apply { mkdirs() }
                        runCatching { unpackArchiveToDirectory(nested, nestedOut) }
                    }
                    foundDlls = findCandidateDlls(stageDir)
                }

                val hasPrimaryFexDll = foundDlls.any {
                    val low = it.name.lowercase()
                    low == "libarm64ecfex.dll" || low == "libwow64fex.dll" || low == "box64cpu.dll" || low == "wowbox64.dll"
                }
                if (foundDlls.isEmpty() || !hasPrimaryFexDll) {
                    val sampleFiles = stageDir.walkTopDown()
                        .filter { it.isFile }
                        .map { it.relativeTo(stageDir).path }
                        .take(8)
                        .toList()
                    onLog?.invoke(
                        "STDERR",
                        "[WINE-FEX-EXTRACT] REJECTED ${archiveFile.name}: 0 FEXCore PE DLLs found (sample=$sampleFiles) — failing over to next mirror"
                    )
                    runCatching { archiveFile.delete() }
                    throw IOException(
                        "Archive ${archiveFile.name} contained 0 FEXCore PE DLLs (libarm64ecfex.dll / libwow64fex.dll); sample=$sampleFiles"
                    )
                }

                val fexDir = File(filesDir, "wine_fexcore_dlls").apply { mkdirs() }
                val sys32Out = File(fexDir, "system32").apply { mkdirs() }
                val enginesFexOut = File(filesDir, "engines/fexcore_dlls").apply { mkdirs() }
                val bionicLibOut = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }

                val distinctDlls = foundDlls.distinctBy { it.name.lowercase() }
                val installedDlls = mutableListOf<File>()
                distinctDlls.forEach { srcDll ->
                    val staged = File(sys32Out, srcDll.name)
                    ContainerLockManager.unlinkBeforeWrite(staged)
                    ContainerLockManager.atomicCopy(srcDll, staged)
                    installedDlls += staged
                    runCatching {
                        val engDst = File(enginesFexOut, srcDll.name)
                        ContainerLockManager.unlinkBeforeWrite(engDst)
                        ContainerLockManager.atomicCopy(srcDll, engDst)
                    }
                }

                stageDir.walkTopDown().filter { f ->
                    f.isFile && f.name.endsWith(".so", ignoreCase = true) &&
                        WineEngineFutureGuard.getElfMachine(f) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
                }.forEach { srcSo ->
                    runCatching {
                        val destSo = File(bionicLibOut, srcSo.name)
                        ContainerLockManager.unlinkBeforeWrite(destSo)
                        ContainerLockManager.atomicCopy(srcSo, destSo)
                        destSo.setExecutable(true)
                    }
                }

                val wineBase = File(filesDir, "wine_rootfs")
                if (wineBase.isDirectory) {
                    wineBase.listFiles { d -> d.isDirectory }?.forEach { rtDir ->
                        val wineBin = WineEngineFutureGuard.resolveWineBinary(rtDir)
                        val isArm64Rt = rtDir.name.contains("arm64ec", ignoreCase = true) ||
                            (wineBin != null && WineEngineFutureGuard.getElfMachine(wineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64)
                        if (isArm64Rt) {
                            listOf(
                                File(rtDir, "lib/wine/aarch64-windows"),
                                File(rtDir, "lib/wine/arm64ec-windows")
                            ).forEach { archOut ->
                                archOut.mkdirs()
                                installedDlls.forEach { dll ->
                                    runCatching {
                                        val dst = File(archOut, dll.name)
                                        ContainerLockManager.unlinkBeforeWrite(dst)
                                        ContainerLockManager.atomicCopy(dll, dst)
                                    }
                                }
                            }
                        }
                    }
                }

                val arm64EcRoot = File(wineBase, "bionic_proton_11_arm64ec").takeIf { it.isDirectory }
                val prefixesDir = File(filesDir, "wine_prefixes")
                if (prefixesDir.isDirectory) {
                    prefixesDir.listFiles { d -> d.isDirectory }?.forEach { prefixDir ->
                        runCatching {
                            WineEngineFutureGuard.syncFexCoreWow64RegistryAndDlls(
                                wineRoot = arm64EcRoot,
                                prefixDir = prefixDir,
                                filesDir = filesDir
                            )
                        }
                    }
                }
                return installedDlls
            } finally {
                runCatching { stageDir.deleteRecursively() }
            }
        }

        /**
         * Downloads and extracts [assetId] on-demand and awaits completion (up to [timeoutMs]),
         * updating the shared [VmAssetDownloadManager] UI state when available.
         */
        suspend fun provisionAssetAndAwait(
            context: Context,
            scope: CoroutineScope,
            assetId: VmAssetId,
            timeoutMs: Long = 90_000L,
            resumeIfPossible: Boolean = false
        ): ManagedVmAssetState? {
            val manager = sharedInstance ?: VmAssetDownloadManager(context.applicationContext, scope)
            if (!resumeIfPossible) {
                runCatching { File(manager.assetsDir, assetId.fileName).delete() }
                runCatching { File(manager.assetsDir, "${assetId.fileName}.part").delete() }
            }
            val deferred = kotlinx.coroutines.CompletableDeferred<ManagedVmAssetState>()
            manager.downloadAsset(
                assetId = assetId,
                resumeIfPossible = resumeIfPossible,
                onComplete = { finalState ->
                    if (!deferred.isCompleted) {
                        deferred.complete(finalState)
                    }
                }
            )
            return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { deferred.await() }
        }

        /**
         * Validates that a downloaded file is non-empty and not an HTML/JSON error page
         * masquerading as a binary/archive download. Returns null if valid, or a clear reason.
         */
        fun validateDownloadedArchivePayload(file: File, expectedFileName: String): String? {
            if (!file.exists() || file.length() < 64L) {
                return "Mirror returned an empty or truncated file for $expectedFileName"
            }
            val headText = runCatching {
                FileInputStream(file).use { fis ->
                    val buf = ByteArray(minOf(512, file.length().toInt()))
                    val read = fis.read(buf)
                    if (read <= 0) "" else String(buf, 0, read, Charsets.UTF_8).trimStart().lowercase()
                }
            }.getOrDefault("")
            val isHtml = headText.startsWith("<!doctype") ||
                headText.startsWith("<html") ||
                headText.startsWith("<head") ||
                headText.startsWith("<body") ||
                (headText.startsWith("<?xml") && !expectedFileName.endsWith(".xml", true) && !expectedFileName.endsWith(".svg", true))
            if (isHtml) {
                return "Mirror returned HTML webpage instead of $expectedFileName"
            }
            if ((headText.startsWith("{\"message\":") || headText.startsWith("{\"error\":")) &&
                !expectedFileName.endsWith(".json", true)
            ) {
                return "Mirror returned JSON error response instead of $expectedFileName"
            }
            return null
        }

        fun formatUserFriendlyDownloadError(err: Throwable?, assetId: VmAssetId): String {
            val raw = err?.message.orEmpty()
            return when {
                err is java.net.UnknownHostException ||
                    err is java.net.ConnectException ||
                    err is java.net.SocketTimeoutException ||
                    err is javax.net.ssl.SSLException ->
                    "Offline or mirror unreachable for ${assetId.title}. Check internet and tap Retry."
                raw.contains("404") ->
                    "Mirror returned HTTP 404 for ${assetId.fileName}. Tap Retry to try alternate mirrors."
                raw.contains("403") || raw.contains("429") ->
                    "Mirror rate-limited (${raw.take(40)}) — tap Retry in a moment."
                raw.isNotBlank() -> raw
                else -> "Download failed for ${assetId.fileName} — tap Retry."
            }
        }

        fun computeFileSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).buffered(64 * 1024).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    md.update(buf, 0, r)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun pvmSlugForAsset(assetId: VmAssetId): String =
            assetId.name.lowercase().removePrefix("avf_")

        fun pvmImageDir(filesDir: File, assetId: VmAssetId): File =
            File(File(filesDir, "pvm_images"), pvmSlugForAsset(assetId))

        enum class ArchiveFormat(val description: String) {
            ZSTD("zstd (28 B5 2F FD)"),
            XZ("xz (FD 37 7A 58 5A 00)"),
            GZIP("gzip (1F 8B)"),
            ZIP("zip (50 4B 03 04)"),
            DEB_AR("deb/ar (!<arch>)"),
            TAR("tar (POSIX ustar / stream)"),
            UNKNOWN("unknown")
        }

        fun detectArchiveFormat(file: File): ArchiveFormat {
            if (!file.exists() || file.length() < 2L) return ArchiveFormat.UNKNOWN
            return runCatching {
                FileInputStream(file).use { fis ->
                    val buf = ByteArray(512)
                    val read = fis.read(buf)
                    if (read < 2) return ArchiveFormat.UNKNOWN
                    when {
                        read >= 4 && buf[0] == 0x28.toByte() && buf[1] == 0xB5.toByte() && buf[2] == 0x2F.toByte() && buf[3] == 0xFD.toByte() ->
                            ArchiveFormat.ZSTD
                        read >= 6 && buf[0] == 0xFD.toByte() && buf[1] == '7'.code.toByte() && buf[2] == 'z'.code.toByte() &&
                            buf[3] == 'X'.code.toByte() && buf[4] == 'Z'.code.toByte() && buf[5] == 0x00.toByte() ->
                            ArchiveFormat.XZ
                        read >= 2 && buf[0] == 0x1F.toByte() && buf[1] == 0x8B.toByte() ->
                            ArchiveFormat.GZIP
                        read >= 4 && buf[0] == 0x50.toByte() && buf[1] == 0x4B.toByte() && (buf[2] == 0x03.toByte() || buf[2] == 0x05.toByte()) ->
                            ArchiveFormat.ZIP
                        read >= 8 && String(buf, 0, 8, Charsets.US_ASCII) == "!<arch>\n" ->
                            ArchiveFormat.DEB_AR
                        read >= 262 && buf[257] == 'u'.code.toByte() && buf[258] == 's'.code.toByte() && buf[259] == 't'.code.toByte() &&
                            buf[260] == 'a'.code.toByte() && buf[261] == 'r'.code.toByte() ->
                            ArchiveFormat.TAR
                        read >= 512 && isLikelyTarHeader(buf) ->
                            ArchiveFormat.TAR
                        else -> ArchiveFormat.UNKNOWN
                    }
                }
            }.getOrDefault(ArchiveFormat.UNKNOWN)
        }

        private fun isLikelyTarHeader(header: ByteArray): Boolean {
            if (header.size < 512 || header.all { it == 0.toByte() }) return false
            val chksumStr = String(header, 148, 8, Charsets.US_ASCII).trim('\u0000', ' ')
            if (chksumStr.isNotEmpty() && chksumStr.all { it in '0'..'7' }) return true
            val name = String(header, 0, 100, Charsets.US_ASCII).takeWhile { it != '\u0000' }
            return name.isNotBlank() && name.all { it.code in 32..126 }
        }

        fun isGzipFile(file: File): Boolean = detectArchiveFormat(file) == ArchiveFormat.GZIP
        fun isXzFile(file: File): Boolean = detectArchiveFormat(file) == ArchiveFormat.XZ
        fun isZstdFile(file: File): Boolean = detectArchiveFormat(file) == ArchiveFormat.ZSTD
        fun isZipFile(file: File): Boolean = detectArchiveFormat(file) == ArchiveFormat.ZIP
        fun isDebArFile(file: File): Boolean = detectArchiveFormat(file) == ArchiveFormat.DEB_AR
        fun isTarFile(file: File): Boolean = detectArchiveFormat(file) == ArchiveFormat.TAR

        /**
         * Streaming Zstd frame decompression using Android-native zstd-jni AAR (16 KB aligned, zero sun.misc.Unsafe).
         */
        fun decompressZstdStreamToInputStream(input: InputStream): InputStream {
            return ZstdInputStream(input).apply {
                setContinuous(true)
            }
        }

        fun unpackArchiveToDirectory(archiveFile: File, destDir: File): TarExtractResult {
            val archiveBytes = archiveFile.length()
            if (archiveBytes > 1L * 1024L * 1024L) {
                destDir.mkdirs()
                val probeDir = if (destDir.exists()) destDir else destDir.parentFile ?: archiveFile.parentFile ?: destDir
                val availableBytes = runCatching {
                    StatFs(probeDir.absolutePath).availableBytes
                }.getOrElse {
                    runCatching { probeDir.usableSpace }.getOrDefault(-1L)
                }
                val requiredBytes = archiveBytes.coerceAtMost(Long.MAX_VALUE / 3L) * 3L
                if (availableBytes in 1L until requiredBytes) {
                    val availMb = availableBytes / (1024L * 1024L)
                    val reqMb = requiredBytes / (1024L * 1024L)
                    throw IOException(
                        "Insufficient storage to unpack ${archiveFile.name}: need at least ${reqMb} MB free (3x archive size), only ${availMb} MB available."
                    )
                }
            }
            val format = detectArchiveFormat(archiveFile)
            return when (format) {
                ArchiveFormat.XZ -> unpackTarXzToDirectory(archiveFile, destDir)
                ArchiveFormat.GZIP -> unpackTarGzToDirectory(archiveFile, destDir)
                ArchiveFormat.ZSTD -> {
                    FileInputStream(archiveFile).buffered(64 * 1024).use { fis ->
                        decompressZstdStreamToInputStream(fis).use { zst ->
                            unpackTarStreamToDirectory(zst, destDir)
                        }
                    }
                }
                ArchiveFormat.DEB_AR -> {
                    val count = WinlatorSysrootProvisioner.unpackDebDataToDirectory(archiveFile, destDir)
                    inspectExtractedPvmDirectory(destDir).copy(extractedFileCount = count)
                }
                ArchiveFormat.ZIP -> unpackZipToDirectory(archiveFile, destDir)
                ArchiveFormat.TAR, ArchiveFormat.UNKNOWN -> {
                    FileInputStream(archiveFile).buffered(64 * 1024).use { fis ->
                        unpackTarStreamToDirectory(fis, destDir)
                    }
                }
            }
        }

        fun unpackZipToDirectory(zipFile: File, destDir: File): TarExtractResult {
            destDir.mkdirs()
            val canonicalDest = destDir.canonicalFile
            var count = 0
            ZipInputStream(FileInputStream(zipFile).buffered(64 * 1024)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val cleanName = entry.name.trimStart('/')
                    if (cleanName.isBlank() || cleanName.contains("..")) continue
                    val outFile = File(canonicalDest, cleanName).canonicalFile
                    if (!outFile.path.startsWith(canonicalDest.path + File.separator) && outFile != canonicalDest) {
                        continue
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            zis.copyTo(fos, bufferSize = 32 * 1024)
                        }
                        count++
                    }
                }
            }
            return inspectExtractedPvmDirectory(destDir).copy(extractedFileCount = count)
        }

        fun unpackTarGzToDirectory(tarGzFile: File, destDir: File): TarExtractResult {
            FileInputStream(tarGzFile).use { fis ->
                GzipCompressorInputStream(fis, true).use { gz ->
                    return unpackTarStreamToDirectory(gz, destDir)
                }
            }
        }

        fun unpackTarXzToDirectory(tarXzFile: File, destDir: File): TarExtractResult {
            destDir.mkdirs()
            val canonicalDest = destDir.canonicalFile
            var extractedCount = 0

            FileInputStream(tarXzFile).use { fis ->
                val pushbackIn = java.io.PushbackInputStream(fis, 64 * 1024)
                while (true) {
                    val xzStream = runCatching { XZCompressorInputStream(pushbackIn) }.getOrNull()
                    if (xzStream == null) break
                    val subResult = unpackTarStreamToDirectory(xzStream, canonicalDest)
                    extractedCount += subResult.extractedFileCount
                    val nextByte = runCatching { pushbackIn.read() }.getOrDefault(-1)
                    if (nextByte == -1) {
                        break
                    } else {
                        pushbackIn.unread(nextByte)
                    }
                }
            }
            return inspectExtractedPvmDirectory(destDir).copy(extractedFileCount = extractedCount)
        }

        internal fun unpackTarStreamToDirectory(rawStream: InputStream, destDir: File): TarExtractResult {
            destDir.mkdirs()
            val canonicalDest = destDir.canonicalFile
            var extractedCount = 0

            val tarIn = if (rawStream is TarArchiveInputStream) rawStream else TarArchiveInputStream(rawStream)
            val deferredHardlinks = mutableListOf<Triple<File, String, Int>>()
            while (true) {
                val entry = tarIn.nextTarEntry ?: break

                // Safely normalize leading ./ and / on entry names before path-traversal validation
                var cleanName = entry.name.replace('\\', '/')
                while (cleanName.startsWith("./")) {
                    cleanName = cleanName.substring(2)
                }
                cleanName = cleanName.trimStart('/')
                if (cleanName.isBlank() || cleanName.split('/').any { it == ".." }) {
                    continue
                }

                val outFile = File(canonicalDest, cleanName)
                val resolvedParent = outFile.parentFile?.canonicalFile
                val isInside = (resolvedParent == null || resolvedParent == canonicalDest ||
                    resolvedParent.path.startsWith(canonicalDest.path + File.separator))
                if (!isInside) {
                    continue
                }

                if (entry.isDirectory) {
                    outFile.mkdirs()
                    continue
                }

                val safeLinkFlag: Byte? = try { entry.linkFlag } catch (_: LinkageError) { null }
                val isSymlink = entry.isSymbolicLink || safeLinkFlag == TarArchiveEntry.LF_SYMLINK || safeLinkFlag == '2'.code.toByte() || safeLinkFlag == 2.toByte() || safeLinkFlag == 50.toByte()
                if (isSymlink) {
                    outFile.parentFile?.mkdirs()
                    if (outFile.exists() || java.nio.file.Files.isSymbolicLink(outFile.toPath())) {
                        runCatching { outFile.delete() }
                    }
                    val linkTarget = entry.linkName.orEmpty().ifBlank { "wine" }
                    val finalLinkTarget = if (linkTarget.startsWith("/")) {
                        val targetFile = File(canonicalDest, linkTarget.substring(1))
                        runCatching {
                            outFile.parentFile?.toPath()?.relativize(targetFile.toPath())?.toString() ?: linkTarget
                        }.getOrDefault(linkTarget)
                    } else {
                        linkTarget
                    }

                    val linked = runCatching {
                        Os.symlink(finalLinkTarget, outFile.absolutePath)
                        if (!outFile.exists() && !java.nio.file.Files.isSymbolicLink(outFile.toPath())) {
                            throw IllegalStateException("Os.symlink stubbed on JVM")
                        }
                        true
                    }.getOrElse { e1 ->
                        runCatching {
                            java.nio.file.Files.createSymbolicLink(
                                outFile.toPath(),
                                java.nio.file.Paths.get(finalLinkTarget)
                            )
                            if (!outFile.exists() && !java.nio.file.Files.isSymbolicLink(outFile.toPath())) {
                                throw IllegalStateException("Files.createSymbolicLink stubbed")
                            }
                            true
                        }.getOrElse { e2 ->
                            runCatching {
                                outFile.writeText(finalLinkTarget, Charsets.UTF_8)
                                true
                            }.getOrElse {
                                false
                            }
                        }
                    }
                    if (linked) extractedCount++
                    continue
                }

                val isHardlink = entry.isLink || safeLinkFlag == TarArchiveEntry.LF_LINK || safeLinkFlag == '1'.code.toByte() || safeLinkFlag == 1.toByte() || safeLinkFlag == 49.toByte()
                if (isHardlink) {
                    outFile.parentFile?.mkdirs()
                    val linkTarget = entry.linkName.orEmpty().ifBlank { "bin/wine" }
                    var cleanTarget = linkTarget.replace('\\', '/')
                    while (cleanTarget.startsWith("./")) {
                        cleanTarget = cleanTarget.substring(2)
                    }
                    cleanTarget = cleanTarget.trimStart('/')
                    deferredHardlinks.add(Triple(outFile, cleanTarget, entry.mode))
                    continue
                }

                // Regular file
                outFile.parentFile?.mkdirs()
                if (outFile.exists() || java.nio.file.Files.isSymbolicLink(outFile.toPath())) {
                    runCatching { outFile.delete() }
                }
                FileOutputStream(outFile).use { fos ->
                    tarIn.copyTo(fos, bufferSize = 64 * 1024)
                }
                if ((entry.mode and 0x49) != 0 || entry.mode == 0 || cleanName.startsWith("bin/") || cleanName.endsWith(".so")) {
                    runCatching { outFile.setExecutable(true, false) }
                }
                extractedCount++
            }

            // Second pass: resolve all deferred tar hardlinks (handles both backward & forward hardlink entries cleanly)
            for ((outFile, cleanTarget, mode) in deferredHardlinks) {
                if (cleanTarget.isBlank() || cleanTarget.split('/').any { it == ".." }) continue
                val targetFile = File(canonicalDest, cleanTarget)
                val targetCanon = runCatching { targetFile.canonicalFile }.getOrNull()
                val targetInside = targetCanon != null &&
                    (targetCanon == canonicalDest || targetCanon.path.startsWith(canonicalDest.path + File.separator))
                if (!targetInside) continue
                if (outFile.exists() || java.nio.file.Files.isSymbolicLink(outFile.toPath())) {
                    runCatching { outFile.delete() }
                }
                val copied = if (targetFile.exists() && targetFile.isFile) {
                    runCatching {
                        targetFile.copyTo(outFile, overwrite = true)
                        if ((mode and 0x49) != 0 || mode == 0 || targetFile.canExecute() || cleanTarget.startsWith("bin/") || cleanTarget.endsWith(".so")) {
                            outFile.setExecutable(true, false)
                        }
                        true
                    }.getOrElse { e ->
                        println("HARDLINK COPY FAILED for $outFile -> $targetFile: $e")
                        false
                    }
                } else {
                    false
                }
                if (copied) extractedCount++
            }

            return inspectExtractedPvmDirectory(destDir).copy(extractedFileCount = extractedCount)
        }

        fun inspectExtractedPvmDirectory(
            destDir: File,
            preScannedFiles: List<File>? = null
        ): TarExtractResult {
            val files = preScannedFiles ?: if (destDir.isDirectory) {
                destDir.walkTopDown().filter { it.isFile || java.nio.file.Files.isSymbolicLink(it.toPath()) }.toList()
            } else {
                emptyList()
            }
            val primaryDisk = files
                .filter { f ->
                    val n = f.name.lowercase()
                    n.endsWith(".img") || n.endsWith(".raw") || n.endsWith(".qcow2") || n.endsWith(".iso")
                }
                .maxByOrNull { it.length() }
            val kernel = files.firstOrNull { f ->
                val n = f.name.lowercase()
                n == "kernel" || n == "image" || n.startsWith("vmlinuz") || n.startsWith("vmlinux")
            }
            val initrd = files.firstOrNull { f ->
                val n = f.name.lowercase()
                n.startsWith("initrd") || n.startsWith("initramfs") || n.endsWith(".cpio.gz")
            }
            val bootloader = files.firstOrNull { f ->
                val n = f.name.lowercase()
                n.endsWith(".fd") || n.contains("bootloader") || n.contains("u-boot")
            }
            return TarExtractResult(
                extractedFileCount = files.size,
                primaryDiskImage = primaryDisk,
                kernelFile = kernel,
                initrdFile = initrd,
                bootloaderFile = bootloader
            )
        }

        fun resolveProtectedVmPrimaryTarget(
            filesDir: File,
            assetId: VmAssetId,
            downloadedFile: File
        ): ProtectedVmTarget {
            val slugDir = pvmImageDir(filesDir, assetId)
            val inspected = if (isGzipFile(downloadedFile)) {
                val existing = inspectExtractedPvmDirectory(slugDir)
                if (existing.extractedFileCount > 0) existing else unpackTarGzToDirectory(downloadedFile, slugDir)
            } else if (slugDir.isDirectory) {
                inspectExtractedPvmDirectory(slugDir)
            } else {
                TarExtractResult(0)
            }

            val disk = inspected.primaryDiskImage
            if (disk != null && disk.exists()) {
                val fmt = when {
                    disk.name.endsWith(".qcow2", ignoreCase = true) -> "QCOW2"
                    disk.name.endsWith(".raw", ignoreCase = true) -> "RAW"
                    disk.name.endsWith(".iso", ignoreCase = true) -> "ISO"
                    else -> "IMG"
                }
                return ProtectedVmTarget(
                    primaryPath = disk.absolutePath,
                    displayName = disk.name,
                    format = fmt,
                    sizeBytes = disk.length(),
                    isRootfsDirectory = false,
                    kernelPath = inspected.kernelFile?.absolutePath,
                    initrdPath = inspected.initrdFile?.absolutePath,
                    bootloaderPath = inspected.bootloaderFile?.absolutePath
                )
            }

            if (slugDir.isDirectory && inspected.extractedFileCount > 0) {
                return ProtectedVmTarget(
                    primaryPath = slugDir.absolutePath,
                    displayName = "${slugDir.name}/",
                    format = "ROOTFS",
                    sizeBytes = downloadedFile.length(),
                    isRootfsDirectory = true,
                    kernelPath = inspected.kernelFile?.absolutePath,
                    initrdPath = inspected.initrdFile?.absolutePath,
                    bootloaderPath = inspected.bootloaderFile?.absolutePath
                )
            }

            val fallbackFmt = when {
                downloadedFile.name.endsWith(".raw", ignoreCase = true) -> "RAW"
                downloadedFile.name.endsWith(".qcow2", ignoreCase = true) -> "QCOW2"
                else -> "IMG"
            }
            return ProtectedVmTarget(
                primaryPath = downloadedFile.absolutePath,
                displayName = downloadedFile.name,
                format = fallbackFmt,
                sizeBytes = downloadedFile.length(),
                isRootfsDirectory = false
            )
        }

        fun extractTranslatorBinaryToEngines(
            filesDir: File,
            assetId: VmAssetId,
            archiveOrElf: File
        ): Result<File> = runCatching {
            val engineDir = File(filesDir, "engines").apply { mkdirs() }
            val (targetName, candidateNames) = when (assetId) {
                VmAssetId.BOX64_ARM64_BINARY -> "libbox64.so" to listOf("box64", "libbox64.so")
                VmAssetId.FEX_EMU_ARM64_BINARY -> "libFEXInterpreter.so" to listOf("FEXInterpreter", "libFEXInterpreter.so", "FEXLoader")
                VmAssetId.BOX86_ARM32_WOW64_BINARY -> "libbox86.so" to listOf("box86", "libbox86.so")
                else -> throw IllegalArgumentException("Not a Wine translator asset: $assetId")
            }
            val destFile = File(engineDir, targetName)

            if (QemuVirtualizationEngine.isValidElfBinary(archiveOrElf)) {
                archiveOrElf.copyTo(destFile, overwrite = true)
                destFile.setExecutable(true, false)
                return@runCatching destFile
            }

            val stageDir = File(engineDir, ".stage_${assetId.name}").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            try {
                unpackArchiveToDirectory(archiveOrElf, stageDir)
                if (assetId == VmAssetId.FEX_EMU_ARM64_BINARY) {
                    val fexDlls = stageDir.walkTopDown()
                        .filter {
                            it.isFile && it.length() > 4096L && (
                                it.name.equals("libarm64ecfex.dll", ignoreCase = true) ||
                                    it.name.equals("libwow64fex.dll", ignoreCase = true)
                                )
                        }
                        .toList()
                    if (fexDlls.isNotEmpty()) {
                        val fexDllOut = File(engineDir, "fexcore_dlls").apply { mkdirs() }
                        val copiedDlls = mutableListOf<File>()
                        fexDlls.forEach { dll ->
                            val outFile = File(fexDllOut, dll.name.lowercase())
                            dll.copyTo(outFile, overwrite = true)
                            copiedDlls += outFile
                        }
                        // Propagate FEXCore ARM64EC/WoW64 DLLs strictly into ARM64EC/FEX runtimes (NEVER x86_64 Vanilla/Proton)
                        val wineBase = File(filesDir, "wine_rootfs")
                        if (wineBase.isDirectory) {
                            wineBase.listFiles()?.filter { runtimeDir ->
                                if (!runtimeDir.isDirectory) return@filter false
                                val wineBin = WineEngineFutureGuard.resolveWineBinary(runtimeDir)
                                val isArm64Runtime = (wineBin != null && WineEngineFutureGuard.getElfMachine(wineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64) ||
                                    runtimeDir.name.contains("arm64ec", ignoreCase = true)
                                isArm64Runtime
                            }?.forEach { runtimeDir ->
                                val archWinDir = listOf(
                                    File(runtimeDir, "lib/wine/aarch64-windows"),
                                    File(runtimeDir, "aarch64-windows")
                                ).firstOrNull { it.isDirectory } ?: File(runtimeDir, "aarch64-windows").apply { mkdirs() }
                                copiedDlls.forEach { outDll ->
                                    runCatching {
                                        val dst = File(archWinDir, outDll.name)
                                        ContainerLockManager.unlinkBeforeWrite(dst)
                                        ContainerLockManager.atomicCopy(outDll, dst)
                                    }
                                }
                            }
                        }
                        // Only wire prefixes explicitly configured for ARM64EC / FEX under ContainerLockManager
                        filesDir.listFiles { f -> f.isDirectory && f.name.startsWith("wine_prefix_") }?.forEach { prefix ->
                            val containerId = prefix.name.removePrefix("wine_prefix_vm_").toIntOrNull()
                            val cfg = containerId?.let { WineContainerConfigStore.loadConfig(filesDir, it) }
                            val isArm64EcPrefix = cfg?.preferredBionicRuntime?.contains("arm64ec", ignoreCase = true) == true ||
                                cfg?.translatorEngine == WineTranslatorOption.FEX_EMU
                            if (!isArm64EcPrefix) return@forEach
                            ContainerLockManager.withSyncPrefixLock(prefix) {
                                copiedDlls.forEach { outDll ->
                                    val sys32 = File(prefix, "drive_c/windows/system32").apply { mkdirs() }
                                    val dest = File(sys32, outDll.name)
                                    ContainerLockManager.unlinkBeforeWrite(dest)
                                    ContainerLockManager.atomicCopy(outDll, dest)
                                }
                                runCatching {
                                    WineEngineFutureGuard.syncFexCoreWow64RegistryAndDlls(null, prefix)
                                }
                            }
                        }
                        val candidates = stageDir.walkTopDown()
                            .filter { it.isFile && it.length() > 4096L && QemuVirtualizationEngine.isValidElfBinary(it) }
                            .toList()
                        val runnableMatch = candidates.firstOrNull {
                            ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(it) &&
                                (candidateNames.any { n -> it.name.equals(n, ignoreCase = true) } ||
                                    it.name.contains("fexinterpreter", ignoreCase = true) ||
                                    it.name.contains("fexloader", ignoreCase = true))
                        }
                        if (runnableMatch != null) {
                            runnableMatch.copyTo(destFile, overwrite = true)
                            destFile.setExecutable(true, false)
                            return@runCatching destFile
                        }
                        return@runCatching copiedDlls.first()
                    }
                }
                val candidates = stageDir.walkTopDown()
                    .filter { it.isFile && it.length() > 4096L && QemuVirtualizationEngine.isValidElfBinary(it) }
                    .toList()
                val runnableCandidates = if (assetId == VmAssetId.BOX64_ARM64_BINARY || assetId == VmAssetId.FEX_EMU_ARM64_BINARY) {
                    candidates.filter { ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(it) }
                } else {
                    candidates
                }
                val pool = runnableCandidates.ifEmpty { candidates }
                val match = pool.firstOrNull { f ->
                    candidateNames.any { f.name.equals(it, ignoreCase = true) }
                } ?: pool.firstOrNull { f ->
                    val n = f.name.lowercase()
                    when (assetId) {
                        VmAssetId.BOX64_ARM64_BINARY -> n.contains("box64") && !n.contains("wow")
                        VmAssetId.FEX_EMU_ARM64_BINARY -> n.contains("fexinterpreter") || n.contains("fexloader")
                        VmAssetId.BOX86_ARM32_WOW64_BINARY -> n.contains("box86")
                    }
                } ?: throw IOException("Archive ${archiveOrElf.name} did not contain a valid $targetName ELF binary")

                if (assetId == VmAssetId.BOX64_ARM64_BINARY) {
                    val inspection = ExternalEngineBinaryLocator.inspectArm64Executable(match)
                    if (!inspection.isRunnableOnAndroid) {
                        throw IOException("Box64 binary in ${archiveOrElf.name} is not an Android Bionic ARM64 executable (${inspection.diagnosticReason.ifBlank { "incompatible ABI" }})")
                    }
                }

                match.copyTo(destFile, overwrite = true)
                destFile.setExecutable(true, false)
                destFile
            } finally {
                runCatching { stageDir.deleteRecursively() }
            }
        }
    }
}