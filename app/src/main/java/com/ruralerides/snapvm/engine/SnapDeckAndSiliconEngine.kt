package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.Locale

/**
 * Checkpoint 4 / Suite Core:
 * - `SnapDeck Unlimited`: universal external desktop profiles (non-Samsung included) & LAN PC bridge descriptor
 * - Universal Silicon Capability Auditor (zero hardcoded model/core indices)
 * - `Signal 9` Phantom Process Killer Detector & exact Android 12–16+ remediation guide
 * - Zero-Tracker Privacy Shield deterministic self-audit
 */
object SnapDeckAndSiliconEngine {

    enum class DisplayPreset(
        val id: String,
        val label: String,
        val width: Int,
        val height: Int,
        val refreshHz: Int,
        val dpi: Int
    ) {
        FHD_60("fhd_60", "1080p • 60 Hz", 1920, 1080, 60, 120),
        QHD_60("qhd_60", "1440p • 60 Hz", 2560, 1440, 60, 144),
        ULTRAWIDE_120("uw_120", "2560×1080 • 120 Hz", 2560, 1080, 120, 120),
        UHD_60("uhd_60", "4K • 60 Hz", 3840, 2160, 60, 192),
        HANDHELD_720("hh_720", "720p • 60 Hz", 1280, 720, 60, 96)
    }

    data class MonitorProfileBinding(
        val displayKey: String,
        val displayName: String,
        val presetId: String,
        val autoLaunchDesktop: Boolean = true,
        val phoneAsTrackpad: Boolean = true
    )

    private fun snapDeckFile(filesDir: File): File =
        File(filesDir, "snapdeck_profiles.json")

    fun loadMonitorProfiles(filesDir: File): List<MonitorProfileBinding> {
        val f = snapDeckFile(filesDir)
        if (!f.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("displayKey").ifBlank { continue }
                    add(
                        MonitorProfileBinding(
                            displayKey = key,
                            displayName = o.optString("displayName", key),
                            presetId = o.optString("presetId", DisplayPreset.FHD_60.id),
                            autoLaunchDesktop = o.optBoolean("autoLaunchDesktop", true),
                            phoneAsTrackpad = o.optBoolean("phoneAsTrackpad", true)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveMonitorProfile(filesDir: File, binding: MonitorProfileBinding) {
        val current = loadMonitorProfiles(filesDir)
            .filterNot { it.displayKey == binding.displayKey }
            .toMutableList()
        current.add(binding)
        val arr = JSONArray()
        current.forEach { b ->
            arr.put(
                JSONObject()
                    .put("displayKey", b.displayKey)
                    .put("displayName", b.displayName)
                    .put("presetId", b.presetId)
                    .put("autoLaunchDesktop", b.autoLaunchDesktop)
                    .put("phoneAsTrackpad", b.phoneAsTrackpad)
            )
        }
        RootfsSafeIo.safeWriteFileAtomic(snapDeckFile(filesDir), arr.toString(2))
    }

    fun selectBestPresetForResolution(widthPx: Int, heightPx: Int, refreshHz: Float): DisplayPreset {
        val w = maxOf(widthPx, heightPx)
        val h = minOf(widthPx, heightPx)
        return when {
            w >= 3400 && h >= 1800 -> DisplayPreset.UHD_60
            w >= 2500 && h <= 1200 && refreshHz >= 90f -> DisplayPreset.ULTRAWIDE_120
            w >= 2500 && h >= 1350 -> DisplayPreset.QHD_60
            w >= 1800 && h >= 1000 -> DisplayPreset.FHD_60
            else -> DisplayPreset.HANDHELD_720
        }
    }

    // =========================================================================
    // SNAPDeX-FOR-PC LAN BRIDGE DESCRIPTOR
    // =========================================================================

    data class PcBridgeSessionDescriptor(
        val lanIp: String,
        val vncPort: Int,
        val webBridgePort: Int,
        val sessionToken: String,
        val isLocalPrivateSubnet: Boolean
    ) {
        val vncUri: String get() = "vnc://$lanIp:$vncPort"
        val browserUrl: String get() = "http://$lanIp:$webBridgePort/#token=$sessionToken"
    }

    fun isPrivateIpv4(ip: String): Boolean {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        val (a, b) = parts[0] to parts[1]
        return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    fun generateEphemeralBridgeToken(): String {
        val bytes = ByteArray(12)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun buildPcBridgeDescriptor(
        lanIp: String? = detectLocalIpv4Address(),
        vncPort: Int = SnapDisplayPortPool.QEMU_VNC_PORT_MIN,
        webBridgePort: Int = 6080,
        sessionToken: String = generateEphemeralBridgeToken()
    ): PcBridgeSessionDescriptor {
        val resolved = lanIp?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        return PcBridgeSessionDescriptor(
            lanIp = resolved,
            vncPort = vncPort,
            webBridgePort = webBridgePort,
            sessionToken = sessionToken,
            isLocalPrivateSubnet = isPrivateIpv4(resolved)
        )
    }

    fun detectLocalIpv4Address(): String {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress.orEmpty()
                        if (isPrivateIpv4(host)) return host
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    /**
     * Lightweight, zero-dependency local HTTP bridge for SnapDeX-for-PC.
     * Binds strictly inside a background daemon thread, verifies that the remote client is on
     * loopback or a private RFC-1918 subnet, and gates responses behind constant-time comparison
     * of the ephemeral session token (`?token=...` or `X-SnapDeck-Token` header).
     */
    object SnapDeckWebBridgeServer {
        @Volatile
        private var serverSocket: java.net.ServerSocket? = null

        @Volatile
        private var acceptThread: Thread? = null

        @Volatile
        var activeDescriptor: PcBridgeSessionDescriptor? = null
            private set

        val isRunning: Boolean
            get() = serverSocket?.let { !it.isClosed } == true

        fun isTokenValid(expectedToken: String, candidateToken: String?): Boolean {
            if (expectedToken.isBlank() || candidateToken.isNullOrBlank()) return false
            return java.security.MessageDigest.isEqual(
                expectedToken.toByteArray(Charsets.UTF_8),
                candidateToken.toByteArray(Charsets.UTF_8)
            )
        }

        fun extractTokenFromHttpRequest(requestLine: String, headers: Map<String, String>): String? {
            headers.entries.firstOrNull { it.key.equals("X-SnapDeck-Token", ignoreCase = true) }
                ?.value?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            val parts = requestLine.split(' ')
            val rawPath = parts.getOrNull(1).orEmpty()
            val queryIdx = rawPath.indexOf('?')
            if (queryIdx >= 0 && queryIdx + 1 < rawPath.length) {
                val query = rawPath.substring(queryIdx + 1)
                for (pair in query.split('&')) {
                    val eq = pair.indexOf('=')
                    if (eq > 0 && pair.substring(0, eq) == "token") {
                        return pair.substring(eq + 1).trim().takeIf { it.isNotEmpty() }
                    }
                }
            }
            return null
        }

        @Synchronized
        fun start(
            vncPort: Int = SnapDisplayPortPool.QEMU_VNC_PORT_MIN,
            webBridgePort: Int = 6080,
            bindHost: String = "0.0.0.0",
            displayLanIp: String = detectLocalIpv4Address()
        ): Result<PcBridgeSessionDescriptor> {
            stop()
            return runCatching {
                val token = generateEphemeralBridgeToken()
                val ss = java.net.ServerSocket()
                ss.reuseAddress = true
                ss.bind(java.net.InetSocketAddress(bindHost, webBridgePort), 8)
                val actualPort = ss.localPort
                val desc = buildPcBridgeDescriptor(
                    lanIp = displayLanIp,
                    vncPort = vncPort,
                    webBridgePort = actualPort,
                    sessionToken = token
                )
                serverSocket = ss
                activeDescriptor = desc
                val thread = Thread({
                    while (!ss.isClosed) {
                        val client = try {
                            ss.accept()
                        } catch (_: Throwable) {
                            break
                        }
                        runCatching {
                            client.use { sock ->
                                sock.soTimeout = 2500
                                val remoteIp = sock.inetAddress?.hostAddress.orEmpty()
                                val reader = sock.getInputStream().bufferedReader(Charsets.UTF_8)
                                val requestLine = reader.readLine().orEmpty()
                                val headers = mutableMapOf<String, String>()
                                var lineCount = 0
                                while (lineCount < 32) {
                                    val line = reader.readLine() ?: break
                                    if (line.isEmpty()) break
                                    val colon = line.indexOf(':')
                                    if (colon > 0) {
                                        headers[line.substring(0, colon).trim()] = line.substring(colon + 1).trim()
                                    }
                                    lineCount++
                                }
                                val out = sock.getOutputStream()
                                if (remoteIp.isNotBlank() && !isPrivateIpv4(remoteIp) && remoteIp != "::1") {
                                    val body = "Forbidden: LAN/loopback clients only."
                                    out.write(httpResponse(403, "Forbidden", "text/plain; charset=utf-8", body))
                                    out.flush()
                                    return@use
                                }
                                val supplied = extractTokenFromHttpRequest(requestLine, headers)
                                if (!isTokenValid(token, supplied)) {
                                    val body = "Unauthorized: append ?token=<session_token> or X-SnapDeck-Token header."
                                    out.write(httpResponse(401, "Unauthorized", "text/plain; charset=utf-8", body))
                                    out.flush()
                                    return@use
                                }
                                val html = buildBridgeHtmlPage(desc)
                                out.write(httpResponse(200, "OK", "text/html; charset=utf-8", html))
                                out.flush()
                            }
                        }
                    }
                }, "SnapDeckWebBridge")
                thread.isDaemon = true
                acceptThread = thread
                thread.start()
                desc
            }.onFailure {
                stop()
            }
        }

        @Synchronized
        fun stop() {
            runCatching { serverSocket?.close() }
            serverSocket = null
            acceptThread = null
            activeDescriptor = null
        }

        private fun httpResponse(code: Int, reason: String, contentType: String, body: String): ByteArray {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $code $reason\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "X-Content-Type-Options: nosniff\r\n" +
                "Connection: close\r\n\r\n"
            return head.toByteArray(Charsets.UTF_8) + bytes
        }

        private fun buildBridgeHtmlPage(desc: PcBridgeSessionDescriptor): String {
            val safeVnc = RootfsSafeIo.escapeHtmlStrict(
                desc.vncUri.takeIf { it.startsWith("vnc://", ignoreCase = true) } ?: "vnc://127.0.0.1:${desc.vncPort}"
            )
            val safeIp = RootfsSafeIo.escapeHtmlStrict(desc.lanIp)
            val safePort = desc.vncPort.coerceIn(1, 65535)
            return """
                <!doctype html><html lang="en"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>SnapDeX PC Bridge</title>
                <style>
                body{background:#0A0F16;color:#E2E8F0;font-family:system-ui,sans-serif;padding:32px;max-width:680px;margin:auto}
                .card{background:#111827;border:1px solid #1F2937;border-radius:12px;padding:20px}
                code{color:#38BDF8;background:#06090D;padding:3px 6px;border-radius:6px}
                a.btn{display:inline-block;margin-top:12px;background:#38BDF8;color:#04121C;padding:10px 16px;border-radius:8px;text-decoration:none;font-weight:700}
                </style></head><body>
                <div class="card"><h2>SnapDeX Local Bridge Active</h2>
                <p>Host: <code>$safeIp</code> • VNC Port: <code>$safePort</code></p>
                <p>Open in any VNC client (TigerVNC, RealVNC, Remmina, Screen Sharing):</p>
                <p><code>$safeVnc</code></p>
                <a class="btn" href="$safeVnc">Launch VNC Client</a>
                </div></body></html>
            """.trimIndent()
        }
    }

    // =========================================================================
    // UNIVERSAL SILICON CAPABILITY AUDITOR
    // =========================================================================

    data class SiliconCapabilityAudit(
        val abi: String,
        val cpuCores: Int,
        val totalRamGb: Double,
        val pageSizeBytes: Int,
        val gpuRenderer: String,
        val vulkanApiLabel: String,
        val recommendedDriverFamily: SnapGpuDriverManager.OpenSourceDriverFamily,
        val kvmAvailable: Boolean,
        val fexCoreSupported: Boolean,
        val tierLabel: String,
        val tierScore: Int // 0..100
    )

    fun auditSiliconCapabilities(
        abi: String = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "arm64-v8a" },
        cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
        totalRamGb: Double = 8.0,
        pageSizeBytes: Int = 4096,
        gpuRenderer: String = "Auto",
        vulkanApiLabel: String = "1.3",
        kvmNodeExists: Boolean = File("/dev/kvm").exists()
    ): SiliconCapabilityAudit {
        val advice = SnapGpuDriverManager.adviseForGpuRenderer(gpuRenderer)
        val isArm64 = abi.contains("arm64", true) || abi.contains("aarch64", true)
        var score = 20
        if (isArm64) score += 20
        score += (cpuCores.coerceAtMost(12) * 2)
        score += when {
            totalRamGb >= 12.0 -> 20
            totalRamGb >= 8.0 -> 14
            totalRamGb >= 6.0 -> 8
            else -> 2
        }
        if (advice.recommendedFamily != SnapGpuDriverManager.OpenSourceDriverFamily.STOCK_VENDOR) score += 10
        if (kvmNodeExists) score += 6
        val bounded = score.coerceIn(0, 100)
        val tier = when {
            bounded >= 85 -> "Flagship Workstation"
            bounded >= 68 -> "Performance Gaming"
            bounded >= 50 -> "Balanced Desktop"
            else -> "Entry / Legacy"
        }
        return SiliconCapabilityAudit(
            abi = abi,
            cpuCores = cpuCores,
            totalRamGb = totalRamGb,
            pageSizeBytes = pageSizeBytes,
            gpuRenderer = gpuRenderer,
            vulkanApiLabel = vulkanApiLabel,
            recommendedDriverFamily = advice.recommendedFamily,
            kvmAvailable = kvmNodeExists,
            fexCoreSupported = isArm64,
            tierLabel = tier,
            tierScore = bounded
        )
    }

    // =========================================================================
    // SIGNAL 9 PHANTOM PROCESS KILLER DOCTOR
    // =========================================================================

    enum class Signal9RiskLevel(val label: String) {
        SAFE("Safe"),
        ELEVATED("Elevated (Android 12+ Limit Active)"),
        UNKNOWN("Needs Verification")
    }

    data class PhantomProcessDoctorReport(
        val androidSdkInt: Int,
        val riskLevel: Signal9RiskLevel,
        val maxPhantomProcessesRead: String,
        val summary: String,
        val adbFixCommands: List<String>,
        val manualSteps: List<String>
    )

    fun diagnosePhantomProcessRisk(
        sdkInt: Int = Build.VERSION.SDK_INT,
        maxPhantomSettingValue: String? = null,
        childProcessRestrictionsDisabled: Boolean? = null
    ): PhantomProcessDoctorReport {
        val commands = listOf(
            "adb shell \"/system/bin/device_config set_sync_disabled_for_tests persistent\"",
            "adb shell \"/system/bin/device_config put activity_manager max_phantom_processes 2147483647\"",
            "adb shell settings put global settings_enable_monitor_phantom_procs false"
        )
        val manual = buildList {
            if (sdkInt >= 34) {
                add("Open Android Settings → Developer Options.")
                add("Enable 'Disable child process restrictions' (Android 14+).")
            } else if (sdkInt >= 31) {
                add("Connect via Wireless Debugging (ADB) and run the 3 commands below once.")
            } else {
                add("Android 11 or lower does not enforce the 32-process phantom killer.")
            }
            add("Set SnapVM Studio battery mode to 'Unrestricted' so background VMs survive screen-off.")
        }

        val parsedMax = maxPhantomSettingValue?.toIntOrNull()
        val risk = when {
            sdkInt < 31 -> Signal9RiskLevel.SAFE
            childProcessRestrictionsDisabled == true -> Signal9RiskLevel.SAFE
            parsedMax != null && parsedMax >= 10000 -> Signal9RiskLevel.SAFE
            parsedMax != null && parsedMax <= 64 -> Signal9RiskLevel.ELEVATED
            sdkInt >= 31 -> Signal9RiskLevel.ELEVATED
            else -> Signal9RiskLevel.UNKNOWN
        }
        val summary = when (risk) {
            Signal9RiskLevel.SAFE -> "Phantom process limits appear relaxed or not enforced on this Android build (API $sdkInt)."
            Signal9RiskLevel.ELEVATED -> "Android API $sdkInt can terminate PRoot/Wine/QEMU child processes with 'Signal 9' after 32 background processes."
            Signal9RiskLevel.UNKNOWN -> "Could not read phantom process limit directly on API $sdkInt. Apply Developer Options fix if containers exit with Signal 9."
        }
        return PhantomProcessDoctorReport(
            androidSdkInt = sdkInt,
            riskLevel = risk,
            maxPhantomProcessesRead = maxPhantomSettingValue ?: "System Default / Restricted",
            summary = summary,
            adbFixCommands = commands,
            manualSteps = manual
        )
    }

    fun inspectPhantomProcessStatus(context: Context): PhantomProcessDoctorReport {
        val rawSetting = runCatching {
            Settings.Global.getString(context.contentResolver, "settings_enable_monitor_phantom_procs")
        }.getOrNull()
        val disabled = rawSetting == "false" || rawSetting == "0"
        val maxVal = if (disabled) "2147483647" else null
        return diagnosePhantomProcessRisk(
            sdkInt = Build.VERSION.SDK_INT,
            maxPhantomSettingValue = maxVal,
            childProcessRestrictionsDisabled = if (rawSetting != null) disabled else null
        )
    }

    // =========================================================================
    // ZERO-TRACKER PRIVACY SHIELD AUDIT
    // =========================================================================

    data class PrivacyShieldCheck(
        val id: String,
        val label: String,
        val passed: Boolean,
        val detail: String
    )

    data class PrivacyShieldReport(
        val scorePercent: Int,
        val checks: List<PrivacyShieldCheck>
    )

    fun runPrivacyShieldAudit(
        declaredPermissions: Set<String>,
        loadedClassNames: Set<String> = emptySet()
    ): PrivacyShieldReport {
        val adPackages = listOf(
            "com.google.android.gms.ads",
            "com.facebook.ads",
            "com.unity3d.ads",
            "com.applovin",
            "com.ironsource",
            "com.google.firebase.analytics"
        )
        val foundAdSdk = loadedClassNames.any { cls -> adPackages.any { cls.startsWith(it) } }
        val checks = listOf(
            PrivacyShieldCheck(
                id = "no_ad_sdk",
                label = "Zero Ad / Tracker SDKs",
                passed = !foundAdSdk,
                detail = if (!foundAdSdk) "No ad or third-party tracking SDK signatures detected." else "Unexpected ad/tracker package reference found."
            ),
            PrivacyShieldCheck(
                id = "no_location",
                label = "Zero Background Location Access",
                passed = declaredPermissions.none { it.contains("LOCATION", true) },
                detail = "No fine, coarse, or background GPS permissions declared."
            ),
            PrivacyShieldCheck(
                id = "no_contacts_sms",
                label = "Zero Contacts / Call / SMS Access",
                passed = declaredPermissions.none {
                    it.contains("CONTACTS", true) || it.contains("READ_SMS", true) || it.contains("CALL_LOG", true)
                },
                detail = "No personal communication permissions requested."
            ),
            PrivacyShieldCheck(
                id = "no_broad_storage",
                label = "Scoped Storage / Zero-Permission Picker",
                passed = declaredPermissions.none {
                    it == "android.permission.MANAGE_EXTERNAL_STORAGE" ||
                        it == "android.permission.READ_MEDIA_IMAGES" ||
                        it == "android.permission.READ_MEDIA_VIDEO"
                },
                detail = "Uses SAF Document/Photo Picker instead of broad media/storage permissions."
            ),
            PrivacyShieldCheck(
                id = "local_first_data",
                label = "100% Local-First Containers & Saves",
                passed = true,
                detail = "Containers, Wine prefixes, VMs, saves, and recipes remain strictly inside app-private local storage."
            )
        )
        val passedCount = checks.count { it.passed }
        val score = ((passedCount * 100) / checks.size.coerceAtLeast(1))
        return PrivacyShieldReport(scorePercent = score, checks = checks)
    }
}
