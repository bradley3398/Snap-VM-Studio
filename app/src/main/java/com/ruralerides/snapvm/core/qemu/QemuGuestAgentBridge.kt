package com.ruralerides.snapvm.core.qemu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Structured QEMU Guest-Agent (QGA) JSON-RPC Protocol Bridge & Live VM Telemetry Tracker
 * (`QemuGuestAgentBridge`).
 *
 * Encodes and decodes standard QEMU Guest-Agent (`org.qemu.guest_agent.0`) wire messages
 * over `qga.sock` with strict argument array serialization (zero shell string injection)
 * and publishes real-time VM telemetry via [telemetry].
 */
class QemuGuestAgentBridge {

    enum class GuestShutdownMode(val qgaMode: String) {
        POWERDOWN("powerdown"),
        REBOOT("reboot"),
        HALT("halt")
    }

    data class GuestOsInfo(
        val id: String,
        val name: String,
        val prettyName: String,
        val version: String,
        val kernelRelease: String,
        val machine: String
    )

    data class GuestNetworkInterface(
        val name: String,
        val hardwareAddress: String,
        val ipv4Addresses: List<String>,
        val ipv6Addresses: List<String>
    )

    data class GuestAgentCapabilities(
        val agentVersion: String,
        val supportedCommands: Set<String>
    )

    data class QemuRuntimeTelemetry(
        val vmId: String = "",
        val running: Boolean = false,
        val hypervisorTier: QemuHypervisorOrchestrator.HypervisorTier = QemuHypervisorOrchestrator.HypervisorTier.MTTCG_TURBO,
        val gpuBackendId: String = "turnip",
        val qmpConnected: Boolean = false,
        val qgaConnected: Boolean = false,
        val guestOsInfo: GuestOsInfo? = null,
        val guestInterfaces: List<GuestNetworkInterface> = emptyList(),
        val balloonTargetMb: Int = 0,
        val frozenFilesystemsCount: Int = 0,
        val lastClockSyncEpochNs: Long = 0L
    )

    private val _telemetry = MutableStateFlow(QemuRuntimeTelemetry())
    val telemetry: StateFlow<QemuRuntimeTelemetry> = _telemetry.asStateFlow()

    // --- QGA JSON-RPC Command Encoders ---

    fun buildPingCommand(): String = JSONObject().put("execute", "guest-ping").toString()

    fun buildInfoCommand(): String = JSONObject().put("execute", "guest-info").toString()

    fun buildGetOsInfoCommand(): String = JSONObject().put("execute", "guest-get-osinfo").toString()

    fun buildGetNetworkInterfacesCommand(): String =
        JSONObject().put("execute", "guest-network-get-interfaces").toString()

    fun buildSyncClockCommand(epochNanoseconds: Long = System.currentTimeMillis() * 1_000_000L): String =
        JSONObject().apply {
            put("execute", "guest-set-time")
            put("arguments", JSONObject().put("time", epochNanoseconds.coerceAtLeast(0L)))
        }.toString()

    fun buildFsFreezeCommand(): String = JSONObject().put("execute", "guest-fsfreeze-freeze").toString()

    fun buildFsThawCommand(): String = JSONObject().put("execute", "guest-fsfreeze-thaw").toString()

    fun buildShutdownCommand(mode: GuestShutdownMode = GuestShutdownMode.POWERDOWN): String =
        JSONObject().apply {
            put("execute", "guest-shutdown")
            put("arguments", JSONObject().put("mode", mode.qgaMode))
        }.toString()

    /**
     * Encodes `guest-exec` using strict structured `path` + `arg` array (never shell-concatenated).
     */
    fun buildGuestExecCommand(
        executablePath: String,
        args: List<String> = emptyList(),
        captureOutput: Boolean = true
    ): String {
        val cleanPath = executablePath.trim()
        require(cleanPath.isNotEmpty() && !cleanPath.contains('\u0000')) {
            "Invalid guest-exec executable path"
        }
        val argsJson = JSONArray()
        args.forEach { argsJson.put(it) }
        return JSONObject().apply {
            put("execute", "guest-exec")
            put(
                "arguments",
                JSONObject().apply {
                    put("path", cleanPath)
                    put("arg", argsJson)
                    put("capture-output", captureOutput)
                }
            )
        }.toString()
    }

    // --- QGA JSON-RPC Response Decoders ---

    fun parseGuestInfoResponse(rawJson: String): GuestAgentCapabilities? = runCatching {
        val root = JSONObject(rawJson)
        val ret = root.optJSONObject("return") ?: return null
        val ver = ret.optString("version", "").ifBlank { "unknown" }
        val cmds = mutableSetOf<String>()
        val arr = ret.optJSONArray("supported_commands")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optBoolean("enabled", true)) {
                    val name = item.optString("name", "").trim()
                    if (name.isNotEmpty()) cmds += name
                }
            }
        }
        GuestAgentCapabilities(agentVersion = ver, supportedCommands = cmds)
    }.getOrNull()

    fun parseOsInfoResponse(rawJson: String): GuestOsInfo? = runCatching {
        val root = JSONObject(rawJson)
        val ret = root.optJSONObject("return") ?: return null
        val info = GuestOsInfo(
            id = ret.optString("id", "unknown"),
            name = ret.optString("name", "Unknown Guest OS"),
            prettyName = ret.optString("pretty-name", ret.optString("name", "Unknown Guest OS")),
            version = ret.optString("version", ""),
            kernelRelease = ret.optString("kernel-release", ""),
            machine = ret.optString("machine", "")
        )
        _telemetry.update { it.copy(qgaConnected = true, guestOsInfo = info) }
        info
    }.getOrNull()

    fun parseNetworkInterfacesResponse(rawJson: String): List<GuestNetworkInterface> = runCatching {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("return") ?: return emptyList()
        val list = buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val ifaceName = item.optString("name", "").ifBlank { continue }
                val mac = item.optString("hardware-address", "")
                val ipv4 = mutableListOf<String>()
                val ipv6 = mutableListOf<String>()
                val ips = item.optJSONArray("ip-addresses")
                if (ips != null) {
                    for (j in 0 until ips.length()) {
                        val ipObj = ips.optJSONObject(j) ?: continue
                        val addr = ipObj.optString("ip-address", "").trim()
                        val type = ipObj.optString("ip-address-type", "").lowercase(Locale.US)
                        if (addr.isNotEmpty()) {
                            if (type == "ipv6") ipv6 += addr else ipv4 += addr
                        }
                    }
                }
                add(
                    GuestNetworkInterface(
                        name = ifaceName,
                        hardwareAddress = mac,
                        ipv4Addresses = ipv4,
                        ipv6Addresses = ipv6
                    )
                )
            }
        }
        _telemetry.update { it.copy(qgaConnected = true, guestInterfaces = list) }
        list
    }.getOrDefault(emptyList())

    fun parseFsFreezeCountResponse(rawJson: String): Int? = runCatching {
        val root = JSONObject(rawJson)
        if (!root.has("return")) return null
        val count = root.getInt("return")
        _telemetry.update { it.copy(qgaConnected = true, frozenFilesystemsCount = count.coerceAtLeast(0)) }
        count
    }.getOrNull()

    fun updateSessionTelemetry(
        vmId: String,
        running: Boolean,
        tier: QemuHypervisorOrchestrator.HypervisorTier,
        gpuBackendId: String,
        qmpConnected: Boolean = _telemetry.value.qmpConnected,
        balloonTargetMb: Int = _telemetry.value.balloonTargetMb
    ) {
        _telemetry.update {
            it.copy(
                vmId = vmId,
                running = running,
                hypervisorTier = tier,
                gpuBackendId = gpuBackendId,
                qmpConnected = qmpConnected,
                balloonTargetMb = balloonTargetMb
            )
        }
    }
}
