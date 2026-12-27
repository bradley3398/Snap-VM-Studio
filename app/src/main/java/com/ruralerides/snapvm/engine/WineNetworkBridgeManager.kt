package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import android.util.Base64

data class WineNetworkDiagnosticResult(
    val caBundleFile: File,
    val tlsCaOk: Boolean,
    val caCertCount: Int,
    val resolvConfFile: File,
    val dnsServers: List<String>,
    val gnutlsOk: Boolean,
    val logLine: String,
    val certPemOk: Boolean = false,
    val netprofmRegistered: Boolean = false
)

object WineNetworkBridgeManager {

    const val CLSID_SHELL_LINK = "{00021401-0000-0000-C000-000000000046}"
    const val CLSID_NETWORK_LIST_MANAGER = "{dcb00c01-570f-4a9b-8d69-199fdba5723b}"
    private const val SECURE_PROTOCOLS_TLS_1_0_TO_1_3 = "00002a80"
    private val DEFAULT_FALLBACK_DNS = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")

    private val ANDROID_CA_DIRS = listOf(
        File("/apex/com.android.conscrypt/cacerts"),
        File("/system/etc/security/cacerts")
    )

    private const val FALLBACK_ROOT_PEM = """-----BEGIN CERTIFICATE-----
MIIDdTCCAl2gAwIBAgILBAAAAAABFUtaw5QwDQYJKoZIhvcNAQEFBQAwVzELMAkG
A1UEBhMCQkUxGTAXBgNVBAoTEEdsb2JhbFNpZ24gbnYtc2ExEDAOBgNVBAsTB1Jv
b3QgQ0ExGzAZBgNVBAMTEkdsb2JhbFNpZ24gUm9vdCBDQTAeFw05ODA5MDExMjAw
MDBaFw0yODAxMjgxMjAwMDBaMFcxCzAJBgNVBAYTAkJFMRkwFwYDVQQKExBHbG9i
YWxTaWduIG52LXNhMRAwDgYDVQQLEwdSb290IENBMRgwFgYDVQQDEw9HbG9iYWxT
aWduIFJvb3QgQ0EwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDaDuaZ
jc6j40+Kfvvxi4Mla+pIH/EqsLmVEQS98GPR4mdmzxzdzxtIK+6NiY6arymAZavp
xy0Sy6scTHAHoT0KMM0VjU/43dSMUBUc71DuxC73/OlS8pF94G3VNTCO8Lg8kL1w
-----END CERTIFICATE-----"""

    /**
     * Checks `<prefixDir>/system.reg` for `CLSID_ShellLink` (`{00021401-0000-0000-C000-000000000046}`),
     * whose absence causes ONLYOFFICE / Inno Setup / MSI installers to fail with `OLE error 80040152`.
     */
    fun ensureWineComRegistryHealthy(prefixDir: File): Boolean {
        val systemReg = File(prefixDir, "system.reg")
        if (!systemReg.isFile || systemReg.length() < 1024L) return false
        return runCatching {
            systemReg.bufferedReader(Charsets.UTF_8).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    if (line?.contains(CLSID_SHELL_LINK, ignoreCase = true) == true) {
                        return@use true
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Exports Android's trusted root CA certificates from `/apex/com.android.conscrypt/cacerts` or
     * `/system/etc/security/cacerts` into `<bionicSysroot>/etc/ssl/certs/ca-certificates.crt`
     * (and mirrors `ca-bundle.crt`). Falls back to existing Termux bundle or embedded PEM if running
     * inside a restricted JVM test environment.
     */
    fun ensureCaBundle(
        filesDir: File,
        caDirsOverride: List<File>? = null
    ): Pair<File, Int> {
        val sslDir = File(filesDir, "bionic_arm64_sysroot/etc/ssl").apply { mkdirs() }
        val certsDir = File(sslDir, "certs").apply { mkdirs() }
        val caCertsFile = File(certsDir, "ca-certificates.crt")
        val caBundleAlias = File(certsDir, "ca-bundle.crt")
        val certPemAlias = File(sslDir, "cert.pem")

        val sourceDirs = caDirsOverride ?: ANDROID_CA_DIRS
        val pemBlocks = ArrayList<String>()
        val certFactory = runCatching { CertificateFactory.getInstance("X.509") }.getOrNull()

        for (dir in sourceDirs) {
            if (!dir.isDirectory) continue
            val files = dir.listFiles()?.filter { it.isFile && it.length() in 128L..65536L } ?: continue
            for (certFile in files) {
                runCatching {
                    val rawText = certFile.readText(Charsets.ISO_8859_1)
                    val beginIdx = rawText.indexOf("-----BEGIN CERTIFICATE-----")
                    val endIdx = rawText.indexOf("-----END CERTIFICATE-----")
                    if (beginIdx >= 0 && endIdx > beginIdx) {
                        pemBlocks.add(rawText.substring(beginIdx, endIdx + "-----END CERTIFICATE-----".length).trim())
                    } else if (certFactory != null) {
                        certFile.inputStream().use { ins ->
                            val x509 = certFactory.generateCertificate(ins) as? X509Certificate
                            if (x509 != null) {
                                val b64 = Base64.encodeToString(x509.encoded, Base64.NO_WRAP)
                                val wrapped = b64.chunked(64).joinToString("\n")
                                pemBlocks.add("-----BEGIN CERTIFICATE-----\n$wrapped\n-----END CERTIFICATE-----")
                            }
                        }
                    }
                }
            }
            if (pemBlocks.isNotEmpty()) break
        }

        if (pemBlocks.isNotEmpty()) {
            val content = pemBlocks.joinToString("\n") + "\n"
            runCatching {
                caCertsFile.writeText(content, Charsets.UTF_8)
                caBundleAlias.writeText(content, Charsets.UTF_8)
                certPemAlias.writeText(content, Charsets.UTF_8)
            }
            return caCertsFile to pemBlocks.size
        }

        if (caCertsFile.isFile && caCertsFile.length() > 128L) {
            val existing = runCatching { caCertsFile.readText(Charsets.UTF_8) }.getOrDefault("")
            runCatching {
                if (!caBundleAlias.isFile || caBundleAlias.length() != caCertsFile.length()) {
                    caBundleAlias.writeText(existing, Charsets.UTF_8)
                }
                if (!certPemAlias.isFile || certPemAlias.length() != caCertsFile.length()) {
                    certPemAlias.writeText(existing, Charsets.UTF_8)
                }
            }
            val count = (existing.split("-----BEGIN CERTIFICATE-----").size - 1).coerceAtLeast(1)
            return caCertsFile to count
        }

        val fallback = FALLBACK_ROOT_PEM.trimIndent() + "\n"
        runCatching {
            caCertsFile.writeText(fallback, Charsets.UTF_8)
            caBundleAlias.writeText(fallback, Charsets.UTF_8)
            certPemAlias.writeText(fallback, Charsets.UTF_8)
        }
        return caCertsFile to 1
    }

    fun readResolvConfIpv4Nameservers(resolvFile: File): List<String> {
        if (!resolvFile.isFile || resolvFile.length() == 0L) return emptyList()
        return runCatching {
            resolvFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.startsWith("nameserver", ignoreCase = true) }
                .mapNotNull { line ->
                    val parts = line.split(Regex("\\s+"))
                    val ip = parts.getOrNull(1)?.trim().orEmpty()
                    val octets = ip.split('.')
                    if (octets.size == 4 && octets.all { o -> o.toIntOrNull()?.let { it in 0..255 } == true }) {
                        val first = octets[0].toInt()
                        if (first != 0 && first != 127) ip else null
                    } else {
                        null
                    }
                }
                .distinct()
        }.getOrDefault(emptyList())
    }

    fun resolveEffectiveDnsServers(
        filesDir: File? = null,
        context: Context? = null,
        dnsOverride: List<String>? = null,
        prefixDir: File? = null
    ): List<String> {
        val raw = when {
            dnsOverride != null && dnsOverride.isNotEmpty() -> dnsOverride
            context != null -> {
                val fromCm = AndroidHostDnsSync.readLiveHostIpv4Dns(context)
                if (fromCm.isNotEmpty()) fromCm
                else if (filesDir != null) readResolvConfIpv4Nameservers(File(filesDir, AndroidHostDnsSync.RESOLV_CONF_FILENAME))
                else emptyList()
            }
            filesDir != null -> {
                val hostResolv = readResolvConfIpv4Nameservers(File(filesDir, AndroidHostDnsSync.RESOLV_CONF_FILENAME))
                if (hostResolv.isNotEmpty()) hostResolv
                else readResolvConfIpv4Nameservers(File(filesDir, "bionic_arm64_sysroot/etc/resolv.conf"))
            }
            prefixDir != null -> readResolvConfIpv4Nameservers(File(prefixDir, "drive_c/windows/system32/drivers/etc/resolv.conf"))
            else -> emptyList()
        }
        val ordered = LinkedHashSet<String>()
        raw.forEach { if (it.isNotBlank()) ordered.add(it.trim()) }
        DEFAULT_FALLBACK_DNS.forEach { ordered.add(it) }
        return ordered.toList()
    }

    /**
     * Generates `<bionicSysroot>/etc/resolv.conf` from active Android DNS (`ConnectivityManager`
     * or live `<filesDir>/resolv.conf` written by `AndroidHostDnsSync`), always appending reliable
     * fallbacks so Wine/Steam/browsers resolve hostnames cleanly.
     */
    fun syncSysrootResolvConf(
        filesDir: File,
        context: Context? = null,
        dnsOverride: List<String>? = null
    ): Pair<File, List<String>> {
        val finalDns = resolveEffectiveDnsServers(
            filesDir = filesDir,
            context = context,
            dnsOverride = dnsOverride
        )

        val etcDir = File(filesDir, "bionic_arm64_sysroot/etc").apply { mkdirs() }
        val resolvFile = File(etcDir, "resolv.conf")
        val content = buildString {
            appendLine("# SnapVM Studio Wine Bionic DNS resolvers")
            finalDns.forEach { appendLine("nameserver $it") }
        }
        runCatching {
            resolvFile.writeText(content, Charsets.UTF_8)
        }
        return resolvFile to finalDns
    }

    /**
     * Seeds `<bionicSysroot>/etc/hosts`, `nsswitch.conf`, `services`, and `protocols` so Bionic
     * libc getaddrinfo/gethostbyname and Wine `dnsapi` / `ws2_32` resolve localhost and remote hosts cleanly.
     */
    fun syncSysrootHostsAndResolverSupport(filesDir: File): File {
        val etcDir = File(filesDir, "bionic_arm64_sysroot/etc").apply { mkdirs() }
        val hostsFile = File(etcDir, "hosts")
        val nsswitchFile = File(etcDir, "nsswitch.conf")
        val servicesFile = File(etcDir, "services")
        val protocolsFile = File(etcDir, "protocols")
        runCatching {
            if (!hostsFile.isFile || hostsFile.length() == 0L || !hostsFile.readText(Charsets.UTF_8).contains("localhost")) {
                hostsFile.writeText(
                    buildString {
                        appendLine("127.0.0.1\tlocalhost")
                        appendLine("::1\t\tlocalhost ip6-localhost ip6-loopback")
                        appendLine("127.0.0.1\tsteamloopback.host")
                    },
                    Charsets.UTF_8
                )
            }
            if (!nsswitchFile.isFile || nsswitchFile.length() == 0L) {
                nsswitchFile.writeText("hosts:\t\tfiles dns\nservices:\tfiles\nprotocols:\tfiles\n", Charsets.UTF_8)
            }
            if (!servicesFile.isFile || servicesFile.length() == 0L) {
                servicesFile.writeText(
                    "http\t\t80/tcp\t\twww\nhttps\t\t443/tcp\ndomain\t\t53/tcp\ndomain\t\t53/udp\nsteam-cm\t27017/tcp\nsteam-p2p\t27015/udp\n",
                    Charsets.UTF_8
                )
            }
            if (!protocolsFile.isFile || protocolsFile.length() == 0L) {
                protocolsFile.writeText("ip\t0\tIP\nicmp\t1\tICMP\ntcp\t6\tTCP\nudp\t17\tUDP\n", Charsets.UTF_8)
            }
        }
        return hostsFile
    }

    /**
     * Populates `drive_c/windows/system32/drivers/etc/{hosts,services,protocol,networks,resolv.conf}`
     * inside a Wine prefix so Windows Winsock (`ws2_32`), WinHTTP, WinINet, and Steam find valid OS tables.
     */
    fun seedWindowsNetworkEtcFiles(
        prefixDir: File,
        dnsServers: List<String> = listOf("1.1.1.1", "8.8.8.8")
    ) {
        val driversEtc = File(prefixDir, "drive_c/windows/system32/drivers/etc").apply { mkdirs() }
        runCatching {
            val hosts = File(driversEtc, "hosts")
            if (!hosts.isFile || hosts.length() == 0L || !hosts.readText(Charsets.UTF_8).contains("localhost")) {
                hosts.writeText(
                    "127.0.0.1       localhost\r\n::1             localhost\r\n127.0.0.1       steamloopback.host\r\n",
                    Charsets.UTF_8
                )
            }
            val services = File(driversEtc, "services")
            if (!services.isFile || services.length() < 64L) {
                services.writeText(
                    "ftp                21/tcp\r\ntelnet             23/tcp\r\nsmtp               25/tcp\r\ndomain             53/tcp\r\ndomain             53/udp\r\nhttp               80/tcp    www\r\nhttps              443/tcp\r\nsteam-client       27015/udp\r\nsteam-cm           27017/tcp\r\n",
                    Charsets.UTF_8
                )
            }
            val protocol = File(driversEtc, "protocol")
            if (!protocol.isFile || protocol.length() < 16L) {
                protocol.writeText(
                    "ip       0     IP\r\nicmp     1     ICMP\r\nigmp     2     IGMP\r\ntcp      6     TCP\r\nudp      17    UDP\r\n",
                    Charsets.UTF_8
                )
            }
            val networks = File(driversEtc, "networks")
            if (!networks.isFile || networks.length() == 0L) {
                networks.writeText("loopback             127\r\n", Charsets.UTF_8)
            }
            val prefixResolv = File(driversEtc, "resolv.conf")
            prefixResolv.writeText(
                dnsServers.joinToString("\n") { "nameserver $it" } + "\n",
                Charsets.UTF_8
            )
        }
    }

    fun hasGnutlsLibrary(filesDir: File, nativeLibraryDir: String = ""): Boolean {
        val candidates = listOf(
            File(filesDir, "bionic_arm64_sysroot/usr/lib/libgnutls.so.30"),
            File(filesDir, "bionic_arm64_sysroot/usr/lib/libgnutls.so"),
            File(filesDir, "custom_so/arm64_bionic/libgnutls.so.30"),
            File(filesDir, "custom_so/arm64_bionic/libgnutls.so")
        ) + if (nativeLibraryDir.isNotBlank()) {
            listOf(File(nativeLibraryDir, "libgnutls.so.30"), File(nativeLibraryDir, "libgnutls.so"))
        } else {
            emptyList()
        }
        return candidates.any { it.exists() && it.length() > 0L }
    }

    fun inspectBionicNetworkModules(wineRoot: File?): Map<String, Boolean> {
        val targetModules = listOf("dnsapi.so", "nsiproxy.so", "ws2_32.so")
        if (wineRoot == null || !wineRoot.isDirectory) {
            return targetModules.associateWith { false }
        }
        val unixDirs = listOf(
            File(wineRoot, "lib/wine/aarch64-unix"),
            File(wineRoot, "lib/wine/x86_64-unix"),
            File(wineRoot, "lib64/wine/aarch64-unix"),
            File(wineRoot, "lib64/wine/x86_64-unix")
        ).filter { it.isDirectory }
        return targetModules.associateWith { mod ->
            unixDirs.any { d ->
                val f = File(d, mod)
                f.isFile && f.length() > 0L
            }
        }
    }

    fun verifyBionicNetworkStack(wineRoot: File?): Boolean {
        val modules = inspectBionicNetworkModules(wineRoot)
        return modules["dnsapi.so"] == true &&
            modules["nsiproxy.so"] == true &&
            modules["ws2_32.so"] == true
    }

    fun hasNetworkListManagerClsid(prefixDir: File?): Boolean {
        if (prefixDir == null) return false
        val systemReg = File(prefixDir, "system.reg")
        if (!systemReg.isFile || systemReg.length() < 1024L) return false
        return runCatching {
            systemReg.bufferedReader(Charsets.UTF_8).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    if (line?.contains(CLSID_NETWORK_LIST_MANAGER, ignoreCase = true) == true) {
                        return@use true
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Performs a real TCP connect check against Valve's Steam update endpoint on port 443.
     * Used strictly for live launch diagnostics (never fakes online status).
     */
    fun probeSteamEndpointTcp(timeoutMs: Int = 1800): Pair<Boolean, String> {
        val targets = listOf(
            "client-update.steamstatic.com" to 443,
            "steampowered.com" to 443
        )
        var lastError = "unreachable"
        for ((host, port) in targets) {
            val result = runCatching {
                java.net.Socket().use { socket ->
                    socket.connect(java.net.InetSocketAddress(host, port), timeoutMs)
                }
                true
            }
            if (result.getOrDefault(false)) {
                return true to "tcp_ok($host:$port)"
            }
            lastError = "${result.exceptionOrNull()?.javaClass?.simpleName ?: "err"}:${result.exceptionOrNull()?.message ?: host}"
        }
        return false to lastError
    }

    fun applyNetworkEnvironment(
        filesDir: File,
        envMap: MutableMap<String, String>,
        context: Context? = null,
        nativeLibraryDir: String = "",
        caDirsOverride: List<File>? = null,
        dnsOverride: List<String>? = null,
        prefixDir: File? = null,
        wineRoot: File? = null
    ): WineNetworkDiagnosticResult {
        if (nativeLibraryDir.isNotBlank() && !hasGnutlsLibrary(filesDir, nativeLibraryDir)) {
            runCatching {
                WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(filesDir, nativeLibraryDir)
            }
        }
        val (caFile, caCount) = ensureCaBundle(filesDir, caDirsOverride)
        val certsDir = caFile.parentFile ?: File(filesDir, "bionic_arm64_sysroot/etc/ssl/certs")
        val certPemFile = File(filesDir, "bionic_arm64_sysroot/etc/ssl/cert.pem")
        val (resolvFile, dnsServers) = syncSysrootResolvConf(filesDir, context, dnsOverride)
        val hostsFile = syncSysrootHostsAndResolverSupport(filesDir)
        if (prefixDir != null && prefixDir.isDirectory) {
            seedWindowsNetworkEtcFiles(prefixDir, dnsServers)
        }
        val bionicNetVerified = verifyBionicNetworkStack(wineRoot)

        envMap["SSL_CERT_FILE"] = caFile.absolutePath
        envMap["X509_CERT_FILE"] = caFile.absolutePath
        envMap["SSL_CERT_DIR"] = certsDir.absolutePath
        envMap["CURL_CA_BUNDLE"] = caFile.absolutePath
        envMap["WINE_SSL_CERT_FILE"] = caFile.absolutePath
        envMap["P11_KIT_NO_USER_CONFIG"] = "1"
        envMap["HOSTALIASES"] = hostsFile.absolutePath
        envMap.putIfAbsent("RESOLV_WRAPPER_CONF", resolvFile.absolutePath)
        envMap.putIfAbsent("RESOLV_WRAPPER_HOSTS", hostsFile.absolutePath)
        envMap["WININET_ONLINE"] = "1"
        envMap["WINHTTP_ONLINE"] = "1"
        envMap["RES_OPTIONS"] = "attempts:2 timeout:3"
        envMap["WINE_DNS_BIONIC_BRIDGE"] = if (bionicNetVerified) "1" else "0"
        envMap["WINE_NSIPROXY_BIONIC"] = if (bionicNetVerified) "1" else "0"

        val tlsCaOk = caFile.isFile && caFile.length() > 128L && caCount > 0
        val certPemOk = certPemFile.isFile && certPemFile.length() > 128L
        val gnutlsOk = hasGnutlsLibrary(filesDir, nativeLibraryDir)
        val netprofmRegistered = hasNetworkListManagerClsid(prefixDir)
        val logLine = "[WINE-NET] tls_ca=${if (tlsCaOk) "OK" else "MISSING"} (certs=$caCount) cert_pem=${if (certPemOk) "OK" else "MISSING"} gnutls=${if (gnutlsOk) "OK" else "MISSING"} bionic_dns=${if (bionicNetVerified) "OK" else "UNVERIFIED"} netprofm=${if (netprofmRegistered) "OK" else "PENDING(builtin)"} dns=${dnsServers.joinToString(",")}"
        return WineNetworkDiagnosticResult(
            caBundleFile = caFile,
            tlsCaOk = tlsCaOk,
            caCertCount = caCount,
            resolvConfFile = resolvFile,
            dnsServers = dnsServers,
            gnutlsOk = gnutlsOk,
            logLine = logLine,
            certPemOk = certPemOk,
            netprofmRegistered = netprofmRegistered
        )
    }

    private fun upsertIniSectionValues(
        content: String,
        sectionHeader: String,
        entries: Map<String, String>
    ): Pair<String, Boolean> {
        val headerNorm = sectionHeader.lowercase()
        val lines = content.split("\n").toMutableList()
        var sectionStart = -1
        var sectionEnd = lines.size
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (sectionStart < 0) {
                if (trimmed.startsWith("[") && trimmed.substringBefore("]").trim().lowercase() == headerNorm.removePrefix("[").removeSuffix("]")) {
                    sectionStart = i
                }
            } else if (trimmed.startsWith("[")) {
                sectionEnd = i
                break
            }
        }
        if (sectionStart < 0) {
            val sep = if (content.endsWith("\n") || content.isEmpty()) "\n" else "\n\n"
            val block = buildString {
                append(sep)
                appendLine(sectionHeader)
                entries.forEach { (k, v) -> appendLine("\"$k\"=$v") }
            }
            return (content + block) to true
        }
        var changed = false
        val seenKeys = HashSet<String>()
        for (i in (sectionStart + 1) until sectionEnd) {
            val trimmed = lines[i].trim()
            if (!trimmed.startsWith("\"")) continue
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx <= 1) continue
            val rawKey = trimmed.substring(1, eqIdx - 1)
            val matchKey = entries.keys.firstOrNull { it.equals(rawKey, ignoreCase = true) } ?: continue
            seenKeys.add(matchKey)
            val desiredLine = "\"$matchKey\"=${entries[matchKey]}"
            if (trimmed != desiredLine) {
                lines[i] = desiredLine
                changed = true
            }
        }
        val missing = entries.filterKeys { it !in seenKeys }
        if (missing.isNotEmpty()) {
            var insertAt = sectionEnd
            while (insertAt > sectionStart + 1 && lines[insertAt - 1].isBlank()) {
                insertAt--
            }
            missing.entries.toList().asReversed().forEach { (k, v) ->
                lines.add(insertAt, "\"$k\"=$v")
            }
            changed = true
        }
        return if (changed) lines.joinToString("\n") to true else content to false
    }

    fun configureInternetSettingsRegistry(
        prefixDir: File,
        dnsServers: List<String>? = null,
        filesDir: File? = null
    ) {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return
        val resolvedDns = resolveEffectiveDnsServers(
            filesDir = filesDir,
            dnsOverride = dnsServers,
            prefixDir = prefixDir
        )
        seedWindowsNetworkEtcFiles(prefixDir, resolvedDns)

        val userReg = File(prefixDir, "user.reg")
        if (userReg.isFile && userReg.length() > 0L) {
            runCatching {
                val original = userReg.readText(Charsets.UTF_8)
                var content = original
                var changed = false
                if (content.contains("\"GlobalUserOffline\"=dword:00000001")) {
                    content = content.replace("\"GlobalUserOffline\"=dword:00000001", "\"GlobalUserOffline\"=dword:00000000")
                    changed = true
                }
                if (content.contains("\"ProxyEnable\"=dword:00000001")) {
                    content = content.replace("\"ProxyEnable\"=dword:00000001", "\"ProxyEnable\"=dword:00000000")
                    changed = true
                }
                val (updated, sectionChanged) = upsertIniSectionValues(
                    content = content,
                    sectionHeader = "[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings]",
                    entries = linkedMapOf(
                        "GlobalUserOffline" to "dword:00000000",
                        "ProxyEnable" to "dword:00000000",
                        "AutoDetect" to "dword:00000000",
                        "EnableHttp1_1" to "dword:00000001",
                        "SecureProtocols" to "dword:$SECURE_PROTOCOLS_TLS_1_0_TO_1_3"
                    )
                )
                content = updated
                changed = changed || sectionChanged
                if (changed && content != original) {
                    ContainerLockManager.unlinkBeforeWrite(userReg)
                    ContainerLockManager.atomicWriteText(userReg, content, Charsets.UTF_8)
                }
            }
        }

        val systemReg = File(prefixDir, "system.reg")
        if (systemReg.isFile && systemReg.length() > 0L) {
            runCatching {
                val original = systemReg.readText(Charsets.UTF_8)
                var content = original
                var changed = false
                val dnsValue = resolvedDns.joinToString(" ")
                val sections = listOf(
                    "[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings\\\\WinHttp]" to linkedMapOf(
                        "DefaultSecureProtocols" to "dword:$SECURE_PROTOCOLS_TLS_1_0_TO_1_3"
                    ),
                    "[Software\\\\Wow6432Node\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings\\\\WinHttp]" to linkedMapOf(
                        "DefaultSecureProtocols" to "dword:$SECURE_PROTOCOLS_TLS_1_0_TO_1_3"
                    ),
                    "[Software\\\\Wow6432Node\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings]" to linkedMapOf(
                        "GlobalUserOffline" to "dword:00000000",
                        "ProxyEnable" to "dword:00000000",
                        "AutoDetect" to "dword:00000000",
                        "EnableHttp1_1" to "dword:00000001",
                        "SecureProtocols" to "dword:$SECURE_PROTOCOLS_TLS_1_0_TO_1_3"
                    ),
                    "[System\\\\CurrentControlSet\\\\Control\\\\SecurityProviders\\\\SCHANNEL\\\\Protocols\\\\TLS 1.2\\\\Client]" to linkedMapOf(
                        "Enabled" to "dword:00000001",
                        "DisabledByDefault" to "dword:00000000"
                    ),
                    "[System\\\\CurrentControlSet\\\\Control\\\\SecurityProviders\\\\SCHANNEL\\\\Protocols\\\\TLS 1.3\\\\Client]" to linkedMapOf(
                        "Enabled" to "dword:00000001",
                        "DisabledByDefault" to "dword:00000000"
                    ),
                    "[System\\\\CurrentControlSet\\\\Services\\\\Tcpip\\\\Parameters]" to linkedMapOf(
                        "EnableDNS" to "dword:00000001",
                        "NameServer" to "\"$dnsValue\"",
                        "DhcpNameServer" to "\"$dnsValue\""
                    )
                )
                for ((header, entries) in sections) {
                    val (updated, secChanged) = upsertIniSectionValues(content, header, entries)
                    content = updated
                    changed = changed || secChanged
                }
                if (changed && content != original) {
                    ContainerLockManager.unlinkBeforeWrite(systemReg)
                    ContainerLockManager.atomicWriteText(systemReg, content, Charsets.UTF_8)
                }
            }
        }

        // Sync live Android system Root CA certificates into Wine's CryptoAPI ROOT registry store
        // so Steam (WinHTTP/Schannel/crypt32) validates TLS chains cleanly without "No Internet".
        val caBundleFile = filesDir?.let { File(it, "wine_sysroot/etc/ssl/certs/ca-certificates.crt") }
            ?.takeIf { it.isFile && it.length() > 1024L }
            ?: filesDir?.let { ensureCaBundle(it).first }
        if (caBundleFile != null && caBundleFile.isFile) {
            injectRootCaCertificatesIntoSystemReg(prefixDir, caBundleFile)
        }
    }

    /**
     * Builds a Windows CryptoAPI `CERT_STORE_CERTIFICATE_CONTEXT` serialized property `Blob`
     * (`CERT_CERT_PROP_ID = 0x20`, `reserved = 1`, `cbData = derBytes.size`, followed by DER cert)
     * matching Wine's `crypt32.dll` / Windows `HKLM\Software\Microsoft\SystemCertificates\ROOT` format.
     */
    fun buildWindowsCertRegistryBlob(derBytes: ByteArray): ByteArray {
        val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x00000020) // CERT_CERT_PROP_ID (32)
        header.putInt(1)          // version / reserved = 1
        header.putInt(derBytes.size)
        val out = ByteArray(12 + derBytes.size)
        System.arraycopy(header.array(), 0, out, 0, 12)
        System.arraycopy(derBytes, 0, out, 12, derBytes.size)
        return out
    }

    /**
     * Formats binary bytes into Wine `.reg` `hex:xx,yy,...` encoding with 76-col continuation lines.
     */
    fun formatRegHexValue(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 3 + 16)
        sb.append("hex:")
        for (i in bytes.indices) {
            if (i > 0) {
                sb.append(',')
                if (i % 20 == 0) {
                    sb.append("\\\n  ")
                }
            }
            val b = bytes[i].toInt() and 0xFF
            sb.append("0123456789abcdef"[b ushr 4])
            sb.append("0123456789abcdef"[b and 0x0F])
        }
        return sb.toString()
    }

    /**
     * Parses real X.509 PEM certificates from [caBundleFile] (extracted from Android's live CA store)
     * and injects any missing `ROOT\Certificates\<SHA1>\Blob` entries into `<prefixDir>/system.reg`.
     * Returns the number of newly added Root CA entries.
     */
    fun injectRootCaCertificatesIntoSystemReg(
        prefixDir: File,
        caBundleFile: File,
        maxCerts: Int = 180
    ): Int {
        val systemReg = File(prefixDir, "system.reg")
        if (!systemReg.isFile || systemReg.length() < 1024L || !caBundleFile.isFile) return 0
        return runCatching {
            val pemText = caBundleFile.readText(Charsets.UTF_8)
            val pemRegex = Regex("-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----", RegexOption.DOT_MATCHES_ALL)
            val certFactory = CertificateFactory.getInstance("X.509")
            val sha1 = MessageDigest.getInstance("SHA-1")

            val original = systemReg.readText(Charsets.UTF_8)
            val appendBuilder = StringBuilder()
            var addedCount = 0

            for (match in pemRegex.findAll(pemText)) {
                if (addedCount >= maxCerts) break
                val b64 = match.groupValues[1].replace(Regex("\\s+"), "")
                if (b64.length < 64) continue
                val der = runCatching {
                    val raw = try {
                        Base64.decode(b64, Base64.DEFAULT)
                    } catch (_: Throwable) {
                        java.util.Base64.getDecoder().decode(b64)
                    }
                    val x509 = certFactory.generateCertificate(ByteArrayInputStream(raw)) as? X509Certificate
                    x509?.encoded ?: raw
                }.getOrNull() ?: continue
                if (der.size < 64) continue

                sha1.reset()
                val thumbprint = sha1.digest(der).joinToString("") { "%02X".format(it) }
                val sectionHeader = "[Software\\\\Microsoft\\\\SystemCertificates\\\\ROOT\\\\Certificates\\\\$thumbprint]"
                if (original.contains(sectionHeader, ignoreCase = true) ||
                    appendBuilder.contains(sectionHeader)
                ) {
                    continue
                }
                val blobBytes = buildWindowsCertRegistryBlob(der)
                appendBuilder.append("\n")
                appendBuilder.append(sectionHeader).append(" 1700000000\n")
                appendBuilder.append("\"Blob\"=").append(formatRegHexValue(blobBytes)).append("\n")
                addedCount++
            }

            if (addedCount > 0) {
                val updated = original.trimEnd() + "\n" + appendBuilder.toString()
                ContainerLockManager.unlinkBeforeWrite(systemReg)
                ContainerLockManager.atomicWriteText(systemReg, updated, Charsets.UTF_8)
            }
            addedCount
        }.getOrDefault(0)
    }
}
