package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * Smart Media Offload Bridge ("Play in Hardware 60fps").
 *
 * Detects video/streaming URLs (YouTube, Vimeo, Twitch, direct .mp4/.mkv/.webm) or
 * local container media files so the viewer can offer 1-tap handoff to Android's
 * native hardware MediaCodec player for silky 60fps zero-CPU-decode playback.
 */
object SmartMediaOffloadBridge {

    data class OffloadCandidate(
        val displayTitle: String,
        val targetUri: String,
        val isLocalFile: Boolean,
        val mimeType: String,
        val badgeLabel: String = "Play in Hardware 60fps"
    )

    private val STREAM_URL_REGEX = Regex(
        """https?://(?:www\.|m\.)?(?:youtube\.com/watch\?[^\s"'<>]+|youtu\.be/[A-Za-z0-9_\-]+|vimeo\.com/\d+|twitch\.tv/[A-Za-z0-9_]+|[^\s"'<>]+\.(?:mp4|mkv|webm|m3u8|mov)(?:\?[^\s"'<>]*)?)""",
        RegexOption.IGNORE_CASE
    )

    private val LOCAL_MEDIA_EXTS = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "ts", "flv")

    fun detectFromText(text: String?): OffloadCandidate? {
        if (text.isNullOrBlank()) return null
        val match = STREAM_URL_REGEX.find(text)?.value ?: return null
        val cleanUrl = match.trimEnd('.', ',', ')', ']', ';')
        val lower = cleanUrl.lowercase(Locale.ROOT)
        val title = when {
            lower.contains("youtube.com") || lower.contains("youtu.be") -> "YouTube Video"
            lower.contains("vimeo.com") -> "Vimeo Video"
            lower.contains("twitch.tv") -> "Twitch Stream"
            else -> cleanUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Hardware Video Stream" }
        }
        val mime = when {
            lower.contains(".mp4") -> "video/mp4"
            lower.contains(".webm") -> "video/webm"
            lower.contains(".mkv") -> "video/x-matroska"
            lower.contains(".m3u8") -> "application/vnd.apple.mpegurl"
            else -> "video/*"
        }
        return OffloadCandidate(
            displayTitle = title,
            targetUri = cleanUrl,
            isLocalFile = false,
            mimeType = mime
        )
    }

    fun detectFromLocalFile(file: File): OffloadCandidate? {
        if (!file.isFile) return null
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext !in LOCAL_MEDIA_EXTS) return null
        val mime = runCatching { MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext) }.getOrNull()
            ?: when (ext) {
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "mov" -> "video/quicktime"
                "avi" -> "video/x-msvideo"
                "ts" -> "video/mp2t"
                "flv" -> "video/x-flv"
                else -> "video/*"
            }
        return OffloadCandidate(
            displayTitle = file.name,
            targetUri = file.absolutePath,
            isLocalFile = true,
            mimeType = mime
        )
    }

    fun buildLaunchIntent(context: Context, candidate: OffloadCandidate): Intent {
        return if (candidate.isLocalFile) {
            val file = File(candidate.targetUri)
            val contentUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrElse { Uri.fromFile(file) }
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, candidate.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(candidate.targetUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun launchInNativePlayer(context: Context, candidate: OffloadCandidate): Result<Unit> = runCatching {
        if (MediaOffloadController.requestOpen(
                context = context,
                source = candidate.targetUri,
                displayTitle = candidate.displayTitle,
                allowedRootDir = if (candidate.isLocalFile) context.filesDir else null
            )
        ) {
            return@runCatching
        }
        context.startActivity(buildLaunchIntent(context, candidate))
    }
}
