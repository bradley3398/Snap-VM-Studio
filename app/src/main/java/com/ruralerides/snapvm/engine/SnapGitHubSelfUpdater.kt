package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * 1-tap verified GitHub Release self-updater for GitHub Releases / Obtainium builds.
 *
 * Security invariants:
 * - Hardcoded HTTPS allowlist: api.github.com, github.com, objects.githubusercontent.com.
 * - Downloads APK and SHA256SUMS.txt using atomic .part writes inside cacheDir/updates/.
 * - Computes real SHA-256 of the downloaded APK and strictly ABORTS + DELETES the file
 *   whenever SHA256SUMS.txt is missing, lacks an entry for the APK, or mismatches.
 */
object SnapGitHubSelfUpdater {

    const val RELEASES_LATEST_URL = "https://api.github.com/repos/bradley3398/Snap-VM-Studio/releases/latest"
    const val ANDROID_16_17_SIDELOAD_NOTE =
        "Android 16/17 note: If system installer blocks sideloading an updated APK, allow 'Install unknown apps' " +
            "for SnapVM Studio, or install via Obtainium / Shizuku / ADB."

    val ALLOWED_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com"
    )

    private const val MAX_APK_BYTES = 512L * 1024L * 1024L
    private const val MAX_SUMS_BYTES = 128L * 1024L
    private const val MAX_JSON_BYTES = 2L * 1024L * 1024L

    data class ReleaseAsset(
        val name: String,
        val downloadUrl: String,
        val sizeBytes: Long
    )

    data class UpdateCheckResult(
        val ok: Boolean,
        val updateAvailable: Boolean = false,
        val currentVersion: String,
        val latestVersion: String = "",
        val releaseNotes: String = "",
        val apkAsset: ReleaseAsset? = null,
        val shaSumsAsset: ReleaseAsset? = null,
        val error: String? = null
    )

    data class VerifiedDownloadResult(
        val ok: Boolean,
        val apkFile: File? = null,
        val sha256Hex: String? = null,
        val error: String? = null
    )

    fun isAllowedHttpsUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        if (uri.userInfo != null) return false
        return host in ALLOWED_HOSTS
    }

    /**
     * Pure-JVM semver comparator. Strips leading 'v'/'V' and pre-release suffixes
     * so "v80.1.0" > "79.0.0" and "79.0.0" == "v79.0.0".
     */
    fun isNewerVersion(current: String, latest: String): Boolean {
        val cur = parseVersionParts(current)
        val lat = parseVersionParts(latest)
        val maxLen = maxOf(cur.size, lat.size)
        for (i in 0 until maxLen) {
            val c = cur.getOrElse(i) { 0 }
            val l = lat.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
        if (cleaned.isEmpty()) return listOf(0)
        return cleaned.split('.').map { part ->
            part.takeWhile { it in '0'..'9' }.toIntOrNull() ?: 0
        }
    }

    fun selectApkAssetForAbi(assets: List<ReleaseAsset>, preferredAbi: String): ReleaseAsset? {
        val apks = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && isAllowedHttpsUrl(it.downloadUrl)
        }
        if (apks.isEmpty()) return null
        val abiLower = preferredAbi.lowercase(Locale.US)
        val abiMatch = apks.firstOrNull { it.name.lowercase(Locale.US).contains(abiLower) }
        if (abiMatch != null) return abiMatch
        val universal = apks.firstOrNull {
            val n = it.name.lowercase(Locale.US)
            n.contains("universal") || (!n.contains("x86_64") && !n.contains("armeabi"))
        }
        return universal ?: apks.first()
    }

    /**
     * Parses GNU-style `SHA256SUMS.txt` (`<64-hex>  <filename>` or `<64-hex> *<filename>`)
     * and verifies strict case-insensitive equality for the target APK filename.
     */
    fun verifySha256AgainstManifest(
        fileName: String,
        actualSha256Hex: String,
        manifestText: String?
    ): Pair<Boolean, String> {
        if (manifestText.isNullOrBlank()) return false to "missing_sha256sums"
        val actual = actualSha256Hex.trim().lowercase(Locale.US)
        if (actual.length != 64 || !actual.all { it in '0'..'9' || it in 'a'..'f' }) {
            return false to "invalid_actual_sha256"
        }
        val expectedHash = parseExpectedSha256(fileName, manifestText)
            ?: return false to "sha256_entry_missing"
        return if (expectedHash == actual) {
            true to "sha256_verified"
        } else {
            false to "sha256_mismatch"
        }
    }

    fun parseExpectedSha256(fileName: String, manifestText: String): String? {
        val targetBase = File(fileName).name
        for (line in manifestText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val m = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$").matchEntire(trimmed) ?: continue
            val hash = m.groupValues[1].lowercase(Locale.US)
            val entryName = File(m.groupValues[2].trim()).name
            if (entryName.equals(targetBase, ignoreCase = true)) {
                return hash
            }
        }
        return null
    }

    fun sha256HexOfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun checkLatestRelease(
        currentVersion: String,
        preferredAbi: String = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
    ): UpdateCheckResult {
        if (!isAllowedHttpsUrl(RELEASES_LATEST_URL)) {
            return UpdateCheckResult(false, currentVersion = currentVersion, error = "url_rejected")
        }
        return runCatching {
            val conn = openAllowlistedConnection(RELEASES_LATEST_URL, "application/vnd.github+json")
            try {
                if (conn.responseCode !in 200..299) {
                    return@runCatching UpdateCheckResult(
                        false,
                        currentVersion = currentVersion,
                        error = "github_http_${conn.responseCode}"
                    )
                }
                val bytes = readBounded(conn, MAX_JSON_BYTES)
                val obj = JSONObject(String(bytes, Charsets.UTF_8))
                val tag = obj.optString("tag_name", "").trim()
                val notes = obj.optString("body", "").take(2000)
                val assetsArr = obj.optJSONArray("assets")
                val assets = mutableListOf<ReleaseAsset>()
                if (assetsArr != null) {
                    for (i in 0 until assetsArr.length()) {
                        val a = assetsArr.getJSONObject(i)
                        assets.add(
                            ReleaseAsset(
                                name = a.optString("name", ""),
                                downloadUrl = a.optString("browser_download_url", ""),
                                sizeBytes = a.optLong("size", 0L)
                            )
                        )
                    }
                }
                val apk = selectApkAssetForAbi(assets, preferredAbi)
                val sums = assets.firstOrNull {
                    it.name.equals("SHA256SUMS.txt", ignoreCase = true) && isAllowedHttpsUrl(it.downloadUrl)
                }
                val isNewer = tag.isNotBlank() && isNewerVersion(currentVersion, tag)
                if (isNewer) lastUpdateAvailable = true
                UpdateCheckResult(
                    ok = true,
                    updateAvailable = isNewer,
                    currentVersion = currentVersion,
                    latestVersion = tag,
                    releaseNotes = notes,
                    apkAsset = apk,
                    shaSumsAsset = sums
                )
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            UpdateCheckResult(false, currentVersion = currentVersion, error = it.message ?: "update_check_failed")
        }
    }

    fun downloadAndVerifyUpdate(
        context: Context,
        apkAsset: ReleaseAsset,
        shaSumsAsset: ReleaseAsset?,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): VerifiedDownloadResult {
        if (shaSumsAsset == null || !isAllowedHttpsUrl(shaSumsAsset.downloadUrl)) {
            return VerifiedDownloadResult(false, error = "missing_sha256sums")
        }
        if (!isAllowedHttpsUrl(apkAsset.downloadUrl)) {
            return VerifiedDownloadResult(false, error = "apk_url_not_allowlisted")
        }
        val safeName = apkAsset.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (!safeName.endsWith(".apk", ignoreCase = true)) {
            return VerifiedDownloadResult(false, error = "invalid_apk_filename")
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val finalApk = File(updatesDir, safeName)
        val partApk = File(updatesDir, "$safeName.part")
        if (partApk.exists()) partApk.delete()

        return runCatching {
            val sumsConn = openAllowlistedConnection(shaSumsAsset.downloadUrl, "text/plain")
            val sumsText = try {
                if (sumsConn.responseCode !in 200..299) {
                    return@runCatching VerifiedDownloadResult(false, error = "sha256sums_http_${sumsConn.responseCode}")
                }
                String(readBounded(sumsConn, MAX_SUMS_BYTES), Charsets.UTF_8)
            } finally {
                sumsConn.disconnect()
            }

            if (parseExpectedSha256(apkAsset.name, sumsText) == null) {
                return@runCatching VerifiedDownloadResult(false, error = "sha256_entry_missing")
            }

            val apkConn = openAllowlistedConnection(apkAsset.downloadUrl, "application/vnd.android.package-archive")
            try {
                if (apkConn.responseCode !in 200..299) {
                    return@runCatching VerifiedDownloadResult(false, error = "apk_http_${apkConn.responseCode}")
                }
                val expectedLen = apkConn.contentLengthLong.takeIf { it > 0L } ?: apkAsset.sizeBytes
                if (expectedLen > MAX_APK_BYTES) {
                    return@runCatching VerifiedDownloadResult(false, error = "apk_too_large")
                }
                apkConn.inputStream.use { input ->
                    FileOutputStream(partApk).use { out ->
                        val buf = ByteArray(16 * 1024)
                        var got = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            got += n
                            if (got > MAX_APK_BYTES) {
                                partApk.delete()
                                return@runCatching VerifiedDownloadResult(false, error = "apk_exceeded_limit")
                            }
                            out.write(buf, 0, n)
                            onProgress(got, expectedLen)
                        }
                        out.flush()
                    }
                }
            } finally {
                apkConn.disconnect()
            }

            val actualHash = sha256HexOfFile(partApk)
            val (ok, reason) = verifySha256AgainstManifest(apkAsset.name, actualHash, sumsText)
            if (!ok) {
                partApk.delete()
                if (finalApk.exists()) finalApk.delete()
                return@runCatching VerifiedDownloadResult(false, error = reason)
            }
            if (finalApk.exists()) finalApk.delete()
            if (!partApk.renameTo(finalApk)) {
                partApk.copyTo(finalApk, overwrite = true)
                partApk.delete()
            }
            VerifiedDownloadResult(true, apkFile = finalApk, sha256Hex = actualHash)
        }.getOrElse {
            if (partApk.exists()) partApk.delete()
            if (finalApk.exists()) finalApk.delete()
            VerifiedDownloadResult(false, error = it.message ?: "download_verify_failed")
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else true

    fun launchInstallVerifiedApk(context: Context, apkFile: File): Pair<Boolean, String> {
        if (!canRequestPackageInstalls(context)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(settingsIntent) }
            }
            return false to "allow_unknown_sources_first"
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "installer_opened"
        }.getOrElse {
            false to (it.message ?: "install_intent_failed")
        }
    }

    private fun openAllowlistedConnection(url: String, accept: String): HttpURLConnection {
        var current = url
        repeat(4) {
            if (!isAllowedHttpsUrl(current)) {
                throw SecurityException("Redirect/URL host not allowlisted: $current")
            }
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "SnapVM-Studio-Updater")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (loc.isBlank()) throw IllegalStateException("Redirect missing Location header")
                current = loc
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun readBounded(conn: HttpURLConnection, maxBytes: Long): ByteArray {
        conn.inputStream.use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) throw IllegalStateException("Response exceeded cap")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    @Volatile
    var lastUpdateAvailable: Boolean = false
        internal set
}
