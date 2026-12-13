package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.AdbSpake2Session
import com.ruralerides.snapvm.engine.AdbWirelessCrypto
import com.ruralerides.snapvm.engine.SnapVmAdbBridge
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.AEADBadTagException

class AdbWirelessCryptoTest {

    @Test
    fun aospProtocolConstantsIncludeTrailingNulBytes() {
        assertEquals(16, AdbSpake2Session.CLIENT_NAME.size)
        assertEquals(0.toByte(), AdbSpake2Session.CLIENT_NAME.last())
        assertEquals(16, AdbSpake2Session.SERVER_NAME.size)
        assertEquals(0.toByte(), AdbSpake2Session.SERVER_NAME.last())
        assertEquals(10, AdbWirelessCrypto.EXPORTED_KEY_LABEL.toByteArray(Charsets.US_ASCII).size)
        assertEquals(0.toByte(), AdbWirelessCrypto.EXPORTED_KEY_LABEL.toByteArray(Charsets.US_ASCII).last())
    }

    @Test
    fun boringSslSpake2GeneratorPointsAreOnCurveAndEncodeCorrectly() {
        assertTrue("BASE_B must lie on Ed25519", AdbSpake2Session.isOnCurve(AdbSpake2Session.BASE_B))
        assertTrue("POINT_M must lie on Ed25519", AdbSpake2Session.isOnCurve(AdbSpake2Session.POINT_M))
        assertTrue("POINT_N must lie on Ed25519", AdbSpake2Session.isOnCurve(AdbSpake2Session.POINT_N))

        val encodedM = AdbSpake2Session.encodePoint(AdbSpake2Session.POINT_M).joinToString("") { "%02x".format(it) }
        val encodedN = AdbSpake2Session.encodePoint(AdbSpake2Session.POINT_N).joinToString("") { "%02x".format(it) }
        assertEquals("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e", encodedM)
        assertEquals("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778", encodedN)
    }

    @Test
    fun spake2ClientAndServerDeriveIdenticalKeysForMatchingPairingCode() {
        val password = ("364666" + "0123456789abcdef".repeat(4)).toByteArray(Charsets.UTF_8)

        val client = AdbSpake2Session(
            role = AdbSpake2Session.Role.ALICE_CLIENT,
            myName = AdbSpake2Session.CLIENT_NAME,
            theirName = AdbSpake2Session.SERVER_NAME
        )
        val server = AdbSpake2Session(
            role = AdbSpake2Session.Role.BOB_SERVER,
            myName = AdbSpake2Session.SERVER_NAME,
            theirName = AdbSpake2Session.CLIENT_NAME
        )

        val clientMsg = client.generateMessage(password)
        val serverMsg = server.generateMessage(password)

        assertEquals(32, clientMsg.size)
        assertEquals(32, serverMsg.size)

        val clientKey = client.processMessage(serverMsg)
        val serverKey = server.processMessage(clientMsg)

        assertEquals(64, clientKey.size)
        assertArrayEquals(clientKey, serverKey)

        // Verify HKDF + AES-128-GCM encrypted 8192-byte PeerInfo round-trip
        val clientCipher = AdbWirelessCrypto.AdbPairingCipher(clientKey)
        val serverCipher = AdbWirelessCrypto.AdbPairingCipher(serverKey)
        val peerInfo = ByteArray(8192).apply {
            this[0] = 0
            "SnapVM@localhost".toByteArray().copyInto(this, 1)
        }
        val encrypted = clientCipher.encrypt(peerInfo)
        assertEquals(8192 + 16, encrypted.size)
        val decrypted = serverCipher.decrypt(encrypted)
        assertArrayEquals(peerInfo, decrypted)
    }

    @Test
    fun ed25519CurveArithmeticMatchesRfc8032TestVector1() {
        fun hexToBytes(hex: String): ByteArray =
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        // RFC 8032 Section 7.1 TEST 1: secret key -> SHA-512 -> clamped scalar * BASE_B == public key
        val secretKey = hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        val expectedPubKey = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"

        val h = java.security.MessageDigest.getInstance("SHA-512").digest(secretKey)
        val scalarBytes = h.copyOfRange(0, 32).apply {
            this[0] = (this[0].toInt() and 248).toByte()
            this[31] = ((this[31].toInt() and 63) or 64).toByte()
        }
        val scalar = AdbSpake2Session.fromLittleEndian(scalarBytes)
        val pubPoint = AdbSpake2Session.scalarMult(AdbSpake2Session.BASE_B, scalar)
        val encoded = AdbSpake2Session.encodePoint(pubPoint)
        assertEquals(expectedPubKey, encoded.joinToString("") { "%02x".format(it) })

        val decoded = AdbSpake2Session.decodePoint(encoded)
        assertNotNull(decoded)
        assertTrue(AdbSpake2Session.isOnCurve(decoded!!))
        assertArrayEquals(encoded, AdbSpake2Session.encodePoint(decoded))
    }

    @Test
    fun verifyTranscriptHashMatchesCapturedBoringSslVector() {
        fun hexToBytes(hex: String): ByteArray =
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val password = ("064099" + "0123456789abcdef".repeat(4)).toByteArray(Charsets.UTF_8)
        val pwHash = java.security.MessageDigest.getInstance("SHA-512").digest(password)
        val wBytes = AdbSpake2Session.toLittleEndian32(
            AdbSpake2Session.fromLittleEndian(pwHash).mod(AdbSpake2Session.L)
        )

        val aliceMsg = hexToBytes("7174ed4e3793d5e844f767c46599493d321aa97602e035f76b2d434cf4fd6d8b")
        val bobMsg = hexToBytes("c6d20771b715679f76382e383ac716dc08ab19486bef4ace0d7b23cb94c97303")
        val dhShared = hexToBytes("a4d6e699207501445578a88bd04ca411c1036ae80aaea669b8e8c5179d6a66be")
        val expectedKey = hexToBytes(
            "58a81311f81033d81d7b74090f4f30f6cb3667264c0c4ae411d1583a5212bc82" +
                "07c15c72666dd5b6b7bd130ed39e2bc61e899e5358588d83e13c0239cbb514a9"
        )

        fun hashTranscript(pwField: ByteArray): ByteArray {
            val md = java.security.MessageDigest.getInstance("SHA-512")
            fun upd(data: ByteArray) {
                val lenBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(data.size.toLong()).array()
                md.update(lenBytes)
                md.update(data)
            }
            upd(AdbSpake2Session.CLIENT_NAME)
            upd(AdbSpake2Session.SERVER_NAME)
            upd(aliceMsg)
            upd(bobMsg)
            upd(dhShared)
            upd(pwField)
            return md.digest()
        }

        // BoringSSL spake25519.cc hashes 64-byte ctx->password_hash (NOT 32-byte password_scalar)
        assertArrayEquals(expectedKey, hashTranscript(pwHash))
        assertFalse(expectedKey.contentEquals(hashTranscript(wBytes)))
    }

    @Test
    fun spake2ClearsSmallOrderCofactorPointsAddedByBoringSsl() {
        // BoringSSL adds a small-order point (order dividing 8) to SPAKE2 messages per CVE-2017-15423.
        // The non-trivial order-2 point (0, -1 mod p) must be annihilated by our clamped private scalar.
        val order2Point = AdbSpake2Session.decodePoint(
            AdbSpake2Session.toLittleEndian32(AdbSpake2Session.P.subtract(BigInteger.ONE))
        )!!
        assertTrue(AdbSpake2Session.isOnCurve(order2Point))

        // Adding order-2 point to a curve point and multiplying by any multiple of 8 must yield the exact same point
        val clampedScalar = BigInteger("123456789012345678901234567890").multiply(BigInteger.valueOf(8))
        val baseWithCofactor = AdbSpake2Session.pointAdd(AdbSpake2Session.BASE_B, order2Point)
        assertArrayEquals(
            AdbSpake2Session.encodePoint(AdbSpake2Session.scalarMult(AdbSpake2Session.BASE_B, clampedScalar)),
            AdbSpake2Session.encodePoint(AdbSpake2Session.scalarMult(baseWithCofactor, clampedScalar))
        )

        val password = ("093670" + "f".repeat(64)).toByteArray(Charsets.UTF_8)
        val client = AdbSpake2Session(
            role = AdbSpake2Session.Role.ALICE_CLIENT,
            myName = AdbSpake2Session.CLIENT_NAME,
            theirName = AdbSpake2Session.SERVER_NAME
        )
        val server = AdbSpake2Session(
            role = AdbSpake2Session.Role.BOB_SERVER,
            myName = AdbSpake2Session.SERVER_NAME,
            theirName = AdbSpake2Session.CLIENT_NAME
        )

        val clientMsg = client.generateMessage(password)
        val rawServerMsg = server.generateMessage(password)
        val serverPointWithCofactor = AdbSpake2Session.pointAdd(
            AdbSpake2Session.decodePoint(rawServerMsg)!!,
            order2Point
        )
        val serverMsgWithCofactor = AdbSpake2Session.encodePoint(serverPointWithCofactor)

        val clientKeyFromCofactor = client.processMessage(serverMsgWithCofactor)
        assertEquals(64, clientKeyFromCofactor.size)
    }

    @Test
    fun spake2RejectsWrongSixDigitCodeViaAesGcmTag() {
        val clientPassword = ("364666" + "a".repeat(64)).toByteArray(Charsets.UTF_8)
        val serverPassword = ("999999" + "a".repeat(64)).toByteArray(Charsets.UTF_8)

        val client = AdbSpake2Session(
            role = AdbSpake2Session.Role.ALICE_CLIENT,
            myName = AdbSpake2Session.CLIENT_NAME,
            theirName = AdbSpake2Session.SERVER_NAME
        )
        val server = AdbSpake2Session(
            role = AdbSpake2Session.Role.BOB_SERVER,
            myName = AdbSpake2Session.SERVER_NAME,
            theirName = AdbSpake2Session.CLIENT_NAME
        )

        val clientMsg = client.generateMessage(clientPassword)
        val serverMsg = server.generateMessage(serverPassword)

        val clientKey = client.processMessage(serverMsg)
        val serverKey = server.processMessage(clientMsg)
        assertFalse(clientKey.contentEquals(serverKey))

        val clientCipher = AdbWirelessCrypto.AdbPairingCipher(clientKey)
        val serverCipher = AdbWirelessCrypto.AdbPairingCipher(serverKey)
        val encrypted = clientCipher.encrypt(ByteArray(8192))

        var failedAuth = false
        try {
            serverCipher.decrypt(encrypted)
        } catch (_: AEADBadTagException) {
            failedAuth = true
        }
        assertTrue("Wrong 6-digit code must fail AES-GCM authentication", failedAuth)
    }

    @Test
    fun encodeAdbPublicKeyPreservesExactLittleEndianModulusAndMontgomeryConstants() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val pubKey = kpg.generateKeyPair().public as RSAPublicKey

        val encoded = SnapVmAdbBridge.encodeAdbPublicKey(pubKey)
        assertEquals(0.toByte(), encoded.last())

        val text = String(encoded, 0, encoded.size - 1, Charsets.UTF_8)
        val b64Part = text.substringBefore(' ')
        val rawStruct = Base64.getDecoder().decode(b64Part)
        assertEquals(524, rawStruct.size)

        val buf = ByteBuffer.wrap(rawStruct).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, buf.int) // len = 64 uint32 limbs

        val n0invRead = buf.int.toLong() and 0xFFFFFFFFL
        val mod32 = BigInteger.ONE.shiftLeft(32)
        val expectedN0inv = mod32.subtract(pubKey.modulus.mod(mod32).modInverse(mod32)).toLong() and 0xFFFFFFFFL
        assertEquals(expectedN0inv, n0invRead)

        val nLe = ByteArray(256).also { buf.get(it) }
        val rrLe = ByteArray(256).also { buf.get(it) }
        val exponentRead = buf.int

        val nDecoded = BigInteger(1, nLe.reversedArray())
        val rrDecoded = BigInteger(1, rrLe.reversedArray())
        val expectedRr = BigInteger.ONE.shiftLeft(4096).mod(pubKey.modulus)

        assertEquals(pubKey.modulus, nDecoded)
        assertEquals(expectedRr, rrDecoded)
        assertEquals(pubKey.publicExponent.toInt(), exponentRead)
    }

    @Test
    fun selfSignedX509CertificateIsValidAndVerifiesWithPublicKey() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val keyPair = kpg.generateKeyPair()
        val cert = AdbWirelessCrypto.createSelfSignedX509Certificate(keyPair)

        assertNotNull(cert)
        cert.verify(keyPair.public)
        assertEquals(keyPair.public, cert.publicKey)
        assertTrue(cert.subjectX500Principal.name.contains("SnapVM Studio"))
    }

    @Test
    fun adbSslContextPresentsClientCertificateEvenWithUnrelatedServerCaIssuer() {
        val removedConscrypt = java.security.Security.getProviders()
            .filter { it.name.equals("Conscrypt", ignoreCase = true) }
        removedConscrypt.forEach { java.security.Security.removeProvider(it.name) }
        try {
            val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val clientKeyPair = kpg.generateKeyPair()
        val serverKeyPair = kpg.generateKeyPair()
        val unrelatedCaCert = AdbWirelessCrypto.createSelfSignedX509Certificate(serverKeyPair, "UnrelatedAdbdCA")

        // Server requires client auth and advertises ONLY an unrelated CA issuer (mimicking Android adbd)
        val serverCtx = runCatching { javax.net.ssl.SSLContext.getInstance("TLS", "SunJSSE") }
            .getOrElse { javax.net.ssl.SSLContext.getInstance("TLS") }
        val serverKs = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("server", serverKeyPair.private, CharArray(0), arrayOf(unrelatedCaCert))
        }
        val serverKmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(serverKs, CharArray(0))
        }
        val serverTm = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf(unrelatedCaCert)
        }
        serverCtx.init(serverKmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(serverTm), java.security.SecureRandom())

        val serverSocket = (serverCtx.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket).apply {
            needClientAuth = true
        }
        val clientCtx = SnapVmAdbBridge.createAdbSslContext(clientKeyPair)

        var receivedPeerPublicKey: java.security.PublicKey? = null
        var serverErr: Throwable? = null
        val serverThread = Thread {
            try {
                serverSocket.soTimeout = 5000
                serverSocket.accept().use { accepted ->
                    val sslAccepted = accepted as javax.net.ssl.SSLSocket
                    sslAccepted.soTimeout = 5000
                    sslAccepted.startHandshake()
                    receivedPeerPublicKey = sslAccepted.session.peerCertificates.first().publicKey
                    sslAccepted.outputStream.write(42)
                    sslAccepted.outputStream.flush()
                    // Wait for client ACK before closing so JDK 21 TLS 1.3 never resets mid-flight
                    val ack = sslAccepted.inputStream.read()
                    if (ack != 99) {
                        throw IllegalStateException("Expected client ACK 99, got $ack")
                    }
                }
            } catch (t: Throwable) {
                serverErr = t
            }
        }
        serverThread.start()

        var clientErr: Throwable? = null
        try {
            (clientCtx.socketFactory.createSocket("127.0.0.1", serverSocket.localPort) as javax.net.ssl.SSLSocket).use { clientSocket ->
                clientSocket.soTimeout = 5000
                clientSocket.startHandshake()
                assertEquals(42, clientSocket.inputStream.read())
                clientSocket.outputStream.write(99)
                clientSocket.outputStream.flush()
            }
        } catch (t: Throwable) {
            clientErr = t
        } finally {
            serverThread.join(5000)
            serverSocket.close()
        }

        assertNull("TLS server error: $serverErr | client error: $clientErr", serverErr ?: clientErr)
        assertEquals(clientKeyPair.public, receivedPeerPublicKey)
        } finally {
            removedConscrypt.forEach { java.security.Security.addProvider(it) }
        }
    }

    @Test
    fun parseHostAndPortHandlesFullEndpointsAndBarePorts() {
        assertEquals("192.168.0.22" to 33853, SnapVmAdbBridge.parseHostAndPort("192.168.0.22:33853"))
        assertEquals("127.0.0.1" to 33853, SnapVmAdbBridge.parseHostAndPort("33853"))
        assertNull(SnapVmAdbBridge.parseHostAndPort(""))
        assertNull(SnapVmAdbBridge.parseHostAndPort("192.168.0.22:99999"))
    }

    @Test
    fun parseNotificationReplyHandlesSixDigitCodeAndExplicitPortFormats() {
        val discovered = com.ruralerides.snapvm.engine.DiscoveredAdbEndpoint(
            serviceName = "adb-pair",
            host = "192.168.0.22",
            port = 35779,
            isPairing = true
        )
        assertEquals(
            Triple("192.168.0.22", 35779, "187714"),
            SnapVmAdbBridge.parseNotificationReply("187714", discovered)
        )
        assertNull(SnapVmAdbBridge.parseNotificationReply("187714", null))
        assertEquals(
            Triple("127.0.0.1", 35779, "187714"),
            SnapVmAdbBridge.parseNotificationReply("35779 187714", null)
        )
        assertEquals(
            Triple("192.168.0.22", 35779, "187714"),
            SnapVmAdbBridge.parseNotificationReply("192.168.0.22:35779 187714", null)
        )
        assertNull(SnapVmAdbBridge.parseNotificationReply("1234", discovered))
    }

    @Test
    fun adbStreamChannelClosesProperly() {
        var closed = false
        val channel = SnapVmAdbBridge.AdbStreamChannel(
            endpoint = "127.0.0.1:5555",
            inputStream = java.io.ByteArrayInputStream(byteArrayOf(0x01, 0x02, 0x03)),
            outputStream = java.io.ByteArrayOutputStream(),
            closeAction = { closed = true }
        )
        val readByte = channel.inputStream.read()
        assertEquals(1, readByte)
        channel.close()
        assertTrue(closed)
    }
}
