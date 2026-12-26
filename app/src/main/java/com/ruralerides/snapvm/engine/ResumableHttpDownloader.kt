package com.ruralerides.snapvm.engine

import android.content.Context
import com.ruralerides.snapvm.service.AssetDownloadForegroundService
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class ResumableDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val attempt: Int,
    val maxAttempts: Int,
    val statusText: String
) {
    val fraction: Float get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class ResumableDownloadResult(
    val targetFile: File,
    val totalBytes: Long,
    val sha256: String,
    val resumedFromBytes: Long,
    val attemptsUsed: Int
)

/**
 * Shared resilient HTTP downloader using `.part` staging, `Range: bytes=<offset>-` resume,
 * exponential backoff retries (2s, 4s, 8s, 15s, 25s) on transient socket aborts, strict
 * `Content-Length` verification before atomic `.part` -> final rename, and optional Foreground Service
 * wake/wifi lock persistence.
 */
object ResumableHttpDownloader {

    val DEFAULT_BACKOFF_DELAYS_MS: List<Long> = listOf(2_000L, 4_000L, 8_000L, 15_000L, 25_000L)

    private val activeForegroundDownloads = java.util.concurrent.atomic.AtomicInteger(0)

    val defaultClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun isTransientRetryableError(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is SocketException ||
                cur is SocketTimeoutException ||
                cur is EOFException ||
                cur is ProtocolException ||
                cur is SSLException
            ) {
                return true
            }
            val msg = cur.message.orEmpty().lowercase()
            if (msg.contains("connection abort") ||
                msg.contains("connection reset") ||
                msg.contains("broken pipe") ||
                msg.contains("unexpected end of stream") ||
                msg.contains("software caused connection abort") ||
                msg.contains("http 502") ||
                msg.contains("http 503") ||
                msg.contains("http 504") ||
                msg.contains("http 416") ||
                msg.contains("http 429") ||
                msg.contains("incomplete download")
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    fun download(
        url: String,
        targetFile: File,
        context: Context? = null,
        notificationTitle: String = "SnapVM Download",
        resumeIfPossible: Boolean = true,
        expectedSha256: String = "",
        retryDelaysMs: List<Long> = DEFAULT_BACKOFF_DELAYS_MS,
        client: OkHttpClient = defaultClient,
        extraHeaders: Map<String, String> = emptyMap(),
        shouldCancel: () -> Boolean = { false },
        sleepFn: (Long) -> Unit = { ms -> Thread.sleep(ms) },
        onProgress: (ResumableDownloadProgress) -> Unit = {}
    ): Result<ResumableDownloadResult> {
        val partFile = File(targetFile.parentFile ?: File("."), "${targetFile.name}.part")
        if (!resumeIfPossible && partFile.exists()) {
            partFile.delete()
        }
        targetFile.parentFile?.mkdirs()

        val initialPartBytes = if (resumeIfPossible && partFile.isFile) partFile.length() else 0L
        val maxAttempts = 1 + retryDelaysMs.size
        var lastError: Throwable? = null
        var lastFgsNotifyMs = 0L

        if (context != null) {
            activeForegroundDownloads.incrementAndGet()
            AssetDownloadForegroundService.startOrUpdate(
                context = context,
                title = notificationTitle,
                status = "Connecting to ${targetFile.name}..."
            )
        }

        try {
            for (attempt in 1..maxAttempts) {
                if (shouldCancel()) {
                    return Result.failure(CancellationException("Download cancelled"))
                }

                val existingBytes = if (resumeIfPossible && partFile.isFile) partFile.length() else 0L
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                try {
                    var completed = false
                    var completedLen = 0L
                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.code == 416) {
                            val cr = resp.header("Content-Range").orEmpty()
                            val serverTotal = cr.substringAfter('/', "").toLongOrNull()
                            if (serverTotal != null && serverTotal > 0L && existingBytes == serverTotal) {
                                completed = true
                                completedLen = serverTotal
                                return@use
                            } else {
                                partFile.delete()
                                throw IOException("HTTP 416 Range Not Satisfiable ($cr) — restarting transfer")
                            }
                        }
                        if (!resp.isSuccessful && resp.code != 206) {
                            throw IOException("HTTP ${resp.code} downloading ${targetFile.name}")
                        }
                        val body = resp.body ?: throw IOException("Empty HTTP response body for ${targetFile.name}")
                        val appendMode = resp.code == 206 && existingBytes > 0L
                        val segmentLen = body.contentLength()
                        val expectedTotalBytes = parseTotalLengthFromResponse(
                            contentRange = resp.header("Content-Range"),
                            segmentLength = segmentLen,
                            appendMode = appendMode,
                            existingBytes = existingBytes
                        )

                        var written = if (appendMode) existingBytes else 0L
                        if (!appendMode && partFile.exists()) {
                            partFile.delete()
                        }

                        RandomAccessFile(partFile, "rw").use { raf ->
                            if (appendMode) {
                                raf.seek(existingBytes)
                            } else {
                                raf.setLength(0L)
                            }
                            val buf = ByteArray(64 * 1024)
                            var lastEmitMs = 0L
                            body.byteStream().use { input ->
                                while (true) {
                                    if (shouldCancel()) {
                                        throw CancellationException("Download cancelled")
                                    }
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    raf.write(buf, 0, n)
                                    written += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmitMs >= 150L) {
                                        lastEmitMs = now
                                        val statusText = formatProgressLine(
                                            downloaded = written,
                                            total = expectedTotalBytes,
                                            attempt = attempt
                                        )
                                        onProgress(
                                            ResumableDownloadProgress(
                                                downloadedBytes = written,
                                                totalBytes = expectedTotalBytes,
                                                attempt = attempt,
                                                maxAttempts = maxAttempts,
                                                statusText = statusText
                                            )
                                        )
                                        if (context != null && now - lastFgsNotifyMs >= 1000L) {
                                            lastFgsNotifyMs = now
                                            AssetDownloadForegroundService.startOrUpdate(
                                                context = context,
                                                title = notificationTitle,
                                                status = "${targetFile.name}: $statusText"
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (expectedTotalBytes > 0L && written != expectedTotalBytes) {
                            throw IOException(
                                "Incomplete download for ${targetFile.name}: received $written of $expectedTotalBytes bytes"
                            )
                        }
                        if (written <= 0L) {
                            throw IOException("Downloaded 0 bytes for ${targetFile.name}")
                        }
                        completed = true
                        completedLen = written
                    }

                    if (completed) {
                        val sha = computeSha256(partFile)
                        val cleanExpected = expectedSha256.trim().lowercase()
                        if (cleanExpected.isNotEmpty() && !sha.equals(cleanExpected, ignoreCase = true)) {
                            partFile.delete()
                            return Result.failure(
                                IOException(
                                    "SHA-256 mismatch for ${targetFile.name} (expected ${cleanExpected.take(12)}..., got ${sha.take(12)}...)"
                                )
                            )
                        }
                        if (targetFile.exists()) targetFile.delete()
                        if (!partFile.renameTo(targetFile)) {
                            try {
                                partFile.copyTo(targetFile, overwrite = true)
                            } finally {
                                partFile.delete()
                            }
                        }
                        onProgress(
                            ResumableDownloadProgress(
                                downloadedBytes = completedLen,
                                totalBytes = completedLen,
                                attempt = attempt,
                                maxAttempts = maxAttempts,
                                statusText = "Verified (${formatSizeMb(completedLen)})"
                            )
                        )
                        return Result.success(
                            ResumableDownloadResult(
                                targetFile = targetFile,
                                totalBytes = targetFile.length(),
                                sha256 = sha,
                                resumedFromBytes = initialPartBytes,
                                attemptsUsed = attempt
                            )
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastError = t
                    if (attempt <= retryDelaysMs.size && isTransientRetryableError(t)) {
                        val delayMs = retryDelaysMs[attempt - 1]
                        val currentPartLen = if (partFile.isFile) partFile.length() else 0L
                        val retryMsg = "Interrupted (${t.message?.take(48) ?: "socket error"}) — resuming from ${formatSizeMb(currentPartLen)} in ${delayMs / 1000L}s (retry $attempt/${retryDelaysMs.size})..."
                        onProgress(
                            ResumableDownloadProgress(
                                downloadedBytes = currentPartLen,
                                totalBytes = -1L,
                                attempt = attempt,
                                maxAttempts = maxAttempts,
                                statusText = retryMsg
                            )
                        )
                        if (context != null) {
                            AssetDownloadForegroundService.startOrUpdate(
                                context = context,
                                title = notificationTitle,
                                status = retryMsg
                            )
                        }
                        sleepFn(delayMs)
                        continue
                    } else {
                        break
                    }
                }
            }
            return Result.failure(lastError ?: IOException("Download failed for ${targetFile.name}"))
        } finally {
            if (context != null) {
                val remaining = activeForegroundDownloads.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0) {
                    AssetDownloadForegroundService.stopService(context)
                }
            }
        }
    }

    internal fun parseTotalLengthFromResponse(
        contentRange: String?,
        segmentLength: Long,
        appendMode: Boolean,
        existingBytes: Long
    ): Long {
        if (!contentRange.isNullOrBlank()) {
            val slashVal = contentRange.substringAfter('/', "").trim()
            val parsed = slashVal.toLongOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        if (segmentLength > 0L) {
            return if (appendMode) existingBytes + segmentLength else segmentLength
        }
        return -1L
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun formatProgressLine(downloaded: Long, total: Long, attempt: Int): String {
        val dlStr = formatSizeMb(downloaded)
        val retryTag = if (attempt > 1) " [retry #$attempt]" else ""
        return if (total > 0L) {
            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
            "$pct% ($dlStr / ${formatSizeMb(total)})$retryTag"
        } else {
            "$dlStr downloaded$retryTag"
        }
    }

    private fun formatSizeMb(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "${bytes / 1024L} KB"
        else -> "$bytes B"
    }
}
