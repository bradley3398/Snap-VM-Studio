package com.ruralerides.snapvm.engine

import com.ruralerides.snapvm.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class UpstreamCachedFetchResult(
    val bodyText: String,
    val fromCache: Boolean,
    val fromRateLimitFallback: Boolean,
    val noticeMessage: String? = null,
    val etag: String? = null,
    val fetchedAtMs: Long = 0L,
    val cooldownRemainingSec: Int = 0
)

/**
 * Polite upstream API cache for GitHub Releases API JSON & Termux APT Packages indices.
 *
 * - Sends explicit `User-Agent: SnapVM-Studio/<versionName> (Android; Open-Source Client)`.
 * - Caches responses + `ETag` in `<cacheDir>/upstream_repo_cache/` with a 60-minute TTL.
 * - Sends `If-None-Match` after TTL expiry and reuses cached data on HTTP `304 Not Modified`.
 * - Falls back seamlessly to cached data on HTTP `403`/`429` or transient network errors with an
 *   explicit "Showing cached catalog (upstream rate-limit active)" notice.
 * - Enforces a 30-second cooldown on manual refresh taps to protect upstream APIs.
 */
object UpstreamRepoCacheManager {

    const val CACHE_DIR_NAME = "upstream_repo_cache"
    const val CACHE_TTL_MS = 60L * 60L * 1000L
    const val MANUAL_REFRESH_COOLDOWN_MS = 30L * 1000L

    private val lastManualRefreshMs = ConcurrentHashMap<String, Long>()

    fun userAgent(): String =
        "SnapVM-Studio/${BuildConfig.VERSION_NAME} (Android; Open-Source Client)"

    fun cacheRootDir(cacheDir: File): File =
        File(cacheDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun cacheKey(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun bodyFile(cacheDir: File, key: String): File = File(cacheRootDir(cacheDir), "$key.body")
    private fun metaFile(cacheDir: File, key: String): File = File(cacheRootDir(cacheDir), "$key.meta")

    val defaultClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun remainingRefreshCooldownSeconds(
        url: String,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        val last = lastManualRefreshMs[url] ?: return 0
        val elapsed = nowMs - last
        if (elapsed >= MANUAL_REFRESH_COOLDOWN_MS) return 0
        return (((MANUAL_REFRESH_COOLDOWN_MS - elapsed) + 999L) / 1000L).toInt().coerceAtLeast(1)
    }

    fun clearCooldownsForTests() {
        lastManualRefreshMs.clear()
    }

    fun fetchText(
        cacheDir: File,
        url: String,
        forceRefresh: Boolean = false,
        acceptHeader: String? = null,
        client: OkHttpClient = defaultClient,
        nowProvider: () -> Long = { System.currentTimeMillis() },
        ttlMs: Long = CACHE_TTL_MS,
        cooldownMs: Long = MANUAL_REFRESH_COOLDOWN_MS
    ): Result<UpstreamCachedFetchResult> {
        val now = nowProvider()
        val key = cacheKey(url)
        val bFile = bodyFile(cacheDir, key)
        val mFile = metaFile(cacheDir, key)

        val cachedBody = if (bFile.isFile && bFile.length() > 0L) {
            runCatching { bFile.readText(Charsets.UTF_8) }.getOrNull()
        } else {
            null
        }
        val cachedMeta = if (mFile.isFile) {
            runCatching { JSONObject(mFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else {
            null
        }
        val cachedEtag = cachedMeta?.optString("etag", "")?.takeIf { it.isNotBlank() }
        val cachedAtMs = cachedMeta?.optLong("fetchedAtMs", 0L) ?: 0L

        if (!forceRefresh && cachedBody != null && cachedAtMs > 0L && (now - cachedAtMs) < ttlMs) {
            return Result.success(
                UpstreamCachedFetchResult(
                    bodyText = cachedBody,
                    fromCache = true,
                    fromRateLimitFallback = false,
                    etag = cachedEtag,
                    fetchedAtMs = cachedAtMs
                )
            )
        }

        if (forceRefresh) {
            val lastTap = lastManualRefreshMs[url] ?: 0L
            val sinceTap = now - lastTap
            if (lastTap > 0L && sinceTap < cooldownMs && cachedBody != null) {
                val remSec = (((cooldownMs - sinceTap) + 999L) / 1000L).toInt().coerceAtLeast(1)
                return Result.success(
                    UpstreamCachedFetchResult(
                        bodyText = cachedBody,
                        fromCache = true,
                        fromRateLimitFallback = false,
                        noticeMessage = "Please wait ${remSec}s before refreshing this feed again.",
                        etag = cachedEtag,
                        fetchedAtMs = cachedAtMs,
                        cooldownRemainingSec = remSec
                    )
                )
            }
            lastManualRefreshMs[url] = now
        }

        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent())
            if (!acceptHeader.isNullOrBlank()) {
                reqBuilder.header("Accept", acceptHeader)
            } else if (url.contains("api.github.com", ignoreCase = true)) {
                reqBuilder.header("Accept", "application/vnd.github+json")
            }
            if (!cachedEtag.isNullOrBlank() && cachedBody != null) {
                reqBuilder.header("If-None-Match", cachedEtag)
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                when (resp.code) {
                    304 -> {
                        if (cachedBody != null) {
                            writeMeta(mFile, url, cachedEtag, now, 304)
                            return Result.success(
                                UpstreamCachedFetchResult(
                                    bodyText = cachedBody,
                                    fromCache = true,
                                    fromRateLimitFallback = false,
                                    etag = cachedEtag,
                                    fetchedAtMs = now
                                )
                            )
                        }
                        Result.failure(IOException("HTTP 304 with empty local cache for $url"))
                    }
                    in 200..299 -> {
                        val text = resp.body?.string()
                            ?: return Result.failure(IOException("Empty response body from $url"))
                        val newEtag = resp.header("ETag")?.takeIf { it.isNotBlank() } ?: cachedEtag
                        bFile.parentFile?.mkdirs()
                        bFile.writeText(text, Charsets.UTF_8)
                        writeMeta(mFile, url, newEtag, now, resp.code)
                        Result.success(
                            UpstreamCachedFetchResult(
                                bodyText = text,
                                fromCache = false,
                                fromRateLimitFallback = false,
                                etag = newEtag,
                                fetchedAtMs = now
                            )
                        )
                    }
                    403, 429 -> {
                        if (cachedBody != null) {
                            Result.success(
                                UpstreamCachedFetchResult(
                                    bodyText = cachedBody,
                                    fromCache = true,
                                    fromRateLimitFallback = true,
                                    noticeMessage = "Showing cached catalog (upstream rate-limit active)",
                                    etag = cachedEtag,
                                    fetchedAtMs = cachedAtMs
                                )
                            )
                        } else {
                            Result.failure(IOException("Upstream rate-limit HTTP ${resp.code} for $url"))
                        }
                    }
                    else -> {
                        if (cachedBody != null) {
                            Result.success(
                                UpstreamCachedFetchResult(
                                    bodyText = cachedBody,
                                    fromCache = true,
                                    fromRateLimitFallback = false,
                                    noticeMessage = "Showing cached catalog (upstream HTTP ${resp.code})",
                                    etag = cachedEtag,
                                    fetchedAtMs = cachedAtMs
                                )
                            )
                        } else {
                            Result.failure(IOException("HTTP ${resp.code} fetching $url"))
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (cachedBody != null) {
                Result.success(
                    UpstreamCachedFetchResult(
                        bodyText = cachedBody,
                        fromCache = true,
                        fromRateLimitFallback = false,
                        noticeMessage = "Showing cached catalog (offline or network error)",
                        etag = cachedEtag,
                        fetchedAtMs = cachedAtMs
                    )
                )
            } else {
                Result.failure(t)
            }
        }
    }

    private fun writeMeta(mFile: File, url: String, etag: String?, fetchedAtMs: Long, status: Int) {
        runCatching {
            val json = JSONObject().apply {
                put("url", url)
                put("etag", etag ?: "")
                put("fetchedAtMs", fetchedAtMs)
                put("httpStatus", status)
            }
            mFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }
}
