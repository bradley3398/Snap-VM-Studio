package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * Wine / Proton v2.0 Visual Sharpness, Capability-Gated Performance Controls,
 * Chromium/Electron Integrity Checker, Thin Shared-Base Slot Pointers,
 * Visual DLL Override Editor, Auto-Backup Game/App Saves, and `SnapStorageManager`.
 *
 * Strictly executes all filesystem and storage I/O on `Dispatchers.IO`.
 */
object WineV2SharpnessAndStorageEngine {

    enum class DllOverrideMode(val wineCode: String, val displayLabel: String) {
        NATIVE_THEN_BUILTIN("n,b", "Native, then Builtin (n,b)"),
        BUILTIN_THEN_NATIVE("b,n", "Builtin, then Native (b,n)"),
        NATIVE_ONLY("n", "Native Only (n)"),
        BUILTIN_ONLY("b", "Builtin Only (b)"),
        DISABLED("", "Disabled (off)")
    }

    data class DllOverrideEntry(
        val dllName: String,
        val mode: DllOverrideMode
    )

    data class WineV2ContainerCapabilities(
        val enableClearTypeLcdFonts: Boolean = true,
        val hostMatchedDpi: Int = 120,
        val enableVsyncMailbox: Boolean = true,
        val enableArm64Ssbs: Boolean = false,
        val enableWineFastYield: Boolean = true,
        val enableEsyncIfSupported: Boolean = false,
        val enableFsyncIfSupported: Boolean = false,
        val enableNtsyncIfSupported: Boolean = false,
        val enableAdrenoSsboEmulation: Boolean = false,
        val chromiumCompatibilityFlags: Boolean = true
    )

    data class UcrtbaseIntegrityReport(
        val system32Present: Boolean,
        val syswow64Present: Boolean,
        val repairedCount: Int,
        val summary: String
    )

    data class SavesBackupResult(
        val copiedFiles: Int,
        val totalBytes: Long,
        val destinationDir: File,
        val summary: String
    )

    /**
     * Generates ClearType / FreeType LCD subpixel font smoothing + host-matched DPI (`LogPixels`)
     * registry snippet to merge cleanly into Wine `user.reg`.
     */
    fun buildSharpnessRegistryPatch(dpi: Int = 120, clearTypeLcd: Boolean = true): String {
        val clampedDpi = dpi.coerceIn(96, 240)
        val dpiHex = clampedDpi.toString(16).padStart(8, '0')
        val smoothingType = if (clearTypeLcd) "00000002" else "00000001"
        return buildString {
            appendLine("[Control Panel\\\\Desktop]")
            appendLine("\"FontSmoothing\"=\"2\"")
            appendLine("\"FontSmoothingType\"=dword:$smoothingType")
            appendLine("\"FontSmoothingOrientation\"=dword:00000001")
            appendLine("\"FontSmoothingGamma\"=dword:00000578")
            appendLine("\"LogPixels\"=dword:$dpiHex")
            appendLine()
            appendLine("[Software\\\\Wine\\\\X11 Driver]")
            appendLine("\"ClientSideWithRender\"=\"Y\"")
            appendLine("\"ClientSideAntiAliasWithRender\"=\"Y\"")
            appendLine("\"ClientSideAntiAliasWithCore\"=\"Y\"")
        }
    }

    /**
     * Applies capability-gated Wine/Proton v2.0 performance & visual sharpness environment variables
     * using [UniversalDeviceProfiler.UniversalDeviceProfile] so unsupported flags are never forced.
     */
    fun applyV2SharpnessAndCapabilities(
        env: MutableMap<String, String>,
        caps: WineV2ContainerCapabilities,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile?
    ) {
        if (caps.enableClearTypeLcdFonts) {
            env["FREETYPE_PROPERTIES"] = "truetype:interpreter-version=40 cff:no-stem-darkening=0"
        }
        if (caps.enableVsyncMailbox) {
            val alreadyUnlocked = env["vblank_mode"] == "0" ||
                env["MESA_VK_WSI_PRESENT_MODE"].equals("immediate", ignoreCase = true) ||
                env["DXVK_FRAME_RATE"] == "0"
            if (!alreadyUnlocked) {
                env.putIfAbsent("vblank_mode", "3")
                env.putIfAbsent("MESA_VK_WSI_PRESENT_MODE", "mailbox")
            }
        }
        if (caps.enableWineFastYield) {
            env["WINE_FAST_YIELD"] = "1"
        }
        // Default WINEDEBUG=-all to prevent stdout flood stalling Wine/Proton unless verbose logging is explicitly set
        if (env["WINEDEBUG"].isNullOrBlank()) {
            env["WINEDEBUG"] = "-all"
        }
        val kernel = deviceProfile?.kernel
        if (caps.enableArm64Ssbs && kernel?.hasArm64Ssbs == true) {
            env["SNAPVM_ARM64_SSBS"] = "1"
        } else {
            env.remove("SNAPVM_ARM64_SSBS")
        }
        if (caps.enableNtsyncIfSupported && kernel?.supportsNtsync == true) {
            env["WINENTSYNC"] = "1"
        }
        if (caps.enableFsyncIfSupported && kernel?.supportsFsync == true) {
            env["WINEFSYNC"] = "1"
            env.remove("PROTON_NO_FSYNC")
        }
        if (caps.enableEsyncIfSupported && kernel?.supportsEsync == true) {
            env["WINEESYNC"] = "1"
            env.remove("PROTON_NO_ESYNC")
        }
        // Strictly gate Adreno SSBO emulation to Qualcomm Adreno GPUs only
        if (caps.enableAdrenoSsboEmulation && deviceProfile?.gpuVendorFamily?.supportsTurnip == true) {
            env["tu_enable_ssbo_emulation"] = "true"
        } else {
            env.remove("tu_enable_ssbo_emulation")
        }
    }

    /**
     * Returns Chromium / Supermium / Electron safe launch flags when running modern web-engine
     * Windows binaries inside Android Wine containers.
     */
    fun decorateWindowsCommandArgs(executablePath: String, existingArgs: List<String>): List<String> {
        val low = executablePath.lowercase(Locale.ROOT)
        val isChromiumFamily = low.contains("chrome") ||
            low.contains("supermium") ||
            low.contains("chromium") ||
            low.contains("msedge") ||
            low.contains("brave") ||
            low.contains("electron") ||
            low.contains("code.exe") ||
            low.contains("discord")
        if (!isChromiumFamily) return existingArgs
        val requiredFlags = listOf("--no-sandbox", "--disable-gpu", "--in-process-gpu")
        val merged = existingArgs.toMutableList()
        requiredFlags.forEach { flag ->
            if (merged.none { it.equals(flag, ignoreCase = true) }) {
                merged += flag
            }
        }
        return merged
    }

    /**
     * Checks `ucrtbase.dll` integrity across `drive_c/windows/system32` and `drive_c/windows/syswow64`
     * and repairs missing copies from the active Wine runtime's `x86_64-windows` / `i386-windows` dirs.
     */
    suspend fun verifyAndRepairUcrtbase(prefixDir: File, wineRoot: File?): UcrtbaseIntegrityReport =
        withContext(Dispatchers.IO) {
            val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
            val syswow = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
            val dst64 = File(sys32, "ucrtbase.dll")
            val dst32 = File(syswow, "ucrtbase.dll")
            var repaired = 0

            if ((!dst64.isFile || dst64.length() == 0L) && wineRoot != null) {
                val isArm64Runtime = File(wineRoot, "lib/wine/aarch64-windows").isDirectory ||
                    File(wineRoot, "lib/wine/arm64ec-windows").isDirectory
                val candidates = if (isArm64Runtime) {
                    listOf(
                        File(wineRoot, "lib/wine/arm64ec-windows/ucrtbase.dll"),
                        File(wineRoot, "lib/wine/aarch64-windows/ucrtbase.dll"),
                        File(wineRoot, "lib/wine/x86_64-windows/ucrtbase.dll"),
                        File(wineRoot, "lib64/wine/x86_64-windows/ucrtbase.dll")
                    )
                } else {
                    listOf(
                        File(wineRoot, "lib/wine/x86_64-windows/ucrtbase.dll"),
                        File(wineRoot, "lib64/wine/x86_64-windows/ucrtbase.dll"),
                        File(wineRoot, "lib/wine/arm64ec-windows/ucrtbase.dll"),
                        File(wineRoot, "lib/wine/aarch64-windows/ucrtbase.dll")
                    )
                }
                val src64 = candidates.firstOrNull { it.isFile && it.length() > 0L }
                if (src64 != null) {
                    runCatching { src64.copyTo(dst64, overwrite = true); repaired++ }
                }
            }
            if ((!dst32.isFile || dst32.length() == 0L) && wineRoot != null) {
                val src32 = File(wineRoot, "lib/wine/i386-windows/ucrtbase.dll")
                    .takeIf { it.isFile && it.length() > 0L }
                if (src32 != null) {
                    runCatching { src32.copyTo(dst32, overwrite = true); repaired++ }
                }
            }

            val ok64 = dst64.isFile && dst64.length() > 0L
            val ok32 = dst32.isFile && dst32.length() > 0L
            UcrtbaseIntegrityReport(
                system32Present = ok64,
                syswow64Present = ok32,
                repairedCount = repaired,
                summary = "ucrtbase.dll sys32=$ok64 syswow64=$ok32 repaired=$repaired"
            )
        }

    data class CoreDllPreflightReport(
        val dllStatus: Map<String, Boolean>,
        val repairedCount: Int,
        val allPresent: Boolean,
        val summary: String
    )

    /**
     * Cleans stale/dead `.wine-*` server socket directories in app `tmp` and prefix `tmp` folders
     * before Wine/Proton launches so an orphaned socket never stalls boot.
     */
    fun cleanupDeadWineSockets(filesDir: File, prefixDir: File? = null): Int {
        var removed = 0
        val candidateParents = buildList {
            add(File(filesDir, "tmp"))
            add(File(filesDir, "wine_tmp"))
            prefixDir?.let {
                add(File(it, "tmp"))
                add(it)
            }
        }
        candidateParents.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            dir.listFiles()?.forEach { child ->
                if (child.name.startsWith(".wine-") || child.name.startsWith("wine-server-")) {
                    val hasLivePid = File(child, "lock").let { lf ->
                        lf.isFile && (System.currentTimeMillis() - lf.lastModified()) < 15_000L
                    }
                    if (!hasLivePid && runCatching { RootfsSafeIo.deleteDirectoryNoFollow(child) }.getOrDefault(false)) {
                        removed++
                    }
                }
            }
        }
        return removed
    }

    /**
     * Preflight verifies `ucrtbase.dll`, `vcruntime140.dll`, and `d3dcompiler_47.dll` in `system32`
     * (and repairs missing copies from the active Wine/Proton runtime slot if available).
     */
    suspend fun preflightVerifyCoreRuntimeDlls(
        prefixDir: File,
        wineRoot: File?
    ): CoreDllPreflightReport = withContext(Dispatchers.IO) {
        val coreDlls = listOf("ucrtbase.dll", "vcruntime140.dll", "d3dcompiler_47.dll")
        val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
        val syswow = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
        var repaired = 0
        val status = linkedMapOf<String, Boolean>()

        val isArm64Runtime = wineRoot != null && (
            File(wineRoot, "lib/wine/aarch64-windows").isDirectory ||
                File(wineRoot, "lib/wine/arm64ec-windows").isDirectory
            )
        for (dll in coreDlls) {
            val dst64 = File(sys32, dll)
            if ((!dst64.isFile || dst64.length() == 0L) && wineRoot != null) {
                val candidates = if (isArm64Runtime) {
                    listOf(
                        File(wineRoot, "lib/wine/arm64ec-windows/$dll"),
                        File(wineRoot, "lib/wine/aarch64-windows/$dll"),
                        File(wineRoot, "lib/wine/x86_64-windows/$dll"),
                        File(wineRoot, "lib64/wine/x86_64-windows/$dll")
                    )
                } else {
                    listOf(
                        File(wineRoot, "lib/wine/x86_64-windows/$dll"),
                        File(wineRoot, "lib64/wine/x86_64-windows/$dll"),
                        File(wineRoot, "lib/wine/arm64ec-windows/$dll"),
                        File(wineRoot, "lib/wine/aarch64-windows/$dll")
                    )
                }
                val src64 = candidates.firstOrNull { it.isFile && it.length() > 0L }
                if (src64 != null && runCatching { src64.copyTo(dst64, overwrite = true); true }.getOrDefault(false)) {
                    repaired++
                }
            }
            val dst32 = File(syswow, dll)
            if ((!dst32.isFile || dst32.length() == 0L) && wineRoot != null) {
                val src32 = File(wineRoot, "lib/wine/i386-windows/$dll")
                    .takeIf { it.isFile && it.length() > 0L }
                if (src32 != null && runCatching { src32.copyTo(dst32, overwrite = true); true }.getOrDefault(false)) {
                    repaired++
                }
            }
            status[dll] = dst64.isFile && dst64.length() > 0L
        }

        val allOk = status.values.all { it }
        CoreDllPreflightReport(
            dllStatus = status,
            repairedCount = repaired,
            allPresent = allOk,
            summary = "Core DLL preflight: ${status.entries.joinToString { "${it.key}=${if (it.value) "OK" else "MISSING"}" }} (repaired=$repaired)"
        )
    }

    /**
     * Parses a `WINEDLLOVERRIDES` string (e.g. `d3d11=n,b;dxgi=n,b;winegstreamer=d`) into
     * structured entries for the Visual DLL Override Editor.
     */
    fun parseDllOverrides(raw: String?): List<DllOverrideEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { token ->
                val eq = token.indexOf('=')
                if (eq <= 0) return@mapNotNull null
                val name = token.substring(0, eq).trim()
                val code = token.substring(eq + 1).trim().lowercase(Locale.ROOT)
                val mode = when (code) {
                    "n,b", "native,builtin" -> DllOverrideMode.NATIVE_THEN_BUILTIN
                    "b,n", "builtin,native" -> DllOverrideMode.BUILTIN_THEN_NATIVE
                    "n", "native" -> DllOverrideMode.NATIVE_ONLY
                    "b", "builtin" -> DllOverrideMode.BUILTIN_ONLY
                    "", "d", "disabled" -> DllOverrideMode.DISABLED
                    else -> DllOverrideMode.NATIVE_THEN_BUILTIN
                }
                DllOverrideEntry(name, mode)
            }
    }

    fun serializeDllOverrides(entries: List<DllOverrideEntry>): String =
        entries
            .filter { it.dllName.isNotBlank() }
            .distinctBy { it.dllName.lowercase(Locale.ROOT) }
            .joinToString(";") { entry ->
                val code = if (entry.mode == DllOverrideMode.DISABLED) "d" else entry.mode.wineCode
                "${entry.dllName.trim()}=$code"
            }

    /**
     * Creates/updates a thin shared-base runtime slot pointer file inside a container prefix
     * so multiple containers share one extracted Proton/Wine rootfs without duplicating gigabytes.
     */
    fun writeSharedBaseSlotPointer(prefixDir: File, runtimeSlotDir: File): File {
        prefixDir.mkdirs()
        val pointerFile = File(prefixDir, ".snapvm_shared_runtime_slot")
        RootfsSafeIo.safeWriteFileAtomic(pointerFile, runtimeSlotDir.absolutePath)
        return pointerFile
    }

    fun readSharedBaseSlotPointer(prefixDir: File): File? {
        val pointerFile = File(prefixDir, ".snapvm_shared_runtime_slot")
        if (!pointerFile.isFile) return null
        val path = runCatching { pointerFile.readText().trim() }.getOrDefault("")
        return path.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isDirectory }
    }

    /**
     * Automatically backs up Windows container game/app saves (`Documents`, `Saved Games`, `AppData/Roaming`)
     * into `filesDir/SnapShared/Saves/<containerSlug>/` on `Dispatchers.IO`.
     */
    suspend fun backupContainerSavesToSnapShared(
        filesDir: File,
        prefixDir: File,
        containerSlug: String
    ): SavesBackupResult = withContext(Dispatchers.IO) {
        val safeSlug = containerSlug.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "container" }
        val dstRoot = File(filesDir, "${AppBrandConfig.SHARED_DIR_NAME}/${AppBrandConfig.SAVES_SUBDIR}/$safeSlug")
            .apply { mkdirs() }
        val usersDir = File(prefixDir, "drive_c/users")
        var copied = 0
        var totalBytes = 0L

        val saveRelPaths = listOf("Documents", "Saved Games", "AppData/Roaming", "AppData/LocalLow")
        usersDir.listFiles()?.filter { it.isDirectory && !it.name.equals("Public", ignoreCase = true) }
            ?.forEach { userDir ->
                for (rel in saveRelPaths) {
                    val srcDir = File(userDir, rel)
                    if (!srcDir.isDirectory) continue
                    runCatching {
                        java.nio.file.Files.walkFileTree(
                            srcDir.toPath(),
                            emptySet(),
                            5,
                            object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                                override fun visitFile(
                                    file: java.nio.file.Path,
                                    attrs: java.nio.file.attribute.BasicFileAttributes
                                ): java.nio.file.FileVisitResult {
                                    if (attrs.isSymbolicLink || !attrs.isRegularFile || attrs.size() > 64L * 1024L * 1024L) {
                                        return java.nio.file.FileVisitResult.CONTINUE
                                    }
                                    val f = file.toFile()
                                    val relative = userDir.toPath().relativize(file).toString()
                                    val out = File(dstRoot, "${userDir.name}/$relative")
                                    if (!out.isFile || out.lastModified() < f.lastModified() || out.length() != attrs.size()) {
                                        out.parentFile?.mkdirs()
                                        runCatching {
                                            java.nio.file.Files.copy(
                                                file,
                                                out.toPath(),
                                                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                                java.nio.file.LinkOption.NOFOLLOW_LINKS
                                            )
                                            copied++
                                            totalBytes += attrs.size()
                                        }
                                    }
                                    return java.nio.file.FileVisitResult.CONTINUE
                                }

                                override fun visitFileFailed(
                                    file: java.nio.file.Path,
                                    exc: java.io.IOException
                                ): java.nio.file.FileVisitResult = java.nio.file.FileVisitResult.CONTINUE
                            }
                        )
                    }
                }
            }

        SavesBackupResult(
            copiedFiles = copied,
            totalBytes = totalBytes,
            destinationDir = dstRoot,
            summary = "Backed up $copied save files (${totalBytes / 1024} KB) to ${dstRoot.name}"
        )
    }
}

/**
 * Universal `SnapStorageManager` — `StatFs` 3x unpacked preflight checks, single-flight
 * `try/finally` download locks, immediate partial archive deletion on failure, and disk breakdown.
 */
object SnapStorageManager {

    private val slotLocks = ConcurrentHashMap<String, ReentrantLock>()

    data class StoragePreflightResult(
        val allowed: Boolean,
        val availableBytes: Long,
        val requiredBytes: Long,
        val message: String
    )

    data class DiskCategoryUsage(
        val label: String,
        val pathName: String,
        val bytes: Long,
        val fileCount: Int
    )

    data class StorageAuditSummary(
        val availableBytes: Long,
        val totalDeviceBytes: Long,
        val categories: List<DiskCategoryUsage>,
        val staleLocksCleaned: Int
    ) {
        val totalAppBytes: Long get() = categories.sumOf { it.bytes }
    }

    /**
     * Enforces `compressedBytes + (3 * unpackedEstimateBytes)` free disk space before downloading
     * or extracting any runtime archive, ISO, or rootfs tarball.
     */
    fun checkDownloadAndExtractPreflight(
        targetDir: File,
        compressedBytes: Long,
        unpackedEstimateBytes: Long = compressedBytes * 2L,
        overrideAvailableBytes: Long? = null
    ): StoragePreflightResult {
        targetDir.mkdirs()
        val available = overrideAvailableBytes ?: runCatching {
            StatFs(targetDir.absolutePath).availableBytes
        }.getOrDefault(0L)
        val required = compressedBytes.coerceAtLeast(0L) + (3L * unpackedEstimateBytes.coerceAtLeast(0L))
        val ok = available >= required
        val availMb = available / (1024L * 1024L)
        val reqMb = required / (1024L * 1024L)
        val msg = if (ok) {
            "Storage preflight OK (${availMb} MB free, ${reqMb} MB required including 3x extraction headroom)"
        } else {
            "Insufficient storage: ${availMb} MB free, need at least ${reqMb} MB (compressed + 3x unpacked headroom)."
        }
        return StoragePreflightResult(ok, available, required, msg)
    }

    /**
     * Runs a download or extraction inside a single-flight `try/finally` lock, cleaning up
     * any partial archive immediately on exception or checksum mismatch.
     */
    suspend fun <T> withSingleFlightAssetLock(
        slotKey: String,
        partialArchiveFile: File?,
        block: suspend () -> T
    ): T = withContext(Dispatchers.IO) {
        val lock = slotLocks.computeIfAbsent(slotKey) { ReentrantLock() }
        if (!lock.tryLock()) {
            throw IllegalStateException("Asset operation already in progress for '$slotKey'")
        }
        try {
            block()
        } catch (t: Throwable) {
            // Immediate partial archive cleanup on failure/mismatch
            if (partialArchiveFile != null && partialArchiveFile.exists()) {
                runCatching { partialArchiveFile.delete() }
            }
            throw t
        } finally {
            lock.unlock()
        }
    }

    suspend fun auditAppStorage(context: Context): StorageAuditSummary = withContext(Dispatchers.IO) {
        val filesDir = context.filesDir
        val cacheDir = context.cacheDir
        val staleRemoved = SessionProcessWatchdog.cleanupStaleLockFiles(filesDir)

        val buckets = listOf(
            "Wine & Proton Runtimes" to listOf(File(filesDir, "wine_rootfs")),
            "Wine Containers & Prefixes" to emptyList(),
            "QEMU Disks & OS ISOs" to listOf(File(filesDir, "isos")),
            "SnapLinux Containers & Cache" to listOf(
                File(filesDir, SnapLinuxContainerEngine.CONTAINERS_DIR_NAME),
                File(filesDir, SnapLinuxContainerEngine.ROOTFS_CACHE_DIR_NAME),
                File(filesDir, SnapLinuxContainerEngine.ROOTFS_DIR_NAME),
                File(filesDir, SnapLinuxContainerEngine.BIN_DIR_NAME),
                File(filesDir, "snaplinux")
            ),
            "SnapShell Environment" to listOf(File(filesDir, "snapshell")),
            "SnapAI Models (GGUF)" to listOf(File(filesDir, "snapai/models"), File(filesDir, "snapai")),
            "SnapShared & Saves" to listOf(File(filesDir, AppBrandConfig.SHARED_DIR_NAME)),
            "App Cache & Temp" to listOf(cacheDir)
        )

        val categories = buckets.map { (label, dirs) ->
            if (label == "Wine Containers & Prefixes") {
                var bytes = 0L
                var count = 0
                filesDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("wine_prefix") }
                    ?.forEach { prefix ->
                        val (b, c) = measureDir(prefix)
                        bytes += b
                        count += c
                    }
                DiskCategoryUsage(label, "wine_prefix_*", bytes, count)
            } else {
                var bytes = 0L
                var count = 0
                dirs.distinctBy { it.absolutePath }.forEach { dir ->
                    val (b, c) = measureDir(dir)
                    bytes += b
                    count += c
                }
                DiskCategoryUsage(label, dirs.firstOrNull()?.name ?: label, bytes, count)
            }
        }

        val stat = runCatching { StatFs(filesDir.absolutePath) }.getOrNull()
        StorageAuditSummary(
            availableBytes = stat?.availableBytes ?: 0L,
            totalDeviceBytes = stat?.totalBytes ?: 0L,
            categories = categories,
            staleLocksCleaned = staleRemoved
        )
    }

    suspend fun compactCachesAndTemp(context: Context): Long = withContext(Dispatchers.IO) {
        var reclaimed = 0L
        val dirs = listOf(
            context.cacheDir,
            File(context.filesDir, "tmp"),
            File(context.filesDir, "downloads")
        )
        dirs.forEach { d ->
            if (!d.isDirectory) return@forEach
            d.listFiles()?.forEach { child ->
                if (child.isFile && (child.name.endsWith(".part") || child.name.endsWith(".tmp") || child.name.endsWith(".lock") || d == context.cacheDir)) {
                    val len = child.length()
                    if (runCatching { child.delete() }.getOrDefault(false)) {
                        reclaimed += len
                    }
                }
            }
        }
        reclaimed
    }

    private fun measureDir(dir: File): Pair<Long, Int> =
        RootfsSafeIo.measureDirectoryNoFollow(dir, maxDepth = 16)
}
