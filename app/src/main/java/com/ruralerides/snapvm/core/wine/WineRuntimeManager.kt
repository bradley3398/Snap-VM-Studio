package com.ruralerides.snapvm.core.wine

import com.github.luben.zstd.ZstdInputStream
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Bionic Proton 11+ ARM64EC & FEXCore Runtime Manager (`WineRuntimeManager`).
 *
 * Manages modular `.wcp`, `.tar.zst`, `.tar.gz`, and `.zip` Wine / Proton 11.0-1+ ARM64EC
 * runtime packages with:
 * - Strict Zip-Slip / Tar-Slip traversal defense (Unix `../`, Windows `..\`, absolute paths,
 *   and canonical escape verification).
 * - Native `ELFCLASS64` + `EM_AARCH64` (`0x00B7`) validation on all `.so` shared libraries
 *   and ARM64 runtime binaries so x86_64/32-bit or corrupt ELF payloads can never load.
 * - PE header verification (`ARM64EC 0xA641`, `ARM64 0xAA64`, `AMD64 0x8664`, `I386 0x014C`)
 *   on FEXCore (`libarm64ecfex.dll`) and optional WowBox64 (`wowbox64.dll`) emulator DLLs.
 * - Native aarch64 unixcall companion pairing (`libarm64ecfex.so`, `libwow64fex.so`, optional
 *   `libbox64.so`) so Wine unixcalls, Vulkan, and audio `.so` libraries execute natively on ARM64.
 * - FEX 2603+ tuning: on-demand RPMalloc memory commit, enlarged CodeBuffer sizing, and a
 *   configurable persistent FEX DiskCache (`1–4 GB` cap) with real on-disk accounting and
 *   atomic LRU pruning.
 */
class WineRuntimeManager(
    private val filesDir: File,
    private val storageManager: ContainerStorageManager = ContainerStorageManager(filesDir)
) {
    companion object {
        const val MIN_DISK_CACHE_MB = 1024
        const val MAX_DISK_CACHE_MB = 4096
        const val DEFAULT_DISK_CACHE_MB = 2048
        const val DEFAULT_CODE_BUFFER_MB = 256
        const val MIN_CODE_BUFFER_MB = 64
        const val MAX_CODE_BUFFER_MB = 1024

        private const val BYTES_PER_MIB = 1024L * 1024L
        private val ELF_MAGIC = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
        private const val ELFCLASS64 = 2
        private const val ELFDATA2LSB = 1
        private const val EM_AARCH64 = 0x00B7

        const val PE_MACHINE_I386 = 0x014C
        const val PE_MACHINE_AMD64 = 0x8664
        const val PE_MACHINE_ARM64 = 0xAA64
        const val PE_MACHINE_ARM64EC = 0xA641
    }

    enum class WineTranslatorMode(val id: String, val label: String) {
        FEXCORE_ARM64EC("fexcore_arm64ec", "FEXCore ARM64EC (Bionic Native)"),
        FEXCORE_WOW64("fexcore_wow64", "FEXCore WoW64 (32-bit via FEX)"),
        WOWBOX64_32BIT_FALLBACK("wowbox64_fallback", "WowBox64 (32-bit Fallback)")
    }

    enum class ArchiveFormat {
        TAR_ZST,
        TAR_GZIP,
        ZIP,
        TAR_PLAIN
    }

    data class FexRuntimeConfig(
        val rpmallocOnDemandCommit: Boolean = true,
        val codeBufferSizeMb: Int = DEFAULT_CODE_BUFFER_MB,
        val diskCacheEnabled: Boolean = true,
        val diskCacheCapMb: Int = DEFAULT_DISK_CACHE_MB,
        val preferWowBox64For32Bit: Boolean = false
    ) {
        fun normalized(): FexRuntimeConfig = copy(
            codeBufferSizeMb = codeBufferSizeMb.coerceIn(MIN_CODE_BUFFER_MB, MAX_CODE_BUFFER_MB),
            diskCacheCapMb = diskCacheCapMb.coerceIn(MIN_DISK_CACHE_MB, MAX_DISK_CACHE_MB)
        )
    }

    data class InstalledWineRuntime(
        val runtimeId: String,
        val displayName: String,
        val version: String,
        val isBionicProton: Boolean,
        val isArm64Ec: Boolean,
        val rootPath: String,
        val wineBinaryPath: String?,
        val wineserverBinaryPath: String?,
        val unixLibDirPath: String?,
        val fexArm64EcDllPath: String?,
        val fexArm64EcUnixSoPath: String?,
        val fexWow64UnixSoPath: String?,
        val wowBox64DllPath: String?,
        val wowBox64UnixSoPath: String?,
        val baseLayerId: String,
        val sha256: String,
        val totalBytes: Long,
        val verifiedArm64ElfCount: Int,
        val installedAtEpochMs: Long
    ) {
        val hasCompleteFexArm64EcPair: Boolean
            get() = !fexArm64EcDllPath.isNullOrBlank() && !fexArm64EcUnixSoPath.isNullOrBlank()

        val hasFexWow64Companion: Boolean
            get() = !fexWow64UnixSoPath.isNullOrBlank()

        val hasWowBox64Fallback: Boolean
            get() = !wowBox64DllPath.isNullOrBlank() || !wowBox64UnixSoPath.isNullOrBlank()

        fun resolveTranslatorMode(is32BitWorkload: Boolean, preferWowBox64For32Bit: Boolean): WineTranslatorMode {
            if (is32BitWorkload && preferWowBox64For32Bit && hasWowBox64Fallback) {
                return WineTranslatorMode.WOWBOX64_32BIT_FALLBACK
            }
            if (is32BitWorkload && hasFexWow64Companion) {
                return WineTranslatorMode.FEXCORE_WOW64
            }
            return WineTranslatorMode.FEXCORE_ARM64EC
        }
    }

    data class RuntimeInstallResult(
        val success: Boolean,
        val runtime: InstalledWineRuntime? = null,
        val error: String? = null
    )

    data class DiskCachePruneResult(
        val beforeBytes: Long,
        val afterBytes: Long,
        val capBytes: Long,
        val prunedFilesCount: Int,
        val freedBytes: Long
    )

    data class WineRuntimeManagerState(
        val runtimes: List<InstalledWineRuntime> = emptyList(),
        val activeRuntimeId: String? = null,
        val fexConfig: FexRuntimeConfig = FexRuntimeConfig(),
        val fexDiskCacheDirPath: String = "",
        val fexDiskCacheBytes: Long = 0L,
        val lastStatusMessage: String? = null
    )

    private val runtimesRoot: File = File(filesDir, "wine_runtimes")
    private val fexDiskCacheDir: File = File(filesDir, "fex_disk_cache")
    private val fexConfigFile: File = File(runtimesRoot, "fex_runtime_config.json")
    private val activeRuntimeFile: File = File(runtimesRoot, "active_runtime.txt")
    private val runtimeLock = Any()

    private val _state = MutableStateFlow(
        WineRuntimeManagerState(fexDiskCacheDirPath = fexDiskCacheDir.absolutePath)
    )
    val state: StateFlow<WineRuntimeManagerState> = _state.asStateFlow()

    init {
        runtimesRoot.mkdirs()
        fexDiskCacheDir.mkdirs()
        refresh()
    }

    fun getFexDiskCacheDir(): File = fexDiskCacheDir.apply { mkdirs() }

    fun refresh(): WineRuntimeManagerState = synchronized(runtimeLock) {
        val loadedRuntimes = runtimesRoot.listFiles()
            ?.filter { it.isDirectory && !it.name.endsWith(".staging") }
            ?.mapNotNull { dir ->
                val manifest = File(dir, "runtime_manifest.json")
                if (!manifest.isFile) return@mapNotNull null
                runCatching { parseRuntimeManifest(manifest.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.installedAtEpochMs }
            ?: emptyList()

        val savedActive = if (activeRuntimeFile.isFile) {
            runCatching { activeRuntimeFile.readText().trim() }.getOrNull()
        } else {
            null
        }
        val effectiveActive = savedActive?.takeIf { id -> loadedRuntimes.any { it.runtimeId == id } }
            ?: loadedRuntimes.firstOrNull()?.runtimeId

        val config = loadFexConfigLocked()
        val cacheBytes = measureFexDiskCacheBytes()
        val next = WineRuntimeManagerState(
            runtimes = loadedRuntimes,
            activeRuntimeId = effectiveActive,
            fexConfig = config,
            fexDiskCacheDirPath = fexDiskCacheDir.absolutePath,
            fexDiskCacheBytes = cacheBytes,
            lastStatusMessage = _state.value.lastStatusMessage
        )
        _state.value = next
        next
    }

    fun getActiveRuntime(): InstalledWineRuntime? {
        val st = _state.value
        val id = st.activeRuntimeId ?: return st.runtimes.firstOrNull()
        return st.runtimes.firstOrNull { it.runtimeId == id } ?: st.runtimes.firstOrNull()
    }

    fun setActiveRuntime(runtimeId: String): Boolean = synchronized(runtimeLock) {
        val exists = _state.value.runtimes.any { it.runtimeId == runtimeId }
        if (!exists) return false
        writeTextAtomically(activeRuntimeFile, runtimeId)
        _state.update { it.copy(activeRuntimeId = runtimeId, lastStatusMessage = "Activated runtime $runtimeId") }
        true
    }

    fun updateFexConfig(config: FexRuntimeConfig): FexRuntimeConfig = synchronized(runtimeLock) {
        val clean = config.normalized()
        writeTextAtomically(fexConfigFile, serializeFexConfig(clean))
        val cacheBytes = measureFexDiskCacheBytes()
        _state.update {
            it.copy(
                fexConfig = clean,
                fexDiskCacheBytes = cacheBytes,
                lastStatusMessage = "Updated FEX 2603+ runtime config (DiskCache cap ${clean.diskCacheCapMb} MB)"
            )
        }
        clean
    }

    /**
     * Installs a modular `.wcp`, `.tar.zst`, `.tar.gz`, or `.zip` Bionic Wine / Proton 11+ ARM64EC
     * runtime package from disk with full Zip-Slip/Tar-Slip and ARM64 ELF/PE validation.
     */
    fun installRuntimePackageFile(
        packageFile: File,
        explicitRuntimeId: String? = null
    ): RuntimeInstallResult {
        if (!packageFile.isFile) {
            return RuntimeInstallResult(false, error = "Runtime package does not exist: ${packageFile.absolutePath}")
        }
        return FileInputStream(packageFile).use { fis ->
            installRuntimePackageStream(
                inputStream = fis,
                sourceName = packageFile.name,
                explicitRuntimeId = explicitRuntimeId
            )
        }
    }

    /**
     * Streams, validates, and atomically installs a Bionic Proton 11 ARM64EC / FEXCore `.wcp`,
     * `.tar.zst`, `.tar.gz`, or `.zip` package, registering it as a read-only base layer in
     * [ContainerStorageManager].
     */
    fun installRuntimePackageStream(
        inputStream: InputStream,
        sourceName: String,
        explicitRuntimeId: String? = null
    ): RuntimeInstallResult = synchronized(runtimeLock) {
        val safeId = sanitizeId(
            explicitRuntimeId?.ifBlank { null }
                ?: sourceName
                    .removeSuffix(".tar.zst")
                    .removeSuffix(".tar.gz")
                    .removeSuffix(".tgz")
                    .removeSuffix(".wcp")
                    .removeSuffix(".zip")
                    .removeSuffix(".tar")
        )
        val targetDir = File(runtimesRoot, safeId)
        val stagingDir = File(runtimesRoot, "$safeId.staging")
        stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        val canonicalStaging = stagingDir.canonicalFile
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        var verifiedArm64Elfs = 0

        val extractResult = runCatching {
            val pushback = PushbackInputStream(BufferedInputStream(inputStream), 8)
            val format = detectArchiveFormat(pushback, sourceName)
            when (format) {
                ArchiveFormat.ZIP -> {
                    extractZipEntries(pushback, stagingDir, canonicalStaging, digest) { bytes ->
                        totalBytes += bytes
                    }
                }
                ArchiveFormat.TAR_ZST -> {
                    ZstdInputStream(pushback).use { zstIn ->
                        extractTarEntries(zstIn, stagingDir, canonicalStaging, digest) { bytes ->
                            totalBytes += bytes
                        }
                    }
                }
                ArchiveFormat.TAR_GZIP -> {
                    GzipCompressorInputStream(pushback).use { gzIn ->
                        extractTarEntries(gzIn, stagingDir, canonicalStaging, digest) { bytes ->
                            totalBytes += bytes
                        }
                    }
                }
                ArchiveFormat.TAR_PLAIN -> {
                    extractTarEntries(pushback, stagingDir, canonicalStaging, digest) { bytes ->
                        totalBytes += bytes
                    }
                }
            }

            // Validate every native .so and ARM64 ELF executable inside staging
            verifiedArm64Elfs = validateExtractedBinaries(stagingDir)
        }

        if (extractResult.isFailure) {
            stagingDir.deleteRecursively()
            return@synchronized RuntimeInstallResult(
                success = false,
                error = extractResult.exceptionOrNull()?.message ?: "Runtime archive extraction failed"
            )
        }

        val discovered = inspectRuntimeLayout(stagingDir, sourceName, safeId)
        if (discovered.wineBinaryRel == null && discovered.fexArm64EcDllRel == null && verifiedArm64Elfs == 0) {
            stagingDir.deleteRecursively()
            return@synchronized RuntimeInstallResult(
                success = false,
                error = "Package $sourceName contains no valid ARM64 Wine/Proton or FEXCore runtime binaries"
            )
        }

        // Atomically promote staging -> targetDir
        targetDir.deleteRecursively()
        if (!stagingDir.renameTo(targetDir)) {
            stagingDir.copyRecursively(targetDir, overwrite = true)
            stagingDir.deleteRecursively()
        }

        // Register deduplicated read-only base layer in ContainerStorageManager
        val baseLayerId = "wine_rt_$safeId"
        val baseLayer = storageManager.registerReadOnlyBaseLayer(
            layerId = baseLayerId,
            displayName = discovered.displayName,
            kind = ContainerStorageManager.LayerKind.WINE_PROTON_RUNTIME,
            sourceDir = targetDir
        )

        fun resolveFinal(rel: String?): String? = rel?.let { File(targetDir, it).absolutePath }

        val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
        val installed = InstalledWineRuntime(
            runtimeId = safeId,
            displayName = discovered.displayName,
            version = discovered.version,
            isBionicProton = discovered.isBionicProton,
            isArm64Ec = discovered.isArm64Ec,
            rootPath = targetDir.absolutePath,
            wineBinaryPath = resolveFinal(discovered.wineBinaryRel),
            wineserverBinaryPath = resolveFinal(discovered.wineserverBinaryRel),
            unixLibDirPath = resolveFinal(discovered.unixLibDirRel),
            fexArm64EcDllPath = resolveFinal(discovered.fexArm64EcDllRel),
            fexArm64EcUnixSoPath = resolveFinal(discovered.fexArm64EcUnixSoRel),
            fexWow64UnixSoPath = resolveFinal(discovered.fexWow64UnixSoRel),
            wowBox64DllPath = resolveFinal(discovered.wowBox64DllRel),
            wowBox64UnixSoPath = resolveFinal(discovered.wowBox64UnixSoRel),
            baseLayerId = baseLayer.layerId,
            sha256 = shaHex,
            totalBytes = totalBytes,
            verifiedArm64ElfCount = verifiedArm64Elfs,
            installedAtEpochMs = System.currentTimeMillis()
        )
        writeTextAtomically(File(targetDir, "runtime_manifest.json"), serializeRuntimeManifest(installed))
        if (!activeRuntimeFile.isFile) {
            writeTextAtomically(activeRuntimeFile, installed.runtimeId)
        }
        refresh()
        _state.update {
            it.copy(lastStatusMessage = "Installed ${installed.displayName} (${installed.version})")
        }
        RuntimeInstallResult(success = true, runtime = installed)
    }

    /**
     * Measures real total bytes occupied by files in the persistent FEX DiskCache directory.
     */
    fun measureFexDiskCacheBytes(): Long {
        if (!fexDiskCacheDir.isDirectory) return 0L
        var total = 0L
        fexDiskCacheDir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    /**
     * Enforces the configured FEX DiskCache cap (`1–4 GB` in production, or explicit `capBytesOverride`
     * for deterministic boundary testing) via atomic LRU pruning: oldest `lastModified()` cache files
     * are deleted first until usage is at or below the cap.
     */
    fun pruneFexDiskCacheLru(capBytesOverride: Long? = null): DiskCachePruneResult = synchronized(runtimeLock) {
        fexDiskCacheDir.mkdirs()
        val cfg = loadFexConfigLocked()
        val capBytes = (capBytesOverride ?: (cfg.diskCacheCapMb.toLong() * BYTES_PER_MIB))
            .coerceAtLeast(0L)

        val entries = fexDiskCacheDir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
            .toList()

        val beforeBytes = entries.sumOf { it.length() }
        var currentBytes = beforeBytes
        var prunedCount = 0
        var freedBytes = 0L

        if (currentBytes > capBytes) {
            for (file in entries) {
                if (currentBytes <= capBytes) break
                val len = file.length()
                // Rename to a .pruning marker first then unlink to avoid readers seeing partial truncation
                val tombstone = File(file.parentFile, ".${file.name}.pruning")
                val unlinked = if (file.renameTo(tombstone)) {
                    tombstone.delete()
                } else {
                    file.delete()
                }
                if (unlinked) {
                    currentBytes = (currentBytes - len).coerceAtLeast(0L)
                    freedBytes += len
                    prunedCount++
                }
            }
        }

        _state.update {
            it.copy(
                fexDiskCacheBytes = currentBytes,
                lastStatusMessage = if (prunedCount > 0) {
                    "Pruned $prunedCount FEX cache entries (${freedBytes / 1024L} KiB freed)"
                } else {
                    "FEX DiskCache within cap"
                }
            )
        }
        DiskCachePruneResult(
            beforeBytes = beforeBytes,
            afterBytes = currentBytes,
            capBytes = capBytes,
            prunedFilesCount = prunedCount,
            freedBytes = freedBytes
        )
    }

    /**
     * Emits FEX 2603+ and Bionic Proton ARM64EC runtime environment variables, ensuring:
     * - Native ARM64 execution of Wine unixcalls (`aarch64-unix`), Vulkan, and audio `.so` libraries.
     * - On-demand RPMalloc memory commit + enlarged CodeBuffer sizing.
     * - Persistent FEX DiskCache directory + cap configuration.
     * - Clean FEXCore (`libarm64ecfex.dll` + `libarm64ecfex.so` / `libwow64fex.so`) or WowBox64
     *   32-bit fallback emulator routing.
     */
    fun buildFexRuntimeEnvironment(
        runtime: InstalledWineRuntime? = getActiveRuntime(),
        fexConfig: FexRuntimeConfig = _state.value.fexConfig,
        is32BitWorkload: Boolean = false
    ): Map<String, String> {
        val cfg = fexConfig.normalized()
        fexDiskCacheDir.mkdirs()

        val env = linkedMapOf<String, String>()
        // FEX 2603+ memory allocator & enlarged CodeBuffer
        env["FEX_RPMALLOC_ONDEMAND"] = if (cfg.rpmallocOnDemandCommit) "1" else "0"
        env["FEX_ALLOCATOR"] = if (cfg.rpmallocOnDemandCommit) "rpmalloc" else "system"
        env["FEX_CODEBUFFERSIZE"] = cfg.codeBufferSizeMb.toString()
        env["FEX_MAXCODEBUFFERSIZE"] = (cfg.codeBufferSizeMb * 2).coerceAtMost(MAX_CODE_BUFFER_MB).toString()

        // Persistent FEX DiskCache (1-4 GB configurable cap)
        env["FEX_DISKCACHE"] = if (cfg.diskCacheEnabled) "1" else "0"
        env["FEX_CACHE_DIR"] = fexDiskCacheDir.absolutePath
        env["FEX_DISKCACHE_MAX_MB"] = cfg.diskCacheCapMb.toString()

        // Keep Wine unixcalls, Vulkan, and audio libraries natively on ARM64
        env["SNAPVM_WINE_UNIXCALL_ARCH"] = "aarch64"
        env["SNAPVM_NATIVE_ARM64_VULKAN_AUDIO"] = "1"

        if (runtime != null) {
            val mode = runtime.resolveTranslatorMode(is32BitWorkload, cfg.preferWowBox64For32Bit)
            env["SNAPVM_WINE_RUNTIME_ID"] = runtime.runtimeId
            env["SNAPVM_WINE_RUNTIME_VERSION"] = runtime.version
            env["SNAPVM_WINE_BIONIC_PROTON"] = if (runtime.isBionicProton) "1" else "0"
            env["SNAPVM_WINE_ARM64EC"] = if (runtime.isArm64Ec) "1" else "0"
            env["SNAPVM_WINE_TRANSLATOR_MODE"] = mode.id

            val libPaths = buildList {
                runtime.unixLibDirPath?.let { add(it) }
                val rootLib = File(runtime.rootPath, "lib")
                if (rootLib.isDirectory) add(rootLib.absolutePath)
                runtime.fexArm64EcUnixSoPath?.let { File(it).parent }?.let { add(it) }
            }.distinct()
            if (libPaths.isNotEmpty()) {
                env["WINE_UNIX_LIB_PATH"] = libPaths.joinToString(":")
                env["LD_LIBRARY_PATH"] = libPaths.joinToString(":")
            }

            when (mode) {
                WineTranslatorMode.WOWBOX64_32BIT_FALLBACK -> {
                    env["HODLL"] = runtime.wowBox64DllPath?.let { File(it).name } ?: "wowbox64.dll"
                    runtime.fexArm64EcDllPath?.let { env["HODLL64"] = File(it).name }
                    env["WINE_WOW64_EMULATOR"] = "wowbox64"
                    runtime.wowBox64DllPath?.let { env["SNAPVM_WOWBOX64_DLL"] = it }
                    runtime.wowBox64UnixSoPath?.let { env["SNAPVM_WOWBOX64_UNIX_SO"] = it }
                }
                WineTranslatorMode.FEXCORE_WOW64 -> {
                    env["HODLL"] = "libwow64fex.dll"
                    runtime.fexArm64EcDllPath?.let { env["HODLL64"] = File(it).name }
                    env["WINE_WOW64_EMULATOR"] = "fexcore"
                    runtime.fexWow64UnixSoPath?.let { env["SNAPVM_FEX_WOW64_UNIX_SO"] = it }
                    runtime.fexArm64EcDllPath?.let { env["SNAPVM_FEX_ARM64EC_DLL"] = it }
                    runtime.fexArm64EcUnixSoPath?.let { env["SNAPVM_FEX_ARM64EC_UNIX_SO"] = it }
                }
                WineTranslatorMode.FEXCORE_ARM64EC -> {
                    env["HODLL64"] = runtime.fexArm64EcDllPath?.let { File(it).name } ?: "libarm64ecfex.dll"
                    env["HODLL"] = if (cfg.preferWowBox64For32Bit && !runtime.wowBox64DllPath.isNullOrBlank()) {
                        File(runtime.wowBox64DllPath).name
                    } else {
                        "libwow64fex.dll"
                    }
                    env["WINE_ARM64EC_EMULATOR"] = "fexcore"
                    runtime.fexArm64EcDllPath?.let { env["SNAPVM_FEX_ARM64EC_DLL"] = it }
                    runtime.fexArm64EcUnixSoPath?.let { env["SNAPVM_FEX_ARM64EC_UNIX_SO"] = it }
                    runtime.fexWow64UnixSoPath?.let { env["SNAPVM_FEX_WOW64_UNIX_SO"] = it }
                }
            }
        } else {
            env["HODLL64"] = "libarm64ecfex.dll"
            env["HODLL"] = if (is32BitWorkload && cfg.preferWowBox64For32Bit) {
                "wowbox64.dll"
            } else {
                "libwow64fex.dll"
            }
            env["SNAPVM_WINE_TRANSLATOR_MODE"] = if (is32BitWorkload && cfg.preferWowBox64For32Bit) {
                WineTranslatorMode.WOWBOX64_32BIT_FALLBACK.id
            } else {
                WineTranslatorMode.FEXCORE_ARM64EC.id
            }
        }
        return env
    }

    /**
     * Strictly verifies 64-bit little-endian ARM64 ELF header (`\x7FELF`, `ELFCLASS64`,
     * `ELFDATA2LSB`, `EM_AARCH64 = 0x00B7`).
     */
    fun isValidArm64ElfBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 20L) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val hdr = ByteArray(20)
                if (fis.read(hdr) != 20) return@use false
                val magicOk = hdr[0] == ELF_MAGIC[0] && hdr[1] == ELF_MAGIC[1] &&
                    hdr[2] == ELF_MAGIC[2] && hdr[3] == ELF_MAGIC[3]
                val isElf64 = (hdr[4].toInt() and 0xFF) == ELFCLASS64
                val isLittleEndian = (hdr[5].toInt() and 0xFF) == ELFDATA2LSB
                val eMachine = (hdr[18].toInt() and 0xFF) or ((hdr[19].toInt() and 0xFF) shl 8)
                magicOk && isElf64 && isLittleEndian && eMachine == EM_AARCH64
            }
        }.getOrDefault(false)
    }

    /**
     * Reads the PE COFF Machine ID (`0xAA64` ARM64, `0xA641` ARM64EC, `0x8664` AMD64, `0x014C` x86)
     * from a Windows `.dll`/`.exe` file, or returns `null` if not a valid PE binary.
     */
    fun readPeMachineType(file: File): Int? {
        if (!file.isFile || file.length() < 64L) return null
        return runCatching {
            FileInputStream(file).use { fis ->
                val dos = ByteArray(64)
                if (fis.read(dos) != 64) return@use null
                if (dos[0] != 'M'.code.toByte() || dos[1] != 'Z'.code.toByte()) return@use null
                val peOffset = (dos[60].toInt() and 0xFF) or
                    ((dos[61].toInt() and 0xFF) shl 8) or
                    ((dos[62].toInt() and 0xFF) shl 16) or
                    ((dos[63].toInt() and 0xFF) shl 24)
                if (peOffset < 64 || peOffset.toLong() + 6L > file.length()) return@use null
                val skipBytes = (peOffset - 64).toLong()
                var skipped = 0L
                while (skipped < skipBytes) {
                    val s = fis.skip(skipBytes - skipped)
                    if (s <= 0) break
                    skipped += s
                }
                val peHdr = ByteArray(6)
                if (fis.read(peHdr) != 6) return@use null
                if (peHdr[0] != 'P'.code.toByte() || peHdr[1] != 'E'.code.toByte() ||
                    peHdr[2].toInt() != 0 || peHdr[3].toInt() != 0
                ) {
                    return@use null
                }
                (peHdr[4].toInt() and 0xFF) or ((peHdr[5].toInt() and 0xFF) shl 8)
            }
        }.getOrNull()
    }

    private fun detectArchiveFormat(stream: PushbackInputStream, sourceName: String): ArchiveFormat {
        val header = ByteArray(4)
        val read = stream.read(header)
        if (read > 0) {
            stream.unread(header, 0, read)
        }
        if (read >= 4) {
            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            val b2 = header[2].toInt() and 0xFF
            val b3 = header[3].toInt() and 0xFF
            if (b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD) return ArchiveFormat.TAR_ZST
            if (b0 == 0x1F && b1 == 0x8B) return ArchiveFormat.TAR_GZIP
            if (b0 == 0x50 && b1 == 0x4B && b2 == 0x03 && b3 == 0x04) return ArchiveFormat.ZIP
        }
        val lower = sourceName.lowercase(Locale.US)
        return when {
            lower.endsWith(".zst") || lower.endsWith(".wcp") -> ArchiveFormat.TAR_ZST
            lower.endsWith(".gz") || lower.endsWith(".tgz") -> ArchiveFormat.TAR_GZIP
            lower.endsWith(".zip") -> ArchiveFormat.ZIP
            else -> ArchiveFormat.TAR_PLAIN
        }
    }

    private fun extractZipEntries(
        input: InputStream,
        stagingDir: File,
        canonicalStaging: File,
        digest: MessageDigest,
        onBytesWritten: (Long) -> Unit
    ) {
        ZipInputStream(input).use { zis ->
            val buf = ByteArray(16384)
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = validateArchiveEntryPath(entry.name, stagingDir, canonicalStaging)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            digest.update(buf, 0, r)
                            onBytesWritten(r.toLong())
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun extractTarEntries(
        input: InputStream,
        stagingDir: File,
        canonicalStaging: File,
        digest: MessageDigest,
        onBytesWritten: (Long) -> Unit
    ) {
        TarArchiveInputStream(input).use { tis ->
            val buf = ByteArray(16384)
            var entry: TarArchiveEntry? = tis.nextEntry
            while (entry != null) {
                val entryName = entry.name
                val outFile = validateArchiveEntryPath(entryName, stagingDir, canonicalStaging)
                when {
                    entry.isDirectory -> outFile.mkdirs()
                    entry.isSymbolicLink -> {
                        val linkTarget = entry.linkName.orEmpty().replace('\\', '/')
                        if (linkTarget.startsWith("/") || linkTarget.split('/').any { it == ".." }) {
                            throw SecurityException("Blocked unsafe symlink target in runtime archive: $entryName -> $linkTarget")
                        }
                    }
                    entry.isFile -> {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val r = tis.read(buf)
                                if (r <= 0) break
                                fos.write(buf, 0, r)
                                digest.update(buf, 0, r)
                                onBytesWritten(r.toLong())
                            }
                        }
                        if ((entry.mode and 0b001001001) != 0) {
                            outFile.setExecutable(true, false)
                        }
                    }
                }
                entry = tis.nextEntry
            }
        }
    }

    /**
     * Rejects Zip-Slip / Tar-Slip attacks across both Unix (`/`, `../`) and Windows (`\`, `..\`, drive letters).
     */
    fun validateArchiveEntryPath(rawEntryName: String, stagingDir: File, canonicalStaging: File): File {
        val normalized = rawEntryName.replace('\\', '/')
        if (normalized.isBlank() ||
            normalized.startsWith("/") ||
            Regex("^[A-Za-z]:").containsMatchIn(normalized) ||
            normalized.split('/').any { it == ".." }
        ) {
            throw SecurityException("Blocked Zip-Slip/Tar-Slip entry: $rawEntryName")
        }
        val cleanRel = normalized.trimStart('.').trimStart('/')
        if (cleanRel.isBlank()) return canonicalStaging
        val outFile = File(stagingDir, cleanRel).canonicalFile
        val expectedPrefix = canonicalStaging.path + File.separator
        if (outFile.path != canonicalStaging.path && !outFile.path.startsWith(expectedPrefix)) {
            throw SecurityException("Blocked archive destination escape: $rawEntryName")
        }
        return outFile
    }

    private fun validateExtractedBinaries(stagingDir: File): Int {
        var verifiedElfs = 0
        stagingDir.walkTopDown().forEach { file ->
            if (!file.isFile) return@forEach
            val lower = file.name.lowercase(Locale.US)
            val isSharedObj = lower.endsWith(".so") || lower.contains(".so.")
            val isKnownElfExec = lower == "wine" || lower == "wine64" || lower == "wineserver"
            if (isSharedObj || isKnownElfExec) {
                if (!isValidArm64ElfBinary(file)) {
                    throw IllegalArgumentException(
                        "Rejected non-ARM64 ELF binary (expected ELFCLASS64 + EM_AARCH64): ${file.relativeTo(stagingDir).path}"
                    )
                }
                file.setReadable(true, false)
                file.setExecutable(true, false)
                verifiedElfs++
            } else if (lower == "libarm64ecfex.dll" || lower == "wowbox64.dll" || lower == "libwow64fex.dll") {
                val machine = readPeMachineType(file)
                    ?: throw IllegalArgumentException("Corrupt PE header in emulator DLL: ${file.name}")
                val validMachine = when (lower) {
                    "libarm64ecfex.dll" -> machine == PE_MACHINE_ARM64EC || machine == PE_MACHINE_ARM64 || machine == PE_MACHINE_AMD64
                    "wowbox64.dll", "libwow64fex.dll" -> machine == PE_MACHINE_ARM64 || machine == PE_MACHINE_ARM64EC || machine == PE_MACHINE_AMD64 || machine == PE_MACHINE_I386
                    else -> true
                }
                if (!validMachine) {
                    throw IllegalArgumentException("Unexpected PE machine 0x${machine.toString(16)} in ${file.name}")
                }
            }
        }
        return verifiedElfs
    }

    private data class DiscoveredRuntimeLayout(
        val displayName: String,
        val version: String,
        val isBionicProton: Boolean,
        val isArm64Ec: Boolean,
        val wineBinaryRel: String?,
        val wineserverBinaryRel: String?,
        val unixLibDirRel: String?,
        val fexArm64EcDllRel: String?,
        val fexArm64EcUnixSoRel: String?,
        val fexWow64UnixSoRel: String?,
        val wowBox64DllRel: String?,
        val wowBox64UnixSoRel: String?
    )

    private fun inspectRuntimeLayout(stagingDir: File, sourceName: String, runtimeId: String): DiscoveredRuntimeLayout {
        var displayName = sourceName
            .removeSuffix(".tar.zst")
            .removeSuffix(".tar.gz")
            .removeSuffix(".wcp")
            .removeSuffix(".zip")
            .ifBlank { runtimeId }
        var version = "11.0-1"
        var isBionicProton = displayName.contains("proton", ignoreCase = true) ||
            displayName.contains("bionic", ignoreCase = true)
        var isArm64Ec = displayName.contains("arm64ec", ignoreCase = true)

        // Read optional Winlator/SnapVM profile.json metadata inside .wcp archives
        val profileJson = stagingDir.walkTopDown().firstOrNull {
            it.isFile && (it.name.equals("profile.json", ignoreCase = true) || it.name.equals("meta.json", ignoreCase = true))
        }
        if (profileJson != null) {
            runCatching {
                val obj = JSONObject(profileJson.readText())
                val nameVal = obj.optString("name", "").ifBlank { obj.optString("description", "") }
                if (nameVal.isNotBlank()) displayName = nameVal
                val verVal = obj.optString("versionName", "").ifBlank { obj.optString("version", "") }
                if (verVal.isNotBlank()) version = verVal
                if (obj.optString("type", "").contains("proton", ignoreCase = true) ||
                    obj.optString("abi", "").contains("bionic", ignoreCase = true)
                ) {
                    isBionicProton = true
                }
                if (obj.optString("arch", "").contains("arm64ec", ignoreCase = true) ||
                    obj.optBoolean("arm64ec", false)
                ) {
                    isArm64Ec = true
                }
            }
        }

        var wineBin: String? = null
        var wineserverBin: String? = null
        var unixLibDir: String? = null
        var fexArm64EcDll: String? = null
        var fexArm64EcSo: String? = null
        var fexWow64So: String? = null
        var wowBox64Dll: String? = null
        var wowBox64So: String? = null

        stagingDir.walkTopDown().forEach { f ->
            if (!f.isFile) return@forEach
            val rel = f.relativeTo(stagingDir).path.replace('\\', '/')
            val lower = f.name.lowercase(Locale.US)
            when {
                (lower == "wine" || lower == "wine64") && wineBin == null -> wineBin = rel
                lower == "wineserver" && wineserverBin == null -> wineserverBin = rel
                lower == "libarm64ecfex.dll" -> {
                    fexArm64EcDll = rel
                    isArm64Ec = true
                }
                lower == "libarm64ecfex.so" -> {
                    fexArm64EcSo = rel
                    isArm64Ec = true
                }
                lower == "libwow64fex.so" -> fexWow64So = rel
                lower == "wowbox64.dll" -> wowBox64Dll = rel
                lower == "libbox64.so" || lower == "libwowbox64.so" -> wowBox64So = rel
            }
            if (unixLibDir == null && rel.contains("aarch64-unix", ignoreCase = true)) {
                unixLibDir = f.parentFile?.relativeTo(stagingDir)?.path?.replace('\\', '/')
            }
        }

        return DiscoveredRuntimeLayout(
            displayName = displayName,
            version = version,
            isBionicProton = isBionicProton,
            isArm64Ec = isArm64Ec,
            wineBinaryRel = wineBin,
            wineserverBinaryRel = wineserverBin,
            unixLibDirRel = unixLibDir,
            fexArm64EcDllRel = fexArm64EcDll,
            fexArm64EcUnixSoRel = fexArm64EcSo,
            fexWow64UnixSoRel = fexWow64So,
            wowBox64DllRel = wowBox64Dll,
            wowBox64UnixSoRel = wowBox64So
        )
    }

    private fun loadFexConfigLocked(): FexRuntimeConfig {
        if (!fexConfigFile.isFile) return FexRuntimeConfig()
        return runCatching {
            val o = JSONObject(fexConfigFile.readText())
            FexRuntimeConfig(
                rpmallocOnDemandCommit = o.optBoolean("rpmallocOnDemandCommit", true),
                codeBufferSizeMb = o.optInt("codeBufferSizeMb", DEFAULT_CODE_BUFFER_MB),
                diskCacheEnabled = o.optBoolean("diskCacheEnabled", true),
                diskCacheCapMb = o.optInt("diskCacheCapMb", DEFAULT_DISK_CACHE_MB),
                preferWowBox64For32Bit = o.optBoolean("preferWowBox64For32Bit", false)
            ).normalized()
        }.getOrDefault(FexRuntimeConfig())
    }

    private fun serializeFexConfig(c: FexRuntimeConfig): String = JSONObject().apply {
        put("rpmallocOnDemandCommit", c.rpmallocOnDemandCommit)
        put("codeBufferSizeMb", c.codeBufferSizeMb)
        put("diskCacheEnabled", c.diskCacheEnabled)
        put("diskCacheCapMb", c.diskCacheCapMb)
        put("preferWowBox64For32Bit", c.preferWowBox64For32Bit)
    }.toString(2)

    private fun serializeRuntimeManifest(r: InstalledWineRuntime): String = JSONObject().apply {
        put("runtimeId", r.runtimeId)
        put("displayName", r.displayName)
        put("version", r.version)
        put("isBionicProton", r.isBionicProton)
        put("isArm64Ec", r.isArm64Ec)
        put("rootPath", r.rootPath)
        put("wineBinaryPath", r.wineBinaryPath ?: JSONObject.NULL)
        put("wineserverBinaryPath", r.wineserverBinaryPath ?: JSONObject.NULL)
        put("unixLibDirPath", r.unixLibDirPath ?: JSONObject.NULL)
        put("fexArm64EcDllPath", r.fexArm64EcDllPath ?: JSONObject.NULL)
        put("fexArm64EcUnixSoPath", r.fexArm64EcUnixSoPath ?: JSONObject.NULL)
        put("fexWow64UnixSoPath", r.fexWow64UnixSoPath ?: JSONObject.NULL)
        put("wowBox64DllPath", r.wowBox64DllPath ?: JSONObject.NULL)
        put("wowBox64UnixSoPath", r.wowBox64UnixSoPath ?: JSONObject.NULL)
        put("baseLayerId", r.baseLayerId)
        put("sha256", r.sha256)
        put("totalBytes", r.totalBytes)
        put("verifiedArm64ElfCount", r.verifiedArm64ElfCount)
        put("installedAtEpochMs", r.installedAtEpochMs)
    }.toString(2)

    private fun parseRuntimeManifest(raw: String): InstalledWineRuntime {
        val o = JSONObject(raw)
        fun optNullable(key: String): String? =
            if (o.isNull(key)) null else o.optString(key, "").ifBlank { null }
        return InstalledWineRuntime(
            runtimeId = o.getString("runtimeId"),
            displayName = o.optString("displayName", o.getString("runtimeId")),
            version = o.optString("version", "11.0-1"),
            isBionicProton = o.optBoolean("isBionicProton", true),
            isArm64Ec = o.optBoolean("isArm64Ec", true),
            rootPath = o.getString("rootPath"),
            wineBinaryPath = optNullable("wineBinaryPath"),
            wineserverBinaryPath = optNullable("wineserverBinaryPath"),
            unixLibDirPath = optNullable("unixLibDirPath"),
            fexArm64EcDllPath = optNullable("fexArm64EcDllPath"),
            fexArm64EcUnixSoPath = optNullable("fexArm64EcUnixSoPath"),
            fexWow64UnixSoPath = optNullable("fexWow64UnixSoPath"),
            wowBox64DllPath = optNullable("wowBox64DllPath"),
            wowBox64UnixSoPath = optNullable("wowBox64UnixSoPath"),
            baseLayerId = o.optString("baseLayerId", "wine_rt_${o.getString("runtimeId")}"),
            sha256 = o.optString("sha256", ""),
            totalBytes = o.optLong("totalBytes", 0L),
            verifiedArm64ElfCount = o.optInt("verifiedArm64ElfCount", 0),
            installedAtEpochMs = o.optLong("installedAtEpochMs", 0L)
        )
    }

    private fun sanitizeId(raw: String): String {
        val cleaned = raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9._-]+"), "_")
            .trim('_', '.', '-')
        return cleaned.ifBlank { "proton_arm64ec_${System.currentTimeMillis()}" }
    }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
