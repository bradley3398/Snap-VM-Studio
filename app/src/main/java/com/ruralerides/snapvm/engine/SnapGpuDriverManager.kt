package com.ruralerides.snapvm.engine

import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Checkpoint 3 / Section 6:
 * - Adrenotools-style Open-Source GPU Driver Bypass Manager (Turnip / RADV / PanVK)
 * - Silicon-Aware Driver Advisor + Native BCn Auto-Optimizer
 * - Dual Translator & Dynarec Studio (FEXCore + Box64) + WinComponents Toggle Matrix
 * - Per-App / Per-Game `.snaprecipe.json` Hub with full round-trip serialization
 */
object SnapGpuDriverManager {

    private val httpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    enum class OpenSourceDriverFamily(val label: String, val targetVendor: String) {
        MESA_TURNIP("Mesa Turnip", "Qualcomm Adreno 6xx/7xx/8xx"),
        MESA_RADV("Mesa RADV", "Samsung Exynos Xclipse RDNA"),
        MESA_PANVK("Mesa PanVK", "ARM Mali / MediaTek"),
        STOCK_VENDOR("Stock Vendor", "OEM System Vulkan Driver")
    }

    data class InstalledGpuDriver(
        val id: String,
        val name: String,
        val version: String,
        val family: OpenSourceDriverFamily,
        val libraryName: String,
        val driverDir: File,
        val supportsNativeBcn: Boolean
    )

    data class SiliconAdvice(
        val recommendedFamily: OpenSourceDriverFamily,
        val disableSoftwareBcn: Boolean,
        val reason: String,
        val recommendedSpoofGpu: String
    )

    data class DriverComparisonScore(
        val driverLabel: String,
        val isOpenSource: Boolean,
        val avgFps: Float,
        val recordedAtMs: Long
    )

    private fun driverScoresFile(filesDir: File): File = File(filesDir, "gpu_driver_scores.json")

    fun loadDriverComparisonScores(filesDir: File): List<DriverComparisonScore> {
        val f = driverScoresFile(filesDir)
        if (!f.isFile) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        DriverComparisonScore(
                            driverLabel = o.optString("driverLabel", "Driver"),
                            isOpenSource = o.optBoolean("isOpenSource", false),
                            avgFps = o.optDouble("avgFps", 0.0).toFloat(),
                            recordedAtMs = o.optLong("recordedAtMs", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.recordedAtMs }
        }.getOrDefault(emptyList())
    }

    fun saveDriverComparisonScore(filesDir: File, score: DriverComparisonScore) {
        val updated = (listOf(score) + loadDriverComparisonScores(filesDir)).take(20)
        val arr = org.json.JSONArray()
        updated.forEach { s ->
            arr.put(
                JSONObject()
                    .put("driverLabel", s.driverLabel)
                    .put("isOpenSource", s.isOpenSource)
                    .put("avgFps", s.avgFps.toDouble())
                    .put("recordedAtMs", s.recordedAtMs)
            )
        }
        RootfsSafeIo.safeWriteFileAtomic(driverScoresFile(filesDir), arr.toString(2))
    }

    // =========================================================================
    // 1. OPEN-SOURCE VULKAN DRIVER .ZIP IMPORTER (ELF64 ARM64 VALIDATED)
    // =========================================================================

    fun customDriversRoot(filesDir: File): File =
        File(filesDir, "custom_gpu_drivers").apply { mkdirs() }

    /**
     * Imports a community Adrenotools-style Vulkan driver `.zip` (`meta.json` + ARM64 `.so`)
     * into `filesDir/custom_gpu_drivers/<driverId>/` — strictly rejecting `../` traversal and
     * validating ELF64 AArch64 (`e_machine == 183`) WITHOUT touching `app/src/main/jniLibs/`.
     */
    fun importDriverZip(filesDir: File, zipStream: InputStream, fallbackId: String): Result<InstalledGpuDriver> =
        runCatching {
            val safeFallback = fallbackId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "custom_drv" }
            val stageDir = File(customDriversRoot(filesDir), ".stage_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val normStage = stageDir.toPath().toAbsolutePath().normalize()
                var metaJsonText: String? = null
                val soFiles = mutableListOf<File>()

                ZipInputStream(zipStream).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val rawName = entry.name.replace('\\', '/').trimStart('/')
                        if (rawName.split('/').any { it == ".." }) {
                            throw SecurityException("Rejected unsafe path traversal entry in driver zip: ${entry.name}")
                        }
                        if (entry.isDirectory || rawName.isBlank()) {
                            zis.closeEntry()
                            continue
                        }
                        val outFile = File(stageDir, rawName)
                        if (!outFile.toPath().toAbsolutePath().normalize().startsWith(normStage)) {
                            throw SecurityException("Driver zip entry escaped staging dir: ${entry.name}")
                        }
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                        if (outFile.name.equals("meta.json", ignoreCase = true)) {
                            metaJsonText = outFile.readText(Charsets.UTF_8)
                        } else if (outFile.name.endsWith(".so", ignoreCase = true)) {
                            soFiles += outFile
                        }
                        zis.closeEntry()
                    }
                }

                require(soFiles.isNotEmpty()) { "Driver package contains no .so ICD library." }
                val meta = metaJsonText?.let { runCatching { JSONObject(it) }.getOrNull() }
                val libName = meta?.optString("libraryName")?.ifBlank { null } ?: soFiles.first().name
                val mainSo = soFiles.firstOrNull { it.name == libName } ?: soFiles.first()

                val soAudit = QemuElf16KbInspector.validateAndroidVulkanDriverSo(mainSo)
                require(soAudit.isValid) { soAudit.reason }

                val name = meta?.optString("name")?.ifBlank { null } ?: safeFallback
                val version = meta?.optString("driverVersion")?.ifBlank { null } ?: "custom"
                val driverId = name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_").take(36).ifBlank { safeFallback }
                val family = detectDriverFamily("$name $libName")
                val destDir = File(customDriversRoot(filesDir), driverId)
                RootfsSafeIo.deleteDirectoryNoFollow(destDir)
                if (!stageDir.renameTo(destDir)) {
                    RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(stageDir, destDir)
                }

                // Write normalized ICD manifest JSON
                val icdJson = JSONObject()
                    .put("file_format_version", "1.0.0")
                    .put(
                        "ICD",
                        JSONObject()
                            .put("library_path", File(destDir, mainSo.relativeTo(stageDir).path).absolutePath)
                            .put("api_version", "1.3.0")
                    )
                RootfsSafeIo.safeWriteFileAtomic(File(destDir, "snap_icd.json"), icdJson.toString(2))

                InstalledGpuDriver(
                    id = driverId,
                    name = name,
                    version = version,
                    family = family,
                    libraryName = mainSo.name,
                    driverDir = destDir,
                    supportsNativeBcn = family != OpenSourceDriverFamily.STOCK_VENDOR
                )
            } finally {
                RootfsSafeIo.deleteDirectoryNoFollow(stageDir)
            }
        }

    fun isElf64Arm64Binary(file: File): Boolean {
        if (!file.isFile || file.length() < 20L) return false
        val hdr = ByteArray(20)
        file.inputStream().use { inp ->
            if (inp.read(hdr) < 20) return false
        }
        val isElf = hdr[0] == 0x7F.toByte() && hdr[1] == 'E'.code.toByte() && hdr[2] == 'L'.code.toByte() && hdr[3] == 'F'.code.toByte()
        val isClass64 = hdr[4].toInt() == 2
        val eMachine = (hdr[18].toInt() and 0xFF) or ((hdr[19].toInt() and 0xFF) shl 8)
        return isElf && isClass64 && eMachine == 183 // EM_AARCH64
    }

    private fun detectDriverFamily(hint: String): OpenSourceDriverFamily {
        val low = hint.lowercase(Locale.ROOT)
        return when {
            low.contains("turnip") || low.contains("freedreno") || low.contains("adreno") -> OpenSourceDriverFamily.MESA_TURNIP
            low.contains("radv") || low.contains("xclipse") || low.contains("rdna") -> OpenSourceDriverFamily.MESA_RADV
            low.contains("panvk") || low.contains("mali") || low.contains("immortalis") || low.contains("valhall") -> OpenSourceDriverFamily.MESA_PANVK
            else -> OpenSourceDriverFamily.STOCK_VENDOR
        }
    }

    fun listInstalledDrivers(filesDir: File): List<InstalledGpuDriver> =
        customDriversRoot(filesDir).listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir ->
                val meta = File(dir, "meta.json").takeIf { it.isFile }?.let {
                    runCatching { JSONObject(it.readText(Charsets.UTF_8)) }.getOrNull()
                }
                val so = dir.listFiles().orEmpty().firstOrNull { it.name.endsWith(".so", true) } ?: return@mapNotNull null
                val name = meta?.optString("name")?.ifBlank { null } ?: dir.name
                val family = detectDriverFamily("$name ${so.name}")
                InstalledGpuDriver(
                    id = dir.name,
                    name = name,
                    version = meta?.optString("driverVersion").orEmpty().ifBlank { "custom" },
                    family = family,
                    libraryName = so.name,
                    driverDir = dir,
                    supportsNativeBcn = family != OpenSourceDriverFamily.STOCK_VENDOR
                )
            }
            .sortedBy { it.name.lowercase(Locale.ROOT) }

    // =========================================================================
    // 2. SILICON-AWARE DRIVER ADVISOR & NATIVE BCn AUTO-OPTIMIZER
    // =========================================================================

    fun adviseForGpuRenderer(gpuRendererName: String): SiliconAdvice {
        val low = gpuRendererName.lowercase(Locale.ROOT)
        val isXclipse = low.contains("xclipse") || low.contains("rdna") ||
            (low.contains("samsung") && low.contains("amd")) ||
            Regex("""\b(s5e9925|s5e9945|s5e9955|s5e8845|s5e8855)\b""").containsMatchIn(low)
        return when {
            low.contains("adreno") -> {
                val model = Regex("adreno[^0-9]*([0-9]{3})").find(low)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 700
                val spoof = when {
                    model >= 800 -> "Adreno (TM) 830"
                    model >= 700 -> "Adreno (TM) 750"
                    model >= 600 -> "Adreno (TM) 660"
                    else -> "Adreno (TM) 540"
                }
                SiliconAdvice(
                    recommendedFamily = OpenSourceDriverFamily.MESA_TURNIP,
                    disableSoftwareBcn = true,
                    reason = "Qualcomm Adreno detected — Mesa Turnip unlocks native BCn textures, Vulkan 1.3/1.4 & faster Zink/DXVK.",
                    recommendedSpoofGpu = spoof
                )
            }
            isXclipse -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.MESA_RADV,
                disableSoftwareBcn = true,
                reason = "Samsung Exynos Xclipse RDNA detected — Mesa RADV bypasses stock driver stalls with native BCn.",
                recommendedSpoofGpu = "AMD Radeon Xclipse 940"
            )
            low.contains("mali") || low.contains("immortalis") || low.contains("valhall") || low.contains("maleoon") -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.MESA_PANVK,
                disableSoftwareBcn = true,
                reason = "ARM Mali/Immortalis detected — Mesa PanVK improves Vulkan shader compilation over stock blobs.",
                recommendedSpoofGpu = "Mali-G720"
            )
            low.contains("powervr") || low.contains("imagination") || low.contains("rogue") -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.STOCK_VENDOR,
                disableSoftwareBcn = false,
                reason = "Imagination PowerVR detected — using stock Vulkan driver with safe BC7/GL 4.3 compatibility.",
                recommendedSpoofGpu = "PowerVR"
            )
            low.contains("tegra") || low.contains("nvidia") -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.STOCK_VENDOR,
                disableSoftwareBcn = true,
                reason = "NVIDIA Tegra detected — stock vendor Vulkan driver supports native BCn textures directly.",
                recommendedSpoofGpu = "NVIDIA Tegra"
            )
            low.contains("intel") || low.contains("iris") || low.contains("radeon") -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.STOCK_VENDOR,
                disableSoftwareBcn = true,
                reason = "Desktop/Chromebook GPU detected — native vendor Vulkan driver active.",
                recommendedSpoofGpu = gpuRendererName.ifBlank { "Auto" }
            )
            else -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.STOCK_VENDOR,
                disableSoftwareBcn = false,
                reason = "Generic GPU — using stock system Vulkan driver with software BCn fallback.",
                recommendedSpoofGpu = "Auto"
            )
        }
    }

    /**
     * Generates a readable CPU/translator driver summary strictly from live hardware capabilities
     * so users on any phone or tablet can see their exact ARM64/x86_64 acceleration status.
     */
    fun describeCpuDriverProfile(snapshot: UniversalDeviceProfiler.KernelCapabilitySnapshot): String {
        val env = snapshot.recommendedCpuDynarecEnv()
        val vec = env["SNAPVM_CPU_VECTOR_TIER"] ?: "Generic"
        val flags = buildList {
            if (snapshot.hasArm64Atomics) add("LSE")
            if (snapshot.hasArm64Fp16) add("FP16")
            if (snapshot.hasArm64Dotprod) add("DotProd")
            if (snapshot.hasArm64I8mm) add("I8MM")
            if (snapshot.hasArm64Sve2) add("SVE2") else if (snapshot.hasArm64Sve) add("SVE")
            if (snapshot.hasArm64Aes) add("AES")
            if (snapshot.hasArm64Ssbs) add("SSBS")
            if (snapshot.hasArm64Lrcpc) add("LRCPC")
        }.joinToString("+").ifBlank { "Baseline" }
        val pageLabel = if (snapshot.is16KbPageDevice) "16KB page" else "4KB page"
        return "$vec ($flags) • $pageLabel"
    }

    fun buildVulkanBypassEnv(
        driver: InstalledGpuDriver?,
        nativeBcnEnabled: Boolean
    ): Map<String, String> = buildMap {
        if (driver != null && driver.family != OpenSourceDriverFamily.STOCK_VENDOR) {
            val icd = File(driver.driverDir, "snap_icd.json")
            if (icd.isFile) {
                put("VK_ICD_FILENAMES", icd.absolutePath)
                put("VK_DRIVER_FILES", icd.absolutePath)
            }
            if (driver.family == OpenSourceDriverFamily.MESA_TURNIP) {
                val hint = "${driver.name} ${driver.version} ${driver.id}".lowercase(Locale.ROOT)
                val isA8xxBuild = hint.contains("830") || hint.contains("a8xx") ||
                    hint.contains("8xx") || hint.contains("gen8") ||
                    hint.contains("gen 8") || hint.contains("v26") || hint.contains("26.")
                put("TU_DEBUG", if (isA8xxBuild) "sysmem,noconform" else "noconform")
            }
        }
        // Automatically disable software BCn texture emulation when driver handles BCn natively
        put("VKD3D_CONFIG", if (nativeBcnEnabled) "no_upload_hvv" else "dxr11")
        put("DXVK_STATE_CACHE", "1")
        put("MESA_GL_VERSION_OVERRIDE", "4.6")
        if (nativeBcnEnabled) {
            put("DISABLE_BCN", "all")
            put("SNAPVM_NATIVE_BCN", "1")
            put("SNAPVM_SW_BCN_EMULATION", "0")
        } else {
            put("SNAPVM_NATIVE_BCN", "0")
            put("SNAPVM_SW_BCN_EMULATION", "1")
        }
    }

    // =========================================================================
    // 2B. COMMUNITY JSON DRIVER FEED (GITHUB RELEASES + SHA-256) & NON-ADRENO
    // =========================================================================

    const val DEFAULT_DRIVER_FEED_URL = ""

    data class DriverFeedEntry(
        val id: String,
        val name: String,
        val version: String,
        val family: OpenSourceDriverFamily,
        val gpuSeries: String,
        val downloadUrl: String,
        val sha256: String,
        val notes: String = "",
        val sizeBytes: Long = 0L,
        val repoSlug: String = "",
        val publishedAt: String = "",
        val isRecommendedForHost: Boolean = false
    )

    data class DriverRepoSource(
        val id: String,
        val displayName: String,
        val ownerRepo: String,
        val family: OpenSourceDriverFamily,
        val gpuSeries: String,
        val subtitle: String
    ) {
        fun releasesApiUrl(perPage: Int = 8): String =
            "https://api.github.com/repos/$ownerRepo/releases?per_page=$perPage"
    }

    data class DriverDiscoveryResult(
        val entries: List<DriverFeedEntry>,
        val scannedRepos: Int,
        val failedRepos: List<String>,
        val recommendedCount: Int
    )

    /**
     * Built-in public open-source Android Vulkan driver repositories scanned automatically
     * so users never need to search online or paste URLs.
     */
    val BUILT_IN_DRIVER_REPOS: List<DriverRepoSource> = listOf(
        DriverRepoSource(
            id = "whitebelyash_turnip",
            displayName = "AdrenoToolsDrivers (A8xx / Elite)",
            ownerRepo = "whitebelyash/AdrenoToolsDrivers",
            family = OpenSourceDriverFamily.MESA_TURNIP,
            gpuSeries = "Adreno 6xx/7xx/8xx",
            subtitle = "Latest Mesa Turnip builds including Snapdragon 8 Elite (A830)"
        ),
        DriverRepoSource(
            id = "k11mch1_adrenotools",
            displayName = "K11MCH1 AdrenoToolsDrivers",
            ownerRepo = "K11MCH1/AdrenoToolsDrivers",
            family = OpenSourceDriverFamily.MESA_TURNIP,
            gpuSeries = "Adreno 6xx/7xx/8xx",
            subtitle = "Community hub for Mesa Turnip & Qualcomm Vulkan releases"
        ),
        DriverRepoSource(
            id = "weabchan_turnip_ci",
            displayName = "Weab-chan Turnip CI",
            ownerRepo = "Weab-chan/freedreno_turnip-CI",
            family = OpenSourceDriverFamily.MESA_TURNIP,
            gpuSeries = "Adreno 6xx/7xx/8xx",
            subtitle = "Automated upstream Mesa Turnip CI builds"
        ),
        DriverRepoSource(
            id = "stevenmxz_unified",
            displayName = "Unified Turnip (A6xx-A8xx)",
            ownerRepo = "StevenMXZ/Adreno-Tools-Drivers",
            family = OpenSourceDriverFamily.MESA_TURNIP,
            gpuSeries = "Adreno 6xx/7xx/8xx",
            subtitle = "Unified Adreno 6xx, 7xx, and 8xx driver packs"
        ),
        DriverRepoSource(
            id = "k11mch1_archive",
            displayName = "AdrenoDrivers Archive",
            ownerRepo = "K11MCH1/AdrenoDrivers",
            family = OpenSourceDriverFamily.MESA_TURNIP,
            gpuSeries = "Adreno 6xx/7xx",
            subtitle = "Legacy Turnip and OEM Qualcomm Vulkan driver archive"
        ),
        DriverRepoSource(
            id = "jimvulkan_panvk",
            displayName = "Mesa PanVK (Mali)",
            ownerRepo = "JimVulkan/mali-panvk",
            family = OpenSourceDriverFamily.MESA_PANVK,
            gpuSeries = "ARM Mali / MediaTek",
            subtitle = "Open-source Mesa PanVK Vulkan driver builds for Mali GPUs"
        ),
        DriverRepoSource(
            id = "fristonerr_panvk",
            displayName = "FristOneRR PanVK (Mali Valhall)",
            ownerRepo = "FristOneRR/FristOneRR-Panvk-Driver",
            family = OpenSourceDriverFamily.MESA_PANVK,
            gpuSeries = "ARM Mali Valhall",
            subtitle = "Tuned PanVK driver variants for Mali-G57/Valhall chipsets"
        )
    )

    fun prioritizeReposForGpu(
        gpuRendererName: String,
        repos: List<DriverRepoSource> = BUILT_IN_DRIVER_REPOS
    ): List<DriverRepoSource> {
        val compat = resolveGpuCompatProfile(gpuRendererName)
        return repos.sortedBy { repo ->
            when {
                repo.family == compat.recommendedDriver -> 0
                compat.profile == GpuCompatProfile.UNKNOWN -> 1
                else -> 2
            }
        }
    }

    /**
     * Parses a GitHub Releases API JSON array (`/repos/{owner}/{repo}/releases`) into
     * verified HTTPS-only [DriverFeedEntry] candidates (`.zip` / `.adpkg.zip` / `.tar.gz`).
     */
    fun parseGitHubReleasesJson(
        jsonText: String,
        source: DriverRepoSource,
        recommendedFamily: OpenSourceDriverFamily? = null,
        maxAssets: Int = 8
    ): Result<List<DriverFeedEntry>> = runCatching {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) return@runCatching emptyList()
        val releases = JSONArray(trimmed)
        val out = mutableListOf<DriverFeedEntry>()
        for (i in 0 until releases.length()) {
            if (out.size >= maxAssets) break
            val rel = releases.optJSONObject(i) ?: continue
            val tag = rel.optString("tag_name").ifBlank { "latest" }
            val relName = rel.optString("name").ifBlank { tag }
            val publishedAt = rel.optString("published_at").take(10)
            val assets = rel.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                if (out.size >= maxAssets) break
                val asset = assets.optJSONObject(j) ?: continue
                val fileName = asset.optString("name").trim()
                val lowName = fileName.lowercase(Locale.ROOT)
                val isDriverArchive = lowName.endsWith(".zip") || lowName.endsWith(".adpkg")
                if (!isDriverArchive || lowName.contains("source") || lowName.contains("debug")) continue
                val url = asset.optString("browser_download_url").trim()
                if (!isValidHttpsUrl(url)) continue
                val digest = asset.optString("digest").trim().lowercase(Locale.ROOT).removePrefix("sha256:")
                val validSha = if (digest.length == 64 && digest.all { it in '0'..'9' || it in 'a'..'f' }) digest else ""
                val detectedFamily = detectDriverFamily("$fileName $relName ${source.displayName}")
                    .let { fam ->
                        if (fam == OpenSourceDriverFamily.MESA_TURNIP && source.family == OpenSourceDriverFamily.MESA_PANVK) {
                            OpenSourceDriverFamily.MESA_PANVK
                        } else {
                            fam
                        }
                    }
                val isRec = recommendedFamily != null && detectedFamily == recommendedFamily
                val cleanName = fileName.removeSuffix(".zip").removeSuffix(".ZIP")
                val safeId = "${source.id}_${cleanName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_")}".take(48)
                out += DriverFeedEntry(
                    id = safeId,
                    name = cleanName,
                    version = tag,
                    family = detectedFamily,
                    gpuSeries = source.gpuSeries,
                    downloadUrl = url,
                    sha256 = validSha,
                    notes = relName,
                    sizeBytes = asset.optLong("size", 0L).coerceAtLeast(0L),
                    repoSlug = source.ownerRepo,
                    publishedAt = publishedAt,
                    isRecommendedForHost = isRec
                )
            }
        }
        out
    }

    /**
     * Automatically scans built-in live GitHub Releases repositories for GPU/Vulkan drivers
     * without requiring the user to search online or paste URLs (call strictly on `Dispatchers.IO`).
     */
    fun discoverAllLiveDrivers(
        gpuRendererName: String,
        perRepoLimit: Int = 6,
        familyFilter: OpenSourceDriverFamily? = null
    ): DriverDiscoveryResult {
        val compat = resolveGpuCompatProfile(gpuRendererName)
        val orderedRepos = prioritizeReposForGpu(gpuRendererName).let { all ->
            if (familyFilter == null) all else all.filter { it.family == familyFilter }.ifEmpty { all }
        }
        val allEntries = mutableListOf<DriverFeedEntry>()
        val failed = mutableListOf<String>()
        for (repo in orderedRepos) {
            val res = runCatching {
                val req = Request.Builder()
                    .url(repo.releasesApiUrl(perRepoLimit))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "SnapVM-Studio/79.0.0")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    require(resp.isSuccessful) { "HTTP ${resp.code}" }
                    val body = resp.body?.string().orEmpty()
                    parseGitHubReleasesJson(
                        jsonText = body,
                        source = repo,
                        recommendedFamily = compat.recommendedDriver,
                        maxAssets = perRepoLimit
                    ).getOrThrow()
                }
            }
            res.onSuccess { list ->
                allEntries += list
            }.onFailure { err ->
                failed += "${repo.displayName} (${err.message ?: "offline"})"
            }
        }
        val deduped = allEntries
            .distinctBy { it.downloadUrl }
            .sortedWith(
                compareByDescending<DriverFeedEntry> { it.isRecommendedForHost }
                    .thenByDescending { it.publishedAt }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
        return DriverDiscoveryResult(
            entries = deduped,
            scannedRepos = orderedRepos.size,
            failedRepos = failed,
            recommendedCount = deduped.count { it.isRecommendedForHost }
        )
    }

    fun filterDiscoveredDrivers(
        entries: List<DriverFeedEntry>,
        query: String = "",
        familyFilter: OpenSourceDriverFamily? = null,
        recommendedOnly: Boolean = false
    ): List<DriverFeedEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        return entries.filter { e ->
            val famOk = familyFilter == null || e.family == familyFilter
            val recOk = !recommendedOnly || e.isRecommendedForHost
            val qOk = q.isEmpty() ||
                e.name.lowercase(Locale.ROOT).contains(q) ||
                e.version.lowercase(Locale.ROOT).contains(q) ||
                e.gpuSeries.lowercase(Locale.ROOT).contains(q) ||
                e.repoSlug.lowercase(Locale.ROOT).contains(q) ||
                e.family.label.lowercase(Locale.ROOT).contains(q)
            famOk && recOk && qOk
        }
    }

    enum class GpuCompatProfile(val badgeLabel: String) {
        ADRENO("Adreno • Turnip Native BCn"),
        MALI("Mali • Safe BC7 Fallback"),
        XCLIPSE("Xclipse • RDNA Compat"),
        POWERVR("PowerVR • Safe GL/BC7"),
        UNKNOWN("Stock Vulkan • Safe Mode")
    }

    data class GpuCompatSpec(
        val profile: GpuCompatProfile,
        val badgeLabel: String,
        val summary: String,
        val recommendedDriver: OpenSourceDriverFamily,
        val enableSoftwareBcn: Boolean,
        val maliSpecConstantFix: Boolean,
        val recommendedEnvFlags: Map<String, String>
    )

    /**
     * Explicit silicon compatibility profile obeying ARCHITECTURE_RULES.md Section 4:
     * - Adreno: NEVER enable software BCn emulation (`DISABLE_BCN=all`).
     * - Mali / PowerVR / Xclipse: Safe BC7/texture fallback & vendor workarounds.
     */
    fun resolveGpuCompatProfile(gpuRendererName: String): GpuCompatSpec {
        val low = gpuRendererName.lowercase(Locale.ROOT)
        return when {
            low.contains("adreno") -> GpuCompatSpec(
                profile = GpuCompatProfile.ADRENO,
                badgeLabel = GpuCompatProfile.ADRENO.badgeLabel,
                summary = "Adreno 6xx/7xx/8xx: Mesa Turnip recommended with hardware BCn (software BCn disabled).",
                recommendedDriver = OpenSourceDriverFamily.MESA_TURNIP,
                enableSoftwareBcn = false,
                maliSpecConstantFix = false,
                recommendedEnvFlags = mapOf(
                    "DISABLE_BCN" to "all",
                    "SNAPVM_NATIVE_BCN" to "1",
                    "SNAPVM_SW_BCN_EMULATION" to "0",
                    "TU_DEBUG" to "noconform"
                )
            )
            low.contains("mali") || low.contains("immortalis") || low.contains("valhall") || low.contains("maleoon") -> GpuCompatSpec(
                profile = GpuCompatProfile.MALI,
                badgeLabel = GpuCompatProfile.MALI.badgeLabel,
                summary = "ARM Mali/Immortalis: software BC7 fallback + spec-constant stability fix enabled.",
                recommendedDriver = OpenSourceDriverFamily.MESA_PANVK,
                enableSoftwareBcn = true,
                maliSpecConstantFix = true,
                recommendedEnvFlags = mapOf(
                    "SNAPVM_NATIVE_BCN" to "0",
                    "SNAPVM_SW_BCN_EMULATION" to "1",
                    "SNAPVM_BC7_FALLBACK" to "1",
                    "SNAPVM_MALI_SPEC_CONST_FIX" to "1",
                    "VKD3D_CONFIG" to "dxr11"
                )
            )
            low.contains("xclipse") || low.contains("rdna") ||
                (low.contains("samsung") && low.contains("amd")) ||
                Regex("""\b(s5e9925|s5e9945|s5e9955|s5e8845|s5e8855)\b""").containsMatchIn(low) -> GpuCompatSpec(
                profile = GpuCompatProfile.XCLIPSE,
                badgeLabel = GpuCompatProfile.XCLIPSE.badgeLabel,
                summary = "Samsung Xclipse RDNA: Mesa RADV preferred with safe BC7 compatibility flag.",
                recommendedDriver = OpenSourceDriverFamily.MESA_RADV,
                enableSoftwareBcn = true,
                maliSpecConstantFix = false,
                recommendedEnvFlags = mapOf(
                    "SNAPVM_SW_BCN_EMULATION" to "1",
                    "SNAPVM_BC7_FALLBACK" to "1",
                    "RADV_DEBUG" to "noconform"
                )
            )
            low.contains("powervr") || low.contains("imagination") || low.contains("rogue") -> GpuCompatSpec(
                profile = GpuCompatProfile.POWERVR,
                badgeLabel = GpuCompatProfile.POWERVR.badgeLabel,
                summary = "Imagination PowerVR: conservative GL 4.3 + software BC7 texture fallback enabled.",
                recommendedDriver = OpenSourceDriverFamily.STOCK_VENDOR,
                enableSoftwareBcn = true,
                maliSpecConstantFix = false,
                recommendedEnvFlags = mapOf(
                    "SNAPVM_NATIVE_BCN" to "0",
                    "SNAPVM_SW_BCN_EMULATION" to "1",
                    "SNAPVM_BC7_FALLBACK" to "1",
                    "MESA_GL_VERSION_OVERRIDE" to "4.3"
                )
            )
            else -> GpuCompatSpec(
                profile = GpuCompatProfile.UNKNOWN,
                badgeLabel = GpuCompatProfile.UNKNOWN.badgeLabel,
                summary = "Unrecognized GPU renderer — stock vendor Vulkan with safe BC7 fallback flags.",
                recommendedDriver = OpenSourceDriverFamily.STOCK_VENDOR,
                enableSoftwareBcn = true,
                maliSpecConstantFix = false,
                recommendedEnvFlags = mapOf(
                    "SNAPVM_NATIVE_BCN" to "0",
                    "SNAPVM_SW_BCN_EMULATION" to "1",
                    "SNAPVM_BC7_FALLBACK" to "1"
                )
            )
        }
    }

    private fun driverFeedUrlFile(filesDir: File): File = File(filesDir, "driver_feed_url.txt")

    fun loadDriverFeedUrl(filesDir: File): String =
        runCatching { driverFeedUrlFile(filesDir).takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim().orEmpty() }
            .getOrDefault(DEFAULT_DRIVER_FEED_URL)

    fun saveDriverFeedUrl(filesDir: File, url: String): Result<String> = runCatching {
        val trimmed = url.trim()
        if (trimmed.isNotEmpty()) {
            require(isValidHttpsUrl(trimmed)) { "Driver feed URL must use https://." }
        }
        RootfsSafeIo.safeWriteFileAtomic(driverFeedUrlFile(filesDir), trimmed)
        trimmed
    }

    fun isValidHttpsUrl(url: String): Boolean = runCatching {
        val uri = URI(url.trim())
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    fun computeSha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyFileSha256(file: File, expectedHex: String): Boolean {
        val cleanExpected = expectedHex.trim().lowercase(Locale.ROOT).removePrefix("sha256:")
        if (cleanExpected.length != 64 || !cleanExpected.all { it in '0'..'9' || it in 'a'..'f' }) {
            return false
        }
        if (!file.isFile) return false
        val actual = computeSha256Hex(file)
        return MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), cleanExpected.toByteArray(Charsets.US_ASCII))
    }

    /**
     * Parses a user-editable JSON driver feed manifest (`{ "drivers": [...] }` or `[...]`).
     * Enforces HTTPS-only download URLs and valid 64-char hex SHA-256 strings when provided.
     */
    fun parseDriverFeedJson(jsonText: String): Result<List<DriverFeedEntry>> = runCatching {
        val trimmed = jsonText.trim()
        require(trimmed.isNotEmpty()) { "Driver feed JSON is empty." }
        val arr = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val root = JSONObject(trimmed)
            root.optJSONArray("drivers") ?: root.optJSONArray("assets")
                ?: error("JSON feed must contain a 'drivers' array or be a top-level array.")
        }
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("downloadUrl").ifBlank { o.optString("browser_download_url") }.trim()
                if (!isValidHttpsUrl(url)) continue
                val name = o.optString("name").ifBlank { o.optString("id") }.trim()
                if (name.isBlank()) continue
                val id = o.optString("id").ifBlank { name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_") }.take(40)
                val family = detectDriverFamily(o.optString("family").ifBlank { name })
                val sha = o.optString("sha256").ifBlank { o.optString("digest") }
                    .trim().lowercase(Locale.ROOT).removePrefix("sha256:")
                add(
                    DriverFeedEntry(
                        id = id,
                        name = name,
                        version = o.optString("version").ifBlank { o.optString("driverVersion", "latest") },
                        family = family,
                        gpuSeries = o.optString("gpuSeries", "Adreno 6xx/7xx/8xx"),
                        downloadUrl = url,
                        sha256 = sha,
                        notes = o.optString("notes", ""),
                        sizeBytes = o.optLong("size", 0L).coerceAtLeast(0L)
                    )
                )
            }
        }
    }

    /**
     * Fetches a live HTTPS JSON driver manifest (call on `Dispatchers.IO`).
     */
    fun fetchDriverFeed(feedUrl: String): Result<List<DriverFeedEntry>> = runCatching {
        require(isValidHttpsUrl(feedUrl)) { "Enter a valid https:// JSON driver feed URL." }
        val req = Request.Builder()
            .url(feedUrl.trim())
            .header("Accept", "application/json")
            .header("User-Agent", "SnapVM-Studio/79.0.0")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "Driver feed HTTP ${resp.code}" }
            val body = resp.body?.string().orEmpty()
            parseDriverFeedJson(body).getOrThrow()
        }
    }

    /**
     * Downloads a driver archive from [entry], enforces SHA-256 verification whenever a checksum
     * is provided (or when [requireSha256] is true), and validates ELF64 ARM64 via [importDriverZip].
     */
    fun downloadAndInstallFeedEntry(
        filesDir: File,
        entry: DriverFeedEntry,
        requireSha256: Boolean = false
    ): Result<InstalledGpuDriver> = runCatching {
        require(isValidHttpsUrl(entry.downloadUrl)) { "Driver URL must be HTTPS." }
        if (requireSha256) {
            require(entry.sha256.length == 64) { "Driver feed entry '${entry.name}' is missing a valid SHA-256 checksum." }
        }
        val tmpZip = File(customDriversRoot(filesDir), ".dl_${entry.id}_${System.currentTimeMillis()}.zip")
        try {
            val req = Request.Builder()
                .url(entry.downloadUrl)
                .header("User-Agent", "SnapVM-Studio/79.0.0")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                require(resp.isSuccessful) { "Download HTTP ${resp.code}" }
                val body = resp.body ?: error("Empty response body")
                body.byteStream().use { inp ->
                    FileOutputStream(tmpZip).use { out -> inp.copyTo(out) }
                }
            }
            if (entry.sha256.length == 64 && !verifyFileSha256(tmpZip, entry.sha256)) {
                throw SecurityException("SHA-256 mismatch for '${entry.name}'. Aborting install.")
            }
            tmpZip.inputStream().use { inp ->
                importDriverZip(filesDir, inp, entry.id).getOrThrow()
            }
        } finally {
            tmpZip.delete()
        }
    }

    // =========================================================================
    // 3. DUAL TRANSLATOR & DYNAREC STUDIO (FEXCore + Box64) + WINCOMPONENTS
    // =========================================================================

    enum class TranslatorBackend(val label: String) {
        FEXCORE_ARM64EC("ARM64EC (FEXCore)"),
        BOX64_X86_64("x86_64 (Box64)")
    }

    enum class TranslatorPreset(
        val label: String,
        val strongMem: Int,
        val bigBlock: Int,
        val safeFlags: Int,
        val fastNan: Boolean,
        val fastRound: Boolean,
        val diskCache: Boolean,
        val tsoEnabled: Boolean
    ) {
        MAX_FPS("Max FPS", 0, 3, 0, true, true, true, false),
        MODDED_STABILITY("Modded Stability", 1, 2, 1, false, false, true, true),
        ANTI_CRASH_SAFE("Anti-Crash Safe", 2, 0, 2, false, false, false, true),
        BATTERY_COOL("Battery Cool", 1, 1, 1, true, true, true, false)
    }

    data class WinComponentsMatrix(
        val cncDdraw: Boolean = false,
        val xaudioNative: Boolean = false,
        val wmfMode: String = "builtin", // "builtin" or "native"
        val openglZink: Boolean = true,
        val alsaConfigFix: Boolean = true,
        val wineBrowserBridge: Boolean = true
    ) {
        fun toDllOverridesString(): String = buildList {
            if (cncDdraw) add("ddraw=n,b")
            if (xaudioNative) {
                add("xaudio2_7=n,b")
                add("xaudio2_8=n,b")
                add("xaudio2_9=n,b")
            }
            add(if (wmfMode == "native") "mfplat=n,b;winegstreamer=b" else "mfplat=b;winegstreamer=d")
        }.joinToString(";")
    }

    /**
     * Removes stale `FEXServer` socket files from [tmpDir] so ARM64EC restarts never hang.
     */
    fun cleanupStaleFexSockets(tmpDir: File): Int {
        if (!tmpDir.isDirectory) return 0
        var removed = 0
        tmpDir.listFiles().orEmpty().forEach { f ->
            val low = f.name.lowercase(Locale.ROOT)
            if ((low.contains("fexserver") || low.endsWith(".fex.sock")) && f.delete()) {
                removed++
            }
        }
        return removed
    }

    fun buildTranslatorEnv(backend: TranslatorBackend, preset: TranslatorPreset): Map<String, String> =
        when (backend) {
            TranslatorBackend.BOX64_X86_64 -> mapOf(
                "BOX64_DYNAREC_STRONGMEM" to preset.strongMem.toString(),
                "BOX64_DYNAREC_BIGBLOCK" to preset.bigBlock.toString(),
                "BOX64_DYNAREC_SAFEFLAGS" to preset.safeFlags.toString(),
                "BOX64_DYNAREC_FASTNAN" to if (preset.fastNan) "1" else "0",
                "BOX64_DYNAREC_FASTROUND" to if (preset.fastRound) "1" else "0"
            )
            TranslatorBackend.FEXCORE_ARM64EC -> mapOf(
                "FEX_TSOENABLED" to if (preset.tsoEnabled) "1" else "0",
                "FEX_MULTIBLOCK" to if (preset.bigBlock >= 2) "1" else "0",
                "FEX_X87REDUCEDPRECISION" to if (preset.fastRound) "1" else "0",
                "FEX_ENABLECODE_CACHE" to if (preset.diskCache) "1" else "0"
            )
        }

    // =========================================================================
    // 4. `.snaprecipe.json` PER-APP / PER-GAME OVERRIDE HUB
    // =========================================================================

    data class SnapRecipe(
        val id: String,
        val title: String,
        val resolutionWidth: Int = 1280,
        val resolutionHeight: Int = 720,
        val gpuDriverId: String = "auto",
        val nativeBcn: Boolean = true,
        val dxWrapper: String = "DXVK",
        val translatorBackend: TranslatorBackend = TranslatorBackend.FEXCORE_ARM64EC,
        val translatorPreset: TranslatorPreset = TranslatorPreset.MAX_FPS,
        val winComponents: WinComponentsMatrix = WinComponentsMatrix(),
        val fpsCap: Int = 60,
        val upscalerMode: SnapInputAndDisplayShaderEngine.UpscalerMode = SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP,
        val cpuAffinityTier: String = "balanced",
        val gyroEnabled: Boolean = false,
        val envVars: Map<String, String> = emptyMap()
    ) {
        fun toJsonString(): String {
            val envObj = JSONObject()
            envVars.forEach { (k, v) -> envObj.put(k, v) }
            val wcObj = JSONObject()
                .put("cncDdraw", winComponents.cncDdraw)
                .put("xaudioNative", winComponents.xaudioNative)
                .put("wmfMode", winComponents.wmfMode)
                .put("openglZink", winComponents.openglZink)
                .put("alsaConfigFix", winComponents.alsaConfigFix)
                .put("wineBrowserBridge", winComponents.wineBrowserBridge)
            return JSONObject()
                .put("schema", "snaprecipe.v1")
                .put("id", id)
                .put("title", title)
                .put("resolutionWidth", resolutionWidth)
                .put("resolutionHeight", resolutionHeight)
                .put("gpuDriverId", gpuDriverId)
                .put("nativeBcn", nativeBcn)
                .put("dxWrapper", dxWrapper)
                .put("translatorBackend", translatorBackend.name)
                .put("translatorPreset", translatorPreset.name)
                .put("winComponents", wcObj)
                .put("fpsCap", fpsCap)
                .put("upscalerMode", upscalerMode.name)
                .put("cpuAffinityTier", cpuAffinityTier)
                .put("gyroEnabled", gyroEnabled)
                .put("envVars", envObj)
                .toString(2)
        }

        companion object {
            fun fromJsonString(jsonText: String): SnapRecipe {
                val o = JSONObject(jsonText)
                val wc = o.optJSONObject("winComponents")
                val envObj = o.optJSONObject("envVars")
                val envMap = linkedMapOf<String, String>()
                if (envObj != null) {
                    envObj.keys().forEach { k -> envMap[k] = envObj.optString(k) }
                }
                return SnapRecipe(
                    id = o.optString("id", "recipe_default"),
                    title = o.optString("title", "Untitled Recipe"),
                    resolutionWidth = o.optInt("resolutionWidth", 1280).coerceIn(640, 3840),
                    resolutionHeight = o.optInt("resolutionHeight", 720).coerceIn(480, 2160),
                    gpuDriverId = o.optString("gpuDriverId", "auto"),
                    nativeBcn = o.optBoolean("nativeBcn", true),
                    dxWrapper = o.optString("dxWrapper", "DXVK"),
                    translatorBackend = TranslatorBackend.entries.firstOrNull {
                        it.name == o.optString("translatorBackend")
                    } ?: TranslatorBackend.FEXCORE_ARM64EC,
                    translatorPreset = TranslatorPreset.entries.firstOrNull {
                        it.name == o.optString("translatorPreset")
                    } ?: TranslatorPreset.MAX_FPS,
                    winComponents = WinComponentsMatrix(
                        cncDdraw = wc?.optBoolean("cncDdraw", false) ?: false,
                        xaudioNative = wc?.optBoolean("xaudioNative", false) ?: false,
                        wmfMode = wc?.optString("wmfMode", "builtin") ?: "builtin",
                        openglZink = wc?.optBoolean("openglZink", true) ?: true,
                        alsaConfigFix = wc?.optBoolean("alsaConfigFix", true) ?: true,
                        wineBrowserBridge = wc?.optBoolean("wineBrowserBridge", true) ?: true
                    ),
                    fpsCap = o.optInt("fpsCap", 60),
                    upscalerMode = SnapInputAndDisplayShaderEngine.UpscalerMode.entries.firstOrNull {
                        it.name == o.optString("upscalerMode")
                    } ?: SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP,
                    cpuAffinityTier = o.optString("cpuAffinityTier", "balanced"),
                    gyroEnabled = o.optBoolean("gyroEnabled", false),
                    envVars = envMap
                )
            }
        }
    }
}
