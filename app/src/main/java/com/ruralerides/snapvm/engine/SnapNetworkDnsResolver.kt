package com.ruralerides.snapvm.engine

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Resilient DNS resolver for OkHttp that tries system DNS first and falls back to
 * TLS-verified DNS-over-HTTPS (Google 8.8.8.8/8.8.4.4 and Cloudflare 1.1.1.1/1.0.0.1)
 * using direct IPv4 bootstrap connections so broken carrier/emulator DNS resolvers
 * cannot break hostnames such as `raw.githubusercontent.com` or upstream mirrors.
 */
object SnapNetworkDnsResolver {

    private data class CachedEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private const val CACHE_TTL_MS = 5 * 60_000L
    private val dohCache = ConcurrentHashMap<String, CachedEntry>()

    private val googleAnycastDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = when {
            hostname.equals("dns.google", ignoreCase = true) -> listOf(
                InetAddress.getByAddress("dns.google", byteArrayOf(8, 8, 8, 8)),
                InetAddress.getByAddress("dns.google", byteArrayOf(8, 8, 4, 4))
            )
            else -> Dns.SYSTEM.lookup(hostname)
        }
    }

    private val cloudflareAnycastDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = when {
            hostname.equals("cloudflare-dns.com", ignoreCase = true) -> listOf(
                InetAddress.getByAddress("cloudflare-dns.com", byteArrayOf(1, 1, 1, 1)),
                InetAddress.getByAddress("cloudflare-dns.com", byteArrayOf(1, 0, 0, 1))
            )
            else -> Dns.SYSTEM.lookup(hostname)
        }
    }

    private val googleDohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(googleAnycastDns)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private val cloudflareDohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(cloudflareAnycastDns)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /**
     * OkHttp [Dns] that uses [Dns.SYSTEM] first and falls back to DoH (Google + Cloudflare)
     * whenever system DNS fails with [UnknownHostException] or returns empty.
     */
    val dohFallbackDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            try {
                val sys = Dns.SYSTEM.lookup(hostname)
                if (sys.isNotEmpty()) return sys
            } catch (_: UnknownHostException) {
                // Fall through to DoH
            } catch (_: Exception) {
                // Fall through to DoH
            }

            return resolveViaDoh(hostname).takeIf { it.isNotEmpty() }
                ?: throw UnknownHostException("Unable to resolve host \"$hostname\" via system DNS or DoH")
        }
    }

    fun newClientBuilder(): OkHttpClient.Builder = OkHttpClient.Builder().dns(dohFallbackDns)

    /**
     * Resolves A (and if needed AAAA) records for [hostname] via Google DoH JSON API and
     * Cloudflare DoH JSON API over TLS with certificate verification.
     */
    fun resolveViaDoh(hostname: String): List<InetAddress> {
        val clean = hostname.trim().trimEnd('.')
        if (clean.isBlank()) return emptyList()

        // Literal IP fast-path
        runCatching {
            val direct = InetAddress.getByName(clean)
            if (direct.hostAddress == clean) return listOf(direct)
        }

        val now = System.currentTimeMillis()
        val cached = dohCache[clean]
        if (cached != null && cached.expiresAtMs > now && cached.addresses.isNotEmpty()) {
            return cached.addresses
        }

        val providers = listOf(
            googleDohClient to "https://dns.google/resolve?name=$clean&type=A",
            cloudflareDohClient to "https://cloudflare-dns.com/dns-query?name=$clean&type=A"
        )

        for ((client, url) in providers) {
            val ips = queryProviderAAddresses(client, url)
            if (ips.isNotEmpty()) {
                val addrs = ips.mapNotNull { ip ->
                    runCatching {
                        val parsed = InetAddress.getByName(ip)
                        InetAddress.getByAddress(clean, parsed.address)
                    }.getOrNull()
                }
                if (addrs.isNotEmpty()) {
                    dohCache[clean] = CachedEntry(addrs, now + CACHE_TTL_MS)
                    return addrs
                }
            }
        }
        return emptyList()
    }

    private fun queryProviderAAddresses(client: OkHttpClient, url: String): List<String> =
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .header("User-Agent", "SnapVM-Studio/2.0 (Android; aarch64)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val body = resp.body?.string().orEmpty()
                parseDohJsonAAddresses(body)
            }
        }.getOrDefault(emptyList())

    /**
     * Parses a standard DoH JSON response (`{"Status":0,"Answer":[{"type":1,"data":"1.2.3.4"}]}`)
     * and returns all valid IPv4 `type == 1` answer addresses in response order.
     */
    fun parseDohJsonAAddresses(jsonText: String): List<String> {
        if (jsonText.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(jsonText)
            if (root.optInt("Status", -1) != 0) return@runCatching emptyList()
            val answers = root.optJSONArray("Answer") ?: return@runCatching emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until answers.length()) {
                val ans = answers.optJSONObject(i) ?: continue
                if (ans.optInt("type", -1) == 1) {
                    val data = ans.optString("data", "").trim()
                    if (isIpv4Literal(data)) {
                        out += data
                    }
                }
            }
            out.distinct()
        }.getOrDefault(emptyList())
    }

    private fun isIpv4Literal(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val num = part.toIntOrNull() ?: return@all false
            num in 0..255
        }
    }
}
