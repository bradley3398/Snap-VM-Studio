package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import java.io.File
import java.net.Inet4Address

/**
 * Synchronizes the Android host's live active DNS resolvers (Wi-Fi / 5G / Cellular / VPN) into
 * `<filesDir>/resolv.conf` so QEMU's user-mode networking (`libslirp.so`) forwards guest DNS
 * queries (`10.0.2.3`) cleanly to real upstream DNS servers instead of failing on Android's
 * missing `/etc/resolv.conf` or unreachable Termux prefix path.
 */
class AndroidHostDnsSync(private val context: Context) {

    private var registeredCallback: ConnectivityManager.NetworkCallback? = null

    data class SyncResult(
        val resolvConfFile: File,
        val activeDnsServers: List<String>,
        val hostDetectedCount: Int
    )

    /**
     * Reads the current active Android network's IPv4 DNS servers from [ConnectivityManager] and
     * writes `<filesDir>/resolv.conf`. Safe to call before every VM launch and on network switches.
     */
    fun syncNow(): SyncResult {
        val detectedIpv4 = readLiveHostIpv4Dns(context)
        val finalDns = mergeWithReliableFallbacks(detectedIpv4)
        val content = buildResolvConfContent(finalDns)

        val resolvFile = File(context.filesDir, RESOLV_CONF_FILENAME)
        resolvFile.parentFile?.mkdirs()
        resolvFile.writeText(content, Charsets.UTF_8)
        // Ensure mtime advances so libslirp's cached stat() reloads immediately on live network switch
        resolvFile.setLastModified(System.currentTimeMillis() + 1000L)

        return SyncResult(
            resolvConfFile = resolvFile,
            activeDnsServers = finalDns,
            hostDetectedCount = detectedIpv4.size
        )
    }

    /**
     * Registers a live [ConnectivityManager.NetworkCallback] so switching Wi-Fi / 5G while a VM
     * is running automatically updates `resolv.conf` and keeps guest internet access alive.
     */
    fun startLiveMonitoring(onDnsSynced: (SyncResult) -> Unit) {
        stopLiveMonitoring()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runCatching { onDnsSynced(syncNow()) }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                runCatching { onDnsSynced(syncNow()) }
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            registeredCallback = callback
        }
    }

    fun stopLiveMonitoring() {
        val cb = registeredCallback ?: return
        registeredCallback = null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    companion object {
        const val RESOLV_CONF_FILENAME = "resolv.conf"
        private val RELIABLE_FALLBACK_DNS = listOf("8.8.8.8", "1.1.1.1", "9.9.9.9")

        fun readLiveHostIpv4Dns(context: Context): List<String> {
            return runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return emptyList()
                val activeNetwork = cm.activeNetwork ?: return emptyList()
                val linkProps = cm.getLinkProperties(activeNetwork) ?: return emptyList()
                linkProps.dnsServers
                    .filterIsInstance<Inet4Address>()
                    .filter { addr ->
                        !addr.isLoopbackAddress &&
                            !addr.isAnyLocalAddress &&
                            !addr.isLinkLocalAddress &&
                            !addr.isMulticastAddress
                    }
                    .mapNotNull { it.hostAddress?.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            }.getOrDefault(emptyList())
        }

        fun readActiveHostDnsServers(context: Context): List<String> {
            val live = readLiveHostIpv4Dns(context)
            return mergeWithReliableFallbacks(live)
        }

        fun mergeWithReliableFallbacks(liveIpv4Dns: List<String>): List<String> {
            val ordered = LinkedHashSet<String>()
            liveIpv4Dns.forEach { ip ->
                val clean = ip.trim()
                if (isValidNonLoopbackIpv4(clean)) {
                    ordered.add(clean)
                }
            }
            RELIABLE_FALLBACK_DNS.forEach { ordered.add(it) }
            return ordered.toList()
        }

        fun buildResolvConfContent(dnsServers: List<String>): String {
            val effective = mergeWithReliableFallbacks(dnsServers)
            return buildString {
                appendLine("# SnapVM Studio live Android host DNS for QEMU SLIRP")
                for (dns in effective) {
                    appendLine("nameserver $dns")
                }
            }
        }

        private fun isValidNonLoopbackIpv4(ip: String): Boolean {
            val parts = ip.split('.')
            if (parts.size != 4) return false
            val nums = parts.map { it.toIntOrNull() ?: return false }
            if (nums.any { it !in 0..255 }) return false
            if (nums[0] == 127 || nums[0] == 0) return false
            if (nums[0] == 169 && nums[1] == 254) return false
            return true
        }
    }
}
