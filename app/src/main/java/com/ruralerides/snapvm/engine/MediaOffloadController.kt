package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale

/**
 * Play-safe hardware video & web/YouTube offload router.
 *
 * Routes local Linux/Wine/QEMU video files to Android's built-in hardware `MediaCodec` player
 * and routes YouTube/web video links to a hardware-accelerated, fully sandboxed Android `WebView`
 * — ZERO `yt-dlp` scraping, ZERO third-party bloat, smooth 60 FPS hardware decode on every device.
 */
object MediaOffloadController {

    private const val PREFS_NAME = "snapvm_media_offload_prefs"
    private const val KEY_WEB_OFFLOAD_ENABLED = "in_app_web_video_offload_enabled"

    private val LOCAL_VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "ts", "3gp")

    private val WEB_VIDEO_HOST_SUFFIXES = listOf(
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "vimeo.com",
        "twitch.tv",
        "dailymotion.com",
        "streamable.com"
    )

    enum class PlaybackMode(val label: String) {
        LOCAL_MEDIACODEC("Hardware MediaCodec"),
        WEB_HARDWARE_WEBVIEW("Sandboxed Hardware WebView"),
        EXTERNAL_APP("External Browser / App")
    }

    data class MediaPlaybackRequest(
        val id: Long = System.nanoTime(),
        val source: String,
        val displayTitle: String,
        val mode: PlaybackMode,
        val isLocalFile: Boolean,
        val mimeType: String
    )

    private val _activeRequest = MutableStateFlow<MediaPlaybackRequest?>(null)
    val activeRequest: StateFlow<MediaPlaybackRequest?> = _activeRequest.asStateFlow()

    private val _webOffloadEnabled = MutableStateFlow(true)
    val webOffloadEnabled: StateFlow<Boolean> = _webOffloadEnabled.asStateFlow()

    @Volatile
    private var prefsLoaded = false

    fun ensurePrefsLoaded(context: Context) {
        if (prefsLoaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _webOffloadEnabled.value = prefs.getBoolean(KEY_WEB_OFFLOAD_ENABLED, true)
        prefsLoaded = true
    }

    fun setWebOffloadEnabled(context: Context, enabled: Boolean) {
        _webOffloadEnabled.value = enabled
        prefsLoaded = true
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WEB_OFFLOAD_ENABLED, enabled)
            .apply()
    }

    fun isWebVideoUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("m.") ?: return false
        if (WEB_VIDEO_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }) return true
        val pathLower = uri.path.orEmpty().lowercase(Locale.ROOT)
        return LOCAL_VIDEO_EXTENSIONS.any { pathLower.endsWith(".$it") } || pathLower.endsWith(".m3u8")
    }

    fun isLocalMediaPath(rawPath: String): Boolean {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("https://")) return false
        val clean = lower.removePrefix("file://").substringBefore('?')
        return LOCAL_VIDEO_EXTENSIONS.any { clean.endsWith(".$it") }
    }

    fun inferMimeType(source: String): String {
        val clean = source.lowercase(Locale.ROOT).substringBefore('?')
        return when {
            clean.endsWith(".mp4") || clean.endsWith(".m4v") -> "video/mp4"
            clean.endsWith(".webm") -> "video/webm"
            clean.endsWith(".mkv") -> "video/x-matroska"
            clean.endsWith(".mov") -> "video/quicktime"
            clean.endsWith(".avi") -> "video/x-msvideo"
            clean.endsWith(".ts") -> "video/mp2t"
            clean.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
            clean.endsWith(".3gp") -> "video/3gpp"
            else -> "video/*"
        }
    }

    /**
     * Resolves the safest, highest-FPS playback target without any `yt-dlp` scraping.
     */
    fun resolvePlaybackMode(
        source: String,
        webOffloadToggleOn: Boolean = _webOffloadEnabled.value
    ): PlaybackMode {
        val trimmed = source.trim()
        if (isLocalMediaPath(trimmed)) return PlaybackMode.LOCAL_MEDIACODEC
        if (isWebVideoUrl(trimmed)) {
            return if (webOffloadToggleOn) PlaybackMode.WEB_HARDWARE_WEBVIEW else PlaybackMode.EXTERNAL_APP
        }
        return if (webOffloadToggleOn && SnapApiBridgeServer.isSafeExternalUrl(trimmed)) {
            PlaybackMode.WEB_HARDWARE_WEBVIEW
        } else {
            PlaybackMode.EXTERNAL_APP
        }
    }

    /**
     * Enqueues a safe local video file or http/https web/YouTube URL for the in-app hardware player.
     * For local files, verifies canonical containment inside [allowedRootDir] when provided.
     */
    fun buildRequest(
        source: String,
        displayTitle: String? = null,
        forceMode: PlaybackMode? = null,
        allowedRootDir: File? = null
    ): MediaPlaybackRequest? {
        val trimmed = source.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return null

        val isLocal = isLocalMediaPath(trimmed)
        val normalizedSource = if (isLocal) trimmed.removePrefix("file://") else trimmed

        if (isLocal) {
            if (allowedRootDir != null) {
                val rootCanon = runCatching { allowedRootDir.canonicalFile }.getOrNull() ?: return null
                val targetCanon = runCatching { File(normalizedSource).canonicalFile }.getOrNull() ?: return null
                val inside = targetCanon.path == rootCanon.path ||
                    targetCanon.path.startsWith(rootCanon.path + File.separator)
                if (!inside) return null
            }
        } else if (!SnapApiBridgeServer.isSafeExternalUrl(normalizedSource)) {
            return null
        }

        val mode = forceMode ?: resolvePlaybackMode(normalizedSource)
        if (mode == PlaybackMode.EXTERNAL_APP) return null

        val title = displayTitle?.takeIf { it.isNotBlank() } ?: run {
            val lower = normalizedSource.lowercase(Locale.ROOT)
            when {
                lower.contains("youtube.com") || lower.contains("youtu.be") -> "YouTube — Hardware 60fps"
                lower.contains("vimeo.com") -> "Vimeo — Hardware 60fps"
                lower.contains("twitch.tv") -> "Twitch — Hardware 60fps"
                isLocal -> File(normalizedSource).name.ifBlank { "Local Video" }
                else -> normalizedSource.substringAfterLast('/').substringBefore('?').ifBlank { "Web Video" }
            }
        }

        return MediaPlaybackRequest(
            source = normalizedSource,
            displayTitle = title.take(96),
            mode = mode,
            isLocalFile = isLocal,
            mimeType = inferMimeType(normalizedSource)
        )
    }

    /**
     * Opens [source] in the in-app hardware player if valid and offload is enabled.
     * Returns `true` if queued for the in-app player, `false` if caller should fall back externally.
     */
    fun requestOpen(
        context: Context? = null,
        source: String,
        displayTitle: String? = null,
        forceMode: PlaybackMode? = null,
        allowedRootDir: File? = context?.filesDir
    ): Boolean {
        if (context != null) ensurePrefsLoaded(context)
        val req = buildRequest(
            source = source,
            displayTitle = displayTitle,
            forceMode = forceMode,
            allowedRootDir = allowedRootDir
        ) ?: return false
        _activeRequest.value = req
        return true
    }

    fun dismiss() {
        _activeRequest.value = null
    }

    /**
     * Resolves a guest container path (e.g. `/root/SnapShared/movie.mp4`) into a host file path
     * inside [containerRoot] safely, rejecting path traversal.
     */
    fun resolveGuestMediaPath(containerRoot: File, guestOrHostPath: String): File? {
        val clean = guestOrHostPath.trim().removePrefix("file://")
        if (clean.isEmpty() || clean.any { it.isISOControl() }) return null
        val rootCanon = runCatching { containerRoot.canonicalFile }.getOrNull() ?: return null
        val candidate = if (clean.startsWith(rootCanon.path)) {
            File(clean)
        } else {
            File(rootCanon, clean.trimStart('/'))
        }
        val candCanon = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        val inside = candCanon.path == rootCanon.path ||
            candCanon.path.startsWith(rootCanon.path + File.separator)
        return if (inside && candCanon.isFile) candCanon else null
    }
}
