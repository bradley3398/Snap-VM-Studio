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
    @Volatile private var lastCallbackAtMs: Long = 0L
    @Volatile private var lastReportedDns: List<String> = emptyList()

    data class SyncResult(
        val resolvConfFile: File,
        val activeDnsServers: List<String>,
        val hostDetectedCount: Int,
        val changed: Boolean = true
    )

    /**
     * Reads the current active Android network's IPv4 DNS servers from [ConnectivityManager] and
     * writes `<filesDir>/resolv.conf` only when missing or content actually changed.
     */
    fun syncNow(forceWrite: Boolean = false): SyncResult {
        val detectedIpv4 = readLiveHostIpv4Dns(context)
        val finalDns = mergeWithReliableFallbacks(detectedIpv4)
        val content = buildResolvConfContent(finalDns)

        val resolvFile = File(context.filesDir, RESOLV_CONF_FILENAME)
        resolvFile.parentFile?.mkdirs()
        val existing = if (!forceWrite && resolvFile.isFile) runCatching { resolvFile.readText(Charsets.UTF_8) }.getOrNull() else null
        val changed = existing != content
        if (changed) {
            resolvFile.writeText(content, Charsets.UTF_8)
            // Ensure mtime advances so libslirp's cached stat() reloads immediately on live network switch
            resolvFile.setLastModified(System.currentTimeMillis() + 1000L)
        }

        return SyncResult(
            resolvConfFile = resolvFile,
            activeDnsServers = finalDns,
            hostDetectedCount = detectedIpv4.size,
            changed = changed
        )
    }

    /**
     * Registers a live [ConnectivityManager.NetworkCallback] so switching Wi-Fi / 5G while a VM
     * is running automatically updates `resolv.conf` and keeps guest internet access alive.
     * Debounces duplicate Android link-property bursts and skips identical DNS lists.
     */
    fun startLiveMonitoring(minDebounceMs: Long = DEFAULT_DEBOUNCE_MS, onDnsSynced: (SyncResult) -> Unit) {
        stopLiveMonitoring()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val handleEvent: () -> Unit = {
            runCatching {
                val now = System.currentTimeMillis()
                val elapsed = now - lastCallbackAtMs
                val result = syncNow()
                val dnsListChanged = result.activeDnsServers != lastReportedDns
                if ((result.changed || dnsListChanged) && elapsed >= minDebounceMs) {
                    lastCallbackAtMs = now
                    lastReportedDns = result.activeDnsServers
                    onDnsSynced(result)
                }
            }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handleEvent()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                handleEvent()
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
        const val DEFAULT_DEBOUNCE_MS = 3_000L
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
