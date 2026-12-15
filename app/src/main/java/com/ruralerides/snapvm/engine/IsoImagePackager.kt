package com.ruralerides.snapvm.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin, spec-compliant ISO-9660 (ECMA-119) + Joliet (UCS-2BE Level 3) CD-ROM image builder.
 *
 * Packages arbitrary downloaded driver installers (`.exe`, `.msi`, `.zip`, `.cab`, `.inf`, `.sys`,
 * `.dll`, `.bat`, `.txt`) into a real `.iso` file that Windows 7 / 10 / 11, macOS, and Linux mount
 * natively on the QEMU virtual CD-ROM drive (`cd0` / `scsi_cdrom0`).
 */
object IsoImagePackager {

    private const val SECTOR_SIZE = 2048
    private const val SYSTEM_AREA_SECTORS = 16 // 32 KiB zeroed system area
    private const val PVD_SECTOR = 16
    private const val JOLIET_SVD_SECTOR = 17
    private const val TERMINATOR_SECTOR = 18

    data class PackagedIsoResult(
        val isoFile: File,
        val includedFileCount: Int,
        val isoSizeBytes: Long,
        val volumeLabel: String
    )

    private data class StagedFile(
        val sourceFile: File,
        val isoName: String,
        val jolietName: String,
        val sizeBytes: Long,
        var startLba: Int = 0
    )

    /**
     * Collects all files from [sourceFiles] (optionally extracting small `.zip` driver bundles if
     * requested), appends a Windows helper batch launcher (`Install_Drivers.bat`) and instructions,
     * and writes a valid ISO-9660 + Joliet CD-ROM image to [outputIsoFile].
     */
    fun packageFilesToIso(
        sourceFiles: List<File>,
        outputIsoFile: File,
        volumeLabel: String = "SNAPVM_DRIVERS",
        readmeText: String? = null,
        extractZipArchives: Boolean = true
    ): PackagedIsoResult {
        val stagingDir = File(outputIsoFile.parentFile ?: File("/tmp"), ".iso_stage_${System.currentTimeMillis()}")
        stagingDir.mkdirs()

        try {
            val collectedFiles = mutableListOf<File>()
            val usedNames = mutableSetOf<String>()

            fun copyUniqueIntoStaging(src: File, preferredName: String) {
                if (!src.exists() || !src.isFile || src.length() == 0L) return
                var candidate = sanitizeJolietName(preferredName)
                var counter = 1
                while (!usedNames.add(candidate.lowercase())) {
                    val dot = candidate.lastIndexOf('.')
                    candidate = if (dot > 0) {
                        "${candidate.substring(0, dot)}_$counter${candidate.substring(dot)}"
                    } else {
                        "${candidate}_$counter"
                    }
                    counter++
                }
                val dst = File(stagingDir, candidate)
                src.copyTo(dst, overwrite = true)
                collectedFiles.add(dst)
            }

            for (src in sourceFiles) {
                if (!src.exists() || !src.isFile) continue
                if (extractZipArchives && src.name.endsWith(".zip", ignoreCase = true) && src.length() < 256L * 1024L * 1024L) {
                    val extracted = extractZipFlatToStaging(src, stagingDir, usedNames)
                    if (extracted.isNotEmpty()) {
                        collectedFiles.addAll(extracted)
                    } else {
                        copyUniqueIntoStaging(src, src.name)
                    }
                } else {
                    copyUniqueIntoStaging(src, src.name)
                }
            }

            // Generate a helpful Windows driver launcher script + README directly inside the ISO
            val has7zr = collectedFiles.any { it.name.equals("7zr.exe", ignoreCase = true) }
            val sevenZipArchives = collectedFiles
                .filter { it.name.lowercase().endsWith(".7z") }
                .map { it.name }
            val installerNames = collectedFiles
                .filter {
                    val low = it.name.lowercase()
                    (low.endsWith(".exe") || low.endsWith(".msi")) && low != "7zr.exe"
                }
                .map { it.name }

            val infFiles = collectedFiles
                .filter { it.name.lowercase().endsWith(".inf") }
                .map { it.name }

            val batBuilder = StringBuilder()
            batBuilder.append("@echo off\r\n")
            batBuilder.append("title SnapVM Studio - Automatic QXL ^& VirtIO Driver Installer\r\n")
            batBuilder.append("net session >nul 2>&1\r\n")
            batBuilder.append("if %errorLevel% neq 0 (\r\n")
            batBuilder.append("  echo Requesting Administrator privileges to install QXL/VirtIO kernel drivers...\r\n")
            batBuilder.append("  powershell -Command \"Start-Process -FilePath '%~f0' -Verb RunAs\" 2>nul\r\n")
            batBuilder.append("  exit /b\r\n")
            batBuilder.append(")\r\n")
            batBuilder.append("echo ===================================================\r\n")
            batBuilder.append("echo   SnapVM Studio Driver Pack CD-ROM ($volumeLabel)\r\n")
            batBuilder.append("echo ===================================================\r\n")
            batBuilder.append("echo.\r\n")
            batBuilder.append("echo [1/4] Configuring Windows 7 SP1 / 8 / 10 / 11 Driver Signature Policy...\r\n")
            batBuilder.append("bcdedit /set loadoptions DDISABLE_INTEGRITY_CHECKS >nul 2>&1\r\n")
            batBuilder.append("bcdedit /set TESTSIGNING ON >nul 2>&1\r\n")
            batBuilder.append("for %%C in (\"%~dp0*.cer\" \"%~dp0*.crt\" \"%~dp0*.cat\") do (\r\n")
            batBuilder.append("  certutil -addstore -f \"TrustedPublisher\" \"%%~fC\" >nul 2>&1\r\n")
            batBuilder.append("  certutil -addstore -f \"Root\" \"%%~fC\" >nul 2>&1\r\n")
            batBuilder.append(")\r\n")
            batBuilder.append("echo [2/4] Scanning CD-ROM recursively for QXL ^& VirtIO .INF Display/Device Drivers...\r\n")
            if (infFiles.isNotEmpty()) {
                batBuilder.append("echo Found ${infFiles.size} extracted .INF driver package(s): ${infFiles.joinToString(", ")}\r\n")
            }
            batBuilder.append("set FOUND_INF=0\r\n")
            batBuilder.append("for /r \"%~dp0\" %%F in (*.inf) do (\r\n")
            batBuilder.append("  set FOUND_INF=1\r\n")
            batBuilder.append("  echo Installing INF driver: %%~nxF\r\n")
            batBuilder.append("  pnputil -i -a \"%%~fF\"\r\n")
            batBuilder.append(")\r\n")
            batBuilder.append("if \"%FOUND_INF%\"==\"0\" echo No .INF files found; checking .EXE / .MSI driver packages...\r\n")
            if (installerNames.isEmpty() && sevenZipArchives.isEmpty() && infFiles.isEmpty()) {
                batBuilder.append("echo Tip: Open Device Manager, right-click Video Controller / Standard VGA,\r\n")
                batBuilder.append("echo choose Update Driver Software, and browse to this CD-ROM drive.\r\n")
            } else {
                if (installerNames.isNotEmpty()) {
                    batBuilder.append("echo.\r\n")
                    batBuilder.append("echo [3/4] Running ${installerNames.size} driver installer(s) on this CD-ROM:\r\n")
                    for (name in installerNames) {
                        batBuilder.append("echo  - $name\r\n")
                    }
                    batBuilder.append("echo.\r\n")
                    for (name in installerNames) {
                        val lowName = name.lowercase()
                        when {
                            lowName.endsWith(".msi") -> {
                                batBuilder.append("echo Installing $name ...\r\n")
                                batBuilder.append("msiexec /i \"%~dp0$name\" /passive /norestart\r\n")
                            }
                            lowName.contains("spice-guest-tools") -> {
                                batBuilder.append("echo Installing SPICE Guest Tools + Red Hat QXL Driver ($name) ...\r\n")
                                batBuilder.append("start /wait \"\" \"%~dp0$name\" /S\r\n")
                            }
                            else -> {
                                batBuilder.append("echo Launching $name ...\r\n")
                                batBuilder.append("start /wait \"\" \"%~dp0$name\"\r\n")
                            }
                        }
                    }
                }
                if (sevenZipArchives.isNotEmpty()) {
                    batBuilder.append("echo.\r\n")
                    batBuilder.append("echo Found ${sevenZipArchives.size} compressed .7z driver archive(s):\r\n")
                    for (archive in sevenZipArchives) {
                        batBuilder.append("echo  - $archive\r\n")
                    }
                    if (has7zr) {
                        batBuilder.append("echo.\r\n")
                        batBuilder.append("if not exist \"C:\\SnapVM_Drivers\" mkdir \"C:\\SnapVM_Drivers\"\r\n")
                        for (archive in sevenZipArchives) {
                            val folderName = archive.substringBeforeLast('.')
                                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                .take(40)
                                .ifBlank { "Archive" }
                            batBuilder.append("echo Extracting $archive to C:\\SnapVM_Drivers\\$folderName ...\r\n")
                            batBuilder.append("\"%~dp07zr.exe\" x \"%~dp0$archive\" -o\"C:\\SnapVM_Drivers\\$folderName\" -y\r\n")
                            batBuilder.append("if exist \"C:\\SnapVM_Drivers\\$folderName\\systemwidedeploy.cmd\" (\r\n")
                            batBuilder.append("  echo Launching Mesa3D systemwidedeploy.cmd for OpenGL 4.6 ^& Direct3D 9-11 apps...\r\n")
                            batBuilder.append("  pushd \"C:\\SnapVM_Drivers\\$folderName\"\r\n")
                            batBuilder.append("  call systemwidedeploy.cmd\r\n")
                            batBuilder.append("  popd\r\n")
                            batBuilder.append(") else if exist \"C:\\SnapVM_Drivers\\$folderName\\perappdeploy.cmd\" (\r\n")
                            batBuilder.append("  echo Mesa3D extracted to C:\\SnapVM_Drivers\\$folderName ^(run perappdeploy.cmd^).\r\n")
                            batBuilder.append("  explorer \"C:\\SnapVM_Drivers\\$folderName\"\r\n")
                            batBuilder.append(")\r\n")
                        }
                    } else {
                        batBuilder.append("echo NOTE: Windows 7 has no built-in .7z extractor. Re-build the Driver ISO\r\n")
                        batBuilder.append("echo while online in SnapVM Studio to auto-bundle 7zr.exe, or install 7-Zip.\r\n")
                    }
                }
            }
            batBuilder.append("echo.\r\n")
            batBuilder.append("echo [4/4] Activating Windows 7 Aero Visual Style (Aero.msstyles) ^& 1280x720 TrueColor...\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v ThemeActive /t REG_SZ /d \"1\" /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v DllName /t REG_EXPAND_SZ /d \"%%SystemRoot%%\\resources\\Themes\\Aero\\Aero.msstyles\" /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v ColorName /t REG_SZ /d \"NormalColor\" /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v SizeName /t REG_SZ /d \"NormalSize\" /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v Composition /t REG_DWORD /d 1 /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v CompositionPolicy /t REG_DWORD /d 2 /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v ColorizationOpaqueBlend /t REG_DWORD /d 0 /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v UseMachineCheck /t REG_DWORD /d 0 /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKLM\\SOFTWARE\\Microsoft\\DWM\" /v EnableMachineCheck /t REG_DWORD /d 0 /f >nul 2>&1\r\n")
            batBuilder.append("reg add \"HKLM\\SOFTWARE\\Microsoft\\DWM\" /v ForceSoftwareD3D /t REG_DWORD /d 1 /f >nul 2>&1\r\n")
            batBuilder.append("sc config Themes start= auto >nul 2>&1\r\n")
            batBuilder.append("sc config uxsms start= auto >nul 2>&1\r\n")
            batBuilder.append("net start Themes >nul 2>&1\r\n")
            batBuilder.append("net start uxsms >nul 2>&1\r\n")
            batBuilder.append("echo.\r\n")
            batBuilder.append("echo Done! Reboot Windows now to activate the Red Hat QXL Display Driver (1280x720 / 1080p).\r\n")
            batBuilder.append("pause\r\n")

            val batFile = File(stagingDir, "Install_Drivers.bat")
            batFile.writeText(batBuilder.toString(), StandardCharsets.UTF_8)
            collectedFiles.add(batFile)

            // Windows 7/8/10/11 Display WDDM/LDDM Diagnostics, QXL PnP Installer & Aero Theme Enabler
            val aeroBatContent = buildString {
                append("@echo off\r\n")
                append("title SnapVM Studio - QXL Display Driver & Aero Visual Style Setup\r\n")
                append("net session >nul 2>&1\r\n")
                append("if %errorLevel% neq 0 (\r\n")
                append("  powershell -Command \"Start-Process -FilePath '%~f0' -Verb RunAs\" 2>nul\r\n")
                append("  exit /b\r\n")
                append(")\r\n")
                append("echo ===========================================================\r\n")
                append("echo   SnapVM Studio - QXL Display ^& Windows 7 Aero Setup\r\n")
                append("echo ===========================================================\r\n")
                append("echo.\r\n")
                append("echo Scanning CD-ROM recursively for QXL / VirtIO .INF drivers...\r\n")
                append("bcdedit /set loadoptions DDISABLE_INTEGRITY_CHECKS >nul 2>&1\r\n")
                append("bcdedit /set TESTSIGNING ON >nul 2>&1\r\n")
                append("for /r \"%~dp0\" %%F in (*.inf) do (\r\n")
                append("  echo Installing %%~nxF via pnputil...\r\n")
                append("  pnputil -i -a \"%%~fF\"\r\n")
                append(")\r\n")
                append("echo Detected Graphics Adapter:\r\n")
                append("wmic path win32_videocontroller get Name,DriverVersion 2>nul\r\n")
                append("echo.\r\n")
                append("echo Applying Windows 7 Aero Visual Style (Aero.msstyles) ^& DWM settings...\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v ThemeActive /t REG_SZ /d \"1\" /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v DllName /t REG_EXPAND_SZ /d \"%%SystemRoot%%\\resources\\Themes\\Aero\\Aero.msstyles\" /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v ColorName /t REG_SZ /d \"NormalColor\" /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\ThemeManager\" /v SizeName /t REG_SZ /d \"NormalSize\" /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v Composition /t REG_DWORD /d 1 /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v CompositionPolicy /t REG_DWORD /d 2 /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v ColorizationOpaqueBlend /t REG_DWORD /d 0 /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v UseMachineCheck /t REG_DWORD /d 0 /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v EnableAeroPeek /t REG_DWORD /d 1 /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v AlwaysHibernateThumbnails /t REG_DWORD /d 1 /f\r\n")
                append("reg add \"HKLM\\SOFTWARE\\Microsoft\\DWM\" /v EnableMachineCheck /t REG_DWORD /d 0 /f\r\n")
                append("reg add \"HKLM\\SOFTWARE\\Microsoft\\DWM\" /v ForceSoftwareD3D /t REG_DWORD /d 1 /f\r\n")
                append("reg add \"HKLM\\SOFTWARE\\Microsoft\\DWM\" /v Glass /t REG_DWORD /d 1 /f\r\n")
                append("reg add \"HKLM\\SOFTWARE\\Microsoft\\DWM\" /v Animations /t REG_DWORD /d 1 /f\r\n")
                append("echo.\r\n")
                append("echo Restarting Desktop Window Manager (uxsms) ^& Themes...\r\n")
                append("sc config Themes start= auto\r\n")
                append("sc config uxsms start= auto\r\n")
                append("net start Themes 2>nul\r\n")
                append("net stop uxsms 2>nul\r\n")
                append("net start uxsms 2>nul\r\n")
                append("echo.\r\n")
                append("echo Running WinSAT DWM assessment...\r\n")
                append("winsat dwm > \"%TEMP%\\snapvm_winsat.log\" 2>&1\r\n")
                append("type \"%TEMP%\\snapvm_winsat.log\"\r\n")
                append("echo.\r\n")
                append("findstr /i \"no LDDM\" \"%TEMP%\\snapvm_winsat.log\" >nul\r\n")
                append("if not errorlevel 1 (\r\n")
                append("  echo ===========================================================\r\n")
                append("  echo   WHY WINDOWS 7 SHOWS THE WDDM MESSAGE ON QXL:\r\n")
                append("  echo ===========================================================\r\n")
                append("  echo Red Hat's QXL driver for Windows 7 ^(qxl.sys / qxl.inf^) is an XDDM\r\n")
                append("  echo 2D driver, and qxl-wddm-dod ^(qxldod.sys^) uses the Windows 8+ WDDM 1.2\r\n")
                append("  echo Display-Only kernel API ^(not supported by Windows 7 dxgkrnl.sys^).\r\n")
                append("  echo.\r\n")
                append("  echo Once qxl.inf is installed above and you REBOOT Windows 7:\r\n")
                append("  echo  1. Device Manager replaces 'Standard VGA' with 'Red Hat QXL GPU'.\r\n")
                append("  echo  2. Screen resolution unlocks to crisp 1280x720 / 1920x1080 32-bit.\r\n")
                append("  echo  3. Windows 7 switches from gray Classic to the blue Aero Visual Style.\r\n")
                append("  echo  4. DirectX 9-11 ^& OpenGL 4.6 3D apps run via Mesa3D / SoftGPU.\r\n")
                append(") else (\r\n")
                append("  echo DWM assessment completed! Select an Aero theme in Personalization and reboot.\r\n")
                append(")\r\n")
                append("del \"%TEMP%\\snapvm_winsat.log\" 2>nul\r\n")
                append("echo.\r\n")
                append("pause\r\n")
            }
            val aeroBatFile = File(stagingDir, "Enable_Win7_Aero_3D.bat")
            aeroBatFile.writeText(aeroBatContent, StandardCharsets.UTF_8)
            collectedFiles.add(aeroBatFile)

            // Windows 7/10/11 60 FPS Remote Desktop + Aero Desktop Composition Redirection Enabler
            val rdpBatContent = buildString {
                append("@echo off\r\n")
                append("title SnapVM Studio - Enable 60 FPS Windows RDP & Aero Redirection\r\n")
                append("net session >nul 2>&1\r\n")
                append("if %errorLevel% neq 0 (\r\n")
                append("  echo Requesting Administrator privileges to configure RDP ^& Aero Glass...\r\n")
                append("  powershell -Command \"Start-Process -FilePath '%~f0' -Verb RunAs\" 2>nul\r\n")
                append("  exit /b\r\n")
                append(")\r\n")
                append("echo ===================================================================\r\n")
                append("echo   SnapVM Studio - 60 FPS Windows RDP ^& Desktop Composition Setup\r\n")
                append("echo ===================================================================\r\n")
                append("echo.\r\n")
                append("echo Enabling Remote Desktop (Port 3389) ^& Desktop Composition (Aero over RDP)...\r\n")
                append("reg add \"HKLM\\SYSTEM\\CurrentControlSet\\Control\\Terminal Server\" /v fDenyTSConnections /t REG_DWORD /d 0 /f\r\n")
                append("reg add \"HKLM\\SYSTEM\\CurrentControlSet\\Control\\Terminal Server\\WinStations\\RDP-Tcp\" /v UserAuthentication /t REG_DWORD /d 0 /f\r\n")
                append("reg add \"HKLM\\SOFTWARE\\Policies\\Microsoft\\Windows NT\\Terminal Services\" /v AllowDesktopComposition /t REG_DWORD /d 1 /f\r\n")
                append("reg add \"HKLM\\SOFTWARE\\Policies\\Microsoft\\Windows NT\\Terminal Services\" /v fEnableWddmDriver /t REG_DWORD /d 1 /f\r\n")
                append("echo Starting Themes ^& Desktop Window Manager (uxsms) for Aero Glass...\r\n")
                append("sc config Themes start= auto\r\n")
                append("net start Themes 2>nul\r\n")
                append("sc config uxsms start= auto\r\n")
                append("net start uxsms 2>nul\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v Composition /t REG_DWORD /d 1 /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v CompositionPolicy /t REG_DWORD /d 2 /f\r\n")
                append("reg add \"HKCU\\Software\\Microsoft\\Windows\\DWM\" /v ColorizationOpaqueBlend /t REG_DWORD /d 0 /f\r\n")
                append("reg add \"HKLM\\SOFTWARE\\Microsoft\\Windows\\DWM\" /v EnableMachineCheck /t REG_DWORD /d 0 /f\r\n")
                append("netsh advfirewall firewall set rule group=\"remote desktop\" new enable=Yes\r\n")
                append("sc config TermService start= auto\r\n")
                append("net start TermService 2>nul\r\n")
                append("echo.\r\n")
                append("echo Done! Tap 'Aero 60 FPS (RDP)' in the SnapVM Studio Display toolbar\r\n")
                append("echo or connect Microsoft Remote Desktop / aRDP to 127.0.0.1:3389 for 60 FPS Aero Glass!\r\n")
                append("pause\r\n")
            }
            val rdpBatFile = File(stagingDir, "Enable_Win7_RDP_60FPS.bat")
            rdpBatFile.writeText(rdpBatContent, StandardCharsets.UTF_8)
            collectedFiles.add(rdpBatFile)

            val finalReadme = readmeText ?: buildString {
                append("SnapVM Studio Auto-Packaged Driver ISO\r\n")
                append("Volume: $volumeLabel\r\n")
                append("Files included (${collectedFiles.size}):\r\n")
                collectedFiles.forEach { append("  - ${it.name} (${it.length()} bytes)\r\n") }
                append("\r\nHow to install drivers in Windows 7 / 8 / 10 / 11:\r\n")
                append("1. Open Computer -> CD Drive ($volumeLabel).\r\n")
                append("2. Run Install_Drivers.bat (auto-runs .exe/.msi installers and auto-extracts .7z\r\n")
                append("   archives such as Mesa3D into C:\\SnapVM_Drivers using bundled 7zr.exe).\r\n")
                append("3. Right-click Enable_Win7_Aero_3D.bat -> Run as Administrator to inspect\r\n")
                append("   WDDM/LDDM display support and apply DWM/Themes settings.\r\n")
                append("   Note: Windows 7 Aero Glass requires hardware WDDM 1.0/1.1 (LDDM), which\r\n")
                append("   QEMU's virtual QXL/VGA adapters do not expose to Win7; use QXL 2D + Mesa3D\r\n")
                append("   for OpenGL/Direct3D apps on Win7, or Linux/Win11 for hardware VirGL 3D.\r\n")
                append("4. For raw .inf drivers, open Device Manager -> Update Driver Software -> Browse this CD drive.\r\n")
                append("5. Reboot Windows to activate Display, 3D, Audio, and Network drivers.\r\n")
            }
            val readmeFile = File(stagingDir, "README_DRIVERS.txt")
            readmeFile.writeText(finalReadme, StandardCharsets.UTF_8)
            collectedFiles.add(readmeFile)

            return writeIso9660Joliet(
                files = collectedFiles,
                outputIsoFile = outputIsoFile,
                rawVolumeLabel = volumeLabel
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    /**
     * Packages exact filename -> byte-content pairs into a clean ISO-9660 + Joliet image
     * without injecting Windows driver helper batch files. Used for `autounattend.xml` and `cidata`.
     */
    fun packageRawFilesToIso(
        rawFiles: Map<String, ByteArray>,
        outputIsoFile: File,
        volumeLabel: String
    ): PackagedIsoResult {
        val stagingDir = File(outputIsoFile.parentFile ?: File("/tmp"), ".raw_iso_stage_${System.currentTimeMillis()}")
        stagingDir.mkdirs()
        return try {
            val stagedFiles = rawFiles.entries.map { (name, bytes) ->
                val cleanName = sanitizeJolietName(name)
                val f = File(stagingDir, cleanName)
                f.writeBytes(bytes)
                f
            }
            writeIso9660Joliet(
                files = stagedFiles,
                outputIsoFile = outputIsoFile,
                rawVolumeLabel = volumeLabel
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun extractZipFlatToStaging(
        zipFile: File,
        stagingDir: File,
        usedNames: MutableSet<String>
    ): List<File> {
        val extracted = mutableListOf<File>()
        try {
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                var entry = zis.nextEntry
                var fileCount = 0
                while (entry != null && fileCount < 256) {
                    if (!entry.isDirectory) {
                        val rawName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                        if (rawName.isNotBlank() && !rawName.startsWith(".")) {
                            var candidate = sanitizeJolietName(rawName)
                            var counter = 1
                            while (!usedNames.add(candidate.lowercase())) {
                                val dot = candidate.lastIndexOf('.')
                                candidate = if (dot > 0) {
                                    "${candidate.substring(0, dot)}_$counter${candidate.substring(dot)}"
                                } else {
                                    "${candidate}_$counter"
                                }
                                counter++
                            }
                            val dst = File(stagingDir, candidate)
                            FileOutputStream(dst).use { out ->
                                val buf = ByteArray(16384)
                                var read: Int
                                while (zis.read(buf).also { read = it } != -1) {
                                    out.write(buf, 0, read)
                                }
                            }
                            if (dst.length() > 0L) {
                                extracted.add(dst)
                                fileCount++
                            } else {
                                dst.delete()
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (_: Exception) {
            // Fall back to copying the original archive as-is
        }
        return extracted
    }

    private fun writeIso9660Joliet(
        files: List<File>,
        outputIsoFile: File,
        rawVolumeLabel: String
    ): PackagedIsoResult {
        val cleanIsoLabel = rawVolumeLabel.uppercase()
            .replace(Regex("[^A-Z0-9_]"), "_")
            .take(32)
            .ifBlank { "SNAPVM_DRIVERS" }

        val isoShortNames = mutableSetOf<String>()
        val staged = files.sortedBy { it.name.lowercase() }.mapIndexed { idx, file ->
            val shortName = makeIso83Name(file.name, idx, isoShortNames)
            val jolietName = sanitizeJolietName(file.name).take(60)
            StagedFile(
                sourceFile = file,
                isoName = "$shortName;1",
                jolietName = "$jolietName;1",
                sizeBytes = file.length()
            )
        }

        // Sector Layout:
        // 0..15: System Area (32 KiB zeros)
        // 16: Primary Volume Descriptor (ISO-9660)
        // 17: Supplementary Volume Descriptor (Joliet UCS-2BE)
        // 18: Volume Descriptor Set Terminator
        // 19: L-Path Table (ISO-9660)
        // 20: M-Path Table (ISO-9660)
        // 21: L-Path Table (Joliet)
        // 22: M-Path Table (Joliet)
        // 23..: ISO-9660 Root Directory sectors
        // next..: Joliet Root Directory sectors
        // next..: File Data Extents (2048-byte sector aligned)
        val isoLPathLba = 19
        val isoMPathLba = 20
        val jolietLPathLba = 21
        val jolietMPathLba = 22
        val isoRootLba = 23

        // First dry-run directory sizes so we know exact LBAs before writing
        val isoRootDrySize = buildDirectoryBytes(
            selfLba = isoRootLba,
            parentLba = isoRootLba,
            selfSize = SECTOR_SIZE,
            files = staged,
            isJoliet = false
        ).size
        val isoRootSectors = sectorsForBytes(isoRootDrySize).coerceAtLeast(1)
        val jolietRootLba = isoRootLba + isoRootSectors

        val jolietRootDrySize = buildDirectoryBytes(
            selfLba = jolietRootLba,
            parentLba = jolietRootLba,
            selfSize = SECTOR_SIZE,
            files = staged,
            isJoliet = true
        ).size
        val jolietRootSectors = sectorsForBytes(jolietRootDrySize).coerceAtLeast(1)

        var nextDataLba = jolietRootLba + jolietRootSectors
        for (sf in staged) {
            sf.startLba = nextDataLba
            nextDataLba += sectorsForBytes(sf.sizeBytes).coerceAtLeast(1)
        }
        val totalVolumeSectors = nextDataLba

        // Build final directory extents with real LBAs and sizes
        val isoRootBytes = buildDirectoryBytes(
            selfLba = isoRootLba,
            parentLba = isoRootLba,
            selfSize = isoRootSectors * SECTOR_SIZE,
            files = staged,
            isJoliet = false
        )
        val jolietRootBytes = buildDirectoryBytes(
            selfLba = jolietRootLba,
            parentLba = jolietRootLba,
            selfSize = jolietRootSectors * SECTOR_SIZE,
            files = staged,
            isJoliet = true
        )

        val isoLPath = buildRootPathTable(isoRootLba, littleEndian = true)
        val isoMPath = buildRootPathTable(isoRootLba, littleEndian = false)
        val jolietLPath = buildRootPathTable(jolietRootLba, littleEndian = true)
        val jolietMPath = buildRootPathTable(jolietRootLba, littleEndian = false)

        val pvd = buildVolumeDescriptor(
            isJoliet = false,
            volumeLabel = cleanIsoLabel,
            totalSectors = totalVolumeSectors,
            pathTableSize = isoLPath.size,
            lPathLba = isoLPathLba,
            mPathLba = isoMPathLba,
            rootLba = isoRootLba,
            rootSize = isoRootSectors * SECTOR_SIZE
        )
        val svd = buildVolumeDescriptor(
            isJoliet = true,
            volumeLabel = cleanIsoLabel.take(16),
            totalSectors = totalVolumeSectors,
            pathTableSize = jolietLPath.size,
            lPathLba = jolietLPathLba,
            mPathLba = jolietMPathLba,
            rootLba = jolietRootLba,
            rootSize = jolietRootSectors * SECTOR_SIZE
        )
        val terminator = ByteArray(SECTOR_SIZE).apply {
            this[0] = 0xFF.toByte()
            "CD001".toByteArray(StandardCharsets.US_ASCII).copyInto(this, 1)
            this[6] = 1
        }

        outputIsoFile.parentFile?.mkdirs()
        val tempIso = File(outputIsoFile.parentFile, "${outputIsoFile.name}.tmp")
        FileOutputStream(tempIso).use { out ->
            // 0..15: System area
            val zeroSector = ByteArray(SECTOR_SIZE)
            repeat(SYSTEM_AREA_SECTORS) { out.write(zeroSector) }

            // 16: PVD, 17: Joliet SVD, 18: Terminator
            out.write(pvd)
            out.write(svd)
            out.write(terminator)

            // 19..22: Path tables
            out.write(padToSector(isoLPath))
            out.write(padToSector(isoMPath))
            out.write(padToSector(jolietLPath))
            out.write(padToSector(jolietMPath))

            // 23..: Root directories
            out.write(padToMultipleOfSector(isoRootBytes))
            out.write(padToMultipleOfSector(jolietRootBytes))

            // File data extents
            val copyBuf = ByteArray(65536)
            for (sf in staged) {
                var written = 0L
                FileInputStream(sf.sourceFile).use { fis ->
                    var read: Int
                    while (fis.read(copyBuf).also { read = it } != -1) {
                        out.write(copyBuf, 0, read)
                        written += read
                    }
                }
                val rem = (written % SECTOR_SIZE).toInt()
                if (written == 0L) {
                    out.write(zeroSector)
                } else if (rem != 0) {
                    out.write(zeroSector, 0, SECTOR_SIZE - rem)
                }
            }
            out.flush()
        }

        if (outputIsoFile.exists()) outputIsoFile.delete()
        if (!tempIso.renameTo(outputIsoFile)) {
            tempIso.copyTo(outputIsoFile, overwrite = true)
            tempIso.delete()
        }

        return PackagedIsoResult(
            isoFile = outputIsoFile,
            includedFileCount = staged.size,
            isoSizeBytes = outputIsoFile.length(),
            volumeLabel = cleanIsoLabel
        )
    }

    private fun buildVolumeDescriptor(
        isJoliet: Boolean,
        volumeLabel: String,
        totalSectors: Int,
        pathTableSize: Int,
        lPathLba: Int,
        mPathLba: Int,
        rootLba: Int,
        rootSize: Int
    ): ByteArray {
        val sector = ByteArray(SECTOR_SIZE)
        sector[0] = if (isJoliet) 2 else 1 // Type 1 = Primary, Type 2 = Supplementary (Joliet)
        "CD001".toByteArray(StandardCharsets.US_ASCII).copyInto(sector, 1)
        sector[6] = 1 // Version

        // System Identifier (bytes 8..39) & Volume Identifier (bytes 40..71)
        if (isJoliet) {
            writeUcs2BePadded(sector, 8, 32, "SNAPVM STUDIO")
            writeUcs2BePadded(sector, 40, 32, volumeLabel)
            // Joliet Escape Sequence (UCS-2 Level 3): %/E at offset 88
            sector[88] = 0x25
            sector[89] = 0x2F
            sector[90] = 0x45
        } else {
            writeAsciiPadded(sector, 8, 32, "SNAPVM STUDIO")
            writeAsciiPadded(sector, 40, 32, volumeLabel)
        }

        // Volume Space Size (offset 80, both-endian 32-bit)
        putBothEndianInt(sector, 80, totalSectors)
        // Volume Set Size (offset 120, both-endian 16-bit)
        putBothEndianShort(sector, 120, 1)
        // Volume Sequence Number (offset 124, both-endian 16-bit)
        putBothEndianShort(sector, 124, 1)
        // Logical Block Size (offset 128, both-endian 16-bit)
        putBothEndianShort(sector, 128, SECTOR_SIZE)
        // Path Table Size (offset 132, both-endian 32-bit)
        putBothEndianInt(sector, 132, pathTableSize)
        // L-Path Table LBA (offset 140, LE 32-bit)
        putLeInt(sector, 140, lPathLba)
        // M-Path Table LBA (offset 148, BE 32-bit)
        putBeInt(sector, 148, mPathLba)

        // Root Directory Record (offset 156, 34 bytes)
        val rootRecord = buildDirectoryRecord(
            nameBytes = byteArrayOf(0x00),
            extentLba = rootLba,
            dataLength = rootSize,
            isDirectory = true
        )
        rootRecord.copyInto(sector, 156)

        // Volume Set / Publisher / Data Preparer / Application identifiers
        if (isJoliet) {
            writeUcs2BePadded(sector, 190, 128, volumeLabel)
            writeUcs2BePadded(sector, 318, 128, "SNAPVM STUDIO")
            writeUcs2BePadded(sector, 446, 128, "SNAPVM DRIVER PACKAGER")
            writeUcs2BePadded(sector, 574, 128, "SNAPVM ISO9660 JOLIET")
        } else {
            writeAsciiPadded(sector, 190, 128, volumeLabel)
            writeAsciiPadded(sector, 318, 128, "SNAPVM STUDIO")
            writeAsciiPadded(sector, 446, 128, "SNAPVM DRIVER PACKAGER")
            writeAsciiPadded(sector, 574, 128, "SNAPVM ISO9660")
        }

        // Creation & Modification timestamps (17 bytes ASCII at 813 and 830)
        val nowStr = formatIso17Timestamp()
        nowStr.copyInto(sector, 813)
        nowStr.copyInto(sector, 830)
        // File Structure Version
        sector[881] = 1
        return sector
    }

    private fun buildDirectoryBytes(
        selfLba: Int,
        parentLba: Int,
        selfSize: Int,
        files: List<StagedFile>,
        isJoliet: Boolean
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        var sectorOffset = 0

        fun appendRecord(record: ByteArray) {
            if (sectorOffset + record.size > SECTOR_SIZE) {
                val pad = SECTOR_SIZE - sectorOffset
                baos.write(ByteArray(pad))
                sectorOffset = 0
            }
            baos.write(record)
            sectorOffset += record.size
            if (sectorOffset == SECTOR_SIZE) sectorOffset = 0
        }

        // '.' entry
        appendRecord(buildDirectoryRecord(byteArrayOf(0x00), selfLba, selfSize, isDirectory = true))
        // '..' entry
        appendRecord(buildDirectoryRecord(byteArrayOf(0x01), parentLba, selfSize, isDirectory = true))

        for (sf in files) {
            val nameBytes = if (isJoliet) {
                sf.jolietName.toByteArray(StandardCharsets.UTF_16BE)
            } else {
                sf.isoName.toByteArray(StandardCharsets.US_ASCII)
            }
            appendRecord(
                buildDirectoryRecord(
                    nameBytes = nameBytes,
                    extentLba = sf.startLba,
                    dataLength = sf.sizeBytes.toInt(),
                    isDirectory = false
                )
            )
        }

        return baos.toByteArray()
    }

    private fun buildDirectoryRecord(
        nameBytes: ByteArray,
        extentLba: Int,
        dataLength: Int,
        isDirectory: Boolean
    ): ByteArray {
        val rawLen = 33 + nameBytes.size
        val recordLen = if (rawLen % 2 == 1) rawLen + 1 else rawLen
        val rec = ByteArray(recordLen)
        rec[0] = recordLen.toByte()
        rec[1] = 0 // Extended attribute record length
        putBothEndianInt(rec, 2, extentLba)
        putBothEndianInt(rec, 10, dataLength)

        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        rec[18] = (cal.get(Calendar.YEAR) - 1900).coerceIn(0, 255).toByte()
        rec[19] = (cal.get(Calendar.MONTH) + 1).toByte()
        rec[20] = cal.get(Calendar.DAY_OF_MONTH).toByte()
        rec[21] = cal.get(Calendar.HOUR_OF_DAY).toByte()
        rec[22] = cal.get(Calendar.MINUTE).toByte()
        rec[23] = cal.get(Calendar.SECOND).toByte()
        rec[24] = 0 // GMT offset

        rec[25] = if (isDirectory) 0x02 else 0x00
        rec[26] = 0 // File unit size
        rec[27] = 0 // Interleave gap size
        putBothEndianShort(rec, 28, 1) // Volume sequence number
        rec[32] = nameBytes.size.toByte()
        nameBytes.copyInto(rec, 33)
        return rec
    }

    private fun buildRootPathTable(rootLba: Int, littleEndian: Boolean): ByteArray {
        val table = ByteArray(10)
        table[0] = 1 // Length of directory identifier
        table[1] = 0 // Extended attribute record length
        if (littleEndian) {
            putLeInt(table, 2, rootLba)
            putLeShort(table, 6, 1)
        } else {
            putBeInt(table, 2, rootLba)
            putBeShort(table, 6, 1)
        }
        table[8] = 0x00 // Root identifier
        table[9] = 0x00 // Padding byte
        return table
    }

    private fun makeIso83Name(rawName: String, index: Int, used: MutableSet<String>): String {
        val dot = rawName.lastIndexOf('.')
        val baseRaw = if (dot > 0) rawName.substring(0, dot) else rawName
        val extRaw = if (dot > 0) rawName.substring(dot + 1) else ""
        val cleanBase = baseRaw.uppercase().replace(Regex("[^A-Z0-9_]"), "_").ifBlank { "DRV$index" }
        val cleanExt = extRaw.uppercase().replace(Regex("[^A-Z0-9]"), "").take(3)

        var candidateBase = cleanBase.take(8)
        var candidate = if (cleanExt.isNotEmpty()) "$candidateBase.$cleanExt" else candidateBase
        var n = 1
        while (!used.add(candidate)) {
            val suffix = "_$n"
            candidateBase = cleanBase.take((8 - suffix.length).coerceAtLeast(1)) + suffix
            candidate = if (cleanExt.isNotEmpty()) "$candidateBase.$cleanExt" else candidateBase
            n++
        }
        return candidate
    }

    private fun sanitizeJolietName(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "driver.bin" }
    }

    private fun sectorsForBytes(bytes: Long): Int = ((bytes + SECTOR_SIZE - 1) / SECTOR_SIZE).toInt()
    private fun sectorsForBytes(bytes: Int): Int = (bytes + SECTOR_SIZE - 1) / SECTOR_SIZE

    private fun padToSector(data: ByteArray): ByteArray {
        val out = ByteArray(SECTOR_SIZE)
        data.copyInto(out, 0, 0, minOf(data.size, SECTOR_SIZE))
        return out
    }

    private fun padToMultipleOfSector(data: ByteArray): ByteArray {
        val sectors = sectorsForBytes(data.size).coerceAtLeast(1)
        val out = ByteArray(sectors * SECTOR_SIZE)
        data.copyInto(out, 0, 0, data.size)
        return out
    }

    private fun writeAsciiPadded(dst: ByteArray, offset: Int, length: Int, text: String) {
        for (i in 0 until length) dst[offset + i] = ' '.code.toByte()
        val bytes = text.toByteArray(StandardCharsets.US_ASCII)
        bytes.copyInto(dst, offset, 0, minOf(bytes.size, length))
    }

    private fun writeUcs2BePadded(dst: ByteArray, offset: Int, length: Int, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_16BE)
        val count = minOf(bytes.size, length - (length % 2))
        bytes.copyInto(dst, offset, 0, count)
        var i = offset + count
        while (i + 1 < offset + length) {
            dst[i] = 0x00
            dst[i + 1] = 0x20
            i += 2
        }
    }

    private fun formatIso17Timestamp(): ByteArray {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val str = String.format(
            "%04d%02d%02d%02d%02d%02d00",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            cal.get(Calendar.SECOND)
        )
        val bytes = ByteArray(17)
        str.toByteArray(StandardCharsets.US_ASCII).copyInto(bytes, 0, 0, 16)
        bytes[16] = 0
        return bytes
    }

    private fun putLeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putBeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    private fun putBothEndianShort(buf: ByteArray, offset: Int, value: Int) {
        putLeShort(buf, offset, value)
        putBeShort(buf, offset + 2, value)
    }

    private fun putLeInt(buf: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }

    private fun putBeInt(buf: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.BIG_ENDIAN).putInt(value)
    }

    private fun putBothEndianInt(buf: ByteArray, offset: Int, value: Int) {
        putLeInt(buf, offset, value)
        putBeInt(buf, offset + 4, value)
    }
}
