package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class WinePeArch(val tag: String) {
    X64("x64"),
    X86("x86"),
    UNKNOWN("unknown")
}

enum class WinePeFramework(val tag: String) {
    QT("QT"),
    JAVA("JAVA"),
    UNITY("UNITY"),
    DOTNET("DOTNET"),
    ELECTRON("ELECTRON"),
    GECKO("GECKO"),
    INSTALLER("INSTALLER"),
    WIN32("WIN32")
}

data class WinePePreFlightResult(
    val exeName: String,
    val hostExeFile: File?,
    val arch: WinePeArch,
    val framework: WinePeFramework,
    val importedDlls: List<String>,
    val missingDlls: List<String>,
    val isValidPe: Boolean,
    val isDotNetMissingMono: Boolean = false,
    val recommendDxvkForUnity: Boolean = false,
    val isInstaller: Boolean = false,
    val scanDurationMs: Long = 0L
) {
    val logLine: String
        get() = "[WINE-PREFLIGHT] exe=$exeName arch=${arch.tag} framework=${framework.tag} missingDlls=${missingDlls.size}"
}

/**
 * Fast (<10 ms) pure-Kotlin PE32 / PE32+ binary inspector that parses DOS/PE headers, Machine type,
 * and Import Directory DLL names with strict bounds checks before Wine launches an executable.
 */
object WinePePreFlightScanner {

    private const val MAX_PE_HEADER_SCAN_BYTES = 16 * 1024 * 1024L
    private const val MAX_SECTIONS = 64
    private const val MAX_IMPORTS = 512
    private const val MAX_DLL_NAME_LEN = 256

    private val CORE_WINDOWS_SYSTEM_DLLS: Set<String> = setOf(
        "kernel32.dll", "kernelbase.dll", "ntdll.dll", "user32.dll", "gdi32.dll", "gdiplus.dll",
        "win32u.dll", "advapi32.dll", "sechost.dll", "combase.dll", "shcore.dll",
        "shell32.dll", "shlwapi.dll", "ole32.dll", "oleaut32.dll", "comctl32.dll",
        "comdlg32.dll", "msvcrt.dll", "ucrtbase.dll", "ws2_32.dll", "wsock32.dll",
        "winmm.dll", "version.dll", "crypt32.dll", "cryptbase.dll", "bcrypt.dll",
        "bcryptprimitives.dll", "ncrypt.dll", "secur32.dll", "schannel.dll", "sspicli.dll",
        "rpcrt4.dll", "imm32.dll", "wininet.dll", "winhttp.dll", "urlmon.dll",
        "iphlpapi.dll", "dnsapi.dll", "netapi32.dll", "wkscli.dll", "srvcli.dll", "samcli.dll",
        "userenv.dll", "profapi.dll", "wtsapi32.dll", "psapi.dll", "dbghelp.dll",
        "setupapi.dll", "cfgmgr32.dll", "uxtheme.dll", "dwmapi.dll", "dwrite.dll",
        "d2d1.dll", "dcomp.dll", "dxcore.dll", "dxgi.dll", "d3d9.dll", "d3d10.dll",
        "d3d10core.dll", "d3d11.dll", "d3d12.dll", "opengl32.dll", "glu32.dll",
        "vulkan-1.dll", "winevulkan.dll", "wined3d.dll", "dsound.dll", "mmdevapi.dll",
        "avrt.dll", "oleacc.dll", "uiautomationcore.dll", "usp10.dll", "msimg32.dll",
        "winspool.drv", "spoolss.dll", "mpr.dll", "cabinet.dll", "msi.dll", "imagehlp.dll",
        "powrprof.dll", "pdh.dll", "wevtapi.dll", "propsys.dll", "credui.dll",
        "wintrust.dll", "normaliz.dll", "hid.dll", "dinput8.dll", "xinput1_3.dll",
        "xinput1_4.dll", "xinput9_1_0.dll", "xaudio2_7.dll", "mscoree.dll",
        "mf.dll", "mfplat.dll", "mfreadwrite.dll", "msacm32.dll", "mswsock.dll",
        "nsi.dll", "dhcpcsvc.dll", "winnsi.dll", "shfolder.dll", "rasapi32.dll",
        "tapi32.dll", "rtutils.dll", "kernel.appcore.dll", "rmclient.dll",
        "twinapi.appcore.dll", "windows.storage.dll", "runtimeobject.dll",
        "coremessaging.dll", "textinputframework.dll", "ninput.dll", "advpack.dll",
        "shdocvw.dll", "browseui.dll", "activeds.dll", "adsldpc.dll", "atl.dll",
        "avifil32.dll", "msvfw32.dll", "quartz.dll", "evr.dll", "wmvcore.dll",
        "riched20.dll", "riched32.dll", "msxml3.dll", "msxml4.dll", "msxml6.dll",
        "mshtml.dll", "odbc32.dll", "taskschd.dll", "webio.dll", "winbrand.dll",
        "d3d9on12.dll", "d3d11on12.dll", "d3d10level9.dll", "dxil.dll", "dxcompiler.dll",
        "winedmo.dll", "wineffmpeg.dll", "libarm64ecfex.dll", "libwow64fex.dll", "box64cpu.dll",
        "lsteamclient.dll", "steamclient.dll", "steamclient64.dll", "d3d12core.dll"
    )

    private data class PeSection(
        val name: String,
        val virtualSize: Long,
        val virtualAddress: Long,
        val rawSize: Long,
        val rawOffset: Long
    )

    fun resolveGuestCommandToHostExe(guestCommand: String, prefixDir: File): File? {
        val trimmed = guestCommand.trim()
        if (trimmed.isEmpty()) return null
        val firstToken = if (trimmed.startsWith("\"")) {
            trimmed.substring(1).substringBefore("\"").trim()
        } else {
            val lower = trimmed.lowercase(Locale.ROOT)
            val exeIdx = lower.indexOf(".exe")
            val msiIdx = lower.indexOf(".msi")
            val cutIdx = listOf(exeIdx, msiIdx).filter { it >= 0 }.minOrNull()
            if (cutIdx != null) {
                trimmed.substring(0, cutIdx + 4).trim()
            } else {
                trimmed.substringBefore(' ').trim()
            }
        }
        val clean = firstToken.trim('"', '\'')
        if (clean.isEmpty()) return null

        if (clean.startsWith("/")) {
            val direct = File(clean)
            if (direct.isFile) return direct
        }
        val normalizedSlashes = clean.replace('\\', '/')
        val driveC = File(prefixDir, "drive_c")
        val candidate = when {
            normalizedSlashes.length >= 2 && normalizedSlashes[1] == ':' -> {
                val letter = normalizedSlashes[0].lowercaseChar()
                val rel = normalizedSlashes.substring(2).trimStart('/')
                when (letter) {
                    'c' -> File(driveC, rel)
                    'e' -> File(File(driveC, "SnapVM_Apps"), rel)
                    'z' -> File("/", rel)
                    else -> File(prefixDir, "dosdevices/$letter:/$rel")
                }
            }
            else -> {
                val baseName = normalizedSlashes.substringAfterLast('/')
                listOf(
                    File(driveC, "windows/system32/$baseName"),
                    File(driveC, "windows/$baseName"),
                    File(driveC, "SnapVM_Apps/$baseName")
                ).firstOrNull { it.isFile }
            }
        }
        return candidate?.takeIf { it.isFile }
    }

    /**
     * Parses only DOS `MZ` -> `e_lfanew` -> `PE\0\0` -> Machine (`0x8664` x64 or `0x014C` x86).
     * Returns null on unreadable/malformed binaries without throwing.
     */
    fun inspectPeMachineHeader(file: File): Int? {
        if (!file.isFile || file.length() < 64L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                val headerBuf = ByteArray(64)
                raf.readFully(headerBuf)
                if (headerBuf[0].toInt() != 0x4D || headerBuf[1].toInt() != 0x5A) return@use null
                val eLfanew = readUInt32LE(headerBuf, 0x3C)
                if (eLfanew !in 64L..(fileLen - 24L) || eLfanew >= MAX_PE_HEADER_SCAN_BYTES) return@use null
                raf.seek(eLfanew)
                val peSig = ByteArray(24)
                raf.readFully(peSig)
                if (peSig[0].toInt() != 0x50 || peSig[1].toInt() != 0x45 ||
                    peSig[2].toInt() != 0 || peSig[3].toInt() != 0
                ) {
                    return@use null
                }
                readUInt16LE(peSig, 4)
            }
        }.getOrNull()
    }

    /**
     * Strict fail-open wrapper around [scan]. Never throws or blocks an executable launch.
     */
    fun scanSafely(
        guestCommand: String,
        prefixDir: File,
        wineRootfs: File? = null,
        currentDxWrapper: WineDxWrapperOption? = null,
        onGuardWarn: ((String) -> Unit)? = null
    ): WinePePreFlightResult {
        return runCatching {
            scan(
                guestCommand = guestCommand,
                prefixDir = prefixDir,
                wineRootfs = wineRootfs,
                currentDxWrapper = currentDxWrapper
            )
        }.getOrElse { err ->
            val fallbackName = guestCommand.trim().trim('"', '\'').replace('\\', '/')
                .substringAfterLast('/').substringBefore(' ').ifBlank { "unknown.exe" }
            val reason = err.message ?: err.javaClass.simpleName
            onGuardWarn?.invoke("[WINE-GUARD-WARN] WinePePreFlightScanner skipped: $reason")
            WinePePreFlightResult(
                exeName = fallbackName,
                hostExeFile = null,
                arch = WinePeArch.X64,
                framework = WinePeFramework.WIN32,
                importedDlls = emptyList(),
                missingDlls = emptyList(),
                isValidPe = false
            )
        }
    }

    fun scan(
        guestCommand: String,
        prefixDir: File,
        wineRootfs: File? = null,
        currentDxWrapper: WineDxWrapperOption? = null
    ): WinePePreFlightResult {
        val startNs = System.nanoTime()
        val hostExe = resolveGuestCommandToHostExe(guestCommand, prefixDir)
        val exeName = (hostExe?.name ?: guestCommand.trim()
            .trim('"', '\'')
            .replace('\\', '/')
            .substringAfterLast('/')
            .substringBefore(' '))
            .ifBlank { "unknown.exe" }
        val lowExe = exeName.lowercase(Locale.ROOT)

        var arch = WinePeArch.UNKNOWN
        var isValidPe = false
        val importedDlls = LinkedHashSet<String>()
        val sectionNames = mutableSetOf<String>()

        if (hostExe != null && hostExe.isFile && hostExe.length() >= 64L) {
            runCatching {
                RandomAccessFile(hostExe, "r").use { raf ->
                    val fileLen = raf.length()
                    val headerBuf = ByteArray(4096.coerceAtMost(fileLen.toInt()))
                    raf.readFully(headerBuf, 0, minOf(64, headerBuf.size))
                    if (headerBuf[0].toInt() == 0x4D && headerBuf[1].toInt() == 0x5A) {
                        val eLfanew = readUInt32LE(headerBuf, 0x3C)
                        if (eLfanew in 64L..(fileLen - 24L) && eLfanew < MAX_PE_HEADER_SCAN_BYTES) {
                            raf.seek(eLfanew)
                            val peSig = ByteArray(24)
                            raf.readFully(peSig)
                            if (peSig[0].toInt() == 0x50 && peSig[1].toInt() == 0x45 &&
                                peSig[2].toInt() == 0 && peSig[3].toInt() == 0
                            ) {
                                isValidPe = true
                                val machine = readUInt16LE(peSig, 4)
                                arch = when (machine) {
                                    0x8664 -> WinePeArch.X64
                                    0x014C -> WinePeArch.X86
                                    else -> WinePeArch.UNKNOWN
                                }
                                val numSections = readUInt16LE(peSig, 6).coerceIn(0, MAX_SECTIONS)
                                val sizeOfOptional = readUInt16LE(peSig, 20)
                                val optStart = eLfanew + 24L
                                if (sizeOfOptional >= 2 && optStart + sizeOfOptional <= fileLen) {
                                    val optBuf = ByteArray(sizeOfOptional.coerceAtMost(512))
                                    raf.seek(optStart)
                                    raf.readFully(optBuf)
                                    val optMagic = readUInt16LE(optBuf, 0)
                                    if (arch == WinePeArch.UNKNOWN) {
                                        arch = when (optMagic) {
                                            0x020B -> WinePeArch.X64
                                            0x010B -> WinePeArch.X86
                                            else -> WinePeArch.UNKNOWN
                                        }
                                    }
                                    val dataDirOffset = when (optMagic) {
                                        0x020B -> 112 // PE32+: Import Directory is DataDirectory[1] at offset 112 + 8
                                        0x010B -> 96  // PE32: Import Directory is DataDirectory[1] at offset 96 + 8
                                        else -> -1
                                    }
                                    val importRva = if (dataDirOffset >= 0 && optBuf.size >= dataDirOffset + 16) {
                                        readUInt32LE(optBuf, dataDirOffset + 8)
                                    } else {
                                        0L
                                    }
                                    val importSize = if (dataDirOffset >= 0 && optBuf.size >= dataDirOffset + 16) {
                                        readUInt32LE(optBuf, dataDirOffset + 12)
                                    } else {
                                        0L
                                    }

                                    // Parse Section Table
                                    val secTableStart = optStart + sizeOfOptional
                                    val sections = mutableListOf<PeSection>()
                                    if (numSections > 0 && secTableStart + numSections * 40L <= fileLen) {
                                        val secBuf = ByteArray(numSections * 40)
                                        raf.seek(secTableStart)
                                        raf.readFully(secBuf)
                                        for (i in 0 until numSections) {
                                            val off = i * 40
                                            val rawName = ByteArray(8)
                                            System.arraycopy(secBuf, off, rawName, 0, 8)
                                            val secName = String(rawName, Charsets.US_ASCII).trim('\u0000', ' ')
                                            sectionNames.add(secName.lowercase(Locale.ROOT))
                                            sections.add(
                                                PeSection(
                                                    name = secName,
                                                    virtualSize = readUInt32LE(secBuf, off + 8),
                                                    virtualAddress = readUInt32LE(secBuf, off + 12),
                                                    rawSize = readUInt32LE(secBuf, off + 16),
                                                    rawOffset = readUInt32LE(secBuf, off + 20)
                                                )
                                            )
                                        }
                                    }

                                    // Parse Import Directory Descriptors
                                    if (importRva > 0L && importSize >= 20L && sections.isNotEmpty()) {
                                        val importRaw = rvaToFileOffset(importRva, sections)
                                        if (importRaw != null && importRaw >= 0L && importRaw + 20L <= fileLen) {
                                            val descBuf = ByteArray(20)
                                            for (idx in 0 until MAX_IMPORTS) {
                                                val descPos = importRaw + idx * 20L
                                                if (descPos + 20L > fileLen) break
                                                raf.seek(descPos)
                                                raf.readFully(descBuf)
                                                val origFirstThunk = readUInt32LE(descBuf, 0)
                                                val nameRva = readUInt32LE(descBuf, 12)
                                                val firstThunk = readUInt32LE(descBuf, 16)
                                                if (origFirstThunk == 0L && nameRva == 0L && firstThunk == 0L) break
                                                if (nameRva > 0L) {
                                                    val nameOffset = rvaToFileOffset(nameRva, sections)
                                                    if (nameOffset != null && nameOffset in 0L until fileLen) {
                                                        val dllName = readCString(raf, nameOffset, fileLen)
                                                        if (dllName.isNotBlank() && dllName.endsWith(".dll", ignoreCase = true)) {
                                                            importedDlls.add(dllName)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (arch == WinePeArch.UNKNOWN) {
            arch = if (lowExe.contains("x86") && !lowExe.contains("x86_64")) WinePeArch.X86 else WinePeArch.X64
        }

        val appDir = hostExe?.parentFile?.takeIf { it.isDirectory }
        val siblingNamesLower = appDir?.listFiles()?.map { it.name.lowercase(Locale.ROOT) }?.toSet().orEmpty()
        val importNamesLower = importedDlls.map { it.lowercase(Locale.ROOT) }.toSet()
        val hasFileOrImport = { name: String ->
            val low = name.lowercase(Locale.ROOT)
            low in importNamesLower || low in siblingNamesLower
        }

        val isElectronOrCef = hasFileOrImport("libcef.dll") ||
            hasFileOrImport("chrome_elf.dll") ||
            lowExe in setOf("code.exe", "discord.exe", "obsidian.exe", "spotify.exe", "freetube.exe", "chrome.exe", "supermium.exe", "msedge.exe", "brave.exe")
        val isGecko = hasFileOrImport("xul.dll") ||
            lowExe in setOf("firefox.exe", "waterfox.exe", "librewolf.exe", "palemoon.exe", "k-meleon.exe", "basilisk.exe")
        val isQt = hasFileOrImport("Qt5Core.dll") || hasFileOrImport("Qt6Core.dll") || hasFileOrImport("Qt5Gui.dll")
        val isJava = hasFileOrImport("jvm.dll") ||
            lowExe == "java.exe" ||
            lowExe == "javaw.exe" ||
            (appDir != null && File(appDir, "jre").isDirectory)
        val isUnity = hasFileOrImport("UnityPlayer.dll") ||
            (appDir?.listFiles()?.any { it.isDirectory && it.name.endsWith("_Data", ignoreCase = true) } == true)
        val isDotNet = "mscoree.dll" in importNamesLower
        val isInstaller = lowExe.endsWith(".msi") ||
            ".ndata" in sectionNames ||
            lowExe.contains("setup") ||
            lowExe.contains("install") ||
            lowExe.contains("redist") ||
            lowExe.contains("unins")

        val framework = when {
            isInstaller -> WinePeFramework.INSTALLER
            isElectronOrCef -> WinePeFramework.ELECTRON
            isGecko -> WinePeFramework.GECKO
            isUnity -> WinePeFramework.UNITY
            isQt -> WinePeFramework.QT
            isJava -> WinePeFramework.JAVA
            isDotNet -> WinePeFramework.DOTNET
            else -> WinePeFramework.WIN32
        }

        val missingDlls = findMissingImportedDlls(
            importedDlls = importedDlls,
            appDir = appDir,
            prefixDir = prefixDir,
            wineRootfs = wineRootfs
        )

        val isDotNetMissingMono = isDotNet && !isWineMonoInstalled(prefixDir)
        val recommendDxvkForUnity = framework == WinePeFramework.UNITY &&
            (currentDxWrapper == WineDxWrapperOption.WINED3D_OPENGL || currentDxWrapper == WineDxWrapperOption.WINED3D_VULKAN)

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
        return WinePePreFlightResult(
            exeName = exeName,
            hostExeFile = hostExe,
            arch = arch,
            framework = framework,
            importedDlls = importedDlls.toList(),
            missingDlls = missingDlls,
            isValidPe = isValidPe,
            isDotNetMissingMono = isDotNetMissingMono,
            recommendDxvkForUnity = recommendDxvkForUnity,
            isInstaller = isInstaller,
            scanDurationMs = elapsedMs
        )
    }

    fun isWineMonoInstalled(prefixDir: File): Boolean {
        val monoDirs = listOf(
            File(prefixDir, "drive_c/windows/mono"),
            File(prefixDir, "drive_c/Program Files/Wine Mono"),
            File(prefixDir, "drive_c/Program Files (x86)/Wine Mono")
        )
        if (monoDirs.any { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }) {
            return true
        }
        val sysReg = File(prefixDir, "system.reg")
        if (sysReg.isFile && sysReg.length() > 4096L) {
            val hasMonoReg = runCatching {
                sysReg.bufferedReader().useLines { lines ->
                    lines.any { it.contains("Wine Mono", ignoreCase = true) }
                }
            }.getOrDefault(false)
            if (hasMonoReg) return true
        }
        return false
    }

    private fun findMissingImportedDlls(
        importedDlls: Set<String>,
        appDir: File?,
        prefixDir: File,
        wineRootfs: File?
    ): List<String> {
        if (importedDlls.isEmpty()) return emptyList()
        val winRoot = File(prefixDir, "drive_c/windows")
        val sys32 = File(prefixDir, "drive_c/windows/system32")
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64")
        val wineWin64 = wineRootfs?.let { File(it, "lib/wine/x86_64-windows") }
        val wineWin32 = wineRootfs?.let { File(it, "lib/wine/i386-windows") }
        val winePe64 = wineRootfs?.let { File(it, "lib/wine/x86_64-pe") }
        val winePe32 = wineRootfs?.let { File(it, "lib/wine/i386-pe") }
        val subDirs = ExePreflightAutoDetector.discoverDllBearingSubdirectories(appDir)
        val searchDirs = (subDirs + listOfNotNull(winRoot, sys32, syswow64, wineWin64, wineWin32, winePe64, winePe32))
            .filter { it.isDirectory }
        val availableLower = HashSet<String>()
        searchDirs.forEach { dir ->
            dir.listFiles()?.forEach { f ->
                if (f.isFile) availableLower.add(f.name.lowercase(Locale.ROOT))
            }
        }
        return importedDlls.filter { dll ->
            val low = dll.lowercase(Locale.ROOT)
            if (low in CORE_WINDOWS_SYSTEM_DLLS || low.startsWith("api-ms-win-") || low.startsWith("ext-ms-win-")) {
                false
            } else {
                low !in availableLower
            }
        }
    }

    private fun rvaToFileOffset(rva: Long, sections: List<PeSection>): Long? {
        for (sec in sections) {
            val size = maxOf(sec.virtualSize, sec.rawSize)
            if (rva >= sec.virtualAddress && rva < sec.virtualAddress + size) {
                val delta = rva - sec.virtualAddress
                if (sec.rawSize == 0L || delta >= sec.rawSize) return null
                return sec.rawOffset + delta
            }
        }
        return null
    }

    private fun readCString(raf: RandomAccessFile, offset: Long, fileLen: Long): String {
        if (offset < 0L || offset >= fileLen) return ""
        raf.seek(offset)
        val out = ByteArray(MAX_DLL_NAME_LEN)
        var len = 0
        while (len < MAX_DLL_NAME_LEN && offset + len < fileLen) {
            val b = raf.read()
            if (b <= 0) break
            out[len++] = b.toByte()
        }
        return String(out, 0, len, Charsets.US_ASCII)
    }

    private fun readUInt16LE(buf: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 2 > buf.size) return 0
        return ByteBuffer.wrap(buf, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
    }

    private fun readUInt32LE(buf: ByteArray, offset: Int): Long {
        if (offset < 0 || offset + 4 > buf.size) return 0L
        return ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
    }
}

enum class MissingDllFixKind {
    VCREDIST_2015_2022,
    DIRECTX_LEGACY_RUNTIME,
    WINE_MONO_RUNTIME,
    CUSTOM_DLL_IMPORT
}

data class DetectedMissingDll(
    val dllName: String,
    val neededBy: String?,
    val fixKind: MissingDllFixKind,
    val softwarePackageId: VmSoftwarePackageId?,
    val actionLabel: String,
    val description: String,
    val detectedAtMs: Long = System.currentTimeMillis()
)

data class ImportedCustomDllRecord(
    val dllBaseName: String,
    val fileName: String,
    val arch: WinePeArch,
    val targetSubdir: String,
    val importedAtMs: Long = System.currentTimeMillis()
)

data class CustomDllImportResult(
    val success: Boolean,
    val dllBaseName: String,
    val fileName: String,
    val arch: WinePeArch,
    val targetFile: File?,
    val registryUpdated: Boolean,
    val updatedConfig: WineContainerConfig?,
    val summary: String
)

/**
 * Watches Wine stdout/stderr for `err:module:import_dll Library <dll> ... not found`,
 * ignores harmless plugin probes (such as VLC's `WinSCard.dll` inside `\plugins\`),
 * maps missing runtimes directly to SnapVM's real installers, and provides a 1-tap
 * PE-header-aware custom `.dll` importer (`0x8664 -> system32/`, `0x014C -> syswow64/`)
 * with automatic `"<dll>"="native,builtin"` `user.reg` registration.
 */
object WineMissingDllDetector {

    private const val IMPORTED_DLLS_MANIFEST = ".snapvm_imported_dlls.json"

    private val IMPORT_DLL_REGEX = Regex(
        """err:module:import_dll\s+Library\s+([^\s(]+\.dll)\s*(?:\(which is needed by L"([^"]+)"\))?.*?not found""",
        RegexOption.IGNORE_CASE
    )

    private val VCREDIST_DLLS = setOf(
        "vcruntime140.dll",
        "vcruntime140_1.dll",
        "vcruntime140_threads.dll",
        "vccorlib140.dll",
        "msvcp140.dll",
        "msvcp140_1.dll",
        "msvcp140_2.dll",
        "msvcp140_atomic_wait.dll",
        "msvcp140_codecvt_ids.dll",
        "concrt140.dll",
        "vcomp140.dll",
        "mfc140.dll",
        "mfc140u.dll",
        "mfc140enu.dll",
        "atl140.dll",
        "ucrtbase.dll",
        "api-ms-win-crt-runtime-l1-1-0.dll"
    )

    private val VCREDIST_2013_DLLS = setOf(
        "msvcr120.dll",
        "msvcp120.dll",
        "vcomp120.dll",
        "mfc120u.dll",
        "mfc120.dll",
        "atl120.dll"
    )

    fun parseLine(line: String): DetectedMissingDll? {
        if (line.isBlank()) return null
        val match = IMPORT_DLL_REGEX.find(line) ?: return null
        val dllName = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (dllName.isEmpty()) return null
        val neededBy = match.groupValues.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }

        // Ignore optional plugin misses (e.g., VLC plugins probing WinSCard.dll)
        val lowLine = line.lowercase(Locale.ROOT)
        val lowNeededBy = neededBy?.lowercase(Locale.ROOT).orEmpty()
        if (lowLine.contains("\\plugins\\") || lowNeededBy.contains("\\plugins\\")) {
            return null
        }

        val lowDll = dllName.lowercase(Locale.ROOT)
        return when {
            ExePreflightAutoDetector.isAppPrivateOrWildcardDll(lowDll) -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.CUSTOM_DLL_IMPORT,
                softwarePackageId = null,
                actionLabel = "Import Custom .dll",
                description = "App-private or proxy DLL $dllName is missing from the app directory. Keep extracted app folders intact or import $dllName."
            )
            lowDll in VCREDIST_DLLS || lowDll.startsWith("api-ms-win-crt-") -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.VCREDIST_2015_2022,
                softwarePackageId = VmSoftwarePackageId.VCREDIST_2015_2022_X64,
                actionLabel = "Install Visual C++ 2015–2022",
                description = "App needs $dllName from Visual C++ 2015–2022 Runtime."
            )
            lowDll in VCREDIST_2013_DLLS -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.VCREDIST_2015_2022,
                softwarePackageId = VmSoftwarePackageId.VCREDIST_2013_X64,
                actionLabel = "Install Visual C++ 2013",
                description = "App needs $dllName from Microsoft Visual C++ 2013 Runtime."
            )
            lowDll.startsWith("msvcr100") || lowDll.startsWith("msvcp100") ||
                lowDll.startsWith("msvcr110") || lowDll.startsWith("msvcp110") ||
                lowDll.startsWith("msvcr90") || lowDll.startsWith("msvcp90") ||
                lowDll.startsWith("msvcr80") || lowDll.startsWith("msvcp80") ||
                lowDll.startsWith("mfc100") || lowDll.startsWith("mfc110") ||
                lowDll == "atl100.dll" || lowDll == "vcomp100.dll" || lowDll == "vcomp110.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.VCREDIST_2015_2022,
                softwarePackageId = VmSoftwarePackageId.VCREDIST_AIO_WIN,
                actionLabel = "Install Visual C++ AIO",
                description = "App needs legacy $dllName from Visual C++ 2005–2022 All-in-One."
            )
            lowDll == "d3d8to9.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.D3D8TO9_DLL_WRAPPER,
                actionLabel = "Install d3d8to9 Wrapper",
                description = "App needs $dllName from open-source d3d8to9."
            )
            lowDll == "d3d8.dll" || lowDll == "d3d9.dll" || lowDll == "d3d10core.dll" ||
                lowDll == "d3d11.dll" || lowDll == "dxgi.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.DXVK_OFFICIAL_DLL_PACK,
                actionLabel = "Install DXVK DLL Pack",
                description = "App needs Direct3D/DXGI library $dllName (DXVK / WineD3D)."
            )
            lowDll == "d3d12.dll" || lowDll == "d3d12core.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.VKD3D_PROTON_DLL_PACK,
                actionLabel = "Install VKD3D-Proton",
                description = "App needs Direct3D 12 library $dllName from VKD3D-Proton."
            )
            lowDll == "ddraw.dll" || lowDll == "d3dimm.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.CNC_DDRAW_WIN_ZIP,
                actionLabel = "Install CNC-DDraw",
                description = "App needs classic DirectDraw library $dllName."
            )
            lowDll.startsWith("d3dcompiler_") ||
                lowDll.startsWith("d3dx9_") ||
                lowDll.startsWith("d3dx10_") ||
                lowDll.startsWith("d3dx11_") ||
                lowDll.startsWith("d3dcsx_") ||
                lowDll.startsWith("xinput1_") ||
                lowDll.startsWith("xaudio2_") ||
                lowDll.startsWith("x3daudio1_") ||
                lowDll.startsWith("xactengine") ||
                lowDll.startsWith("xapofx") -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME,
                actionLabel = "Install DirectX June 2010",
                description = "App needs $dllName from Microsoft DirectX End-User Runtime (June 2010)."
            )
            lowDll == "openal32.dll" || lowDll == "soft_oal.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.OPENAL_SOFT_DLL_PACK,
                actionLabel = "Install OpenAL Soft",
                description = "App needs $dllName for 3D spatial game audio."
            )
            lowDll == "nvapi.dll" || lowDll == "nvapi64.dll" || lowDll == "nvofapi64.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.DXVK_NVAPI_DLL_PACK,
                actionLabel = "Install DXVK-NVAPI",
                description = "App needs $dllName from DXVK-NVAPI."
            )
            lowDll == "coreclr.dll" || lowDll == "hostfxr.dll" || lowDll == "hostpolicy.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.WINE_MONO_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.DOTNET_DESKTOP_8_WIN_X64,
                actionLabel = "Install .NET 8 Desktop",
                description = "Modern .NET app needs $dllName from Microsoft .NET 8 Desktop Runtime."
            )
            lowDll == "mscoree.dll" || lowDll == "clr.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.WINE_MONO_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.WINE_MONO_RUNTIME,
                actionLabel = "Install Wine Mono",
                description = ".NET app requires Wine Mono runtime ($dllName)."
            )
            else -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.CUSTOM_DLL_IMPORT,
                softwarePackageId = null,
                actionLabel = "Import Custom .dll",
                description = "Missing library $dllName. Pick a local .dll file to copy into system32/syswow64 and register native,builtin."
            )
        }
    }

    fun buildDetectedMissingDll(dllName: String, neededBy: String? = null): DetectedMissingDll {
        val dummyLine = "err:module:import_dll Library $dllName (which is needed by L\"${neededBy ?: "app.exe"}\") not found"
        return parseLine(dummyLine) ?: DetectedMissingDll(
            dllName = dllName,
            neededBy = neededBy,
            fixKind = MissingDllFixKind.CUSTOM_DLL_IMPORT,
            softwarePackageId = null,
            actionLabel = "Import Custom .dll",
            description = "Missing library $dllName."
        )
    }

    fun inspectPeArchitecture(dllFile: File): WinePeArch {
        val machine = WinePePreFlightScanner.inspectPeMachineHeader(dllFile)
        return when (machine) {
            0x8664 -> WinePeArch.X64
            0x014C -> WinePeArch.X86
            else -> WinePeArch.UNKNOWN
        }
    }

    fun isPe64Dll(dllFile: File): Boolean = inspectPeArchitecture(dllFile) != WinePeArch.X86

    fun targetSystemFolderName(dllFile: File): String =
        if (isPe64Dll(dllFile)) "drive_c/windows/system32" else "drive_c/windows/syswow64"

    fun importCustomDll(
        prefixDir: File,
        config: WineContainerConfig,
        filesDir: File?,
        sourceFile: File,
        displayName: String = sourceFile.name
    ): CustomDllImportResult {
        if (!sourceFile.isFile || sourceFile.length() == 0L) {
            return CustomDllImportResult(
                success = false,
                dllBaseName = "",
                fileName = displayName,
                arch = WinePeArch.UNKNOWN,
                targetFile = null,
                registryUpdated = false,
                updatedConfig = null,
                summary = "Selected .dll file is empty or unreadable."
            )
        }
        val sanitizedFileName = displayName.trim().substringAfterLast('/').substringAfterLast('\\')
            .let { if (it.endsWith(".dll", ignoreCase = true) || it.endsWith(".drv", ignoreCase = true)) it else "$it.dll" }
        val dllBaseName = WineDllCatalog.normalizeOverrideKey(sanitizedFileName)
            .ifBlank { sanitizedFileName.substringBeforeLast('.').lowercase(Locale.ROOT) }
        val arch = inspectPeArchitecture(sourceFile)
        val subdir = if (arch == WinePeArch.X86) "drive_c/windows/syswow64" else "drive_c/windows/system32"
        val destDir = File(prefixDir, subdir).apply { mkdirs() }
        val destFile = File(destDir, sanitizedFileName)
        val copied = runCatching {
            sourceFile.copyTo(destFile, overwrite = true)
            true
        }.getOrDefault(false)
        if (!copied) {
            return CustomDllImportResult(
                success = false,
                dllBaseName = dllBaseName,
                fileName = sanitizedFileName,
                arch = arch,
                targetFile = null,
                registryUpdated = false,
                updatedConfig = null,
                summary = "Failed to copy $sanitizedFileName into $subdir"
            )
        }

        val updatedOverrides = LinkedHashMap(config.customDllOverrides)
        updatedOverrides[dllBaseName] = "native,builtin"
        val updatedConfig = config.copy(customDllOverrides = updatedOverrides)
        if (filesDir != null) {
            runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
        }

        val regUpdated = writeSingleDllOverrideToUserRegIfReady(prefixDir, dllBaseName, "native,builtin")
        saveImportedRecord(
            prefixDir = prefixDir,
            record = ImportedCustomDllRecord(
                dllBaseName = dllBaseName,
                fileName = sanitizedFileName,
                arch = arch,
                targetSubdir = subdir
            )
        )

        val archLabel = when (arch) {
            WinePeArch.X64 -> "64-bit (0x8664) → system32"
            WinePeArch.X86 -> "32-bit (0x014C) → syswow64"
            WinePeArch.UNKNOWN -> "Fallback → system32"
        }
        val regLabel = if (regUpdated) "HKCU\\Software\\Wine\\DllOverrides = native,builtin" else "queued in container config until prefix boots"
        return CustomDllImportResult(
            success = true,
            dllBaseName = dllBaseName,
            fileName = sanitizedFileName,
            arch = arch,
            targetFile = destFile,
            registryUpdated = regUpdated,
            updatedConfig = updatedConfig,
            summary = "Imported $sanitizedFileName ($archLabel) & set \"$dllBaseName\"=\"native,builtin\" ($regLabel)"
        )
    }

    fun listImportedCustomDlls(prefixDir: File): List<ImportedCustomDllRecord> {
        val manifest = File(prefixDir, IMPORTED_DLLS_MANIFEST)
        if (!manifest.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(manifest.readText(StandardCharsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val base = o.optString("dllBaseName", "").trim()
                    val fn = o.optString("fileName", "").trim()
                    val subdir = o.optString("targetSubdir", "drive_c/windows/system32")
                    val archStr = o.optString("arch", "X64")
                    val arch = runCatching { WinePeArch.valueOf(archStr) }.getOrDefault(WinePeArch.UNKNOWN)
                    if (base.isNotEmpty() && fn.isNotEmpty()) {
                        add(
                            ImportedCustomDllRecord(
                                dllBaseName = base,
                                fileName = fn,
                                arch = arch,
                                targetSubdir = subdir,
                                importedAtMs = o.optLong("importedAtMs", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun removeCustomDllImport(
        prefixDir: File,
        config: WineContainerConfig,
        filesDir: File?,
        dllBaseName: String
    ): WineContainerConfig {
        val normKey = WineDllCatalog.normalizeOverrideKey(dllBaseName).ifBlank { dllBaseName.lowercase(Locale.ROOT) }
        val records = listImportedCustomDlls(prefixDir)
        records.filter { it.dllBaseName.equals(normKey, ignoreCase = true) }.forEach { rec ->
            runCatching { File(File(prefixDir, rec.targetSubdir), rec.fileName).takeIf { it.isFile }?.delete() }
        }
        val remainingRecords = records.filterNot { it.dllBaseName.equals(normKey, ignoreCase = true) }
        writeImportedRecords(prefixDir, remainingRecords)

        removeSingleDllOverrideFromUserRegIfReady(prefixDir, normKey)
        val updatedOverrides = LinkedHashMap(config.customDllOverrides)
        updatedOverrides.remove(normKey)
        updatedOverrides.remove(dllBaseName)
        val updatedConfig = config.copy(customDllOverrides = updatedOverrides)
        if (filesDir != null) {
            runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
        }
        return updatedConfig
    }

    private fun saveImportedRecord(prefixDir: File, record: ImportedCustomDllRecord) {
        val updated = listImportedCustomDlls(prefixDir)
            .filterNot { it.dllBaseName.equals(record.dllBaseName, ignoreCase = true) && it.targetSubdir == record.targetSubdir }
            .toMutableList()
        updated.add(0, record)
        writeImportedRecords(prefixDir, updated)
    }

    private fun writeImportedRecords(prefixDir: File, records: List<ImportedCustomDllRecord>) {
        runCatching {
            prefixDir.mkdirs()
            val arr = JSONArray()
            records.forEach { rec ->
                arr.put(JSONObject().apply {
                    put("dllBaseName", rec.dllBaseName)
                    put("fileName", rec.fileName)
                    put("arch", rec.arch.name)
                    put("targetSubdir", rec.targetSubdir)
                    put("importedAtMs", rec.importedAtMs)
                })
            }
            File(prefixDir, IMPORTED_DLLS_MANIFEST).writeText(arr.toString(2), StandardCharsets.UTF_8)
        }
    }

    private fun writeSingleDllOverrideToUserRegIfReady(
        prefixDir: File,
        dllBaseName: String,
        overrideValue: String
    ): Boolean {
        if (!WineContainerConfigStore.hasValid64BitSystemReg(
                prefixDir,
                minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
            )
        ) {
            return false
        }
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return false
        return runCatching {
            val sectionHeader = "Software\\\\Wine\\\\DllOverrides"
            val lines = userReg.readLines(StandardCharsets.UTF_8).toMutableList()
            var secStartIdx = -1
            var secEndIdx = lines.size
            for (i in lines.indices) {
                val trimmed = lines[i].trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val name = trimmed.substringAfter("[").substringBefore("]").trim()
                    if (secStartIdx < 0 && name.equals(sectionHeader, ignoreCase = true)) {
                        secStartIdx = i
                    } else if (secStartIdx >= 0) {
                        secEndIdx = i
                        break
                    }
                }
            }
            val keyPrefix = "\"$dllBaseName\"="
            val entryLine = "\"$dllBaseName\"=\"$overrideValue\""
            if (secStartIdx < 0) {
                val epochSec = System.currentTimeMillis() / 1000L
                val appendBlock = "\n[$sectionHeader] $epochSec\n$entryLine\n"
                userReg.appendText(appendBlock, StandardCharsets.UTF_8)
            } else {
                var replaced = false
                for (i in (secStartIdx + 1) until secEndIdx) {
                    if (lines[i].trim().startsWith(keyPrefix, ignoreCase = true)) {
                        lines[i] = entryLine
                        replaced = true
                        break
                    }
                }
                if (!replaced) {
                    lines.add(secStartIdx + 1, entryLine)
                }
                userReg.writeText(lines.joinToString("\n") + "\n", StandardCharsets.UTF_8)
            }
            true
        }.getOrDefault(false)
    }

    private fun removeSingleDllOverrideFromUserRegIfReady(prefixDir: File, dllBaseName: String) {
        if (!WineContainerConfigStore.hasValid64BitSystemReg(
                prefixDir,
                minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
            )
        ) return
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return
        runCatching {
            val sectionHeader = "Software\\\\Wine\\\\DllOverrides"
            val keyPrefix = "\"$dllBaseName\"="
            val lines = userReg.readLines(StandardCharsets.UTF_8)
            var inDllSec = false
            val filtered = lines.filterNot { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    inDllSec = trimmed.substringAfter("[").substringBefore("]").trim()
                        .equals(sectionHeader, ignoreCase = true)
                    false
                } else {
                    inDllSec && trimmed.startsWith(keyPrefix, ignoreCase = true)
                }
            }
            userReg.writeText(filtered.joinToString("\n") + "\n", StandardCharsets.UTF_8)
        }
    }
}
