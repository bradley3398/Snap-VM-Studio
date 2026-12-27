package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.TimeUnit

/**
 * Non-destructive native container Mesa overlay manager for SnapLinux PRoot containers.
 *
 * Extracts verified ARM64 container Mesa builds strictly under `/opt/` inside the guest rootfs
 * so distro package manager files (`apt`, `pacman`, `dnf`, `apk`) are NEVER overwritten:
 *  - **Adreno 660 / 7xx / 8xx (`/opt/mesa-freedreno`):** Live releases from
 *    `lfdevs/mesa-for-android-container` matching the active distro (`debian_trixie_arm64`,
 *    `ubuntu_noble_arm64`, `fedora_43_arm64`/`fedora_44_arm64`, `archlinux_arm64`,
 *    `alpine_3.24_arm64`/`alpine_3.25_arm64`). When present and `/dev/kgsl-3d0` is readable,
 *    runs directly with `MESA_LOADER_DRIVER_OVERRIDE=kgsl` (zero VirGL overhead).
 *  - **Mali / Immortalis opt-in (`/opt/mesa-panvk`):** Experimental opt-in overlay for devices
 *    with accessible `/dev/mali0` using `kbase` + `PANVK_MERGE_SUBMIT=1` (never selects desktop
 *    `panfrost_icd.json` without `/dev/dri/renderD128`; keeps VirGL + ANGLE as the stable default).
 */
object SnapLinuxNativeMesaOverlayEngine {

    const val FREEDRENO_OPT_SUBDIR = "opt/mesa-freedreno"
    const val PANVK_OPT_SUBDIR = "opt/mesa-panvk"
    const val MARKER_FILENAME = ".snapvm-mesa-overlay"

    const val LFDEVS_RELEASES_API =
        "https://api.github.com/repos/lfdevs/mesa-for-android-container/releases?per_page=10"

    enum class OverlayKind(val id: String, val optRelPath: String, val label: String) {
        ADRENO_FREEDRENO("freedreno", FREEDRENO_OPT_SUBDIR, "Adreno KGSL Mesa (/opt/mesa-freedreno)"),
        MALI_PANVK("panvk", PANVK_OPT_SUBDIR, "Mali PanVK Experimental (/opt/mesa-panvk)")
    }

    data class ResolvedOverlayAsset(
        val releaseTag: String,
        val assetName: String,
        val downloadUrl: String,
        val sizeBytes: Long
    )

    data class OverlayInstallResult(
        val success: Boolean,
        val kind: OverlayKind,
        val releaseTag: String?,
        val extractedEntries: Int,
        val message: String
    )

    private val httpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun freedrenoDir(distroRoot: File): File = File(distroRoot, FREEDRENO_OPT_SUBDIR)
    fun panvkDir(distroRoot: File): File = File(distroRoot, PANVK_OPT_SUBDIR)

    fun isFreedrenoOverlayInstalled(distroRoot: File): Boolean =
        File(freedrenoDir(distroRoot), MARKER_FILENAME).isFile ||
            hasOverlaySharedLibs(freedrenoDir(distroRoot))

    fun isPanvkOverlayInstalled(distroRoot: File): Boolean =
        File(panvkDir(distroRoot), MARKER_FILENAME).isFile ||
            hasOverlaySharedLibs(panvkDir(distroRoot))

    fun readInstalledTag(distroRoot: File, kind: OverlayKind): String? {
        val marker = File(File(distroRoot, kind.optRelPath), MARKER_FILENAME)
        if (!marker.isFile) return null
        return runCatching { marker.readText(Charsets.UTF_8).trim().ifBlank { null } }.getOrNull()
    }

    private fun hasOverlaySharedLibs(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return dir.walkTopDown().maxDepth(5).any {
            it.isFile && (it.name.endsWith(".so") || it.name.contains(".so."))
        }
    }

    /**
     * Maps SnapLinux distro IDs to ordered preferred ARM64 asset suffixes published by
     * `lfdevs/mesa-for-android-container`.
     */
    fun assetSuffixesForDistro(distroId: String): List<String> = when (distroId.lowercase()) {
        "debian_13", "debian_trixie" -> listOf("_debian_trixie_arm64.tar.gz", "_debian_testing_arm64.tar.gz")
        "debian_12", "debian_bookworm" -> listOf("_debian_trixie_arm64.tar.gz", "_debian_bookworm_arm64.tar.gz")
        "ubuntu_24_04", "ubuntu_noble" -> listOf("_ubuntu_noble_arm64.tar.gz", "_ubuntu_resolute_arm64.tar.gz")
        "ubuntu_26_04", "ubuntu_resolute" -> listOf("_ubuntu_resolute_arm64.tar.gz", "_ubuntu_noble_arm64.tar.gz")
        "kali_rolling", "kali" -> listOf("_debian_testing_arm64.tar.gz", "_debian_trixie_arm64.tar.gz")
        "fedora_41", "fedora_43", "fedora_44", "fedora" -> listOf("_fedora_44_arm64.tar.gz", "_fedora_43_arm64.tar.gz")
        "arch_linux", "arch" -> listOf("_archlinux_arm64.tar", "_archlinux_arm64.tar.gz")
        "alpine_3_21", "alpine_3_24", "alpine_3_25", "alpine" -> listOf("_alpine_3.25_arm64.tar.gz", "_alpine_3.24_arm64.tar.gz")
        else -> listOf("_debian_trixie_arm64.tar.gz", "_ubuntu_noble_arm64.tar.gz")
    }

    /**
     * Parses a GitHub Releases JSON array from `lfdevs/mesa-for-android-container` and selects
     * the newest matching ARM64 asset for [distroId] & [kind], ignoring `amd64` / `x86_64` releases.
     */
    internal fun selectAssetFromReleasesJson(
        releasesJson: String,
        distroId: String,
        kind: OverlayKind = OverlayKind.ADRENO_FREEDRENO
    ): ResolvedOverlayAsset? {
        val releases = runCatching { JSONArray(releasesJson) }.getOrNull() ?: return null
        val suffixes = assetSuffixesForDistro(distroId)
        for (i in 0 until releases.length()) {
            val rel = releases.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val tag = rel.optString("tag_name", "")
            val lowTag = tag.lowercase()
            if (lowTag.contains("amd64") || lowTag.contains("x86_64")) continue
            val tagMatches = when (kind) {
                OverlayKind.ADRENO_FREEDRENO -> lowTag.startsWith("mesa-")
                OverlayKind.MALI_PANVK -> lowTag.contains("panvk") && !lowTag.contains("amd64")
            }
            if (!tagMatches) continue
            val assets = rel.optJSONArray("assets") ?: continue
            for (suffix in suffixes) {
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    val name = asset.optString("name", "")
                    val url = asset.optString("browser_download_url", "")
                    if (name.endsWith(suffix, ignoreCase = true) && url.startsWith("https://")) {
                        return ResolvedOverlayAsset(
                            releaseTag = tag,
                            assetName = name,
                            downloadUrl = url,
                            sizeBytes = asset.optLong("size", 0L)
                        )
                    }
                }
            }
        }
        return null
    }

    /**
     * Queries live GitHub Releases API for `lfdevs/mesa-for-android-container` to resolve the latest
     * matching ARM64 container Mesa archive for [distroId].
     */
    suspend fun resolveLatestReleaseAsset(
        distroId: String,
        kind: OverlayKind = OverlayKind.ADRENO_FREEDRENO
    ): ResolvedOverlayAsset? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(LFDEVS_RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SnapVM-Studio")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val body = resp.body?.string().orEmpty()
            selectAssetFromReleasesJson(body, distroId, kind)
        }
    }

    /**
     * Downloads and extracts a live container Mesa overlay non-destructively into `<distroRoot>/opt/...`.
     */
    suspend fun downloadAndInstallOverlay(
        distroRoot: File,
        distroId: String,
        cacheDir: File,
        kind: OverlayKind = OverlayKind.ADRENO_FREEDRENO,
        onProgress: (String) -> Unit = {}
    ): OverlayInstallResult = withContext(Dispatchers.IO) {
        onProgress("Querying live lfdevs/mesa-for-android-container releases for $distroId…")
        val asset = resolveLatestReleaseAsset(distroId, kind)
            ?: return@withContext OverlayInstallResult(
                success = false,
                kind = kind,
                releaseTag = null,
                extractedEntries = 0,
                message = if (kind == OverlayKind.MALI_PANVK) {
                    "No ARM64 PanVK release asset found upstream yet — VirGL + ANGLE remains active."
                } else {
                    "Could not resolve an ARM64 Mesa release asset for $distroId (check internet connectivity)."
                }
            )

        val dlDir = File(cacheDir, "mesa_overlays").apply { mkdirs() }
        val archiveFile = File(dlDir, asset.assetName)
        onProgress("Downloading ${asset.assetName} (${asset.releaseTag})…")
        val req = Request.Builder()
            .url(asset.downloadUrl)
            .header("User-Agent", "SnapVM-Studio")
            .build()
        val downloaded = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val bodyStream = resp.body?.byteStream() ?: error("Empty response body")
                FileOutputStream(archiveFile).use { out ->
                    bodyStream.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            true
        }.getOrElse { err ->
            return@withContext OverlayInstallResult(
                success = false,
                kind = kind,
                releaseTag = asset.releaseTag,
                extractedEntries = 0,
                message = "Download failed (${asset.assetName}): ${err.message}"
            )
        }
        if (!downloaded || !archiveFile.isFile || archiveFile.length() < 4096L) {
            return@withContext OverlayInstallResult(
                success = false,
                kind = kind,
                releaseTag = asset.releaseTag,
                extractedEntries = 0,
                message = "Downloaded archive appears truncated (${archiveFile.length()} bytes)."
            )
        }

        val targetOptDir = File(distroRoot, kind.optRelPath)
        onProgress("Extracting non-destructively into /${kind.optRelPath}…")
        val extracted = runCatching {
            if (targetOptDir.exists()) RootfsSafeIo.deleteDirectoryNoFollow(targetOptDir)
            targetOptDir.mkdirs()
            extractTarNonDestructively(archiveFile, targetOptDir)
        }.getOrElse { err ->
            return@withContext OverlayInstallResult(
                success = false,
                kind = kind,
                releaseTag = asset.releaseTag,
                extractedEntries = 0,
                message = "Extraction failed: ${err.message}"
            )
        }
        runCatching { archiveFile.delete() }
        File(targetOptDir, MARKER_FILENAME).writeText(
            "${asset.releaseTag}\n${asset.assetName}\n",
            Charsets.UTF_8
        )
        OverlayInstallResult(
            success = true,
            kind = kind,
            releaseTag = asset.releaseTag,
            extractedEntries = extracted,
            message = "Installed ${kind.label} (${asset.releaseTag}, $extracted files) without modifying distro packages."
        )
    }

    private fun extractTarNonDestructively(archiveFile: File, destDir: File): Int {
        val canonicalDest = destDir.canonicalPath
        val isGz = archiveFile.name.endsWith(".gz", ignoreCase = true) ||
            archiveFile.name.endsWith(".tgz", ignoreCase = true)
        var count = 0
        FileInputStream(archiveFile).use { fis ->
            val buffered = BufferedInputStream(fis, 64 * 1024)
            val stream = if (isGz) GzipCompressorInputStream(buffered) else buffered
            TarArchiveInputStream(stream).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    val cleanName = entry.name.trimStart('/', '.').replace("//", "/")
                    if (cleanName.isNotEmpty() && !cleanName.contains("..")) {
                        val outFile = File(destDir, cleanName)
                        val outCanonical = runCatching { outFile.parentFile?.canonicalPath }.getOrNull()
                        if (outCanonical == null || outCanonical.startsWith(canonicalDest)) {
                            when {
                                entry.isDirectory -> outFile.mkdirs()
                                entry.isSymbolicLink -> {
                                    outFile.parentFile?.mkdirs()
                                    runCatching { Files.deleteIfExists(outFile.toPath()) }
                                    runCatching {
                                        Files.createSymbolicLink(outFile.toPath(), Paths.get(entry.linkName))
                                    }
                                    count++
                                }
                                entry.isFile -> {
                                    outFile.parentFile?.mkdirs()
                                    runCatching { Files.deleteIfExists(outFile.toPath()) }
                                    FileOutputStream(outFile).use { out ->
                                        tar.copyTo(out)
                                    }
                                    if ((entry.mode and 0x49) != 0) {
                                        outFile.setExecutable(true, false)
                                    }
                                    count++
                                }
                            }
                        }
                    }
                    entry = tar.nextEntry
                }
            }
        }
        return count
    }

    /**
     * Generates non-destructive POSIX shell setup lines for `/opt/mesa-freedreno` (Adreno KGSL)
     * or opt-in `/opt/mesa-panvk` (Mali `/dev/mali0` kbase) inside `generateDesktopSessionScript`.
     */
    fun generateGuestOverlayExports(
        isAdrenoGpu: Boolean,
        isMaliGpu: Boolean,
        disableDri3PresentWaitFence: Boolean = false,
        enableExperimentalMaliPanvk: Boolean = false
    ): String = buildString {
        append("# Non-destructive /opt Mesa driver overlay helpers (never overwrite distro /usr/lib)\n")
        append("_snap_apply_opt_mesa_paths() {\n")
        append("    _base=\"\$1\"\n")
        append("    _lib_add=\"\"\n")
        append("    for _ld in \"\$_base/usr/lib/aarch64-linux-gnu\" \"\$_base/usr/lib64\" \"\$_base/usr/lib\" \"\$_base/lib/aarch64-linux-gnu\" \"\$_base/lib\"; do\n")
        append("        if [ -d \"\$_ld\" ]; then _lib_add=\"\${_lib_add:+\$_lib_add:}\$_ld\"; fi\n")
        append("    done\n")
        append("    if [ -n \"\$_lib_add\" ]; then export LD_LIBRARY_PATH=\"\$_lib_add\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}\"; fi\n")
        append("    for _dd in \"\$_base/usr/lib/aarch64-linux-gnu/dri\" \"\$_base/usr/lib64/dri\" \"\$_base/usr/lib/dri\"; do\n")
        append("        if [ -d \"\$_dd\" ]; then export LIBGL_DRIVERS_PATH=\"\$_dd\"; export GBM_BACKENDS_PATH=\"\$_dd\"; break; fi\n")
        append("    done\n")
        append("}\n")
        if (isAdrenoGpu) {
            append("_SNAP_OPT_FREEDRENO=0\n")
            append("if [ -d /opt/mesa-freedreno ] && [ -r /dev/kgsl-3d0 ]; then\n")
            append("    if [ -f /opt/mesa-freedreno/$MARKER_FILENAME ] || ls /opt/mesa-freedreno/usr/lib*/dri/*kgsl* /opt/mesa-freedreno/usr/lib*/*/*freedreno* /opt/mesa-freedreno/usr/lib*/libvulkan_freedreno.so >/dev/null 2>&1; then\n")
            append("        _SNAP_OPT_FREEDRENO=1\n")
            append("    fi\n")
            append("fi\n")
            if (disableDri3PresentWaitFence) {
                append("export MESA_DRI3_DISABLE_PRESENT_WAIT_FENCE=\"1\"\n")
            }
        }
        if (isMaliGpu && enableExperimentalMaliPanvk) {
            append("_SNAP_OPT_PANVK=0\n")
            append("if [ -d /opt/mesa-panvk ] && [ -r /dev/mali0 ]; then\n")
            append("    if [ -f /opt/mesa-panvk/$MARKER_FILENAME ] || ls /opt/mesa-panvk/usr/lib*/libvulkan_panfrost.so /opt/mesa-panvk/usr/lib*/*/libvulkan_panfrost.so >/dev/null 2>&1; then\n")
            append("        _SNAP_OPT_PANVK=1\n")
            append("    fi\n")
            append("fi\n")
        }
    }
}
