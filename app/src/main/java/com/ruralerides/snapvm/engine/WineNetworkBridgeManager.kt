package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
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
    val logLine: String
)

object WineNetworkBridgeManager {

    const val CLSID_SHELL_LINK = "{00021401-0000-0000-C000-000000000046}"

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
        val certsDir = File(filesDir, "bionic_arm64_sysroot/etc/ssl/certs").apply { mkdirs() }
        val caCertsFile = File(certsDir, "ca-certificates.crt")
        val caBundleAlias = File(certsDir, "ca-bundle.crt")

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
            }
            return caCertsFile to pemBlocks.size
        }

        if (caCertsFile.isFile && caCertsFile.length() > 128L) {
            val count = runCatching {
                caCertsFile.readText().split("-----BEGIN CERTIFICATE-----").size - 1
            }.getOrDefault(1).coerceAtLeast(1)
            return caCertsFile to count
        }

        runCatching {
            caCertsFile.writeText(FALLBACK_ROOT_PEM.trimIndent() + "\n", Charsets.UTF_8)
            caBundleAlias.writeText(FALLBACK_ROOT_PEM.trimIndent() + "\n", Charsets.UTF_8)
        }
        return caCertsFile to 1
    }

    /**
     * Generates `<bionicSysroot>/etc/resolv.conf` from active Android DNS (`ConnectivityManager`),
     * always appending `1.1.1.1` and `8.8.8.8` fallbacks so Wine/Steam/browsers resolve hostnames cleanly.
     */
    fun syncSysrootResolvConf(
        filesDir: File,
        context: Context? = null,
        dnsOverride: List<String>? = null
    ): Pair<File, List<String>> {
        val liveDns = dnsOverride ?: if (context != null) {
            AndroidHostDnsSync.readLiveHostIpv4Dns(context)
        } else {
            emptyList()
        }
        val ordered = LinkedHashSet<String>()
        liveDns.forEach { if (it.isNotBlank()) ordered.add(it.trim()) }
        ordered.add("1.1.1.1")
        ordered.add("8.8.8.8")
        val finalDns = ordered.toList()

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
        val (resolvFile, dnsServers) = syncSysrootResolvConf(filesDir, context, dnsOverride)
        val hostsFile = syncSysrootHostsAndResolverSupport(filesDir)
        if (prefixDir != null && prefixDir.isDirectory) {
            seedWindowsNetworkEtcFiles(prefixDir, dnsServers)
        }
        val bionicNetVerified = verifyBionicNetworkStack(wineRoot)

        envMap["SSL_CERT_FILE"] = caFile.absolutePath
        envMap["SSL_CERT_DIR"] = certsDir.absolutePath
        envMap["CURL_CA_BUNDLE"] = caFile.absolutePath
        envMap["WINE_SSL_CERT_FILE"] = caFile.absolutePath
        envMap["P11_KIT_NO_USER_CONFIG"] = "1"
        envMap["HOSTALIASES"] = hostsFile.absolutePath
        envMap["WININET_ONLINE"] = "1"
        envMap["WINHTTP_ONLINE"] = "1"
        envMap["RES_OPTIONS"] = "attempts:2 timeout:3"
        envMap["WINE_DNS_BIONIC_BRIDGE"] = if (bionicNetVerified) "1" else "0"
        envMap["WINE_NSIPROXY_BIONIC"] = if (bionicNetVerified) "1" else "0"

        val tlsCaOk = caFile.isFile && caFile.length() > 128L && caCount > 0
        val gnutlsOk = hasGnutlsLibrary(filesDir, nativeLibraryDir)
        val logLine = "[WINE-NET] tls_ca=${if (tlsCaOk) "OK" else "MISSING"} (certs=$caCount) gnutls=${if (gnutlsOk) "OK" else "MISSING"} bionic_dns=${if (bionicNetVerified) "OK" else "UNVERIFIED"} dns=${dnsServers.joinToString(",")}"
        return WineNetworkDiagnosticResult(
            caBundleFile = caFile,
            tlsCaOk = tlsCaOk,
            caCertCount = caCount,
            resolvConfFile = resolvFile,
            dnsServers = dnsServers,
            gnutlsOk = gnutlsOk,
            logLine = logLine
        )
    }

    fun configureInternetSettingsRegistry(
        prefixDir: File,
        dnsServers: List<String> = listOf("1.1.1.1", "8.8.8.8")
    ) {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return
        seedWindowsNetworkEtcFiles(prefixDir, dnsServers)

        val userReg = File(prefixDir, "user.reg")
        if (userReg.isFile && userReg.length() > 0L) {
            runCatching {
                var content = userReg.readText(Charsets.UTF_8)
                var changed = false
                if (content.contains("\"GlobalUserOffline\"=dword:00000001")) {
                    content = content.replace("\"GlobalUserOffline\"=dword:00000001", "\"GlobalUserOffline\"=dword:00000000")
                    changed = true
                }
                if (content.contains("\"ProxyEnable\"=dword:00000001")) {
                    content = content.replace("\"ProxyEnable\"=dword:00000001", "\"ProxyEnable\"=dword:00000000")
                    changed = true
                }
                if (!content.contains("GlobalUserOffline") || !content.contains("ProxyEnable")) {
                    val patch = "\n[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings]\n" +
                        "\"GlobalUserOffline\"=dword:00000000\n" +
                        "\"ProxyEnable\"=dword:00000000\n" +
                        "\"EnableHttp1_1\"=dword:00000001\n" +
                        "\"SecureProtocols\"=dword:00000a80\n"
                    content += patch
                    changed = true
                }
                if (changed) {
                    ContainerLockManager.unlinkBeforeWrite(userReg)
                    ContainerLockManager.atomicWriteText(userReg, content, Charsets.UTF_8)
                }
            }
        }

        val systemReg = File(prefixDir, "system.reg")
        if (systemReg.isFile && systemReg.length() > 0L) {
            runCatching {
                val sysContent = systemReg.readText(Charsets.UTF_8)
                if (!sysContent.contains("Services\\\\Tcpip\\\\Parameters", ignoreCase = true)) {
                    val dnsValue = dnsServers.joinToString(" ")
                    val tcpipPatch = "\n[System\\\\CurrentControlSet\\\\Services\\\\Tcpip\\\\Parameters]\n" +
                        "\"EnableDNS\"=dword:00000001\n" +
                        "\"NameServer\"=\"$dnsValue\"\n" +
                        "\"DhcpNameServer\"=\"$dnsValue\"\n"
                    ContainerLockManager.unlinkBeforeWrite(systemReg)
                    ContainerLockManager.atomicWriteText(systemReg, sysContent + tcpipPatch, Charsets.UTF_8)
                }
            }
        }
    }
}
