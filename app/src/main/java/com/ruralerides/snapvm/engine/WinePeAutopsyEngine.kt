package com.ruralerides.snapvm.engine

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Pure-Kotlin PE32 / PE32+ Header & Import Directory Table (IAT/ILT) Parser,
 * Game/App Engine Fingerprinter, Auto-Tuner, and Zero-Guesswork Crash Autopsy Engine.
 *
 * Clean-room implementation based strictly on the public Microsoft PE/COFF specification
 * and WineHQ NTSTATUS documentation.
 */
object WinePeAutopsyEngine {

    const val IMAGE_FILE_MACHINE_I386 = 0x014C
    const val IMAGE_FILE_MACHINE_AMD64 = 0x8664
    const val IMAGE_FILE_MACHINE_ARM64 = 0xAA64
    const val IMAGE_FILE_MACHINE_ARM64EC = 0xA641
    const val IMAGE_FILE_LARGE_ADDRESS_AWARE = 0x0020
    const val PE32_OPTIONAL_MAGIC = 0x010B
    const val PE32PLUS_OPTIONAL_MAGIC = 0x020B

    enum class PeArchitecture(val label: String, val is64Bit: Boolean) {
        X86("x86 (32-bit)", false),
        X64("x86_64 (64-bit)", true),
        ARM64EC("ARM64EC (Hybrid)", true),
        ARM64("ARM64 (Native Windows ARM)", true),
        UNKNOWN("Unknown", false)
    }

    enum class DetectedEngine(val label: String) {
        UNITY("Unity Engine"),
        UNREAL("Unreal Engine"),
        SOURCE("Valve Source Engine"),
        STEAM("Steamworks / Steam Client"),
        ELECTRON_CEF("Electron / Chromium CEF"),
        GECKO("Mozilla Gecko / Firefox"),
        DOTNET(".NET / Mono Runtime"),
        WIX_BURN("WiX Burn Installer"),
        NSIS("NSIS Installer"),
        INNO_SETUP("Inno Setup Installer"),
        MSI("Windows Installer (MSI)"),
        GENERIC_WIN32("Standard Win32/Win64 App")
    }

    data class PeSection(
        val name: String,
        val virtualSize: Long,
        val virtualAddress: Long,
        val rawSize: Long,
        val rawPointer: Long
    )

    data class PeInspectionReport(
        val fileName: String,
        val isValidPe: Boolean,
        val machine: Int,
        val architecture: PeArchitecture,
        val isLargeAddressAware: Boolean,
        val importedDlls: List<String>,
        val detectedEngine: DetectedEngine,
        val recommendedEnv: Map<String, String>,
        val recommendedArgs: List<String>,
        val recommendedDllOverrides: String?
    )

    data class CrashAutopsyReport(
        val exitCode: Int,
        val ntStatusHex: String?,
        val headline: String,
        val rootCause: String,
        val missingDlls: List<String>,
        val archMismatch: Boolean,
        val oneTapRepairAction: String,
        val recommendedRuntimePack: String?
    )

    private val CORE_WINDOWS_SYSTEM_DLLS: Set<String> = setOf(
        "kernel32.dll", "kernelbase.dll", "ntdll.dll", "user32.dll", "gdi32.dll",
        "advapi32.dll", "shell32.dll", "ole32.dll", "oleaut32.dll", "comctl32.dll",
        "comdlg32.dll", "shlwapi.dll", "msvcrt.dll", "ucrtbase.dll", "ws2_32.dll",
        "wsock32.dll", "winmm.dll", "version.dll", "imm32.dll", "rpcrt4.dll",
        "crypt32.dll", "bcrypt.dll", "secur32.dll", "netapi32.dll", "iphlpapi.dll",
        "wininet.dll", "winhttp.dll", "psapi.dll", "setupapi.dll", "uxtheme.dll",
        "dwmapi.dll", "dxgi.dll", "d3d9.dll", "d3d10.dll", "d3d10_1.dll", "d3d11.dll",
        "d3d12.dll", "opengl32.dll", "dsound.dll", "xinput1_3.dll", "xinput1_4.dll",
        "xinput9_1_0.dll", "dbghelp.dll", "powrprof.dll", "wtsapi32.dll", "userenv.dll",
        "propsys.dll", "urlmon.dll", "msi.dll", "mpr.dll", "spoolss.dll", "winspool.drv"
    )

    /**
     * Parses a real PE32/PE32+ file on disk: reads DOS/COFF/Optional headers, Section Table,
     * walks the Import Directory Table (DataDirectory[1]) to extract every imported DLL name,
     * fingerprints the engine/installer framework, and computes tailored auto-tuning overrides.
     */
    fun inspectExecutable(file: File): PeInspectionReport {
        val fileName = file.name
        if (fileName.endsWith(".msi", ignoreCase = true) || fileName.endsWith(".msp", ignoreCase = true)) {
            return PeInspectionReport(
                fileName = fileName,
                isValidPe = false,
                machine = 0,
                architecture = PeArchitecture.UNKNOWN,
                isLargeAddressAware = false,
                importedDlls = emptyList(),
                detectedEngine = DetectedEngine.MSI,
                recommendedEnv = mapOf("BOX64_DYNAREC_BIGBLOCK" to "0", "BOX64_DYNAREC_STRONGMEM" to "2"),
                recommendedArgs = emptyList(),
                recommendedDllOverrides = null
            )
        }
        if (!file.isFile || file.length() < 64L) {
            return invalidReport(fileName)
        }

        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                if (raf.read() != 'M'.code || raf.read() != 'Z'.code) return@use invalidReport(fileName)

                raf.seek(0x3CL)
                val peOffset = readU32LE(raf)
                if (peOffset < 64L || peOffset + 24L > fileLen) return@use invalidReport(fileName)

                raf.seek(peOffset)
                val sig = readU32LE(raf)
                if (sig != 0x00004550L) return@use invalidReport(fileName) // "PE\0\0"

                val machine = readU16LE(raf)
                val numberOfSections = readU16LE(raf)
                raf.skipBytes(12) // TimeDateStamp, PointerToSymbolTable, NumberOfSymbols
                val sizeOfOptionalHeader = readU16LE(raf)
                val characteristics = readU16LE(raf)
                val isLaa = (characteristics and IMAGE_FILE_LARGE_ADDRESS_AWARE) != 0

                val optionalHeaderOffset = peOffset + 24L
                var importTableRva = 0L
                var importTableSize = 0L
                var isPePlus = false

                if (sizeOfOptionalHeader >= 96 && optionalHeaderOffset + sizeOfOptionalHeader <= fileLen) {
                    raf.seek(optionalHeaderOffset)
                    val optMagic = readU16LE(raf)
                    isPePlus = (optMagic == PE32PLUS_OPTIONAL_MAGIC)
                    val dataDirOffset = if (isPePlus) optionalHeaderOffset + 112L else optionalHeaderOffset + 96L
                    // DataDirectory[1] is Import Table (8 bytes after Export Table)
                    val importDirEntryOffset = dataDirOffset + 8L
                    if (importDirEntryOffset + 8L <= optionalHeaderOffset + sizeOfOptionalHeader &&
                        importDirEntryOffset + 8L <= fileLen
                    ) {
                        raf.seek(importDirEntryOffset)
                        importTableRva = readU32LE(raf)
                        importTableSize = readU32LE(raf)
                    }
                }

                // Read Section Headers (40 bytes each)
                val sectionTableOffset = optionalHeaderOffset + sizeOfOptionalHeader
                val sections = mutableListOf<PeSection>()
                val cappedSections = numberOfSections.coerceIn(0, 96)
                for (i in 0 until cappedSections) {
                    val secOff = sectionTableOffset + i * 40L
                    if (secOff + 40L > fileLen) break
                    raf.seek(secOff)
                    val nameBytes = ByteArray(8)
                    raf.readFully(nameBytes)
                    val secName = String(nameBytes, Charsets.US_ASCII).trimEnd('\u0000')
                    val virtualSize = readU32LE(raf)
                    val virtualAddress = readU32LE(raf)
                    val rawSize = readU32LE(raf)
                    val rawPointer = readU32LE(raf)
                    sections.add(PeSection(secName, virtualSize, virtualAddress, rawSize, rawPointer))
                }

                // Walk IMAGE_IMPORT_DESCRIPTOR array (20 bytes per descriptor)
                val imports = linkedSetOf<String>()
                if (importTableRva > 0L) {
                    val importFileOffset = rvaToFileOffset(importTableRva, sections)
                    if (importFileOffset != null && importFileOffset + 20L <= fileLen) {
                        val maxDescriptors = if (importTableSize >= 20L) {
                            (importTableSize / 20L).toInt().coerceIn(1, 512)
                        } else {
                            256
                        }
                        for (idx in 0 until maxDescriptors) {
                            val descOff = importFileOffset + idx * 20L
                            if (descOff + 20L > fileLen) break
                            raf.seek(descOff)
                            val origFirstThunk = readU32LE(raf)
                            val timeDateStamp = readU32LE(raf)
                            val forwarderChain = readU32LE(raf)
                            val nameRva = readU32LE(raf)
                            val firstThunk = readU32LE(raf)
                            if (origFirstThunk == 0L && timeDateStamp == 0L && forwarderChain == 0L &&
                                nameRva == 0L && firstThunk == 0L
                            ) {
                                break
                            }
                            if (nameRva > 0L) {
                                val nameFileOff = rvaToFileOffset(nameRva, sections)
                                if (nameFileOff != null && nameFileOff < fileLen) {
                                    val dllName = readNullTerminatedAscii(raf, nameFileOff, 128)
                                    if (dllName.isNotBlank() && dllName.contains('.')) {
                                        imports.add(dllName)
                                    }
                                }
                            }
                        }
                    }
                }

                // Inspect trailing/header ASCII markers for installer/engine signatures when imports alone aren't enough
                val headerSample = readAsciiSignatureSample(raf, fileLen)
                val siblingFiles = file.parentFile?.list()?.map { it.lowercase(Locale.ROOT) }?.toSet().orEmpty()
                val arch = when (machine) {
                    IMAGE_FILE_MACHINE_I386 -> PeArchitecture.X86
                    IMAGE_FILE_MACHINE_AMD64 -> PeArchitecture.X64
                    IMAGE_FILE_MACHINE_ARM64EC -> PeArchitecture.ARM64EC
                    IMAGE_FILE_MACHINE_ARM64 -> PeArchitecture.ARM64
                    else -> if (isPePlus) PeArchitecture.X64 else PeArchitecture.UNKNOWN
                }
                val engine = fingerprintEngine(fileName, imports.toList(), siblingFiles, headerSample)
                val (env, args, overrides) = buildAutoTuning(engine, arch, isLaa)

                PeInspectionReport(
                    fileName = fileName,
                    isValidPe = true,
                    machine = machine,
                    architecture = arch,
                    isLargeAddressAware = isLaa,
                    importedDlls = imports.toList(),
                    detectedEngine = engine,
                    recommendedEnv = env,
                    recommendedArgs = args,
                    recommendedDllOverrides = overrides
                )
            }
        }.getOrElse { invalidReport(fileName) }
    }

    /**
     * Zero-Guesswork Crash Autopsy: inspects exit code + stderr log lines + real PE imports
     * cross-checked against `system32`, `syswow64`, and the app directory to pinpoint exact
     * missing DLLs or architecture mismatches and emit a one-tap repair recommendation.
     */
    fun analyzeCrash(
        exitCode: Int,
        exeFile: File?,
        prefixDir: File?,
        stderrLines: List<String> = emptyList()
    ): CrashAutopsyReport {
        val inspection = exeFile?.takeIf { it.isFile }?.let { inspectExecutable(it) }
        val appDir = exeFile?.parentFile
        val missingDlls = linkedSetOf<String>()

        // 1. Cross-check parsed PE Import Directory Table against prefix system32/syswow64 and appDir
        if (inspection != null && inspection.isValidPe && prefixDir != null) {
            val sys32 = File(prefixDir, "drive_c/windows/system32")
            val syswow = File(prefixDir, "drive_c/windows/syswow64")
            val checkDirs = if (inspection.architecture == PeArchitecture.X86) {
                listOfNotNull(appDir, syswow, sys32)
            } else {
                listOfNotNull(appDir, sys32, syswow)
            }
            for (dll in inspection.importedDlls) {
                val low = dll.lowercase(Locale.ROOT)
                if (low.startsWith("api-ms-win-") || low.startsWith("ext-ms-win-")) continue
                val existsInPrefix = checkDirs.any { dir ->
                    dir.isDirectory && (
                        File(dir, dll).isFile ||
                            File(dir, low).isFile
                        )
                }
                if (!existsInPrefix && low !in CORE_WINDOWS_SYSTEM_DLLS) {
                    missingDlls.add(dll)
                }
            }
        }

        // 2. Also scrape Wine loader error lines for dynamically LoadLibrary()-failed DLLs
        val dllRegex = Regex("""(?:import_dll|Library|Failed to load|module)\s+['"]?([A-Za-z0-9._-]+\.dll)['"]?""", RegexOption.IGNORE_CASE)
        stderrLines.forEach { line ->
            dllRegex.findAll(line).forEach { m ->
                val dll = m.groupValues[1]
                if (dll.isNotBlank()) missingDlls.add(dll)
            }
        }

        val normalizedUnsigned = exitCode.toLong() and 0xFFFFFFFFL
        val combinedErr = stderrLines.joinToString("\n").lowercase(Locale.ROOT)
        val archMismatch = normalizedUnsigned == 0xC000007BL ||
            combinedErr.contains("c000007b") ||
            combinedErr.contains("bad exe format") ||
            inspection?.architecture == PeArchitecture.ARM64

        val missingList = missingDlls.toList()
        val pack = inferRuntimePackForDlls(missingList, inspection?.detectedEngine)

        return when {
            archMismatch -> CrashAutopsyReport(
                exitCode = exitCode,
                ntStatusHex = "0xC000007B",
                headline = "Architecture Mismatch (STATUS_INVALID_IMAGE_FORMAT)",
                rootCause = if (inspection?.architecture == PeArchitecture.ARM64) {
                    "${inspection.fileName} is a Windows ARM64 binary; install the x86/x64 Windows version or use Proton ARM64EC."
                } else {
                    "A 32-bit/64-bit DLL mismatch occurred (0xC000007B) while loading ${exeFile?.name ?: "executable"}."
                },
                missingDlls = missingList,
                archMismatch = true,
                oneTapRepairAction = if (inspection?.architecture == PeArchitecture.ARM64) {
                    "Switch container to Proton ARM64EC or use x64 installer"
                } else {
                    "Repair 32-bit/64-bit VC++ & DirectX runtime DLLs"
                },
                recommendedRuntimePack = pack ?: "vcredist_all"
            )
            normalizedUnsigned == 0xC0000135L || combinedErr.contains("c0000135") || missingList.isNotEmpty() -> {
                val topMissing = missingList.take(4).joinToString(", ").ifBlank { "unresolved runtime DLL" }
                CrashAutopsyReport(
                    exitCode = exitCode,
                    ntStatusHex = "0xC0000135",
                    headline = "Missing Runtime DLL ($topMissing)",
                    rootCause = "PE Import Autopsy found missing dependencies: $topMissing",
                    missingDlls = missingList,
                    archMismatch = false,
                    oneTapRepairAction = when (pack) {
                        "vcredist_2015_2022" -> "Install Visual C++ 2015–2022 Redistributable (x86+x64)"
                        "wine_mono" -> "Install Wine Mono (.NET Runtime)"
                        "dx_runtime" -> "Install DirectX June 2010 / D3DX & XAudio2"
                        else -> "Install missing DLLs ($topMissing)"
                    },
                    recommendedRuntimePack = pack
                )
            }
            exitCode == 137 || combinedErr.contains("killed") || combinedErr.contains("out of memory") -> CrashAutopsyReport(
                exitCode = exitCode,
                ntStatusHex = "SIGKILL (137)",
                headline = "Process Terminated by Android LMKD (Exit 137 / OOM)",
                rootCause = "Child process exceeded Android memory ceiling or spawned too many Chromium/Gecko content processes.",
                missingDlls = emptyList(),
                archMismatch = false,
                oneTapRepairAction = "Enable Single-Process Safe Mode & trim background caches",
                recommendedRuntimePack = null
            )
            exitCode == 1603 || combinedErr.contains("1603") -> CrashAutopsyReport(
                exitCode = exitCode,
                ntStatusHex = "ERROR_INSTALL_FAILURE (1603)",
                headline = "Windows Installer MSI Fatal Error (1603)",
                rootCause = "MSI installer failed due to temp folder permissions, pending reboot flag, or custom-action elevation.",
                missingDlls = emptyList(),
                archMismatch = false,
                oneTapRepairAction = "Clear PendingFileRenameOperations, ensure C:\\windows\\Installer & retry with RunAsInvoker",
                recommendedRuntimePack = null
            )
            exitCode == 84 -> CrashAutopsyReport(
                exitCode = exitCode,
                ntStatusHex = "ERROR_OUT_OF_STRUCTURES (84)",
                headline = "Installer / WinSxS Activation Context Error (Exit 84)",
                rootCause = "Box64 aggressive dynarec or missing WinSxS comctl32 manifest interrupted setup bootstrap.",
                missingDlls = emptyList(),
                archMismatch = false,
                oneTapRepairAction = "Re-seed WinSxS manifests & retry in Box64 Safe Mode (BIGBLOCK=0, STRONGMEM=2)",
                recommendedRuntimePack = null
            )
            normalizedUnsigned == 0xC0000005L || exitCode == 139 || combinedErr.contains("c0000005") -> CrashAutopsyReport(
                exitCode = exitCode,
                ntStatusHex = "0xC0000005",
                headline = "Memory Access Violation (STATUS_ACCESS_VIOLATION)",
                rootCause = "JIT memory ordering or GPU shader driver fault triggered a page fault.",
                missingDlls = emptyList(),
                archMismatch = false,
                oneTapRepairAction = "Relaunch in Safe Mode (BOX64_DYNAREC_STRONGMEM=2, BIGBLOCK=0, WineD3D)",
                recommendedRuntimePack = null
            )
            else -> CrashAutopsyReport(
                exitCode = exitCode,
                ntStatusHex = if (exitCode != 0) "0x${normalizedUnsigned.toString(16).uppercase(Locale.ROOT)}" else null,
                headline = "Process Exited Unexpectedly (Code $exitCode)",
                rootCause = stderrLines.lastOrNull { it.isNotBlank() }?.take(180) ?: "Exited with non-zero status $exitCode",
                missingDlls = missingList,
                archMismatch = false,
                oneTapRepairAction = "Retry in Box64 Safe Mode or inspect Advanced Logs",
                recommendedRuntimePack = pack
            )
        }
    }

    private fun fingerprintEngine(
        fileName: String,
        imports: List<String>,
        siblingFiles: Set<String>,
        headerSample: String
    ): DetectedEngine {
        val lowName = fileName.lowercase(Locale.ROOT)
        val lowImports = imports.map { it.lowercase(Locale.ROOT) }.toSet()
        val lowSample = headerSample.lowercase(Locale.ROOT)
        return when {
            "unityplayer.dll" in lowImports || "unityplayer.dll" in siblingFiles || lowSample.contains("unityplayer") ->
                DetectedEngine.UNITY
            lowSample.contains("unrealengine") || lowSample.contains("ue4game") || "physx3_x64.dll" in lowImports || "physx3_x86.dll" in lowImports ->
                DetectedEngine.UNREAL
            "tier0.dll" in lowImports || "vstdlib.dll" in lowImports || "shaderapidx9.dll" in siblingFiles ->
                DetectedEngine.SOURCE
            lowName.startsWith("steam") || "steam_api.dll" in lowImports || "steam_api64.dll" in lowImports || "steamclient.dll" in siblingFiles ->
                DetectedEngine.STEAM
            "libcef.dll" in lowImports || "chrome_elf.dll" in lowImports || "libcef.dll" in siblingFiles || lowSample.contains("electron") ->
                DetectedEngine.ELECTRON_CEF
            "xul.dll" in lowImports || "mozglue.dll" in lowImports || "xul.dll" in siblingFiles || lowName.contains("firefox") ->
                DetectedEngine.GECKO
            "mscoree.dll" in lowImports || "hostfxr.dll" in lowImports || "coreclr.dll" in lowImports ->
                DetectedEngine.DOTNET
            lowSample.contains("wixburn") || lowSample.contains(".wixburn") ->
                DetectedEngine.WIX_BURN
            lowSample.contains("nullsoft") || lowSample.contains("nsis") ->
                DetectedEngine.NSIS
            lowSample.contains("inno setup") ->
                DetectedEngine.INNO_SETUP
            else -> DetectedEngine.GENERIC_WIN32
        }
    }

    private fun buildAutoTuning(
        engine: DetectedEngine,
        arch: PeArchitecture,
        isLaa: Boolean
    ): Triple<Map<String, String>, List<String>, String?> {
        val env = linkedMapOf<String, String>()
        val args = mutableListOf<String>()
        var overrides: String? = null
        if (isLaa && arch == PeArchitecture.X86) {
            env["WINE_LARGE_ADDRESS_AWARE"] = "1"
        }
        when (engine) {
            DetectedEngine.UNITY -> {
                env["BOX64_DYNAREC_STRONGMEM"] = "1"
                env["BOX64_DYNAREC_BIGBLOCK"] = "1"
                env["WINE_LARGE_ADDRESS_AWARE"] = "1"
            }
            DetectedEngine.UNREAL -> {
                env["BOX64_DYNAREC_STRONGMEM"] = "1"
                env["DXVK_ASYNC"] = "1"
            }
            DetectedEngine.ELECTRON_CEF -> {
                env["BOX64_DYNAREC_BIGBLOCK"] = "0"
                env["BOX64_DYNAREC_STRONGMEM"] = "2"
                args += listOf("--no-sandbox", "--disable-gpu-sandbox", "--in-process-gpu")
            }
            DetectedEngine.GECKO -> {
                env["MOZ_FORCE_DISABLE_E10S"] = "1"
                env["MOZ_DISABLE_CONTENT_SANDBOX"] = "1"
                env["MOZ_DISABLE_GPU_SANDBOX"] = "1"
                env["MOZ_DISABLE_GPU_PROCESS"] = "1"
                env["MOZ_DISABLE_RDD_SANDBOX"] = "1"
                env["MOZ_DISABLE_UTILITY_SANDBOX"] = "1"
                env["BOX64_DYNAREC_BIGBLOCK"] = "0"
                env["BOX64_DYNAREC_STRONGMEM"] = "2"
            }
            DetectedEngine.WIX_BURN, DetectedEngine.NSIS, DetectedEngine.INNO_SETUP, DetectedEngine.MSI -> {
                env["BOX64_DYNAREC_BIGBLOCK"] = "0"
                env["BOX64_DYNAREC_STRONGMEM"] = "2"
                env["__COMPAT_LAYER"] = "RunAsInvoker"
            }
            DetectedEngine.DOTNET -> {
                env["BOX64_DYNAREC_STRONGMEM"] = "2"
                env["DOTNET_EnableWriteXorExecute"] = "0"
            }
            else -> Unit
        }
        return Triple(env, args, overrides)
    }

    private fun inferRuntimePackForDlls(dlls: List<String>, engine: DetectedEngine?): String? {
        val joined = dlls.joinToString(" ").lowercase(Locale.ROOT)
        return when {
            joined.contains("vcruntime") || joined.contains("msvcp") || joined.contains("msvcr") || joined.contains("concrt") ->
                "vcredist_2015_2022"
            joined.contains("mscoree") || joined.contains("hostfxr") || engine == DetectedEngine.DOTNET ->
                "wine_mono"
            joined.contains("d3dx") || joined.contains("xaudio") || joined.contains("d3dcompiler") ->
                "dx_runtime"
            else -> null
        }
    }

    private fun invalidReport(fileName: String) = PeInspectionReport(
        fileName = fileName,
        isValidPe = false,
        machine = 0,
        architecture = PeArchitecture.UNKNOWN,
        isLargeAddressAware = false,
        importedDlls = emptyList(),
        detectedEngine = DetectedEngine.GENERIC_WIN32,
        recommendedEnv = emptyMap(),
        recommendedArgs = emptyList(),
        recommendedDllOverrides = null
    )

    private fun rvaToFileOffset(rva: Long, sections: List<PeSection>): Long? {
        for (sec in sections) {
            val span = maxOf(sec.virtualSize, sec.rawSize)
            if (rva >= sec.virtualAddress && rva < sec.virtualAddress + span) {
                val delta = rva - sec.virtualAddress
                if (delta < sec.rawSize) {
                    return sec.rawPointer + delta
                }
            }
        }
        return null
    }

    private fun readNullTerminatedAscii(raf: RandomAccessFile, offset: Long, maxLen: Int): String {
        raf.seek(offset)
        val sb = StringBuilder()
        for (i in 0 until maxLen) {
            val b = raf.read()
            if (b <= 0) break
            if (b in 0x20..0x7E) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun readAsciiSignatureSample(raf: RandomAccessFile, fileLen: Long): String {
        val sampleSize = minOf(fileLen, 8192L).toInt()
        if (sampleSize <= 0) return ""
        raf.seek(0L)
        val buf = ByteArray(sampleSize)
        raf.readFully(buf)
        val sb = StringBuilder(sampleSize)
        for (b in buf) {
            val c = b.toInt() and 0xFF
            sb.append(if (c in 0x20..0x7E) c.toChar() else ' ')
        }
        return sb.toString()
    }

    private fun readU16LE(raf: RandomAccessFile): Int {
        val b0 = raf.read()
        val b1 = raf.read()
        if (b0 < 0 || b1 < 0) return 0
        return (b0 and 0xFF) or ((b1 and 0xFF) shl 8)
    }

    private fun readU32LE(raf: RandomAccessFile): Long {
        val b0 = raf.read().toLong()
        val b1 = raf.read().toLong()
        val b2 = raf.read().toLong()
        val b3 = raf.read().toLong()
        if (b0 < 0 || b1 < 0 || b2 < 0 || b3 < 0) return 0L
        return (b0 and 0xFFL) or
            ((b1 and 0xFFL) shl 8) or
            ((b2 and 0xFFL) shl 16) or
            ((b3 and 0xFFL) shl 24)
    }
}
