package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SharedFolderFileItem(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

/**
 * Pure-Kotlin loopback HTTP + WebDAV server (`127.0.0.1:<port>`).
 * Inside QEMU SLIRP user-mode networking (`10.0.2.0/24`), the guest can access:
 * - Browser / curl / Explorer HTTP: `http://10.0.2.2:<port>/`
 * - Windows Map Network Drive WebDAV: `\\10.0.2.2@<port>\DavWWWRoot`
 */
class HostGuestShareServer(
    private val context: Context? = null
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _listenPort = MutableStateFlow(8085)
    val listenPort: StateFlow<Int> = _listenPort.asStateFlow()

    private val _guestHttpUrl = MutableStateFlow("http://10.0.2.2:8085")
    val guestHttpUrl: StateFlow<String> = _guestHttpUrl.asStateFlow()

    private val _guestWebDavPath = MutableStateFlow("\\\\10.0.2.2@8085\\DavWWWRoot")
    val guestWebDavPath: StateFlow<String> = _guestWebDavPath.asStateFlow()

    private val _sharedFiles = MutableStateFlow<List<SharedFolderFileItem>>(emptyList())
    val sharedFiles: StateFlow<List<SharedFolderFileItem>> = _sharedFiles.asStateFlow()

    private val _statusText = MutableStateFlow("Stopped")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _activeRootLabel = MutableStateFlow("App Shared Folder")
    val activeRootLabel: StateFlow<String> = _activeRootLabel.asStateFlow()

    private val _isLanMode = MutableStateFlow(false)
    val isLanMode: StateFlow<Boolean> = _isLanMode.asStateFlow()

    private val _activeAccessToken = MutableStateFlow("")
    val activeAccessToken: StateFlow<String> = _activeAccessToken.asStateFlow()

    private val _lanDropUrl = MutableStateFlow("")
    val lanDropUrl: StateFlow<String> = _lanDropUrl.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val activeClients = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
    private var backingDir: File? = null
    private var backingTreeUri: Uri? = null
    private var configuredToken: String? = null

    fun defaultShareDir(): File? {
        val ctx = context ?: return null
        return File(ctx.filesDir, "shared_drop").apply { mkdirs() }
    }

    fun start(
        rootPathOrTreeUri: String? = null,
        preferredPort: Int = 8085,
        bindAllInterfaces: Boolean = false,
        accessToken: String? = null
    ): Result<Int> {
        stop()

        val raw = rootPathOrTreeUri?.trim().orEmpty()
        if (raw.startsWith("content://") && context != null) {
            val treeUri = Uri.parse(raw)
            backingTreeUri = treeUri
            backingDir = null
            _activeRootLabel.value = resolveTreeRootName(context, treeUri)
        } else {
            val dir = if (raw.isNotBlank()) File(raw) else defaultShareDir()
            if (dir == null) {
                return Result.failure(IllegalStateException("No backing folder or Context available"))
            }
            dir.mkdirs()
            backingDir = dir
            backingTreeUri = null
            _activeRootLabel.value = dir.name.ifBlank { "shared_drop" }
        }

        val bindAddress = if (bindAllInterfaces) {
            InetAddress.getByName("0.0.0.0")
        } else {
            InetAddress.getByName("127.0.0.1")
        }

        val socket = try {
            ServerSocket(preferredPort, 32, bindAddress)
        } catch (_: Exception) {
            try {
                ServerSocket(0, 32, bindAddress)
            } catch (e: Exception) {
                _statusText.value = "Failed to bind share server: ${e.message}"
                return Result.failure(e)
            }
        }

        val resolvedToken = if (bindAllInterfaces) {
            accessToken?.trim()?.takeIf { it.isNotEmpty() }
                ?: LanRemoteServerAndQr.generateOneTimePassword(8)
        } else {
            accessToken?.trim()?.takeIf { it.isNotEmpty() }
        }
        configuredToken = resolvedToken
        _activeAccessToken.value = resolvedToken.orEmpty()
        _isLanMode.value = bindAllInterfaces

        serverSocket = socket
        val boundPort = socket.localPort
        _listenPort.value = boundPort
        _guestHttpUrl.value = "http://10.0.2.2:$boundPort"
        _guestWebDavPath.value = "\\\\10.0.2.2@$boundPort\\DavWWWRoot"
        _lanDropUrl.value = if (bindAllInterfaces) {
            val lanIp = LanRemoteServerAndQr.findLocalLanIpv4()
            val tok = resolvedToken.orEmpty()
            if (tok.isNotBlank()) "http://$lanIp:$boundPort/?token=$tok" else "http://$lanIp:$boundPort/"
        } else {
            ""
        }
        _isRunning.value = true
        _statusText.value = if (bindAllInterfaces) {
            "LAN Drop Portal on ${_lanDropUrl.value}"
        } else {
            "Serving ${_activeRootLabel.value} on 127.0.0.1:$boundPort"
        }
        refreshFiles()

        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                activeClients.add(client)
                launch {
                    try {
                        handleClient(client)
                    } finally {
                        activeClients.remove(client)
                        runCatching { client.close() }
                    }
                }
            }
        }
        return Result.success(boundPort)
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        activeClients.forEach { s -> runCatching { s.close() } }
        activeClients.clear()
        configuredToken = null
        _isRunning.value = false
        _isLanMode.value = false
        _activeAccessToken.value = ""
        _lanDropUrl.value = ""
        _statusText.value = "Stopped"
    }

    fun refreshFiles() {
        _sharedFiles.value = listEntries("")
    }

    fun writeHostFile(fileName: String, bytes: ByteArray): Result<String> {
        val safeName = sanitizeSegment(fileName).ifBlank { "shared_${System.currentTimeMillis()}.bin" }
        return try {
            val dir = backingDir
            val treeUri = backingTreeUri
            if (dir != null) {
                dir.mkdirs()
                val target = resolveFile(dir, listOf(safeName))
                    ?: return Result.failure(IllegalArgumentException("Invalid shared filename"))
                writeFileAtomically(target, bytes)
                refreshFiles()
                Result.success(safeName)
            } else if (treeUri != null && context != null) {
                val rootDoc = resolveSafEntry(context, treeUri, emptyList())
                    ?: return Result.failure(IllegalStateException("Invalid SAF tree"))
                findSafChild(context, treeUri, rootDoc.documentId, safeName)?.let { existing ->
                    DocumentsContract.deleteDocument(context.contentResolver, existing.uri)
                }
                val createdUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    rootDoc.uri,
                    "application/octet-stream",
                    safeName
                ) ?: return Result.failure(IllegalStateException("Unable to create SAF file"))
                context.contentResolver.openOutputStream(createdUri)?.use { out ->
                    out.write(bytes)
                }
                refreshFiles()
                Result.success(safeName)
            } else {
                Result.failure(IllegalStateException("Share server folder not configured"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun deleteHostFile(relativePath: String): Boolean {
        val segments = splitCleanSegments(relativePath)
        if (segments.isEmpty()) return false
        val deleted = try {
            val dir = backingDir
            val treeUri = backingTreeUri
            if (dir != null) {
                val target = resolveFile(dir, segments)
                if (target != null && target.exists()) target.deleteRecursively() else false
            } else if (treeUri != null && context != null) {
                val target = resolveSafEntry(context, treeUri, segments) ?: return false
                DocumentsContract.deleteDocument(context.contentResolver, target.uri)
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
        if (deleted) refreshFiles()
        return deleted
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 15_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = readLineCrLf(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val rawUri = parts[1]
            val rawTarget = rawUri.substringBefore('?')
            val rawQuery = rawUri.substringAfter('?', "")
            val queryParams = parseQueryParams(rawQuery)

            val headers = LinkedHashMap<String, String>()
            var headerLines = 0
            while (headerLines < 64) {
                val line = readLineCrLf(input) ?: break
                if (line.isEmpty()) break
                headerLines++
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.US)] =
                        line.substring(colon + 1).trim()
                }
            }

            if (!isAuthorized(sock, queryParams, headers)) {
                writeSimpleResponse(
                    output,
                    "401 Unauthorized",
                    "text/plain; charset=utf-8",
                    "Unauthorized: missing or invalid SnapVM LAN token\n"
                )
                output.flush()
                return
            }

            val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val requestBody = if (contentLength in 1L..64L * 1024L * 1024L) {
                readExactBytes(input, contentLength.toInt())
            } else {
                ByteArray(0)
            }

            val cleanPath = decodeAndNormalizeDavPath(rawTarget)
            val segments = splitCleanSegments(cleanPath)
            val activeToken = configuredToken.orEmpty()

            when (method) {
                "OPTIONS" -> {
                    val hdr = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("DAV: 1, 2\r\n")
                        append("MS-Author-Via: DAV\r\n")
                        append("Allow: OPTIONS, GET, HEAD, POST, PUT, DELETE, PROPFIND, MKCOL, MOVE, LOCK, UNLOCK\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(hdr.toByteArray(StandardCharsets.UTF_8))
                }
                "PROPFIND" -> {
                    val depth = headers["depth"]?.trim() ?: "1"
                    handlePropFind(output, cleanPath, segments, depth)
                }
                "GET", "HEAD" -> {
                    handleGetOrHead(
                        output = output,
                        segments = segments,
                        sendBody = method == "GET",
                        wantsJson = queryParams["format"].equals("json", ignoreCase = true),
                        tokenParam = activeToken
                    )
                }
                "PUT" -> {
                    val ok = writeEntryBytes(segments, requestBody)
                    val status = if (ok) "201 Created" else "500 Internal Server Error"
                    writeSimpleResponse(output, status, "text/plain", if (ok) "Uploaded\n" else "Write failed\n")
                }
                "POST" -> {
                    val contentType = headers["content-type"].orEmpty()
                    val ok = if (contentType.startsWith("multipart/form-data", ignoreCase = true)) {
                        handleMultipartUpload(contentType, requestBody, segments)
                    } else {
                        val fileName = headers["x-file-name"]?.let { sanitizeSegment(it) }.orEmpty()
                        val targetSegs = if (fileName.isNotBlank()) segments + fileName else segments
                        writeEntryBytes(targetSegs, requestBody)
                    }
                    if (ok) {
                        val suffix = if (activeToken.isNotBlank()) "?token=${URLEncoder.encode(activeToken, "UTF-8")}" else ""
                        val html = "<html><body><p>Upload complete. <a href=\"/$suffix\">Back</a></p></body></html>"
                        writeSimpleResponse(output, "200 OK", "text/html; charset=utf-8", html)
                    } else {
                        writeSimpleResponse(output, "400 Bad Request", "text/plain", "Upload failed\n")
                    }
                }
                "MKCOL" -> {
                    val ok = createDirectory(segments)
                    writeSimpleResponse(
                        output,
                        if (ok) "201 Created" else "409 Conflict",
                        "text/plain",
                        ""
                    )
                }
                "DELETE" -> {
                    val ok = deleteEntry(segments)
                    writeSimpleResponse(
                        output,
                        if (ok) "204 No Content" else "404 Not Found",
                        "text/plain",
                        ""
                    )
                }
                "MOVE" -> {
                    val destHeader = headers["destination"].orEmpty()
                    val destPath = destHeader.substringAfter("://", destHeader)
                        .let { if (destHeader.contains("://")) "/" + it.substringAfter("/", "") else it }
                    val destSegs = splitCleanSegments(decodeAndNormalizeDavPath(destPath))
                    val ok = moveEntry(segments, destSegs)
                    writeSimpleResponse(
                        output,
                        if (ok) "201 Created" else "409 Conflict",
                        "text/plain",
                        ""
                    )
                }
                "LOCK" -> {
                    val href = escapeXml(buildHref(segments, isDir = false))
                    val token = "opaquelocktoken:${System.currentTimeMillis()}"
                    val xml = """<?xml version="1.0" encoding="utf-8" ?>
<D:prop xmlns:D="DAV:"><D:lockdiscovery><D:activelock>
<D:locktype><D:write/></D:locktype>
<D:lockscope><D:exclusive/></D:lockscope>
<D:depth>0</D:depth>
<D:timeout>Second-600</D:timeout>
<D:locktoken><D:href>$token</D:href></D:locktoken>
<D:lockroot><D:href>$href</D:href></D:lockroot>
</D:activelock></D:lockdiscovery></D:prop>"""
                    val bytes = xml.toByteArray(StandardCharsets.UTF_8)
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/xml; charset=utf-8\r\nLock-Token: <$token>\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    output.write(hdr.toByteArray(StandardCharsets.UTF_8))
                    output.write(bytes)
                }
                "UNLOCK" -> {
                    writeSimpleResponse(output, "204 No Content", "text/plain", "")
                }
                else -> {
                    writeSimpleResponse(output, "405 Method Not Allowed", "text/plain", "Unsupported\n")
                }
            }
            output.flush()
        }
    }

    private fun handleGetOrHead(
        output: OutputStream,
        segments: List<String>,
        sendBody: Boolean,
        wantsJson: Boolean = false,
        tokenParam: String = ""
    ) {
        val dir = backingDir
        val treeUri = backingTreeUri

        if (dir != null) {
            val target = resolveFile(dir, segments)
            if (target == null || !target.exists()) {
                writeSimpleResponse(output, "404 Not Found", "text/plain", "Not found\n")
                return
            }
            if (target.isDirectory) {
                val entries = listEntries(segments.joinToString("/"))
                if (wantsJson) {
                    val json = buildDirectoryJson(segments, entries)
                    writeSimpleResponse(output, "200 OK", "application/json; charset=utf-8", if (sendBody) json else "")
                    return
                }
                val html = buildDirectoryHtml(segments, entries, tokenParam)
                writeSimpleResponse(output, "200 OK", "text/html; charset=utf-8", if (sendBody) html else "")
                return
            }
            val mime = guessMimeType(target.name)
            val len = target.length()
            val hdr = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: $len\r\nAccept-Ranges: none\r\nConnection: close\r\n\r\n"
            output.write(hdr.toByteArray(StandardCharsets.UTF_8))
            if (sendBody) {
                target.inputStream().use { it.copyTo(output, 65536) }
            }
            return
        }

        if (treeUri != null && context != null) {
            val doc = resolveSafEntry(context, treeUri, segments)
            if (doc == null) {
                writeSimpleResponse(output, "404 Not Found", "text/plain", "Not found\n")
                return
            }
            if (doc.isDirectory) {
                val entries = listEntries(segments.joinToString("/"))
                if (wantsJson) {
                    val json = buildDirectoryJson(segments, entries)
                    writeSimpleResponse(output, "200 OK", "application/json; charset=utf-8", if (sendBody) json else "")
                    return
                }
                val html = buildDirectoryHtml(segments, entries, tokenParam)
                writeSimpleResponse(output, "200 OK", "text/html; charset=utf-8", if (sendBody) html else "")
                return
            }
            val mime = doc.mimeType.takeIf { it.isNotBlank() } ?: guessMimeType(doc.name)
            val len = doc.sizeBytes.coerceAtLeast(0L)
            val hdr = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: $len\r\nConnection: close\r\n\r\n"
            output.write(hdr.toByteArray(StandardCharsets.UTF_8))
            if (sendBody) {
                context.contentResolver.openInputStream(doc.uri)?.use { it.copyTo(output, 65536) }
            }
            return
        }

        writeSimpleResponse(output, "503 Service Unavailable", "text/plain", "Share root unavailable\n")
    }

    private fun handlePropFind(
        output: OutputStream,
        cleanPath: String,
        segments: List<String>,
        depth: String
    ) {
        val selfInfo = statEntry(segments)
        if (selfInfo == null) {
            writeSimpleResponse(output, "404 Not Found", "text/plain", "Not found\n")
            return
        }
        val items = mutableListOf<Pair<String, SharedFolderFileItem>>()
        items += buildHref(segments, selfInfo.isDirectory) to selfInfo
        if (selfInfo.isDirectory && depth != "0") {
            val children = listEntries(segments.joinToString("/"))
            children.forEach { child ->
                val childSegs = segments + child.name
                items += buildHref(childSegs, child.isDirectory) to child
            }
        }

        val rfc1123 = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        val iso8601 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val xml = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<D:multistatus xmlns:D=\"DAV:\">\n")
            for ((href, item) in items) {
                val modDate = Date(item.lastModifiedMs.coerceAtLeast(0L))
                append("  <D:response>\n")
                append("    <D:href>").append(escapeXml(href)).append("</D:href>\n")
                append("    <D:propstat>\n")
                append("      <D:prop>\n")
                append("        <D:displayname>").append(escapeXml(item.name.ifBlank { "DavWWWRoot" })).append("</D:displayname>\n")
                if (item.isDirectory) {
                    append("        <D:resourcetype><D:collection/></D:resourcetype>\n")
                } else {
                    append("        <D:resourcetype/>\n")
                    append("        <D:getcontentlength>").append(item.sizeBytes).append("</D:getcontentlength>\n")
                    append("        <D:getcontenttype>").append(guessMimeType(item.name)).append("</D:getcontenttype>\n")
                }
                append("        <D:getlastmodified>").append(rfc1123.format(modDate)).append("</D:getlastmodified>\n")
                append("        <D:creationdate>").append(iso8601.format(modDate)).append("</D:creationdate>\n")
                append("      </D:prop>\n")
                append("      <D:status>HTTP/1.1 200 OK</D:status>\n")
                append("    </D:propstat>\n")
                append("  </D:response>\n")
            }
            append("</D:multistatus>\n")
        }

        val bytes = xml.toByteArray(StandardCharsets.UTF_8)
        val hdr = "HTTP/1.1 207 Multi-Status\r\nContent-Type: application/xml; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
        output.write(bytes)
    }

    private fun handleMultipartUpload(
        contentType: String,
        body: ByteArray,
        targetDirSegments: List<String>
    ): Boolean {
        val boundaryMatch = Regex("boundary=([^;\\s\"]+)").find(contentType) ?: return false
        val boundary = "--" + boundaryMatch.groupValues[1]
        val raw = String(body, StandardCharsets.ISO_8859_1)
        val sections = raw.split(boundary)
        var savedAny = false
        for (sec in sections) {
            val idx = sec.indexOf("\r\n\r\n")
            if (idx <= 0) continue
            val partHeaders = sec.substring(0, idx)
            val filenameMatch = Regex("filename=\"([^\"]+)\"").find(partHeaders) ?: continue
            val cleanFileName = sanitizeSegment(filenameMatch.groupValues[1])
            if (cleanFileName.isBlank()) continue
            var payloadStr = sec.substring(idx + 4)
            if (payloadStr.endsWith("\r\n")) {
                payloadStr = payloadStr.dropLast(2)
            }
            val payloadBytes = payloadStr.toByteArray(StandardCharsets.ISO_8859_1)
            if (writeEntryBytes(targetDirSegments + cleanFileName, payloadBytes)) {
                savedAny = true
            }
        }
        return savedAny
    }

    private fun statEntry(segments: List<String>): SharedFolderFileItem? {
        val dir = backingDir
        if (dir != null) {
            val f = resolveFile(dir, segments) ?: return null
            if (!f.exists()) return null
            return SharedFolderFileItem(
                name = if (segments.isEmpty()) dir.name else f.name,
                relativePath = segments.joinToString("/"),
                isDirectory = f.isDirectory,
                sizeBytes = if (f.isDirectory) 0L else f.length(),
                lastModifiedMs = f.lastModified()
            )
        }
        val treeUri = backingTreeUri
        if (treeUri != null && context != null) {
            val doc = resolveSafEntry(context, treeUri, segments) ?: return null
            return SharedFolderFileItem(
                name = doc.name,
                relativePath = segments.joinToString("/"),
                isDirectory = doc.isDirectory,
                sizeBytes = if (doc.isDirectory) 0L else doc.sizeBytes,
                lastModifiedMs = doc.lastModifiedMs
            )
        }
        return null
    }

    private fun listEntries(relativeDir: String): List<SharedFolderFileItem> {
        val segments = splitCleanSegments(relativeDir)
        val dir = backingDir
        if (dir != null) {
            val folder = resolveFile(dir, segments) ?: return emptyList()
            if (!folder.exists() || !folder.isDirectory) return emptyList()
            return folder.listFiles().orEmpty()
                .filter { !it.name.endsWith(".tmp", ignoreCase = true) }
                .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
                .map { f ->
                    val rel = (segments + f.name).joinToString("/")
                    SharedFolderFileItem(
                        name = f.name,
                        relativePath = rel,
                        isDirectory = f.isDirectory,
                        sizeBytes = if (f.isDirectory) 0L else f.length(),
                        lastModifiedMs = f.lastModified()
                    )
                }
        }
        val treeUri = backingTreeUri
        if (treeUri != null && context != null) {
            val folder = resolveSafEntry(context, treeUri, segments) ?: return emptyList()
            if (!folder.isDirectory) return emptyList()
            return listSafChildren(context, treeUri, folder.documentId)
                .sortedWith(compareByDescending<SafDocEntry> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
                .map { child ->
                    SharedFolderFileItem(
                        name = child.name,
                        relativePath = (segments + child.name).joinToString("/"),
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isDirectory) 0L else child.sizeBytes,
                        lastModifiedMs = child.lastModifiedMs
                    )
                }
        }
        return emptyList()
    }

    private fun writeEntryBytes(segments: List<String>, bytes: ByteArray): Boolean {
        if (segments.isEmpty()) return false
        val ok = try {
            val dir = backingDir
            val treeUri = backingTreeUri
            if (dir != null) {
                val target = resolveFile(dir, segments) ?: return false
                target.parentFile?.mkdirs()
                writeFileAtomically(target, bytes)
                true
            } else if (treeUri != null && context != null) {
                val parent = resolveSafEntry(context, treeUri, segments.dropLast(1)) ?: return false
                val fileName = segments.last()
                findSafChild(context, treeUri, parent.documentId, fileName)?.let { existing ->
                    DocumentsContract.deleteDocument(context.contentResolver, existing.uri)
                }
                val createdUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    parent.uri,
                    "application/octet-stream",
                    fileName
                ) ?: return false
                context.contentResolver.openOutputStream(createdUri)?.use { out ->
                    out.write(bytes)
                }
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
        if (ok) refreshFiles()
        return ok
    }

    private fun createDirectory(segments: List<String>): Boolean {
        if (segments.isEmpty()) return false
        val ok = try {
            val dir = backingDir
            val treeUri = backingTreeUri
            if (dir != null) {
                val target = resolveFile(dir, segments) ?: return false
                target.mkdirs()
            } else if (treeUri != null && context != null) {
                val parent = resolveSafEntry(context, treeUri, segments.dropLast(1)) ?: return false
                DocumentsContract.createDocument(
                    context.contentResolver,
                    parent.uri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    segments.last()
                ) != null
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
        if (ok) refreshFiles()
        return ok
    }

    private fun deleteEntry(segments: List<String>): Boolean {
        if (segments.isEmpty()) return false
        val ok = try {
            val dir = backingDir
            val treeUri = backingTreeUri
            if (dir != null) {
                val target = resolveFile(dir, segments) ?: return false
                target.exists() && target.deleteRecursively()
            } else if (treeUri != null && context != null) {
                val target = resolveSafEntry(context, treeUri, segments) ?: return false
                DocumentsContract.deleteDocument(context.contentResolver, target.uri)
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
        if (ok) refreshFiles()
        return ok
    }

    private fun moveEntry(srcSegs: List<String>, dstSegs: List<String>): Boolean {
        if (srcSegs.isEmpty() || dstSegs.isEmpty()) return false
        val dir = backingDir ?: return false
        val src = resolveFile(dir, srcSegs) ?: return false
        val dst = resolveFile(dir, dstSegs) ?: return false
        if (!src.exists()) return false
        dst.parentFile?.mkdirs()
        val ok = src.renameTo(dst)
        if (ok) refreshFiles()
        return ok
    }

    private fun writeFileAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: File(".")
        parent.mkdirs()
        val tmp = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        if (tmp.exists()) tmp.delete()
        try {
            tmp.writeBytes(bytes)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            if (tmp.exists()) tmp.delete()
            throw t
        }
    }

    private fun resolveFile(root: File, segments: List<String>): File? {
        var cur = root.canonicalFile
        val rootCanonical = cur.path
        for (seg in segments) {
            if (seg.contains('\u0000') || seg == "." || seg == "..") return null
            cur = File(cur, seg).canonicalFile
        }
        return if (cur.path == rootCanonical || cur.path.startsWith(rootCanonical + File.separator)) cur else null
    }

    private data class SafDocEntry(
        val documentId: String,
        val uri: Uri,
        val name: String,
        val mimeType: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModifiedMs: Long
    )

    private fun resolveTreeRootName(ctx: Context, treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            docId.substringAfterLast(':').ifBlank { docId }
        } catch (_: Exception) {
            "SAF Shared Folder"
        }
    }

    private fun resolveSafEntry(ctx: Context, treeUri: Uri, segments: List<String>): SafDocEntry? {
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Exception) {
            return null
        }
        var current = SafDocEntry(
            documentId = rootId,
            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId),
            name = resolveTreeRootName(ctx, treeUri),
            mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
            isDirectory = true,
            sizeBytes = 0L,
            lastModifiedMs = System.currentTimeMillis()
        )
        for (seg in segments) {
            current = findSafChild(ctx, treeUri, current.documentId, seg) ?: return null
        }
        return current
    }

    private fun findSafChild(ctx: Context, treeUri: Uri, parentDocId: String, childName: String): SafDocEntry? {
        return listSafChildren(ctx, treeUri, parentDocId).firstOrNull { it.name == childName }
    }

    private fun listSafChildren(ctx: Context, treeUri: Uri, parentDocId: String): List<SafDocEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val out = mutableListOf<SafDocEntry>()
        try {
            ctx.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    out.add(
                        SafDocEntry(
                            documentId = docId,
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            name = name,
                            mimeType = mime,
                            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                            sizeBytes = size,
                            lastModifiedMs = mod
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun isAuthorized(
        sock: Socket,
        queryParams: Map<String, String>,
        headers: Map<String, String>
    ): Boolean {
        val expected = configuredToken?.takeIf { it.isNotBlank() } ?: return true
        // Preserve zero-token localhost/QEMU SLIRP guest access unless client arrives from non-loopback or supplies bad token.
        val remoteAddr = sock.inetAddress
        val suppliedQuery = queryParams["token"]
        val suppliedHeader = headers["x-snapvm-token"]
        val bearer = headers["authorization"]
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)
            ?.trim()
        val candidate = suppliedQuery ?: suppliedHeader ?: bearer
        if (candidate != null) {
            return constantTimeEquals(expected, candidate)
        }
        return remoteAddr != null && remoteAddr.isLoopbackAddress
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        RootfsSafeIo.constantTimeEquals(a, b)

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
                val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun buildDirectoryJson(segments: List<String>, entries: List<SharedFolderFileItem>): String {
        val path = "/" + segments.joinToString("/")
        val sb = StringBuilder()
        sb.append("{\"path\":\"").append(escapeJson(path)).append("\",\"entries\":[")
        entries.forEachIndexed { idx, item ->
            if (idx > 0) sb.append(',')
            sb.append("{\"name\":\"").append(escapeJson(item.name)).append('"')
            sb.append(",\"relativePath\":\"").append(escapeJson(item.relativePath)).append('"')
            sb.append(",\"isDirectory\":").append(item.isDirectory)
            sb.append(",\"sizeBytes\":").append(item.sizeBytes)
            sb.append(",\"lastModifiedMs\":").append(item.lastModifiedMs).append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun escapeJson(s: String): String = buildString(s.length + 4) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun buildDirectoryHtml(
        segments: List<String>,
        entries: List<SharedFolderFileItem>,
        tokenParam: String = ""
    ): String {
        val currentRel = "/" + segments.joinToString("/")
        val tokenSuffix = if (tokenParam.isNotBlank()) {
            "?token=" + URLEncoder.encode(tokenParam, "UTF-8")
        } else {
            ""
        }
        val postAction = escapeHtml(currentRel + tokenSuffix)
        return buildString {
            append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<title>SnapVM LAN Drop Portal</title>")
            append("<style>body{font-family:system-ui,sans-serif;background:#0b1120;color:#e2e8f0;padding:24px;max-width:860px;margin:auto;}")
            append("h2{margin:0 0 8px;color:#7dd3fc;}code{background:#1e293b;padding:2px 6px;border-radius:6px;}")
            append("a{color:#38bdf8;text-decoration:none;}table{width:100%;border-collapse:collapse;margin-top:16px;}")
            append("th,td{text-align:left;padding:10px 8px;border-bottom:1px solid #1e293b;}")
            append(".drop{border:2px dashed #38bdf8;border-radius:14px;padding:22px;text-align:center;margin:16px 0;background:#0f172a;}")
            append(".btn{background:#0284c7;color:#fff;border:none;border-radius:8px;padding:10px 16px;font-weight:600;cursor:pointer;}")
            append("</style></head><body>")
            append("<h2>SnapVM Studio File Drop (").append(escapeHtml(currentRel)).append(")</h2>")
            append("<p>Guest WebDAV: <code>\\\\10.0.2.2@").append(_listenPort.value).append("\\DavWWWRoot</code></p>")
            append("<div class=\"drop\" id=\"dz\">")
            append("<form id=\"uf\" method=\"POST\" enctype=\"multipart/form-data\" action=\"").append(postAction).append("\">")
            append("<p>Drop installers, ISOs, or saves here, or select files:</p>")
            append("<input type=\"file\" id=\"fi\" name=\"file\" multiple required/> ")
            append("<button class=\"btn\" type=\"submit\">Upload to Device</button></form>")
            append("<p id=\"st\" style=\"color:#94a3b8;font-size:13px;\"></p></div>")
            append("<table><tr><th>Name</th><th>Size</th><th>Action</th></tr>")
            if (segments.isNotEmpty()) {
                val parentHref = "/" + segments.dropLast(1).joinToString("/") + tokenSuffix
                append("<tr><td><a href=\"").append(escapeHtml(parentHref)).append("\">[Parent Directory]</a></td><td>-</td><td></td></tr>")
            }
            for (entry in entries) {
                val encoded = entry.relativePath.split('/').joinToString("/") {
                    URLEncoder.encode(it, "UTF-8").replace("+", "%20")
                }
                val suffix = if (entry.isDirectory) "/" else ""
                val itemHref = "/$encoded$suffix$tokenSuffix"
                append("<tr><td><a href=\"").append(escapeHtml(itemHref)).append("\">")
                append(escapeHtml(entry.name)).append(suffix)
                append("</a></td><td>")
                append(if (entry.isDirectory) "DIR" else "${entry.sizeBytes} B")
                append("</td><td>")
                if (!entry.isDirectory) {
                    append("<a href=\"").append(escapeHtml(itemHref)).append("\" download>Download</a>")
                }
                append("</td></tr>")
            }
            append("</table>")
            append("<script>const dz=document.getElementById('dz'),fi=document.getElementById('fi'),st=document.getElementById('st');")
            append("dz.ondragover=e=>{e.preventDefault();dz.style.borderColor='#a5f3fc';};")
            append("dz.ondragleave=()=>{dz.style.borderColor='#38bdf8';};")
            append("dz.ondrop=async e=>{e.preventDefault();dz.style.borderColor='#38bdf8';for(const f of e.dataTransfer.files){st.textContent='Uploading '+f.name+'...';const fd=new FormData();fd.append('file',f);await fetch('")
                .append(escapeJson(currentRel + tokenSuffix))
                .append("',{method:'POST',body:fd});}location.reload();};</script>")
            append("</body></html>")
        }
    }

    private fun writeSimpleResponse(output: OutputStream, status: String, contentType: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val hdr = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(StandardCharsets.UTF_8))
        if (bytes.isNotEmpty()) output.write(bytes)
    }

    private fun readLineCrLf(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val str = buf.toString("UTF-8")
                return str.trimEnd('\r')
            }
            buf.write(b)
            if (buf.size() > 16384) return buf.toString("UTF-8")
        }
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(out, offset, count - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == count) out else out.copyOf(offset)
    }

    private fun decodeAndNormalizeDavPath(rawPath: String): String {
        val decoded = try {
            URLDecoder.decode(rawPath, "UTF-8")
        } catch (_: Exception) {
            rawPath
        }
        val trimmed = decoded.trimStart('/')
        return when {
            trimmed.equals("DavWWWRoot", ignoreCase = true) -> ""
            trimmed.startsWith("DavWWWRoot/", ignoreCase = true) -> trimmed.substring("DavWWWRoot/".length)
            else -> trimmed
        }
    }

    private fun splitCleanSegments(path: String): List<String> =
        path.split('/').mapNotNull { seg ->
            val clean = sanitizeSegment(seg)
            if (clean.isBlank() || clean == "." || clean == "..") null else clean
        }

    private fun sanitizeSegment(name: String): String =
        name.replace('\\', '_').replace('/', '_').trim()

    private fun buildHref(segments: List<String>, isDir: Boolean): String {
        if (segments.isEmpty()) return "/"
        val joined = segments.joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        return if (isDir) "/$joined/" else "/$joined"
    }

    private fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        val fromAndroid = runCatching {
            MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)
        }.getOrNull()
        return fromAndroid ?: when (ext) {
            "iso" -> "application/x-iso9660-image"
            "qcow2", "img", "bin" -> "application/octet-stream"
            "txt", "log", "sh", "bat", "ps1" -> "text/plain; charset=utf-8"
            "html", "htm" -> "text/html; charset=utf-8"
            "json" -> "application/json"
            else -> "application/octet-stream"
        }
    }

    private fun escapeXml(s: String): String =
        RootfsSafeIo.escapeHtmlStrict(s)

    private fun escapeHtml(s: String): String =
        RootfsSafeIo.escapeHtmlStrict(s)
}
