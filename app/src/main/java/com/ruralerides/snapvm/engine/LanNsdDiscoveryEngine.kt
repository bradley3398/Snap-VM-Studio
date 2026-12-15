package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

enum class LanPeerServiceKind(val nsdType: String, val label: String) {
    SNAPVM_STUDIO("_snapvm._tcp.", "SnapVM Node"),
    RFB_VNC("_rfb._tcp.", "VNC Display")
}

data class DiscoveredLanPeer(
    val id: String,
    val serviceName: String,
    val serviceType: String,
    val kind: LanPeerServiceKind,
    val hostIp: String,
    val port: Int,
    val attributes: Map<String, String> = emptyMap(),
    val discoveredAtMs: Long = System.currentTimeMillis()
) {
    val displayTitle: String
        get() = serviceName.ifBlank { "$hostIp:$port" }

    val targetUri: String
        get() = when {
            attributes["portal"]?.startsWith("http") == true -> attributes["portal"].orEmpty()
            kind == LanPeerServiceKind.RFB_VNC || attributes["proto"] == "vnc" -> "vnc://$hostIp:$port"
            else -> "http://$hostIp:$port/"
        }
}

/**
 * Pure-Kotlin coordinator and Android [NsdManager] lifecycle engine for:
 * - Broadcasting active SnapVM VNC + Web Drop services on the local Wi-Fi network (`_snapvm._tcp.` / `_rfb._tcp.`)
 * - Discovering peer VMs / VNC desktops on the LAN with TXT attributes and deduplication.
 */
class LanNsdDiscoveryEngine(
    private val context: Context? = null
) {
    private val _peers = MutableStateFlow<List<DiscoveredLanPeer>>(emptyList())
    val peers: StateFlow<List<DiscoveredLanPeer>> = _peers.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _isAdvertising = MutableStateFlow(false)
    val isAdvertising: StateFlow<Boolean> = _isAdvertising.asStateFlow()

    private val _statusText = MutableStateFlow("LAN discovery idle")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val nsdManager: NsdManager? by lazy {
        context?.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }

    private var multicastLock: WifiManager.MulticastLock? = null
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val activeRegistrations = mutableListOf<NsdManager.RegistrationListener>()
    private val peerMap = ConcurrentHashMap<String, DiscoveredLanPeer>()

    fun startDiscovery() {
        val manager = nsdManager ?: run {
            _statusText.value = "NsdManager unavailable on this device"
            return
        }
        stopDiscovery()
        acquireMulticastLock()
        _isDiscovering.value = true
        _statusText.value = "Scanning LAN for VMs & VNC desktops..."

        for (kind in LanPeerServiceKind.entries) {
            val listener = createDiscoveryListener(manager, kind)
            activeListeners += listener
            try {
                manager.discoverServices(kind.nsdType, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (e: Exception) {
                Log.w(TAG, "discoverServices failed for ${kind.nsdType}: ${e.message}")
            }
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager
        if (manager != null) {
            activeListeners.forEach { listener ->
                runCatching { manager.stopServiceDiscovery(listener) }
            }
        }
        activeListeners.clear()
        _isDiscovering.value = false
        releaseMulticastLockIfIdle()
        if (!_isAdvertising.value) {
            _statusText.value = "LAN discovery idle"
        }
    }

    fun registerSnapVmService(
        serviceName: String,
        port: Int,
        kind: LanPeerServiceKind = LanPeerServiceKind.SNAPVM_STUDIO,
        txtAttributes: Map<String, String> = emptyMap()
    ) {
        val manager = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName.take(56).ifBlank { "SnapVM-Studio" }
            this.serviceType = kind.nsdType
            this.port = port
            txtAttributes.forEach { (k, v) ->
                runCatching { setAttribute(k, v.take(120)) }
            }
        }
        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                _isAdvertising.value = true
                _statusText.value = "Broadcasting ${serviceInfo.serviceName} on LAN port $port"
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed ($errorCode) for ${serviceInfo.serviceName}")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                if (activeRegistrations.isEmpty()) {
                    _isAdvertising.value = false
                }
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        activeRegistrations += regListener
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener)
        } catch (e: Exception) {
            activeRegistrations.remove(regListener)
            Log.w(TAG, "registerService failed: ${e.message}")
        }
    }

    fun unregisterAll() {
        val manager = nsdManager
        if (manager != null) {
            activeRegistrations.forEach { reg ->
                runCatching { manager.unregisterService(reg) }
            }
        }
        activeRegistrations.clear()
        _isAdvertising.value = false
        releaseMulticastLockIfIdle()
    }

    fun shutdown() {
        stopDiscovery()
        unregisterAll()
    }

    internal fun upsertDiscoveredPeerForTest(peer: DiscoveredLanPeer) {
        val normalized = normalizeAndMergePeers(peerMap.values + peer)
        peerMap.clear()
        normalized.forEach { peerMap[it.id] = it }
        _peers.value = normalized
    }

    private fun createDiscoveryListener(
        manager: NsdManager,
        kind: LanPeerServiceKind
    ): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            @Suppress("DEPRECATION")
            manager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) = Unit

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val ip = extractPreferredIpv4(resolved) ?: return
                        if (resolved.port <= 0) return
                        val attrs = extractTxtAttributes(resolved)
                        val peer = buildPeerRecord(
                            serviceName = resolved.serviceName.orEmpty(),
                            serviceType = kind.nsdType,
                            kind = kind,
                            hostIp = ip,
                            port = resolved.port,
                            attributes = attrs
                        )
                        peerMap[peer.id] = peer
                        _peers.value = normalizeAndMergePeers(peerMap.values)
                    }
                }
            )
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            val targetName = serviceInfo.serviceName.orEmpty()
            peerMap.entries.removeIf { it.value.serviceName == targetName && it.value.kind == kind }
            _peers.value = normalizeAndMergePeers(peerMap.values)
        }

        override fun onDiscoveryStopped(serviceType: String) = Unit

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            runCatching { manager.stopServiceDiscovery(this) }
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }

    @Suppress("DEPRECATION")
    private fun extractPreferredIpv4(info: NsdServiceInfo): String? {
        val host = info.host
        if (host is Inet4Address && !host.isLoopbackAddress) {
            return host.hostAddress
        }
        return host?.hostAddress?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
    }

    private fun extractTxtAttributes(info: NsdServiceInfo): Map<String, String> {
        val raw = runCatching { info.attributes }.getOrNull() ?: return emptyMap()
        return raw.mapNotNull { (k, v) ->
            val strVal = v?.let { String(it, StandardCharsets.UTF_8) } ?: ""
            if (k.isNullOrBlank()) null else k to strVal
        }.toMap()
    }

    private fun acquireMulticastLock() {
        val ctx = context ?: return
        if (multicastLock?.isHeld == true) return
        runCatching {
            val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("SnapVmNsdLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }
    }

    private fun releaseMulticastLockIfIdle() {
        if (!_isDiscovering.value && !_isAdvertising.value) {
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock?.release()
                }
            }
            multicastLock = null
        }
    }

    companion object {
        private const val TAG = "LanNsdDiscoveryEngine"

        fun buildPeerRecord(
            serviceName: String,
            serviceType: String,
            kind: LanPeerServiceKind,
            hostIp: String,
            port: Int,
            attributes: Map<String, String> = emptyMap(),
            discoveredAtMs: Long = System.currentTimeMillis()
        ): DiscoveredLanPeer {
            val cleanName = serviceName.trim().ifBlank { "SnapVM Node" }
            val cleanIp = hostIp.trim()
            val id = "${kind.nsdType}|$cleanIp:$port|$cleanName"
            return DiscoveredLanPeer(
                id = id,
                serviceName = cleanName,
                serviceType = serviceType,
                kind = kind,
                hostIp = cleanIp,
                port = port,
                attributes = attributes,
                discoveredAtMs = discoveredAtMs
            )
        }

        fun normalizeAndMergePeers(input: Collection<DiscoveredLanPeer>): List<DiscoveredLanPeer> {
            val byEndpoint = LinkedHashMap<String, DiscoveredLanPeer>()
            for (peer in input) {
                if (peer.hostIp.isBlank() || peer.port !in 1..65535) continue
                val endpointKey = "${peer.kind.name}:${peer.hostIp}:${peer.port}"
                val existing = byEndpoint[endpointKey]
                if (existing == null || peer.discoveredAtMs >= existing.discoveredAtMs) {
                    byEndpoint[endpointKey] = peer
                }
            }
            return byEndpoint.values.sortedWith(
                compareBy<DiscoveredLanPeer> { it.kind.ordinal }
                    .thenBy { it.displayTitle.lowercase() }
                    .thenBy { it.port }
            )
        }
    }
}
