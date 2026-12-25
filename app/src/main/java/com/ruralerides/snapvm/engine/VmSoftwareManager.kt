package com.ruralerides.snapvm.engine

import android.content.Context
import com.ruralerides.snapvm.data.VirtualMachineEntity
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

enum class VmSoftwareCategory(val label: String) {
    BROWSERS("Browsers"),
    UTILITIES("Utilities"),
    MEDIA("Media"),
    DEVELOPMENT("Dev Tools"),
    OFFICE_GRAPHICS("Office"),
    GAMING_RUNTIMES("Runtimes & Gaming")
}

/**
 * Curated per-VM software catalog using official live upstream HTTPS releases
 * (GitHub Releases API & official vendor mirrors). Downloaded installers are cached
 * per-VM under `filesDir/vm_software/vm_<id>/` and automatically packaged into a
 * mountable ISO-9660 + Joliet CD-ROM (`vm_<id>_software.iso`).
 */
enum class VmSoftwarePackageId(
    val title: String,
    val subtitle: String,
    val fileName: String,
    val category: VmSoftwareCategory,
    val primaryUrl: String,
    val fallbackUrl: String? = null,
    val githubLatestApiRepo: String? = null,
    val githubAssetPattern: String? = null,
    val approxSizeLabel: String,
    val targetOsHint: String,
    val supportedOsFamilies: Set<String> = setOf("Windows"),
    val supportedArchs: Set<String> = setOf("x86_64", "i386", "aarch64")
) {
    // ── Browsers ───────────────────────────────────────────────────────────────────────────
    SUPERMIUM_WIN7_X64(
        title = "Supermium Browser (Modern Chromium for Win7–11 x64)",
        subtitle = "Actively maintained Chromium backport with modern TLS 1.3 & web standards for Windows 7, 8, 10, and 11.",
        fileName = "supermium_setup_x64.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://github.com/win32ss/supermium/releases",
        githubLatestApiRepo = "win32ss/supermium",
        githubAssetPattern = "64_setup.exe",
        approxSizeLabel = "~115 MB",
        targetOsHint = "Windows 7 / 8 / 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    SUPERMIUM_WIN7_X86(
        title = "Supermium Browser (Modern Chromium for Win7/XP 32-bit)",
        subtitle = "32-bit Chromium backport enabling modern HTTPS websites on 32-bit Windows 7 / Vista / XP.",
        fileName = "supermium_setup_x86.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://github.com/win32ss/supermium/releases",
        githubLatestApiRepo = "win32ss/supermium",
        githubAssetPattern = "32_setup.exe",
        approxSizeLabel = "~105 MB",
        targetOsHint = "Windows 7 / Vista / XP 32-bit",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("i386")
    ),
    FIREFOX_ESR_WIN7_X64(
        title = "Mozilla Firefox 115 ESR (Recommended for YouTube • 32-bit)",
        subtitle = "Official 32-bit Win32 Firefox 115 ESR — immune to Android's 39-bit virtual address ceiling, pre-configured with VP9/H.264 playback, AutoConfig, and TLS 1.3.",
        fileName = "Firefox_115_ESR_Win32.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://download.mozilla.org/?product=firefox-esr115-latest-ssl&os=win&lang=en-US",
        approxSizeLabel = "~55 MB",
        targetOsHint = "Windows 7–11 & Wine WoW64 (32-bit, Recommended for YouTube)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    FIREFOX_LATEST_WIN_X64(
        title = "Mozilla Firefox Latest (Win10/11 x64)",
        subtitle = "Official latest Mozilla Firefox standalone offline installer for Windows 10 and 11.",
        fileName = "Firefox_Latest_Win64.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://download.mozilla.org/?product=firefox-latest-ssl&os=win64&lang=en-US",
        approxSizeLabel = "~64 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    FIREFOX_LATEST_WIN_ARM64(
        title = "Mozilla Firefox Latest (Windows 11 ARM64)",
        subtitle = "Official native ARM64 Mozilla Firefox offline installer for Windows 11 on ARM.",
        fileName = "Firefox_Latest_WinARM64.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://download.mozilla.org/?product=firefox-latest-ssl&os=win64-aarch64&lang=en-US",
        approxSizeLabel = "~62 MB",
        targetOsHint = "Windows 11 ARM64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("aarch64")
    ),
    KMELEON_BROWSER_WIN(
        title = "K-Meleon Browser (Goanna • Blazing Fast on Box64)",
        subtitle = "Ultra-lightweight native Win32 browser tailored for Wine & Box64.",
        fileName = "K-Meleon-Setup.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://sourceforge.net/projects/kmeleon/files/k-meleon/75.1/K-Meleon75.1.exe/download",
        fallbackUrl = "https://sourceforge.net/projects/kmeleon/files/latest/download",
        approxSizeLabel = "~38 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    PALEMOON_BROWSER_WIN64(
        title = "Pale Moon Web Browser (x64 • Fast on Box64)",
        subtitle = "Efficient Goanna-based browser with modern TLS 1.3 and low RAM overhead (live latest release).",
        fileName = "palemoon-win64.installer.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://rm-us.palemoon.org/release/palemoon-35.1.0.win64.installer.exe",
        fallbackUrl = "https://rm-eu.palemoon.org/release/palemoon-35.1.0.win64.installer.exe",
        approxSizeLabel = "~42 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    FILEZILLA_CLIENT_WIN64(
        title = "FileZilla FTP / SFTP Client (x64)",
        subtitle = "Open-source FTP, FTPS, and SFTP file transfer manager for Windows & Wine.",
        fileName = "FileZilla_win64-setup.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://sourceforge.net/projects/filezilla/files/latest/download",
        fallbackUrl = "https://sourceforge.net/projects/filezilla/files/FileZilla_Client/",
        approxSizeLabel = "~12 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    CPUZ_PORTABLE_ZIP(
        title = "CPU-Z Portable Hardware Diagnostics (.zip)",
        subtitle = "Portable ZIP automatically extracted to C:\\Program Files\\CPU-Z\\ for instant Start Menu launch.",
        fileName = "cpu-z_portable.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.cpuid.com/cpu-z/cpu-z_2.15-en.zip",
        fallbackUrl = "https://download.cpuid.com/cpu-z/cpu-z_2.12-en.zip",
        approxSizeLabel = "~3 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    FURMARK_3D_TEST(
        title = "FurMark / DirectX 3D Graphics Test",
        subtitle = "GPU OpenGL / Vulkan / DirectX 3D benchmark and framerate verifier.",
        fileName = "FurMark_Setup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://www.geeks3d.com/dl/get/738",
        fallbackUrl = "https://geeks3d.com/dl/get/738",
        approxSizeLabel = "~18 MB",
        targetOsHint = "Windows 10 / 11 & Wine Vulkan",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    FREETUBE_PORTABLE_ZIP(
        title = "FreeTube (Portable Desktop YouTube Client)",
        subtitle = "Ad-free standalone YouTube player extracted to C:\\Program Files\\FreeTube\\ with Electron no-sandbox shims.",
        fileName = "freetube-win-x64-portable.zip",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://github.com/FreeTubeApp/FreeTube/releases",
        githubLatestApiRepo = "FreeTubeApp/FreeTube",
        githubAssetPattern = "win-x64-portable.zip",
        approxSizeLabel = "~98 MB",
        targetOsHint = "Windows 10 / 11 & Wine (YouTube)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    MPV_PORTABLE_ZIP(
        title = "MPV (Portable Video Player • Box64)",
        subtitle = "Lightweight portable MPV / mpv.net video player extracted to C:\\Program Files\\MPV\\ with Pulse/ALSA audio support.",
        fileName = "mpv-net-portable-x64.zip",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://github.com/mpvnet-player/mpv.net/releases",
        githubLatestApiRepo = "mpvnet-player/mpv.net",
        githubAssetPattern = "portable",
        approxSizeLabel = "~50 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    GPU_Z_WIN(
        title = "GPU-Z Graphics & Vulkan / DirectX Diagnostics",
        subtitle = "Official TechPowerUp GPU-Z adapter, shader, Vulkan & DirectX diagnostic utility.",
        fileName = "GPU-Z.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://raw.githubusercontent.com/ScoopInstaller/Extras/master/bucket/gpu-z.json",
        approxSizeLabel = "~10 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DX9_10_11_LEGACY_RUNTIME(
        title = "DirectX 9/10/11 Legacy Runtime (d3dx9 / xinput / d3dcompiler_47)",
        subtitle = "Full Microsoft DirectX June 2010 legacy runtime installing d3dx9, xinput, and d3dcompiler_47 DLLs for 3D apps and games.",
        fileName = "directx_Jun2010_redist.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe",
        fallbackUrl = "https://download.microsoft.com/download/1/7/1/1718CCC4-6315-4D8E-9543-8E28A4E18C4C/dxwebsetup.exe",
        approxSizeLabel = "~96 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Gaming",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    OPENGL_DX_CUBE_TEST(
        title = "OpenGL / DirectX 3D Cube Test (GPU Caps)",
        subtitle = "Spinning 3D cube & shader stress test verifying Turnip Vulkan / DXVK / OpenGL rendering inside Wine.",
        fileName = "GPU_Caps_Viewer_Setup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://www.geeks3d.com/dl/get/734",
        fallbackUrl = "https://geeks3d.com/dl/get/734",
        approxSizeLabel = "~14 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine 3D Test",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),

    // ── Utilities & System Tools ───────────────────────────────────────────────────────────
    SEVEN_ZIP_WIN_X64(
        title = "7-Zip File Archiver (x64)",
        subtitle = "Official Igor Pavlov 7-Zip installer for .7z, .zip, .rar, .tar, and .iso archive extraction.",
        fileName = "7z2606-x64.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://www.7-zip.org/a/7z2606-x64.exe",
        fallbackUrl = "https://www.7-zip.org/a/7z2409-x64.exe",
        githubLatestApiRepo = "ip7z/7zip",
        githubAssetPattern = "-x64.exe",
        approxSizeLabel = "~1.6 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    SEVEN_ZIP_WIN_X86(
        title = "7-Zip File Archiver (32-bit x86)",
        subtitle = "Official 32-bit 7-Zip installer for Windows XP / Vista / 7 x86.",
        fileName = "7z2606.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://www.7-zip.org/a/7z2606.exe",
        fallbackUrl = "https://www.7-zip.org/a/7z2409.exe",
        approxSizeLabel = "~1.3 MB",
        targetOsHint = "Windows XP / 7 32-bit",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("i386")
    ),
    SEVEN_ZIP_WIN_ARM64(
        title = "7-Zip File Archiver (Windows ARM64)",
        subtitle = "Official native ARM64 7-Zip installer for Windows 11 ARM64.",
        fileName = "7z2606-arm64.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/ip7z/7zip/releases/download/26.06/7z2606-arm64.exe",
        fallbackUrl = "https://www.7-zip.org/a/7z2301-arm64.exe",
        githubLatestApiRepo = "ip7z/7zip",
        githubAssetPattern = "-arm64.exe",
        approxSizeLabel = "~1.6 MB",
        targetOsHint = "Windows 11 ARM64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("aarch64")
    ),
    NOTEPAD_PLUS_PLUS_X64(
        title = "Notepad++ Code & Text Editor (x64)",
        subtitle = "Fast, lightweight tabbed code and configuration editor from official GitHub releases.",
        fileName = "npp_installer_x64.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases",
        githubLatestApiRepo = "notepad-plus-plus/notepad-plus-plus",
        githubAssetPattern = "Installer.x64.exe",
        approxSizeLabel = "~4.8 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    EVERYTHING_SEARCH_X64(
        title = "Everything Instant File Search (x64)",
        subtitle = "Instant NTFS file and folder search utility by Voidtools with minimal RAM usage.",
        fileName = "Everything-1.4.1.1032.x64-Setup.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://www.voidtools.com/Everything-1.4.1.1032.x64-Setup.exe",
        fallbackUrl = "https://www.voidtools.com/Everything-1.4.1.1026.x64-Setup.exe",
        approxSizeLabel = "~1.8 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    SYSINTERNALS_PROCEXP(
        title = "Microsoft Sysinternals Process Explorer",
        subtitle = "Official Microsoft Sysinternals advanced task manager, DLL viewer, and GPU/CPU monitor.",
        fileName = "ProcessExplorer.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.sysinternals.com/files/ProcessExplorer.zip",
        approxSizeLabel = "~3.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 (x64 / x86 / ARM64)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386", "aarch64")
    ),
    SHAREX_SCREENSHOT(
        title = "ShareX Screen Capture & Recorder",
        subtitle = "Open-source screen capture, annotation, and GIF/video recording toolkit.",
        fileName = "ShareX-setup.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/ShareX/ShareX/releases",
        githubLatestApiRepo = "ShareX/ShareX",
        githubAssetPattern = "-setup.exe",
        approxSizeLabel = "~10 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),

    // ── Media & Players ────────────────────────────────────────────────────────────────────
    VLC_MEDIA_PLAYER_WIN64(
        title = "VLC Media Player (64-bit)",
        subtitle = "Official VideoLAN VLC offline installer playing virtually any video, DVD, or audio format.",
        fileName = "vlc-3.0.24-win64.exe",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://get.videolan.org/vlc/3.0.24/win64/vlc-3.0.24-win64.exe",
        fallbackUrl = "https://get.videolan.org/vlc/3.0.21/win64/vlc-3.0.21-win64.exe",
        approxSizeLabel = "~43 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    VLC_MEDIA_PLAYER_WIN32(
        title = "VLC Media Player (32-bit)",
        subtitle = "Official 32-bit VideoLAN VLC offline installer for Windows XP / Vista / 7 x86.",
        fileName = "vlc-3.0.24-win32.exe",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://get.videolan.org/vlc/3.0.24/win32/vlc-3.0.24-win32.exe",
        fallbackUrl = "https://get.videolan.org/vlc/3.0.21/win32/vlc-3.0.21-win32.exe",
        approxSizeLabel = "~41 MB",
        targetOsHint = "Windows XP / 7 32-bit",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("i386")
    ),
    AUDACITY_WIN64(
        title = "Audacity Audio Recorder & Editor (x64)",
        subtitle = "Open-source multitrack audio editor and waveform recorder from official GitHub releases.",
        fileName = "audacity-win-64bit.exe",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://github.com/audacity/audacity/releases",
        githubLatestApiRepo = "audacity/audacity",
        githubAssetPattern = "win-64bit.exe",
        approxSizeLabel = "~35 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),

    // ── Development Tools ──────────────────────────────────────────────────────────────────
    GIT_FOR_WINDOWS_X64(
        title = "Git for Windows + Git Bash (x64)",
        subtitle = "Official Git CLI, Git Bash POSIX shell, OpenSSH, and curl toolkit for Windows.",
        fileName = "Git-64-bit.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/git-for-windows/git/releases",
        githubLatestApiRepo = "git-for-windows/git",
        githubAssetPattern = "64-bit.exe",
        approxSizeLabel = "~65 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    VSCODIUM_WIN_X64(
        title = "VSCodium IDE (Open-Source VS Code x64)",
        subtitle = "Telemetry-free community build of Visual Studio Code from official VSCodium GitHub releases.",
        fileName = "VSCodiumUserSetup-x64.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/VSCodium/vscodium/releases",
        githubLatestApiRepo = "VSCodium/vscodium",
        githubAssetPattern = "VSCodiumUserSetup-x64-",
        approxSizeLabel = "~95 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    PYTHON_38_WIN7_X64(
        title = "Python 3.8.10 (Official Win7 x64)",
        subtitle = "Last official Python.org 64-bit release supporting Windows 7 SP1 out of the box.",
        fileName = "python-3.8.10-amd64.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://www.python.org/ftp/python/3.8.10/python-3.8.10-amd64.exe",
        approxSizeLabel = "~27 MB",
        targetOsHint = "Windows 7 SP1 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    PYTHON_312_WIN_X64(
        title = "Python 3.12.7 (Win10/11 x64)",
        subtitle = "Official Python.org 3.12 64-bit installer with pip and IDLE for Windows 10 and 11.",
        fileName = "python-3.12.7-amd64.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://www.python.org/ftp/python/3.12.7/python-3.12.7-amd64.exe",
        approxSizeLabel = "~26 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),

    // ── Office, Documents & Security ───────────────────────────────────────────────────────
    SUMATRA_PDF_X64(
        title = "SumatraPDF Reader (PDF, EPUB, DJVU, CBZ)",
        subtitle = "Ultra-fast, lightweight document viewer ideal for virtual machines.",
        fileName = "SumatraPDF-3.5.2-64-install.exe",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://www.sumatrapdfreader.org/dl/rel/3.5.2/SumatraPDF-3.5.2-64-install.exe",
        approxSizeLabel = "~8 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    KEEPASSXC_WIN_X64(
        title = "KeePassXC Password Manager (x64)",
        subtitle = "Open-source offline password vault (MSI installer) from official KeePassXC GitHub releases.",
        fileName = "KeePassXC-Win64.msi",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://github.com/keepassxreboot/keepassxc/releases",
        githubLatestApiRepo = "keepassxreboot/keepassxc",
        githubAssetPattern = "Win64.msi",
        approxSizeLabel = "~30 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),

    ONLYOFFICE_WIN_X64(
        title = "ONLYOFFICE Desktop Editors (Word, Excel, PowerPoint x64)",
        subtitle = "Full Microsoft Office-compatible document, spreadsheet, and presentation suite from official GitHub releases.",
        fileName = "DesktopEditors_x64.exe",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://github.com/ONLYOFFICE/DesktopEditors/releases",
        githubLatestApiRepo = "ONLYOFFICE/DesktopEditors",
        githubAssetPattern = "DesktopEditors_x64.exe",
        approxSizeLabel = "~220 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    LIBREOFFICE_WIN_X64(
        title = "LibreOffice Office Suite (Writer, Calc, Impress x64)",
        subtitle = "Official Document Foundation full offline Office suite MSI installer (resolved live from stable mirror).",
        fileName = "LibreOffice_Win_x86-64.msi",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://download.documentfoundation.org/libreoffice/stable/26.8.3/win/x86_64/LibreOffice_26.8.3_Win_x86-64.msi",
        fallbackUrl = "https://downloadarchive.documentfoundation.org/libreoffice/old/24.8.4.2/win/x86_64/LibreOffice_24.8.4.2_Win_x86-64.msi",
        approxSizeLabel = "~345 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    VSCODE_WIN_X64(
        title = "Visual Studio Code (Official Microsoft User Setup x64)",
        subtitle = "Official Microsoft VS Code desktop IDE installer with live redirect to the latest stable Windows x64 build.",
        fileName = "VSCodeUserSetup-x64.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://update.code.visualstudio.com/latest/win32-x64-user/stable",
        approxSizeLabel = "~98 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    THUNDERBIRD_WIN_X64(
        title = "Mozilla Thunderbird Email & Calendar (x64)",
        subtitle = "Official Mozilla Thunderbird standalone offline desktop email, calendar, and RSS client.",
        fileName = "Thunderbird_Setup_Win64.exe",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://download.mozilla.org/?product=thunderbird-latest-ssl&os=win64&lang=en-US",
        approxSizeLabel = "~65 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    GIMP_WIN_X64(
        title = "GIMP Photo & Image Editor (x64)",
        subtitle = "Official GNU Image Manipulation Program full desktop photo retouching & compositing suite.",
        fileName = "gimp-setup-x64.exe",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://download.gimp.org/gimp/v3.2/windows/gimp-3.2.4-setup.exe",
        fallbackUrl = "https://download.gimp.org/gimp/v2.10/windows/gimp-2.10.38-setup-1.exe",
        approxSizeLabel = "~295 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    INKSCAPE_WIN_X64(
        title = "Inkscape Vector Graphics Studio (x64)",
        subtitle = "Official Inkscape SVG vector illustration, logo design, and desktop publishing suite.",
        fileName = "inkscape-1.4.4_2026-05-05_dcaf3e7-x64_mHK170m.7z",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://media.inkscape.org/dl/resources/file/inkscape-1.4.4_2026-05-05_dcaf3e7-x64_mHK170m.7z",
        approxSizeLabel = "~130 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    KRITA_WIN_X64(
        title = "Krita Digital Painting & Illustration Studio (x64)",
        subtitle = "Official KDE Krita professional painting, concept art, and animation studio (resolved live from KDE stable).",
        fileName = "krita-x64-setup.exe",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://download.kde.org/stable/krita/5.3.5/krita-x64-5.3.5-setup.exe",
        fallbackUrl = "https://download.kde.org/Attic/krita/5.2.6/krita-x64-5.2.6-setup.exe",
        approxSizeLabel = "~150 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    BLENDER_WIN_X64(
        title = "Blender 3D Modeling & Animation Suite (x64 LTS)",
        subtitle = "Official Blender LTS Windows x64 MSI installer for 3D sculpting, modeling, and rendering.",
        fileName = "blender-windows-x64.msi",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://download.blender.org/release/Blender4.5/blender-4.5.17-windows-x64.msi",
        fallbackUrl = "https://download.blender.org/release/Blender4.2/blender-4.2.3-windows-x64.msi",
        approxSizeLabel = "~330 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    OBS_STUDIO_WIN_X64(
        title = "OBS Studio Screen Recording & Streaming (x64)",
        subtitle = "Official Open Broadcaster Software release from obsproject/obs-studio GitHub.",
        fileName = "OBS-Studio-Windows-Installer.exe",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://github.com/obsproject/obs-studio/releases",
        githubLatestApiRepo = "obsproject/obs-studio",
        githubAssetPattern = "Windows-Installer.exe",
        approxSizeLabel = "~135 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),

    // ── Runtimes & Gaming ──────────────────────────────────────────────────────────────────
    STEAM_CLIENT_WIN(
        title = "Steam PC Gaming Client (Official Valve Installer)",
        subtitle = "Downloads official SteamSetup.exe from Valve's CDN directly into your Wine container Downloads folder (pre-configured with CEF no-sandbox fixes).",
        fileName = "SteamSetup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://cdn.fastly.steamstatic.com/client/installer/SteamSetup.exe",
        fallbackUrl = "https://cdn.cloudflare.steamstatic.com/client/installer/SteamSetup.exe",
        approxSizeLabel = "~2.3 MB",
        targetOsHint = "Windows 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    HEROIC_GAMES_LAUNCHER_WIN(
        title = "Heroic Games Launcher (Epic Games, GOG & Amazon)",
        subtitle = "Open-source Windows launcher for Epic Games Store, GOG, and Amazon Prime Gaming libraries from official GitHub releases.",
        fileName = "Heroic-Setup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/Heroic-Games-Launcher/HeroicGamesLauncher/releases",
        githubLatestApiRepo = "Heroic-Games-Launcher/HeroicGamesLauncher",
        githubAssetPattern = "Setup.exe",
        approxSizeLabel = "~115 MB",
        targetOsHint = "Windows 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    PLAYNITE_GAME_LAUNCHER_WIN(
        title = "Playnite Game Library Manager & Fullscreen UI",
        subtitle = "Unifies Steam, Epic, GOG, Battle.net & emulator libraries with controller-friendly Fullscreen Mode.",
        fileName = "PlayniteSetup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/JosefNemec/Playnite/releases",
        githubLatestApiRepo = "JosefNemec/Playnite",
        githubAssetPattern = ".exe",
        approxSizeLabel = "~38 MB",
        targetOsHint = "Windows 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    DISCORD_DESKTOP_WIN(
        title = "Discord Gaming Voice, Chat & Overlay (x64)",
        subtitle = "Official Discord Windows desktop client downloaded straight from Discord's live CDN.",
        fileName = "DiscordSetup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://discord.com/api/downloads/distributions/app/installers/latest?channel=stable&platform=win&arch=x64",
        approxSizeLabel = "~95 MB",
        targetOsHint = "Windows 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    DIRECTX_END_USER_RUNTIME(
        title = "DirectX End-User Runtime (D3DX9 / XAudio / XInput)",
        subtitle = "Official Microsoft DirectX June 2010 web runtime fixing missing d3dx9_43.dll, xinput1_3.dll & xaudio2_7.dll in PC games.",
        fileName = "dxwebsetup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://download.microsoft.com/download/1/7/1/1718CCC4-6315-4D8E-9543-8E28A4E18C4C/dxwebsetup.exe",
        approxSizeLabel = "~0.3 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Gaming",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DOTNET_DESKTOP_8_WIN_X64(
        title = "Microsoft .NET 8 Desktop Runtime (x64)",
        subtitle = "Official Microsoft .NET 8 Windows Desktop runtime required by modern game launchers, mod managers & C# apps.",
        fileName = "windowsdesktop-runtime-8-win-x64.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://aka.ms/dotnet/8.0/windowsdesktop-runtime-win-x64.exe",
        approxSizeLabel = "~56 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    RETROARCH_WIN_X64(
        title = "RetroArch Multi-Console Emulator Suite (x64)",
        subtitle = "Official Libretro RetroArch Windows 64-bit setup with full gamepad & shader support (resolved live).",
        fileName = "RetroArch-Win64-setup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://buildbot.libretro.com/stable/1.22.2/windows/x86_64/RetroArch-Win64-setup.exe",
        fallbackUrl = "https://buildbot.libretro.com/stable/1.19.1/windows/x86_64/RetroArch-Win64-setup.exe",
        approxSizeLabel = "~260 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    PPSSPP_WIN_X64(
        title = "PPSSPP Portable Emulator (Windows x64)",
        subtitle = "Official Henrik Rydgård PPSSPP portable Windows 64-bit ZIP with Vulkan & controller support.",
        fileName = "ppsspp_win.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://www.ppsspp.org/files/2_0_1/ppsspp_win.zip",
        fallbackUrl = "https://www.ppsspp.org/files/1_18_1/ppsspp_win.zip",
        approxSizeLabel = "~28 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    MOD_ORGANIZER_2_WIN(
        title = "Mod Organizer 2 (Skyrim / Fallout / PC Game Mods)",
        subtitle = "Virtual filesystem mod manager for Bethesda & PC games from official ModOrganizer2 GitHub releases.",
        fileName = "Mod.Organizer-2-Setup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/ModOrganizer2/modorganizer/releases",
        githubLatestApiRepo = "ModOrganizer2/modorganizer",
        githubAssetPattern = ".exe",
        approxSizeLabel = "~75 MB",
        targetOsHint = "Windows 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    OPENAL_AUDIO_RUNTIME(
        title = "OpenAL 3D Spatial Game Audio Runtime",
        subtitle = "Official OpenAL installer fixing missing OpenAL32.dll audio errors in classic and indie PC titles.",
        fileName = "oalinst.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://www.openal.org/downloads/oalinst.zip",
        fallbackUrl = "https://openal-soft.org/openal-binaries/openal-soft-1.24.2-bin.zip",
        approxSizeLabel = "~0.8 MB",
        targetOsHint = "Windows XP / 7 / 10 / 11 & Wine Gaming",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    WINE_MONO_RUNTIME(
        title = "Wine Mono (.NET Framework / C# / Unity Runtime)",
        subtitle = "Official WineHQ .NET runtime MSI fixing C#, WPF, Unity, and Windows app dependencies inside Wine.",
        fileName = "wine-mono-x86.msi",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://dl.winehq.org/wine/wine-mono/11.3.0/wine-mono-11.3.0-x86.msi",
        fallbackUrl = "https://dl.winehq.org/wine/wine-mono/9.4.0/wine-mono-9.4.0-x86.msi",
        approxSizeLabel = "~54 MB",
        targetOsHint = "Wine Productivity & Gaming Containers",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    WINE_GECKO_X64(
        title = "Wine Gecko 2.47.4 (Embedded HTML / MSHTML Engine x64)",
        subtitle = "Official WineHQ Gecko MSI enabling embedded webviews and HTML help pages in Windows installers & Office apps.",
        fileName = "wine-gecko-2.47.4-x86_64.msi",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://dl.winehq.org/wine/wine-gecko/2.47.4/wine-gecko-2.47.4-x86_64.msi",
        approxSizeLabel = "~55 MB",
        targetOsHint = "Wine Productivity & Gaming Containers",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    VCREDIST_AIO_WIN(
        title = "Visual C++ Redistributable All-in-One (2005–2022)",
        subtitle = "Official abbodi1406/vcredist x86/x64 bundle fixing missing MSVCP/VCRUNTIME DLLs for Windows 7/10/11 apps & games.",
        fileName = "VisualCppRedist_AIO_x86_x64.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/abbodi1406/vcredist/releases",
        githubLatestApiRepo = "abbodi1406/vcredist",
        githubAssetPattern = "x86_x64.exe",
        approxSizeLabel = "~35 MB",
        targetOsHint = "Windows 7 / 10 / 11 (x64 & x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DOSBOX_STAGING_WIN(
        title = "DOSBox Staging (Retro DOS Games inside Windows)",
        subtitle = "Modern open-source DOSBox Staging build from official GitHub releases.",
        fileName = "dosbox-staging-windows.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/dosbox-staging/dosbox-staging/releases",
        githubLatestApiRepo = "dosbox-staging/dosbox-staging",
        githubAssetPattern = "windows-x86_64",
        approxSizeLabel = "~20 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    FOOBAR2000_WIN64(
        title = "Foobar2000 Hi-Fi Audio Player (x64)",
        subtitle = "Advanced freeware audio player with customizable interface, gapless playback, and low RAM usage.",
        fileName = "foobar2000-x64.exe",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://www.foobar2000.org/files/foobar2000-x64_v2.24.1.exe",
        approxSizeLabel = "~6.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    IRFANVIEW_WIN64(
        title = "IrfanView Graphic & Image Viewer (x64)",
        subtitle = "Fast and compact graphic viewer for BMP, JPEG, PNG, GIF, ICO, and RAW with batch conversion.",
        fileName = "irfanview_x64_setup.exe",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://www.irfanview.info/files/iview470_x64_setup.exe",
        fallbackUrl = "https://www.irfanview.info/files/iview467_x64_setup.exe",
        approxSizeLabel = "~6.0 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    GZDOOM_WIN64(
        title = "GZDoom Modern 3D Retro FPS Engine (x64)",
        subtitle = "Enhanced port of the original Doom engine with OpenGL/Vulkan 3D rendering, freelook, and high-res modding.",
        fileName = "gzdoom-bin-Windows-64bit.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/ZDoom/gzdoom/releases",
        githubLatestApiRepo = "ZDoom/gzdoom",
        githubAssetPattern = "Windows-64bit.zip",
        approxSizeLabel = "~22 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    OPENTTD_WIN64(
        title = "OpenTTD Transport Simulation (Win64)",
        subtitle = "Open-source transport tycoon simulation game from official OpenTTD GitHub releases.",
        fileName = "openttd-windows-win64.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/OpenTTD/OpenTTD/releases",
        githubLatestApiRepo = "OpenTTD/OpenTTD",
        githubAssetPattern = "-windows-win64.exe",
        approxSizeLabel = "~13 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Gaming x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    PUTTY_WIN64(
        title = "PuTTY SSH & Telnet Client (x64)",
        subtitle = "Official Simon Tatham SSH and telnet client for network administration and terminal sessions.",
        fileName = "putty-64bit-installer.msi",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://the.earth.li/~sgtatham/putty/latest/w64/putty-64bit-installer.msi",
        approxSizeLabel = "~3.8 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    WINSCP_WIN(
        title = "WinSCP SFTP & FTP Client (Windows)",
        subtitle = "Popular open-source SFTP, FTP, WebDAV, and S3 client for secure file transfer.",
        fileName = "WinSCP-Setup.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://sourceforge.net/projects/winscp/files/latest/download",
        fallbackUrl = "https://sourceforge.net/projects/winscp/files/WinSCP/6.7.2/WinSCP-6.7.2-Setup.exe/download",
        approxSizeLabel = "~11 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    HXD_HEX_EDITOR(
        title = "HxD Hex Editor & Disk Editor (x64)",
        subtitle = "Fast, full-featured hexadecimal editor for raw disk, process memory, and file editing.",
        fileName = "HxDSetup.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://mh-nexus.de/downloads/HxDSetup.zip",
        approxSizeLabel = "~3.0 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine (x64 / x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    SYSINTERNALS_AUTORUNS(
        title = "Microsoft Sysinternals Autoruns (Startup & DLL Inspector)",
        subtitle = "Official Microsoft Sysinternals utility showing startup .exe, .dll, shell extensions & registry hooks.",
        fileName = "Autoruns.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.sysinternals.com/files/Autoruns.zip",
        approxSizeLabel = "~3.2 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine (x64 / x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    SYSINTERNALS_PROCMON(
        title = "Microsoft Sysinternals Process Monitor (ProcMon)",
        subtitle = "Official real-time file system, registry & DLL load monitor for debugging Windows apps.",
        fileName = "ProcessMonitor.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.sysinternals.com/files/ProcessMonitor.zip",
        approxSizeLabel = "~3.8 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine (x64 / x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DEPENDENCIES_DLL_INSPECTOR(
        title = "Dependencies PE / DLL Import Analyzer (x64)",
        subtitle = "Modern open-source Dependency Walker inspecting missing .dll imports in Windows .exe binaries.",
        fileName = "Dependencies_x64_Release.zip",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/lucasg/Dependencies/releases",
        githubLatestApiRepo = "lucasg/Dependencies",
        githubAssetPattern = "x64_Release.zip",
        approxSizeLabel = "~3.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    PEAZIP_WIN_X64(
        title = "PeaZip Archive Manager (.7z / .zip / .rar / .wcp / .tar.zst)",
        subtitle = "Open-source file archiver supporting 200+ formats including .cab, .iso, .zst, .xz, and .7z.",
        fileName = "peazip-WIN64.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/peazip/PeaZip/releases",
        githubLatestApiRepo = "peazip/PeaZip",
        githubAssetPattern = "WIN64.exe",
        approxSizeLabel = "~12 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    WINDIRSTAT_WIN_X64(
        title = "WinDirStat Disk Usage Analyzer (x64 MSI)",
        subtitle = "Classic treemap storage inspector packaged as an official .msi installer from GitHub releases.",
        fileName = "WinDirStat-x64.msi",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/windirstat/windirstat/releases",
        githubLatestApiRepo = "windirstat/windirstat",
        githubAssetPattern = "x64.msi",
        approxSizeLabel = "~2.2 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    SQLITESTUDIO_WIN64(
        title = "SQLiteStudio Database Manager (Win64)",
        subtitle = "Open-source SQLite desktop GUI client and SQL query runner from official GitHub releases.",
        fileName = "SQLiteStudio-windows-x64-installer.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/pawelsalawa/sqlitestudio/releases",
        githubLatestApiRepo = "pawelsalawa/sqlitestudio",
        githubAssetPattern = "windows-x64-installer.exe",
        approxSizeLabel = "~42 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    GODOT_ENGINE_WIN64(
        title = "Godot Engine 4 Game Development Studio (Win64)",
        subtitle = "Official portable Godot 4 Windows x64 editor .exe with Vulkan & OpenGL 3D/2D rendering.",
        fileName = "Godot_win64.exe.zip",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/godotengine/godot/releases",
        githubLatestApiRepo = "godotengine/godot",
        githubAssetPattern = "_win64.exe.zip",
        approxSizeLabel = "~65 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    VCREDIST_2015_2022_X64(
        title = "Microsoft Visual C++ 2015–2022 Redistributable (x64)",
        subtitle = "Official Microsoft x64 runtime installing native vcruntime140.dll, msvcp140.dll & ucrtbase.dll.",
        fileName = "vc_redist.x64.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://aka.ms/vs/17/release/vc_redist.x64.exe",
        approxSizeLabel = "~24 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    VCREDIST_2015_2022_X86(
        title = "Microsoft Visual C++ 2015–2022 Redistributable (32-bit x86)",
        subtitle = "Official Microsoft 32-bit runtime installing WoW64 syswow64 vcruntime140.dll & msvcp140.dll.",
        fileName = "vc_redist.x86.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://aka.ms/vs/17/release/vc_redist.x86.exe",
        approxSizeLabel = "~13 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine WoW64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    WINE_GECKO_X86(
        title = "Wine Gecko 2.47.4 (Embedded HTML / MSHTML Engine 32-bit)",
        subtitle = "Official WineHQ 32-bit Gecko MSI enabling HTML controls in 32-bit Windows installers & launchers.",
        fileName = "wine-gecko-2.47.4-x86.msi",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://dl.winehq.org/wine/wine-gecko/2.47.4/wine-gecko-2.47.4-x86.msi",
        approxSizeLabel = "~52 MB",
        targetOsHint = "Wine Productivity & Gaming Containers (WoW64)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    OPENAL_SOFT_DLL_PACK(
        title = "OpenAL Soft 3D Audio DLL Pack (soft_oal.dll / OpenAL32.dll)",
        subtitle = "Official OpenAL Soft Windows binary archive with 32-bit & 64-bit OpenAL DLLs.",
        fileName = "openal-soft-1.24.2-bin.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://openal-soft.org/openal-binaries/openal-soft-1.24.2-bin.zip",
        fallbackUrl = "https://openal-soft.org/openal-binaries/openal-soft-1.23.1-bin.zip",
        approxSizeLabel = "~2.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Gaming",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DXVK_OFFICIAL_DLL_PACK(
        title = "DXVK Direct3D 8/9/10/11-to-Vulkan DLL Pack (d3d8/9/10/11/dxgi)",
        subtitle = "Official doitsujin/dxvk release archive containing native x64 & x32 Direct3D Vulkan DLLs for Wine.",
        fileName = "dxvk-latest.tar.gz",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/doitsujin/dxvk/releases",
        githubLatestApiRepo = "doitsujin/dxvk",
        githubAssetPattern = ".tar.gz",
        approxSizeLabel = "~10 MB",
        targetOsHint = "Wine Vulkan / Turnip Containers",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    VKD3D_PROTON_DLL_PACK(
        title = "VKD3D-Proton Direct3D 12 DLL Pack (d3d12.dll / d3d12core.dll)",
        subtitle = "Official HansKristian-Work/vkd3d-proton release archive with Direct3D 12 Vulkan translation DLLs.",
        fileName = "vkd3d-proton-latest.tar.zst",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/HansKristian-Work/vkd3d-proton/releases",
        githubLatestApiRepo = "HansKristian-Work/vkd3d-proton",
        githubAssetPattern = ".tar.zst",
        approxSizeLabel = "~4.5 MB",
        targetOsHint = "Wine DirectX 12 / Turnip Containers",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DXVK_GPLASYNC_DLL_PACK(
        title = "DXVK-GPLAsync 2.5.3 DirectX 8–11 Async DLL Pack",
        subtitle = "Zero-stutter async shader-compiling DXVK DLLs (d3d8/d3d9/d3d10core/d3d11/dxgi) for Vulkan 1.3.",
        fileName = "dxvk-gplasync-v2.5.3-1.tar.gz",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://gitlab.com/Ph42oN/dxvk-gplasync/-/raw/main/releases/dxvk-gplasync-v2.5.3-1.tar.gz",
        fallbackUrl = "https://github.com/doitsujin/dxvk/releases/download/v2.5.3/dxvk-2.5.3.tar.gz",
        approxSizeLabel = "~11 MB",
        targetOsHint = "Wine Vulkan 1.3 / Turnip Gaming",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DXVK_NVAPI_DLL_PACK(
        title = "DXVK-NVAPI (nvapi64.dll / nvapi.dll)",
        subtitle = "Official jp7677/dxvk-nvapi DLL pack enabling NVIDIA NVAPI spoofing for AAA DirectX titles.",
        fileName = "dxvk-nvapi-v0.9.0.tar.gz",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/jp7677/dxvk-nvapi/releases/download/v0.9.0/dxvk-nvapi-v0.9.0.tar.gz",
        fallbackUrl = "https://github.com/jp7677/dxvk-nvapi/releases/download/v0.8.0/dxvk-nvapi-v0.8.0.tar.gz",
        githubLatestApiRepo = "jp7677/dxvk-nvapi",
        githubAssetPattern = ".tar.gz",
        approxSizeLabel = "~2 MB",
        targetOsHint = "Wine DXVK / VKD3D Gaming",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    CNC_DDRAW_WIN_ZIP(
        title = "CNC-DDraw Classic DirectDraw Wrapper (ddraw.dll)",
        subtitle = "Portable ZIP fixing classic 1995–2004 DirectDraw 2D games with crisp integer scaling & vsync.",
        fileName = "cnc-ddraw.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/FunkyFr3sh/cnc-ddraw/releases/latest/download/cnc-ddraw.zip",
        githubLatestApiRepo = "FunkyFr3sh/cnc-ddraw",
        githubAssetPattern = "cnc-ddraw.zip",
        approxSizeLabel = "~2 MB",
        targetOsHint = "Windows 95–11 & Retro Wine Containers",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    GPU_CAPS_VIEWER_WIN(
        title = "GPU Caps Viewer (OpenGL / Vulkan / DirectX Diagnostics)",
        subtitle = "Geeks3D live GPU capabilities viewer showing Vulkan/OpenGL extensions & built-in 3D stress tests.",
        fileName = "GPU_Caps_Viewer_Setup.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://www.geeks3d.com/dl/get/734",
        fallbackUrl = "https://geeks3d.com/dl/get/734",
        approxSizeLabel = "~14 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine Vulkan",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    HWINFO_PORTABLE_ZIP(
        title = "HWiNFO / LibreHardwareMonitor Portable Diagnostics (.zip)",
        subtitle = "Portable ZIP extracted to C:\\Program Files\\ inspecting CPU, GPU, sensors & DirectX APIs.",
        fileName = "hwinfo_portable.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/LibreHardwareMonitor/LibreHardwareMonitor/releases",
        fallbackUrl = "https://www.sac.sk/download/utildiag/hwi_860.zip",
        githubLatestApiRepo = "LibreHardwareMonitor/LibreHardwareMonitor",
        githubAssetPattern = ".zip",
        approxSizeLabel = "~10 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    VCREDIST_2013_X64(
        title = "Microsoft Visual C++ 2013 Redistributable (x64)",
        subtitle = "Official Microsoft x64 runtime installing msvcr120.dll & msvcp120.dll for 2013–2018 games.",
        fileName = "vcredist_2013_x64.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://aka.ms/highdpimfc2013x64enu",
        approxSizeLabel = "~7 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    VCREDIST_2013_X86(
        title = "Microsoft Visual C++ 2013 Redistributable (32-bit x86)",
        subtitle = "Official Microsoft 32-bit WoW64 msvcr120.dll & msvcp120.dll runtime.",
        fileName = "vcredist_2013_x86.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://aka.ms/highdpimfc2013x86enu",
        approxSizeLabel = "~6.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine WoW64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DOTNET_FRAMEWORK_48_OFFLINE(
        title = "Microsoft .NET Framework 4.8 Offline Runtime",
        subtitle = "Official standalone .NET Framework 4.8 installer for legacy enterprise & gaming utilities.",
        fileName = "ndp48-x86-x64-allos-enu.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://go.microsoft.com/fwlink/?linkid=2088631",
        approxSizeLabel = "~112 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    LIBREWOLF_WIN64(
        title = "LibreWolf Privacy Browser (x64)",
        subtitle = "Hardened privacy-focused Firefox fork paired with automatic Wine Gecko sandbox shims.",
        fileName = "librewolf-setup-x64.exe",
        category = VmSoftwareCategory.BROWSERS,
        primaryUrl = "https://gitlab.com/api/v4/projects/44042130/packages/generic/librewolf/133.0.3-1/librewolf-133.0.3-1-windows-x86_64-setup.exe",
        approxSizeLabel = "~72 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    QBITTORRENT_WIN64(
        title = "qBittorrent Open-Source Client (x64)",
        subtitle = "Lightweight, ad-free Qt BitTorrent client with full IPv4/IPv6 & magnet link support.",
        fileName = "qbittorrent_x64_setup.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://sourceforge.net/projects/qbittorrent/files/latest/download",
        fallbackUrl = "https://sourceforge.net/projects/qbittorrent/files/qbittorrent-win32/qbittorrent-5.0.3/qbittorrent_5.0.3_x64_setup.exe/download",
        approxSizeLabel = "~36 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    OBSIDIAN_WIN64(
        title = "Obsidian Markdown Knowledge Base (x64)",
        subtitle = "Local-first linked Markdown notes with automatic Electron --no-sandbox Wine shim.",
        fileName = "Obsidian-Setup.exe",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://github.com/obsidianmd/obsidian-releases/releases",
        githubLatestApiRepo = "obsidianmd/obsidian-releases",
        githubAssetPattern = ".exe",
        approxSizeLabel = "~65 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    MPCHC_WIN64(
        title = "MPC-HC Media Player Classic (x64)",
        subtitle = "Ultra-lightweight DirectShow/LAV video player that runs smoothly on Box64.",
        fileName = "MPC-HC-x64.exe",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://github.com/clsid2/mpc-hc/releases",
        githubLatestApiRepo = "clsid2/mpc-hc",
        githubAssetPattern = ".x64.exe",
        approxSizeLabel = "~20 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    HANDBRAKE_WIN64(
        title = "HandBrake Video Transcoder (x64)",
        subtitle = "Open-source H.264 / H.265 / AV1 batch video converter and media toolkit.",
        fileName = "HandBrake-x86_64-Win_GUI.exe",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://github.com/HandBrake/HandBrake/releases",
        githubLatestApiRepo = "HandBrake/HandBrake",
        githubAssetPattern = "x86_64-Win_GUI.exe",
        approxSizeLabel = "~25 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    LAZPAINT_PORTABLE_ZIP(
        title = "LazPaint Layered Image Editor (Portable x64 ZIP)",
        subtitle = "Fast native Win64 Paint.NET-style raster editor with layers, PSD/ORA/PNG & zero .NET overhead.",
        fileName = "lazpaint_win64.zip",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://github.com/bgrabitmap/lazpaint/releases",
        githubLatestApiRepo = "bgrabitmap/lazpaint",
        githubAssetPattern = "win64.zip",
        approxSizeLabel = "~9 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    DOUBLE_COMMANDER_PORTABLE_ZIP(
        title = "Double Commander Dual-Pane File Manager (Portable ZIP)",
        subtitle = "Portable ZIP power file manager with tabs, archive browsing & batch rename.",
        fileName = "doublecmd-x86_64-win64.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/doublecmd/doublecmd/releases",
        githubLatestApiRepo = "doublecmd/doublecmd",
        githubAssetPattern = "x86_64-win64.zip",
        approxSizeLabel = "~14 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    CRYSTALDISKMARK_PORTABLE_ZIP(
        title = "CrystalDiskMark Storage Benchmark (Portable ZIP)",
        subtitle = "Portable ZIP benchmark measuring live sequential & random I/O speeds on C:\\ and D:\\.",
        fileName = "CrystalDiskMark_Portable.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://sourceforge.net/projects/crystaldiskmark/files/latest/download",
        fallbackUrl = "https://sourceforge.net/projects/crystaldiskmark/files/9.0.3/CrystalDiskMark9_0_3.zip/download",
        approxSizeLabel = "~5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    AUTOHOTKEY_V2_WIN64(
        title = "AutoHotkey v2 Automation & Macro Engine (x64)",
        subtitle = "Scriptable Windows keyboard macros, window management & automation runtime.",
        fileName = "AutoHotkey_v2_setup.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/AutoHotkey/AutoHotkey/releases",
        githubLatestApiRepo = "AutoHotkey/AutoHotkey",
        githubAssetPattern = "_setup.exe",
        approxSizeLabel = "~4 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    DOSBOX_X_WIN64_ZIP(
        title = "DOSBox-X (DOS & Win9x Retro Emulator Portable ZIP)",
        subtitle = "Feature-rich DOS & classic Windows 95/98 emulator with 3dfx Glide & Roland MIDI.",
        fileName = "dosbox-x-vsbuild-win64.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/joncampbell123/dosbox-x/releases",
        githubLatestApiRepo = "joncampbell123/dosbox-x",
        githubAssetPattern = "vsbuild-win64",
        approxSizeLabel = "~24 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    D3D8TO9_DLL_WRAPPER(
        title = "d3d8to9 Direct3D 8-to-9 DLL Wrapper (d3d8.dll)",
        subtitle = "Official crosire/d3d8to9 drop-in d3d8.dll translating classic DirectX 8 games through DXVK.",
        fileName = "d3d8.dll",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/crosire/d3d8to9/releases/latest/download/d3d8.dll",
        githubLatestApiRepo = "crosire/d3d8to9",
        githubAssetPattern = "d3d8.dll",
        approxSizeLabel = "~0.2 MB",
        targetOsHint = "Windows & Wine DirectX 8 Games",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DXWRAPPER_COMPAT_ZIP(
        title = "DXWrapper DirectX 1–9 / DirectDraw DLL Suite (.zip)",
        subtitle = "Official elishacloud/dxwrapper DLL pack resolving legacy ddraw, d3d8, d3d9 & dinput crashes.",
        fileName = "dxwrapper.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/elishacloud/dxwrapper/releases/latest/download/dxwrapper.zip",
        githubLatestApiRepo = "elishacloud/dxwrapper",
        githubAssetPattern = "dxwrapper.zip",
        approxSizeLabel = "~1.5 MB",
        targetOsHint = "Windows & Wine Classic DirectX Games",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    DINPUTTO8_DLL_WRAPPER(
        title = "dinputto8 DirectInput 1–7 DLL Wrapper (dinput.dll)",
        subtitle = "Official elishacloud/dinputto8 drop-in dinput.dll routing legacy game input through DirectInput 8.",
        fileName = "dinput.dll",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/elishacloud/dinputto8/releases/latest/download/dinput.dll",
        githubLatestApiRepo = "elishacloud/dinputto8",
        githubAssetPattern = "dinput.dll",
        approxSizeLabel = "~0.2 MB",
        targetOsHint = "Windows & Wine Classic Games",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    MGBA_WIN64(
        title = "mGBA Game Boy Advance Emulator (Win64)",
        subtitle = "High-accuracy Game Boy, GBC & GBA emulator with OpenGL shaders and XInput gamepad support.",
        fileName = "mGBA-win64-installer.exe",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/mgba-emu/mgba/releases",
        githubLatestApiRepo = "mgba-emu/mgba",
        githubAssetPattern = "win64-installer.exe",
        approxSizeLabel = "~16 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    MELONDS_WIN64_ZIP(
        title = "melonDS Nintendo DS / DSi Emulator (Portable x64 ZIP)",
        subtitle = "Accurate portable DS/DSi emulator with OpenGL upscaling and controller support.",
        fileName = "melonDS-windows-x86_64.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/melonDS-emu/melonDS/releases",
        githubLatestApiRepo = "melonDS-emu/melonDS",
        githubAssetPattern = "windows-x86_64.zip",
        approxSizeLabel = "~14 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    SNES9X_WIN64_ZIP(
        title = "Snes9x Super Nintendo Emulator (Portable x64 ZIP)",
        subtitle = "Fast, lightweight SNES emulator with Direct3D/OpenGL shaders and low CPU usage.",
        fileName = "snes9x-win32-x64.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/snes9xgit/snes9x/releases",
        githubLatestApiRepo = "snes9xgit/snes9x",
        githubAssetPattern = "win32-x64.zip",
        approxSizeLabel = "~6 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    DUCKSTATION_WIN64_ZIP(
        title = "DuckStation PlayStation 1 Emulator (Portable x64 ZIP)",
        subtitle = "High-performance PS1 emulator supporting Vulkan, D3D11, and OpenGL upscaling.",
        fileName = "duckstation-windows-x64-release.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/stenzek/duckstation/releases",
        githubLatestApiRepo = "stenzek/duckstation",
        githubAssetPattern = "windows-x64-release.zip",
        approxSizeLabel = "~28 MB",
        targetOsHint = "Windows 10 / 11 & Wine Vulkan x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    NOTEPAD3_WIN64(
        title = "Notepad3 Scintilla Code & Text Editor (x64)",
        subtitle = "Blazing-fast native Win32 Scintilla text editor with syntax highlighting and minimal RAM usage.",
        fileName = "Notepad3_x64_Setup.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/rizonesoft/Notepad3/releases",
        githubLatestApiRepo = "rizonesoft/Notepad3",
        githubAssetPattern = "x64_Setup.exe",
        approxSizeLabel = "~6 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    WINMERGE_WIN64(
        title = "WinMerge Visual File & Directory Diff (x64)",
        subtitle = "Native Win32 visual file diff, 3-way merge, and directory comparison tool.",
        fileName = "WinMerge-x64-Setup.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/WinMerge/winmerge/releases",
        githubLatestApiRepo = "WinMerge/winmerge",
        githubAssetPattern = "-x64-Setup.exe",
        approxSizeLabel = "~14 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    DB_BROWSER_SQLITE_WIN64(
        title = "DB Browser for SQLite (x64 MSI)",
        subtitle = "Visual SQLite database creator, table editor, and SQL query tool.",
        fileName = "DB.Browser.for.SQLite-win64.msi",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/sqlitebrowser/sqlitebrowser/releases",
        githubLatestApiRepo = "sqlitebrowser/sqlitebrowser",
        githubAssetPattern = "win64.msi",
        approxSizeLabel = "~19 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    GEANY_IDE_WIN64(
        title = "Geany Fast Lightweight IDE (x64)",
        subtitle = "Compact native IDE supporting 50+ languages with built-in terminal and compiler runner.",
        fileName = "geany-2.0_setup.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://download.geany.org/geany-2.0_setup.exe",
        approxSizeLabel = "~18 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    NODEJS_22_LTS_WIN64(
        title = "Node.js 22 LTS JavaScript Runtime (x64 MSI)",
        subtitle = "Official Node.js 22.14.0 LTS Windows x64 runtime with npm & npx package CLI.",
        fileName = "node-v22.14.0-x64.msi",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://nodejs.org/dist/v22.14.0/node-v22.14.0-x64.msi",
        approxSizeLabel = "~29 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    RIPGREP_CLI_WIN64(
        title = "ripgrep (rg.exe) Recursive Regex Search CLI (x64 ZIP)",
        subtitle = "Ultra-fast native Rust text & code search binary for CMD and Windows scripts.",
        fileName = "ripgrep-x86_64-pc-windows-msvc.zip",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/BurntSushi/ripgrep/releases",
        githubLatestApiRepo = "BurntSushi/ripgrep",
        githubAssetPattern = "x86_64-pc-windows-msvc.zip",
        approxSizeLabel = "~2.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    JQ_JSON_CLI_WIN64(
        title = "jq JSON Processor Standalone Binary (jq-windows-amd64.exe)",
        subtitle = "Official standalone Windows x64 command-line JSON processor and formatter.",
        fileName = "jq-windows-amd64.exe",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/jqlang/jq/releases/latest/download/jq-windows-amd64.exe",
        githubLatestApiRepo = "jqlang/jq",
        githubAssetPattern = "jq-windows-amd64.exe",
        approxSizeLabel = "~2.8 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    NINJA_BUILD_WIN64(
        title = "Ninja Fast Build System (ninja.exe Portable ZIP)",
        subtitle = "High-speed Windows native build runner for C/C++/CMake/Meson toolchains.",
        fileName = "ninja-win.zip",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/ninja-build/ninja/releases/latest/download/ninja-win.zip",
        githubLatestApiRepo = "ninja-build/ninja",
        githubAssetPattern = "ninja-win.zip",
        approxSizeLabel = "~0.3 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    SYSINTERNALS_TCPVIEW(
        title = "Microsoft Sysinternals TCPView (Live Socket Monitor)",
        subtitle = "Official Sysinternals GUI showing live TCP/UDP connections and listening ports.",
        fileName = "TCPView.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.sysinternals.com/files/TCPView.zip",
        approxSizeLabel = "~1.9 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine (x64 / x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    SYSINTERNALS_RAMMAP(
        title = "Microsoft Sysinternals RAMMap (Memory & DLL Map)",
        subtitle = "Official Sysinternals physical memory & loaded module diagnostic utility.",
        fileName = "RAMMap.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.sysinternals.com/files/RAMMap.zip",
        approxSizeLabel = "~1.0 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine (x64 / x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    SYSINTERNALS_HANDLE(
        title = "Microsoft Sysinternals Handle (Open File/DLL CLI)",
        subtitle = "Official Sysinternals CLI listing open file and DLL handles held by Windows processes.",
        fileName = "Handle.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.sysinternals.com/files/Handle.zip",
        approxSizeLabel = "~0.9 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine (x64 / x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    SYSINTERNALS_STRINGS(
        title = "Microsoft Sysinternals Strings (PE/DLL String Scanner)",
        subtitle = "Official Sysinternals CLI scanning Windows .exe and .dll binaries for embedded strings.",
        fileName = "Strings.zip",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://download.sysinternals.com/files/Strings.zip",
        approxSizeLabel = "~0.7 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine (x64 / x86)",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64", "i386")
    ),
    SQLITE3_CLI_WIN64(
        title = "SQLite 3 CLI & Database Tools (sqlite3.exe x64 ZIP)",
        subtitle = "Official sqlite3.exe, sqldiff.exe & sqlite3_analyzer.exe portable Win64 bundle.",
        fileName = "sqlite-tools-win-x64-3510200.zip",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://www.sqlite.org/2026/sqlite-tools-win-x64-3510200.zip",
        approxSizeLabel = "~2.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    CURL_CLI_WIN64(
        title = "cURL Official Windows x64 Binary & TLS Suite (Portable)",
        subtitle = "Official curl.exe HTTP/HTTPS/TLS binary paired with libcurl-x64.dll and CA certificates.",
        fileName = "curl-win64-mingw.zip",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://curl.se/windows/latest.cgi?p=win64-mingw.zip",
        approxSizeLabel = "~7.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    FFMPEG_CLI_WIN64(
        title = "FFmpeg, FFplay & FFprobe Shared Win64 Suite (Portable)",
        subtitle = "Official BtbN shared GPL build with ffmpeg.exe, ffplay.exe, ffprobe.exe & AV DLLs.",
        fileName = "ffmpeg-master-latest-win64-gpl-shared.zip",
        category = VmSoftwareCategory.MEDIA,
        primaryUrl = "https://github.com/BtbN/FFmpeg-Builds/releases/latest/download/ffmpeg-master-latest-win64-gpl-shared.zip",
        githubLatestApiRepo = "BtbN/FFmpeg-Builds",
        githubAssetPattern = "win64-gpl-shared.zip",
        approxSizeLabel = "~52 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    RUFUS_PORTABLE_WIN64(
        title = "Rufus Portable Disk & ISO Utility (Win64 EXE)",
        subtitle = "Standalone portable Rufus utility requiring zero setup wizard.",
        fileName = "rufus-4.16p.exe",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/pbatard/rufus/releases/download/v4.16/rufus-4.16p.exe",
        githubLatestApiRepo = "pbatard/rufus",
        githubAssetPattern = "p.exe",
        approxSizeLabel = "~1.6 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    PE_BEAR_WIN64(
        title = "PE-bear EXE/DLL Reverser & Import Inspector (Portable)",
        subtitle = "Visual PE32/PE64 header, import table & DLL dependency inspector.",
        fileName = "PE-bear_0.7.2_qt5_x64_win_vs17.zip",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/hasherezade/pe-bear/releases/download/v0.7.2/PE-bear_0.7.2_qt5_x64_win_vs17.zip",
        githubLatestApiRepo = "hasherezade/pe-bear",
        githubAssetPattern = "x64_win",
        approxSizeLabel = "~25 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    FLYCAST_WIN64(
        title = "Flycast Dreamcast & Naomi Emulator (Win64 Portable)",
        subtitle = "Portable Sega Dreamcast, Naomi & Atomiswave emulator supporting Vulkan & DX11.",
        fileName = "flycast-win64-2.7.zip",
        category = VmSoftwareCategory.GAMING_RUNTIMES,
        primaryUrl = "https://github.com/flyinghead/flycast/releases/download/v2.7/flycast-win64-2.7.zip",
        githubLatestApiRepo = "flyinghead/flycast",
        githubAssetPattern = "win64",
        approxSizeLabel = "~28 MB",
        targetOsHint = "Windows 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),
    NOTEPADPP_PORTABLE_WIN64(
        title = "Notepad++ 8.7.5 Portable Code Editor (Win64 ZIP)",
        subtitle = "Standalone portable Notepad++ archive ready for instant extraction into Program Files.",
        fileName = "npp.8.7.5.portable.x64.zip",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases/download/v8.7.5/npp.8.7.5.portable.x64.zip",
        githubLatestApiRepo = "notepad-plus-plus/notepad-plus-plus",
        githubAssetPattern = "portable.x64.zip",
        approxSizeLabel = "~5 MB",
        targetOsHint = "Windows 7 / 10 / 11 & Wine x64",
        supportedOsFamilies = setOf("Windows"),
        supportedArchs = setOf("x86_64")
    ),

    // ── Linux Software Packages (ARM64 & x86_64) ───────────────────────────────────────────
    LINUX_NEOVIM_X64(
        title = "Neovim Text Editor (Linux x86_64 AppImage)",
        subtitle = "Official portable Neovim AppImage for Debian, Ubuntu, Fedora, and Arch Linux x86_64 VMs.",
        fileName = "nvim-linux-x86_64.appimage",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/neovim/neovim/releases",
        githubLatestApiRepo = "neovim/neovim",
        githubAssetPattern = "linux-x86_64.appimage",
        approxSizeLabel = "~14 MB",
        targetOsHint = "Linux x86_64",
        supportedOsFamilies = setOf("Linux"),
        supportedArchs = setOf("x86_64")
    ),
    LINUX_NEOVIM_ARM64(
        title = "Neovim Text Editor (Linux ARM64 AppImage)",
        subtitle = "Official portable Neovim ARM64 AppImage for Debian, Ubuntu, and Fedora ARM64 VMs.",
        fileName = "nvim-linux-arm64.appimage",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/neovim/neovim/releases",
        githubLatestApiRepo = "neovim/neovim",
        githubAssetPattern = "linux-arm64.appimage",
        approxSizeLabel = "~14 MB",
        targetOsHint = "Linux ARM64",
        supportedOsFamilies = setOf("Linux"),
        supportedArchs = setOf("aarch64")
    ),
    LINUX_FASTFETCH_X64(
        title = "Fastfetch System Info (Linux x86_64 .deb)",
        subtitle = "Blazing-fast neofetch replacement packaged as an official Debian/Ubuntu .deb.",
        fileName = "fastfetch-linux-amd64.deb",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/fastfetch-cli/fastfetch/releases",
        githubLatestApiRepo = "fastfetch-cli/fastfetch",
        githubAssetPattern = "linux-amd64.deb",
        approxSizeLabel = "~1 MB",
        targetOsHint = "Debian / Ubuntu x86_64",
        supportedOsFamilies = setOf("Linux"),
        supportedArchs = setOf("x86_64")
    ),
    LINUX_FASTFETCH_ARM64(
        title = "Fastfetch System Info (Linux ARM64 .deb)",
        subtitle = "Blazing-fast neofetch replacement packaged as an official ARM64 Debian/Ubuntu .deb.",
        fileName = "fastfetch-linux-aarch64.deb",
        category = VmSoftwareCategory.UTILITIES,
        primaryUrl = "https://github.com/fastfetch-cli/fastfetch/releases",
        githubLatestApiRepo = "fastfetch-cli/fastfetch",
        githubAssetPattern = "linux-aarch64.deb",
        approxSizeLabel = "~1 MB",
        targetOsHint = "Debian / Ubuntu ARM64",
        supportedOsFamilies = setOf("Linux"),
        supportedArchs = setOf("aarch64")
    ),
    LINUX_VSCODIUM_X64(
        title = "VSCodium IDE (Linux x86_64 .deb)",
        subtitle = "Official open-source VS Code Debian/Ubuntu package for Linux x86_64 VMs.",
        fileName = "codium_amd64.deb",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/VSCodium/vscodium/releases",
        githubLatestApiRepo = "VSCodium/vscodium",
        githubAssetPattern = "_amd64.deb",
        approxSizeLabel = "~95 MB",
        targetOsHint = "Debian / Ubuntu x86_64",
        supportedOsFamilies = setOf("Linux"),
        supportedArchs = setOf("x86_64")
    ),
    LINUX_VSCODIUM_ARM64(
        title = "VSCodium IDE (Linux ARM64 .deb)",
        subtitle = "Official open-source VS Code Debian/Ubuntu ARM64 package for Linux ARM64 VMs.",
        fileName = "codium_arm64.deb",
        category = VmSoftwareCategory.DEVELOPMENT,
        primaryUrl = "https://github.com/VSCodium/vscodium/releases",
        githubLatestApiRepo = "VSCodium/vscodium",
        githubAssetPattern = "_arm64.deb",
        approxSizeLabel = "~95 MB",
        targetOsHint = "Debian / Ubuntu ARM64",
        supportedOsFamilies = setOf("Linux"),
        supportedArchs = setOf("aarch64")
    ),
    LINUX_KEEPASSXC_X64(
        title = "KeePassXC Password Manager (Linux x86_64 AppImage)",
        subtitle = "Portable KeePassXC AppImage for any Linux x86_64 VM.",
        fileName = "KeePassXC-x86_64.AppImage",
        category = VmSoftwareCategory.OFFICE_GRAPHICS,
        primaryUrl = "https://github.com/keepassxreboot/keepassxc/releases",
        githubLatestApiRepo = "keepassxreboot/keepassxc",
        githubAssetPattern = "x86_64.AppImage",
        approxSizeLabel = "~55 MB",
        targetOsHint = "Linux x86_64",
        supportedOsFamilies = setOf("Linux"),
        supportedArchs = setOf("x86_64")
    )
}

data class VmSoftwareDownloadState(
    val softwareId: VmSoftwarePackageId,
    val isDownloading: Boolean = false,
    val isPackagingIso: Boolean = false,
    val isDownloaded: Boolean = false,
    val progressPercent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val localFilePath: String? = null,
    val statusMessage: String = "Ready"
)

data class VmPackagedSoftwareIsoInfo(
    val vmId: Int,
    val isoPath: String,
    val isoFileName: String,
    val isoSizeBytes: Long,
    val includedFiles: List<String>
)

/**
 * Per-VM software catalog downloader & ISO-9660/Joliet auto-packager.
 * Each VM has its own isolated directory (`filesDir/vm_software/vm_<id>/`) and packaged CD-ROM
 * (`filesDir/vm_software/vm_<id>_software.iso`) so installed apps never collide between VMs.
 */
class VmSoftwareManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val httpClient = SnapNetworkDnsResolver.newClientBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val softwareRootDir: File = File(context.filesDir, "vm_software").apply { mkdirs() }

    private val _softwareStates = MutableStateFlow<Map<String, VmSoftwareDownloadState>>(emptyMap())
    val softwareStates: StateFlow<Map<String, VmSoftwareDownloadState>> = _softwareStates.asStateFlow()

    private val _packagedIsos = MutableStateFlow<Map<Int, VmPackagedSoftwareIsoInfo>>(emptyMap())
    val packagedIsos: StateFlow<Map<Int, VmPackagedSoftwareIsoInfo>> = _packagedIsos.asStateFlow()

    private val _isPackaging = MutableStateFlow<Map<Int, Boolean>>(emptyMap())
    val isPackaging: StateFlow<Map<Int, Boolean>> = _isPackaging.asStateFlow()

    private val activeJobs = mutableMapOf<String, Job>()

    fun vmSoftwareDir(vmId: Int): File = File(softwareRootDir, "vm_$vmId").apply { mkdirs() }

    fun packagedIsoFile(vmId: Int): File = File(softwareRootDir, "vm_${vmId}_software.iso")

    fun refreshVmSoftware(vmId: Int) {
        val dir = vmSoftwareDir(vmId)
        val updated = _softwareStates.value.toMutableMap()
        val wineAppsDir = File(context.filesDir, "wine_prefix_vm_$vmId/drive_c/SnapVM_Apps")
        VmSoftwarePackageId.entries.forEach { pkg ->
            val key = "${vmId}_${pkg.name}"
            if (activeJobs[key]?.isActive == true) return@forEach
            val existing = findDownloadedFileForSoftware(dir, pkg)
                ?: wineAppsDir.takeIf { it.isDirectory }?.let { findDownloadedFileForSoftware(it, pkg) }
            updated[key] = if (existing != null && existing.length() > 1024L) {
                VmSoftwareDownloadState(
                    softwareId = pkg,
                    isDownloaded = true,
                    progressPercent = 100,
                    bytesDownloaded = existing.length(),
                    totalBytes = existing.length(),
                    localFilePath = existing.absolutePath,
                    statusMessage = if (wineAppsDir.isDirectory && File(wineAppsDir, existing.name).isFile) {
                        "Ready in Wine E:\\ (${DiskImageParser.formatSize(existing.length())})"
                    } else {
                        "Cached (${DiskImageParser.formatSize(existing.length())})"
                    }
                )
            } else {
                VmSoftwareDownloadState(
                    softwareId = pkg,
                    isDownloaded = false,
                    statusMessage = "Ready (${pkg.approxSizeLabel})"
                )
            }
        }
        _softwareStates.value = updated

        val iso = packagedIsoFile(vmId)
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0L }?.map { it.name } ?: emptyList()
        if (iso.exists() && iso.length() > 32768L) {
            _packagedIsos.update {
                it + (vmId to VmPackagedSoftwareIsoInfo(
                    vmId = vmId,
                    isoPath = iso.absolutePath,
                    isoFileName = iso.name,
                    isoSizeBytes = iso.length(),
                    includedFiles = files
                ))
            }
        } else {
            _packagedIsos.update { it - vmId }
        }
    }

    fun downloadAndAutoPackageSoftware(
        vm: VirtualMachineEntity,
        softwareId: VmSoftwarePackageId,
        onPackagedIsoReady: (isoFile: File, summaryMessage: String) -> Unit
    ) {
        val key = "${vm.id}_${softwareId.name}"
        if (activeJobs[key]?.isActive == true) return

        activeJobs[key] = scope.launch(Dispatchers.IO) {
            val dir = vmSoftwareDir(vm.id)
            updateSoftwareState(key, softwareId) {
                it.copy(
                    isDownloading = true,
                    isPackagingIso = false,
                    progressPercent = 0,
                    statusMessage = if (softwareId.githubLatestApiRepo != null) {
                        "Resolving latest ${softwareId.githubLatestApiRepo} release..."
                    } else {
                        "Connecting to official mirror..."
                    }
                )
            }

            val resolvedCandidates = mutableListOf<Pair<String, String>>()
            val liveResolved = resolveLiveUpstreamCandidates(softwareId)
            if (liveResolved.isNotEmpty()) {
                resolvedCandidates.addAll(liveResolved)
            }
            if (softwareId.githubLatestApiRepo != null && softwareId.githubAssetPattern != null) {
                val ghAsset = resolveGithubReleaseAsset(
                    repo = softwareId.githubLatestApiRepo,
                    pattern = softwareId.githubAssetPattern,
                    supportedArchs = softwareId.supportedArchs,
                    supportedOsFamilies = softwareId.supportedOsFamilies
                )
                if (ghAsset != null) {
                    resolvedCandidates.add(ghAsset)
                }
            }
            if (!softwareId.primaryUrl.endsWith("/releases") &&
                !softwareId.primaryUrl.endsWith("/") &&
                !softwareId.primaryUrl.endsWith(".json", ignoreCase = true)
            ) {
                resolvedCandidates.add(softwareId.primaryUrl to softwareId.fileName)
            }
            if (!softwareId.fallbackUrl.isNullOrBlank() && !softwareId.fallbackUrl.endsWith("/")) {
                val fbName = extractSafeCandidateFileName(softwareId.fallbackUrl, softwareId.fileName)
                resolvedCandidates.add(softwareId.fallbackUrl to fbName)
            }

            val dedupedCandidates = resolvedCandidates.distinctBy { it.first }

            if (dedupedCandidates.isEmpty()) {
                updateSoftwareState(key, softwareId) {
                    it.copy(
                        isDownloading = false,
                        statusMessage = "Could not resolve download URL (check internet or try again)."
                    )
                }
                return@launch
            }

            var downloadedFile: File? = null
            var lastError = "Download failed"

            for ((url, targetName) in dedupedCandidates) {
                val safeName = sanitizeFileName(targetName)
                val outFile = File(dir, safeName)
                val partFile = File(dir, "$safeName.part")
                try {
                    val reqBuilder = Request.Builder()
                        .url(url)
                        .header("User-Agent", DOWNLOAD_BROWSER_UA)
                        .header("Accept", "*/*")
                    if (url.contains("geeks3d.com", ignoreCase = true)) {
                        reqBuilder.header("Referer", "https://www.geeks3d.com/")
                    }
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            lastError = "HTTP ${resp.code}"
                            return@use
                        }
                        val contentType = resp.header("Content-Type").orEmpty().lowercase()
                        if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
                            lastError = "Mirror returned HTML webpage instead of binary"
                            return@use
                        }
                        val body = resp.body ?: run {
                            lastError = "Empty HTTP body"
                            return@use
                        }
                        val total = body.contentLength()
                        var copied = 0L
                        var lastEmitMs = 0L
                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { fos ->
                                val buf = ByteArray(64 * 1024)
                                while (isActive) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    if (copied == 0L && looksLikeHtmlPayload(buf, n)) {
                                        lastError = "Mirror returned HTML instead of installer binary"
                                        return@use
                                    }
                                    fos.write(buf, 0, n)
                                    copied += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmitMs >= 160L) {
                                        lastEmitMs = now
                                        val pct = if (total > 0L) ((copied * 100L) / total).toInt().coerceIn(0, 99) else 0
                                        updateSoftwareState(key, softwareId) {
                                            it.copy(
                                                isDownloading = true,
                                                progressPercent = pct,
                                                bytesDownloaded = copied,
                                                totalBytes = total,
                                                statusMessage = if (total > 0L) {
                                                    "Downloading $pct% (${DiskImageParser.formatSize(copied)} / ${DiskImageParser.formatSize(total)})"
                                                } else {
                                                    "Downloading ${DiskImageParser.formatSize(copied)}..."
                                                }
                                            )
                                        }
                                    }
                                }
                                fos.flush()
                            }
                        }
                        if (!isActive) {
                            partFile.delete()
                            throw CancellationException()
                        }
                        val complete = total <= 0L || copied >= total
                        if (complete && partFile.exists() && partFile.length() > 1024L && copied > 1024L) {
                            ContainerLockManager.unlinkBeforeWrite(outFile)
                            if (!partFile.renameTo(outFile)) {
                                partFile.copyTo(outFile, overwrite = true)
                                partFile.delete()
                            }
                            downloadedFile = outFile
                        } else {
                            partFile.delete()
                            if (!complete) {
                                lastError = "Incomplete download ($copied / $total bytes)"
                            }
                        }
                    }
                    if (downloadedFile != null) break
                } catch (e: CancellationException) {
                    partFile.delete()
                    updateSoftwareState(key, softwareId) {
                        it.copy(isDownloading = false, isPackagingIso = false, statusMessage = "Download cancelled")
                    }
                    throw e
                } catch (e: Exception) {
                    partFile.delete()
                    lastError = e.message ?: e.javaClass.simpleName
                }
            }

            val finalFile = downloadedFile
            if (finalFile == null) {
                updateSoftwareState(key, softwareId) {
                    it.copy(
                        isDownloading = false,
                        isPackagingIso = false,
                        statusMessage = "Download failed: $lastError"
                    )
                }
                return@launch
            }

            val isWineEnv = WineContainerConfigStore.isWineEnvironment(vm)
            updateSoftwareState(key, softwareId) {
                it.copy(
                    isDownloading = false,
                    isPackagingIso = !isWineEnv,
                    isDownloaded = true,
                    progressPercent = 100,
                    bytesDownloaded = finalFile.length(),
                    totalBytes = finalFile.length(),
                    localFilePath = finalFile.absolutePath,
                    statusMessage = if (isWineEnv) {
                        "Injecting into Wine E:\\ & C:\\SnapVM_Apps..."
                    } else {
                        "Packaging into Software CD-ROM ISO..."
                    }
                )
            }

            if (isWineEnv) {
                val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
                runCatching {
                    WineContainerConfigStore.ensureWineDosDevices(
                        filesDir = context.filesDir,
                        prefixDir = prefixDir,
                        config = wineCfg
                    )
                }
                val syncReport = runCatching {
                    WineContainerConfigStore.syncCatalogToWinePrefix(
                        filesDir = context.filesDir,
                        containerId = vm.id,
                        prefixDir = prefixDir
                    )
                }.getOrNull()
                runCatching {
                    MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
                        filesDir = context.filesDir,
                        vm = vm,
                        rootfsOrPrefixBaseDir = prefixDir,
                        context = context,
                        wineConfig = wineCfg
                    )
                }
                val injectedFile = File(File(prefixDir, "drive_c/SnapVM_Apps"), finalFile.name)
                val isDllPack = softwareId.name.contains("DLL_PACK") || softwareId == VmSoftwarePackageId.OPENAL_SOFT_DLL_PACK || softwareId.name.contains("CNC_DDRAW")
                val extractedPortableDir = if (finalFile.name.endsWith(".zip", ignoreCase = true)) {
                    if (isDllPack) {
                        WineSoftwareHubCatalog.extractDllPackToSystem32(finalFile, prefixDir).getOrNull()
                        null
                    } else {
                        val folderName = softwareId.title.substringBefore(" (").substringBefore(" —").trim()
                            .ifBlank { finalFile.nameWithoutExtension }
                        WineSoftwareHubCatalog.extractPortableZipToProgramFiles(
                            zipFile = finalFile,
                            prefixDir = prefixDir,
                            appFolderName = folderName
                        ).getOrNull()
                    }
                } else {
                    null
                }
                updateSoftwareState(key, softwareId) {
                    it.copy(
                        isPackagingIso = false,
                        localFilePath = if (injectedFile.isFile) injectedFile.absolutePath else finalFile.absolutePath,
                        statusMessage = if (isDllPack && finalFile.name.endsWith(".zip", ignoreCase = true)) {
                            "Applied DLL pack to system32/syswow64 (${DiskImageParser.formatSize(finalFile.length())})"
                        } else if (extractedPortableDir != null) {
                            "Extracted to C:\\Program Files\\${extractedPortableDir.name} (${DiskImageParser.formatSize(finalFile.length())})"
                        } else {
                            "Ready in Wine E:\\ (${DiskImageParser.formatSize(finalFile.length())})"
                        }
                    )
                }
                val syncedCount = syncReport?.inSnapVmAppsCount ?: 1
                onPackagedIsoReady(
                    if (injectedFile.isFile) injectedFile else finalFile,
                    if (isDllPack && finalFile.name.endsWith(".zip", ignoreCase = true)) {
                        "Applied DLL pack '${finalFile.name}' to Wine system32 & syswow64!"
                    } else if (extractedPortableDir != null) {
                        "Extracted portable app '${finalFile.name}' into C:\\Program Files\\${extractedPortableDir.name} & E:\\!"
                    } else {
                        "Injected '${finalFile.name}' (${DiskImageParser.formatSize(finalFile.length())}) into Wine E:\\ & C:\\SnapVM_Apps ($syncedCount app(s) ready)!"
                    }
                )
            } else if (finalFile.name.endsWith(".iso", ignoreCase = true)) {
                _packagedIsos.update {
                    it + (vm.id to VmPackagedSoftwareIsoInfo(
                        vmId = vm.id,
                        isoPath = finalFile.absolutePath,
                        isoFileName = finalFile.name,
                        isoSizeBytes = finalFile.length(),
                        includedFiles = listOf(finalFile.name)
                    ))
                }
                updateSoftwareState(key, softwareId) {
                    it.copy(
                        isPackagingIso = false,
                        statusMessage = "Mounted ISO (${DiskImageParser.formatSize(finalFile.length())})"
                    )
                }
                onPackagedIsoReady(finalFile, "Downloaded & mounted '${finalFile.name}' on '${vm.name}'")
            } else {
                val packaged = packageAllDownloadedForVmSync(vm)
                updateSoftwareState(key, softwareId) {
                    it.copy(
                        isPackagingIso = false,
                        statusMessage = if (packaged != null) {
                            "Ready on CD-ROM (${DiskImageParser.formatSize(finalFile.length())})"
                        } else {
                            "Downloaded (${DiskImageParser.formatSize(finalFile.length())})"
                        }
                    )
                }
                if (packaged != null) {
                    onPackagedIsoReady(
                        File(packaged.isoPath),
                        "Packaged ${packaged.includedFiles.size} app(s) into ${packaged.isoFileName} (${DiskImageParser.formatSize(packaged.isoSizeBytes)}) & mounted on '${vm.name}'"
                    )
                }
            }
        }
    }

    fun cancelDownload(vmId: Int, softwareId: VmSoftwarePackageId) {
        val key = "${vmId}_${softwareId.name}"
        activeJobs[key]?.cancel()
        activeJobs.remove(key)
        updateSoftwareState(key, softwareId) {
            it.copy(isDownloading = false, isPackagingIso = false, statusMessage = "Cancelled")
        }
    }

    fun deleteDownloadedSoftware(vmId: Int, softwareId: VmSoftwarePackageId) {
        scope.launch(Dispatchers.IO) {
            val dir = vmSoftwareDir(vmId)
            findDownloadedFileForSoftware(dir, softwareId)?.delete()
            refreshVmSoftware(vmId)
        }
    }

    fun clearVmSoftwareCache(vmId: Int, onDone: (String) -> Unit) {
        scope.launch(Dispatchers.IO) {
            vmSoftwareDir(vmId).listFiles()?.forEach { it.delete() }
            packagedIsoFile(vmId).delete()
            refreshVmSoftware(vmId)
            onDone("Cleared cached software & ISO for VM #$vmId")
        }
    }

    fun downloadCustomSoftwareUrlAndPackage(
        vm: VirtualMachineEntity,
        rawUrl: String,
        onComplete: (isoFile: File?, message: String) -> Unit
    ) {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            onComplete(null, "Please enter a valid http:// or https:// software download URL.")
            return
        }
        scope.launch(Dispatchers.IO) {
            _isPackaging.update { it + (vm.id to true) }
            try {
                val dir = vmSoftwareDir(vm.id)
                val guessedName = sanitizeFileName(
                    trimmed.substringAfterLast('/').substringBefore('?').ifBlank { "custom_software.exe" }
                )
                val outFile = File(dir, guessedName)
                val partFile = File(dir, "$guessedName.part")

                val req = Request.Builder()
                    .url(trimmed)
                    .header("User-Agent", DOWNLOAD_BROWSER_UA)
                    .header("Accept", "*/*")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        onComplete(null, "Custom software download failed (HTTP ${resp.code}).")
                        return@launch
                    }
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
                        onComplete(null, "Custom software URL returned an HTML webpage instead of a downloadable binary.")
                        return@launch
                    }
                    val body = resp.body ?: run {
                        onComplete(null, "Custom software URL returned empty body.")
                        return@launch
                    }
                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { fos ->
                            input.copyTo(fos, bufferSize = 64 * 1024)
                            fos.flush()
                        }
                    }
                }
                if (outFile.exists()) outFile.delete()
                if (!partFile.renameTo(outFile)) {
                    partFile.copyTo(outFile, overwrite = true)
                    partFile.delete()
                }
                if (WineContainerConfigStore.isWineEnvironment(vm)) {
                    val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                    val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
                    runCatching {
                        WineContainerConfigStore.ensureWineDosDevices(context.filesDir, prefixDir, wineCfg)
                    }
                    val report = WineContainerConfigStore.syncCatalogToWinePrefix(
                        filesDir = context.filesDir,
                        containerId = vm.id,
                        prefixDir = prefixDir
                    )
                    refreshVmSoftware(vm.id)
                    val injected = File(File(prefixDir, "drive_c/SnapVM_Apps"), outFile.name)
                    onComplete(
                        if (injected.isFile) injected else outFile,
                        "Injected '${outFile.name}' (${DiskImageParser.formatSize(outFile.length())}) into Wine E:\\ & C:\\SnapVM_Apps (${report.inSnapVmAppsCount} file(s) ready)"
                    )
                } else if (outFile.name.endsWith(".iso", ignoreCase = true)) {
                    refreshVmSoftware(vm.id)
                    onComplete(outFile, "Downloaded & mounted custom software ISO '${outFile.name}' (${DiskImageParser.formatSize(outFile.length())})")
                } else {
                    val info = packageAllDownloadedForVmSync(vm)
                    refreshVmSoftware(vm.id)
                    if (info != null) {
                        onComplete(
                            File(info.isoPath),
                            "Packaged '${outFile.name}' into ${info.isoFileName} (${DiskImageParser.formatSize(info.isoSizeBytes)}) & mounted on '${vm.name}'"
                        )
                    } else {
                        onComplete(null, "Failed to package '${outFile.name}' into ISO.")
                    }
                }
            } catch (e: Exception) {
                onComplete(null, "Custom software download error: ${e.message}")
            } finally {
                _isPackaging.update { it + (vm.id to false) }
            }
        }
    }

    fun repackageAllForVm(
        vm: VirtualMachineEntity,
        onComplete: (isoFile: File?, message: String) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val info = packageAllDownloadedForVmSync(vm)
            if (info != null) {
                onComplete(
                    File(info.isoPath),
                    "Built ${info.isoFileName} (${DiskImageParser.formatSize(info.isoSizeBytes)}, ${info.includedFiles.size} app(s)) & mounted on '${vm.name}'"
                )
            } else {
                onComplete(null, "No downloaded software installers yet for '${vm.name}'. Download an app below first.")
            }
        }
    }

    private fun packageAllDownloadedForVmSync(vm: VirtualMachineEntity): VmPackagedSoftwareIsoInfo? {
        _isPackaging.update { it + (vm.id to true) }
        return try {
            val dir = vmSoftwareDir(vm.id)
            val files = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0L }
                ?.sortedBy { it.name.lowercase() }
                .orEmpty()
            if (files.isEmpty()) return null

            val readme = buildString {
                append("SnapVM Studio — Per-VM Software Catalog CD-ROM\r\n")
                append("VM: ${vm.name} (${vm.osFamily} / ${vm.architecture})\r\n")
                append("Packaged installers (${files.size}):\r\n")
                files.forEach { append("  - ${it.name} (${DiskImageParser.formatSize(it.length())})\r\n") }
                append("\r\nHow to install:\r\n")
                if (vm.osFamily.equals("Windows", ignoreCase = true)) {
                    append("1. Open Computer / This PC -> CD Drive (SNAPVM_APPS).\r\n")
                    append("2. Double-click any installer (.exe / .msi) or run Install_Drivers.bat to run all.\r\n")
                } else {
                    append("1. Mount the CD-ROM (sudo mount /dev/sr0 /mnt).\r\n")
                    append("2. Copy .AppImage or install .deb packages with: sudo apt install /mnt/*.deb\r\n")
                }
            }

            val outIso = packagedIsoFile(vm.id)
            val result = IsoImagePackager.packageFilesToIso(
                sourceFiles = files,
                outputIsoFile = outIso,
                volumeLabel = "SNAPVM_APPS",
                readmeText = readme
            )
            val info = VmPackagedSoftwareIsoInfo(
                vmId = vm.id,
                isoPath = result.isoFile.absolutePath,
                isoFileName = result.isoFile.name,
                isoSizeBytes = result.isoSizeBytes,
                includedFiles = files.map { it.name }
            )
            _packagedIsos.update { it + (vm.id to info) }
            info
        } catch (_: Exception) {
            null
        } finally {
            _isPackaging.update { it + (vm.id to false) }
        }
    }

    private fun extractSafeCandidateFileName(url: String, fallbackFileName: String): String {
        val raw = url.substringAfterLast('/').substringBefore('?').substringBefore('#').trim()
        val low = raw.lowercase()
        if (raw.isBlank() || low == "download" || low == "latest" || low == "stable" || !raw.contains('.')) {
            return fallbackFileName
        }
        return raw
    }

    private fun looksLikeHtmlPayload(buf: ByteArray, length: Int): Boolean {
        if (length <= 0) return false
        val sample = String(buf, 0, length.coerceAtMost(256), Charsets.UTF_8).trimStart().lowercase()
        return sample.startsWith("<!doctype html") ||
            sample.startsWith("<html") ||
            sample.startsWith("<head") ||
            sample.startsWith("<?xml") && sample.contains("<html")
    }

    private fun fetchSmallTextPage(url: String): String? {
        return UpstreamRepoCacheManager.fetchText(
            cacheDir = context.cacheDir,
            url = url,
            acceptHeader = "text/html,application/xhtml+xml,*/*",
            client = httpClient
        ).getOrNull()?.bodyText?.take(512_000)
    }

    private fun pickHighestSemver(matches: Sequence<String>): String? =
        matches.distinct().maxWithOrNull { a, b ->
            val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
            val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
            val n = maxOf(pa.size, pb.size)
            for (i in 0 until n) {
                val cmp = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
                if (cmp != 0) return@maxWithOrNull cmp
            }
            0
        }

    /**
     * Resolves live, version-agnostic direct installer URLs from official upstream download pages
     * and directory indexes so version-rotating vendors (Pale Moon, LibreOffice, Krita, VLC, GIMP,
     * Blender, RetroArch, PPSSPP, Everything, Foobar2000, IrfanView, CPU-Z, Wine Mono, OpenAL Soft)
     * never fail with HTTP 404 when a new point release supersedes the pinned version.
     */
    private fun resolveLiveUpstreamCandidates(pkg: VmSoftwarePackageId): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        when (pkg) {
            VmSoftwarePackageId.PALEMOON_BROWSER_WIN64 -> {
                fetchSmallTextPage("https://www.palemoon.org/download.shtml")?.let { html ->
                    Regex("""https?://[^"'\s<>]+/palemoon-([0-9.]+)\.win64\.installer\.exe""", RegexOption.IGNORE_CASE)
                        .findAll(html)
                        .forEach { m ->
                            val u = m.value
                            val fname = u.substringAfterLast('/')
                            out.add(u to fname)
                        }
                }
            }
            VmSoftwarePackageId.LIBREOFFICE_WIN_X64 -> {
                fetchSmallTextPage("https://download.documentfoundation.org/libreoffice/stable/")?.let { html ->
                    val latest = pickHighestSemver(Regex("""href="(\d+\.\d+\.\d+)/"""").findAll(html).map { it.groupValues[1] })
                    if (latest != null) {
                        val fname = "LibreOffice_${latest}_Win_x86-64.msi"
                        out.add("https://download.documentfoundation.org/libreoffice/stable/$latest/win/x86_64/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.KRITA_WIN_X64 -> {
                fetchSmallTextPage("https://download.kde.org/stable/krita/")?.let { html ->
                    val latest = pickHighestSemver(Regex("""href="(\d+\.\d+\.\d+)/"""").findAll(html).map { it.groupValues[1] })
                    if (latest != null) {
                        val fname = "krita-x64-$latest-setup.exe"
                        out.add("https://download.kde.org/stable/krita/$latest/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN64 -> {
                fetchSmallTextPage("https://get.videolan.org/vlc/last/win64/")?.let { html ->
                    val fname = Regex("""href="(vlc-[0-9.]+-win64\.exe)"""").find(html)?.groupValues?.get(1)
                    if (fname != null) {
                        out.add("https://get.videolan.org/vlc/last/win64/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN32 -> {
                fetchSmallTextPage("https://get.videolan.org/vlc/last/win32/")?.let { html ->
                    val fname = Regex("""href="(vlc-[0-9.]+-win32\.exe)"""").find(html)?.groupValues?.get(1)
                    if (fname != null) {
                        out.add("https://get.videolan.org/vlc/last/win32/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.GIMP_WIN_X64 -> {
                fetchSmallTextPage("https://www.gimp.org/downloads/")?.let { html ->
                    Regex("""https?://download\.gimp\.org/[^"'\s<>]+/gimp-[0-9.]+-setup(?:-\d+)?\.exe""", RegexOption.IGNORE_CASE)
                        .find(html)?.value?.let { u ->
                            out.add(u to u.substringAfterLast('/'))
                        }
                }
            }
            VmSoftwarePackageId.BLENDER_WIN_X64 -> {
                fetchSmallTextPage("https://download.blender.org/release/Blender4.5/")?.let { html ->
                    val latest = pickHighestSemver(
                        Regex("""href="blender-(4\.5\.\d+)-windows-x64\.msi"""").findAll(html).map { it.groupValues[1] }
                    )
                    if (latest != null) {
                        val fname = "blender-$latest-windows-x64.msi"
                        out.add("https://download.blender.org/release/Blender4.5/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.RETROARCH_WIN_X64 -> {
                fetchSmallTextPage("https://buildbot.libretro.com/stable/")?.let { html ->
                    val latest = pickHighestSemver(Regex("""href="(\d+\.\d+\.\d+)/"""").findAll(html).map { it.groupValues[1] })
                    if (latest != null) {
                        out.add("https://buildbot.libretro.com/stable/$latest/windows/x86_64/RetroArch-Win64-setup.exe" to "RetroArch-Win64-setup.exe")
                    }
                }
            }
            VmSoftwarePackageId.PPSSPP_WIN_X64 -> {
                fetchSmallTextPage("https://www.ppsspp.org/downloads/")?.let { html ->
                    Regex("""https?://[^"'\s<>]+ppsspp_win[^"'\s<>]*\.zip""", RegexOption.IGNORE_CASE)
                        .find(html)?.value?.let { u ->
                            out.add(u to u.substringAfterLast('/'))
                        }
                }
            }
            VmSoftwarePackageId.EVERYTHING_SEARCH_X64 -> {
                fetchSmallTextPage("https://www.voidtools.com/downloads/")?.let { html ->
                    Regex("""/?(Everything-[0-9.]+\.x64-Setup\.exe)""", RegexOption.IGNORE_CASE)
                        .find(html)?.groupValues?.get(1)?.let { fname ->
                            out.add("https://www.voidtools.com/$fname" to fname)
                        }
                }
            }
            VmSoftwarePackageId.FOOBAR2000_WIN64 -> {
                fetchSmallTextPage("https://www.foobar2000.org/download")?.let { html ->
                    Regex("""/(files/foobar2000[-_]x64[^"'\s<>]*\.exe)""", RegexOption.IGNORE_CASE)
                        .find(html)?.groupValues?.get(1)?.let { rel ->
                            out.add("https://www.foobar2000.org/$rel" to rel.substringAfterLast('/'))
                        }
                }
            }
            VmSoftwarePackageId.IRFANVIEW_WIN64 -> {
                fetchSmallTextPage("https://www.irfanview.info/")?.let { html ->
                    Regex("""https?://[^"'\s<>]+/iview\d+_x64_setup\.exe""", RegexOption.IGNORE_CASE)
                        .find(html)?.value?.let { u ->
                            out.add(u to u.substringAfterLast('/'))
                        }
                }
            }
            VmSoftwarePackageId.CPUZ_PORTABLE_ZIP -> {
                fetchSmallTextPage("https://www.cpuid.com/softwares/cpu-z.html")?.let { html ->
                    Regex("""https?://download\.cpuid\.com/cpu-z/cpu-z_[0-9.]+-en\.zip""", RegexOption.IGNORE_CASE)
                        .find(html)?.value?.let { u ->
                            out.add(u to u.substringAfterLast('/'))
                        }
                }
            }
            VmSoftwarePackageId.WINE_MONO_RUNTIME -> {
                fetchSmallTextPage("https://dl.winehq.org/wine/wine-mono/")?.let { html ->
                    val latest = pickHighestSemver(Regex("""href="(\d+\.\d+\.\d+)/"""").findAll(html).map { it.groupValues[1] })
                    if (latest != null) {
                        val fname = "wine-mono-$latest-x86.msi"
                        out.add("https://dl.winehq.org/wine/wine-mono/$latest/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.OPENAL_SOFT_DLL_PACK -> {
                fetchSmallTextPage("https://openal-soft.org/openal-binaries/")?.let { html ->
                    val latest = pickHighestSemver(
                        Regex("""href="openal-soft-(\d+\.\d+\.\d+)-bin\.zip"""").findAll(html).map { it.groupValues[1] }
                    )
                    if (latest != null) {
                        val fname = "openal-soft-$latest-bin.zip"
                        out.add("https://openal-soft.org/openal-binaries/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.LIBREWOLF_WIN64 -> {
                fetchSmallTextPage("https://librewolf.net/installation/windows/")?.let { html ->
                    Regex("""https?://[^"'\s<>]+librewolf-[^"'\s<>]+windows-x86_64-setup\.exe""", RegexOption.IGNORE_CASE)
                        .find(html)?.value?.let { u ->
                            out.add(u to u.substringAfterLast('/'))
                        }
                }
            }
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X86,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_ARM64 -> {
                val pattern = when (pkg) {
                    VmSoftwarePackageId.SEVEN_ZIP_WIN_X64 -> Regex("""href="a/(7z\d+-x64\.exe)"""")
                    VmSoftwarePackageId.SEVEN_ZIP_WIN_ARM64 -> Regex("""href="a/(7z\d+-arm64\.exe)"""")
                    else -> Regex("""href="a/(7z\d+\.exe)"""")
                }
                fetchSmallTextPage("https://www.7-zip.org/download.html")?.let { html ->
                    pattern.find(html)?.groupValues?.get(1)?.let { fname ->
                        out.add("https://www.7-zip.org/a/$fname" to fname)
                    }
                }
            }
            VmSoftwarePackageId.GPU_Z_WIN -> {
                fetchSmallTextPage("https://raw.githubusercontent.com/ScoopInstaller/Extras/master/bucket/gpu-z.json")?.let { jsonStr ->
                    runCatching {
                        val root = JSONObject(jsonStr)
                        val url64 = root.optJSONObject("architecture")?.optJSONObject("64bit")?.optString("url")
                            ?.takeIf { it.isNotBlank() }
                            ?: root.optString("url").takeIf { it.isNotBlank() }
                        if (url64 != null) {
                            val cleanUrl = url64.substringBefore('#')
                            val fname = cleanUrl.substringAfterLast('/').ifBlank { "GPU-Z.exe" }
                            out.add(cleanUrl to fname)
                        }
                    }
                }
            }
            else -> Unit
        }
        return out
    }

    private fun resolveGithubReleaseAsset(
        repo: String,
        pattern: String,
        supportedArchs: Set<String> = emptySet(),
        supportedOsFamilies: Set<String> = emptySet()
    ): Pair<String, String>? {
        fun extractAsset(releaseJson: JSONObject): Pair<String, String>? {
            val assets = releaseJson.optJSONArray("assets") ?: return null
            return selectBestGithubReleaseAsset(
                assets = assets,
                pattern = pattern,
                supportedArchs = supportedArchs,
                supportedOsFamilies = supportedOsFamilies
            )
        }

        // 1. Try /releases/latest first via UpstreamRepoCacheManager
        try {
            val body = UpstreamRepoCacheManager.fetchText(
                cacheDir = context.cacheDir,
                url = "https://api.github.com/repos/$repo/releases/latest",
                acceptHeader = "application/vnd.github+json",
                client = httpClient
            ).getOrNull()?.bodyText
            if (!body.isNullOrBlank()) {
                extractAsset(JSONObject(body))?.let { return it }
            }
        } catch (_: Exception) {
        }

        // 2. Fallback to /releases?per_page=5 via UpstreamRepoCacheManager
        return try {
            val body = UpstreamRepoCacheManager.fetchText(
                cacheDir = context.cacheDir,
                url = "https://api.github.com/repos/$repo/releases?per_page=5",
                acceptHeader = "application/vnd.github+json",
                client = httpClient
            ).getOrNull()?.bodyText?.trim() ?: return null
            if (!body.startsWith("[")) return null
            val arr = JSONArray(body)
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                extractAsset(rel)?.let { return it }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun findDownloadedFileForSoftware(dir: File, pkg: VmSoftwarePackageId): File? {
        val exact = File(dir, pkg.fileName)
        if (exact.exists() && exact.length() > 1024L) return exact
        val allowsArm64 = pkg.supportedArchs.any { it.equals("aarch64", ignoreCase = true) || it.equals("arm64", ignoreCase = true) }
        val files = dir.listFiles()?.filter { f ->
            if (!f.isFile || f.name.endsWith(".part") || f.length() <= 1024L) return@filter false
            if (!allowsArm64 && isArm64AssetName(f.name)) return@filter false
            true
        } ?: return null
        return when (pkg) {
            VmSoftwarePackageId.SUPERMIUM_WIN7_X64 ->
                files.firstOrNull { it.name.contains("supermium", ignoreCase = true) && it.name.contains("64", ignoreCase = true) }
            VmSoftwarePackageId.SUPERMIUM_WIN7_X86 ->
                files.firstOrNull { it.name.contains("supermium", ignoreCase = true) && it.name.contains("32", ignoreCase = true) }
            VmSoftwarePackageId.KMELEON_BROWSER_WIN ->
                files.firstOrNull { it.name.contains("k-meleon", ignoreCase = true) || it.name.contains("kmeleon", ignoreCase = true) }
            VmSoftwarePackageId.PALEMOON_BROWSER_WIN64 ->
                files.firstOrNull { it.name.contains("palemoon", ignoreCase = true) }
            VmSoftwarePackageId.LIBREWOLF_WIN64 ->
                files.firstOrNull { it.name.contains("librewolf", ignoreCase = true) }
            VmSoftwarePackageId.FILEZILLA_CLIENT_WIN64 ->
                files.firstOrNull { it.name.contains("filezilla", ignoreCase = true) }
            VmSoftwarePackageId.CPUZ_PORTABLE_ZIP ->
                files.firstOrNull { it.name.contains("cpu-z", ignoreCase = true) || it.name.contains("cpuz", ignoreCase = true) }
            VmSoftwarePackageId.FURMARK_3D_TEST ->
                files.firstOrNull { it.name.contains("furmark", ignoreCase = true) }
            VmSoftwarePackageId.GPU_CAPS_VIEWER_WIN ->
                files.firstOrNull { it.name.contains("gpu_caps", ignoreCase = true) || it.name.contains("gpucaps", ignoreCase = true) }
            VmSoftwarePackageId.HWINFO_PORTABLE_ZIP ->
                files.firstOrNull { it.name.contains("hwinfo", ignoreCase = true) || it.name.contains("hwi_", ignoreCase = true) || it.name.contains("librehardwaremonitor", ignoreCase = true) }
            VmSoftwarePackageId.NOTEPAD_PLUS_PLUS_X64 ->
                files.firstOrNull { it.name.contains("npp", ignoreCase = true) }
            VmSoftwarePackageId.EVERYTHING_SEARCH_X64 ->
                files.firstOrNull { it.name.contains("everything", ignoreCase = true) }
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64 ->
                files.firstOrNull { it.name.contains("7z", ignoreCase = true) && it.name.contains("x64", ignoreCase = true) }
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X86 ->
                files.firstOrNull { it.name.contains("7z", ignoreCase = true) && !it.name.contains("x64", ignoreCase = true) && !it.name.contains("arm64", ignoreCase = true) }
            VmSoftwarePackageId.SEVEN_ZIP_WIN_ARM64 ->
                files.firstOrNull { it.name.contains("7z", ignoreCase = true) && it.name.contains("arm64", ignoreCase = true) }
            VmSoftwarePackageId.SHAREX_SCREENSHOT ->
                files.firstOrNull { it.name.contains("sharex", ignoreCase = true) }
            VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN64 ->
                files.firstOrNull { it.name.contains("vlc", ignoreCase = true) && it.name.contains("win64", ignoreCase = true) }
            VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN32 ->
                files.firstOrNull { it.name.contains("vlc", ignoreCase = true) && it.name.contains("win32", ignoreCase = true) }
            VmSoftwarePackageId.AUDACITY_WIN64 ->
                files.firstOrNull { it.name.contains("audacity", ignoreCase = true) }
            VmSoftwarePackageId.GIT_FOR_WINDOWS_X64 ->
                files.firstOrNull { it.name.contains("git", ignoreCase = true) && it.name.contains("64-bit", ignoreCase = true) }
            VmSoftwarePackageId.VSCODIUM_WIN_X64 ->
                files.firstOrNull { it.name.contains("vscodium", ignoreCase = true) && it.name.endsWith(".exe", ignoreCase = true) }
            VmSoftwarePackageId.KEEPASSXC_WIN_X64 ->
                files.firstOrNull { it.name.contains("keepassxc", ignoreCase = true) && it.name.endsWith(".msi", ignoreCase = true) }
            VmSoftwarePackageId.ONLYOFFICE_WIN_X64 ->
                files.firstOrNull { it.name.contains("desktopeditors", ignoreCase = true) && it.name.endsWith(".exe", ignoreCase = true) }
            VmSoftwarePackageId.LIBREOFFICE_WIN_X64 ->
                files.firstOrNull { it.name.contains("libreoffice", ignoreCase = true) }
            VmSoftwarePackageId.GIMP_WIN_X64 ->
                files.firstOrNull { it.name.contains("gimp", ignoreCase = true) }
            VmSoftwarePackageId.INKSCAPE_WIN_X64 ->
                files.firstOrNull { it.name.contains("inkscape", ignoreCase = true) }
            VmSoftwarePackageId.KRITA_WIN_X64 ->
                files.firstOrNull { it.name.contains("krita", ignoreCase = true) }
            VmSoftwarePackageId.BLENDER_WIN_X64 ->
                files.firstOrNull { it.name.contains("blender", ignoreCase = true) }
            VmSoftwarePackageId.OBS_STUDIO_WIN_X64 ->
                files.firstOrNull { it.name.contains("obs-studio", ignoreCase = true) }
            VmSoftwarePackageId.STEAM_CLIENT_WIN ->
                files.firstOrNull { it.name.contains("steamsetup", ignoreCase = true) && it.name.endsWith(".exe", ignoreCase = true) }
            VmSoftwarePackageId.HEROIC_GAMES_LAUNCHER_WIN ->
                files.firstOrNull { it.name.contains("heroic", ignoreCase = true) }
            VmSoftwarePackageId.PLAYNITE_GAME_LAUNCHER_WIN ->
                files.firstOrNull { it.name.contains("playnite", ignoreCase = true) }
            VmSoftwarePackageId.MOD_ORGANIZER_2_WIN ->
                files.firstOrNull { it.name.contains("mod.organizer", ignoreCase = true) || it.name.contains("modorganizer", ignoreCase = true) }
            VmSoftwarePackageId.RETROARCH_WIN_X64 ->
                files.firstOrNull { it.name.contains("retroarch", ignoreCase = true) }
            VmSoftwarePackageId.PPSSPP_WIN_X64 ->
                files.firstOrNull { it.name.contains("ppsspp", ignoreCase = true) }
            VmSoftwarePackageId.WINE_MONO_RUNTIME ->
                files.firstOrNull { it.name.contains("wine-mono", ignoreCase = true) && it.name.endsWith(".msi", ignoreCase = true) }
            VmSoftwarePackageId.WINE_GECKO_X64 ->
                files.firstOrNull { it.name.contains("wine-gecko", ignoreCase = true) && it.name.contains("x86_64", ignoreCase = true) }
            VmSoftwarePackageId.WINE_GECKO_X86 ->
                files.firstOrNull { it.name.contains("wine-gecko", ignoreCase = true) && !it.name.contains("x86_64", ignoreCase = true) }
            VmSoftwarePackageId.OPENAL_SOFT_DLL_PACK ->
                files.firstOrNull { it.name.contains("openal-soft", ignoreCase = true) }
            VmSoftwarePackageId.DXVK_OFFICIAL_DLL_PACK ->
                files.firstOrNull { it.name.startsWith("dxvk-", ignoreCase = true) && !it.name.contains("gplasync", ignoreCase = true) && !it.name.contains("nvapi", ignoreCase = true) }
            VmSoftwarePackageId.DXVK_GPLASYNC_DLL_PACK ->
                files.firstOrNull { it.name.contains("gplasync", ignoreCase = true) }
            VmSoftwarePackageId.DXVK_NVAPI_DLL_PACK ->
                files.firstOrNull { it.name.contains("nvapi", ignoreCase = true) }
            VmSoftwarePackageId.VKD3D_PROTON_DLL_PACK ->
                files.firstOrNull { it.name.contains("vkd3d-proton", ignoreCase = true) }
            VmSoftwarePackageId.CNC_DDRAW_WIN_ZIP ->
                files.firstOrNull { it.name.contains("cnc-ddraw", ignoreCase = true) }
            VmSoftwarePackageId.VCREDIST_AIO_WIN ->
                files.firstOrNull { it.name.contains("visualcppredist", ignoreCase = true) || it.name.contains("vcredist", ignoreCase = true) }
            VmSoftwarePackageId.DOSBOX_STAGING_WIN ->
                files.firstOrNull { it.name.contains("dosbox-staging", ignoreCase = true) }
            VmSoftwarePackageId.DOSBOX_X_WIN64_ZIP ->
                files.firstOrNull { it.name.contains("dosbox-x", ignoreCase = true) }
            VmSoftwarePackageId.FOOBAR2000_WIN64 ->
                files.firstOrNull { it.name.contains("foobar2000", ignoreCase = true) }
            VmSoftwarePackageId.IRFANVIEW_WIN64 ->
                files.firstOrNull { it.name.contains("iview", ignoreCase = true) || it.name.contains("irfanview", ignoreCase = true) }
            VmSoftwarePackageId.GZDOOM_WIN64 ->
                files.firstOrNull { it.name.contains("gzdoom", ignoreCase = true) }
            VmSoftwarePackageId.OPENTTD_WIN64 ->
                files.firstOrNull { it.name.contains("openttd", ignoreCase = true) }
            VmSoftwarePackageId.PUTTY_WIN64 ->
                files.firstOrNull { it.name.contains("putty", ignoreCase = true) }
            VmSoftwarePackageId.WINSCP_WIN ->
                files.firstOrNull { it.name.contains("winscp", ignoreCase = true) }
            VmSoftwarePackageId.HXD_HEX_EDITOR ->
                files.firstOrNull { it.name.contains("hxd", ignoreCase = true) }
            VmSoftwarePackageId.DEPENDENCIES_DLL_INSPECTOR ->
                files.firstOrNull { it.name.contains("dependencies", ignoreCase = true) }
            VmSoftwarePackageId.PEAZIP_WIN_X64 ->
                files.firstOrNull { it.name.contains("peazip", ignoreCase = true) }
            VmSoftwarePackageId.WINDIRSTAT_WIN_X64 ->
                files.firstOrNull { it.name.contains("windirstat", ignoreCase = true) }
            VmSoftwarePackageId.SQLITESTUDIO_WIN64 ->
                files.firstOrNull { it.name.contains("sqlitestudio", ignoreCase = true) }
            VmSoftwarePackageId.GODOT_ENGINE_WIN64 ->
                files.firstOrNull { it.name.contains("godot", ignoreCase = true) }
            VmSoftwarePackageId.QBITTORRENT_WIN64 ->
                files.firstOrNull { it.name.contains("qbittorrent", ignoreCase = true) }
            VmSoftwarePackageId.OBSIDIAN_WIN64 ->
                files.firstOrNull { it.name.contains("obsidian", ignoreCase = true) }
            VmSoftwarePackageId.MPCHC_WIN64 ->
                files.firstOrNull { it.name.contains("mpc-hc", ignoreCase = true) }
            VmSoftwarePackageId.HANDBRAKE_WIN64 ->
                files.firstOrNull { it.name.contains("handbrake", ignoreCase = true) }
            VmSoftwarePackageId.LAZPAINT_PORTABLE_ZIP ->
                files.firstOrNull { it.name.contains("lazpaint", ignoreCase = true) }
            VmSoftwarePackageId.DOUBLE_COMMANDER_PORTABLE_ZIP ->
                files.firstOrNull { it.name.contains("doublecmd", ignoreCase = true) }
            VmSoftwarePackageId.CRYSTALDISKMARK_PORTABLE_ZIP ->
                files.firstOrNull { it.name.contains("crystaldiskmark", ignoreCase = true) }
            VmSoftwarePackageId.AUTOHOTKEY_V2_WIN64 ->
                files.firstOrNull { it.name.contains("autohotkey", ignoreCase = true) }
            VmSoftwarePackageId.LINUX_NEOVIM_X64 ->
                files.firstOrNull { it.name.contains("nvim", ignoreCase = true) && it.name.contains("x86_64", ignoreCase = true) }
            VmSoftwarePackageId.LINUX_NEOVIM_ARM64 ->
                files.firstOrNull { it.name.contains("nvim", ignoreCase = true) && it.name.contains("arm64", ignoreCase = true) }
            VmSoftwarePackageId.LINUX_FASTFETCH_X64 ->
                files.firstOrNull { it.name.contains("fastfetch", ignoreCase = true) && it.name.contains("amd64", ignoreCase = true) }
            VmSoftwarePackageId.LINUX_FASTFETCH_ARM64 ->
                files.firstOrNull { it.name.contains("fastfetch", ignoreCase = true) && it.name.contains("aarch64", ignoreCase = true) }
            VmSoftwarePackageId.LINUX_VSCODIUM_X64 ->
                files.firstOrNull { it.name.contains("codium", ignoreCase = true) && it.name.contains("amd64", ignoreCase = true) }
            VmSoftwarePackageId.LINUX_VSCODIUM_ARM64 ->
                files.firstOrNull { it.name.contains("codium", ignoreCase = true) && it.name.contains("arm64", ignoreCase = true) }
            VmSoftwarePackageId.LINUX_KEEPASSXC_X64 ->
                files.firstOrNull { it.name.contains("keepassxc", ignoreCase = true) && it.name.endsWith(".appimage", ignoreCase = true) }
            VmSoftwarePackageId.FREETUBE_PORTABLE_ZIP ->
                files.firstOrNull { it.name.contains("freetube", ignoreCase = true) }
            VmSoftwarePackageId.MPV_PORTABLE_ZIP ->
                files.firstOrNull { it.name.contains("mpv", ignoreCase = true) }
            VmSoftwarePackageId.GPU_Z_WIN ->
                files.firstOrNull { it.name.contains("gpu-z", ignoreCase = true) || it.name.contains("gpuz", ignoreCase = true) }
            VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME ->
                files.firstOrNull { it.name.contains("directx_jun2010", ignoreCase = true) || it.name.contains("dxwebsetup", ignoreCase = true) }
            VmSoftwarePackageId.OPENGL_DX_CUBE_TEST ->
                files.firstOrNull { it.name.contains("gpu_caps", ignoreCase = true) || it.name.contains("gpucaps", ignoreCase = true) }
            else -> null
        }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80).ifBlank { "software.bin" }

    private fun updateSoftwareState(
        key: String,
        softwareId: VmSoftwarePackageId,
        transform: (VmSoftwareDownloadState) -> VmSoftwareDownloadState
    ) {
        _softwareStates.update { current ->
            val prev = current[key] ?: VmSoftwareDownloadState(softwareId = softwareId)
            current + (key to transform(prev))
        }
    }

    fun recommendedSoftwareIdsForVm(vm: VirtualMachineEntity): Set<VmSoftwarePackageId> =
        Companion.recommendedSoftwareIdsForVm(vm)

    companion object {
        private const val DOWNLOAD_BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val EXCLUDED_DLL_PACKS = setOf(
            VmSoftwarePackageId.OPENAL_SOFT_DLL_PACK,
            VmSoftwarePackageId.DXVK_OFFICIAL_DLL_PACK,
            VmSoftwarePackageId.VKD3D_PROTON_DLL_PACK,
            VmSoftwarePackageId.DXVK_GPLASYNC_DLL_PACK,
            VmSoftwarePackageId.DXVK_NVAPI_DLL_PACK,
            VmSoftwarePackageId.CNC_DDRAW_WIN_ZIP,
            VmSoftwarePackageId.DIRECTX_END_USER_RUNTIME
        )

        fun compatibleSoftwareForVm(vm: VirtualMachineEntity): List<VmSoftwarePackageId> {
            val isBox64OrWine = MicrodroidEl2RootfsBridge.isBox64WineEl2Profile(vm) ||
                vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                vm.engineType == VirtualizationEngineType.BOX64_FEX ||
                vm.name.contains("Wine", ignoreCase = true) ||
                vm.name.contains("Box64", ignoreCase = true)
            val isLinux = vm.osFamily.equals("Linux", ignoreCase = true) && !isBox64OrWine
            val isWindows = isBox64OrWine ||
                vm.osFamily.equals("Windows", ignoreCase = true) ||
                vm.name.contains("Win", ignoreCase = true)
            val all = VmSoftwarePackageId.entries.filter { it !in EXCLUDED_DLL_PACKS }
            val filtered = all.filter { pkg ->
                val archMatch = if (isBox64OrWine) {
                    pkg.supportedArchs.isEmpty() ||
                        QemuCommandBuilder.ARCH_X86_64 in pkg.supportedArchs ||
                        QemuCommandBuilder.ARCH_I386 in pkg.supportedArchs
                } else {
                    pkg.supportedArchs.isEmpty() || vm.architecture in pkg.supportedArchs
                }
                val osMatch = when {
                    isBox64OrWine -> "Windows" in pkg.supportedOsFamilies || "Linux" in pkg.supportedOsFamilies
                    isLinux -> "Linux" in pkg.supportedOsFamilies
                    isWindows -> "Windows" in pkg.supportedOsFamilies
                    else -> true
                }
                archMatch && osMatch
            }
            return filtered.ifEmpty { all }
        }

        /** On-demand official installers recommended for Wine Productivity containers (0 binaries bundled in APK). */
        val WINE_PRODUCTIVITY_ON_DEMAND_PACK: List<VmSoftwarePackageId> = listOf(
            VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64,
            VmSoftwarePackageId.FREETUBE_PORTABLE_ZIP,
            VmSoftwarePackageId.VCREDIST_AIO_WIN,
            VmSoftwarePackageId.WINE_MONO_RUNTIME,
            VmSoftwarePackageId.WINE_GECKO_X64,
            VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME,
            VmSoftwarePackageId.DOTNET_DESKTOP_8_WIN_X64,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64,
            VmSoftwarePackageId.NOTEPAD_PLUS_PLUS_X64,
            VmSoftwarePackageId.SUMATRA_PDF_X64,
            VmSoftwarePackageId.IRFANVIEW_WIN64,
            VmSoftwarePackageId.FOOBAR2000_WIN64,
            VmSoftwarePackageId.ONLYOFFICE_WIN_X64,
            VmSoftwarePackageId.LIBREOFFICE_WIN_X64,
            VmSoftwarePackageId.FIREFOX_LATEST_WIN_X64,
            VmSoftwarePackageId.THUNDERBIRD_WIN_X64,
            VmSoftwarePackageId.PUTTY_WIN64,
            VmSoftwarePackageId.WINSCP_WIN,
            VmSoftwarePackageId.HXD_HEX_EDITOR,
            VmSoftwarePackageId.KEEPASSXC_WIN_X64,
            VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN64,
            VmSoftwarePackageId.MPV_PORTABLE_ZIP,
            VmSoftwarePackageId.GPU_Z_WIN,
            VmSoftwarePackageId.EVERYTHING_SEARCH_X64,
            VmSoftwarePackageId.SHAREX_SCREENSHOT
        )

        /** On-demand official installers recommended for Wine Gaming & Steam containers (0 binaries bundled in APK). */
        val WINE_GAMING_STEAM_ON_DEMAND_PACK: List<VmSoftwarePackageId> = listOf(
            VmSoftwarePackageId.STEAM_CLIENT_WIN,
            VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64,
            VmSoftwarePackageId.HEROIC_GAMES_LAUNCHER_WIN,
            VmSoftwarePackageId.PLAYNITE_GAME_LAUNCHER_WIN,
            VmSoftwarePackageId.DISCORD_DESKTOP_WIN,
            VmSoftwarePackageId.GZDOOM_WIN64,
            VmSoftwarePackageId.OPENTTD_WIN64,
            VmSoftwarePackageId.FOOBAR2000_WIN64,
            VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME,
            VmSoftwarePackageId.DIRECTX_END_USER_RUNTIME,
            VmSoftwarePackageId.GPU_Z_WIN,
            VmSoftwarePackageId.OPENGL_DX_CUBE_TEST,
            VmSoftwarePackageId.VCREDIST_AIO_WIN,
            VmSoftwarePackageId.DOTNET_DESKTOP_8_WIN_X64,
            VmSoftwarePackageId.WINE_MONO_RUNTIME,
            VmSoftwarePackageId.OPENAL_AUDIO_RUNTIME,
            VmSoftwarePackageId.MOD_ORGANIZER_2_WIN,
            VmSoftwarePackageId.RETROARCH_WIN_X64,
            VmSoftwarePackageId.PPSSPP_WIN_X64,
            VmSoftwarePackageId.DOSBOX_STAGING_WIN,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64
        )

        /** On-demand official installers for Creative & Media Studio Wine containers. */
        val WINE_CREATIVE_STUDIO_ON_DEMAND_PACK: List<VmSoftwarePackageId> = listOf(
            VmSoftwarePackageId.VCREDIST_AIO_WIN,
            VmSoftwarePackageId.WINE_MONO_RUNTIME,
            VmSoftwarePackageId.GIMP_WIN_X64,
            VmSoftwarePackageId.IRFANVIEW_WIN64,
            VmSoftwarePackageId.KRITA_WIN_X64,
            VmSoftwarePackageId.INKSCAPE_WIN_X64,
            VmSoftwarePackageId.BLENDER_WIN_X64,
            VmSoftwarePackageId.AUDACITY_WIN64,
            VmSoftwarePackageId.FOOBAR2000_WIN64,
            VmSoftwarePackageId.OBS_STUDIO_WIN_X64,
            VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN64,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64
        )

        /** On-demand official installers for Developer & DevOps IDE Wine containers. */
        val WINE_DEVELOPER_IDE_ON_DEMAND_PACK: List<VmSoftwarePackageId> = listOf(
            VmSoftwarePackageId.VCREDIST_AIO_WIN,
            VmSoftwarePackageId.DOTNET_DESKTOP_8_WIN_X64,
            VmSoftwarePackageId.VSCODE_WIN_X64,
            VmSoftwarePackageId.VSCODIUM_WIN_X64,
            VmSoftwarePackageId.GIT_FOR_WINDOWS_X64,
            VmSoftwarePackageId.PYTHON_312_WIN_X64,
            VmSoftwarePackageId.NOTEPAD_PLUS_PLUS_X64,
            VmSoftwarePackageId.HXD_HEX_EDITOR,
            VmSoftwarePackageId.PUTTY_WIN64,
            VmSoftwarePackageId.WINSCP_WIN,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64,
            VmSoftwarePackageId.SYSINTERNALS_PROCEXP
        )

        /** On-demand official installers for Retro & Classic Win9x/XP Wine containers. */
        val WINE_RETRO_CLASSIC_ON_DEMAND_PACK: List<VmSoftwarePackageId> = listOf(
            VmSoftwarePackageId.GZDOOM_WIN64,
            VmSoftwarePackageId.OPENTTD_WIN64,
            VmSoftwarePackageId.FOOBAR2000_WIN64,
            VmSoftwarePackageId.IRFANVIEW_WIN64,
            VmSoftwarePackageId.DIRECTX_END_USER_RUNTIME,
            VmSoftwarePackageId.OPENAL_AUDIO_RUNTIME,
            VmSoftwarePackageId.VCREDIST_AIO_WIN,
            VmSoftwarePackageId.RETROARCH_WIN_X64,
            VmSoftwarePackageId.DOSBOX_STAGING_WIN,
            VmSoftwarePackageId.PPSSPP_WIN_X64,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64
        )

        /** On-demand minimal core runtimes for Ultra-Lite Safe Mode Wine containers. */
        val WINE_ULTRA_LITE_ON_DEMAND_PACK: List<VmSoftwarePackageId> = listOf(
            VmSoftwarePackageId.VCREDIST_AIO_WIN,
            VmSoftwarePackageId.WINE_MONO_RUNTIME,
            VmSoftwarePackageId.SEVEN_ZIP_WIN_X64,
            VmSoftwarePackageId.NOTEPAD_PLUS_PLUS_X64,
            VmSoftwarePackageId.SUMATRA_PDF_X64
        )

        fun starterPackForEnvironment(
            envType: SnapVmUserspaceContainerTuner.WineEnvironmentType
        ): List<VmSoftwarePackageId> = when (envType) {
            SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING -> WINE_GAMING_STEAM_ON_DEMAND_PACK
            SnapVmUserspaceContainerTuner.WineEnvironmentType.CREATIVE_STUDIO -> WINE_CREATIVE_STUDIO_ON_DEMAND_PACK
            SnapVmUserspaceContainerTuner.WineEnvironmentType.DEVELOPER_WORKSTATION -> WINE_DEVELOPER_IDE_ON_DEMAND_PACK
            SnapVmUserspaceContainerTuner.WineEnvironmentType.RETRO_CLASSIC -> WINE_RETRO_CLASSIC_ON_DEMAND_PACK
            SnapVmUserspaceContainerTuner.WineEnvironmentType.ULTRA_LITE_STABLE -> WINE_ULTRA_LITE_ON_DEMAND_PACK
            SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE -> WINE_PRODUCTIVITY_ON_DEMAND_PACK
        }

        fun recommendedSoftwareIdsForVm(vm: VirtualMachineEntity): Set<VmSoftwarePackageId> {
            val rec = mutableSetOf<VmSoftwarePackageId>()
            val isBox64OrWine = MicrodroidEl2RootfsBridge.isBox64WineEl2Profile(vm) ||
                vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                vm.engineType == VirtualizationEngineType.BOX64_FEX ||
                vm.name.contains("Wine", ignoreCase = true) ||
                vm.name.contains("Box64", ignoreCase = true)
            if (isBox64OrWine) {
                val envType = if (vm.wineEnvironmentType.isNotBlank()) {
                    SnapVmUserspaceContainerTuner.WineEnvironmentType.fromId(vm.wineEnvironmentType)
                } else if (vm.name.contains("gaming", ignoreCase = true) || vm.name.contains("steam", ignoreCase = true)) {
                    SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
                } else {
                    SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE
                }
                rec.addAll(starterPackForEnvironment(envType))
                return rec
            }

            val isArm64 = vm.architecture == QemuCommandBuilder.ARCH_AARCH64
            val is32Bit = vm.architecture == QemuCommandBuilder.ARCH_I386
            val nameLow = "${vm.name} ${vm.primaryImageName}".lowercase()
            val isWin7 = nameLow.contains("win7") || nameLow.contains("win 7") ||
                nameLow.contains("windows 7") || nameLow.contains("vista")
            val isLinux = vm.osFamily.equals("Linux", ignoreCase = true)
            val isWindows = vm.osFamily.equals("Windows", ignoreCase = true) || nameLow.contains("win")

            if (isLinux) {
                if (isArm64) {
                    rec.add(VmSoftwarePackageId.LINUX_FASTFETCH_ARM64)
                    rec.add(VmSoftwarePackageId.LINUX_NEOVIM_ARM64)
                    rec.add(VmSoftwarePackageId.LINUX_VSCODIUM_ARM64)
                } else {
                    rec.add(VmSoftwarePackageId.LINUX_FASTFETCH_X64)
                    rec.add(VmSoftwarePackageId.LINUX_NEOVIM_X64)
                    rec.add(VmSoftwarePackageId.LINUX_VSCODIUM_X64)
                    rec.add(VmSoftwarePackageId.LINUX_KEEPASSXC_X64)
                }
                return rec
            }

            if (isWindows) {
                when {
                    isArm64 -> {
                        rec.add(VmSoftwarePackageId.FIREFOX_LATEST_WIN_ARM64)
                        rec.add(VmSoftwarePackageId.SEVEN_ZIP_WIN_ARM64)
                        rec.add(VmSoftwarePackageId.SYSINTERNALS_PROCEXP)
                    }
                    is32Bit -> {
                        rec.add(VmSoftwarePackageId.SUPERMIUM_WIN7_X86)
                        rec.add(VmSoftwarePackageId.SEVEN_ZIP_WIN_X86)
                        rec.add(VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN32)
                        rec.add(VmSoftwarePackageId.VCREDIST_AIO_WIN)
                    }
                    isWin7 -> {
                        rec.add(VmSoftwarePackageId.SUPERMIUM_WIN7_X64)
                        rec.add(VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64)
                        rec.add(VmSoftwarePackageId.SEVEN_ZIP_WIN_X64)
                        rec.add(VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN64)
                        rec.add(VmSoftwarePackageId.NOTEPAD_PLUS_PLUS_X64)
                        rec.add(VmSoftwarePackageId.SUMATRA_PDF_X64)
                        rec.add(VmSoftwarePackageId.VCREDIST_AIO_WIN)
                        rec.add(VmSoftwarePackageId.PYTHON_38_WIN7_X64)
                    }
                    else -> {
                        rec.add(VmSoftwarePackageId.FIREFOX_LATEST_WIN_X64)
                        rec.add(VmSoftwarePackageId.SEVEN_ZIP_WIN_X64)
                        rec.add(VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN64)
                        rec.add(VmSoftwarePackageId.NOTEPAD_PLUS_PLUS_X64)
                        rec.add(VmSoftwarePackageId.GIT_FOR_WINDOWS_X64)
                        rec.add(VmSoftwarePackageId.VSCODIUM_WIN_X64)
                        rec.add(VmSoftwarePackageId.VCREDIST_AIO_WIN)
                    }
                }
            }
            return rec
        }

        fun isArm64AssetName(name: String): Boolean {
            val low = name.lowercase()
            return low.contains("arm64") || low.contains("aarch64")
        }

        fun isX86OrX64AssetName(name: String): Boolean {
            val low = name.lowercase()
            return low.contains("x86_64") || low.contains("x86_x64") || low.contains("amd64") ||
                low.contains("win64") || low.contains("win32") ||
                low.contains("-x64") || low.contains("_x64") || low.contains(".x64") ||
                low.contains("-x86") || low.contains("_x86") || low.contains("i386") || low.contains("i686")
        }

        /**
         * Selects the best matching GitHub release asset while strictly preventing
         * cross-architecture mismatches (such as falling back to `VisualCppRedist_AIO-arm64.exe`
         * for an x86_64 Wine/Windows package).
         */
        fun selectBestGithubReleaseAsset(
            assets: JSONArray,
            pattern: String,
            supportedArchs: Set<String> = emptySet(),
            supportedOsFamilies: Set<String> = emptySet()
        ): Pair<String, String>? {
            val allowsArm64 = supportedArchs.isEmpty() ||
                supportedArchs.any { it.equals("aarch64", ignoreCase = true) || it.equals("arm64", ignoreCase = true) }
            val allowsX86 = supportedArchs.isEmpty() ||
                supportedArchs.any { it.equals("x86_64", ignoreCase = true) || it.equals("i386", ignoreCase = true) }
            val windowsOnly = supportedOsFamilies.isNotEmpty() &&
                supportedOsFamilies.all { it.equals("Windows", ignoreCase = true) }

            fun isCompatibleAsset(name: String): Boolean {
                val low = name.lowercase()
                if (low.endsWith(".sha256") || low.endsWith(".sha512") || low.endsWith(".sig") ||
                    low.endsWith(".asc") || low.endsWith(".blockmap") || low.endsWith(".txt")
                ) {
                    return false
                }
                if (!allowsArm64 && isArm64AssetName(low)) return false
                if (!allowsX86 && allowsArm64 && isX86OrX64AssetName(low) && !isArm64AssetName(low)) return false
                if (windowsOnly && (
                        low.endsWith(".dmg") || low.endsWith(".pkg") || low.endsWith(".deb") ||
                            low.endsWith(".rpm") || low.endsWith(".appimage") ||
                            low.contains("macos") || low.contains("darwin") || low.contains("linux")
                        )
                ) {
                    return false
                }
                return true
            }

            var partialPatternMatch: Pair<String, String>? = null
            var fallbackPair: Pair<String, String>? = null
            val baseStem = pattern.substringBeforeLast('.').takeIf { it.length >= 4 }

            for (i in 0 until assets.length()) {
                val obj = assets.optJSONObject(i) ?: continue
                val name = obj.optString("name", "")
                val dlUrl = obj.optString("browser_download_url", "")
                if (name.isBlank() || dlUrl.isBlank()) continue
                if (!isCompatibleAsset(name)) continue
                if (name.contains(pattern, ignoreCase = true)) {
                    return dlUrl to name
                }
                if (partialPatternMatch == null && baseStem != null && name.contains(baseStem, ignoreCase = true)) {
                    partialPatternMatch = dlUrl to name
                }
                if (fallbackPair == null && (
                        name.endsWith(".exe", ignoreCase = true) ||
                            name.endsWith(".msi", ignoreCase = true) ||
                            name.endsWith(".zip", ignoreCase = true) ||
                            name.endsWith(".tar.gz", ignoreCase = true) ||
                            name.endsWith(".tar.zst", ignoreCase = true) ||
                            name.endsWith(".deb", ignoreCase = true) ||
                            name.endsWith(".AppImage", ignoreCase = true)
                        )
                ) {
                    fallbackPair = dlUrl to name
                }
            }
            return partialPatternMatch ?: fallbackPair
        }
    }
}
