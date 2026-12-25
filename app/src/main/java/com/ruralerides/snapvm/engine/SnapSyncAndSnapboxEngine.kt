package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Section 11: SnapDrop LAN Wi-Fi File Server (PIN + QR), Portable `.snapbox` v2 Export/Import
 * with automatic [UniversalDeviceProfiler] hardware remapping, and Zero-Permission SAF USB-C OTG Bridge.
 *
 * Strictly executes all sockets and file I/O on `Dispatchers.IO`.
 */
object SnapSyncAndSnapboxEngine {

    const val SNAPBOX_SCHEMA_VERSION = 2
    private const val MAX_SNAPBOX_MANIFEST_BYTES = 512 * 1024
    private const val MAX_SNAPBOX_TOTAL_BYTES = 128L * 1024L * 1024L
    private const val MAX_SNAPBOX_ENTRIES = 2048

    data class SnapDropServerInfo(
        val isRunning: Boolean,
        val url: String,
        val pin: String,
        val port: Int,
        val sharedPath: String
    )

    data class SnapboxManifestV2(
        val schemaVersion: Int = SNAPBOX_SCHEMA_VERSION,
        val containerName: String,
        val engineDomain: String,
        val sourceGpuFamily: String,
        val sourceRamMb: Long,
        val sourcePageSizeBytes: Long,
        val exportedAtMs: Long,
        val screenSize: String,
        val notes: String = ""
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("schemaVersion", schemaVersion)
            put("containerName", containerName)
            put("engineDomain", engineDomain)
            put("sourceGpuFamily", sourceGpuFamily)
            put("sourceRamMb", sourceRamMb)
            put("sourcePageSizeBytes", sourcePageSizeBytes)
            put("exportedAtMs", exportedAtMs)
            put("screenSize", screenSize)
            put("notes", notes)
        }

        fun toJsonString(): String {
            fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            return buildString {
                appendLine("{")
                appendLine("  \"schemaVersion\": $schemaVersion,")
                appendLine("  \"containerName\": \"${esc(containerName)}\",")
                appendLine("  \"engineDomain\": \"${esc(engineDomain)}\",")
                appendLine("  \"sourceGpuFamily\": \"${esc(sourceGpuFamily)}\",")
                appendLine("  \"sourceRamMb\": $sourceRamMb,")
                appendLine("  \"sourcePageSizeBytes\": $sourcePageSizeBytes,")
                appendLine("  \"exportedAtMs\": $exportedAtMs,")
                appendLine("  \"screenSize\": \"${esc(screenSize)}\",")
                appendLine("  \"notes\": \"${esc(notes)}\"")
                append("}")
            }
        }

        companion object {
            fun fromJson(json: JSONObject): SnapboxManifestV2 = SnapboxManifestV2(
                schemaVersion = json.optInt("schemaVersion", SNAPBOX_SCHEMA_VERSION),
                containerName = json.optString("containerName", "Imported Container"),
                engineDomain = json.optString("engineDomain", "WINE"),
                sourceGpuFamily = json.optString("sourceGpuFamily", "GENERIC_UNKNOWN"),
                sourceRamMb = json.optLong("sourceRamMb", 8192L),
                sourcePageSizeBytes = json.optLong("sourcePageSizeBytes", 4096L),
                exportedAtMs = json.optLong("exportedAtMs", System.currentTimeMillis()),
                screenSize = json.optString("screenSize", "1280x720"),
                notes = json.optString("notes", "")
            )
        }
    }

    data class SnapboxImportReport(
        val manifest: SnapboxManifestV2,
        val remappedGpuPath: UniversalDeviceProfiler.RecommendedGpuDriverPath,
        val remappedRamMb: Int,
        val extractedFileCount: Int,
        val summary: String
    )

    @Volatile
    private var dropSocket: ServerSocket? = null

    @Volatile
    private var dropJob: Job? = null

    @Volatile
    private var activePin: String = ""

    @Volatile
    private var activePort: Int = 8787

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun currentSnapDropInfo(filesDir: File): SnapDropServerInfo {
        val running = dropSocket?.let { !it.isClosed } == true
        val ip = resolveDeviceLanIpv4()
        val shared = SnapShellEngine.sharedDir(filesDir)
        return SnapDropServerInfo(
            isRunning = running,
            url = if (running) "http://$ip:$activePort/?pin=$activePin" else "",
            pin = activePin,
            port = activePort,
            sharedPath = shared.absolutePath
        )
    }

    private val activeDropClients = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()

    @Synchronized
    fun startSnapDropServer(filesDir: File, preferredPort: Int = 8787): SnapDropServerInfo {
        if (dropSocket?.let { !it.isClosed } == true) {
            return currentSnapDropInfo(filesDir)
        }
        val sharedDir = SnapShellEngine.sharedDir(filesDir)
        val sessionPin = (100000 + SecureRandom().nextInt(900000)).toString()
        val sock = runCatching { ServerSocket(preferredPort) }
            .getOrElse { runCatching { ServerSocket(0) }.getOrNull() }
            ?: return currentSnapDropInfo(filesDir)
        activePin = sessionPin
        dropSocket = sock
        activePort = sock.localPort
        dropJob = scope.launch {
            while (isActive && !sock.isClosed) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                activeDropClients.add(client)
                launch {
                    try {
                        serveSnapDropClient(client, sharedDir, sessionPin)
                    } finally {
                        activeDropClients.remove(client)
                        runCatching { client.close() }
                    }
                }
            }
        }
        return currentSnapDropInfo(filesDir)
    }

    @Synchronized
    fun stopSnapDropServer() {
        runCatching { dropSocket?.close() }
        dropSocket = null
        activeDropClients.forEach { s -> runCatching { s.close() } }
        activeDropClients.clear()
        dropJob?.cancel()
        dropJob = null
        activePin = ""
    }

    internal fun isSafeSnapDropTarget(sharedDir: File, rawRequestPath: String): File? {
        val decoded = runCatching { URLDecoder.decode(rawRequestPath, "UTF-8") }.getOrDefault(rawRequestPath)
        val cleanPath = decoded.trimStart('/')
        if (cleanPath.isEmpty() || !RootfsSafeIo.isArchiveEntryPathSafe(cleanPath)) return null
        val target = File(sharedDir, cleanPath).canonicalFile
        return if (RootfsSafeIo.isPathWithinRoot(sharedDir, target)) target else null
    }

    private fun serveSnapDropClient(socket: Socket, sharedDir: File, pin: String) {
        socket.use { s ->
            s.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val reqLine = reader.readLine() ?: return
            val rawPath = reqLine.split(' ').getOrNull(1) ?: "/"
            val rawTarget = rawPath.substringBefore('?')
            val rawQuery = rawPath.substringAfter('?', "")
            val suppliedPin = rawQuery.split('&')
                .firstOrNull { it.startsWith("pin=") }
                ?.substringAfter("pin=")
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                ?.trim()
            if (!RootfsSafeIo.constantTimeEquals(pin, suppliedPin)) {
                val html = "<html><body style='background:#0B0F14;color:#E2E8F0;font-family:sans-serif;padding:24px'>" +
                    "<h2>SnapDrop PIN Required</h2><p>Append <code>?pin=YOUR_6_DIGIT_PIN</code> or scan the QR code in SnapVM Studio.</p></body></html>"
                writeHttpResponse(s, 401, "text/html; charset=utf-8", html.toByteArray())
                return
            }

            val decodedTarget = runCatching { URLDecoder.decode(rawTarget, "UTF-8") }
                .getOrDefault(rawTarget)
                .trimStart('/')
            if (decodedTarget.isEmpty()) {
                val files = sharedDir.listFiles()?.sortedBy { it.name }.orEmpty()
                val rows = files.joinToString("") { f ->
                    val safeLabel = RootfsSafeIo.escapeHtmlStrict(f.name)
                    val encodedHref = URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
                    val safePin = RootfsSafeIo.escapeHtmlStrict(pin)
                    if (f.isFile) {
                        "<li><a style='color:#38BDF8' href='/$encodedHref?pin=$safePin'>$safeLabel</a> (${f.length() / 1024} KB)</li>"
                    } else {
                        "<li><b>[DIR]</b> $safeLabel</li>"
                    }
                }
                val html = "<html><body style='background:#0B0F14;color:#E2E8F0;font-family:sans-serif;padding:24px'>" +
                    "<h2>SnapDrop LAN — ~/SnapShared</h2><ul>$rows</ul></body></html>"
                writeHttpResponse(s, 200, "text/html; charset=utf-8", html.toByteArray())
            } else {
                val target = isSafeSnapDropTarget(sharedDir, rawTarget)
                if (target == null || !target.isFile) {
                    writeHttpResponse(s, 404, "text/plain", "Not found".toByteArray())
                    return
                }
                val len = target.length().coerceAtLeast(0L)
                val hdr = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/octet-stream\r\n" +
                    "Content-Length: $len\r\n" +
                    "Cache-Control: no-store\r\n" +
                    "X-Content-Type-Options: nosniff\r\n" +
                    "Connection: close\r\n\r\n"
                val out = s.getOutputStream()
                out.write(hdr.toByteArray(Charsets.US_ASCII))
                FileInputStream(target).use { it.copyTo(out, 65536) }
                out.flush()
            }
        }
    }

    private fun writeHttpResponse(socket: Socket, code: Int, contentType: String, body: ByteArray) {
        val status = when (code) {
            200 -> "OK"
            401 -> "Unauthorized"
            else -> "Not Found"
        }
        val hdr = "HTTP/1.1 $code $status\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        val out = socket.getOutputStream()
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    fun resolveDeviceLanIpv4(): String {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress
                ?: "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    /**
     * Exports a portable `.snapbox` (`schemaVersion = 2`) archive containing `manifest.json`
     * plus container config/metadata files into `~/SnapShared/SnapBox/`.
     */
    suspend fun exportSnapboxV2(
        filesDir: File,
        containerName: String,
        engineDomain: String,
        sourceFiles: List<File>,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile?,
        screenSize: String = "1280x720"
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val outDir = File(SnapShellEngine.sharedDir(filesDir), AppBrandConfig.SNAPBOX_SUBDIR).apply { mkdirs() }
            val safeName = containerName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "container" }
            val outFile = File(outDir, "${safeName}_v2.snapbox")
            val manifest = SnapboxManifestV2(
                schemaVersion = SNAPBOX_SCHEMA_VERSION,
                containerName = containerName,
                engineDomain = engineDomain,
                sourceGpuFamily = deviceProfile?.gpuVendorFamily?.name ?: "GENERIC_UNKNOWN",
                sourceRamMb = deviceProfile?.totalRamMb ?: 8192L,
                sourcePageSizeBytes = deviceProfile?.kernel?.pageSizeBytes ?: 4096L,
                exportedAtMs = System.currentTimeMillis(),
                screenSize = screenSize
            )

            ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifest.toJsonString().toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                val usedEntryNames = HashSet<String>()
                sourceFiles.filter { it.isFile && it.canRead() }.forEach { f ->
                    val parentPrefix = f.parentFile?.name?.replace(Regex("[^a-zA-Z0-9._-]"), "_")?.takeIf { it.isNotBlank() }
                    var entryName = f.name
                    if (!usedEntryNames.add(entryName)) {
                        entryName = if (parentPrefix != null) "${parentPrefix}_${f.name}" else "${usedEntryNames.size}_${f.name}"
                        usedEntryNames.add(entryName)
                    }
                    zos.putNextEntry(ZipEntry("payload/$entryName"))
                    FileInputStream(f).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            outFile
        }
    }

    /**
     * Imports a `.snapbox` archive and automatically remaps GPU driver path and RAM defaults
     * to match the current device's [UniversalDeviceProfiler.UniversalDeviceProfile].
     */
    suspend fun importSnapboxV2(
        snapboxFile: File,
        targetDir: File,
        targetDeviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile
    ): Result<SnapboxImportReport> = withContext(Dispatchers.IO) {
        runCatching {
            if (!snapboxFile.isFile || snapboxFile.length() == 0L) {
                throw IllegalStateException("Invalid .snapbox archive: file missing or empty")
            }
            val stageParent = targetDir.parentFile ?: targetDir
            stageParent.mkdirs()
            val stagingDir = File(stageParent, ".snapbox_stage_${System.nanoTime()}").apply { mkdirs() }
            try {
                val canonicalStage = stagingDir.canonicalFile
                var manifest: SnapboxManifestV2? = null
                var extracted = 0
                var entryCount = 0
                var totalBytes = 0L

                ZipInputStream(FileInputStream(snapboxFile)).use { zis ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        entryCount++
                        if (entryCount > MAX_SNAPBOX_ENTRIES) {
                            throw SecurityException("Archive exceeds maximum entry limit ($MAX_SNAPBOX_ENTRIES)")
                        }
                        if (!RootfsSafeIo.isArchiveEntryPathSafe(entry.name)) {
                            throw SecurityException("Unsafe archive entry path: ${entry.name}")
                        }
                        if (entry.name == "manifest.json") {
                            val manifestBuf = java.io.ByteArrayOutputStream()
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                if (manifestBuf.size() + read > MAX_SNAPBOX_MANIFEST_BYTES) {
                                    throw SecurityException("manifest.json exceeds size limit")
                                }
                                manifestBuf.write(buf, 0, read)
                            }
                            val txt = manifestBuf.toString(Charsets.UTF_8.name())
                            manifest = SnapboxManifestV2.fromJson(JSONObject(txt))
                        } else if (!entry.isDirectory && entry.name.startsWith("payload/")) {
                            val safeRel = entry.name.removePrefix("payload/")
                            if (!RootfsSafeIo.isArchiveEntryPathSafe(safeRel)) {
                                throw SecurityException("Unsafe payload path: ${entry.name}")
                            }
                            val out = File(canonicalStage, safeRel).canonicalFile
                            if (!RootfsSafeIo.isPathWithinRoot(canonicalStage, out)) {
                                throw SecurityException("Archive entry escapes target root: ${entry.name}")
                            }
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { fos ->
                                while (true) {
                                    val read = zis.read(buf)
                                    if (read <= 0) break
                                    totalBytes += read
                                    if (totalBytes > MAX_SNAPBOX_TOTAL_BYTES) {
                                        throw SecurityException("Archive exceeds decompressed size limit")
                                    }
                                    fos.write(buf, 0, read)
                                }
                            }
                            extracted++
                        }
                        zis.closeEntry()
                    }
                }

                val resolvedManifest = manifest ?: throw IllegalStateException("Invalid .snapbox archive: missing manifest.json")
                // Commit staged payload into targetDir only after full archive + manifest validation succeeds
                targetDir.mkdirs()
                val canonicalTarget = targetDir.canonicalFile
                canonicalStage.walkTopDown().forEach { src ->
                    if (src.isFile) {
                        val rel = src.relativeTo(canonicalStage).path
                        val dst = File(canonicalTarget, rel).canonicalFile
                        if (RootfsSafeIo.isPathWithinRoot(canonicalTarget, dst)) {
                            dst.parentFile?.mkdirs()
                            src.copyTo(dst, overwrite = true)
                        }
                    }
                }
                val remappedGpu = targetDeviceProfile.recommendedGpuPath
                val remappedRam = if (resolvedManifest.engineDomain.equals("QEMU", ignoreCase = true)) {
                    targetDeviceProfile.ramTier.defaultQemuRamMb
                } else {
                    targetDeviceProfile.ramTier.defaultWineRamMb
                }
                SnapboxImportReport(
                    manifest = resolvedManifest,
                    remappedGpuPath = remappedGpu,
                    remappedRamMb = remappedRam,
                    extractedFileCount = extracted,
                    summary = "Imported '${resolvedManifest.containerName}' (schema v${resolvedManifest.schemaVersion}) -> remapped GPU=${remappedGpu.label}, RAM=${remappedRam}MB"
                )
            } finally {
                runCatching { RootfsSafeIo.deleteDirectoryNoFollow(stagingDir) }
            }
        }
    }

    /**
     * Zero-permission SAF USB-C OTG helper listing `.iso`, `.snapbox`, and save files from a user-selected
     * Storage Access Framework tree URI without broad storage permissions.
     */
    suspend fun listSafOtgLibraryFiles(context: Context, treeUri: Uri): List<Pair<String, Long>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                val results = mutableListOf<Pair<String, Long>>()
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (cursor.moveToNext()) {
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "unnamed" else "unnamed"
                        val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                        results += name to size
                    }
                }
                results.sortedBy { it.first }
            }.getOrDefault(emptyList())
        }
}
