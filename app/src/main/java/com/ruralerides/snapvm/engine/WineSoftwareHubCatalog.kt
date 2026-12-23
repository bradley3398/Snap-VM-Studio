package com.ruralerides.snapvm.engine

import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipFile

data class CuratedSoftwareItem(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val downloadUrl: String,
    val fileName: String,
    val isMsi: Boolean = false,
    val isPortableZip: Boolean = false,
    val installFolderName: String = "",
    val iconName: String = "ic_desktop",
    val compatibilityBadge: String = "Fast on Box64"
)

object WineSoftwareHubCatalog {
    val items: List<CuratedSoftwareItem> = listOf(
        // ── Browsers ───────────────────────────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "firefox_115_esr",
            name = "Mozilla Firefox 115 ESR (32-bit)",
            category = "Browsers",
            description = "Official 32-bit Win32 Firefox 115 ESR — avoids Android's 39-bit VA limit with automatic sandbox, WASM cap, VP9/H.264 & WebRender shims.",
            downloadUrl = "https://download.mozilla.org/?product=firefox-esr115-latest-ssl&os=win&lang=en-US",
            fileName = "Firefox_115_ESR_Win32.exe",
            isMsi = false,
            compatibilityBadge = "Recommended for YouTube"
        ),
        CuratedSoftwareItem(
            id = "k_meleon",
            name = "K-Meleon Browser (Goanna)",
            category = "Browsers",
            description = "Ultra-lightweight native Win32 web browser optimized for Wine and Box64.",
            downloadUrl = "https://sourceforge.net/projects/kmeleon/files/k-meleon/75.1/K-Meleon75.1.exe/download",
            fileName = "K-Meleon-Setup.exe",
            isMsi = false,
            compatibilityBadge = "Blazing Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "pale_moon",
            name = "Pale Moon Web Browser (x64)",
            category = "Browsers",
            description = "Efficient Goanna-based browser with low memory overhead and full TLS 1.3 support.",
            downloadUrl = "https://rm-us.palemoon.org/release/palemoon-35.1.0.win64.installer.exe",
            fileName = "palemoon_installer_x64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "firefox_esr",
            name = "Mozilla Firefox Current ESR (64-bit)",
            category = "Browsers",
            description = "Latest Extended Support Release with automatic sandbox and WebRender shims.",
            downloadUrl = "https://download.mozilla.org/?product=firefox-esr-latest-ssl&os=win64&lang=en-US",
            fileName = "firefox_esr_installer.exe",
            isMsi = false,
            compatibilityBadge = "Browser Shim Auto-Applied"
        ),
        CuratedSoftwareItem(
            id = "supermium",
            name = "Supermium Chromium Browser (x64)",
            category = "Browsers",
            description = "Modern Chromium engine with automatic --no-sandbox --disable-gpu compatibility shim.",
            downloadUrl = "https://github.com/win32ss/supermium/releases/latest",
            fileName = "supermium_setup_x64.exe",
            isMsi = false,
            compatibilityBadge = "Browser Shim Auto-Applied"
        ),
        CuratedSoftwareItem(
            id = "freetube_portable",
            name = "FreeTube (Portable Desktop YouTube Client)",
            category = "Browsers",
            description = "Ad-free open-source YouTube desktop player extracted to C:\\Program Files\\FreeTube\\ with Electron no-sandbox shims.",
            downloadUrl = "https://github.com/FreeTubeApp/FreeTube/releases/latest",
            fileName = "freetube-win-x64-portable.zip",
            isPortableZip = true,
            installFolderName = "FreeTube",
            compatibilityBadge = "Recommended for YouTube • Portable"
        ),

        // ── Essential Runtimes & Fonts ─────────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "vc_redist_x64",
            name = "Visual C++ 2015–2022 Redistributable (x64)",
            category = "Essential Runtimes",
            description = "Required 64-bit C++ runtime DLLs (msvcp140, vcruntime140) for Windows apps and games.",
            downloadUrl = "https://aka.ms/vs/17/release/vc_redist.x64.exe",
            fileName = "vc_redist.x64.exe",
            isMsi = false,
            compatibilityBadge = "Essential Runtime"
        ),
        CuratedSoftwareItem(
            id = "vc_redist_x86",
            name = "Visual C++ 2015–2022 Redistributable (x86)",
            category = "Essential Runtimes",
            description = "Required 32-bit C++ runtime DLLs for WoW64 installers, Steam, and classic apps.",
            downloadUrl = "https://aka.ms/vs/17/release/vc_redist.x86.exe",
            fileName = "vc_redist.x86.exe",
            isMsi = false,
            compatibilityBadge = "Essential Runtime"
        ),
        CuratedSoftwareItem(
            id = "wine_mono",
            name = "Wine Mono 11.3.0 (.NET Framework)",
            category = "Essential Runtimes",
            description = "Official WineHQ .NET Framework runtime installed via msiexec /i /qb /norestart.",
            downloadUrl = "https://dl.winehq.org/wine/wine-mono/11.3.0/wine-mono-11.3.0-x86.msi",
            fileName = "wine-mono-11.3.0-x86.msi",
            isMsi = true,
            compatibilityBadge = "Essential Runtime"
        ),
        CuratedSoftwareItem(
            id = "wine_gecko",
            name = "Wine Gecko 2.47.4 (MSHTML Web Engine)",
            category = "Essential Runtimes",
            description = "Official WineHQ Gecko HTML engine for embedded installer dialogs and webviews.",
            downloadUrl = "https://dl.winehq.org/wine/wine-gecko/2.47.4/wine-gecko-2.47.4-x86_64.msi",
            fileName = "wine-gecko-2.47.4-x86_64.msi",
            isMsi = true,
            compatibilityBadge = "Essential Runtime"
        ),
        CuratedSoftwareItem(
            id = "core_fonts",
            name = "Core Windows Font Pack & FontSubstitutes",
            category = "Essential Runtimes",
            description = "Provisions Arial, Times New Roman, Segoe UI, Tahoma, Calibri, and FontSubstitutes.",
            downloadUrl = "https://www.freedesktop.org/software/fontconfig/webfonts/webfonts.tar.gz",
            fileName = "core_fonts.tar.gz",
            isMsi = false,
            compatibilityBadge = "Fixes Missing Text"
        ),
        CuratedSoftwareItem(
            id = "d3dcompiler_runtime",
            name = "DirectX 9/10/11 Legacy Runtime (d3dx9, xinput, d3dcompiler_47)",
            category = "Essential Runtimes",
            description = "Full DirectX June 2010 legacy runtime providing d3dx9, xinput, and d3dcompiler_47 DLLs for 3D apps and games.",
            downloadUrl = "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe",
            fileName = "directx_Jun2010_redist.exe",
            isMsi = false,
            compatibilityBadge = "DirectX Runtime"
        ),

        // ── Productivity, Media & Utilities ────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "seven_zip",
            name = "7-Zip File Manager (x64)",
            category = "Utilities",
            description = "High-compression archiver for ZIP, 7Z, RAR, TAR, and ISO archives.",
            downloadUrl = "https://www.7-zip.org/a/7z2606-x64.exe",
            fileName = "7z2606-x64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "peazip",
            name = "PeaZip Archive Manager (x64)",
            category = "Utilities",
            description = "Modern open-source file archiver and encrypted archive manager.",
            downloadUrl = "https://github.com/peazip/PeaZip/releases/latest",
            fileName = "peazip_setup_x64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "notepad_plus_plus",
            name = "Notepad++ (x64)",
            category = "Productivity",
            description = "Fast tabbed source code and text editor for Windows.",
            downloadUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases/latest",
            fileName = "npp_installer_x64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "sumatrapdf",
            name = "SumatraPDF Reader (x64)",
            category = "Productivity",
            description = "Instant lightweight PDF, ePub, MOBI, CBZ, and XPS document reader.",
            downloadUrl = "https://www.sumatrapdfreader.org/dl/rel/3.5.2/SumatraPDF-3.5.2-64-install.exe",
            fileName = "SumatraPDF-3.5.2-64-install.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "vlc",
            name = "VLC Media Player (64-bit)",
            category = "Media & Graphics",
            description = "Open-source multimedia player supporting nearly every audio and video codec.",
            downloadUrl = "https://get.videolan.org/vlc/3.0.24/win64/vlc-3.0.24-win64.exe",
            fileName = "vlc-3.0.24-win64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "mpv_portable",
            name = "MPV Player (Portable Video Player)",
            category = "Media & Graphics",
            description = "Lightweight hardware-friendly MPV / mpv.net portable video player extracted to C:\\Program Files\\MPV\\.",
            downloadUrl = "https://github.com/mpvnet-player/mpv.net/releases/latest",
            fileName = "mpv-net-portable-x64.zip",
            isPortableZip = true,
            installFolderName = "MPV",
            compatibilityBadge = "Portable ZIP • Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "irfanview",
            name = "IrfanView Image Viewer (x64)",
            category = "Media & Graphics",
            description = "Ultra-fast Windows image viewer, batch converter, and lightweight editor.",
            downloadUrl = "https://www.irfanview.info/files/iview470_x64_setup.exe",
            fileName = "iview470_x64_setup.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "gimp",
            name = "GIMP Photo Editor (x64)",
            category = "Media & Graphics",
            description = "Full-featured open-source raster graphics and photo retouching suite.",
            downloadUrl = "https://download.gimp.org/gimp/v3.2/windows/gimp-3.2.4-setup.exe",
            fileName = "gimp-3.2.4-setup.exe",
            isMsi = false,
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "audacity",
            name = "Audacity Audio Editor (x64)",
            category = "Media & Graphics",
            description = "Open-source multitrack audio recorder and waveform editor.",
            downloadUrl = "https://github.com/audacity/audacity/releases/latest",
            fileName = "audacity-win-64bit.exe",
            isMsi = false,
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "filezilla",
            name = "FileZilla FTP/SFTP Client (x64)",
            category = "Utilities",
            description = "Reliable FTP, FTPS, and SFTP file transfer client.",
            downloadUrl = "https://sourceforge.net/projects/filezilla/files/latest/download",
            fileName = "FileZilla_win64-setup.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "onlyoffice",
            name = "ONLYOFFICE Desktop Editors (x64)",
            category = "Productivity",
            description = "Full MS Word, Excel, and PowerPoint compatible office suite.",
            downloadUrl = "https://github.com/ONLYOFFICE/DesktopEditors/releases/latest",
            fileName = "DesktopEditors_x64.exe",
            isMsi = false,
            compatibilityBadge = "Browser Shim Auto-Applied"
        ),
        CuratedSoftwareItem(
            id = "steam",
            name = "Valve Steam Client (CEF Fix Enabled)",
            category = "Gaming & Benchmarks",
            description = "Official PC game store and launcher with automatic -no-cef-sandbox & -cef-disable-gpu shims.",
            downloadUrl = "https://cdn.fastly.steamstatic.com/client/installer/SteamSetup.exe",
            fileName = "SteamSetup.exe",
            isMsi = false,
            compatibilityBadge = "Steam CEF Shim Auto-Applied"
        ),
        CuratedSoftwareItem(
            id = "cpu_z",
            name = "CPU-Z Portable Hardware Info",
            category = "Utilities",
            description = "Portable hardware diagnostics utility extracted directly into C:\\Program Files\\CPU-Z\\.",
            downloadUrl = "https://download.cpuid.com/cpu-z/cpu-z_2.15-en.zip",
            fileName = "cpu-z_portable.zip",
            isPortableZip = true,
            installFolderName = "CPU-Z",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "furmark_d3d_test",
            name = "FurMark / DirectX 3D Graphics Test",
            category = "DirectX & GPU Tools",
            description = "GPU OpenGL / Vulkan / DirectX 3D stress & framerate verification test.",
            downloadUrl = "https://www.geeks3d.com/dl/get/738",
            fileName = "FurMark_Setup.exe",
            isMsi = false,
            compatibilityBadge = "Vulkan / DXVK Test"
        ),

        // ── DirectX & GPU Diagnostics ──────────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "gpu_z",
            name = "GPU-Z Graphics & DirectX Diagnostics",
            category = "DirectX & GPU Tools",
            description = "Detailed Vulkan, DirectX, shader clock & adapter diagnostic utility for Windows.",
            downloadUrl = "https://raw.githubusercontent.com/ScoopInstaller/Extras/master/bucket/gpu-z.json",
            fileName = "GPU-Z.exe",
            isMsi = false,
            compatibilityBadge = "GPU & DirectX Info"
        ),
        CuratedSoftwareItem(
            id = "dx_gl_cube_test",
            name = "OpenGL / DirectX 3D Cube Test",
            category = "DirectX & GPU Tools",
            description = "Instant 3D spinning cube & shader demo verifying DirectX / OpenGL / Turnip Vulkan rendering.",
            downloadUrl = "https://www.geeks3d.com/dl/get/734",
            fileName = "GPU_Caps_Viewer_Setup.exe",
            isMsi = false,
            compatibilityBadge = "3D Cube / DX / GL Test"
        ),

        CuratedSoftwareItem(
            id = "hwinfo_portable",
            name = "LibreHardwareMonitor / System Diagnostics (Portable)",
            category = "DirectX & GPU Tools",
            description = "Portable hardware, CPU, GPU, and DirectX capabilities inspector extracted to Program Files.",
            downloadUrl = "https://github.com/LibreHardwareMonitor/LibreHardwareMonitor/releases/latest",
            fileName = "LibreHardwareMonitor-net472.zip",
            isPortableZip = true,
            installFolderName = "HardwareMonitor",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "dxvk_gplasync_pack",
            name = "DXVK-GPLAsync DirectX 8–11 DLL Pack",
            category = "DirectX & GPU Tools",
            description = "Async shader-compiling DXVK DLLs eliminating frame-time stutter on Vulkan 1.3.",
            downloadUrl = "https://gitlab.com/Ph42oN/dxvk-gplasync/-/raw/main/releases/dxvk-gplasync-v2.5.3-1.tar.gz",
            fileName = "dxvk-gplasync-v2.5.3-1.tar.gz",
            isMsi = false,
            compatibilityBadge = "Zero-Stutter DXVK"
        ),
        CuratedSoftwareItem(
            id = "cnc_ddraw_pack",
            name = "CNC-DDraw Classic DirectDraw Wrapper",
            category = "DirectX & GPU Tools",
            description = "Drop-in ddraw.dll fixing classic 1995–2004 2D Windows games with integer scaling & vsync.",
            downloadUrl = "https://github.com/FunkyFr3sh/cnc-ddraw/releases/latest",
            fileName = "cnc-ddraw.zip",
            isPortableZip = true,
            installFolderName = "CNC-DDraw",
            compatibilityBadge = "Retro DirectDraw Fix"
        ),

        // ── Additional Essential Runtimes ──────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "vc_redist_2013_x64",
            name = "Visual C++ 2013 Redistributable (x64)",
            category = "Essential Runtimes",
            description = "Provides msvcr120.dll & msvcp120.dll needed by 2013–2018 PC games and creative tools.",
            downloadUrl = "https://aka.ms/highdpimfc2013x64enu",
            fileName = "vcredist_2013_x64.exe",
            isMsi = false,
            compatibilityBadge = "Essential Runtime"
        ),
        CuratedSoftwareItem(
            id = "vc_redist_2013_x86",
            name = "Visual C++ 2013 Redistributable (x86)",
            category = "Essential Runtimes",
            description = "32-bit WoW64 msvcr120.dll & msvcp120.dll for classic Windows installers & launchers.",
            downloadUrl = "https://aka.ms/highdpimfc2013x86enu",
            fileName = "vcredist_2013_x86.exe",
            isMsi = false,
            compatibilityBadge = "Essential Runtime"
        ),
        CuratedSoftwareItem(
            id = "dotnet_desktop_8_x64",
            name = ".NET 8.0 Desktop Runtime (x64)",
            category = "Essential Runtimes",
            description = "Official Microsoft .NET 8 Windows Desktop (WPF & WinForms) runtime for modern C# apps.",
            downloadUrl = "https://aka.ms/dotnet/8.0/windowsdesktop-runtime-win-x64.exe",
            fileName = "windowsdesktop-runtime-8-win-x64.exe",
            isMsi = false,
            compatibilityBadge = "Modern .NET 8"
        ),
        CuratedSoftwareItem(
            id = "openal_soft",
            name = "OpenAL Soft 3D Spatial Audio Runtime",
            category = "Essential Runtimes",
            description = "Open-source OpenAL32.dll audio engine fixing missing 3D sound in OpenGL & DirectX games.",
            downloadUrl = "https://openal-soft.org/openal-binaries/openal-soft-1.24.2-bin.zip",
            fileName = "openal-soft-1.24.2-bin.zip",
            isPortableZip = true,
            installFolderName = "OpenAL-Soft",
            compatibilityBadge = "3D Audio Fix"
        ),
        CuratedSoftwareItem(
            id = "dotnet_framework_48",
            name = "Microsoft .NET Framework 4.8 Offline",
            category = "Essential Runtimes",
            description = "Official .NET Framework 4.8 offline installer for legacy WPF, WinForms, and game launchers.",
            downloadUrl = "https://go.microsoft.com/fwlink/?linkid=2088631",
            fileName = "ndp48-x86-x64-allos-enu.exe",
            isMsi = false,
            compatibilityBadge = "Classic .NET 4.8"
        ),
        CuratedSoftwareItem(
            id = "nvidia_physx_runtime",
            name = "NVIDIA PhysX System Software",
            category = "Essential Runtimes",
            description = "Official NVIDIA PhysX runtime (CPU-compatible under Wine) required by Unreal Engine 3 & classic PC games.",
            downloadUrl = "https://us.download.nvidia.com/Windows/9.23.1019/PhysX_9.23.1019_SystemSoftware.exe",
            fileName = "PhysX_9.23.1019_SystemSoftware.exe",
            isMsi = false,
            compatibilityBadge = "NVIDIA PhysX"
        ),
        CuratedSoftwareItem(
            id = "vulkan_rt_win64",
            name = "LunarG Vulkan Runtime (Win64)",
            category = "Essential Runtimes",
            description = "Official Vulkan loader runtime for Windows Vulkan apps & DXVK/VKD3D diagnostics.",
            downloadUrl = "https://sdk.lunarg.com/sdk/download/latest/windows/vulkan-runtime.exe",
            fileName = "VulkanRT-Installer.exe",
            isMsi = false,
            compatibilityBadge = "Vulkan Loader"
        ),

        // ── More Browsers & Internet ───────────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "librewolf_win64",
            name = "LibreWolf Privacy Browser (x64)",
            category = "Browsers",
            description = "Hardened privacy-focused Firefox fork with automatic Wine sandbox & WebRender shims.",
            downloadUrl = "https://gitlab.com/api/v4/projects/44042130/packages/generic/librewolf/133.0.3-1/librewolf-133.0.3-1-windows-x86_64-setup.exe",
            fileName = "librewolf-setup-x64.exe",
            isMsi = false,
            compatibilityBadge = "Browser Shim Auto-Applied"
        ),
        CuratedSoftwareItem(
            id = "thunderbird_win64",
            name = "Mozilla Thunderbird Email Client (x64)",
            category = "Browsers",
            description = "Open-source IMAP/POP3 email, calendar, and RSS desktop suite.",
            downloadUrl = "https://download.mozilla.org/?product=thunderbird-esr-latest-ssl&os=win64&lang=en-US",
            fileName = "Thunderbird_ESR_Win64.exe",
            isMsi = false,
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "qbittorrent_win64",
            name = "qBittorrent Client (x64)",
            category = "Utilities",
            description = "Fast, ad-free open-source BitTorrent client built on Qt.",
            downloadUrl = "https://sourceforge.net/projects/qbittorrent/files/latest/download",
            fileName = "qbittorrent_x64_setup.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),

        // ── Development & Admin Tools ──────────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "git_for_windows",
            name = "Git for Windows + Git Bash (x64)",
            category = "Development & Admin",
            description = "Full Git CLI, Git GUI, and MinGW Bash toolchain for Windows development.",
            downloadUrl = "https://github.com/git-for-windows/git/releases/latest",
            fileName = "Git-64-bit.exe",
            isMsi = false,
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "vscodium_win64",
            name = "VSCodium Open-Source Code IDE (x64)",
            category = "Development & Admin",
            description = "Telemetry-free VS Code build with automatic Electron --no-sandbox --disable-gpu shim.",
            downloadUrl = "https://github.com/VSCodium/vscodium/releases/latest",
            fileName = "VSCodiumSetup-x64.exe",
            isMsi = false,
            compatibilityBadge = "Electron Shim Auto-Applied"
        ),
        CuratedSoftwareItem(
            id = "python_win64",
            name = "Python 3.12 for Windows (x64)",
            category = "Development & Admin",
            description = "Official Python 3.12 interpreter, pip package manager, and IDLE IDE.",
            downloadUrl = "https://www.python.org/ftp/python/3.12.8/python-3.12.8-amd64.exe",
            fileName = "python-3.12.8-amd64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "putty_win64",
            name = "PuTTY SSH & Serial Client (x64 MSI)",
            category = "Development & Admin",
            description = "Classic lightweight SSH, Telnet, and SCP terminal client.",
            downloadUrl = "https://the.earth.li/~sgtatham/putty/latest/w64/putty-64bit-installer.msi",
            fileName = "putty-64bit-installer.msi",
            isMsi = true,
            compatibilityBadge = "Blazing Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "winscp_win",
            name = "WinSCP SFTP & WebDAV Manager",
            category = "Development & Admin",
            description = "Dual-pane SFTP, FTP, S3, and WebDAV remote file manager.",
            downloadUrl = "https://sourceforge.net/projects/winscp/files/latest/download",
            fileName = "WinSCP-Setup.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "sysinternals_procexp",
            name = "Sysinternals Process Explorer (Portable)",
            category = "Development & Admin",
            description = "Microsoft's advanced process, handle, and loaded DLL inspector extracted to Program Files.",
            downloadUrl = "https://download.sysinternals.com/files/ProcessExplorer.zip",
            fileName = "ProcessExplorer.zip",
            isPortableZip = true,
            installFolderName = "ProcessExplorer",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "sysinternals_autoruns",
            name = "Sysinternals Autoruns (Portable)",
            category = "Development & Admin",
            description = "Inspect startup entries, shell extensions, and registry hooks in your Wine prefix.",
            downloadUrl = "https://download.sysinternals.com/files/Autoruns.zip",
            fileName = "Autoruns.zip",
            isPortableZip = true,
            installFolderName = "Autoruns",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "dependencies_pe",
            name = "Dependencies PE / DLL Analyzer (Portable)",
            category = "Development & Admin",
            description = "Modern Dependency Walker showing missing DLL imports for any Windows .exe.",
            downloadUrl = "https://github.com/lucasg/Dependencies/releases/latest",
            fileName = "Dependencies_x64_Release.zip",
            isPortableZip = true,
            installFolderName = "Dependencies",
            compatibilityBadge = "DLL Debug Tool"
        ),
        CuratedSoftwareItem(
            id = "hxd_hex_editor",
            name = "HxD Hex & Binary File Editor",
            category = "Development & Admin",
            description = "Ultra-fast hexadecimal editor for inspecting binaries, saves, and memory.",
            downloadUrl = "https://mh-nexus.de/downloads/HxDSetup.zip",
            fileName = "HxDSetup.zip",
            isPortableZip = true,
            installFolderName = "HxD",
            compatibilityBadge = "Blazing Fast on Box64"
        ),

        // ── More Productivity & Office ─────────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "libreoffice_win64",
            name = "LibreOffice Complete Office Suite (x64 MSI)",
            category = "Productivity",
            description = "Full Writer, Calc, Impress, and Draw desktop office suite (.msi).",
            downloadUrl = "https://download.documentfoundation.org/libreoffice/stable/26.8.3/win/x86_64/LibreOffice_26.8.3_Win_x86-64.msi",
            fileName = "LibreOffice_Win_x64.msi",
            isMsi = true,
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "keepassxc_win64",
            name = "KeePassXC Password Vault (x64 MSI)",
            category = "Productivity",
            description = "Offline encrypted password manager supporting .kdbx vaults & TOTP.",
            downloadUrl = "https://github.com/keepassxreboot/keepassxc/releases/latest",
            fileName = "KeePassXC-Win64.msi",
            isMsi = true,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "obsidian_win64",
            name = "Obsidian Markdown Knowledge Base (x64)",
            category = "Productivity",
            description = "Local-first linked Markdown notes with automatic Electron Wine compatibility shim.",
            downloadUrl = "https://github.com/obsidianmd/obsidian-releases/releases/latest",
            fileName = "Obsidian-Setup.exe",
            isMsi = false,
            compatibilityBadge = "Electron Shim Auto-Applied"
        ),

        // ── More Media, Audio & 3D Graphics ────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "foobar2000_win64",
            name = "Foobar2000 Audiophile Player (x64)",
            category = "Media & Graphics",
            description = "Ultra-lightweight native Win32 FLAC/MP3/Opus player & audio converter.",
            downloadUrl = "https://www.foobar2000.org/files/foobar2000-x64_v2.24.1.exe",
            fileName = "foobar2000-x64.exe",
            isMsi = false,
            compatibilityBadge = "Blazing Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "mpchc_win64",
            name = "MPC-HC Lightweight Video Player (x64)",
            category = "Media & Graphics",
            description = "Fast, minimal Media Player Classic Home Cinema with built-in LAV codecs.",
            downloadUrl = "https://github.com/clsid2/mpc-hc/releases/latest",
            fileName = "MPC-HC-x64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "krita_win64",
            name = "Krita Digital Painting Studio (x64)",
            category = "Media & Graphics",
            description = "Professional open-source digital illustration, animation & concept art studio.",
            downloadUrl = "https://download.kde.org/stable/krita/5.3.5/krita-x64-5.3.5-setup.exe",
            fileName = "krita-x64-setup.exe",
            isMsi = false,
            compatibilityBadge = "OpenGL / Zink Ready"
        ),
        CuratedSoftwareItem(
            id = "inkscape_win64",
            name = "Inkscape Vector Graphics Editor (x64 Portable)",
            category = "Media & Graphics",
            description = "Full SVG vector illustration, UI mockup & print layout suite.",
            downloadUrl = "https://media.inkscape.org/dl/resources/file/inkscape-1.4.4_2026-05-05_dcaf3e7-x64_mHK170m.7z",
            fileName = "inkscape-1.4.4_2026-05-05_dcaf3e7-x64_mHK170m.7z",
            isMsi = false,
            isPortableZip = true,
            installFolderName = "Inkscape",
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "blender_lts_win64",
            name = "Blender 4.5 LTS 3D Modeling Suite (x64)",
            category = "Media & Graphics",
            description = "3D modeling, sculpting & rendering suite paired with Zink OpenGL 4.6 shim.",
            downloadUrl = "https://download.blender.org/release/Blender4.5/blender-4.5.17-windows-x64.msi",
            fileName = "blender-4.5-lts-x64.msi",
            isMsi = true,
            compatibilityBadge = "Zink OpenGL Shim"
        ),

        // ── More Utilities ─────────────────────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "double_commander",
            name = "Double Commander Dual-Pane File Manager",
            category = "Utilities",
            description = "Total Commander-inspired dual-pane power file manager extracted to Program Files.",
            downloadUrl = "https://github.com/doublecmd/doublecmd/releases/latest",
            fileName = "doublecmd-x86_64-win64.zip",
            isPortableZip = true,
            installFolderName = "DoubleCommander",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "crystaldiskmark",
            name = "CrystalDiskMark Storage Benchmark (Portable)",
            category = "Utilities",
            description = "Measure real sequential & random I/O throughput of your Wine C:\\ & D:\\ storage.",
            downloadUrl = "https://sourceforge.net/projects/crystaldiskmark/files/latest/download",
            fileName = "CrystalDiskMark_Portable.zip",
            isPortableZip = true,
            installFolderName = "CrystalDiskMark",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "autohotkey_v2",
            name = "AutoHotkey v2 Automation Engine (x64)",
            category = "Utilities",
            description = "Scriptable Windows hotkeys, macros, and window automation engine.",
            downloadUrl = "https://github.com/AutoHotkey/AutoHotkey/releases/latest",
            fileName = "AutoHotkey_v2_setup.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),

        // ── Gaming, Launchers & Emulators ──────────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "heroic_games_launcher",
            name = "Heroic Games Launcher (GOG / Epic / Amazon)",
            category = "Gaming & Emulators",
            description = "Open-source PC launcher for GOG, Epic & Amazon libraries with automatic Electron shim.",
            downloadUrl = "https://github.com/Heroic-Games-Launcher/HeroicGamesLauncher/releases/latest",
            fileName = "Heroic-Setup-x64.exe",
            isMsi = false,
            compatibilityBadge = "Electron Shim Auto-Applied"
        ),
        CuratedSoftwareItem(
            id = "retroarch_win64",
            name = "RetroArch Windows x64 Installer",
            category = "Gaming & Emulators",
            description = "Multi-system retro emulator frontend with Vulkan/D3D11/GL cores.",
            downloadUrl = "https://buildbot.libretro.com/stable/1.22.2/windows/x86_64/RetroArch-Win64-setup.exe",
            fileName = "RetroArch-Win64-setup.exe",
            isMsi = false,
            compatibilityBadge = "DXVK / Vulkan Ready"
        ),
        CuratedSoftwareItem(
            id = "ppsspp_win64",
            name = "PPSSPP Portable Emulator (Win64 ZIP)",
            category = "Gaming & Emulators",
            description = "High-speed portable PSP emulator supporting Vulkan & Direct3D 11.",
            downloadUrl = "https://www.ppsspp.org/files/1_18_1/ppsspp_win.zip",
            fileName = "ppsspp_win.zip",
            isPortableZip = true,
            installFolderName = "PPSSPP",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "dosbox_x_win64",
            name = "DOSBox-X (DOS & Windows 9x Emulator)",
            category = "Gaming & Emulators",
            description = "Accurate DOS & classic Win95/98 emulator with Roland/SoundBlaster & Glide support.",
            downloadUrl = "https://github.com/joncampbell123/dosbox-x/releases/latest",
            fileName = "dosbox-x-vsbuild-win64.zip",
            isPortableZip = true,
            installFolderName = "DOSBox-X",
            compatibilityBadge = "Portable ZIP • Retro"
        ),
        CuratedSoftwareItem(
            id = "gzdoom_win64",
            name = "GZDoom Modern Doom Engine (Portable ZIP)",
            category = "Gaming & Emulators",
            description = "Hardware-accelerated Vulkan & OpenGL Doom/Heretic/Hexen engine great for testing 3D FPS.",
            downloadUrl = "https://github.com/ZDoom/gzdoom/releases/latest",
            fileName = "gzdoom-windows-x64.zip",
            isPortableZip = true,
            installFolderName = "GZDoom",
            compatibilityBadge = "Vulkan 3D Test"
        ),
        CuratedSoftwareItem(
            id = "mgba_win64",
            name = "mGBA Game Boy Advance Emulator (Win64)",
            category = "Gaming & Emulators",
            description = "High-accuracy Game Boy, GBC, and GBA emulator with OpenGL shaders & XInput support.",
            downloadUrl = "https://github.com/mgba-emu/mgba/releases/latest",
            fileName = "mGBA-win64-installer.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "melonds_win64",
            name = "melonDS Nintendo DS / DSi Emulator (Portable ZIP)",
            category = "Gaming & Emulators",
            description = "Accurate portable DS/DSi emulator with OpenGL upscaling extracted directly to Program Files.",
            downloadUrl = "https://github.com/melonDS-emu/melonDS/releases/latest",
            fileName = "melonDS-windows-x86_64.zip",
            isPortableZip = true,
            installFolderName = "melonDS",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "snes9x_win64",
            name = "Snes9x Super Nintendo Emulator (Portable ZIP)",
            category = "Gaming & Emulators",
            description = "Classic low-overhead SNES emulator with Direct3D/OpenGL shaders & XInput support.",
            downloadUrl = "https://github.com/snes9xgit/snes9x/releases/latest",
            fileName = "snes9x-win32-x64.zip",
            isPortableZip = true,
            installFolderName = "Snes9x",
            compatibilityBadge = "Portable ZIP • Blazing Fast"
        ),
        CuratedSoftwareItem(
            id = "duckstation_win64",
            name = "DuckStation PlayStation 1 Emulator (Portable ZIP)",
            category = "Gaming & Emulators",
            description = "High-speed PS1 emulator with Vulkan/D3D11/OpenGL upscaling & PGXP geometry correction.",
            downloadUrl = "https://github.com/stenzek/duckstation/releases/latest",
            fileName = "duckstation-windows-x64-release.zip",
            isPortableZip = true,
            installFolderName = "DuckStation",
            compatibilityBadge = "Vulkan / DXVK Ready"
        ),
        CuratedSoftwareItem(
            id = "scummvm_win64",
            name = "ScummVM Classic Adventure Engine (Win64)",
            category = "Gaming & Emulators",
            description = "Open-source engine for classic point-and-click adventures and 1990s PC RPGs.",
            downloadUrl = "https://github.com/scummvm/scummvm/releases/latest",
            fileName = "scummvm-win64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "openttd_win64",
            name = "OpenTTD Transport Tycoon Engine (Win64)",
            category = "Gaming & Emulators",
            description = "Open-source transport simulation game running natively at full speed on Box64.",
            downloadUrl = "https://github.com/OpenTTD/OpenTTD/releases/latest",
            fileName = "openttd-windows-win64.exe",
            isMsi = false,
            compatibilityBadge = "Blazing Fast on Box64"
        ),

        // ── Native DLL Compatibility Wrappers ──────────────────────────────────────────────────
        CuratedSoftwareItem(
            id = "d3d8to9_dll_wrapper",
            name = "d3d8to9 Direct3D 8-to-9 Wrapper (d3d8.dll)",
            category = "DirectX & GPU Tools",
            description = "Official crosire/d3d8to9 drop-in d3d8.dll enabling DXVK Vulkan translation for classic DirectX 8 games.",
            downloadUrl = "https://github.com/crosire/d3d8to9/releases/latest/download/d3d8.dll",
            fileName = "d3d8.dll",
            isMsi = false,
            compatibilityBadge = "DirectX 8 → DXVK Fix"
        ),
        CuratedSoftwareItem(
            id = "dxwrapper_compat_pack",
            name = "DXWrapper Legacy DirectX DLL Suite (Portable ZIP)",
            category = "DirectX & GPU Tools",
            description = "Official elishacloud/dxwrapper bundle fixing DirectDraw, Direct3D 1–9, DirectInput & DirectSound in classic games.",
            downloadUrl = "https://github.com/elishacloud/dxwrapper/releases/latest/download/dxwrapper.zip",
            fileName = "dxwrapper.zip",
            isPortableZip = true,
            installFolderName = "DXWrapper",
            compatibilityBadge = "Legacy DX1–9 DLL Fix"
        ),
        CuratedSoftwareItem(
            id = "dinputto8_dll_wrapper",
            name = "dinputto8 DirectInput 1–7 Wrapper (dinput.dll)",
            category = "DirectX & GPU Tools",
            description = "Official elishacloud/dinputto8 drop-in dinput.dll routing legacy game input cleanly through DirectInput 8.",
            downloadUrl = "https://github.com/elishacloud/dinputto8/releases/latest/download/dinput.dll",
            fileName = "dinput.dll",
            isMsi = false,
            compatibilityBadge = "Legacy Input DLL Fix"
        ),

        // ── Additional Development, CLI & Sysinternals Tools ───────────────────────────────────
        CuratedSoftwareItem(
            id = "notepad3_win64",
            name = "Notepad3 Scintilla Code Editor (x64)",
            category = "Productivity",
            description = "Ultra-fast native Win32 Scintilla text & syntax-highlighted code editor.",
            downloadUrl = "https://github.com/rizonesoft/Notepad3/releases/latest",
            fileName = "Notepad3_x64_Setup.exe",
            isMsi = false,
            compatibilityBadge = "Blazing Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "winmerge_win64",
            name = "WinMerge Visual File & Folder Diff (x64)",
            category = "Development & Admin",
            description = "Native Win32 visual diff and 3-way merge tool for source code, configs, and directories.",
            downloadUrl = "https://github.com/WinMerge/winmerge/releases/latest",
            fileName = "WinMerge-x64-Setup.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "db_browser_sqlite_win64",
            name = "DB Browser for SQLite (x64 MSI)",
            category = "Development & Admin",
            description = "Visual SQLite database creator, table browser, and SQL query workbench.",
            downloadUrl = "https://github.com/sqlitebrowser/sqlitebrowser/releases/latest",
            fileName = "DB.Browser.for.SQLite-win64.msi",
            isMsi = true,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "geany_ide_win64",
            name = "Geany Fast Lightweight IDE (x64)",
            category = "Development & Admin",
            description = "Compact, zero-bloat IDE with integrated build runner and syntax support for 50+ languages.",
            downloadUrl = "https://download.geany.org/geany-2.0_setup.exe",
            fileName = "geany-2.0_setup.exe",
            isMsi = false,
            compatibilityBadge = "Blazing Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "nodejs_22_lts_win64",
            name = "Node.js 22 LTS JavaScript Runtime (x64 MSI)",
            category = "Development & Admin",
            description = "Official Node.js 22 LTS Windows x64 runtime with npm and npx CLI tools.",
            downloadUrl = "https://nodejs.org/dist/v22.14.0/node-v22.14.0-x64.msi",
            fileName = "node-v22.14.0-x64.msi",
            isMsi = true,
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "ripgrep_cli_win64",
            name = "ripgrep (rg.exe) Ultra-Fast Code Search (Portable ZIP)",
            category = "Development & Admin",
            description = "Blazing-fast recursive regex search CLI binary extracted to C:\\Program Files\\ripgrep\\.",
            downloadUrl = "https://github.com/BurntSushi/ripgrep/releases/latest",
            fileName = "ripgrep-x86_64-pc-windows-msvc.zip",
            isPortableZip = true,
            installFolderName = "ripgrep",
            compatibilityBadge = "Portable CLI • Fast"
        ),
        CuratedSoftwareItem(
            id = "jq_json_cli_win64",
            name = "jq JSON Processor CLI (jq-windows-amd64.exe)",
            category = "Development & Admin",
            description = "Standalone native Windows x64 JSON query & transformation command-line binary.",
            downloadUrl = "https://github.com/jqlang/jq/releases/latest/download/jq-windows-amd64.exe",
            fileName = "jq-windows-amd64.exe",
            isMsi = false,
            compatibilityBadge = "Standalone .exe"
        ),
        CuratedSoftwareItem(
            id = "ninja_build_win64",
            name = "Ninja Fast Build System (ninja.exe Portable ZIP)",
            category = "Development & Admin",
            description = "Small, speed-focused Windows build tool for C/C++/CMake/Meson projects.",
            downloadUrl = "https://github.com/ninja-build/ninja/releases/latest/download/ninja-win.zip",
            fileName = "ninja-win.zip",
            isPortableZip = true,
            installFolderName = "Ninja",
            compatibilityBadge = "Portable CLI • Fast"
        ),
        CuratedSoftwareItem(
            id = "sysinternals_tcpview",
            name = "Sysinternals TCPView Network Monitor (Portable)",
            category = "Development & Admin",
            description = "Live Microsoft Sysinternals GUI showing every active TCP/UDP socket & remote endpoint.",
            downloadUrl = "https://download.sysinternals.com/files/TCPView.zip",
            fileName = "TCPView.zip",
            isPortableZip = true,
            installFolderName = "TCPView",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "sysinternals_rammap",
            name = "Sysinternals RAMMap Memory Analyzer (Portable)",
            category = "Development & Admin",
            description = "Inspect physical memory usage, mapped DLLs, and process working sets.",
            downloadUrl = "https://download.sysinternals.com/files/RAMMap.zip",
            fileName = "RAMMap.zip",
            isPortableZip = true,
            installFolderName = "RAMMap",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "sysinternals_handle",
            name = "Sysinternals Handle File Lock Inspector (Portable)",
            category = "Development & Admin",
            description = "Identify which Windows process holds an open file or DLL handle.",
            downloadUrl = "https://download.sysinternals.com/files/Handle.zip",
            fileName = "Handle.zip",
            isPortableZip = true,
            installFolderName = "Handle",
            compatibilityBadge = "Portable ZIP • CLI"
        ),
        CuratedSoftwareItem(
            id = "sysinternals_strings",
            name = "Sysinternals Strings Binary Inspector (Portable)",
            category = "Development & Admin",
            description = "Scan Windows .exe and .dll binaries for embedded ASCII/Unicode strings.",
            downloadUrl = "https://download.sysinternals.com/files/Strings.zip",
            fileName = "Strings.zip",
            isPortableZip = true,
            installFolderName = "Strings",
            compatibilityBadge = "Portable ZIP • CLI"
        ),
        CuratedSoftwareItem(
            id = "far_manager_win64",
            name = "Far Manager Classic Console File Manager (x64)",
            category = "Utilities",
            description = "Ultra-fast Norton Commander-style dual-pane console file manager & archive browser.",
            downloadUrl = "https://github.com/FarGroup/FarManager/releases/latest",
            fileName = "FarManager-x64.msi",
            isMsi = true,
            compatibilityBadge = "Blazing Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "handbrake_win64",
            name = "HandBrake Video Transcoder (x64)",
            category = "Media & Graphics",
            description = "Open-source H.264, H.265 & AV1 video converter and batch encoder.",
            downloadUrl = "https://github.com/HandBrake/HandBrake/releases/latest",
            fileName = "HandBrake-x86_64-Win_GUI.exe",
            isMsi = false,
            compatibilityBadge = "Box64 Verified"
        ),
        CuratedSoftwareItem(
            id = "sysinternals_procmon",
            name = "Sysinternals Process Monitor (Portable)",
            category = "Development & Admin",
            description = "Real-time Windows filesystem, registry, DLL load & process activity monitor.",
            downloadUrl = "https://download.sysinternals.com/files/ProcessMonitor.zip",
            fileName = "ProcessMonitor.zip",
            isPortableZip = true,
            installFolderName = "ProcessMonitor",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "sqlite3_cli_win64",
            name = "SQLite 3 CLI & Database Tools (Win64 Portable)",
            category = "Development & Admin",
            description = "Official sqlite3.exe, sqldiff.exe & sqlite3_analyzer.exe command-line tools.",
            downloadUrl = "https://www.sqlite.org/2026/sqlite-tools-win-x64-3510200.zip",
            fileName = "sqlite-tools-win-x64-3510200.zip",
            isPortableZip = true,
            installFolderName = "SQLite3",
            compatibilityBadge = "Portable CLI • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "curl_cli_win64",
            name = "cURL Official Windows x64 Binary & TLS Suite",
            category = "Development & Admin",
            description = "Official curl.exe HTTP/HTTPS/TLS CLI with libcurl-x64.dll and CA bundle.",
            downloadUrl = "https://curl.se/windows/latest.cgi?p=win64-mingw.zip",
            fileName = "curl-win64-mingw.zip",
            isPortableZip = true,
            installFolderName = "cURL",
            compatibilityBadge = "Portable CLI • Verified"
        ),
        CuratedSoftwareItem(
            id = "ffmpeg_cli_win64",
            name = "FFmpeg & FFprobe Shared Win64 Suite (Portable)",
            category = "Media & Graphics",
            description = "Full ffmpeg.exe, ffplay.exe & ffprobe.exe with avcodec/avformat/avutil DLLs.",
            downloadUrl = "https://github.com/BtbN/FFmpeg-Builds/releases/latest/download/ffmpeg-master-latest-win64-gpl-shared.zip",
            fileName = "ffmpeg-master-latest-win64-gpl-shared.zip",
            isPortableZip = true,
            installFolderName = "FFmpeg",
            compatibilityBadge = "Portable CLI • +DLLs"
        ),
        CuratedSoftwareItem(
            id = "rufus_portable_win64",
            name = "Rufus Portable Disk & ISO Utility (Win64)",
            category = "Utilities",
            description = "Standalone native Win32 disk image inspection & ISO utility (no installer required).",
            downloadUrl = "https://github.com/pbatard/rufus/releases/download/v4.16/rufus-4.16p.exe",
            fileName = "rufus-4.16p.exe",
            isMsi = false,
            compatibilityBadge = "Standalone .exe"
        ),
        CuratedSoftwareItem(
            id = "pe_bear_win64",
            name = "PE-bear Windows EXE/DLL Reverser & Inspector",
            category = "Development & Admin",
            description = "Inspect PE headers, imports, exports, sections & DLL dependencies visually.",
            downloadUrl = "https://github.com/hasherezade/pe-bear/releases/download/v0.7.2/PE-bear_0.7.2_qt5_x64_win_vs17.zip",
            fileName = "PE-bear_0.7.2_qt5_x64_win_vs17.zip",
            isPortableZip = true,
            installFolderName = "PE-bear",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "flycast_win64",
            name = "Flycast Dreamcast / Naomi Emulator (Win64 Portable)",
            category = "Gaming & Emulators",
            description = "Multi-platform Sega Dreamcast, Naomi & Atomiswave emulator with Vulkan/DX11 backends.",
            downloadUrl = "https://github.com/flyinghead/flycast/releases/download/v2.7/flycast-win64-2.7.zip",
            fileName = "flycast-win64-2.7.zip",
            isPortableZip = true,
            installFolderName = "Flycast",
            compatibilityBadge = "Vulkan / DXVK Ready"
        ),
        CuratedSoftwareItem(
            id = "notepadpp_portable_win64",
            name = "Notepad++ Portable Code Editor (Win64 ZIP)",
            category = "Productivity",
            description = "Zero-installer portable Notepad++ 8.7.5 x64 extracted directly to C:\\Program Files\\Notepad++\\.",
            downloadUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases/download/v8.7.5/npp.8.7.5.portable.x64.zip",
            fileName = "npp.8.7.5.portable.x64.zip",
            isPortableZip = true,
            installFolderName = "Notepad++Portable",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        )
    )

    /**
     * Extracts a portable `.zip` Windows application directly into
     * `<prefixDir>/drive_c/Program Files/<appFolderName>/` with Zip-Slip path protection
     * so `WineInstalledAppsScanner` immediately surfaces its `.exe` in the Start Menu.
     */
    fun extractPortableZipToProgramFiles(
        zipFile: File,
        prefixDir: File,
        appFolderName: String
    ): Result<File> = runCatching {
        require(zipFile.isFile) { "ZIP archive does not exist: ${zipFile.absolutePath}" }
        val safeFolder = appFolderName
            .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            .trim()
            .ifBlank { zipFile.nameWithoutExtension.ifBlank { "PortableApp" } }
        val targetDir = File(prefixDir, "drive_c/Program Files/$safeFolder").apply { mkdirs() }
        val canonicalRoot = targetDir.canonicalPath + File.separator

        if (zipFile.name.endsWith(".7z", ignoreCase = true)) {
            SevenZFile.builder().setFile(zipFile).get().use { sevenZ ->
                var extractedCount = 0
                val buf = ByteArray(64 * 1024)
                var entry = sevenZ.nextEntry
                while (entry != null) {
                    val normalizedName = entry.name.replace('\\', '/').trimStart('/')
                    if (normalizedName.isBlank() || normalizedName.split('/').any { it == ".." } || normalizedName.contains(':')) {
                        throw SecurityException("Blocked 7z-Slip entry: ${entry.name}")
                    }
                    val outFile = File(targetDir, normalizedName)
                    val canonicalOut = outFile.canonicalPath
                    if (!canonicalOut.startsWith(canonicalRoot) && canonicalOut != targetDir.canonicalPath) {
                        throw SecurityException("Blocked 7z-Slip entry: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        ContainerLockManager.unlinkBeforeWrite(outFile)
                        FileOutputStream(outFile).use { output ->
                            var read = sevenZ.read(buf)
                            while (read > 0) {
                                output.write(buf, 0, read)
                                read = sevenZ.read(buf)
                            }
                        }
                        extractedCount++
                    }
                    entry = sevenZ.nextEntry
                }
                require(extractedCount > 0) { "7z archive contained no files: ${zipFile.name}" }
            }
            return@runCatching targetDir
        }

        ZipFile(zipFile).use { zf ->
            val entries = zf.entries()
            var extractedCount = 0
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val normalizedName = entry.name.replace('\\', '/').trimStart('/')
                if (normalizedName.isBlank() || normalizedName.split('/').any { it == ".." } || normalizedName.contains(':')) {
                    throw SecurityException("Blocked Zip-Slip entry: ${entry.name}")
                }
                val outFile = File(targetDir, normalizedName)
                val canonicalOut = outFile.canonicalPath
                if (!canonicalOut.startsWith(canonicalRoot) && canonicalOut != targetDir.canonicalPath) {
                    throw SecurityException("Blocked Zip-Slip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    ContainerLockManager.unlinkBeforeWrite(outFile)
                    zf.getInputStream(entry).use { input ->
                        FileOutputStream(outFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    extractedCount++
                }
            }
            require(extractedCount > 0) { "ZIP archive contained no files: ${zipFile.name}" }
        }
        targetDir
    }

    /**
     * Silently extracts 64-bit .dll files to drive_c/windows/system32/ and 32-bit .dll files to drive_c/windows/syswow64/.
     * Inspects actual PE machine headers (`0x8664` vs `0x014C`), blocks ARM64 (`0xAA64`) DLLs, and unlinks Proton symlinks.
     */
    fun extractDllPackToSystem32(
        zipFile: File,
        prefixDir: File
    ): Result<Int> = runCatching {
        require(zipFile.isFile) { "ZIP archive does not exist: ${zipFile.absolutePath}" }
        val system32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
        var extractedCount = 0
        ZipFile(zipFile).use { zf ->
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val normalized = entry.name.replace('\\', '/')
                if (normalized.split('/').any { it == ".." }) continue
                if (normalized.endsWith(".dll", ignoreCase = true) || normalized.endsWith(".so", ignoreCase = true) || normalized.endsWith(".fon", ignoreCase = true)) {
                    val fileName = normalized.substringAfterLast('/').trim()
                    if (fileName.isEmpty() || fileName == "." || fileName == ".." || fileName.contains(':')) continue

                    val tmpFile = File.createTempFile("snapvm_dll_", ".tmp", prefixDir)
                    try {
                        zf.getInputStream(entry).use { input ->
                            FileOutputStream(tmpFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        val peMachine = if (fileName.endsWith(".dll", ignoreCase = true)) {
                            WineEngineFutureGuard.inspectPeMachine(tmpFile)
                        } else {
                            null
                        }
                        if (peMachine == WineEngineFutureGuard.PE_MACHINE_ARM64) {
                            continue
                        }
                        val targetDir = when (peMachine) {
                            WineEngineFutureGuard.PE_MACHINE_AMD64 -> system32
                            WineEngineFutureGuard.PE_MACHINE_I386 -> syswow64
                            else -> if (normalized.contains("x86", ignoreCase = true) || normalized.contains("32", ignoreCase = true) || normalized.contains("syswow64", ignoreCase = true)) {
                                syswow64
                            } else {
                                system32
                            }
                        }
                        val outFile = File(targetDir, fileName)
                        ContainerLockManager.unlinkBeforeWrite(outFile)
                        if (ContainerLockManager.atomicCopy(tmpFile, outFile)) {
                            extractedCount++
                        }
                    } finally {
                        runCatching { tmpFile.delete() }
                    }
                }
            }
        }
        extractedCount
    }

    /**
     * Writes standard Windows `FontSubstitutes` mappings into `<prefixDir>/system.reg` and
     * `<prefixDir>/user.reg` atomically in-section without creating duplicate headers.
     */
    fun applyCoreFontSubstitutes(prefixDir: File): Boolean =
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return@withSyncPrefixLock false
            val targetSectionName = "Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\FontSubstitutes"
            val entries = listOf(
                "Arial" to "\"Liberation Sans\"",
                "Calibri" to "\"Carlito\"",
                "Consolas" to "\"DejaVu Sans Mono\"",
                "Courier New" to "\"Liberation Mono\"",
                "MS Shell Dlg" to "\"Tahoma\"",
                "MS Shell Dlg 2" to "\"Tahoma\"",
                "Roboto" to "\"DejaVu Sans\"",
                "Segoe UI" to "\"DejaVu Sans\"",
                "Tahoma" to "\"DejaVu Sans\"",
                "Times New Roman" to "\"Liberation Serif\"",
                "Verdana" to "\"DejaVu Sans\""
            )
            var updated = false
            listOf(File(prefixDir, "system.reg"), File(prefixDir, "user.reg")).forEach { regFile ->
                if (!regFile.isFile || regFile.length() == 0L) return@forEach
                val lines = runCatching { regFile.readLines(StandardCharsets.UTF_8).toMutableList() }
                    .getOrNull() ?: return@forEach
                val targetLower = targetSectionName.lowercase(Locale.ROOT)
                var sectionStart = -1
                var sectionEnd = lines.size
                for (i in lines.indices) {
                    val trimmed = lines[i].trim()
                    if (trimmed.startsWith("[") && trimmed.contains("]")) {
                        val headerName = trimmed.substringAfter("[").substringBefore("]").lowercase(Locale.ROOT)
                        if (sectionStart < 0 && headerName == targetLower) {
                            sectionStart = i
                        } else if (sectionStart >= 0) {
                            sectionEnd = i
                            break
                        }
                    }
                }
                var fileChanged = false
                if (sectionStart < 0) {
                    lines.add("")
                    lines.add("[$targetSectionName] ${System.currentTimeMillis() / 1000L}")
                    entries.forEach { (k, v) -> lines.add("\"$k\"=$v") }
                    fileChanged = true
                } else {
                    for ((k, v) in entries) {
                        val keyPrefix = "\"$k\"="
                        val exists = ((sectionStart + 1) until sectionEnd).any { idx ->
                            lines[idx].trim().startsWith(keyPrefix, ignoreCase = true)
                        }
                        if (!exists) {
                            var insertAt = sectionEnd
                            while (insertAt > sectionStart + 1 && lines[insertAt - 1].isBlank()) {
                                insertAt--
                            }
                            lines.add(insertAt, "$keyPrefix$v")
                            sectionEnd++
                            fileChanged = true
                        }
                    }
                }
                if (fileChanged) {
                    ContainerLockManager.unlinkBeforeWrite(regFile)
                    if (ContainerLockManager.atomicWriteText(regFile, lines.joinToString("\n") + "\n")) {
                        updated = true
                    }
                }
            }
            updated
        }
}
