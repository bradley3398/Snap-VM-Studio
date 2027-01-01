package com.ruralerides.snapvm.engine

import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets

data class QmpResponse(
    val success: Boolean,
    val rawJson: String,
    val message: String
)

data class QmpVmSnapshotInfo(
    val id: String,
    val tag: String,
    val vmSize: String,
    val date: String,
    val vmClock: String
)

data class QmpCpuThreadInfo(
    val cpuIndex: Int,
    val threadId: Long?,
    val arch: String = "arm",
    val halted: Boolean = false
)

data class QmpBlockDeviceInfo(
    val device: String,
    val insertedFile: String?,
    val readOnly: Boolean,
    val removable: Boolean,
    val trayOpen: Boolean,
    val driverFormat: String? = null,
    val backingFile: String? = null
)

data class QmpLiveInspectorSnapshot(
    val running: Boolean = false,
    val status: String = "unknown",
    val qemuVersion: String = "unknown",
    val kvmEnabled: Boolean = false,
    val kvmPresent: Boolean = false,
    val balloonActualMb: Int? = null,
    val blockDevices: List<QmpBlockDeviceInfo> = emptyList(),
    val cpuThreads: List<QmpCpuThreadInfo> = emptyList(),
    val refreshedAtMs: Long = System.currentTimeMillis()
)

/**
 * Real QEMU Monitor Protocol (QMP) client communicating over a local AF_UNIX filesystem socket
 * (`-qmp unix:<path>,server,nowait`) to control a running QEMU process:
 * - `stop` (pause VM)
 * - `cont` (resume VM)
 * - `system_reset` (hard reset VM)
 * - `system_powerdown` (graceful ACPI shutdown)
 * - `quit` (terminate QEMU)
 * - `human-monitor-command` -> `savevm <tag>`, `loadvm <tag>`, `delvm <tag>`
 * - `blockdev-change-medium` -> hot-swap CD-ROM ISO image while running
 */
class QmpClient {

    private val qmpMutex = Mutex()

    suspend fun pauseVm(socketPath: String): QmpResponse =
        executeCommand(socketPath, """{"execute":"stop"}""", "VM Paused via QMP")

    suspend fun resumeVm(socketPath: String): QmpResponse =
        executeCommand(socketPath, """{"execute":"cont"}""", "VM Resumed via QMP")

    suspend fun resetVm(socketPath: String): QmpResponse =
        executeCommand(socketPath, """{"execute":"system_reset"}""", "System Reset dispatched via QMP")

    suspend fun powerdownVm(socketPath: String): QmpResponse =
        executeCommand(socketPath, """{"execute":"system_powerdown"}""", "ACPI Powerdown signal sent via QMP")

    suspend fun quitVm(socketPath: String, timeoutMs: Int = 2_000): QmpResponse =
        executeCommand(socketPath, """{"execute":"quit"}""", "QEMU Quit dispatched via QMP", timeoutMs = timeoutMs)

    suspend fun saveSnapshot(socketPath: String, tag: String): QmpResponse {
        val safeTag = sanitizeQmpString(tag)
        val payload = """{"execute":"human-monitor-command","arguments":{"command-line":"savevm $safeTag"}}"""
        return executeCommand(
            socketPath = socketPath,
            jsonCommand = payload,
            successLabel = "Saved VM snapshot '$safeTag'",
            timeoutMs = HEAVY_COMMAND_TIMEOUT_MS
        )
    }

    suspend fun listSnapshots(socketPath: String): Pair<Boolean, List<QmpVmSnapshotInfo>> {
        val payload = """{"execute":"human-monitor-command","arguments":{"command-line":"info snapshots"}}"""
        val res = executeCommand(
            socketPath = socketPath,
            jsonCommand = payload,
            successLabel = "Queried QCOW2 snapshots",
            timeoutMs = DEFAULT_COMMAND_TIMEOUT_MS
        )
        if (!res.success) return false to emptyList()
        val rawReturn = runCatching { JSONObject(res.rawJson).optString("return", "") }.getOrDefault("")
        return true to parseInfoSnapshotsOutput(rawReturn)
    }

    /**
     * Crash-safe quiesced live snapshot:
     * 1. Issues `guest-fsfreeze-freeze` on `guestAgentSocketPath` (if available).
     * 2. Executes `savevm <tag>` over QMP.
     * 3. **Always** invokes `guest-fsfreeze-thaw` inside `finally` even if `savevm` fails or throws,
     *    preventing a permanently frozen guest filesystem.
     */
    suspend fun saveQuiescedSnapshot(
        qmpSocketPath: String,
        guestAgentSocketPath: String?,
        tag: String,
        freezeExecutor: (suspend (String) -> QmpResponse)? = null,
        thawExecutor: (suspend (String) -> QmpResponse)? = null,
        snapshotExecutor: (suspend (String, String) -> QmpResponse)? = null
    ): QmpResponse {
        val safeTag = sanitizeQmpString(tag)
        var frozen = false
        val qgaPath = guestAgentSocketPath?.takeIf {
            it.isNotBlank() && (freezeExecutor != null || File(it).exists())
        }
        if (qgaPath != null) {
            val freezeRes = if (freezeExecutor != null) {
                freezeExecutor(qgaPath)
            } else {
                executeGuestAgentCommand(qgaPath, """{"execute":"guest-fsfreeze-freeze"}""", "Guest FS frozen")
            }
            frozen = freezeRes.success
        }
        return try {
            if (snapshotExecutor != null) {
                snapshotExecutor(qmpSocketPath, safeTag)
            } else {
                saveSnapshot(qmpSocketPath, safeTag)
            }
        } finally {
            if (frozen && qgaPath != null) {
                runCatching {
                    if (thawExecutor != null) {
                        thawExecutor(qgaPath)
                    } else {
                        executeGuestAgentCommand(qgaPath, """{"execute":"guest-fsfreeze-thaw"}""", "Guest FS thawed")
                    }
                }
            }
        }
    }

    suspend fun executeGuestAgentCommand(
        guestAgentSocketPath: String,
        jsonCommand: String,
        successLabel: String,
        timeoutMs: Int = DEFAULT_COMMAND_TIMEOUT_MS
    ): QmpResponse = withContext(Dispatchers.IO) {
        val sockFile = File(guestAgentSocketPath)
        if (!sockFile.exists()) {
            return@withContext QmpResponse(false, "", "Guest Agent socket not active at $guestAgentSocketPath")
        }
        val localSocket = LocalSocket()
        try {
            localSocket.connect(LocalSocketAddress(guestAgentSocketPath, LocalSocketAddress.Namespace.FILESYSTEM))
            localSocket.soTimeout = timeoutMs.coerceAtLeast(DEFAULT_COMMAND_TIMEOUT_MS)
            val reader = BufferedReader(InputStreamReader(localSocket.inputStream, StandardCharsets.UTF_8))
            val writer = OutputStreamWriter(localSocket.outputStream, StandardCharsets.UTF_8)
            writer.write(jsonCommand + "\n")
            writer.flush()
            val reply = reader.readLine().orEmpty()
            evaluateQmpReply(reply, successLabel)
        } catch (e: Exception) {
            QmpResponse(false, "", "QGA socket error: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { localSocket.close() }
        }
    }

    suspend fun loadSnapshot(socketPath: String, tag: String): QmpResponse {
        val safeTag = sanitizeQmpString(tag)
        val payload = """{"execute":"human-monitor-command","arguments":{"command-line":"loadvm $safeTag"}}"""
        return executeCommand(
            socketPath = socketPath,
            jsonCommand = payload,
            successLabel = "Restored VM snapshot '$safeTag'",
            timeoutMs = HEAVY_COMMAND_TIMEOUT_MS
        )
    }

    suspend fun deleteSnapshot(socketPath: String, tag: String): QmpResponse {
        val safeTag = sanitizeQmpString(tag)
        val payload = """{"execute":"human-monitor-command","arguments":{"command-line":"delvm $safeTag"}}"""
        return executeCommand(
            socketPath = socketPath,
            jsonCommand = payload,
            successLabel = "Deleted VM snapshot '$safeTag'",
            timeoutMs = HEAVY_COMMAND_TIMEOUT_MS
        )
    }

    suspend fun hotSwapCdromIso(socketPath: String, newIsoFilePath: String): QmpResponse {
        val escapedPath = newIsoFilePath.replace("\\", "\\\\").replace("\"", "\\\"")
        val primaryPayload = """{"execute":"blockdev-change-medium","arguments":{"id":"scsi_cdrom0","filename":"$escapedPath","format":"raw","read-only-mode":"read-only"}}"""
        val res = executeCommand(socketPath, primaryPayload, "Hot-swapped CD-ROM ISO to $newIsoFilePath")
        if (res.success) return res
        val fallbackPayload = """{"execute":"blockdev-change-medium","arguments":{"device":"cdrom0","filename":"$escapedPath","format":"raw","read-only-mode":"read-only"}}"""
        val devRes = executeCommand(socketPath, fallbackPayload, "Hot-swapped CD-ROM ISO to $newIsoFilePath")
        if (devRes.success) return devRes
        val hmpCd0Res = runHumanMonitorCommand(socketPath, "change cd0 $newIsoFilePath")
        if (hmpCd0Res.success) {
            return hmpCd0Res.copy(message = "Hot-swapped CD-ROM (cd0) ISO to $newIsoFilePath")
        }
        return devRes
    }

    suspend fun ejectCdromIso(socketPath: String): QmpResponse {
        val primaryPayload = """{"execute":"eject","arguments":{"id":"scsi_cdrom0","force":true}}"""
        val res = executeCommand(socketPath, primaryPayload, "Ejected CD-ROM medium via QMP")
        if (res.success) return res
        val fallbackPayload = """{"execute":"eject","arguments":{"device":"cdrom0","force":true}}"""
        val devRes = executeCommand(socketPath, fallbackPayload, "Ejected CD-ROM medium via QMP")
        if (devRes.success) return devRes
        val hmpCd0Res = runHumanMonitorCommand(socketPath, "eject cd0")
        if (hmpCd0Res.success) {
            return hmpCd0Res.copy(message = "Ejected CD-ROM (cd0) via QMP")
        }
        return devRes
    }

    suspend fun hotSwapSecondaryCdromIso(socketPath: String, newIsoFilePath: String): QmpResponse {
        val escapedPath = newIsoFilePath.replace("\\", "\\\\").replace("\"", "\\\"")
        val primaryPayload = """{"execute":"blockdev-change-medium","arguments":{"id":"scsi_cdrom1","filename":"$escapedPath","format":"raw","read-only-mode":"read-only"}}"""
        val res = executeCommand(socketPath, primaryPayload, "Hot-swapped secondary driver CD-ROM (cdrom1) to $newIsoFilePath")
        if (res.success) return res
        val fallbackPayload = """{"execute":"blockdev-change-medium","arguments":{"device":"cdrom1","filename":"$escapedPath","format":"raw","read-only-mode":"read-only"}}"""
        val devRes = executeCommand(socketPath, fallbackPayload, "Hot-swapped secondary driver CD-ROM (cdrom1) to $newIsoFilePath")
        if (devRes.success) return devRes
        val hmpRes = runHumanMonitorCommand(socketPath, "change cdrom1 $newIsoFilePath")
        if (hmpRes.success) {
            return hmpRes.copy(message = "Hot-swapped secondary driver CD-ROM (cdrom1) to $newIsoFilePath")
        }
        return devRes
    }

    suspend fun ejectSecondaryCdromIso(socketPath: String): QmpResponse {
        val primaryPayload = """{"execute":"eject","arguments":{"id":"scsi_cdrom1","force":true}}"""
        val res = executeCommand(socketPath, primaryPayload, "Ejected secondary driver CD-ROM (cdrom1) via QMP")
        if (res.success) return res
        val fallbackPayload = """{"execute":"eject","arguments":{"device":"cdrom1","force":true}}"""
        val devRes = executeCommand(socketPath, fallbackPayload, "Ejected secondary driver CD-ROM (cdrom1) via QMP")
        if (devRes.success) return devRes
        val hmpRes = runHumanMonitorCommand(socketPath, "eject cdrom1")
        if (hmpRes.success) {
            return hmpRes.copy(message = "Ejected secondary driver CD-ROM (cdrom1) via QMP")
        }
        return devRes
    }

    suspend fun captureScreenshot(socketPath: String, outputFilePath: String): QmpResponse {
        val escapedPath = outputFilePath.replace("\\", "\\\\").replace("\"", "\\\"")
        val payload = """{"execute":"screendump","arguments":{"filename":"$escapedPath"}}"""
        return executeCommand(socketPath, payload, "Captured VM framebuffer screenshot to $outputFilePath", timeoutMs = 15_000)
    }

    suspend fun runHumanMonitorCommand(socketPath: String, hmpCommand: String): QmpResponse {
        val trimmedCmd = hmpCommand.trim()
        val escapedCmd = trimmedCmd.replace("\\", "\\\\").replace("\"", "\\\"")
        val payload = """{"execute":"human-monitor-command","arguments":{"command-line":"$escapedCmd"}}"""
        val cmdTimeout = if (
            trimmedCmd.startsWith("savevm", ignoreCase = true) ||
            trimmedCmd.startsWith("loadvm", ignoreCase = true) ||
            trimmedCmd.startsWith("delvm", ignoreCase = true) ||
            trimmedCmd.startsWith("dump", ignoreCase = true)
        ) {
            HEAVY_COMMAND_TIMEOUT_MS
        } else {
            DEFAULT_COMMAND_TIMEOUT_MS
        }
        return executeCommand(socketPath, payload, "HMP '$hmpCommand' executed", timeoutMs = cmdTimeout)
    }

    suspend fun queryStatus(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"query-status"}""", "Queried live QEMU VM status")
    }

    suspend fun setBalloonMemoryMb(socketPath: String, targetMb: Int): QmpResponse {
        val bytes = targetMb.coerceAtLeast(256).toLong() * 1024L * 1024L
        val payload = """{"execute":"balloon","arguments":{"value":$bytes}}"""
        return executeCommand(socketPath, payload, "Adjusted VirtIO Memory Balloon to ${targetMb}MB")
    }

    suspend fun queryBalloon(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"query-balloon"}""", "Queried VirtIO balloon RAM")
    }

    suspend fun systemWakeup(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"system_wakeup"}""", "Sent ACPI System Wakeup via QMP")
    }

    suspend fun queryCpusFast(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"query-cpus-fast"}""", "Queried active vCPU threads")
    }

    suspend fun queryVersion(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"query-version"}""", "Queried QEMU version via QMP")
    }

    suspend fun queryKvm(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"query-kvm"}""", "Queried KVM acceleration state via QMP")
    }

    suspend fun queryBlock(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"query-block"}""", "Queried block devices via QMP")
    }

    suspend fun setLinkStatus(socketPath: String, netDeviceName: String = "net0", up: Boolean): QmpResponse {
        val payload = buildSetLinkJson(netDeviceName, up)
        val stateLabel = if (up) "UP" else "DOWN"
        return executeCommand(socketPath, payload, "Guest NIC '$netDeviceName' link set $stateLabel via QMP")
    }

    suspend fun setVncPassword(socketPath: String, password: String?): QmpResponse {
        return if (password.isNullOrBlank()) {
            executeCommand(
                socketPath,
                """{"execute":"expire_password","arguments":{"protocol":"vnc","time":"now"}}""",
                "Cleared VNC password via QMP"
            )
        } else {
            val escaped = password.replace("\\", "\\\\").replace("\"", "\\\"")
            executeCommand(
                socketPath,
                """{"execute":"set_password","arguments":{"protocol":"vnc","password":"$escaped","connected":"keep"}}""",
                "Set one-time VNC password via QMP"
            )
        }
    }

    suspend fun hotPlugUsbDrive(
        socketPath: String,
        hostFilePath: String,
        isIso: Boolean = false,
        deviceId: String = "usbstick1"
    ): QmpResponse {
        val cleanId = sanitizeQmpString(deviceId)
        val driveId = "${cleanId}_drv"
        val hmpCmd = buildHotPlugDriveHmpCommand(driveId, hostFilePath, isIso)
        val addRes = runHumanMonitorCommand(socketPath, hmpCmd)
        if (!addRes.success) return addRes
        val devPayload = """{"execute":"device_add","arguments":{"driver":"usb-storage","id":"$cleanId","drive":"$driveId","removable":true}}"""
        val devRes = executeCommand(socketPath, devPayload, "Hot-plugged USB storage '$cleanId' (${File(hostFilePath).name})")
        if (!devRes.success) {
            runHumanMonitorCommand(socketPath, "drive_del $driveId")
        }
        return devRes
    }

    suspend fun hotUnplugUsbDrive(
        socketPath: String,
        deviceId: String = "usbstick1"
    ): QmpResponse {
        val cleanId = sanitizeQmpString(deviceId)
        val delRes = executeCommand(
            socketPath,
            """{"execute":"device_del","arguments":{"id":"$cleanId"}}""",
            "Removed hot-plugged USB device '$cleanId'"
        )
        runHumanMonitorCommand(socketPath, "drive_del ${cleanId}_drv")
        return delRes
    }

    suspend fun hotPlugUsbRedir(
        socketPath: String,
        deviceId: Int,
        usbRedirSocketPath: String,
        usbBusName: String? = null
    ): QmpResponse {
        val chId = "usbredir_ch_$deviceId"
        val devId = "usbredir_dev_$deviceId"
        val escapedPath = usbRedirSocketPath.replace("\\", "\\\\").replace("\"", "\\\"")
        val chardevPayload =
            """{"execute":"chardev-add","arguments":{"id":"$chId","backend":{"type":"socket","data":{"addr":{"type":"unix","data":{"path":"$escapedPath"}},"server":true,"wait":false}}}}"""
        val chRes = executeCommand(
            socketPath,
            chardevPayload,
            "Added usb-redir chardev '$chId'"
        )
        if (!chRes.success) return chRes
        val safeBus = usbBusName?.let { sanitizeQmpString(it) }?.takeIf { it.isNotBlank() }
        val busPart = if (safeBus != null) ""","bus":"$safeBus"""" else ""
        val devPayload =
            """{"execute":"device_add","arguments":{"driver":"usb-redir","id":"$devId","chardev":"$chId"$busPart}}"""
        val devRes = executeCommand(
            socketPath,
            devPayload,
            "Hot-plugged usb-redir device '$devId'"
        )
        if (!devRes.success) {
            executeCommand(
                socketPath,
                """{"execute":"chardev-remove","arguments":{"id":"$chId"}}""",
                "Rolled back usb-redir chardev '$chId'"
            )
        }
        return devRes
    }

    suspend fun hotUnplugUsbRedir(
        socketPath: String,
        deviceId: Int
    ): QmpResponse {
        val chId = "usbredir_ch_$deviceId"
        val devId = "usbredir_dev_$deviceId"
        val delRes = executeCommand(
            socketPath,
            """{"execute":"device_del","arguments":{"id":"$devId"}}""",
            "Removed hot-plugged usb-redir device '$devId'"
        )
        executeCommand(
            socketPath,
            """{"execute":"chardev-remove","arguments":{"id":"$chId"}}""",
            "Removed usb-redir chardev '$chId'"
        )
        return delRes
    }

    suspend fun injectNmi(socketPath: String): QmpResponse {
        return executeCommand(socketPath, """{"execute":"inject-nmi"}""", "Injected Non-Maskable Interrupt (NMI) via QMP")
    }

    suspend fun dumpGuestMemory(
        socketPath: String,
        outputFilePath: String,
        format: String = "win-dmp"
    ): QmpResponse {
        val escapedPath = outputFilePath.replace("\\", "\\\\").replace("\"", "\\\"")
        val safeFmt = sanitizeQmpString(format).ifBlank { "win-dmp" }
        val payload = """{"execute":"dump-guest-memory","arguments":{"paging":false,"protocol":"file:$escapedPath","format":"$safeFmt"}}"""
        return executeCommand(
            socketPath = socketPath,
            jsonCommand = payload,
            successLabel = "Exported guest crash dump ($safeFmt) to $outputFilePath",
            timeoutMs = HEAVY_COMMAND_TIMEOUT_MS
        )
    }

    suspend fun queryLiveInspectorSnapshot(socketPath: String): QmpLiveInspectorSnapshot? = withContext(Dispatchers.IO) {
        val socketFile = File(socketPath)
        if (!socketFile.exists()) return@withContext null

        qmpMutex.withLock {
            val localSocket = LocalSocket()
            try {
                localSocket.connect(
                    LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM)
                )
                localSocket.soTimeout = 2500

                val reader = BufferedReader(InputStreamReader(localSocket.inputStream, StandardCharsets.UTF_8))
                val writer = OutputStreamWriter(localSocket.outputStream, StandardCharsets.UTF_8)

                val greeting = readQmpGreeting(reader)
                if (!isQmpGreetingLine(greeting)) return@withLock null

                writer.write("""{"execute":"qmp_capabilities"}""" + "\n")
                writer.flush()
                readNonEventReply(reader)

                fun runRaw(cmd: String): String {
                    writer.write(cmd + "\n")
                    writer.flush()
                    return readNonEventReply(reader)
                }

                val statusRaw = runRaw("""{"execute":"query-status"}""")
                val versionRaw = runRaw("""{"execute":"query-version"}""")
                val kvmRaw = runRaw("""{"execute":"query-kvm"}""")
                val balloonRaw = runRaw("""{"execute":"query-balloon"}""")
                val blockRaw = runRaw("""{"execute":"query-block"}""")
                val cpusRaw = runRaw("""{"execute":"query-cpus-fast"}""")

                val (running, statusStr) = parseStatusJson(statusRaw)
                val versionStr = parseVersionJson(versionRaw)
                val (kvmEnabled, kvmPresent) = parseKvmJson(kvmRaw)
                val balloonMb = parseBalloonMbJson(balloonRaw)
                val blocks = parseBlockJson(blockRaw)
                val cpuThreads = parseCpusFastJson(cpusRaw)

                QmpLiveInspectorSnapshot(
                    running = running,
                    status = statusStr,
                    qemuVersion = versionStr,
                    kvmEnabled = kvmEnabled,
                    kvmPresent = kvmPresent,
                    balloonActualMb = balloonMb,
                    blockDevices = blocks,
                    cpuThreads = cpuThreads,
                    refreshedAtMs = System.currentTimeMillis()
                )
            } catch (_: Exception) {
                null
            } finally {
                try {
                    localSocket.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun readQmpGreeting(reader: BufferedReader): String {
        return Companion.readQmpGreeting(reader)
    }

    private fun readNonEventReply(reader: BufferedReader): String {
        return Companion.readNonEventReply(reader)
    }

    suspend fun sendKeys(
        socketPath: String,
        qcodes: List<String>,
        holdTimeMs: Int = 150
    ): QmpResponse {
        val payload = buildSendKeyJson(qcodes, holdTimeMs)
        return executeCommand(socketPath, payload, "Sent QMP key pulse: ${qcodes.joinToString("+")}")
    }

    /**
     * Streams a clipboard or text string directly into the guest OS using QMP `send-key`
     * over a single negotiated QMP LocalSocket connection.
     */
    suspend fun typeTextViaQmp(
        socketPath: String,
        text: String,
        holdTimeMs: Int = 30,
        interKeyDelayMs: Long = 18L
    ): QmpResponse = withContext(Dispatchers.IO) {
        if (text.isEmpty()) {
            return@withContext QmpResponse(false, "", "Clipboard text is empty")
        }
        val socketFile = File(socketPath)
        if (!socketFile.exists()) {
            return@withContext QmpResponse(
                success = false,
                rawJson = "",
                message = "QMP Unix socket not active at $socketPath (ensure VM is running)"
            )
        }

        val capped = text.take(2048)
        qmpMutex.withLock {
            val localSocket = LocalSocket()
            var typedCount = 0
            var skippedCount = 0
            try {
                localSocket.connect(
                    LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM)
                )
                localSocket.soTimeout = 3000

                val reader = BufferedReader(InputStreamReader(localSocket.inputStream, StandardCharsets.UTF_8))
                val writer = OutputStreamWriter(localSocket.outputStream, StandardCharsets.UTF_8)

                val greeting = readQmpGreeting(reader)
                if (!isQmpGreetingLine(greeting)) {
                    return@withLock QmpResponse(false, greeting, "Unexpected QMP greeting: $greeting")
                }
                writer.write("""{"execute":"qmp_capabilities"}""" + "\n")
                writer.flush()
                readNonEventReply(reader)

                for (ch in capped) {
                    if (ch == '\r') continue
                    val qcodes = charToQcodes(ch)
                    if (qcodes == null) {
                        skippedCount++
                        continue
                    }
                    val cmd = buildSendKeyJson(qcodes, holdTimeMs)
                    writer.write(cmd + "\n")
                    writer.flush()

                    val replyLine = readNonEventReply(reader)
                    if (replyLine.contains("\"error\"")) {
                        return@withLock QmpResponse(
                            success = false,
                            rawJson = replyLine,
                            message = "QMP send-key failed after $typedCount chars: $replyLine"
                        )
                    }
                    typedCount++
                    if (interKeyDelayMs > 0L) {
                        Thread.sleep(interKeyDelayMs)
                    }
                }

                val suffix = if (skippedCount > 0) " ($skippedCount unsupported chars skipped)" else ""
                QmpResponse(
                    success = true,
                    rawJson = """{"return":{"typed":$typedCount}}""",
                    message = "Typed $typedCount chars from clipboard via QMP send-key$suffix"
                )
            } catch (e: Exception) {
                QmpResponse(
                    success = false,
                    rawJson = "",
                    message = "QMP Type Clipboard error after $typedCount chars: ${e.message ?: e.javaClass.simpleName}"
                )
            } finally {
                try {
                    localSocket.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    enum class MacroCombo(
        val id: String,
        val label: String,
        val description: String,
        val qcodes: List<String>,
        val vncKeysym: Int,
        val vncCtrl: Boolean = false,
        val vncAlt: Boolean = false,
        val vncShift: Boolean = false,
        val vncSuper: Boolean = false
    ) {
        CTRL_ALT_DEL(
            id = "ctrl_alt_del",
            label = "Ctrl+Alt+Del",
            description = "Windows Secure Attention / Reboot",
            qcodes = listOf("ctrl", "alt", "delete"),
            vncKeysym = 0xFFFF,
            vncCtrl = true,
            vncAlt = true
        ),
        SHIFT_F10(
            id = "shift_f10",
            label = "Shift+F10",
            description = "Windows Setup Command Prompt / Context Menu",
            qcodes = listOf("shift", "f10"),
            vncKeysym = 0xFFC7,
            vncShift = true
        ),
        WIN_R(
            id = "win_r",
            label = "Win+R",
            description = "Open Windows Run Dialog",
            qcodes = listOf("meta_l", "r"),
            vncKeysym = 0x0072,
            vncSuper = true
        ),
        ALT_TAB(
            id = "alt_tab",
            label = "Alt+Tab",
            description = "Switch Active Guest Window",
            qcodes = listOf("alt", "tab"),
            vncKeysym = 0xFF09,
            vncAlt = true
        ),
        ALT_F4(
            id = "alt_f4",
            label = "Alt+F4",
            description = "Close Active Guest Window",
            qcodes = listOf("alt", "f4"),
            vncKeysym = 0xFFC1,
            vncAlt = true
        )
    }

    companion object {
        const val DEFAULT_COMMAND_TIMEOUT_MS = 3_000
        const val HEAVY_COMMAND_TIMEOUT_MS = 45_000
        const val MAX_ASYNC_EVENT_SKIP = 64

        fun isQmpGreetingLine(line: String): Boolean = line.contains("\"QMP\"") || line.contains("QMP")

        fun parseInfoSnapshotsOutput(hmpOutput: String): List<QmpVmSnapshotInfo> {
            val out = mutableListOf<QmpVmSnapshotInfo>()
            val rowRegex = Regex(
                """^(\S+)\s+(\S+)\s+([0-9.]+\s+\S+)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})\s+(\S+).*$"""
            )
            for (rawLine in hmpOutput.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.startsWith("List of snapshots", ignoreCase = true)) continue
                if (trimmed.startsWith("ID ", ignoreCase = true) && trimmed.contains("TAG")) continue
                if (trimmed.startsWith("There is no snapshot", ignoreCase = true)) continue
                if (trimmed.startsWith("---")) continue
                val m = rowRegex.matchEntire(trimmed) ?: continue
                out.add(
                    QmpVmSnapshotInfo(
                        id = m.groupValues[1],
                        tag = m.groupValues[2],
                        vmSize = m.groupValues[3],
                        date = m.groupValues[4],
                        vmClock = m.groupValues[5]
                    )
                )
            }
            return out
        }

        fun isQmpEventLine(line: String): Boolean {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return false
            if (trimmed.startsWith("{")) {
                val jsonResult = runCatching {
                    val parsed = JSONObject(trimmed)
                    parsed.has("event") && !parsed.has("return") && !parsed.has("error")
                }.getOrNull()
                if (jsonResult != null) return jsonResult
            }
            return trimmed.contains("\"event\"") && !trimmed.contains("\"return\"") && !trimmed.contains("\"error\"")
        }

        fun readQmpGreeting(reader: BufferedReader, maxLines: Int = MAX_ASYNC_EVENT_SKIP): String {
            var attempts = 0
            while (attempts < maxLines) {
                val line = reader.readLine() ?: return ""
                val trimmed = line.trim()
                if (trimmed.isEmpty()) {
                    attempts++
                    continue
                }
                if (isQmpGreetingLine(trimmed)) return trimmed
                if (!isQmpEventLine(trimmed)) return trimmed
                attempts++
            }
            return ""
        }

        fun readNonEventReply(reader: BufferedReader, maxLines: Int = MAX_ASYNC_EVENT_SKIP): String {
            var attempts = 0
            while (attempts < maxLines) {
                val line = reader.readLine() ?: return ""
                val trimmed = line.trim()
                if (trimmed.isEmpty() || isQmpEventLine(trimmed)) {
                    attempts++
                    continue
                }
                return trimmed
            }
            return ""
        }

        fun isHmpErrorText(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return false
            val low = trimmed.lowercase()
            return low.contains("error:") ||
                low.contains("error while ") ||
                low.startsWith("error ") ||
                low.contains("could not ") ||
                low.contains("does not exist") ||
                low.contains("not found") ||
                low.contains("unknown command") ||
                low.contains("no such ") ||
                low.contains("unable to ") ||
                low.contains("permission denied") ||
                low.contains("operation not permitted") ||
                low.contains("not supported") ||
                low.contains("is not open") ||
                low.contains("is not available") ||
                low.contains("device is locked") ||
                low.contains("bad snapshot") ||
                (low.contains("failed") && !low.contains("0 failed"))
        }

        fun evaluateQmpReply(rawJson: String, successLabel: String): QmpResponse {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) {
                return QmpResponse(
                    success = false,
                    rawJson = rawJson,
                    message = "QMP Error: Empty reply from monitor socket"
                )
            }
            val parsedResponse = runCatching {
                val parsed = JSONObject(trimmed)
                when {
                    parsed.has("error") -> {
                        val errObj = parsed.optJSONObject("error")
                        val desc = errObj?.optString("desc")?.takeIf { it.isNotBlank() }
                            ?: parsed.opt("error")?.toString()
                            ?: trimmed
                        QmpResponse(
                            success = false,
                            rawJson = rawJson,
                            message = "QMP Error: $desc"
                        )
                    }
                    parsed.has("return") -> {
                        val retVal = parsed.opt("return")
                        if (retVal is String && isHmpErrorText(retVal)) {
                            QmpResponse(
                                success = false,
                                rawJson = rawJson,
                                message = "QMP HMP Error: ${retVal.trim()}"
                            )
                        } else {
                            QmpResponse(
                                success = true,
                                rawJson = rawJson,
                                message = successLabel
                            )
                        }
                    }
                    else -> null
                }
            }.getOrNull()
            if (parsedResponse != null) return parsedResponse

            val hasReturn = trimmed.contains("\"return\"") && !trimmed.contains("\"error\"")
            if (hasReturn) {
                val hmpBody = Regex("\"return\"\\s*:\\s*\"(.*)\"").find(trimmed)?.groupValues?.getOrNull(1)
                if (hmpBody != null && isHmpErrorText(hmpBody)) {
                    return QmpResponse(
                        success = false,
                        rawJson = rawJson,
                        message = "QMP HMP Error: ${hmpBody.trim()}"
                    )
                }
                return QmpResponse(
                    success = true,
                    rawJson = rawJson,
                    message = successLabel
                )
            }
            return QmpResponse(
                success = false,
                rawJson = rawJson,
                message = "QMP Error: $trimmed"
            )
        }

        fun buildSetLinkJson(netDeviceName: String = "net0", up: Boolean): String {
            val cleanName = netDeviceName.trim().replace("\"", "").ifBlank { "net0" }
            return """{"execute":"set_link","arguments":{"name":"$cleanName","up":$up}}"""
        }

        fun parseStatusJson(rawJson: String): Pair<Boolean, String> {
            if (rawJson.isBlank()) return false to "unknown"
            return try {
                val root = JSONObject(rawJson)
                val ret = root.optJSONObject("return") ?: return false to "unknown"
                val running = ret.optBoolean("running", false)
                val status = ret.optString("status", if (running) "running" else "paused")
                running to status
            } catch (_: Exception) {
                false to "unknown"
            }
        }

        fun parseVersionJson(rawJson: String): String {
            if (rawJson.isBlank()) return "unknown"
            return try {
                val root = JSONObject(rawJson)
                val ret = root.optJSONObject("return") ?: return "unknown"
                val qemu = ret.optJSONObject("qemu") ?: return "unknown"
                val major = qemu.optInt("major", 0)
                val minor = qemu.optInt("minor", 0)
                val micro = qemu.optInt("micro", 0)
                val pkg = ret.optString("package", "").trim()
                val base = "$major.$minor.$micro"
                if (pkg.isNotBlank()) "$base ($pkg)" else base
            } catch (_: Exception) {
                "unknown"
            }
        }

        fun parseKvmJson(rawJson: String): Pair<Boolean, Boolean> {
            if (rawJson.isBlank()) return false to false
            return try {
                val root = JSONObject(rawJson)
                val ret = root.optJSONObject("return") ?: return false to false
                ret.optBoolean("enabled", false) to ret.optBoolean("present", false)
            } catch (_: Exception) {
                false to false
            }
        }

        fun parseBalloonMbJson(rawJson: String): Int? {
            if (rawJson.isBlank() || rawJson.contains("\"error\"")) return null
            return try {
                val root = JSONObject(rawJson)
                val ret = root.optJSONObject("return") ?: return null
                val actualBytes = ret.optLong("actual", -1L)
                if (actualBytes > 0L) (actualBytes / (1024L * 1024L)).toInt() else null
            } catch (_: Exception) {
                null
            }
        }

        fun buildHotPlugDriveHmpCommand(
            driveId: String,
            hostFilePath: String,
            isIso: Boolean
        ): String {
            val escaped = hostFilePath.replace(",", ",,")
            val media = if (isIso) "cdrom" else "disk"
            val ro = if (isIso) "on" else "off"
            return "drive_add 0 if=none,id=$driveId,file=$escaped,media=$media,readonly=$ro"
        }

        fun parseCpusFastJson(rawJson: String): List<QmpCpuThreadInfo> {
            if (rawJson.isBlank()) return emptyList()
            return try {
                val root = JSONObject(rawJson)
                val arr: JSONArray = root.optJSONArray("return") ?: return emptyList()
                val result = mutableListOf<QmpCpuThreadInfo>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val idx = obj.optInt("cpu-index", i)
                    val tid = if (obj.has("thread-id")) obj.optLong("thread-id") else null
                    val arch = obj.optString("target", "aarch64")
                    val halted = obj.optBoolean("halted", false)
                    result.add(QmpCpuThreadInfo(cpuIndex = idx, threadId = tid, arch = arch, halted = halted))
                }
                result
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun parseBlockJson(rawJson: String): List<QmpBlockDeviceInfo> {
            if (rawJson.isBlank()) return emptyList()
            return try {
                val root = JSONObject(rawJson)
                val arr: JSONArray = root.optJSONArray("return") ?: return emptyList()
                val result = mutableListOf<QmpBlockDeviceInfo>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val dev = obj.optString("device", "block$i")
                    val inserted = obj.optJSONObject("inserted")
                    val file = inserted?.optString("file")?.takeIf { it.isNotBlank() }
                    val ro = inserted?.optBoolean("ro", false) ?: false
                    val removable = obj.optBoolean("removable", false)
                    val trayOpen = obj.optBoolean("tray_open", false)
                    val drvFmt = inserted?.optString("drv")?.takeIf { it.isNotBlank() }
                    val backing = inserted?.optString("backing_file")?.takeIf { it.isNotBlank() }
                        ?: inserted?.optJSONObject("image")?.optString("backing-filename")?.takeIf { it.isNotBlank() }
                    result.add(
                        QmpBlockDeviceInfo(
                            device = dev,
                            insertedFile = file,
                            readOnly = ro,
                            removable = removable,
                            trayOpen = trayOpen,
                            driverFormat = drvFmt,
                            backingFile = backing
                        )
                    )
                }
                result
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun buildSendKeyJson(qcodes: List<String>, holdTimeMs: Int = 150): String {
            val safeHold = holdTimeMs.coerceIn(20, 2000)
            val keyEntries = qcodes.joinToString(",") { raw ->
                val clean = raw.trim().replace("\"", "")
                """{"type":"qcode","data":"$clean"}"""
            }
            return """{"execute":"send-key","arguments":{"keys":[$keyEntries],"hold-time":$safeHold}}"""
        }

        /**
         * Maps a printable US-ASCII character (plus newline and tab) to QEMU QKeyCode sequence(s)
         * suitable for QMP `send-key`.
         */
        fun charToQcodes(ch: Char): List<String>? = when (ch) {
            in 'a'..'z' -> listOf(ch.toString())
            in 'A'..'Z' -> listOf("shift", ch.lowercaseChar().toString())
            in '0'..'9' -> listOf(ch.toString())
            ' ' -> listOf("spc")
            '\n' -> listOf("ret")
            '\t' -> listOf("tab")
            '-' -> listOf("minus")
            '_' -> listOf("shift", "minus")
            '=' -> listOf("equal")
            '+' -> listOf("shift", "equal")
            '[' -> listOf("bracket_left")
            '{' -> listOf("shift", "bracket_left")
            ']' -> listOf("bracket_right")
            '}' -> listOf("shift", "bracket_right")
            '\\' -> listOf("backslash")
            '|' -> listOf("shift", "backslash")
            ';' -> listOf("semicolon")
            ':' -> listOf("shift", "semicolon")
            '\'' -> listOf("apostrophe")
            '"' -> listOf("shift", "apostrophe")
            '`' -> listOf("grave_accent")
            '~' -> listOf("shift", "grave_accent")
            ',' -> listOf("comma")
            '<' -> listOf("shift", "comma")
            '.' -> listOf("dot")
            '>' -> listOf("shift", "dot")
            '/' -> listOf("slash")
            '?' -> listOf("shift", "slash")
            '!' -> listOf("shift", "1")
            '@' -> listOf("shift", "2")
            '#' -> listOf("shift", "3")
            '$' -> listOf("shift", "4")
            '%' -> listOf("shift", "5")
            '^' -> listOf("shift", "6")
            '&' -> listOf("shift", "7")
            '*' -> listOf("shift", "8")
            '(' -> listOf("shift", "9")
            ')' -> listOf("shift", "0")
            else -> null
        }
    }

    suspend fun executeCommand(
        socketPath: String,
        jsonCommand: String,
        successLabel: String,
        timeoutMs: Int = DEFAULT_COMMAND_TIMEOUT_MS
    ): QmpResponse = withContext(Dispatchers.IO) {
        val socketFile = File(socketPath)
        if (!socketFile.exists()) {
            return@withContext QmpResponse(
                success = false,
                rawJson = "",
                message = "QMP Unix socket not active at $socketPath (ensure VM is running)"
            )
        }

        qmpMutex.withLock {
            val localSocket = LocalSocket()
            try {
                localSocket.connect(
                    LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM)
                )
                localSocket.soTimeout = timeoutMs.coerceAtLeast(DEFAULT_COMMAND_TIMEOUT_MS)

                val reader = BufferedReader(InputStreamReader(localSocket.inputStream, StandardCharsets.UTF_8))
                val writer = OutputStreamWriter(localSocket.outputStream, StandardCharsets.UTF_8)

                // 1. Read QMP greeting banner: {"QMP": {"version": ...}} (skipping any async events like VNC_CONNECTED)
                val greeting = readQmpGreeting(reader)
                if (!isQmpGreetingLine(greeting)) {
                    return@withLock QmpResponse(
                        success = false,
                        rawJson = greeting,
                        message = "Unexpected QMP greeting: $greeting"
                    )
                }

                // 2. Negotiate qmp_capabilities and verify negotiation succeeded
                writer.write("""{"execute":"qmp_capabilities"}""" + "\n")
                writer.flush()
                val capReply = readNonEventReply(reader)
                if (capReply.isBlank() || capReply.contains("\"error\"")) {
                    return@withLock QmpResponse(
                        success = false,
                        rawJson = capReply,
                        message = "QMP qmp_capabilities negotiation failed: $capReply"
                    )
                }

                // 3. Send requested QMP command
                writer.write(jsonCommand + "\n")
                writer.flush()

                val replyLine = readNonEventReply(reader)
                evaluateQmpReply(replyLine, successLabel)
            } catch (e: Exception) {
                QmpResponse(
                    success = false,
                    rawJson = "",
                    message = "QMP socket error: ${e.message ?: e.javaClass.simpleName}"
                )
            } finally {
                try {
                    localSocket.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun sanitizeQmpString(input: String): String {
        return input.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "snap_01" }
    }
}
