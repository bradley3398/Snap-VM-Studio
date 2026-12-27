package com.ruralerides.snapvm.engine

import android.content.Context
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Future-proof Wine/Proton + Box64 guardrails for SnapVM Studio:
 *
 * 1. Dynamic ELF discovery for `wine`/`wine64` and `wineserver` (Wine 9.x, Wine 10/11+ Unified WoW64, Proton).
 * 2. Prefix registry health checks (`system.reg >= 50_000L` bytes AND `#arch=win64`), `.snapvm_meta.json`
 *    stamping, and `.reg_backups/` checkpointing/rollback (keeping 5 newest).
 * 3. Verified 4-tier GPU / Vulkan / page-size fallback chain (Turnip -> System Vulkan -> WineD3D OpenGL -> Software GL)
 *    that NEVER pairs `loader=khronos` with `icd=none`.
 * 4. PE Machine header inspection blocking ARM64 Windows PE (`0xAA64`) executables before launch.
 * 5. Smart exit/crash diagnosis mapping real failure causes instead of blanket Safe Mode prompts.
 */
object WineEngineFutureGuard {

    const val MIN_HEALTHY_WIN64_SYSTEM_REG_BYTES = 50_000L
    const val META_FILE_NAME = ".snapvm_meta.json"
    const val META_SCHEMA_VERSION = 2
    const val REG_BACKUPS_DIR_NAME = ".reg_backups"
    const val MAX_REG_BACKUPS = 5

    const val PE_MACHINE_I386 = 0x014C
    const val PE_MACHINE_AMD64 = 0x8664
    const val PE_MACHINE_ARM64 = 0xAA64

    const val WINED3D_BUILTIN_OVERRIDES =
        "d3d9,d3d10,d3d10_1,d3d10core,d3d11,d3d12,d3d12core,dxgi=b"
    const val GSTREAMER_DISABLED_OVERRIDES =
        "mfplat,mfreadwrite,winegstreamer=d"

    enum class HodllSelection(val id: String, val label: String, val dllName: String?) {
        AUTO("auto", "Auto (Best Installed)", null),
        BOX64("box64", "Box64 (box64cpu.dll)", "box64cpu.dll"),
        FEXCORE("fexcore", "FEXCore (libwow64fex.dll)", "libwow64fex.dll");

        companion object {
            fun fromId(raw: String?): HodllSelection =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO
        }
    }

    data class HodllProbeResult(
        val hasArm64EcFex: Boolean,
        val hasWow64Fex: Boolean,
        val hasBox64Cpu: Boolean,
        val resolvedHodllEnv: String?,
        val activeTranslatorLabel: String,
        val resolvedHodll64Env: String? = null,
        val hasArm64EcUnixLib: Boolean = false,
        val hasWow64FexUnixLib: Boolean = false
    )

    data class FexWow64SyncResult(
        val copiedDlls: List<String>,
        val amd64Registered: Boolean,
        val x86Registered: Boolean,
        val registryUpdated: Boolean
    )

    data class Box64RcConfig(
        val callret: Int = 1,
        val x87Double: Int = 1,
        val fastRound: Int = 1,
        val bigBlock: Int = 1,
        val strongMem: Int = 1,
        val safeFlags: Int = 2,
        val weakBarrier: Int = 1,
        val mmap32: Boolean = false
    )

    data class PrefixMeta(
        val runtimeId: String,
        val wineVersion: String,
        val box64Version: String,
        val schemaVersion: Int = META_SCHEMA_VERSION,
        val updatedAtEpochSec: Long = System.currentTimeMillis() / 1000L,
        val translatorMode: String = "AUTO",
        val hodll: String = "auto",
        val adrenoDriverId: String = "",
        val syncMode: String = "auto",
        val windowsEraTheme: String = "WIN11_DARK",
        val windowsVersion: String = "win10",
        val templateType: String = "web_office",
        val maxProvisionedVersion: Int = 0,
        val userProvidedNativeMf: Boolean = false
    )

    enum class VerifiedGpuTier(
        val chipLabel: String,
        val dxChipLabel: String
    ) {
        TURNIP_VULKAN("Turnip Vulkan", "DXVK"),
        SYSTEM_VULKAN_WRAPPER("System Vulkan Wrapper", "DXVK"),
        SYSTEM_VULKAN("System Vulkan", "DXVK"),
        WINED3D_OPENGL("WineD3D OpenGL", "WineD3D"),
        SOFTWARE_GL("Software GL", "WineD3D")
    }

    data class VerifiedGpuResolution(
        val tier: VerifiedGpuTier,
        val loaderType: VulkanLoaderType,
        val loaderLib: File?,
        val loaderDir: File?,
        val icdJsonPath: String?,
        val pageSizeBytes: Long,
        val isFallback: Boolean,
        val logLine: String
    )

    enum class CrashDiagnosisCategory {
        ARM64_PE,
        MISSING_DLL,
        WOW64_INSTALLER,
        MEMORY_39BIT_LIMIT,
        VULKAN_INIT,
        GENERIC_CRASH
    }

    data class AppCrashDiagnosis(
        val category: CrashDiagnosisCategory,
        val title: String,
        val message: String,
        val primaryActionLabel: String?,
        val secondaryActionLabel: String?,
        val missingDllName: String? = null,
        val lastErrLine: String? = null
    )

    // -------------------------------------------------------------------------
    // 1. Dynamic ELF Discovery (Wine 9.x / 10 / 11+ Unified WoW64 / Proton)
    // -------------------------------------------------------------------------

    const val ELF_MACHINE_X86_64 = 62 // 0x3E
    const val ELF_MACHINE_AARCH64 = 183 // 0xB7
    const val ELF_MACHINE_386 = 3 // 0x03

    fun isValidElfMagic(file: File?): Boolean {
        if (file == null || !file.exists()) return false
        return runCatching {
            file.inputStream().use { ins ->
                val b0 = ins.read()
                val b1 = ins.read()
                val b2 = ins.read()
                val b3 = ins.read()
                b0 == 0x7F && b1 == 'E'.code && b2 == 'L'.code && b3 == 'F'.code
            }
        }.getOrDefault(false)
    }

    fun getElfMachine(file: File?): Int {
        if (file == null || !file.exists()) return -1
        return runCatching {
            file.inputStream().use { ins ->
                val buf = ByteArray(20)
                var total = 0
                while (total < 20) {
                    val r = ins.read(buf, total, 20 - total)
                    if (r <= 0) break
                    total += r
                }
                if (total < 20) return -1
                if (buf[0] != 0x7F.toByte() || buf[1] != 'E'.code.toByte() ||
                    buf[2] != 'L'.code.toByte() || buf[3] != 'F'.code.toByte()
                ) {
                    return -1
                }
                val b18 = buf[18].toInt() and 0xFF
                val b19 = buf[19].toInt() and 0xFF
                b18 or (b19 shl 8)
            }
        }.getOrDefault(-1)
    }

    /**
     * Ensures `bin/wine64` exists whenever `bin/wine` is a valid ELF binary (e.g. Unified WoW64
     * Proton 11 builds that ship `bin/wine` without a `bin/wine64` alias), preventing `wineboot` /
     * `wineserver` child-spawns from failing with `wine64Arch=NONE`.
     */
    fun ensureWine64Alias(wineRoot: File?): Boolean {
        if (wineRoot == null || !wineRoot.isDirectory) return false
        val binDir = File(wineRoot, "bin")
        if (!binDir.isDirectory) return false
        val wineBin = File(binDir, "wine")
        val wine64Bin = File(binDir, "wine64")
        if (!wineBin.exists() || !isValidElfMagic(wineBin)) return false
        runCatching { wineBin.setExecutable(true, false) }
        var createdAny = false
        val wine64Path = wine64Bin.toPath()
        val isBrokenLink = runCatching {
            java.nio.file.Files.isSymbolicLink(wine64Path) && !wine64Bin.exists()
        }.getOrDefault(false)
        if (isBrokenLink) {
            runCatching { java.nio.file.Files.deleteIfExists(wine64Path) }
        }
        if (wine64Bin.exists() && isValidElfMagic(wine64Bin)) {
            runCatching { wine64Bin.setExecutable(true, false) }
        } else {
            ContainerLockManager.unlinkBeforeWrite(wine64Bin)
            VulkanLoaderManager.createRelativeSymlinkOrCopy(wine64Bin, "wine", binDir)
            if (wine64Bin.exists()) {
                runCatching { wine64Bin.setExecutable(true, false) }
                createdAny = true
            }
        }

        // Also ensure bin/wine64-preloader exists whenever bin/wine-preloader is a valid ELF,
        // so Unified WoW64 x86_64/ARM64 Proton builds never fail exec_wineloader() looking for wine64-preloader.
        val preloader = File(binDir, "wine-preloader")
        val preloader64 = File(binDir, "wine64-preloader")
        if (preloader.exists() && isValidElfMagic(preloader)) {
            runCatching { preloader.setExecutable(true, false) }
            val p64Path = preloader64.toPath()
            val p64Broken = runCatching {
                java.nio.file.Files.isSymbolicLink(p64Path) && !preloader64.exists()
            }.getOrDefault(false)
            if (p64Broken) {
                runCatching { java.nio.file.Files.deleteIfExists(p64Path) }
            }
            if (!preloader64.exists() || !isValidElfMagic(preloader64)) {
                ContainerLockManager.unlinkBeforeWrite(preloader64)
                VulkanLoaderManager.createRelativeSymlinkOrCopy(preloader64, "wine-preloader", binDir)
                if (preloader64.exists()) {
                    runCatching { preloader64.setExecutable(true, false) }
                    createdAny = true
                }
            }
        }
        return createdAny
    }

    fun resolveWineBinary(wineRoot: File?): File? {
        if (wineRoot == null || !wineRoot.isDirectory) return null
        val wine64 = File(wineRoot, "bin/wine64")
        val wine = File(wineRoot, "bin/wine")
        val wine64IsAliasToWine = wine64.exists() && wine.exists() && isValidElfMagic(wine) && isValidElfMagic(wine64) && (
            runCatching {
                java.nio.file.Files.isSameFile(wine64.toPath(), wine.toPath()) ||
                    wine64.canonicalFile == wine.canonicalFile
            }.getOrDefault(false) ||
                (wine64.length() == wine.length() && wine64.length() <= 64L * 1024L * 1024L &&
                    runCatching { wine64.readBytes().contentEquals(wine.readBytes()) }.getOrDefault(false))
            )
        val isUnifiedWow64Proton11 = wineRoot.name.contains("proton_11", ignoreCase = true) ||
            wineRoot.name.contains("proton-11", ignoreCase = true)
        val candidates = (if (wine64IsAliasToWine || (isUnifiedWow64Proton11 && wine.exists() && isValidElfMagic(wine))) {
            listOf(wine, wine64)
        } else {
            listOf(wine64, wine)
        }).filter { it.exists() && isValidElfMagic(it) }

        // Prefer x86_64 binary if present so Box64 / FEX x86_64 translation executes cleanly
        val x64 = candidates.firstOrNull { getElfMachine(it) == ELF_MACHINE_X86_64 }
        if (x64 != null) {
            runCatching { x64.setExecutable(true, false) }
            return x64
        }
        // Then prefer native ARM64 binary (for native Android Bionic execution)
        val arm64 = candidates.firstOrNull { getElfMachine(it) == ELF_MACHINE_AARCH64 }
        if (arm64 != null) {
            runCatching { arm64.setExecutable(true, false) }
            return arm64
        }
        val first = candidates.firstOrNull()
        if (first != null) {
            runCatching { first.setExecutable(true, false) }
            return first
        }
        return null
    }

    fun resolveWineserverBinary(wineRoot: File?): File? {
        if (wineRoot == null || !wineRoot.isDirectory) return null
        val candidates = listOf(
            File(wineRoot, "bin/wineserver"),
            File(wineRoot, "bin/wineserver.elf")
        ).filter { it.exists() && isValidElfMagic(it) }

        val x64 = candidates.firstOrNull { getElfMachine(it) == ELF_MACHINE_X86_64 }
        if (x64 != null) {
            runCatching { x64.setExecutable(true, false) }
            return x64
        }
        val arm64 = candidates.firstOrNull { getElfMachine(it) == ELF_MACHINE_AARCH64 }
        if (arm64 != null) {
            runCatching { arm64.setExecutable(true, false) }
            return arm64
        }
        val first = candidates.firstOrNull()
        if (first != null) {
            runCatching { first.setExecutable(true, false) }
            return first
        }
        return null
    }

    // -------------------------------------------------------------------------
    // 2. Prefix Integrity, .snapvm_meta.json Stamping & .reg_backups/
    // -------------------------------------------------------------------------

    fun hasHealthyWin64SystemReg(prefixDir: File?): Boolean {
        if (prefixDir == null || !prefixDir.isDirectory) return false
        val sysReg = File(prefixDir, "system.reg")
        if (!sysReg.isFile || sysReg.length() < MIN_HEALTHY_WIN64_SYSTEM_REG_BYTES) return false
        return runCatching {
            sysReg.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                for (i in 0 until 10) {
                    val line = reader.readLine() ?: break
                    if (line.trim().equals("#arch=win64", ignoreCase = true)) {
                        return@use true
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    internal fun inferFilesDirFromWinePaths(wineRoot: File?, prefixDir: File?): File? {
        fun walkForFilesDir(start: File?): File? {
            var cur = start
            repeat(4) {
                if (cur == null) return null
                val name = cur.name
                if (name == "wine_rootfs" || name == "wine_prefixes" || name == "wine_fexcore_dlls") {
                    return cur.parentFile
                }
                cur = cur.parentFile
            }
            return null
        }
        return walkForFilesDir(wineRoot) ?: walkForFilesDir(prefixDir)
    }

    private fun fexCandidateSearchDirs(
        wineRoot: File?,
        prefixDir: File?,
        filesDir: File? = null
    ): List<File> = buildList {
        if (prefixDir != null) {
            add(File(prefixDir, "drive_c/windows/system32"))
        }
        if (wineRoot != null) {
            add(File(wineRoot, "aarch64-windows"))
            add(File(wineRoot, "lib/wine/aarch64-windows"))
            add(File(wineRoot, "lib64/wine/aarch64-windows"))
            add(File(wineRoot, "lib/wine/arm64ec-windows"))
            add(File(wineRoot, "lib/wine/x86_64-windows"))
            add(File(wineRoot, "lib64/wine/x86_64-windows"))
            add(File(wineRoot, "lib/wine/i386-windows"))
        }
        val resolvedFilesDir = filesDir ?: inferFilesDirFromWinePaths(wineRoot, prefixDir)
        if (resolvedFilesDir != null) {
            add(File(resolvedFilesDir, "wine_fexcore_dlls/system32"))
            add(File(resolvedFilesDir, "wine_fexcore_dlls"))
            add(File(resolvedFilesDir, "engines/fexcore_dlls"))
        }
    }

    fun detectTranslatorModules(
        wineRoot: File?,
        prefixDir: File?,
        selection: HodllSelection = HodllSelection.AUTO,
        preferArm64Ec: Boolean = false,
        filesDir: File? = null
    ): HodllProbeResult {
        val searchDirs = fexCandidateSearchDirs(wineRoot, prefixDir, filesDir)
        val unixSearchDirs = buildList {
            if (wineRoot != null) {
                add(File(wineRoot, "lib/wine/aarch64-unix"))
                add(File(wineRoot, "lib/wine/arm64ec-unix"))
                add(File(wineRoot, "lib64/wine/aarch64-unix"))
                add(File(wineRoot, "lib64/wine/arm64ec-unix"))
            }
            val resolvedFilesDir = filesDir ?: inferFilesDirFromWinePaths(wineRoot, prefixDir)
            if (resolvedFilesDir != null) {
                add(File(resolvedFilesDir, "wine_fexcore_dlls"))
                add(File(resolvedFilesDir, "wine_fexcore_dlls/unix"))
                add(File(resolvedFilesDir, "bionic_arm64_sysroot/usr/lib"))
            }
        }
        fun present(dll: String): Boolean = searchDirs.any { d ->
            val f = File(d, dll)
            f.isFile && f.length() > 0L
        }
        fun presentUnix(soName: String): Boolean = unixSearchDirs.any { d ->
            val f = File(d, soName)
            f.isFile && f.length() > 0L
        }
        val hasArm64Ec = present("libarm64ecfex.dll")
        val hasWow64Fex = present("libwow64fex.dll")
        val hasBox64Cpu = present("box64cpu.dll")
        val hasArm64EcUnix = presentUnix("libarm64ecfex.so") || presentUnix("libarm64ecfex.dll.so")
        val hasWow64FexUnix = presentUnix("libwow64fex.so") || presentUnix("libwow64fex.dll.so")

        // CRITICAL Wine/Proton ARM64EC + Hangover ABI split:
        // - HODLL   = 32-bit x86 WoW64 emulator DLL (libwow64fex.dll or box64cpu.dll). NEVER libarm64ecfex.dll!
        //             Putting libarm64ecfex.dll in HODLL crashes every 32-bit PE (vc_redist, Firefox Win32)
        //             with virtual_setup_exception stack overflow addr 0x0.
        // - HODLL64 = 64-bit ARM64EC emulator DLL (libarm64ecfex.dll).
        val resolvedWow64 = when (selection) {
            HodllSelection.BOX64 -> if (hasBox64Cpu) "box64cpu.dll" else null
            HodllSelection.FEXCORE -> if (hasWow64Fex) "libwow64fex.dll" else null
            HodllSelection.AUTO -> when {
                hasWow64Fex -> "libwow64fex.dll"
                hasBox64Cpu -> "box64cpu.dll"
                else -> null
            }
        }
        val resolvedArm64Ec = when (selection) {
            HodllSelection.BOX64 -> null
            HodllSelection.FEXCORE, HodllSelection.AUTO ->
                if (preferArm64Ec && hasArm64Ec) "libarm64ecfex.dll" else null
        }
        val unixTag = if (hasArm64EcUnix || hasWow64FexUnix) " + unixlib" else ""
        val label = when {
            resolvedArm64Ec != null && resolvedWow64 != null ->
                "FEXCore ($resolvedArm64Ec + $resolvedWow64$unixTag)"
            resolvedArm64Ec != null ->
                "FEXCore ($resolvedArm64Ec$unixTag)"
            resolvedWow64 == "libwow64fex.dll" ->
                "FEXCore ($resolvedWow64$unixTag)"
            resolvedWow64 == "box64cpu.dll" ->
                "Box64 WoW64 (box64cpu.dll)"
            else -> if (preferArm64Ec) "ARM64EC Native (FEXCore DLL missing)" else "Box64 Dynarec"
        }
        return HodllProbeResult(
            hasArm64EcFex = hasArm64Ec,
            hasWow64Fex = hasWow64Fex,
            hasBox64Cpu = hasBox64Cpu,
            resolvedHodllEnv = resolvedWow64,
            activeTranslatorLabel = label,
            resolvedHodll64Env = resolvedArm64Ec,
            hasArm64EcUnixLib = hasArm64EcUnix,
            hasWow64FexUnixLib = hasWow64FexUnix
        )
    }

    fun applyArm64EcAndAvxEnvironment(
        wineRoot: File?,
        prefixDir: File?,
        env: MutableMap<String, String>,
        preferArm64Ec: Boolean = true,
        enableAvx: Boolean = true,
        filesDir: File? = null
    ): HodllProbeResult {
        val wineBin = wineRoot?.let { resolveWineBinary(it) }
        val wineMachine = wineBin?.let { getElfMachine(it) } ?: 0
        val effectiveArm64Ec = preferArm64Ec && wineMachine != ELF_MACHINE_X86_64
        val probe = detectTranslatorModules(
            wineRoot = wineRoot,
            prefixDir = prefixDir,
            selection = if (effectiveArm64Ec) HodllSelection.AUTO else HodllSelection.BOX64,
            preferArm64Ec = effectiveArm64Ec,
            filesDir = filesDir
        )
        if (probe.resolvedHodllEnv != null) {
            env["HODLL"] = probe.resolvedHodllEnv
        } else {
            env.remove("HODLL")
        }
        if (probe.resolvedHodll64Env != null) {
            env["HODLL64"] = probe.resolvedHodll64Env
        } else {
            env.remove("HODLL64")
        }
        if (probe.hasArm64EcFex || probe.hasWow64Fex || enableAvx) {
            env["WINE_ENABLE_ARM64_AVX_EMULATION"] = "1"
            if (effectiveArm64Ec && probe.hasArm64EcFex) {
                env["SNAPVM_ARM64EC_ACTIVE"] = "1"
            } else {
                env.remove("SNAPVM_ARM64EC_ACTIVE")
            }
            if (probe.hasArm64EcFex || probe.hasWow64Fex) {
                env.putIfAbsent("FEX_TSOENABLED", "1")
                env.putIfAbsent("FEX_VECTORTSOENABLED", "1")
                env.putIfAbsent("FEX_MULTIBLOCK", "1")
                env.putIfAbsent("FEX_HALFBARRIERTSOENABLED", "0")
                env.putIfAbsent("FEX_X87REDUCEDPRECISION", "0")
                env.putIfAbsent("FEX_VOLATILEMETADATA", "0")
            }
            env.putIfAbsent("BOX64_AVX", "1")
        }
        return probe
    }

    private val STALE_FEX_UNIX_SO_NAMES = setOf(
        "libarm64ecfex.so",
        "libarm64ecfex.dll.so",
        "libwow64fex.so",
        "libwow64fex.dll.so",
        "libwofex.dll.so",
        "libfex_arm64ec.so",
        "libfexcore.so",
        "fexcore.so"
    )

    private val STALE_FEX_PE_DLL_NAMES = setOf(
        "libarm64ecfex.dll",
        "libwow64fex.dll",
        "libarm64ecfex.dll.so",
        "libwow64fex.dll.so"
    )

    /**
     * Removes stale FEXCore unixlib `.so` libraries and FEX PE DLLs from the Bionic sysroot,
     * active Wine prefix `system32`/`syswow64`, and non-ARM64 Wine unixlib directories when
     * switching back to Box64 or Vanilla Wine (preserving cached downloads in `wine_fexcore_dlls/`).
     */
    fun clearStaleFexUnixLibsAndDlls(
        filesDir: File,
        prefixDir: File,
        wineRoot: File? = null
    ): Int {
        var removed = 0
        val candidateDirs = mutableListOf(
            File(filesDir, "bionic_arm64_sysroot/usr/lib"),
            File(filesDir, "bionic_arm64_sysroot/lib")
        )
        val wineBin = wineRoot?.let { resolveWineBinary(it) }
        val isArm64Wine = wineBin != null && getElfMachine(wineBin) == ELF_MACHINE_AARCH64
        if (wineRoot != null && wineRoot.isDirectory && !isArm64Wine) {
            listOf("lib/wine/x86_64-unix", "lib/wine/aarch64-unix", "lib64/wine/x86_64-unix", "lib64/wine/aarch64-unix")
                .mapTo(candidateDirs) { File(wineRoot, it) }
        }
        candidateDirs.filter { it.isDirectory }.forEach { dir ->
            dir.listFiles()?.forEach { f ->
                val low = f.name.lowercase(Locale.ROOT)
                if (low in STALE_FEX_UNIX_SO_NAMES) {
                    if (runCatching { java.nio.file.Files.deleteIfExists(f.toPath()) }.getOrDefault(false)) {
                        removed++
                    }
                }
            }
        }
        listOf(
            File(prefixDir, "drive_c/windows/system32"),
            File(prefixDir, "drive_c/windows/syswow64")
        ).filter { it.isDirectory }.forEach { dir ->
            dir.listFiles()?.forEach { f ->
                val low = f.name.lowercase(Locale.ROOT)
                if (low in STALE_FEX_PE_DLL_NAMES) {
                    if (runCatching { java.nio.file.Files.deleteIfExists(f.toPath()) }.getOrDefault(false)) {
                        removed++
                    }
                }
            }
        }
        return removed
    }

    data class PrefixPeArchHealResult(
        val healed: Boolean,
        val detectedMismatch: Boolean,
        val replacedCount: Int,
        val needsWinebootUpdate: Boolean,
        val logLine: String
    )

    private val CORE_WINE_PE_NAMES = setOf(
        "ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll", "gdi32.dll", "win32u.dll",
        "advapi32.dll", "shell32.dll", "shlwapi.dll", "ole32.dll", "oleaut32.dll", "rpcrt4.dll",
        "ws2_32.dll", "wsock32.dll", "comctl32.dll", "comdlg32.dll", "msvcrt.dll", "ucrtbase.dll",
        "sechost.dll", "ucrtbase.dll", "crypt32.dll", "bcrypt.dll", "secur32.dll", "winmm.dll",
        "winex11.drv", "winevulkan.dll", "vulkan-1.dll", "opengl32.dll", "d3d9.dll", "d3d10core.dll",
        "d3d11.dll", "dxgi.dll", "wineboot.exe", "winefile.exe", "explorer.exe", "services.exe",
        "rpcss.exe", "cmd.exe", "notepad.exe", "taskmgr.exe", "regedit.exe", "winecfg.exe",
        "control.exe", "start.exe", "rundll32.exe", "regsvr32.exe", "msiexec.exe", "conhost.exe"
    )

    private val BUILTIN_WINE_SYSTEM_EXES = setOf(
        "wineboot.exe", "winefile.exe", "explorer.exe", "services.exe", "rpcss.exe",
        "cmd.exe", "notepad.exe", "taskmgr.exe", "regedit.exe", "winecfg.exe",
        "control.exe", "start.exe", "rundll32.exe", "regsvr32.exe", "msiexec.exe",
        "conhost.exe", "winemenubuilder.exe", "iexplore.exe", "hh.exe", "reg.exe",
        "taskkill.exe", "dxdiag.exe", "winver.exe", "wscript.exe", "cscript.exe",
        "mshta.exe", "powershell.exe", "expand.exe", "write.exe", "wordpad.exe"
    )

    fun isBuiltInWineSystemBinary(
        guestCommand: String,
        hostTargetFile: File?,
        prefixDir: File
    ): Boolean {
        val cleanCmd = guestCommand.trim().trim('"').replace('\\', '/')
        val fileName = (hostTargetFile?.name ?: cleanCmd.substringAfterLast('/')).lowercase(Locale.ROOT)
        if (fileName in BUILTIN_WINE_SYSTEM_EXES || fileName == "kernel32.dll") {
            if (hostTargetFile == null) return true
            val sys32Prefix = runCatching { File(prefixDir, "drive_c/windows").canonicalPath }.getOrNull()
            val targetCanon = runCatching { hostTargetFile.canonicalPath }.getOrNull()
            if (sys32Prefix != null && targetCanon != null && targetCanon.startsWith(sys32Prefix)) {
                return true
            }
            if (!cleanCmd.contains('/') || cleanCmd.contains("/windows/", ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    fun isExplicitArm64WindowsInstallerName(nameOrCmd: String): Boolean {
        val base = nameOrCmd.trim().trim('"', '\'')
            .replace('\\', '/')
            .substringAfterLast('/')
            .lowercase()
        val isWinInstaller = base.endsWith(".exe") || base.endsWith(".msi") || base.endsWith(".msix") || base.endsWith(".zip")
        if (!isWinInstaller) return false
        return base.contains("-arm64.") ||
            base.contains("_arm64.") ||
            base.contains(".arm64.") ||
            base.contains("-aarch64.") ||
            base.contains("_aarch64.") ||
            base.contains(".aarch64.")
    }

    fun shouldBlockArm64PeLaunch(
        guestCommand: String,
        hostTargetFile: File?,
        prefixDir: File,
        isArm64WineRuntime: Boolean
    ): Boolean {
        if (!isArm64WineRuntime && (
                isExplicitArm64WindowsInstallerName(guestCommand) ||
                    (hostTargetFile != null && isExplicitArm64WindowsInstallerName(hostTargetFile.name))
                )
        ) {
            return true
        }
        val peMachine = inspectPeMachine(hostTargetFile) ?: return false
        if (peMachine != PE_MACHINE_ARM64) return false
        if (isArm64WineRuntime && isBuiltInWineSystemBinary(guestCommand, hostTargetFile, prefixDir)) {
            return false
        }
        return true
    }

    fun healPrefixCrossArchPeMismatch(
        filesDir: File,
        wineRoot: File,
        prefixDir: File,
        onLog: ((String, String) -> Unit)? = null
    ): PrefixPeArchHealResult {
        if (!wineRoot.isDirectory) {
            return PrefixPeArchHealResult(false, false, 0, false, "[WINE-ARCH-HEAL] Skipped (missing wineRoot)")
        }
        val wineBin = resolveWineBinary(wineRoot)
        val wineMachine = wineBin?.let { getElfMachine(it) } ?: 0
        val isArm64Wine = wineMachine == ELF_MACHINE_AARCH64

        val driveC = File(prefixDir, "drive_c")
        val winDir = File(driveC, "windows")
        val sys32Dir = File(winDir, "system32")
        val syswow64Dir = File(winDir, "syswow64")

        val inspectedFiles = listOf(
            File(sys32Dir, "ntdll.dll"),
            File(sys32Dir, "kernel32.dll"),
            File(sys32Dir, "user32.dll"),
            File(sys32Dir, "gdi32.dll"),
            File(sys32Dir, "wineboot.exe"),
            File(sys32Dir, "explorer.exe"),
            File(sys32Dir, "winefile.exe"),
            File(sys32Dir, "winex11.drv"),
            File(sys32Dir, "win32u.dll")
        )
        val existingInspected = inspectedFiles.filter { it.exists() || java.nio.file.Files.isSymbolicLink(it.toPath()) }
        if (existingInspected.isEmpty()) {
            return PrefixPeArchHealResult(false, false, 0, false, "[WINE-ARCH-HEAL] Fresh prefix — no existing PEs to check")
        }

        val x64WinSrc = listOf(
            File(wineRoot, "lib/wine/x86_64-windows"),
            File(wineRoot, "lib64/wine/x86_64-windows")
        ).firstOrNull { it.isDirectory }
        val arm64WinSrc = listOf(
            File(wineRoot, "lib/wine/aarch64-windows"),
            File(wineRoot, "lib64/wine/aarch64-windows"),
            File(wineRoot, "lib/wine/arm64ec-windows"),
            File(wineRoot, "aarch64-windows")
        ).firstOrNull { it.isDirectory }
        val i386WinSrc = listOf(
            File(wineRoot, "lib/wine/i386-windows"),
            File(wineRoot, "lib64/wine/i386-windows")
        ).firstOrNull { it.isDirectory }

        var replacedCount = 0
        fun copyCorePesFrom(srcDir: File, dstDir: File): Int {
            var count = 0
            dstDir.mkdirs()
            srcDir.listFiles()?.forEach { src ->
                if (!src.isFile || src.length() == 0L) return@forEach
                val low = src.name.lowercase(Locale.ROOT)
                val isPe = low.endsWith(".dll") || low.endsWith(".exe") || low.endsWith(".drv")
                if (!isPe) return@forEach
                val dst = File(dstDir, src.name)
                val dstMachine = inspectPeMachine(dst)
                val srcMachine = inspectPeMachine(src)
                val needsReplace = low in CORE_WINE_PE_NAMES ||
                    !dst.isFile ||
                    dst.length() == 0L ||
                    java.nio.file.Files.isSymbolicLink(dst.toPath()) ||
                    (srcMachine != null && dstMachine != srcMachine)
                if (needsReplace) {
                    ContainerLockManager.unlinkBeforeWrite(dst)
                    if (ContainerLockManager.atomicCopy(src, dst)) {
                        count++
                    }
                }
            }
            val dstWineVulkan = File(dstDir, "winevulkan.dll")
            val dstVulkan1 = File(dstDir, "vulkan-1.dll")
            if (dstWineVulkan.isFile && (!dstVulkan1.isFile || inspectPeMachine(dstVulkan1) != inspectPeMachine(dstWineVulkan))) {
                ContainerLockManager.unlinkBeforeWrite(dstVulkan1)
                if (ContainerLockManager.atomicCopy(dstWineVulkan, dstVulkan1)) {
                    count++
                }
            }
            return count
        }

        if (!isArm64Wine) {
            val hasPoisonedOrCorruptPe = existingInspected.any { f ->
                val machine = inspectPeMachine(f)
                machine == PE_MACHINE_ARM64 || machine == null
            }
            if (!hasPoisonedOrCorruptPe) {
                return PrefixPeArchHealResult(false, false, 0, false, "[WINE-ARCH-HEAL] Prefix system32 matches x86_64 Wine")
            }
            val healMsg = "[WINE-ARCH-HEAL] Detected ARM64EC PE in x86_64 prefix — restoring x86_64-windows core DLLs/EXEs"
            onLog?.invoke("SYSTEM", healMsg)
            if (x64WinSrc != null) {
                replacedCount += copyCorePesFrom(x64WinSrc, sys32Dir)
                for (topExe in listOf("explorer.exe", "wineboot.exe", "winefile.exe", "cmd.exe", "notepad.exe", "regedit.exe", "winecfg.exe", "taskmgr.exe", "control.exe")) {
                    val srcTop = File(x64WinSrc, topExe)
                    val dstTop = File(winDir, topExe)
                    if (srcTop.isFile && (dstTop.exists() || java.nio.file.Files.isSymbolicLink(dstTop.toPath()))) {
                        val dstMachine = inspectPeMachine(dstTop)
                        if (dstMachine == PE_MACHINE_ARM64 || dstMachine == null || dstMachine != inspectPeMachine(srcTop)) {
                            ContainerLockManager.unlinkBeforeWrite(dstTop)
                            if (ContainerLockManager.atomicCopy(srcTop, dstTop)) {
                                replacedCount++
                            }
                        }
                    }
                }
            }
            if (i386WinSrc != null) {
                replacedCount += copyCorePesFrom(i386WinSrc, syswow64Dir)
            }
            val cleanedFex = clearStaleFexUnixLibsAndDlls(filesDir, prefixDir, wineRoot)
            replacedCount += cleanedFex
            prefixDir.listFiles()?.forEach { f ->
                if (f.name.startsWith(".snapvm_pe_links_v")) {
                    runCatching { f.delete() }
                }
            }
            return PrefixPeArchHealResult(
                healed = replacedCount > 0,
                detectedMismatch = true,
                replacedCount = replacedCount,
                needsWinebootUpdate = true,
                logLine = healMsg
            )
        } else {
            val expectedSrc = arm64WinSrc ?: x64WinSrc
            val expectedMachine = expectedSrc?.let { src ->
                inspectPeMachine(File(src, "kernel32.dll"))
                    ?: inspectPeMachine(File(src, "wineboot.exe"))
                    ?: inspectPeMachine(File(src, "ntdll.dll"))
            }
            val hasMismatchedPe = expectedMachine != null && existingInspected.any { f ->
                val machine = inspectPeMachine(f)
                machine == null || machine != expectedMachine
            }
            if (!hasMismatchedPe || expectedSrc == null) {
                return PrefixPeArchHealResult(false, false, 0, false, "[WINE-ARCH-HEAL] Prefix system32 matches ARM64EC Wine")
            }
            val healMsg = "[WINE-ARCH-HEAL] Detected mismatched PE (e.g. x86_64/corrupt) in ARM64EC prefix — restoring ${expectedSrc.name} core DLLs/EXEs"
            onLog?.invoke("SYSTEM", healMsg)
            replacedCount += copyCorePesFrom(expectedSrc, sys32Dir)
            for (topExe in listOf("explorer.exe", "wineboot.exe", "winefile.exe", "cmd.exe", "notepad.exe", "regedit.exe", "winecfg.exe", "taskmgr.exe", "control.exe")) {
                val srcTop = File(expectedSrc, topExe)
                val dstTop = File(winDir, topExe)
                if (srcTop.isFile && (dstTop.exists() || java.nio.file.Files.isSymbolicLink(dstTop.toPath()))) {
                    val dstMachine = inspectPeMachine(dstTop)
                    if (dstMachine == null || dstMachine != inspectPeMachine(srcTop)) {
                        ContainerLockManager.unlinkBeforeWrite(dstTop)
                        if (ContainerLockManager.atomicCopy(srcTop, dstTop)) {
                            replacedCount++
                        }
                    }
                }
            }
            if (i386WinSrc != null) {
                replacedCount += copyCorePesFrom(i386WinSrc, syswow64Dir)
            }
            prefixDir.listFiles()?.forEach { f ->
                if (f.name.startsWith(".snapvm_pe_links_v")) {
                    runCatching { f.delete() }
                }
            }
            return PrefixPeArchHealResult(
                healed = replacedCount > 0,
                detectedMismatch = true,
                replacedCount = replacedCount,
                needsWinebootUpdate = true,
                logLine = healMsg
            )
        }
    }

    suspend fun syncFexCoreWow64RegistryAndDllsLocked(
        containerId: Int,
        wineRoot: File?,
        prefixDir: File,
        filesDir: File? = null
    ): FexWow64SyncResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            syncFexCoreWow64RegistryAndDlls(wineRoot, prefixDir, filesDir)
        }
    }

    fun syncFexCoreWow64RegistryAndDlls(
        wineRoot: File?,
        prefixDir: File,
        filesDir: File? = null
    ): FexWow64SyncResult {
        val resolvedFilesDir = filesDir ?: inferFilesDirFromWinePaths(wineRoot, prefixDir)
        val runtimeSourceDirs = buildList {
            if (wineRoot != null) {
                add(File(wineRoot, "aarch64-windows"))
                add(File(wineRoot, "lib/wine/aarch64-windows"))
                add(File(wineRoot, "lib64/wine/aarch64-windows"))
                add(File(wineRoot, "lib/wine/arm64ec-windows"))
                add(File(wineRoot, "lib/wine/x86_64-windows"))
                add(File(wineRoot, "lib64/wine/x86_64-windows"))
            }
            if (resolvedFilesDir != null) {
                add(File(resolvedFilesDir, "wine_fexcore_dlls/system32"))
                add(File(resolvedFilesDir, "wine_fexcore_dlls"))
                add(File(resolvedFilesDir, "engines/fexcore_dlls"))
            }
        }
        val sys32Dir = File(prefixDir, "drive_c/windows/system32")

        fun findDllSource(dllName: String): File? {
            val fromRuntime = runtimeSourceDirs.asSequence()
                .map { File(it, dllName) }
                .firstOrNull { it.isFile && it.length() > 0L }
            if (fromRuntime != null) return fromRuntime
            val inSys32 = File(sys32Dir, dllName)
            return if (inSys32.isFile && inSys32.length() > 0L) inSys32 else null
        }

        val arm64EcSource = findDllSource("libarm64ecfex.dll")
        val wow64FexSource = findDllSource("libwow64fex.dll")
        if (arm64EcSource == null && wow64FexSource == null) {
            // Pure Box64 mode or runtime without FEX DLLs: never write Wow64 FEX keys
            return FexWow64SyncResult(
                copiedDlls = emptyList(),
                amd64Registered = false,
                x86Registered = false,
                registryUpdated = false
            )
        }

        val copied = mutableListOf<String>()
        listOfNotNull(arm64EcSource, wow64FexSource).forEach { src ->
            val dest = File(sys32Dir, src.name)
            val alreadySame = dest.canonicalPath == src.canonicalPath ||
                (dest.isFile && !java.nio.file.Files.isSymbolicLink(dest.toPath()) && dest.length() == src.length())
            if (!alreadySame) {
                sys32Dir.mkdirs()
                ContainerLockManager.unlinkBeforeWrite(dest)
                if (ContainerLockManager.atomicCopy(src, dest)) {
                    copied += src.name
                }
            }
        }

        if (!hasHealthyWin64SystemReg(prefixDir)) {
            return FexWow64SyncResult(
                copiedDlls = copied,
                amd64Registered = false,
                x86Registered = false,
                registryUpdated = false
            )
        }

        val sysReg = File(prefixDir, "system.reg")
        val rawContent = runCatching { sysReg.readText(StandardCharsets.UTF_8) }.getOrNull()
            ?: return FexWow64SyncResult(copied, false, false, false)

        var updatedContent = rawContent
        var amd64Done = false
        var x86Done = false
        val epochSec = System.currentTimeMillis() / 1000L

        if (arm64EcSource != null) {
            updatedContent = upsertRegDefaultValue(
                regText = updatedContent,
                sectionPath = "Software\\\\Microsoft\\\\Wow64\\\\amd64",
                defaultValue = "\"libarm64ecfex.dll\"",
                epochSec = epochSec
            )
            amd64Done = true
        }
        if (wow64FexSource != null) {
            updatedContent = upsertRegDefaultValue(
                regText = updatedContent,
                sectionPath = "Software\\\\Microsoft\\\\Wow64\\\\x86",
                defaultValue = "\"libwow64fex.dll\"",
                epochSec = epochSec
            )
            x86Done = true
        }

        val wroteReg = if (updatedContent != rawContent) {
            ContainerLockManager.unlinkBeforeWrite(sysReg)
            ContainerLockManager.atomicWriteText(sysReg, updatedContent, StandardCharsets.UTF_8)
        } else {
            amd64Done || x86Done
        }

        return FexWow64SyncResult(
            copiedDlls = copied,
            amd64Registered = amd64Done && wroteReg,
            x86Registered = x86Done && wroteReg,
            registryUpdated = wroteReg
        )
    }

    private fun upsertRegDefaultValue(
        regText: String,
        sectionPath: String,
        defaultValue: String,
        epochSec: Long
    ): String {
        val lines = regText.lines().toMutableList()
        val headerPrefix = "[$sectionPath]"
        val secIdx = lines.indexOfFirst { line ->
            val trimmed = line.trim()
            trimmed.equals(headerPrefix, ignoreCase = true) ||
                trimmed.startsWith("$headerPrefix ", ignoreCase = true)
        }
        val formattedDefault = "@=$defaultValue"
        if (secIdx < 0) {
            return buildString {
                append(regText.trimEnd())
                appendLine()
                appendLine()
                appendLine("[$sectionPath] $epochSec")
                appendLine(formattedDefault)
            }
        }
        var idx = secIdx + 1
        while (idx < lines.size && !lines[idx].trim().startsWith("[")) {
            if (lines[idx].trim().startsWith("@=")) {
                lines[idx] = formattedDefault
                return lines.joinToString("\n") + "\n"
            }
            idx++
        }
        lines.add(secIdx + 1, formattedDefault)
        return lines.joinToString("\n") + "\n"
    }

    fun writeBox64Rc(
        prefixDir: File,
        appName: String,
        rc: Box64RcConfig
    ): File {
        val section = appName.replace('\\', '/').substringAfterLast('/').ifBlank { "*" }
        val text = buildString {
            appendLine("# Auto-generated by SnapVM Studio Box64 0.4.x RC Engine")
            appendLine("[$section]")
            appendLine("BOX64_DYNAREC_CALLRET=${rc.callret.coerceIn(0, 2)}")
            appendLine("BOX64_DYNAREC_X87DOUBLE=${rc.x87Double.coerceIn(0, 2)}")
            appendLine("BOX64_DYNAREC_FASTROUND=${rc.fastRound.coerceIn(0, 2)}")
            appendLine("BOX64_DYNAREC_BIGBLOCK=${rc.bigBlock.coerceIn(0, 3)}")
            appendLine("BOX64_DYNAREC_STRONGMEM=${rc.strongMem.coerceIn(0, 3)}")
            appendLine("BOX64_DYNAREC_SAFEFLAGS=${rc.safeFlags.coerceIn(0, 2)}")
            appendLine("BOX64_DYNAREC_WEAKBARRIER=${rc.weakBarrier.coerceIn(0, 2)}")
            if (rc.mmap32) {
                appendLine("BOX64_MMAP32=1")
            }
        }
        val rcFile = File(prefixDir, "box64rc")
        ContainerLockManager.atomicWriteText(rcFile, text)
        return rcFile
    }

    fun ensureWindowsShellFoldersAndDrives(
        prefixDir: File,
        androidDownloadsDir: File? = null,
        customFDriveDir: File? = null
    ) {
        val driveC = File(prefixDir, "drive_c").apply { mkdirs() }
        val userRoot = File(driveC, "users/snapvm").apply { mkdirs() }
        listOf(
            "Desktop",
            "Documents",
            "Downloads",
            "AppData/Roaming",
            "AppData/Local",
            "Start Menu/Programs"
        ).forEach { rel ->
            File(userRoot, rel).mkdirs()
        }
        File(driveC, "ProgramData").mkdirs()
        File(driveC, "Program Files").mkdirs()
        File(driveC, "Program Files (x86)").mkdirs()
        val appsRoot = File(driveC, "SnapVM_Apps").apply { mkdirs() }

        // Prevent nested E:\SnapVM_Apps\SnapVM_Apps duplication
        val nestedApps = File(appsRoot, "SnapVM_Apps")
        if (nestedApps.isDirectory && nestedApps.listFiles().isNullOrEmpty()) {
            runCatching { nestedApps.delete() }
        }

        val dosdevices = File(prefixDir, "dosdevices").apply { mkdirs() }
        VulkanLoaderManager.createRelativeSymlinkOrCopy(File(dosdevices, "c:"), "../drive_c", dosdevices)
        VulkanLoaderManager.createRelativeSymlinkOrCopy(File(dosdevices, "e:"), "../drive_c/SnapVM_Apps", dosdevices)
        if (androidDownloadsDir != null && androidDownloadsDir.isDirectory) {
            VulkanLoaderManager.createRelativeSymlinkOrCopy(File(dosdevices, "d:"), androidDownloadsDir.absolutePath, dosdevices)
        }
        if (customFDriveDir != null && customFDriveDir.isDirectory) {
            VulkanLoaderManager.createRelativeSymlinkOrCopy(File(dosdevices, "f:"), customFDriveDir.absolutePath, dosdevices)
        }
    }

    fun readPrefixMeta(prefixDir: File): PrefixMeta? {
        val metaFile = File(prefixDir, META_FILE_NAME)
        if (!metaFile.isFile || metaFile.length() == 0L) return null
        return runCatching {
            val obj = JSONObject(metaFile.readText(StandardCharsets.UTF_8))
            val runtimeId = obj.optString("runtimeId", "").trim()
            if (runtimeId.isEmpty()) return@runCatching null
            PrefixMeta(
                runtimeId = runtimeId,
                wineVersion = obj.optString("wineVersion", "unknown"),
                box64Version = obj.optString("box64Version", "unknown"),
                schemaVersion = obj.optInt("schemaVersion", META_SCHEMA_VERSION),
                updatedAtEpochSec = obj.optLong("updatedAtEpochSec", 0L),
                translatorMode = obj.optString("translatorMode", "AUTO"),
                hodll = obj.optString("hodll", "auto"),
                adrenoDriverId = obj.optString("adrenoDriverId", ""),
                syncMode = obj.optString("syncMode", "auto"),
                windowsEraTheme = obj.optString("windowsEraTheme", "WIN11_DARK"),
                windowsVersion = obj.optString("windowsVersion", "win10"),
                templateType = obj.optString("templateType", "web_office"),
                maxProvisionedVersion = obj.optInt("maxProvisionedVersion", 0),
                userProvidedNativeMf = obj.optBoolean("userProvidedNativeMf", false)
            )
        }.getOrNull()
    }

    fun writePrefixMeta(prefixDir: File, meta: PrefixMeta): Boolean {
        val obj = JSONObject().apply {
            put("runtimeId", meta.runtimeId)
            put("wineVersion", meta.wineVersion)
            put("box64Version", meta.box64Version)
            put("schemaVersion", META_SCHEMA_VERSION)
            put("updatedAtEpochSec", meta.updatedAtEpochSec)
            put("translatorMode", meta.translatorMode)
            put("hodll", meta.hodll)
            put("adrenoDriverId", meta.adrenoDriverId)
            put("syncMode", meta.syncMode)
            put("windowsEraTheme", meta.windowsEraTheme)
            put("windowsVersion", meta.windowsVersion)
            put("templateType", meta.templateType)
            put("maxProvisionedVersion", meta.maxProvisionedVersion)
            put("userProvidedNativeMf", meta.userProvidedNativeMf)
        }
        return ContainerLockManager.atomicWriteText(File(prefixDir, META_FILE_NAME), obj.toString(2))
    }

    fun detectWineVersionLabel(wineRoot: File?): String {
        if (wineRoot == null) return "unknown"
        val name = wineRoot.name
        val versionRegex = Regex("""(\d+\.\d+(?:\.\d+)?)""")
        return versionRegex.find(name)?.groupValues?.getOrNull(1)?.let { "wine-$it" } ?: name
    }

    fun pruneRegBackups(backupsRoot: File, maxToKeep: Int = MAX_REG_BACKUPS) {
        if (!backupsRoot.isDirectory || java.nio.file.Files.isSymbolicLink(backupsRoot.toPath())) return
        val allDirs = backupsRoot.listFiles()
            ?.filter { it.isDirectory && !java.nio.file.Files.isSymbolicLink(it.toPath()) && File(it, "system.reg").isFile }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .orEmpty()
        allDirs.drop(maxToKeep.coerceAtLeast(1)).forEach { stale ->
            runCatching { WineContainerConfigStore.deleteDirectorySymlinkSafe(stale) }
        }
    }

    fun snapshotRegBackup(prefixDir: File): File? = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        if (!hasHealthyWin64SystemReg(prefixDir)) return@withSyncPrefixLock null
        val backupsRoot = File(prefixDir, REG_BACKUPS_DIR_NAME).apply { mkdirs() }
        val stamp = "${System.currentTimeMillis()}_${System.nanoTime() % 100_000L}"
        val destDir = File(backupsRoot, "ckpt_$stamp").apply { mkdirs() }
        var copiedAny = false
        listOf("system.reg", "user.reg", "userdef.reg").forEach { hive ->
            val src = File(prefixDir, hive)
            if (src.isFile && src.length() > 0L) {
                if (ContainerLockManager.atomicCopy(src, File(destDir, hive))) {
                    copiedAny = true
                }
            }
        }
        if (!copiedAny || !hasHealthyWin64SystemReg(destDir)) {
            runCatching { WineContainerConfigStore.deleteDirectorySymlinkSafe(destDir) }
            return@withSyncPrefixLock null
        }
        pruneRegBackups(backupsRoot, MAX_REG_BACKUPS)
        destDir
    }

    fun restoreLatestHealthyRegBackup(prefixDir: File): Boolean = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        val backupsRoot = File(prefixDir, REG_BACKUPS_DIR_NAME)
        if (!backupsRoot.isDirectory || java.nio.file.Files.isSymbolicLink(backupsRoot.toPath())) {
            return@withSyncPrefixLock false
        }
        val candidates = backupsRoot.listFiles()
            ?.filter { it.isDirectory && !java.nio.file.Files.isSymbolicLink(it.toPath()) && hasHealthyWin64SystemReg(it) }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .orEmpty()
        val latest = candidates.firstOrNull() ?: return@withSyncPrefixLock false
        var restoredSys = false
        listOf("system.reg", "user.reg", "userdef.reg").forEach { hive ->
            val src = File(latest, hive)
            if (src.isFile && src.length() > 0L) {
                val dest = File(prefixDir, hive)
                ContainerLockManager.unlinkBeforeWrite(dest)
                if (ContainerLockManager.atomicCopy(src, dest)) {
                    if (hive == "system.reg") restoredSys = true
                }
            }
        }
        restoredSys && hasHealthyWin64SystemReg(prefixDir)
    }

    fun clearBrokenRegistryHivesOnly(prefixDir: File) {
        if (!prefixDir.isDirectory) return
        listOf("system.reg", "user.reg", "userdef.reg", ".update-timestamp").forEach { hive ->
            runCatching { File(prefixDir, hive).delete() }
        }
        runCatching {
            prefixDir.listFiles()?.forEach { f ->
                val lower = f.name.lowercase(Locale.ROOT)
                if (f.isFile && (lower.endsWith(".reg.tmp") || lower.endsWith(".reg.bak"))) {
                    f.delete()
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Verified 4-Tier GPU / Vulkan / Page-Size Fallback Chain
    // -------------------------------------------------------------------------

    fun probeHostPageSizeBytes(): Long {
        return runCatching {
            val sz = Os.sysconf(OsConstants._SC_PAGESIZE)
            if (sz > 0L) sz else 4096L
        }.getOrDefault(4096L)
    }

    fun verifyIcdJsonAndLibrary(
        icdPath: String?,
        extraSearchDirs: List<File> = emptyList()
    ): File? {
        if (icdPath.isNullOrBlank()) return null
        val icdFile = File(icdPath)
        if (!icdFile.isFile || icdFile.length() == 0L) return null
        return runCatching {
            val obj = JSONObject(icdFile.readText(StandardCharsets.UTF_8))
            val libPath = obj.optJSONObject("ICD")?.optString("library_path")?.trim().orEmpty()
            if (libPath.isEmpty()) return@runCatching null
            val libFile = if (libPath.startsWith("/")) {
                File(libPath)
            } else {
                File(icdFile.parentFile, libPath)
            }
            if (!isValidElfMagic(libFile)) return@runCatching null
            if (libFile.length() >= 64L) {
                val icdVal = VulkanLoaderManager.validateVulkanLoaderFile(
                    file = libFile,
                    searchDirs = extraSearchDirs,
                    rejectPrivateSystemDeps = false
                )
                if (!icdVal.isValid) return@runCatching null
            }
            icdFile
        }.getOrNull()
    }

    fun resolveVerifiedGpuStack(
        filesDir: File,
        nativeLibraryDir: String,
        config: WineContainerConfig,
        env: MutableMap<String, String>,
        forceSafeMode: Boolean = false,
        systemVulkanPath: String = "/system/lib64/libvulkan.so",
        onLog: (String, String) -> Unit = { _, _ -> },
        gpuCapabilitiesOverride: VulkanCapabilityProber.VulkanCapabilities? = null,
        context: Context? = null
    ): VerifiedGpuResolution {
        val pageSize = probeHostPageSizeBytes()
        val effectiveSource = config.effectiveGpuDriverSource()
        val wantsTurnip = effectiveSource == WineGpuDriverSource.BUNDLED_TURNIP_A8XX ||
            effectiveSource == WineGpuDriverSource.CUSTOM_TURNIP
        val wantsSoftware = effectiveSource == WineGpuDriverSource.LLVMPIPE_CPU
        val wantsWineD3d = config.dxWrapper == WineDxWrapperOption.WINED3D_OPENGL ||
            config.dxWrapper == WineDxWrapperOption.CNC_DDRAW

        fun prependLdDir(dir: File, excludeToken: String) {
            val currentLd = env["LD_LIBRARY_PATH"].orEmpty().split(':').filter { it.isNotBlank() }
            env["LD_LIBRARY_PATH"] = buildList {
                add(dir.absolutePath)
                currentLd.filterNot { it == dir.absolutePath || it.contains(excludeToken) }.forEach { add(it) }
            }.distinct().joinToString(":")
        }

        fun stripBox64EmulatedVulkan() {
            val emulated = env["BOX64_EMULATED_LIBS"] ?: return
            val filtered = emulated.split(':')
                .map { it.trim() }
                .filterNot { it.contains("libvulkan.so") }
                .filter { it.isNotEmpty() }
            if (filtered.isNotEmpty()) {
                env["BOX64_EMULATED_LIBS"] = filtered.joinToString(":")
            } else {
                env.remove("BOX64_EMULATED_LIBS")
            }
        }

        // Tier 4 forced: Software GL (explicit llvmpipe CPU mode)
        if (wantsSoftware) {
            env.remove("VK_ICD_FILENAMES")
            env.remove("VK_DRIVER_FILES")
            env.remove("BOX64_VULKAN")
            env["LIBGL_ALWAYS_SOFTWARE"] = "1"
            env["WINE_D3D_CONFIG"] = "renderer=gl"
            env["WINEDLLOVERRIDES"] = appendOverrideEntries(env["WINEDLLOVERRIDES"], WINED3D_BUILTIN_OVERRIDES)
            val logLine = "[WINE-VULKAN] tier=software_gl | loader=none | icd=software | pageSize=$pageSize"
            onLog("SYSTEM", logLine)
            return VerifiedGpuResolution(
                tier = VerifiedGpuTier.SOFTWARE_GL,
                loaderType = VulkanLoaderType.MISSING,
                loaderLib = null,
                loaderDir = null,
                icdJsonPath = null,
                pageSizeBytes = pageSize,
                isFallback = false,
                logLine = logLine
            )
        }

        // Tier 3 forced: Safe Mode or explicit WineD3D OpenGL
        if (forceSafeMode || wantsWineD3d) {
            env.remove("VK_ICD_FILENAMES")
            env.remove("VK_DRIVER_FILES")
            env["WINE_D3D_CONFIG"] = "renderer=gl"
            env["WINEDLLOVERRIDES"] = appendOverrideEntries(env["WINEDLLOVERRIDES"], WINED3D_BUILTIN_OVERRIDES)
            val reason = if (forceSafeMode) "safe_mode" else "dxWrapper=${config.dxWrapper.id}"
            val logLine = "[WINE-VULKAN] tier=wined3d_opengl | loader=none | icd=wined3d | reason=$reason | pageSize=$pageSize"
            onLog("SYSTEM", logLine)
            return VerifiedGpuResolution(
                tier = VerifiedGpuTier.WINED3D_OPENGL,
                loaderType = VulkanLoaderType.MISSING,
                loaderLib = null,
                loaderDir = null,
                icdJsonPath = null,
                pageSizeBytes = pageSize,
                isFallback = forceSafeMode,
                logLine = logLine
            )
        }

        // Apply universal 7-GPU Vulkan/BCn/DXVK/VKD3D quirk controls (Adreno 8xx/7xx/710-720/6xx, Mali, Xclipse, PowerVR, Maleoon)
        val gpuCaps = gpuCapabilitiesOverride ?: VulkanCapabilityProber.probeHostCapabilities(context)
        val useMesaRadvXclipse = env["SNAPVM_XCLIPSE_USE_MESA_RADV"] == "1"
        val adreno710TurnipOptIn = env["SNAPVM_ADRENO_710_TURNIP_OPT_IN"] == "1" ||
            effectiveSource == WineGpuDriverSource.CUSTOM_TURNIP
        val adreno7xxSsboOptIn = env["SNAPVM_ADRENO_7XX_SSBO_EMULATION"] == "1"
        val bcnPolicy = VulkanCapabilityProber.computeBcnWrapperPolicy(
            gpuFamily = gpuCaps.gpuFamily,
            useMesaRadvXclipse = useMesaRadvXclipse
        )
        VulkanCapabilityProber.applyUniversalGpuQuirksEnv(
            caps = gpuCaps,
            env = env,
            enableAdreno7xxSsboEmulation = adreno7xxSsboOptIn,
            useMesaRadvXclipse = useMesaRadvXclipse,
            enableAdreno710TurnipOptIn = adreno710TurnipOptIn
        )

        // Tier 1: Turnip Vulkan (STRICT: Khronos loader ELF + valid ICD JSON + valid ICD .so ELF + Adreno gen match)
        // NEVER load Turnip on Mali, Immortalis, Xclipse, PowerVR, Maleoon, or Unknown GPUs;
        // Adreno 710/720 defaults to System Vulkan unless opted into Mesa 26.1+ Turnip.
        val khronosLib = VulkanLoaderManager.findKhronosLoader(filesDir, nativeLibraryDir)
        val allowTurnipAttempt = wantsTurnip && (
            gpuCaps.gpuFamily != VulkanCapabilityProber.GpuFamily.ADRENO_710_720 || adreno710TurnipOptIn
        )
        if (allowTurnipAttempt) {
            val resolvedGpu = TurnipDriverManager.resolveVulkanIcdAndLdPaths(filesDir, nativeLibraryDir, config)
            val extraDriverDirs = buildList {
                resolvedGpu.extraLdLibraryPath
                    ?.split(':')
                    ?.filter { it.isNotBlank() }
                    ?.forEach { add(File(it)) }
                env["SNAPVM_GPU_DRIVER_EXTRA_LD_PATH"]
                    ?.split(':')
                    ?.filter { it.isNotBlank() }
                    ?.forEach { add(File(it)) }
                val sysrootLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
                if (sysrootLib.isDirectory) add(sysrootLib)
                if (nativeLibraryDir.isNotBlank()) {
                    val nat = File(nativeLibraryDir)
                    if (nat.isDirectory) add(nat)
                }
            }.distinctBy { it.absolutePath }
            val verifiedIcdFile = verifyIcdJsonAndLibrary(resolvedGpu.icdJsonPath, extraDriverDirs)
            val icdDiag = if (verifiedIcdFile == null && !resolvedGpu.icdJsonPath.isNullOrBlank()) {
                VulkanLoaderManager.validateIcdSharedLibrary(File(resolvedGpu.icdJsonPath), extraDriverDirs)
            } else {
                null
            }
            val driverPathHints = buildList {
                config.customTurnipDriverId?.let { add(it) }
                resolvedGpu.extraLdLibraryPath
                    ?.split(':')
                    ?.filter { it.isNotBlank() }
                    ?.forEach { add(File(it).name) }
            }.joinToString(" ")
            val driverGen = AdrenoToolsDriverManager.classifyDriverGeneration(
                resolvedGpu.driverDisplayName,
                driverPathHints,
                verifiedIcdFile?.name.orEmpty()
            )
            val genCompat = if (
                gpuCaps.gpuFamily == VulkanCapabilityProber.GpuFamily.UNKNOWN &&
                effectiveSource == WineGpuDriverSource.CUSTOM_TURNIP
            ) {
                AdrenoToolsDriverManager.CompatibilityCheck(true, driverGen, gpuCaps.gpuFamily, "Explicit custom Turnip driver")
            } else {
                AdrenoToolsDriverManager.checkCompatibility(driverGen, gpuCaps.gpuFamily)
            }

            if (khronosLib != null && isValidElfMagic(khronosLib) && verifiedIcdFile != null && genCompat.isCompatible) {
                val khronosDir = khronosLib.parentFile ?: VulkanLoaderManager.khronosLoaderDir(filesDir)
                resolvedGpu.extraLdLibraryPath
                    ?.split(':')
                    ?.map { it.trim() }
                    ?.filter { it.isNotBlank() }
                    ?.distinct()
                    ?.asReversed()
                    ?.forEach { extraPath ->
                        val extraDir = File(extraPath)
                        if (extraDir.isDirectory) {
                            prependLdDir(extraDir, "vulkan_system")
                        }
                    }
                if (!resolvedGpu.extraLdLibraryPath.isNullOrBlank()) {
                    env["SNAPVM_GPU_DRIVER_EXTRA_LD_PATH"] = resolvedGpu.extraLdLibraryPath
                }
                prependLdDir(khronosDir, "vulkan_system")
                env["VK_ICD_FILENAMES"] = verifiedIcdFile.absolutePath
                env["VK_DRIVER_FILES"] = verifiedIcdFile.absolutePath
                env.remove("PROTON_USE_WINED3D")
                if (env["WINE_D3D_CONFIG"] == "renderer=gl") {
                    env.remove("WINE_D3D_CONFIG")
                }
                env["BOX64_VULKAN"] = "1"
                stripBox64EmulatedVulkan()
                val logLine =
                    "[WINE-VULKAN] loader=khronos | tier=turnip | path=${khronosLib.absolutePath} | icd=${verifiedIcdFile.absolutePath} | gpu=${gpuCaps.gpuFamily.name} | pageSize=$pageSize | bcn=${bcnPolicy.summary}"
                onLog("SYSTEM", logLine)
                return VerifiedGpuResolution(
                    tier = VerifiedGpuTier.TURNIP_VULKAN,
                    loaderType = VulkanLoaderType.KHRONOS,
                    loaderLib = khronosLib,
                    loaderDir = khronosDir,
                    icdJsonPath = verifiedIcdFile.absolutePath,
                    pageSizeBytes = pageSize,
                    isFallback = false,
                    logLine = logLine
                )
            }
            if (khronosLib == null) {
                onLog(
                    "STDERR",
                    "[WINE-VULKAN] Khronos libvulkan.so.1 not downloaded yet; temporarily using system libvulkan.so.1 symlink (System Vulkan Wrapper)"
                )
            } else if (!genCompat.isCompatible) {
                onLog("SYSTEM", "[WINE-VULKAN] ${genCompat.reason} — stepping down to System Vulkan Wrapper.")
            } else {
                val icdReason = icdDiag?.reason ?: "missing or invalid ELF"
                onLog(
                    "SYSTEM",
                    "[WINE-VULKAN] Turnip ICD incomplete (khronos=true, icd=false: $icdReason) — stepping down cleanly to System Vulkan Wrapper"
                )
            }
        }

        // Tier 2: System Vulkan Wrapper / Direct
        // First validate systemVulkanPath; if Android namespace/ELF/16KB restrictions reject
        // vulkan_system/libvulkan.so.1, prefer Khronos Bionic loader + verified OEM vendor ICD JSON
        // (if present), otherwise cleanly step down to WINED3D_OPENGL so Wine never spams
        // "Failed to load libvulkan.so.1".
        stripTurnipPathsFromLdLibraryPath(env)
        env.remove("VK_ICD_FILENAMES")
        env.remove("VK_DRIVER_FILES")

        fun tryResolveBionicWrapperTier2c(): VerifiedGpuResolution? {
            val wrapperCandidates = listOfNotNull(
                File(filesDir, "bionic_arm64_sysroot/usr/lib/libvulkan_wrapper.so"),
                if (nativeLibraryDir.isNotBlank()) File(nativeLibraryDir, "libvulkan_wrapper.so") else null
            )
            val bionicWrapperLib = wrapperCandidates.firstOrNull { it.isFile && isValidElfMagic(it) } ?: return null
            if (khronosLib == null || !isValidElfMagic(khronosLib)) return null
            val wrapperDir = bionicWrapperLib.parentFile ?: File(filesDir, "bionic_arm64_sysroot/usr/lib")
            val khronosDir = khronosLib.parentFile ?: VulkanLoaderManager.khronosLoaderDir(filesDir)
            val wrapperIcdFile = File(filesDir, "bionic_arm64_sysroot/usr/share/vulkan/icd.d/snapvm_vulkan_wrapper_icd.json")
            val wrapperImplicitLayerFile = File(filesDir, "bionic_arm64_sysroot/usr/share/vulkan/implicit_layer.d/snapvm_vulkan_wrapper_layer.json")
            runCatching {
                wrapperIcdFile.parentFile?.mkdirs()
                wrapperIcdFile.writeText(
                    """{"file_format_version":"1.0.0","ICD":{"library_path":"${bionicWrapperLib.absolutePath}","api_version":"1.3.0"}}"""
                )
                wrapperImplicitLayerFile.parentFile?.mkdirs()
                wrapperImplicitLayerFile.writeText(
                    """
                    {
                      "file_format_version": "1.0.0",
                      "layer": {
                        "name": "VK_LAYER_SNAPVM_bionic_wrapper",
                        "type": "GLOBAL",
                        "library_path": "${bionicWrapperLib.absolutePath}",
                        "api_version": "1.3.0",
                        "implementation_version": "1",
                        "description": "SnapVM Bionic Vulkan Wrapper & BCn Emulation Layer",
                        "disable_environment": { "DISABLE_SNAPVM_VK_WRAPPER_LAYER": "1" }
                      }
                    }
                    """.trimIndent() + "\n"
                )
            }
            if (!wrapperIcdFile.isFile) return null
            prependLdDir(wrapperDir, "vulkan_system")
            if (khronosDir.absolutePath != wrapperDir.absolutePath) {
                prependLdDir(khronosDir, "vulkan_system")
            }
            env["VK_ICD_FILENAMES"] = wrapperIcdFile.absolutePath
            env["VK_DRIVER_FILES"] = wrapperIcdFile.absolutePath
            wrapperImplicitLayerFile.parentFile?.absolutePath?.let { layerDir ->
                env["VK_ADD_IMPLICIT_LAYER_PATH"] = layerDir
            }
            env["BOX64_VULKAN"] = "1"
            env.remove("PROTON_USE_WINED3D")
            if (env["WINE_D3D_CONFIG"] == "renderer=gl") {
                env.remove("WINE_D3D_CONFIG")
            }
            stripBox64EmulatedVulkan()
            val logLine =
                "[WINE-VULKAN] loader=khronos | tier=system_vulkan_wrapper | wrapper=${bionicWrapperLib.name} | icd=${wrapperIcdFile.absolutePath} | gpu=${gpuCaps.gpuFamily.name} | pageSize=$pageSize | bcn=${bcnPolicy.summary}"
            onLog("SYSTEM", logLine)
            return VerifiedGpuResolution(
                tier = VerifiedGpuTier.SYSTEM_VULKAN_WRAPPER,
                loaderType = VulkanLoaderType.KHRONOS,
                loaderLib = khronosLib,
                loaderDir = khronosDir,
                icdJsonPath = wrapperIcdFile.absolutePath,
                pageSizeBytes = pageSize,
                isFallback = wantsTurnip,
                logLine = logLine
            )
        }

        // On Mali/Immortalis/Xclipse/PowerVR GPUs needing BCn decoding, prefer bundled Tier 2c
        // `libvulkan_wrapper.so` + Khronos loader FIRST out of the box (no external downloads)
        // before raw system/OEM Vulkan, while preserving Adreno Turnip + libadrenotools.so above.
        if (gpuCaps.gpuFamily.needsSoftwareBcn) {
            tryResolveBionicWrapperTier2c()?.let { return it }
        }

        val sysLib = VulkanLoaderManager.ensureSystemLoader(filesDir, systemVulkanPath)
        if (sysLib != null) {
            val sysDir = sysLib.parentFile ?: VulkanLoaderManager.systemLoaderDir(filesDir)
            prependLdDir(sysDir, "vulkan_khronos")
            env["BOX64_VULKAN"] = "1"
            stripBox64EmulatedVulkan()
            val useWrapperTier = config.graphicsDriver == WineGraphicsDriverOption.VORTEK_UNIVERSAL ||
                gpuCaps.gpuFamily.needsSoftwareBcn ||
                gpuCaps.gpuFamily == VulkanCapabilityProber.GpuFamily.ADRENO_8XX
            val resolvedTier = if (useWrapperTier) {
                VerifiedGpuTier.SYSTEM_VULKAN_WRAPPER
            } else {
                VerifiedGpuTier.SYSTEM_VULKAN
            }
            val tierTag = if (useWrapperTier) "system_vulkan_wrapper" else "system_vulkan"
            val logLine =
                "[WINE-VULKAN] loader=system | tier=$tierTag | path=${sysLib.absolutePath} | icd=system | gpu=${gpuCaps.gpuFamily.name} | pageSize=$pageSize | bcn=${bcnPolicy.summary}"
            onLog("SYSTEM", logLine)
            return VerifiedGpuResolution(
                tier = resolvedTier,
                loaderType = VulkanLoaderType.SYSTEM,
                loaderLib = sysLib,
                loaderDir = sysDir,
                icdJsonPath = null,
                pageSizeBytes = pageSize,
                isFallback = wantsTurnip,
                logLine = logLine
            )
        }

        // Tier 2b: If systemVulkanPath failed validation (e.g. Android linker-namespace private DT_NEEDED),
        // use validated Khronos Bionic loader paired with a verified OEM vendor ICD JSON if available.
        if (khronosLib != null && isValidElfMagic(khronosLib)) {
            val vendorOemIcd = VulkanLoaderManager.ensureVendorOemIcdJson(filesDir)
            if (vendorOemIcd != null) {
                val khronosDir = khronosLib.parentFile ?: VulkanLoaderManager.khronosLoaderDir(filesDir)
                prependLdDir(khronosDir, "vulkan_system")
                env["VK_ICD_FILENAMES"] = vendorOemIcd.absolutePath
                env["VK_DRIVER_FILES"] = vendorOemIcd.absolutePath
                env.remove("PROTON_USE_WINED3D")
                if (env["WINE_D3D_CONFIG"] == "renderer=gl") {
                    env.remove("WINE_D3D_CONFIG")
                }
                env["BOX64_VULKAN"] = "1"
                stripBox64EmulatedVulkan()
                val logLine =
                    "[WINE-VULKAN] loader=khronos | tier=system_vulkan_wrapper | path=${khronosLib.absolutePath} | icd=${vendorOemIcd.absolutePath} | gpu=${gpuCaps.gpuFamily.name} | pageSize=$pageSize | bcn=${bcnPolicy.summary}"
                onLog("SYSTEM", logLine)
                return VerifiedGpuResolution(
                    tier = VerifiedGpuTier.SYSTEM_VULKAN_WRAPPER,
                    loaderType = VulkanLoaderType.KHRONOS,
                    loaderLib = khronosLib,
                    loaderDir = khronosDir,
                    icdJsonPath = vendorOemIcd.absolutePath,
                    pageSizeBytes = pageSize,
                    isFallback = wantsTurnip,
                    logLine = logLine
                )
            }
        }

        // Tier 2c fallback for non-needsSoftwareBcn GPUs when system & vendor OEM ICDs are absent
        tryResolveBionicWrapperTier2c()?.let { return it }

        // Tier 4 fallback: WineD3D OpenGL when no valid Vulkan loader/ICD can be staged
        env.remove("BOX64_VULKAN")
        env.remove("VK_ICD_FILENAMES")
        env.remove("VK_DRIVER_FILES")
        env["PROTON_USE_WINED3D"] = "1"
        env["WINE_D3D_CONFIG"] = "renderer=gl"
        env["WINEDLLOVERRIDES"] = appendOverrideEntries(env["WINEDLLOVERRIDES"], WINED3D_BUILTIN_OVERRIDES)
        val logLine = "[WINE-VULKAN] loader=none | tier=wined3d_opengl | icd=wined3d_fallback | reason=no_valid_libvulkan | gpu=${gpuCaps.gpuFamily.name} | pageSize=$pageSize"
        onLog("SYSTEM", logLine)
        return VerifiedGpuResolution(
            tier = VerifiedGpuTier.WINED3D_OPENGL,
            loaderType = VulkanLoaderType.MISSING,
            loaderLib = null,
            loaderDir = null,
            icdJsonPath = null,
            pageSizeBytes = pageSize,
            isFallback = true,
            logLine = logLine
        )
    }

    fun applyOptionalVulkanValidationLayers(
        env: MutableMap<String, String>,
        filesDir: File,
        cacheDir: File,
        tag: String,
        useVvl: Boolean = env["USE_VVL"] == "1",
        onLog: (String, String) -> Unit = { _, _ -> }
    ): File? {
        if (!useVvl) return null
        val layerCandidates = listOf(
            File(filesDir, "bionic_arm64_sysroot/usr/lib/libVkLayer_khronos_validation.so"),
            File(filesDir, "bionic_arm64_sysroot/usr/share/vulkan/explicit_layer.d/libVkLayer_khronos_validation.so")
        )
        val layerSo = layerCandidates.firstOrNull { it.isFile && isValidElfMagic(it) }
        if (layerSo == null) {
            onLog("SYSTEM", "[WINE-VVL] USE_VVL=1 requested, but libVkLayer_khronos_validation.so is not installed — download the optional Vulkan Validation Layers pack.")
            return null
        }
        val safeTag = tag.replace(Regex("[^a-zA-Z0-9_-]+"), "_").ifBlank { "wine" }
        val logFile = File(File(cacheDir, "vvl_logs").apply { mkdirs() }, "vvl_${safeTag}.txt")
        val layerDir = layerSo.parentFile ?: File(filesDir, "bionic_arm64_sysroot/usr/lib")
        env["USE_VVL"] = "1"
        env["VK_LAYER_PATH"] = layerDir.absolutePath
        env["VK_INSTANCE_LAYERS"] = "VK_LAYER_KHRONOS_validation"
        env["VK_LAYER_ENABLES"] = "VK_VALIDATION_FEATURE_ENABLE_BEST_PRACTICES_EXT"
        env["VK_LOADER_DEBUG"] = "error,warn"
        env["VK_EXT_DEBUG_UTILS_LOG_FILE"] = logFile.absolutePath
        onLog("SYSTEM", "[WINE-VVL] Enabled Khronos validation layer -> trace=${logFile.absolutePath}")
        return logFile
    }

    // -------------------------------------------------------------------------
    // 4. PE Architecture Guard & Host Path Resolution
    // -------------------------------------------------------------------------

    fun inspectPeMachine(file: File?): Int? {
        if (file == null || !file.isFile || file.length() < 64L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
                if (b0 != 'M'.code || b1 != 'Z'.code) return@use null
                raf.seek(0x3CL)
                val l0 = raf.read()
                val l1 = raf.read()
                val l2 = raf.read()
                val l3 = raf.read()
                if (l0 < 0 || l1 < 0 || l2 < 0 || l3 < 0) return@use null
                val peOffset = (l0 and 0xFF) or
                    ((l1 and 0xFF) shl 8) or
                    ((l2 and 0xFF) shl 16) or
                    ((l3 and 0xFF) shl 24)
                if (peOffset < 0 || peOffset.toLong() + 6L > file.length()) return@use null
                raf.seek(peOffset.toLong())
                val p0 = raf.read()
                val p1 = raf.read()
                val p2 = raf.read()
                val p3 = raf.read()
                if (p0 != 'P'.code || p1 != 'E'.code || p2 != 0 || p3 != 0) return@use null
                val m0 = raf.read()
                val m1 = raf.read()
                if (m0 < 0 || m1 < 0) return@use null
                (m0 and 0xFF) or ((m1 and 0xFF) shl 8)
            }
        }.getOrNull()
    }

    fun isArm64WindowsPe(file: File?): Boolean = inspectPeMachine(file) == PE_MACHINE_ARM64

    fun resolveGuestPathToHostFile(guestCommandOrPath: String, prefixDir: File): File? {
        val tokens = WineFileExtensionRegistry.splitCommandLineTokens(guestCommandOrPath)
        val firstToken = tokens.firstOrNull()?.trim()?.removeSurrounding("\"")
            ?: guestCommandOrPath.trim().removeSurrounding("\"")
        if (firstToken.isEmpty()) return null

        val candidatePath = when {
            firstToken.equals("msiexec", ignoreCase = true) || firstToken.equals("msiexec.exe", ignoreCase = true) -> {
                tokens.firstOrNull { it.endsWith(".msi", ignoreCase = true) || it.endsWith(".msp", ignoreCase = true) }
                    ?.removeSurrounding("\"") ?: firstToken
            }
            firstToken.equals("cmd", ignoreCase = true) || firstToken.equals("cmd.exe", ignoreCase = true) -> {
                tokens.lastOrNull { it.endsWith(".exe", ignoreCase = true) || it.endsWith(".bat", ignoreCase = true) }
                    ?.removeSurrounding("\"") ?: return null
            }
            else -> firstToken
        }

        val normalized = candidatePath.replace('\\', '/')
        val driveC = File(prefixDir, "drive_c")
        val resolved = when {
            normalized.startsWith("C:/", ignoreCase = true) -> File(driveC, normalized.substring(3))
            normalized.startsWith("E:/", ignoreCase = true) -> File(File(driveC, "SnapVM_Apps"), normalized.substring(3))
            normalized.startsWith("Z:/", ignoreCase = true) -> File("/" + normalized.substring(3))
            normalized.startsWith("/") -> File(normalized)
            else -> {
                listOf(
                    File(driveC, "windows/system32/$normalized"),
                    File(driveC, "windows/syswow64/$normalized"),
                    File(driveC, "SnapVM_Apps/$normalized")
                ).firstOrNull { it.isFile }
            }
        }
        return resolved?.takeIf { it.exists() }
    }

    // -------------------------------------------------------------------------
    // 5. GStreamer Guard & Override Merging
    // -------------------------------------------------------------------------

    fun hasNativeGstreamerLibs(filesDir: File, nativeLibraryDir: String = ""): Boolean {
        val dirs = buildList {
            add(File(filesDir, "bionic_arm64_sysroot/usr/lib"))
            add(File(filesDir, "bionic_arm64_sysroot/lib"))
            add(File(filesDir, "custom_so/arm64_bionic"))
            if (nativeLibraryDir.isNotBlank()) add(File(nativeLibraryDir))
        }
        fun existsPrefix(prefix: String): Boolean = dirs.any { dir ->
            dir.isDirectory && dir.listFiles()?.any { f ->
                f.name.startsWith(prefix, ignoreCase = true) && f.length() > 0L
            } == true
        }
        return existsPrefix("libgstreamer-1.0.so") && existsPrefix("libgstvideo-1.0.so")
    }

    fun appendOverrideEntries(existing: String?, entries: String): String {
        val ordered = LinkedHashMap<String, String>()
        fun absorb(raw: String?) {
            if (raw.isNullOrBlank()) return
            raw.split(';').forEach { part ->
                val trimmed = part.trim()
                if (trimmed.isEmpty()) return@forEach
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val keys = trimmed.substring(0, eq).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    val mode = trimmed.substring(eq + 1).trim()
                    keys.forEach { k -> ordered[k.lowercase(Locale.ROOT)] = mode }
                }
            }
        }
        absorb(existing)
        absorb(entries)
        return ordered.entries.joinToString(";") { (k, v) -> "$k=$v" }
    }

    // -------------------------------------------------------------------------
    // 6. Smart App Exit / Crash Diagnosis
    // -------------------------------------------------------------------------

    fun diagnoseAppExit(
        exeName: String,
        exitCode: Int,
        peMachine: Int? = null,
        lastErrLine: String? = null,
        missingDllName: String? = null,
        activeGpuTier: VerifiedGpuTier? = null
    ): AppCrashDiagnosis {
        val cleanExe = exeName.replace('\\', '/').substringAfterLast('/').ifBlank { "App" }
        val cleanErr = lastErrLine?.trim()?.take(180)?.takeIf { it.isNotEmpty() }

        if (peMachine == PE_MACHINE_ARM64) {
            return AppCrashDiagnosis(
                category = CrashDiagnosisCategory.ARM64_PE,
                title = "Wrong CPU Architecture ($cleanExe)",
                message = "ARM64 Windows apps cannot run under x64 Wine/Box64. Download the x64 or x86 version.",
                primaryActionLabel = null,
                secondaryActionLabel = null
            )
        }

        if (exitCode == 53 || !missingDllName.isNullOrBlank()) {
            val cleanMissing = missingDllName?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanMissing != null) {
                if (ExePreflightAutoDetector.isAppPrivateOrWildcardDll(cleanMissing)) {
                    return AppCrashDiagnosis(
                        category = CrashDiagnosisCategory.MISSING_DLL,
                        title = "App-Private Library Missing ($cleanMissing)",
                        message = "$cleanExe could not load bundled library $cleanMissing (code $exitCode). Keep the app's versioned folder intact or import $cleanMissing.",
                        primaryActionLabel = "Import .dll",
                        secondaryActionLabel = "Safe Mode",
                        missingDllName = cleanMissing
                    )
                }
                val resolvedFix = WineMissingDllDetector.buildDetectedMissingDll(cleanMissing, cleanExe)
                val primaryLabel = if (resolvedFix.softwarePackageId != null) {
                    resolvedFix.actionLabel
                } else {
                    "Import .dll"
                }
                val secondaryLabel = if (resolvedFix.softwarePackageId != null) "Import .dll" else "Safe Mode"
                return AppCrashDiagnosis(
                    category = CrashDiagnosisCategory.MISSING_DLL,
                    title = "Missing Windows DLL ($cleanMissing)",
                    message = "$cleanExe could not load $cleanMissing (code $exitCode). ${resolvedFix.description}",
                    primaryActionLabel = primaryLabel,
                    secondaryActionLabel = secondaryLabel,
                    missingDllName = cleanMissing
                )
            }
            return AppCrashDiagnosis(
                category = CrashDiagnosisCategory.MISSING_DLL,
                title = "Missing Windows DLL ($cleanExe)",
                message = "$cleanExe could not load a runtime library (code $exitCode).",
                primaryActionLabel = "Install VC++ x64",
                secondaryActionLabel = "Import .dll",
                missingDllName = null
            )
        }

        if (exitCode == 84) {
            return AppCrashDiagnosis(
                category = CrashDiagnosisCategory.WOW64_INSTALLER,
                title = "Installer Not Supported Under WoW64 (Code 84)",
                message = "$cleanExe failed under WoW64 installer bootstrap. Use Built-in Wine Mono / VC++ x64 instead.",
                primaryActionLabel = "Install VC++ x64",
                secondaryActionLabel = "Wine Mono"
            )
        }

        val localDoctorDiag = SnapVmLocalDoctor.diagnoseAppCrash(
            exeName = cleanExe,
            exitCode = exitCode,
            logLines = listOfNotNull(cleanErr),
            peMachine = peMachine,
            missingDllName = missingDllName,
            activeGpuTier = activeGpuTier
        )
        if (localDoctorDiag != null) {
            when (localDoctorDiag.ruleId) {
                SnapVmLocalDoctor.LocalDoctorRuleId.ANDROID_39BIT_MEMORY_LIMIT -> {
                    return AppCrashDiagnosis(
                        category = CrashDiagnosisCategory.MEMORY_39BIT_LIMIT,
                        title = localDoctorDiag.title,
                        message = localDoctorDiag.summary,
                        primaryActionLabel = localDoctorDiag.fixActionLabel,
                        secondaryActionLabel = "Copy Log",
                        lastErrLine = localDoctorDiag.matchedLogLine ?: cleanErr
                    )
                }
                SnapVmLocalDoctor.LocalDoctorRuleId.DOTNET_MONO_MISSING -> {
                    return AppCrashDiagnosis(
                        category = CrashDiagnosisCategory.MISSING_DLL,
                        title = localDoctorDiag.title,
                        message = localDoctorDiag.summary,
                        primaryActionLabel = "Wine Mono",
                        secondaryActionLabel = "Copy Log",
                        missingDllName = "mscoree.dll",
                        lastErrLine = localDoctorDiag.matchedLogLine ?: cleanErr
                    )
                }
                SnapVmLocalDoctor.LocalDoctorRuleId.GSTREAMER_VIDEO_DECODER,
                SnapVmLocalDoctor.LocalDoctorRuleId.GECKO_SANDBOX_CRASH -> {
                    return AppCrashDiagnosis(
                        category = CrashDiagnosisCategory.GENERIC_CRASH,
                        title = localDoctorDiag.title,
                        message = localDoctorDiag.summary,
                        primaryActionLabel = "Safe Mode",
                        secondaryActionLabel = "Copy Log",
                        lastErrLine = localDoctorDiag.matchedLogLine ?: cleanErr
                    )
                }
                else -> Unit
            }
        }

        val errLow = cleanErr?.lowercase(Locale.ROOT).orEmpty()
        val isVulkanOrDxFail = errLow.contains("vulkan") ||
            errLow.contains("vkcreate") ||
            errLow.contains("dxvk") ||
            errLow.contains("d3d11") ||
            errLow.contains("icd=none") ||
            (activeGpuTier == VerifiedGpuTier.TURNIP_VULKAN && (errLow.contains("dri") || errLow.contains("turnip")))
        if (isVulkanOrDxFail) {
            return AppCrashDiagnosis(
                category = CrashDiagnosisCategory.VULKAN_INIT,
                title = "Vulkan Driver Not Active",
                message = cleanErr ?: "$cleanExe failed to initialize Vulkan/Direct3D.",
                primaryActionLabel = "Switch to WineD3D OpenGL",
                secondaryActionLabel = "Copy Log",
                lastErrLine = cleanErr
            )
        }

        return AppCrashDiagnosis(
            category = CrashDiagnosisCategory.GENERIC_CRASH,
            title = "$cleanExe exited (code $exitCode)",
            message = cleanErr ?: "Process exited unexpectedly with code $exitCode.",
            primaryActionLabel = "Safe Mode",
            secondaryActionLabel = "Copy Log",
            lastErrLine = cleanErr
        )
    }

    data class WineLoaderAuditInfo(
        val wineArch: String,
        val wine64Arch: String,
        val preloaderExists: Boolean,
        val wineLoaderPath: String,
        val wrappedWithBox64: Boolean,
        val logLine: String
    )

    fun auditWineLoader(wineRoot: File?): WineLoaderAuditInfo {
        if (wineRoot == null || !wineRoot.isDirectory) {
            return WineLoaderAuditInfo("UNKNOWN", "UNKNOWN", false, "", false, "[WINE-LOADER-AUDIT] wineArch=UNKNOWN wine64Arch=UNKNOWN preloader=false WINELOADER=none wrappedWithBox64=false")
        }
        val wineBin = File(wineRoot, "bin/wine")
        val wine64Bin = File(wineRoot, "bin/wine64")
        val preloader = File(wineRoot, "bin/wine-preloader")
        val wineMachine = getElfMachine(wineBin)
        val wine64Machine = getElfMachine(wine64Bin)

        val archStr = when (wineMachine) {
            ELF_MACHINE_AARCH64 -> "ARM64"
            ELF_MACHINE_X86_64 -> "x86_64"
            else -> if (wineBin.exists() && wineBin.readText().startsWith("#!")) "SCRIPT" else "UNKNOWN"
        }
        val arch64Str = when (wine64Machine) {
            ELF_MACHINE_AARCH64 -> "ARM64"
            ELF_MACHINE_X86_64 -> "x86_64"
            else -> if (wine64Bin.exists() && wine64Bin.readText().startsWith("#!")) "SCRIPT" else "NONE"
        }
        val hasPreloader = preloader.exists()
        val resolvedLoader = resolveWineBinary(wineRoot)
        val loaderPath = (resolvedLoader ?: (if (wine64Bin.exists()) wine64Bin else wineBin)).absolutePath
        val isArm64 = wineMachine == ELF_MACHINE_AARCH64 || archStr == "ARM64"
        val wrapped = !isArm64

        val log = "[WINE-LOADER-AUDIT] wineArch=$archStr wine64Arch=$arch64Str preloader=$hasPreloader WINELOADER=$loaderPath wrappedWithBox64=$wrapped"
        return WineLoaderAuditInfo(archStr, arch64Str, hasPreloader, loaderPath, wrapped, log)
    }

    data class WineArchiveArchReport(
        val effectiveArch: String,
        val binWineMachine: Int,
        val binWine64Machine: Int,
        val hasX64Dirs: Boolean,
        val hasArm64Dirs: Boolean,
        val profileArch: String,
        val summary: String
    )

    /**
     * Inspects a staged Wine/Proton rootfs holistically (`profile.json`, `bin/wine`, `bin/wine64`,
     * and `lib{,64}/wine/{x86_64,aarch64,arm64ec}-{unix,windows}` directories) so x86_64 `.wcp`
     * packs carrying an ARM64 launcher wrapper are never falsely rejected as ARM64-only builds.
     */
    fun inspectWineArchiveArch(wineRoot: File, profileJsonText: String? = null): WineArchiveArchReport {
        val wineBin = File(wineRoot, "bin/wine")
        val wine64Bin = File(wineRoot, "bin/wine64")
        val mWine = getElfMachine(wineBin)
        val mWine64 = getElfMachine(wine64Bin)

        val archSubdirs = listOf(
            File(wineRoot, "lib/wine"),
            File(wineRoot, "lib64/wine")
        ).filter { it.isDirectory }
            .flatMap { it.listFiles()?.filter { c -> c.isDirectory }.orEmpty() }
            .map { it.name.lowercase() }
            .toSet()

        val hasX64Dirs = archSubdirs.any { it == "x86_64-unix" || it == "x86_64-windows" }
        val hasArm64Dirs = archSubdirs.any {
            it == "aarch64-unix" || it == "aarch64-windows" ||
                it == "arm64ec-unix" || it == "arm64ec-windows" ||
                it.contains("arm64ec")
        }

        val profileArch = profileJsonText?.let { raw ->
            Regex(""""(?:arch|architecture|type)"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
                .findAll(raw)
                .map { it.groupValues[1].trim() }
                .firstOrNull {
                    it.contains("x86_64", ignoreCase = true) ||
                        it.contains("amd64", ignoreCase = true) ||
                        it.contains("arm64", ignoreCase = true) ||
                        it.contains("aarch64", ignoreCase = true)
                }
        }.orEmpty()

        val effectiveArch = when {
            mWine64 == ELF_MACHINE_X86_64 && hasX64Dirs -> "x86_64"
            mWine == ELF_MACHINE_X86_64 && !hasArm64Dirs -> "x86_64"
            hasX64Dirs && !hasArm64Dirs -> "x86_64"
            mWine == ELF_MACHINE_AARCH64 && hasArm64Dirs -> "ARM64"
            mWine64 == ELF_MACHINE_AARCH64 && hasArm64Dirs -> "ARM64"
            hasArm64Dirs && !hasX64Dirs -> "ARM64"
            mWine == ELF_MACHINE_AARCH64 && mWine64 != ELF_MACHINE_X86_64 -> "ARM64"
            mWine == ELF_MACHINE_X86_64 -> "x86_64"
            mWine64 == ELF_MACHINE_X86_64 -> "x86_64"
            profileArch.contains("arm64", ignoreCase = true) || profileArch.contains("aarch64", ignoreCase = true) -> "ARM64"
            profileArch.contains("x86_64", ignoreCase = true) || profileArch.contains("amd64", ignoreCase = true) -> "x86_64"
            else -> "UNKNOWN"
        }

        val summary = "[WINE-ARCH-AUDIT] effectiveArch=$effectiveArch binWine=${getElfMachineName(mWine)} binWine64=${getElfMachineName(mWine64)} hasX64Dirs=$hasX64Dirs hasArm64Dirs=$hasArm64Dirs profileArch=${profileArch.ifBlank { "none" }}"
        return WineArchiveArchReport(
            effectiveArch = effectiveArch,
            binWineMachine = mWine,
            binWine64Machine = mWine64,
            hasX64Dirs = hasX64Dirs,
            hasArm64Dirs = hasArm64Dirs,
            profileArch = profileArch,
            summary = summary
        )
    }

    fun getElfMachineName(machine: Int): String = when (machine) {
        ELF_MACHINE_AARCH64 -> "ARM64"
        ELF_MACHINE_X86_64 -> "x86_64"
        else -> "UNKNOWN (0x${Integer.toHexString(machine)})"
    }

    /**
     * Strictly strips Turnip / AdrenoTools library paths from `LD_LIBRARY_PATH`, `BOX64_LD_LIBRARY_PATH`,
     * and `SNAPVM_GPU_DRIVER_EXTRA_LD_PATH` so non-Adreno GPUs (Mali / Immortalis / Xclipse / PowerVR)
     * never load Adreno Vulkan/Turnip `.so` files.
     */
    fun stripTurnipPathsFromLdLibraryPath(env: MutableMap<String, String>) {
        fun cleanPathList(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val kept = raw.split(':')
                .map { it.trim() }
                .filter { segment ->
                    segment.isNotEmpty() &&
                        !segment.contains("turnip", ignoreCase = true) &&
                        !segment.contains("adrenotools", ignoreCase = true)
                }
            return kept.takeIf { it.isNotEmpty() }?.joinToString(":")
        }

        listOf("LD_LIBRARY_PATH", "BOX64_LD_LIBRARY_PATH", "SNAPVM_GPU_DRIVER_EXTRA_LD_PATH").forEach { key ->
            val current = env[key] ?: return@forEach
            val cleaned = cleanPathList(current)
            if (cleaned == null) {
                env.remove(key)
            } else {
                env[key] = cleaned
            }
        }
    }
}

