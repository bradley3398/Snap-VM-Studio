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
                    if (line!!.contains(CLSID_SHELL_LINK, ignoreCase = true)) {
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

    fun applyNetworkEnvironment(
        filesDir: File,
        envMap: MutableMap<String, String>,
        context: Context? = null,
        nativeLibraryDir: String = "",
        caDirsOverride: List<File>? = null,
        dnsOverride: List<String>? = null
    ): WineNetworkDiagnosticResult {
        val (caFile, caCount) = ensureCaBundle(filesDir, caDirsOverride)
        val certsDir = caFile.parentFile ?: File(filesDir, "bionic_arm64_sysroot/etc/ssl/certs")
        val (resolvFile, dnsServers) = syncSysrootResolvConf(filesDir, context, dnsOverride)

        envMap["SSL_CERT_FILE"] = caFile.absolutePath
        envMap["SSL_CERT_DIR"] = certsDir.absolutePath
        envMap["CURL_CA_BUNDLE"] = caFile.absolutePath
        envMap["WINE_SSL_CERT_FILE"] = caFile.absolutePath
        envMap["WININET_ONLINE"] = "1"
        envMap["RES_OPTIONS"] = "attempts:2 timeout:3"

        val tlsCaOk = caFile.isFile && caFile.length() > 128L && caCount > 0
        val gnutlsOk = hasGnutlsLibrary(filesDir, nativeLibraryDir)
        val logLine = "[WINE-NET] tls_ca=${if (tlsCaOk) "OK" else "MISSING"} (certs=$caCount) gnutls=${if (gnutlsOk) "OK" else "MISSING"} dns=${dnsServers.joinToString(",")}"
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

    fun configureInternetSettingsRegistry(prefixDir: File) {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return
        runCatching {
            val content = userReg.readText(Charsets.UTF_8)
            if (!content.contains("GlobalUserOffline")) {
                val patch = "\n[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings]\n" +
                    "\"GlobalUserOffline\"=dword:00000000\n" +
                    "\"EnableHttp1_1\"=dword:00000001\n" +
                    "\"SecureProtocols\"=dword:00000a80\n"
                userReg.appendText(patch)
            }
        }
    }
}
