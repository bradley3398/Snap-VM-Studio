package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight local UDP Ad-Block DNS forwarder bound to `127.0.0.1` for SLIRP guest DNS filtering.
 * Blocks known ad/tracker domains with NXDOMAIN/0.0.0.0 and forwards all other queries to live upstream DNS.
 */
class LocalAdBlockDnsServer(
    @Volatile private var upstreamDnsIp: String = "1.1.1.1"
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: DatagramSocket? = null
    private var tcpServerSocket: java.net.ServerSocket? = null
    private var workerThread: Thread? = null
    private var tcpWorkerThread: Thread? = null
    private val blockedCount = AtomicInteger(0)
    private val forwardedCount = AtomicInteger(0)

    private val _blockedCountFlow = MutableStateFlow(0)
    val blockedCountFlow: StateFlow<Int> = _blockedCountFlow.asStateFlow()

    private val _isRunningFlow = MutableStateFlow(false)
    val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

    @Volatile
    var listenPort: Int = 0
        private set

    @Volatile
    var tcpListenPort: Int = 0
        private set

    fun isRunning(): Boolean = running.get()
    fun getBlockedQueryCount(): Int = blockedCount.get()
    fun getForwardedQueryCount(): Int = forwardedCount.get()

    fun start(upstreamDns: String? = null): Int {
        if (!upstreamDns.isNullOrBlank()) {
            upstreamDnsIp = upstreamDns.trim()
        }
        if (running.get() && listenPort > 0) return listenPort
        stop()
        val loopback = InetAddress.getByName("127.0.0.1")
        val sock = DatagramSocket(0, loopback)
        sock.soTimeout = 1200
        val tcpSock = runCatching {
            java.net.ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(loopback, 0))
            }
        }.getOrNull()
        serverSocket = sock
        tcpServerSocket = tcpSock
        listenPort = sock.localPort
        tcpListenPort = tcpSock?.localPort ?: 0
        running.set(true)
        _isRunningFlow.value = true
        workerThread = Thread {
            val buf = ByteArray(1024)
            val upstream = InetAddress.getByName(upstreamDnsIp)
            while (running.get()) {
                try {
                    val req = DatagramPacket(buf, buf.size)
                    sock.receive(req)
                    val queryBytes = req.data.copyOf(req.length)
                    val domain = parseDnsQuestionDomain(queryBytes)
                    if (domain != null && isBlockedAdDomain(domain)) {
                        val nextCount = blockedCount.incrementAndGet()
                        _blockedCountFlow.value = nextCount
                        val nxResp = buildNxDomainReply(queryBytes)
                        sock.send(DatagramPacket(nxResp, nxResp.size, req.address, req.port))
                    } else {
                        forwardedCount.incrementAndGet()
                        forwardToUpstream(sock, req, queryBytes, upstream)
                    }
                } catch (_: Exception) {
                }
            }
        }.apply {
            name = "SnapVM-AdBlockDNS"
            isDaemon = true
            start()
        }
        if (tcpSock != null) {
            tcpWorkerThread = Thread {
                val upstream = InetAddress.getByName(upstreamDnsIp)
                while (running.get() && !tcpSock.isClosed) {
                    val client = try {
                        tcpSock.accept()
                    } catch (_: Exception) {
                        break
                    }
                    try {
                        client.use { c ->
                            c.soTimeout = 2500
                            val input = java.io.DataInputStream(c.getInputStream())
                            val output = java.io.DataOutputStream(c.getOutputStream())
                            val msgLen = input.readUnsignedShort()
                            if (msgLen in 12..4096) {
                                val queryBytes = ByteArray(msgLen)
                                input.readFully(queryBytes)
                                val domain = parseDnsQuestionDomain(queryBytes)
                                val reply = if (domain != null && isBlockedAdDomain(domain)) {
                                    val nextCount = blockedCount.incrementAndGet()
                                    _blockedCountFlow.value = nextCount
                                    buildNxDomainReply(queryBytes)
                                } else {
                                    forwardedCount.incrementAndGet()
                                    queryUpstreamUdp(queryBytes, upstream)
                                }
                                if (reply != null && reply.isNotEmpty()) {
                                    output.writeShort(reply.size)
                                    output.write(reply)
                                    output.flush()
                                }
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }.apply {
                name = "SnapVM-AdBlockDNS-TCP"
                isDaemon = true
                start()
            }
        }
        return listenPort
    }

    private fun queryUpstreamUdp(queryBytes: ByteArray, upstream: InetAddress): ByteArray? {
        return try {
            DatagramSocket().use { upSock ->
                upSock.soTimeout = 2500
                upSock.send(DatagramPacket(queryBytes, queryBytes.size, upstream, 53))
                val respBuf = ByteArray(1500)
                val upResp = DatagramPacket(respBuf, respBuf.size)
                upSock.receive(upResp)
                upResp.data.copyOf(upResp.length)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun stop() {
        running.set(false)
        _isRunningFlow.value = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        try {
            tcpServerSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        tcpServerSocket = null
        workerThread = null
        tcpWorkerThread = null
        listenPort = 0
        tcpListenPort = 0
    }

    private fun forwardToUpstream(
        clientSock: DatagramSocket,
        req: DatagramPacket,
        queryBytes: ByteArray,
        upstream: InetAddress
    ) {
        try {
            DatagramSocket().use { upSock ->
                upSock.soTimeout = 2500
                upSock.send(DatagramPacket(queryBytes, queryBytes.size, upstream, 53))
                val respBuf = ByteArray(1500)
                val upResp = DatagramPacket(respBuf, respBuf.size)
                upSock.receive(upResp)
                clientSock.send(DatagramPacket(upResp.data, upResp.length, req.address, req.port))
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private val BLOCKED_SUFFIXES = setOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "adservice.google.com",
            "ads.facebook.com",
            "analytics.tiktok.com",
            "telemetry.microsoft.com",
            "vortex.data.microsoft.com",
            "watson.telemetry.microsoft.com",
            "pagead2.googlesyndication.com",
            "ads.pubmatic.com",
            "adnxs.com",
            "taboola.com",
            "outbrain.com",
            "scorecardresearch.com"
        )

        fun isBlockedAdDomain(domain: String): Boolean {
            val clean = domain.trim().trimEnd('.').lowercase()
            if (clean.isEmpty()) return false
            return BLOCKED_SUFFIXES.any { suffix ->
                clean == suffix || clean.endsWith(".$suffix")
            }
        }

        fun parseDnsQuestionDomain(packet: ByteArray): String? {
            if (packet.size < 13) return null
            var pos = 12
            val labels = mutableListOf<String>()
            while (pos < packet.size) {
                val len = packet[pos].toInt() and 0xFF
                if (len == 0) break
                if (len > 63 || pos + 1 + len > packet.size) return null
                labels.add(String(packet, pos + 1, len, StandardCharsets.US_ASCII))
                pos += 1 + len
            }
            return if (labels.isEmpty()) null else labels.joinToString(".")
        }

        fun buildNxDomainReply(query: ByteArray): ByteArray {
            val reply = query.copyOf()
            if (reply.size >= 4) {
                reply[2] = (0x81).toByte() // QR=1, RD=1
                reply[3] = (0x83).toByte() // RA=1, RCODE=3 (NXDOMAIN)
            }
            return reply
        }
    }
}

/**
 * QEMU Guest Agent (`qemu-ga`) client communicating over the per-VM `qga_vm_<id>.sock` Unix socket.
 */
object QemuGuestAgentClient {

    data class GuestAgentResult(
        val success: Boolean,
        val summary: String,
        val rawJson: String = ""
    )

    suspend fun pingAndQueryGuestInfo(socketPath: String): GuestAgentResult = withContext(Dispatchers.IO) {
        val sockFile = File(socketPath)
        if (!sockFile.exists()) {
            return@withContext GuestAgentResult(
                success = false,
                summary = "Guest Agent socket not active (install qemu-guest-agent inside guest OS)"
            )
        }
        val socket = LocalSocket()
        try {
            socket.connect(LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM))
            socket.soTimeout = 2500
            val reader = BufferedReader(InputStreamReader(socket.inputStream, StandardCharsets.UTF_8))
            val writer = OutputStreamWriter(socket.outputStream, StandardCharsets.UTF_8)

            writer.write("""{"execute":"guest-ping"}""" + "\n")
            writer.flush()
            val pingLine = reader.readLine() ?: ""
            if (!pingLine.contains("return")) {
                return@withContext GuestAgentResult(false, "Guest Agent did not reply to ping", pingLine)
            }

            writer.write("""{"execute":"guest-get-osinfo"}""" + "\n")
            writer.flush()
            val osLine = reader.readLine() ?: ""
            val prettyName = try {
                JSONObject(osLine).optJSONObject("return")?.optString("pretty-name").orEmpty()
            } catch (_: Exception) {
                ""
            }
            val label = prettyName.ifBlank { "qemu-ga online & responding" }
            GuestAgentResult(true, "Guest Agent Online: $label", osLine)
        } catch (e: Exception) {
            GuestAgentResult(false, "Guest Agent offline: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    suspend fun syncGuestTime(socketPath: String): GuestAgentResult = withContext(Dispatchers.IO) {
        val sockFile = File(socketPath)
        if (!sockFile.exists()) return@withContext GuestAgentResult(false, "Guest Agent socket not active")
        val socket = LocalSocket()
        try {
            socket.connect(LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM))
            socket.soTimeout = 2500
            val reader = BufferedReader(InputStreamReader(socket.inputStream, StandardCharsets.UTF_8))
            val writer = OutputStreamWriter(socket.outputStream, StandardCharsets.UTF_8)
            val nanos = System.currentTimeMillis() * 1_000_000L
            writer.write("""{"execute":"guest-set-time","arguments":{"time":$nanos}}""" + "\n")
            writer.flush()
            val line = reader.readLine() ?: ""
            GuestAgentResult(line.contains("return"), "Synced guest OS clock via qemu-ga", line)
        } catch (e: Exception) {
            GuestAgentResult(false, "Guest clock sync failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * Packages a user-selected Android SAF DocumentTree folder into a mountable ISO-9660/Joliet `.iso`
 * inside `filesDir/disks/` so any guest OS can read host files cleanly via CD-ROM.
 */
object FolderToIsoMaker {

    data class FolderIsoResult(
        val success: Boolean,
        val isoFile: File? = null,
        val fileCount: Int = 0,
        val message: String
    )

    fun buildIsoFromSafTree(
        context: Context,
        treeUri: Uri,
        volumeLabel: String = "SNAPVM_FOLDER"
    ): FolderIsoResult {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val stagedFiles = mutableListOf<File>()
            val stagingDir = File(context.cacheDir, "folder_iso_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    while (cursor.moveToNext() && stagedFiles.size < 64) {
                        val childId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        val staged = File(stagingDir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                        context.contentResolver.openInputStream(childUri)?.use { ins ->
                            staged.outputStream().use { outs -> ins.copyTo(outs, 64 * 1024) }
                        }
                        if (staged.exists() && staged.length() > 0L) {
                            stagedFiles.add(staged)
                        }
                    }
                }
                if (stagedFiles.isEmpty()) {
                    return FolderIsoResult(false, message = "Selected folder has no top-level files to pack into ISO")
                }
                val outDir = File(context.filesDir, "disks").apply { mkdirs() }
                val safeLabel = volumeLabel.uppercase().replace(Regex("[^A-Z0-9_]"), "_").take(16).ifBlank { "SNAPVM_ISO" }
                val outFile = File(outDir, "${safeLabel.lowercase()}_${System.currentTimeMillis() / 1000}.iso")
                val res = IsoImagePackager.packageFilesToIso(
                    sourceFiles = stagedFiles,
                    outputIsoFile = outFile,
                    volumeLabel = safeLabel,
                    extractZipArchives = false
                )
                FolderIsoResult(
                    success = true,
                    isoFile = res.isoFile,
                    fileCount = res.includedFileCount,
                    message = "Built ${res.isoFile.name} (${res.includedFileCount} files, ${DiskImageParser.formatSize(res.isoSizeBytes)})"
                )
            } finally {
                stagingDir.deleteRecursively()
            }
        } catch (e: Exception) {
            FolderIsoResult(false, message = "Folder-to-ISO failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/**
 * Searchable in-app QEMU 11.1, QMP, VirtIO, Turnip, and SnapVM Studio Cheat Sheet.
 */
data class CheatSheetEntry(
    val category: String,
    val title: String,
    val commandOrTip: String,
    val explanation: String
)

object StudioCheatSheetCatalog {
    val entries: List<CheatSheetEntry> = listOf(
        CheatSheetEntry(
            category = "Boot & UEFI",
            title = "Windows 11 ARM64 Unattended Setup",
            commandOrTip = "Edit/Create VM -> Unattended ISO Wizard",
            explanation = "Auto-generates autounattend.xml bypassing Microsoft Account OOBE, TPM/RAM/SecureBoot checks, and auto-loading VirtIO drivers."
        ),
        CheatSheetEntry(
            category = "Boot & UEFI",
            title = "Enter UEFI / BIOS Boot Menu",
            commandOrTip = "-boot menu=on,splash-time=5000 (Tap Esc / F2)",
            explanation = "Use the Quick-Combo bar's Esc or F2 key immediately during POST, or Reset UEFI NVRAM in Edit VM -> BIOS & TPM."
        ),
        CheatSheetEntry(
            category = "3D Graphics",
            title = "Mesa Turnip + Zink + Venus Vulkan",
            commandOrTip = "Settings -> GPU Drivers -> Auto-Install Turnip",
            explanation = "Adreno 6xx/7xx/8xx phones auto-download Mesa Turnip from GitHub Releases and inject VK_ICD_FILENAMES + MESA_LOADER_DRIVER_OVERRIDE=zink."
        ),
        CheatSheetEntry(
            category = "3D Graphics",
            title = "AGSL Shaders & Adaptive Refresh Rate",
            commandOrTip = "Display Toolbar -> Filter Pill & Settings -> ARR Sync",
            explanation = "Apply Crisp Sharpness, CRT Scanlines, or Green/Amber Phosphor shaders (API 33+) and sync 30/60/120 Hz panel refresh to live FPS."
        ),
        CheatSheetEntry(
            category = "Disks & Storage",
            title = "Zero-Space Linked Clones & Auto-Trim",
            commandOrTip = "qemu-img create -f qcow2 -b base.qcow2 -F qcow2 clone.qcow2",
            explanation = "Branch off any base OS disk in 1 second without duplicating gigabytes. Enable discard=unmap so guest deletes reclaim host space."
        ),
        CheatSheetEntry(
            category = "Disks & Storage",
            title = "AES-256 LUKS Encrypted QCOW2",
            commandOrTip = "Disk Manager -> Encrypt Disk (AES-256)",
            explanation = "Protects sensitive VM disks with QEMU LUKS encryption and prompts for passphrase or Android BiometricPrompt unlock at boot."
        ),
        CheatSheetEntry(
            category = "Networking",
            title = "Guest-to-Host Shared Folder & WebDAV",
            commandOrTip = "http://10.0.2.2:<port>  or  \\\\10.0.2.2@<port>\\DavWWWRoot",
            explanation = "Access host files from Windows/Linux guests without SMB firewall issues, or use 1-Tap Send File to VM."
        ),
        CheatSheetEntry(
            category = "Networking",
            title = "Air-Gapped, VM-to-VM LAN & PCAP Capture",
            commandOrTip = "Edit VM -> Network -> Profile / Packet Capture (.pcap)",
            explanation = "Isolate untrusted guests (restrict=on), connect 2 running VMs over virtual LAN, or capture traffic with QEMU filter-dump."
        ),
        CheatSheetEntry(
            category = "QMP & Console",
            title = "QMP Live Commands",
            commandOrTip = "info block | info status | savevm snap1 | loadvm snap1",
            explanation = "Run live HMP/QMP inspection, hot-swap ISOs, hot-plug virtual USB drives, toggle guest NIC cable, or trigger Windows vmcoreinfo dump."
        ),
        CheatSheetEntry(
            category = "Input & Multi-Display",
            title = "External Monitor + Trackpad Mode",
            commandOrTip = "Display Toolbar -> Cast External Display + Volume Keys = L/R Click",
            explanation = "Projects the VM (or VirtIO Monitor 2) to USB-C/HDMI while turning your phone into a precision touchpad with hardware mouse capture."
        )
    )

    fun search(query: String): List<CheatSheetEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries
        return entries.filter {
            it.category.lowercase().contains(q) ||
                it.title.lowercase().contains(q) ||
                it.commandOrTip.lowercase().contains(q) ||
                it.explanation.lowercase().contains(q)
        }
    }
}
