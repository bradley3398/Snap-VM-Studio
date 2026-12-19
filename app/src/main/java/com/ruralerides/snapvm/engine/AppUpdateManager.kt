package com.ruralerides.snapvm.engine

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.BuildConfig
import com.ruralerides.snapvm.R
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AppUpdateUiState(
    val installedVersionName: String = BuildConfig.VERSION_NAME,
    val installedVersionCode: Int = BuildConfig.VERSION_CODE,
    val checking: Boolean = false,
    val checkedAtEpochMs: Long = 0L,
    val updateAvailable: Boolean = false,
    val latestTag: String? = null,
    val latestReleaseName: String? = null,
    val publishedAtIso: String? = null,
    val releaseNotes: String? = null,
    val releasePageUrl: String = AppUpdateManager.GITHUB_LATEST_RELEASE_URL,
    val apkAssetName: String? = null,
    val apkAssetSizeBytes: Long = 0L,
    val apkDownloadUrl: String? = null,
    val repoStars: Int? = null,
    val repoForks: Int? = null,
    val repoIsPublic: Boolean? = null,
    val statusMessage: String = "Ready to check live GitHub Releases (bradley3398/Snap-VM-Studio)",
    val errorMessage: String? = null
)

/**
 * Live GitHub Releases App Update Checker & Android Notification Manager for SnapVM Studio.
 * Queries real GitHub REST API endpoints for `bradley3398/Snap-VM-Studio` (zero mock data) and opens
 * official GitHub Releases in the browser (100% Google Play compliant — no REQUEST_INSTALL_PACKAGES).
 */
object AppUpdateManager {

    const val GITHUB_OWNER = "bradley3398"
    const val GITHUB_REPO = "Snap-VM-Studio"
    const val GITHUB_REPO_SLUG = "$GITHUB_OWNER/$GITHUB_REPO"
    const val GITHUB_REPO_URL = "https://github.com/$GITHUB_REPO_SLUG"
    const val GITHUB_RELEASES_URL = "$GITHUB_REPO_URL/releases"
    const val GITHUB_LATEST_RELEASE_URL = "$GITHUB_REPO_URL/releases/latest"
    const val OFFICIAL_WEBSITE_URL = "https://$GITHUB_OWNER.github.io/$GITHUB_REPO/"

    const val API_REPO_URL = "https://api.github.com/repos/$GITHUB_REPO_SLUG"
    const val API_LATEST_RELEASE_URL = "$API_REPO_URL/releases/latest"
    const val API_RELEASES_LIST_URL = "$API_REPO_URL/releases?per_page=1"

    const val UPDATE_CHANNEL_ID = "snapvm_app_updates"
    const val UPDATE_NOTIFICATION_ID = 9401

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun initialState(): AppUpdateUiState = AppUpdateUiState(
        installedVersionName = BuildConfig.VERSION_NAME,
        installedVersionCode = BuildConfig.VERSION_CODE
    )

    /**
     * Parses numeric version tokens from a GitHub release tag (e.g. `v28.0`, `27.1.2`, `v28`)
     * and returns true if [remoteTag] is strictly newer than [installedVersionName] / [installedVersionCode].
     */
    fun isRemoteVersionNewer(
        remoteTag: String?,
        installedVersionName: String,
        installedVersionCode: Int
    ): Boolean {
        val remoteParts = parseVersionParts(remoteTag)
        if (remoteParts.isEmpty()) return false
        val localParts = parseVersionParts(installedVersionName).ifEmpty { listOf(installedVersionCode) }
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    internal fun parseVersionParts(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        val match = Regex("""(\d+(?:\.\d+)*)""").find(trimmed) ?: return emptyList()
        return match.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
    }

    fun checkLatestRelease(
        installedVersionName: String = BuildConfig.VERSION_NAME,
        installedVersionCode: Int = BuildConfig.VERSION_CODE
    ): AppUpdateUiState {
        val now = System.currentTimeMillis()
        var repoStars: Int? = null
        var repoForks: Int? = null
        var repoIsPublic: Boolean? = null

        // 1. Live repository metadata (best-effort)
        try {
            val repoReq = Request.Builder()
                .url(API_REPO_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "SnapVM-Studio/$installedVersionName (Android)")
                .build()
            httpClient.newCall(repoReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        val obj = JSONObject(body)
                        repoStars = obj.optInt("stargazers_count", 0)
                        repoForks = obj.optInt("forks_count", 0)
                        repoIsPublic = !obj.optBoolean("private", false)
                    }
                }
            }
        } catch (_: Exception) {
            // Continue to releases lookup even if repo summary fails
        }

        // 2. Live GitHub Releases lookup (/releases/latest, fallback to /releases?per_page=1)
        return try {
            val latestJson = fetchReleaseJson(API_LATEST_RELEASE_URL, installedVersionName)
                ?: fetchFirstReleaseFromList(installedVersionName)

            if (latestJson == null) {
                AppUpdateUiState(
                    installedVersionName = installedVersionName,
                    installedVersionCode = installedVersionCode,
                    checking = false,
                    checkedAtEpochMs = now,
                    updateAvailable = false,
                    releasePageUrl = GITHUB_RELEASES_URL,
                    repoStars = repoStars,
                    repoForks = repoForks,
                    repoIsPublic = repoIsPublic,
                    statusMessage = "Connected to $GITHUB_REPO_SLUG — no published GitHub Release tag found yet (installed v$installedVersionName).",
                    errorMessage = null
                )
            } else {
                val tag = latestJson.optString("tag_name").trim().ifBlank { null }
                val relName = latestJson.optString("name").trim().ifBlank { tag }
                val htmlUrl = latestJson.optString("html_url").trim().ifBlank { GITHUB_LATEST_RELEASE_URL }
                val publishedAt = latestJson.optString("published_at").trim().ifBlank { null }
                val notes = latestJson.optString("body").trim().ifBlank { null }

                var apkName: String? = null
                var apkSize = 0L
                var apkUrl: String? = null
                val assets = latestJson.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkName = name
                            apkSize = a.optLong("size", 0L)
                            apkUrl = a.optString("browser_download_url").trim().ifBlank { null }
                            break
                        }
                    }
                }

                val isNewer = isRemoteVersionNewer(tag, installedVersionName, installedVersionCode)
                val statusMsg = if (isNewer) {
                    "New release ${tag ?: relName} is live on GitHub (installed: v$installedVersionName)."
                } else {
                    "Up to date — installed v$installedVersionName matches latest GitHub release ${tag ?: ""}.".trim()
                }

                AppUpdateUiState(
                    installedVersionName = installedVersionName,
                    installedVersionCode = installedVersionCode,
                    checking = false,
                    checkedAtEpochMs = now,
                    updateAvailable = isNewer,
                    latestTag = tag,
                    latestReleaseName = relName,
                    publishedAtIso = publishedAt,
                    releaseNotes = notes,
                    releasePageUrl = htmlUrl,
                    apkAssetName = apkName,
                    apkAssetSizeBytes = apkSize,
                    apkDownloadUrl = apkUrl,
                    repoStars = repoStars,
                    repoForks = repoForks,
                    repoIsPublic = repoIsPublic,
                    statusMessage = statusMsg,
                    errorMessage = null
                )
            }
        } catch (e: Exception) {
            AppUpdateUiState(
                installedVersionName = installedVersionName,
                installedVersionCode = installedVersionCode,
                checking = false,
                checkedAtEpochMs = now,
                updateAvailable = false,
                releasePageUrl = GITHUB_RELEASES_URL,
                repoStars = repoStars,
                repoForks = repoForks,
                repoIsPublic = repoIsPublic,
                statusMessage = "Unable to reach GitHub Releases API.",
                errorMessage = e.message ?: "Network error while querying api.github.com"
            )
        }
    }

    private fun fetchReleaseJson(url: String, installedVersionName: String): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SnapVM-Studio/$installedVersionName (Android)")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub API returned HTTP ${resp.code}")
            }
            val body = resp.body?.string().orEmpty()
            return if (body.isNotBlank()) JSONObject(body) else null
        }
    }

    private fun fetchFirstReleaseFromList(installedVersionName: String): JSONObject? {
        val req = Request.Builder()
            .url(API_RELEASES_LIST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SnapVM-Studio/$installedVersionName (Android)")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return null
            val arr = JSONArray(body)
            return if (arr.length() > 0) arr.optJSONObject(0) else null
        }
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(UPDATE_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    UPDATE_CHANNEL_ID,
                    "SnapVM Studio Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Alerts when a new SnapVM Studio release is published on GitHub (bradley3398/Snap-VM-Studio)"
                    enableVibration(true)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    /**
     * Posts a real Android system notification for a live update found on GitHub Releases.
     * Returns true if posted, false if notification permission is missing or no update is available.
     */
    fun postUpdateAvailableNotification(context: Context, state: AppUpdateUiState): Boolean {
        if (!state.updateAvailable) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        ensureNotificationChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false

        val targetUrl = state.releasePageUrl.ifBlank { GITHUB_LATEST_RELEASE_URL }
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            UPDATE_NOTIFICATION_ID,
            viewIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val versionLabel = state.latestTag ?: state.latestReleaseName ?: "New Release"
        val shortSummary = "SnapVM Studio $versionLabel is now live on $GITHUB_REPO_SLUG (installed: v${state.installedVersionName})."
        val expandedNotes = buildString {
            append(shortSummary)
            if (!state.apkAssetName.isNullOrBlank()) {
                val mb = if (state.apkAssetSizeBytes > 0L) {
                    String.format(" (%.1f MB)", state.apkAssetSizeBytes / (1024.0 * 1024.0))
                } else ""
                append("\nPackage: ${state.apkAssetName}$mb")
            }
            val cleanNotes = state.releaseNotes
                ?.replace(Regex("[#*`]+"), "")
                ?.lines()
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                ?.take(3)
                ?.joinToString("\n")
            if (!cleanNotes.isNullOrBlank()) {
                append("\n\n")
                append(cleanNotes)
            }
        }

        val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SnapVM Studio $versionLabel Available")
            .setContentText(shortSummary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedNotes))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.mipmap.ic_launcher,
                "View on GitHub",
                contentPendingIntent
            )
            .build()

        return try {
            nm.notify(UPDATE_NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
