package com.ruralerides.snapvm.engine

import android.os.Build
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

/**
 * Pure-Kotlin cryptographic primitives for Android 11+ Wireless Debugging (`_adb-tls-pairing._tcp`
 * and `_adb-tls-connect._tcp`):
 * - Self-signed X.509 v3 DER client certificate generation (for ADB TLS mutual authentication)
 * - BoringSSL-compatible SPAKE2 over Ed25519 (matching AOSP `packages/modules/adb/pairing_auth`)
 * - RFC 5869 HKDF-SHA256 + AES-128-GCM sequence-nonce AEAD cipher
 * - TLS 1.3 Exported Keying Material (`adb-label\0`, 64 bytes)
 */
object AdbWirelessCrypto {

    const val EXPORTED_KEY_LABEL = "adb-label\u0000"
    const val EXPORTED_KEY_SIZE = 64
    private val HKDF_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)

    /**
     * Exports RFC 5705 keying material from an active Android TLS 1.3 [SSLSocket].
     * Uses public [android.net.ssl.SSLSockets.exportKeyingMaterial] on Android 13+ (API 33+)
     * and falls back to platform Conscrypt reflection on Android 11–12 (API 30–32).
     */
    fun exportKeyingMaterial(sslSocket: SSLSocket, label: String = EXPORTED_KEY_LABEL, length: Int = EXPORTED_KEY_SIZE): ByteArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val exported = runCatching {
                android.net.ssl.SSLSockets.exportKeyingMaterial(sslSocket, label, null, length)
            }.getOrNull()
            if (exported != null && exported.size == length) {
                return exported
            }
        }

        // Reflection fallback for Android 11-12 platform Conscrypt
        val conscryptClasses = listOf(
            "com.android.org.conscrypt.Conscrypt",
            "org.conscrypt.Conscrypt"
        )
        for (className in conscryptClasses) {
            val res = runCatching {
                val clazz = Class.forName(className)
                val method = clazz.getMethod(
                    "exportKeyingMaterial",
                    SSLSocket::class.java,
                    String::class.java,
                    ByteArray::class.java,
                    Int::class.javaPrimitiveType
                )
                method.invoke(null, sslSocket, label, null, length) as? ByteArray
            }.getOrNull()
            if (res != null && res.size == length) {
                return res
            }
        }
        throw IllegalStateException("TLS keying material export is unavailable on Android API ${Build.VERSION.SDK_INT}")
    }

    /**
     * Generates a valid self-signed X.509 v3 certificate in pure ASN.1 DER format using the given
     * RSA [keyPair]. Android's `adbd` extracts the RSA public key from this certificate during
     * TLS 1.3 `_adb-tls-connect._tcp` authentication.
     */
    fun createSelfSignedX509Certificate(keyPair: KeyPair, commonName: String = "SnapVM Studio"): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60L * 60L * 1000L) // 1 day ago to avoid clock skew
        val notAfter = Date(now + 20L * 365L * 24L * 60L * 60L * 1000L) // +20 years

        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)
        val sha256WithRsaOid = derSequence(
            derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)), // sha256WithRSAEncryption
            derNull()
        )
        val subject = derSequence(
            derSet(
                derSequence(
                    derOid(intArrayOf(2, 5, 4, 3)), // commonName
                    derUtf8String(commonName)
                )
            )
        )
        val validity = derSequence(
            derTime(notBefore),
            derTime(notAfter)
        )
        val spki = keyPair.public.encoded // Already DER-encoded SubjectPublicKeyInfo

        val tbsCert = derSequence(
            derExplicitTag(0, derInteger(BigInteger.valueOf(2))), // v3
            derInteger(serial),
            sha256WithRsaOid,
            subject,
            validity,
            subject,
            spki
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCert)
        val sigBytes = signer.sign()

        val fullCertDer = derSequence(
            tbsCert,
            sha256WithRsaOid,
            derBitString(sigBytes)
        )

        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate
    }

    // --- Minimal ASN.1 DER Encoding Helpers ---

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        writeDerLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeDerLength(out: ByteArrayOutputStream, len: Int) {
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len shr 16) and 0xFF)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
    }

    private fun derSequence(vararg elements: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (el in elements) body.write(el)
        return derTag(0x30, body.toByteArray())
    }

    private fun derSet(vararg elements: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (el in elements) body.write(el)
        return derTag(0x31, body.toByteArray())
    }

    private fun derExplicitTag(tagNum: Int, content: ByteArray): ByteArray =
        derTag(0xA0 or tagNum, content)

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derBitString(bytes: ByteArray): ByteArray {
        val content = ByteArray(bytes.size + 1)
        content[0] = 0x00
        System.arraycopy(bytes, 0, content, 1, bytes.size)
        return derTag(0x03, content)
    }

    private fun derUtf8String(value: String): ByteArray =
        derTag(0x0C, value.toByteArray(Charsets.UTF_8))

    private fun derTime(date: Date): ByteArray {
        val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply {
            time = date
        }
        val year = cal.get(java.util.Calendar.YEAR)
        return if (year in 1950..2049) {
            val sdf = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            derTag(0x17, sdf.format(date).toByteArray(Charsets.US_ASCII)) // UTCTime (RFC 5280 §4.1.2.5)
        } else {
            val sdf = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            derTag(0x18, sdf.format(date).toByteArray(Charsets.US_ASCII)) // GeneralizedTime
        }
    }

    private fun derOid(components: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(components[0] * 40 + components[1])
        for (i in 2 until components.size) {
            var v = components[i]
            val enc = mutableListOf<Int>()
            enc.add(v and 0x7F)
            v = v ushr 7
            while (v > 0) {
                enc.add((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            for (j in enc.indices.reversed()) {
                out.write(enc[j])
            }
        }
        return derTag(0x06, out.toByteArray())
    }

    // --- RFC 5869 HKDF-SHA256 & AES-128-GCM Pairing Cipher ---

    fun deriveAes128GcmKey(sharedSecret: ByteArray): ByteArray {
        val hmacSha256 = "HmacSHA256"
        // HKDF-Extract(salt = 32 zero bytes when null/empty per RFC 5869 §2.2, IKM = sharedSecret)
        val extractMac = Mac.getInstance(hmacSha256)
        extractMac.init(SecretKeySpec(ByteArray(32), hmacSha256))
        val prk = extractMac.doFinal(sharedSecret)

        // HKDF-Expand(PRK, info = "adb pairing_auth aes-128-gcm key", L = 16)
        val expandMac = Mac.getInstance(hmacSha256)
        expandMac.init(SecretKeySpec(prk, hmacSha256))
        expandMac.update(HKDF_INFO)
        expandMac.update(0x01.toByte())
        return expandMac.doFinal().copyOf(16)
    }

    class AdbPairingCipher(sharedSecret: ByteArray) {
        private val secretKey = SecretKeySpec(deriveAes128GcmKey(sharedSecret), "AES")
        private var encSequence: Long = 0L
        private var decSequence: Long = 0L

        fun encrypt(plaintext: ByteArray): ByteArray {
            val nonce = buildSequenceNonce(encSequence++)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, nonce))
            return cipher.doFinal(plaintext)
        }

        fun decrypt(ciphertext: ByteArray): ByteArray {
            val nonce = buildSequenceNonce(decSequence++)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, nonce))
            return cipher.doFinal(ciphertext)
        }

        private fun buildSequenceNonce(seq: Long): ByteArray {
            val buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            buf.putLong(seq)
            return buf.array()
        }
    }
}

/**
 * Pure-Kotlin BoringSSL-compatible SPAKE2 over Ed25519 (`spake25519.cc`).
 * Used by Android 11–16 `adbd` Wireless Debugging Pairing (`adb pair`).
 */
class AdbSpake2Session(
    private val role: Role,
    private val myName: ByteArray,
    private val theirName: ByteArray
) {
    enum class Role { ALICE_CLIENT, BOB_SERVER }

    private var myPrivateScalar: BigInteger? = null
    private var passwordScalar: BigInteger? = null
    private var passwordHash: ByteArray? = null
    private var myMsg: ByteArray? = null

    fun generateMessage(password: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        val pwHash = MessageDigest.getInstance("SHA-512").digest(password)
        val w = fromLittleEndian(pwHash).mod(L)
        passwordScalar = w
        passwordHash = pwHash

        val privBytes = ByteArray(32).also { random.nextBytes(it) }
        // BoringSSL clamping ensures scalar is a multiple of cofactor 8
        privBytes[0] = (privBytes[0].toInt() and 248).toByte()
        privBytes[31] = ((privBytes[31].toInt() and 63) or 64).toByte()
        val x = fromLittleEndian(privBytes)
        myPrivateScalar = x

        val blindPoint = if (role == Role.ALICE_CLIENT) POINT_M else POINT_N
        val xB = scalarMult(BASE_B, x)
        val wBlind = scalarMult(blindPoint, w)
        val pubPoint = pointAdd(xB, wBlind)
        val encoded = encodePoint(pubPoint)
        myMsg = encoded
        return encoded
    }

    fun processMessage(theirMsg: ByteArray): ByteArray {
        require(theirMsg.size == 32) { "Invalid SPAKE2 message size: ${theirMsg.size}" }
        val x = checkNotNull(myPrivateScalar) { "generateMessage() must be called first" }
        val w = checkNotNull(passwordScalar)
        val pwHash = checkNotNull(passwordHash)
        val mine = checkNotNull(myMsg)

        val peerPoint = decodePoint(theirMsg)
            ?: throw IllegalArgumentException("Peer SPAKE2 message is not a valid Ed25519 point")

        val peerBlindPoint = if (role == Role.ALICE_CLIENT) POINT_N else POINT_M
        val wPeerBlind = scalarMult(peerBlindPoint, w)
        val unblinded = pointAdd(peerPoint, pointNegate(wPeerBlind))
        val sharedPoint = scalarMult(unblinded, x)
        val sharedBytes = encodePoint(sharedPoint)

        val sha512 = MessageDigest.getInstance("SHA-512")
        fun updateWithLengthPrefix(data: ByteArray) {
            val lenBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            lenBuf.putLong(data.size.toLong())
            sha512.update(lenBuf.array())
            sha512.update(data)
        }

        if (role == Role.ALICE_CLIENT) {
            updateWithLengthPrefix(myName)
            updateWithLengthPrefix(theirName)
            updateWithLengthPrefix(mine)
            updateWithLengthPrefix(theirMsg)
        } else {
            updateWithLengthPrefix(theirName)
            updateWithLengthPrefix(myName)
            updateWithLengthPrefix(theirMsg)
            updateWithLengthPrefix(mine)
        }
        updateWithLengthPrefix(sharedBytes)
        updateWithLengthPrefix(pwHash)

        return sha512.digest()
    }

    companion object {
        // AOSP packages/modules/adb/pairing_auth/pairing_auth.cpp passes sizeof(kClientName) and
        // sizeof(kServerName), which include the trailing C string NUL terminator (16 bytes each).
        val CLIENT_NAME = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
        val SERVER_NAME = "adb pair server\u0000".toByteArray(Charsets.UTF_8)

        // Ed25519 field prime p = 2^255 - 19
        internal val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))

        // Prime subgroup order L = 2^252 + 27742317777372353535851937790883648493
        internal val L: BigInteger = BigInteger.ONE.shiftLeft(252)
            .add(BigInteger("27742317777372353535851937790883648493"))

        // Curve constant d = -121665 / 121666 mod p
        internal val D: BigInteger = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(P))
            .mod(P)

        private val SQRT_M1: BigInteger = BigInteger.valueOf(2)
            .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

        private val TWO_D: BigInteger = D.shiftLeft(1).mod(P)

        internal data class ExtPoint(
            val x: BigInteger,
            val y: BigInteger,
            val z: BigInteger,
            val t: BigInteger
        )

        internal val IDENTITY = ExtPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

        // Standard Ed25519 basepoint B
        internal val BASE_B: ExtPoint = run {
            val by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
            val bx = checkNotNull(recoverX(by, false)) { "Invalid Ed25519 basepoint X coordinate" }
            ExtPoint(bx, by, BigInteger.ONE, bx.multiply(by).mod(P))
        }

        // Exact BoringSSL spake25519.cc point M (5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e)
        internal val POINT_M: ExtPoint = fromAffine(
            BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232"),
            BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114")
        )

        // Exact BoringSSL spake25519.cc point N (10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778)
        internal val POINT_N: ExtPoint = fromAffine(
            BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424"),
            BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000")
        )

        private fun fromAffine(x: BigInteger, y: BigInteger): ExtPoint {
            val xm = x.mod(P)
            val ym = y.mod(P)
            return ExtPoint(xm, ym, BigInteger.ONE, xm.multiply(ym).mod(P))
        }

        internal fun isOnCurve(pt: ExtPoint): Boolean {
            val zInv = pt.z.modInverse(P)
            val x = pt.x.multiply(zInv).mod(P)
            val y = pt.y.multiply(zInv).mod(P)
            val x2 = x.multiply(x).mod(P)
            val y2 = y.multiply(y).mod(P)
            val lhs = y2.subtract(x2).mod(P)
            val rhs = BigInteger.ONE.add(D.multiply(x2).mod(P).multiply(y2).mod(P)).mod(P)
            return lhs == rhs
        }

        internal fun pointNegate(pt: ExtPoint): ExtPoint =
            ExtPoint(P.subtract(pt.x).mod(P), pt.y, pt.z, P.subtract(pt.t).mod(P))

        internal fun pointAdd(p1: ExtPoint, p2: ExtPoint): ExtPoint {
            val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
            val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
            val c = TWO_D.multiply(p1.t).mod(P).multiply(p2.t).mod(P)
            val d = p1.z.multiply(p2.z).shiftLeft(1).mod(P)
            val e = b.subtract(a).mod(P)
            val f = d.subtract(c).mod(P)
            val g = d.add(c).mod(P)
            val h = b.add(a).mod(P)
            return ExtPoint(
                x = e.multiply(f).mod(P),
                y = g.multiply(h).mod(P),
                z = f.multiply(g).mod(P),
                t = e.multiply(h).mod(P)
            )
        }

        internal fun scalarMult(pt: ExtPoint, scalar: BigInteger): ExtPoint {
            var acc = IDENTITY
            var addend = pt
            var k = scalar
            while (k > BigInteger.ZERO) {
                if (k.testBit(0)) {
                    acc = pointAdd(acc, addend)
                }
                addend = pointAdd(addend, addend)
                k = k.shiftRight(1)
            }
            return acc
        }

        internal fun encodePoint(pt: ExtPoint): ByteArray {
            val zInv = pt.z.modInverse(P)
            val x = pt.x.multiply(zInv).mod(P)
            val y = pt.y.multiply(zInv).mod(P)
            val out = toLittleEndian32(y)
            if (x.testBit(0)) {
                out[31] = (out[31].toInt() or 0x80).toByte()
            }
            return out
        }

        internal fun decodePoint(encoded: ByteArray): ExtPoint? {
            if (encoded.size != 32) return null
            val copy = encoded.copyOf()
            val xSign = (copy[31].toInt() and 0x80) != 0
            copy[31] = (copy[31].toInt() and 0x7F).toByte()
            val y = fromLittleEndian(copy)
            if (y >= P) return null
            val x = recoverX(y, xSign) ?: return null
            return ExtPoint(x, y, BigInteger.ONE, x.multiply(y).mod(P))
        }

        private fun recoverX(y: BigInteger, sign: Boolean): BigInteger? {
            val y2 = y.multiply(y).mod(P)
            val u = y2.subtract(BigInteger.ONE).mod(P)
            val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
            val x2 = u.multiply(v.modInverse(P)).mod(P)
            if (x2 == BigInteger.ZERO) {
                return if (sign) null else BigInteger.ZERO
            }
            var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
            if (x.multiply(x).mod(P) != x2) {
                x = x.multiply(SQRT_M1).mod(P)
                if (x.multiply(x).mod(P) != x2) return null
            }
            if (x.testBit(0) != sign) {
                x = P.subtract(x).mod(P)
            }
            return x
        }

        internal fun fromLittleEndian(bytes: ByteArray): BigInteger {
            val reversed = ByteArray(bytes.size)
            for (i in bytes.indices) {
                reversed[i] = bytes[bytes.size - 1 - i]
            }
            return BigInteger(1, reversed)
        }

        internal fun toLittleEndian32(value: BigInteger): ByteArray {
            val raw = value.mod(P).toByteArray()
            val out = ByteArray(32)
            for (i in raw.indices) {
                val srcIdx = raw.size - 1 - i
                if (i < 32) {
                    out[i] = raw[srcIdx]
                }
            }
            return out
        }
    }
}
