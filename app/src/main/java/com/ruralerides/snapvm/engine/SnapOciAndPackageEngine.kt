package com.ruralerides.snapvm.engine

import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Locale

/**
 * Section 3: Rootless Docker Hub / OCI Registry v2 Image Puller + Visual Package & Mirror Manager.
 *
 * - Pure Kotlin OCI Registry v2 client (anonymous bearer token auth, `linux/arm64` manifest selection,
 *   streaming gzip layer download with MB/s progress).
 * - `.wh.*` whiteout and `.wh..wh..opq` opaque-directory aware tar extractor STRICTLY jailed inside
 *   `<rootfs>` via [RootfsSafeIo] (rejecting `../` path traversal and escaping symlinks).
 * - Offline/live installed package parser (`var/lib/dpkg/status` / `lib/apk/db/installed`) and
 *   parallel HTTP mirror speed tester writing fastest mirror safely via [RootfsSafeIo].
 */
object SnapOciAndPackageEngine {

    data class CuratedOciImage(
        val id: String,
        val displayName: String,
        val reference: String,
        val distroFamily: String,
        val notes: String
    )

    data class ParsedOciRef(
        val registryHost: String,
        val repository: String,
        val tag: String,
        val normalizedRef: String
    )

    data class OciManifestDigest(
        val mediaType: String,
        val digest: String,
        val architecture: String,
        val os: String
    )

    data class OciPullProgress(
        val stage: String,
        val layerIndex: Int,
        val layerCount: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedMbPerSec: Float
    )

    data class InstalledPackageEntry(
        val name: String,
        val version: String,
        val architecture: String,
        val summary: String,
        val source: String
    )

    data class MirrorCandidate(
        val id: String,
        val label: String,
        val url: String,
        val distroFamily: String
    )

    data class MirrorPingResult(
        val mirror: MirrorCandidate,
        val latencyMs: Long,
        val reachable: Boolean
    )

    val CURATED_ARM64_IMAGES: List<CuratedOciImage> = listOf(
        CuratedOciImage("debian_trixie", "Debian 13 (Trixie)", "docker.io/library/debian:trixie", "debian", "Flagship APT glibc ARM64 base"),
        CuratedOciImage("ubuntu_2604", "Ubuntu 26.04 LTS", "docker.io/library/ubuntu:26.04", "ubuntu", "Latest Ubuntu ARM64 image"),
        CuratedOciImage("ubuntu_2404", "Ubuntu 24.04 LTS", "docker.io/library/ubuntu:24.04", "ubuntu", "Stable Ubuntu Noble ARM64"),
        CuratedOciImage("alpine_latest", "Alpine Linux", "docker.io/library/alpine:latest", "alpine", "Ultra-fast ~5 MB musl ARM64"),
        CuratedOciImage("kali_rolling", "Kali Linux Rolling", "docker.io/kalilinux/kali-rolling:latest", "debian", "Security & pentest ARM64 base"),
        CuratedOciImage("fedora_latest", "Fedora Latest", "docker.io/library/fedora:latest", "fedora", "RPM/DNF ARM64 base"),
        CuratedOciImage("python_312", "Python 3.12 Slim", "docker.io/library/python:3.12-slim", "debian", "Ready for Data Science & APIs"),
        CuratedOciImage("node_22", "Node.js 22 Bookworm", "docker.io/library/node:22-bookworm", "debian", "Ready for Vite/Next/Full-Stack"),
        CuratedOciImage("arch_linux", "Arch Linux ARM64", "docker.io/archlinux/archlinux:latest", "arch", "Rolling Pacman container")
    )

    val OFFICIAL_MIRRORS: List<MirrorCandidate> = listOf(
        MirrorCandidate("deb_official", "Debian Global CDN", "https://deb.debian.org/debian", "debian"),
        MirrorCandidate("deb_us", "Debian US Mirror", "https://ftp.us.debian.org/debian", "debian"),
        MirrorCandidate("deb_kernel", "Kernel.org Debian", "https://mirrors.edge.kernel.org/debian", "debian"),
        MirrorCandidate("ubu_ports", "Ubuntu Ports Official", "https://ports.ubuntu.com/ubuntu-ports", "ubuntu"),
        MirrorCandidate("ubu_kernel", "Kernel.org Ubuntu Ports", "https://mirrors.edge.kernel.org/ubuntu-ports", "ubuntu"),
        MirrorCandidate("alp_official", "Alpine Global CDN", "https://dl-cdn.alpinelinux.org/alpine", "alpine"),
        MirrorCandidate("alp_leaseweb", "Alpine Leaseweb", "https://mirror.leaseweb.com/alpine", "alpine")
    )

    /**
     * Parses any public OCI reference (`debian:trixie`, `kalilinux/kali-rolling`,
     * `ghcr.io/owner/repo:v1`, `docker.io/library/ubuntu:24.04`).
     */
    fun parseOciReference(raw: String): ParsedOciRef {
        val trimmed = raw.trim().removePrefix("oci://").removePrefix("https://").removePrefix("http://")
        require(trimmed.isNotBlank()) { "OCI image reference must not be blank." }
        val lastColon = trimmed.lastIndexOf(':')
        val lastSlash = trimmed.lastIndexOf('/')
        val hasTag = lastColon > lastSlash
        val withoutTag = if (hasTag) trimmed.substring(0, lastColon) else trimmed
        val tag = if (hasTag) trimmed.substring(lastColon + 1).ifBlank { "latest" } else "latest"

        val parts = withoutTag.split('/').filter { it.isNotBlank() }
        val firstIsRegistry = parts.size >= 2 && (parts[0].contains('.') || parts[0].contains(':') || parts[0] == "localhost")
        val registryHost = if (firstIsRegistry) {
            if (parts[0] == "docker.io" || parts[0] == "index.docker.io") "registry-1.docker.io" else parts[0]
        } else {
            "registry-1.docker.io"
        }
        val repoParts = if (firstIsRegistry) parts.drop(1) else parts
        val repository = when {
            repoParts.isEmpty() -> throw IllegalArgumentException("Missing repository in OCI ref '$raw'")
            repoParts.size == 1 && registryHost == "registry-1.docker.io" -> "library/${repoParts[0]}"
            else -> repoParts.joinToString("/")
        }
        return ParsedOciRef(
            registryHost = registryHost,
            repository = repository,
            tag = tag,
            normalizedRef = "$registryHost/$repository:$tag"
        )
    }

    /**
     * Parses an OCI v2 manifest list JSON and selects the best `linux/arm64` (`v8` preferred) digest.
     */
    fun selectArm64ManifestDigest(manifestListJson: String): OciManifestDigest? {
        val root = JSONObject(manifestListJson)
        val manifests = root.optJSONArray("manifests") ?: return null
        var fallbackArm64: OciManifestDigest? = null
        for (i in 0 until manifests.length()) {
            val item = manifests.optJSONObject(i) ?: continue
            val platform = item.optJSONObject("platform") ?: continue
            val os = platform.optString("os")
            val arch = platform.optString("architecture")
            val variant = platform.optString("variant")
            val digest = item.optString("digest")
            val mediaType = item.optString("mediaType")
            if (os.equals("linux", ignoreCase = true) &&
                (arch.equals("arm64", ignoreCase = true) || arch.equals("aarch64", ignoreCase = true)) &&
                digest.isNotBlank()
            ) {
                val entry = OciManifestDigest(mediaType = mediaType, digest = digest, architecture = arch, os = os)
                if (variant.isBlank() || variant.equals("v8", ignoreCase = true)) {
                    return entry
                }
                fallbackArm64 = entry
            }
        }
        return fallbackArm64
    }

    /**
     * Parses `WWW-Authenticate: Bearer realm="...",service="...",scope="..."` headers.
     */
    fun parseBearerChallenge(header: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        Regex("""(\w+)="([^"]*)"""").findAll(header).forEach { m ->
            out[m.groupValues[1].lowercase(Locale.ROOT)] = m.groupValues[2]
        }
        return out
    }

    /**
     * Pulls an ARM64 OCI image directly into [rootfsDir] on `Dispatchers.IO`.
     */
    suspend fun pullAndExtractOciImage(
        imageRef: String,
        rootfsDir: File,
        cacheDir: File,
        onProgress: (OciPullProgress) -> Unit = {},
        onLog: (String) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val ref = parseOciReference(imageRef)
            onLog("[OCI] Resolving ${ref.normalizedRef} (linux/arm64)...")
            val manifestUrl = "https://${ref.registryHost}/v2/${ref.repository}/manifests/${ref.tag}"
            val acceptList = listOf(
                "application/vnd.oci.image.index.v1+json",
                "application/vnd.docker.distribution.manifest.list.v2+json",
                "application/vnd.oci.image.manifest.v1+json",
                "application/vnd.docker.distribution.manifest.v2+json"
            ).joinToString(", ")

            var token: String? = fetchAnonymousBearerToken(manifestUrl, acceptList)
            val topManifestText = httpGetTextWithToken(manifestUrl, acceptList, token)
            val topJson = JSONObject(topManifestText)

            val imageManifestJson = if (topJson.has("manifests")) {
                val chosen = selectArm64ManifestDigest(topManifestText)
                    ?: return@withContext Result.failure(IllegalStateException("No linux/arm64 manifest found in ${ref.normalizedRef}"))
                onLog("[OCI] Selected linux/${chosen.architecture} manifest ${chosen.digest.take(19)}...")
                val singleUrl = "https://${ref.registryHost}/v2/${ref.repository}/manifests/${chosen.digest}"
                val singleAccept = "application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json"
                if (token == null) token = fetchAnonymousBearerToken(singleUrl, singleAccept)
                JSONObject(httpGetTextWithToken(singleUrl, singleAccept, token))
            } else {
                topJson
            }

            val layers = imageManifestJson.optJSONArray("layers")
                ?: return@withContext Result.failure(IllegalStateException("OCI manifest contains no layers."))

            val layerCache = File(cacheDir, "oci_layers").apply { mkdirs() }
            rootfsDir.mkdirs()

            for (i in 0 until layers.length()) {
                val layer = layers.getJSONObject(i)
                val digest = layer.getString("digest")
                val size = layer.optLong("size", 0L)
                val blobUrl = "https://${ref.registryHost}/v2/${ref.repository}/blobs/$digest"
                val blobFile = File(layerCache, digest.replace(":", "_") + ".layer.tar.gz")
                if (!blobFile.isFile || (size > 0L && blobFile.length() != size)) {
                    val startMs = System.currentTimeMillis()
                    onLog("[OCI] Downloading layer ${i + 1}/${layers.length()} (${size / 1024} KB)...")
                    downloadBlobStreaming(blobUrl, token, blobFile) { done ->
                        val sec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000f
                        val mbps = (done / (1024f * 1024f)) / sec
                        onProgress(OciPullProgress("Downloading layer ${i + 1}/${layers.length()}", i + 1, layers.length(), done, size, mbps))
                    }
                }
                onProgress(OciPullProgress("Extracting layer ${i + 1}/${layers.length()}", i + 1, layers.length(), size, size, 0f))
                FileInputStream(blobFile).use { fis ->
                    extractOciTarLayerStream(fis, rootfsDir, isGzipped = true)
                }
            }

            // Guarantee guest runtime essentials inside pulled OCI rootfs
            RootfsSafeIo.safeWriteRootfsText(rootfsDir, "etc/hosts", "127.0.0.1 localhost\n::1 localhost ip6-localhost\n")
            RootfsSafeIo.safeWriteRootfsText(rootfsDir, "etc/resolv.conf", "nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
            RootfsSafeIo.safeWriteRootfsText(rootfsDir, "usr/sbin/policy-rc.d", "#!/bin/sh\nexit 101\n", executable = true)
            RootfsSafeIo.safeWriteRootfsText(
                rootfsDir,
                "etc/apt/apt.conf.d/99snap-proot",
                "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\nDPkg::Options { \"--force-confold\"; };\n"
            )
            onLog("[OCI] Extracted ${layers.length()} layer(s) cleanly into ${rootfsDir.name}.")
            Result.success(rootfsDir)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Extracts an OCI/Docker tar layer stream strictly jailed inside [rootfsDir] with full
     * `.wh.<name>` deletion whiteout and `.wh..wh..opq` opaque-directory handling.
     * Rejects any `../` traversal entry or symlink escaping [rootfsDir].
     */
    fun extractOciTarLayerStream(
        rawStream: InputStream,
        rootfsDir: File,
        isGzipped: Boolean = false
    ) {
        val normRoot = rootfsDir.toPath().toAbsolutePath().normalize()
        Files.createDirectories(normRoot)
        val buffered = BufferedInputStream(rawStream, 65536)
        val tarSource = if (isGzipped) GzipCompressorInputStream(buffered) else buffered
        TarArchiveInputStream(tarSource).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val rawName = entry.name.replace('\\', '/').trimStart('/')
                if (rawName.isBlank() || rawName == ".") continue
                // Strictly reject absolute/traversal segments BEFORE touching disk
                val segments = rawName.split('/')
                if (segments.any { it == ".." }) {
                    throw SecurityException("Rejected unsafe path traversal entry in OCI layer: ${entry.name}")
                }
                val cleanRel = segments.filter { it.isNotEmpty() && it != "." }.joinToString("/")
                if (cleanRel.isBlank()) continue

                val fileName = cleanRel.substringAfterLast('/')
                val parentRel = if (cleanRel.contains('/')) cleanRel.substringBeforeLast('/') else ""
                val parentDir = if (parentRel.isEmpty()) normRoot.toFile() else RootfsSafeIo.resolveInsideRootfs(rootfsDir, parentRel)

                // Handle OCI opaque directory whiteout (.wh..wh..opq)
                if (fileName == ".wh..wh..opq") {
                    parentDir.listFiles()?.forEach { child ->
                        RootfsSafeIo.deleteDirectoryNoFollow(child)
                    }
                    continue
                }
                // Handle OCI entry whiteout (.wh.<target>)
                if (fileName.startsWith(".wh.")) {
                    val targetName = fileName.removePrefix(".wh.")
                    if (targetName.isNotEmpty() && targetName != "." && targetName != "..") {
                        val victim = File(parentDir, targetName)
                        if (victim.toPath().toAbsolutePath().normalize().startsWith(normRoot)) {
                            RootfsSafeIo.deleteDirectoryNoFollow(victim)
                        }
                    }
                    continue
                }

                val targetFile = RootfsSafeIo.resolveInsideRootfs(rootfsDir, cleanRel)
                val normTarget = targetFile.toPath().toAbsolutePath().normalize()
                if (!normTarget.startsWith(normRoot)) {
                    throw SecurityException("OCI layer entry escaped rootfs jail: ${entry.name}")
                }

                when {
                    entry.isDirectory -> {
                        if (Files.isSymbolicLink(normTarget)) {
                            RootfsSafeIo.unlinkQuietly(normTarget)
                        }
                        Files.createDirectories(normTarget)
                    }
                    entry.isSymbolicLink -> {
                        RootfsSafeIo.prepareFileForOverwrite(targetFile)
                        RootfsSafeIo.createSymlinkSafe(entry.linkName, targetFile)
                    }
                    entry.isLink -> {
                        val linkRel = entry.linkName.trimStart('/')
                        if (linkRel.split('/').none { it == ".." }) {
                            val linkTarget = RootfsSafeIo.resolveInsideRootfs(rootfsDir, linkRel)
                            if (linkTarget.isFile) {
                                RootfsSafeIo.prepareFileForOverwrite(targetFile)
                                runCatching { Files.createLink(normTarget, linkTarget.toPath()) }
                                    .onFailure {
                                        targetFile.parentFile?.mkdirs()
                                        linkTarget.copyTo(targetFile, overwrite = true)
                                    }
                            }
                        }
                    }
                    entry.isFile -> {
                        RootfsSafeIo.prepareFileForOverwrite(targetFile)
                        targetFile.parentFile?.mkdirs()
                        FileOutputStream(targetFile).use { out ->
                            val buf = ByteArray(32768)
                            while (true) {
                                val n = tar.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                            }
                            out.flush()
                        }
                        val mode = entry.mode and 0xFFF
                        if (mode > 0) {
                            runCatching { Os.chmod(targetFile.absolutePath, mode) }
                        }
                    }
                }
            }
        }
    }

    /**
     * Parses installed packages straight from `<rootfs>` without booting PRoot:
     * supports Debian/Ubuntu (`var/lib/dpkg/status`) and Alpine (`lib/apk/db/installed`).
     */
    fun readInstalledPackagesOffline(rootfsDir: File): List<InstalledPackageEntry> {
        val dpkgStatus = File(rootfsDir, "var/lib/dpkg/status")
        if (dpkgStatus.isFile) {
            return parseDpkgStatus(dpkgStatus)
        }
        val apkDb = File(rootfsDir, "lib/apk/db/installed")
        if (apkDb.isFile) {
            return parseApkInstalledDb(apkDb)
        }
        return emptyList()
    }

    fun parseDpkgStatus(statusFile: File): List<InstalledPackageEntry> {
        val text = runCatching { statusFile.readText(Charsets.UTF_8) }.getOrDefault("")
        if (text.isBlank()) return emptyList()
        return text.split("\n\n").mapNotNull { block ->
            var pkg = ""
            var ver = ""
            var arch = ""
            var desc = ""
            var installed = false
            block.lineSequence().forEach { line ->
                when {
                    line.startsWith("Package:") -> pkg = line.substringAfter(':').trim()
                    line.startsWith("Version:") -> ver = line.substringAfter(':').trim()
                    line.startsWith("Architecture:") -> arch = line.substringAfter(':').trim()
                    line.startsWith("Description:") -> desc = line.substringAfter(':').trim()
                    line.startsWith("Status:") && line.contains("installed") -> installed = true
                }
            }
            if (installed && pkg.isNotBlank()) {
                InstalledPackageEntry(pkg, ver, arch, desc, "dpkg")
            } else null
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    fun parseApkInstalledDb(dbFile: File): List<InstalledPackageEntry> {
        val text = runCatching { dbFile.readText(Charsets.UTF_8) }.getOrDefault("")
        if (text.isBlank()) return emptyList()
        return text.split("\n\n").mapNotNull { block ->
            var pkg = ""
            var ver = ""
            var arch = ""
            var desc = ""
            block.lineSequence().forEach { line ->
                when {
                    line.startsWith("P:") -> pkg = line.substringAfter(':').trim()
                    line.startsWith("V:") -> ver = line.substringAfter(':').trim()
                    line.startsWith("A:") -> arch = line.substringAfter(':').trim()
                    line.startsWith("T:") -> desc = line.substringAfter(':').trim()
                }
            }
            if (pkg.isNotBlank()) InstalledPackageEntry(pkg, ver, arch, desc, "apk") else null
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    /**
     * Tests official mirrors for [distroFamily] in parallel on `Dispatchers.IO` and sorts fastest first.
     */
    suspend fun benchmarkMirrors(distroFamily: String): List<MirrorPingResult> = coroutineScope {
        val filtered = OFFICIAL_MIRRORS.filter { it.distroFamily.equals(distroFamily, ignoreCase = true) }
            .ifEmpty { OFFICIAL_MIRRORS }
        filtered.map { mirror ->
            async(Dispatchers.IO) {
                val start = System.currentTimeMillis()
                val ok = runCatching {
                    val conn = (URL(mirror.url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        connectTimeout = 3500
                        readTimeout = 3500
                        instanceFollowRedirects = true
                    }
                    try {
                        val code = conn.responseCode
                        code in 200..404
                    } finally {
                        conn.disconnect()
                    }
                }.getOrDefault(false)
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                MirrorPingResult(mirror = mirror, latencyMs = if (ok) latency else Long.MAX_VALUE, reachable = ok)
            }
        }.awaitAll().sortedBy { it.latencyMs }
    }

    /**
     * Writes the selected fastest mirror atomically inside `<rootfs>/etc/apt/sources.list`
     * or `<rootfs>/etc/apk/repositories` using [RootfsSafeIo].
     */
    fun applyMirror(rootfsDir: File, mirror: MirrorCandidate): File = when (mirror.distroFamily) {
        "alpine" -> RootfsSafeIo.safeWriteRootfsText(
            rootfsDir,
            "etc/apk/repositories",
            "${mirror.url}/latest-stable/main\n${mirror.url}/latest-stable/community\n"
        )
        "ubuntu" -> RootfsSafeIo.safeWriteRootfsText(
            rootfsDir,
            "etc/apt/sources.list",
            "deb ${mirror.url} noble main restricted universe multiverse\n" +
                "deb ${mirror.url} noble-updates main restricted universe multiverse\n" +
                "deb ${mirror.url} noble-security main restricted universe multiverse\n"
        )
        else -> RootfsSafeIo.safeWriteRootfsText(
            rootfsDir,
            "etc/apt/sources.list",
            "deb ${mirror.url} trixie main contrib non-free non-free-firmware\n" +
                "deb ${mirror.url} trixie-updates main contrib non-free non-free-firmware\n" +
                "deb https://security.debian.org/debian-security trixie-security main contrib non-free non-free-firmware\n"
        )
    }

    private fun fetchAnonymousBearerToken(urlStr: String, accept: String): String? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", accept)
            connectTimeout = 8000
            readTimeout = 8000
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_UNAUTHORIZED) return@runCatching null
            val challenge = conn.getHeaderField("WWW-Authenticate") ?: return@runCatching null
            val params = parseBearerChallenge(challenge)
            val realm = params["realm"] ?: return@runCatching null
            val q = buildList {
                params["service"]?.let { add("service=${java.net.URLEncoder.encode(it, "UTF-8")}") }
                params["scope"]?.let { add("scope=${java.net.URLEncoder.encode(it, "UTF-8")}") }
            }.joinToString("&")
            val tokenUrl = if (q.isNotEmpty()) "$realm?$q" else realm
            val tConn = (URL(tokenUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
            }
            try {
                val json = JSONObject(tConn.inputStream.bufferedReader().readText())
                json.optString("token").ifBlank { json.optString("access_token").ifBlank { null } }
            } finally {
                tConn.disconnect()
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun httpGetTextWithToken(urlStr: String, accept: String, token: String?): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", accept)
            if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("OCI HTTP $code from $urlStr")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadBlobStreaming(
        urlStr: String,
        token: String?,
        dest: File,
        onBytes: (Long) -> Unit
    ) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, ".${dest.name}.part")
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
            connectTimeout = 15000
            readTimeout = 60000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("OCI blob HTTP $code from $urlStr")
            }
            var total = 0L
            conn.inputStream.use { inp ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(32768)
                    var lastEmit = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total - lastEmit >= 128L * 1024L) {
                            lastEmit = total
                            onBytes(total)
                        }
                    }
                    out.flush()
                }
            }
            onBytes(total)
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        } finally {
            conn.disconnect()
        }
    }

    // =========================================================================
    // OFFLINE LOCAL PACKAGE (.deb / .apk / .pkg.tar.zst / .rpm) INSTALLER
    // =========================================================================

    fun stageOfflinePackageIntoRootfs(
        rootfsDir: File,
        sourceFileName: String,
        inputStream: java.io.InputStream
    ): File {
        val cleanName = sourceFileName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^a-zA-Z0-9._+-]"), "_")
            .ifBlank { "package.deb" }
        val target = RootfsSafeIo.resolveInsideRootfs(rootfsDir, "tmp/snap_offline_pkg/$cleanName")
        RootfsSafeIo.prepareFileForOverwrite(target)
        target.parentFile?.mkdirs()
        target.outputStream().use { out -> inputStream.copyTo(out) }
        return target
    }

    fun buildOfflinePackageInstallCommand(
        guestAbsolutePath: String,
        distroFamily: String
    ): String {
        val safePath = guestAbsolutePath.replace("'", "'\"'\"'")
        val low = guestAbsolutePath.lowercase(Locale.ROOT)
        return when {
            low.endsWith(".deb") -> "dpkg -i '$safePath' || apt-get install -f -y"
            low.endsWith(".apk") || distroFamily.equals("alpine", true) -> "apk add --allow-untrusted '$safePath'"
            low.endsWith(".pkg.tar.zst") || low.endsWith(".pkg.tar.xz") || distroFamily.equals("arch", true) ->
                "pacman -U --noconfirm '$safePath'"
            low.endsWith(".rpm") || distroFamily.equals("fedora", true) ->
                "rpm -Uvh --nodeps '$safePath' || dnf install -y '$safePath'"
            else -> "dpkg -i '$safePath'"
        }
    }
}
