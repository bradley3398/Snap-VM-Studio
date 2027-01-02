package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.ruralerides.snapvm.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection

private fun safeBuildString(defaultVal: String, getter: () -> String?): String =
    runCatching { getter()?.takeIf { it.isNotBlank() } }.getOrNull() ?: defaultVal

data class RelayHostInfoSnapshot(
    val deviceModel: String = safeBuildString("Android Device") { Build.MODEL },
    val manufacturer: String = safeBuildString("Android") { Build.MANUFACTURER },
    val socName: String = safeBuildString("ARM64 SoC") {
        if (Build.VERSION.SDK_INT >= 31 && !Build.SOC_MODEL.isNullOrBlank()) Build.SOC_MODEL else Build.HARDWARE
    },
    val gpuName: String = "Adreno / Vulkan GPU",
    val viewportWidth: Int = 1280,
    val viewportHeight: Int = 720,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = true,
    val hostTotalRamMb: Long = 8192L,
    val hostAvailableRamMb: Long = 4096L,
    val socTempC: Float = 0f,
    val displayPath: String = "QGE 3D-AHB",
    val targetHz: Int = 60,
    val vmId: Int = 0,
    val vmName: String = "SnapVM Guest",
    val appVersion: String = safeBuildString("1.0") { BuildConfig.VERSION_NAME },
    val directStorageReady: Boolean = false,
    val keyCaptureEnabled: Boolean = false,
    val shizukuReady: Boolean = false,
    val updateAvailable: Boolean = false
)

data class RelayContinuityEvent(
    val seq: Long,
    val type: String,
    val title: String,
    val message: String,
    val width: Int = 0,
    val height: Int = 0,
    val url: String = "",
    val filename: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

data class RelayCatalogPackage(
    val id: String,
    val title: String,
    val category: String,
    val osMatch: String,
    val versionLabel: String,
    val description: String,
    val fileName: String,
    val primaryUrl: String,
    val fallbackUrl: String? = null,
    val githubRepo: String? = null,
    val githubAssetPattern: String? = null,
    val directoryIndexUrl: String? = null,
    val directoryFilePattern: String? = null,
    val targetOs: String = "all",
    val installHint: String = "installer_exe"
)

interface RelaySnapshotBridge {
    fun listSnapshots(): Pair<Boolean, List<QmpVmSnapshotInfo>>
    fun saveSnapshot(label: String): QmpResponse
    fun deleteSnapshot(label: String): QmpResponse
}

/**
 * Localhost-only (127.0.0.1) Android Host, Continuity, Official TLS 1.3 Software Relay,
 * Host Share, Screenshot & QMP Snapshot Time-Machine server.
 *
 * QEMU SLIRP maps host `127.0.0.1:18745` directly to guest `http://10.0.2.2:18745`,
 * allowing Windows XP/Vista/7/8/10/11 guests to download verified official packages via Android's
 * modern TLS 1.3 stack, exchange files with `files/snap_shared_fabric`, receive live viewport
 * rotation/DeX/battery/thermal events, and drive live QMP snapshots without exposing any LAN port.
 */
class SnapGuestRelayServer(
    private val sharedFabricDir: File,
    private val downloadCacheDir: File,
    private val bindPort: Int = DEFAULT_PORT,
    private val hostInfoProvider: () -> RelayHostInfoSnapshot = { RelayHostInfoSnapshot() },
    private val snapshotBridgeProvider: () -> RelaySnapshotBridge? = { null },
    private val openUrlHandler: (String) -> Boolean = { false },
    private val clipboardProvider: (() -> String?)? = null,
    private val clipboardSetter: ((String) -> Boolean)? = null,
    val snapLinkBridge: SnapLinkBridge = SnapLinkBridge(),
    val snapAiEngine: SnapAiEngine = SnapAiEngine(),
    private val printHandler: ((String, ByteArray) -> SnapPrintBridge.ValidationResult)? = null,
    private val sensorBridge: SnapSensorBridge? = null,
    val appLauncherBridge: SnapAndroidAppLauncherBridge = SnapAndroidAppLauncherBridge(prefs = snapLinkBridge.prefs),
    private val logCallback: (String, String) -> Unit = { _, _ -> }
) {
    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var workerExecutor: ExecutorService? = null

    private val eventSeq = AtomicLong(0L)
    private val events = CopyOnWriteArrayList<RelayContinuityEvent>()
    private val lastSaveVmAtMs = AtomicLong(0L)
    private val clipboardLock = Any()
    @Volatile
    private var clipboardText: String = ""
    private val clipboardSeq = AtomicLong(0L)
    private val clipboardUpdatedMs = AtomicLong(0L)

    val actualPort: Int
        get() = serverSocket?.localPort ?: bindPort

    fun isRunning(): Boolean = running.get()

    @Synchronized
    fun start(): Boolean {
        if (running.get()) return true
        return try {
            sharedFabricDir.mkdirs()
            downloadCacheDir.mkdirs()
            val loopback = InetAddress.getByName("127.0.0.1")
            val sock = ServerSocket(bindPort, 32, loopback).apply {
                reuseAddress = true
                soTimeout = 1500
            }
            serverSocket = sock
            running.set(true)
            acceptExecutor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "SnapGuestRelay-Accept").apply { isDaemon = true }
            }
            workerExecutor = ThreadPoolExecutor(
                2,
                MAX_WORKER_THREADS,
                30L,
                TimeUnit.SECONDS,
                ArrayBlockingQueue(MAX_WORKER_QUEUE_CAPACITY)
            ) { r ->
                Thread(r, "SnapGuestRelay-Worker").apply { isDaemon = true }
            }
            acceptExecutor?.execute { acceptLoop(sock) }
            logCallback("SYSTEM", "[SNAPVM-RELAY] Listening strictly on 127.0.0.1:${sock.localPort} (guest http://10.0.2.2:${sock.localPort})")
            true
        } catch (e: Exception) {
            running.set(false)
            runCatching { serverSocket?.close() }
            serverSocket = null
            logCallback("STDERR", "[SNAPVM-RELAY] Failed to bind 127.0.0.1:$bindPort: ${e.message}")
            false
        }
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptExecutor?.shutdownNow() }
        runCatching { workerExecutor?.shutdownNow() }
        acceptExecutor = null
        workerExecutor = null
        logCallback("SYSTEM", "[SNAPVM-RELAY] Stopped localhost relay server.")
    }

    fun pushContinuityEvent(
        type: String,
        title: String,
        message: String,
        width: Int = 0,
        height: Int = 0,
        url: String = "",
        filename: String = ""
    ): RelayContinuityEvent {
        val evt = RelayContinuityEvent(
            seq = eventSeq.incrementAndGet(),
            type = type,
            title = title,
            message = message,
            width = width,
            height = height,
            url = url,
            filename = filename,
            timestampMs = System.currentTimeMillis()
        )
        events.add(evt)
        while (events.size > MAX_EVENT_HISTORY) {
            runCatching { events.removeAt(0) }
        }
        return evt
    }

    fun clearEvents() {
        events.clear()
    }

    private fun acceptLoop(sock: ServerSocket) {
        while (running.get() && !sock.isClosed) {
            try {
                val client = sock.accept()
                if (!client.inetAddress.isLoopbackAddress) {
                    runCatching { client.close() }
                    continue
                }
                client.soTimeout = CLIENT_SOCKET_TIMEOUT_MS
                val exec = workerExecutor
                if (exec == null) {
                    runCatching { client.close() }
                    continue
                }
                try {
                    exec.execute { handleClient(client) }
                } catch (_: RejectedExecutionException) {
                    runCatching {
                        val out = client.getOutputStream()
                        writeJson(out, 503, "Service Unavailable", JSONObject().put("error", "Relay worker queue full"))
                    }
                    runCatching { client.close() }
                }
            } catch (_: SocketTimeoutException) {
                // Poll running flag
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(client: Socket) {
        var output: BufferedOutputStream? = null
        try {
            val input = BufferedInputStream(client.getInputStream(), 16 * 1024)
            output = BufferedOutputStream(client.getOutputStream(), 16 * 1024)

            val requestLine = readAsciiLine(input, MAX_HEADER_LINE_BYTES) ?: return
            val parts = requestLine.trim().split(' ')
            if (parts.size < 2) {
                writeJson(output, 400, "Bad Request", JSONObject().put("error", "Malformed HTTP request line"))
                return
            }
            val method = parts[0].uppercase(Locale.US)
            val rawTarget = parts[1]

            val headers = linkedMapOf<String, String>()
            var headerCount = 0
            while (headerCount < 64) {
                val line = readAsciiLine(input, MAX_HEADER_LINE_BYTES) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val k = line.substring(0, colon).trim().lowercase(Locale.US)
                    val v = line.substring(colon + 1).trim()
                    headers[k] = v
                }
                headerCount++
            }

            val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val qIdx = rawTarget.indexOf('?')
            val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
            val queryParams = if (qIdx >= 0) parseQueryParams(rawTarget.substring(qIdx + 1)) else emptyMap()

            when {
                method == "GET" && path == "/api/ping" -> handlePing(output)
                method == "GET" && path == "/api/hostinfo" -> handleHostInfo(output)
                method == "GET" && path == "/api/events" -> handleEvents(output, queryParams)
                method == "GET" && path == "/api/catalog" -> handleCatalog(output)
                method == "GET" && path == "/api/download" -> handleDownload(output, queryParams)
                method == "GET" && path == "/api/hostshare/list" -> handleHostShareList(output)
                method == "GET" && path == "/api/hostshare/get" -> handleHostShareGet(output, queryParams)
                (method == "POST" || method == "PUT") && path == "/api/hostshare/put" -> handleHostSharePut(input, output, queryParams, contentLength)
                method == "DELETE" && path == "/api/hostshare/delete" -> handleHostShareDelete(output, queryParams)
                method == "POST" && path == "/api/screenshot" -> handleScreenshot(input, output, contentLength)
                method == "POST" && path == "/api/open-url" -> handleOpenUrl(input, output, queryParams, contentLength)
                method == "GET" && path == "/api/clipboard" -> handleClipboardGet(output)
                (method == "POST" || method == "PUT") && path == "/api/clipboard" -> handleClipboardPut(input, output, headers, contentLength)
                method == "GET" && path == "/api/vm/snapshots" -> handleVmSnapshotsList(output)
                method == "POST" && path == "/api/vm/snapshot" -> handleVmSnapshotCreate(input, output, queryParams, contentLength)
                method == "DELETE" && path == "/api/vm/snapshot" -> handleVmSnapshotDelete(output, queryParams)
                // M2: SnapLink (strictly OFF-by-default -> HTTP 403 {"error":"disabled_by_user"})
                method == "GET" && path == "/api/phone/call-state" -> handlePhoneCallState(output)
                method == "POST" && path == "/api/phone/call/action" -> handlePhoneCallAction(input, output, contentLength)
                method == "GET" && path == "/api/phone/call-log" -> handlePhoneCallLog(output, queryParams)
                method == "GET" && path == "/api/phone/contacts" -> handlePhoneContacts(output, queryParams)
                method == "GET" && path == "/api/phone/notifications" -> handlePhoneNotifications(output)
                method == "POST" && path == "/api/phone/notifications/reply" -> handlePhoneNotificationReply(input, output, contentLength)
                method == "POST" && path == "/api/phone/notifications/dismiss" -> handlePhoneNotificationDismiss(input, output, contentLength)
                method == "GET" && path == "/api/phone/sms/threads" -> handlePhoneSmsThreads(output)
                method == "GET" && path == "/api/phone/sms/messages" -> handlePhoneSmsMessages(output, queryParams)
                method == "GET" && path == "/api/phone/mms/part" -> handlePhoneMmsPart(output, queryParams)
                method == "POST" && path == "/api/phone/sms/send" -> handlePhoneSmsSend(input, output, contentLength)
                method == "GET" && path == "/api/phone/otp" -> handlePhoneOtpGet(output)
                method == "POST" && path == "/api/phone/otp/consume" -> handlePhoneOtpConsume(output)
                method == "POST" && path == "/api/phone/print" -> handlePhonePrint(input, output, queryParams, contentLength)
                method == "POST" && path == "/api/phone/gallery/save" -> handlePhoneGallerySave(input, output, queryParams, contentLength)
                method == "POST" && path == "/api/phone/media" -> handlePhoneMediaRemote(input, output, contentLength)
                method == "POST" && path == "/api/phone/notify" -> handlePhoneReverseNotify(input, output, contentLength)
                method == "GET" && path == "/api/phone/sensors" -> handlePhoneSensors(output)
                method == "GET" && path == "/api/phone/location" -> handlePhoneLocation(output)
                method == "GET" && path == "/api/phone/apps" -> handlePhoneAppsList(output, queryParams)
                method == "POST" && path == "/api/phone/apps/launch" -> handlePhoneAppsLaunch(input, output, contentLength)
                method == "GET" && path == "/api/clipboard/image" -> handleClipboardImageGet(output)
                (method == "POST" || method == "PUT") && path == "/api/clipboard/image" -> handleClipboardImagePut(input, output, headers, contentLength)
                // M3: SnapAI (strict 127.0.0.1, payload caps, never returns API key)
                method == "GET" && path == "/api/ai/status" -> handleAiStatus(output)
                method == "POST" && path == "/api/ai/chat" -> handleAiChat(input, output, contentLength)
                method == "POST" && path == "/api/ai/vision" -> handleAiVision(input, output, contentLength)
                method == "POST" && path == "/api/ai/clipboard" -> handleAiClipboard(input, output, contentLength)
                method == "POST" && path == "/api/ai/diagnose" -> handleAiDiagnose(input, output, contentLength)
                method == "POST" && path == "/api/ai/reply-suggest" -> handleAiReplySuggest(input, output, contentLength)
                method == "POST" && path == "/api/ai/speak" -> handleAiSpeak(input, output, contentLength)
                else -> writeJson(output, 404, "Not Found", JSONObject().put("error", "Unknown endpoint: $path"))
            }
            output.flush()
        } catch (e: Exception) {
            logCallback("STDERR", "[SNAPVM-RELAY] Client error: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { output?.flush() }
            runCatching { client.shutdownOutput() }
            runCatching { client.close() }
        }
    }

    private fun handlePing(output: OutputStream) {
        val json = JSONObject()
            .put("ok", true)
            .put("relayPort", actualPort)
            .put("brand", "SnapVM Studio — Created by Bradley Callison \u2022 Rural ERides")
            .put("timestampMs", System.currentTimeMillis())
        writeJson(output, 200, "OK", json)
    }

    private fun handleHostInfo(output: OutputStream) {
        val snap = runCatching { hostInfoProvider() }.getOrElse { RelayHostInfoSnapshot() }
        val json = JSONObject()
            .put("deviceModel", snap.deviceModel)
            .put("manufacturer", snap.manufacturer)
            .put("socName", snap.socName)
            .put("gpuName", snap.gpuName)
            .put("viewportWidth", snap.viewportWidth)
            .put("viewportHeight", snap.viewportHeight)
            .put("batteryPercent", snap.batteryPercent)
            .put("isCharging", snap.isCharging)
            .put("hostTotalRamMb", snap.hostTotalRamMb)
            .put("hostAvailableRamMb", snap.hostAvailableRamMb)
            .put("socTempC", snap.socTempC.toDouble())
            .put("displayPath", snap.displayPath)
            .put("targetHz", snap.targetHz)
            .put("vmId", snap.vmId)
            .put("vmName", snap.vmName)
            .put("appVersion", snap.appVersion)
            .put("relayPort", actualPort)
            .put("telephonyAvailable", snapLinkBridge.getCallState().telephonyAvailable)
            .put("ambientLux", sensorBridge?.readSensors()?.second?.lux?.toDouble() ?: -1.0)
            .put("aiTier", snapAiEngine.status().activeTier)
            .put("directStorageReady", snap.directStorageReady)
            .put("keyCaptureEnabled", snap.keyCaptureEnabled)
            .put("shizukuReady", snap.shizukuReady)
            .put("updateAvailable", snap.updateAvailable)
            .put("brand", "SnapVM Studio")
            .put("author", "Created by Bradley Callison \u2022 Rural ERides")
            .put("timestampMs", System.currentTimeMillis())
        writeJson(output, 200, "OK", json)
    }

    private fun handleEvents(output: OutputStream, queryParams: Map<String, String>) {
        val since = queryParams["since"]?.toLongOrNull() ?: 0L
        val arr = JSONArray()
        for (evt in events) {
            if (evt.seq > since) {
                arr.put(
                    JSONObject()
                        .put("seq", evt.seq)
                        .put("type", evt.type)
                        .put("title", evt.title)
                        .put("message", evt.message)
                        .put("width", evt.width)
                        .put("height", evt.height)
                        .put("url", evt.url)
                        .put("filename", evt.filename)
                        .put("timestampMs", evt.timestampMs)
                )
            }
        }
        val json = JSONObject()
            .put("latestSeq", eventSeq.get())
            .put("events", arr)
        writeJson(output, 200, "OK", json)
    }

    private fun handleCatalog(output: OutputStream) {
        val arr = JSONArray()
        for (pkg in OFFICIAL_CATALOG) {
            val cachedFile = resolveCachedFileForPackage(pkg)
            val isCached = cachedFile != null && cachedFile.isFile && cachedFile.length() > 1024L
            arr.put(
                JSONObject()
                    .put("id", pkg.id)
                    .put("title", pkg.title)
                    .put("category", pkg.category.lowercase(Locale.US))
                    .put("targetOs", pkg.targetOs)
                    .put("installHint", pkg.installHint)
                    .put("osMatch", pkg.osMatch)
                    .put("versionLabel", pkg.versionLabel)
                    .put("description", pkg.description)
                    .put("fileName", pkg.fileName)
                    .put("cached", isCached)
                    .put("cachedBytes", if (isCached) cachedFile.length() else 0L)
            )
        }
        val json = JSONObject()
            .put("count", OFFICIAL_CATALOG.size)
            .put("packages", arr)
        writeJson(output, 200, "OK", json)
    }

    private fun resolveCachedFileForPackage(pkg: RelayCatalogPackage): File? {
        val cacheRoot = runCatching { downloadCacheDir.canonicalFile }.getOrNull() ?: return null
        val direct = File(cacheRoot, pkg.fileName)
        if (direct.isFile && direct.length() > 1024L) {
            val canon = runCatching { direct.canonicalFile }.getOrNull()
            if (canon != null && canon.path.startsWith(cacheRoot.path + File.separator)) return canon
        }
        return null
    }

    private fun handleDownload(output: OutputStream, queryParams: Map<String, String>) {
        // Strictly reject arbitrary URL parameters (open-proxy defense)
        val rawUrlParam = queryParams["url"]?.trim().orEmpty()
        if (rawUrlParam.isNotEmpty()) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "Arbitrary URL downloads are blocked; pass an official catalog id."))
            return
        }
        val pkgId = queryParams["id"]?.trim().orEmpty()
        val pkg = OFFICIAL_CATALOG_BY_ID[pkgId]
        if (pkg == null) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "Package id not in official allowlist: $pkgId"))
            return
        }

        val resolvedUrl = resolvePackageDownloadUrl(pkg)
        if (resolvedUrl == null || !isAllowedDownloadUrl(resolvedUrl)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "Upstream URL blocked by official HTTPS host allowlist for ${pkg.id}"))
            return
        }

        val cacheRoot = runCatching { downloadCacheDir.canonicalFile }.getOrNull() ?: run {
            writeJson(output, 500, "Internal Server Error", JSONObject().put("error", "Download cache root unavailable"))
            return
        }
        val fileName = extractFileNameFromUrl(resolvedUrl, pkg.fileName)
        val cachedFile = resolveConfinedCacheFile(cacheRoot, fileName) ?: run {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "Invalid resolved filename"))
            return
        }
        val tmpFile = File(cacheRoot, "$fileName.part.${System.nanoTime()}")

        try {
            if (!cachedFile.isFile || cachedFile.length() < 1024L) {
                logCallback("SYSTEM", "[SNAPVM-RELAY] Downloading official package ${pkg.id} via Android TLS 1.3...")
                val dlOk = downloadVerifiedHttpsFile(resolvedUrl, tmpFile)
                if (!dlOk || !tmpFile.isFile || tmpFile.length() < 1024L) {
                    runCatching { tmpFile.delete() }
                    writeJson(output, 502, "Bad Gateway", JSONObject().put("error", "Official HTTPS download failed for ${pkg.id}"))
                    return
                }
                val moved = try {
                    Files.move(
                        tmpFile.toPath(),
                        cachedFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                    true
                } catch (_: Exception) {
                    runCatching {
                        Files.move(tmpFile.toPath(), cachedFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        true
                    }.getOrDefault(false)
                }
                if (!moved) {
                    tmpFile.copyTo(cachedFile, overwrite = true)
                    runCatching { tmpFile.delete() }
                }
            }

            val sha256 = computeSha256(cachedFile)
            val length = cachedFile.length()
            val header = StringBuilder()
                .append("HTTP/1.1 200 OK\r\n")
                .append("Content-Type: application/octet-stream\r\n")
                .append("Content-Length: ").append(length).append("\r\n")
                .append("Content-Disposition: attachment; filename=\"").append(fileName).append("\"\r\n")
                .append("X-SnapVM-SHA256: ").append(sha256).append("\r\n")
                .append("X-SnapVM-Package-Id: ").append(pkg.id).append("\r\n")
                .append("Connection: close\r\n\r\n")
                .toString()
            output.write(header.toByteArray(StandardCharsets.US_ASCII))
            val buf = ByteArray(64 * 1024)
            FileInputStream(cachedFile).use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                }
            }
            output.flush()
            logCallback("SYSTEM", "[SNAPVM-RELAY] Streamed ${pkg.id} ($fileName, $length bytes, sha256=${sha256.take(12)}...) to guest.")
        } catch (e: Exception) {
            runCatching { tmpFile.delete() }
            writeJson(output, 502, "Bad Gateway", JSONObject().put("error", "Relay download exception: ${e.message}"))
        }
    }

    private fun resolvePackageDownloadUrl(pkg: RelayCatalogPackage): String? {
        if (!pkg.githubRepo.isNullOrBlank() && !pkg.githubAssetPattern.isNullOrBlank()) {
            val ghUrl = resolveLatestGitHubReleaseAsset(pkg.githubRepo, Regex(pkg.githubAssetPattern, RegexOption.IGNORE_CASE))
            if (ghUrl != null && isAllowedDownloadUrl(ghUrl)) return ghUrl
        }
        if (!pkg.directoryIndexUrl.isNullOrBlank() && !pkg.directoryFilePattern.isNullOrBlank()) {
            val idxUrl = resolveDirectoryListingLatest(pkg.directoryIndexUrl, Regex(pkg.directoryFilePattern, RegexOption.IGNORE_CASE))
            if (idxUrl != null && isAllowedDownloadUrl(idxUrl)) return idxUrl
        }
        if (isAllowedDownloadUrl(pkg.primaryUrl)) return pkg.primaryUrl
        if (!pkg.fallbackUrl.isNullOrBlank() && isAllowedDownloadUrl(pkg.fallbackUrl)) return pkg.fallbackUrl
        return null
    }

    private fun resolveLatestGitHubReleaseAsset(repo: String, assetRegex: Regex): String? {
        return runCatching {
            val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
            val conn = (URL(apiUrl).openConnection() as HttpsURLConnection).apply {
                connectTimeout = UPSTREAM_CONNECT_TIMEOUT_MS
                readTimeout = UPSTREAM_READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = readBoundedUtf8(conn.inputStream, MAX_METADATA_RESPONSE_BYTES) ?: return@runCatching null
                val assets = JSONObject(body).optJSONArray("assets") ?: return@runCatching null
                for (i in 0 until assets.length()) {
                    val obj = assets.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "")
                    val dl = obj.optString("browser_download_url", "")
                    if (assetRegex.containsMatchIn(name) && isAllowedDownloadUrl(dl)) {
                        return@runCatching dl
                    }
                }
                null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun resolveDirectoryListingLatest(indexUrl: String, fileRegex: Regex): String? {
        return runCatching {
            val conn = (URL(indexUrl).openConnection() as HttpsURLConnection).apply {
                connectTimeout = UPSTREAM_CONNECT_TIMEOUT_MS
                readTimeout = UPSTREAM_READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val html = readBoundedUtf8(conn.inputStream, MAX_METADATA_RESPONSE_BYTES) ?: return@runCatching null
                val matches = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .findAll(html)
                    .map { it.groupValues[1] }
                    .filter { fileRegex.containsMatchIn(it) }
                    .toList()
                val chosen = matches.lastOrNull() ?: return@runCatching null
                val baseUri = URI(indexUrl)
                val resolved = baseUri.resolve(chosen).toString()
                if (isAllowedDownloadUrl(resolved)) resolved else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun readBoundedUtf8(stream: InputStream, maxBytes: Int): String? {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return null
                baos.write(buf, 0, n)
            }
        }
        return baos.toString(StandardCharsets.UTF_8.name())
    }

    private fun downloadVerifiedHttpsFile(initialUrl: String, destFile: File): Boolean {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            if (!isAllowedDownloadUrl(currentUrl)) return false
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = UPSTREAM_CONNECT_TIMEOUT_MS
                readTimeout = UPSTREAM_READ_TIMEOUT_MS
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location") ?: return false
                    currentUrl = URI(currentUrl).resolve(loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) return false
                val declaredLen = conn.contentLengthLong
                if (declaredLen > MAX_DOWNLOAD_BYTES) return false
                var total = 0L
                val buf = ByteArray(64 * 1024)
                conn.inputStream.use { ins ->
                    FileOutputStream(destFile).use { fos ->
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            total += n.toLong()
                            if (total > MAX_DOWNLOAD_BYTES) return false
                            fos.write(buf, 0, n)
                        }
                    }
                }
                return total >= 1024L
            } finally {
                conn.disconnect()
            }
        }
        return false
    }

    private fun handleHostShareList(output: OutputStream) {
        sharedFabricDir.mkdirs()
        val baseCanon = runCatching { sharedFabricDir.canonicalFile }.getOrNull()
        val arr = JSONArray()
        if (baseCanon != null && baseCanon.isDirectory) {
            val allFiles = mutableListOf<File>()
            collectConfinedFiles(baseCanon, baseCanon, allFiles, 0)
            allFiles.sortedBy { it.relativeTo(baseCanon).invariantSeparatorsPath }.forEach { f ->
                val rel = f.relativeTo(baseCanon).invariantSeparatorsPath
                arr.put(
                    JSONObject()
                        .put("name", rel)
                        .put("size", f.length())
                        .put("modifiedMs", f.lastModified())
                )
            }
        }
        writeJson(
            output,
            200,
            "OK",
            JSONObject()
                .put("count", arr.length())
                .put("files", arr)
        )
    }

    private fun collectConfinedFiles(root: File, current: File, out: MutableList<File>, depth: Int) {
        if (depth > 4 || out.size >= 500) return
        val children = current.listFiles() ?: return
        for (child in children) {
            if (isSymlinkSafe(child)) continue
            val canon = runCatching { child.canonicalPath }.getOrNull() ?: continue
            if (!canon.startsWith(root.path + File.separator)) continue
            if (child.isDirectory) {
                collectConfinedFiles(root, child, out, depth + 1)
            } else if (child.isFile) {
                out.add(child)
                if (out.size >= 500) return
            }
        }
    }

    private fun handleHostShareGet(output: OutputStream, queryParams: Map<String, String>) {
        val rawName = (queryParams["name"] ?: queryParams["path"]).orEmpty()
        val target = resolveConfinedShareFile(sharedFabricDir, rawName, allowCreateParent = false)
        if (target == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Invalid or out-of-bounds share path"))
            return
        }
        if (!target.isFile) {
            writeJson(output, 404, "Not Found", JSONObject().put("error", "Shared file not found"))
            return
        }
        val length = target.length()
        val header = StringBuilder()
            .append("HTTP/1.1 200 OK\r\n")
            .append("Content-Type: application/octet-stream\r\n")
            .append("Content-Length: ").append(length).append("\r\n")
            .append("Connection: close\r\n\r\n")
            .toString()
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        val buf = ByteArray(64 * 1024)
        FileInputStream(target).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
            }
        }
        output.flush()
    }

    private fun handleHostSharePut(
        input: InputStream,
        output: OutputStream,
        queryParams: Map<String, String>,
        contentLength: Long
    ) {
        val rawName = (queryParams["name"] ?: queryParams["path"]).orEmpty()
        if (contentLength > MAX_HOSTSHARE_UPLOAD_BYTES) {
            writeJson(output, 413, "Payload Too Large", JSONObject().put("error", "File exceeds ${MAX_HOSTSHARE_UPLOAD_BYTES / (1024 * 1024)} MiB upload limit"))
            return
        }
        val target = resolveConfinedShareFile(sharedFabricDir, rawName, allowCreateParent = true)
        if (target == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Invalid or out-of-bounds share path"))
            return
        }
        target.parentFile?.mkdirs()
        val tempFile = File(target.parentFile, ".${target.name}.part.${System.nanoTime()}")
        var remaining = contentLength
        val buf = ByteArray(64 * 1024)
        var writeComplete = false
        try {
            FileOutputStream(tempFile).use { fos ->
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                    remaining -= n.toLong()
                }
                fos.flush()
            }
            if (remaining != 0L) {
                writeJson(output, 400, "Bad Request", JSONObject().put("error", "Truncated upload stream"))
                return
            }
            val moved = try {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
                true
            } catch (_: Exception) {
                runCatching {
                    Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    true
                }.getOrDefault(false)
            }
            if (!moved) {
                writeJson(output, 500, "Internal Server Error", JSONObject().put("error", "Failed to finalize uploaded file"))
                return
            }
            writeComplete = true
        } finally {
            if (!writeComplete && tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
        writeJson(
            output,
            200,
            "OK",
            JSONObject()
                .put("ok", true)
                .put("name", rawName.replace('\\', '/'))
                .put("bytes", target.length())
        )
    }

    private fun handleHostShareDelete(output: OutputStream, queryParams: Map<String, String>) {
        val rawName = (queryParams["name"] ?: queryParams["path"]).orEmpty()
        val target = resolveConfinedShareFile(sharedFabricDir, rawName, allowCreateParent = false)
        if (target == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Invalid or out-of-bounds share path"))
            return
        }
        if (!target.exists() || !target.isFile) {
            writeJson(output, 404, "Not Found", JSONObject().put("error", "File not found"))
            return
        }
        val deleted = target.delete()
        writeJson(output, if (deleted) 200 else 500, if (deleted) "OK" else "Internal Server Error", JSONObject().put("deleted", deleted))
    }

    private fun handleClipboardGet(output: OutputStream) {
        val liveHostText = runCatching { clipboardProvider?.invoke() }.getOrNull()
        val text: String
        val seq: Long
        val updatedMs: Long
        synchronized(clipboardLock) {
            if (liveHostText != null && liveHostText != clipboardText) {
                val bounded = truncateUtf8(liveHostText, MAX_CLIPBOARD_BYTES)
                if (bounded != clipboardText) {
                    clipboardText = bounded
                    clipboardSeq.incrementAndGet()
                    clipboardUpdatedMs.set(System.currentTimeMillis())
                }
            }
            text = clipboardText
            seq = clipboardSeq.get()
            updatedMs = clipboardUpdatedMs.get()
        }
        val json = JSONObject()
            .put("ok", true)
            .put("seq", seq)
            .put("text", text)
            .put("length", text.length)
            .put("updatedMs", updatedMs)
        writeJson(output, 200, "OK", json)
    }

    private fun handleClipboardPut(
        input: InputStream,
        output: OutputStream,
        headers: Map<String, String>,
        contentLength: Long
    ) {
        if (contentLength > MAX_CLIPBOARD_BYTES.toLong()) {
            writeJson(
                output,
                413,
                "Payload Too Large",
                JSONObject().put("error", "Clipboard text exceeds ${MAX_CLIPBOARD_BYTES / 1024} KiB limit")
            )
            return
        }
        val rawBytes = if (contentLength > 0L) readExactBytes(input, contentLength.toInt()) else ByteArray(0)
        if (rawBytes == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Truncated clipboard payload"))
            return
        }
        val rawBody = rawBytes.toString(StandardCharsets.UTF_8)
        val ct = headers["content-type"].orEmpty().lowercase(Locale.US)
        val incomingText = if (ct.contains("application/json") || rawBody.trimStart().startsWith("{")) {
            val parsed = runCatching { JSONObject(rawBody) }.getOrNull()
            if (parsed == null || !parsed.has("text")) {
                writeJson(output, 400, "Bad Request", JSONObject().put("error", "Expected JSON object with 'text' field"))
                return
            }
            parsed.optString("text", "")
        } else {
            rawBody
        }
        val bounded = truncateUtf8(incomingText, MAX_CLIPBOARD_BYTES)
        val seq: Long
        val updatedMs: Long
        val changed: Boolean
        synchronized(clipboardLock) {
            changed = (bounded != clipboardText)
            if (changed) {
                clipboardText = bounded
                seq = clipboardSeq.incrementAndGet()
                updatedMs = System.currentTimeMillis()
                clipboardUpdatedMs.set(updatedMs)
            } else {
                seq = clipboardSeq.get()
                updatedMs = clipboardUpdatedMs.get()
            }
        }
        val appliedToHost = runCatching { clipboardSetter?.invoke(bounded) ?: false }.getOrDefault(false)
        if (changed && bounded.isNotEmpty()) {
            val preview = bounded.replace('\r', ' ').replace('\n', ' ').take(64)
            pushContinuityEvent(
                type = "clipboard",
                title = "Guest Clipboard Updated",
                message = preview
            )
        }
        writeJson(
            output,
            200,
            "OK",
            JSONObject()
                .put("ok", true)
                .put("seq", seq)
                .put("length", bounded.length)
                .put("updatedMs", updatedMs)
                .put("appliedToHost", appliedToHost)
        )
    }

    // ==================== M2: SnapLink Handlers ====================

    private fun readBoundedJson(input: InputStream, output: OutputStream, contentLength: Long, maxBytes: Int): JSONObject? {
        if (contentLength > maxBytes.toLong()) {
            writeJson(output, 413, "Payload Too Large", JSONObject().put("error", "payload_too_large"))
            return null
        }
        val bytes = if (contentLength > 0L) readExactBytes(input, contentLength.toInt()) else ByteArray(0)
        if (bytes == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "truncated_payload"))
            return null
        }
        val raw = bytes.toString(StandardCharsets.UTF_8).ifBlank { "{}" }
        return runCatching { JSONObject(raw) }.getOrElse {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "invalid_json"))
            null
        }
    }

    private fun handlePhoneCallState(output: OutputStream) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.CALLS)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val st = snapLinkBridge.getCallState()
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("telephonyAvailable", st.telephonyAvailable)
                .put("state", st.state)
                .put("number", st.number)
                .put("muted", st.muted)
                .put("audioRoute", st.audioRoute)
                .put("qemuAudioDucked", st.qemuAudioDucked)
                .put("complianceMode", st.complianceMode)
        )
    }

    private fun handlePhoneCallAction(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, 8192) ?: return
        val (code, msg) = snapLinkBridge.handleCallAction(
            action = body.optString("action", ""),
            number = body.optString("number", ""),
            speaker = body.optBoolean("speaker", false)
        )
        writeJson(output, code, if (code == 200) "OK" else "Error", JSONObject().put(if (code == 200) "status" else "error", msg))
    }

    private fun handlePhoneCallLog(output: OutputStream, queryParams: Map<String, String>) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.CALLS)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val filter = queryParams["filter"].orEmpty().ifBlank { "all" }
        val limit = queryParams["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 40
        val (code, entries) = snapLinkBridge.queryCallLog(filter, limit)
        if (code != 200) {
            writeJson(output, code, "Error", JSONObject().put("error", if (code == 403) "permission_denied_read_call_log" else "call_log_failed"))
            return
        }
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("number", e.number)
                    .put("name", e.name)
                    .put("type", e.type)
                    .put("dateMs", e.dateMs)
                    .put("durationSec", e.durationSec)
            )
        }
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("filter", filter)
                .put("entries", arr)
                .put("complianceMode", "github_sideload_full_native")
        )
    }

    private fun handlePhoneContacts(output: OutputStream, queryParams: Map<String, String>) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val list = snapLinkBridge.searchContacts(queryParams["q"].orEmpty())
        val arr = JSONArray()
        for (c in list) {
            arr.put(JSONObject().put("id", c.id).put("name", c.name).put("phone", c.phone).put("note", c.note))
        }
        writeJson(output, 200, "OK", JSONObject().put("contacts", arr))
    }

    private fun handlePhoneNotifications(output: OutputStream) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val arr = JSONArray()
        for (n in snapLinkBridge.listNotifications()) {
            arr.put(
                JSONObject()
                    .put("id", n.id)
                    .put("appName", n.appName)
                    .put("title", n.title)
                    .put("text", n.text)
                    .put("timestampMs", n.timestampMs)
                    .put("canReply", n.canReply)
            )
        }
        writeJson(output, 200, "OK", JSONObject().put("notifications", arr))
    }

    private fun handlePhoneNotificationReply(input: InputStream, output: OutputStream, contentLength: Long) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val body = readBoundedJson(input, output, contentLength, 8192) ?: return
        val notifId = body.optString("id", "")
        val replyText = body.optString("text", "")
        val (code, msg) = snapLinkBridge.replyNotification(notifId, replyText)
        writeJson(output, code, if (code == 200) "OK" else "Error", JSONObject().put("ok", code == 200).put(if (code == 200) "mode" else "error", msg))
    }

    private fun handlePhoneNotificationDismiss(input: InputStream, output: OutputStream, contentLength: Long) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val body = readBoundedJson(input, output, contentLength, 4096) ?: return
        val removed = snapLinkBridge.dismissNotification(body.optString("id", ""))
        writeJson(output, 200, "OK", JSONObject().put("ok", removed))
    }

    private fun handlePhoneSmsThreads(output: OutputStream) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val (code, threads) = snapLinkBridge.querySmsThreads()
        if (code != 200) {
            writeJson(output, code, "Error", JSONObject().put("error", if (code == 403) "permission_denied_read_sms" else "sms_threads_failed"))
            return
        }
        val arr = JSONArray()
        for (t in threads) {
            arr.put(
                JSONObject()
                    .put("threadId", t.threadId)
                    .put("address", t.address)
                    .put("preview", t.preview)
                    .put("timestampMs", t.timestampMs)
                    .put("unread", t.unread)
            )
        }
        writeJson(output, 200, "OK", JSONObject().put("threads", arr).put("complianceMode", "github_sideload_full_native"))
    }

    private fun handlePhoneSmsMessages(output: OutputStream, queryParams: Map<String, String>) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val address = queryParams["address"].orEmpty()
        val limit = queryParams["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 50
        val (code, messages) = snapLinkBridge.querySmsMessages(address, limit)
        if (code != 200) {
            val err = when (code) {
                400 -> "missing_address"
                403 -> "permission_denied_read_sms"
                else -> "sms_messages_failed"
            }
            writeJson(output, code, "Error", JSONObject().put("error", err))
            return
        }
        val arr = JSONArray()
        for (m in messages) {
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("address", m.address)
                    .put("body", m.body)
                    .put("direction", m.direction)
                    .put("timestampMs", m.timestampMs)
            )
        }
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("address", address)
                .put("messages", arr)
                .put("complianceMode", "github_sideload_full_native")
        )
    }

    private fun handlePhoneMmsPart(output: OutputStream, queryParams: Map<String, String>) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val id = queryParams["id"]
        if (!SnapLinkBridge.isValidNumericMmsId(id)) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "invalid_mms_id"))
            return
        }
        val (code, part) = snapLinkBridge.readMmsImagePart(id!!)
        if (code != 200 || part == null) {
            val err = when (code) {
                403 -> "permission_denied_read_sms"
                413 -> "mms_part_too_large"
                415 -> "unsupported_mms_mime"
                else -> "mms_part_not_found"
            }
            writeJson(output, code, "Error", JSONObject().put("error", err))
            return
        }
        writeBytesResponse(output, 200, "OK", part.mimeType, part.bytes)
    }

    private fun handlePhoneSmsSend(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, 8192) ?: return
        val (code, msg) = snapLinkBridge.sendSms(body.optString("address", ""), body.optString("body", ""))
        writeJson(output, code, if (code == 200) "OK" else "Error", JSONObject().put(if (code == 200) "status" else "error", msg))
    }

    private fun handlePhoneAppsList(output: OutputStream, queryParams: Map<String, String>) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.ANDROID_APP_LAUNCHER)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val (code, apps) = appLauncherBridge.listLaunchableApps(queryParams["q"].orEmpty())
        if (code != 200) {
            writeJson(output, code, "Error", JSONObject().put("error", "apps_query_failed"))
            return
        }
        val arr = JSONArray()
        for (a in apps) {
            arr.put(JSONObject().put("label", a.label).put("packageName", a.packageName))
        }
        writeJson(output, 200, "OK", JSONObject().put("apps", arr))
    }

    private fun handlePhoneAppsLaunch(input: InputStream, output: OutputStream, contentLength: Long) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.ANDROID_APP_LAUNCHER)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val body = readBoundedJson(input, output, contentLength, 4096) ?: return
        val pkg = body.optString("packageName", "")
        val (code, msg) = appLauncherBridge.launchApp(pkg)
        writeJson(output, code, if (code == 200) "OK" else "Error", JSONObject().put(if (code == 200) "status" else "error", msg))
    }

    private fun handlePhoneOtpGet(output: OutputStream) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val otp = snapLinkBridge.otpExtractor.peekActive()
        if (otp == null) {
            writeJson(output, 200, "OK", JSONObject().put("available", false))
        } else {
            writeJson(
                output, 200, "OK",
                JSONObject()
                    .put("available", true)
                    .put("code", otp.code)
                    .put("sourceApp", otp.sourceApp)
                    .put("expiresAtMs", otp.expiresAtMs)
            )
        }
    }

    private fun handlePhoneOtpConsume(output: OutputStream) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val otp = snapLinkBridge.otpExtractor.consume()
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("available", otp != null)
                .put("code", otp?.code.orEmpty())
        )
    }

    private fun handlePhonePrint(
        input: InputStream,
        output: OutputStream,
        queryParams: Map<String, String>,
        contentLength: Long
    ) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.PRINT_BRIDGE)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val name = queryParams["name"].orEmpty().ifBlank { "SnapVM_Print.pdf" }
        val check = SnapPrintBridge.validateJob(name, contentLength.toInt())
        if (!check.ok) {
            writeJson(output, check.httpCode, "Error", JSONObject().put("error", check.reason))
            return
        }
        val bytes = readExactBytes(input, contentLength.toInt())
        if (bytes == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "truncated_print_payload"))
            return
        }
        val res = printHandler?.invoke(name, bytes) ?: SnapPrintBridge.ValidationResult(true, 200, "queued")
        writeJson(output, res.httpCode, if (res.ok) "OK" else "Error", JSONObject().put(if (res.ok) "status" else "error", res.reason))
    }

    private fun handlePhoneGallerySave(
        input: InputStream,
        output: OutputStream,
        queryParams: Map<String, String>,
        contentLength: Long
    ) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.PHOTOS_CAMERA)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        if (contentLength > SnapLinkBridge.MAX_GALLERY_BYTES.toLong()) {
            writeJson(output, 413, "Payload Too Large", JSONObject().put("error", "image_too_large"))
            return
        }
        val bytes = readExactBytes(input, contentLength.toInt())
        if (bytes == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "truncated_image"))
            return
        }
        val name = queryParams["name"].orEmpty().ifBlank { "snapvm_${System.currentTimeMillis()}.bmp" }
        val (code, msg) = snapLinkBridge.saveImageToGallery(bytes, name, queryParams["mime"].orEmpty().ifBlank { "image/bmp" })
        writeJson(output, code, if (code == 200) "OK" else "Error", JSONObject().put(if (code == 200) "saved" else "error", msg))
    }

    private fun handlePhoneMediaRemote(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, 2048) ?: return
        val (code, msg) = snapLinkBridge.handleMediaRemote(body.optString("command", ""))
        writeJson(output, code, if (code == 200) "OK" else "Error", JSONObject().put(if (code == 200) "status" else "error", msg))
    }

    private fun handlePhoneReverseNotify(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, 4096) ?: return
        val title = body.optString("title", "SnapVM Guest").take(80)
        val message = body.optString("message", "").take(240)
        pushContinuityEvent("guest_notify", title, message)
        writeJson(output, 200, "OK", JSONObject().put("ok", true))
    }

    private fun handlePhoneSensors(output: OutputStream) {
        val sb = sensorBridge
        if (sb == null) {
            if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.SENSORS)) {
                writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            } else {
                writeJson(output, 200, "OK", JSONObject().put("hasLightSensor", false).put("lux", -1.0))
            }
            return
        }
        val (code, snap) = sb.readSensors()
        if (code != 200 || snap == null) {
            writeJson(output, code, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("hasLightSensor", snap.hasLightSensor)
                .put("lux", snap.lux.toDouble())
                .put("accelX", snap.accelX.toDouble())
                .put("accelY", snap.accelY.toDouble())
                .put("accelZ", snap.accelZ.toDouble())
        )
    }

    private fun handlePhoneLocation(output: OutputStream) {
        val sb = sensorBridge
        if (sb == null) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        val (code, loc) = sb.readForegroundLocation()
        if (code != 200 || loc == null) {
            writeJson(output, code, "Error", JSONObject().put("error", if (code == 403) "disabled_by_user" else "location_unavailable"))
            return
        }
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("latitude", loc.latitude)
                .put("longitude", loc.longitude)
                .put("accuracyM", loc.accuracyM.toDouble())
                .put("timestampMs", loc.timestampMs)
        )
    }

    private fun handleClipboardImageGet(output: OutputStream) {
        val (code, payload) = snapLinkBridge.getImageClipboard()
        if (code != 200) {
            writeJson(output, code, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        if (payload == null) {
            writeJson(output, 204, "No Content", JSONObject().put("available", false))
            return
        }
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: ${payload.mimeType}\r\n" +
            "Content-Length: ${payload.bytes.size}\r\n" +
            "X-SnapVM-Clip-Seq: ${payload.seq}\r\n" +
            "X-SnapVM-FNV1A: ${payload.fnv1aHash}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        output.write(payload.bytes)
    }

    private fun handleClipboardImagePut(
        input: InputStream,
        output: OutputStream,
        headers: Map<String, String>,
        contentLength: Long
    ) {
        if (!snapLinkBridge.prefs.isEnabled(SnapLinkFeature.IMAGE_CLIPBOARD)) {
            writeJson(output, 403, "Forbidden", JSONObject().put("error", "disabled_by_user"))
            return
        }
        if (contentLength > SnapLinkBridge.MAX_IMAGE_CLIPBOARD_BYTES.toLong()) {
            writeJson(output, 413, "Payload Too Large", JSONObject().put("error", "image_clip_exceeds_8mb"))
            return
        }
        val bytes = readExactBytes(input, contentLength.toInt())
        if (bytes == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "truncated_image"))
            return
        }
        val mime = headers["content-type"].orEmpty().ifBlank { "image/png" }
        val (code, payload) = snapLinkBridge.setImageClipboard(bytes, mime)
        if (code != 200 || payload == null) {
            writeJson(output, code, "Error", JSONObject().put("error", "image_clip_rejected"))
            return
        }
        writeJson(output, 200, "OK", JSONObject().put("ok", true).put("seq", payload.seq).put("hash", payload.fnv1aHash))
    }

    // ==================== M3: SnapAI Handlers ====================

    private fun handleAiStatus(output: OutputStream) {
        val st = snapAiEngine.status()
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("activeTier", st.activeTier)
                .put("providerName", st.providerName)
                .put("modelName", st.modelName)
                .put("builtInGeminiConfigured", st.builtInGeminiConfigured)
                .put("visionSupported", st.visionSupported)
                .put("offlineReady", st.offlineReady)
        )
    }

    private fun handleAiChat(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, SnapAiEngine.MAX_TEXT_BYTES) ?: return
        val res = snapAiEngine.chat(
            persona = body.optString("persona", "general"),
            prompt = body.optString("prompt", ""),
            contextText = body.optString("context", "")
        )
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("reply", res.reply)
                .put("provider", res.provider)
                .put("latencyMs", res.latencyMs)
                .put("suggestedCommand", res.suggestedCommand)
                .put("commandRisk", res.commandRisk)
        )
    }

    private fun handleAiVision(input: InputStream, output: OutputStream, contentLength: Long) {
        val maxJsonBytes = (SnapAiEngine.MAX_VISION_IMAGE_BYTES * 4) / 3 + 4096
        val body = readBoundedJson(input, output, contentLength, maxJsonBytes) ?: return
        val res = snapAiEngine.vision(
            prompt = body.optString("prompt", ""),
            imageBase64 = body.optString("imageBase64", ""),
            mimeType = body.optString("mimeType", "image/jpeg")
        )
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("reply", res.reply)
                .put("provider", res.provider)
                .put("latencyMs", res.latencyMs)
                .put("suggestedCommand", res.suggestedCommand)
                .put("commandRisk", res.commandRisk)
        )
    }

    private fun handleAiClipboard(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, SnapAiEngine.MAX_TEXT_BYTES) ?: return
        val res = snapAiEngine.clipboardAction(
            action = body.optString("action", "summarize"),
            text = body.optString("text", ""),
            targetLang = body.optString("targetLang", "English")
        )
        writeJson(output, 200, "OK", JSONObject().put("reply", res.reply).put("provider", res.provider).put("latencyMs", res.latencyMs))
    }

    private fun handleAiDiagnose(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, SnapAiEngine.MAX_TEXT_BYTES) ?: return
        val res = snapAiEngine.diagnose(body.optString("kind", "bsod"), body.optString("payload", ""))
        writeJson(
            output, 200, "OK",
            JSONObject()
                .put("reply", res.reply)
                .put("provider", res.provider)
                .put("latencyMs", res.latencyMs)
                .put("suggestedCommand", res.suggestedCommand)
                .put("commandRisk", res.commandRisk)
        )
    }

    private fun handleAiReplySuggest(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, 8192) ?: return
        val replies = snapAiEngine.suggestReplies(
            sender = body.optString("sender", "Contact"),
            message = body.optString("message", ""),
            appName = body.optString("appName", "")
        )
        val arr = JSONArray()
        replies.forEach { arr.put(it) }
        writeJson(output, 200, "OK", JSONObject().put("replies", arr))
    }

    private fun handleAiSpeak(input: InputStream, output: OutputStream, contentLength: Long) {
        val body = readBoundedJson(input, output, contentLength, 4096) ?: return
        val ok = snapAiEngine.speak(body.optString("text", ""))
        writeJson(output, 200, "OK", JSONObject().put("ok", ok))
    }

    private fun truncateUtf8(input: String, maxBytes: Int): String {
        val bytes = input.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size <= maxBytes) return input
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return String(bytes, 0, end, StandardCharsets.UTF_8)
    }

    private fun handleScreenshot(input: InputStream, output: OutputStream, contentLength: Long) {
        if (contentLength < 54L || contentLength > MAX_SCREENSHOT_BYTES) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Screenshot must be a 54B–24MiB BMP file"))
            return
        }
        val headerProbe = readExactBytes(input, 2)
        if (headerProbe == null || headerProbe[0] != 'B'.code.toByte() || headerProbe[1] != 'M'.code.toByte()) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Invalid BMP screenshot header"))
            return
        }
        val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        val fileName = "SnapVM_Screenshot_${fmt.format(Date())}_${System.currentTimeMillis() % 1000}.bmp"
        val dest = resolveConfinedShareFile(sharedFabricDir, fileName, allowCreateParent = false)
        if (dest == null) {
            writeJson(output, 500, "Internal Server Error", JSONObject().put("error", "Unable to resolve screenshot destination"))
            return
        }
        var remaining = contentLength - 2L
        val buf = ByteArray(64 * 1024)
        FileOutputStream(dest).use { fos ->
            fos.write(headerProbe)
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, toRead)
                if (n <= 0) break
                fos.write(buf, 0, n)
                remaining -= n.toLong()
            }
        }
        pushContinuityEvent(
            type = "screenshot_saved",
            title = "Guest Screenshot Saved",
            message = "Saved $fileName to Android Host Share",
            filename = fileName
        )
        writeJson(
            output,
            200,
            "OK",
            JSONObject()
                .put("ok", true)
                .put("filename", fileName)
                .put("bytes", dest.length())
        )
    }

    private fun handleOpenUrl(
        input: InputStream,
        output: OutputStream,
        queryParams: Map<String, String>,
        contentLength: Long
    ) {
        var rawUrl = queryParams["url"].orEmpty()
        if (rawUrl.isBlank() && contentLength in 1..4096) {
            val bodyBytes = readExactBytes(input, contentLength.toInt())
            val bodyStr = bodyBytes?.toString(StandardCharsets.UTF_8)?.trim().orEmpty()
            rawUrl = if (bodyStr.startsWith("{")) {
                runCatching { JSONObject(bodyStr).optString("url", "") }.getOrDefault("")
            } else {
                bodyStr
            }
        }
        val validated = validateExternalHttpUrl(rawUrl)
        if (validated == null) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Only valid http:// or https:// URLs are permitted"))
            return
        }
        val launched = runCatching { openUrlHandler(validated) }.getOrDefault(false)
        pushContinuityEvent(
            type = "url_opened",
            title = "Opened Link on Phone",
            message = validated,
            url = validated
        )
        writeJson(output, 200, "OK", JSONObject().put("ok", true).put("launched", launched).put("url", validated))
    }

    private fun handleVmSnapshotsList(output: OutputStream) {
        val bridge = snapshotBridgeProvider()
        if (bridge == null) {
            writeJson(output, 503, "Service Unavailable", JSONObject().put("error", "QMP socket inactive"))
            return
        }
        val (ok, list) = runCatching { bridge.listSnapshots() }.getOrElse { false to emptyList() }
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("tag", s.tag)
                    .put("vmSize", s.vmSize)
                    .put("date", s.date)
                    .put("vmClock", s.vmClock)
            )
        }
        writeJson(output, if (ok) 200 else 502, if (ok) "OK" else "Bad Gateway", JSONObject().put("ok", ok).put("snapshots", arr))
    }

    private fun handleVmSnapshotCreate(
        input: InputStream,
        output: OutputStream,
        queryParams: Map<String, String>,
        contentLength: Long
    ) {
        var label = queryParams["label"]?.trim().orEmpty()
        if (label.isBlank() && contentLength in 1..1024) {
            val bodyBytes = readExactBytes(input, contentLength.toInt())
            val bodyStr = bodyBytes?.toString(StandardCharsets.UTF_8)?.trim().orEmpty()
            label = if (bodyStr.startsWith("{")) {
                runCatching { JSONObject(bodyStr).optString("label", "") }.getOrDefault("").trim()
            } else {
                bodyStr
            }
        }
        if (!isValidSnapshotLabel(label)) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Snapshot label must match [A-Za-z0-9_]{1,48}"))
            return
        }
        val bridge = snapshotBridgeProvider()
        if (bridge == null) {
            writeJson(output, 503, "Service Unavailable", JSONObject().put("error", "QMP socket inactive"))
            return
        }
        val now = System.currentTimeMillis()
        val prev = lastSaveVmAtMs.get()
        if (now - prev < SNAPSHOT_SAVE_COOLDOWN_MS) {
            writeJson(output, 429, "Too Many Requests", JSONObject().put("error", "Please wait a few seconds between live snapshots"))
            return
        }
        lastSaveVmAtMs.set(now)
        val res = runCatching { bridge.saveSnapshot(label) }.getOrElse {
            QmpResponse(false, "", it.message ?: "Snapshot error")
        }
        if (res.success) {
            pushContinuityEvent("snapshot_saved", "Live Snapshot Saved", "Saved QCOW2 snapshot '$label'")
        }
        writeJson(
            output,
            if (res.success) 200 else 502,
            if (res.success) "OK" else "Bad Gateway",
            JSONObject().put("ok", res.success).put("label", label).put("message", res.message)
        )
    }

    private fun handleVmSnapshotDelete(output: OutputStream, queryParams: Map<String, String>) {
        val label = queryParams["label"]?.trim().orEmpty()
        if (!isValidSnapshotLabel(label)) {
            writeJson(output, 400, "Bad Request", JSONObject().put("error", "Snapshot label must match [A-Za-z0-9_]{1,48}"))
            return
        }
        val bridge = snapshotBridgeProvider()
        if (bridge == null) {
            writeJson(output, 503, "Service Unavailable", JSONObject().put("error", "QMP socket inactive"))
            return
        }
        val res = runCatching { bridge.deleteSnapshot(label) }.getOrElse {
            QmpResponse(false, "", it.message ?: "Snapshot delete error")
        }
        writeJson(
            output,
            if (res.success) 200 else 502,
            if (res.success) "OK" else "Bad Gateway",
            JSONObject().put("ok", res.success).put("label", label).put("message", res.message)
        )
    }

    private fun writeJson(output: OutputStream, status: Int, reason: String, body: JSONObject) {
        val bytes = body.toString().toByteArray(StandardCharsets.UTF_8)
        val header = StringBuilder()
            .append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            .append("Content-Type: application/json; charset=utf-8\r\n")
            .append("Content-Length: ").append(bytes.size).append("\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("Connection: close\r\n\r\n")
            .toString()
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun writeBytesResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        bytes: ByteArray
    ) {
        val safeMime = contentType.replace(Regex("[\\r\\n]"), "").ifBlank { "application/octet-stream" }
        val header = StringBuilder()
            .append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            .append("Content-Type: ").append(safeMime).append("\r\n")
            .append("Content-Length: ").append(bytes.size).append("\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("X-Content-Type-Options: nosniff\r\n")
            .append("Connection: close\r\n\r\n")
            .toString()
        output.write(header.toByteArray(StandardCharsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    companion object {
        const val DEFAULT_PORT = 18745
        private const val CLIENT_SOCKET_TIMEOUT_MS = 30_000
        private const val UPSTREAM_CONNECT_TIMEOUT_MS = 15_000
        private const val UPSTREAM_READ_TIMEOUT_MS = 20_000
        private const val MAX_HEADER_LINE_BYTES = 4096
        private const val MAX_WORKER_THREADS = 6
        private const val MAX_WORKER_QUEUE_CAPACITY = 32
        private const val MAX_METADATA_RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_EVENT_HISTORY = 128
        private const val MAX_REDIRECTS = 6
        private const val MAX_DOWNLOAD_BYTES = 800L * 1024L * 1024L
        private const val MAX_HOSTSHARE_UPLOAD_BYTES = 256L * 1024L * 1024L
        private const val MAX_SCREENSHOT_BYTES = 24L * 1024L * 1024L
        private const val MAX_CLIPBOARD_BYTES = 256 * 1024
        private const val SNAPSHOT_SAVE_COOLDOWN_MS = 3_000L
        private const val USER_AGENT = "SnapVM-Studio-Relay/1.0 (Android TLS1.3)"

        private val SNAPSHOT_LABEL_REGEX = Regex("^[A-Za-z0-9_]{1,48}$")

        @Volatile
        private var activeRelay: SnapGuestRelayServer? = null

        @Volatile
        var liveViewportWidth: Int = 1280
            private set

        @Volatile
        var liveViewportHeight: Int = 720
            private set

        @Volatile
        var liveSocTempC: Float = 0f
            private set

        @Volatile
        var liveThermalThrottled: Boolean = false
            private set

        @Volatile
        var liveTargetHz: Int = 60
            private set

        fun setActiveRelay(relay: SnapGuestRelayServer?) {
            activeRelay = relay
        }

        fun updateLiveViewport(width: Int, height: Int, source: String = "android_viewport") {
            val w = width.coerceIn(640, 4096)
            val h = height.coerceIn(480, 2160)
            if (w == liveViewportWidth && h == liveViewportHeight) return
            liveViewportWidth = w
            liveViewportHeight = h
            activeRelay?.pushContinuityEvent(
                type = "viewport_resized",
                title = "Android Viewport Resized",
                message = "Display $source changed to ${w}x${h}",
                width = w,
                height = h
            )
        }

        fun updateLiveThermalAndRefresh(socTempC: Float, isThrottled: Boolean, targetHz: Int) {
            val prevThrottled = liveThermalThrottled
            liveSocTempC = socTempC
            liveThermalThrottled = isThrottled
            liveTargetHz = if (targetHz <= 0) 0 else targetHz.coerceIn(30, 240)
            if (isThrottled && !prevThrottled) {
                activeRelay?.pushContinuityEvent(
                    type = "thermal_warning",
                    title = "Android SoC Thermal Guard",
                    message = "Host SoC at ${"%.1f".format(Locale.US, socTempC)}°C — easing background load"
                )
            }
        }

        fun pushGlobalContinuityEvent(type: String, title: String, message: String) {
            activeRelay?.pushContinuityEvent(type = type, title = title, message = message)
        }

        fun openUrlOnAndroidHost(context: Context, url: String): Boolean {
            val validated = validateExternalHttpUrl(url) ?: return false
            return runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(validated)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }

        fun isValidSnapshotLabel(label: String): Boolean = SNAPSHOT_LABEL_REGEX.matches(label)

        fun validateExternalHttpUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 2048) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            return uri.toASCIIString()
        }

        private val ALLOWED_DOWNLOAD_HOSTS = setOf(
            "packages.vmware.com",
            "packages-prod.broadcom.com",
            "fedorapeople.org",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "codeload.github.com",
            "legacyupdate.net",
            "7-zip.org",
            "www.7-zip.org",
            "aka.ms",
            "download.visualstudio.microsoft.com",
            "download.microsoft.com",
            "download.sysinternals.com",
            "www.spice-space.org",
            "download.videolan.org",
            "get.videolan.org",
            "nodejs.org",
            "www.voidtools.com",
            "download.bleachbit.org",
            "download.geany.org",
            "downloads.scummvm.org",
            "prdownloads.sourceforge.net"
        )

        private fun resolveConfinedCacheFile(cacheRoot: File, rawFileName: String): File? {
            if (rawFileName.isBlank() || rawFileName.contains('/') || rawFileName.contains('\\') || rawFileName.contains("..")) return null
            val candidate = File(cacheRoot, rawFileName)
            val canon = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
            return if (canon.path.startsWith(cacheRoot.path + File.separator)) canon else null
        }

        fun isAllowedDownloadUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase(Locale.US) ?: return false
            return ALLOWED_DOWNLOAD_HOSTS.any { allowed ->
                host == allowed || host.endsWith(".$allowed")
            }
        }

        fun resolveConfinedShareFile(
            sharedRootDir: File,
            rawRelativePath: String,
            allowCreateParent: Boolean
        ): File? {
            val cleaned = rawRelativePath.trim().replace('\\', '/')
            if (cleaned.isEmpty() || cleaned.length > 240) return null
            if (cleaned.startsWith("/") || cleaned.contains("..") || cleaned.contains('\u0000')) return null
            if (cleaned.contains(':')) return null
            val segments = cleaned.split('/').filter { it.isNotEmpty() }
            if (segments.isEmpty() || segments.size > 6) return null
            for (seg in segments) {
                if (seg == "." || seg == "..") return null
                if (!seg.all { ch -> ch.isLetterOrDigit() || ch in "._- ()[]" }) return null
            }
            val rootCanon = runCatching { sharedRootDir.canonicalFile }.getOrNull() ?: return null
            var cursor = rootCanon
            for (i in 0 until segments.size - 1) {
                cursor = File(cursor, segments[i])
                if (cursor.exists() && isSymlinkSafe(cursor)) return null
                if (allowCreateParent && !cursor.exists()) {
                    cursor.mkdirs()
                }
            }
            val candidate = File(cursor, segments.last())
            if (candidate.exists() && isSymlinkSafe(candidate)) return null
            val candCanon = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
            if (!candCanon.path.startsWith(rootCanon.path + File.separator)) return null
            return candCanon
        }

        private fun isSymlinkSafe(file: File): Boolean =
            runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)

        private fun extractFileNameFromUrl(url: String, fallback: String): String {
            val path = runCatching { URI(url).path }.getOrNull().orEmpty()
            val last = path.substringAfterLast('/')
            return if (last.isNotBlank() && last.length <= 128 && last.all { it.isLetterOrDigit() || it in "._-" }) {
                last
            } else {
                fallback
            }
        }

        private fun computeSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            FileInputStream(file).use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        private fun readAsciiLine(input: InputStream, maxBytes: Int): String? {
            val out = ByteArrayOutputStream()
            while (out.size() < maxBytes) {
                val b = input.read()
                if (b == -1) {
                    return if (out.size() == 0) null else out.toString(StandardCharsets.US_ASCII.name())
                }
                if (b == '\n'.code) break
                if (b != '\r'.code) out.write(b)
            }
            return out.toString(StandardCharsets.US_ASCII.name())
        }

        private fun readExactBytes(input: InputStream, count: Int): ByteArray? {
            val buf = ByteArray(count)
            var off = 0
            while (off < count) {
                val n = input.read(buf, off, count - off)
                if (n <= 0) return null
                off += n
            }
            return buf
        }

        private fun parseQueryParams(query: String): Map<String, String> {
            val map = linkedMapOf<String, String>()
            for (pair in query.split('&')) {
                if (pair.isBlank()) continue
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
                    val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1))
                    map[k] = v
                }
            }
            return map
        }

        val OFFICIAL_CATALOG: List<RelayCatalogPackage> = listOf(
            // ---------------- Official Drivers & VMVGA / VirtIO / QXL ----------------
            RelayCatalogPackage(
                id = "vmware_tools_win7_x64",
                title = "VMware Tools 11.0.6 (Signed Aero Glass WDDM 8.17.03)",
                category = "drivers",
                osMatch = "Win7 / Vista x64",
                versionLabel = "11.0.6",
                description = "Official signed VMware SVGA 3D WDDM driver for Windows 7 SP1 Aero Glass on vmvga.vgpu=9 (VEN_15AD&DEV_0405).",
                fileName = "VMware-tools-11.0.6-15940789-x86_64.exe",
                primaryUrl = "https://packages.vmware.com/tools/releases/11.0.6/windows/x64/VMware-tools-11.0.6-15940789-x86_64.exe",
                fallbackUrl = "https://packages-prod.broadcom.com/tools/releases/11.0.6/windows/x64/VMware-tools-11.0.6-15940789-x86_64.exe",
                directoryIndexUrl = "https://packages.vmware.com/tools/releases/11.0.6/windows/x64/",
                directoryFilePattern = """VMware-tools-.*x86_64\.exe$""",
                targetOs = "win7",
                installHint = "driver_exe"
            ),
            RelayCatalogPackage(
                id = "vmware_tools_win7_x86",
                title = "VMware Tools 11.0.6 (32-bit Windows 7 / Vista)",
                category = "drivers",
                osMatch = "Win7 / Vista x86",
                versionLabel = "11.0.6",
                description = "Official 32-bit signed VMware SVGA 3D driver for x86 Windows 7 & Vista (VEN_15AD&DEV_0405).",
                fileName = "VMware-tools-11.0.6-15940789-i386.exe",
                primaryUrl = "https://packages.vmware.com/tools/releases/11.0.6/windows/x86/VMware-tools-11.0.6-15940789-i386.exe",
                fallbackUrl = "https://packages-prod.broadcom.com/tools/releases/11.0.6/windows/x86/VMware-tools-11.0.6-15940789-i386.exe",
                targetOs = "win7",
                installHint = "driver_exe"
            ),
            RelayCatalogPackage(
                id = "vmware_tools_win10_x64",
                title = "VMware Tools 12.x Latest (Windows 10 / 11 x64 WDDM 2.x)",
                category = "drivers",
                osMatch = "Win10 / Win11 x64",
                versionLabel = "12.5.0",
                description = "Official latest VMware Tools with signed SVGA 3D WDDM driver for vmvga.vgpu=10 (VEN_15AD&DEV_0405).",
                fileName = "VMware-tools-latest-x86_64.exe",
                primaryUrl = "https://packages.vmware.com/tools/releases/latest/windows/x64/",
                directoryIndexUrl = "https://packages.vmware.com/tools/releases/latest/windows/x64/",
                directoryFilePattern = """VMware-tools-.*x86_64\.exe$""",
                targetOs = "win10_11",
                installHint = "driver_exe"
            ),
            RelayCatalogPackage(
                id = "vmware_tools_winxp_x64",
                title = "VMware Tools 10.0.12 (Windows XP x64 Edition)",
                category = "drivers",
                osMatch = "WinXP x64",
                versionLabel = "10.0.12",
                description = "Official last Windows XP x64 release with VMware SVGA II 3D acceleration driver (VEN_15AD&DEV_0405).",
                fileName = "VMware-tools-10.0.12-4448491-x86_64.exe",
                primaryUrl = "https://packages.vmware.com/tools/releases/10.0.12/windows/x64/VMware-tools-10.0.12-4448491-x86_64.exe",
                directoryIndexUrl = "https://packages.vmware.com/tools/releases/10.0.12/windows/x64/",
                directoryFilePattern = """VMware-tools-.*x86_64\.exe$""",
                targetOs = "xp",
                installHint = "driver_exe"
            ),
            RelayCatalogPackage(
                id = "vmware_tools_winxp_x86",
                title = "VMware Tools 10.0.12 (Windows XP 32-bit)",
                category = "drivers",
                osMatch = "WinXP x86",
                versionLabel = "10.0.12",
                description = "Official last Windows XP 32-bit release with VMware SVGA II display & mouse driver (VEN_15AD&DEV_0405).",
                fileName = "VMware-tools-10.0.12-4448491-i386.exe",
                primaryUrl = "https://packages.vmware.com/tools/releases/10.0.12/windows/x86/VMware-tools-10.0.12-4448491-i386.exe",
                directoryIndexUrl = "https://packages.vmware.com/tools/releases/10.0.12/windows/x86/",
                directoryFilePattern = """VMware-tools-.*i386\.exe$""",
                targetOs = "xp",
                installHint = "driver_exe"
            ),
            RelayCatalogPackage(
                id = "virtio_win_xp",
                title = "Red Hat VirtIO-Win 0.1.96 ISO (XP / 2003 Signed)",
                category = "drivers",
                osMatch = "WinXP / 2003",
                versionLabel = "0.1.96",
                description = "Official archived signed VirtIO-Win ISO for Windows XP/2003 (VEN_1AF4 viostor, NetKVM, vioserial, Balloon).",
                fileName = "virtio-win-0.1.96.iso",
                primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/archive-virtio/virtio-win-0.1.96/virtio-win-0.1.96.iso",
                targetOs = "xp",
                installHint = "driver_iso"
            ),
            RelayCatalogPackage(
                id = "virtio_win_0_1_173_9",
                title = "Red Hat VirtIO-Win 0.1.173-9 (Win7 SP1 SHA-1 Signed)",
                category = "drivers",
                osMatch = "Win7 SP1 / Vista",
                versionLabel = "0.1.173-9",
                description = "Last SHA-1 signed Fedora VirtIO-Win ISO for stock Windows 7 SP1 (VEN_1AF4 viostor/NetKVM/vioserial/vioscsi/Balloon/viorng/vioinput).",
                fileName = "virtio-win-0.1.173.iso",
                primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/archive-virtio/virtio-win-0.1.173-9/virtio-win-0.1.173.iso",
                targetOs = "win7",
                installHint = "driver_iso"
            ),
            RelayCatalogPackage(
                id = "virtio_win_stable_iso",
                title = "Red Hat VirtIO-Win Stable Full ISO (Win8 / 10 / 11)",
                category = "drivers",
                osMatch = "Win8 / 10 / 11",
                versionLabel = "Stable",
                description = "Official Fedora VirtIO-Win full ISO for Win8/10/11 INF extraction (VEN_1AF4 viostor, NetKVM, vioserial, vioscsi, vioinput).",
                fileName = "virtio-win.iso",
                primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win.iso",
                targetOs = "win10_11",
                installHint = "driver_iso"
            ),
            RelayCatalogPackage(
                id = "virtio_win_gt_x64",
                title = "Red Hat VirtIO-Win Guest Tools x64 (Net/Blk/Serial/Balloon)",
                category = "drivers",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Official Fedora / Red Hat signed VirtIO drivers installer for high-speed disk, NIC & hwbridge.",
                fileName = "virtio-win-guest-tools.exe",
                primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win-guest-tools.exe",
                targetOs = "win10_11",
                installHint = "driver_exe"
            ),
            RelayCatalogPackage(
                id = "virtio_win_iso_stable",
                title = "Red Hat VirtIO-Win Stable Drivers ISO (Legacy Alias)",
                category = "drivers",
                osMatch = "All Windows",
                versionLabel = "Stable",
                description = "Full official Fedora VirtIO-Win driver CD image (viostor, NetKVM, vioserial, balloon).",
                fileName = "virtio-win.iso",
                primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win.iso",
                targetOs = "all",
                installHint = "driver_iso"
            ),
            RelayCatalogPackage(
                id = "drv_spice_guest_tools",
                title = "SPICE Guest Tools Latest (QXL + VirtIO Win7–11)",
                category = "drivers",
                osMatch = "Win7 / 8 / 10 / 11",
                versionLabel = "Latest",
                description = "Official SPICE Guest Tools bundle including QXL display (VEN_1B36&DEV_0100) and VirtIO drivers.",
                fileName = "spice-guest-tools-latest.exe",
                primaryUrl = "https://www.spice-space.org/download/windows/spice-guest-tools/spice-guest-tools-latest.exe",
                targetOs = "win7",
                installHint = "driver_exe"
            ),
            RelayCatalogPackage(
                id = "drv_qxl_wddm_dod",
                title = "QXL-WDDM-DOD Standalone Display Driver (Win8/10/11)",
                category = "drivers",
                osMatch = "Win8 / 10 / 11",
                versionLabel = "Latest",
                description = "Official standalone WDDM-DOD display driver for QEMU qxl-vga (VEN_1B36&DEV_0100) without full SPICE suite.",
                fileName = "qxl-wddm-dod-latest.zip",
                primaryUrl = "https://www.spice-space.org/download/windows/qxl-wddm-dod/",
                directoryIndexUrl = "https://www.spice-space.org/download/windows/qxl-wddm-dod/",
                directoryFilePattern = """qxl-wddm-dod.*\.(zip|exe)$""",
                targetOs = "win10_11",
                installHint = "driver_zip"
            ),
            RelayCatalogPackage(
                id = "drv_softgpu",
                title = "SoftGPU Win9x SVGA / VESA / DirectX / Glide",
                category = "drivers",
                osMatch = "Win95 / 98 / ME",
                versionLabel = "Latest",
                description = "Official JHRobotics SoftGPU driver package adding SVGA, DirectX, and 3dfx Glide acceleration on Windows 9x.",
                fileName = "softgpu.iso",
                primaryUrl = "https://github.com/JHRobotics/softgpu/releases",
                githubRepo = "JHRobotics/softgpu",
                githubAssetPattern = """softgpu.*\.(iso|zip)$""",
                targetOs = "win9x",
                installHint = "driver_iso"
            ),
            RelayCatalogPackage(
                id = "drv_mesa3d_x64",
                title = "Mesa3D for Windows (x64 Software OpenGL / Vulkan)",
                category = "drivers",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Official pal1000 Mesa3D dist-win x64 software rasterizer (LLVMpipe / SWR / Zink) for GPU-less OpenGL apps.",
                fileName = "mesa3d-x64.7z",
                primaryUrl = "https://github.com/pal1000/mesa-dist-win/releases",
                githubRepo = "pal1000/mesa-dist-win",
                githubAssetPattern = """mesa3d-.*-release-msvc\.7z$""",
                targetOs = "win10_11",
                installHint = "driver_zip"
            ),
            RelayCatalogPackage(
                id = "drv_mesa3d_x86",
                title = "Mesa3D for Windows (x86 32-bit OpenGL)",
                category = "drivers",
                osMatch = "Win7 / 10 / 11 x86",
                versionLabel = "Latest",
                description = "Official pal1000 Mesa3D dist-win 32-bit package for legacy x86 OpenGL applications & games.",
                fileName = "mesa3d-x86.7z",
                primaryUrl = "https://github.com/pal1000/mesa-dist-win/releases",
                githubRepo = "pal1000/mesa-dist-win",
                githubAssetPattern = """mesa3d-.*-release-mingw\.7z$""",
                targetOs = "all",
                installHint = "driver_zip"
            ),

            // ---------------- Official Runtimes ----------------
            RelayCatalogPackage(
                id = "runtime_directx_jun2010",
                title = "Microsoft DirectX End-User Runtimes (June 2010)",
                category = "runtimes",
                osMatch = "WinXP - Win11",
                versionLabel = "9.29.1974",
                description = "Official Microsoft D3DX9, D3DX10, D3DX11, XInput 1.3, and XAudio2 redistributable for games & benchmarks.",
                fileName = "directx_Jun2010_redist.exe",
                primaryUrl = "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "vcredist_x64",
                title = "Microsoft Visual C++ 2015–2022 Redistributable (x64)",
                category = "runtimes",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Official Microsoft VC++ x64 runtime required by modern Windows apps & games.",
                fileName = "VC_redist.x64.exe",
                primaryUrl = "https://aka.ms/vs/17/release/vc_redist.x64.exe",
                targetOs = "win7",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "vcredist_x86",
                title = "Microsoft Visual C++ 2015–2022 Redistributable (x86)",
                category = "runtimes",
                osMatch = "Win7 / 10 / 11 x86",
                versionLabel = "Latest",
                description = "Official Microsoft VC++ 32-bit runtime for classic Win32 games & apps.",
                fileName = "VC_redist.x86.exe",
                primaryUrl = "https://aka.ms/vs/17/release/vc_redist.x86.exe",
                targetOs = "all",
                installHint = "installer_exe"
            ),

            // ---------------- Browsers ----------------
            RelayCatalogPackage(
                id = "supermium_x64",
                title = "Supermium Modern Chromium Browser (x64)",
                category = "browsers",
                osMatch = "WinXP / 7 / 10 / 11",
                versionLabel = "Latest",
                description = "Modern Chromium with TLS 1.3, YouTube & modern web support for Windows XP through 11.",
                fileName = "supermium_setup_x64.exe",
                primaryUrl = "https://github.com/win32ss/supermium/releases",
                githubRepo = "win32ss/supermium",
                githubAssetPattern = """supermium.*64.*setup\.exe$""",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "supermium_x86",
                title = "Supermium Modern Chromium Browser (32-bit x86)",
                category = "browsers",
                osMatch = "WinXP / 7 x86",
                versionLabel = "Latest",
                description = "32-bit Supermium Chromium browser with full TLS 1.3 for legacy 32-bit Windows.",
                fileName = "supermium_setup_x86.exe",
                primaryUrl = "https://github.com/win32ss/supermium/releases",
                githubRepo = "win32ss/supermium",
                githubAssetPattern = """supermium.*32.*setup\.exe$""",
                targetOs = "xp",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "r3dfox_x64",
                title = "r3dfox Modern Firefox Browser (x64)",
                category = "browsers",
                osMatch = "WinVista / 7 / 10 / 11",
                versionLabel = "Latest",
                description = "Modern Firefox backport with Aero Glass look & fast WebGL for Windows Vista/7/10/11.",
                fileName = "r3dfox_setup_x64.exe",
                primaryUrl = "https://github.com/Eclipse-Community/r3dfox/releases",
                githubRepo = "Eclipse-Community/r3dfox",
                githubAssetPattern = """r3dfox.*win64.*installer\.exe$""",
                targetOs = "win7",
                installHint = "installer_exe"
            ),

            // ---------------- TCG-Friendly Utilities ----------------
            RelayCatalogPackage(
                id = "legacy_update",
                title = "Legacy Update (Windows Update + Root Certs Fixer)",
                category = "utilities",
                osMatch = "Win2000 / XP / Vista / 7",
                versionLabel = "Latest",
                description = "Restores Windows Update & modern SHA-2 / TLS root certificates on XP, Vista, and Windows 7.",
                fileName = "LegacyUpdate-Setup.exe",
                primaryUrl = "https://legacyupdate.net/download-installer",
                githubRepo = "LegacyUpdate/LegacyUpdate",
                githubAssetPattern = """LegacyUpdate.*\.exe$""",
                targetOs = "win7",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "7zip_x64",
                title = "7-Zip File Archiver (x64)",
                category = "utilities",
                osMatch = "WinXP - Win11 x64",
                versionLabel = "24.09",
                description = "Fast open-source archive manager supporting 7z, ZIP, ISO, CAB, TAR, and WIM.",
                fileName = "7z2409-x64.exe",
                primaryUrl = "https://www.7-zip.org/a/7z2409-x64.exe",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "7zip_x86",
                title = "7-Zip File Archiver (32-bit x86)",
                category = "utilities",
                osMatch = "WinXP - Win11 x86",
                versionLabel = "24.09",
                description = "32-bit 7-Zip archive manager compatible with all Windows versions.",
                fileName = "7z2409.exe",
                primaryUrl = "https://www.7-zip.org/a/7z2409.exe",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "notepadpp_x64",
                title = "Notepad++ Source & Config Editor (x64, Legacy Alias)",
                category = "utilities",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Lightweight native Win32 programmer's editor.",
                fileName = "npp.Installer.x64.exe",
                primaryUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases",
                githubRepo = "notepad-plus-plus/notepad-plus-plus",
                githubAssetPattern = """npp\..*Installer\.x64\.exe$""",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "app_notepadpp_x64",
                title = "Notepad++ (x64 Portable / Installer)",
                category = "utilities",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Ultra-light native Win32 editor ideal for low-CPU TCG guest sessions.",
                fileName = "npp.Installer.x64.exe",
                primaryUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases",
                githubRepo = "notepad-plus-plus/notepad-plus-plus",
                githubAssetPattern = """npp\..*Installer\.x64\.exe$""",
                targetOs = "win7",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "app_notepadpp_x86",
                title = "Notepad++ (32-bit x86)",
                category = "utilities",
                osMatch = "WinXP / 7 / 10 / 11 x86",
                versionLabel = "Latest",
                description = "Lightweight 32-bit Notepad++ compatible with XP through Windows 11.",
                fileName = "npp.Installer.exe",
                primaryUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases",
                githubRepo = "notepad-plus-plus/notepad-plus-plus",
                githubAssetPattern = """npp\..*Installer\.exe$""",
                targetOs = "xp",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "app_sumatrapdf_x64",
                title = "SumatraPDF (x64 Portable)",
                category = "utilities",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Tiny, instant-launch PDF/EPUB/XPS reader with zero background services.",
                fileName = "SumatraPDF-64.zip",
                primaryUrl = "https://github.com/sumatrapdfreader/sumatrapdf/releases",
                githubRepo = "sumatrapdfreader/sumatrapdf",
                githubAssetPattern = """SumatraPDF-.*-64\.zip$""",
                targetOs = "win7",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "app_sumatrapdf_x86",
                title = "SumatraPDF (32-bit x86 Portable)",
                category = "utilities",
                osMatch = "WinXP / 7 / 10 x86",
                versionLabel = "Latest",
                description = "Lightweight 32-bit portable PDF reader for classic and modern Windows.",
                fileName = "SumatraPDF-32.zip",
                primaryUrl = "https://github.com/sumatrapdfreader/sumatrapdf/releases",
                githubRepo = "sumatrapdfreader/sumatrapdf",
                githubAssetPattern = """SumatraPDF-.*(?<!64)\.zip$""",
                targetOs = "all",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "app_openshell",
                title = "Open-Shell Menu (Lightweight Classic Start Menu)",
                category = "utilities",
                osMatch = "Win8 / 10 / 11",
                versionLabel = "Latest",
                description = "Replaces heavy Win10/11 XAML Start Menu with a fast classic Win32 menu for huge TCG responsiveness gains.",
                fileName = "OpenShellSetup.exe",
                primaryUrl = "https://github.com/Open-Shell/Open-Shell-Menu/releases",
                githubRepo = "Open-Shell/Open-Shell-Menu",
                githubAssetPattern = """OpenShellSetup_.*\.exe$""",
                targetOs = "win10_11",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "app_systeminformer",
                title = "System Informer (Task Manager & Diagnostics)",
                category = "utilities",
                osMatch = "Win7 / 10 / 11",
                versionLabel = "Latest",
                description = "Open-source deep process, thread, GPU, and driver diagnostics tool (successor to Process Hacker).",
                fileName = "systeminformer-setup.exe",
                primaryUrl = "https://github.com/winsiderss/systeminformer/releases",
                githubRepo = "winsiderss/systeminformer",
                githubAssetPattern = """systeminformer-.*-setup\.exe$""",
                targetOs = "win10_11",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "app_procexp",
                title = "Microsoft Sysinternals Process Explorer (Portable)",
                category = "utilities",
                osMatch = "WinXP - Win11",
                versionLabel = "Latest",
                description = "Official Microsoft portable process & DLL inspector for spotting CPU/handle bottlenecks under TCG.",
                fileName = "ProcessExplorer.zip",
                primaryUrl = "https://download.sysinternals.com/files/ProcessExplorer.zip",
                targetOs = "all",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "app_autoruns",
                title = "Microsoft Sysinternals Autoruns (Portable)",
                category = "utilities",
                osMatch = "WinXP - Win11",
                versionLabel = "Latest",
                description = "Official Microsoft startup manager for disabling bloat services to accelerate guest boot & FPS.",
                fileName = "Autoruns.zip",
                primaryUrl = "https://download.sysinternals.com/files/Autoruns.zip",
                targetOs = "all",
                installHint = "portable_zip"
            ),

            // ---------------- Media ----------------
            RelayCatalogPackage(
                id = "app_mpchc_x64",
                title = "MPC-HC clsid2 (x64 Lightweight Media Player)",
                category = "media",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Fast native Win32/DirectShow video & audio player with minimal TCG CPU overhead.",
                fileName = "MPC-HC.x64.exe",
                primaryUrl = "https://github.com/clsid2/mpc-hc/releases",
                githubRepo = "clsid2/mpc-hc",
                githubAssetPattern = """MPC-HC\..*\.x64\.exe$""",
                targetOs = "win7",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "app_mpchc_x86",
                title = "MPC-HC clsid2 (32-bit x86)",
                category = "media",
                osMatch = "Win7 / 10 / 11 x86",
                versionLabel = "Latest",
                description = "32-bit MPC-HC lightweight media player fork by clsid2.",
                fileName = "MPC-HC.x86.exe",
                primaryUrl = "https://github.com/clsid2/mpc-hc/releases",
                githubRepo = "clsid2/mpc-hc",
                githubAssetPattern = """MPC-HC\..*\.x86\.exe$""",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "vlc_x64",
                title = "VLC Media Player (x64, Legacy Alias)",
                category = "media",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "3.0.21",
                description = "Open-source universal audio & video player.",
                fileName = "vlc-3.0.21-win64.exe",
                primaryUrl = "https://get.videolan.org/vlc/3.0.21/win64/vlc-3.0.21-win64.exe",
                fallbackUrl = "https://download.videolan.org/pub/videolan/vlc/3.0.21/win64/vlc-3.0.21-win64.exe",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "app_vlc_x64",
                title = "VLC Media Player Portable (x64)",
                category = "media",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "3.0.21",
                description = "Official VideoLAN VLC 3.0.21 64-bit portable ZIP archive.",
                fileName = "vlc-3.0.21-win64.zip",
                primaryUrl = "https://get.videolan.org/vlc/3.0.21/win64/vlc-3.0.21-win64.zip",
                fallbackUrl = "https://download.videolan.org/pub/videolan/vlc/3.0.21/win64/vlc-3.0.21-win64.zip",
                targetOs = "win7",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "app_vlc_x86",
                title = "VLC Media Player Portable (32-bit x86)",
                category = "media",
                osMatch = "WinXP / 7 / 10 / 11 x86",
                versionLabel = "3.0.21",
                description = "Official VideoLAN VLC 3.0.21 32-bit portable ZIP archive.",
                fileName = "vlc-3.0.21-win32.zip",
                primaryUrl = "https://get.videolan.org/vlc/3.0.21/win32/vlc-3.0.21-win32.zip",
                fallbackUrl = "https://download.videolan.org/pub/videolan/vlc/3.0.21/win32/vlc-3.0.21-win32.zip",
                targetOs = "all",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "everything_x64",
                title = "Everything Instant File Search (x64)",
                category = "utilities",
                osMatch = "WinXP / 7 / 10 / 11 x64",
                versionLabel = "1.4.1",
                description = "Voidtools ultra-fast NTFS filename search engine.",
                fileName = "Everything-1.4.1.1026.x64-Setup.exe",
                primaryUrl = "https://www.voidtools.com/Everything-1.4.1.1026.x64-Setup.exe",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "everything_x86",
                title = "Everything Instant File Search (x86)",
                category = "utilities",
                osMatch = "WinXP / 7 / 10 / 11 x86",
                versionLabel = "1.4.1",
                description = "Voidtools ultra-fast NTFS filename search engine (32-bit).",
                fileName = "Everything-1.4.1.1026.x86-Setup.exe",
                primaryUrl = "https://www.voidtools.com/Everything-1.4.1.1026.x86-Setup.exe",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "sharex",
                title = "ShareX Screenshot & Capture",
                category = "utilities",
                osMatch = "Win7 / 10 / 11",
                versionLabel = "Latest",
                description = "Open-source screen capture, GIF recorder, and OCR tool.",
                fileName = "ShareX-setup.exe",
                primaryUrl = "https://github.com/ShareX/ShareX/releases/latest",
                githubRepo = "ShareX/ShareX",
                githubAssetPattern = """ShareX-.*-setup\.exe$""",
                targetOs = "win7",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "bleachbit_portable",
                title = "BleachBit Portable Cleaner",
                category = "utilities",
                osMatch = "Win7 / 10 / 11",
                versionLabel = "4.6.2",
                description = "Open-source disk cleaner & privacy scrubber (portable ZIP).",
                fileName = "BleachBit-4.6.2-portable.zip",
                primaryUrl = "https://download.bleachbit.org/BleachBit-4.6.2-portable.zip",
                targetOs = "win7",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "powertoys_x64",
                title = "Microsoft PowerToys (x64)",
                category = "utilities",
                osMatch = "Win10 / 11 x64",
                versionLabel = "Latest",
                description = "FancyZones, PowerToys Run, Color Picker & window utilities.",
                fileName = "PowerToysUserSetup-x64.exe",
                primaryUrl = "https://github.com/microsoft/PowerToys/releases/latest",
                githubRepo = "microsoft/PowerToys",
                githubAssetPattern = """PowerToysUserSetup-.*-x64\.exe$""",
                targetOs = "win10",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "geany_x64",
                title = "Geany Fast Code IDE (x64)",
                category = "utilities",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "2.0",
                description = "Lightweight GTK IDE ideal for C, Python, and TCG VMs.",
                fileName = "geany-2.0_setup.exe",
                primaryUrl = "https://download.geany.org/geany-2.0_setup.exe",
                targetOs = "win7",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "git_windows_x64",
                title = "Git for Windows (x64)",
                category = "utilities",
                osMatch = "Win10 / 11 x64",
                versionLabel = "Latest",
                description = "Official Git CLI, Git Bash, and credential helper.",
                fileName = "Git-64-bit.exe",
                primaryUrl = "https://github.com/git-for-windows/git/releases/latest",
                githubRepo = "git-for-windows/git",
                githubAssetPattern = """Git-.*-64-bit\.exe$""",
                targetOs = "win10",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "dosbox_x_x64",
                title = "DOSBox-X Retro PC Emulator (x64)",
                category = "utilities",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Enhanced DOS & Windows 3.1/9x emulator (portable ZIP).",
                fileName = "dosbox-x-win64.zip",
                primaryUrl = "https://github.com/joncampbell123/dosbox-x/releases/latest",
                githubRepo = "joncampbell123/dosbox-x",
                githubAssetPattern = """dosbox-x-vsbuild-win64-.*\.zip$""",
                targetOs = "win7",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "scummvm_x64",
                title = "ScummVM Classic Adventure Engine (x64)",
                category = "utilities",
                osMatch = "Win7 / 10 / 11 x64",
                versionLabel = "2.9.0",
                description = "Runs classic graphic adventures & RPGs cleanly.",
                fileName = "scummvm-2.9.0-win32-x86_64.zip",
                primaryUrl = "https://downloads.scummvm.org/frs/scummvm/2.9.0/scummvm-2.9.0-win32-x86_64.zip",
                targetOs = "win7",
                installHint = "portable_zip"
            ),
            RelayCatalogPackage(
                id = "supermium_150_x64",
                title = "Supermium Modern Browser (x64)",
                category = "browsers",
                osMatch = "WinXP / Vista / 7 / 10 / 11 x64",
                versionLabel = "Latest",
                description = "Modern Chromium fork supporting legacy Windows through Win11.",
                fileName = "supermium_64_setup.exe",
                primaryUrl = "https://github.com/win32ss/supermium/releases/latest",
                githubRepo = "win32ss/supermium",
                githubAssetPattern = """supermium_.*_64_setup\.exe$""",
                targetOs = "all",
                installHint = "installer_exe"
            ),
            RelayCatalogPackage(
                id = "supermium_150_x86",
                title = "Supermium Modern Browser (x86)",
                category = "browsers",
                osMatch = "WinXP / Vista / 7 / 10 / 11 x86",
                versionLabel = "Latest",
                description = "32-bit modern Chromium fork for XP/Vista/7.",
                fileName = "supermium_32_setup.exe",
                primaryUrl = "https://github.com/win32ss/supermium/releases/latest",
                githubRepo = "win32ss/supermium",
                githubAssetPattern = """supermium_.*_32_setup\.exe$""",
                targetOs = "all",
                installHint = "installer_exe"
            )
        )

        val OFFICIAL_CATALOG_BY_ID: Map<String, RelayCatalogPackage> =
            OFFICIAL_CATALOG.associateBy { it.id }
    }
}
