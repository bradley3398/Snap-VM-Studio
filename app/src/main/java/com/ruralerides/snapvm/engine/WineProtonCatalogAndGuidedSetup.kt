package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Live upstream Wine / Proton Vanilla / Proton ARM64EC version discovery and
 * hardware-spec-driven Guided Setup planner.
 *
 * Zero mocked data:
 * - Queries live GitHub Releases API (`GameNative/proton-wine`, `StevenMXZ/Winlator-Contents`)
 *   and live Android Bionic `.wcp` catalogs (`Xnick417x/winlator-nightly-wcp`,
 *   `The412Banner/winlator-contents`) over HTTPS on `Dispatchers.IO`.
 * - Computes Guided Setup recommendations strictly from real probed device specifications
 *   ([HostSystemSpecs] + [UniversalCompatibilityMatrix.HostHardwareProfile]).
 */
object WineProtonCatalogAndGuidedSetup {

    enum class RuntimeTrack(
        val id: String,
        val title: String,
        val shortTitle: String,
        val description: String
    ) {
        VANILLA_WINE(
            id = "VANILLA_WINE",
            title = "Vanilla Wine (Android Bionic)",
            shortTitle = "Vanilla Wine",
            description = "Pure upstream Wine without Steam/Gamescope winex11 patches — best for browsers, Office, installers & desktop software."
        ),
        PROTON_VANILLA(
            id = "PROTON_VANILLA",
            title = "Proton Vanilla (x86_64)",
            shortTitle = "Proton x86_64",
            description = "x86_64 Proton builds — Proton 11 and Proton 10 / 9.0 install into separate side-by-side slots so versions never mix."
        ),
        PROTON_ARM64EC(
            id = "PROTON_ARM64EC",
            title = "Proton ARM64EC (Native FEXCore)",
            shortTitle = "Proton ARM64EC",
            description = "Native ARM64 Wine + FEXCore ARM64EC translation — highest CPU efficiency & battery life on 64-bit ARMv8/v9 SoCs."
        )
    }

    enum class GuidedWorkloadGoal(
        val id: String,
        val title: String,
        val subtitle: String
    ) {
        WINDOWS_APPS(
            id = "WINDOWS_APPS",
            title = "Windows Apps, Browsers & Office",
            subtitle = "Chrome, Edge, Office, installers, .NET/Java tools & everyday productivity"
        ),
        PC_GAMING_DX9_TO_DX12(
            id = "PC_GAMING_DX9_TO_DX12",
            title = "Modern PC Games (DX9–DX12)",
            subtitle = "Steam, Unity, Unreal Engine & Vulkan-accelerated 3D titles"
        ),
        CLASSIC_RETRO_32BIT(
            id = "CLASSIC_RETRO_32BIT",
            title = "Classic 32-bit & Retro DirectX 1–8",
            subtitle = "DirectDraw, DX1–DX8 classics, visual novels & legacy Win32 software"
        ),
        BALANCED_ALL_ROUND(
            id = "BALANCED_ALL_ROUND",
            title = "Balanced All-Round Workstation",
            subtitle = "Smart hybrid defaults tuned for stability across both apps and games"
        )
    }

    data class WineProtonReleaseOption(
        val id: String,
        val track: RuntimeTrack,
        val targetSlot: BionicWineRuntimeOption,
        val assetId: VmAssetId,
        val versionLabel: String,
        val fileName: String,
        val sourceRepo: String,
        val downloadUrl: String,
        val sizeBytes: Long = 0L,
        val publishedAt: String = "",
        val isRecommended: Boolean = false
    ) {
        val formattedSize: String
            get() = when {
                sizeBytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
                sizeBytes > 0L -> "${sizeBytes / 1024L} KB"
                else -> "Live .wcp"
            }
    }

    data class DeviceSpecSummaryRow(
        val label: String,
        val value: String,
        val statusTag: String,
        val isOptimal: Boolean
    )

    enum class SetupDownloadTier(val label: String) {
        REQUIRED("Required"),
        RECOMMENDED("Recommended"),
        OPTIONAL("Optional")
    }

    data class SetupDownloadItem(
        val assetId: VmAssetId,
        val tier: SetupDownloadTier,
        val reason: String
    )

    data class GuidedSetupPlan(
        val goal: GuidedWorkloadGoal,
        val deviceTitle: String,
        val tierLabel: String,
        val summaryHeadline: String,
        val specRows: List<DeviceSpecSummaryRow>,
        val recommendedTrack: RuntimeTrack,
        val recommendedSlot: BionicWineRuntimeOption,
        val recommendedRuntimeAsset: VmAssetId,
        val recommendedDxWrapper: WineDxWrapperOption,
        val recommendedTranslator: String,
        val recommendedBox64Preset: WinlatorBox64Preset,
        val recommendedRamMb: Int,
        val recommendedCpuCores: Int,
        val recommendedResolution: String,
        val enable16KbPageSafety: Boolean,
        val enable39BitVaGuard: Boolean,
        val requiredAssets: List<VmAssetId>,
        val requiredDownloads: List<SetupDownloadItem>,
        val recommendedDownloads: List<SetupDownloadItem>,
        val optionalDownloads: List<SetupDownloadItem>,
        val rationaleBullets: List<String>
    )

    data class LiveCatalogResult(
        val releases: List<WineProtonReleaseOption>,
        val queriedSources: List<String>,
        val errorMessage: String? = null
    )

    data class GroupedReleaseSeries(
        val seriesKey: String,
        val latest: WineProtonReleaseOption,
        val olderBuilds: List<WineProtonReleaseOption>
    ) {
        val totalCount: Int get() = 1 + olderBuilds.size
    }

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /**
     * Fetches real, live downloadable versions of Vanilla Wine, Proton Vanilla (x86_64),
     * and Proton ARM64EC directly from upstream GitHub Releases and Winlator Bionic `.wcp`
     * JSON catalogs on [Dispatchers.IO]. Zero mock or placeholder entries are fabricated.
     */
    suspend fun fetchLiveRuntimeVersions(
        client: OkHttpClient = httpClient,
        cacheDir: File? = null
    ): LiveCatalogResult = withContext(Dispatchers.IO) {
        val collected = LinkedHashMap<String, WineProtonReleaseOption>()
        val sources = mutableListOf<String>()
        var lastError: String? = null

        fun fetchBody(url: String, acceptHeader: String?): String? {
            if (cacheDir != null) {
                val res = UpstreamRepoCacheManager.fetchText(
                    cacheDir = cacheDir,
                    url = url,
                    acceptHeader = acceptHeader,
                    client = client
                )
                val cached = res.getOrNull()
                if (cached != null && cached.bodyText.isNotBlank()) {
                    return cached.bodyText.trim()
                }
                val err = res.exceptionOrNull()?.message
                if (!err.isNullOrBlank()) {
                    lastError = err
                }
                return null
            }
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "SnapVM-Studio/1.0")
            if (!acceptHeader.isNullOrBlank()) {
                reqBuilder.header("Accept", acceptHeader)
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    return resp.body?.string()?.trim().orEmpty()
                }
                lastError = "HTTP ${resp.code}"
                return null
            }
        }

        // 1. GameNative/proton-wine live GitHub releases (Proton 11 / 10 x86_64 & ARM64EC)
        runCatching {
            val text = fetchBody(
                url = "https://api.github.com/repos/GameNative/proton-wine/releases?per_page=15",
                acceptHeader = "application/vnd.github+json"
            ).orEmpty()
            if (text.startsWith("[")) {
                sources.add("GameNative/proton-wine")
                parseGitHubReleasesJson(
                    jsonArray = JSONArray(text),
                    repoName = "GameNative/proton-wine",
                    out = collected
                )
            }
        }.onFailure { lastError = it.message }

        // 2. StevenMXZ/Winlator-Contents live GitHub releases (Proton 9/10 & Vanilla Wine Bionic)
        runCatching {
            val text = fetchBody(
                url = "https://api.github.com/repos/StevenMXZ/Winlator-Contents/releases?per_page=10",
                acceptHeader = "application/vnd.github+json"
            ).orEmpty()
            if (text.startsWith("[")) {
                sources.add("StevenMXZ/Winlator-Contents")
                parseGitHubReleasesJson(
                    jsonArray = JSONArray(text),
                    repoName = "StevenMXZ/Winlator-Contents",
                    out = collected
                )
            }
        }.onFailure { if (lastError == null) lastError = it.message }

        // 3. Additional live WCP GitHub releases (Arihany/WinlatorWCPHub, The412Banner/Nightlies, K11MCH1/Winlator101)
        val extraReleaseRepos = listOf(
            "Arihany/WinlatorWCPHub",
            "The412Banner/Nightlies",
            "K11MCH1/Winlator101"
        )
        for (repo in extraReleaseRepos) {
            runCatching {
                val text = fetchBody(
                    url = "https://api.github.com/repos/$repo/releases?per_page=10",
                    acceptHeader = "application/vnd.github+json"
                ).orEmpty()
                if (text.startsWith("[")) {
                    sources.add(repo)
                    parseGitHubReleasesJson(
                        jsonArray = JSONArray(text),
                        repoName = repo,
                        out = collected
                    )
                }
            }.onFailure { if (lastError == null) lastError = it.message }
        }

        // 4. Live Bionic .wcp JSON catalogs (Vanilla Wine 11/10/9 & Proton Bionic)
        val catalogEndpoints = listOf(
            "Xnick417x/winlator-nightly-wcp" to "https://raw.githubusercontent.com/Xnick417x/winlator-nightly-wcp/refs/heads/main/contents.json",
            "The412Banner/winlator-contents" to "https://raw.githubusercontent.com/The412Banner/winlator-contents/main/contents.json",
            "The412Banner/Nightlies" to "https://raw.githubusercontent.com/The412Banner/Nightlies/main/contents.json",
            "StevenMXZ/Winlator-Contents" to "https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json"
        )
        for ((repoLabel, catalogUrl) in catalogEndpoints) {
            runCatching {
                val body = fetchBody(url = catalogUrl, acceptHeader = null).orEmpty()
                if (body.startsWith("[")) {
                    sources.add(repoLabel)
                    parseWinlatorContentsJson(
                        jsonArray = JSONArray(body),
                        repoName = repoLabel,
                        out = collected
                    )
                }
            }.onFailure { if (lastError == null) lastError = it.message }
        }

        val sorted = collected.values
            .sortedWith(
                compareBy<WineProtonReleaseOption> { it.track.ordinal }
                    .thenByDescending {
                        val low = it.fileName.lowercase()
                        if (low.contains("proton-wine-11") || low.endsWith(".wcp.xz")) 100 else 0
                    }
                    .thenByDescending { extractMajorMinorSortKey(it.versionLabel) }
                    .thenByDescending { it.publishedAt }
            )
            .let { list ->
                val seenRecommended = HashSet<RuntimeTrack>()
                list.map { item ->
                    val rec = seenRecommended.add(item.track)
                    item.copy(isRecommended = rec)
                }
            }

        LiveCatalogResult(
            releases = sorted,
            queriedSources = sources.distinct(),
            errorMessage = if (sorted.isEmpty()) (lastError ?: "Unable to reach upstream Wine/Proton repositories") else null
        )
    }

    internal fun parseGitHubReleasesJson(
        jsonArray: JSONArray,
        repoName: String,
        out: MutableMap<String, WineProtonReleaseOption>
    ) {
        for (r in 0 until jsonArray.length()) {
            val rel = jsonArray.optJSONObject(r) ?: continue
            val tagName = rel.optString("tag_name", "").trim()
            val published = rel.optString("published_at", "").take(10)
            val assets = rel.optJSONArray("assets") ?: continue
            for (a in 0 until assets.length()) {
                val asset = assets.optJSONObject(a) ?: continue
                val fileName = asset.optString("name", "").trim()
                val dlUrl = asset.optString("browser_download_url", "").trim()
                val sizeBytes = asset.optLong("size", 0L)
                classifyAndAddRelease(
                    fileName = fileName,
                    displayHint = tagName,
                    downloadUrl = dlUrl,
                    sourceRepo = repoName,
                    sizeBytes = sizeBytes,
                    publishedAt = published,
                    out = out
                )
            }
        }
    }

    internal fun parseWinlatorContentsJson(
        jsonArray: JSONArray,
        repoName: String,
        out: MutableMap<String, WineProtonReleaseOption>
    ) {
        for (i in 0 until jsonArray.length()) {
            val obj: JSONObject = jsonArray.optJSONObject(i) ?: continue
            val type = obj.optString("type", "").trim()
            val verName = obj.optString("verName", "").trim()
            val verCode = obj.optString("verCode", "").trim()
            val dlUrl = obj.optString("remoteUrl", "").trim()
                .ifBlank { obj.optString("downloadUrl", "").trim() }
            if (!dlUrl.startsWith("https://")) continue
            val isWineEntry = type.equals("Wine", ignoreCase = true) ||
                type.equals("Proton", ignoreCase = true) ||
                verName.contains("wine", ignoreCase = true) ||
                verName.contains("proton", ignoreCase = true)
            if (!isWineEntry) continue
            val fileName = dlUrl.substringAfterLast('/').substringBefore('?').ifBlank { "$verName.wcp" }
            val hint = listOf(verName, verCode).filter { it.isNotBlank() }.joinToString(" ")
            classifyAndAddRelease(
                fileName = fileName,
                displayHint = hint,
                downloadUrl = dlUrl,
                sourceRepo = repoName,
                sizeBytes = obj.optLong("size", 0L),
                publishedAt = "",
                out = out
            )
        }
    }

    private fun classifyAndAddRelease(
        fileName: String,
        displayHint: String,
        downloadUrl: String,
        sourceRepo: String,
        sizeBytes: Long,
        publishedAt: String,
        out: MutableMap<String, WineProtonReleaseOption>
    ) {
        if (!downloadUrl.startsWith("https://")) return
        val lowName = fileName.lowercase()
        val lowHint = "$fileName $displayHint".lowercase()
        val isWcpArchive = lowName.endsWith(".wcp") ||
            lowName.endsWith(".wcp.xz") ||
            lowName.endsWith(".wcp.zst") ||
            lowName.endsWith(".wcp.gz")
        if (!isWcpArchive) return
        // Exclude non-Wine packages (Box64, FEXCore, DXVK, Turnip, glibc Linux builds)
        if (lowName.contains("box64") ||
            lowName.contains("fexcore") ||
            lowName.contains("dxvk") ||
            lowName.contains("vkd3d") ||
            lowName.contains("turnip") ||
            lowName.contains("glibc") ||
            lowName.endsWith(".json") ||
            lowName.endsWith(".sha256")
        ) {
            return
        }

        val hasExplicitX64 = lowHint.contains("x86_64") || lowHint.contains("amd64") || lowHint.contains("win64") || lowHint.contains("x64")
        val hasArm64Arch = lowHint.contains("arm64") || lowHint.contains("aarch64")
        val isArm64Ec = lowHint.contains("arm64ec") || lowHint.contains("aarch64-ec")
        if (hasArm64Arch && !isArm64Ec && !hasExplicitX64) {
            // Pure ARM64 WoW64 builds must never enter an x86_64 Box64 slot; route to ARM64EC only if Proton
            if (!lowHint.contains("proton")) return
        }
        val isProton = lowHint.contains("proton")
        val protonMajor = VmAssetDownloadManager.extractProtonMajorVersion(lowHint)
        val isProton11 = isProton && (protonMajor != null && protonMajor >= 11)

        val track: RuntimeTrack
        val slot: BionicWineRuntimeOption
        val assetId: VmAssetId
        when {
            isArm64Ec || (hasArm64Arch && !hasExplicitX64 && isProton) -> {
                track = RuntimeTrack.PROTON_ARM64EC
                slot = BionicWineRuntimeOption.PROTON_11_ARM64EC
                assetId = VmAssetId.PROTON_11_ARM64EC_ROOTFS
            }
            isProton -> {
                track = RuntimeTrack.PROTON_VANILLA
                slot = if (isProton11) BionicWineRuntimeOption.PROTON_11_X64 else BionicWineRuntimeOption.PROTON_9_0
                assetId = if (isProton11) VmAssetId.PROTON_11_X86_64_ROOTFS else VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
            }
            lowHint.contains("wine") -> {
                track = RuntimeTrack.VANILLA_WINE
                slot = BionicWineRuntimeOption.VANILLA_WINE
                assetId = VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
            }
            else -> return
        }

        val cleanBase = fileName
            .removeSuffix(".wcp.xz")
            .removeSuffix(".wcp.zst")
            .removeSuffix(".wcp.gz")
            .removeSuffix(".wcp")
            .replace('_', ' ')
            .trim()
        val versionLabel = if (cleanBase.isNotBlank()) cleanBase else displayHint.ifBlank { slot.label }

        out.putIfAbsent(
            downloadUrl,
            WineProtonReleaseOption(
                id = "${track.id}:${cleanBase.lowercase()}",
                track = track,
                targetSlot = slot,
                assetId = assetId,
                versionLabel = versionLabel,
                fileName = fileName,
                sourceRepo = sourceRepo,
                downloadUrl = downloadUrl,
                sizeBytes = sizeBytes,
                publishedAt = publishedAt
            )
        )
    }

    internal fun extractMajorMinorSortKey(label: String): Int {
        val m = Regex("""(\d{1,2})\.(\d{1,2})""").find(label)
        if (m != null) {
            val major = m.groupValues[1].toIntOrNull() ?: 0
            val minor = m.groupValues[2].toIntOrNull() ?: 0
            return major * 100 + minor
        }
        val single = Regex("""\b(9|10|11|12)\b""").find(label)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return single * 100
    }

    internal fun normalizeSeriesKey(release: WineProtonReleaseOption): String {
        val stripped = release.versionLabel
            .lowercase()
            .replace(Regex("""[-_.\s]*(20\d{2}[-_.]?\d{2}[-_.]?\d{2})"""), "")
            .replace(Regex("""[-_.\s]*(nightly|daily|snapshot|ci|git)[-_.\s]*[0-9a-f]*"""), "")
            .replace(Regex("""[-_.]g?[0-9a-f]{7,10}\b"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '_', '.')
        return stripped.ifBlank { release.versionLabel.lowercase().trim() }
    }

    fun slotBadgeLabel(slot: BionicWineRuntimeOption): String = when (slot) {
        BionicWineRuntimeOption.VANILLA_WINE -> "Vanilla Wine slot"
        BionicWineRuntimeOption.PROTON_9_0 -> "Proton 10 / 9.0 slot"
        BionicWineRuntimeOption.PROTON_11_X64 -> "Proton 11 x64 slot"
        BionicWineRuntimeOption.PROTON_11_ARM64EC -> "Proton 11 ARM64EC slot"
    }

    /**
     * Groups repetitive daily/nightly snapshot builds under the latest build of each series
     * so the Version Picker stays scannable while still letting users expand older snapshots.
     */
    fun groupTrackReleases(
        releases: List<WineProtonReleaseOption>,
        track: RuntimeTrack,
        slotFilter: BionicWineRuntimeOption? = null
    ): List<GroupedReleaseSeries> {
        val trackReleases = releases.filter {
            it.track == track && (slotFilter == null || it.targetSlot == slotFilter)
        }
        if (trackReleases.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<WineProtonReleaseOption>>()
        for (rel in trackReleases) {
            val key = "${rel.track.id}:${normalizeSeriesKey(rel)}"
            grouped.getOrPut(key) { mutableListOf() }.add(rel)
        }
        return grouped.entries.map { (key, list) ->
            val ordered = list.sortedWith(
                compareByDescending<WineProtonReleaseOption> { it.isRecommended }
                    .thenByDescending { extractMajorMinorSortKey(it.versionLabel) }
                    .thenByDescending { it.publishedAt }
            )
            GroupedReleaseSeries(
                seriesKey = key,
                latest = ordered.first(),
                olderBuilds = ordered.drop(1)
            )
        }.sortedWith(
            compareByDescending<GroupedReleaseSeries> { it.latest.isRecommended }
                .thenByDescending { extractMajorMinorSortKey(it.latest.versionLabel) }
                .thenByDescending { it.latest.publishedAt }
        )
    }

    /**
     * Generates a complete, device-tailored Guided Setup plan strictly from real probed
     * hardware specifications ([hostSpecs] and [hwProfile]) and the user's [goal].
     */
    fun buildGuidedSetupPlan(
        hostSpecs: HostSystemSpecs,
        hwProfile: UniversalCompatibilityMatrix.HostHardwareProfile,
        goal: GuidedWorkloadGoal
    ): GuidedSetupPlan {
        val totalRamMb = hostSpecs.totalRamMb.coerceAtLeast(2048)
        val cores = hostSpecs.cpuCoreCount.coerceAtLeast(4)
        val isFlagshipRam = totalRamMb >= 10_000
        val isMidRam = totalRamMb in 6_000..9_999
        val isLowRam = totalRamMb < 6_000
        val isAdrenoTurnip = hwProfile.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.ADRENO_TURNIP || hostSpecs.adrenoTurnipDetected
        val isMali = hwProfile.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.MALI_IMMORTALIS_VK11
        val isXclipse = hwProfile.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.XCLIPSE_RDNA
        val isSoftwareOrPowerVr = hwProfile.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.POWERVR_OR_SOFTWARE
        val is16Kb = hwProfile.is16KbPageKernel
        val is39BitVa = hwProfile.virtualAddressBits <= 39

        val deviceTitle = listOf(hostSpecs.deviceManufacturer, hostSpecs.deviceModel)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "Android ARM64 Device" }

        val tierLabel = when {
            isAdrenoTurnip && isFlagshipRam && !is39BitVa -> "Flagship Snapdragon / Adreno Tier"
            (isAdrenoTurnip || isXclipse) && !isLowRam -> "High-Performance Vulkan 1.3 Tier"
            isMali && !isLowRam -> "Mali / Immortalis Vulkan 1.1 Tier"
            isLowRam -> "Memory-Constrained Efficiency Tier"
            else -> "Standard ARM64 Compatibility Tier"
        }

        // 1. Choose optimal Runtime Track & Slot from live hardware + goal
        val (recTrack, recSlot, recAsset) = when (goal) {
            GuidedWorkloadGoal.WINDOWS_APPS -> Triple(
                RuntimeTrack.VANILLA_WINE,
                BionicWineRuntimeOption.VANILLA_WINE,
                VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
            )
            GuidedWorkloadGoal.CLASSIC_RETRO_32BIT -> Triple(
                RuntimeTrack.PROTON_VANILLA,
                BionicWineRuntimeOption.PROTON_9_0,
                VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
            )
            GuidedWorkloadGoal.PC_GAMING_DX9_TO_DX12 -> {
                if (!is16Kb && !is39BitVa && cores >= 8 && totalRamMb >= 7_000) {
                    Triple(
                        RuntimeTrack.PROTON_ARM64EC,
                        BionicWineRuntimeOption.PROTON_11_ARM64EC,
                        VmAssetId.PROTON_11_ARM64EC_ROOTFS
                    )
                } else {
                    Triple(
                        RuntimeTrack.PROTON_VANILLA,
                        BionicWineRuntimeOption.PROTON_11_X64,
                        VmAssetId.PROTON_11_X86_64_ROOTFS
                    )
                }
            }
            GuidedWorkloadGoal.BALANCED_ALL_ROUND -> {
                when {
                    isLowRam -> Triple(
                        RuntimeTrack.VANILLA_WINE,
                        BionicWineRuntimeOption.VANILLA_WINE,
                        VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
                    )
                    isAdrenoTurnip && !is16Kb && !is39BitVa && cores >= 8 -> Triple(
                        RuntimeTrack.PROTON_ARM64EC,
                        BionicWineRuntimeOption.PROTON_11_ARM64EC,
                        VmAssetId.PROTON_11_ARM64EC_ROOTFS
                    )
                    else -> Triple(
                        RuntimeTrack.PROTON_VANILLA,
                        BionicWineRuntimeOption.PROTON_11_X64,
                        VmAssetId.PROTON_11_X86_64_ROOTFS
                    )
                }
            }
        }

        // 2. Choose optimal DX graphics wrapper from GPU tier + Vulkan API level
        val recDxWrapper = when {
            isSoftwareOrPowerVr -> WineDxWrapperOption.WINED3D_OPENGL
            goal == GuidedWorkloadGoal.CLASSIC_RETRO_32BIT && (isAdrenoTurnip || isXclipse || isMali) ->
                if (isMali) WineDxWrapperOption.DXVK_SAREK else WineDxWrapperOption.DXVK_STANDARD
            isMali -> WineDxWrapperOption.DXVK_SAREK
            isAdrenoTurnip && hwProfile.isVulkan13OrHigher -> WineDxWrapperOption.DXVK_GPLASYNC
            isXclipse && hwProfile.isVulkan13OrHigher -> WineDxWrapperOption.DXVK_STANDARD
            hwProfile.isVulkan13OrHigher -> WineDxWrapperOption.DXVK_STANDARD
            else -> WineDxWrapperOption.WINED3D_OPENGL
        }

        // 3. Choose translator & Box64 safety preset from Kernel Page Size & VA Width
        val recTranslator = when {
            recTrack == RuntimeTrack.PROTON_ARM64EC -> "FEXCore ARM64EC Native"
            is16Kb -> "Bionic Box64 (16KB Page-Safe)"
            else -> "Bionic Box64 Dynarec"
        }
        val recBox64Preset = when {
            is16Kb || is39BitVa -> WinlatorBox64Preset.STABILITY
            goal == GuidedWorkloadGoal.CLASSIC_RETRO_32BIT -> WinlatorBox64Preset.COMPATIBILITY
            goal == GuidedWorkloadGoal.PC_GAMING_DX9_TO_DX12 && isFlagshipRam -> WinlatorBox64Preset.PERFORMANCE
            else -> WinlatorBox64Preset.INTERMEDIATE
        }

        // 4. Safe RAM, CPU core & resolution allocation based on real device RAM/cores
        val recRamMb = when {
            isFlagshipRam -> 6144
            isMidRam -> 4096
            totalRamMb >= 4096 -> 2560
            else -> 1536
        }.coerceAtMost((totalRamMb * 0.55f).toInt().coerceAtLeast(1024))

        val recCpuCores = (cores - 2).coerceIn(2, 8)

        val recResolution = when {
            isLowRam || isSoftwareOrPowerVr -> "1024x600"
            isMali || isMidRam -> "1280x720"
            isAdrenoTurnip && isFlagshipRam && goal == GuidedWorkloadGoal.WINDOWS_APPS -> "1600x900"
            else -> "1280x720"
        }

        // 5. Three-tier downloads: Required (mandatory to boot), Recommended (device-matched), Optional (extras)
        val requiredList = mutableListOf<SetupDownloadItem>()
        val recommendedList = mutableListOf<SetupDownloadItem>()
        val optionalList = mutableListOf<SetupDownloadItem>()
        val usedIds = HashSet<VmAssetId>()

        fun addDownload(target: MutableList<SetupDownloadItem>, id: VmAssetId, tier: SetupDownloadTier, reason: String) {
            if (usedIds.add(id)) {
                target.add(SetupDownloadItem(assetId = id, tier = tier, reason = reason))
            }
        }

        // Required Downloads (minimum needed to boot Wine/Proton cleanly)
        addDownload(
            requiredList,
            recAsset,
            SetupDownloadTier.REQUIRED,
            "Core ${recSlot.label} runtime required to launch Windows executables"
        )
        addDownload(
            requiredList,
            VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64,
            SetupDownloadTier.REQUIRED,
            "Android Bionic ARM64 X11, FreeType, Fontconfig & TLS shared libraries"
        )
        if (recTrack == RuntimeTrack.PROTON_ARM64EC) {
            addDownload(
                requiredList,
                VmAssetId.FEX_EMU_ARM64_BINARY,
                SetupDownloadTier.REQUIRED,
                "FEXCore ARM64EC translator required for native ARM64 Proton execution"
            )
            addDownload(
                requiredList,
                VmAssetId.FEXCORE_ARM64EC_DLL_PACK,
                SetupDownloadTier.REQUIRED,
                "FEXCore ARM64EC & WoW64 PE DLLs (libarm64ecfex.dll / libwow64fex.dll) for Proton ARM64EC"
            )
        } else {
            addDownload(
                requiredList,
                VmAssetId.BOX64_ARM64_BINARY,
                SetupDownloadTier.REQUIRED,
                "Android Bionic Box64 dynarec required to translate x86_64 Windows/Wine code"
            )
        }

        // Recommended Downloads (tailored to exact GPU, Vulkan level & chosen goal)
        when (recDxWrapper) {
            WineDxWrapperOption.DXVK_GPLASYNC -> {
                addDownload(
                    recommendedList,
                    VmAssetId.DXVK_GPLASYNC_PACK,
                    SetupDownloadTier.RECOMMENDED,
                    "Async DirectX 8–11 to Vulkan 1.3 translator — eliminates shader stutter on Adreno"
                )
            }
            WineDxWrapperOption.DXVK_STANDARD -> {
                addDownload(
                    recommendedList,
                    VmAssetId.DXVK_VULKAN_D3D_PACK,
                    SetupDownloadTier.RECOMMENDED,
                    "DirectX 9/10/11 Vulkan hardware acceleration matched to Vulkan ${hwProfile.vulkanApiVersion}"
                )
            }
            WineDxWrapperOption.DXVK_SAREK -> {
                addDownload(
                    recommendedList,
                    VmAssetId.DXVK_SAREK_PACK,
                    SetupDownloadTier.RECOMMENDED,
                    "Vulkan 1.1 DXVK-Sarek tailored for Mali / Immortalis GPUs"
                )
            }
            else -> Unit
        }
        val isAdreno8xx = hwProfile.gpuRenderer.contains("810") ||
            hwProfile.gpuRenderer.contains("825") ||
            hwProfile.gpuRenderer.contains("830") ||
            hwProfile.gpuRenderer.contains("840") ||
            hwProfile.gpuRenderer.contains("850") ||
            hwProfile.gpuRenderer.contains("a8", ignoreCase = true)
        if (isAdreno8xx) {
            addDownload(
                recommendedList,
                VmAssetId.TURNIP_A8XX_ADRENO_PACK,
                SetupDownloadTier.RECOMMENDED,
                "Dedicated Mesa Turnip A8xx Vulkan .so driver tuned for Adreno 8xx / Snapdragon 8 Elite"
            )
        } else if (isAdrenoTurnip) {
            addDownload(
                recommendedList,
                VmAssetId.TURNIP_MESA_VK_PACK,
                SetupDownloadTier.RECOMMENDED,
                "Mesa Freedreno Turnip Vulkan ICD for maximum Adreno GPU compatibility"
            )
        }
        if (goal == GuidedWorkloadGoal.PC_GAMING_DX9_TO_DX12 && hwProfile.isVulkan13OrHigher) {
            addDownload(
                recommendedList,
                VmAssetId.VKD3D_PROTON_DX12,
                SetupDownloadTier.RECOMMENDED,
                "DirectX 12 to Vulkan 1.3 translation layer for modern PC games"
            )
        }
        if (goal == GuidedWorkloadGoal.CLASSIC_RETRO_32BIT) {
            addDownload(
                recommendedList,
                VmAssetId.D7VK_PACK,
                SetupDownloadTier.RECOMMENDED,
                "DirectX 1–7 to Vulkan wrapper for classic Windows games"
            )
            addDownload(
                recommendedList,
                VmAssetId.D8VK_CNC_DDRAW_PACK,
                SetupDownloadTier.RECOMMENDED,
                "DirectDraw / D3D8 compatibility DLLs for retro titles"
            )
        }
        if (goal == GuidedWorkloadGoal.WINDOWS_APPS || goal == GuidedWorkloadGoal.BALANCED_ALL_ROUND) {
            addDownload(
                recommendedList,
                VmAssetId.WINE_MONO_PACKAGE,
                SetupDownloadTier.RECOMMENDED,
                ".NET Framework runtime needed by C# / WPF Windows apps & installers"
            )
            addDownload(
                recommendedList,
                VmAssetId.WINE_CORE_FONTS_PACK,
                SetupDownloadTier.RECOMMENDED,
                "Liberation Core Fonts for crisp Windows UI, Office & browser typography"
            )
        }

        // Optional Downloads (extra runtimes, codecs, legacy helpers & alternate translators)
        addDownload(
            optionalList,
            VmAssetId.WINE_MONO_PACKAGE,
            SetupDownloadTier.OPTIONAL,
            ".NET Framework compatibility for C# launchers, mod managers & utilities"
        )
        addDownload(
            optionalList,
            VmAssetId.WINE_GECKO_PACKAGE,
            SetupDownloadTier.OPTIONAL,
            "Embedded 64-bit HTML/MSHTML engine for Windows installers & launchers"
        )
        addDownload(
            optionalList,
            VmAssetId.WINE_GECKO_X86_PACKAGE,
            SetupDownloadTier.OPTIONAL,
            "Embedded 32-bit HTML/MSHTML engine for 32-bit WoW64 installers & older apps"
        )
        addDownload(
            optionalList,
            VmAssetId.WINE_CORE_FONTS_PACK,
            SetupDownloadTier.OPTIONAL,
            "Metric-compatible Windows core fonts (Arial, Times, Courier equivalents)"
        )
        addDownload(
            optionalList,
            VmAssetId.FEXCORE_ARM64EC_DLL_PACK,
            SetupDownloadTier.OPTIONAL,
            "FEXCore ARM64EC / WoW64 DLL pack for native ARM64EC Proton containers"
        )
        addDownload(
            optionalList,
            VmAssetId.TURNIP_A8XX_ADRENO_PACK,
            SetupDownloadTier.OPTIONAL,
            "Mesa Turnip A8xx Vulkan .so driver for Snapdragon 8 Elite / Adreno 8xx GPUs"
        )
        addDownload(
            optionalList,
            VmAssetId.GSTREAMER_CODECS_AMD64,
            SetupDownloadTier.OPTIONAL,
            "Multimedia audio/video codecs for in-game cutscenes & media players"
        )
        addDownload(
            optionalList,
            VmAssetId.FAUDIO_OPENAL_PACK,
            SetupDownloadTier.OPTIONAL,
            "FAudio & OpenAL DLLs for XAudio2 / 3D positional game audio"
        )
        if (hwProfile.isVulkan13OrHigher) {
            addDownload(
                optionalList,
                VmAssetId.VKD3D_PROTON_DX12,
                SetupDownloadTier.OPTIONAL,
                "DirectX 12 to Vulkan layer (add if you plan to run DX12 apps/games)"
            )
        }
        addDownload(
            optionalList,
            VmAssetId.D7VK_PACK,
            SetupDownloadTier.OPTIONAL,
            "DirectX 1–7 Vulkan accelerator for older 2000s Windows titles"
        )
        addDownload(
            optionalList,
            VmAssetId.D8VK_CNC_DDRAW_PACK,
            SetupDownloadTier.OPTIONAL,
            "DirectDraw / DirectX 8 fixes for classic 2D & 3D software"
        )
        addDownload(
            optionalList,
            VmAssetId.DXVK_NVAPI_PACK,
            SetupDownloadTier.OPTIONAL,
            "NVAPI shim for games checking NVIDIA GPU extensions"
        )
        addDownload(
            optionalList,
            VmAssetId.ZINK_MESA_GL_PACK,
            SetupDownloadTier.OPTIONAL,
            "OpenGL-over-Vulkan (Zink) acceleration for OpenGL Windows apps"
        )
        addDownload(
            optionalList,
            VmAssetId.BOX86_ARM32_WOW64_BINARY,
            SetupDownloadTier.OPTIONAL,
            "Legacy 32-bit ARM helper for older 32-bit x86 workloads"
        )

        val assets = requiredList.map { it.assetId } + recommendedList.map { it.assetId }

        val specRows = listOf(
            DeviceSpecSummaryRow(
                label = "CPU & Cores",
                value = "${hostSpecs.socLabel.ifBlank { hostSpecs.supportedAbis.firstOrNull() ?: "ARM64" }} • $cores cores",
                statusTag = "Allocating $recCpuCores cores",
                isOptimal = cores >= 6
            ),
            DeviceSpecSummaryRow(
                label = "Host Memory",
                value = "${totalRamMb / 1024} GB RAM (${hostSpecs.availableRamMb} MB free)",
                statusTag = "Target ${recRamMb} MB",
                isOptimal = !isLowRam
            ),
            DeviceSpecSummaryRow(
                label = "GPU & Vulkan",
                value = "${hwProfile.gpuRenderer} • Vulkan ${hwProfile.vulkanApiVersion}",
                statusTag = hwProfile.gpuTier.label,
                isOptimal = hwProfile.isVulkan13OrHigher
            ),
            DeviceSpecSummaryRow(
                label = "Kernel Memory",
                value = "${hwProfile.pageSizeBytes / 1024}KB pages • ${hwProfile.virtualAddressBits}-bit VA",
                statusTag = if (is16Kb) "16KB Guard Active" else if (is39BitVa) "39-bit VA Guard" else "48-bit Standard",
                isOptimal = !is16Kb && !is39BitVa
            ),
            DeviceSpecSummaryRow(
                label = "Virtualization",
                value = if (hwProfile.hasKvmDevice) "/dev/kvm Hardware Accel" else "Userspace Box64/FEX + Headless TCG",
                statusTag = if (hwProfile.hasKvmDevice) "KVM Ready" else "Userspace Ready",
                isOptimal = true
            )
        )

        val rationale = buildList {
            add("Selected ${recSlot.label} for ${goal.title} on $deviceTitle.")
            when {
                isAdrenoTurnip && hwProfile.isVulkan13OrHigher ->
                    add("Adreno + Vulkan ${hwProfile.vulkanApiVersion} detected: enabled ${recDxWrapper.label} + Turnip ICD for smooth DX9–DX12 acceleration.")
                isMali ->
                    add("Mali/Immortalis GPU detected: selected DXVK-Sarek (Vulkan 1.1) instead of DXVK 2.x to avoid Vulkan 1.3 shader crashes.")
                isSoftwareOrPowerVr ->
                    add("Limited Vulkan hardware detected: forced WineD3D OpenGL safe rendering to prevent black screens.")
                else ->
                    add("Using ${recDxWrapper.label} matched to Vulkan ${hwProfile.vulkanApiVersion}.")
            }
            if (is16Kb) {
                add("16KB kernel page size detected: enabled Box64 MMAP32=0 + aligned atomics to prevent SIGBUS crashes.")
            } else if (is39BitVa) {
                add("39-bit virtual address kernel detected: clamped Box64 memory maps and JVM heap to prevent mmap failures.")
            } else if (recTrack == RuntimeTrack.PROTON_ARM64EC) {
                add("48-bit VA + $cores ARM64 cores detected: Proton 11 ARM64EC + FEXCore unlocks native ARM64 Wine speed.")
            }
            add("Allocated ${recRamMb} MB RAM, $recCpuCores vCPUs, and $recResolution display scale based on your ${totalRamMb} MB host memory.")
        }

        return GuidedSetupPlan(
            goal = goal,
            deviceTitle = deviceTitle,
            tierLabel = tierLabel,
            summaryHeadline = "${recSlot.label} • ${recDxWrapper.label} • $recResolution",
            specRows = specRows,
            recommendedTrack = recTrack,
            recommendedSlot = recSlot,
            recommendedRuntimeAsset = recAsset,
            recommendedDxWrapper = recDxWrapper,
            recommendedTranslator = recTranslator,
            recommendedBox64Preset = recBox64Preset,
            recommendedRamMb = recRamMb,
            recommendedCpuCores = recCpuCores,
            recommendedResolution = recResolution,
            enable16KbPageSafety = is16Kb,
            enable39BitVaGuard = is39BitVa,
            requiredAssets = assets.toList(),
            requiredDownloads = requiredList,
            recommendedDownloads = recommendedList,
            optionalDownloads = optionalList,
            rationaleBullets = rationale
        )
    }

    fun isSlotInstalled(context: Context, slot: BionicWineRuntimeOption): Boolean =
        Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, slot)
}
