package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.opengl.EGL14
import android.opengl.GLES20
import android.os.Build
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

enum class AdrenoGpuFamily(val label: String, val supportsTurnip: Boolean) {
    ADRENO_8XX("Adreno 8xx (Snapdragon 8 Elite)", true),
    ADRENO_7XX("Adreno 7xx (Snapdragon 8 Gen 1–3 / 7+)", true),
    ADRENO_6XX("Adreno 6xx (Snapdragon 600–800)", true),
    NON_ADRENO("Non-Adreno GPU (System Default Vulkan)", false)
}

data class HostGpuProbeResult(
    val rendererString: String,
    val family: AdrenoGpuFamily,
    val modelNumber: Int?,
    val probedViaEgl: Boolean
)

enum class AdrenoDriverBackendMode(val id: String, val label: String) {
    TURNIP_GEN8("TURNIP_GEN8", "Turnip Gen 8 (Open-Source Mesa Freedreno)"),
    SYSTEM_ADRENO_830_WRAPPER("SYSTEM_ADRENO_830_WRAPPER", "System Adreno 830 Vulkan Wrapper (Qualcomm Fallback)")
}

data class InstalledTurnipDriver(
    val id: String,
    val displayName: String,
    val version: String,
    val sourceRepo: String,
    val directoryPath: String,
    val soFilePath: String,
    val icdJsonPath: String,
    val sizeBytes: Long,
    val supportsA8xx: Boolean,
    val installedAtMs: Long,
    val isWaylandKgslPackage: Boolean = displayName.contains("wayland", ignoreCase = true) ||
        displayName.contains("kgsl", ignoreCase = true),
    val isPostOct2026WinNativeMr44838: Boolean = displayName.contains("winnative", ignoreCase = true) ||
        displayName.contains("44838", ignoreCase = true) ||
        version.contains("26.", ignoreCase = true) ||
        supportsA8xx
)

data class TurnipReleaseCandidate(
    val repoSlug: String,
    val releaseTag: String,
    val releaseName: String,
    val assetName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val isA8xxBuild: Boolean
)

data class TurnipAutoInstallResult(
    val success: Boolean,
    val driver: InstalledTurnipDriver? = null,
    val candidate: TurnipReleaseCandidate? = null,
    val message: String
)

/**
 * Probes host GPU family (`GL_RENDERER` via EGL14), auto-fetches and installs the matching
 * Mesa Turnip / AdrenoTools Vulkan driver from public GitHub Releases (no API key required),
 * imports local `.so` / `.adpkg` / `.zip` drivers into `filesDir/drivers/`, and constructs the
 * exact `VK_ICD_FILENAMES` + `LD_LIBRARY_PATH` + `MESA_LOADER_DRIVER_OVERRIDE=zink` launch environment.
 */
object VulkanDriverManager {

    private const val PREFS_NAME = "snapvm_turnip_drivers_prefs"
    private const val KEY_ACTIVE_DRIVER_ID = "active_turnip_driver_id"
    private const val KEY_TU_DEBUG_SYSMEM = "tu_debug_sysmem"
    private const val KEY_WRAPPER_BLIT = "wrapper_blit_enabled"
    private const val KEY_TU_DEBUG_NOLRZ = "tu_debug_nolrz"
    private const val KEY_DISABLE_SW_BCN = "disable_software_bcn"
    private const val KEY_VKD3D_NON_BLOCKING_FENCE = "vkd3d_non_blocking_fence_polling"
    private const val KEY_DRIVER_BACKEND_MODE = "adreno_driver_backend_mode"
    private const val KEY_AUTO_INSTALL_ATTEMPTED = "turnip_auto_install_attempted_v2"

    private val GITHUB_RELEASE_REPOS = listOf(
        "StevenMXZ/Adreno-Tools-Drivers",
        "whitebelyash/AdrenoToolsDrivers",
        "K11MCH1/AdrenoToolsDrivers"
    )

    private val httpClient = SnapNetworkDnsResolver.newClientBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val eglProbeLock = Any()
    @Volatile
    private var eglProbeAttempted: Boolean = false
    @Volatile
    private var cachedEglRenderer: String? = null

    fun probeHostGpu(allowEglProbe: Boolean = true): HostGpuProbeResult {
        val kgslModel = readKgslGpuModel()
        val boardPlatform = runCatching { VulkanCapabilityProber.readSystemProperty("ro.board.platform") }.getOrNull()
        val propSoc = runCatching { VulkanCapabilityProber.readSystemProperty("ro.soc.model") }.getOrNull()
        val vulkanHardware = runCatching { VulkanCapabilityProber.readSystemProperty("ro.hardware.vulkan") }.getOrNull()
        // Prefer kernel/system GPU identification first so we avoid touching EGL_DEFAULT_DISPLAY
        // unless caller explicitly requests EGL and sysfs/KGSL did not provide a model string.
        val eglRenderer = if (allowEglProbe && kgslModel.isNullOrBlank()) {
            queryEglGlRendererString()
        } else {
            null
        }
        val allSignals = listOfNotNull(
            eglRenderer?.takeIf { it.isNotBlank() },
            kgslModel?.takeIf { it.isNotBlank() },
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.takeIf { it.isNotBlank() && !it.equals(Build.UNKNOWN, ignoreCase = true) } else null,
            propSoc,
            boardPlatform,
            vulkanHardware,
            Build.BOARD.takeIf { it.isNotBlank() && !it.equals(Build.UNKNOWN, ignoreCase = true) },
            Build.HARDWARE.takeIf { it.isNotBlank() && !it.equals(Build.UNKNOWN, ignoreCase = true) }
        ).distinct()
        val combinedSignals = allSignals.joinToString(" ").ifBlank { "Android GLES/Vulkan GPU" }
        val displayRenderer = eglRenderer?.takeIf { it.isNotBlank() }
            ?: kgslModel?.takeIf { it.isNotBlank() }
            ?: allSignals.firstOrNull()
            ?: "Android GLES/Vulkan GPU"

        val (family, modelNum) = classifyGpuRenderer(combinedSignals)
        return HostGpuProbeResult(
            rendererString = displayRenderer,
            family = family,
            modelNumber = modelNum,
            probedViaEgl = !eglRenderer.isNullOrBlank()
        )
    }

    fun classifyGpuRenderer(renderer: String): Pair<AdrenoGpuFamily, Int?> {
        val low = renderer.lowercase()
        val adrenoRegex = Regex("""adreno\s*(?:\(tm\))?\s*(\d{3})""")
        val explicitMatch = adrenoRegex.find(low)
        val modelNum = explicitMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (modelNum != null) {
            return when {
                modelNum in 800..899 -> AdrenoGpuFamily.ADRENO_8XX to modelNum
                modelNum in 700..799 -> AdrenoGpuFamily.ADRENO_7XX to modelNum
                modelNum in 600..699 -> AdrenoGpuFamily.ADRENO_6XX to modelNum
                else -> AdrenoGpuFamily.NON_ADRENO to modelNum
            }
        }
        val adreno8xxPlatformRegex = Regex("""\b(sm8750|qcs8750|sun|pakala|830|825|829|840|810|8xx)\b""")
        return when {
            low.contains("8 elite") ||
                adreno8xxPlatformRegex.containsMatchIn(low) -> AdrenoGpuFamily.ADRENO_8XX to 830
            low.contains("sm8650") || low.contains("sm8550") || low.contains("sm8450") ||
                low.contains("kalama") || low.contains("pineapple") ->
                AdrenoGpuFamily.ADRENO_7XX to 750
            low.contains("mali") || low.contains("immortalis") || low.contains("xclipse") ||
                low.contains("powervr") || low.contains("tegra") ->
                AdrenoGpuFamily.NON_ADRENO to null
            low.contains("adreno") -> AdrenoGpuFamily.ADRENO_7XX to null
            else -> AdrenoGpuFamily.NON_ADRENO to null
        }
    }

    fun getDriversRootDir(context: Context): File =
        File(context.filesDir, "drivers").apply { mkdirs() }

    fun listInstalledDrivers(context: Context): List<InstalledTurnipDriver> {
        val root = getDriversRootDir(context)
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val metaFile = File(dir, "driver_meta.json")
            val icdFile = File(dir, "freedreno_icd.aarch64.json")
            val soFile = dir.listFiles { f -> f.isFile && f.name.endsWith(".so") }
                ?.maxByOrNull { if (it.name.contains("vulkan", ignoreCase = true)) Long.MAX_VALUE else it.length() }
                ?: return@mapNotNull null

            val ensuredIcd = if (icdFile.exists()) icdFile else writeIcdJson(dir, soFile.absolutePath)
            if (metaFile.exists()) {
                try {
                    val j = JSONObject(metaFile.readText())
                    return@mapNotNull InstalledTurnipDriver(
                        id = j.optString("id", dir.name),
                        displayName = j.optString("displayName", dir.name),
                        version = j.optString("version", "custom"),
                        sourceRepo = j.optString("sourceRepo", "Local Import"),
                        directoryPath = dir.absolutePath,
                        soFilePath = soFile.absolutePath,
                        icdJsonPath = ensuredIcd.absolutePath,
                        sizeBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                        supportsA8xx = j.optBoolean("supportsA8xx", dir.name.contains("8xx", true)),
                        installedAtMs = j.optLong("installedAtMs", dir.lastModified())
                    )
                } catch (_: Exception) {
                }
            }
            InstalledTurnipDriver(
                id = dir.name,
                displayName = dir.name,
                version = "imported",
                sourceRepo = "Local Import",
                directoryPath = dir.absolutePath,
                soFilePath = soFile.absolutePath,
                icdJsonPath = ensuredIcd.absolutePath,
                sizeBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                supportsA8xx = dir.name.contains("8xx", ignoreCase = true),
                installedAtMs = dir.lastModified()
            )
        }.sortedByDescending { it.installedAtMs }
    }

    fun getActiveDriverId(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_DRIVER_ID, null)
            ?.takeIf { it.isNotBlank() }

    fun setActiveDriverId(context: Context, driverId: String?) {
        val prevId = getActiveDriverId(context)
        val normalizedNext = driverId?.takeIf { it.isNotBlank() }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .apply {
                if (normalizedNext == null) remove(KEY_ACTIVE_DRIVER_ID)
                else putString(KEY_ACTIVE_DRIVER_ID, normalizedNext)
            }
            .apply()
        if (prevId != normalizedNext) {
            runCatching { clearShaderCache(context) }
        }
    }

    fun getActiveDriver(context: Context): InstalledTurnipDriver? {
        val drivers = listInstalledDrivers(context)
        val activeId = getActiveDriverId(context) ?: return drivers.firstOrNull()
        return drivers.firstOrNull { it.id == activeId } ?: drivers.firstOrNull()
    }

    /**
     * Pass 4 #1: Auto-detects Adreno 830 / Snapdragon 8 Elite and defaults `TU_DEBUG=sysmem` to true
     * to prevent GMEM write page faults and GPU hangs.
     */
    fun isTuDebugSysmemEnabled(context: Context, allowEglProbe: Boolean = true): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_TU_DEBUG_SYSMEM)) {
            return prefs.getBoolean(KEY_TU_DEBUG_SYSMEM, true)
        }
        val defaultOn = probeHostGpu(allowEglProbe = allowEglProbe).family == AdrenoGpuFamily.ADRENO_8XX
        return defaultOn
    }

    fun setTuDebugSysmemEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TU_DEBUG_SYSMEM, enabled)
            .apply()
    }

    fun isWrapperBlitEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_WRAPPER_BLIT, true)

    fun setWrapperBlitEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WRAPPER_BLIT, enabled)
            .apply()
    }

    fun isTuDebugNoLrzEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TU_DEBUG_NOLRZ, false)

    fun setTuDebugNoLrzEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TU_DEBUG_NOLRZ, enabled)
            .apply()
    }

    fun isDisableSoftwareBcnEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DISABLE_SW_BCN, true)

    fun setDisableSoftwareBcnEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DISABLE_SW_BCN, enabled)
            .apply()
    }

    fun isVkd3dNonBlockingFencePollingEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_VKD3D_NON_BLOCKING_FENCE, true)

    fun setVkd3dNonBlockingFencePollingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VKD3D_NON_BLOCKING_FENCE, enabled)
            .apply()
    }

    fun getDriverBackendMode(context: Context): AdrenoDriverBackendMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DRIVER_BACKEND_MODE, AdrenoDriverBackendMode.TURNIP_GEN8.id)
        return AdrenoDriverBackendMode.entries.firstOrNull { it.id == raw }
            ?: AdrenoDriverBackendMode.TURNIP_GEN8
    }

    fun setDriverBackendMode(context: Context, mode: AdrenoDriverBackendMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DRIVER_BACKEND_MODE, mode.id)
            .apply()
    }

    /**
     * Pass 1 #3 & Pass 8 #6: 1-Tap "Clear Shader Cache" button clearing Mesa/Turnip/DXVK/VKD3D
     * and UFS 4.0 4 GB shader cache directories to prevent crashes/glitches when switching drivers.
     */
    fun clearShaderCache(context: Context): Int {
        val dirs = listOf(
            File(context.cacheDir, "mesa_shader_cache"),
            File(context.cacheDir, "dxvk_cache"),
            File(context.cacheDir, "vkd3d_cache"),
            File(context.filesDir, "ufs4_shader_cache/mesa"),
            File(context.filesDir, "ufs4_shader_cache/dxvk"),
            File(context.filesDir, "ufs4_shader_cache/vkd3d")
        )
        var deletedFiles = 0
        dirs.forEach { dir ->
            if (dir.exists()) {
                deletedFiles += dir.walkTopDown().count { it.isFile }
                dir.deleteRecursively()
                dir.mkdirs()
            }
        }
        return deletedFiles
    }

    /**
     * Pass 4 #3: 1-Tap "Clear FEX DiskCache" button next to Clear Shader Cache.
     */
    fun clearFexDiskCache(context: Context): Int {
        val dir = File(context.filesDir, "fex_disk_cache")
        if (!dir.exists()) return 0
        val count = dir.walkTopDown().count { it.isFile }
        dir.deleteRecursively()
        dir.mkdirs()
        return count
    }

    /**
     * Pass 8 #1: 1-Tap "Clear Box64 DynaCache" button.
     */
    fun clearBox64DynaCache(context: Context): Int {
        val dir = File(context.filesDir, "box64_dynacache")
        if (!dir.exists()) return 0
        val count = dir.walkTopDown().count { it.isFile }
        dir.deleteRecursively()
        dir.mkdirs()
        return count
    }

    fun hasAttemptedAutoInstall(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_INSTALL_ATTEMPTED, false)

    fun markAutoInstallAttempted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_INSTALL_ATTEMPTED, true)
            .apply()
    }

    fun deleteDriver(context: Context, driverId: String): Boolean {
        val target = File(getDriversRootDir(context), driverId)
        val ok = target.deleteRecursively()
        if (getActiveDriverId(context) == driverId) {
            setActiveDriverId(context, listInstalledDrivers(context).firstOrNull()?.id)
        }
        return ok
    }

    /**
     * Fetches release metadata across mirrors and installs the best Mesa Turnip `.adpkg`/`.zip`
     * matching the device's [AdrenoGpuFamily]. Safe for first-run background execution.
     */
    fun autoInstallBestTurnipDriver(
        context: Context,
        gpuFamily: AdrenoGpuFamily = probeHostGpu().family
    ): TurnipAutoInstallResult {
        if (!gpuFamily.supportsTurnip) {
            markAutoInstallAttempted(context)
            return TurnipAutoInstallResult(
                success = false,
                message = "Turnip is Adreno-only (${gpuFamily.label}). System Default Vulkan remains active."
            )
        }

        val candidates = mutableListOf<TurnipReleaseCandidate>()
        for (repo in GITHUB_RELEASE_REPOS) {
            candidates += fetchCandidatesFromRepo(repo, preferA8xx = gpuFamily == AdrenoGpuFamily.ADRENO_8XX)
            if (candidates.isNotEmpty()) break
        }

        if (candidates.isEmpty()) {
            return TurnipAutoInstallResult(
                success = false,
                message = "Could not reach GitHub Turnip mirrors offline. You can import a .zip / .adpkg / .so manually."
            )
        }

        val sorted = if (gpuFamily == AdrenoGpuFamily.ADRENO_8XX) {
            candidates.sortedByDescending { if (it.isA8xxBuild) 2 else 1 }
        } else {
            candidates.sortedByDescending { if (!it.isA8xxBuild) 2 else 1 }
        }

        for (candidate in sorted.take(3)) {
            val installed = downloadAndInstallCandidate(context, candidate)
            if (installed != null) {
                setActiveDriverId(context, installed.id)
                markAutoInstallAttempted(context)
                return TurnipAutoInstallResult(
                    success = true,
                    driver = installed,
                    candidate = candidate,
                    message = "Installed ${installed.displayName} (${installed.version}) from ${candidate.repoSlug}"
                )
            }
        }
        return TurnipAutoInstallResult(
            success = false,
            message = "Failed to download matching Turnip driver package from GitHub Releases."
        )
    }

    fun importDriverFromUri(context: Context, uri: Uri, displayFileName: String): InstalledTurnipDriver? {
        val tempFile = File(context.cacheDir, "import_driver_${System.currentTimeMillis()}_$displayFileName")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { out -> input.copyTo(out, 65536) }
            } ?: return null

            val cleanName = displayFileName.substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "custom_turnip" }
            val driverId = "${cleanName}_${System.currentTimeMillis() / 1000L}"
            val destDir = File(getDriversRootDir(context), driverId).apply { mkdirs() }

            if (displayFileName.endsWith(".so", ignoreCase = true)) {
                val outSo = File(destDir, displayFileName)
                tempFile.copyTo(outSo, overwrite = true)
            } else {
                val extractedCount = FileInputStream(tempFile).use { fis ->
                    extractArchiveToDriverDir(fis, destDir)
                }
                if (extractedCount == 0) {
                    destDir.deleteRecursively()
                    return null
                }
            }

            val primarySo = destDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }
                ?.maxByOrNull { if (it.name.contains("vulkan", ignoreCase = true)) Long.MAX_VALUE else it.length() }
                ?: run {
                    destDir.deleteRecursively()
                    return null
                }
            primarySo.setReadable(true, false)
            primarySo.setExecutable(true, false)

            val icdFile = writeIcdJson(destDir, primarySo.absolutePath)
            val isA8xx = displayFileName.contains("8xx", ignoreCase = true) ||
                displayFileName.contains("a8", ignoreCase = true) ||
                displayFileName.contains("elite", ignoreCase = true)
            writeMetaJson(
                destDir = destDir,
                id = driverId,
                displayName = cleanName,
                version = "imported",
                sourceRepo = "Local Import",
                supportsA8xx = isA8xx
            )
            setActiveDriverId(context, driverId)
            InstalledTurnipDriver(
                id = driverId,
                displayName = cleanName,
                version = "imported",
                sourceRepo = "Local Import",
                directoryPath = destDir.absolutePath,
                soFilePath = primarySo.absolutePath,
                icdJsonPath = icdFile.absolutePath,
                sizeBytes = destDir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                supportsA8xx = isA8xx,
                installedAtMs = System.currentTimeMillis()
            )
        } catch (_: Exception) {
            null
        } finally {
            tempFile.delete()
        }
    }

    fun buildCustomDriverLaunchEnv(
        context: Context,
        nativeLibraryDir: String,
        useCustomTurnip: Boolean
    ): Map<String, String> {
        if (!useCustomTurnip) return emptyMap()
        val active = getActiveDriver(context) ?: return emptyMap()
        if (!File(active.icdJsonPath).isFile) return emptyMap()
        val env = mutableMapOf<String, String>()
        env["VK_ICD_FILENAMES"] = active.icdJsonPath
        env["VK_DRIVER_FILES"] = active.icdJsonPath
        env["LD_LIBRARY_PATH"] = "${active.directoryPath}:$nativeLibraryDir"
        env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
        env["GALLIUM_DRIVER"] = "zink"
        env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
        env["ZINK_DESCRIPTORS"] = "lazy"
        if (isTuDebugSysmemEnabled(context)) {
            env["TU_DEBUG"] = "sysmem"
        }
        return env
    }

    private fun fetchCandidatesFromRepo(repoSlug: String, preferA8xx: Boolean): List<TurnipReleaseCandidate> {
        return try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repoSlug/releases?per_page=8")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "SnapVM-Studio-Android")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val arr = JSONArray(body)
                val out = mutableListOf<TurnipReleaseCandidate>()
                for (i in 0 until arr.length()) {
                    val rel = arr.optJSONObject(i) ?: continue
                    val tag = rel.optString("tag_name", "latest")
                    val relName = rel.optString("name", tag)
                    val assets = rel.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val asset = assets.optJSONObject(j) ?: continue
                        val name = asset.optString("name", "")
                        val url = asset.optString("browser_download_url", "")
                        val low = name.lowercase()
                        if (url.isBlank() || (!low.endsWith(".zip") && !low.endsWith(".adpkg"))) continue
                        if (!low.contains("turnip") && !low.contains("mesa") && !low.contains("freedreno") && !low.contains("adreno")) continue
                        val isA8xx = low.contains("a8xx") || low.contains("8xx") || low.contains("830") ||
                            low.contains("elite") || low.contains("unified") || relName.contains("8xx", true)
                        out += TurnipReleaseCandidate(
                            repoSlug = repoSlug,
                            releaseTag = tag,
                            releaseName = relName,
                            assetName = name,
                            downloadUrl = url,
                            sizeBytes = asset.optLong("size", 0L),
                            isA8xxBuild = isA8xx
                        )
                    }
                }
                if (preferA8xx) out.sortedByDescending { it.isA8xxBuild } else out
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun downloadAndInstallCandidate(
        context: Context,
        candidate: TurnipReleaseCandidate
    ): InstalledTurnipDriver? {
        val tempZip = File(context.cacheDir, "turnip_${System.currentTimeMillis()}.zip")
        return try {
            val req = Request.Builder()
                .url(candidate.downloadUrl)
                .header("User-Agent", "SnapVM-Studio-Android")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val stream = resp.body?.byteStream() ?: return null
                FileOutputStream(tempZip).use { out -> stream.copyTo(out, 65536) }
            }
            val safeId = "${candidate.assetName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_").take(36)}_${System.currentTimeMillis() / 1000L}"
            val destDir = File(getDriversRootDir(context), safeId).apply { mkdirs() }
            val count = FileInputStream(tempZip).use { fis -> extractArchiveToDriverDir(fis, destDir) }
            if (count == 0) {
                destDir.deleteRecursively()
                return null
            }
            val primarySo = destDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }
                ?.maxByOrNull { if (it.name.contains("vulkan", ignoreCase = true)) Long.MAX_VALUE else it.length() }
                ?: run {
                    destDir.deleteRecursively()
                    return null
                }
            primarySo.setReadable(true, false)
            primarySo.setExecutable(true, false)
            val icd = writeIcdJson(destDir, primarySo.absolutePath)
            writeMetaJson(
                destDir = destDir,
                id = safeId,
                displayName = candidate.assetName.substringBeforeLast('.'),
                version = candidate.releaseTag,
                sourceRepo = candidate.repoSlug,
                supportsA8xx = candidate.isA8xxBuild
            )
            InstalledTurnipDriver(
                id = safeId,
                displayName = candidate.assetName.substringBeforeLast('.'),
                version = candidate.releaseTag,
                sourceRepo = candidate.repoSlug,
                directoryPath = destDir.absolutePath,
                soFilePath = primarySo.absolutePath,
                icdJsonPath = icd.absolutePath,
                sizeBytes = destDir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                supportsA8xx = candidate.isA8xxBuild,
                installedAtMs = System.currentTimeMillis()
            )
        } catch (_: Exception) {
            null
        } finally {
            tempZip.delete()
        }
    }

    private fun extractArchiveToDriverDir(inputStream: InputStream, destDir: File): Int {
        var count = 0
        val canonicalDest = destDir.canonicalFile
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val normEntry = entry.name.replace('\\', '/')
                if (normEntry.split('/').any { it == ".." }) {
                    throw SecurityException("Blocked unsafe path traversal entry in driver archive: ${entry.name}")
                }
                if (!entry.isDirectory) {
                    val fileName = normEntry.substringAfterLast('/')
                    if (fileName.endsWith(".so", ignoreCase = true) || fileName.equals("meta.json", ignoreCase = true)) {
                        val outFile = File(canonicalDest, fileName)
                        if (!outFile.canonicalFile.path.startsWith(canonicalDest.path + File.separator)) {
                            throw SecurityException("Driver archive entry escaped destination directory: ${entry.name}")
                        }
                        FileOutputStream(outFile).use { fos ->
                            zis.copyTo(fos, 32768)
                        }
                        if (fileName.endsWith(".so", ignoreCase = true)) {
                            val soAudit = QemuElf16KbInspector.validateAndroidVulkanDriverSo(
                                soFile = outFile,
                                require16KbAlignment = QemuElf16KbInspector.isHostKernel16KbPageSize()
                            )
                            if (!soAudit.isValid) {
                                runCatching { outFile.delete() }
                                throw IllegalArgumentException(soAudit.reason)
                            }
                            outFile.setReadable(true, false)
                            outFile.setExecutable(true, false)
                            count++
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return count
    }

    private fun writeIcdJson(destDir: File, soAbsPath: String): File {
        val icdFile = File(destDir, "freedreno_icd.aarch64.json")
        val escapedPath = soAbsPath.replace("\\", "\\\\").replace("\"", "\\\"")
        val content = """
            {
              "file_format_version": "1.0.0",
              "ICD": {
                "library_path": "$escapedPath",
                "api_version": "1.3.296"
              }
            }
        """.trimIndent()
        icdFile.writeText(content, Charsets.UTF_8)
        return icdFile
    }

    private fun writeMetaJson(
        destDir: File,
        id: String,
        displayName: String,
        version: String,
        sourceRepo: String,
        supportsA8xx: Boolean
    ) {
        val meta = JSONObject().apply {
            put("id", id)
            put("displayName", displayName)
            put("version", version)
            put("sourceRepo", sourceRepo)
            put("supportsA8xx", supportsA8xx)
            put("installedAtMs", System.currentTimeMillis())
        }
        File(destDir, "driver_meta.json").writeText(meta.toString(2))
    }

    private fun readKgslGpuModel(): String? {
        return try {
            val f = File("/sys/class/kgsl/kgsl-3d0/gpu_model")
            if (f.exists() && f.canRead()) f.readText().trim() else null
        } catch (_: Throwable) {
            null
        }
    }

    internal fun queryEglGlRendererString(): String? {
        if (eglProbeAttempted) return cachedEglRenderer
        return synchronized(eglProbeLock) {
            if (eglProbeAttempted) return@synchronized cachedEglRenderer
            var renderer: String? = null
            var dpy: android.opengl.EGLDisplay? = null
            var ctx: android.opengl.EGLContext? = null
            var surf: android.opengl.EGLSurface? = null
            try {
                dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (dpy == null || dpy == EGL14.EGL_NO_DISPLAY) {
                    eglProbeAttempted = true
                    return@synchronized null
                }
                val version = IntArray(2)
                if (!EGL14.eglInitialize(dpy, version, 0, version, 1)) {
                    eglProbeAttempted = true
                    return@synchronized null
                }
                val cfgAttribs = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_NONE
                )
                val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
                val numConfig = IntArray(1)
                if (EGL14.eglChooseConfig(dpy, cfgAttribs, 0, configs, 0, 1, numConfig, 0) &&
                    numConfig[0] > 0 && configs[0] != null
                ) {
                    val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                    ctx = EGL14.eglCreateContext(dpy, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
                    val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
                    surf = EGL14.eglCreatePbufferSurface(dpy, configs[0], pbufAttribs, 0)
                    if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT && surf != null && surf != EGL14.EGL_NO_SURFACE) {
                        if (EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) {
                            renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.takeIf { it.isNotBlank() }
                        }
                    }
                }
            } catch (_: Throwable) {
                renderer = null
            } finally {
                // CRITICAL: NEVER call EGL14.eglTerminate(EGL_DEFAULT_DISPLAY)!
                // EGL_DEFAULT_DISPLAY is shared process-wide with Android HWUI / Compose RenderThread;
                // terminating it from a worker thread tears down HWUI and crashes the app natively.
                if (dpy != null && dpy != EGL14.EGL_NO_DISPLAY) {
                    runCatching {
                        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    }
                    if (surf != null && surf != EGL14.EGL_NO_SURFACE) {
                        runCatching { EGL14.eglDestroySurface(dpy, surf) }
                    }
                    if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) {
                        runCatching { EGL14.eglDestroyContext(dpy, ctx) }
                    }
                }
                runCatching { EGL14.eglReleaseThread() }
                cachedEglRenderer = renderer
                eglProbeAttempted = true
            }
            renderer
        }
    }
}
