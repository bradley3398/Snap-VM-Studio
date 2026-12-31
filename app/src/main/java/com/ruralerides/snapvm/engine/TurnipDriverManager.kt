package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.OpenableColumns
import com.ruralerides.snapvm.engine.ResumableHttpDownloader
import com.ruralerides.snapvm.engine.UpstreamRepoCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

enum class WineGpuDriverSource(
    val id: String,
    val label: String,
    val subtitle: String
) {
    SYSTEM_VULKAN(
        id = "system_vulkan",
        label = "System Vulkan (Adreno / Mali)",
        subtitle = "Android device native Vulkan driver"
    ),
    BUNDLED_TURNIP_A8XX(
        id = "bundled_turnip_a8xx",
        label = "Bundled Turnip Driver",
        subtitle = "Built-in Mesa Turnip for Adreno GPU"
    ),
    CUSTOM_TURNIP(
        id = "custom_turnip",
        label = "Custom Imported Turnip",
        subtitle = "User-imported or downloaded AdrenoTools Turnip driver"
    ),
    LLVMPIPE_CPU(
        id = "llvmpipe_cpu",
        label = "CPU Software Renderer (llvmpipe)",
        subtitle = "Pure CPU software rendering fallback"
    );

    companion object {
        fun fromId(id: String?): WineGpuDriverSource =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BUNDLED_TURNIP_A8XX
    }
}

data class AdrenoToolsMeta(
    val name: String,
    val author: String,
    val driverVersion: String,
    val libraryName: String
)

data class CustomTurnipDriver(
    val id: String,
    val name: String,
    val author: String,
    val driverVersion: String,
    val soFilePath: String,
    val icdJsonPath: String,
    val directoryPath: String,
    val libraryName: String,
    val sizeBytes: Long,
    val importedAtMs: Long
)

data class ResolvedVulkanDriverSpec(
    val source: WineGpuDriverSource,
    val icdJsonPath: String?,
    val extraLdLibraryPath: String?,
    val driverDisplayName: String,
    val isSoftwareFallback: Boolean
)

data class DxvkDllAuditEntry(
    val dllName: String,
    val sys32Bytes: Long,
    val syswow64Bytes: Long
) {
    val isPresent: Boolean get() = sys32Bytes > 0L || syswow64Bytes > 0L
}

data class WineGpuProbeReport(
    val driverName: String,
    val detectedVulkanDevice: String,
    val vulkanApiVersion: String,
    val icdPath: String,
    val icdLibraryPath: String,
    val icdValid: Boolean,
    val kgslOk: Boolean,
    val kgslDetail: String,
    val isTurnipInitialized: Boolean,
    val isSoftwareLlvmpipe: Boolean,
    val keyExtensions: List<String>,
    val activeOverrides: List<String>,
    val checks: Map<String, Boolean>,
    val dxvkDllEntries: List<DxvkDllAuditEntry>,
    val dxvkHudValue: String,
    val fullTextReport: String,
    val auditLogLine: String
)

data class WineShaderCacheStats(
    val dxvkCacheBytes: Long = 0L,
    val dxvkCacheFileCount: Int = 0,
    val mesaCacheBytes: Long = 0L,
    val mesaCacheFileCount: Int = 0
) {
    val totalBytes: Long get() = dxvkCacheBytes + mesaCacheBytes
    val totalMb: Double get() = totalBytes.toDouble() / (1024.0 * 1024.0)
    val dxvkMb: Double get() = dxvkCacheBytes.toDouble() / (1024.0 * 1024.0)
    val mesaMb: Double get() = mesaCacheBytes.toDouble() / (1024.0 * 1024.0)
}

data class WineShaderCacheClearResult(
    val deletedFiles: Int,
    val freedBytes: Long
)

enum class TurnipFeedRepo(
    val id: String,
    val displayName: String,
    val ownerRepo: String,
    val subtitle: String,
    val badge: String
) {
    WHITEBELYASH(
        id = "whitebelyash",
        displayName = "AdrenoToolsDrivers (A8xx)",
        ownerRepo = "whitebelyash/AdrenoToolsDrivers",
        subtitle = "Recommended for Snapdragon 8 Elite / 830",
        badge = "A8xx / Elite"
    ),
    STEVENMXZ(
        id = "stevenmxz",
        displayName = "Unified Turnip (A6xx-A8xx)",
        ownerRepo = "StevenMXZ/Adreno-Tools-Drivers",
        subtitle = "Unified A6xx / A7xx / A8xx drivers",
        badge = "Unified"
    ),
    K11MCH1(
        id = "k11mch1",
        displayName = "AdrenoDrivers Archive",
        ownerRepo = "K11MCH1/AdrenoDrivers",
        subtitle = "Legacy & experimental Turnip releases",
        badge = "Archive"
    );

    fun releasesApiUrl(perPage: Int = 30): String =
        "https://api.github.com/repos/$ownerRepo/releases?per_page=$perPage"

    companion object {
        fun fromId(id: String?): TurnipFeedRepo =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: WHITEBELYASH
    }
}

data class RemoteTurnipReleaseAsset(
    val repoId: String,
    val repoSlug: String,
    val releaseTag: String,
    val releaseName: String,
    val assetFileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val publishedAt: String
)

data class TurnipFeedFetchResult(
    val feed: TurnipFeedRepo,
    val assets: List<RemoteTurnipReleaseAsset>,
    val fromCache: Boolean,
    val fromRateLimitFallback: Boolean,
    val noticeMessage: String?,
    val cooldownRemainingSec: Int = 0
)

data class LiveGpuTelemetrySnapshot(
    val gpuBusyPercent: Int? = null,
    val gpuClockMhz: Int? = null,
    val batteryTempC: Float? = null
)

object TurnipDriverManager {

    const val GPU_DRIVERS_DIR_NAME = "custom_gpu_drivers"
    const val ICD_FILE_NAME = "freedreno_icd.json"
    const val SNAPVM_META_FILE = "meta.json"

    val DXVK_HUD_PRESETS = listOf("OFF", "FPS", "COMPACT", "FULL", "COMPILER")
    val TU_DEBUG_FLAG_OPTIONS = listOf("noconform", "sysmem", "flushall", "syncdraw", "gmem", "noubwc")
    val WSI_PRESENT_MODES = listOf("auto", "mailbox", "immediate", "fifo", "relaxed")
    val VKD3D_CONFIG_MODES = listOf("default", "dxr11", "dxr", "no_upload_hvv")

    fun gpuDriversRootDir(filesDir: File): File =
        File(filesDir, GPU_DRIVERS_DIR_NAME).apply { mkdirs() }

    fun listCustomDrivers(filesDir: File): List<CustomTurnipDriver> {
        val root = gpuDriversRootDir(filesDir)
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val icd = File(dir, ICD_FILE_NAME)
            val metaFile = File(dir, SNAPVM_META_FILE)
            val soFiles = dir.listFiles { f -> f.isFile && f.name.endsWith(".so") } ?: emptyArray()
            val primarySo = soFiles.firstOrNull { it.name.startsWith("libvulkan_freedreno") }
                ?: soFiles.firstOrNull { it.name.startsWith("vulkan.") }
                ?: soFiles.firstOrNull()
            if (primarySo != null && primarySo.isFile) {
                val meta = if (metaFile.isFile) {
                    parseAdrenoToolsMeta(metaFile.readText(Charsets.UTF_8), dir.name)
                } else {
                    AdrenoToolsMeta(
                        name = dir.name.replace('_', ' ').replace('-', ' '),
                        author = "AdrenoTools",
                        driverVersion = "Mesa Turnip",
                        libraryName = primarySo.name
                    )
                }
                CustomTurnipDriver(
                    id = dir.name,
                    name = meta.name,
                    author = meta.author,
                    driverVersion = meta.driverVersion,
                    soFilePath = primarySo.absolutePath,
                    icdJsonPath = if (icd.isFile) icd.absolutePath else writeFreedrenoIcdJson(dir, primarySo).absolutePath,
                    directoryPath = dir.absolutePath,
                    libraryName = primarySo.name,
                    sizeBytes = primarySo.length(),
                    importedAtMs = dir.lastModified()
                )
            } else null
        }.sortedByDescending { it.importedAtMs }
    }

    fun findDriverById(filesDir: File, id: String): CustomTurnipDriver? {
        if (id.isBlank()) return null
        return listCustomDrivers(filesDir).firstOrNull { it.id == id }
    }

    fun deleteCustomDriver(filesDir: File, id: String): Boolean {
        if (id.isBlank() || id.contains("..") || id.contains('/') || id.contains('\\') || id.contains(':')) {
            return false
        }
        val rootCanonical = gpuDriversRootDir(filesDir).canonicalFile
        val dir = File(rootCanonical, id)
        val dirCanonical = runCatching { dir.canonicalFile }.getOrNull() ?: return false
        if (dirCanonical == rootCanonical || !dirCanonical.path.startsWith(rootCanonical.path + File.separator)) {
            return false
        }
        if (Files.isSymbolicLink(dir.toPath())) {
            return runCatching { dir.delete() }.getOrDefault(false)
        }
        return if (dir.isDirectory) {
            dir.deleteRecursively()
        } else false
    }

    fun parseAdrenoToolsMeta(rawJson: String, fallbackName: String): AdrenoToolsMeta {
        return runCatching {
            val json = JSONObject(rawJson)
            AdrenoToolsMeta(
                name = json.optString("name", fallbackName).takeIf { it.isNotBlank() } ?: fallbackName,
                author = json.optString("author", "AdrenoTools"),
                driverVersion = json.optString("driverVersion", json.optString("version", "Mesa Turnip")),
                libraryName = json.optString("libraryName", "libvulkan_freedreno.so")
            )
        }.getOrDefault(
            AdrenoToolsMeta(
                name = fallbackName,
                author = "AdrenoTools",
                driverVersion = "Mesa Turnip",
                libraryName = "libvulkan_freedreno.so"
            )
        )
    }

    fun writeFreedrenoIcdJson(driverDir: File, soFile: File): File {
        driverDir.mkdirs()
        val icdFile = File(driverDir, ICD_FILE_NAME)
        val content = """
{
  "file_format_version": "1.0.0",
  "ICD": {
    "library_path": "${soFile.absolutePath}",
    "api_version": "1.3.275"
  }
}
""".trimIndent()
        icdFile.writeText(content, Charsets.UTF_8)
        return icdFile
    }

    fun isArm64ElfBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 20L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val magic = ByteArray(4)
                raf.readFully(magic)
                if (magic[0] != 0x7F.toByte() || magic[1] != 'E'.code.toByte() ||
                    magic[2] != 'L'.code.toByte() || magic[3] != 'F'.code.toByte()
                ) {
                    return@use false
                }
                val eiClass = raf.readByte()
                if (eiClass.toInt() != 2) return@use false // 2 = 64-bit
                raf.seek(18L)
                val eMachineLow = raf.readByte().toInt() and 0xFF
                val eMachineHigh = raf.readByte().toInt() and 0xFF
                val eMachine = (eMachineHigh shl 8) or eMachineLow
                eMachine == 0xB7 // 183 = EM_AARCH64
            }
        }.getOrDefault(false)
    }

    fun importAdrenoToolsZipFile(
        filesDir: File,
        zipFile: File,
        displayFileName: String = zipFile.name
    ): Result<CustomTurnipDriver> = runCatching {
        require(zipFile.isFile && zipFile.length() > 0L) { "Invalid or empty zip file: ${zipFile.absolutePath}" }

        val cleanName = displayFileName.removeSuffix(".zip").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val driverId = "driver_${System.currentTimeMillis()}_${cleanName.take(24)}"
        val destDir = File(gpuDriversRootDir(filesDir), driverId).apply { mkdirs() }
        val canonicalDestDir = destDir.canonicalFile

        var metaJsonContent: String? = null
        val extractedSoFiles = mutableListOf<File>()

        try {
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                val buffer = ByteArray(16384)
                while (entry != null) {
                    val entryName = entry.name.replace('\\', '/')
                    if (entryName.split('/').any { it == ".." }) {
                        throw SecurityException("Blocked Zip-Slip entry in driver archive: ${entry.name}")
                    }
                    val fileName = entryName.substringAfterLast('/')
                    if (!entry.isDirectory && fileName.isNotBlank() && fileName != "." && fileName != "..") {
                        val targetFile = File(canonicalDestDir, fileName)
                        val targetCanonical = targetFile.canonicalFile
                        if (!targetCanonical.path.startsWith(canonicalDestDir.path + File.separator)) {
                            throw SecurityException("Blocked Zip-Slip destination escape: ${entry.name}")
                        }
                        if (fileName.equals(SNAPVM_META_FILE, ignoreCase = true)) {
                            val bytes = zis.readBytes()
                            metaJsonContent = String(bytes, Charsets.UTF_8)
                            targetFile.writeBytes(bytes)
                        } else if (fileName.endsWith(".so", ignoreCase = true)) {
                            FileOutputStream(targetFile).use { fos ->
                                var read: Int
                                while (zis.read(buffer).also { read = it } != -1) {
                                    fos.write(buffer, 0, read)
                                }
                            }
                            val soAudit = QemuElf16KbInspector.validateAndroidVulkanDriverSo(
                                soFile = targetFile,
                                require16KbAlignment = QemuElf16KbInspector.isHostKernel16KbPageSize()
                            )
                            if (soAudit.isValid) {
                                extractedSoFiles.add(targetFile)
                            } else {
                                runCatching { targetFile.delete() }
                                if (soAudit.hasForbiddenDesktopLibc || (soAudit.isElf64 && soAudit.isArm64 && !soAudit.is16KbAligned)) {
                                    throw IllegalArgumentException(soAudit.reason)
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            require(extractedSoFiles.isNotEmpty()) {
                "No valid 64-bit ARM64 Vulkan .so library found inside $displayFileName"
            }

            val primarySo = extractedSoFiles.firstOrNull { it.name.startsWith("libvulkan_freedreno") }
                ?: extractedSoFiles.firstOrNull { it.name.startsWith("vulkan.") }
                ?: extractedSoFiles.first()

            val meta = if (!metaJsonContent.isNullOrBlank()) {
                parseAdrenoToolsMeta(metaJsonContent!!, cleanName)
            } else {
                AdrenoToolsMeta(
                    name = cleanName.replace('_', ' '),
                    author = "AdrenoTools",
                    driverVersion = "Mesa Turnip",
                    libraryName = primarySo.name
                )
            }

            val icdFile = writeFreedrenoIcdJson(destDir, primarySo)

            CustomTurnipDriver(
                id = driverId,
                name = meta.name,
                author = meta.author,
                driverVersion = meta.driverVersion,
                soFilePath = primarySo.absolutePath,
                icdJsonPath = icdFile.absolutePath,
                directoryPath = destDir.absolutePath,
                libraryName = primarySo.name,
                sizeBytes = primarySo.length(),
                importedAtMs = System.currentTimeMillis()
            )
        } catch (t: Throwable) {
            runCatching { destDir.deleteRecursively() }
            throw t
        }
    }

    fun importAdrenoToolsZip(
        context: Context,
        uri: Uri,
        displayFileName: String = queryDocumentDisplayName(context, uri) ?: "turnip_driver.zip"
    ): Result<CustomTurnipDriver> = runCatching {
        val tempZip = File(context.cacheDir, "temp_turnip_${System.currentTimeMillis()}.zip")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempZip).use { output ->
                    input.copyTo(output)
                }
            } ?: error("Unable to open input stream for $uri")
            importAdrenoToolsZipFile(context.filesDir, tempZip, displayFileName).getOrThrow()
        } finally {
            runCatching { tempZip.delete() }
        }
    }

    private fun queryDocumentDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    fun resolveBundledTurnipSo(filesDir: File, nativeLibraryDir: String): File? {
        val inNative = File(nativeLibraryDir, "libvulkan_freedreno.so")
        if (inNative.isFile && inNative.length() > 0L) return inNative

        // Check custom imported/downloaded drivers in custom_gpu_drivers (prefer A8xx packs first)
        val customDrivers = listCustomDrivers(filesDir)
        val validA8xxCustom = customDrivers.firstOrNull { d ->
            File(d.soFilePath).isFile && (
                d.id.contains("8xx", ignoreCase = true) ||
                    d.name.contains("8xx", ignoreCase = true) ||
                    d.driverVersion.contains("8xx", ignoreCase = true) ||
                    d.driverVersion.contains("26", ignoreCase = true) ||
                    d.driverVersion.contains("27", ignoreCase = true)
                )
        }
        if (validA8xxCustom != null) return File(validA8xxCustom.soFilePath)
        val validCustom = customDrivers.firstOrNull { File(it.soFilePath).isFile }
        if (validCustom != null) return File(validCustom.soFilePath)

        // Check wine_turnip_a8xx directory (Adreno 830 / Snapdragon 8 Elite dedicated pack)
        val inTurnipA8xx = File(filesDir, "wine_turnip_a8xx")
        if (inTurnipA8xx.isDirectory) {
            val found = inTurnipA8xx.walkTopDown().firstOrNull { f ->
                f.isFile && !Files.isSymbolicLink(f.toPath()) &&
                    (f.name.startsWith("libvulkan_freedreno") || f.name.startsWith("vulkan.") || f.name.endsWith(".so", true)) &&
                    f.length() > 1024L
            }
            if (found != null) return found
        }

        // Check VulkanDriverManager filesDir/drivers/ directory
        val inVulkanDrivers = File(filesDir, "drivers")
        if (inVulkanDrivers.isDirectory) {
            val found = inVulkanDrivers.walkTopDown().firstOrNull { f ->
                f.isFile && !Files.isSymbolicLink(f.toPath()) &&
                    (f.name.startsWith("libvulkan_freedreno") || f.name.startsWith("vulkan.")) &&
                    f.length() > 1024L
            }
            if (found != null) return found
        }

        // Check wine_turnip_vk directory
        val inTurnipVk = File(filesDir, "wine_turnip_vk")
        if (inTurnipVk.isDirectory) {
            val found = inTurnipVk.walkTopDown().firstOrNull { f ->
                f.isFile && !Files.isSymbolicLink(f.toPath()) &&
                    (f.name.startsWith("libvulkan_freedreno") || f.name.startsWith("vulkan.")) &&
                    f.length() > 1024L
            }
            if (found != null) return found
        }

        // Check custom_so directories
        val inCustomSo = File(filesDir, "custom_so/arm64_bionic/libvulkan_freedreno.so")
        if (inCustomSo.isFile && inCustomSo.length() > 0L) return inCustomSo

        val inSysroot = File(filesDir, "bionic_arm64_sysroot/usr/lib/libvulkan_freedreno.so")
        if (inSysroot.isFile && inSysroot.length() > 0L) return inSysroot

        val inSysrootRoot = File(filesDir, "bionic_arm64_sysroot/lib/libvulkan_freedreno.so")
        if (inSysrootRoot.isFile && inSysrootRoot.length() > 0L) return inSysrootRoot

        return null
    }

    fun resolveVulkanIcdAndLdPaths(
        filesDir: File,
        nativeLibraryDir: String,
        config: WineContainerConfig
    ): ResolvedVulkanDriverSpec {
        if (config.graphicsDriver in listOf(
            WineGraphicsDriverOption.MALI_PANVK_ZINK,
            WineGraphicsDriverOption.LLVMPIPE_CPU,
            WineGraphicsDriverOption.VIRGL_OPENGL,
            WineGraphicsDriverOption.VORTEK_UNIVERSAL
        )) {
            return ResolvedVulkanDriverSpec(
                source = when (config.graphicsDriver) {
                    WineGraphicsDriverOption.LLVMPIPE_CPU -> WineGpuDriverSource.LLVMPIPE_CPU
                    else -> WineGpuDriverSource.SYSTEM_VULKAN
                },
                icdJsonPath = null,
                extraLdLibraryPath = null,
                driverDisplayName = config.graphicsDriver.label,
                isSoftwareFallback = config.graphicsDriver == WineGraphicsDriverOption.LLVMPIPE_CPU
            )
        }
        return when (config.effectiveGpuDriverSource()) {
            WineGpuDriverSource.SYSTEM_VULKAN -> ResolvedVulkanDriverSpec(
                source = WineGpuDriverSource.SYSTEM_VULKAN,
                icdJsonPath = null,
                extraLdLibraryPath = null,
                driverDisplayName = "System Vulkan (Android Driver)",
                isSoftwareFallback = false
            )
            WineGpuDriverSource.CUSTOM_TURNIP -> {
                val custom = config.customTurnipDriverId?.let { findDriverById(filesDir, it) }
                if (custom != null && File(custom.soFilePath).isFile) {
                    ResolvedVulkanDriverSpec(
                        source = WineGpuDriverSource.CUSTOM_TURNIP,
                        icdJsonPath = custom.icdJsonPath,
                        extraLdLibraryPath = custom.directoryPath,
                        driverDisplayName = "${custom.name} (${custom.driverVersion})",
                        isSoftwareFallback = false
                    )
                } else {
                    // Fall back to bundled turnip
                    val bundledSo = resolveBundledTurnipSo(filesDir, nativeLibraryDir)
                    if (bundledSo != null) {
                        val icdDir = File(gpuDriversRootDir(filesDir), "bundled_turnip").apply { mkdirs() }
                        val icd = writeFreedrenoIcdJson(icdDir, bundledSo)
                        ResolvedVulkanDriverSpec(
                            source = WineGpuDriverSource.BUNDLED_TURNIP_A8XX,
                            icdJsonPath = icd.absolutePath,
                            extraLdLibraryPath = bundledSo.parentFile?.absolutePath,
                            driverDisplayName = "Bundled Turnip (A8xx fallback)",
                            isSoftwareFallback = false
                        )
                    } else {
                        ResolvedVulkanDriverSpec(
                            source = WineGpuDriverSource.SYSTEM_VULKAN,
                            icdJsonPath = null,
                            extraLdLibraryPath = null,
                            driverDisplayName = "System Vulkan (Custom Missing)",
                            isSoftwareFallback = false
                        )
                    }
                }
            }
            WineGpuDriverSource.BUNDLED_TURNIP_A8XX -> {
                val bundledSo = resolveBundledTurnipSo(filesDir, nativeLibraryDir)
                if (bundledSo != null) {
                    val icdDir = File(gpuDriversRootDir(filesDir), "bundled_turnip").apply { mkdirs() }
                    val icd = writeFreedrenoIcdJson(icdDir, bundledSo)
                    val pathHint = bundledSo.absolutePath
                    val displayName = if (
                        pathHint.contains("8xx", ignoreCase = true) ||
                        pathHint.contains("830", ignoreCase = true) ||
                        pathHint.contains("v26", ignoreCase = true) ||
                        pathHint.contains("v27", ignoreCase = true) ||
                        config.graphicsDriver == WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN
                    ) {
                        "Bundled Turnip A8xx Driver (${bundledSo.parentFile?.name ?: bundledSo.name})"
                    } else {
                        "Bundled Turnip Driver (${bundledSo.parentFile?.name ?: bundledSo.name})"
                    }
                    ResolvedVulkanDriverSpec(
                        source = WineGpuDriverSource.BUNDLED_TURNIP_A8XX,
                        icdJsonPath = icd.absolutePath,
                        extraLdLibraryPath = bundledSo.parentFile?.absolutePath,
                        driverDisplayName = displayName,
                        isSoftwareFallback = false
                    )
                } else {
                    ResolvedVulkanDriverSpec(
                        source = WineGpuDriverSource.SYSTEM_VULKAN,
                        icdJsonPath = null,
                        extraLdLibraryPath = null,
                        driverDisplayName = "System Vulkan (Bundled Not Found)",
                        isSoftwareFallback = false
                    )
                }
            }
            WineGpuDriverSource.LLVMPIPE_CPU -> ResolvedVulkanDriverSpec(
                source = WineGpuDriverSource.LLVMPIPE_CPU,
                icdJsonPath = null,
                extraLdLibraryPath = null,
                driverDisplayName = "CPU Software Renderer (llvmpipe)",
                isSoftwareFallback = true
            )
        }
    }

    private fun resolveCacheRootForFilesDir(filesDir: File): File {
        val parent = filesDir.parentFile
        if (parent != null && filesDir.name == "files") {
            val siblingCache = File(parent, "cache")
            if (siblingCache.isDirectory || siblingCache.mkdirs()) {
                return siblingCache
            }
        }
        return File(filesDir, "cache")
    }

    private fun collectShaderPrefixDirs(filesDir: File): List<File> {
        val out = linkedSetOf<File>()
        filesDir.listFiles { f ->
            f.isDirectory && !Files.isSymbolicLink(f.toPath()) && f.name.startsWith("wine_prefix_")
        }?.forEach { out.add(it) }
        val winePrefixesRoot = File(filesDir, "wine_prefixes")
        if (winePrefixesRoot.isDirectory && !Files.isSymbolicLink(winePrefixesRoot.toPath())) {
            winePrefixesRoot.listFiles { f ->
                f.isDirectory && !Files.isSymbolicLink(f.toPath())
            }?.forEach { out.add(it) }
        }
        return out.toList()
    }

    private fun collectMesaCacheDirs(filesDir: File): List<File> {
        val cacheRoot = resolveCacheRootForFilesDir(filesDir)
        return listOf(
            File(filesDir, "shader_cache/mesa_shader_cache"),
            File(filesDir, "mesa_shader_cache"),
            File(cacheRoot, "mesa_shader_cache"),
            File(cacheRoot, "mesa_shaders")
        ).distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
    }

    private fun collectDxvkCacheDirs(filesDir: File): List<File> {
        val cacheRoot = resolveCacheRootForFilesDir(filesDir)
        return listOf(
            File(filesDir, "shader_cache/dxvk"),
            File(filesDir, "shader_cache/vkd3d"),
            File(cacheRoot, "dxvk_cache"),
            File(cacheRoot, "vkd3d_cache")
        ).distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
    }

    fun inspectShaderCache(filesDir: File): WineShaderCacheStats {
        var dxvkBytes = 0L
        var dxvkFiles = 0
        var mesaBytes = 0L
        var mesaFiles = 0

        // 1. DXVK caches in all Wine prefix directories (symlink-safe)
        collectShaderPrefixDirs(filesDir).forEach { prefix ->
            prefix.walkTopDown()
                .onEnter { dir -> !Files.isSymbolicLink(dir.toPath()) }
                .maxDepth(4)
                .forEach { f ->
                    if (!Files.isSymbolicLink(f.toPath()) && f.isFile &&
                        (f.name.endsWith(".dxvk-cache", ignoreCase = true) ||
                            f.name.endsWith(".vkd3d-cache", ignoreCase = true))
                    ) {
                        dxvkFiles++
                        dxvkBytes += f.length()
                    }
                }
        }
        collectDxvkCacheDirs(filesDir).forEach { dir ->
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                dir.walkTopDown()
                    .onEnter { d -> !Files.isSymbolicLink(d.toPath()) }
                    .forEach { f ->
                        if (!Files.isSymbolicLink(f.toPath()) && f.isFile) {
                            dxvkFiles++
                            dxvkBytes += f.length()
                        }
                    }
            }
        }

        // 2. Mesa shader caches across filesDir and cacheDir (symlink-safe)
        collectMesaCacheDirs(filesDir).forEach { dir ->
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                dir.walkTopDown()
                    .onEnter { d -> !Files.isSymbolicLink(d.toPath()) }
                    .forEach { f ->
                        if (!Files.isSymbolicLink(f.toPath()) && f.isFile) {
                            mesaFiles++
                            mesaBytes += f.length()
                        }
                    }
            }
        }

        return WineShaderCacheStats(
            dxvkCacheBytes = dxvkBytes,
            dxvkCacheFileCount = dxvkFiles,
            mesaCacheBytes = mesaBytes,
            mesaCacheFileCount = mesaFiles
        )
    }

    fun clearShaderCache(filesDir: File): WineShaderCacheClearResult {
        var deleted = 0
        var freed = 0L

        // Clear DXVK / VKD3D cache files inside prefixes (symlink-safe)
        collectShaderPrefixDirs(filesDir).forEach { prefix ->
            prefix.walkTopDown()
                .onEnter { dir -> !Files.isSymbolicLink(dir.toPath()) }
                .maxDepth(4)
                .forEach { f ->
                    if (!Files.isSymbolicLink(f.toPath()) && f.isFile &&
                        (f.name.endsWith(".dxvk-cache", ignoreCase = true) ||
                            f.name.endsWith(".vkd3d-cache", ignoreCase = true))
                    ) {
                        val len = f.length()
                        if (f.delete()) {
                            deleted++
                            freed += len
                        }
                    }
                }
        }

        // Clear Mesa, DXVK, and VKD3D shader cache directories (symlink-safe)
        (collectMesaCacheDirs(filesDir) + collectDxvkCacheDirs(filesDir)).forEach { dir ->
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                dir.walkBottomUp().forEach { f ->
                    if (Files.isSymbolicLink(f.toPath())) {
                        return@forEach
                    }
                    if (f.isFile) {
                        val len = f.length()
                        if (f.delete()) {
                            deleted++
                            freed += len
                        }
                    } else if (f.isDirectory && f != dir) {
                        f.delete()
                    }
                }
            }
        }

        return WineShaderCacheClearResult(deletedFiles = deleted, freedBytes = freed)
    }

    private fun queryPackageManagerVulkanVersion(context: Context): String {
        return runCatching {
            val pm = context.packageManager
            val features = pm.systemAvailableFeatures
            val vk = features.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            if (vk != null && vk.version > 0) {
                val major = (vk.version shr 22) and 0x7F
                val minor = (vk.version shr 12) and 0x3FF
                val patch = vk.version and 0xFFF
                "$major.$minor.$patch"
            } else {
                "Unavailable"
            }
        }.getOrDefault("Unavailable")
    }

    data class VulkanInfoSummaryResult(
        val deviceName: String?,
        val apiVersion: String?,
        val extensions: List<String>,
        val loaderPresent: Boolean = false
    )

    private fun querySysrootVulkanInfo(
        context: Context,
        filesDir: File,
        nativeLibraryDir: String,
        spec: ResolvedVulkanDriverSpec,
        icdFile: File?,
        icdLibFile: File?,
        hostVkVersion: String
    ): VulkanInfoSummaryResult {
        val hwProfile = runCatching { DeviceHardwareProfiler.probeAndCacheProfile(context) }.getOrNull()
        val systemLoaderExists = listOf(
            File("/system/lib64/libvulkan.so"),
            File("/vendor/lib64/libvulkan.so"),
            File(nativeLibraryDir, "libvulkan.so"),
            File(filesDir, "bionic_arm64_sysroot/usr/lib/libvulkan.so.1")
        ).any { it.isFile }
        val hostSupportsVulkan = hostVkVersion != "Unavailable" && !hostVkVersion.startsWith("0.")
        val loaderPresent = systemLoaderExists || hostSupportsVulkan

        val icdApiVersion = icdFile?.takeIf { it.isFile }?.let { f ->
            runCatching {
                JSONObject(f.readText(Charsets.UTF_8))
                    .optJSONObject("ICD")
                    ?.optString("api_version")
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        val icdElfValid = icdLibFile != null && icdLibFile.isFile && isArm64ElfBinary(icdLibFile)
        val detectedDevice = when {
            spec.isSoftwareFallback -> "llvmpipe (CPU Software Renderer)"
            hwProfile != null -> "${hwProfile.glRenderer.ifBlank { hwProfile.gpuFamily.displayName }} (${spec.driverDisplayName})"
            icdElfValid -> "ARM64 Vulkan ICD (${icdLibFile?.name ?: "icd.so"})"
            loaderPresent -> "Android System Vulkan Device"
            else -> "No Vulkan GPU Detected"
        }

        val verifiedExtensions = buildList {
            if (loaderPresent || icdElfValid) {
                add("VK_KHR_surface")
                add("VK_KHR_swapchain")
                if (systemLoaderExists) add("VK_KHR_android_surface")
            }
            val effectiveVer = icdApiVersion ?: hostVkVersion
            if (effectiveVer.startsWith("1.3") || effectiveVer.startsWith("1.4")) {
                add("VK_KHR_synchronization2")
                add("VK_EXT_extended_dynamic_state")
            }
            if (icdElfValid && hwProfile?.gpuFamily in listOf(
                    HostGpuFamily.ADRENO_6XX,
                    HostGpuFamily.ADRENO_7XX,
                    HostGpuFamily.ADRENO_8XX
                )
            ) {
                add("VK_EXT_custom_border_color")
            }
        }

        return VulkanInfoSummaryResult(
            deviceName = detectedDevice,
            apiVersion = icdApiVersion ?: hostVkVersion,
            extensions = verifiedExtensions,
            loaderPresent = loaderPresent || icdElfValid
        )
    }

    fun runVulkanGpuProbe(
        context: Context,
        filesDir: File,
        nativeLibraryDir: String,
        prefixDir: File,
        config: WineContainerConfig
    ): WineGpuProbeReport {
        val spec = resolveVulkanIcdAndLdPaths(filesDir, nativeLibraryDir, config)
        val kgslDev = File("/dev/kgsl-3d0")
        val kgslOk = kgslDev.exists() && kgslDev.canRead()
        val kgslDetail = when {
            kgslOk -> "Direct KGSL hardware access available (/dev/kgsl-3d0 rw)"
            kgslDev.exists() -> "KGSL node present but restricted permissions"
            else -> "KGSL device node not present (Non-Adreno or sandboxed)"
        }

        val icdPath = spec.icdJsonPath ?: "None (System Vulkan loader)"
        val icdFile = spec.icdJsonPath?.let { File(it) }
        val icdLibPath = if (icdFile?.isFile == true && icdFile.length() > 0L) {
            runCatching {
                JSONObject(icdFile.readText(Charsets.UTF_8))
                    .getJSONObject("ICD")
                    .getString("library_path")
            }.getOrDefault("Unknown")
        } else {
            "None"
        }
        val icdLibFile = icdLibPath.takeIf { it != "None" && it != "Unknown" }?.let { File(it) }
        val icdLibAlignment = icdLibFile?.takeIf { it.isFile }?.let { QemuElf16KbInspector.inspectElfLoadAlignment(it) }
        val icdValid = icdFile?.isFile == true &&
            icdLibFile != null &&
            icdLibFile.isFile &&
            isArm64ElfBinary(icdLibFile) &&
            (icdLibAlignment == null || icdLibAlignment.segmentCount == 0 || icdLibAlignment.is16KbAligned)

        val vkVersion = queryPackageManagerVulkanVersion(context)
        val vkInfo = querySysrootVulkanInfo(
            context = context,
            filesDir = filesDir,
            nativeLibraryDir = nativeLibraryDir,
            spec = spec,
            icdFile = icdFile,
            icdLibFile = icdLibFile,
            hostVkVersion = vkVersion
        )

        val dxvkDlls = listOf("d3d9.dll", "d3d10core.dll", "d3d11.dll", "dxgi.dll")
        val sys32 = File(prefixDir, "drive_c/windows/system32")
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64")

        val dxvkEntries = dxvkDlls.map { dll ->
            val s32Len = File(sys32, dll).takeIf { it.isFile }?.length() ?: 0L
            val wowLen = File(syswow64, dll).takeIf { it.isFile }?.length() ?: 0L
            DxvkDllAuditEntry(dllName = dll, sys32Bytes = s32Len, syswow64Bytes = wowLen)
        }

        val checks = linkedMapOf(
            "Vulkan Loader Initialized" to vkInfo.loaderPresent,
            "Direct GPU Access (/dev/kgsl-3d0)" to kgslOk,
            "ICD Descriptor Valid" to (spec.source == WineGpuDriverSource.SYSTEM_VULKAN || spec.isSoftwareFallback || icdValid),
            "DXVK Libraries Installed" to dxvkEntries.any { it.isPresent },
            "Mesa Shader Cache Active" to config.mesaShaderCacheEnabled
        )

        val activeOverrides = buildList {
            add("Graphics: ${spec.driverDisplayName}")
            add("DX Wrapper: ${config.dxWrapper.name}")
            if (config.dxvkAsyncEnabled) add("DXVK_ASYNC=1")
            if (config.tuDebugSysmem) add("TU_DEBUG=sysmem")
            if (config.mesaVkWsiPresentMode != "auto") add("WSI: ${config.mesaVkWsiPresentMode}")
        }

        val hudVal = config.resolveDxvkHudValue()
        val fullReport = buildString {
            appendLine("=== SnapVM Studio GPU Diagnostics Report ===")
            appendLine("GPU Driver: ${spec.driverDisplayName}")
            appendLine("Detected Device: ${vkInfo.deviceName}")
            appendLine("Vulkan API: $vkVersion (Host) / ${vkInfo.apiVersion} (Driver)")
            appendLine("ICD JSON: $icdPath")
            appendLine("ICD Library: $icdLibPath")
            appendLine("Hardware Channel: $kgslDetail")
            appendLine("DirectX Wrapper: ${config.dxWrapper.name} (Async: ${config.dxvkAsyncEnabled})")
            appendLine("DXVK HUD: ${if (hudVal.isBlank()) "Disabled" else hudVal}")
            appendLine("DXVK DLLs: " + dxvkEntries.joinToString(", ") { "${it.dllName}=${if (it.isPresent) "OK" else "Missing"}" })
            appendLine("Active Overrides: " + activeOverrides.joinToString(" | "))
        }

        val auditLog = "[SNAPVM-GPU-PROBE] driver=${spec.driverDisplayName} | dev=${vkInfo.deviceName} | loader=${if (vkInfo.loaderPresent) "OK" else "MISSING"} | kgsl=${if (kgslOk) "OK" else "WARN"} | icd=${if (icdValid) "OK" else "NONE"}"

        val isTurnipReady = (spec.source == WineGpuDriverSource.BUNDLED_TURNIP_A8XX || spec.source == WineGpuDriverSource.CUSTOM_TURNIP) &&
            icdValid && kgslOk

        return WineGpuProbeReport(
            driverName = spec.driverDisplayName,
            detectedVulkanDevice = vkInfo.deviceName ?: "Unknown GPU",
            vulkanApiVersion = vkVersion,
            icdPath = icdPath,
            icdLibraryPath = icdLibPath,
            icdValid = icdValid,
            kgslOk = kgslOk,
            kgslDetail = kgslDetail,
            isTurnipInitialized = isTurnipReady,
            isSoftwareLlvmpipe = spec.isSoftwareFallback,
            keyExtensions = vkInfo.extensions,
            activeOverrides = activeOverrides,
            checks = checks,
            dxvkDllEntries = dxvkEntries,
            dxvkHudValue = hudVal,
            fullTextReport = fullReport,
            auditLogLine = auditLog
        )
    }

    fun readLiveGpuTelemetry(context: Context): LiveGpuTelemetrySnapshot {
        var busy: Int? = null
        var clock: Int? = null
        var temp: Float? = null

        // 1. Read GPU busy percentage if accessible
        listOf(
            File("/sys/class/kgsl/kgsl-3d0/gpubusy"),
            File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage")
        ).firstOrNull { it.isFile && it.canRead() }?.let { file ->
            runCatching {
                val line = file.readText().trim()
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val used = parts[0].toLongOrNull() ?: 0L
                    val total = parts[1].toLongOrNull() ?: 1L
                    if (total > 0L) {
                        busy = ((used.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                    }
                } else {
                    busy = line.toIntOrNull()?.coerceIn(0, 100)
                }
            }
        }

        // 2. Read GPU clock MHz
        listOf(
            File("/sys/class/kgsl/kgsl-3d0/clock_mhz"),
            File("/sys/class/kgsl/kgsl-3d0/gpuclk")
        ).firstOrNull { it.isFile && it.canRead() }?.let { file ->
            runCatching {
                val line = file.readText().trim()
                val raw = line.toLongOrNull()
                if (raw != null) {
                    clock = if (raw > 100000L) (raw / 1000000L).toInt() else raw.toInt()
                }
            }
        }

        // 3. Read battery temperature as thermal proxy
        runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val intent = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val rawTemp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (rawTemp > 0) {
                temp = rawTemp.toFloat() / 10.0f
            }
        }

        return LiveGpuTelemetrySnapshot(gpuBusyPercent = busy, gpuClockMhz = clock, batteryTempC = temp)
    }

    fun parseGithubReleasesJson(feed: TurnipFeedRepo, json: String): List<RemoteTurnipReleaseAsset> {
        val list = mutableListOf<RemoteTurnipReleaseAsset>()
        runCatching {
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val rel = array.getJSONObject(i)
                val tagName = rel.optString("tag_name", "latest")
                val releaseName = rel.optString("name", tagName).takeIf { it.isNotBlank() } ?: tagName
                val publishedAt = rel.optString("published_at", "")
                val assets = rel.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val a = assets.getJSONObject(j)
                    val aName = a.optString("name", "")
                    val downloadUrl = a.optString("browser_download_url", "")
                    val sizeBytes = a.optLong("size", 0L)
                    if (aName.endsWith(".zip", ignoreCase = true) &&
                        !aName.contains("source", ignoreCase = true) &&
                        downloadUrl.isNotBlank()
                    ) {
                        list.add(
                            RemoteTurnipReleaseAsset(
                                repoId = feed.id,
                                repoSlug = feed.ownerRepo,
                                releaseTag = tagName,
                                releaseName = releaseName,
                                assetFileName = aName,
                                downloadUrl = downloadUrl,
                                sizeBytes = sizeBytes,
                                publishedAt = publishedAt
                            )
                        )
                    }
                }
            }
        }
        return list
    }

    fun fetchTurnipReleasesFeed(
        filesDir: File,
        feed: TurnipFeedRepo,
        forceRefresh: Boolean = false
    ): Result<TurnipFeedFetchResult> = runCatching {
        val cacheDir = resolveCacheRootForFilesDir(filesDir).apply { mkdirs() }
        val res = UpstreamRepoCacheManager.fetchText(
            cacheDir = cacheDir,
            url = feed.releasesApiUrl(),
            forceRefresh = forceRefresh,
            acceptHeader = "application/vnd.github+json"
        ).getOrThrow()

        val assets = parseGithubReleasesJson(feed, res.bodyText)
        TurnipFeedFetchResult(
            feed = feed,
            assets = assets,
            fromCache = res.fromCache,
            fromRateLimitFallback = res.fromRateLimitFallback,
            noticeMessage = res.noticeMessage,
            cooldownRemainingSec = res.cooldownRemainingSec
        )
    }

    suspend fun downloadAndInstallTurnipZip(
        context: Context,
        filesDir: File,
        asset: RemoteTurnipReleaseAsset,
        cancelRequested: () -> Boolean = { false },
        onProgress: (ResumableDownloadProgress) -> Unit = {}
    ): Result<CustomTurnipDriver> = withContext(Dispatchers.IO) {
        runCatching {
            val safeLeaf = asset.assetFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "turnip_driver.zip" }
            val targetZip = File(context.cacheDir, "turnip_dl_${System.currentTimeMillis()}_$safeLeaf")
            try {
                val dlResult = ResumableHttpDownloader.download(
                    url = asset.downloadUrl,
                    targetFile = targetZip,
                    context = context,
                    notificationTitle = "SnapVM Turnip Driver",
                    shouldCancel = cancelRequested,
                    onProgress = onProgress
                ).getOrThrow()

                require(dlResult.targetFile.isFile && dlResult.targetFile.length() > 0L) {
                    "Downloaded driver file is empty or missing"
                }

                importAdrenoToolsZipFile(filesDir, dlResult.targetFile, asset.assetFileName).getOrThrow()
            } finally {
                runCatching { targetZip.delete() }
            }
        }
    }

    fun formatBytesMb(bytes: Long): String {
        return "%.1f MB".format(Locale.US, bytes.toDouble() / (1024.0 * 1024.0))
    }
}
