package com.ruralerides.snapvm.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class WebcamBridgeState(
    val isStreaming: Boolean = false,
    val useFrontCamera: Boolean = true,
    val httpPort: Int = 8095,
    val connectedClients: Int = 0,
    val error: String? = null
) {
    val guestUrl: String get() = "http://10.0.2.2:$httpPort/video"
}

/**
 * Streams the phone's front/rear CameraX feed (720p max) as live MJPEG over `127.0.0.1:<port>/video`
 * so the guest OS can open `http://10.0.2.2:<port>/video` with zero root and standard CAMERA consent.
 */
class PhoneCameraWebcamBridge(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(WebcamBridgeState())
    val state: StateFlow<WebcamBridgeState> = _state.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private val cameraActive = AtomicBoolean(false)

    @Volatile
    private var latestJpegFrame: ByteArray? = null

    private val clientLock = Any()
    private val activeClientOutputs = mutableListOf<OutputStream>()

    fun start(
        lifecycleOwner: LifecycleOwner? = null,
        useFrontCamera: Boolean = _state.value.useFrontCamera,
        port: Int = 8095
    ): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            _state.value = _state.value.copy(error = "Camera permission is required to stream webcam to VM.")
            return null
        }
        stop()
        val boundPort = startHttpMjpegServer(preferredPort = port) ?: return null
        if (lifecycleOwner != null) {
            bindCamera(lifecycleOwner, useFrontCamera)
        }
        return "http://10.0.2.2:$boundPort/video"
    }

    fun attachCameraLifecycle(lifecycleOwner: LifecycleOwner, useFrontCamera: Boolean = _state.value.useFrontCamera) {
        if (_state.value.isStreaming &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        ) {
            bindCamera(lifecycleOwner, useFrontCamera)
        }
    }

    fun switchCamera(lifecycleOwner: LifecycleOwner) {
        val nextFront = !_state.value.useFrontCamera
        _state.value = _state.value.copy(useFrontCamera = nextFront)
        if (_state.value.isStreaming) {
            bindCamera(lifecycleOwner, nextFront)
        }
    }

    fun stop() {
        cameraActive.set(false)
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        cameraProvider = null
        serverJob?.cancel()
        serverJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        activeClientSockets.forEach { s -> runCatching { s.close() } }
        activeClientSockets.clear()
        synchronized(clientLock) {
            activeClientOutputs.clear()
        }
        _state.value = _state.value.copy(isStreaming = false, connectedClients = 0)
    }

    private val activeClientSockets = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()

    private fun startHttpMjpegServer(preferredPort: Int = 8095): Int? {
        var boundSocket: ServerSocket? = null
        var boundPort = preferredPort
        val candidates = listOf(preferredPort) + (8095..8110) + (18082..18099)
        for (candidatePort in candidates.distinct()) {
            try {
                boundSocket = ServerSocket(candidatePort, 8, InetAddress.getByName("127.0.0.1"))
                boundPort = candidatePort
                break
            } catch (_: Exception) {
            }
        }
        val ss = boundSocket ?: run {
            _state.value = _state.value.copy(isStreaming = false, error = "Unable to bind MJPEG HTTP port.")
            return null
        }
        serverSocket = ss
        _state.value = _state.value.copy(isStreaming = true, httpPort = boundPort, error = null)
        serverJob = scope.launch(Dispatchers.IO) {
            while (!ss.isClosed) {
                try {
                    val client = ss.accept()
                    activeClientSockets.add(client)
                    launch(Dispatchers.IO) {
                        try {
                            handleMjpegClient(client)
                        } finally {
                            activeClientSockets.remove(client)
                            runCatching { client.close() }
                        }
                    }
                } catch (_: Exception) {
                    break
                }
            }
        }
        return boundPort
    }

    private fun handleMjpegClient(socket: Socket) {
        try {
            socket.use { sock ->
                val reader = sock.getInputStream().bufferedReader()
                val requestLine = reader.readLine() ?: ""
                while (reader.readLine()?.isNotEmpty() == true) { /* drain headers */ }
                val out = sock.getOutputStream()

                if (requestLine.contains("GET / ") || requestLine.contains("GET /index")) {
                    val html = "<html><body style='margin:0;background:#000'><img src='/video' style='width:100%;height:auto'/></body></html>"
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${html.length}\r\nConnection: close\r\n\r\n$html"
                    out.write(header.toByteArray(Charsets.UTF_8))
                    out.flush()
                    return
                }

                val header = (
                    "HTTP/1.1 200 OK\r\n" +
                        "Connection: close\r\n" +
                        "Cache-Control: no-cache\r\n" +
                        "Pragma: no-cache\r\n" +
                        "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII)
                out.write(header)
                out.flush()

                synchronized(clientLock) {
                    activeClientOutputs.add(out)
                    _state.value = _state.value.copy(connectedClients = activeClientOutputs.size)
                }
                try {
                    while (_state.value.isStreaming && !sock.isClosed) {
                        val jpeg = latestJpegFrame
                        if (jpeg != null) {
                            val partHeader = "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n"
                                .toByteArray(Charsets.US_ASCII)
                            out.write(partHeader)
                            out.write(jpeg)
                            out.write("\r\n".toByteArray(Charsets.US_ASCII))
                            out.flush()
                        }
                        Thread.sleep(66L)
                    }
                } finally {
                    synchronized(clientLock) {
                        activeClientOutputs.remove(out)
                        _state.value = _state.value.copy(connectedClients = activeClientOutputs.size)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun bindCamera(lifecycleOwner: LifecycleOwner, useFront: Boolean) {
        val mainExec = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                provider.unbindAll()

                cameraActive.set(true)
                val safeExecutor = Executor { task ->
                    if (!cameraActive.get()) return@Executor
                    runCatching {
                        sharedAnalysisExecutor.execute {
                            if (cameraActive.get()) {
                                runCatching { task.run() }
                            }
                        }
                    }
                }
                val resSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                        )
                    )
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(safeExecutor) { imageProxy ->
                    try {
                        if (cameraActive.get()) {
                            latestJpegFrame = imageProxyToJpeg(imageProxy)
                        }
                    } catch (_: Throwable) {
                    } finally {
                        runCatching { imageProxy.close() }
                    }
                }

                val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                provider.bindToLifecycle(lifecycleOwner, selector, analysis)
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "CameraX bind error: ${e.message ?: e.javaClass.simpleName}")
            }
        }, mainExec)
    }

    private fun imageProxyToJpeg(image: ImageProxy): ByteArray? {
        val yPlane = image.planes.getOrNull(0) ?: return null
        val uPlane = image.planes.getOrNull(1) ?: return null
        val vPlane = image.planes.getOrNull(2) ?: return null

        val ySize = yPlane.buffer.remaining()
        val uSize = uPlane.buffer.remaining()
        val vSize = vPlane.buffer.remaining()
        val nv21 = ByteArray(ySize + uSize + vSize)
        yPlane.buffer.get(nv21, 0, ySize)
        vPlane.buffer.get(nv21, ySize, vSize)
        uPlane.buffer.get(nv21, ySize + vSize, uSize)

        val yuv = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        val out = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, image.width, image.height), 72, out)
        return out.toByteArray()
    }

    companion object {
        private val sharedAnalysisExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "SnapVM-CameraX-Analysis").apply { isDaemon = true }
        }
    }
}
