package com.ruralerides.snapvm.engine

import android.content.Context
import android.hardware.camera2.CameraManager
import android.hardware.usb.UsbManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/**
 * Checkpoint 4 / Workstation Ecosystem Suite:
 * - 30-second First-Run Onboarding Wizard persistence
 * - Global Command Palette (`Ctrl+K`) fuzzy search registry
 * - Built-in Remote Client (SSH / SFTP / VNC) bookmarks & real TCP reachability probe (ZERO plaintext passwords)
 * - Android Hardware Bridge live status descriptor
 * - `SnapFlow` deterministic local automation rules
 * - `SnapVerify` PII-free compatibility & hardware report generator
 */
object SnapWorkstationEcosystemEngine {

    // =========================================================================
    // 1. 30-SECOND ONBOARDING WIZARD STATE
    // =========================================================================

    enum class StarterTrack(val id: String, val label: String, val subtitle: String) {
        GAMING_CONSOLE("gaming", "Gaming Console", "SnapPlay carousel, Turnip/RADV advisor & gamepad overlay"),
        LINUX_WORKSTATION("linux", "Linux Workstation", "Debian/Ubuntu/Alpine PRoot desktops with HiDPI & audio"),
        WINDOWS_VM_LAB("vms", "Windows & OS VMs", "QEMU SnapUEFI, live snapshots & ISO library"),
        DEV_BOX("dev", "Developer Box", "OCI/Docker pulls, SnapPorts firewall & Git/SSH tools")
    }

    data class OnboardingState(
        val completed: Boolean = false,
        val selectedTrack: StarterTrack = StarterTrack.LINUX_WORKSTATION,
        val completedAtMs: Long = 0L
    )

    private fun onboardingFile(filesDir: File): File = File(filesDir, "snap_onboarding_state.json")

    fun loadOnboardingState(filesDir: File): OnboardingState {
        val f = onboardingFile(filesDir)
        if (!f.isFile) return OnboardingState(completed = false)
        return runCatching {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            val trackId = o.optString("selectedTrack", StarterTrack.LINUX_WORKSTATION.id)
            OnboardingState(
                completed = o.optBoolean("completed", false),
                selectedTrack = StarterTrack.entries.firstOrNull { it.id == trackId } ?: StarterTrack.LINUX_WORKSTATION,
                completedAtMs = o.optLong("completedAtMs", 0L)
            )
        }.getOrDefault(OnboardingState(completed = false))
    }

    fun saveOnboardingState(filesDir: File, state: OnboardingState) {
        val json = JSONObject()
            .put("completed", state.completed)
            .put("selectedTrack", state.selectedTrack.id)
            .put("completedAtMs", state.completedAtMs)
        RootfsSafeIo.safeWriteFileAtomic(onboardingFile(filesDir), json.toString(2))
    }

    // =========================================================================
    // 2. GLOBAL COMMAND PALETTE (`Ctrl+K`) FUZZY SEARCH
    // =========================================================================

    data class PaletteCommand(
        val id: String,
        val title: String,
        val subtitle: String,
        val category: String,
        val keywords: String = ""
    )

    fun fuzzyScorePaletteCommand(cmd: PaletteCommand, query: String): Int {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return 10
        val title = cmd.title.lowercase(Locale.ROOT)
        val hay = "$title ${cmd.subtitle.lowercase(Locale.ROOT)} ${cmd.category.lowercase(Locale.ROOT)} ${cmd.keywords.lowercase(Locale.ROOT)}"
        return when {
            title == q -> 100
            title.startsWith(q) -> 80
            title.contains(q) -> 60
            hay.contains(q) -> 40
            isSubsequence(q, title) -> 20
            else -> 0
        }
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        var ni = 0
        for (ch in haystack) {
            if (ni < needle.length && needle[ni] == ch) ni++
        }
        return ni == needle.length
    }

    fun searchPalette(commands: List<PaletteCommand>, query: String): List<PaletteCommand> =
        commands
            .map { it to fuzzyScorePaletteCommand(it, query) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<PaletteCommand, Int>> { it.second }.thenBy { it.first.title })
            .map { it.first }

    // =========================================================================
    // 3. REMOTE CLIENT (SSH / SFTP / VNC) — ZERO PLAINTEXT PASSWORDS
    // =========================================================================

    enum class RemoteProtocol(val label: String, val defaultPort: Int, val uriScheme: String) {
        SSH("SSH", 22, "ssh"),
        SFTP("SFTP", 22, "sftp"),
        VNC("VNC", 5900, "vnc")
    }

    enum class RemoteAuthMode(val label: String) {
        SSH_KEY("SSH Key (~/.ssh)"),
        INTERACTIVE_PROMPT("Prompt at Connect")
    }

    data class RemoteEndpointProfile(
        val id: String,
        val label: String,
        val protocol: RemoteProtocol,
        val host: String,
        val port: Int = protocol.defaultPort,
        val username: String = "",
        val authMode: RemoteAuthMode = RemoteAuthMode.SSH_KEY
    ) {
        fun buildUri(): String {
            val userPart = if (username.isNotBlank()) "${username.trim()}@" else ""
            return "${protocol.uriScheme}://$userPart${host.trim()}:$port"
        }
    }

    private fun remoteProfilesFile(filesDir: File): File = File(filesDir, "snap_remote_profiles.json")

    fun loadRemoteProfiles(filesDir: File): List<RemoteEndpointProfile> {
        val f = remoteProfilesFile(filesDir)
        if (!f.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val proto = RemoteProtocol.entries.firstOrNull { it.name == o.optString("protocol") }
                        ?: RemoteProtocol.SSH
                    val auth = RemoteAuthMode.entries.firstOrNull { it.name == o.optString("authMode") }
                        ?: RemoteAuthMode.SSH_KEY
                    add(
                        RemoteEndpointProfile(
                            id = o.optString("id", "rem_$i"),
                            label = o.optString("label", "Remote Host"),
                            protocol = proto,
                            host = o.optString("host", ""),
                            port = o.optInt("port", proto.defaultPort).coerceIn(1, 65535),
                            username = o.optString("username", ""),
                            authMode = auth
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveRemoteProfiles(filesDir: File, profiles: List<RemoteEndpointProfile>) {
        val arr = JSONArray()
        profiles.forEach { p ->
            // Strictly never persist passwords in JSON
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("label", p.label)
                    .put("protocol", p.protocol.name)
                    .put("host", p.host.trim())
                    .put("port", p.port.coerceIn(1, 65535))
                    .put("username", p.username.trim())
                    .put("authMode", p.authMode.name)
            )
        }
        RootfsSafeIo.safeWriteFileAtomic(remoteProfilesFile(filesDir), arr.toString(2))
    }

    fun validateRemoteProfile(profile: RemoteEndpointProfile): String? = when {
        profile.host.isBlank() -> "Host or IP address is required."
        profile.host.any { it.isWhitespace() || it == ';' || it == '|' || it == '&' } -> "Host contains invalid characters."
        profile.port !in 1..65535 -> "Port must be between 1 and 65535."
        else -> null
    }

    fun probeTcpReachability(host: String, port: Int, timeoutMs: Int = 1800): Pair<Boolean, Long> {
        val start = System.currentTimeMillis()
        return runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host.trim(), port.coerceIn(1, 65535)), timeoutMs.coerceIn(200, 5000))
            }
            true to (System.currentTimeMillis() - start)
        }.getOrDefault(false to (System.currentTimeMillis() - start))
    }

    // =========================================================================
    // 4. ANDROID HARDWARE BRIDGE LIVE STATUS
    // =========================================================================

    data class HardwareBridgePrefs(
        val clipboardBridgeEnabled: Boolean = true,
        val notificationMirrorEnabled: Boolean = false
    )

    private fun hardwareBridgePrefsFile(filesDir: File): File = File(filesDir, "snap_hw_bridge_prefs.json")

    fun loadHardwareBridgePrefs(filesDir: File): HardwareBridgePrefs {
        val f = hardwareBridgePrefsFile(filesDir)
        if (!f.isFile) return HardwareBridgePrefs()
        return runCatching {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            HardwareBridgePrefs(
                clipboardBridgeEnabled = o.optBoolean("clipboardBridgeEnabled", true),
                notificationMirrorEnabled = o.optBoolean("notificationMirrorEnabled", false)
            )
        }.getOrDefault(HardwareBridgePrefs())
    }

    fun saveHardwareBridgePrefs(filesDir: File, prefs: HardwareBridgePrefs) {
        val json = JSONObject()
            .put("clipboardBridgeEnabled", prefs.clipboardBridgeEnabled)
            .put("notificationMirrorEnabled", prefs.notificationMirrorEnabled)
        RootfsSafeIo.safeWriteFileAtomic(hardwareBridgePrefsFile(filesDir), json.toString(2))
    }

    data class HardwareBridgeSnapshot(
        val cameraCount: Int,
        val usbDeviceCount: Int,
        val clipboardBridgeEnabled: Boolean,
        val notificationMirrorEnabled: Boolean,
        val audioPassthroughReady: Boolean
    )

    fun readHardwareBridgeSnapshot(
        context: Context,
        clipboardBridgeEnabled: Boolean = true,
        notificationMirrorEnabled: Boolean = false
    ): HardwareBridgeSnapshot {
        val camCount = runCatching {
            (context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager)?.cameraIdList?.size ?: 0
        }.getOrDefault(0)
        val usbCount = runCatching {
            (context.getSystemService(Context.USB_SERVICE) as? UsbManager)?.deviceList?.size ?: 0
        }.getOrDefault(0)
        return HardwareBridgeSnapshot(
            cameraCount = camCount,
            usbDeviceCount = usbCount,
            clipboardBridgeEnabled = clipboardBridgeEnabled,
            notificationMirrorEnabled = notificationMirrorEnabled,
            audioPassthroughReady = true
        )
    }

    // =========================================================================
    // 5. `SnapFlow` LOCAL AUTOMATION ENGINE
    // =========================================================================

    enum class FlowTrigger(val label: String) {
        ON_MONITOR_CONNECT("External Monitor Connected"),
        ON_CHARGER_PLUGGED("Charger Connected"),
        ON_GAMEPAD_CONNECTED("Gamepad Connected"),
        ON_LOW_BATTERY("Battery ≤ 20%"),
        ON_THERMAL_HIGH("Temperature ≥ 44°C")
    }

    enum class FlowAction(val label: String) {
        APPLY_SNAPDECK_PROFILE("Apply SnapDeck Profile"),
        CAP_FPS_30("Cap FPS to 30"),
        CAP_FPS_60("Cap FPS to 60"),
        OPEN_SNAPPLAY("Open SnapPlay Console"),
        ENFORCE_LAN_LOCK("Lock LAN Ports (Localhost Only)"),
        ENABLE_POWER_SAVER("Switch to Eco Power Profile")
    }

    data class SnapFlowRule(
        val id: String,
        val name: String,
        val trigger: FlowTrigger,
        val action: FlowAction,
        val enabled: Boolean = true
    )

    private fun snapFlowFile(filesDir: File): File = File(filesDir, "snapflow_rules.json")

    fun loadSnapFlowRules(filesDir: File): List<SnapFlowRule> {
        val f = snapFlowFile(filesDir)
        if (!f.isFile) return defaultSnapFlowRules()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val t = FlowTrigger.entries.firstOrNull { it.name == o.optString("trigger") } ?: continue
                    val a = FlowAction.entries.firstOrNull { it.name == o.optString("action") } ?: continue
                    add(
                        SnapFlowRule(
                            id = o.optString("id", "flow_$i"),
                            name = o.optString("name", "${t.label} → ${a.label}"),
                            trigger = t,
                            action = a,
                            enabled = o.optBoolean("enabled", true)
                        )
                    )
                }
            }
        }.getOrDefault(defaultSnapFlowRules())
    }

    fun defaultSnapFlowRules(): List<SnapFlowRule> = listOf(
        SnapFlowRule("flow_monitor", "Dock Mode", FlowTrigger.ON_MONITOR_CONNECT, FlowAction.APPLY_SNAPDECK_PROFILE, true),
        SnapFlowRule("flow_gamepad", "Console Mode", FlowTrigger.ON_GAMEPAD_CONNECTED, FlowAction.OPEN_SNAPPLAY, true),
        SnapFlowRule("flow_heat", "Thermal Cruise", FlowTrigger.ON_THERMAL_HIGH, FlowAction.CAP_FPS_30, true),
        SnapFlowRule("flow_low_bat", "Low Battery Eco", FlowTrigger.ON_LOW_BATTERY, FlowAction.ENABLE_POWER_SAVER, true)
    )

    fun saveSnapFlowRules(filesDir: File, rules: List<SnapFlowRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("trigger", r.trigger.name)
                    .put("action", r.action.name)
                    .put("enabled", r.enabled)
            )
        }
        RootfsSafeIo.safeWriteFileAtomic(snapFlowFile(filesDir), arr.toString(2))
    }

    fun evaluateFlowTrigger(rules: List<SnapFlowRule>, trigger: FlowTrigger): List<FlowAction> =
        rules.filter { it.enabled && it.trigger == trigger }.map { it.action }

    // =========================================================================
    // 6. `SnapVerify` PII-FREE COMPATIBILITY REPORT
    // =========================================================================

    fun buildSnapVerifyReportJson(
        silicon: SnapDeckAndSiliconEngine.SiliconCapabilityAudit,
        signal9: SnapDeckAndSiliconEngine.PhantomProcessDoctorReport,
        privacy: SnapDeckAndSiliconEngine.PrivacyShieldReport,
        storageTotalBytes: Long,
        activeSessionsCount: Int
    ): String = JSONObject()
        .put("schema", "snapverify.v1")
        .put("abi", silicon.abi)
        .put("cpuCores", silicon.cpuCores)
        .put("pageSizeBytes", silicon.pageSizeBytes)
        .put("gpuRenderer", silicon.gpuRenderer)
        .put("recommendedDriver", silicon.recommendedDriverFamily.label)
        .put("tierLabel", silicon.tierLabel)
        .put("tierScore", silicon.tierScore)
        .put("kvmAvailable", silicon.kvmAvailable)
        .put("fexCoreSupported", silicon.fexCoreSupported)
        .put("signal9Risk", signal9.riskLevel.name)
        .put("privacyShieldScore", privacy.scorePercent)
        .put("storageUsedLabel", SnapPowerAndStorageSuiteEngine.formatBytesHuman(storageTotalBytes))
        .put("activeSessions", activeSessionsCount)
        .toString(2)
}
