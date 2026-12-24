package com.ruralerides.snapvm.engine

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Locale

/**
 * Section 8: SnapAPI Loopback Android-Guest IPC Bridge (`127.0.0.1`).
 *
 * Exposes a token-authenticated localhost HTTP/JSON daemon strictly on `Dispatchers.IO`
 * so SnapShell, SnapLinux, and Wine utilities can call:
 * - `POST /v1/notify`   (`snap-notify`)
 * - `GET|POST /v1/clip` (`snap-clip`)
 * - `GET /v1/telemetry` (`snap-battery`, `snap-thermals`)
 * - `POST /v1/open`     (`snap-open-android`)
 * - `GET /v1/health`    (liveness check)
 */
object SnapApiBridgeServer {

    const val DEFAULT_PORT = 17891
    private const val NOTIF_CHANNEL_ID = "snapvm_snapapi_events"

    data class HostTelemetrySnapshot(
        val batteryPercent: Int,
        val isCharging: Boolean,
        val batteryTempC: Float,
        val thermalStatus: String
    )

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var serverJob: Job? = null

    @Volatile
    var sessionToken: String = generateSessionToken()
        private set

    @Volatile
    var activePort: Int = DEFAULT_PORT
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun isRunning(): Boolean = serverSocket?.let { !it.isClosed } == true

    private fun generateSessionToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private val activeClients = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()

    @Synchronized
    fun start(context: Context, preferredPort: Int = DEFAULT_PORT): Int {
        if (isRunning()) return activePort
        val appCtx = context.applicationContext
        val sock = runCatching {
            ServerSocket(preferredPort, 16, InetAddress.getByName("127.0.0.1"))
        }.getOrElse {
            runCatching { ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) }.getOrNull()
        } ?: return activePort

        sessionToken = generateSessionToken()
        serverSocket = sock
        activePort = sock.localPort

        serverJob = scope.launch {
            while (isActive && !sock.isClosed) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                activeClients.add(client)
                launch {
                    try {
                        handleClient(appCtx, client)
                    } finally {
                        activeClients.remove(client)
                        runCatching { client.close() }
                    }
                }
            }
        }
        return activePort
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeClients.forEach { s -> runCatching { s.close() } }
        activeClients.clear()
        serverJob?.cancel()
        serverJob = null
    }

    private fun handleClient(context: Context, socket: Socket) {
        socket.use { s ->
            s.soTimeout = 4_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val reqLine = reader.readLine() ?: return
            val parts = reqLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.ROOT)
            val path = parts[1].substringBefore('?')

            val headers = linkedMapOf<String, String>()
            var headerLines = 0
            while (headerLines < 64) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                headerLines++
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                        line.substring(colon + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 65536) ?: 0
            val bodyChars = CharArray(contentLength)
            if (contentLength > 0) {
                var offset = 0
                while (offset < contentLength) {
                    val r = reader.read(bodyChars, offset, contentLength - offset)
                    if (r <= 0) break
                    offset += r
                }
            }
            val bodyStr = String(bodyChars)

            // Health endpoint is public on loopback; all other endpoints require bearer or X-SnapAPI-Token header
            if (path != "/v1/health") {
                val auth = headers["authorization"].orEmpty()
                val altToken = headers["x-snapapi-token"].orEmpty()
                val bearerOk = RootfsSafeIo.constantTimeEquals("Bearer $sessionToken", auth)
                val headerOk = altToken.isNotEmpty() && RootfsSafeIo.constantTimeEquals(sessionToken, altToken)
                if (!bearerOk && !headerOk) {
                    writeJsonResponse(s, 401, JSONObject().put("error", "unauthorized"))
                    return
                }
            }

            when {
                path == "/v1/health" -> {
                    writeJsonResponse(
                        s, 200,
                        JSONObject()
                            .put("status", "ok")
                            .put("service", "SnapAPI")
                            .put("port", activePort)
                    )
                }
                path == "/v1/telemetry" -> {
                    val t = readDeviceTelemetry(context)
                    writeJsonResponse(
                        s, 200,
                        JSONObject()
                            .put("batteryPercent", t.batteryPercent)
                            .put("isCharging", t.isCharging)
                            .put("batteryTempC", t.batteryTempC)
                            .put("thermalStatus", t.thermalStatus)
                    )
                }
                path == "/v1/notify" && method == "POST" -> {
                    val json = runCatching { JSONObject(bodyStr) }.getOrDefault(JSONObject())
                    val title = json.optString("title", AppBrandConfig.APP_NAME)
                    val message = json.optString("message", json.optString("body", "Guest event triggered"))
                    postLocalNotification(context, title, message)
                    writeJsonResponse(s, 200, JSONObject().put("sent", true))
                }
                (path == "/v1/clip" || path == "/v1/clipboard") && method == "GET" -> {
                    writeJsonResponse(s, 200, JSONObject().put("text", readClipboardText(context)))
                }
                (path == "/v1/clip" || path == "/v1/clipboard") && method == "POST" -> {
                    val json = runCatching { JSONObject(bodyStr) }.getOrDefault(JSONObject())
                    val text = json.optString("text", "")
                    writeClipboardText(context, text)
                    writeJsonResponse(s, 200, JSONObject().put("copied", text.length))
                }
                (path == "/v1/open" || path == "/v1/open-url") && method == "POST" -> {
                    val json = runCatching { JSONObject(bodyStr) }.getOrDefault(JSONObject())
                    val url = json.optString("url", "")
                    val forceExternal = json.optBoolean("external", false)
                    val ok = if (!forceExternal && MediaOffloadController.isWebVideoUrl(url) &&
                        MediaOffloadController.requestOpen(context, url)
                    ) {
                        true
                    } else {
                        openSafeExternalUrl(context, url)
                    }
                    writeJsonResponse(
                        s,
                        if (ok) 200 else 400,
                        JSONObject().put("opened", ok).put("offloaded", !forceExternal && MediaOffloadController.isWebVideoUrl(url))
                    )
                }
                path == "/v1/open-media" && method == "POST" -> {
                    val json = runCatching { JSONObject(bodyStr) }.getOrDefault(JSONObject())
                    val target = json.optString("target", json.optString("url", json.optString("path", "")))
                    val title = json.optString("title", "").takeIf { it.isNotBlank() }
                    val ok = MediaOffloadController.requestOpen(
                        context = context,
                        source = target,
                        displayTitle = title,
                        allowedRootDir = context.filesDir
                    ) || openSafeExternalUrl(context, target)
                    writeJsonResponse(s, if (ok) 200 else 400, JSONObject().put("opened", ok))
                }
                else -> {
                    writeJsonResponse(s, 404, JSONObject().put("error", "not_found"))
                }
            }
        }
    }

    private fun writeJsonResponse(socket: Socket, code: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val statusText = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            else -> "Not Found"
        }
        val header = "HTTP/1.1 $code $statusText\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        val out = socket.getOutputStream()
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    fun readDeviceTelemetry(context: Context): HostTelemetrySnapshot {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val tempC = tempTenths / 10.0f

        val thermalLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            when (pm?.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Hot (Throttling)"
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Critical"
                else -> "Nominal"
            }
        } else {
            if (tempC >= 43f) "Hot" else if (tempC >= 38f) "Warm" else "Nominal"
        }
        return HostTelemetrySnapshot(pct, charging, tempC, thermalLabel)
    }

    fun dispatchDesktopNotification(context: Context, title: String, message: String) {
        postLocalNotification(context, title, message)
    }

    fun postLocalNotification(context: Context, title: String, message: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    NOTIF_CHANNEL_ID,
                    "SnapAPI Guest Notifications",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                nm.createNotificationChannel(ch)
            }
            val notif = NotificationCompat.Builder(context, NOTIF_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title.take(80))
                .setContentText(message.take(240))
                .setAutoCancel(true)
                .build()
            nm.notify((System.currentTimeMillis() and 0x7FFF).toInt() + 9000, notif)
        }
    }

    fun readClipboardText(context: Context): String {
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        }.getOrDefault("")
    }

    fun writeClipboardText(context: Context, text: String) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("SnapAPI", text))
        }
    }

    fun isSafeExternalUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
    }

    fun openSafeExternalUrl(context: Context, url: String): Boolean {
        if (!isSafeExternalUrl(url)) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
