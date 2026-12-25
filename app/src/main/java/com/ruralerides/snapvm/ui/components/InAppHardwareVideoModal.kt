package com.ruralerides.snapvm.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.ruralerides.snapvm.engine.MediaOffloadController
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import java.io.File

/**
 * In-App Hardware-Accelerated `MediaCodec` Video Player & Sandboxed Android `WebView` Offload.
 *
 * - Local videos (`MP4`, `MKV`, `WebM`, `MOV`, `TS`) play directly through Android's hardware
 *   `MediaCodec` pipeline via `VideoView` / `MediaController` at silky 60 FPS with minimal CPU.
 * - YouTube / web video links render inside a hardware-accelerated, fully sandboxed Android
 *   `WebView` with Safe Browsing (zero `yt-dlp` scraping, full Android renderer isolation).
 */
@Composable
fun InAppHardwareVideoModal(
    request: MediaOffloadController.MediaPlaybackRequest,
    onDismiss: () -> Unit,
    accentColor: Color = Color(0xFF0EA5E9)
) {
    val context = LocalContext.current
    var isLoading by remember(request.id) { mutableStateOf(true) }
    var errorMessage by remember(request.id) { mutableStateOf<String?>(null) }
    var fullscreenCustomView by remember(request.id) { mutableStateOf<View?>(null) }
    var customViewCallback by remember(request.id) { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var webViewRef by remember(request.id) { mutableStateOf<WebView?>(null) }

    BackHandler {
        when {
            fullscreenCustomView != null -> {
                customViewCallback?.onCustomViewHidden()
                fullscreenCustomView = null
                customViewCallback = null
            }
            webViewRef?.canGoBack() == true -> webViewRef?.goBack()
            else -> onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070A0F))
            .navigationBarsPadding()
            .semantics { isTraversalGroup = true }
            .testTag("in_app_hardware_video_modal")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar with sandbox badge, external handoff, and close action
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0B111A))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.PlayCircle,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = request.displayTitle,
                        color = Color(0xFFF1F5F9),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (request.isLocalFile) {
                                "Hardware MediaCodec • Local 60fps"
                            } else {
                                "Sandboxed Hardware WebView • MediaCodec"
                            },
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = {
                        if (request.isLocalFile) {
                            runCatching {
                                val file = File(request.source)
                                val uri = runCatching {
                                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                }.getOrElse { Uri.fromFile(file) }
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, request.mimeType)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }
                        } else {
                            SnapApiBridgeServer.openSafeExternalUrl(context, request.source)
                        }
                    },
                    modifier = Modifier.testTag("in_app_video_open_external_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Open in external app",
                        tint = Color(0xFFCBD5E1)
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("in_app_video_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close hardware player",
                        tint = Color(0xFFF1F5F9)
                    )
                }
            }

            // Player body
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (request.isLocalFile) {
                    LocalMediaCodecPlayerView(
                        filePath = request.source,
                        onReady = { isLoading = false },
                        onError = { msg ->
                            isLoading = false
                            errorMessage = msg
                        }
                    )
                } else {
                    SandboxedHardwareWebVideoView(
                        url = request.source,
                        onWebViewCreated = { webViewRef = it },
                        onPageReady = { isLoading = false },
                        onEnterFullscreen = { view, callback ->
                            fullscreenCustomView = view
                            customViewCallback = callback
                        },
                        onExitFullscreen = {
                            fullscreenCustomView = null
                            customViewCallback = null
                        },
                        onError = { msg ->
                            isLoading = false
                            errorMessage = msg
                        }
                    )
                }

                if (isLoading && errorMessage == null) {
                    CircularProgressIndicator(
                        color = accentColor,
                        modifier = Modifier.size(40.dp)
                    )
                }

                errorMessage?.let { msg ->
                    Surface(
                        color = Color(0xFF111827),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Playback Notice",
                                color = Color(0xFFF8FAFC),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = msg,
                                color = Color(0xFFCBD5E1),
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }

        // Fullscreen HTML5 video container overlay
        fullscreenCustomView?.let { customView ->
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        (customView.parent as? ViewGroup)?.removeView(customView)
                        addView(customView)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun LocalMediaCodecPlayerView(
    filePath: String,
    onReady: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val videoView = remember(filePath) {
        VideoView(context).apply {
            val controller = MediaController(context)
            controller.setAnchorView(this)
            setMediaController(controller)
            setOnPreparedListener { mp ->
                mp.isLooping = false
                onReady()
                start()
            }
            setOnErrorListener { _, what, extra ->
                onError("Unable to play local video via hardware MediaCodec (code $what/$extra). Try opening externally.")
                true
            }
            val file = File(filePath)
            if (file.exists() && file.isFile) {
                val uri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrElse { Uri.fromFile(file) }
                setVideoURI(uri)
            } else {
                onError("Video file not found: ${file.name}")
            }
        }
    }

    DisposableEffect(videoView) {
        onDispose {
            runCatching { videoView.stopPlayback() }
        }
    }

    AndroidView(
        factory = { videoView },
        modifier = Modifier
            .fillMaxSize()
            .testTag("local_mediacodec_video_view")
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedHardwareWebVideoView(
    url: String,
    onWebViewCreated: (WebView) -> Unit,
    onPageReady: () -> Unit,
    onEnterFullscreen: (View, WebChromeClient.CustomViewCallback) -> Unit,
    onExitFullscreen: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val webView = remember(url) {
        WebView(context).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                useWideViewPort = true
                loadWithOverviewMode = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    safeBrowsingEnabled = true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val reqUrl = request?.url?.toString().orEmpty()
                    return !SnapApiBridgeServer.isSafeExternalUrl(reqUrl)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    onPageReady()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view != null && callback != null) {
                        onEnterFullscreen(view, callback)
                    }
                }

                override fun onHideCustomView() {
                    onExitFullscreen()
                }
            }
            onWebViewCreated(this)
            if (SnapApiBridgeServer.isSafeExternalUrl(url)) {
                loadUrl(url)
            } else {
                onError("Blocked unsafe URL scheme.")
            }
        }
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.clearCache(false)
                webView.onPause()
                webView.removeAllViews()
                webView.destroy()
            }
        }
    }

    AndroidView(
        factory = { webView },
        modifier = Modifier
            .fillMaxSize()
            .testTag("sandboxed_hardware_webview")
    )
}
