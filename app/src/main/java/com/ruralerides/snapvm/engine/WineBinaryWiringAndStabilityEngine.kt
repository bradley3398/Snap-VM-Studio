package com.ruralerides.snapvm.engine

import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.util.Locale

/**
 * Unified Wine / Proton binary wiring audit, ELF64 ARM64 ICD validation, deterministic
 * `WINEDLLOVERRIDES` conflict merger, per-prefix `TMPDIR` isolation, `dxvk.conf` generation,
 * staging-folder scrubber, and Windows Quick-Tools catalog.
 *
 * Preserves `bionic_proton_11_arm64ec` `libc++.so` quarantine & `curCtrlVideo` registry fixes.
 * All disk operations run safely without following POSIX symlinks (`RootfsSafeIo`).
 */
object WineBinaryWiringAndStabilityEngine {

    enum class AuditStatus(val label: String) {
        OK("WIRED"),
        WARN("FALLBACK"),
        MISSING("MISSING")
    }

    enum class DxvkHudPreset(val id: String, val label: String, val envValue: String?) {
        OFF("off", "Off", null),
        FPS_ONLY("fps", "FPS Only", "fps"),
        COMPACT_PERF("compact", "Compact Perf", "fps,frametimes,gpuload,memory"),
        FULL_DEBUG("full", "Full Debug", "fps,frametimes,gpuload,memory,api,version,driver")
    }

    data class WineQuickTool(
        val id: String,
        val label: String,
        val executable: String,
        val description: String
    )

    val QUICK_TOOLS: List<WineQuickTool> = listOf(
        WineQuickTool("taskmgr", "Task Manager", "taskmgr.exe", "View & kill Windows processes"),
        WineQuickTool("winecfg", "Wine Config", "winecfg.exe", "Windows version, DLLs & display"),
        WineQuickTool("regedit", "Registry Editor", "regedit.exe", "Inspect prefix registry hives"),
        WineQuickTool("cmd", "Command Prompt", "cmd.exe", "Interactive Windows shell"),
        WineQuickTool("explorer", "Explorer", "explorer.exe", "File manager & desktop"),
        WineQuickTool("control", "Control Panel", "control.exe", "System settings & applets")
    )

    val ALL_WINE_COMPONENT_DIRS: List<Pair<String, String>> = listOf(
        "wine_fexcore_dlls" to "FEXCore ARM64EC/WOW64 DLLs",
        "bionic_arm64_sysroot/usr/lib" to "Bionic ARM64 Sysroot",
        "bionic_arm64_sysroot/etc/fonts" to "Fontconfig (fonts.conf)",
        "wine_core_fonts" to "Core Fonts Pack (115 fonts)",
        "wine_dxvk" to "DXVK 2.5.3",
        "wine_dxvk_gplasync" to "DXVK-GPLAsync 2.5.3",
        "wine_dxvk_sarek" to "DXVK-Sarek Async (A6xx)",
        "wine_dxvk_legacy" to "DXVK 1.10.3 Legacy",
        "wine_vkd3d" to "VKD3D-Proton (DX12)",
        "wine_dxvk_nvapi" to "DXVK-NVAPI",
        "wine_d7vk" to "D7VK (DDraw/D3D7)",
        "wine_d8vk_ddraw" to "CNC-DDraw (Classic)",
        "wine_faudio_openal" to "FAudio & OpenAL Soft",
        "wine_turnip_a8xx" to "Turnip Adreno A8xx/A7xx",
        "wine_turnip_vk" to "Turnip Vulkan (Standard)",
        "wine_zink_mesa" to "Mesa3D Zink (OpenGL)"
    )

    // =========================================================================
    // STAGING FOLDER GUARD & SCRUBBER
    // =========================================================================

    fun isStagingDirName(name: String): Boolean {
        val low = name.lowercase(Locale.ROOT)
        return low.contains("_staging_") || low.endsWith("_staging") || low.endsWith(".import_staging")
    }

    fun isPathInsideStagingDir(path: String): Boolean =
        path.split('/', '\\').any { isStagingDirName(it) }

    fun purgeStaleStagingDirectories(filesDir: File): List<String> {
        val wineRoot = File(filesDir, "wine_rootfs")
        if (!wineRoot.isDirectory) return emptyList()
        val removed = mutableListOf<String>()
        wineRoot.listFiles()?.forEach { child ->
            if (child.isDirectory && isStagingDirName(child.name)) {
                val ok = runCatching { RootfsSafeIo.deleteDirectoryNoFollow(child) }.isSuccess
                if (ok && !child.exists()) removed += child.name
            }
        }
        return removed
    }

    // =========================================================================
    // DETERMINISTIC WINEDLLOVERRIDES CONFLICT MERGER
    // =========================================================================

    /**
     * Merges Wine DLL override strings (`d3d11=n;dxgi=n;ddraw=n,b`) deterministically using a
     * [LinkedHashMap] so later wrapper selections override earlier ones cleanly with zero duplicates
     * or stale conflicting entries.
     */
    fun mergeWineDllOverrides(vararg specs: String?): String {
        val map = LinkedHashMap<String, String>()
        specs.forEach { raw ->
            if (raw.isNullOrBlank()) return@forEach
            raw.split(';').forEach { token ->
                val trimmed = token.trim()
                if (trimmed.isEmpty()) return@forEach
                val eq = trimmed.indexOf('=')
                if (eq <= 0 || eq >= trimmed.length - 1) return@forEach
                val dlls = trimmed.substring(0, eq).split(',')
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
                val mode = trimmed.substring(eq + 1).trim().lowercase(Locale.ROOT)
                if (mode.isNotEmpty()) {
                    dlls.forEach { dll -> map[dll] = mode }
                }
            }
        }
        return map.entries.joinToString(";") { "${it.key}=${it.value}" }
    }

    /**
     * Computes clean DLL overrides for the selected DirectX / DDraw wrapper mode, explicitly
     * clearing conflicting modes when switching (e.g., `DXVK -> WineD3D` sets `d3d9/d3d10core/d3d11/dxgi=b`).
     */
    fun resolveWrapperOverrides(
        dxvkMode: String,
        enableNvapi: Boolean = false,
        useCncDdraw: Boolean = false,
        useD7vk: Boolean = false,
        enableOpenAl: Boolean = true,
        existingOverrides: String? = null
    ): String {
        val dxBlock = when (dxvkMode.lowercase(Locale.ROOT)) {
            "wined3d", "opengl", "none" -> "d3d9=b;d3d10core=b;d3d11=b;dxgi=b;d3d12=b;d3d12core=b"
            "dxvk_vkd3d", "dx12" -> "d3d9=n;d3d10core=n;d3d11=n;dxgi=n;d3d12=n;d3d12core=n"
            else -> "d3d9=n;d3d10core=n;d3d11=n;dxgi=n"
        }
        val ddrawBlock = when {
            useCncDdraw -> "ddraw=n,b"
            useD7vk -> "ddraw=n,b;d3d8=n,b"
            else -> "ddraw=b"
        }
        val nvapiBlock = if (enableNvapi) "nvapi=n;nvapi64=n" else "nvapi=d;nvapi64=d"
        val audioBlock = if (enableOpenAl) "openal32=n,b" else null
        return mergeWineDllOverrides(existingOverrides, dxBlock, ddrawBlock, nvapiBlock, audioBlock)
    }

    // =========================================================================
    // ELF64 ARM64 ICD VALIDATION & SMART GPU AUTO-ROUTING
    // =========================================================================

    /**
     * Verifies that [file] exists, is readable, and begins with a valid 64-bit little-endian
     * AArch64 ELF header (`7F 45 4C 46`, `ELFCLASS64=2`, `EM_AARCH64=183`).
     */
    fun validateElf64Arm64(file: File): Boolean {
        if (!file.isFile || !file.canRead() || file.length() < 64L) return false
        return runCatching {
            val header = ByteArray(20)
            val n = FileInputStream(file).use { it.read(header) }
            if (n < 20) return@runCatching false
            val isElf = header[0] == 0x7F.toByte() && header[1] == 'E'.code.toByte() &&
                header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte()
            val isClass64 = header[4].toInt() == 2
            val isLittleEndian = header[5].toInt() == 1
            val eMachine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
            isElf && isClass64 && isLittleEndian && eMachine == 183
        }.getOrDefault(false)
    }

    data class ResolvedVulkanIcd(
        val driverLabel: String,
        val icdJsonFile: File?,
        val librarySoFile: File?,
        val usedFallback: Boolean,
        val warning: String? = null
    )

    fun generateVulkanIcdJson(dir: File, soFile: File, icdFileName: String): File {
        dir.mkdirs()
        val icdFile = File(dir, icdFileName)
        val escapedPath = soFile.absolutePath.replace("\\", "\\\\").replace("\"", "\\\"")
        val json = """
            {
              "file_format_version": "1.0.0",
              "ICD": {
                "library_path": "$escapedPath",
                "api_version": "1.3.283"
              }
            }
        """.trimIndent() + "\n"
        icdFile.writeText(json, Charsets.UTF_8)
        return icdFile
    }

    fun collectWiredFilesRecursive(root: File, maxDepth: Int = 8): List<File> {
        if (!root.isDirectory) return emptyList()
        val visitedDirs = HashSet<String>()
        val results = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > maxDepth) return
            val canonical = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
            if (!visitedDirs.add(canonical)) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                val path = child.toPath()
                val isSym = runCatching { Files.isSymbolicLink(path) }.getOrDefault(false)
                if (isSym) {
                    if (!Files.isDirectory(path) && child.exists() && child.length() > 0L) {
                        results.add(child)
                    }
                    continue
                }
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile && child.length() > 0L) {
                    results.add(child)
                }
            }
        }
        walk(root, 0)
        return results
    }

    data class SysrootLibraryStorageStats(
        val totalEntries: Int,
        val regularFileCount: Int,
        val symlinkCount: Int,
        val actualCopiedBytes: Long,
        val apparentBytes: Long
    ) {
        fun formattedSizeSummary(): String {
            val mb = actualCopiedBytes.toDouble() / (1024.0 * 1024.0)
            val sizeStr = if (mb >= 0.1) String.format(Locale.US, "%.1f MB", mb) else "${(actualCopiedBytes / 1024L).coerceAtLeast(1L)} KB"
            return if (symlinkCount > 0) "$sizeStr ($symlinkCount symlinks)" else sizeStr
        }
    }

    fun measureSysrootLibraryStorage(libDir: File): SysrootLibraryStorageStats {
        if (!libDir.isDirectory) return SysrootLibraryStorageStats(0, 0, 0, 0L, 0L)
        var total = 0
        var regular = 0
        var symlinks = 0
        var actualBytes = 0L
        var apparentBytes = 0L
        for (entry in libDir.listFiles().orEmpty()) {
            if (!entry.name.contains(".so")) continue
            val isSym = runCatching { Files.isSymbolicLink(entry.toPath()) }.getOrDefault(false)
            total++
            if (isSym) {
                symlinks++
                apparentBytes += runCatching { entry.length() }.getOrDefault(0L)
            } else if (entry.isFile) {
                regular++
                val len = runCatching { entry.length() }.getOrDefault(0L)
                actualBytes += len
                apparentBytes += len
            }
        }
        return SysrootLibraryStorageStats(total, regular, symlinks, actualBytes, apparentBytes)
    }

    private fun findFirstValidVulkanSo(dir: File): File? {
        if (!dir.isDirectory) return null
        val candidates = collectWiredFilesRecursive(dir)
            .filter { it.name.endsWith(".so", ignoreCase = true) || it.name.contains(".so.", ignoreCase = true) }
        return candidates.sortedByDescending {
            it.name.contains("freedreno", true) || it.name.contains("turnip", true) || it.name.contains("adreno", true)
        }.firstOrNull { validateElf64Arm64(it) }
    }

    fun resolveOptimalVulkanIcd(
        filesDir: File,
        isAdreno8xxOr7xx: Boolean = false,
        isAdreno6xx: Boolean = false
    ): ResolvedVulkanIcd {
        val a8Dir = File(filesDir, "wine_turnip_a8xx")
        val stdDir = File(filesDir, "wine_turnip_vk")
        val order = when {
            isAdreno8xxOr7xx -> listOf(
                Triple(a8Dir, "Turnip A8xx/A7xx", "turnip_a8xx_icd.json"),
                Triple(stdDir, "Turnip Vulkan (Fallback)", "turnip_vk_icd.json")
            )
            isAdreno6xx -> listOf(
                Triple(stdDir, "Turnip Vulkan (A6xx)", "turnip_vk_icd.json"),
                Triple(a8Dir, "Turnip A8xx (Fallback)", "turnip_a8xx_icd.json")
            )
            else -> listOf(
                Triple(a8Dir, "Turnip A8xx/A7xx", "turnip_a8xx_icd.json"),
                Triple(stdDir, "Turnip Vulkan (Installed)", "turnip_vk_icd.json")
            )
        }
        var rejectedCorrupt = false
        for ((index, spec) in order.withIndex()) {
            val (dir, label, icdName) = spec
            val anySo = collectWiredFilesRecursive(dir).any { it.name.endsWith(".so", true) }
            val validSo = findFirstValidVulkanSo(dir)
            if (validSo != null) {
                val json = generateVulkanIcdJson(dir, validSo, icdName)
                return ResolvedVulkanIcd(
                    driverLabel = label,
                    icdJsonFile = json,
                    librarySoFile = validSo,
                    usedFallback = index > 0 || rejectedCorrupt,
                    warning = if (index > 0 || rejectedCorrupt) "[Wine WARN] Preferred Turnip ICD missing/invalid; using $label." else null
                )
            } else if (anySo) {
                rejectedCorrupt = true
            }
        }
        return ResolvedVulkanIcd(
            driverLabel = "System Vulkan / Mesa Zink",
            icdJsonFile = null,
            librarySoFile = null,
            usedFallback = true,
            warning = if (rejectedCorrupt) {
                "[Wine WARN] Turnip .so failed ELF64 ARM64 check; falling back to System Vulkan / Mesa Zink."
            } else null
        )
    }

    // =========================================================================
    // ISOLATED TMPDIR, DXVK.CONF, DOSDEVICES & HARDENED ENV
    // =========================================================================

    fun prepareIsolatedPrefixTmpDir(cacheDir: File, prefixId: String): File {
        val safeId = prefixId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "default" }
        val tmpDir = File(cacheDir, "wine_tmp/$safeId").apply { mkdirs() }
        // Purge stale .wine-* IPC sockets inside this prefix's private TMPDIR only
        tmpDir.listFiles()?.forEach { child ->
            if (child.name.startsWith(".wine-") || child.name.startsWith("wineserver-")) {
                runCatching { RootfsSafeIo.deleteDirectoryNoFollow(child) }
            }
        }
        return tmpDir
    }

    fun writePerPrefixDxvkConf(prefixDir: File, fpsCap: Int = 0, vsyncEnabled: Boolean = false): File {
        prefixDir.mkdirs()
        val conf = File(prefixDir, "dxvk.conf")
        val syncVal = if (vsyncEnabled) 1 else 0
        val cap = fpsCap.coerceIn(0, 240)
        val body = buildString {
            append("# Auto-generated by SnapVM Studio WineBinaryWiringAndStabilityEngine\n")
            append("dxgi.maxFrameRate = $cap\n")
            append("d3d9.maxFrameRate = $cap\n")
            append("dxgi.syncInterval = $syncVal\n")
            append("dxvk.enableAsync = True\n")
        }
        conf.writeText(body, Charsets.UTF_8)
        return conf
    }

    fun ensureDefaultCncDdrawIni(prefixDir: File): File {
        val ini = File(prefixDir, "drive_c/windows/ddraw.ini")
        ini.parentFile?.mkdirs()
        if (!ini.isFile) {
            ini.writeText(
                "[ddraw]\nwindowed=false\nfullscreen=true\nmaintas=true\nrenderer=auto\nvsync=false\nadjmouse=true\n",
                Charsets.UTF_8
            )
        }
        return ini
    }

    fun buildHardenedLaunchEnv(
        filesDir: File,
        cacheDir: File,
        prefixDir: File,
        prefixId: String,
        displayNumber: Int,
        pulseLatencyMs: Int = 80,
        fpsCap: Int = 0,
        vsyncEnabled: Boolean = false,
        hudPreset: DxvkHudPreset = DxvkHudPreset.OFF,
        isArm64EcOrX86_64Proton: Boolean = false,
        enableZinkOpenGl: Boolean = false,
        isAdreno8xxOr7xx: Boolean = false,
        isAdreno6xx: Boolean = false,
        enableGplAsync: Boolean = false
    ): LinkedHashMap<String, String> {
        val env = LinkedHashMap<String, String>()
        val safeDisplay = displayNumber.coerceIn(SnapDisplayPortPool.WINE_DISPLAY_MIN, SnapDisplayPortPool.WINE_DISPLAY_MAX)
        env["DISPLAY"] = "127.0.0.1:$safeDisplay"
        env["TMPDIR"] = prepareIsolatedPrefixTmpDir(cacheDir, prefixId).absolutePath
        env["WINEPREFIX"] = prefixDir.absolutePath
        if (isArm64EcOrX86_64Proton) {
            env["WINEARCH"] = "win64"
        }
        env["WINE_LARGE_ADDRESS_AWARE"] = "1"
        env["STAGING_SHARED_MEMORY"] = "0"
        env["VKD3D_CONFIG"] = "no_upload_hvv"
        env["PULSE_SERVER"] = "tcp:127.0.0.1:4713"
        env["PULSE_LATENCY_MSEC"] = pulseLatencyMs.coerceIn(20, 300).toString()

        // Shader caches persisted per prefix
        val dxvkCache = File(prefixDir, "shader_cache/dxvk").apply { mkdirs() }
        val vkd3dCache = File(prefixDir, "shader_cache/vkd3d").apply { mkdirs() }
        env["DXVK_STATE_CACHE_PATH"] = dxvkCache.absolutePath
        env["VKD3D_SHADER_CACHE_PATH"] = vkd3dCache.absolutePath
        env["DXVK_CONFIG_FILE"] = writePerPrefixDxvkConf(prefixDir, fpsCap, vsyncEnabled).absolutePath

        if (enableGplAsync) {
            env["DXVK_ASYNC"] = "1"
            env["DXVK_GPLASYNCCACHE"] = "1"
        }
        hudPreset.envValue?.let { env["DXVK_HUD"] = it }

        // Fontconfig wiring
        val fontsConf = File(filesDir, "bionic_arm64_sysroot/etc/fonts/fonts.conf")
        if (fontsConf.isFile) {
            env["FONTCONFIG_FILE"] = fontsConf.absolutePath
            env["FONTCONFIG_PATH"] = fontsConf.parentFile?.absolutePath ?: ""
        }

        // Smart Vulkan ICD wiring (with ELF64 ARM64 verification)
        val icd = resolveOptimalVulkanIcd(filesDir, isAdreno8xxOr7xx, isAdreno6xx)
        if (icd.icdJsonFile != null) {
            env["VK_ICD_FILENAMES"] = icd.icdJsonFile.absolutePath
        }

        // Optional Zink OpenGL-over-Vulkan wiring
        val zinkDir = File(filesDir, "wine_zink_mesa")
        if (enableZinkOpenGl && zinkDir.isDirectory) {
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["GALLIUM_DRIVER"] = "zink"
            env["LIBGL_DRIVERS_PATH"] = zinkDir.absolutePath
        }
        return env
    }

    // =========================================================================
    // FULL PREFIX AUDIT & VERIFY + RE-WIRE
    // =========================================================================

    data class AuditEntry(
        val component: String,
        val status: AuditStatus,
        val detail: String
    )

    data class WineWiringAuditReport(
        val entries: List<AuditEntry>,
        val resolvedIcdLabel: String,
        val removedStagingDirs: List<String>,
        val fontsCopiedCount: Int
    ) {
        val okCount: Int get() = entries.count { it.status == AuditStatus.OK }
        val warnCount: Int get() = entries.count { it.status == AuditStatus.WARN }
        val missingCount: Int get() = entries.count { it.status == AuditStatus.MISSING }
        val missingEntries: List<AuditEntry> get() = entries.filter { it.status == AuditStatus.MISSING }
        val fallbackEntries: List<AuditEntry> get() = entries.filter { it.status == AuditStatus.WARN }
    }

    fun auditAndRewirePrefix(
        filesDir: File,
        prefixDir: File?,
        isAdreno8xxOr7xx: Boolean = false,
        isAdreno6xx: Boolean = false
    ): WineWiringAuditReport {
        val removedStaging = purgeStaleStagingDirectories(filesDir)
        val entries = mutableListOf<AuditEntry>()

        if (prefixDir != null) {
            val driveC = File(prefixDir, "drive_c").apply { mkdirs() }
            val dosDir = File(prefixDir, "dosdevices").apply { mkdirs() }
            val cLink = File(dosDir, "c:")
            if (!cLink.exists() && !Files.isSymbolicLink(cLink.toPath())) {
                runCatching { Files.createSymbolicLink(cLink.toPath(), File("../drive_c").toPath()) }
            }
            File(driveC, "windows/system32").mkdirs()
            File(driveC, "windows/syswow64").mkdirs()
            File(driveC, "windows/Fonts").mkdirs()
            ensureDefaultCncDdrawIni(prefixDir)
            writePerPrefixDxvkConf(prefixDir)
        }

        val fontsDir = File(filesDir, "bionic_arm64_sysroot/etc/fonts")
        val fontsConf = File(fontsDir, "fonts.conf")
        if (File(filesDir, "bionic_arm64_sysroot/usr/lib").isDirectory && (!fontsConf.isFile || fontsConf.length() == 0L)) {
            runCatching {
                fontsDir.mkdirs()
                fontsConf.writeText(
                    """<?xml version="1.0"?><!DOCTYPE fontconfig SYSTEM "fonts.dtd"><fontconfig><dir>/system/fonts</dir></fontconfig>""",
                    Charsets.UTF_8
                )
            }
        }

        var fontsCopied = 0
        val coreFontsDir = File(filesDir, "wine_core_fonts")
        if (prefixDir != null && coreFontsDir.isDirectory) {
            val targetFonts = File(prefixDir, "drive_c/windows/Fonts").apply { mkdirs() }
            collectWiredFilesRecursive(coreFontsDir)
                .filter { it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true) }
                .forEach { src ->
                    val dst = File(targetFonts, src.name)
                    if (!dst.exists()) {
                        runCatching { src.copyTo(dst, overwrite = false); fontsCopied++ }
                    }
                }
        }

        ALL_WINE_COMPONENT_DIRS.forEach { (rel, label) ->
            val dir = File(filesDir, rel)
            val fileCount = collectWiredFilesRecursive(dir).size
            when {
                !dir.isDirectory || fileCount == 0 ->
                    entries += AuditEntry(label, AuditStatus.MISSING, "Not installed ($rel)")
                rel == "wine_turnip_a8xx" || rel == "wine_turnip_vk" -> {
                    val valid = findFirstValidVulkanSo(dir) != null
                    entries += AuditEntry(
                        label,
                        if (valid) AuditStatus.OK else AuditStatus.WARN,
                        if (valid) "$fileCount file(s) • ELF64 ARM64 OK" else "No valid ELF64 ARM64 .so found"
                    )
                }
                else -> entries += AuditEntry(label, AuditStatus.OK, "$fileCount file(s) wired")
            }
        }

        val icd = resolveOptimalVulkanIcd(filesDir, isAdreno8xxOr7xx, isAdreno6xx)
        return WineWiringAuditReport(
            entries = entries,
            resolvedIcdLabel = icd.driverLabel,
            removedStagingDirs = removedStaging,
            fontsCopiedCount = fontsCopied
        )
    }

    fun formatLaunchAuditHeader(
        displayNumber: Int,
        env: Map<String, String>,
        runtimeLabel: String,
        hodll: String? = null
    ): String = buildString {
        appendLine("[Wine] Launch Audit — Runtime: $runtimeLabel")
        appendLine("  DISPLAY=$displayNumber (TCP ${6000 + displayNumber}) | WINEARCH=${env["WINEARCH"] ?: "default"} | TMPDIR=${env["TMPDIR"] ?: "unset"}")
        appendLine("  VK_ICD_FILENAMES=${env["VK_ICD_FILENAMES"] ?: "system/zink"}")
        appendLine("  DXVK_CONFIG_FILE=${env["DXVK_CONFIG_FILE"] ?: "none"} | DXVK_HUD=${env["DXVK_HUD"] ?: "off"}")
        appendLine("  PULSE_LATENCY_MSEC=${env["PULSE_LATENCY_MSEC"] ?: "default"} | FONTCONFIG_FILE=${env["FONTCONFIG_FILE"] ?: "none"}")
        if (!hodll.isNullOrBlank()) appendLine("  HODLL=$hodll")
    }.trimEnd()
}
