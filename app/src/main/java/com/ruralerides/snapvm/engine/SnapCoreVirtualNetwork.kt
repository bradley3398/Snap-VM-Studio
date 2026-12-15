package com.ruralerides.snapvm.engine

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real Ethernet II Frame exchanged across the SnapCore Virtual LAN Bus (NE2000 / VirtIO-Net style).
 */
data class VirtualEthernetFrame(
    val timestampMs: Long = System.currentTimeMillis(),
    val direction: String, // "TX", "RX", "LOOPBACK"
    val srcMac: String,
    val dstMac: String,
    val etherType: Int,
    val payload: ByteArray
) {
    val etherTypeHex: String get() = String.format(Locale.US, "0x%04X", etherType and 0xFFFF)
    val etherTypeLabel: String get() = when (etherType and 0xFFFF) {
        0x0800 -> "IPv4"
        0x0806 -> "ARP"
        0x86DD -> "IPv6"
        0x88B5 -> "SnapLAN"
        else -> etherTypeHex
    }
    val payloadHexPreview: String
        get() = payload.take(24).joinToString(" ") { String.format(Locale.US, "%02X", it.toInt() and 0xFF) }
    val payloadAsciiPreview: String
        get() = payload.take(36).map { b ->
            val c = b.toInt() and 0xFF
            if (c in 32..126) c.toChar() else '.'
        }.joinToString("")

    fun toWireBytes(): ByteArray {
        val dst = parseMac(dstMac)
        val src = parseMac(srcMac)
        val out = ByteArray(14 + payload.size)
        System.arraycopy(dst, 0, out, 0, 6)
        System.arraycopy(src, 0, out, 6, 6)
        out[12] = ((etherType ushr 8) and 0xFF).toByte()
        out[13] = (etherType and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 14, payload.size)
        return out
    }

    companion object {
        fun parseMac(mac: String): ByteArray {
            val parts = mac.split(":")
            return ByteArray(6) { idx -> (parts.getOrNull(idx)?.toIntOrNull(16) ?: 0).toByte() }
        }

        fun formatMac(bytes: ByteArray, offset: Int): String =
            (0 until 6).joinToString(":") { String.format(Locale.US, "%02X", bytes[offset + it].toInt() and 0xFF) }

        fun fromWireBytes(wire: ByteArray, direction: String = "RX"): VirtualEthernetFrame? {
            if (wire.size < 14) return null
            val dst = formatMac(wire, 0)
            val src = formatMac(wire, 6)
            val et = ((wire[12].toInt() and 0xFF) shl 8) or (wire[13].toInt() and 0xFF)
            val payload = wire.copyOfRange(14, wire.size)
            return VirtualEthernetFrame(
                direction = direction,
                srcMac = src,
                dstMac = dst,
                etherType = et,
                payload = payload
            )
        }
    }
}

/**
 * In-process BroadcastChannel-equivalent Virtual Ethernet Switch connecting multiple SnapCore VMs/NICs
 * on a zero-server virtual LAN segment.
 */
object SnapCoreVirtualLanBus {
    private val subscribers = CopyOnWriteArrayList<SnapCoreVirtualNic>()

    fun attach(nic: SnapCoreVirtualNic) {
        if (nic !in subscribers) subscribers.add(nic)
    }

    fun detach(nic: SnapCoreVirtualNic) {
        subscribers.remove(nic)
    }

    fun broadcast(sender: SnapCoreVirtualNic, rawFrame: ByteArray) {
        val frame = VirtualEthernetFrame.fromWireBytes(rawFrame, direction = "RX") ?: return
        val isBroadcastDst = frame.dstMac.equals("FF:FF:FF:FF:FF:FF", ignoreCase = true)
        for (peer in subscribers) {
            if (peer === sender && !sender.loopbackEnabled) continue
            if (isBroadcastDst || peer.macAddress.equals(frame.dstMac, ignoreCase = true) || peer === sender) {
                peer.deliverIncomingFrame(
                    frame.copy(direction = if (peer === sender) "LOOPBACK" else "RX")
                )
            }
        }
    }
}

data class VirtualHttpFetchResponse(
    val url: String,
    val statusCode: Int,
    val bodyPreview: String,
    val byteLength: Int,
    val error: String? = null
)

/**
 * Real NE2000 / VirtIO-Net Virtual NIC attached to [SnapCoreVirtualLanBus] with live Packet Inspector
 * and optional outbound HTTP Fetch Bridge.
 */
class SnapCoreVirtualNic(
    val macAddress: String = "52:54:00:BC:20:26",
    var loopbackEnabled: Boolean = true
) {
    private val _packetLog = MutableStateFlow<List<VirtualEthernetFrame>>(emptyList())
    val packetLog: StateFlow<List<VirtualEthernetFrame>> = _packetLog.asStateFlow()

    private val _rxCount = MutableStateFlow(0L)
    val rxCount: StateFlow<Long> = _rxCount.asStateFlow()

    private val _txCount = MutableStateFlow(0L)
    val txCount: StateFlow<Long> = _txCount.asStateFlow()

    private val _lastFetchResponse = MutableStateFlow<VirtualHttpFetchResponse?>(null)
    val lastFetchResponse: StateFlow<VirtualHttpFetchResponse?> = _lastFetchResponse.asStateFlow()

    var onActivity: (() -> Unit)? = null

    init {
        SnapCoreVirtualLanBus.attach(this)
    }

    fun sendFrame(dstMac: String, etherType: Int, payload: ByteArray): VirtualEthernetFrame {
        val txFrame = VirtualEthernetFrame(
            direction = "TX",
            srcMac = macAddress,
            dstMac = dstMac,
            etherType = etherType,
            payload = payload.copyOf()
        )
        appendPacket(txFrame)
        _txCount.value = _txCount.value + 1
        onActivity?.invoke()
        SnapCoreVirtualLanBus.broadcast(this, txFrame.toWireBytes())
        return txFrame
    }

    fun sendArpWhoHasProbe(targetIp: String = "10.0.2.2"): VirtualEthernetFrame {
        val msg = "ARP WHO-HAS $targetIp TELL 10.0.2.15 ($macAddress)".toByteArray(Charsets.US_ASCII)
        return sendFrame(dstMac = "FF:FF:FF:FF:FF:FF", etherType = 0x0806, payload = msg)
    }

    internal fun deliverIncomingFrame(frame: VirtualEthernetFrame) {
        appendPacket(frame)
        _rxCount.value = _rxCount.value + 1
        onActivity?.invoke()
    }

    fun clearPackets() {
        _packetLog.value = emptyList()
    }

    /**
     * Real outbound HTTP GET Fetch Bridge (requires `httpFetchBridgeEnabled` in SnapUEFI Hardware settings).
     */
    fun performHttpFetch(urlString: String, allowedByFirmware: Boolean): VirtualHttpFetchResponse {
        if (!allowedByFirmware) {
            val blocked = VirtualHttpFetchResponse(
                url = urlString,
                statusCode = 0,
                bodyPreview = "",
                byteLength = 0,
                error = "HTTP Fetch Bridge is disabled in SnapUEFI Hardware & Chipset."
            )
            _lastFetchResponse.value = blocked
            return blocked
        }
        return try {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "SnapVM-Studio-SnapUEFI/1.0")
            }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val rawBytes = stream?.use { input ->
                val maxRead = 8192
                val buf = ByteArray(maxRead)
                var off = 0
                while (off < maxRead) {
                    val n = input.read(buf, off, maxRead - off)
                    if (n <= 0) break
                    off += n
                }
                buf.copyOf(off)
            } ?: ByteArray(0)
            conn.disconnect()
            // Also mirror the fetch event into the Virtual LAN Packet Inspector as an IPv4 frame
            sendFrame(
                dstMac = "52:54:00:00:00:01",
                etherType = 0x0800,
                payload = "HTTP $code $urlString (${rawBytes.size} B)".toByteArray(Charsets.US_ASCII)
            )
            val resp = VirtualHttpFetchResponse(
                url = urlString,
                statusCode = code,
                bodyPreview = String(rawBytes, Charsets.UTF_8).take(1200),
                byteLength = rawBytes.size
            )
            _lastFetchResponse.value = resp
            resp
        } catch (e: Exception) {
            val err = VirtualHttpFetchResponse(
                url = urlString,
                statusCode = 0,
                bodyPreview = "",
                byteLength = 0,
                error = e.message ?: "Network error"
            )
            _lastFetchResponse.value = err
            err
        }
    }

    fun close() {
        SnapCoreVirtualLanBus.detach(this)
    }

    private fun appendPacket(frame: VirtualEthernetFrame) {
        _packetLog.value = (_packetLog.value + frame).takeLast(120)
    }
}
