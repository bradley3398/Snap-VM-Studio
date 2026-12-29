package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.BlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import javax.crypto.AEADBadTagException
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

data class AvfPermissionStatus(
    val hasManageVirtualMachine: Boolean,
    val hasUseCustomVirtualMachine: Boolean,
    val isFullyEnabled: Boolean
)

data class DiscoveredAdbEndpoint(
    val serviceName: String,
    val host: String,
    val port: Int,
    val isPairing: Boolean
)

data class AdbBridgeExecutionResult(
    val success: Boolean,
    val method: String, // "ROOT_SU", "WIRELESS_ADB_TLS", "LOCAL_ADB_LOOPBACK", "WIRELESS_PAIR_ONLY", "ALREADY_GRANTED", "FAILED"
    val message: String,
    val outputLog: List<String> = emptyList(),
    val commandExecuted: String? = null,
    val pairedSuccessfully: Boolean = false
)

data class SavedAdbPairingRecord(
    val isPaired: Boolean = false,
    val hasSavedRsaKey: Boolean = false,
    val pairedDeviceLabel: String = SnapVmAdbBridge.PAIRED_DEVICE_LABEL,
    val lastPairingCode: String = "",
    val lastPairEndpoint: String = "",
    val lastConnectEndpoint: String = "",
    val pairedAtMillis: Long = 0L
) {
    val hasAnySavedRecord: Boolean
        get() = isPaired || hasSavedRsaKey || lastPairingCode.isNotBlank() ||
            lastPairEndpoint.isNotBlank() || lastConnectEndpoint.isNotBlank()
}

data class LiveAdbPairingState(
    val isNotificationServiceRunning: Boolean = false,
    val isExecuting: Boolean = false,
    val statusText: String? = null,
    val discoveredPairing: DiscoveredAdbEndpoint? = null,
    val discoveredConnect: DiscoveredAdbEndpoint? = null,
    val lastResult: AdbBridgeExecutionResult? = null
)

object SnapVmAdbBridge {

    private val _livePairingState = MutableStateFlow(LiveAdbPairingState())
    val livePairingState: StateFlow<LiveAdbPairingState> = _livePairingState.asStateFlow()

    fun updateLivePairingState(transform: (LiveAdbPairingState) -> LiveAdbPairingState) {
        _livePairingState.update(transform)
    }

    const val PERMISSION_MANAGE_VM = "android.permission.MANAGE_VIRTUAL_MACHINE"
    const val PERMISSION_CUSTOM_VM = "android.permission.USE_CUSTOM_VIRTUAL_MACHINE"

    const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp."
    const val SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp."
    const val PAIRED_DEVICE_LABEL = "SnapVM@localhost"

    private const val PREFS_ADB_PAIRING = "snapvm_adb_pairing_prefs"
    private const val KEY_IS_PAIRED = "is_paired"
    private const val KEY_PAIRED_DEVICE_LABEL = "paired_device_label"
    private const val KEY_LAST_PAIRING_CODE = "last_pairing_code"
    private const val KEY_LAST_PAIR_ENDPOINT = "last_pair_endpoint"
    private const val KEY_LAST_CONNECT_ENDPOINT = "last_connect_endpoint"
    private const val KEY_PAIRED_AT_MILLIS = "paired_at_millis"

    fun hasSavedAdbKeyPair(context: Context): Boolean {
        val keyDir = File(context.filesDir, "adb_keys")
        return File(keyDir, "snapvm_adb.key").exists() && File(keyDir, "snapvm_adb.pub").exists()
    }

    fun getSavedPairingRecord(context: Context): SavedAdbPairingRecord {
        val prefs = context.getSharedPreferences(PREFS_ADB_PAIRING, Context.MODE_PRIVATE)
        val hasKey = hasSavedAdbKeyPair(context)
        return SavedAdbPairingRecord(
            isPaired = prefs.getBoolean(KEY_IS_PAIRED, false),
            hasSavedRsaKey = hasKey,
            pairedDeviceLabel = prefs.getString(KEY_PAIRED_DEVICE_LABEL, PAIRED_DEVICE_LABEL)
                ?.takeIf { it.isNotBlank() } ?: PAIRED_DEVICE_LABEL,
            lastPairingCode = prefs.getString(KEY_LAST_PAIRING_CODE, "").orEmpty(),
            lastPairEndpoint = prefs.getString(KEY_LAST_PAIR_ENDPOINT, "").orEmpty(),
            lastConnectEndpoint = prefs.getString(KEY_LAST_CONNECT_ENDPOINT, "").orEmpty(),
            pairedAtMillis = prefs.getLong(KEY_PAIRED_AT_MILLIS, 0L)
        )
    }

    fun savePairingDetails(
        context: Context,
        pairingCode: String? = null,
        pairEndpoint: String? = null,
        connectEndpoint: String? = null,
        markPaired: Boolean = false
    ): SavedAdbPairingRecord {
        val prefs = context.getSharedPreferences(PREFS_ADB_PAIRING, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        pairingCode?.filter { it.isDigit() }?.take(6)?.takeIf { it.isNotEmpty() }?.let { clean ->
            editor.putString(KEY_LAST_PAIRING_CODE, clean)
        }
        pairEndpoint?.trim()?.takeIf { it.isNotEmpty() }?.let { ep ->
            editor.putString(KEY_LAST_PAIR_ENDPOINT, ep)
        }
        connectEndpoint?.trim()?.takeIf { it.isNotEmpty() }?.let { ep ->
            editor.putString(KEY_LAST_CONNECT_ENDPOINT, ep)
        }
        editor.putString(KEY_PAIRED_DEVICE_LABEL, PAIRED_DEVICE_LABEL)
        if (markPaired) {
            editor.putBoolean(KEY_IS_PAIRED, true)
            editor.putLong(KEY_PAIRED_AT_MILLIS, System.currentTimeMillis())
        }
        editor.apply()
        return getSavedPairingRecord(context)
    }

    fun clearSavedPairingRecord(context: Context) {
        context.getSharedPreferences(PREFS_ADB_PAIRING, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun checkStatus(context: Context): AvfPermissionStatus {
        val hasManage = context.checkSelfPermission(PERMISSION_MANAGE_VM) == PackageManager.PERMISSION_GRANTED
        val hasCustom = context.checkSelfPermission(PERMISSION_CUSTOM_VM) == PackageManager.PERMISSION_GRANTED
        return AvfPermissionStatus(
            hasManageVirtualMachine = hasManage,
            hasUseCustomVirtualMachine = hasCustom,
            isFullyEnabled = hasManage && hasCustom
        )
    }

    fun isRootAvailable(): Boolean {
        val suPaths = arrayOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/system/bin/failsafe/su",
            "/magisk/.core/bin/su",
            "/data/local/tmp/su"
        )
        for (p in suPaths) {
            if (File(p).exists()) return true
        }
        return runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("which", "su"))
            p.waitFor() == 0
        }.getOrDefault(false)
    }

    fun getFullAdbCommand(context: Context): String {
        val pkg = context.packageName
        return "adb shell pm grant $pkg $PERMISSION_MANAGE_VM && adb shell pm grant $pkg $PERMISSION_CUSTOM_VM && adb shell settings put global settings_enable_monitor_phantom_procs false"
    }

    /**
     * Parses either `"192.168.0.22:33853"` or just `"33853"` into `(host, port)`.
     */
    fun parseHostAndPort(input: String, defaultHost: String = "127.0.0.1"): Pair<String, Int>? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.contains(":")) {
            val idx = trimmed.lastIndexOf(':')
            val host = trimmed.substring(0, idx).trim().ifEmpty { defaultHost }
            val port = trimmed.substring(idx + 1).trim().toIntOrNull() ?: return null
            if (port !in 1..65535) null else host to port
        } else {
            val port = trimmed.toIntOrNull() ?: return null
            if (port !in 1..65535) null else defaultHost to port
        }
    }

    /**
     * Parses a notification direct-reply string into `(host, port, 6DigitCode)`.
     * Supports:
     * - `"187714"` (uses mDNS-discovered [discoveredPairing])
     * - `"35779 187714"` or `"35779:187714"` (uses `"127.0.0.1"` + port + code)
     * - `"192.168.0.22:35779 187714"` (full host:port + code)
     */
    fun parseNotificationReply(
        replyText: String,
        discoveredPairing: DiscoveredAdbEndpoint?
    ): Triple<String, Int, String>? {
        val trimmed = replyText.trim()
        if (trimmed.isEmpty()) return null

        val parts = trimmed.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
        if (parts.size == 1) {
            val single = parts[0]
            val digitsOnly = single.filter { it.isDigit() }
            if (digitsOnly.length == 6 && single.all { it.isDigit() || it == '-' }) {
                val ep = discoveredPairing ?: return null
                return Triple(ep.host, ep.port, digitsOnly)
            }
            if (single.contains(':')) {
                val idx = single.lastIndexOf(':')
                val left = single.substring(0, idx)
                val right = single.substring(idx + 1).filter { it.isDigit() }
                if (right.length == 6) {
                    val parsedEp = parseHostAndPort(left) ?: return null
                    return Triple(parsedEp.first, parsedEp.second, right)
                }
            }
            return null
        }

        // Two-part reply: "<port or host:port> <6-digit code>" (or reversed "<6-digit code> <port>")
        val first = parts[0]
        val second = parts[1]
        val firstDigits = first.filter { it.isDigit() }
        val secondDigits = second.filter { it.isDigit() }

        if (secondDigits.length == 6) {
            val parsedEp = parseHostAndPort(first) ?: return null
            return Triple(parsedEp.first, parsedEp.second, secondDigits)
        }
        if (firstDigits.length == 6) {
            val parsedEp = parseHostAndPort(second) ?: return null
            return Triple(parsedEp.first, parsedEp.second, firstDigits)
        }
        return null
    }

    fun openWirelessDebuggingSettings(context: Context): Boolean {
        return runCatching {
            val intent = Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (context.packageManager.resolveActivity(intent, 0) != null) {
                context.startActivity(intent)
                true
            } else {
                openDeveloperOptions(context)
            }
        }.getOrElse {
            openDeveloperOptions(context)
        }
    }

    fun openDeveloperOptions(context: Context): Boolean {
        return runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private val sharedNsdExecutor = ThreadPoolExecutor(
        2,
        4,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue<Runnable>(64),
        { runnable -> Thread(runnable, "SnapVM-NSD-Callback").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    private fun shellSingleQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    /**
     * Returns an [Executor] safe to pass to Android system Binder/NsdManager callbacks.
     * Drops tasks once [disposed] is set and catches any exception/rejection so system
     * handler threads (e.g. NsdManager on Android 14–16) can never crash with
     * [java.util.concurrent.RejectedExecutionException] during dialog dismissal.
     */
    internal fun createSafeCallbackExecutor(disposed: AtomicBoolean): Executor = Executor { command ->
        if (disposed.get()) return@Executor
        runCatching {
            sharedNsdExecutor.execute {
                if (!disposed.get()) {
                    runCatching { command.run() }
                }
            }
        }
    }

    /**
     * Starts live Android [NsdManager] mDNS discovery for both Wireless Debugging Pairing
     * (`_adb-tls-pairing._tcp.`) and Wireless Debugging Connect (`_adb-tls-connect._tcp.`).
     * Returns an idempotent stop handle that safely cleans up when the dialog or service closes.
     */
    fun startMdnsDiscovery(
        context: Context,
        onPairingDiscovered: (DiscoveredAdbEndpoint?) -> Unit,
        onConnectDiscovered: (DiscoveredAdbEndpoint?) -> Unit
    ): () -> Unit {
        val appContext = context.applicationContext ?: context
        val nsdManager = runCatching {
            appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull() ?: return {}

        val disposed = AtomicBoolean(false)
        val stateLock = Any()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        val activeInfoCallbacks = mutableListOf<Any>() // NsdManager.ServiceInfoCallback on API 34+
        val safeExecutor = createSafeCallbackExecutor(disposed)

        fun startFor(serviceType: String, isPairing: Boolean, callback: (DiscoveredAdbEndpoint?) -> Unit) {
            if (disposed.get()) return
            val activeServiceName = AtomicReference<String?>(null)
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String?) = Unit
                override fun onDiscoveryStopped(serviceType: String?) = Unit
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    synchronized(stateLock) { listeners.remove(this) }
                    runCatching { nsdManager.stopServiceDiscovery(this) }
                }
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    // Never recursively call stopServiceDiscovery(this) on failure.
                    synchronized(stateLock) { listeners.remove(this) }
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                    if (disposed.get()) return
                    val lostName = serviceInfo?.serviceName
                    val current = activeServiceName.get()
                    if (lostName == null || lostName == current) {
                        activeServiceName.set(null)
                        runCatching { callback(null) }
                    }
                }
                override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                    if (disposed.get() || serviceInfo == null) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val infoCb = object : NsdManager.ServiceInfoCallback {
                            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                                synchronized(stateLock) { activeInfoCallbacks.remove(this) }
                            }
                            override fun onServiceUpdated(resolved: NsdServiceInfo) {
                                if (disposed.get()) return
                                val hostAddr = resolved.hostAddresses
                                    .firstOrNull { it is java.net.Inet4Address }
                                    ?.hostAddress
                                    ?: resolved.hostAddresses.firstOrNull()?.hostAddress
                                    ?: "127.0.0.1"
                                val port = resolved.port
                                if (port in 1..65535) {
                                    val name = resolved.serviceName ?: serviceType
                                    activeServiceName.set(name)
                                    runCatching {
                                        callback(
                                            DiscoveredAdbEndpoint(
                                                serviceName = name,
                                                host = hostAddr,
                                                port = port,
                                                isPairing = isPairing
                                            )
                                        )
                                    }
                                }
                            }
                            override fun onServiceLost() {
                                if (disposed.get()) return
                                activeServiceName.set(null)
                                runCatching { callback(null) }
                            }
                            override fun onServiceInfoCallbackUnregistered() {
                                synchronized(stateLock) { activeInfoCallbacks.remove(this) }
                            }
                        }
                        runCatching {
                            nsdManager.registerServiceInfoCallback(serviceInfo, safeExecutor, infoCb)
                            val shouldUnregisterImmediately = synchronized(stateLock) {
                                if (disposed.get()) {
                                    true
                                } else {
                                    activeInfoCallbacks.add(infoCb)
                                    false
                                }
                            }
                            if (shouldUnregisterImmediately) {
                                runCatching { nsdManager.unregisterServiceInfoCallback(infoCb) }
                            }
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        runCatching {
                            nsdManager.resolveService(
                                serviceInfo,
                                object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) = Unit
                                    override fun onServiceResolved(resolved: NsdServiceInfo?) {
                                        if (disposed.get() || resolved == null) return
                                        val hostAddr = resolved.host?.hostAddress ?: "127.0.0.1"
                                        val port = resolved.port
                                        if (port in 1..65535) {
                                            val name = resolved.serviceName ?: serviceType
                                            activeServiceName.set(name)
                                            runCatching {
                                                callback(
                                                    DiscoveredAdbEndpoint(
                                                        serviceName = name,
                                                        host = hostAddr,
                                                        port = port,
                                                        isPairing = isPairing
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
            val started = runCatching {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                true
            }.getOrDefault(false)
            if (started) {
                val shouldStopImmediately = synchronized(stateLock) {
                    if (disposed.get()) {
                        true
                    } else {
                        listeners.add(listener)
                        false
                    }
                }
                if (shouldStopImmediately) {
                    runCatching { nsdManager.stopServiceDiscovery(listener) }
                }
            }
        }

        startFor(SERVICE_TYPE_PAIRING, true, onPairingDiscovered)
        startFor(SERVICE_TYPE_CONNECT, false, onConnectDiscovered)

        return {
            if (disposed.compareAndSet(false, true)) {
                val callbacksSnapshot: List<Any>
                val listenersSnapshot: List<NsdManager.DiscoveryListener>
                synchronized(stateLock) {
                    callbacksSnapshot = activeInfoCallbacks.toList()
                    activeInfoCallbacks.clear()
                    listenersSnapshot = listeners.toList()
                    listeners.clear()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    callbacksSnapshot.forEach { cb ->
                        runCatching {
                            nsdManager.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback)
                        }
                    }
                }
                listenersSnapshot.forEach { listener ->
                    runCatching { nsdManager.stopServiceDiscovery(listener) }
                }
                // Deliberately do NOT shut down sharedNsdExecutor: Android's NsdManager
                // asynchronously delivers onServiceInfoCallbackUnregistered() after unregister.
            }
        }
    }

    /**
     * Real Android 11–16 Wireless Debugging Pairing (`_adb-tls-pairing._tcp`) using:
     * 1. TLS 1.3 handshake with persistent RSA-2048 X.509 client certificate
     * 2. RFC 5705 `exportKeyingMaterial("adb-label\0", 64)` bound to the 6-digit pairing code
     * 3. BoringSSL-compatible SPAKE2 over Ed25519
     * 4. HKDF-SHA256 + AES-128-GCM encrypted 8192-byte `PeerInfo` (`ADB_RSA_PUB_KEY`) exchange
     */
    suspend fun pairWithDevice(
        context: Context,
        host: String,
        port: Int,
        pairingCode: String,
        onProgress: (String) -> Unit = {}
    ): AdbBridgeExecutionResult = withContext(Dispatchers.IO) {
        val cleanCode = pairingCode.filter { it.isDigit() }
        if (cleanCode.length != 6) {
            return@withContext AdbBridgeExecutionResult(
                success = false,
                method = "WIRELESS_PAIR_ONLY",
                message = "Enter the 6-digit Wi-Fi pairing code shown in Wireless Debugging.",
                outputLog = listOf("[PAIR-ERR] Pairing code must be 6 digits.")
            )
        }

        val logs = mutableListOf<String>()
        savePairingDetails(
            context = context,
            pairingCode = cleanCode,
            pairEndpoint = "$host:$port"
        )
        val keyPair = getOrCreateAdbKeyPair(context)
        val sslContext = createAdbSslContext(keyPair)
        val hostsToTry = listOf(host, "127.0.0.1").distinct()
        var lastError: Exception? = null

        for (targetHost in hostsToTry) {
            var rawSocket: Socket? = null
            var sslSocket: SSLSocket? = null
            try {
                onProgress("Opening TLS 1.3 pairing channel to $targetHost:$port...")
                logs.add("[PAIR] Connecting TCP to $targetHost:$port...")
                rawSocket = Socket()
                rawSocket.connect(InetSocketAddress(targetHost, port), 3500)
                rawSocket.soTimeout = 8000

                sslSocket = (sslContext.socketFactory.createSocket(rawSocket, targetHost, port, true) as SSLSocket).apply {
                    enabledProtocols = supportedProtocols.filter { it == "TLSv1.3" }.toTypedArray()
                        .ifEmpty { supportedProtocols }
                    useClientMode = true
                }
                sslSocket.startHandshake()
                logs.add("[TLS] Handshake complete (${sslSocket.session.protocol} / ${sslSocket.session.cipherSuite})")

                // Export 64-byte TLS keying material bound to this TLS session
                val exportedKey = AdbWirelessCrypto.exportKeyingMaterial(sslSocket)
                logs.add("[TLS] Exported ${exportedKey.size}-byte session binder (label='adb-label')")

                val codeBytes = cleanCode.toByteArray(Charsets.UTF_8)
                val spakePassword = ByteArray(codeBytes.size + exportedKey.size)
                System.arraycopy(codeBytes, 0, spakePassword, 0, codeBytes.size)
                System.arraycopy(exportedKey, 0, spakePassword, codeBytes.size, exportedKey.size)

                // SPAKE2 over Ed25519
                onProgress("Authenticating 6-digit code via SPAKE2...")
                val spake2 = AdbSpake2Session(
                    role = AdbSpake2Session.Role.ALICE_CLIENT,
                    myName = AdbSpake2Session.CLIENT_NAME,
                    theirName = AdbSpake2Session.SERVER_NAME
                )
                val ourSpakeMsg = spake2.generateMessage(spakePassword)

                val out = sslSocket.outputStream
                val inp = sslSocket.inputStream

                writePairingPacket(out, PAIRING_TYPE_SPAKE2_MSG, ourSpakeMsg)
                logs.add("[SPAKE2-TX] Sent 32-byte client SPAKE2 message")

                val serverSpakePacket = readPairingPacket(inp)
                if (serverSpakePacket.type != PAIRING_TYPE_SPAKE2_MSG || serverSpakePacket.payload.size != 32) {
                    throw IllegalStateException("Unexpected server SPAKE2 packet (type=${serverSpakePacket.type}, len=${serverSpakePacket.payload.size})")
                }
                logs.add("[SPAKE2-RX] Received 32-byte server SPAKE2 message")

                val sharedSecret = spake2.processMessage(serverSpakePacket.payload)
                val cipher = AdbWirelessCrypto.AdbPairingCipher(sharedSecret)

                // Exchange 8192-byte AES-128-GCM encrypted PeerInfo containing our ADB RSA public key
                onProgress("Exchanging encrypted ADB RSA public key...")
                val pubKeyBytes = encodeAdbPublicKey(keyPair.public as RSAPublicKey)
                val peerInfoPlain = ByteArray(PEER_INFO_SIZE)
                peerInfoPlain[0] = PEER_INFO_TYPE_RSA_PUB_KEY
                System.arraycopy(pubKeyBytes, 0, peerInfoPlain, 1, minOf(pubKeyBytes.size, PEER_INFO_SIZE - 1))

                val encryptedPeerInfo = cipher.encrypt(peerInfoPlain)
                writePairingPacket(out, PAIRING_TYPE_PEER_INFO, encryptedPeerInfo)
                logs.add("[PAIR-TX] Sent AES-128-GCM encrypted PeerInfo (${encryptedPeerInfo.size} bytes)")

                val serverPeerPacket = readPairingPacket(inp)
                logs.add("[PAIR-RX] Received PeerInfo packet (v=${serverPeerPacket.version}, type=${serverPeerPacket.type}, len=${serverPeerPacket.payload.size} bytes)")
                if (serverPeerPacket.type != PAIRING_TYPE_PEER_INFO) {
                    throw IllegalStateException("Expected PEER_INFO from device, got type=${serverPeerPacket.type}")
                }
                val decryptedServerPeer = cipher.decrypt(serverPeerPacket.payload)
                val serverGuid = decryptedServerPeer.drop(1).takeWhile { it != 0.toByte() }.toByteArray()
                    .toString(Charsets.UTF_8).trim()
                logs.add("[PAIR-SUCCESS] Device paired! Server PeerInfo verified (${serverGuid.ifEmpty { "adbd" }})")
                savePairingDetails(
                    context = context,
                    pairingCode = cleanCode,
                    pairEndpoint = "$targetHost:$port",
                    markPaired = true
                )
                logs.add("[PAIR-SAVED] Remembered pairing code & $PAIRED_DEVICE_LABEL trust state.")

                return@withContext AdbBridgeExecutionResult(
                    success = true,
                    method = "WIRELESS_PAIR_ONLY",
                    message = "Wireless Debugging paired successfully! $PAIRED_DEVICE_LABEL is now saved and trusted by Android.",
                    outputLog = logs,
                    pairedSuccessfully = true
                )
            } catch (e: AEADBadTagException) {
                logs.add("[PAIR-ERR] AEADBadTagException (${e.message ?: "GCM tag mismatch"}): wrong 6-digit pairing code or expired pairing dialog.")
                return@withContext AdbBridgeExecutionResult(
                    success = false,
                    method = "WIRELESS_PAIR_ONLY",
                    message = "Pairing code rejected by Android. Check the 6-digit code and port shown in 'Pair with device'.",
                    outputLog = logs
                )
            } catch (e: Exception) {
                lastError = e
                logs.add("[PAIR-WARN] $targetHost:$port -> ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                runCatching { sslSocket?.close() }
                runCatching { rawSocket?.close() }
            }
        }

        val refusedHint = if (lastError?.message?.contains("ECONNREFUSED", ignoreCase = true) == true) {
            "Port $port closed when Android Settings left the foreground. Tap 'Pair via Notification (No Split-Screen)' above so the pairing dialog stays open while you enter the 6-digit code!"
        } else {
            "Could not pair on port $port: ${lastError?.message ?: "connection failed"}. Keep the 'Pair with device' dialog open using Notification Pairing or Split-Screen."
        }
        AdbBridgeExecutionResult(
            success = false,
            method = "WIRELESS_PAIR_ONLY",
            message = refusedHint,
            outputLog = logs
        )
    }

    /**
     * Complete 1-tap Wireless Debugging workflow:
     * 1. Pairs using the 6-digit code + pairing port (TLS 1.3 + SPAKE2 + PeerInfo)
     * 2. Immediately connects to the Wireless Debugging connect port over TLS (`A_STLS`) and runs `pm grant`
     */
    suspend fun pairAndEnableAvf(
        context: Context,
        pairHost: String,
        pairPort: Int,
        pairingCode: String,
        connectHost: String?,
        connectPort: Int?,
        onProgress: (String) -> Unit = {}
    ): AdbBridgeExecutionResult = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        val pairResult = pairWithDevice(context, pairHost, pairPort, pairingCode, onProgress)
        logs.addAll(pairResult.outputLog)

        if (!pairResult.success) {
            return@withContext pairResult.copy(outputLog = logs)
        }

        if (connectPort != null && connectPort in 1..65535) {
            val targetConnectHost = connectHost?.takeIf { it.isNotBlank() } ?: pairHost
            savePairingDetails(
                context = context,
                connectEndpoint = "$targetConnectHost:$connectPort",
                markPaired = true
            )
            onProgress("Paired! Connecting to Wireless Debugging $targetConnectHost:$connectPort...")
            logs.add("[BRIDGE] Pairing succeeded — waiting for adbd key sync, then connecting to $targetConnectHost:$connectPort...")
            // Give adbd a short moment to persist the newly-paired RSA key before TLS connect
            delay(450L)
            var connectResult = runLocalAdbCommand(context, targetConnectHost, connectPort, onProgress)
            if (!connectResult.success && targetConnectHost != "127.0.0.1") {
                logs.addAll(connectResult.outputLog)
                logs.add("[BRIDGE] Retrying Wireless ADB connect via 127.0.0.1:$connectPort...")
                delay(350L)
                connectResult = runLocalAdbCommand(context, "127.0.0.1", connectPort, onProgress)
            }
            logs.addAll(connectResult.outputLog)
            return@withContext connectResult.copy(
                outputLog = logs,
                pairedSuccessfully = true
            )
        }

        return@withContext AdbBridgeExecutionResult(
            success = false,
            method = "WIRELESS_PAIR_ONLY",
            message = "Paired successfully! Now enter the main Wireless Debugging 'IP address & Port' (NOT the pairing port) below and tap Connect & Grant.",
            outputLog = logs,
            pairedSuccessfully = true
        )
    }

    suspend fun executeOneTapGrant(
        context: Context,
        connectHost: String? = null,
        customPort: Int? = null,
        onProgress: (String) -> Unit = {}
    ): AdbBridgeExecutionResult = withContext(Dispatchers.IO) {
        val initialStatus = checkStatus(context)
        if (initialStatus.isFullyEnabled) {
            return@withContext AdbBridgeExecutionResult(
                success = true,
                method = "ALREADY_GRANTED",
                message = "AVF permissions are already granted and active on this device.",
                outputLog = listOf("[CHECK] MANAGE_VIRTUAL_MACHINE: GRANTED", "[CHECK] USE_CUSTOM_VIRTUAL_MACHINE: GRANTED")
            )
        }

        val logs = mutableListOf<String>()

        if (isRootAvailable()) {
            onProgress("Attempting grant via Superuser (su)...")
            logs.add("[ROOT] Root access detected. Executing su command...")
            val rootRes = grantViaRoot(context)
            logs.addAll(rootRes.outputLog)
            if (rootRes.success) {
                return@withContext rootRes.copy(outputLog = logs)
            } else {
                logs.add("[ROOT] su execution failed or denied by Superuser manager.")
            }
        } else {
            logs.add("[ROOT] Device is not rooted. Using Wireless / Local ADB...")
        }

        val targets = mutableListOf<Pair<String, Int>>()
        if (customPort != null && customPort in 1..65535) {
            val host = connectHost?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
            targets.add(host to customPort)
            if (host != "127.0.0.1") targets.add("127.0.0.1" to customPort)
        } else {
            val savedConnect = parseHostAndPort(getSavedPairingRecord(context).lastConnectEndpoint)
            if (savedConnect != null) {
                targets.add(savedConnect)
                if (savedConnect.first != "127.0.0.1") targets.add("127.0.0.1" to savedConnect.second)
            }
        }
        targets.add("127.0.0.1" to 5555)

        for ((host, port) in targets.distinct()) {
            onProgress("Connecting to ADB at $host:$port...")
            logs.add("[ADB] Testing $host:$port...")
            val adbRes = runLocalAdbCommand(context, host, port, onProgress)
            logs.addAll(adbRes.outputLog)
            if (adbRes.success) {
                return@withContext adbRes.copy(outputLog = logs)
            }
        }

        val finalStatus = checkStatus(context)
        if (finalStatus.isFullyEnabled) {
            AdbBridgeExecutionResult(
                success = true,
                method = "VERIFIED_ACTIVE",
                message = "AVF permissions verified granted!",
                outputLog = logs
            )
        } else {
            AdbBridgeExecutionResult(
                success = false,
                method = "FAILED",
                message = "Not yet paired or connected. Pair using the 6-digit Wireless Debugging code below, or run the ADB command from a PC.",
                outputLog = logs,
                commandExecuted = getFullAdbCommand(context)
            )
        }
    }

    suspend fun grantViaRoot(context: Context): AdbBridgeExecutionResult = withContext(Dispatchers.IO) {
        val cmd = getFullAdbCommand(context).replace("adb shell ", "")
        val logs = mutableListOf<String>()
        logs.add("[ROOT-CMD] su -c \"$cmd\"")

        try {
            val process = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()

            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exitCode = if (process.waitFor(8, TimeUnit.SECONDS)) process.exitValue() else -1
            if (output.isNotBlank()) {
                logs.add("[ROOT-OUTPUT] ${output.trim()}")
            }
            logs.add("[ROOT-EXIT] Exit code: $exitCode")

            val status = checkStatus(context)
            if (status.hasManageVirtualMachine) {
                AdbBridgeExecutionResult(
                    success = true,
                    method = "ROOT_SU",
                    message = "Successfully granted AVF permissions via Superuser (su)!",
                    outputLog = logs,
                    commandExecuted = cmd
                )
            } else {
                AdbBridgeExecutionResult(
                    success = false,
                    method = "ROOT_SU",
                    message = "Root command executed (code $exitCode) but MANAGE_VIRTUAL_MACHINE was not granted.",
                    outputLog = logs,
                    commandExecuted = cmd
                )
            }
        } catch (e: Exception) {
            logs.add("[ROOT-ERROR] ${e.message}")
            AdbBridgeExecutionResult(
                success = false,
                method = "ROOT_SU",
                message = "Root execution failed: ${e.message}",
                outputLog = logs,
                commandExecuted = cmd
            )
        }
    }

    /**
     * Connects to an Android ADB daemon (`_adb-tls-connect._tcp` via `A_STLS` TLS 1.3 upgrade OR
     * legacy TCP `5555` with `A_AUTH` RSA challenge-response) and runs `pm grant`.
     */
    suspend fun runLocalAdbCommand(
        context: Context,
        host: String,
        port: Int,
        onProgress: (String) -> Unit = {}
    ): AdbBridgeExecutionResult = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        val pkg = context.packageName
        val cmd = "pm grant $pkg $PERMISSION_MANAGE_VM 2>&1; pm grant $pkg $PERMISSION_CUSTOM_VM 2>&1; settings put global settings_enable_monitor_phantom_procs false 2>&1"

        var rawSocket: Socket? = null
        var tlsSocket: SSLSocket? = null
        var usedTls = false
        try {
            rawSocket = Socket()
            rawSocket.connect(InetSocketAddress(host, port), 3000)
            rawSocket.soTimeout = 7000
            logs.add("[ADB] Connected to $host:$port. Initiating ADB handshake...")

            var input: InputStream = rawSocket.getInputStream()
            var output: OutputStream = rawSocket.getOutputStream()
            val keyPair = getOrCreateAdbKeyPair(context)

            val banner = "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,apex,abb,fixed_push_symlink_timestamp,abb_exec,remount_shell,track_app,sendrecv_v2,sendrecv_v2_brotli,sendrecv_v2_lz4,sendrecv_v2_zstd,sendrecv_v2_dry_run_send\u0000"
                .toByteArray(Charsets.UTF_8)
            writeAdbMessage(output, A_CNXN, A_VERSION, MAX_PAYLOAD, banner)
            logs.add("[ADB-TX] Sent CNXN (maxPayload=$MAX_PAYLOAD)")

            var authAttempts = 0
            var connected = false

            while (authAttempts < 5) {
                val resp = readAdbMessage(input)
                logs.add("[ADB-RX] Received ${adbCommandName(resp.command)} (arg0=0x${Integer.toHexString(resp.arg0)}, len=${resp.data.size})")

                when (resp.command) {
                    A_CNXN -> {
                        logs.add("[ADB-AUTH] Authenticated! (${String(resp.data).trim().take(80)})")
                        connected = true
                        break
                    }
                    A_STLS -> {
                        onProgress("Upgrading Wireless ADB to TLS 1.3...")
                        logs.add("[TLS] Server requested STLS upgrade — switching to TLS 1.3 with paired client certificate...")
                        writeAdbMessage(output, A_STLS, A_STLS_VERSION, 0, ByteArray(0))
                        val sslContext = createAdbSslContext(keyPair)
                        tlsSocket = (sslContext.socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket).apply {
                            enabledProtocols = supportedProtocols.filter { it == "TLSv1.3" }.toTypedArray()
                                .ifEmpty { supportedProtocols }
                            useClientMode = true
                        }
                        tlsSocket.startHandshake()
                        usedTls = true
                        input = tlsSocket.inputStream
                        output = tlsSocket.outputStream
                        logs.add("[TLS] Wireless ADB TLS 1.3 established (${tlsSocket.session.protocol})!")
                        authAttempts++
                    }
                    A_AUTH -> {
                        authAttempts++
                        val authType = resp.arg0
                        if (authType == ADB_AUTH_TOKEN && authAttempts == 1) {
                            val signed = signToken(keyPair.private, resp.data)
                            writeAdbMessage(output, A_AUTH, ADB_AUTH_SIGNATURE, 0, signed)
                            logs.add("[ADB-TX] Sent AUTH signature (${signed.size} bytes)")
                        } else {
                            val pubKeyData = encodeAdbPublicKey(keyPair.public as RSAPublicKey)
                            writeAdbMessage(output, A_AUTH, ADB_AUTH_RSAPUBLICKEY, 0, pubKeyData)
                            logs.add("[ADB-TX] Sent AUTH RSAPUBLICKEY — tap 'Allow' on device prompt if shown.")
                        }
                    }
                    else -> {
                        logs.add("[ADB-WARN] Unexpected command 0x${Integer.toHexString(resp.command)} during handshake.")
                        break
                    }
                }
            }

            if (!connected) {
                logs.add("[ADB-ERR] Handshake did not complete. Pair this device first if using Wireless Debugging.")
                return@withContext AdbBridgeExecutionResult(
                    success = false,
                    method = if (usedTls) "WIRELESS_ADB_TLS" else "LOCAL_ADB_LOOPBACK",
                    message = "ADB authentication was not accepted. Complete Step 1 (Pair with 6-digit code) first, or tap 'Allow' on the debugging prompt.",
                    outputLog = logs
                )
            }

            // Persist the verified Wireless ADB connect endpoint & paired status
            savePairingDetails(
                context = context,
                connectEndpoint = "$host:$port",
                markPaired = usedTls
            )

            onProgress("Granting MANAGE_VIRTUAL_MACHINE via ADB shell...")
            val localStreamId = 1
            val shellPayload = "shell:$cmd\u0000".toByteArray(Charsets.UTF_8)
            writeAdbMessage(output, A_OPEN, localStreamId, 0, shellPayload)
            logs.add("[ADB-TX] OPEN shell:pm grant ... MANAGE_VIRTUAL_MACHINE")

            val streamOutput = ByteArrayOutputStream()
            var streamClosed = false

            while (!streamClosed) {
                val streamMsg = runCatching { readAdbMessage(input) }.getOrNull() ?: break
                when (streamMsg.command) {
                    A_OKAY -> {
                        logs.add("[ADB-RX] Shell stream ready (remoteId=${streamMsg.arg0})")
                    }
                    A_WRTE -> {
                        streamOutput.write(streamMsg.data)
                        writeAdbMessage(output, A_OKAY, localStreamId, streamMsg.arg0, ByteArray(0))
                    }
                    A_CLSE -> {
                        logs.add("[ADB-RX] Shell command completed.")
                        streamClosed = true
                    }
                }
            }

            val cmdOutStr = streamOutput.toString("UTF-8").trim()
            if (cmdOutStr.isNotEmpty()) {
                logs.add("[ADB-OUTPUT] $cmdOutStr")
            }

            delay(250L)
            val status = checkStatus(context)
            logs.add("[CHECK] MANAGE_VIRTUAL_MACHINE=${if (status.hasManageVirtualMachine) "GRANTED" else "DENIED"}, USE_CUSTOM_VIRTUAL_MACHINE=${if (status.hasUseCustomVirtualMachine) "GRANTED" else "DENIED"}")
            if (status.hasManageVirtualMachine) {
                logs.add("[GRANTED] MANAGE_VIRTUAL_MACHINE verified GRANTED!")
                AdbBridgeExecutionResult(
                    success = true,
                    method = if (usedTls) "WIRELESS_ADB_TLS" else "LOCAL_ADB_LOOPBACK",
                    message = "AVF permissions granted via ${if (usedTls) "Wireless ADB TLS 1.3" else "Local ADB"}!",
                    outputLog = logs,
                    commandExecuted = cmd
                )
            } else {
                logs.add("[ADB-WARN] Shell exited, but MANAGE_VIRTUAL_MACHINE is still denied on this ROM.")
                AdbBridgeExecutionResult(
                    success = false,
                    method = if (usedTls) "WIRELESS_ADB_TLS" else "LOCAL_ADB_LOOPBACK",
                    message = if (cmdOutStr.isNotBlank()) "ADB returned: $cmdOutStr" else "Command ran via ADB, but Android did not grant MANAGE_VIRTUAL_MACHINE (device firmware may restrict it to system apps).",
                    outputLog = logs,
                    commandExecuted = cmd
                )
            }
        } catch (e: Exception) {
            val hint = if (e.message?.contains("reset", ignoreCase = true) == true) {
                "Connection reset — if this is the Pairing Port from 'Pair with device', enter it in Step 1 (Pair) with the 6-digit code instead of Connect!"
            } else {
                "Connection to $host:$port failed: ${e.message}"
            }
            logs.add("[ADB-ERROR] ${e.javaClass.simpleName}: $hint")
            AdbBridgeExecutionResult(
                success = false,
                method = if (usedTls) "WIRELESS_ADB_TLS" else "LOCAL_ADB_LOOPBACK",
                message = hint,
                outputLog = logs,
                commandExecuted = cmd
            )
        } finally {
            runCatching { tlsSocket?.close() }
            runCatching { rawSocket?.close() }
        }
    }

    data class AdbShellCommandResult(
        val success: Boolean,
        val output: String,
        val endpoint: String? = null,
        val method: String = "NONE",
        val error: String? = null
    )

    data class AdbAvfProbeResult(
        val adbConnected: Boolean,
        val endpoint: String? = null,
        val vmInfoOutput: String = "",
        val supportsNonProtectedVm: Boolean = false,
        val supportsProtectedVm: Boolean = false,
        val apexVmAvailable: Boolean = false,
        val hypervisorVersion: String = "",
        val error: String? = null
    )

    /**
     * Live interactive ADB shell stream over authenticated Wireless ADB TLS 1.3 (or local loopback ADB).
     * Streams stdout/stderr chunks continuously and supports bidirectional keyboard/serial input + clean stop.
     */
    class InteractiveAdbShellSession internal constructor(
        val endpoint: String,
        val method: String,
        private val rawSocket: Socket,
        private val tlsSocket: SSLSocket?,
        private val outputStream: OutputStream,
        private val localStreamId: Int,
        @Volatile private var remoteStreamId: Int,
        private val writeLock: Any
    ) {
        @Volatile
        private var closed: Boolean = false

        val isOpen: Boolean
            get() = !closed && !rawSocket.isClosed

        internal fun updateRemoteStreamId(id: Int) {
            remoteStreamId = id
        }

        fun sendInput(text: String): Boolean {
            if (closed || remoteStreamId == 0) return false
            return runCatching {
                val bytes = text.toByteArray(Charsets.UTF_8)
                synchronized(writeLock) {
                    writeAdbMessage(outputStream, A_WRTE, localStreamId, remoteStreamId, bytes)
                }
                true
            }.getOrDefault(false)
        }

        fun stop() {
            if (closed) return
            closed = true
            runCatching {
                if (remoteStreamId != 0) {
                    synchronized(writeLock) {
                        // Send Ctrl-C (ETX) then close the ADB shell stream cleanly
                        writeAdbMessage(outputStream, A_WRTE, localStreamId, remoteStreamId, byteArrayOf(0x03))
                        writeAdbMessage(outputStream, A_CLSE, localStreamId, remoteStreamId, ByteArray(0))
                    }
                }
            }
            runCatching { tlsSocket?.close() }
            runCatching { rawSocket.close() }
        }
    }

    /**
     * Resolves candidate Wireless/Local ADB connect endpoints in priority order:
     * 1. Currently discovered mDNS `_adb-tls-connect._tcp.` endpoint
     * 2. Persisted last verified Wireless ADB connect endpoint from SharedPreferences
     * 3. Loopback `127.0.0.1` variant of those ports + legacy `127.0.0.1:5555`
     */
    fun resolveAvailableAdbEndpoints(context: Context): List<Pair<String, Int>> {
        val targets = mutableListOf<Pair<String, Int>>()
        _livePairingState.value.discoveredConnect?.let { disc ->
            if (disc.port in 1..65535) {
                targets.add(disc.host to disc.port)
                if (disc.host != "127.0.0.1") targets.add("127.0.0.1" to disc.port)
            }
        }
        val savedConnect = parseHostAndPort(getSavedPairingRecord(context).lastConnectEndpoint)
        if (savedConnect != null) {
            targets.add(savedConnect)
            if (savedConnect.first != "127.0.0.1") targets.add("127.0.0.1" to savedConnect.second)
        }
        targets.add("127.0.0.1" to 5555)
        return targets.distinct()
    }

    private data class AuthenticatedAdbChannel(
        val rawSocket: Socket,
        val tlsSocket: SSLSocket?,
        val input: InputStream,
        val output: OutputStream,
        val usedTls: Boolean,
        val endpoint: String
    )

    private fun openAuthenticatedAdbChannel(
        context: Context,
        host: String,
        port: Int,
        soTimeoutMs: Int = 8000,
        connectTimeoutMs: Int = 3000
    ): AuthenticatedAdbChannel {
        val rawSocket = Socket()
        var tlsSocket: SSLSocket? = null
        var usedTls = false
        try {
            rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs.coerceIn(100, 8000))
            rawSocket.soTimeout = soTimeoutMs.coerceIn(100, 30000)

            var input: InputStream = rawSocket.getInputStream()
            var output: OutputStream = rawSocket.getOutputStream()
            val keyPair = getOrCreateAdbKeyPair(context)

            val banner = "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,apex,abb,fixed_push_symlink_timestamp,abb_exec,remount_shell,track_app\u0000"
                .toByteArray(Charsets.UTF_8)
            writeAdbMessage(output, A_CNXN, A_VERSION, MAX_PAYLOAD, banner)

            var authAttempts = 0
            var connected = false
            while (authAttempts < 5) {
                val resp = readAdbMessage(input)
                when (resp.command) {
                    A_CNXN -> {
                        connected = true
                        break
                    }
                    A_STLS -> {
                        writeAdbMessage(output, A_STLS, A_STLS_VERSION, 0, ByteArray(0))
                        val sslContext = createAdbSslContext(keyPair)
                        tlsSocket = (sslContext.socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket).apply {
                            enabledProtocols = supportedProtocols.filter { it == "TLSv1.3" }.toTypedArray()
                                .ifEmpty { supportedProtocols }
                            useClientMode = true
                        }
                        tlsSocket.startHandshake()
                        usedTls = true
                        input = tlsSocket.inputStream
                        output = tlsSocket.outputStream
                        authAttempts++
                    }
                    A_AUTH -> {
                        authAttempts++
                        if (resp.arg0 == ADB_AUTH_TOKEN && authAttempts == 1) {
                            val signed = signToken(keyPair.private, resp.data)
                            writeAdbMessage(output, A_AUTH, ADB_AUTH_SIGNATURE, 0, signed)
                        } else {
                            val pubKeyData = encodeAdbPublicKey(keyPair.public as RSAPublicKey)
                            writeAdbMessage(output, A_AUTH, ADB_AUTH_RSAPUBLICKEY, 0, pubKeyData)
                        }
                    }
                    else -> break
                }
            }

            if (!connected) {
                throw IllegalStateException("ADB authentication failed on $host:$port")
            }

            savePairingDetails(
                context = context,
                connectEndpoint = "$host:$port",
                markPaired = usedTls
            )

            return AuthenticatedAdbChannel(
                rawSocket = rawSocket,
                tlsSocket = tlsSocket,
                input = input,
                output = output,
                usedTls = usedTls,
                endpoint = "$host:$port"
            )
        } catch (e: Exception) {
            runCatching { tlsSocket?.close() }
            runCatching { rawSocket.close() }
            throw e
        }
    }

    /**
     * Executes an arbitrary shell command via root (`su`) or the paired Wireless/Local ADB daemon
     * and returns its full stdout/stderr output.
     */
    suspend fun executeShellCommand(
        context: Context,
        shellCmd: String,
        timeoutMs: Int = 8000,
        connectTimeoutMs: Int = 3000
    ): AdbShellCommandResult = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        val deadlineNs = System.nanoTime() + timeoutMs.coerceAtLeast(200).toLong() * 1_000_000L
        for ((host, port) in resolveAvailableAdbEndpoints(context)) {
            val remainingMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt()
            if (remainingMs < 120) break
            val epConnectTimeoutMs = minOf(connectTimeoutMs.coerceAtLeast(150), remainingMs)
            val epSoTimeoutMs = minOf(timeoutMs.coerceAtLeast(200), remainingMs)
            var channel: AuthenticatedAdbChannel? = null
            try {
                channel = openAuthenticatedAdbChannel(
                    context = context,
                    host = host,
                    port = port,
                    soTimeoutMs = epSoTimeoutMs,
                    connectTimeoutMs = epConnectTimeoutMs
                )
                val localStreamId = 1
                val payload = "shell:$shellCmd\u0000".toByteArray(Charsets.UTF_8)
                writeAdbMessage(channel.output, A_OPEN, localStreamId, 0, payload)

                val outBuf = ByteArrayOutputStream()
                var streamClosed = false
                while (!streamClosed) {
                    val msg = runCatching { readAdbMessage(channel.input) }.getOrNull() ?: break
                    when (msg.command) {
                        A_OKAY -> Unit
                        A_WRTE -> {
                            outBuf.write(msg.data)
                            writeAdbMessage(channel.output, A_OKAY, localStreamId, msg.arg0, ByteArray(0))
                        }
                        A_CLSE -> {
                            streamClosed = true
                        }
                    }
                }
                return@withContext AdbShellCommandResult(
                    success = true,
                    output = outBuf.toString("UTF-8").trim(),
                    endpoint = channel.endpoint,
                    method = if (channel.usedTls) "WIRELESS_ADB_TLS" else "LOCAL_ADB_LOOPBACK"
                )
            } catch (e: Exception) {
                errors.add("$host:$port (${e.message ?: e.javaClass.simpleName})")
            } finally {
                runCatching { channel?.tlsSocket?.close() }
                runCatching { channel?.rawSocket?.close() }
            }
        }

        if (isRootAvailable()) {
            val rootOut = runCatching {
                val p = ProcessBuilder("su", "-c", shellCmd).redirectErrorStream(true).start()
                val text = p.inputStream.bufferedReader().use { it.readText() }.trim()
                p.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                text
            }
            if (rootOut.isSuccess) {
                return@withContext AdbShellCommandResult(
                    success = true,
                    output = rootOut.getOrDefault(""),
                    endpoint = "su",
                    method = "ROOT_SU"
                )
            }
        }

        AdbShellCommandResult(
            success = false,
            output = "",
            endpoint = null,
            method = "NONE",
            error = "Could not reach Wireless ADB (${errors.take(2).joinToString("; ")}). Ensure Wireless Debugging is ON and paired."
        )
    }

    internal data class ParsedAdbVmInfo(
        val supportsNonProtectedVm: Boolean,
        val supportsProtectedVm: Boolean,
        val hypervisorVersion: String,
        val availableOsList: List<String>
    )

    internal fun parseAdbVmInfoOutput(out: String): ParsedAdbVmInfo {
        val low = out.lowercase()
        val lines = low.lines().map { it.trim() }
        val onlyProtectedLine = low.contains("only protected vms are supported") ||
            low.contains("non-protected vms are not supported")
        val vmPropTrue = lines.any { it == "vm_supported=1" || it == "vm_supported=true" }
        val pvmPropTrue = lines.any { it == "pvm_supported=1" || it == "pvm_supported=true" }
        val nonProtectedText = (low.contains("non-protected vms are supported") ||
            low.contains("non-protected vm and protected vm") ||
            (low.contains("capability") && low.contains("non_protected")))
        val nonProtected = !onlyProtectedLine && (nonProtectedText || vmPropTrue)
        val protectedSupported = onlyProtectedLine ||
            (low.contains("protected vm") && !low.contains("protected vms are not supported")) ||
            pvmPropTrue

        val versionLine = out.lines()
            .firstOrNull { it.trim().startsWith("version=") }
            ?.substringAfter("version=")
            ?.trim()
            .orEmpty()
        val osListMatch = Regex("""Available OS list:\s*\[([^\]]*)]""", RegexOption.IGNORE_CASE)
            .find(out)
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()
        val osList = osListMatch.split(",")
            .map { it.trim().trim('"', '\'') }
            .filter { it.isNotEmpty() }

        return ParsedAdbVmInfo(
            supportsNonProtectedVm = nonProtected,
            supportsProtectedVm = protectedSupported,
            hypervisorVersion = versionLine,
            availableOsList = osList
        )
    }

    /**
     * Queries live AVF / pKVM / Gunyah capabilities via Wireless ADB (`/apex/com.android.virt/bin/vm info`
     * and hypervisor system properties).
     */
    suspend fun probeAvfViaAdb(context: Context): AdbAvfProbeResult = withContext(Dispatchers.IO) {
        val probeCmd = buildString {
            append("echo '=== VM_INFO ==='; ")
            append("if [ -x /apex/com.android.virt/bin/vm ]; then /apex/com.android.virt/bin/vm info 2>&1; else echo 'MISSING_APEX_VM'; fi; ")
            append("echo '=== PROPS ==='; ")
            append("echo version=$(getprop ro.boot.hypervisor.version); ")
            append("echo vm_supported=$(getprop ro.boot.hypervisor.vm.supported); ")
            append("echo pvm_supported=$(getprop ro.boot.hypervisor.protected_vm.supported); ")
            append("ls -la /dev/kvm /dev/gunyah /apex/com.android.virt/bin/ 2>&1")
        }
        val res = executeShellCommand(context, probeCmd, timeoutMs = 8000)
        if (!res.success) {
            return@withContext AdbAvfProbeResult(
                adbConnected = false,
                error = res.error
            )
        }
        val out = res.output
        val low = out.lowercase()
        val parsed = parseAdbVmInfoOutput(out)
        val apexAvailable = !out.contains("MISSING_APEX_VM") &&
            (low.contains("/apex/com.android.virt/bin/vm") || low.contains("virtualization") || low.contains("available os list") || File("/apex/com.android.virt/bin/vm").exists())

        AdbAvfProbeResult(
            adbConnected = true,
            endpoint = res.endpoint,
            vmInfoOutput = out,
            supportsNonProtectedVm = parsed.supportsNonProtectedVm,
            supportsProtectedVm = parsed.supportsProtectedVm,
            apexVmAvailable = apexAvailable,
            hypervisorVersion = parsed.hypervisorVersion
        )
    }

    data class AdbPerfBoostResult(
        val appliedAny: Boolean,
        val fixedPerfModeEnabled: Boolean,
        val standbyBucketActive: Boolean,
        val tasksetApplied: Boolean,
        val reniceApplied: Boolean,
        val discoveredCrosvmPid: Int? = null,
        val endpoint: String? = null,
        val summary: String = ""
    )

    @Volatile
    private var fixedPerfModeActive = false

    /**
     * Applies verified Wireless ADB host performance boosts while a VM is active:
     * - Enables Power HAL Fixed Performance Mode (`cmd power set-fixed-performance-mode-enabled true`)
     * - Pins the app standby bucket to `active` + Doze allowlist
     * - Relaxes Android Phantom Process limits (`settings_enable_monitor_phantom_procs=false`)
     * - Applies `taskset -ap` and a fallback `renice` ladder to the live QEMU or `crosvm` PID
     */
    suspend fun applyLiveVmPerformanceBoost(
        context: Context,
        targetPid: Int?,
        cpuMaskHex: String,
        findCrosvmPidIfNull: Boolean = false
    ): AdbPerfBoostResult = withContext(Dispatchers.IO) {
        val pkg = context.packageName.replace("'", "")
        val safeMask = cpuMaskHex.trim().let { raw ->
            if (raw.matches(Regex("^(0[xX])?[0-9a-fA-F]+$"))) raw else "0xff"
        }
        val cmd = buildString {
            append("if cmd power set-fixed-performance-mode-enabled true >/dev/null 2>&1; then echo PERF_OK; fi; ")
            append("if am set-standby-bucket '$pkg' active >/dev/null 2>&1; then echo BUCKET_OK; fi; ")
            append("(cmd deviceidle whitelist +'$pkg' >/dev/null 2>&1 || dumpsys deviceidle whitelist +'$pkg' >/dev/null 2>&1); ")
            append("settings put global settings_enable_monitor_phantom_procs false >/dev/null 2>&1; ")
            append("device_config put activity_manager max_phantom_processes 2147483647 >/dev/null 2>&1; ")
            if (targetPid != null && targetPid > 0) {
                append("TARGET_PID=$targetPid; ")
            } else if (findCrosvmPidIfNull) {
                append("TARGET_PID=$(pidof crosvm 2>/dev/null | awk '{print $1}'); ")
                append("if [ -z \"\$TARGET_PID\" ]; then TARGET_PID=$(pgrep -f 'crosvm' 2>/dev/null | head -n1); fi; ")
                append("if [ -n \"\$TARGET_PID\" ]; then echo CROSVM_PID=\$TARGET_PID; fi; ")
            } else {
                append("TARGET_PID=''; ")
            }
            append("if [ -n \"\$TARGET_PID\" ]; then ")
            append("if taskset -ap $safeMask \$TARGET_PID >/dev/null 2>&1; then echo PIN_OK; fi; ")
            append("NICE_SET=0; ")
            append("for tid in /proc/\$TARGET_PID/task/*; do ")
            append("t=\${tid##*/}; ")
            append("for lvl in -12 -8 -4; do if renice -n \$lvl -p \$t >/dev/null 2>&1; then NICE_SET=1; break; fi; done; ")
            append("done; ")
            append("if [ \"\$NICE_SET\" = \"1\" ] || renice -n -8 -p \$TARGET_PID >/dev/null 2>&1; then echo NICE_OK; fi; ")
            append("fi")
        }
        val res = executeShellCommand(context, cmd, timeoutMs = 4500)
        if (!res.success) {
            return@withContext AdbPerfBoostResult(
                appliedAny = false,
                fixedPerfModeEnabled = false,
                standbyBucketActive = false,
                tasksetApplied = false,
                reniceApplied = false
            )
        }
        val lines = res.output.lines().map { it.trim() }
        val perfOk = lines.any { it == "PERF_OK" }
        val bucketOk = lines.any { it == "BUCKET_OK" }
        val pinOk = lines.any { it == "PIN_OK" }
        val niceOk = lines.any { it == "NICE_OK" }
        val crosvmPid = lines.firstOrNull { it.startsWith("CROSVM_PID=") }
            ?.substringAfter("CROSVM_PID=")
            ?.trim()
            ?.toIntOrNull()
        if (perfOk) {
            fixedPerfModeActive = true
        }
        val appliedAny = perfOk || bucketOk || pinOk || niceOk
        val parts = buildList {
            if (perfOk) add("PowerHAL FixedPerf=ON")
            if (bucketOk) add("StandbyBucket=ACTIVE")
            if (pinOk) add("taskset=$safeMask")
            if (niceOk) add("renice=BOOSTED")
            if (crosvmPid != null) add("crosvmPID=$crosvmPid")
        }
        val summary = if (parts.isNotEmpty()) {
            "Wireless ADB (${res.endpoint ?: res.method}) applied: ${parts.joinToString(", ")}"
        } else {
            "Wireless ADB (${res.endpoint ?: res.method}) connected; ROM rejected elevated scheduler flags"
        }
        AdbPerfBoostResult(
            appliedAny = appliedAny,
            fixedPerfModeEnabled = perfOk,
            standbyBucketActive = bucketOk,
            tasksetApplied = pinOk,
            reniceApplied = niceOk,
            discoveredCrosvmPid = crosvmPid,
            endpoint = res.endpoint,
            summary = summary
        )
    }

    /**
     * Restores Android Power HAL Fixed Performance Mode to normal when a VM exits.
     */
    suspend fun restorePerformanceModeAfterVmExit(context: Context) = withContext(Dispatchers.IO) {
        if (!fixedPerfModeActive) return@withContext
        fixedPerfModeActive = false
        runCatching {
            executeShellCommand(
                context,
                "cmd power set-fixed-performance-mode-enabled false >/dev/null 2>&1",
                timeoutMs = 2500
            )
        }
    }

    data class AdbRamReclaimResult(
        val adbExecuted: Boolean,
        val killAllRan: Boolean = false,
        val trimmedPackages: Int = 0,
        val endpoint: String? = null,
        val summary: String = ""
    )

    /**
     * Runs Android's built-in non-destructive memory reclaim over Wireless ADB (`am kill-all` +
     * `am send-trim-memory <pkg> COMPLETE` on explicitly safe non-system cached packages ONLY).
     *
     * Hard safety guarantees:
     * - NEVER runs `am force-stop`
     * - NEVER disables or modifies `lmkd`
     * - NEVER touches any package in [protectedPackages] or any `android`/`system`/`com.android.*` prefix
     * - Hard wall-clock timeout <= 1500 ms so VM launch is NEVER blocked when ADB is unavailable
     */
    suspend fun reclaimBackgroundRamSafely(
        context: Context,
        candidateNonSystemPackages: List<String>,
        protectedPackages: Set<String>,
        timeoutMs: Long = 1400L
    ): AdbRamReclaimResult = withContext(Dispatchers.IO) {
        val clampedTimeout = timeoutMs.coerceIn(300L, 1500L)
        val pkgRegex = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")
        val safePackages = candidateNonSystemPackages
            .asSequence()
            .map { it.trim() }
            .filter { pkg ->
                pkg.isNotEmpty() &&
                    pkgRegex.matches(pkg) &&
                    pkg !in protectedPackages &&
                    !PreLaunchRamReclaimEngine.isPackageProtected(pkg, context.packageName)
            }
            .distinct()
            .take(12)
            .toList()

        val cmd = buildString {
            append("if am kill-all >/dev/null 2>&1; then echo KILLALL_OK; fi; ")
            append("TRIM_CNT=0; ")
            for (pkg in safePackages) {
                append("if am send-trim-memory '$pkg' COMPLETE >/dev/null 2>&1; then TRIM_CNT=\$((TRIM_CNT+1)); fi; ")
            }
            append("echo TRIM_CNT=\$TRIM_CNT")
        }

        val res = runCatching {
            executeShellCommand(
                context = context,
                shellCmd = cmd,
                timeoutMs = clampedTimeout.toInt(),
                connectTimeoutMs = 350
            )
        }.getOrNull() ?: return@withContext AdbRamReclaimResult(
            adbExecuted = false,
            summary = "Wireless ADB unavailable or timed out after ${clampedTimeout}ms"
        )

        if (!res.success) {
            return@withContext AdbRamReclaimResult(
                adbExecuted = false,
                endpoint = res.endpoint,
                summary = res.error ?: "Wireless ADB reclaim skipped"
            )
        }
        val lines = res.output.lines().map { it.trim() }
        val killAllOk = lines.any { it == "KILLALL_OK" }
        val trimmed = lines.firstOrNull { it.startsWith("TRIM_CNT=") }
            ?.substringAfter("TRIM_CNT=")
            ?.toIntOrNull()
            ?: 0
        AdbRamReclaimResult(
            adbExecuted = true,
            killAllRan = killAllOk,
            trimmedPackages = trimmed,
            endpoint = res.endpoint,
            summary = "am kill-all=${if (killAllOk) "ok" else "skip"}, send-trim-memory=$trimmed"
        )
    }

    data class AdbFilePushResult(
        val success: Boolean,
        val remotePath: String,
        val skippedAlreadyPresent: Boolean = false,
        val bytesTransferred: Long = 0L,
        val error: String? = null
    )

    /**
     * Pushes a local app-sandbox file into an ADB-readable path (such as `/data/local/tmp/snapvm_avf/...`)
     * using ADB's native `sync:SEND` binary protocol so `/apex/com.android.virt/bin/vm run` (UID 2000)
     * never fails with `Permission denied (os error 13)` on `app_data_file` directories.
     */
    suspend fun pushFileViaAdbSync(
        context: Context,
        localFile: File,
        remotePath: String,
        maxBytesAllowed: Long = 256L * 1024L * 1024L
    ): AdbFilePushResult = withContext(Dispatchers.IO) {
        if (!localFile.exists() || !localFile.canRead()) {
            return@withContext AdbFilePushResult(false, remotePath, error = "Local file unreadable: ${localFile.absolutePath}")
        }
        val localSize = localFile.length()
        if (localSize > maxBytesAllowed) {
            return@withContext AdbFilePushResult(
                false,
                remotePath,
                error = "File too large for ADB staging (${localSize / (1024 * 1024)} MB > ${maxBytesAllowed / (1024 * 1024)} MB)"
            )
        }

        val remoteDir = remotePath.substringBeforeLast('/', "")
        val quotedRemoteDir = shellSingleQuote(remoteDir)
        val quotedRemotePath = shellSingleQuote(remotePath)
        if (remoteDir.isNotEmpty()) {
            val checkRes = executeShellCommand(
                context,
                "mkdir -p $quotedRemoteDir && chmod 755 $quotedRemoteDir && if [ -f $quotedRemotePath ]; then stat -c %s $quotedRemotePath 2>/dev/null || wc -c < $quotedRemotePath; fi",
                timeoutMs = 6000
            )
            if (checkRes.success) {
                val remoteSize = checkRes.output.trim().lines().lastOrNull()?.trim()?.toLongOrNull()
                if (remoteSize != null && remoteSize == localSize && localSize > 0L) {
                    executeShellCommand(context, "chmod 644 $quotedRemotePath 2>/dev/null", timeoutMs = 3000)
                    return@withContext AdbFilePushResult(
                        success = true,
                        remotePath = remotePath,
                        skippedAlreadyPresent = true,
                        bytesTransferred = 0L
                    )
                }
            }
        }

        val errors = mutableListOf<String>()
        for ((host, port) in resolveAvailableAdbEndpoints(context)) {
            var channel: AuthenticatedAdbChannel? = null
            try {
                channel = openAuthenticatedAdbChannel(context, host, port, soTimeoutMs = 30000)
                val localStreamId = 3
                writeAdbMessage(channel.output, A_OPEN, localStreamId, 0, "sync:\u0000".toByteArray(Charsets.UTF_8))

                var remoteStreamId = 0
                while (true) {
                    val msg = readAdbMessage(channel.input)
                    when (msg.command) {
                        A_OKAY -> {
                            remoteStreamId = msg.arg0
                            break
                        }
                        A_CLSE -> throw IllegalStateException("ADB daemon rejected sync service")
                    }
                }
                if (remoteStreamId == 0) {
                    throw IllegalStateException("Invalid ADB remote stream id for sync")
                }

                val syncPayload = ByteArrayOutputStream(128 * 1024)
                val remoteSpec = "$remotePath,0644".toByteArray(Charsets.UTF_8)
                val sendHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                sendHeader.put("SEND".toByteArray(Charsets.US_ASCII))
                sendHeader.putInt(remoteSpec.size)
                syncPayload.write(sendHeader.array())
                syncPayload.write(remoteSpec)

                suspend fun flushPayloadToAdb() {
                    if (syncPayload.size() == 0) return
                    val bytes = syncPayload.toByteArray()
                    syncPayload.reset()
                    var offset = 0
                    val maxWrite = 256 * 1024
                    while (offset < bytes.size) {
                        val sliceLen = minOf(maxWrite, bytes.size - offset)
                        val chunk = bytes.copyOfRange(offset, offset + sliceLen)
                        writeAdbMessage(channel.output, A_WRTE, localStreamId, remoteStreamId, chunk)
                        offset += sliceLen
                        // Drain A_OKAY acknowledgement from adbd
                        while (true) {
                            val ack = readAdbMessage(channel.input)
                            if (ack.command == A_OKAY) break
                            if (ack.command == A_CLSE) throw IllegalStateException("ADB sync stream closed mid-transfer")
                        }
                    }
                }

                val chunkBuf = ByteArray(64 * 1024)
                var totalSent = 0L
                localFile.inputStream().buffered().use { fis ->
                    while (true) {
                        val read = fis.read(chunkBuf)
                        if (read <= 0) break
                        val dataHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                        dataHdr.put("DATA".toByteArray(Charsets.US_ASCII))
                        dataHdr.putInt(read)
                        syncPayload.write(dataHdr.array())
                        syncPayload.write(chunkBuf, 0, read)
                        totalSent += read
                        if (syncPayload.size() >= 192 * 1024) {
                            flushPayloadToAdb()
                        }
                    }
                }

                val mtimeSec = (localFile.lastModified() / 1000L).toInt()
                val doneHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                doneHdr.put("DONE".toByteArray(Charsets.US_ASCII))
                doneHdr.putInt(mtimeSec)
                syncPayload.write(doneHdr.array())
                flushPayloadToAdb()

                // Read sync OKAY / FAIL response + send QUIT
                val syncRespBuf = ByteArrayOutputStream()
                while (syncRespBuf.size() < 8) {
                    val msg = readAdbMessage(channel.input)
                    if (msg.command == A_WRTE) {
                        syncRespBuf.write(msg.data)
                        writeAdbMessage(channel.output, A_OKAY, localStreamId, msg.arg0, ByteArray(0))
                    } else if (msg.command == A_CLSE) {
                        break
                    }
                }
                val respBytes = syncRespBuf.toByteArray()
                val statusTag = if (respBytes.size >= 4) String(respBytes, 0, 4, Charsets.US_ASCII) else ""
                if (statusTag == "FAIL") {
                    val failMsg = if (respBytes.size > 8) String(respBytes, 8, respBytes.size - 8, Charsets.UTF_8) else "sync FAIL"
                    throw IllegalStateException("ADB sync FAIL: $failMsg")
                }

                val quitHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                quitHdr.put("QUIT".toByteArray(Charsets.US_ASCII))
                quitHdr.putInt(0)
                runCatching {
                    writeAdbMessage(channel.output, A_WRTE, localStreamId, remoteStreamId, quitHdr.array())
                    writeAdbMessage(channel.output, A_CLSE, localStreamId, remoteStreamId, ByteArray(0))
                }
                executeShellCommand(context, "chmod 644 $quotedRemotePath 2>/dev/null", timeoutMs = 3000)
                return@withContext AdbFilePushResult(
                    success = true,
                    remotePath = remotePath,
                    skippedAlreadyPresent = false,
                    bytesTransferred = totalSent
                )
            } catch (e: Exception) {
                errors.add("$host:$port (${e.message ?: e.javaClass.simpleName})")
            } finally {
                runCatching { channel?.tlsSocket?.close() }
                runCatching { channel?.rawSocket?.close() }
            }
        }
        AdbFilePushResult(
            success = false,
            remotePath = remotePath,
            error = "ADB file push failed: ${errors.take(2).joinToString("; ")}"
        )
    }

    /**
     * Opens a long-lived streaming ADB shell session (for executing `/apex/com.android.virt/bin/vm run ...`
     * or `crosvm` under ADB `shell` privileges), pumping real stdout/stderr asynchronously and supporting
     * interactive serial input and clean termination.
     */
    suspend fun startInteractiveAdbShell(
        context: Context,
        shellCmd: String,
        onOutputChunk: (String) -> Unit,
        onClosed: (String?) -> Unit
    ): Result<InteractiveAdbShellSession> = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        for ((host, port) in resolveAvailableAdbEndpoints(context)) {
            var channel: AuthenticatedAdbChannel? = null
            try {
                // Use 0 (infinite) read timeout once authenticated so live VM console stays open indefinitely
                channel = openAuthenticatedAdbChannel(context, host, port, soTimeoutMs = 8000)
                channel.rawSocket.soTimeout = 0
                channel.tlsSocket?.soTimeout = 0

                val localStreamId = 7
                val writeLock = Any()
                val openPayload = "shell:$shellCmd\u0000".toByteArray(Charsets.UTF_8)
                synchronized(writeLock) {
                    writeAdbMessage(channel.output, A_OPEN, localStreamId, 0, openPayload)
                }

                // Wait for initial A_OKAY (remote stream ID)
                val firstMsg = readAdbMessage(channel.input)
                if (firstMsg.command == A_CLSE) {
                    throw IllegalStateException("ADB daemon rejected shell stream immediately")
                }
                val initialRemoteId = if (firstMsg.command == A_OKAY || firstMsg.command == A_WRTE) firstMsg.arg0 else 0
                val session = InteractiveAdbShellSession(
                    endpoint = channel.endpoint,
                    method = if (channel.usedTls) "WIRELESS_ADB_TLS" else "LOCAL_ADB_LOOPBACK",
                    rawSocket = channel.rawSocket,
                    tlsSocket = channel.tlsSocket,
                    outputStream = channel.output,
                    localStreamId = localStreamId,
                    remoteStreamId = initialRemoteId,
                    writeLock = writeLock
                )
                if (firstMsg.command == A_WRTE && firstMsg.data.isNotEmpty()) {
                    onOutputChunk(String(firstMsg.data, Charsets.UTF_8))
                    synchronized(writeLock) {
                        writeAdbMessage(channel.output, A_OKAY, localStreamId, firstMsg.arg0, ByteArray(0))
                    }
                }

                val capturedChannel = channel
                Thread({
                    var closeReason: String? = null
                    try {
                        while (session.isOpen) {
                            val msg = readAdbMessage(capturedChannel.input)
                            when (msg.command) {
                                A_OKAY -> {
                                    if (msg.arg0 != 0) session.updateRemoteStreamId(msg.arg0)
                                }
                                A_WRTE -> {
                                    if (msg.arg0 != 0) session.updateRemoteStreamId(msg.arg0)
                                    if (msg.data.isNotEmpty()) {
                                        runCatching { onOutputChunk(String(msg.data, Charsets.UTF_8)) }
                                    }
                                    synchronized(writeLock) {
                                        writeAdbMessage(capturedChannel.output, A_OKAY, localStreamId, msg.arg0, ByteArray(0))
                                    }
                                }
                                A_CLSE -> {
                                    closeReason = "ADB shell stream exited"
                                    break
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        if (session.isOpen) {
                            closeReason = e.message ?: e.javaClass.simpleName
                        }
                    } finally {
                        session.stop()
                        runCatching { onClosed(closeReason) }
                    }
                }, "SnapVM-ADB-Shell-Pump").apply {
                    isDaemon = true
                    start()
                }

                return@withContext Result.success(session)
            } catch (e: Exception) {
                runCatching { channel?.tlsSocket?.close() }
                runCatching { channel?.rawSocket?.close() }
                errors.add("$host:$port (${e.message ?: e.javaClass.simpleName})")
            }
        }
        Result.failure(
            IllegalStateException(
                "No paired Wireless ADB endpoint reachable (${errors.take(2).joinToString("; ")})."
            )
        )
    }

    data class AdbStreamChannel(
        val endpoint: String,
        val inputStream: InputStream,
        val outputStream: OutputStream,
        private val closeAction: () -> Unit
    ) : java.io.Closeable {
        override fun close() {
            runCatching { closeAction() }
        }
    }

    private class QueueBackedInputStream(
        private val queue: BlockingQueue<ByteArray>,
        private val isClosed: AtomicBoolean
    ) : InputStream() {
        private var currentChunk: ByteArray? = null
        private var currentOffset: Int = 0

        override fun read(): Int {
            val b = ByteArray(1)
            val n = read(b, 0, 1)
            return if (n <= 0) -1 else (b[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                val cur = currentChunk
                if (cur != null && currentOffset < cur.size) break
                if (isClosed.get() && queue.isEmpty()) return -1
                currentChunk = queue.poll(250, TimeUnit.MILLISECONDS)
                currentOffset = 0
                if (currentChunk == null && isClosed.get()) return -1
            }
            val chunk = currentChunk ?: return -1
            val available = chunk.size - currentOffset
            val toCopy = minOf(len, available)
            System.arraycopy(chunk, currentOffset, b, off, toCopy)
            currentOffset += toCopy
            return toCopy
        }

        override fun available(): Int {
            val inCurrent = (currentChunk?.size ?: 0) - currentOffset
            return inCurrent.coerceAtLeast(0) + queue.sumOf { it.size }
        }

        override fun close() {
            isClosed.set(true)
            queue.clear()
        }
    }

    private val nextStreamId = AtomicInteger(100)

    /**
     * Opens a bidirectional raw ADB protocol stream to an arbitrary destination service (e.g. `vsock:2049:7891`).
     * Handles ADB packet framing, sliding-window flow control acknowledgments (`A_OKAY`), and thread-safe streaming.
     */
    suspend fun openAdbStreamChannel(
        context: Context,
        destination: String,
        timeoutMs: Int = 5000
    ): Result<AdbStreamChannel> = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        for ((host, port) in resolveAvailableAdbEndpoints(context)) {
            var channel: AuthenticatedAdbChannel? = null
            try {
                channel = openAuthenticatedAdbChannel(context, host, port, soTimeoutMs = timeoutMs)
                channel.rawSocket.soTimeout = 0
                channel.tlsSocket?.soTimeout = 0

                val localStreamId = nextStreamId.incrementAndGet()
                val writeLock = Any()
                val destPayload = (destination.trimEnd('\u0000') + "\u0000").toByteArray(Charsets.UTF_8)
                synchronized(writeLock) {
                    writeAdbMessage(channel.output, A_OPEN, localStreamId, 0, destPayload)
                }

                val firstMsg = readAdbMessage(channel.input)
                if (firstMsg.command == A_CLSE) {
                    throw IOException("Remote adbd rejected stream '$destination'")
                }
                if (firstMsg.command != A_OKAY && firstMsg.command != A_WRTE) {
                    throw IOException("Unexpected ADB response ${adbCommandName(firstMsg.command)} to OPEN")
                }
                val initialRemoteId = if (firstMsg.command == A_OKAY || firstMsg.command == A_WRTE) firstMsg.arg0 else 0
                val remoteStreamId = AtomicInteger(initialRemoteId)

                val incomingQueue: BlockingQueue<ByteArray> = LinkedBlockingQueue(1000)
                val closedFlag = AtomicBoolean(false)

                if (firstMsg.command == A_WRTE && firstMsg.data.isNotEmpty()) {
                    incomingQueue.offer(firstMsg.data)
                    synchronized(writeLock) {
                        writeAdbMessage(channel.output, A_OKAY, localStreamId, remoteStreamId.get(), ByteArray(0))
                    }
                }

                val capturedChannel = channel
                Thread({
                    try {
                        while (!closedFlag.get()) {
                            val msg = runCatching { readAdbMessage(capturedChannel.input) }.getOrNull() ?: break
                            when (msg.command) {
                                A_OKAY -> {
                                    if (msg.arg0 != 0) remoteStreamId.set(msg.arg0)
                                }
                                A_WRTE -> {
                                    if (msg.arg0 != 0) remoteStreamId.set(msg.arg0)
                                    if (msg.data.isNotEmpty()) {
                                        // Apply lossless backpressure: wait until consumer drains queue
                                        // before acknowledging A_OKAY to adbd (never silently drop bytes).
                                        while (!closedFlag.get()) {
                                            if (incomingQueue.offer(msg.data, 200, TimeUnit.MILLISECONDS)) {
                                                break
                                            }
                                        }
                                        if (closedFlag.get()) break
                                    }
                                    synchronized(writeLock) {
                                        writeAdbMessage(capturedChannel.output, A_OKAY, localStreamId, remoteStreamId.get(), ByteArray(0))
                                    }
                                }
                                A_CLSE -> {
                                    break
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        closedFlag.set(true)
                        runCatching { capturedChannel.tlsSocket?.close() }
                        runCatching { capturedChannel.rawSocket.close() }
                    }
                }, "SnapVM-ADB-Stream-$localStreamId").apply {
                    isDaemon = true
                    start()
                }

                val streamOut = object : OutputStream() {
                    override fun write(b: Int) {
                        write(byteArrayOf(b.toByte()), 0, 1)
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        if (closedFlag.get()) throw IOException("ADB stream is closed")
                        if (len <= 0) return
                        val chunk = if (off == 0 && len == b.size) b else b.copyOfRange(off, off + len)
                        synchronized(writeLock) {
                            writeAdbMessage(capturedChannel.output, A_WRTE, localStreamId, remoteStreamId.get(), chunk)
                        }
                    }

                    override fun close() {
                        if (closedFlag.compareAndSet(false, true)) {
                            runCatching {
                                synchronized(writeLock) {
                                    writeAdbMessage(capturedChannel.output, A_CLSE, localStreamId, remoteStreamId.get(), ByteArray(0))
                                }
                            }
                            runCatching { capturedChannel.tlsSocket?.close() }
                            runCatching { capturedChannel.rawSocket.close() }
                        }
                    }
                }

                val channelSession = AdbStreamChannel(
                    endpoint = channel.endpoint,
                    inputStream = QueueBackedInputStream(incomingQueue, closedFlag),
                    outputStream = streamOut,
                    closeAction = { streamOut.close() }
                )
                return@withContext Result.success(channelSession)
            } catch (e: Exception) {
                runCatching { channel?.tlsSocket?.close() }
                runCatching { channel?.rawSocket?.close() }
                errors.add("$host:$port (${e.message ?: e.javaClass.simpleName})")
            }
        }
        Result.failure(IOException("Could not open ADB stream '$destination': ${errors.joinToString("; ")}"))
    }

    /**
     * Opens a direct vsock channel (`vsock:CID:PORT`) over Wireless ADB to a Protected Microdroid EL2 guest.
     * Automatically attempts native `vsock:<cid>:<port>` adbd service with transparent fallback to `exec:nc-vsock`.
     */
    suspend fun openAdbVsockStream(
        context: Context,
        cid: Int,
        port: Long,
        timeoutMs: Int = 4000
    ): Result<AdbStreamChannel> {
        val dest = "vsock:$cid:$port"
        val directRes = openAdbStreamChannel(context, dest, timeoutMs)
        if (directRes.isSuccess) return directRes
        val shellRes = openAdbStreamChannel(context, "exec:nc-vsock $cid $port", timeoutMs)
        if (shellRes.isSuccess) return shellRes
        return directRes
    }

    /**
     * Attempts to wire a host-level port forwarder (`socat`) in the background if available on the device.
     */
    suspend fun forwardVsockToLocalhost(
        context: Context,
        localPort: Int,
        vsockCid: Int,
        vsockPort: Long
    ): Boolean {
        val forwardCmd = "socat TCP-LISTEN:$localPort,bind=127.0.0.1,reuseaddr,fork VSOCK-CONNECT:$vsockCid:$vsockPort >/dev/null 2>&1 &"
        val res = executeShellCommand(context, forwardCmd, timeoutMs = 2500)
        return res.success
    }

    // --- Pairing Wire Framing (AOSP PairingPacketHeader) ---

    private const val PAIRING_HEADER_VERSION: Byte = 1
    private const val PAIRING_TYPE_SPAKE2_MSG: Byte = 0
    private const val PAIRING_TYPE_PEER_INFO: Byte = 1
    private const val PEER_INFO_TYPE_RSA_PUB_KEY: Byte = 0
    private const val PEER_INFO_SIZE = 8192

    private data class PairingPacket(
        val version: Byte,
        val type: Byte,
        val payload: ByteArray
    )

    private fun writePairingPacket(out: OutputStream, type: Byte, payload: ByteArray) {
        val header = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
        header.put(PAIRING_HEADER_VERSION)
        header.put(type)
        header.putInt(payload.size)
        out.write(header.array())
        out.write(payload)
        out.flush()
    }

    private fun readPairingPacket(input: InputStream): PairingPacket {
        val headerBytes = readFully(input, 6)
        val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get()
        val type = buf.get()
        val payloadLen = buf.getInt()
        if (payloadLen < 0 || payloadLen > 16384) {
            throw IllegalStateException("Invalid pairing payload length: $payloadLen")
        }
        val payload = readFully(input, payloadLen)
        return PairingPacket(version, type, payload)
    }

    private fun readFully(input: InputStream, length: Int): ByteArray {
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(data, offset, length - offset)
            if (read < 0) throw IllegalStateException("Unexpected EOF (read $offset/$length bytes)")
            offset += read
        }
        return data
    }

    // --- TLS Context with Persistent Client X.509 Certificate ---

    internal fun createAdbSslContext(keyPair: KeyPair): SSLContext {
        val cert = AdbWirelessCrypto.createSelfSignedX509Certificate(keyPair)
        val certChain = arrayOf(cert)
        val alias = "snapvm_adb"
        // Android adbd sends a TLS 1.3 CertificateRequest whose issuers list does NOT include our
        // self-signed CN. Default KeyManagerFactory refuses to send a cert unless the issuer matches,
        // causing TLSV1_ALERT_CERTIFICATE_REQUIRED. This X509ExtendedKeyManager unconditionally
        // presents our paired RSA-2048 client certificate for any RSA client auth request.
        val keyManager = object : X509ExtendedKeyManager() {
            private fun supportsRsa(keyType: String?): Boolean =
                keyType == null || keyType.contains("RSA", ignoreCase = true) || keyType.equals("GENERIC", ignoreCase = true)

            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (supportsRsa(keyType)) arrayOf(alias) else null

            override fun chooseClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = if (keyType == null || keyType.isEmpty() || keyType.any { supportsRsa(it) }) alias else null

            override fun chooseEngineClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = if (keyType == null || keyType.isEmpty() || keyType.any { supportsRsa(it) }) alias else null

            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (supportsRsa(keyType)) arrayOf(alias) else null

            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = if (supportsRsa(keyType)) alias else null

            override fun chooseEngineServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = if (supportsRsa(keyType)) alias else null

            override fun getCertificateChain(requestedAlias: String?): Array<X509Certificate>? =
                if (requestedAlias == alias) certChain else null

            override fun getPrivateKey(requestedAlias: String?): PrivateKey? =
                if (requestedAlias == alias) keyPair.private else null
        }
        val trustAll = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        return SSLContext.getInstance("TLSv1.3").apply {
            init(arrayOf<KeyManager>(keyManager), trustAll, SecureRandom())
        }
    }

    // --- ADB Wire Protocol Constants & Helpers ---

    private const val A_VERSION = 0x01000001
    private const val A_STLS_VERSION = 0x01000000
    private const val MAX_PAYLOAD = 1024 * 1024

    private const val A_CNXN = 0x4e584e43
    private const val A_STLS = 0x534c5453
    private const val A_AUTH = 0x48545541
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257

    private const val ADB_AUTH_TOKEN = 1
    private const val ADB_AUTH_SIGNATURE = 2
    private const val ADB_AUTH_RSAPUBLICKEY = 3

    private fun adbCommandName(cmd: Int): String = when (cmd) {
        A_CNXN -> "CNXN"
        A_STLS -> "STLS"
        A_AUTH -> "AUTH"
        A_OPEN -> "OPEN"
        A_OKAY -> "OKAY"
        A_CLSE -> "CLSE"
        A_WRTE -> "WRTE"
        else -> "0x${Integer.toHexString(cmd)}"
    }

    private data class AdbMessage(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val data: ByteArray
    )

    private fun writeAdbMessage(
        out: OutputStream,
        command: Int,
        arg0: Int,
        arg1: Int,
        data: ByteArray
    ) {
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(command)
        header.putInt(arg0)
        header.putInt(arg1)
        header.putInt(data.size)
        var crc = 0
        for (b in data) {
            crc += (b.toInt() and 0xFF)
        }
        header.putInt(crc)
        header.putInt(command xor -1)

        out.write(header.array())
        if (data.isNotEmpty()) {
            out.write(data)
        }
        out.flush()
    }

    private const val MAX_ADB_MESSAGE_BYTES = 16 * 1024 * 1024

    private fun readAdbMessage(input: InputStream): AdbMessage {
        val headerBytes = readFully(input, 24)
        val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val command = buf.getInt()
        val arg0 = buf.getInt()
        val arg1 = buf.getInt()
        val dataLen = buf.getInt()
        buf.getInt() // checksum
        val magic = buf.getInt()

        if ((command xor -1) != magic) {
            throw IllegalStateException("Invalid ADB magic: command=0x${Integer.toHexString(command)}, magic=0x${Integer.toHexString(magic)}")
        }
        if (dataLen < 0 || dataLen > MAX_ADB_MESSAGE_BYTES) {
            throw IllegalStateException("Invalid ADB message length: $dataLen (max=$MAX_ADB_MESSAGE_BYTES)")
        }

        val data = if (dataLen == 0) ByteArray(0) else readFully(input, dataLen)
        return AdbMessage(command, arg0, arg1, data)
    }

    private fun signToken(privateKey: PrivateKey, token: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA1withRSA")
        sig.initSign(privateKey)
        sig.update(token)
        return sig.sign()
    }

    @Synchronized
    internal fun getOrCreateAdbKeyPair(context: Context): KeyPair {
        val keyDir = File(context.filesDir, "adb_keys").apply { mkdirs() }
        val privFile = File(keyDir, "snapvm_adb.key")
        val pubFile = File(keyDir, "snapvm_adb.pub")

        if (privFile.exists() && pubFile.exists()) {
            val loaded = runCatching {
                val keyFactory = KeyFactory.getInstance("RSA")
                val privBytes = Base64.decode(privFile.readText(), Base64.DEFAULT)
                val pubBytes = Base64.decode(pubFile.readText(), Base64.DEFAULT)
                val privSpec = PKCS8EncodedKeySpec(privBytes)
                val pubSpec = X509EncodedKeySpec(pubBytes)
                KeyPair(keyFactory.generatePublic(pubSpec), keyFactory.generatePrivate(privSpec))
            }.getOrNull()
            if (loaded != null) return loaded
        }

        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()

        runCatching {
            val privEncoded = Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP)
            val pubEncoded = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
            ContainerLockManager.unlinkBeforeWrite(privFile)
            ContainerLockManager.atomicWriteText(privFile, privEncoded)
            runCatching { android.system.Os.chmod(privFile.absolutePath, 0x180) }.onFailure {
                privFile.setReadable(false, false)
                privFile.setReadable(true, true)
                privFile.setWritable(false, false)
                privFile.setWritable(true, true)
            }
            ContainerLockManager.unlinkBeforeWrite(pubFile)
            ContainerLockManager.atomicWriteText(pubFile, pubEncoded)
            runCatching { android.system.Os.chmod(pubFile.absolutePath, 0x1A4) }
        }

        return kp
    }

    internal fun encodeAdbPublicKey(pubKey: RSAPublicKey): ByteArray {
        val n = pubKey.modulus
        val r = BigInteger.valueOf(2).pow(2048)
        val rr = r.multiply(r).mod(n)
        val n0 = n.mod(BigInteger.valueOf(2).pow(32))
        val n0inv = BigInteger.valueOf(2).pow(32).subtract(n0.modInverse(BigInteger.valueOf(2).pow(32))).toLong()

        val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(64)
        buf.putInt(n0inv.toInt())

        // AOSP RSAPublicKey stores n[64] and rr[64] as little-endian uint32_t limbs (LSW first),
        // which is byte-for-byte identical to the 256-byte little-endian representation of n and rr.
        val nBytes = getPaddedBytes(n, 256)
        for (i in 255 downTo 0) {
            buf.put(nBytes[i])
        }

        val rrBytes = getPaddedBytes(rr, 256)
        for (i in 255 downTo 0) {
            buf.put(rrBytes[i])
        }

        buf.putInt(pubKey.publicExponent.toInt())

        val b64 = encodeBase64NoWrap(buf.array())
        return "$b64 $PAIRED_DEVICE_LABEL\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun encodeBase64NoWrap(input: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder(((input.size + 2) / 3) * 4)
        var i = 0
        while (i < input.size) {
            val b0 = input[i++].toInt() and 0xFF
            val hasB1 = i < input.size
            val b1 = if (hasB1) input[i++].toInt() and 0xFF else 0
            val hasB2 = i < input.size
            val b2 = if (hasB2) input[i++].toInt() and 0xFF else 0

            sb.append(alphabet[(b0 ushr 2) and 0x3F])
            sb.append(alphabet[((b0 and 0x03) shl 4) or ((b1 ushr 4) and 0x0F)])
            sb.append(if (hasB1) alphabet[((b1 and 0x0F) shl 2) or ((b2 ushr 6) and 0x03)] else '=')
            sb.append(if (hasB2) alphabet[b2 and 0x3F] else '=')
        }
        return sb.toString()
    }

    private fun getPaddedBytes(bi: BigInteger, targetLen: Int): ByteArray {
        val raw = bi.toByteArray()
        val res = ByteArray(targetLen)
        if (raw.size >= targetLen) {
            System.arraycopy(raw, raw.size - targetLen, res, 0, targetLen)
        } else {
            System.arraycopy(raw, 0, res, targetLen - raw.size, raw.size)
        }
        return res
    }

    /**
     * Pass 9.3 — 1-Tap Wireless ADB "Unlock Max Performance (No Root)" Result.
     */
    data class MaxPerformanceUnlockResult(
        val success: Boolean,
        val syncDisabledPersistent: Boolean,
        val phantomProcessLimitRemoved: Boolean,
        val fixedPerformanceModeEnabled: Boolean,
        val gameModePerformanceEnabled: Boolean,
        val endpoint: String?,
        val executedCommands: List<String>,
        val summaryMessage: String
    )

    /**
     * Builds the exact 4 Android 12–16 host performance unlock shell commands:
     * 1. `device_config set_sync_disabled_for_tests persistent`
     * 2. `device_config put activity_manager max_phantom_processes 2147483647`
     * 3. `cmd power set-fixed-performance-mode-enabled true`
     * 4. `cmd game mode performance <package>`
     */
    fun buildUnlockMaxPerformanceCommands(packageName: String): List<String> {
        val cleanPkg = packageName.replace("'", "").trim()
        return listOf(
            "device_config set_sync_disabled_for_tests persistent",
            "device_config put activity_manager max_phantom_processes 2147483647",
            "cmd power set-fixed-performance-mode-enabled true",
            "cmd game mode performance $cleanPkg"
        )
    }

    /**
     * 1-Tap Wireless ADB "Unlock Max Performance (No Root)" action.
     * Automatically sends all 4 host performance unlock commands over the paired Wireless ADB
     * TLS 1.3 or local loopback channel without requiring root.
     */
    suspend fun unlockMaxPerformanceNoRoot(context: Context): MaxPerformanceUnlockResult = withContext(Dispatchers.IO) {
        val pkg = context.packageName
        val commands = buildUnlockMaxPerformanceCommands(pkg)
        val combinedScript = buildString {
            append("if ${commands[0]} >/dev/null 2>&1; then echo SYNC_DISABLED_OK; fi; ")
            append("if ${commands[1]} >/dev/null 2>&1; then echo PHANTOM_UNLOCKED_OK; fi; ")
            append("if ${commands[2]} >/dev/null 2>&1; then echo FIXED_PERF_OK; fi; ")
            append("if ${commands[3]} >/dev/null 2>&1; then echo GAME_MODE_PERF_OK; fi; ")
            append("settings put global settings_enable_monitor_phantom_procs false >/dev/null 2>&1")
        }

        val res = executeShellCommand(context, combinedScript, timeoutMs = 6000)
        if (!res.success) {
            return@withContext MaxPerformanceUnlockResult(
                success = false,
                syncDisabledPersistent = false,
                phantomProcessLimitRemoved = false,
                fixedPerformanceModeEnabled = false,
                gameModePerformanceEnabled = false,
                endpoint = res.endpoint,
                executedCommands = commands,
                summaryMessage = res.error ?: "Wireless ADB not connected. Pair Wireless Debugging first."
            )
        }

        val lines = res.output.lines().map { it.trim() }
        val syncOk = lines.any { it == "SYNC_DISABLED_OK" }
        val phantomOk = lines.any { it == "PHANTOM_UNLOCKED_OK" }
        val fixedPerfOk = lines.any { it == "FIXED_PERF_OK" }
        val gameModeOk = lines.any { it == "GAME_MODE_PERF_OK" }
        if (fixedPerfOk) {
            fixedPerfModeActive = true
        }
        val anySuccess = syncOk || phantomOk || fixedPerfOk || gameModeOk

        val appliedBadges = buildList {
            if (syncOk) add("ConfigSync=LOCKED")
            if (phantomOk) add("MaxPhantomProcs=UNLIMITED")
            if (fixedPerfOk) add("PowerHAL=FIXED_PERF")
            if (gameModeOk) add("GameMode=PERFORMANCE")
        }

        MaxPerformanceUnlockResult(
            success = anySuccess,
            syncDisabledPersistent = syncOk,
            phantomProcessLimitRemoved = phantomOk,
            fixedPerformanceModeEnabled = fixedPerfOk,
            gameModePerformanceEnabled = gameModeOk,
            endpoint = res.endpoint,
            executedCommands = commands,
            summaryMessage = if (anySuccess) {
                "Max Performance Unlocked via Wireless ADB (${res.endpoint ?: res.method}): ${appliedBadges.joinToString(", ")}"
            } else {
                "Wireless ADB connected (${res.endpoint}), but device firmware restricted shell performance overrides."
            }
        )
    }
}
