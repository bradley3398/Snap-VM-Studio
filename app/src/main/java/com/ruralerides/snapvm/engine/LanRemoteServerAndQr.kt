package com.ruralerides.snapvm.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

data class LanVncSessionInfo(
    val enabled: Boolean = false,
    val localIp: String = "127.0.0.1",
    val port: Int = 5900,
    val oneTimePassword: String = "",
    val qrPayload: String = ""
)

data class LanRemoteSessionState(
    val enabled: Boolean = false,
    val hostIp: String = "127.0.0.1",
    val port: Int = 5900,
    val oneTimePassword: String = "",
    val vncUri: String = "",
    val qrBitmap: Bitmap? = null
)

/**
 * Coordinates LAN VNC broadcasting (`0.0.0.0:<port>` with an 8-char RFB one-time password),
 * detects the device's Wi-Fi/hotspot IPv4 address, and renders a scannable QR code Bitmap via ZXing.
 */
object LanRemoteServerAndQr {

    private const val OTP_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val rng = SecureRandom()

    fun generateOneTimePassword(length: Int = 8): String {
        return buildString(length) {
            repeat(length) {
                append(OTP_ALPHABET[rng.nextInt(OTP_ALPHABET.length)])
            }
        }
    }

    fun findLocalLanIpv4(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            var fallbackSiteLocal: String? = null
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val name = nif.name.lowercase()
                        if (name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap")) {
                            return ip
                        }
                        if (addr.isSiteLocalAddress && fallbackSiteLocal == null) {
                            fallbackSiteLocal = ip
                        }
                    }
                }
            }
            fallbackSiteLocal ?: "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    fun buildSessionInfo(port: Int, otp: String = generateOneTimePassword()): LanVncSessionInfo {
        val ip = findLocalLanIpv4()
        val payload = "vnc://:$otp@$ip:$port"
        return LanVncSessionInfo(
            enabled = true,
            localIp = ip,
            port = port,
            oneTimePassword = otp,
            qrPayload = payload
        )
    }

    fun buildSession(
        @Suppress("UNUSED_PARAMETER") context: Context,
        port: Int,
        enabled: Boolean,
        existingPassword: String? = null
    ): LanRemoteSessionState {
        if (!enabled) return LanRemoteSessionState(enabled = false)
        val otp = existingPassword?.takeIf { it.isNotBlank() } ?: generateOneTimePassword()
        val ip = findLocalLanIpv4()
        val uri = "vnc://:$otp@$ip:$port"
        return LanRemoteSessionState(
            enabled = true,
            hostIp = ip,
            port = port,
            oneTimePassword = otp,
            vncUri = uri,
            qrBitmap = generateQrBitmap(uri, sizePx = 512)
        )
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? {
        if (content.isBlank()) return null
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to 1
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Exception) {
            null
        }
    }
}
