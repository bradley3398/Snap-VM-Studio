package com.ruralerides.snapvm.engine

import android.system.Os
import android.system.OsConstants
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

    data class PrefixMeta(
        val runtimeId: String,
        val wineVersion: String,
        val box64Version: String,
        val schemaVersion: Int = META_SCHEMA_VERSION,
        val updatedAtEpochSec: Long = System.currentTimeMillis() / 1000L
    )

    enum class VerifiedGpuTier(
        val chipLabel: String,
        val dxChipLabel: String
    ) {
        TURNIP_VULKAN("Turnip Vulkan", "DXVK"),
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

    fun isValidElfMagic(file: File?): Boolean {
        if (file == null || !file.isFile || file.length() < 4L) return false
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

    fun resolveWineBinary(wineRoot: File?): File? {
        if (wineRoot == null || !wineRoot.isDirectory) return null
        val candidates = listOf(
            File(wineRoot, "bin/wine"),
            File(wineRoot, "bin/wine64")
        )
        for (candidate in candidates) {
            if (isValidElfMagic(candidate)) {
                runCatching { candidate.setExecutable(true, false) }
                return candidate
            }
        }
        return null
    }

    fun resolveWineserverBinary(wineRoot: File?): File? {
        if (wineRoot == null || !wineRoot.isDirectory) return null
        val candidates = listOf(
            File(wineRoot, "bin/wineserver"),
            File(wineRoot, "bin/wineserver.elf")
        )
        for (candidate in candidates) {
            if (isValidElfMagic(candidate)) {
                runCatching { candidate.setExecutable(true, false) }
                return candidate
            }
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
                updatedAtEpochSec = obj.optLong("updatedAtEpochSec", 0L)
            )
        }.getOrNull()
    }

    fun writePrefixMeta(prefixDir: File, meta: PrefixMeta): Boolean {
        return runCatching {
            if (!prefixDir.exists()) prefixDir.mkdirs()
            val obj = JSONObject().apply {
                put("runtimeId", meta.runtimeId)
                put("wineVersion", meta.wineVersion)
                put("box64Version", meta.box64Version)
                put("schemaVersion", META_SCHEMA_VERSION)
                put("updatedAtEpochSec", meta.updatedAtEpochSec)
            }
            File(prefixDir, META_FILE_NAME).writeText(obj.toString(2), StandardCharsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    fun detectWineVersionLabel(wineRoot: File?): String {
        if (wineRoot == null) return "unknown"
        val name = wineRoot.name
        val versionRegex = Regex("""(\d+\.\d+(?:\.\d+)?)""")
        return versionRegex.find(name)?.groupValues?.getOrNull(1)?.let { "wine-$it" } ?: name
    }

    fun snapshotRegBackup(prefixDir: File): File? {
        if (!hasHealthyWin64SystemReg(prefixDir)) return null
        val backupsRoot = File(prefixDir, REG_BACKUPS_DIR_NAME).apply { mkdirs() }
        val stamp = "${System.currentTimeMillis()}_${System.nanoTime() % 100_000L}"
        val destDir = File(backupsRoot, "ckpt_$stamp").apply { mkdirs() }
        var copiedAny = false
        listOf("system.reg", "user.reg", "userdef.reg").forEach { hive ->
            val src = File(prefixDir, hive)
            if (src.isFile && src.length() > 0L) {
                runCatching {
                    src.copyTo(File(destDir, hive), overwrite = true)
                    copiedAny = true
                }
            }
        }
        if (!copiedAny) {
            runCatching { destDir.deleteRecursively() }
            return null
        }
        // Keep only the 5 newest backups
        val allDirs = backupsRoot.listFiles()
            ?.filter { it.isDirectory && File(it, "system.reg").isFile }
            ?.sortedByDescending { it.name }
            .orEmpty()
        allDirs.drop(MAX_REG_BACKUPS).forEach { stale ->
            runCatching { stale.deleteRecursively() }
        }
        return destDir
    }

    fun restoreLatestHealthyRegBackup(prefixDir: File): Boolean {
        val backupsRoot = File(prefixDir, REG_BACKUPS_DIR_NAME)
        if (!backupsRoot.isDirectory) return false
        val candidates = backupsRoot.listFiles()
            ?.filter { it.isDirectory && hasHealthyWin64SystemReg(it) }
            ?.sortedByDescending { it.name }
            .orEmpty()
        val latest = candidates.firstOrNull() ?: return false
        var restoredSys = false
        listOf("system.reg", "user.reg", "userdef.reg").forEach { hive ->
            val src = File(latest, hive)
            if (src.isFile && src.length() > 0L) {
                runCatching {
                    src.copyTo(File(prefixDir, hive), overwrite = true)
                    if (hive == "system.reg") restoredSys = true
                }
            }
        }
        return restoredSys && hasHealthyWin64SystemReg(prefixDir)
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

    fun verifyIcdJsonAndLibrary(icdPath: String?): File? {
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
            if (isValidElfMagic(libFile)) icdFile else null
        }.getOrNull()
    }

    fun resolveVerifiedGpuStack(
        filesDir: File,
        nativeLibraryDir: String,
        config: WineContainerConfig,
        env: MutableMap<String, String>,
        forceSafeMode: Boolean = false,
        systemVulkanPath: String = "/system/lib64/libvulkan.so",
        onLog: (String, String) -> Unit = { _, _ -> }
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
            val logLine = "[WINE-VULKAN] tier=wined3d_opengl | loader=none | icd=wined3d | pageSize=$pageSize"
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

        // Tier 1: Turnip Vulkan (STRICT: Khronos loader ELF + valid ICD JSON + valid ICD .so ELF)
        if (wantsTurnip) {
            val khronosLib = VulkanLoaderManager.findKhronosLoader(filesDir)
            val resolvedGpu = TurnipDriverManager.resolveVulkanIcdAndLdPaths(filesDir, nativeLibraryDir, config)
            val verifiedIcdFile = verifyIcdJsonAndLibrary(resolvedGpu.icdJsonPath)
            if (khronosLib != null && isValidElfMagic(khronosLib) && verifiedIcdFile != null) {
                val khronosDir = khronosLib.parentFile ?: VulkanLoaderManager.khronosLoaderDir(filesDir)
                prependLdDir(khronosDir, "vulkan_system")
                env["VK_ICD_FILENAMES"] = verifiedIcdFile.absolutePath
                env["VK_DRIVER_FILES"] = verifiedIcdFile.absolutePath
                env["BOX64_VULKAN"] = "1"
                stripBox64EmulatedVulkan()
                val logLine =
                    "[WINE-VULKAN] loader=khronos | tier=turnip | path=${khronosLib.absolutePath} | icd=${verifiedIcdFile.absolutePath} | pageSize=$pageSize"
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
                    "[WINE-VULKAN] Khronos libvulkan.so.1 not downloaded yet; temporarily using system libvulkan.so.1 symlink (connect online to enable Turnip ICD)"
                )
            } else {
                onLog(
                    "SYSTEM",
                    "[WINE-VULKAN] Turnip ICD incomplete (khronos=true, icd=false) — stepping down cleanly to System Vulkan / WineD3D OpenGL"
                )
            }
        }

        // Tier 2: System Vulkan (vulkan_system -> /system/lib64/libvulkan.so, UNSET VK_ICD_FILENAMES & VK_DRIVER_FILES)
        env.remove("VK_ICD_FILENAMES")
        env.remove("VK_DRIVER_FILES")
        val sysLib = VulkanLoaderManager.ensureSystemLoader(filesDir, systemVulkanPath)
        if (sysLib != null) {
            val sysDir = sysLib.parentFile ?: VulkanLoaderManager.systemLoaderDir(filesDir)
            prependLdDir(sysDir, "vulkan_khronos")
            env["BOX64_VULKAN"] = "1"
            stripBox64EmulatedVulkan()
            val logLine =
                "[WINE-VULKAN] loader=system | tier=system_vulkan | path=${sysLib.absolutePath} | icd=system | pageSize=$pageSize"
            onLog("SYSTEM", logLine)
            return VerifiedGpuResolution(
                tier = VerifiedGpuTier.SYSTEM_VULKAN,
                loaderType = VulkanLoaderType.SYSTEM,
                loaderLib = sysLib,
                loaderDir = sysDir,
                icdJsonPath = null,
                pageSizeBytes = pageSize,
                isFallback = wantsTurnip,
                logLine = logLine
            )
        }

        // Tier 3 fallback: WineD3D OpenGL when no Vulkan loader is present
        env.remove("BOX64_VULKAN")
        env["WINE_D3D_CONFIG"] = "renderer=gl"
        env["WINEDLLOVERRIDES"] = appendOverrideEntries(env["WINEDLLOVERRIDES"], WINED3D_BUILTIN_OVERRIDES)
        val logLine = "[WINE-VULKAN] loader=none | tier=wined3d_opengl | icd=wined3d_fallback | pageSize=$pageSize"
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
            val dllLabel = missingDllName?.ifBlank { null } ?: "runtime library"
            return AppCrashDiagnosis(
                category = CrashDiagnosisCategory.MISSING_DLL,
                title = "Missing Windows DLL ($dllLabel)",
                message = "$cleanExe could not load $dllLabel (code $exitCode).",
                primaryActionLabel = "Install VC++ x64",
                secondaryActionLabel = "Import .dll",
                missingDllName = missingDllName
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
}
