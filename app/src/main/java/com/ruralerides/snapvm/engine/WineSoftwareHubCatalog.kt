package com.ruralerides.snapvm.engine

import java.io.File
import java.io.FileOutputStream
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
            id = "k_meleon",
            name = "K-Meleon Browser (Goanna)",
            category = "Browsers",
            description = "Ultra-lightweight native Win32 web browser optimized for Wine and Box64.",
            downloadUrl = "https://sourceforge.net/projects/kmeleon/files/k-meleon/76.4.7/K-Meleon76.4.7.exe/download",
            fileName = "K-Meleon-Setup.exe",
            isMsi = false,
            compatibilityBadge = "Blazing Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "pale_moon",
            name = "Pale Moon Web Browser (x64)",
            category = "Browsers",
            description = "Efficient Goanna-based browser with low memory overhead and full TLS 1.3 support.",
            downloadUrl = "https://rm-us.palemoon.org/release/palemoon-33.5.0.win64.installer.exe",
            fileName = "palemoon_installer_x64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "firefox_esr",
            name = "Mozilla Firefox ESR (64-bit)",
            category = "Browsers",
            description = "Modern web compatibility with automatic sandbox and WebRender shims.",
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
            name = "Wine Mono 9.4.0 (.NET Framework)",
            category = "Essential Runtimes",
            description = "Official WineHQ .NET Framework runtime installed via msiexec /i /qb /norestart.",
            downloadUrl = "https://dl.winehq.org/wine/wine-mono/9.4.0/wine-mono-9.4.0-x86.msi",
            fileName = "wine-mono-9.4.0-x86.msi",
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
            name = "DirectX Shader Compiler (d3dcompiler_43 / 47)",
            category = "Essential Runtimes",
            description = "DirectX shader compiler runtime bundle required by modern Direct3D 9/10/11 apps.",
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
            downloadUrl = "https://www.7-zip.org/a/7z2409-x64.exe",
            fileName = "7z2409-x64.exe",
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
            downloadUrl = "https://get.videolan.org/vlc/3.0.21/win64/vlc-3.0.21-win64.exe",
            fileName = "vlc-3.0.21-win64.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "irfanview",
            name = "IrfanView Image Viewer (x64)",
            category = "Media & Graphics",
            description = "Ultra-fast Windows image viewer, batch converter, and lightweight editor.",
            downloadUrl = "https://www.irfanview.info/files/iview467_x64_setup.exe",
            fileName = "iview467_x64_setup.exe",
            isMsi = false,
            compatibilityBadge = "Fast on Box64"
        ),
        CuratedSoftwareItem(
            id = "gimp",
            name = "GIMP Photo Editor (x64)",
            category = "Media & Graphics",
            description = "Full-featured open-source raster graphics and photo retouching suite.",
            downloadUrl = "https://download.gimp.org/gimp/v2.10/windows/gimp-2.10.38-setup-1.exe",
            fileName = "gimp-2.10.38-setup.exe",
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
            downloadUrl = "https://download.filezilla-project.org/client/FileZilla_3.68.1_win64-setup.exe",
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
            downloadUrl = "https://download.cpuid.com/cpu-z/cpu-z_2.12-en.zip",
            fileName = "cpu-z_portable.zip",
            isPortableZip = true,
            installFolderName = "CPU-Z",
            compatibilityBadge = "Portable ZIP • Instant Start Menu"
        ),
        CuratedSoftwareItem(
            id = "furmark_d3d_test",
            name = "FurMark / DirectX 3D Graphics Test",
            category = "Gaming & Benchmarks",
            description = "GPU OpenGL / Vulkan / DirectX 3D stress & framerate verification test.",
            downloadUrl = "https://geeks3d.com/dl/get/738",
            fileName = "FurMark_Setup.exe",
            isMsi = false,
            compatibilityBadge = "Vulkan / DXVK Test"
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

        ZipFile(zipFile).use { zf ->
            val entries = zf.entries()
            var extractedCount = 0
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val outFile = File(targetDir, entry.name)
                val canonicalOut = outFile.canonicalPath
                if (!canonicalOut.startsWith(canonicalRoot) && canonicalOut != targetDir.canonicalPath) {
                    throw SecurityException("Blocked Zip-Slip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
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
     * Writes standard Windows `FontSubstitutes` mappings into `<prefixDir>/system.reg` and
     * `<prefixDir>/user.reg` so missing Microsoft fonts cleanly fall back to DejaVu/Liberation/Noto.
     */
    fun applyCoreFontSubstitutes(prefixDir: File): Boolean {
        if (!prefixDir.isDirectory) return false
        val sectionHeader = "[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\FontSubstitutes]"
        val block = buildString {
            appendLine()
            appendLine("$sectionHeader 1700000000")
            appendLine("\"Arial\"=\"Liberation Sans\"")
            appendLine("\"Calibri\"=\"Carlito\"")
            appendLine("\"Consolas\"=\"DejaVu Sans Mono\"")
            appendLine("\"Courier New\"=\"Liberation Mono\"")
            appendLine("\"MS Shell Dlg\"=\"Tahoma\"")
            appendLine("\"MS Shell Dlg 2\"=\"Tahoma\"")
            appendLine("\"Segoe UI\"=\"DejaVu Sans\"")
            appendLine("\"Tahoma\"=\"DejaVu Sans\"")
            appendLine("\"Times New Roman\"=\"Liberation Serif\"")
            appendLine("\"Verdana\"=\"DejaVu Sans\"")
        }
        var updated = false
        listOf(File(prefixDir, "system.reg"), File(prefixDir, "user.reg")).forEach { regFile ->
            if (!regFile.exists()) {
                regFile.parentFile?.mkdirs()
                regFile.writeText("WINE REGISTRY Version 2\n")
            }
            val current = runCatching { regFile.readText() }.getOrDefault("")
            if (!current.contains("FontSubstitutes", ignoreCase = true) || !current.contains("\"Segoe UI\"=", ignoreCase = true)) {
                runCatching { regFile.appendText(block) }
                updated = true
            }
        }
        return updated
    }
}
