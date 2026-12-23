package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Bulletproof HTTP resumable downloader + multi-mirror failover + SHA-256 verifier
 * + zero-permission SAF offline importer for SnapVM Studio.
 */
object SnapResumableDownloadEngine {

    private const val DEFAULT_BUFFER_SIZE = 64 * 1024
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    data class DownloadMirror(
        val id: String,
        val label: String,
        val url: String
    )

    data class DownloadProgress(
        val mirrorId: String,
        val mirrorLabel: String,
        val attempt: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val resumedFromBytes: Long,
        val bytesPerSecond: Long,
        val statusMessage: String
    ) {
        val percent: Int
            get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
    }

    sealed class DownloadResult {
        data class Success(
            val file: File,
            val mirrorId: String,
            val sha256Hex: String,
            val totalBytes: Long,
            val resumedFromBytes: Long,
            val attemptsUsed: Int
        ) : DownloadResult()

        data class Cancelled(val partialBytesSaved: Long) : DownloadResult()

        data class Failure(
            val errorMessage: String,
            val mirrorErrors: List<String>,
            val partialBytesSaved: Long
        ) : DownloadResult()
    }

    fun buildRangeRequestHeader(existingPartBytes: Long): String? {
        return if (existingPartBytes > 0L) "bytes=$existingPartBytes-" else null
    }

    fun computeSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun partFileFor(targetFile: File): File = File(targetFile.parentFile ?: File("."), "${targetFile.name}.part")

    fun downloadWithResumeAndFailover(
        mirrors: List<DownloadMirror>,
        targetFile: File,
        expectedSha256Hex: String? = null,
        maxRetriesPerMirror: Int = 2,
        initialBackoffMs: Long = 250L,
        userAgent: String = "SnapVM-Studio/79 (Android; ResumableDownloader)",
        cancelFlag: AtomicBoolean? = null,
        onProgress: ((DownloadProgress) -> Unit)? = null
    ): DownloadResult {
        if (mirrors.isEmpty()) {
            return DownloadResult.Failure(
                errorMessage = "No download mirrors configured.",
                mirrorErrors = emptyList(),
                partialBytesSaved = 0L
            )
        }

        targetFile.parentFile?.mkdirs()
        val normalizedExpectedHash = expectedSha256Hex?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }

        if (targetFile.isFile && targetFile.length() > 0L && normalizedExpectedHash != null) {
            val existingHash = runCatching { computeSha256Hex(targetFile) }.getOrNull()
            if (existingHash == normalizedExpectedHash) {
                return DownloadResult.Success(
                    file = targetFile,
                    mirrorId = "local_verified_cache",
                    sha256Hex = existingHash,
                    totalBytes = targetFile.length(),
                    resumedFromBytes = targetFile.length(),
                    attemptsUsed = 0
                )
            }
        }

        val partFile = partFileFor(targetFile)
        val mirrorErrors = mutableListOf<String>()
        var totalAttempts = 0

        for (mirror in mirrors) {
            for (retryIndex in 0 until maxRetriesPerMirror.coerceAtLeast(1)) {
                if (cancelFlag?.get() == true) {
                    return DownloadResult.Cancelled(partFile.takeIf { it.isFile }?.length() ?: 0L)
                }

                totalAttempts++
                if (retryIndex > 0 && initialBackoffMs > 0L) {
                    val delayMs = min(initialBackoffMs shl (retryIndex - 1), 4_000L)
                    try {
                        Thread.sleep(delayMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return DownloadResult.Cancelled(partFile.takeIf { it.isFile }?.length() ?: 0L)
                    }
                }

                val existingBytes = partFile.takeIf { it.isFile }?.length() ?: 0L
                val outcome = trySingleMirrorDownload(
                    mirror = mirror,
                    partFile = partFile,
                    existingBytes = existingBytes,
                    attempt = totalAttempts,
                    userAgent = userAgent,
                    cancelFlag = cancelFlag,
                    onProgress = onProgress
                )

                when (outcome) {
                    is SingleAttemptOutcome.Cancelled -> {
                        return DownloadResult.Cancelled(partFile.takeIf { it.isFile }?.length() ?: 0L)
                    }
                    is SingleAttemptOutcome.ResetPartAndRetry -> {
                        partFile.delete()
                        mirrorErrors += "${mirror.label}: ${outcome.reason}"
                    }
                    is SingleAttemptOutcome.Failed -> {
                        mirrorErrors += "${mirror.label} (attempt $totalAttempts): ${outcome.reason}"
                    }
                    is SingleAttemptOutcome.Completed -> {
                        val actualHash = try {
                            computeSha256Hex(partFile)
                        } catch (e: IOException) {
                            mirrorErrors += "${mirror.label}: SHA-256 read error: ${e.message}"
                            continue
                        }

                        if (normalizedExpectedHash != null && actualHash != normalizedExpectedHash) {
                            partFile.delete()
                            mirrorErrors += "${mirror.label}: SHA-256 mismatch (expected ${normalizedExpectedHash.take(12)}…, got ${actualHash.take(12)}…)"
                            onProgress?.invoke(
                                DownloadProgress(
                                    mirrorId = mirror.id,
                                    mirrorLabel = mirror.label,
                                    attempt = totalAttempts,
                                    downloadedBytes = 0L,
                                    totalBytes = outcome.totalBytes,
                                    resumedFromBytes = 0L,
                                    bytesPerSecond = 0L,
                                    statusMessage = "Checksum mismatch on ${mirror.label}; failing over to next mirror…"
                                )
                            )
                            break
                        }

                        if (targetFile.exists() && !targetFile.delete()) {
                            mirrorErrors += "${mirror.label}: Failed to replace existing ${targetFile.name}"
                            continue
                        }
                        if (!partFile.renameTo(targetFile)) {
                            try {
                                partFile.copyTo(targetFile, overwrite = true)
                                partFile.delete()
                            } catch (e: IOException) {
                                mirrorErrors += "${mirror.label}: Failed to finalize ${targetFile.name}: ${e.message}"
                                continue
                            }
                        }

                        return DownloadResult.Success(
                            file = targetFile,
                            mirrorId = mirror.id,
                            sha256Hex = actualHash,
                            totalBytes = targetFile.length(),
                            resumedFromBytes = outcome.resumedFromBytes,
                            attemptsUsed = totalAttempts
                        )
                    }
                }
            }
        }

        return DownloadResult.Failure(
            errorMessage = mirrorErrors.lastOrNull() ?: "All download mirrors failed.",
            mirrorErrors = mirrorErrors,
            partialBytesSaved = partFile.takeIf { it.isFile }?.length() ?: 0L
        )
    }

    private sealed class SingleAttemptOutcome {
        data class Completed(val totalBytes: Long, val resumedFromBytes: Long) : SingleAttemptOutcome()
        data class Cancelled(val partialBytes: Long) : SingleAttemptOutcome()
        data class ResetPartAndRetry(val reason: String) : SingleAttemptOutcome()
        data class Failed(val reason: String) : SingleAttemptOutcome()
    }

    private fun trySingleMirrorDownload(
        mirror: DownloadMirror,
        partFile: File,
        existingBytes: Long,
        attempt: Int,
        userAgent: String,
        cancelFlag: AtomicBoolean?,
        onProgress: ((DownloadProgress) -> Unit)?
    ): SingleAttemptOutcome {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(mirror.url)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Encoding", "identity")
                buildRangeRequestHeader(existingBytes)?.let { setRequestProperty("Range", it) }
            }

            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    val remaining = connection.contentLengthLong
                    val totalBytes = parseTotalBytesFromContentRange(connection.getHeaderField("Content-Range"))
                        ?: if (remaining >= 0L) existingBytes + remaining else -1L
                    streamIntoPartFile(
                        connection = connection,
                        partFile = partFile,
                        startOffset = existingBytes,
                        append = true,
                        totalBytes = totalBytes,
                        mirror = mirror,
                        attempt = attempt,
                        cancelFlag = cancelFlag,
                        onProgress = onProgress
                    )
                }
                HttpURLConnection.HTTP_OK -> {
                    val totalBytes = connection.contentLengthLong
                    streamIntoPartFile(
                        connection = connection,
                        partFile = partFile,
                        startOffset = 0L,
                        append = false,
                        totalBytes = totalBytes,
                        mirror = mirror,
                        attempt = attempt,
                        cancelFlag = cancelFlag,
                        onProgress = onProgress
                    )
                }
                416 -> {
                    val totalFromRange = parseTotalBytesFromContentRange(connection.getHeaderField("Content-Range"))
                    if (totalFromRange != null && totalFromRange == existingBytes && existingBytes > 0L) {
                        SingleAttemptOutcome.Completed(totalBytes = existingBytes, resumedFromBytes = existingBytes)
                    } else {
                        SingleAttemptOutcome.ResetPartAndRetry("HTTP 416 Range Not Satisfiable (stale .part cleared)")
                    }
                }
                else -> SingleAttemptOutcome.Failed("HTTP $code ${connection.responseMessage.orEmpty()}".trim())
            }
        } catch (e: IOException) {
            SingleAttemptOutcome.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun streamIntoPartFile(
        connection: HttpURLConnection,
        partFile: File,
        startOffset: Long,
        append: Boolean,
        totalBytes: Long,
        mirror: DownloadMirror,
        attempt: Int,
        cancelFlag: AtomicBoolean?,
        onProgress: ((DownloadProgress) -> Unit)?
    ): SingleAttemptOutcome {
        val resumedFrom = if (append) startOffset else 0L
        var writtenTotal = resumedFrom
        val startedNs = System.nanoTime()
        var lastEmitNs = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)

        onProgress?.invoke(
            DownloadProgress(
                mirrorId = mirror.id,
                mirrorLabel = mirror.label,
                attempt = attempt,
                downloadedBytes = writtenTotal,
                totalBytes = totalBytes,
                resumedFromBytes = resumedFrom,
                bytesPerSecond = 0L,
                statusMessage = if (resumedFrom > 0L) {
                    "Resuming ${mirror.label} from ${formatBytesShort(resumedFrom)}…"
                } else {
                    "Downloading from ${mirror.label}…"
                }
            )
        )

        connection.inputStream.use { input ->
            RandomAccessFile(partFile, "rw").use { raf ->
                if (append) {
                    raf.seek(startOffset)
                } else {
                    raf.setLength(0L)
                    raf.seek(0L)
                }

                while (true) {
                    if (cancelFlag?.get() == true) {
                        return SingleAttemptOutcome.Cancelled(writtenTotal)
                    }
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    raf.write(buffer, 0, read)
                    writtenTotal += read

                    val nowNs = System.nanoTime()
                    if (nowNs - lastEmitNs >= 150_000_000L) {
                        lastEmitNs = nowNs
                        val elapsedSec = ((nowNs - startedNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val sessionBytes = (writtenTotal - resumedFrom).coerceAtLeast(0L)
                        val bps = (sessionBytes / elapsedSec).toLong()
                        onProgress?.invoke(
                            DownloadProgress(
                                mirrorId = mirror.id,
                                mirrorLabel = mirror.label,
                                attempt = attempt,
                                downloadedBytes = writtenTotal,
                                totalBytes = totalBytes,
                                resumedFromBytes = resumedFrom,
                                bytesPerSecond = bps,
                                statusMessage = "${mirror.label} • ${formatBytesShort(writtenTotal)}" +
                                    if (totalBytes > 0L) " / ${formatBytesShort(totalBytes)}" else ""
                            )
                        )
                    }
                }
                raf.fd.sync()
            }
        }

        if (totalBytes > 0L && writtenTotal < totalBytes) {
            return SingleAttemptOutcome.Failed("Truncated stream ($writtenTotal / $totalBytes bytes); .part retained for resume")
        }

        return SingleAttemptOutcome.Completed(
            totalBytes = if (totalBytes > 0L) totalBytes else writtenTotal,
            resumedFromBytes = resumedFrom
        )
    }

    /**
     * Parses total byte length from an HTTP `Content-Range` header (e.g. `bytes 1024-4095/8192`).
     */
    fun parseTotalBytesFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash >= header.lastIndex) return null
        val totalPart = header.substring(slash + 1).trim()
        if (totalPart == "*") return null
        return totalPart.toLongOrNull()?.takeIf { it >= 0L }
    }

    fun importLocalFileFromSafUri(
        context: Context,
        sourceUri: Uri,
        destinationFile: File,
        expectedSha256Hex: String? = null,
        cancelFlag: AtomicBoolean? = null,
        onProgress: ((copiedBytes: Long) -> Unit)? = null
    ): DownloadResult {
        destinationFile.parentFile?.mkdirs()
        val partFile = partFileFor(destinationFile)
        partFile.delete()

        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            val stream = context.contentResolver.openInputStream(sourceUri)
                ?: return DownloadResult.Failure("Unable to open selected SAF document URI.", emptyList(), 0L)

            stream.use { input ->
                FileOutputStream(partFile).use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        if (cancelFlag?.get() == true) {
                            partFile.delete()
                            return DownloadResult.Cancelled(0L)
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        copied += read
                        onProgress?.invoke(copied)
                    }
                    out.fd.sync()
                }
            }

            val actualHash = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
            val expected = expectedSha256Hex?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
            if (expected != null && actualHash != expected) {
                partFile.delete()
                return DownloadResult.Failure(
                    errorMessage = "Imported file SHA-256 mismatch (expected ${expected.take(12)}…, got ${actualHash.take(12)}…).",
                    mirrorErrors = listOf("SAF import checksum mismatch"),
                    partialBytesSaved = 0L
                )
            }

            if (destinationFile.exists()) destinationFile.delete()
            if (!partFile.renameTo(destinationFile)) {
                partFile.copyTo(destinationFile, overwrite = true)
                partFile.delete()
            }

            return DownloadResult.Success(
                file = destinationFile,
                mirrorId = "saf_local_import",
                sha256Hex = actualHash,
                totalBytes = copied,
                resumedFromBytes = 0L,
                attemptsUsed = 1
            )
        } catch (e: Exception) {
            partFile.delete()
            return DownloadResult.Failure(
                errorMessage = "Offline SAF import failed: ${e.message ?: e.javaClass.simpleName}",
                mirrorErrors = listOf(e.message ?: e.javaClass.simpleName),
                partialBytesSaved = 0L
            )
        }
    }

    private fun formatBytesShort(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}
