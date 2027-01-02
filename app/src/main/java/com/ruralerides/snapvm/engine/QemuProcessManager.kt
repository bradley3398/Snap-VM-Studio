package com.ruralerides.snapvm.engine

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process as AndroidProcess
import android.system.Os
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.service.QemuForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class QemuProcessState {
    STOPPED,
    STARTING,
    RUNNING,
    PAUSED,
    ERROR
}

data class ConsoleLogLine(
    val timestamp: String,
    val stream: String, // "PREFLIGHT", "CMD", "STDOUT", "STDERR", "QMP", "SYSTEM"
    val text: String
)

/**
 * Multi-Engine Native Process Manager for SnapVM Studio.
 * Executes open-source virtualization and translation binaries from `nativeLibraryDir`
 * (`QEMU`, `AVF/crosvm`, `Bochs`, `TinyEMU`, `Box64/FEX-Emu`) via `ProcessBuilder` with
 * `LD_LIBRARY_PATH`, `TMPDIR`, and `HOME` configured automatically, coordinates with
 * `QemuForegroundService` (WakeLock), provides live QMP control over a local Unix socket,
 * and exports diagnostic/crash reports.
 */
class QemuProcessManager(
    private val context: Context,
    private val safHelper: SafStorageHelper,
    private val scope: CoroutineScope
) {
    private val timeFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }
    private val logLock = Any()
    private val consoleLogRing = ArrayDeque<ConsoleLogLine>(1204)
    private val milestoneRing = ArrayDeque<ConsoleLogLine>(28)
    private val qmpClient = QmpClient()
    private val audioBridge = AndroidAudioStreamBridge(scope)
    private val batteryBridge = HostBatteryAndPowerBridge(context)
    private val hwBridgeClient = SnapHwBridgeClient(
        isPeerAlive = {
            val proc = currentProcess ?: return@SnapHwBridgeClient false
            try {
                proc.exitValue()
                false
            } catch (_: IllegalThreadStateException) {
                true
            }
        }
    )
    private val gamepadXInputBridge = com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge()
    private val webcamBridge = PhoneCameraWebcamBridge(context, scope)
    private val adBlockDnsServer = LocalAdBlockDnsServer()
    private val usbOtgManager = UsbOtgHelper(context)

    private data class ActiveUsbRedirSession(
        val deviceId: Int,
        val vidPidHex: String,
        val displayLabel: String,
        val socketPath: String,
        val connection: android.hardware.usb.UsbDeviceConnection,
        val nativeHandle: Long
    )

    private val pendingUsbRedirDevices = java.util.concurrent.ConcurrentHashMap<Int, UsbOtgDeviceInfo>()
    private val activeUsbRedirSessions = java.util.concurrent.ConcurrentHashMap<Int, ActiveUsbRedirSession>()
    private val _attachedUsbDeviceIds = MutableStateFlow<Set<Int>>(emptySet())
    val attachedUsbDeviceIds: StateFlow<Set<Int>> = _attachedUsbDeviceIds.asStateFlow()

    val audioStreaming: StateFlow<Boolean> = audioBridge.isStreaming
    val audioMuted: StateFlow<Boolean> = audioBridge.isMuted
    val audioVolume: StateFlow<Float> = audioBridge.volume
    val audioLatencyMode: StateFlow<AudioLatencyMode> = audioBridge.latencyMode
    val pttMicActive: StateFlow<Boolean> = audioBridge.pttMicActive
    val batteryState: StateFlow<HostBatterySnapshot> = batteryBridge.batteryState
    val hwBridgeState: StateFlow<HwBridgeConnectionState> = hwBridgeClient.connectionState
    val hwBridgeLastError: StateFlow<String?> = hwBridgeClient.lastError
    val webcamState: StateFlow<WebcamBridgeState> = webcamBridge.state
    val adBlockBlockedCount: StateFlow<Int> = adBlockDnsServer.blockedCountFlow
    val adBlockRunning: StateFlow<Boolean> = adBlockDnsServer.isRunningFlow

    private val _consoleLogs = MutableStateFlow<List<ConsoleLogLine>>(emptyList())
    val consoleLogs: StateFlow<List<ConsoleLogLine>> = _consoleLogs.asStateFlow()

    private val _serialConsoleText = MutableStateFlow("")
    val serialConsoleText: StateFlow<String> = _serialConsoleText.asStateFlow()

    private val _processState = MutableStateFlow(QemuProcessState.STOPPED)
    val processState: StateFlow<QemuProcessState> = _processState.asStateFlow()

    private val _activeVmId = MutableStateFlow<Int?>(null)
    val activeVmId: StateFlow<Int?> = _activeVmId.asStateFlow()

    private val _activeVmName = MutableStateFlow<String?>(null)
    val activeVmName: StateFlow<String?> = _activeVmName.asStateFlow()

    private val _activeEngineId = MutableStateFlow<String>(VirtualizationEngineType.QEMU)
    val activeEngineId: StateFlow<String> = _activeEngineId.asStateFlow()

    private val _activeAccelStatus = MutableStateFlow("")
    val activeAccelStatus: StateFlow<String> = _activeAccelStatus.asStateFlow()

    private val _activePid = MutableStateFlow<Int?>(null)
    val activePid: StateFlow<Int?> = _activePid.asStateFlow()

    private val _activeCommandLine = MutableStateFlow("")
    val activeCommandLine: StateFlow<String> = _activeCommandLine.asStateFlow()

    @Volatile
    private var initialAttemptCommandLine: String = ""

    @Volatile
    private var initialAttemptExitCode: Int? = null

    @Volatile
    private var initialAttemptCrashSignalLine: String? = null

    private val _activeQmpSocketPath = MutableStateFlow<String?>(null)
    val activeQmpSocketPath: StateFlow<String?> = _activeQmpSocketPath.asStateFlow()

    private val _activeVncSocketPath = MutableStateFlow<String?>(null)
    val activeVncSocketPath: StateFlow<String?> = _activeVncSocketPath.asStateFlow()

    private val _activeRdpHostPort = MutableStateFlow<Int?>(null)
    val activeRdpHostPort: StateFlow<Int?> = _activeRdpHostPort.asStateFlow()

    private var vncTcpBridgeServer: java.net.ServerSocket? = null
    private var vncTcpBridgeJob: Job? = null
    private var vncTcpBridgePort: Int = -1
    private val vncTcpBridgeClients = java.util.concurrent.ConcurrentHashMap.newKeySet<java.net.Socket>()

    @Volatile
    private var guestRelayServer: SnapGuestRelayServer? = null

    private val _activeQgaSocketPath = MutableStateFlow<String?>(null)
    val activeQgaSocketPath: StateFlow<String?> = _activeQgaSocketPath.asStateFlow()

    private val _isSandboxSession = MutableStateFlow(false)
    val isSandboxSession: StateFlow<Boolean> = _isSandboxSession.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _lastExitCode = MutableStateFlow<Int?>(null)
    val lastExitCode: StateFlow<Int?> = _lastExitCode.asStateFlow()

    private val _vmRuntimeErrors = MutableStateFlow<Map<Int, List<ConsoleLogLine>>>(emptyMap())
    val vmRuntimeErrors: StateFlow<Map<Int, List<ConsoleLogLine>>> = _vmRuntimeErrors.asStateFlow()

    private val _isShuttingDownCleanly = MutableStateFlow(false)
    val isShuttingDownCleanly: StateFlow<Boolean> = _isShuttingDownCleanly.asStateFlow()

    @Volatile
    private var userRequestedStop: Boolean = false

    private val _liveInspector = MutableStateFlow<QmpLiveInspectorSnapshot?>(null)
    val liveInspector: StateFlow<QmpLiveInspectorSnapshot?> = _liveInspector.asStateFlow()

    private val _crashDiagnosis = MutableStateFlow<QemuCrashDiagnosis?>(null)
    val crashDiagnosis: StateFlow<QemuCrashDiagnosis?> = _crashDiagnosis.asStateFlow()

    private val _lastLaunchedVm = MutableStateFlow<VirtualMachineEntity?>(null)
    val lastLaunchedVm: StateFlow<VirtualMachineEntity?> = _lastLaunchedVm.asStateFlow()

    private val _bootElapsedMs = MutableStateFlow<Long?>(null)
    val bootElapsedMs: StateFlow<Long?> = _bootElapsedMs.asStateFlow()

    private val _lanStreamState = MutableStateFlow(LanRemoteSessionState())
    val lanStreamState: StateFlow<LanRemoteSessionState> = _lanStreamState.asStateFlow()

    private val _nicLinkUp = MutableStateFlow(true)
    val nicLinkUp: StateFlow<Boolean> = _nicLinkUp.asStateFlow()

    private val _hotPluggedUsbId = MutableStateFlow<String?>(null)
    val hotPluggedUsbId: StateFlow<String?> = _hotPluggedUsbId.asStateFlow()

    private val _startupMilestones = MutableStateFlow<List<ConsoleLogLine>>(emptyList())
    val startupMilestones: StateFlow<List<ConsoleLogLine>> = _startupMilestones.asStateFlow()

    private val _watchdogRecommendation = MutableStateFlow<VmBootWatchdog.WatchdogRecoveryRecommendation?>(null)
    val watchdogRecommendation: StateFlow<VmBootWatchdog.WatchdogRecoveryRecommendation?> = _watchdogRecommendation.asStateFlow()

    private var shutdownTimeoutJob: Job? = null
    private var watchdogMilestoneJob: Job? = null
    private var backgroundBalloonJob: Job? = null
    @Volatile
    private var backgroundBalloonApplied: Boolean = false

    @Volatile
    var autoBootAnyKeyEnabled: Boolean = true

    private val _preFlightStatus = MutableStateFlow(
        QemuPreFlightStatus(
            nativeLibraryDir = context.applicationInfo.nativeLibraryDir ?: "",
            aarch64BinaryPath = "",
            aarch64BinaryExists = false,
            aarch64BinaryExecutable = false,
            x8664BinaryPath = "",
            x8664BinaryExists = false,
            x8664BinaryExecutable = false,
            i386BinaryPath = "",
            i386BinaryExists = false,
            i386BinaryExecutable = false,
            qemuImgBinaryPath = "",
            qemuImgBinaryExists = false,
            kvmDeviceExists = false,
            kvmAccessible = false,
            recommendedAccel = "-accel tcg,thread=multi,tb-size=256"
        )
    )
    val preFlightStatus: StateFlow<QemuPreFlightStatus> = _preFlightStatus.asStateFlow()

    private var currentProcess: Process? = null
    private var activeAvfSession: AvfVirtualMachineSession? = null
    private val _activeH264DisplayBridge = MutableStateFlow<HardwareH264DisplayBridge?>(null)
    val activeH264DisplayBridge: StateFlow<HardwareH264DisplayBridge?> = _activeH264DisplayBridge.asStateFlow()
    private val _activeQgeDisplayClient = MutableStateFlow<SnapQgeDisplayClient?>(null)
    val activeQgeDisplayClient: StateFlow<SnapQgeDisplayClient?> = _activeQgeDisplayClient.asStateFlow()
    @Volatile
    private var sessionQgeDisplayClient: SnapQgeDisplayClient? = null
    @Volatile
    private var sessionWantsSnapQge: Boolean = false
    private val _qgeFallbackEvent = MutableStateFlow<String?>(null)
    val qgeFallbackEvent: StateFlow<String?> = _qgeFallbackEvent.asStateFlow()
    private var activeVirglTag: String? = null
    private var activeVirglSocketFile: File? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var monitorJob: Job? = null
    private val hostDnsSync = AndroidHostDnsSync(context)
    private val openStorageTargets = mutableListOf<ResolvedStorageTarget>()
    @Volatile
    private var processLaunchedAtMs: Long = 0L
    @Volatile
    private var activeLaunchedRamMb: Int = 0
    private val _activeLaunchedRamMbFlow = MutableStateFlow(0)
    val activeLaunchedRamMbFlow: StateFlow<Int> = _activeLaunchedRamMbFlow.asStateFlow()
    private val _activeEffectiveTbSizeMb = MutableStateFlow<Int?>(null)
    val activeEffectiveTbSizeMb: StateFlow<Int?> = _activeEffectiveTbSizeMb.asStateFlow()
    private val _activeUsbController = MutableStateFlow("qemu-xhci")
    val activeUsbController: StateFlow<String> = _activeUsbController.asStateFlow()
    private val _lastPreLaunchRamReclaim = MutableStateFlow<PreLaunchRamReclaimResult?>(null)
    val lastPreLaunchRamReclaim: StateFlow<PreLaunchRamReclaimResult?> = _lastPreLaunchRamReclaim.asStateFlow()
    private val _qgePerfTelemetry = MutableStateFlow<QgePerfTelemetry?>(null)
    val qgePerfTelemetry: StateFlow<QgePerfTelemetry?> = _qgePerfTelemetry.asStateFlow()
    private val _liveDisplayPathMode = MutableStateFlow(LiveDisplayPathMode.AUTO_AHB_TO_MEMFD)
    val liveDisplayPathMode: StateFlow<LiveDisplayPathMode> = _liveDisplayPathMode.asStateFlow()
    private val lastDnsOwnerSummaryMs = java.util.concurrent.atomic.AtomicLong(0L)
    private val cachedCapabilitiesByBinary = java.util.concurrent.ConcurrentHashMap<String, QemuCapabilities>()

    private fun extractLaunchedRamMb(commandArgs: List<String>, fallbackMb: Int): Int {
        val mIdx = commandArgs.indexOf("-m")
        if (mIdx >= 0 && mIdx + 1 < commandArgs.size) {
            val raw = commandArgs[mIdx + 1].trim().uppercase(Locale.US)
            val num = Regex("""^(\d+)([MGK]?)$""").find(raw)
            if (num != null) {
                val value = num.groupValues[1].toIntOrNull()
                if (value != null && value > 0) {
                    return when (num.groupValues[2]) {
                        "G" -> value * 1024
                        "K" -> (value / 1024).coerceAtLeast(64)
                        else -> value
                    }
                }
            }
        }
        return fallbackMb.coerceAtLeast(64)
    }

    private fun extractActiveUsbController(commandArgs: List<String>, fallback: String): String {
        val known = listOf(
            "piix3-usb-uhci",
            "ich9-usb-uhci1",
            "qemu-xhci",
            "nec-usb-xhci",
            "ich9-usb-ehci1",
            "usb-ehci",
            "pci-ohci"
        )
        for (i in 0 until commandArgs.size - 1) {
            if (commandArgs[i] == "-device") {
                val dev = commandArgs[i + 1]
                val match = known.firstOrNull { dev.startsWith(it, ignoreCase = true) }
                if (match != null) return match
            }
        }
        return fallback.ifBlank { "qemu-xhci" }
    }

    init {
        scope.launch(Dispatchers.IO) {
            val status = runPreFlightCheck()
            logPreFlightSummary(status)
        }
        bindForegroundCallbacks()
    }

    private fun bindForegroundCallbacks() {
        QemuForegroundService.onPauseResumeCallback = {
            if (_processState.value == QemuProcessState.RUNNING) {
                pauseActiveVmViaQmp()
            } else if (_processState.value == QemuProcessState.PAUSED) {
                resumeActiveVmViaQmp()
            }
        }
        QemuForegroundService.onStopVmCallback = {
            stopActiveVm()
        }
    }

    fun runPreFlightCheck(): QemuPreFlightStatus {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val aarch64File = File(nativeDir, "libqemu-system-aarch64.so")
        val x8664File = File(nativeDir, "libqemu-system-x86_64.so")
        val x8664VmvgaFile = File(nativeDir, QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY)
        val i386File = File(nativeDir, "libqemu-system-i386.so")
        val qemuImgFile = File(nativeDir, "libqemu-img.so")

        val kvmFile = File("/dev/kvm")
        val kvmExists = kvmFile.exists()
        val kvmAccess = kvmExists && kvmFile.canRead() && kvmFile.canWrite()

        val gunyahFile = File("/dev/gunyah")
        val gunyahExists = gunyahFile.exists()
        val gunyahAccess = gunyahExists && gunyahFile.canRead() && gunyahFile.canWrite()

        val installedSoFiles = File(nativeDir)
            .listFiles { file ->
                file.isFile &&
                    file.name.startsWith("lib") &&
                    file.name.contains(".so") &&
                    QemuVirtualizationEngine.isValidElfBinary(file)
            }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()

        val reports = VirtualizationEngineRegistry.probeUiEngines(context, nativeDir, kvmAccess)

        val qemuReport = reports.firstOrNull { it.engineId == VirtualizationEngineType.QEMU }
        val avfCap = VirtualizationEngineRegistry.avfCrosvmEngine.inspectHostAvfCapability(
            context = context,
            nativeLibraryDir = nativeDir,
            kvmAccessible = kvmAccess
        )

        val qemuShareDir = QemuFirmwareManager.ensureFirmwareExtracted(context)
        val extractedRoms = QemuFirmwareManager.listExtractedRomFiles(context)
        val virglBin = File(nativeDir, "libvirgl_test_server.so")
        val virglValid = QemuVirtualizationEngine.isValidElfBinary(virglBin)

        val aarch64Valid = QemuVirtualizationEngine.isValidElfBinary(aarch64File)
        val x8664Valid = QemuVirtualizationEngine.isValidElfBinary(x8664File)
        val x8664VmvgaValid = QemuVirtualizationEngine.isValidElfBinary(x8664VmvgaFile)
        val i386Valid = QemuVirtualizationEngine.isValidElfBinary(i386File)
        val qemuImgValid = QemuVirtualizationEngine.isValidElfBinary(qemuImgFile)

        val capabilities = probeAndCacheQemuCapabilities(
            nativeDir = nativeDir,
            aarch64File = aarch64File.takeIf { aarch64Valid },
            x8664File = x8664File.takeIf { x8664Valid },
            x8664VmvgaFile = x8664VmvgaFile.takeIf { x8664VmvgaValid }
        )

        val safeAccelLabel = when {
            kvmAccess && capabilities.supportsKvmAccel -> "-accel kvm -cpu host (Native Speed)"
            gunyahAccess && capabilities.supportsGunyahAccel -> "-accel gunyah (Snapdragon EL2)"
            else -> "-accel tcg,thread=multi (ARM64 pauth-impdef)"
        }

        val status = QemuPreFlightStatus(
            nativeLibraryDir = nativeDir,
            aarch64BinaryPath = aarch64File.absolutePath,
            aarch64BinaryExists = aarch64Valid,
            aarch64BinaryExecutable = aarch64Valid && aarch64File.canExecute(),
            x8664BinaryPath = x8664File.absolutePath,
            x8664BinaryExists = x8664Valid,
            x8664BinaryExecutable = x8664Valid && x8664File.canExecute(),
            i386BinaryPath = i386File.absolutePath,
            i386BinaryExists = i386Valid,
            i386BinaryExecutable = i386Valid && i386File.canExecute(),
            qemuImgBinaryPath = qemuImgFile.absolutePath,
            qemuImgBinaryExists = qemuImgValid,
            kvmDeviceExists = kvmExists,
            kvmAccessible = kvmAccess && capabilities.supportsKvmAccel,
            recommendedAccel = safeAccelLabel,
            gunyahDeviceExists = gunyahExists,
            gunyahAccessible = gunyahAccess,
            avfSupported = avfCap.isSupported,
            avfStatusSummary = avfCap.toHumanReadableReport(),
            installedNativeSoFiles = installedSoFiles,
            missingTermuxSharedLibs = qemuReport?.missingDependencies ?: emptyList(),
            engineReports = reports,
            bundledRomCount = extractedRoms.size,
            qemuShareDir = qemuShareDir.absolutePath,
            virglServerExists = virglValid,
            capabilities = capabilities
        )
        _preFlightStatus.value = status
        return status
    }

    fun fastPreFlightForLaunch(): QemuPreFlightStatus {
        val cached = _preFlightStatus.value
        if (cached.installedNativeSoFiles.isNotEmpty() && cached.bundledRomCount > 0) {
            val kvmFile = File("/dev/kvm")
            val kvmExists = kvmFile.exists()
            val kvmAccess = kvmExists && kvmFile.canRead() && kvmFile.canWrite() && cached.capabilities.supportsKvmAccel
            val gunyahFile = File("/dev/gunyah")
            val gunyahExists = gunyahFile.exists()
            val gunyahAccess = gunyahExists && gunyahFile.canRead() && gunyahFile.canWrite()
            val updated = cached.copy(
                kvmDeviceExists = kvmExists,
                kvmAccessible = kvmAccess,
                gunyahDeviceExists = gunyahExists,
                gunyahAccessible = gunyahAccess,
                recommendedAccel = if (kvmAccess) "-accel kvm -cpu host (Native Speed)" else "-accel tcg,thread=multi (ARM64 pauth-impdef)"
            )
            _preFlightStatus.value = updated
            return updated
        }
        return runPreFlightCheck()
    }

    private fun probeAndCacheQemuCapabilities(
        nativeDir: String,
        aarch64File: File?,
        x8664File: File?,
        x8664VmvgaFile: File? = null
    ): QemuCapabilities {
        val targetBin = aarch64File ?: x8664File ?: x8664VmvgaFile ?: return QemuCapabilities()
        val mtime = runCatching { targetBin.lastModified() }.getOrDefault(0L)
        val vmvgaMtime = runCatching { x8664VmvgaFile?.lastModified() ?: 0L }.getOrDefault(0L)
        val cacheKey = "${targetBin.absolutePath}:$mtime:${x8664VmvgaFile?.name.orEmpty()}:$vmvgaMtime"
        cachedCapabilitiesByBinary[cacheKey]?.let { return it }
        if (!targetBin.canExecute()) {
            try {
                targetBin.setExecutable(true)
            } catch (_: Exception) {
            }
        }
        val versionLine = runQemuRawProbe(targetBin, nativeDir, listOf("--version"))
            .lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val displays = runQemuHelpProbe(targetBin, nativeDir, "-display")
        val audios = runQemuHelpProbe(targetBin, nativeDir, "-audiodev")
        val accels = runQemuHelpProbe(targetBin, nativeDir, "-accel")
        var devices = QemuCommandBuilder.parseQemuDeviceHelpOutput(
            runQemuRawProbe(targetBin, nativeDir, listOf("-device", "help"))
        )
        // Side-by-side Phase 2 VMVGA lives in libqemu-system-x86_64-vmvga.so while stock
        // libqemu-system-x86_64.so and libqemu-system-aarch64.so retain SPICE, PulseAudio, and VirGL.
        // During preflight, probe libqemu-system-x86_64-vmvga.so (falling back to stock x86_64) for
        // `vmvga` so UI readiness reflects VMVGA without losing stock VirGL/SPICE/PulseAudio flags.
        val vmvgaProbeBin = x8664VmvgaFile ?: x8664File
        if (vmvgaProbeBin != null && vmvgaProbeBin.absolutePath != targetBin.absolutePath && "vmvga" !in devices) {
            if (!vmvgaProbeBin.canExecute()) {
                runCatching { vmvgaProbeBin.setExecutable(true) }
            }
            val x86VmvgaOut = runQemuRawProbe(vmvgaProbeBin, nativeDir, listOf("-device", "vmvga,help")).lowercase()
            if (x86VmvgaOut.isNotBlank() &&
                !x86VmvgaOut.contains("not found") &&
                !x86VmvgaOut.contains("is not a valid device") &&
                (x86VmvgaOut.contains("vmvga") || x86VmvgaOut.contains("vgamem") || x86VmvgaOut.contains("options"))
            ) {
                devices = devices + "vmvga"
            }
        }
        val drmRenderNodeAvailable = QemuCommandBuilder.hasAccessibleDrmRenderNode()
        val caps = QemuCapabilities(
            supportedDisplayBackends = displays,
            supportedAudioBackends = audios,
            supportedAccelerators = accels,
            supportedDevices = devices,
            qemuVersionString = versionLine,
            probedBinaryName = targetBin.name,
            probedBinaryMtimeMs = mtime,
            probeSucceeded = displays.isNotEmpty() || audios.isNotEmpty() || accels.isNotEmpty() || devices.isNotEmpty(),
            hasDrmRenderNode = drmRenderNodeAvailable
        )
        if (caps.probeSucceeded) {
            cachedCapabilitiesByBinary[cacheKey] = caps
        }
        return caps
    }

    private fun runQemuHelpProbe(binary: File, nativeDir: String, flag: String): Set<String> {
        return QemuCommandBuilder.parseQemuHelpListOutput(
            runQemuRawProbe(binary, nativeDir, listOf(flag, "help"))
        )
    }

    private fun runQemuRawProbe(binary: File, nativeDir: String, args: List<String>): String {
        return try {
            val pb = ProcessBuilder(listOf(binary.absolutePath) + args)
            pb.directory(context.filesDir)
            pb.redirectErrorStream(true)
            val env = pb.environment()
            env.putAll(
                NativeProcessEnvironment.buildBaseEnvironment(
                    nativeLibraryDir = nativeDir,
                    cacheDir = context.cacheDir,
                    filesDir = context.filesDir
                )
            )
            val proc = pb.start()
            val finished = proc.waitFor(3_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (finished) {
                proc.inputStream.bufferedReader().use { it.readText() }
            } else {
                proc.destroyForcibly()
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun logPreFlightSummary(status: QemuPreFlightStatus) {
        appendLog(
            "PREFLIGHT",
            "nativeLibraryDir: ${status.installedNativeSoFiles.size} ARM64 ELF libs | ROM Pack: ${status.bundledRomCount} BIOS/UEFI/VGA/EFI files | VirGL 3D Server: ${if (status.virglServerExists) "READY" else "OFF"}"
        )
        appendLog(
            "PREFLIGHT",
            "QEMU aarch64: ${if (status.aarch64BinaryExists) "FOUND" else "MISSING"} | x86_64: ${if (status.x8664BinaryExists) "FOUND" else "MISSING"} | i386: ${if (status.i386BinaryExists) "FOUND" else "MISSING"} | qemu-img: ${if (status.qemuImgBinaryExists) "FOUND" else "BUILT-IN"}"
        )
        val caps = status.capabilities
        if (caps.probeSucceeded) {
            val buildKind = if (caps.isFullNonHeadlessBuild) "FULL X11/SDL2" else "HEADLESS"
            appendLog(
                "PREFLIGHT",
                "QEMU Capabilities [$buildKind via ${caps.probedBinaryName}]: accels=[${caps.supportedAccelerators.sorted().joinToString(",").ifBlank { "tcg" }}] | displays=[${caps.supportedDisplayBackends.sorted().joinToString(",")}] | audiodevs=[${caps.supportedAudioBackends.sorted().joinToString(",")}]"
            )
        }
        appendLog(
            "PREFLIGHT",
            "Hardware Accel: ${status.recommendedAccel} | AVF: ${status.avfStatusSummary}"
        )
        if (status.missingTermuxSharedLibs.isNotEmpty()) {
            appendLog(
                "PREFLIGHT",
                "Missing Termux .so libs: ${status.missingTermuxSharedLibs.joinToString(", ")}"
            )
        }
    }

    /**
     * Stability Lock: removes orphaned `.sock` Unix domain socket files in `cacheDir` and `filesDir`
     * socket subdirectories before every VM launch to prevent `EADDRINUSE` bind failures.
     */
    fun cleanStaleSocketFiles(): Int {
        var deleted = 0
        val socketRoots = listOf(
            context.cacheDir,
            File(context.filesDir, "vms"),
            File(context.filesDir, "qmp"),
            File(context.filesDir, "vnc"),
            File(context.filesDir, "virgl"),
            File(context.filesDir, "tpm"),
            File(context.filesDir, "serial"),
            File(context.filesDir, "audio")
        )
        socketRoots.forEach { dir ->
            if (dir.exists() && dir.isDirectory) {
                dir.walkTopDown()
                    .filter { it.isFile && it.name.endsWith(".sock", ignoreCase = true) }
                    .forEach { sock ->
                        if (try { sock.delete() } catch (_: Exception) { false }) {
                            deleted++
                        }
                    }
            }
        }
        return deleted
    }

    fun launchVm(
        vm: VirtualMachineEntity,
        bypassWarmBoot: Boolean = false,
        sandboxSnapshotMode: Boolean = false,
        luksPassphrase: String? = null,
        lanVncBindAll: Boolean = false,
        safe2dBoot: Boolean = false
    ) {
        launchVmInternal(
            vm = vm,
            disableGlAndSdlFallback = false,
            bypassWarmBoot = bypassWarmBoot,
            sandboxSnapshotMode = sandboxSnapshotMode,
            luksPassphrase = luksPassphrase,
            lanVncBindAll = lanVncBindAll,
            safe2dBoot = safe2dBoot
        )
    }

    private fun launchVmInternal(
        vm: VirtualMachineEntity,
        disableGlAndSdlFallback: Boolean,
        bypassWarmBoot: Boolean = false,
        sandboxSnapshotMode: Boolean = false,
        luksPassphrase: String? = null,
        lanVncBindAll: Boolean = false,
        disableAudioFallback: Boolean = false,
        overrideRamLimitMb: Int? = null,
        recoveryAttemptCount: Int = 0,
        safeSeaBiosMinimalFallback: Boolean = false,
        useVmvgaTurnipIcdFallback: Boolean = false,
        safe2dBoot: Boolean = false
    ) {
        scope.launch(Dispatchers.IO) {
            if (EngineModeRouter.isWineContainer(vm)) {
                val err = "[QEMU-ROUTER] Rejected Wine container '${vm.name}' — Wine/Proton containers must launch exclusively via WineContainerProcessManager."
                appendLog("STDERR", err)
                _lastError.value = err
                _processState.value = QemuProcessState.ERROR
                return@launch
            }
            if (currentProcess != null) {
                attemptGracefulQmpQuitSuspend(_activeQmpSocketPath.value, currentProcess, "Pre-launch clean QEMU quit")
                forceKillProcessInternal()
            }
            val vmRunDir = File(context.filesDir, "vms/vm_${vm.id}")
            val routerVmDir = EngineModeRouter.qemuVmDir(context.filesDir, vm.id)
            var removedSocks = 0
            if (vmRunDir.isDirectory) {
                removedSocks += SnapQemuHardeningEngine.cleanStaleVmSockets(vmRunDir)
            }
            if (routerVmDir.isDirectory && routerVmDir.absolutePath != vmRunDir.absolutePath) {
                removedSocks += SnapQemuHardeningEngine.cleanStaleVmSockets(routerVmDir)
            }
            if (removedSocks > 0) appendLog("STDOUT", "[QEMU] Cleaned $removedSocks stale socket file(s) before boot.")
            val bundleReport = QemuVmBundleManager.runPreBootBundlePreflight(context.filesDir, vm)
            appendLog(
                "PREFLIGHT",
                "[QEMU-BUNDLE] Self-contained bundle vms/vm_${vm.id} ready | score=${bundleReport.scorePercent}% | manifest=${if (bundleReport.recoveredFromBackup) "recovered(.bak)" else if (bundleReport.manifestHealthy) "OK" else "NEW"} | nvram=${if (bundleReport.nvramPresent) "${bundleReport.nvramBytes / 1024}KB" else "fresh"}"
            )
            var autoClampedRamMb: Int? = overrideRamLimitMb
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            if (am != null) {
                val mi = android.app.ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                val availMb = (mi.availMem / (1024L * 1024L)).toInt()
                val totalMb = if (mi.totalMem > 0L) (mi.totalMem / (1024L * 1024L)).toInt() else 0
                if (overrideRamLimitMb == null) {
                    val maxByTotal = if (totalMb >= 1024) ((totalMb * 68) / 100 / 64 * 64).coerceAtLeast(512) else Int.MAX_VALUE
                    val maxByAvail = if (availMb >= 1024) ((availMb - 512) / 64 * 64).coerceAtLeast(512) else Int.MAX_VALUE
                    val hardCeilingMb = minOf(maxByTotal, maxByAvail)
                    if (vm.ramLimitMb > hardCeilingMb) {
                        autoClampedRamMb = hardCeilingMb
                        appendLog(
                            "SYSTEM",
                            "[STABILITY] Clamped guest RAM from ${vm.ramLimitMb} MB -> ${hardCeilingMb} MB (host free=${availMb} MB, total=${totalMb} MB) to prevent Android LMK kill."
                        )
                    }
                }
            }
            userRequestedStop = false
            val cleanedSocks = cleanStaleSocketFiles()
            if (cleanedSocks > 0) {
                appendLog("SYSTEM", "[STABILITY] Cleaned $cleanedSocks stale .sock file(s) before boot")
            }

            _lastError.value = null
            _crashDiagnosis.value = null
            _bootElapsedMs.value = null
            _watchdogRecommendation.value = null
            watchdogMilestoneJob?.cancel()
            watchdogMilestoneJob = null
            backgroundBalloonJob?.cancel()
            backgroundBalloonJob = null
            backgroundBalloonApplied = false
            _lastLaunchedVm.value = vm
            _nicLinkUp.value = vm.ethernetEnabled
            _hotPluggedUsbId.value = null
            _activeVmId.value = vm.id
            _activeVmName.value = vm.name
            _activeEngineId.value = vm.engineType
            _isSandboxSession.value = sandboxSnapshotMode
            _vmRuntimeErrors.value = _vmRuntimeErrors.value + (vm.id to emptyList())
            _serialConsoleText.value = ""
            _processState.value = QemuProcessState.STARTING

            val preFlight = fastPreFlightForLaunch()
            val vmRuntimeDir = EngineModeRouter.qemuVmDir(context.filesDir, vm.id)

            val safProgress: (String) -> Unit = { msg -> appendLog("SYSTEM", msg) }
            val primaryReadOnly = vm.primaryImageFormat.equals("ISO", ignoreCase = true)
            var engine = VirtualizationEngineRegistry.getEngine(vm.engineType)
            if (engine.engineId == VirtualizationEngineType.FEX_WINE_DXVK ||
                engine.engineId == VirtualizationEngineType.BOX64_FEX
            ) {
                engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.QEMU)
                _activeEngineId.value = engine.engineId
            }
            val allowsEmptyPrimaryDisk = engine.engineId == VirtualizationEngineType.AVF_MICRODROID_EL2
            val primaryTarget = if (vm.primaryImageUri.isNotBlank()) {
                safHelper.resolveForQemuProcess(vm.primaryImageUri, readOnly = primaryReadOnly, onProgress = safProgress)
            } else {
                null
            }

            if (primaryTarget == null && !allowsEmptyPrimaryDisk) {
                val err = "Cannot open primary disk image '${vm.primaryImageName}'. Re-select it via SAF."
                appendLog("STDERR", err)
                _lastError.value = err
                _processState.value = QemuProcessState.ERROR
                return@launch
            }
            if (primaryTarget != null) {
                openStorageTargets.add(primaryTarget)
            }
            val primaryPathForEngine = primaryTarget?.pathForQemu.orEmpty()

            val driverTarget = vm.driverIsoUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                if (vm.osFamily.equals("Windows", ignoreCase = true) &&
                    QemuNextGenGpuAndAeroEngine.refreshAeroHelperIsoIfStale(context, uriStr, vm.id)
                ) {
                    appendLog("SYSTEM", "[DISPLAY-HELPERS] Refreshed mounted AEROTOOLS ISO with snapvm_res.exe + Win7 ultrawide helpers")
                }
                safHelper.resolveForQemuProcess(uriStr, readOnly = true, onProgress = safProgress)?.also {
                    openStorageTargets.add(it)
                }
            }

            val rawCustomDriverUri = vm.customDriverIsoUri?.takeIf { it.isNotBlank() }
                ?: if (vm.osFamily.equals("Windows", ignoreCase = true) &&
                    vm.vgaCard.equals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, ignoreCase = true)
                ) {
                    VmDriverManager.getGlobalDefaultCustomDriverIso(context)?.absolutePath
                } else {
                    null
                }
            if (vm.osFamily.equals("Windows", ignoreCase = true) &&
                QemuNextGenGpuAndAeroEngine.refreshAeroHelperIsoIfStale(context, rawCustomDriverUri, vm.id)
            ) {
                appendLog("SYSTEM", "[DISPLAY-HELPERS] Refreshed custom AEROTOOLS ISO with snapvm_res.exe + Win7 ultrawide helpers")
            }
            val customDriverTarget = rawCustomDriverUri?.let { uriStr ->
                safHelper.resolveForQemuProcess(uriStr, readOnly = true, onProgress = safProgress)?.also {
                    openStorageTargets.add(it)
                }
            }

            val biosTarget = vm.uefiBiosUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                safHelper.resolveForQemuProcess(uriStr, readOnly = true, onProgress = safProgress)?.also {
                    openStorageTargets.add(it)
                }
            }

            val kernelTarget = vm.kernelUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                safHelper.resolveForQemuProcess(uriStr, readOnly = true, onProgress = safProgress)?.also {
                    openStorageTargets.add(it)
                }
            }

            val initrdTarget = vm.initrdUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                safHelper.resolveForQemuProcess(uriStr, readOnly = true, onProgress = safProgress)?.also {
                    openStorageTargets.add(it)
                }
            }

            val dtbTarget = vm.dtbUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                safHelper.resolveForQemuProcess(uriStr, readOnly = true, onProgress = safProgress)?.also {
                    openStorageTargets.add(it)
                }
            }

            val sharedFolderHostPath = safHelper.resolveDirectoryPathForQemu(vm.sharedFolderUri)
                ?: SnapCrossEngineFabric.ensureSharedFabricDir(context.filesDir).absolutePath
            if (vm.osFamily.equals("Windows", ignoreCase = true)) {
                val stagedHelpers = QemuNextGenGpuAndAeroEngine.stageDisplayHelpersToSharedFolder(
                    context = context,
                    sharedFolderHostPath = sharedFolderHostPath
                )
                if (stagedHelpers > 0) {
                    appendLog("SYSTEM", "[DISPLAY-HELPERS] Staged $stagedHelpers SnapVM Guest Studio & display helper(s) into hostshare/SnapVM_Studio/ & hostshare/SnapVM_Display/")
                }
            }
            startGuestRelayServer(vm, File(sharedFolderHostPath))

            val qmpSocketFile = File(vmRuntimeDir, "qmp_vm_${vm.id}.sock")
            if (qmpSocketFile.exists()) qmpSocketFile.delete()

            if (engine.engineId in setOf(VirtualizationEngineType.EIGHTY_SIX_BOX, VirtualizationEngineType.PCEM)) {
                val binName = ExternalEngineBinaryLocator.binaryFileNameForEngine(engine.engineId) ?: "libengine.so"
                val isInstalled = ExternalEngineBinaryLocator.isEngineBinaryInstalled(context, engine.engineId)
                if (!isInstalled) {
                    appendLog(
                        "SYSTEM",
                        "[ENGINE-BRIDGE] ${engine.displayName} standalone $binName not imported — using bundled 16 KB-aligned QEMU 11.1.4 retro PC profile."
                    )
                }
            }

            val isAvfOrGunyahEngine = engine.engineId in setOf(
                VirtualizationEngineType.AVF_FERROCHROME,
                VirtualizationEngineType.AVF_CROSVM,
                VirtualizationEngineType.AVF_MICRODROID_EL2,
                VirtualizationEngineType.GUNYAH
            )
            if (isAvfOrGunyahEngine && !vm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)) {
                appendLog(
                    "SYSTEM",
                    "[ENGINE-ROUTER] ${engine.displayName} only supports native ARM64 (aarch64) guests. Guest '${vm.name}' is ${vm.architecture} — automatically routing through bundled 16 KB-aligned QEMU 11.1.4 TCG Engine..."
                )
                engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.QEMU)
                _activeEngineId.value = engine.engineId
            } else if (isAvfOrGunyahEngine && vm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)) {
                val avfAttempt = AvfVirtualMachineRunner.startAvfVm(
                    context = context,
                    engineId = engine.engineId,
                    vm = vm,
                    primaryImagePath = primaryPathForEngine,
                    driverIsoPath = driverTarget?.pathForQemu,
                    uefiBiosPath = biosTarget?.pathForQemu,
                    kernelPath = kernelTarget?.pathForQemu,
                    initrdPath = initrdTarget?.pathForQemu,
                    onLog = { stream, text -> appendLog(stream, text) },
                    onSerialChunk = { chunk ->
                        val cleaned = stripAnsiControlSequences(chunk)
                        if (cleaned.isNotEmpty()) {
                            _serialConsoleText.value = (_serialConsoleText.value + cleaned).takeLast(12000)
                        }
                    },
                    onVmExited = { exitReason ->
                        scope.launch(Dispatchers.IO) {
                            appendLog("SYSTEM", "[AVF] ${engine.displayName} stopped: $exitReason")
                            if (activeAvfSession != null) {
                                cleanupAfterExit()
                            }
                        }
                    }
                )
                when (avfAttempt) {
                    is AvfStartResult.Started -> {
                        val session = avfAttempt.session
                        activeAvfSession = session
                        _activeH264DisplayBridge.value?.stop()
                        val (resW, resH) = QemuCommandBuilder.parseResolution(vm.displayResolution)
                        val h264Bridge = HardwareH264DisplayBridge(
                            host = "127.0.0.1",
                            port = MicrodroidEl2RootfsBridge.LOCALHOST_H264_PORT,
                            vsockSupplier = { session.vsockBridge?.connectGuestVsock(MicrodroidEl2RootfsBridge.VSOCK_H264_STREAM_PORT) },
                            preferLocalRdpFallback = vm.fastRdpMode || vm.displayBackend == QemuCommandBuilder.DISPLAY_RDP,
                            onStatusLog = { msg -> appendLog("SYSTEM", msg) }
                        ).also { it.start(resW, resH) }
                        _activeH264DisplayBridge.value = h264Bridge
                        processLaunchedAtMs = System.currentTimeMillis()
                        _activeEngineId.value = engine.engineId
                        _activeAccelStatus.value = "AVF EL2 (Hardware) • ${session.mode}"
                        _activeCommandLine.value = "[${session.mode}] ${session.summary}"
                        _activeQmpSocketPath.value = null
                        _activeQgaSocketPath.value = null
                        _activeVncSocketPath.value = null
                        _processState.value = QemuProcessState.RUNNING
                        _bootElapsedMs.value = 0L
                        acquireCpuWakeLock()
                        QemuForegroundService.startOrUpdate(context, vm.name, null, isPaused = false)
                        appendLog("SYSTEM", "[AVF] ${engine.displayName} RUNNING natively (${session.mode}): ${session.summary}")
                        scope.launch(Dispatchers.IO) {
                            val minPinCores = (vm.cpuCores + 1).coerceIn(4, 8)
                            val (_, maskHex) = ProcTelemetryReader.readPerformanceCpuMask(minCoreCount = minPinCores)
                            if (session.mode == "AVF_VMM_BINDER") {
                                val myPid = android.os.Process.myPid()
                                boostProcessThreadsPriority(myPid)
                                if (vm.pinPerformanceCores) {
                                    pinProcessTreeToMask(myPid, maskHex)
                                }
                            }
                            kotlinx.coroutines.delay(500L)
                            if (activeAvfSession !== session) return@launch
                            val adbSaved = runCatching { SnapVmAdbBridge.getSavedPairingRecord(context) }.getOrNull()
                            val liveConnected = SnapVmAdbBridge.livePairingState.value.discoveredConnect != null
                            if (adbSaved?.isPaired == true || liveConnected) {
                                val boostRes = SnapVmAdbBridge.applyLiveVmPerformanceBoost(
                                    context = context,
                                    targetPid = null,
                                    cpuMaskHex = maskHex,
                                    findCrosvmPidIfNull = true
                                )
                                if (activeAvfSession === session) {
                                    boostRes.discoveredCrosvmPid?.let { cPid ->
                                        if (_activePid.value == null) _activePid.value = cPid
                                    }
                                    if (boostRes.appliedAny) {
                                        if (!_activeAccelStatus.value.contains("ADB Power+CPU Boost")) {
                                            _activeAccelStatus.value = "${_activeAccelStatus.value} • ADB Power+CPU Boost"
                                        }
                                        appendLog("SYSTEM", "[ADB-BOOST] ${boostRes.summary}")
                                    }
                                }
                            }
                        }
                        return@launch
                    }
                    is AvfStartResult.Unavailable -> {
                        val shortHint = AvfVirtualMachineRunner.shortFallbackReason(avfAttempt.reason)
                        val pFile = primaryPathForEngine.takeIf { it.isNotBlank() }?.let { File(it) }
                        val isRootfsDirOrTarGz = (pFile != null && pFile.exists() && pFile.isDirectory) ||
                            vm.primaryImageFormat.equals("ROOTFS", ignoreCase = true) ||
                            primaryPathForEngine.endsWith(".tar.gz", ignoreCase = true) ||
                            primaryPathForEngine.endsWith(".tgz", ignoreCase = true)
                        val isDisklessMicrodroid = vm.primaryImageUri.isBlank() &&
                            kernelTarget == null &&
                            engine.engineId == VirtualizationEngineType.AVF_MICRODROID_EL2

                        if (isRootfsDirOrTarGz) {
                            val prootReady = ExternalEngineBinaryLocator.isEngineBinaryInstalled(
                                context,
                                VirtualizationEngineType.PROOT_LINUX
                            )
                            if (pFile != null && pFile.isDirectory && prootReady) {
                                appendLog(
                                    "SYSTEM",
                                    "[AVF-ROUTER] AVF EL2 unavailable (${avfAttempt.reason}) — auto-routing unpacked ARM64 RootFS '${pFile.name}' into Native PRoot Linux Engine!"
                                )
                                engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.PROOT_LINUX)
                                _activeEngineId.value = engine.engineId
                                _activeAccelStatus.value = "Native PRoot ARM64 • AVF fallback"
                            } else {
                                releaseOpenStorageTargets()
                                val errMsg = "Protected pVM RootFS '${pFile?.name ?: vm.primaryImageName}' requires Wireless ADB AVF EL2 (or Native PRoot Linux) and cannot be booted as a raw QEMU block device (${avfAttempt.reason}). Pair Wireless ADB Bridge in Setup/Machines, or use a bootable .raw/.qcow2 disk."
                                appendLog("ERROR", errMsg)
                                _lastError.value = errMsg
                                _processState.value = QemuProcessState.ERROR
                                return@launch
                            }
                        } else if (isDisklessMicrodroid) {
                            releaseOpenStorageTargets()
                            val errMsg = "Built-In Protected Microdroid EL2 unavailable: ${avfAttempt.reason}. Pair Wireless ADB Bridge in Machines -> ADB Bridge to boot /apex/com.android.virt/etc/fs/microdroid.img directly on EL2."
                            appendLog("ERROR", errMsg)
                            _lastError.value = errMsg
                            _processState.value = QemuProcessState.ERROR
                            return@launch
                        } else {
                            _activeAccelStatus.value = "QEMU TCG (Software) • AVF fallback: $shortHint"
                            appendLog(
                                "SYSTEM",
                                "[AVF] Native EL2 launch unavailable (${avfAttempt.reason}) — bridging seamlessly via bundled 16 KB-aligned QEMU 11.1.4 ARM64 VirtIO profile."
                            )
                        }
                    }
                }
            } else {
                _activeAccelStatus.value = ""
            }
            EngineModeRouter.ensureWorkspaceDirectories(context.filesDir)

            val supportsQemuSockets = engine.engineId in setOf(
                VirtualizationEngineType.QEMU,
                VirtualizationEngineType.UTM,
                VirtualizationEngineType.PROOT_LINUX,
                VirtualizationEngineType.LKVM,
                VirtualizationEngineType.SHEEPSHAVER,
                VirtualizationEngineType.AVF_MICRODROID_EL2
            )
            val qmpPath = if (supportsQemuSockets) qmpSocketFile.absolutePath else null
            _activeQmpSocketPath.value = qmpPath

            val qgaSocketFile = File(vmRuntimeDir, "qga_vm_${vm.id}.sock")
            if (qgaSocketFile.exists()) qgaSocketFile.delete()
            val qgaPath = if (supportsQemuSockets && vm.guestAgentEnabled) {
                qgaSocketFile.absolutePath
            } else {
                null
            }
            _activeQgaSocketPath.value = qgaPath

            val hwBridgeSocketFile = File(vmRuntimeDir, "hwbridge_vm_${vm.id}.sock")
            if (hwBridgeSocketFile.exists()) hwBridgeSocketFile.delete()
            val hwBridgePath = if (supportsQemuSockets) hwBridgeSocketFile.absolutePath else null

            val vncSocketFile = File(vmRuntimeDir, "vnc_vm_${vm.id}.sock")
            if (vncSocketFile.exists()) vncSocketFile.delete()
            val vncUnixPath = if (supportsQemuSockets && !lanVncBindAll && vm.useUnixSocketVnc) {
                vncSocketFile.absolutePath
            } else {
                null
            }
            _activeVncSocketPath.value = vncUnixPath

            val isQcow2Primary = vm.primaryImageFormat.equals("QCOW2", ignoreCase = true) ||
                vm.primaryImageName.endsWith(".qcow2", ignoreCase = true) ||
                primaryPathForEngine.endsWith(".qcow2", ignoreCase = true)
            val effectiveLoadVmTag = if (
                supportsQemuSockets &&
                !bypassWarmBoot &&
                !sandboxSnapshotMode &&
                vm.autoWarmResumeEnabled &&
                isQcow2Primary &&
                !vm.warmBootSnapshotTag.isNullOrBlank()
            ) {
                appendLog("SYSTEM", "[WARM-BOOT] Resuming saved machine state '${vm.warmBootSnapshotTag}' via -loadvm...")
                vm.warmBootSnapshotTag
            } else {
                null
            }
            var effectivePrimaryPathForEngine = primaryPathForEngine
            var effectiveSandboxSnapshotFlag = sandboxSnapshotMode
            if (sandboxSnapshotMode) {
                val baseDiskFile = primaryPathForEngine.takeIf { it.startsWith("/") && !it.startsWith("/proc/") }?.let { File(it) }
                val qemuImgBin = File(preFlight.nativeLibraryDir, "libqemu-img.so")
                val isIsoBase = primaryPathForEngine.endsWith(".iso", ignoreCase = true)
                if (baseDiskFile != null && baseDiskFile.isFile && !isIsoBase && qemuImgBin.isFile) {
                    if (!qemuImgBin.canExecute()) runCatching { qemuImgBin.setExecutable(true) }
                    QemuVmBundleManager.ensureBundleDirectories(context.filesDir, vm.id)
                    val overlayFile = QemuVmBundleManager.sandboxOverlayFile(context.filesDir, vm.id)
                    val backingFmt = if (isQcow2Primary) "qcow2" else "raw"
                    if (!overlayFile.isFile || overlayFile.length() == 0L) {
                        val createArgs = QemuVmBundleManager.buildCreateCowOverlayArgs(
                            qemuImgBinaryPath = qemuImgBin.absolutePath,
                            baseDiskPath = baseDiskFile.absolutePath,
                            overlayPath = overlayFile.absolutePath,
                            backingFormat = backingFmt
                        )
                        val ovExit = runCatching {
                            val ovPb = ProcessBuilder(createArgs).redirectErrorStream(true)
                            ovPb.environment()["LD_LIBRARY_PATH"] = preFlight.nativeLibraryDir
                            val ovProc = ovPb.start()
                            ovProc.inputStream.bufferedReader().use { it.readText() }
                            val finished = ovProc.waitFor(60L, java.util.concurrent.TimeUnit.SECONDS)
                            if (!finished) {
                                ovProc.destroyForcibly()
                                -1
                            } else {
                                ovProc.exitValue()
                            }
                        }.getOrDefault(-1)
                        appendLog("SYSTEM", "[COW-SANDBOX] Created overlay ${overlayFile.name} backed by ${baseDiskFile.name} (exit=$ovExit)")
                    }
                    if (overlayFile.isFile && overlayFile.length() > 0L) {
                        effectivePrimaryPathForEngine = overlayFile.absolutePath
                        effectiveSandboxSnapshotFlag = false
                        appendLog("SYSTEM", "[COW-SANDBOX] Booting CoW overlay ${overlayFile.name} — Commit or Discard safely from VM Deep Inspector after shutdown.")
                    } else {
                        appendLog("SYSTEM", "[SANDBOX] CoW overlay fallback -> ephemeral -snapshot mode active.")
                    }
                } else {
                    appendLog("SYSTEM", "[SANDBOX] Ephemeral -snapshot mode active — disk writes stay in RAM/temp and will be discarded on exit.")
                }
            }

            val audioWavFile = File(vmRuntimeDir, "vm_${vm.id}_live.wav")
            AndroidAudioStreamBridge.cleanupStaleWavFiles(vmRuntimeDir)
            cleanupStaleRuntimeTempFiles(vmRuntimeDir, activeVmId = vm.id)
            if (audioWavFile.exists()) audioWavFile.delete()
            // Resolve fallback VGA downgrade BEFORE selecting the QEMU binary so that when
            // `vmvga-aero-dxvk` triggers stability fallback (`disableGlAndSdlFallback = true`),
            // launch switches cleanly back to stock Termux `libqemu-system-x86_64.so` + `virtio-vga`
            // instead of relaunching `libqemu-system-x86_64-vmvga.so` + `-device vmvga`.
            val preBinaryVgaCard = when {
                safe2dBoot -> "std"
                safeSeaBiosMinimalFallback -> "std"
                disableGlAndSdlFallback -> QemuCommandBuilder.applyStabilityFallbackVga(vm.vgaCard)
                else -> vm.vgaCard
            }
            val targetSelectionVm = when {
                safe2dBoot -> QemuCommandBuilder.applySafe2dBootOverrides(vm)
                preBinaryVgaCard != vm.vgaCard -> vm.copy(vgaCard = preBinaryVgaCard)
                else -> vm
            }
            if (safe2dBoot) {
                appendLog(
                    "SYSTEM",
                    "[SAFE-2D-BOOT] Transient -vga std recovery launch active for '${vm.name}' (bypassing vmvga/DXVK/AHB; saved Room config & disk untouched)"
                )
            }
            // Probe the exact launch binary BEFORE resolving SPICE/PulseAudio flags:
            // - `vmvga-aero-dxvk` on x86_64 -> side-by-side `libqemu-system-x86_64-vmvga.so` (silent none audio, no pa/spice)
            // - all other x86_64 presets -> stock Termux `libqemu-system-x86_64.so` (spice + pa)
            // - ARM64 presets -> VirGL-enabled `libqemu-system-aarch64.so` (virglrenderer + spice + pa)
            val targetBinaryName = QemuCommandBuilder.binaryFileNameForVm(
                vm = targetSelectionVm,
                nativeLibraryDir = preFlight.nativeLibraryDir,
                isLegacyXpOr9x = QemuCommandBuilder.isWin95Or98MeOnly(targetSelectionVm, primaryPathForEngine, driverTarget?.pathForQemu)
            )
            val usesVmvgaSideBySideBinary = targetBinaryName == QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY
            val targetBinFile = File(preFlight.nativeLibraryDir, targetBinaryName)
            val archMatchedCaps = if (targetBinFile.exists() && targetBinFile.name != preFlight.capabilities.probedBinaryName) {
                probeAndCacheQemuCapabilities(
                    nativeDir = preFlight.nativeLibraryDir,
                    aarch64File = targetBinFile,
                    x8664File = null,
                    x8664VmvgaFile = null
                ).takeIf { it.probeSucceeded } ?: preFlight.capabilities
            } else {
                preFlight.capabilities
            }

            val hasSoundCard = !disableAudioFallback && vm.audioDevice.isNotBlank() && !vm.audioDevice.equals("none", ignoreCase = true)
            val rawAudioBackend = if (disableAudioFallback) "none" else vm.audioBackend.trim().lowercase()
            val spiceSupportedForTarget = !usesVmvgaSideBySideBinary &&
                (!archMatchedCaps.probeSucceeded || archMatchedCaps.supportsSpiceDisplay)
            val pulseSupportedForTarget = !usesVmvgaSideBySideBinary &&
                (!archMatchedCaps.probeSucceeded || archMatchedCaps.supportsPulseAudio)
            val isSpiceDisplay = spiceSupportedForTarget && vm.displayBackend.equals(QemuCommandBuilder.DISPLAY_SPICE, ignoreCase = true)
            val usesSpiceAudio = hasSoundCard && rawAudioBackend == "spice" && isSpiceDisplay
            val usesPulseAudio = hasSoundCard && rawAudioBackend == "pa" &&
                pulseSupportedForTarget &&
                runCatching { WineAudioBridgeServer.start(WineAudioBridgeServer.DEFAULT_PULSE_PORT) }.getOrDefault(false)
            if (usesPulseAudio) {
                runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.ensureStarted(context) }
            }
            // Phase 2 VMVGA QEMU 11.2.0 binary supports native Android AAudio (`-audiodev aaudio,id=snd0`)
            // when probed with `aaudio`; otherwise stay on silent `-audiodev none,id=snd0` (never wav/pa/spice).
            val vmvgaSupportsNativeAAudio = usesVmvgaSideBySideBinary &&
                hasSoundCard &&
                !rawAudioBackend.equals("none", ignoreCase = true) &&
                archMatchedCaps.probeSucceeded &&
                archMatchedCaps.supportsAAudio
            val wantsLiveWavAudio = !usesVmvgaSideBySideBinary &&
                hasSoundCard &&
                !rawAudioBackend.equals("none", ignoreCase = true) &&
                !usesSpiceAudio &&
                !usesPulseAudio
            val baseEffectiveVm = when {
                disableAudioFallback -> vm.copy(audioDevice = "none", audioBackend = "none")
                usesVmvgaSideBySideBinary -> vm.copy(audioBackend = if (vmvgaSupportsNativeAAudio) "aaudio" else "none")
                !hasSoundCard || rawAudioBackend == "none" -> vm
                usesSpiceAudio -> vm.copy(audioBackend = "spice")
                usesPulseAudio -> vm.copy(audioBackend = "pa")
                else -> vm.copy(audioBackend = "android_live")
            }.let { v ->
                val targetRam = autoClampedRamMb
                val ramAdjusted = if (targetRam != null && targetRam < v.ramLimitMb) {
                    v.copy(ramLimitMb = targetRam)
                } else {
                    v
                }
                if (usesVmvgaSideBySideBinary && ramAdjusted.displayBackend.equals(QemuCommandBuilder.DISPLAY_SPICE, ignoreCase = true)) {
                    ramAdjusted.copy(displayBackend = QemuCommandBuilder.DISPLAY_QGE)
                } else {
                    ramAdjusted
                }
            }
            // Headless VNC on Android NEVER launches `-display sdl,gl=on` (no desktop X11/SDL window server for QEMU).
            val headlessAndroidCaps = archMatchedCaps.copy(
                supportedDisplayBackends = archMatchedCaps.supportedDisplayBackends - setOf("sdl")
            )
            val effectiveCapabilities = if (disableGlAndSdlFallback) {
                headlessAndroidCaps.copy(
                    supportedDisplayBackends = headlessAndroidCaps.supportedDisplayBackends - setOf("egl-headless"),
                    hasDrmRenderNode = false
                )
            } else {
                headlessAndroidCaps
            }
            val safeBaseDisplay = if (baseEffectiveVm.displayBackend.equals(QemuCommandBuilder.DISPLAY_SDL_NATIVE, ignoreCase = true)) {
                QemuCommandBuilder.DISPLAY_SDL2
            } else {
                baseEffectiveVm.displayBackend
            }
            val preserveLegacyWindowsUhci = QemuCommandBuilder.isLegacyWindows7OrOlderX86(
                vm = vm,
                primaryImagePath = effectivePrimaryPathForEngine,
                driverIsoPath = driverTarget?.pathForQemu
            )
            val baseAdjustedVm = if (disableGlAndSdlFallback) {
                val safeVga = QemuCommandBuilder.applyStabilityFallbackVga(baseEffectiveVm.vgaCard)
                val safeStorage = if (baseEffectiveVm.storageController == "ufs") "virtio-blk" else baseEffectiveVm.storageController
                val safeUsb = if (preserveLegacyWindowsUhci &&
                    (baseEffectiveVm.usbController == "qemu-xhci" || baseEffectiveVm.usbController.isBlank())
                ) {
                    "piix3-usb-uhci"
                } else {
                    baseEffectiveVm.usbController
                }
                baseEffectiveVm.copy(
                    displayBackend = safeBaseDisplay,
                    vgaCard = safeVga,
                    storageController = safeStorage,
                    usbController = safeUsb,
                    ufsWriteBoosterEnabled = false,
                    virglOpenGlEs = false,
                    enable3dAcceleration = false,
                    useCustomTurnipDriver = false,
                    nativeContextGpuEnabled = false,
                    vulkanIcdMode = "ANDROID_SYSTEM",
                    gpuAccelMode = "VIRTIO_2D"
                )
            } else {
                val safeNormalUsb = if (preserveLegacyWindowsUhci &&
                    (baseEffectiveVm.usbController.equals("qemu-xhci", ignoreCase = true) || baseEffectiveVm.usbController.isBlank())
                ) {
                    "piix3-usb-uhci"
                } else {
                    baseEffectiveVm.usbController
                }
                baseEffectiveVm.copy(
                    displayBackend = safeBaseDisplay,
                    usbController = safeNormalUsb
                )
            }
            val effectiveVm = if (safe2dBoot) {
                QemuCommandBuilder.applySafe2dBootOverrides(baseAdjustedVm)
            } else if (safeSeaBiosMinimalFallback) {
                val isLegacyXp = QemuCommandBuilder.isLegacyXpOrPreVistaWindows(baseAdjustedVm)
                val safeCpu = when {
                    isLegacyXp && baseAdjustedVm.architecture == QemuCommandBuilder.ARCH_X86_64 -> "core2duo"
                    baseAdjustedVm.architecture == QemuCommandBuilder.ARCH_I386 -> "qemu32"
                    else -> "qemu64"
                }
                val omitAc97 = baseAdjustedVm.audioDevice.equals("AC97", ignoreCase = true)
                val safeUsb = if (preserveLegacyWindowsUhci &&
                    (baseAdjustedVm.usbController == "qemu-xhci" || baseAdjustedVm.usbController.isBlank())
                ) {
                    "piix3-usb-uhci"
                } else {
                    baseAdjustedVm.usbController
                }
                baseAdjustedVm.copy(
                    bootloaderMode = if (baseAdjustedVm.architecture == QemuCommandBuilder.ARCH_AARCH64) {
                        baseAdjustedVm.bootloaderMode
                    } else {
                        "SEABIOS_LEGACY"
                    },
                    biosFirmwareOption = "NONE",
                    bootSplashImagePath = null,
                    ioThreadEnabled = false,
                    cpuModel = safeCpu,
                    cpuExtraFlags = "",
                    vgaCard = "std",
                    usbController = safeUsb,
                    enable3dAcceleration = false,
                    virglOpenGlEs = false,
                    audioDevice = if (omitAc97) "none" else baseAdjustedVm.audioDevice,
                    audioBackend = if (omitAc97) "none" else baseAdjustedVm.audioBackend,
                    legacyXpAcpiMode = isLegacyXp || baseAdjustedVm.legacyXpAcpiMode,
                    disableAcpi = if (isLegacyXp) true else baseAdjustedVm.disableAcpi,
                    storageController = if (isLegacyXp) "ide" else baseAdjustedVm.storageController,
                    hyperVEnlightenments = if (isLegacyXp) false else baseAdjustedVm.hyperVEnlightenments,
                    noHpetOnX86 = if (isLegacyXp) true else baseAdjustedVm.noHpetOnX86
                )
            } else {
                val splashTuner = VmRuntimeTunerStore.load(context, baseAdjustedVm.id, baseAdjustedVm.targetGuestRefreshRateHz)
                if (splashTuner.splashFallbackStockBios) {
                    appendLog(
                        "SYSTEM",
                        "[SNAPBIOS-ROLLBACK] Active stock-BIOS fallback guard for VM #${baseAdjustedVm.id} (${splashTuner.splashFallbackReason ?: "previous early boot crash"}) — using stock bios-256k.bin with splash disabled"
                    )
                    baseAdjustedVm.copy(bootSplashImagePath = null)
                } else {
                    val splashVesaMode = SnapRealFirmwareEngine.BootSplashVesaMode.fromKey(splashTuner.bootSplashVesaMode)
                    val autoSplash = if (baseAdjustedVm.bootSplashImagePath.isNullOrBlank()) {
                        val hostSummary = runCatching {
                            SnapRealFirmwareEngine.HostHardwareSplashSummary.fromDeviceProfile(
                                DeviceHardwareProfiler.getOrProbeProfile(context)
                            )
                        }.getOrNull()
                        SnapRealFirmwareEngine.ensureSessionBootSplashBmp(
                            context = context,
                            sessionDir = vmRuntimeDir,
                            vesaMode = splashVesaMode,
                            hostSummary = hostSummary
                        )?.absolutePath ?: SnapRealFirmwareEngine.ensureBootSplashBmp(context)?.absolutePath
                    } else {
                        baseAdjustedVm.bootSplashImagePath
                    }
                    if (autoSplash != baseAdjustedVm.bootSplashImagePath) {
                        baseAdjustedVm.copy(bootSplashImagePath = autoSplash)
                    } else {
                        baseAdjustedVm
                    }
                }
            }
            val audioStreamWavPath = if (wantsLiveWavAudio) audioWavFile.absolutePath else null
            val parsedAudioMode = try {
                AudioLatencyMode.valueOf(effectiveVm.audioLatencyMode)
            } catch (_: Exception) {
                AudioLatencyMode.SMOOTH_ANTI_CRACKLE
            }
            audioBridge.setLatencyMode(parsedAudioMode)

            if (ExternalEngineBinaryLocator.requiresStandaloneBinaryCheck(engine.engineId) &&
                !ExternalEngineBinaryLocator.isLaunchReady(
                    nativeLibraryDir = preFlight.nativeLibraryDir,
                    filesDir = context.filesDir,
                    engineType = engine.engineId
                )
            ) {
                val expectedBin = ExternalEngineBinaryLocator.binaryFileNameForEngine(engine.engineId) ?: "libengine.so"
                releaseOpenStorageTargets()
                val msg = "Binary Not Bundled: Neither $expectedBin nor bundled QEMU 11.1.4 runtime was found in nativeLibraryDir (${preFlight.nativeLibraryDir}) or filesDir/engines (${File(context.filesDir, "engines").absolutePath})."
                appendLog("STDERR", "[${engine.engineId}] $msg")
                _lastError.value = msg
                _processState.value = QemuProcessState.ERROR
                return@launch
            }

            // Run OS-safe Pre-Launch RAM Reclaim BEFORE reading /proc/meminfo for [RAM-ALIGN]
            // so guest `-m` and `tb-size` immediately benefit from reclaimed background caches.
            val launchTunerConfig = VmRuntimeTunerStore.load(
                context = context,
                vmId = effectiveVm.id,
                fallbackRefreshHz = effectiveVm.targetGuestRefreshRateHz
            )
            _qgePerfTelemetry.value = null
            _activeQgePerfTelemetry.value = null
            val reclaimResult = runCatching {
                PreLaunchRamReclaimEngine.reclaimBeforeLaunch(
                    context = context,
                    enabled = launchTunerConfig.preLaunchRamBoostEnabled
                )
            }.getOrNull()
            if (reclaimResult != null) {
                _lastPreLaunchRamReclaim.value = reclaimResult
                appendLog("SYSTEM", reclaimResult.formatLogLine())
                reclaimResult.adbDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                    appendLog("SYSTEM", "[RAM-RECLAIM-ADB] $detail")
                }
            }
            val freshHeadroom = SnapResourceFocusEngine.readHostMemoryHeadroom()
            val hostHeadroomNow = if (reclaimResult != null && reclaimResult.afterMb > 0L) {
                freshHeadroom.copy(memAvailableMb = maxOf(freshHeadroom.memAvailableMb, reclaimResult.afterMb.toInt()))
            } else {
                freshHeadroom
            }
            val (repairedVmForLaunch, repairNotes) = QemuCommandBuilder.autoRepairLaunchConfig(
                vm = effectiveVm,
                isSoftwareTcg = !preFlight.kvmAccessible && !preFlight.gunyahAccessible,
                availableHostRamMb = hostHeadroomNow.memAvailableMb
            )
            repairNotes.forEach { note ->
                appendLog("SYSTEM", "[ANTI-BSOD-REPAIR] $note")
            }
            val effectiveVmForPlan = repairedVmForLaunch.copy(
                primaryImageFormat = if (effectivePrimaryPathForEngine != primaryPathForEngine) "QCOW2" else repairedVmForLaunch.primaryImageFormat,
                customDriverIsoUri = customDriverTarget?.pathForQemu ?: repairedVmForLaunch.customDriverIsoUri
            )

            val usbRuntimeDir = File(context.cacheDir, "vm_runtime")
            val attachedUsbSpecs = buildAttachedUsbRedirSpecsForVm(
                vmId = effectiveVmForPlan.id,
                usbRuntimeDir = usbRuntimeDir,
                devices = pendingUsbRedirDevices.values
            )
            attachedUsbSpecs.forEach { spec ->
                runCatching { File(spec.socketPath).delete() }
            }

            var plan = try {
                engine.prepareLaunchPlanWithUsbRedir(
                    context = context,
                    vm = effectiveVmForPlan,
                    nativeLibraryDir = preFlight.nativeLibraryDir,
                    kvmAccessible = preFlight.kvmAccessible,
                    primaryImagePath = effectivePrimaryPathForEngine,
                    driverIsoPath = driverTarget?.pathForQemu,
                    uefiBiosPath = biosTarget?.pathForQemu,
                    qmpSocketPath = qmpPath,
                    sharedFolderHostPath = sharedFolderHostPath,
                    kernelPath = kernelTarget?.pathForQemu,
                    initrdPath = initrdTarget?.pathForQemu,
                    dtbPath = dtbTarget?.pathForQemu,
                    guestAgentSocketPath = qgaPath,
                    audioStreamWavPath = audioStreamWavPath,
                    qemuCapabilities = effectiveCapabilities,
                    vncUnixSocketPath = vncUnixPath,
                    loadVmTag = effectiveLoadVmTag,
                    sandboxSnapshotMode = effectiveSandboxSnapshotFlag,
                    luksPassphrase = luksPassphrase,
                    lanVncBindAll = lanVncBindAll,
                    attachedUsbRedirDevices = attachedUsbSpecs
                )
            } catch (e: Exception) {
                releaseOpenStorageTargets()
                val err = e.message ?: "Failed to prepare ${engine.displayName} launch plan"
                appendLog("STDERR", "[${engine.engineId}] $err")
                _lastError.value = err
                _processState.value = QemuProcessState.ERROR
                return@launch
            }

            // App sandboxes (UID >= 10000) can NEVER directly execve `/apex/com.android.virt/bin/*`
            // due to Android SELinux policy (even when MANAGE_VIRTUAL_MACHINE is granted — native AVF
            // must go through VirtualMachineManager or Wireless ADB shell above). Route cleanly via
            // bundled 16 KB-aligned QEMU 11.1.4 whenever the plan points to /apex/com.android.virt/
            // or a non-bundled standalone binary (Wine containers NEVER bridge to QEMU).
            val isApexVirtSandboxExec = plan.binaryPath.startsWith("/apex/com.android.virt/") &&
                (android.os.Process.myUid() >= 10000)
            if (engine.engineId != VirtualizationEngineType.QEMU &&
                (!QemuVirtualizationEngine.isValidElfBinary(File(plan.binaryPath)) || isApexVirtSandboxExec)
            ) {
                val originalEngineId = engine.engineId
                plan.generatedConfigFile?.let { cfg ->
                    appendLog("SYSTEM", "[$originalEngineId] Generated native engine config: ${cfg.absolutePath} (${cfg.length()} bytes)")
                }
                appendLog("CMD", "[$originalEngineId-SPEC] ${plan.commandArgs.joinToString(" ")}")
                val bridgeReason = if (isApexVirtSandboxExec) {
                    "EL2 direct launch fell back to QEMU 11.1.4 ARM64 VirtIO bridge"
                } else {
                    "native config preserved"
                }
                appendLog(
                    "SYSTEM",
                    "${engine.displayName} running via bundled 16 KB-aligned QEMU 11.1.4 hardware-profile bridge ($bridgeReason)."
                )
                engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.QEMU)
                _activeEngineId.value = engine.engineId
                _activeQmpSocketPath.value = qmpSocketFile.absolutePath
                val fallbackVncSock = if (!lanVncBindAll && effectiveVm.useUnixSocketVnc) {
                    vncSocketFile.absolutePath
                } else {
                    null
                }
                _activeVncSocketPath.value = fallbackVncSock
                val bridgedVm = applyEngineBridgeProfile(originalEngineId, effectiveVm, preFlight.nativeLibraryDir)
                plan = try {
                    engine.prepareLaunchPlanWithUsbRedir(
                        context = context,
                        vm = bridgedVm,
                        nativeLibraryDir = preFlight.nativeLibraryDir,
                        kvmAccessible = preFlight.kvmAccessible,
                        primaryImagePath = primaryPathForEngine,
                        driverIsoPath = driverTarget?.pathForQemu,
                        uefiBiosPath = biosTarget?.pathForQemu,
                        qmpSocketPath = qmpSocketFile.absolutePath,
                        sharedFolderHostPath = sharedFolderHostPath,
                        kernelPath = kernelTarget?.pathForQemu,
                        initrdPath = initrdTarget?.pathForQemu,
                        dtbPath = dtbTarget?.pathForQemu,
                        guestAgentSocketPath = if (vm.guestAgentEnabled) qgaSocketFile.absolutePath else null,
                        audioStreamWavPath = audioStreamWavPath,
                        qemuCapabilities = effectiveCapabilities,
                        vncUnixSocketPath = fallbackVncSock,
                        loadVmTag = effectiveLoadVmTag,
                        sandboxSnapshotMode = sandboxSnapshotMode,
                        luksPassphrase = luksPassphrase,
                        lanVncBindAll = lanVncBindAll,
                        attachedUsbRedirDevices = attachedUsbSpecs
                    )
                } catch (e: Exception) {
                    releaseOpenStorageTargets()
                    val err = e.message ?: "Failed to prepare bridged QEMU launch plan"
                    appendLog("STDERR", "[${engine.engineId}] $err")
                    _lastError.value = err
                    _processState.value = QemuProcessState.ERROR
                    return@launch
                }
            }

            if (safeSeaBiosMinimalFallback) {
                plan = plan.copy(
                    commandArgs = QemuCommandBuilder.applyMinimalSafeSeaBiosProfile(
                        commandArgs = plan.commandArgs,
                        architecture = effectiveVm.architecture,
                        preserveLegacyWindowsUhci = preserveLegacyWindowsUhci
                    )
                )
            }

            // Filter unsupported device/object flags against live probed QEMU capabilities
            val capFilteredArgs = QemuCommandBuilder.filterCommandArgsForCapabilities(
                args = plan.commandArgs,
                capabilities = effectiveCapabilities
            )
            if (capFilteredArgs.size != plan.commandArgs.size) {
                plan = plan.copy(commandArgs = capFilteredArgs)
                appendLog("SYSTEM", "[QEMU-CAPS] Filtered unsupported device/backend flags for ${effectiveCapabilities.probedBinaryName}")
            }

            // Hard Anti-BSOD pre-launch validation audit
            val validationReport = QemuCommandBuilder.validateLaunchConfig(
                vm = effectiveVmForPlan,
                commandArgs = plan.commandArgs,
                availableHostRamMb = hostHeadroomNow.memAvailableMb,
                uefiFirmwarePath = biosTarget?.pathForQemu
            )
            validationReport.allIssues.forEach { issue ->
                appendLog("SYSTEM", "[ANTI-BSOD:${issue.severity}] ${issue.code}: ${issue.message}")
            }

            // Prevent QEMU exit code 1 when hostfwd ports (e.g. tcp::3389-:3389) are busy or in TIME_WAIT
            val (sanitizedCmdArgs, hostFwdNotes) = QemuCommandBuilder.sanitizeUnavailableHostForwardRules(plan.commandArgs)
            if (hostFwdNotes.isNotEmpty()) {
                plan = plan.copy(commandArgs = sanitizedCmdArgs)
                hostFwdNotes.forEach { note ->
                    appendLog("SYSTEM", "[NET-FWD] $note")
                }
            }
            _activeRdpHostPort.value = extractLiveRdpHostPort(plan.commandArgs)
            activeLaunchedRamMb = extractLaunchedRamMb(plan.commandArgs, effectiveVmForPlan.ramLimitMb)
            val is64BitWinForTb = (effectiveVmForPlan.architecture == QemuCommandBuilder.ARCH_X86_64 ||
                effectiveVmForPlan.architecture == QemuCommandBuilder.ARCH_AARCH64) && (
                effectiveVmForPlan.osFamily.contains("Windows", ignoreCase = true) ||
                    effectiveVmForPlan.name.contains("win", ignoreCase = true) ||
                    effectiveVmForPlan.vgaCard == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK
                )
            val (tbClampedArgs, effectiveTbMb) = QemuCommandBuilder.clampCommandTcgTbSizeToHeadroom(
                commandArgs = plan.commandArgs,
                configuredTbSizeMb = effectiveVmForPlan.tcgTbSizeMb,
                launchedRamMb = activeLaunchedRamMb,
                availableHostRamMb = hostHeadroomNow.memAvailableMb,
                is64BitWindows = is64BitWinForTb,
                is39BitHost = VirtualAddressSpaceProber.is39BitKernel()
            )
            if (tbClampedArgs !== plan.commandArgs) {
                plan = plan.copy(commandArgs = tbClampedArgs)
            }
            val resolvedTbMb = effectiveTbMb ?: QemuCommandBuilder.extractLaunchedTcgTbSizeMb(plan.commandArgs)
            _activeLaunchedRamMbFlow.value = activeLaunchedRamMb
            _activeEffectiveTbSizeMb.value = resolvedTbMb
            _activeUsbController.value = extractActiveUsbController(plan.commandArgs, effectiveVmForPlan.usbController)
            val tbLabel = resolvedTbMb?.let { "${it}MB" } ?: "KVM/auto"
            val tbCfgLabel = if (effectiveVmForPlan.tcgTbSizeMb <= 0) "Auto" else "${effectiveVmForPlan.tcgTbSizeMb}MB"
            appendLog(
                "SYSTEM",
                "[RAM-ALIGN] Launched guest -m=${activeLaunchedRamMb}MB, tb-size=$tbLabel (configuredTb=$tbCfgLabel, host MemAvailable=${hostHeadroomNow.memAvailableMb}MB, configuredRam=${effectiveVm.ramLimitMb}MB)"
            )

            val cmdString = plan.commandArgs.joinToString(" ")
            _activeCommandLine.value = cmdString
            if (recoveryAttemptCount == 0) {
                _lastExitCode.value = null
                initialAttemptCommandLine = cmdString
                initialAttemptExitCode = null
                initialAttemptCrashSignalLine = null
            }
            appendLog("CMD", "[${engine.engineId}] $cmdString")
            plan.generatedConfigFile?.let { cfg ->
                appendLog("SYSTEM", "Generated ${engine.engineId} config: ${cfg.absolutePath}")
            }

            val binaryFile = File(plan.binaryPath)
            if (!QemuVirtualizationEngine.isValidElfBinary(binaryFile)) {
                releaseOpenStorageTargets()
                val sizeInfo = if (binaryFile.exists()) " (found ${binaryFile.length()}-byte non-ELF placeholder)" else ""
                val missingLibsHint = if (preFlight.missingTermuxSharedLibs.isNotEmpty()) {
                    " Missing in nativeLibraryDir: ${preFlight.missingTermuxSharedLibs.take(6).joinToString(", ")}."
                } else {
                    ""
                }
                val err = "${engine.displayName} ELF binary missing at ${binaryFile.absolutePath}$sizeInfo.$missingLibsHint"
                appendLog("STDERR", err)
                _lastError.value = err
                _processState.value = QemuProcessState.ERROR
                return@launch
            }

            if (!binaryFile.canExecute()) {
                binaryFile.setExecutable(true)
            }

            val preLaunchAlign = QemuElf16KbInspector.inspectElfLoadAlignment(binaryFile)
            if (!preLaunchAlign.is16KbAligned) {
                appendLog(
                    "SYSTEM",
                    "[QEMU-16KB-GUARD] Warning: ${binaryFile.name} ELF LOAD segments not 16KB aligned (${preLaunchAlign.diagnosticSummary})"
                )
            }

            try {
                // Auto-repair dirty QCOW2 v3 refcounts before QEMU opens the disk so unclean prior stops
                // don't spam hundreds of `ERROR cluster ... refcount=0 reference=1` lines at boot.
                if ((engine.engineId == VirtualizationEngineType.QEMU || plan.binaryPath.contains("libqemu-system-")) &&
                    primaryPathForEngine.isNotBlank() &&
                    !primaryPathForEngine.startsWith("/proc/")
                ) {
                    val primaryFile = File(primaryPathForEngine)
                    if (QemuDiskCreator.isQcow2DirtyFlagSet(primaryFile)) {
                        val qemuImgBin = File(preFlight.nativeLibraryDir, "libqemu-img.so")
                        if (qemuImgBin.exists()) {
                            if (!qemuImgBin.canExecute()) qemuImgBin.setExecutable(true)
                            appendLog("SYSTEM", "[DISK] Detected dirty QCOW2 refcounts on ${primaryFile.name} — auto-repairing via qemu-img check -r all...")
                            try {
                                val repairPb = ProcessBuilder(
                                    qemuImgBin.absolutePath,
                                    "check",
                                    "-r",
                                    "all",
                                    primaryFile.absolutePath
                                )
                                repairPb.directory(primaryFile.parentFile ?: context.filesDir)
                                val rEnv = repairPb.environment()
                                rEnv["LD_LIBRARY_PATH"] = preFlight.nativeLibraryDir
                                rEnv["TMPDIR"] = context.cacheDir.absolutePath
                                rEnv["HOME"] = context.filesDir.absolutePath
                                repairPb.redirectErrorStream(true)
                                val rProc = repairPb.start()
                                val repairOut = rProc.inputStream.bufferedReader().use { it.readText() }
                                val rFinished = rProc.waitFor(120L, java.util.concurrent.TimeUnit.SECONDS)
                                if (!rFinished) rProc.destroyForcibly()
                                val rExit = if (rFinished) rProc.exitValue() else -1
                                val summary = repairOut.lines()
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() && !it.startsWith("ERROR cluster") && !it.startsWith("Repairing cluster") }
                                    .takeLast(2)
                                    .joinToString(" | ")
                                appendLog("SYSTEM", "[DISK] Pre-boot QCOW2 repair finished (exit=$rExit): ${summary.ifBlank { "clean" }}")
                            } catch (e: Exception) {
                                appendLog("SYSTEM", "[DISK] Pre-boot QCOW2 check skipped: ${e.message}")
                            }
                        }
                    }

                    // Auto-Checkpoint before boot when enabled on QCOW2 primary disk
                    if (effectiveVm.autoCheckpointOnBoot && isQcow2Primary && !sandboxSnapshotMode && primaryFile.exists()) {
                        val qemuImgBin = File(preFlight.nativeLibraryDir, "libqemu-img.so")
                        if (qemuImgBin.exists()) {
                            if (!qemuImgBin.canExecute()) qemuImgBin.setExecutable(true)
                            val ckptTag = "auto_${System.currentTimeMillis() / 1000L}"
                            try {
                                val ckPb = ProcessBuilder(
                                    qemuImgBin.absolutePath,
                                    "snapshot",
                                    "-c",
                                    ckptTag,
                                    primaryFile.absolutePath
                                )
                                ckPb.directory(primaryFile.parentFile ?: context.filesDir)
                                ckPb.environment()["LD_LIBRARY_PATH"] = preFlight.nativeLibraryDir
                                ckPb.redirectErrorStream(true)
                                val ckProc = ckPb.start()
                                ckProc.inputStream.bufferedReader().use { it.readText() }
                                val ckFinished = ckProc.waitFor(60L, java.util.concurrent.TimeUnit.SECONDS)
                                if (!ckFinished) ckProc.destroyForcibly()
                                val ckExit = if (ckFinished) ckProc.exitValue() else -1
                                appendLog("SYSTEM", "[SNAPSHOT] Auto-Checkpoint '$ckptTag' before boot (exit=$ckExit)")
                            } catch (e: Exception) {
                                appendLog("SYSTEM", "[SNAPSHOT] Auto-Checkpoint skipped: ${e.message}")
                            }
                        }
                    }
                }

                val vmSessionDir = EngineModeRouter.qemuVmDir(context.filesDir, effectiveVm.id).apply { mkdirs() }
                val mirrorResolvToSessionDir: (AndroidHostDnsSync.SyncResult) -> String? = { syncRes ->
                    runCatching {
                        val sessionResolv = File(vmSessionDir, AndroidHostDnsSync.RESOLV_CONF_FILENAME)
                        val body = syncRes.resolvConfFile.readText(Charsets.UTF_8)
                        sessionResolv.writeText(body, Charsets.UTF_8)
                        sessionResolv.setLastModified(System.currentTimeMillis() + 1000L)
                        sessionResolv.absolutePath
                    }.getOrNull()
                }

                // Sync live Android Wi-Fi / 5G DNS servers into <filesDir>/resolv.conf and <vmSessionDir>/resolv.conf for libslirp
                val dnsSync = hostDnsSync.syncNow()
                val sessionResolvConfPath = mirrorResolvToSessionDir(dnsSync) ?: dnsSync.resolvConfFile.absolutePath
                appendLog(
                    "SYSTEM",
                    "[NET] Synced live Android DNS (${dnsSync.hostDetectedCount} host + fallback) -> ${dnsSync.resolvConfFile.name}: ${dnsSync.activeDnsServers.joinToString(", ")}"
                )
                var activeAdBlockTcpPort: Int? = null
                if (effectiveVm.adBlockDnsEnabled) {
                    val upstream = dnsSync.activeDnsServers.firstOrNull() ?: "1.1.1.1"
                    val dnsPort = runCatching { adBlockDnsServer.start(upstreamDns = upstream) }.getOrNull()
                    val tcpPort = adBlockDnsServer.tcpListenPort
                    if (dnsPort != null && dnsPort > 0) {
                        if (tcpPort > 0) activeAdBlockTcpPort = tcpPort
                        appendLog(
                            "SYSTEM",
                            "[NET] Ad-Block DNS Proxy active on 127.0.0.1:$dnsPort (UDP)" +
                                if (tcpPort > 0) " / 127.0.0.1:$tcpPort (TCP guestfwd) (upstream=$upstream)" else " (upstream=$upstream)"
                        )
                    }
                } else {
                    adBlockDnsServer.stop()
                }
                sessionWantsSnapQge = !safe2dBoot &&
                    !safeSeaBiosMinimalFallback &&
                    effectiveVm.displayBackend.equals(QemuCommandBuilder.DISPLAY_QGE, ignoreCase = true)
                hostDnsSync.startLiveMonitoring { updated ->
                    mirrorResolvToSessionDir(updated)
                    appendLog(
                        "SYSTEM",
                        "[NET] Host network changed — updated ${updated.resolvConfFile.name}: ${updated.activeDnsServers.joinToString(", ")}"
                    )
                    val nowMs = System.currentTimeMillis()
                    val prevMs = lastDnsOwnerSummaryMs.get()
                    if (nowMs - prevMs >= DNS_SUMMARY_THROTTLE_MS && lastDnsOwnerSummaryMs.compareAndSet(prevMs, nowMs)) {
                        emitQgeOwnerSummary("post_dns_reload")
                    }
                }

                val launchCommandArgs = injectAdBlockGuestFwdIfNeeded(plan.commandArgs, activeAdBlockTcpPort)
                val pb = ProcessBuilder(launchCommandArgs)
                pb.directory(vmSessionDir)

                // Strictly isolated QEMU environment: zero WINE*, BOX64*, bionic_arm64_sysroot, DISPLAY, PULSE_*, VK_ICD_FILENAMES
                val virglLibFile = File(preFlight.nativeLibraryDir, "libvirglrenderer.so")
                val virglRenderServerFile = File(preFlight.nativeLibraryDir, "libvirgl_render_server.so")
                if (virglRenderServerFile.exists() && !virglRenderServerFile.canExecute()) {
                    virglRenderServerFile.setExecutable(true)
                }
                // Start crash-isolated SnapQGE zero-copy display bridge when DISPLAY_QGE is selected
                // (never on Safe SeaBIOS minimal fallback, which uses stock VNC).
                _activeQgeDisplayClient.value = null
                sessionQgeDisplayClient?.let { oldQge ->
                    sessionQgeDisplayClient = null
                    runCatching { oldQge.stop() }
                }
                _qgeFallbackEvent.value = null
                var activeQgeSocketPathForEnv: String? = null
                val binaryHasSnapQge = !safe2dBoot &&
                    !safeSeaBiosMinimalFallback &&
                    binarySupportsSnapQge(targetBinFile)
                val resolvedTunerConfig = if (
                    binaryHasSnapQge &&
                    launchTunerConfig.autoHealVncFallback &&
                    VmRuntimeTunerStore.isStaleStockQemuVncQuirkReason(launchTunerConfig.autoHealVncReason)
                ) {
                    val staleReason = launchTunerConfig.autoHealVncReason ?: "stock QEMU timeout"
                    val cleared = VmRuntimeTunerStore.clearStaleStockQemuVncQuirk(
                        context = context,
                        vmId = effectiveVmForPlan.id,
                        fallbackRefreshHz = effectiveVmForPlan.targetGuestRefreshRateHz
                    )
                    appendLog(
                        "SYSTEM",
                        "[SNAPVM-QGE] Cleared stale stock-QEMU Auto-Heal VNC quirk ($staleReason) for QGE-capable $targetBinaryName — re-enabling SnapQGE"
                    )
                    cleared
                } else {
                    launchTunerConfig
                }
                val adapterSupportsAhb = QemuCommandBuilder.supportsAhbDirectDisplay(effectiveVmForPlan)
                val effectiveLaunchDisplayPath = resolvedTunerConfig.effectiveLaunchDisplayPath(
                    supportsAhbDirect = adapterSupportsAhb
                )
                _liveDisplayPathMode.value = effectiveLaunchDisplayPath
                val wantsSnapQge = !safe2dBoot &&
                    !safeSeaBiosMinimalFallback &&
                    binaryHasSnapQge &&
                    effectiveVmForPlan.displayBackend.equals(QemuCommandBuilder.DISPLAY_QGE, ignoreCase = true) &&
                    effectiveLaunchDisplayPath != LiveDisplayPathMode.VNC_FALLBACK
                sessionWantsSnapQge = wantsSnapQge
                val launchAhbEnabled = !safe2dBoot &&
                    binaryHasSnapQge &&
                    adapterSupportsAhb &&
                    effectiveVmForPlan.snapQgeAhbEnabled &&
                    effectiveLaunchDisplayPath == LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
                val launchRefreshHz = SnapQgeDisplayClient.normalizeDefaultRefreshRateHz(
                    hz = resolvedTunerConfig.refreshRateHz,
                    isExplicitUserChoice = resolvedTunerConfig.refreshHzExplicit
                )
                val (launchResW, launchResH) = QemuCommandBuilder.parseResolution(effectiveVmForPlan.displayResolution)
                if (!safe2dBoot &&
                    !safeSeaBiosMinimalFallback &&
                    effectiveVmForPlan.displayBackend.equals(QemuCommandBuilder.DISPLAY_QGE, ignoreCase = true) &&
                    !binaryHasSnapQge
                ) {
                    appendLog(
                        "SYSTEM",
                        "[SNAPVM-QGE] Binary $targetBinaryName is stock QEMU (no embedded snapvm_qge) — routing directly to VNC (zero wait)"
                    )
                } else if (!safe2dBoot &&
                    !safeSeaBiosMinimalFallback &&
                    effectiveVmForPlan.displayBackend.equals(QemuCommandBuilder.DISPLAY_QGE, ignoreCase = true) &&
                    effectiveLaunchDisplayPath == LiveDisplayPathMode.VNC_FALLBACK
                ) {
                    val autoNote = if (resolvedTunerConfig.autoHealVncFallback) {
                        "Auto-Heal quirk (${resolvedTunerConfig.autoHealVncReason ?: "previous QGE fallback"})"
                    } else {
                        "Live Tuner preference"
                    }
                    appendLog("SYSTEM", "[SNAPVM-QGE] Starting directly on VNC Fallback ($autoNote — zero flicker)")
                    _qgeFallbackEvent.value = "VNC Fallback ($autoNote)"
                }
                if (wantsSnapQge) {
                    if (resolvedTunerConfig.isAhbAutoHealBypassedForTurnip()) {
                        appendLog(
                            "SYSTEM",
                            "[SNAPVM-QGE] Bypassing stale System-Vulkan Auto-Heal AHB quirk (${resolvedTunerConfig.autoHealAhbReason ?: "previous AHB fallback"}) for opt-in TURNIP_CUSTOM A/B test (SNAPVM_QGE_AHB=1)"
                        )
                    } else if (resolvedTunerConfig.autoHealAhbFallback && effectiveLaunchDisplayPath == LiveDisplayPathMode.MEMFD_2D_SAFE) {
                        appendLog(
                            "SYSTEM",
                            "[SNAPVM-QGE] Auto-Heal quirk active -> launching directly on 2D-memfd Safe (${resolvedTunerConfig.autoHealAhbReason ?: "previous AHB fallback"})"
                        )
                    } else if (!adapterSupportsAhb && effectiveLaunchDisplayPath == LiveDisplayPathMode.MEMFD_2D_SAFE) {
                        appendLog(
                            "SYSTEM",
                            "[SNAPVM-QGE] 2D-only adapter (${effectiveVmForPlan.vgaCard}, 3D=${effectiveVmForPlan.enable3dAcceleration}) -> binding directly to 2D-memfd Safe (SNAPVM_QGE_AHB=0, no AHB fences required)"
                        )
                    }
                    val qgeDir = File(context.filesDir, "qge").apply { mkdirs() }
                    val qgeSockFile = File(qgeDir, "qge_vm_${effectiveVmForPlan.id}.sock")
                    val qgeClient = SnapQgeDisplayClient(
                        socketPath = qgeSockFile.absolutePath,
                        initialRefreshHz = launchRefreshHz,
                        ahbDirectEnabled = launchAhbEnabled,
                        onStatusLog = { msg -> appendLog("SYSTEM", msg) },
                        onAhbWatchdogFallback = { reason ->
                            if (_isShuttingDownCleanly.value) {
                                return@SnapQgeDisplayClient
                            }
                            val shouldPersistAhbQuirk = shouldPersistAhbQuirk(
                                launchAhbEnabled = launchAhbEnabled,
                                alreadyRecorded = resolvedTunerConfig.autoHealAhbFallback,
                                currentMode = _liveDisplayPathMode.value
                            )
                            if (shouldPersistAhbQuirk) {
                                VmRuntimeTunerStore.recordAutoHealAhbFallback(
                                    context = context,
                                    vmId = effectiveVmForPlan.id,
                                    reason = reason,
                                    preserveExistingReason = true
                                )
                            } else {
                                appendLog(
                                    "SYSTEM",
                                    "[SNAPVM-QGE] Skipping Auto-Heal AHB quirk persistence (ahb=$launchAhbEnabled, alreadyRecorded=${resolvedTunerConfig.autoHealAhbFallback}, mode=${_liveDisplayPathMode.value.storageKey}, source=qge_watchdog, reason=$reason)"
                                )
                            }
                            _liveDisplayPathMode.value = LiveDisplayPathMode.MEMFD_2D_SAFE
                        },
                        onFallbackToVnc = { reason ->
                            if (_isShuttingDownCleanly.value) {
                                return@SnapQgeDisplayClient
                            }
                            val shouldPersistVncQuirk =
                                effectiveLaunchDisplayPath != LiveDisplayPathMode.VNC_FALLBACK &&
                                    !resolvedTunerConfig.autoHealVncFallback &&
                                    _liveDisplayPathMode.value != LiveDisplayPathMode.VNC_FALLBACK
                            if (shouldPersistVncQuirk) {
                                VmRuntimeTunerStore.recordAutoHealVncFallback(context, effectiveVmForPlan.id, reason)
                            } else {
                                appendLog(
                                    "SYSTEM",
                                    "[SNAPVM-QGE] Skipping Auto-Heal VNC quirk persistence (VNC fallback already active, reason=$reason)"
                                )
                            }
                            _liveDisplayPathMode.value = LiveDisplayPathMode.VNC_FALLBACK
                            _activeQgeDisplayClient.value = null
                            sessionQgeDisplayClient = null
                            sessionWantsSnapQge = false
                            _qgeFallbackEvent.value = reason
                        }
                    )
                    if (qgeClient.start(launchResW, launchResH)) {
                        sessionQgeDisplayClient = qgeClient
                        _activeQgeDisplayClient.value = qgeClient
                        activeQgeSocketPathForEnv = qgeSockFile.absolutePath
                    }
                }

                val baseExtraEnv = buildMap {
                    plan.environmentVars.forEach { (k, v) ->
                        if (EngineModeRouter.isAllowedQemuEnvEntry(k, v)) {
                            put(k, v)
                        }
                    }
                    if (!usesVmvgaSideBySideBinary && virglRenderServerFile.exists()) {
                        put("VIRGL_RENDER_SERVER_PATH", virglRenderServerFile.absolutePath)
                    }
                    if (!activeQgeSocketPathForEnv.isNullOrBlank()) {
                        put("SNAPVM_QGE_SOCK", activeQgeSocketPathForEnv)
                        put("SNAPVM_QGE_REFRESH_HZ", launchRefreshHz.toString())
                        put("SNAPVM_QGE_AHB", if (launchAhbEnabled) "1" else "0")
                        put("SNAPVM_QGE_BLACKSCREEN_MS", resolveQgeBlackscreenMs(usesVmvgaSideBySideBinary).toString())
                    }
                    val effectiveD3d9AhbPresent = usesVmvgaSideBySideBinary &&
                        launchAhbEnabled &&
                        !activeQgeSocketPathForEnv.isNullOrBlank() &&
                        resolvedTunerConfig.isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = adapterSupportsAhb)
                    if (usesVmvgaSideBySideBinary) {
                        put("SNAPVM_DXVK_DEFAULT_W", launchResW.toString())
                        put("SNAPVM_DXVK_DEFAULT_H", launchResH.toString())
                        put("SNAPVM_DXVK_DEFAULT_HZ", launchRefreshHz.toString())
                        put("SNAPVM_VMVGA_BLACKSCREEN_WATCHDOG_MS", resolveVmvgaBlackscreenWatchdogMs().toString())
                        if (resolvedTunerConfig.vmvgaForceSyncReadback) {
                            put("SNAPVM_VMVGA_FORCE_SYNC_RB", "1")
                            put("SNAPVM_FORCE_SYNC_READBACK", "1")
                        }
                        if (effectiveD3d9AhbPresent) {
                            put("SNAPVM_VMVGA_D3D9_AHB_PRESENT", "1")
                        }
                    }
                    if (sessionResolvConfPath.isNotBlank()) {
                        put("SNAPVM_RESOLV_CONF", sessionResolvConfPath)
                    }
                    if (effectiveVmForPlan.highPriorityEmulation) {
                        put("SNAPVM_HIGH_PRIORITY", "1")
                    }
                }
                val cleanQemuEnv = if (usesVmvgaSideBySideBinary) {
                    val optInTurnipIcd = resolvedTunerConfig.vmvgaVulkanIcdMode == VmvgaVulkanIcdMode.TURNIP_CUSTOM
                    val activeTurnipDriverId = VulkanDriverManager.getActiveDriverId(context).orEmpty()
                    val isAdrenoHost = VulkanDriverManager.probeHostGpu(allowEglProbe = false).family.supportsTurnip
                    val effectiveD3d9AhbPresent = launchAhbEnabled &&
                        !activeQgeSocketPathForEnv.isNullOrBlank() &&
                        resolvedTunerConfig.isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = adapterSupportsAhb)
                    val vmvgaEnvConfig = buildVmvgaAttemptEnvironment(
                        nativeLibraryDir = preFlight.nativeLibraryDir,
                        cacheDir = context.cacheDir,
                        vmSessionDir = vmSessionDir,
                        filesDir = context.filesDir,
                        extraEnv = plan.environmentVars + baseExtraEnv,
                        useVmvgaTurnipIcdFallback = useVmvgaTurnipIcdFallback || optInTurnipIcd,
                        disableGlAndSdlFallback = disableGlAndSdlFallback,
                        activeTurnipDriverId = activeTurnipDriverId,
                        enableTurnipSysmemFallback = resolvedTunerConfig.vmvgaTurnipSysmemFallback,
                        forceSyncReadback = resolvedTunerConfig.vmvgaForceSyncReadback,
                        enableD3d9AhbPresent = effectiveD3d9AhbPresent,
                        isAdrenoHost = isAdrenoHost
                    )
                    appendLog("SYSTEM", vmvgaEnvConfig.diagnosticSummary)
                    vmvgaEnvConfig.cleanEnv
                } else {
                    EngineModeRouter.buildCleanQemuEnvironment(
                        nativeLibraryDir = preFlight.nativeLibraryDir,
                        cacheDir = context.cacheDir,
                        filesDir = vmSessionDir,
                        extraEnv = baseExtraEnv,
                        vmvgaTurnipIcdJsonPath = null
                    )
                }
                val env = pb.environment()
                env.clear()
                env.putAll(cleanQemuEnv)
                val loggedGpuMode = resolveLoggedGpuModeLabel(
                    effectiveVm = effectiveVmForPlan,
                    commandArgs = plan.commandArgs,
                    usesVmvgaSideBySideBinary = usesVmvgaSideBySideBinary
                )
                appendLog(
                    "SYSTEM",
                    "Env: LD_LIBRARY_PATH=${env["LD_LIBRARY_PATH"]} GPU=$loggedGpuMode BOOT=${effectiveVm.bootloaderMode}"
                )
                scope.launch(Dispatchers.IO) {
                    val binSize = runCatching { targetBinFile.length() }.getOrDefault(0L)
                    val sha12 = computeCachedBinarySha256Prefix(targetBinFile)
                    val vgpuGen = extractVgpuGenFromArgs(plan.commandArgs)
                    appendLog(
                        "SYSTEM",
                        formatBuildFingerprintLine(
                            appVersionName = com.ruralerides.snapvm.BuildConfig.VERSION_NAME,
                            appVersionCode = com.ruralerides.snapvm.BuildConfig.VERSION_CODE,
                            binaryName = targetBinaryName,
                            binarySizeBytes = binSize,
                            sha256Prefix12 = sha12,
                            hasQge = binaryHasSnapQge,
                            vgpuGen = vgpuGen,
                            displayMode = effectiveLaunchDisplayPath,
                            ahbEnabled = launchAhbEnabled
                        )
                    )
                }
                val gpuProfile = QemuCommandBuilder.gpuFirmwareDriverProfile(effectiveVm.vgaCard, effectiveVm.bootloaderMode)
                val romFile = File(preFlight.qemuShareDir, gpuProfile.romFileName)
                appendLog(
                    "SYSTEM",
                    "[GPU] Card=${gpuProfile.vgaCard} | Firmware=${gpuProfile.romFileName} (${if (romFile.exists()) "VERIFIED ${romFile.length() / 1024}KB" else "UEFI/BUILTIN"}) | Driver=${gpuProfile.driverStackLabel}"
                )
                if (usesVmvgaSideBySideBinary) {
                    val vmvgaAudit = QemuNextGenGpuAndAeroEngine.inspectVmvgaCompanionFiles(
                        nativeLibraryDir = preFlight.nativeLibraryDir,
                        qemuShareDir = File(preFlight.qemuShareDir),
                        filesDir = context.filesDir
                    )
                    appendLog("SYSTEM", vmvgaAudit.formatSummaryLog())
                }

                // Launch VirGL-EGL 3D Acceleration Server sidecar only when QEMU uses a VirGL device
                val usesVirglDevice = plan.commandArgs.any {
                    it.contains("virtio-gpu-gl") || it.contains("virtio-vga-gl") || it.contains("virtio-gpu-rutabaga") || it.contains("egl-headless")
                }
                if (usesVirglDevice) {
                    appendLog(
                        "VIRGL",
                        "3D Pipeline Check: libvirglrenderer.so=${if (virglLibFile.exists()) "FOUND (${virglLibFile.length() / 1024}KB)" else "MISSING"} | VIRGL_RENDER_SERVER_PATH=${virglRenderServerFile.absolutePath} (${if (virglRenderServerFile.exists()) "READY" else "MISSING"})"
                    )
                    if (!virglLibFile.exists() || !virglRenderServerFile.exists()) {
                        val missingErr = "VirGL 3D init warning: bundled libvirglrenderer.so / libvirgl_render_server.so missing in ${preFlight.nativeLibraryDir}"
                        appendLog("EGL_ERR", missingErr)
                        _lastError.value = missingErr
                    }
                    if (preFlight.virglServerExists) {
                        startVirgl3dSidecar(preFlight.nativeLibraryDir, vm.id, env)
                    }
                }

                val process = try {
                    pb.start()
                } catch (startErr: Throwable) {
                    val execMsg = "[QEMU-CRASH] ProcessBuilder.start() failed for ${plan.binaryPath}: ${startErr.javaClass.simpleName}: ${startErr.message}"
                    appendLog("STDERR", execMsg)
                    val rec = VmBootWatchdog.recordSessionExit(context, effectiveVm, uptimeMs = 0L, exitCode = -1)
                    _watchdogRecommendation.value = rec
                    appendLog("SYSTEM", "[WATCHDOG] ${rec.summaryBanner}")
                    appendLog(
                        "SYSTEM",
                        "[AUTO-FALLBACK] Startup failed — try Safe Mode (VirtIO-2D + System Vulkan + Safe Dynarec), switching bootloader/VGA card, or disabling 3D acceleration."
                    )
                    appendLog("SYSTEM", "[QEMU-EXIT] QEMU exited with code -1")
                    _lastExitCode.value = -1
                    _lastError.value = execMsg
                    _processState.value = QemuProcessState.ERROR
                    cleanupAfterExit()
                    return@launch
                }
                currentProcess = process
                val qemuWatchdogId = "qemu_vm_${effectiveVm.id}_${System.currentTimeMillis()}"
                SessionProcessWatchdog.register(
                    id = qemuWatchdogId,
                    domain = SessionProcessWatchdog.EngineDomain.QEMU,
                    label = "QEMU ${effectiveVm.name}",
                    process = process,
                    loopbackPorts = listOfNotNull(
                        effectiveVm.displayPort.takeIf { vncUnixPath == null }
                    )
                )
                processLaunchedAtMs = VmBootWatchdog.recordSessionStart(context, effectiveVm.id)
                watchdogMilestoneJob?.cancel()
                watchdogMilestoneJob = launch(Dispatchers.IO) {
                    kotlinx.coroutines.delay(VmBootWatchdog.CLEAN_BOOT_THRESHOLD_MS + 500L)
                    if (currentProcess === process &&
                        (_processState.value == QemuProcessState.RUNNING || _processState.value == QemuProcessState.PAUSED)
                    ) {
                        val uptime = System.currentTimeMillis() - processLaunchedAtMs
                        if (VmBootWatchdog.recordHealthyBootMilestone(context, effectiveVm, uptime)) {
                            _watchdogRecommendation.value = null
                            appendLog(
                                "SYSTEM",
                                "[WATCHDOG] Clean boot milestone reached (${uptime / 1000L}s) — Last-Known-Good config snapshot saved."
                            )
                        }
                    }
                }

                if (hwBridgePath != null) {
                    val hostSummaryForBridge = runCatching {
                        SnapRealFirmwareEngine.HostHardwareSplashSummary.fromDeviceProfile(
                            DeviceHardwareProfiler.getOrProbeProfile(context)
                        )
                    }.getOrNull()
                    gamepadXInputBridge.attachInputManager(context)
                    gamepadXInputBridge.setOnStatePacketListener { slotState ->
                        hwBridgeClient.sendGamepadPacket(slotState)
                    }
                    hwBridgeClient.start(
                        socketPath = hwBridgePath,
                        hostSummary = hostSummaryForBridge,
                        initialBattery = batteryBridge.batteryState.value,
                        onGuestClipboard = { guestText ->
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                runCatching {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("SnapVM Guest", guestText))
                                }.onFailure { err ->
                                    appendLog("STDERR", "[SNAPVM-HWBRIDGE] clipboard apply failed: ${err.message}")
                                }
                            }
                        },
                        onLog = { stream, msg -> appendLog(stream, msg) }
                    )
                }
                if (attachedUsbSpecs.isNotEmpty()) {
                    scope.launch(Dispatchers.IO) {
                        attachedUsbSpecs.forEach { spec ->
                            if (currentProcess === process) {
                                startNativeUsbRedirBridgeForSpec(spec, waitForSocketMs = 4_000L)
                            }
                        }
                    }
                }
                batteryBridge.startMonitoring(
                    qmpSocketPath = qmpPath,
                    onBatterySnapshotUpdated = { snap ->
                        if (hwBridgePath != null && _processState.value == QemuProcessState.RUNNING) {
                            hwBridgeClient.sendBatterySnapshot(snap)
                        }
                    },
                    onChargingStateChanged = { snap ->
                        if (effectiveVm.chargerOnlyMode && !snap.isCharging && _processState.value == QemuProcessState.RUNNING) {
                            appendLog("SYSTEM", "[POWER] Charger-Only Policy triggered (${snap.plugSourceLabel}) — pausing guest VM")
                            pauseActiveVmViaQmp()
                        }
                    }
                )
                if (qmpPath != null) {
                    SnapResourceFocusEngine.registerQemuPauseResumeCallbacks(
                        onPause = {
                            val activeQmp = _activeQmpSocketPath.value ?: return@registerQemuPauseResumeCallbacks false
                            if (_processState.value != QemuProcessState.RUNNING) return@registerQemuPauseResumeCallbacks false
                            scope.launch(Dispatchers.IO) {
                                val res = qmpClient.pauseVm(activeQmp)
                                appendLog("QMP", "[SCREEN-OFF] Auto-Paused QEMU VM (${res.message})")
                            }
                            true
                        },
                        onResume = {
                            val activeQmp = _activeQmpSocketPath.value ?: return@registerQemuPauseResumeCallbacks false
                            if (_processState.value != QemuProcessState.RUNNING) return@registerQemuPauseResumeCallbacks false
                            scope.launch(Dispatchers.IO) {
                                val res = qmpClient.resumeVm(activeQmp)
                                appendLog("QMP", "[SCREEN-ON] Resumed QEMU VM (${res.message})")
                                emitQgeOwnerSummary("post_screen_on")
                            }
                            true
                        }
                    )
                }
                if (qmpPath != null && effectiveVmForPlan.virtioBalloonEnabled) {
                    val guestBaseRamMb = activeLaunchedRamMb.takeIf { it > 0 } ?: effectiveVmForPlan.ramLimitMb
                    SnapResourceFocusEngine.registerQmpBalloonReclaimCallback { memAvailMb ->
                        val activeQmp = _activeQmpSocketPath.value ?: return@registerQmpBalloonReclaimCallback false
                        if (_processState.value != QemuProcessState.RUNNING) return@registerQmpBalloonReclaimCallback false
                        val headroom = SnapResourceFocusEngine.readHostMemoryHeadroom()
                        val qgeAhbActive = _activeQgeDisplayClient.value?.let {
                            it.isConnected && it.state.value.isZeroCopyAhb
                        } == true
                        if (!shouldApplyOomShieldBalloonReclaim(
                                memAvailableMb = memAvailMb,
                                memTotalMb = headroom.memTotalMb,
                                qgeAhbActive = qgeAhbActive
                            )
                        ) {
                            appendLog(
                                "QMP",
                                "[SNAPGOVERNOR-BALLOON] Deferred non-critical reclaim while live 3D-AHB owns display (memAvail=${memAvailMb}MB memTotal=${headroom.memTotalMb}MB)"
                            )
                            return@registerQmpBalloonReclaimCallback false
                        }
                        val ceilingMb = activeLaunchedRamMb.takeIf { it > 0 } ?: guestBaseRamMb
                        val rawTargetMb = (ceilingMb * 65 / 100)
                            .coerceAtMost((memAvailMb - 256).coerceAtLeast(512))
                        val reclaimTargetMb = QemuCommandBuilder.clampBalloonTargetMb(rawTargetMb, ceilingMb)
                        scope.launch(Dispatchers.IO) {
                            val res = qmpClient.setBalloonMemoryMb(activeQmp, reclaimTargetMb)
                            appendLog("QMP", "[SNAPGOVERNOR-BALLOON] memAvail=${memAvailMb}MB -> target=${reclaimTargetMb}MB (cap=${ceilingMb}MB) (${res.message})")
                        }
                        true
                    }
                }

                if (lanVncBindAll && qmpPath != null) {
                    val otp = _lanStreamState.value.oneTimePassword.ifBlank { LanRemoteServerAndQr.generateOneTimePassword() }
                    _lanStreamState.value = LanRemoteServerAndQr.buildSession(
                        context = context,
                        port = effectiveVm.displayPort,
                        enabled = true,
                        existingPassword = otp
                    )
                    launch(Dispatchers.IO) {
                        kotlinx.coroutines.delay(900L)
                        if (currentProcess === process) {
                            val pwRes = qmpClient.setVncPassword(qmpPath, otp)
                            appendLog("QMP", "[LAN-QR] ${pwRes.message} (IP=${_lanStreamState.value.hostIp}:${effectiveVm.displayPort})")
                        }
                    }
                }

                if (wantsLiveWavAudio) {
                    runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.ensureStarted(context) }
                    audioBridge.startStreaming(audioWavFile) { msg ->
                        appendLog("SYSTEM", msg)
                    }
                }

                acquireCpuWakeLock()

                val pid = extractChildPid(process)
                _activePid.value = pid
                val accelIdx = plan.commandArgs.indexOf("-accel")
                val activeAccelArg = if (accelIdx >= 0 && accelIdx + 1 < plan.commandArgs.size) {
                    plan.commandArgs[accelIdx + 1]
                } else {
                    ""
                }
                val baseAccelLabel = when {
                    plan.binaryPath.endsWith("libproot.so") -> "PRoot Native (ARM64)"
                    plan.binaryPath.endsWith("liblkvm.so") -> if (preFlight.kvmAccessible) "KVMtool EL2 (Hardware)" else "QEMU TCG (Software)"
                    plan.binaryPath.endsWith("libsheepshaver.so") -> "SheepShaver PPC (JIT)"
                    activeAccelArg.startsWith("kvm", ignoreCase = true) -> "KVM EL2 (Hardware)"
                    activeAccelArg.startsWith("gunyah", ignoreCase = true) -> "Gunyah EL2 (Hardware)"
                    _activeAccelStatus.value.startsWith("QEMU TCG (Software)") -> _activeAccelStatus.value
                    else -> "QEMU TCG (Software)"
                }
                _activeAccelStatus.value = baseAccelLabel
                _processState.value = QemuProcessState.RUNNING
                bindForegroundCallbacks()
                QemuForegroundService.startOrUpdate(context, "${vm.name} (${engine.engineId})", pid, isPaused = false)
                val startupChime = VmStartupChime.fromId(effectiveVm.startupChimeId)
                if (startupChime != VmStartupChime.NONE) {
                    VmStartupChimePlayer.playAsync(startupChime.id)
                }
                val loggedDisplayBackend = if (
                    effectiveVm.displayBackend.equals(QemuCommandBuilder.DISPLAY_QGE, ignoreCase = true) &&
                    (!wantsSnapQge || sessionQgeDisplayClient == null)
                ) {
                    QemuCommandBuilder.DISPLAY_VNC
                } else {
                    effectiveVm.displayBackend
                }
                appendLog(
                    "SYSTEM",
                    "${engine.displayName} started (PID=${pid ?: "unknown"}, Accel=$baseAccelLabel, Display=${loggedDisplayBackend}:${effectiveVm.displayPort}, VGA=${effectiveVm.vgaCard}, 3D=${effectiveVm.enable3dAcceleration}, CPU=${effectiveVm.cpuModel})"
                )

                if (pid != null) {
                    launch(Dispatchers.IO) {
                        val minPinCores = (effectiveVm.cpuCores + 1).coerceIn(4, 8)
                        val (fastCores, maskHex) = if (launchTunerConfig.primeCore2VcpuTurbo) {
                            ProcTelemetryReader.readPrimeCoreCpuMask(maxPrimeCount = 2)
                        } else {
                            ProcTelemetryReader.readPerformanceCpuMask(minCoreCount = minPinCores)
                        }
                        val pinLabel = if (launchTunerConfig.primeCore2VcpuTurbo) "Prime-Turbo cores" else "Big/Prime cores"
                        // Re-apply big-core / Prime CPU affinity & high thread priority immediately and as QEMU spawns MTTCG vCPU & IOThread workers
                        val delaysMs = listOf(0L, 120L, 600L, 2000L)
                        for ((stageIdx, waitMs) in delaysMs.withIndex()) {
                            kotlinx.coroutines.delay(waitMs)
                            if (currentProcess !== process) break
                            val boostedThreads = boostProcessThreadsPriority(pid)
                            if (vm.pinPerformanceCores || launchTunerConfig.primeCore2VcpuTurbo) {
                                val pinnedOk = pinProcessTreeToMask(pid, maskHex)
                                if (stageIdx == 0 && pinnedOk) {
                                    appendLog(
                                        "SYSTEM",
                                        "Native Speed Scheduler: Pinned PID $pid ($boostedThreads threads) to $pinLabel $fastCores (mask=$maskHex)"
                                    )
                                }
                            }
                            // Once MTTCG vCPU threads are spawned (~600ms), use paired Wireless ADB shell (UID 2000)
                            // to enable Power HAL Fixed Performance Mode, Active standby bucket, and verified taskset/renice.
                            if (stageIdx == 2) {
                                val adbSaved = runCatching { SnapVmAdbBridge.getSavedPairingRecord(context) }.getOrNull()
                                val liveConnected = SnapVmAdbBridge.livePairingState.value.discoveredConnect != null
                                if (adbSaved?.isPaired == true || liveConnected) {
                                    val boostRes = runCatching {
                                        SnapVmAdbBridge.applyLiveVmPerformanceBoost(
                                            context = context,
                                            targetPid = pid,
                                            cpuMaskHex = maskHex,
                                            findCrosvmPidIfNull = false
                                        )
                                    }.getOrNull()
                                    if (boostRes != null && currentProcess === process) {
                                        if (boostRes.appliedAny) {
                                            if (!_activeAccelStatus.value.contains("ADB Power+CPU Boost")) {
                                                _activeAccelStatus.value = "${_activeAccelStatus.value} • ADB Power+CPU Boost"
                                            }
                                            appendLog("SYSTEM", "[ADB-BOOST] PID $pid: ${boostRes.summary}")
                                        } else {
                                            appendLog("SYSTEM", "[ADB-BOOST] ${boostRes.summary}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val stderrBuffer = java.util.Collections.synchronizedList(mutableListOf<String>())

                // Stream QEMU stdout / -serial stdio non-blocking by chunks for VM Mode.
                val stdoutJob = launch(Dispatchers.IO) {
                    try {
                        java.io.InputStreamReader(process.inputStream, Charsets.UTF_8).use { reader ->
                            val buf = CharArray(1024)
                            val lineBuf = StringBuilder()
                            val serialAccum = StringBuilder()
                            var lastAutoBootKeyMs = 0L
                            var readCount: Int
                            while (reader.read(buf).also { readCount = it } != -1) {
                                if (readCount <= 0) continue
                                val chunk = stripAnsiControlSequences(String(buf, 0, readCount))
                                if (chunk.isNotEmpty()) {
                                    for (ch in chunk) {
                                        when (ch) {
                                            '\r' -> Unit
                                            '\n' -> {
                                                serialAccum.append('\n')
                                                if (lineBuf.isNotEmpty()) {
                                                    val completedLine = lineBuf.toString()
                                                    appendLog("STDOUT", completedLine)
                                                    lineBuf.clear()
                                                    val lineLow = completedLine.lowercase()
                                                    if (lineLow.contains("0x000000a5") ||
                                                        lineLow.contains("000000a5") ||
                                                        lineLow.contains("not fully acpi compliant") ||
                                                        lineLow.contains("acpi_bios_error")
                                                    ) {
                                                        stderrBuffer.add(completedLine)
                                                        QemuCrashAnalyzer.analyze(stderrBuffer.toList(), 0)?.let { liveDiag ->
                                                            _crashDiagnosis.value = liveDiag
                                                            appendLog(
                                                                "SYSTEM",
                                                                "[QEMU-ACPI] Detected Windows XP ACPI BSOD (STOP: 0x000000A5) — Enable Legacy XP + Disable ACPI (-no-acpi) fix ready!"
                                                            )
                                                        }
                                                    }
                                                    val lineNowMs = System.currentTimeMillis()
                                                    if (autoBootAnyKeyEnabled && isUefiRemovableBootStartLine(completedLine) && (lineNowMs - lastAutoBootKeyMs) > 5_000L) {
                                                        lastAutoBootKeyMs = lineNowMs
                                                        appendLog(
                                                            "SYSTEM",
                                                            "[AUTO-BOOT] EDK2 starting optical/USB installer — pulsing Space + Enter across 4.8s to catch Windows \"Press any key\" prompt..."
                                                        )
                                                        launch(Dispatchers.IO) {
                                                            val qmpSock = _activeQmpSocketPath.value
                                                            for (delayMs in longArrayOf(400L, 800L, 1400L, 2200L)) {
                                                                kotlinx.coroutines.delay(delayMs)
                                                                if (currentProcess !== process) break
                                                                sendSerialText(" \r")
                                                                if (!qmpSock.isNullOrBlank()) {
                                                                    val spcRes = qmpClient.sendKeys(qmpSock, listOf("spc"), 120)
                                                                    appendLog("QMP", spcRes.message)
                                                                    val retRes = qmpClient.sendKeys(qmpSock, listOf("ret"), 120)
                                                                    appendLog("QMP", retRes.message)
                                                                }
                                                            }
                                                            if (currentProcess === process) {
                                                                val pidVal = _activePid.value
                                                                val ioReadMb = if (pidVal != null) {
                                                                    runCatching {
                                                                        val txt = java.io.File("/proc/$pidVal/io").readText()
                                                                        val rchar = Regex("read_bytes:\\s*(\\d+)").find(txt)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                                                                        rchar / (1024L * 1024L)
                                                                    }.getOrDefault(0L)
                                                                } else 0L
                                                                appendLog(
                                                                    "SYSTEM",
                                                                    "[AUTO-BOOT] Boot key sequence sent (disk/ISO read=${ioReadMb} MB). Windows boot.wim loads via VirtIO-SCSI DMA — allow setup a moment to appear."
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            '\b' -> {
                                                if (serialAccum.isNotEmpty() && serialAccum.last() != '\n') {
                                                    serialAccum.deleteCharAt(serialAccum.length - 1)
                                                }
                                                if (lineBuf.isNotEmpty()) {
                                                    lineBuf.deleteCharAt(lineBuf.length - 1)
                                                }
                                            }
                                            else -> {
                                                serialAccum.append(ch)
                                                lineBuf.append(ch)
                                            }
                                        }
                                    }
                                    if (serialAccum.length > 16_000) {
                                        serialAccum.delete(0, serialAccum.length - 12_000)
                                    }
                                    _serialConsoleText.value = serialAccum.toString()

                                    // Flush partial interactive prompts into Logcat immediately too
                                    val partial = lineBuf.toString()
                                    val nowMs = System.currentTimeMillis()
                                    if (autoBootAnyKeyEnabled && (isUefiCdBootPrompt(partial) || isUefiCdBootPrompt(chunk)) && (nowMs - lastAutoBootKeyMs) > 4_000L) {
                                        lastAutoBootKeyMs = nowMs
                                        appendLog(
                                            "SYSTEM",
                                            "[AUTO-BOOT] Detected Windows/UEFI \"Press any key to boot from CD or DVD\" prompt — auto-sending Space + Enter via UEFI Serial & QMP (eject ISO after OS install)."
                                        )
                                        sendSerialText(" \r")
                                        sendKeyViaQmp(listOf("spc"), holdTimeMs = 150)
                                        sendKeyViaQmp(listOf("ret"), holdTimeMs = 150)
                                        launch(Dispatchers.IO) {
                                            kotlinx.coroutines.delay(450L)
                                            if (currentProcess === process) {
                                                sendSerialText(" \r")
                                                sendKeyViaQmp(listOf("spc"), holdTimeMs = 150)
                                                sendKeyViaQmp(listOf("ret"), holdTimeMs = 150)
                                            }
                                        }
                                    }
                                    if (partial.endsWith("login: ", ignoreCase = true) ||
                                        partial.endsWith("Password: ", ignoreCase = true) ||
                                        partial.endsWith("# ") ||
                                        partial.endsWith("$ ")
                                    ) {
                                        appendLog("STDOUT", partial)
                                        lineBuf.clear()
                                    }
                                }
                            }
                            if (lineBuf.isNotEmpty()) {
                                appendLog("STDOUT", lineBuf.toString())
                            }
                        }
                    } catch (_: Exception) {
                    }
                }

                // Stream stderr and surface any EGL / VirGL / Vulkan 3D init diagnostics directly in Full Log
                val stderrJob = launch(Dispatchers.IO) {
                    var suppressedRefcountLines = 0
                    var loggedRefcountNotice = false
                    try {
                        BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                line?.let { text ->
                                    val low = text.lowercase()
                                    val isBenignRefcountRepair =
                                        text.startsWith("ERROR cluster ") && text.contains("refcount=") ||
                                            text.startsWith("Repairing cluster ") ||
                                            text.startsWith("Rebuilding refcount structure")
                                    if (isBenignRefcountRepair) {
                                        suppressedRefcountLines++
                                        if (!loggedRefcountNotice) {
                                            loggedRefcountNotice = true
                                            appendLog(
                                                "SYSTEM",
                                                "[DISK] QEMU auto-rebuilding dirty QCOW2 refcount table (use Disks -> Repair QCOW2 or Graceful Stop to keep disks clean)..."
                                            )
                                        }
                                        return@let
                                    }
                                    if (suppressedRefcountLines > 0) {
                                        appendLog(
                                            "SYSTEM",
                                            "[DISK] QEMU finished automatic QCOW2 refcount rebuild ($suppressedRefcountLines cluster entries repaired)."
                                        )
                                        suppressedRefcountLines = 0
                                    }
                                    stderrBuffer.add(text)
                                    val isGlOrEglLine = low.contains("egl") ||
                                        low.contains("virgl") ||
                                        low.contains("venus") ||
                                        low.contains("virtio-gpu-gl") ||
                                        low.contains("virtio-vga-gl") ||
                                        low.contains("opengl") ||
                                        low.contains("render_server") ||
                                        low.contains("gl=") ||
                                        low.contains("vulkan") ||
                                        low.contains("dri")
                                    val isGlError = isGlOrEglLine && (
                                        low.contains("fail") ||
                                            low.contains("error") ||
                                            low.contains("not available") ||
                                            low.contains("not supported") ||
                                            low.contains("cannot") ||
                                            low.contains("unknown") ||
                                            low.contains("invalid") ||
                                            low.contains("unable")
                                        )
                                    val isBenignWarning = isBenignStderrWarning(text)
                                    if (text.contains("[SNAPVM-CRASH]") && initialAttemptCrashSignalLine == null) {
                                        initialAttemptCrashSignalLine = text
                                    }
                                    val isWatchdogRecovery = text.contains("[SNAPVM-VMVGA-WATCHDOG] recovered") ||
                                        text.contains("[SNAPVM-QGE] blackscreen_recovered")
                                    if (!isWatchdogRecovery && !_isShuttingDownCleanly.value && (text.contains("[SNAPVM-VMVGA-WATCHDOG]") || text.contains("[SNAPVM-QGE-WATCHDOG]"))) {
                                        val isRealAhbFailure = isAhbOrWsiWatchdogFailure(text)
                                        val shouldPersistAhbQuirk = shouldPersistAhbQuirk(
                                            launchAhbEnabled = launchAhbEnabled,
                                            alreadyRecorded = resolvedTunerConfig.autoHealAhbFallback || !isRealAhbFailure,
                                            currentMode = _liveDisplayPathMode.value
                                        )
                                        if (shouldPersistAhbQuirk) {
                                            VmRuntimeTunerStore.recordAutoHealAhbFallback(
                                                context = context,
                                                vmId = effectiveVmForPlan.id,
                                                reason = text.trim().take(160),
                                                preserveExistingReason = true
                                            )
                                        } else {
                                            appendLog(
                                                "SYSTEM",
                                                "[SNAPVM-QGE] Skipping Auto-Heal AHB quirk persistence (ahb=$launchAhbEnabled, alreadyRecorded=${resolvedTunerConfig.autoHealAhbFallback}, realAhbFail=$isRealAhbFailure, mode=${_liveDisplayPathMode.value.storageKey}, source=stderr_watchdog)"
                                            )
                                        }
                                        if (shouldDemoteLiveDisplayPathOnWatchdog(text, _liveDisplayPathMode.value)) {
                                            _liveDisplayPathMode.value = LiveDisplayPathMode.MEMFD_2D_SAFE
                                        }
                                    } else if (shouldRestoreAutoAhbOnLiveFrame(
                                            line = text,
                                            launchDisplayPath = effectiveLaunchDisplayPath,
                                            currentMode = _liveDisplayPathMode.value
                                        )
                                    ) {
                                        _liveDisplayPathMode.value = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
                                    }
                                    val annotatedText = annotateWddmAhbSampleLine(text)
                                    if (annotatedText.contains("[SNAPVM-PERF-QGE]")) {
                                        parseQgePerfLine(annotatedText)?.let { parsed ->
                                            _qgePerfTelemetry.value = parsed
                                            _activeQgePerfTelemetry.value = parsed
                                        }
                                    }
                                    when {
                                        isBenignWarning -> {
                                            val tag = when {
                                                low.contains("spice") || low.contains("vd_interface") -> "[SPICE]"
                                                annotatedText.trimStart().startsWith("info:", ignoreCase = true) ||
                                                    annotatedText.trimStart().startsWith("warn:", ignoreCase = true) -> "[DXVK]"
                                                annotatedText.startsWith("[SNAPVM-") -> ""
                                                else -> "[TCG]"
                                            }
                                            appendLog("SYSTEM", if (tag.isEmpty()) annotatedText else "$tag $annotatedText")
                                        }
                                        isGlError -> {
                                            appendLog("EGL_ERR", annotatedText)
                                            _lastError.value = "EGL/VirGL 3D Error: $annotatedText"
                                        }
                                        isGlOrEglLine -> {
                                            appendLog("VIRGL", annotatedText)
                                        }
                                        else -> {
                                            appendLog("STDERR", annotatedText)
                                        }
                                    }
                                }
                            }
                            if (suppressedRefcountLines > 0) {
                                appendLog(
                                    "SYSTEM",
                                    "[DISK] QEMU finished automatic QCOW2 refcount rebuild ($suppressedRefcountLines cluster entries repaired)."
                                )
                            }
                        }
                    } catch (_: Exception) {
                    }
                }

                monitorJob = launch(Dispatchers.IO) {
                    val exitCode = try {
                        process.waitFor()
                    } catch (_: InterruptedException) {
                        -1
                    } finally {
                        SessionProcessWatchdog.unregister(qemuWatchdogId)
                    }
                    // Give stdout and stderr readers a brief moment to finish draining buffers
                    kotlinx.coroutines.withTimeoutOrNull(850L) {
                        stdoutJob.join()
                        stderrJob.join()
                    }
                    _lastExitCode.value = exitCode
                    if (recoveryAttemptCount == 0) {
                        initialAttemptExitCode = exitCode
                    }
                    if (userRequestedStop && (exitCode == 0 || exitCode == 137 || exitCode == 143 || exitCode == -1)) {
                        appendLog("SYSTEM", "[QEMU-EXIT] ${engine.engineId} stopped cleanly by user request (code $exitCode)")
                        _lastError.value = null
                        _processState.value = QemuProcessState.STOPPED
                        cleanupAfterExit()
                        return@launch
                    }
                    val fatalSignalName = signalNameForExitCode(exitCode)
                    val exitSuffix = if (fatalSignalName != null) " ($fatalSignalName)" else ""
                    appendLog("SYSTEM", "[QEMU-EXIT] ${engine.engineId} process exited with code $exitCode$exitSuffix")
                    var fatalSignalLogcatSummary = ""
                    if (fatalSignalName != null && !userRequestedStop) {
                        val crashLines = captureFatalSignalLogcatLines(binaryFile.name)
                        if (crashLines.isNotEmpty()) {
                            crashLines.forEach { line ->
                                appendLog("STDERR", "[CRASH-LOGCAT] $line")
                            }
                            fatalSignalLogcatSummary = crashLines.firstOrNull {
                                it.contains("pc ", ignoreCase = true) ||
                                    it.contains("signal ", ignoreCase = true) ||
                                    it.contains("SNAPVM-CRASH", ignoreCase = true) ||
                                    it.contains("#00", ignoreCase = true)
                            } ?: crashLines.first()
                        }
                    }
                    val elapsedMs = System.currentTimeMillis() - processLaunchedAtMs
                    if (exitCode != 0 &&
                        (_processState.value == QemuProcessState.RUNNING || _processState.value == QemuProcessState.PAUSED)
                    ) {
                        val stderrTail = stderrBuffer
                            .filter { it.isNotBlank() }
                            .takeLast(3)
                            .joinToString(" | ")
                        val launchedWithSdlOrEgl = plan.commandArgs.any {
                            it.startsWith("sdl") || it.startsWith("egl-headless")
                        }
                        val lowTail = stderrTail.lowercase()
                        val fullStderrLow = stderrBuffer.joinToString("\n").lowercase()
                        val isMissingWarmSnapshotFailure = !bypassWarmBoot &&
                            !effectiveLoadVmTag.isNullOrBlank() &&
                            VirtualizationEngineType.isQemuBackedRuntime(engine.engineId) && (
                            fullStderrLow.contains("does not exist in one or more devices") ||
                                fullStderrLow.contains("could not load vm state") ||
                                fullStderrLow.contains("error while loading state") ||
                                (fullStderrLow.contains("snapshot") && (
                                    fullStderrLow.contains("does not exist") ||
                                        fullStderrLow.contains("not found") ||
                                        fullStderrLow.contains("not supported") ||
                                        fullStderrLow.contains("loadvm")
                                    ))
                            )
                        if (isMissingWarmSnapshotFailure) {
                            appendLog(
                                "SYSTEM",
                                "[WARM-BOOT] Saved state '$effectiveLoadVmTag' is missing or incompatible with an attached device/NVRAM — automatically falling back to normal Cold Boot..."
                            )
                            _lastError.value = null
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            launchVmInternal(
                                vm = vm,
                                disableGlAndSdlFallback = disableGlAndSdlFallback,
                                bypassWarmBoot = true,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll
                            )
                            return@launch
                        }
                        val launchedWithSnapBiosOrSplash = plan.commandArgs.any { arg ->
                            arg.contains(QemuFirmwareManager.SNAPBIOS_256K, ignoreCase = true) ||
                                arg.contains("splash=", ignoreCase = true)
                        }
                        val isEarlySnapBiosCrash = launchedWithSnapBiosOrSplash &&
                            exitCode != 0 &&
                            elapsedMs < 4_000L &&
                            !resolvedTunerConfig.splashFallbackStockBios &&
                            VirtualizationEngineType.isQemuBackedRuntime(engine.engineId)
                        if (isEarlySnapBiosCrash) {
                            val rollbackReason = "Early boot exit=$exitCode (${elapsedMs}ms) with SnapBIOS/splash"
                            VmRuntimeTunerStore.recordSplashFallbackStockBios(
                                context = context,
                                vmId = effectiveVm.id,
                                reason = rollbackReason
                            )
                            appendLog(
                                "SYSTEM",
                                "[SNAPBIOS-ROLLBACK] $rollbackReason — automatically pinning VM #${effectiveVm.id} to stock bios-256k.bin + splash-off"
                            )
                        }
                        val isSigbusOrSigsegvEarly = (exitCode == 135 || exitCode == 139) &&
                            elapsedMs < 3_000L &&
                            VirtualizationEngineType.isQemuBackedRuntime(engine.engineId)
                        if (isSigbusOrSigsegvEarly) {
                            val probeResult = runQemuSigbusVersionProbe(
                                binaryFile = binaryFile,
                                qemuShareDirPath = preFlight.qemuShareDir,
                                qemuEnv = cleanQemuEnv,
                                activeVgaRomName = gpuProfile.romFileName
                            )
                            appendLog("SYSTEM", probeResult.summaryLogLine)
                            val isX86LegacyBios = effectiveVm.architecture in setOf(
                                QemuCommandBuilder.ARCH_X86_64,
                                QemuCommandBuilder.ARCH_I386
                            ) && !SnapRealFirmwareEngine.isUefiMode(effectiveVm.bootloaderMode, effectiveVm.architecture)
                            if (probeResult.versionExitCode == 135 || probeResult.versionExitCode == 139) {
                                val alignReason = probeResult.alignmentCheck?.let {
                                    if (!it.is16KbAligned) "ELF LOAD segments not 16KB aligned (${it.diagnosticSummary})"
                                    else "ELF segments 16KB aligned (p_align=0x${it.minLoadAlignment.toString(16)}), crash likely caused by runtime memory mapping"
                                } ?: "likely 4KB vs 16KB page-alignment on Android 15/16/17"
                                appendLog(
                                    "SYSTEM",
                                    "[QEMU-SIGBUS-BINARY] ${effectiveVm.architecture} shared library crashed with SIGBUS (exit=${probeResult.versionExitCode}) on --version ($alignReason; aarch64 QEMU remains supported)"
                                )
                                if (probeResult.externalFallbackBinary != null) {
                                    appendLog(
                                        "SYSTEM",
                                        "[QEMU-SIGBUS-BINARY] Found external fallback executable binary: ${probeResult.externalFallbackBinary.absolutePath}"
                                    )
                                }
                            } else if (!safeSeaBiosMinimalFallback &&
                                probeResult.versionExitCode == 0 &&
                                isX86LegacyBios
                            ) {
                                appendLog(
                                    "SYSTEM",
                                    "[QEMU-SIGBUS-PROBE] Binary healthy — retrying with minimal Safe SeaBIOS profile (stock bios-256k.bin, splash-off)"
                                )
                                _lastError.value = null
                                cleanupAfterExit(preserveActiveStateForRecovery = true)
                                launchVmInternal(
                                    vm = vm,
                                    disableGlAndSdlFallback = true,
                                    bypassWarmBoot = true,
                                    sandboxSnapshotMode = sandboxSnapshotMode,
                                    luksPassphrase = luksPassphrase,
                                    lanVncBindAll = lanVncBindAll,
                                    disableAudioFallback = disableAudioFallback,
                                    overrideRamLimitMb = overrideRamLimitMb,
                                    recoveryAttemptCount = recoveryAttemptCount + 1,
                                    safeSeaBiosMinimalFallback = true
                                )
                                return@launch
                            }
                        } else if (isEarlySnapBiosCrash && recoveryAttemptCount < 1 && !safeSeaBiosMinimalFallback) {
                            appendLog(
                                "SYSTEM",
                                "[SNAPBIOS-ROLLBACK] Retrying VM #${effectiveVm.id} immediately with stock bios-256k.bin and splash disabled"
                            )
                            _lastError.value = null
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            launchVmInternal(
                                vm = vm,
                                disableGlAndSdlFallback = disableGlAndSdlFallback,
                                bypassWarmBoot = true,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll,
                                disableAudioFallback = disableAudioFallback,
                                overrideRamLimitMb = overrideRamLimitMb,
                                recoveryAttemptCount = recoveryAttemptCount + 1,
                                safeSeaBiosMinimalFallback = false
                            )
                            return@launch
                        }
                        val hasExplicitGlError = fullStderrLow.contains("egl") ||
                            fullStderrLow.contains("render node") ||
                            fullStderrLow.contains("virgl") ||
                            fullStderrLow.contains("opengl") ||
                            fullStderrLow.contains("virtio-gpu-gl") ||
                            fullStderrLow.contains("virtio-vga-gl") ||
                            fullStderrLow.contains("vmvga") ||
                            fullStderrLow.contains("dxvk")
                        val isVmvgaSideBySideCrash = (usesVmvgaSideBySideBinary ||
                            effectiveVm.vgaCard == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK) &&
                            exitCode != 0 &&
                            elapsedMs < 15_000L
                        val isDisplayOrExperimentalFlagFailure = isVmvgaSideBySideCrash || (
                            (hasExplicitGlError || launchedWithSdlOrEgl || effectiveVm.useCustomTurnipDriver || effectiveVm.nativeContextGpuEnabled || effectiveVm.storageController == "ufs") &&
                                elapsedMs < 10_000L && (
                                hasExplicitGlError ||
                                    lowTail.contains("sdl") ||
                                    lowTail.contains("display") ||
                                    lowTail.contains("venus") ||
                                    lowTail.contains("vulkan") ||
                                    lowTail.contains("turnip") ||
                                    lowTail.contains("native-context") ||
                                    lowTail.contains("blob") ||
                                    lowTail.contains("ufs") ||
                                    lowTail.contains("x11") ||
                                    lowTail.contains("dri") ||
                                    lowTail.contains("drm") ||
                                    lowTail.contains("video device") ||
                                    lowTail.isBlank()
                                )
                            )
                        // Before downgrading VMVGA all the way to stock 2D VirtIO-VGA, if Android's
                        // system /system/lib64/libvulkan.so failed DXVK initialization on Attempt 1
                        // and a staged Turnip/Freedreno ICD JSON passes VK_KHR_surface verification,
                        // retry VMVGA once (Attempt 2) with isolated VK_ICD_FILENAMES + Khronos loader.
                        val isVmvgaVulkanExtensionFailure = usesVmvgaSideBySideBinary &&
                            !useVmvgaTurnipIcdFallback &&
                            !disableGlAndSdlFallback &&
                            recoveryAttemptCount < 2 &&
                            VirtualizationEngineType.isQemuBackedRuntime(engine.engineId) && (
                            fullStderrLow.contains("vk_ext_headless_surface") ||
                                fullStderrLow.contains("vk_khr_android_surface") ||
                                fullStderrLow.contains("vk_khr_surface") ||
                                fullStderrLow.contains("vulkan instance extension") ||
                                fullStderrLow.contains("dxvk initialization failed") ||
                                fullStderrLow.contains("vkcreateinstance") ||
                                fullStderrLow.contains("vkcreatedevice") ||
                                fullStderrLow.contains("failed to create vulkan")
                            )
                        if (isVmvgaVulkanExtensionFailure) {
                            val turnipIcd = resolveVmvgaTurnipIcdJson(
                                filesDir = context.filesDir,
                                nativeLibraryDir = preFlight.nativeLibraryDir,
                                activeTurnipDriverId = VulkanDriverManager.getActiveDriverId(context).orEmpty()
                            )
                            if (turnipIcd != null && verifyTurnipIcdSupportsSurface(turnipIcd)) {
                                appendLog(
                                    "SYSTEM",
                                    "[VMVGA-VULKAN] Attempt 1 system Vulkan failed DXVK check — retrying VMVGA (Attempt 2) with verified Turnip/Freedreno ICD (${turnipIcd.name})..."
                                )
                                _lastError.value = null
                                cleanupAfterExit(preserveActiveStateForRecovery = true)
                                launchVmInternal(
                                    vm = vm,
                                    disableGlAndSdlFallback = false,
                                    bypassWarmBoot = bypassWarmBoot,
                                    sandboxSnapshotMode = sandboxSnapshotMode,
                                    luksPassphrase = luksPassphrase,
                                    lanVncBindAll = lanVncBindAll,
                                    disableAudioFallback = disableAudioFallback,
                                    overrideRamLimitMb = overrideRamLimitMb,
                                    recoveryAttemptCount = recoveryAttemptCount + 1,
                                    useVmvgaTurnipIcdFallback = true
                                )
                                return@launch
                            } else if (turnipIcd != null) {
                                appendLog(
                                    "SYSTEM",
                                    "[VMVGA-VULKAN] Skipping Attempt 2 Turnip fallback (${turnipIcd.name}) — ICD target library is missing VK_KHR_surface; falling back cleanly to stock QEMU VirtIO-2D."
                                )
                            }
                        }
                        if (!disableGlAndSdlFallback && recoveryAttemptCount < 2 && isDisplayOrExperimentalFlagFailure && VirtualizationEngineType.isQemuBackedRuntime(engine.engineId)) {
                            val signalHint = if (fatalSignalName != null) " ($fatalSignalName, exit=$exitCode)" else " (exit=$exitCode)"
                            val reason = stderrTail.ifBlank {
                                if (isVmvgaSideBySideCrash) {
                                    "VMVGA/DXVK process failed$signalHint"
                                } else {
                                    "Experimental GPU/Vulkan/UFS initialization failed$signalHint"
                                }
                            }
                            appendLog(
                                "EGL_ERR",
                                "[STABILITY] Auto-fallback triggered: $reason -> switching automatically to stock QEMU Safe VirtIO-2D Display & System Vulkan..."
                            )
                            _lastError.value = "Auto-fallback ($reason) — running in Safe Display/Storage mode"
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            launchVmInternal(
                                vm = vm,
                                disableGlAndSdlFallback = true,
                                bypassWarmBoot = bypassWarmBoot,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll,
                                disableAudioFallback = disableAudioFallback,
                                overrideRamLimitMb = overrideRamLimitMb,
                                recoveryAttemptCount = recoveryAttemptCount + 1
                            )
                            return@launch
                        }

                        // Automatic Audio Safe-Fallback (if ALSA/Pulse/AAudio fails on OEM ROM)
                        val isAudioBackendFailure = !disableAudioFallback &&
                            recoveryAttemptCount < 2 &&
                            elapsedMs < 10_000L &&
                            VirtualizationEngineType.isQemuBackedRuntime(engine.engineId) && (
                            fullStderrLow.contains("audiodev") ||
                                fullStderrLow.contains("could not initialize audio") ||
                                fullStderrLow.contains("audio: failed") ||
                                fullStderrLow.contains("pulseaudio") ||
                                fullStderrLow.contains("alsa")
                            )
                        if (isAudioBackendFailure) {
                            appendLog(
                                "SYSTEM",
                                "[STABILITY] Audio backend initialization failed — auto-relaunching cleanly with silent audio fallback..."
                            )
                            _lastError.value = null
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            launchVmInternal(
                                vm = vm,
                                disableGlAndSdlFallback = disableGlAndSdlFallback,
                                bypassWarmBoot = bypassWarmBoot,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll,
                                disableAudioFallback = true,
                                overrideRamLimitMb = overrideRamLimitMb,
                                recoveryAttemptCount = recoveryAttemptCount + 1
                            )
                            return@launch
                        }

                        // Automatic Guest RAM Pressure Self-Healing (prevents mmap / guest RAM allocation crashes on tight memory)
                        val isRamAllocFailure = recoveryAttemptCount < 2 &&
                            elapsedMs < 10_000L &&
                            effectiveVm.ramLimitMb > 1024 &&
                            VirtualizationEngineType.isQemuBackedRuntime(engine.engineId) && (
                            fullStderrLow.contains("cannot set up guest memory") ||
                                fullStderrLow.contains("cannot allocate memory") ||
                                fullStderrLow.contains("ram_block_add") ||
                                fullStderrLow.contains("out of memory")
                            )
                        if (isRamAllocFailure) {
                            val steppedRamMb = (((effectiveVm.ramLimitMb * 65) / 100) / 64 * 64).coerceAtLeast(1024)
                            appendLog(
                                "SYSTEM",
                                "[STABILITY] Host RAM allocation pressure detected — auto-scaling guest RAM ${effectiveVm.ramLimitMb} MB -> $steppedRamMb MB and relaunching..."
                            )
                            _lastError.value = null
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            launchVmInternal(
                                vm = vm,
                                disableGlAndSdlFallback = disableGlAndSdlFallback,
                                bypassWarmBoot = bypassWarmBoot,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll,
                                disableAudioFallback = disableAudioFallback,
                                overrideRamLimitMb = steppedRamMb,
                                recoveryAttemptCount = recoveryAttemptCount + 1
                            )
                            return@launch
                        }

                        // Automatic QCOW2 Image Write-Lock Self-Healing (clears orphaned QEMU processes & stale sockets after crash)
                        val isQcow2WriteLockError = recoveryAttemptCount < 2 &&
                            elapsedMs < 10_000L &&
                            VirtualizationEngineType.isQemuBackedRuntime(engine.engineId) && (
                            fullStderrLow.contains("failed to get \"write\" lock") ||
                                fullStderrLow.contains("is another process using the image") ||
                                fullStderrLow.contains("failed to lock byte")
                            )
                        if (isQcow2WriteLockError) {
                            appendLog(
                                "SYSTEM",
                                "[STABILITY] Detected stale QCOW2 image write-lock — sweeping orphaned QEMU processes & sockets and retrying cleanly..."
                            )
                            _lastError.value = null
                            runCatching { SessionProcessWatchdog.stopDomain(SessionProcessWatchdog.EngineDomain.QEMU) }
                            runCatching { SnapQemuHardeningEngine.cleanStaleVmSockets(vmRuntimeDir) }
                            runCatching { cleanStaleSocketFiles() }
                            kotlinx.coroutines.delay(450L)
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            launchVmInternal(
                                vm = vm,
                                disableGlAndSdlFallback = disableGlAndSdlFallback,
                                bypassWarmBoot = bypassWarmBoot,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll,
                                disableAudioFallback = disableAudioFallback,
                                overrideRamLimitMb = autoClampedRamMb,
                                recoveryAttemptCount = recoveryAttemptCount + 1
                            )
                            return@launch
                        }

                        if (!VirtualizationEngineType.isQemuBackedRuntime(engine.engineId)) {
                            val isPermOrServiceError = fullStderrLow.contains("virtualizationservice") ||
                                fullStderrLow.contains("operation not permitted") ||
                                fullStderrLow.contains("permission denied") ||
                                fullStderrLow.contains("failed to spawn") ||
                                fullStderrLow.contains("os error 1") ||
                                exitCode == 1
                            val fallbackReason = if (isPermOrServiceError) {
                                "${engine.displayName} requires root/system privileges ($stderrTail)"
                            } else {
                                "${engine.displayName} exited with code $exitCode ($stderrTail)"
                            }
                            appendLog(
                                "SYSTEM",
                                "[AUTO-FALLBACK] $fallbackReason -> Automatically falling back to bundled 16 KB-aligned QEMU 11.1.4 and relaunching..."
                            )
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            launchVmInternal(
                                vm = effectiveVm.copy(engineType = VirtualizationEngineType.QEMU),
                                disableGlAndSdlFallback = disableGlAndSdlFallback,
                                bypassWarmBoot = true,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll
                            )
                            return@launch
                        }

                        val rec = VmBootWatchdog.recordSessionExit(context, effectiveVm, elapsedMs, exitCode)
                        _watchdogRecommendation.value = rec
                        if (rec.shouldOfferSafeModePrompt) {
                            appendLog("SYSTEM", "[WATCHDOG] ${rec.summaryBanner}")
                        }
                        val rawDiagnosis = QemuCrashAnalyzer.analyze(stderrBuffer.toList(), exitCode)
                        val diagnosis = if (rawDiagnosis == null &&
                            elapsedMs < VmBootWatchdog.CLEAN_BOOT_THRESHOLD_MS &&
                            QemuCommandBuilder.isLegacyXpOrPreVistaWindows(effectiveVm) &&
                            !effectiveVm.disableAcpi
                        ) {
                            QemuCrashDiagnosis(
                                category = CrashDiagnosisCategory.XP_ACPI_COMPATIBILITY,
                                summary = "Legacy Windows XP / XP x64 exited early (code=$exitCode). Try Legacy i440FX PC mode + Disable ACPI (-no-acpi) to prevent STOP: 0x000000A5.",
                                rootCauseLine = stderrTail.ifBlank { "Early exit code $exitCode" },
                                exitCode = exitCode
                            )
                        } else {
                            rawDiagnosis
                        }
                        _crashDiagnosis.value = diagnosis
                        if (diagnosis != null) {
                            appendLog("SYSTEM", "[QEMU-CRASH] ${diagnosis.category.title}: ${diagnosis.summary}")
                        }
                        val missingHint = if (preFlight.missingTermuxSharedLibs.isNotEmpty() && stderrTail.contains("library", ignoreCase = true)) {
                            " (Missing Termux libs: ${preFlight.missingTermuxSharedLibs.take(4).joinToString(", ")})"
                        } else {
                            ""
                        }
                        val signalDetailSuffix = buildString {
                            if (fatalSignalName != null) append(" [$fatalSignalName]")
                            if (fatalSignalLogcatSummary.isNotBlank()) append(" | $fatalSignalLogcatSummary")
                        }
                        _lastError.value = if (stderrTail.isNotBlank()) {
                            "[QEMU-CRASH] ${engine.engineId} exited ($exitCode)$signalDetailSuffix: $stderrTail$missingHint"
                        } else if (preFlight.missingTermuxSharedLibs.isNotEmpty()) {
                            "[QEMU-CRASH] ${engine.engineId} exited ($exitCode)$signalDetailSuffix. Missing Termux shared .so libs in nativeLibraryDir: ${preFlight.missingTermuxSharedLibs.take(5).joinToString(", ")}"
                        } else {
                            "[QEMU-CRASH] ${engine.engineId} terminated with exit code $exitCode$signalDetailSuffix (check stderr console)"
                        }
                        _processState.value = QemuProcessState.ERROR
                    } else if (exitCode == 0 && elapsedMs >= VmBootWatchdog.CLEAN_BOOT_THRESHOLD_MS) {
                        VmBootWatchdog.recordHealthyBootMilestone(context, effectiveVm, elapsedMs)
                        _watchdogRecommendation.value = null
                    }
                    cleanupAfterExit()
                }
            } catch (e: Throwable) {
                releaseOpenStorageTargets()
                val err = "[QEMU-CRASH] ProcessBuilder failed to start ${engine.engineId} (${plan.binaryPath}): ${e.javaClass.simpleName}: ${e.message}"
                appendLog("STDERR", err)
                val rec = VmBootWatchdog.recordSessionExit(context, effectiveVm, uptimeMs = 0L, exitCode = -1)
                _watchdogRecommendation.value = rec
                appendLog("SYSTEM", "[WATCHDOG] ${rec.summaryBanner}")
                appendLog("SYSTEM", "[QEMU-EXIT] ${engine.engineId} failed to launch (code -1)")
                _lastExitCode.value = -1
                _processState.value = QemuProcessState.ERROR
                _lastError.value = err
                cleanupAfterExit()
            }
        }
    }

    fun pauseActiveVmViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value ?: return
        scope.launch(Dispatchers.IO) {
            val res = qmpClient.pauseVm(sockPath)
            appendLog("QMP", res.message)
            if (res.success) {
                _processState.value = QemuProcessState.PAUSED
                QemuForegroundService.startOrUpdate(
                    context,
                    _activeVmName.value ?: "VM",
                    _activePid.value,
                    isPaused = true
                )
            }
            onResult?.invoke(res)
        }
    }

    fun resumeActiveVmViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value ?: return
        scope.launch(Dispatchers.IO) {
            val res = qmpClient.resumeVm(sockPath)
            appendLog("QMP", res.message)
            if (res.success) {
                _processState.value = QemuProcessState.RUNNING
                QemuForegroundService.startOrUpdate(
                    context,
                    _activeVmName.value ?: "VM",
                    _activePid.value,
                    isPaused = false
                )
            }
            onResult?.invoke(res)
        }
    }

    fun resetActiveVmViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value ?: return
        scope.launch(Dispatchers.IO) {
            sessionQgeDisplayClient?.notifyVmResetDrain()
            val res = qmpClient.resetVm(sockPath)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun acpiPowerdownViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value ?: return
        scope.launch(Dispatchers.IO) {
            val res = qmpClient.powerdownVm(sockPath)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun saveSnapshotViaQmp(tag: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM before running QMP savevm '$tag'")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val res = qmpClient.saveSnapshot(sockPath, tag)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    /**
     * Warm-Boot Save & Exit: freezes live RAM + CPU + disk state under `tag` via QMP `savevm`
     * and gracefully quits QEMU so next launch can resume in ~3 seconds with `-loadvm`.
     */
    fun saveWarmStateAndQuit(tag: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "QMP socket inactive — cannot save warm-boot state")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            _isShuttingDownCleanly.value = true
            hwBridgeClient.markShuttingDown()
            val saveRes = qmpClient.saveSnapshot(sockPath, tag)
            appendLog("QMP", "[WARM-BOOT] ${saveRes.message}")
            if (saveRes.success) {
                qmpClient.executeCommand(sockPath, """{"execute":"quit"}""", "Quit QEMU for Warm-Boot")
            } else {
                _isShuttingDownCleanly.value = false
                hwBridgeClient.clearShuttingDown()
            }
            onResult?.invoke(saveRes)
        }
    }

    fun loadSnapshotViaQmp(tag: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM before running QMP loadvm '$tag'")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val res = qmpClient.loadSnapshot(sockPath, tag)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun deleteSnapshotViaQmp(tag: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (!sockPath.isNullOrBlank()) {
                val res = qmpClient.deleteSnapshot(sockPath, tag)
                appendLog("QMP", res.message)
                onResult?.invoke(res)
            }
        }
    }

    fun hotSwapIsoViaQmp(newIsoUriOrPath: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "VM is not running with QMP; ISO hot-swap requires an active QEMU VM")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val resolved = safHelper.resolveForQemuProcess(newIsoUriOrPath, readOnly = true) { msg ->
                appendLog("SYSTEM", msg)
            }
            if (resolved == null) {
                val res = QmpResponse(false, "", "Unable to open ISO descriptor for $newIsoUriOrPath")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            openStorageTargets.add(resolved)
            val res = qmpClient.hotSwapCdromIso(sockPath, resolved.pathForQemu)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun ejectIsoViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "VM is not running with QMP; cannot eject CD-ROM")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val res = qmpClient.ejectCdromIso(sockPath)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun hotSwapCustomDriverIsoViaQmp(newIsoUriOrPath: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "VM is not running with QMP; cdrom1 hot-swap requires an active QEMU VM")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val resolved = safHelper.resolveForQemuProcess(newIsoUriOrPath, readOnly = true) { msg ->
                appendLog("SYSTEM", msg)
            }
            if (resolved == null) {
                val res = QmpResponse(false, "", "Unable to open custom driver ISO descriptor for $newIsoUriOrPath")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            openStorageTargets.add(resolved)
            val res = qmpClient.hotSwapSecondaryCdromIso(sockPath, resolved.pathForQemu)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun ejectCustomDriverIsoViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "VM is not running with QMP; cannot eject cdrom1")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val res = qmpClient.ejectSecondaryCdromIso(sockPath)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun captureVmScreenshotViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM before capturing a QMP screenshot")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val shotsDir = File(context.filesDir, "screenshots").apply { mkdirs() }
            val outFile = File(shotsDir, "vm_shot_${System.currentTimeMillis()}.ppm")
            val res = qmpClient.captureScreenshot(sockPath, outFile.absolutePath)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun runCustomHmpViaQmp(hmpCommand: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "VM is not running with an active QMP socket")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val res = qmpClient.runHumanMonitorCommand(sockPath, hmpCommand)
            val cleaned = res.rawJson.ifBlank { res.message }
            appendLog("QMP", "> $hmpCommand => $cleaned")
            onResult?.invoke(res)
        }
    }

    fun setBalloonMemoryViaQmp(targetMb: Int, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM with VirtIO Balloon enabled to resize RAM live")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val ceilingMb = activeLaunchedRamMb.takeIf { it > 0 }
                ?: _lastLaunchedVm.value?.ramLimitMb
                ?: targetMb
            val clampedTargetMb = QemuCommandBuilder.clampBalloonTargetMb(targetMb, ceilingMb)
            val res = qmpClient.setBalloonMemoryMb(sockPath, clampedTargetMb)
            appendLog("QMP", if (clampedTargetMb != targetMb) "${res.message} (clamped ${targetMb}MB -> ${clampedTargetMb}MB to match -m)" else res.message)
            onResult?.invoke(res)
        }
    }

    fun systemWakeupViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value ?: return
        scope.launch(Dispatchers.IO) {
            val res = qmpClient.systemWakeup(sockPath)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun sendKeyViaQmp(
        qcodes: List<String>,
        holdTimeMs: Int = 150,
        onResult: ((QmpResponse) -> Unit)? = null
    ) {
        val sockPath = _activeQmpSocketPath.value
        if (sockPath.isNullOrBlank()) {
            onResult?.invoke(QmpResponse(false, "", "QMP socket not active"))
            return
        }
        scope.launch(Dispatchers.IO) {
            val res = qmpClient.sendKeys(sockPath, qcodes, holdTimeMs)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun typeTextViaQmp(
        text: String,
        onResult: ((QmpResponse) -> Unit)? = null
    ) {
        val sockPath = _activeQmpSocketPath.value
        if (sockPath.isNullOrBlank()) {
            onResult?.invoke(QmpResponse(false, "", "QMP socket not active"))
            return
        }
        scope.launch(Dispatchers.IO) {
            val res = qmpClient.typeTextViaQmp(sockPath, text)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    /**
     * Writes raw bytes directly into QEMU `-serial stdio` (EDK2 PL011 UART ConIn), allowing
     * immediate keypress acknowledgement in UEFI/cdboot prompts even if USB HID is busy.
     */
    fun sendSerialText(text: String) {
        val avf = activeAvfSession
        if (avf != null && avf.isRunning) {
            scope.launch(Dispatchers.IO) {
                avf.sendSerialInput(text)
            }
            return
        }
        val proc = currentProcess ?: return
        scope.launch(Dispatchers.IO) {
            try {
                val out = proc.outputStream
                out.write(text.toByteArray(Charsets.US_ASCII))
                out.flush()
            } catch (_: Exception) {
            }
        }
    }

    fun refreshLiveInspectorViaQmp(onResult: ((QmpLiveInspectorSnapshot?) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                _liveInspector.value = null
                onResult?.invoke(null)
                return@launch
            }
            val snapshot = qmpClient.queryLiveInspectorSnapshot(sockPath)
            if (snapshot != null) {
                _liveInspector.value = snapshot
            }
            onResult?.invoke(snapshot)
        }
    }

    fun setGuestNicLinkViaQmp(
        up: Boolean,
        netDeviceName: String = "net0",
        onResult: ((QmpResponse) -> Unit)? = null
    ) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM before toggling NIC link")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val res = qmpClient.setLinkStatus(sockPath, netDeviceName, up)
            if (res.success) {
                _nicLinkUp.value = up
            }
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun hotPlugUsbDriveViaQmp(uriOrPath: String, onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM before hot-plugging a USB drive")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val resolved = safHelper.resolveForQemuProcess(uriOrPath, readOnly = false) { msg ->
                appendLog("SYSTEM", msg)
            }
            if (resolved == null) {
                val res = QmpResponse(false, "", "Unable to open USB drive image via SAF")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            openStorageTargets.add(resolved)
            val res = qmpClient.hotPlugUsbDrive(sockPath, resolved.pathForQemu)
            if (res.success) {
                _hotPluggedUsbId.value = "hotusb0"
            }
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun hotUnplugUsbDriveViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value ?: return
        scope.launch(Dispatchers.IO) {
            val res = qmpClient.hotUnplugUsbDrive(sockPath)
            if (res.success) {
                _hotPluggedUsbId.value = null
            }
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun injectNmiViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM before injecting NMI")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val res = qmpClient.injectNmi(sockPath)
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun dumpGuestMemoryViaQmp(onResult: ((QmpResponse) -> Unit)? = null) {
        val sockPath = _activeQmpSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (sockPath.isNullOrBlank()) {
                val res = QmpResponse(false, "", "Start a QEMU VM with vmcoreinfo before exporting crash dump")
                appendLog("QMP", res.message)
                onResult?.invoke(res)
                return@launch
            }
            val dumpsDir = File(context.filesDir, "crash_dumps").apply { mkdirs() }
            val outFile = File(dumpsDir, "vm_${_activeVmId.value ?: 0}_${System.currentTimeMillis()}.dmp")
            val res = qmpClient.dumpGuestMemory(sockPath, outFile.absolutePath, format = "win-dmp")
            appendLog("QMP", res.message)
            onResult?.invoke(res)
        }
    }

    fun pingGuestAgent(onResult: ((QemuGuestAgentClient.GuestAgentResult) -> Unit)? = null) {
        val qgaPath = _activeQgaSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (qgaPath.isNullOrBlank()) {
                val info = QemuGuestAgentClient.GuestAgentResult(
                    success = false,
                    summary = "Guest Agent socket inactive"
                )
                onResult?.invoke(info)
                return@launch
            }
            val info = QemuGuestAgentClient.pingAndQueryGuestInfo(qgaPath)
            appendLog("SYSTEM", "[QGA] ${info.summary}")
            onResult?.invoke(info)
        }
    }

    fun syncGuestAgentClock(onResult: ((QemuGuestAgentClient.GuestAgentResult) -> Unit)? = null) {
        val qgaPath = _activeQgaSocketPath.value
        scope.launch(Dispatchers.IO) {
            if (qgaPath.isNullOrBlank()) {
                onResult?.invoke(
                    QemuGuestAgentClient.GuestAgentResult(
                        success = false,
                        summary = "Guest Agent socket inactive"
                    )
                )
                return@launch
            }
            val res = QemuGuestAgentClient.syncGuestTime(qgaPath)
            appendLog("SYSTEM", "[QGA] ${res.summary}")
            onResult?.invoke(res)
        }
    }

    fun markBootReadyIfPending() {
        val start = processLaunchedAtMs
        if (start > 0L && _bootElapsedMs.value == null) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(100L)
            _bootElapsedMs.value = elapsed
            appendLog("SYSTEM", "[BENCH] Guest desktop booted in ${String.format(Locale.US, "%.2f", elapsed / 1000.0)}s")
        }
    }

    fun onAppBackgroundStateChanged(isBackground: Boolean, vm: VirtualMachineEntity?) {
        backgroundBalloonJob?.cancel()
        backgroundBalloonJob = null
        if (!isBackground) {
            val sessionQge = sessionQgeDisplayClient
            if (_liveDisplayPathMode.value != LiveDisplayPathMode.VNC_FALLBACK &&
                sessionQge != null &&
                sessionQge.isConnected
            ) {
                if (_activeQgeDisplayClient.value == null) {
                    _activeQgeDisplayClient.value = sessionQge
                }
                sessionQge.logPostResumeSummary("post_foreground_resume")
            }
        }
        val targetVm = vm ?: _lastLaunchedVm.value ?: return
        if (!targetVm.virtioBalloonEnabled || _processState.value != QemuProcessState.RUNNING) return
        val sockPath = _activeQmpSocketPath.value ?: return
        if (isBackground) {
            backgroundBalloonJob = scope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(BACKGROUND_BALLOON_DEBOUNCE_MS)
                if (_processState.value != QemuProcessState.RUNNING) return@launch
                val ceilingMb = activeLaunchedRamMb.takeIf { it > 0 } ?: targetVm.ramLimitMb
                val headroom = SnapResourceFocusEngine.readHostMemoryHeadroom()
                val qgeAhbActive = _activeQgeDisplayClient.value?.let {
                    it.isConnected && it.state.value.isZeroCopyAhb
                } == true
                val decision = evaluateBackgroundBalloonShrink(
                    isBackground = true,
                    ceilingMb = ceilingMb,
                    memAvailableMb = headroom.memAvailableMb,
                    memTotalMb = headroom.memTotalMb,
                    qgeAhbActive = qgeAhbActive
                )
                if (!decision.shouldApply) {
                    appendLog(
                        "QMP",
                        "[BALLOON] App backgrounded skipped (cap=${ceilingMb}MB memAvail=${headroom.memAvailableMb}MB memTotal=${headroom.memTotalMb}MB pressure=${decision.pressure} ahb=$qgeAhbActive reason=${decision.reason})"
                    )
                    return@launch
                }
                val res = qmpClient.setBalloonMemoryMb(sockPath, decision.targetMb)
                if (res.success) {
                    backgroundBalloonApplied = true
                }
                appendLog(
                    "QMP",
                    "[BALLOON] App backgrounded applied target=${decision.targetMb}MB (cap=${ceilingMb}MB memAvail=${headroom.memAvailableMb}MB memTotal=${headroom.memTotalMb}MB pressure=${decision.pressure} ahb=$qgeAhbActive reason=${decision.reason}) -> ${res.message}"
                )
            }
        } else {
            if (!backgroundBalloonApplied) {
                return
            }
            backgroundBalloonApplied = false
            scope.launch(Dispatchers.IO) {
                val ceilingMb = activeLaunchedRamMb.takeIf { it > 0 } ?: targetVm.ramLimitMb
                val headroom = SnapResourceFocusEngine.readHostMemoryHeadroom()
                val targetMb = QemuCommandBuilder.clampBalloonTargetMb(ceilingMb, ceilingMb)
                val res = qmpClient.setBalloonMemoryMb(sockPath, targetMb)
                appendLog(
                    "QMP",
                    "[BALLOON] App foregrounded restore target=${targetMb}MB (cap=${ceilingMb}MB memAvail=${headroom.memAvailableMb}MB memTotal=${headroom.memTotalMb}MB) -> ${res.message}"
                )
            }
        }
    }

    fun toggleLanRemoteStream(enable: Boolean, vm: VirtualMachineEntity) {
        if (!enable) {
            _lanStreamState.value = LanRemoteSessionState(enabled = false)
            appendLog("SYSTEM", "[LAN-QR] Disabled LAN remote stream")
            return
        }
        val session = LanRemoteServerAndQr.buildSession(
            context = context,
            port = vm.displayPort,
            enabled = true
        )
        _lanStreamState.value = session
        appendLog("SYSTEM", "[LAN-QR] Streaming to ${session.hostIp}:${session.port} (OTP=${session.oneTimePassword}) — relaunching VNC listener")
        launchVm(vm = vm, bypassWarmBoot = false, sandboxSnapshotMode = _isSandboxSession.value, lanVncBindAll = true)
    }

    fun toggleWebcamBridge(
        enable: Boolean,
        lifecycleOwner: androidx.lifecycle.LifecycleOwner? = null,
        useFrontCamera: Boolean = webcamBridge.state.value.useFrontCamera,
        onResult: ((String) -> Unit)? = null
    ) {
        if (!enable) {
            webcamBridge.stop()
            appendLog("SYSTEM", "[WEBCAM] Phone camera bridge stopped")
            onResult?.invoke("Webcam bridge stopped")
            return
        }
        val url = webcamBridge.start(lifecycleOwner = lifecycleOwner, useFrontCamera = useFrontCamera, port = 8095)
        if (url != null) {
            appendLog("SYSTEM", "[WEBCAM] Serving MJPEG webcam inside guest at $url")
            onResult?.invoke("Webcam live at $url")
        } else {
            val err = webcamBridge.state.value.error ?: "Failed to start webcam bridge"
            appendLog("STDERR", "[WEBCAM] $err")
            onResult?.invoke(err)
        }
    }

    fun switchWebcamCamera(lifecycleOwner: androidx.lifecycle.LifecycleOwner) {
        webcamBridge.switchCamera(lifecycleOwner)
    }

    fun dismissCrashDiagnosis() {
        _crashDiagnosis.value = null
    }

    fun isWithinEarlyBootWindow(windowMs: Long = 35_000L): Boolean {
        val launched = processLaunchedAtMs
        return launched > 0L && (System.currentTimeMillis() - launched) <= windowMs
    }

    fun toggleAudioMute(): Boolean {
        val muted = audioBridge.toggleMute()
        appendLog("SYSTEM", if (muted) "[AUDIO] Guest audio output muted" else "[AUDIO] Guest audio output unmuted (44.1kHz Stereo)")
        return muted
    }

    fun setAudioMuted(muted: Boolean) {
        val changed = audioBridge.isMuted.value != muted
        audioBridge.setMuted(muted)
        if (changed && _processState.value != QemuProcessState.STOPPED) {
            appendLog("SYSTEM", if (muted) "[AUDIO] Guest audio output muted" else "[AUDIO] Guest audio output unmuted (44.1kHz Stereo)")
        }
    }

    fun setAudioVolume(volume: Float) {
        audioBridge.setVolume(volume)
    }

    fun setAudioLatencyMode(mode: AudioLatencyMode) {
        audioBridge.setLatencyMode(mode)
        appendLog("SYSTEM", "[AUDIO] Latency buffer switched to ${mode.label}")
    }

    fun setPttMicActive(active: Boolean) {
        audioBridge.setPttMicActive(active)
        appendLog("SYSTEM", if (active) "[AUDIO] Push-to-Talk microphone active" else "[AUDIO] Push-to-Talk microphone released")
    }

    private val thermalSchedulingLock = Any()
    private var thermalSchedulingJob: Job? = null
    @Volatile
    private var lastThermalThrottleAppliedMs: Long = 0L
    private val loggedThermalDiagForPid = java.util.concurrent.atomic.AtomicInteger(-1)

    /**
     * Dynamically dials down live QEMU worker thread priority and migrates threads onto Little/Efficiency cores
     * during automated thermal throttling, or restores Prime/Big-core affinity once the device cools down.
     * Transitions are serialized so overlapping coroutines cannot race on thread priority or `taskset`,
     * and audio/HDA/AAudio threads stay strictly exempt on both throttle and restore.
     */
    fun applyThermalScheduling(
        throttled: Boolean,
        pinBigCoresOnRestore: Boolean,
        triggerDetail: String = ""
    ) {
        val pid = _activePid.value ?: return
        if (currentProcess == null) return
        val detailSuffix = triggerDetail.trim().takeIf { it.isNotEmpty() }?.let { " [$it]" }.orEmpty()
        synchronized(thermalSchedulingLock) {
            val previousJob = thermalSchedulingJob
            thermalSchedulingJob = scope.launch(Dispatchers.IO) {
                previousJob?.cancelAndJoin()
                if (_activePid.value != pid || currentProcess == null) return@launch
                if (throttled) {
                    lastThermalThrottleAppliedMs = System.currentTimeMillis()
                    val prioResult = setProcessThreadsPriority(pid, 4, protectAudioThreads = true)
                    val (effCores, effMask) = ProcTelemetryReader.readEfficiencyCpuMask()
                    val pinnedEff = pinProcessTreeToMask(pid, effMask, skipAudioThreads = true)
                    appendLog(
                        "THERMAL",
                        "Auto-Throttle: lowered priority on ${prioResult.updatedCount} QEMU threads (PID $pid, protectedAudio=${prioResult.protectedAudioCount})" +
                            (if (pinnedEff) " & moved workers to efficiency cores $effCores ($effMask)" else "") +
                            detailSuffix
                    )
                    maybeEmitThermalAudioDiag(pid, prioResult.protectedAudioCount)
                } else {
                    val sinceThrottleMs = System.currentTimeMillis() - lastThermalThrottleAppliedMs
                    if (lastThermalThrottleAppliedMs > 0L && sinceThrottleMs < ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS) {
                        appendLog(
                            "THERMAL",
                            "Thermal Restore deferred (cooldown ${sinceThrottleMs / 1000}s < ${ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS / 1000}s)$detailSuffix"
                        )
                        return@launch
                    }
                    val prioResult = setProcessThreadsPriority(pid, QEMU_WORKER_TARGET_NICE, protectAudioThreads = true)
                    if (pinBigCoresOnRestore) {
                        val (fastCores, fastMask) = ProcTelemetryReader.readPerformanceCpuMask()
                        pinProcessTreeToMask(pid, fastMask, skipAudioThreads = true)
                        appendLog(
                            "THERMAL",
                            "Thermal Cooled: restored ${prioResult.updatedCount} threads (protectedAudio=${prioResult.protectedAudioCount}) & Big-Core affinity $fastCores ($fastMask)$detailSuffix"
                        )
                    } else {
                        val allCores = Runtime.getRuntime().availableProcessors().coerceIn(1, 32)
                        val allMask = "0x${((1L shl allCores) - 1L).toString(16)}"
                        pinProcessTreeToMask(pid, allMask, skipAudioThreads = true)
                        appendLog(
                            "THERMAL",
                            "Thermal Cooled: restored normal scheduler priority on ${prioResult.updatedCount} threads (protectedAudio=${prioResult.protectedAudioCount})$detailSuffix"
                        )
                    }
                    maybeEmitThermalAudioDiag(pid, prioResult.protectedAudioCount)
                }
            }
        }
    }

    private fun maybeEmitThermalAudioDiag(pid: Int, protectedAudioCount: Int) {
        if (protectedAudioCount > 0) return
        val prev = loggedThermalDiagForPid.get()
        if (prev == pid) return
        val taskDir = File("/proc/$pid/task")
        val diagLine = buildUnmatchedAudioThreadDiag(taskDir, pid, maxNames = THERMAL_DIAG_MAX_NAMES) ?: return
        if (loggedThermalDiagForPid.compareAndSet(prev, pid)) {
            appendLog("THERMAL", diagLine)
        }
    }

    private fun startVirgl3dSidecar(nativeLibraryDir: String, vmId: Int, launchEnv: MutableMap<String, String>) {
        stopVirgl3dSidecar()
        if (!SnapVirgl3dSidecar.isBundled(nativeLibraryDir)) return
        val tag = "qemu_vm_$vmId"
        val virglDir = File(context.filesDir, "virgl").apply { mkdirs() }
        val sockFile = File(virglDir, "virgl_vm_$vmId.sock")
        activeVirglTag = tag
        activeVirglSocketFile = sockFile
        val started = SnapVirgl3dSidecar.start(
            tag = tag,
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            socketFile = sockFile,
            scope = scope,
            filesDir = context.filesDir,
            onLog = { msg ->
                val isErr = msg.contains("fail", ignoreCase = true) ||
                    msg.contains("error", ignoreCase = true) ||
                    msg.contains("unable", ignoreCase = true)
                appendLog(if (isErr) "EGL_ERR" else "VIRGL", msg)
            }
        )
        if (started && SnapVirgl3dSidecar.isRunning(tag) && sockFile.exists()) {
            launchEnv["VTEST_SOCKET_NAME"] = sockFile.absolutePath
            launchEnv["VIRGL_SOCKET_PATH"] = sockFile.absolutePath
            appendLog(
                "VIRGL",
                "VirGL 3D render sidecar READY (${SnapVirgl3dSidecar.activeMode(tag)}) on ${sockFile.name}"
            )
        } else {
            stopVirgl3dSidecar()
            appendLog("EGL_ERR", "[virgl-server] VirGL 3D sidecar failed to initialize across ANGLE/EGL modes — continuing without host VirGL")
        }
    }

    private fun stopVirgl3dSidecar() {
        activeVirglTag?.let { tag ->
            runCatching { SnapVirgl3dSidecar.stop(tag) }
        }
        activeVirglSocketFile?.let { sock ->
            runCatching { if (sock.exists()) sock.delete() }
        }
        activeVirglTag = null
        activeVirglSocketFile = null
    }

    fun stopActiveVm(force: Boolean = false, onProgress: ((String) -> Unit)? = null) {
        userRequestedStop = true
        hwBridgeClient.markShuttingDown()
        _lastError.value = null
        scope.launch(Dispatchers.IO) {
            val avf = activeAvfSession
            if (avf != null) {
                appendLog("SYSTEM", "Stopping ${avf.engineId} (${avf.mode})...")
                runCatching { avf.stop() }
                activeAvfSession = null
                cleanupAfterExit()
                onProgress?.invoke("Stopped AVF virtual machine")
                return@launch
            }
            val proc = currentProcess
            if (proc == null) {
                cleanupAfterExit()
                onProgress?.invoke("Virtual machine is stopped")
                return@launch
            }
            val sockPath = _activeQmpSocketPath.value
            val isAlreadyShuttingDown = _isShuttingDownCleanly.value

            if (force || isAlreadyShuttingDown || sockPath.isNullOrBlank()) {
                if (SnapDisplayPortPool.activeSessions.value.none { it.engine != SnapDisplayPortPool.EngineKind.QEMU }) {
                    runCatching { com.ruralerides.snapvm.service.SnapVmSessionService.stop(context) }
                }
                if (!sockPath.isNullOrBlank() && currentProcess != null) {
                    attemptGracefulQmpQuitSuspend(sockPath, currentProcess, "Clean QEMU quit before force stop")
                }
                forceKillProcessInternal()
                _lastError.value = null
                _processState.value = QemuProcessState.STOPPED
                onProgress?.invoke("Stopped virtual machine cleanly")
            } else {
                // First tap: send {"execute":"system_powerdown"} and wait up to 45s for Windows TCG ACPI flush
                _isShuttingDownCleanly.value = true
                val cleanMsg = "Shutting down cleanly..."
                appendLog("SYSTEM", cleanMsg)
                onProgress?.invoke(cleanMsg)

                try {
                    val qmpRes = qmpClient.powerdownVm(sockPath)
                    appendLog("QMP", qmpRes.message)
                } catch (e: Exception) {
                    appendLog("QMP", "ACPI shutdown trigger error: ${e.message}")
                }

                shutdownTimeoutJob?.cancel()
                shutdownTimeoutJob = scope.launch(Dispatchers.IO) {
                    var elapsed = 0
                    while (elapsed < CLEAN_SHUTDOWN_ACPI_TIMEOUT_SEC && currentProcess?.isAlive == true && _isShuttingDownCleanly.value) {
                        kotlinx.coroutines.delay(1000L)
                        elapsed++
                    }
                    val stillRunning = currentProcess
                    if (stillRunning != null && stillRunning.isAlive && _isShuttingDownCleanly.value) {
                        appendLog(
                            "SYSTEM",
                            "ACPI shutdown timed out after ${CLEAN_SHUTDOWN_ACPI_TIMEOUT_SEC}s — flushing QCOW2 via QMP quit before force kill..."
                        )
                        val exitedCleanly = attemptGracefulQmpQuitSuspend(
                            sockPath = sockPath,
                            proc = stillRunning,
                            reason = "Timeout QCOW2 flush quit"
                        )
                        if (!exitedCleanly && stillRunning.isAlive) {
                            appendLog("SYSTEM", "QMP quit timed out — force killing QEMU process...")
                            try {
                                stillRunning.destroyForcibly()
                            } catch (_: Exception) {
                            }
                        }
                        cleanupAfterExit()
                    }
                    _isShuttingDownCleanly.value = false
                }
            }
        }
    }

    fun clearLogs() {
        synchronized(logLock) {
            consoleLogRing.clear()
            milestoneRing.clear()
            _consoleLogs.value = emptyList()
            _startupMilestones.value = emptyList()
        }
        _serialConsoleText.value = ""
        logPreFlightSummary(_preFlightStatus.value)
    }

    fun buildExportableCrashReport(): String {
        val pre = _preFlightStatus.value
        val sb = StringBuilder()
        sb.appendLine("=== SnapVM Studio Multi-Engine Diagnostic & Crash Report ===")
        sb.appendLine("Timestamp: ${Date()}")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABIs: ${Build.SUPPORTED_ABIS?.joinToString(", ")}")
        sb.appendLine("nativeLibraryDir: ${pre.nativeLibraryDir}")
        sb.appendLine("LD_LIBRARY_PATH: ${pre.nativeLibraryDir}")
        sb.appendLine("TMPDIR: ${context.cacheDir.absolutePath}")
        sb.appendLine("HOME: ${context.filesDir.absolutePath}")
        sb.appendLine("/dev/kvm accessible: ${pre.kvmAccessible}")
        sb.appendLine("AVF / crosvm status: ${pre.avfStatusSummary}")
        sb.appendLine("Installed .so files (${pre.installedNativeSoFiles.size}): ${pre.installedNativeSoFiles.joinToString(", ")}")
        sb.appendLine("Missing Termux .so libs (${pre.missingTermuxSharedLibs.size}): ${pre.missingTermuxSharedLibs.joinToString(", ")}")
        sb.appendLine("Active Engine: ${_activeEngineId.value} | State: ${_processState.value} (PID: ${_activePid.value ?: "none"})")
        if (initialAttemptCommandLine.isNotBlank() && initialAttemptCommandLine != _activeCommandLine.value) {
            val initCode = initialAttemptExitCode
            val initSig = initCode?.let { signalNameForExitCode(it) }
            val initExitDesc = if (initCode != null) {
                "$initCode" + (if (initSig != null) " ($initSig)" else "")
            } else {
                "none"
            }
            sb.appendLine("Initial Attempt #1 Command Line (Pre-Fallback): $initialAttemptCommandLine")
            sb.appendLine("Initial Attempt #1 Exit Code: $initExitDesc")
            if (!initialAttemptCrashSignalLine.isNullOrBlank()) {
                sb.appendLine("Initial Attempt #1 Crash Signal: $initialAttemptCrashSignalLine")
            }
        } else if (initialAttemptExitCode != null) {
            val initCode = initialAttemptExitCode!!
            val initSig = signalNameForExitCode(initCode)
            sb.appendLine("Initial Attempt #1 Exit Code: $initCode" + (if (initSig != null) " ($initSig)" else ""))
            if (!initialAttemptCrashSignalLine.isNullOrBlank()) {
                sb.appendLine("Initial Attempt #1 Crash Signal: $initialAttemptCrashSignalLine")
            }
        }
        sb.appendLine("Active Command Line: ${_activeCommandLine.value}")
        sb.appendLine("Last Error: ${_lastError.value ?: "none"}")
        sb.appendLine("--- Console Output (stdout / stderr / QMP) ---")
        for (line in _consoleLogs.value) {
            sb.appendLine("[${line.timestamp}] [${line.stream}] ${line.text}")
        }
        return sb.toString()
    }

    private suspend fun startNativeUsbRedirBridgeForSpec(
        spec: AttachedUsbRedirDevice,
        waitForSocketMs: Long
    ): Result<String> {
        val deadline = System.currentTimeMillis() + waitForSocketMs.coerceAtLeast(250L)
        val sockFile = File(spec.socketPath)
        while (!sockFile.exists() && System.currentTimeMillis() < deadline) {
            delay(50L)
        }
        val (conn, fd) = usbOtgManager.openDeviceFd(spec.deviceId)
        if (conn == null || fd < 0) {
            val msg = "Could not open USB OTG FD for ${spec.displayLabel} (permission missing or disconnected)"
            appendLog("STDERR", "[USBREDIR] $msg")
            return Result.failure(IllegalStateException(msg))
        }
        stopAndCloseUsbRedirSession(spec.deviceId, unplugQmp = false)
        val startResult = SnapUsbRedirNativeBridge.startBridge(
            socketPath = spec.socketPath,
            androidUsbFd = fd,
            label = spec.displayLabel
        )
        return startResult.fold(
            onSuccess = { handle ->
                activeUsbRedirSessions[spec.deviceId] = ActiveUsbRedirSession(
                    deviceId = spec.deviceId,
                    vidPidHex = spec.vidPidHex,
                    displayLabel = spec.displayLabel,
                    socketPath = spec.socketPath,
                    connection = conn,
                    nativeHandle = handle
                )
                refreshAttachedUsbDeviceIds()
                val msg = "Attached ${spec.displayLabel} -> usb-redir (${sockFile.name}, fd=$fd)"
                appendLog("SYSTEM", "[USBREDIR] $msg")
                Result.success(msg)
            },
            onFailure = { err ->
                runCatching { conn.close() }
                val msg = "USB OTG bridge failed for ${spec.displayLabel}: ${err.message}"
                appendLog("STDERR", "[USBREDIR] $msg")
                Result.failure(IllegalStateException(msg, err))
            }
        )
    }

    private fun refreshAttachedUsbDeviceIds() {
        _attachedUsbDeviceIds.value = (pendingUsbRedirDevices.keys + activeUsbRedirSessions.keys).toSet()
    }

    private fun stopAndCloseUsbRedirSession(deviceId: Int, unplugQmp: Boolean) {
        val session = activeUsbRedirSessions.remove(deviceId)
        if (session != null) {
            runCatching { SnapUsbRedirNativeBridge.stopBridge(session.nativeHandle) }
            runCatching { session.connection.close() }
            runCatching { File(session.socketPath).delete() }
            appendLog("SYSTEM", "[USBREDIR] Stopped USB OTG bridge & closed FD for ${session.displayLabel}")
        }
        if (unplugQmp) {
            val qmpPath = _activeQmpSocketPath.value
            if (!qmpPath.isNullOrBlank() && _processState.value == QemuProcessState.RUNNING) {
                scope.launch(Dispatchers.IO) {
                    val res = qmpClient.hotUnplugUsbRedir(qmpPath, deviceId)
                    appendLog("QMP", "[USBREDIR] Unplug id=$deviceId: ${res.message}")
                }
            }
        }
        refreshAttachedUsbDeviceIds()
    }

    private fun stopAllUsbRedirSessions() {
        val ids = activeUsbRedirSessions.keys.toList()
        ids.forEach { devId ->
            stopAndCloseUsbRedirSession(devId, unplugQmp = false)
        }
        refreshAttachedUsbDeviceIds()
    }

    suspend fun attachUsbOtgDevice(dev: UsbOtgDeviceInfo): Result<String> = withContext(Dispatchers.IO) {
        if (!dev.hasPermission) {
            return@withContext Result.failure(
                IllegalStateException("Grant Android USB permission for ${dev.displayLabel} first.")
            )
        }
        pendingUsbRedirDevices[dev.deviceId] = dev
        refreshAttachedUsbDeviceIds()
        val runningVmId = _activeVmId.value
        val qmpPath = _activeQmpSocketPath.value
        if (_processState.value == QemuProcessState.RUNNING && runningVmId != null && !qmpPath.isNullOrBlank()) {
            val vmRuntimeDir = File(context.cacheDir, "vm_runtime").apply { mkdirs() }
            val spec = buildAttachedUsbRedirSpecsForVm(runningVmId, vmRuntimeDir, listOf(dev)).first()
            runCatching { File(spec.socketPath).delete() }
            val busName = resolveQmpUsbBusName(_activeUsbController.value)
            val qmpRes = qmpClient.hotPlugUsbRedir(
                socketPath = qmpPath,
                deviceId = dev.deviceId,
                usbRedirSocketPath = spec.socketPath,
                usbBusName = busName
            )
            if (!qmpRes.success) {
                pendingUsbRedirDevices.remove(dev.deviceId)
                refreshAttachedUsbDeviceIds()
                val err = "QEMU usb-redir hot-attach failed: ${qmpRes.message}"
                appendLog("STDERR", "[USBREDIR] $err")
                return@withContext Result.failure(IllegalStateException(err))
            }
            val bridgeRes = startNativeUsbRedirBridgeForSpec(spec, waitForSocketMs = 1_500L)
            if (bridgeRes.isFailure) {
                pendingUsbRedirDevices.remove(dev.deviceId)
                qmpClient.hotUnplugUsbRedir(qmpPath, dev.deviceId)
                runCatching { File(spec.socketPath).delete() }
                refreshAttachedUsbDeviceIds()
            }
            return@withContext bridgeRes
        }
        val stagedMsg = "Staged ${dev.displayLabel} for next VM launch (usb-redir)"
        appendLog("SYSTEM", "[USBREDIR] $stagedMsg")
        Result.success(stagedMsg)
    }

    fun detachUsbOtgDevice(deviceId: Int): Result<String> {
        val removed = pendingUsbRedirDevices.remove(deviceId)
        val hadActive = activeUsbRedirSessions.containsKey(deviceId)
        stopAndCloseUsbRedirSession(deviceId, unplugQmp = true)
        val label = removed?.displayLabel ?: "USB #$deviceId"
        val msg = if (hadActive || removed != null) "Detached $label" else "$label was not attached"
        appendLog("SYSTEM", "[USBREDIR] $msg")
        return Result.success(msg)
    }

    private fun cleanupAfterExit(preserveActiveStateForRecovery: Boolean = false) {
        shutdownTimeoutJob?.cancel()
        shutdownTimeoutJob = null
        watchdogMilestoneJob?.cancel()
        watchdogMilestoneJob = null
        backgroundBalloonJob?.cancel()
        backgroundBalloonJob = null
        backgroundBalloonApplied = false
        _isShuttingDownCleanly.value = false
        releaseCpuWakeLock()
        scope.launch(Dispatchers.IO) {
            SnapVmAdbBridge.restorePerformanceModeAfterVmExit(context)
        }
        hostDnsSync.stopLiveMonitoring()
        batteryBridge.stopMonitoring()
        gamepadXInputBridge.setOnStatePacketListener(null)
        gamepadXInputBridge.detachInputManager()
        hwBridgeClient.markShuttingDown()
        hwBridgeClient.stop()
        stopAllUsbRedirSessions()
        webcamBridge.stop()
        audioBridge.stopStreaming()
        adBlockDnsServer.stop()
        stopVirgl3dSidecar()
        _activeH264DisplayBridge.value?.let { bridge ->
            _activeH264DisplayBridge.value = null
            runCatching { bridge.stop() }
        }
        _activeQgeDisplayClient.value = null
        sessionWantsSnapQge = false
        sessionQgeDisplayClient?.let { qge ->
            sessionQgeDisplayClient = null
            runCatching { qge.stop() }
        }
        activeAvfSession?.let { session ->
            activeAvfSession = null
            runCatching { session.stop() }
        }
        currentProcess = null
        _activePid.value = null
        val qmpToDelete = _activeQmpSocketPath.value
        _activeQmpSocketPath.value = null
        _activeQgaSocketPath.value = null
        val vncToDelete = _activeVncSocketPath.value
        _activeVncSocketPath.value = null
        val exitedVmId = _activeVmId.value
        if (!preserveActiveStateForRecovery) {
            _activeVmId.value = null
            _activeVmName.value = null
            exitedVmId?.let { SnapDisplayPortPool.releaseQemuVncPort(it.toString()) }
            if (SnapDisplayPortPool.activeSessions.value.isEmpty() && !WineAudioBridgeServer.isRunning()) {
                runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.stop() }
            }
        }
        _lanStreamState.value = LanRemoteSessionState(enabled = false)
        _hotPluggedUsbId.value = null
        _activeRdpHostPort.value = null
        stopTcpVncBridge()
        _activeAccelStatus.value = ""
        activeLaunchedRamMb = 0
        _isSandboxSession.value = false
        _liveInspector.value = null
        if (preserveActiveStateForRecovery) {
            _processState.value = QemuProcessState.STARTING
        } else if (_processState.value != QemuProcessState.ERROR) {
            _processState.value = QemuProcessState.STOPPED
        }
        scope.launch(Dispatchers.IO) {
            qmpToDelete?.let { path -> runCatching { File(path).delete() } }
            vncToDelete?.let { path -> runCatching { File(path).delete() } }
            if (!preserveActiveStateForRecovery && exitedVmId != null) {
                val vmRuntimeDir = File(context.cacheDir, "vm_runtime")
                cleanupVmRuntimeArtifactsOnExit(vmRuntimeDir, exitedVmId)
                QemuVmBundleManager.cleanBundleRuntimeSockets(context.filesDir, exitedVmId)
            }
        }
        SnapResourceFocusEngine.registerQmpBalloonReclaimCallback(null)
        SnapResourceFocusEngine.registerQemuPauseResumeCallbacks(null, null)
        releaseOpenStorageTargets()
        if (SnapDisplayPortPool.activeSessions.value.none { it.engine == SnapDisplayPortPool.EngineKind.QEMU }) {
            QemuForegroundService.stopService(context)
        }
    }

    /**
     * Commits a VM's CoW sandbox overlay (`vms/vm_<id>/disks/sandbox_overlay.qcow2`) permanently
     * back into its base disk image via `libqemu-img.so commit` and deletes the overlay on success.
     */
    fun commitSandboxOverlay(vm: VirtualMachineEntity): Pair<Boolean, String> {
        if (_activeVmId.value == vm.id && _processState.value == QemuProcessState.RUNNING) {
            return false to "Stop '${vm.name}' before committing its CoW sandbox overlay."
        }
        val overlay = QemuVmBundleManager.sandboxOverlayFile(context.filesDir, vm.id)
        if (!overlay.isFile || overlay.length() == 0L) {
            return false to "No active CoW sandbox overlay found for '${vm.name}'."
        }
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val qemuImgBin = File(nativeDir, "libqemu-img.so")
        if (!qemuImgBin.isFile) {
            return false to "libqemu-img.so not bundled in nativeLibraryDir."
        }
        if (!qemuImgBin.canExecute()) runCatching { qemuImgBin.setExecutable(true) }
        val args = QemuVmBundleManager.buildCommitCowOverlayArgs(qemuImgBin.absolutePath, overlay.absolutePath)
        return try {
            val pb = ProcessBuilder(args).redirectErrorStream(true)
            pb.environment()["LD_LIBRARY_PATH"] = nativeDir
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            val finished = proc.waitFor(120L, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) proc.destroyForcibly()
            val exit = if (finished) proc.exitValue() else -1
            if (exit == 0) {
                QemuVmBundleManager.discardSandboxOverlay(context.filesDir, vm.id)
                appendLog("SYSTEM", "[COW-SANDBOX] Committed overlay into base disk for '${vm.name}' (${out.ifBlank { "OK" }})")
                true to "Committed CoW sandbox changes into base disk for '${vm.name}'."
            } else {
                false to "qemu-img commit failed (exit=$exit): ${out.take(180)}"
            }
        } catch (e: Exception) {
            false to "Commit failed: ${e.message}"
        }
    }

    /**
     * Discards a VM's CoW sandbox overlay cleanly without modifying the base disk.
     */
    fun discardSandboxOverlay(vm: VirtualMachineEntity): Pair<Boolean, String> {
        if (_activeVmId.value == vm.id && _processState.value == QemuProcessState.RUNNING) {
            return false to "Stop '${vm.name}' before discarding its CoW sandbox overlay."
        }
        val deleted = QemuVmBundleManager.discardSandboxOverlay(context.filesDir, vm.id)
        return if (deleted) {
            appendLog("SYSTEM", "[COW-SANDBOX] Discarded overlay for '${vm.name}' — base disk untouched.")
            true to "Discarded CoW sandbox overlay for '${vm.name}' (base disk untouched)."
        } else {
            false to "Failed to delete CoW sandbox overlay for '${vm.name}'."
        }
    }

    private fun cleanupStaleRuntimeTempFiles(vmRuntimeDir: File, activeVmId: Int) {
        if (!vmRuntimeDir.exists() || !vmRuntimeDir.isDirectory) return
        val now = System.currentTimeMillis()
        vmRuntimeDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val lower = file.name.lowercase()
            val isStaleTmpOrPart = lower.endsWith(".tmp") || lower.endsWith(".part")
            val isSameVmWav = lower == "vm_${activeVmId}_live.wav"
            val isAncientOrphanSocket = lower.endsWith(".sock") &&
                !lower.contains("_${activeVmId}.") &&
                (now - file.lastModified() > 12L * 3600_000L)
            if (isStaleTmpOrPart || isSameVmWav || isAncientOrphanSocket) {
                runCatching { file.delete() }
            }
        }
    }

    private fun cleanupVmRuntimeArtifactsOnExit(vmRuntimeDir: File, exitedVmId: Int) {
        if (!vmRuntimeDir.exists() || !vmRuntimeDir.isDirectory) return
        val prefixes = listOf(
            "vm_${exitedVmId}_live.wav",
            "qmp_vm_${exitedVmId}.sock",
            "qga_vm_${exitedVmId}.sock",
            "hwbridge_vm_${exitedVmId}.sock",
            "vnc_vm_${exitedVmId}.sock",
            SnapRealFirmwareEngine.SESSION_SPLASH_FILE_NAME
        )
        vmRuntimeDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            if (name in prefixes || name.endsWith(".tmp") || name.endsWith(".part")) {
                runCatching { file.delete() }
            }
        }
    }

    private fun extractLiveRdpHostPort(args: List<String>): Int? {
        val regex = Regex("""hostfwd=tcp:[^:]*:(\d+)-:3389""")
        for (arg in args) {
            val match = regex.find(arg)
            if (match != null) {
                return match.groupValues[1].toIntOrNull()
            }
        }
        return null
    }

    /**
     * When QEMU binds `-vnc unix:<path>` (Zero-Copy AF_UNIX VNC), external Android VNC viewers
     * (RealVNC, bVNC, AVNC) cannot access SnapVM's private app socket due to SELinux.
     * This starts a lightweight loopback TCP (`127.0.0.1:<tcpPort>`) <-> AF_UNIX relay on demand.
     */
    fun ensureTcpVncBridge(tcpPort: Int): Boolean {
        val unixPath = _activeVncSocketPath.value
        if (unixPath.isNullOrBlank()) return false
        if (vncTcpBridgeServer != null && vncTcpBridgeServer?.isClosed == false && vncTcpBridgePort == tcpPort) {
            return true
        }
        stopTcpVncBridge()
        return try {
            val server = java.net.ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress("127.0.0.1", tcpPort))
            }
            vncTcpBridgeServer = server
            vncTcpBridgePort = tcpPort
            vncTcpBridgeJob = scope.launch(Dispatchers.IO) {
                appendLog("SYSTEM", "[VNC-BRIDGE] Loopback TCP 127.0.0.1:$tcpPort <-> AF_UNIX $unixPath ready for external VNC viewers.")
                while (!server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    vncTcpBridgeClients.add(client)
                    launch(Dispatchers.IO) {
                        val localSock = android.net.LocalSocket(android.net.LocalSocket.SOCKET_STREAM)
                        try {
                            client.tcpNoDelay = true
                            localSock.connect(
                                android.net.LocalSocketAddress(
                                    unixPath,
                                    android.net.LocalSocketAddress.Namespace.FILESYSTEM
                                )
                            )
                            val c2u = launch(Dispatchers.IO) {
                                runCatching { client.getInputStream().copyTo(localSock.outputStream) }
                                runCatching { localSock.shutdownOutput() }
                            }
                            val u2c = launch(Dispatchers.IO) {
                                runCatching { localSock.inputStream.copyTo(client.getOutputStream()) }
                                runCatching { client.shutdownOutput() }
                            }
                            c2u.join()
                            u2c.join()
                        } catch (_: Exception) {
                        } finally {
                            vncTcpBridgeClients.remove(client)
                            runCatching { localSock.close() }
                            runCatching { client.close() }
                        }
                    }
                }
            }
            true
        } catch (e: Exception) {
            appendLog("STDERR", "[VNC-BRIDGE] Could not bind 127.0.0.1:$tcpPort: ${e.message}")
            false
        }
    }

    fun stopTcpVncBridge() {
        runCatching { vncTcpBridgeServer?.close() }
        vncTcpBridgeServer = null
        vncTcpBridgePort = -1
        vncTcpBridgeClients.forEach { s -> runCatching { s.close() } }
        vncTcpBridgeClients.clear()
        vncTcpBridgeJob?.cancel()
        vncTcpBridgeJob = null
        stopGuestRelayServer()
    }

    private fun startGuestRelayServer(vm: VirtualMachineEntity, sharedDir: File) {
        stopGuestRelayServer()
        val cacheDir = File(context.cacheDir, "snapvm_relay_downloads").apply { runCatching { mkdirs() } }
        val relay = SnapGuestRelayServer(
            sharedFabricDir = sharedDir,
            downloadCacheDir = cacheDir,
            bindPort = SnapGuestRelayServer.DEFAULT_PORT,
            hostInfoProvider = {
                val am = runCatching { context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager }.getOrNull()
                val memInfo = android.app.ActivityManager.MemoryInfo()
                runCatching { am?.getMemoryInfo(memInfo) }
                val bm = runCatching { context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager }.getOrNull()
                val batPct = runCatching { bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrNull()
                    ?.takeIf { it in 0..100 } ?: 100
                val isCharging = runCatching { bm?.isCharging }.getOrNull() ?: true
                val pathLabel = when (_liveDisplayPathMode.value) {
                    LiveDisplayPathMode.MEMFD_2D_SAFE -> "QGE 2D-memfd Safe"
                    LiveDisplayPathMode.VNC_FALLBACK -> "VNC Fallback"
                    else -> "QGE 3D-AHB"
                }
                RelayHostInfoSnapshot(
                    gpuName = runCatching {
                        VulkanDriverManager.probeHostGpu(allowEglProbe = false).rendererString
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Adreno / Vulkan GPU",
                    viewportWidth = SnapGuestRelayServer.liveViewportWidth,
                    viewportHeight = SnapGuestRelayServer.liveViewportHeight,
                    batteryPercent = batPct,
                    isCharging = isCharging,
                    hostTotalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1024L),
                    hostAvailableRamMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(256L),
                    socTempC = SnapGuestRelayServer.liveSocTempC,
                    displayPath = pathLabel,
                    targetHz = SnapGuestRelayServer.liveTargetHz,
                    vmId = vm.id,
                    vmName = vm.name,
                    directStorageReady = SnapDirectStorageManager.isDirectStorageGranted(context),
                    keyCaptureEnabled = SnapLinkPrefs.create(context).isEnabled(SnapLinkFeature.SYSTEM_KEY_CAPTURE) &&
                        com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService.isServiceConnected(),
                    shizukuReady = runCatching {
                        val st = SnapShizukuSupercharger.detectStatus(context)
                        st.running && st.authorized
                    }.getOrDefault(false),
                    updateAvailable = SnapGitHubSelfUpdater.lastUpdateAvailable
                )
            },
            snapshotBridgeProvider = {
                val qmpSock = _activeQmpSocketPath.value ?: return@SnapGuestRelayServer null
                object : RelaySnapshotBridge {
                    override fun listSnapshots(): Pair<Boolean, List<QmpVmSnapshotInfo>> =
                        kotlinx.coroutines.runBlocking { qmpClient.listSnapshots(qmpSock) }

                    override fun saveSnapshot(label: String): QmpResponse =
                        kotlinx.coroutines.runBlocking { qmpClient.saveSnapshot(qmpSock, label) }

                    override fun deleteSnapshot(label: String): QmpResponse =
                        kotlinx.coroutines.runBlocking { qmpClient.deleteSnapshot(qmpSock, label) }
                }
            },
            openUrlHandler = { url -> SnapGuestRelayServer.openUrlOnAndroidHost(context, url) },
            clipboardProvider = {
                runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = cm?.primaryClip
                    if (clip != null && clip.itemCount > 0) {
                        clip.getItemAt(0)?.coerceToText(context)?.toString()
                    } else {
                        null
                    }
                }.getOrNull()
            },
            clipboardSetter = { text ->
                runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        ?: return@runCatching false
                    val mainHandler = Handler(Looper.getMainLooper())
                    mainHandler.post {
                        runCatching {
                            cm.setPrimaryClip(ClipData.newPlainText("SnapVM Guest", text))
                        }
                    }
                    true
                }.getOrDefault(false)
            },
            snapLinkBridge = run {
                val slPrefs = SnapLinkPrefs.create(context)
                var duckedByCall = false
                var mutedBeforeCall = false
                SnapLinkBridge(
                    context = context,
                    prefs = slPrefs,
                    onAudioDuckChanged = { ducked ->
                        if (ducked && !duckedByCall) {
                            mutedBeforeCall = audioBridge.isMuted.value
                            duckedByCall = true
                            setAudioMuted(true)
                        } else if (!ducked && duckedByCall) {
                            duckedByCall = false
                            setAudioMuted(mutedBeforeCall)
                        }
                    }
                )
            },
            appLauncherBridge = SnapAndroidAppLauncherBridge(context, SnapLinkPrefs.create(context)),
            logCallback = { level, msg -> appendLog(level, msg) }
        )
        if (relay.start()) {
            guestRelayServer = relay
            SnapGuestRelayServer.setActiveRelay(relay)
            relay.snapLinkBridge.registerAsActive()
            relay.snapLinkBridge.registerPhoneStateListener()
            com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService.setComboDispatcher { combo, isDown ->
                val qge = _activeQgeDisplayClient.value
                val qmp = _activeQmpSocketPath.value
                if (qge == null && qmp == null) return@setComboDispatcher false
                com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService.forwardComboViaRouter(
                    combo = combo,
                    isDown = isDown,
                    qgeConnected = qge != null,
                    vncConnected = false,
                    qmpAvailable = qmp != null,
                    sendQgeKey = { sym, d -> qge?.sendKeyEvent(sym, d) },
                    sendVncKey = { _, _ -> },
                    sendQmpCombo = { keys ->
                        if (qmp != null) {
                            kotlinx.coroutines.runBlocking {
                                qmpClient.sendKeys(qmp, keys)
                            }
                        }
                    }
                )
                true
            }
            com.ruralerides.snapvm.service.SnapFloatingOverlayService.activeVmLabel = vm.name
            com.ruralerides.snapvm.service.SnapFloatingOverlayService.onQuickAction = { act ->
                when (act) {
                    "mute_toggle" -> toggleAudioMute()
                    "snapshot" -> {
                        val qmp = _activeQmpSocketPath.value
                        if (qmp != null) {
                            scope.launch { qmpClient.saveSnapshot(qmp, "hud_${System.currentTimeMillis() / 1000}") }
                        }
                    }
                    "macro_alt_tab" -> {
                        val qge = _activeQgeDisplayClient.value
                        qge?.sendKeyEvent(0xFFE9, true)
                        qge?.sendKeyEvent(0xFF09, true)
                        qge?.sendKeyEvent(0xFF09, false)
                        qge?.sendKeyEvent(0xFFE9, false)
                    }
                    "macro_cad" -> {
                        val qge = _activeQgeDisplayClient.value
                        qge?.sendKeyEvent(0xFFE3, true)
                        qge?.sendKeyEvent(0xFFE9, true)
                        qge?.sendKeyEvent(0xFFFF, true)
                        qge?.sendKeyEvent(0xFFFF, false)
                        qge?.sendKeyEvent(0xFFE9, false)
                        qge?.sendKeyEvent(0xFFE3, false)
                    }
                }
            }
            if (SnapLinkPrefs.create(context).isEnabled(SnapLinkFeature.FLOATING_HUD)) {
                com.ruralerides.snapvm.service.SnapFloatingOverlayService.start(context)
            }
        }
    }

    private fun stopGuestRelayServer() {
        val current = guestRelayServer
        guestRelayServer = null
        com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService.setComboDispatcher(null)
        com.ruralerides.snapvm.service.SnapFloatingOverlayService.onQuickAction = null
        com.ruralerides.snapvm.service.SnapFloatingOverlayService.stop(context)
        if (current != null) {
            runCatching { current.snapLinkBridge.unregisterPhoneStateListener() }
            runCatching { current.snapLinkBridge.unregisterIfActive() }
            SnapGuestRelayServer.setActiveRelay(null)
            runCatching { current.stop() }
        }
    }

    private fun acquireCpuWakeLock() {
        try {
            if (cpuWakeLock?.isHeld == true) return
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SnapVMStudio:QemuCpuLock")
            lock.setReferenceCounted(false)
            lock.acquire(4L * 60L * 60L * 1000L)
            cpuWakeLock = lock
        } catch (_: Exception) {
        }
    }

    private fun releaseCpuWakeLock() {
        try {
            cpuWakeLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        } catch (_: Exception) {
        }
        cpuWakeLock = null
    }

    private fun boostProcessThreadsPriority(pid: Int, protectAudioThreads: Boolean = true): ThreadPriorityResult {
        var boostedCount = 0
        var protectedAudioCount = 0
        val priorityLadder = resolveQemuWorkerPriorityLadder()
        try {
            val taskDir = File("/proc/$pid/task")
            val tids = taskDir.listFiles()?.mapNotNull { it.name.toIntOrNull() } ?: listOf(pid)
            for (tid in tids) {
                if (protectAudioThreads) {
                    val comm = runCatching { File(taskDir, "$tid/comm").readText() }.getOrNull()
                    if (isAudioThreadComm(comm)) {
                        protectedAudioCount++
                        continue
                    }
                }
                for (prio in priorityLadder) {
                    val applied = try {
                        AndroidProcess.setThreadPriority(tid, prio)
                        true
                    } catch (_: Exception) {
                        false
                    }
                    if (applied) {
                        boostedCount++
                        break
                    }
                }
            }
        } catch (_: Exception) {
        }
        return ThreadPriorityResult(updatedCount = boostedCount, protectedAudioCount = protectedAudioCount)
    }

    private fun setProcessThreadsPriority(
        pid: Int,
        nicePriority: Int,
        protectAudioThreads: Boolean = true
    ): ThreadPriorityResult {
        if (nicePriority < 0) {
            return boostProcessThreadsPriority(pid, protectAudioThreads = protectAudioThreads)
        }
        return try {
            applyPriorityToTaskThreads(
                taskDir = File("/proc/$pid/task"),
                fallbackPid = pid,
                nicePriority = nicePriority,
                protectAudioThreads = protectAudioThreads
            )
        } catch (_: Exception) {
            ThreadPriorityResult(updatedCount = 0, protectedAudioCount = 0)
        }
    }

    private fun pinProcessTreeToMask(
        pid: Int,
        maskHex: String,
        skipAudioThreads: Boolean = false
    ): Boolean {
        if (!skipAudioThreads) {
            try {
                val proc = ProcessBuilder("taskset", "-ap", maskHex, pid.toString())
                    .redirectErrorStream(true)
                    .start()
                runCatching { proc.inputStream.close() }
                val finished = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                } else {
                    proc.waitFor() == 0
                }
                if (!finished) {
                    proc.destroyForcibly()
                } else if (proc.exitValue() == 0) {
                    return true
                }
            } catch (_: Exception) {
            }
        }
        var anyPinned = false
        try {
            val taskDir = File("/proc/$pid/task")
            val tids = taskDir.listFiles()?.mapNotNull { it.name.toIntOrNull() } ?: listOf(pid)
            for (tid in tids) {
                if (skipAudioThreads) {
                    val comm = runCatching { File(taskDir, "$tid/comm").readText() }.getOrNull()
                    if (isAudioThreadComm(comm)) continue
                }
                try {
                    val p = ProcessBuilder("taskset", "-p", maskHex, tid.toString())
                        .redirectErrorStream(true)
                        .start()
                    runCatching { p.inputStream.close() }
                    val done = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)
                    } else {
                        p.waitFor() == 0
                    }
                    if (!done) {
                        p.destroyForcibly()
                    } else if (p.exitValue() == 0) {
                        anyPinned = true
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        return anyPinned
    }

    private fun releaseOpenStorageTargets() {
        synchronized(openStorageTargets) {
            for (target in openStorageTargets) {
                try {
                    target.dupedFd?.let { Os.close(it) }
                } catch (_: Exception) {
                }
                try {
                    target.inheritablePfd?.close()
                } catch (_: Exception) {
                }
            }
            openStorageTargets.clear()
        }
    }

    internal data class QemuSigbusProbeResult(
        val versionExitCode: Int,
        val summaryLogLine: String,
        val externalFallbackBinary: File? = null,
        val alignmentCheck: QemuElf16KbInspector.ElfAlignmentCheck? = null
    )

    internal fun runQemuSigbusVersionProbe(
        binaryFile: File,
        qemuShareDirPath: String,
        qemuEnv: Map<String, String>,
        activeVgaRomName: String
    ): QemuSigbusProbeResult {
        var versionExit = -1
        var stdoutText = ""
        var stderrText = ""
        try {
            val probePb = ProcessBuilder(binaryFile.absolutePath, "--version")
            probePb.directory(context.filesDir)
            val pEnv = probePb.environment()
            pEnv.clear()
            pEnv.putAll(qemuEnv)
            val probeProc = probePb.start()
            val finished = probeProc.waitFor(3_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (finished) {
                versionExit = probeProc.exitValue()
                stdoutText = runCatching {
                    probeProc.inputStream.bufferedReader().use { it.readText() }
                }.getOrDefault("").replace('\n', ' ').replace('\r', ' ').trim()
                stderrText = runCatching {
                    probeProc.errorStream.bufferedReader().use { it.readText() }
                }.getOrDefault("").replace('\n', ' ').replace('\r', ' ').trim()
            } else {
                probeProc.destroyForcibly()
                stderrText = "probe timed out after 3000ms"
            }
        } catch (e: Throwable) {
            stderrText = "${e.javaClass.simpleName}: ${e.message}"
        }

        val shareDir = qemuShareDirPath.takeIf { it.isNotBlank() }?.let { File(it) }
        fun romByteSize(fileName: String): String {
            val f = shareDir?.let { File(it, fileName) }
            return if (f != null && f.exists()) "${f.length()} bytes" else "missing"
        }
        val romNames = linkedSetOf("snapbios-256k.bin", "bios-256k.bin", "vgabios-stdvga.bin", "vgabios-vmware.bin")
        if (activeVgaRomName.isNotBlank()) {
            romNames.add(activeVgaRomName)
        }
        val romSizesSummary = romNames.joinToString(" | ") { name -> "$name=${romByteSize(name)}" }

        val arch = when {
            binaryFile.name.contains("x86_64") -> QemuCommandBuilder.ARCH_X86_64
            binaryFile.name.contains("i386") -> QemuCommandBuilder.ARCH_I386
            binaryFile.name.contains("aarch64") -> QemuCommandBuilder.ARCH_AARCH64
            else -> ""
        }
        val externalMatch = QemuElf16KbInspector.findExternalFallbackQemuBinary(context, arch)
        val elfAlignment = QemuElf16KbInspector.inspectElfLoadAlignment(binaryFile)
        val alignSummary = "16kbAligned=${elfAlignment.is16KbAligned}(minAlign=0x${elfAlignment.minLoadAlignment.toString(16)},segments=${elfAlignment.segmentCount})"

        val summary = "[QEMU-SIGBUS-PROBE] ${binaryFile.name} --version exit=$versionExit | $alignSummary | stdout='${stdoutText.take(200)}' | stderr='${stderrText.take(200)}' | $romSizesSummary"
        return QemuSigbusProbeResult(
            versionExitCode = versionExit,
            summaryLogLine = summary,
            externalFallbackBinary = externalMatch,
            alignmentCheck = elfAlignment
        )
    }

    private fun extractChildPid(process: Process): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val pidMethod = Process::class.java.getMethod("pid")
                val pidLong = pidMethod.invoke(process) as? Long
                if (pidLong != null && pidLong > 0L) return pidLong.toInt()
            } catch (_: Exception) {
            }
        }
        return try {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            (field.get(process) as? Number)?.toInt()
        } catch (_: Exception) {
            null
        }
    }

    fun clearErrorsForVm(vmId: Int) {
        _vmRuntimeErrors.value = _vmRuntimeErrors.value + (vmId to emptyList())
    }

    fun clearProcessError() {
        _lastError.value = null
        if (_processState.value == QemuProcessState.ERROR) {
            _processState.value = QemuProcessState.STOPPED
        }
    }

    fun appendLog(stream: String, text: String) {
        if (WineContainerProcessManager.isBox64DynarecNoise(text)) return
        val formattedTime = timeFormat.get()?.format(Date()) ?: ""
        val entry = ConsoleLogLine(
            timestamp = formattedTime,
            stream = stream,
            text = text
        )
        synchronized(logLock) {
            if (isPinnedMilestone(stream, text)) {
                milestoneRing.addLast(entry)
                while (milestoneRing.size > 24) milestoneRing.removeFirst()
                _startupMilestones.value = milestoneRing.toList()
            }
            consoleLogRing.addLast(entry)
            if (consoleLogRing.size > CONSOLE_LOG_MAX_LINES) {
                trimConsoleLogRing(consoleLogRing, maxSize = CONSOLE_LOG_MAX_LINES, maxPinned = CONSOLE_LOG_MAX_PINNED)
            }
            _consoleLogs.value = consoleLogRing.toList()

            val currentVmId = _activeVmId.value
            if (currentVmId != null && isRuntimeErrorOrWarning(stream, text)) {
                val prev = _vmRuntimeErrors.value[currentVmId].orEmpty()
                _vmRuntimeErrors.value = _vmRuntimeErrors.value + (currentVmId to (prev + entry).takeLast(150))
            }
        }
        val mirrorVmId = _activeVmId.value
        if (mirrorVmId != null) {
            QemuVmBundleManager.appendSessionLogLine(context.filesDir, mirrorVmId, "[$stream] $text")
        }
    }

    private fun emitQgeOwnerSummary(phase: String) {
        val qge = _activeQgeDisplayClient.value ?: sessionQgeDisplayClient
        if (qge != null) {
            qge.logPostResumeSummary(phase)
        } else {
            val qgeExpected = sessionWantsSnapQge &&
                _liveDisplayPathMode.value != LiveDisplayPathMode.VNC_FALLBACK
            appendLog(
                "SYSTEM",
                formatQgeOwnerSummaryFallbackLine(
                    phase = phase,
                    qgeExpected = qgeExpected,
                    modeKey = _liveDisplayPathMode.value.storageKey
                )
            )
        }
    }

    private fun isPinnedMilestone(stream: String, text: String): Boolean {
        if (stream == "PREFLIGHT" || stream == "CMD") return true
        return text.startsWith("[WATCHDOG]") ||
            text.startsWith("[STABILITY]") ||
            text.startsWith("[AUTO-FALLBACK]") ||
            text.startsWith("[AVF]") ||
            text.startsWith("[GPU]") ||
            text.contains("[SNAPVM-BUILD-FP]") ||
            text.contains("[SNAPVM-QGE-HOST]") ||
            text.contains("[SNAPVM-QGE]") ||
            text.contains("[SNAPVM-SLIRP]") ||
            text.contains(" started (PID=") ||
            text.startsWith("[QEMU-EXIT]") ||
            text.startsWith("[QEMU-CRASH]")
    }

    private fun applyEngineBridgeProfile(
        originalEngineId: String,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String
    ): VirtualMachineEntity {
        val base = vm.copy(engineType = VirtualizationEngineType.QEMU)
        val hasRiscvQemu = QemuVirtualizationEngine.isValidElfBinary(File(nativeLibraryDir, "libqemu-system-riscv64.so"))
        val safeArch = if (base.architecture.equals("riscv64", ignoreCase = true) && !hasRiscvQemu) {
            QemuCommandBuilder.ARCH_X86_64
        } else {
            base.architecture
        }
        return when (originalEngineId.uppercase()) {
            VirtualizationEngineType.DOSBOX_X -> base.copy(
                architecture = if (safeArch == QemuCommandBuilder.ARCH_AARCH64) QemuCommandBuilder.ARCH_I386 else safeArch
            )
            VirtualizationEngineType.EIGHTY_SIX_BOX,
            VirtualizationEngineType.PCEM,
            VirtualizationEngineType.BOCHS -> base.copy(
                architecture = if (safeArch == QemuCommandBuilder.ARCH_AARCH64) QemuCommandBuilder.ARCH_I386 else safeArch
            )
            VirtualizationEngineType.TINYEMU -> base.copy(architecture = safeArch)
            else -> base.copy(architecture = safeArch)
        }
    }

    private fun isRuntimeErrorOrWarning(stream: String, text: String): Boolean =
        isRuntimeErrorOrWarningLine(stream, text)

    private fun forceKillProcessInternal() {
        userRequestedStop = true
        _lastError.value = null
        shutdownTimeoutJob?.cancel()
        shutdownTimeoutJob = null
        _isShuttingDownCleanly.value = false
        _activeH264DisplayBridge.value?.let { bridge ->
            _activeH264DisplayBridge.value = null
            runCatching { bridge.stop() }
        }
        _activeQgeDisplayClient.value = null
        sessionQgeDisplayClient?.let { qge ->
            sessionQgeDisplayClient = null
            runCatching { qge.stop() }
        }
        activeAvfSession?.let { session ->
            appendLog("SYSTEM", "Force stopping ${session.engineId} (${session.mode})...")
            activeAvfSession = null
            runCatching { session.stop() }
        }
        val proc = currentProcess
        if (proc != null) {
            if (proc.isAlive) {
                appendLog("SYSTEM", "Terminating ${_activeEngineId.value} process (PID=${_activePid.value ?: "?"})...")
                try {
                    proc.destroy()
                    val onMainThread = runCatching {
                        android.os.Looper.getMainLooper()?.thread == Thread.currentThread()
                    }.getOrDefault(false)
                    if (!onMainThread) {
                        proc.waitFor(SIGTERM_GRACE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                    }
                } catch (_: Exception) {
                }
                if (proc.isAlive) {
                    appendLog("SYSTEM", "Force killing ${_activeEngineId.value} process (PID=${_activePid.value ?: "?"})...")
                    try {
                        proc.destroyForcibly()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        cleanupAfterExit()
    }

    private suspend fun attemptGracefulQmpQuitSuspend(
        sockPath: String?,
        proc: Process?,
        reason: String
    ): Boolean {
        if (sockPath.isNullOrBlank() || proc == null || !proc.isAlive) return true
        val quitRes = runCatching { qmpClient.quitVm(sockPath) }.getOrNull()
        if (quitRes != null) {
            appendLog("QMP", "$reason: ${quitRes.message}")
        }
        val deadlineMs = System.currentTimeMillis() + QMP_QUIT_GRACE_WAIT_MS
        while (proc.isAlive && System.currentTimeMillis() < deadlineMs) {
            kotlinx.coroutines.delay(150L)
        }
        return !proc.isAlive
    }

    /**
     * Switches the active display path (`AUTO_AHB_TO_MEMFD`, `MEMFD_2D_SAFE`, or `VNC_FALLBACK`)
     * live at runtime without restarting the isolated QEMU child process, and persists the choice
     * per-VM in [VmRuntimeTunerStore].
     */
    fun applyLiveDisplayPathMode(vmId: Int, mode: LiveDisplayPathMode): VmRuntimeTunerConfig {
        val current = VmRuntimeTunerStore.load(context, vmId)
        val nextConfig = when (mode) {
            LiveDisplayPathMode.VNC_FALLBACK -> current.copy(displayPathMode = mode)
            LiveDisplayPathMode.MEMFD_2D_SAFE -> current.copy(
                displayPathMode = mode,
                autoHealVncFallback = false,
                autoHealVncReason = null
            )
            LiveDisplayPathMode.AUTO_AHB_TO_MEMFD -> current.copy(
                displayPathMode = mode,
                autoHealVncFallback = false,
                autoHealVncReason = null,
                autoHealAhbFallback = false,
                autoHealAhbReason = null
            )
        }
        val updated = VmRuntimeTunerStore.save(
            context = context,
            vmId = vmId,
            config = nextConfig
        )
        _liveDisplayPathMode.value = mode
        val qge = _activeQgeDisplayClient.value ?: sessionQgeDisplayClient
        when (mode) {
            LiveDisplayPathMode.VNC_FALLBACK -> {
                if (_activeQgeDisplayClient.value != null) {
                    _activeQgeDisplayClient.value = null
                }
                appendLog("SYSTEM", "[LIVE-TUNER] Switched display path -> VNC Fallback (no QEMU restart)")
                _qgeFallbackEvent.value = "Live Tuner switched to VNC Fallback"
            }
            LiveDisplayPathMode.MEMFD_2D_SAFE -> {
                _qgeFallbackEvent.value = null
                if (qge != null) {
                    _activeQgeDisplayClient.value = qge
                    qge.setAhbDirectEnabledLive(false)
                    qge.resyncFramebufferGeometry()
                } else {
                    appendLog("SYSTEM", "[LIVE-TUNER] Saved 2D-memfd Safe mode (applies immediately when SnapQGE is active)")
                }
            }
            LiveDisplayPathMode.AUTO_AHB_TO_MEMFD -> {
                _qgeFallbackEvent.value = null
                if (qge != null) {
                    _activeQgeDisplayClient.value = qge
                    qge.setAhbDirectEnabledLive(true)
                    qge.resyncFramebufferGeometry()
                } else {
                    appendLog("SYSTEM", "[LIVE-TUNER] Saved Auto (3D-AHB -> 2D-memfd) mode")
                }
            }
        }
        return updated
    }

    /**
     * Updates target SnapQGE refresh rate (`30/60/90/120 Hz`) live without restarting QEMU.
     */
    fun applyLiveRefreshRate(vmId: Int, hz: Int): VmRuntimeTunerConfig {
        val normalized = SnapQgeDisplayClient.normalizeRefreshRateHz(hz)
        val current = VmRuntimeTunerStore.load(context, vmId)
        val updated = VmRuntimeTunerStore.save(
            context = context,
            vmId = vmId,
            config = current.copy(refreshRateHz = normalized, refreshHzExplicit = true)
        )
        (_activeQgeDisplayClient.value ?: sessionQgeDisplayClient)?.setRefreshRate(normalized)
        appendLog("SYSTEM", "[LIVE-TUNER] Target refresh rate -> ${normalized}Hz")
        return updated
    }

    /**
     * Forces an immediate framebuffer geometry re-sync on the active SnapQGE client.
     */
    fun resyncLiveFramebufferGeometry(): Pair<Int, Int>? {
        val size = _activeQgeDisplayClient.value?.resyncFramebufferGeometry()
        if (size != null && size.first > 0 && size.second > 0) {
            appendLog("SYSTEM", "[LIVE-TUNER] Re-synced display geometry -> ${size.first}x${size.second}")
        }
        return size
    }

    /**
     * Clears any saved per-VM Auto-Heal quirk flags so the VM retests 3D-AHB / SnapQGE cleanly.
     */
    fun resetAutoHealAndRetest(vmId: Int): VmRuntimeTunerConfig {
        val updated = VmRuntimeTunerStore.resetAutoHeal(context, vmId)
        _liveDisplayPathMode.value = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
        _qgeFallbackEvent.value = null
        val qge = _activeQgeDisplayClient.value ?: sessionQgeDisplayClient
        if (qge != null) {
            _activeQgeDisplayClient.value = qge
            qge.setAhbDirectEnabledLive(true)
        }
        appendLog("SYSTEM", "[AUTO-HEAL] Reset saved quirk flags for VM #$vmId — retesting Auto (3D-AHB -> 2D-memfd)")
        return updated
    }

    fun sendClipboardToGuestViaHwBridge(text: String): Boolean {
        return hwBridgeClient.sendClipboardText(text)
    }

    fun dispatchGamepadKeyEvent(event: android.view.KeyEvent): Boolean {
        return gamepadXInputBridge.handleKeyEvent(event)
    }

    fun dispatchGamepadMotionEvent(event: android.view.MotionEvent): Boolean {
        return gamepadXInputBridge.handleMotionEvent(event)
    }

    fun shutdown() {
        monitorJob?.cancel()
        forceKillProcessInternal()
    }

    enum class TurnipDriverKind {
        ANDROID_HAL_ADRENOTOOLS,
        KHRONOS_ICD_V5,
        INCOMPATIBLE
    }

    enum class TurnipLoaderBackend {
        NONE,
        ADRENOTOOLS_SHIM,
        KHRONOS_GENERIC_LOADER
    }

    data class QgePerfTelemetry(
        val fps: Float = 0f,
        val guestGapAvgMs: Float = 0f,
        val guestGapMaxMs: Float = 0f,
        val dxvkPresentAvgMs: Float = 0f,
        val dxvkPresentMaxMs: Float = 0f,
        val ahbDrainSendAvgMs: Float = 0f,
        val ahbDrainSendMaxMs: Float = 0f,
        val windowSec: Float = 0f,
        val rawLine: String = ""
    )

    companion object {
        // Keep QEMU TCG/worker threads above normal background apps while strictly below
        // Android THREAD_PRIORITY_URGENT_DISPLAY (-8) and THREAD_PRIORITY_AUDIO (-16).
        internal const val QEMU_WORKER_TARGET_NICE = -4
        internal fun resolveQemuWorkerPriorityLadder(): IntArray = intArrayOf(-4, -2, -1)
        internal const val CLEAN_SHUTDOWN_ACPI_TIMEOUT_SEC = 45
        internal const val QMP_QUIT_GRACE_WAIT_MS = 3_000L
        internal const val SIGTERM_GRACE_WAIT_MS = 1_500L
        internal const val VMVGA_WDDM_WATCHDOG_MS = 8_000
        internal const val DEFAULT_QGE_BLACKSCREEN_MS = 2_000
        internal const val CONSOLE_LOG_MAX_LINES = 1200
        internal const val CONSOLE_LOG_MAX_PINNED = 240
        internal const val DNS_SUMMARY_THROTTLE_MS = 10_000L

        internal const val THERMAL_DIAG_MIN_THREADS = 10
        internal const val THERMAL_DIAG_MAX_NAMES = 20
        internal val AUDIO_THREAD_COMM_KEYWORDS = listOf("aaudio", "audio", "hda", "snd", "mixer", "pulse")

        internal data class ThreadPriorityResult(
            val updatedCount: Int,
            val protectedAudioCount: Int
        )

        private val _activeQgePerfTelemetry = MutableStateFlow<QgePerfTelemetry?>(null)
        val activeQgePerfTelemetry: StateFlow<QgePerfTelemetry?> = _activeQgePerfTelemetry.asStateFlow()

        private val QGE_PERF_REGEX = Regex(
            """\[SNAPVM-PERF-QGE\]\s+win=([0-9.]+)s\s+fps=([0-9.]+).*?guest_gap_ms=([0-9.]+)/([0-9.]+)\s+dxvk_present_ms=([0-9.]+)/([0-9.]+)\s+ahb_drain_send_ms=([0-9.]+)/([0-9.]+)"""
        )

        internal fun parseQgePerfLine(line: String): QgePerfTelemetry? {
            val m = QGE_PERF_REGEX.find(line) ?: return null
            return QgePerfTelemetry(
                windowSec = m.groupValues[1].toFloatOrNull() ?: 0f,
                fps = m.groupValues[2].toFloatOrNull() ?: 0f,
                guestGapAvgMs = m.groupValues[3].toFloatOrNull() ?: 0f,
                guestGapMaxMs = m.groupValues[4].toFloatOrNull() ?: 0f,
                dxvkPresentAvgMs = m.groupValues[5].toFloatOrNull() ?: 0f,
                dxvkPresentMaxMs = m.groupValues[6].toFloatOrNull() ?: 0f,
                ahbDrainSendAvgMs = m.groupValues[7].toFloatOrNull() ?: 0f,
                ahbDrainSendMaxMs = m.groupValues[8].toFloatOrNull() ?: 0f,
                rawLine = line
            )
        }

        internal fun isAudioThreadComm(comm: String?): Boolean {
            val normalized = comm?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (normalized.isEmpty()) return false
            return AUDIO_THREAD_COMM_KEYWORDS.any { normalized.contains(it) }
        }

        /**
         * Pure-JVM diagnostic summary of unique `/proc/<pid>/task/<tid>/comm` thread names when
         * `protectedAudio == 0` across at least [minThreads] scanned threads (capped to [maxNames]).
         */
        internal fun buildUnmatchedAudioThreadDiag(
            taskDir: File,
            fallbackPid: Int,
            minThreads: Int = THERMAL_DIAG_MIN_THREADS,
            maxNames: Int = THERMAL_DIAG_MAX_NAMES
        ): String? {
            val tids = taskDir.listFiles()?.mapNotNull { it.name.toIntOrNull() }?.sorted() ?: return null
            if (tids.size < minThreads) return null
            val uniqueNames = linkedSetOf<String>()
            for (tid in tids) {
                val comm = runCatching { File(taskDir, "$tid/comm").readText().trim() }.getOrNull()
                if (!comm.isNullOrEmpty()) {
                    uniqueNames.add(comm)
                }
            }
            val shown = uniqueNames.take(maxNames)
            val truncatedSuffix = if (uniqueNames.size > maxNames) " (+${uniqueNames.size - maxNames} more)" else ""
            return "[THERMAL-DIAG] PID $fallbackPid scanned=${tids.size} threads protectedAudio=0 uniqueComms=[${shown.joinToString(", ")}]$truncatedSuffix"
        }

        internal fun annotateWddmAhbSampleLine(line: String): String {
            return if (line.contains("[SNAPVM-QGE-DIAG]") &&
                line.contains("wddm_sample") &&
                line.contains("nonZero=-1/0") &&
                !line.contains("sampleMode=")
            ) {
                "$line sampleMode=3D_AHB_ZERO_COPY (CPU readback skipped)"
            } else {
                line
            }
        }

        internal fun applyPriorityToTaskThreads(
            taskDir: File,
            fallbackPid: Int,
            nicePriority: Int,
            protectAudioThreads: Boolean = true,
            applyNice: (tid: Int, nice: Int) -> Unit = { tid, nice ->
                AndroidProcess.setThreadPriority(tid, nice)
            }
        ): ThreadPriorityResult {
            var updated = 0
            var protectedAudio = 0
            val tids = taskDir.listFiles()?.mapNotNull { it.name.toIntOrNull() } ?: listOf(fallbackPid)
            for (tid in tids) {
                if (protectAudioThreads) {
                    val comm = runCatching { File(taskDir, "$tid/comm").readText() }.getOrNull()
                    if (isAudioThreadComm(comm)) {
                        protectedAudio++
                        continue
                    }
                }
                try {
                    applyNice(tid, nicePriority)
                    updated++
                } catch (_: Exception) {
                }
            }
            return ThreadPriorityResult(updatedCount = updated, protectedAudioCount = protectedAudio)
        }

        internal fun resolveQgeBlackscreenMs(usesVmvgaSideBySideBinary: Boolean): Int =
            if (usesVmvgaSideBySideBinary) VMVGA_WDDM_WATCHDOG_MS else DEFAULT_QGE_BLACKSCREEN_MS

        internal fun resolveVmvgaBlackscreenWatchdogMs(): Int = VMVGA_WDDM_WATCHDOG_MS

        internal fun formatQgeOwnerSummaryFallbackLine(
            phase: String,
            qgeExpected: Boolean,
            modeKey: String
        ): String {
            return if (qgeExpected) {
                "[SNAPVM-QGE-HOST] $phase backend=QGE_CONNECTING owner=QGE_CONNECTING vncAttached=0 mode=$modeKey"
            } else {
                "[SNAPVM-QGE-HOST] $phase backend=VNC_FALLBACK owner=VNC_FALLBACK vncAttached=1 mode=$modeKey"
            }
        }

        internal fun isRetainedHeaderLine(stream: String, text: String): Boolean =
            stream == "PREFLIGHT" ||
                stream == "CMD" ||
                text.contains("[SNAPVM-CRASH]") ||
                text.startsWith("[QEMU-EXIT]") ||
                text.startsWith("[QEMU-SIGBUS-PROBE]") ||
                text.contains("[SNAPVM-BUILD-FP]") ||
                text.contains("[SNAPVM-VMVGA-BUILD]") ||
                text.contains("[VMVGA-VULKAN]") ||
                text.contains("SnapVM Vulkan Filter:") ||
                text.contains("[SNAPVM-VMVGA-VK]") ||
                text.contains("[SNAPVM-VMVGA-D3D11]") ||
                text.contains("[SNAPVM-QGE-HOST]") ||
                text.contains("[SNAPVM-QGE]") ||
                text.contains("[SNAPVM-SLIRP]")

        internal fun isCriticalHeaderLine(stream: String, text: String): Boolean =
            stream == "PREFLIGHT" ||
                stream == "CMD" ||
                text.contains("[SNAPVM-BUILD-FP]") ||
                text.contains("[SNAPVM-VMVGA-BUILD]") ||
                text.contains("[SNAPVM-CRASH]") ||
                text.startsWith("[QEMU-EXIT]") ||
                text.startsWith("[QEMU-SIGBUS-PROBE]")

        /**
         * Trims [ring] to [maxSize] by evicting oldest unpinned lines first so startup headers
         * (`[SNAPVM-BUILD-FP]`, `PREFLIGHT`, `CMD`, `[SNAPVM-QGE-HOST]`, `[SNAPVM-QGE]`, `[SNAPVM-SLIRP]`)
         * are never dropped from the head during long high-frequency `d3d9_rb` runs.
         * If pinned lines themselves exceed [maxPinned] while overflow remains, excess non-critical
         * pinned duplicates are evicted while always preserving critical headers and the first QGE lines.
         */
        internal fun trimConsoleLogRing(
            ring: ArrayDeque<ConsoleLogLine>,
            maxSize: Int = CONSOLE_LOG_MAX_LINES,
            maxPinned: Int = CONSOLE_LOG_MAX_PINNED
        ) {
            if (ring.size <= maxSize) return
            val all = ring.toList()
            val kept = ArrayList<ConsoleLogLine>(all.size)
            var overflowToDrop = all.size - maxSize
            var sawFirstQgeHost = false
            var sawFirstQge = false
            val protectedIdx = BooleanArray(all.size)
            for (i in all.indices) {
                val line = all[i]
                val isFirstQgeHost = !sawFirstQgeHost && line.text.contains("[SNAPVM-QGE-HOST]")
                if (isFirstQgeHost) sawFirstQgeHost = true
                val isFirstQge = !sawFirstQge && line.text.contains("[SNAPVM-QGE]")
                if (isFirstQge) sawFirstQge = true
                if (isCriticalHeaderLine(line.stream, line.text) || isFirstQgeHost || isFirstQge) {
                    protectedIdx[i] = true
                }
            }
            val dropFlags = BooleanArray(all.size)
            // Pass 1: evict oldest non-pinned lines first.
            for (i in all.indices) {
                if (overflowToDrop <= 0) break
                val line = all[i]
                if (!isRetainedHeaderLine(line.stream, line.text)) {
                    dropFlags[i] = true
                    overflowToDrop--
                }
            }
            // Pass 2: only if the ring still overflows after Pass 1, drop oldest non-protected pinned duplicates.
            if (overflowToDrop > 0) {
                for (i in all.indices) {
                    if (overflowToDrop <= 0) break
                    if (dropFlags[i] || protectedIdx[i]) continue
                    val line = all[i]
                    if (isRetainedHeaderLine(line.stream, line.text)) {
                        dropFlags[i] = true
                        overflowToDrop--
                    }
                }
            }
            // Pass 3: absolute last resort if critical headers alone exceed maxSize.
            if (overflowToDrop > 0) {
                for (i in all.indices) {
                    if (overflowToDrop <= 0) break
                    if (!dropFlags[i]) {
                        dropFlags[i] = true
                        overflowToDrop--
                    }
                }
            }
            for (i in all.indices) {
                if (!dropFlags[i]) kept.add(all[i])
            }
            ring.clear()
            for (line in kept) ring.addLast(line)
        }

        private val ANSI_CSI_OSC_REGEX = Regex("\\u001B\\[[0-9;?=<>]*[A-Za-z]|\\u001B\\][^\\u0007]*\\u0007|\\u001B[()AB012]")

        internal fun injectAdBlockGuestFwdIfNeeded(args: List<String>, tcpPort: Int?): List<String> {
            if (tcpPort == null || tcpPort <= 0) return args
            val rule = "guestfwd=tcp:10.0.2.53:53-tcp:127.0.0.1:$tcpPort"
            if (args.any { it.contains("guestfwd=tcp:10.0.2.53:53-") }) return args
            val out = args.toMutableList()
            for (i in 0 until out.size - 1) {
                if (out[i] == "-netdev" && out[i + 1].startsWith("user,")) {
                    out[i + 1] = "${out[i + 1]},$rule"
                    break
                }
            }
            return out
        }

        fun stripAnsiControlSequences(raw: String): String =
            raw.replace(ANSI_CSI_OSC_REGEX, "")

        fun isUefiCdBootPrompt(text: String): Boolean {
            val low = text.lowercase()
            return low.contains("press any key to boot from cd") ||
                low.contains("press any key to boot from dvd") ||
                low.contains("press any key to boot from usb")
        }

        /**
         * Matches EDK2 ARM64/x64 `BdsDxe: starting BootXXXX` when booting a USB or CD-ROM installer.
         * Windows 11 ARM64 `cdboot.efi` draws "Press any key to boot from CD or DVD" ONLY on the
         * graphical `ramfb` GOP console (never on UART stdout) for 3 seconds before exiting with
         * `start failed: Time out`; matching this line lets SnapVM pulse Space+Enter reliably.
         */
        fun isUefiRemovableBootStartLine(line: String): Boolean {
            val low = line.lowercase()
            if (!low.contains("bdsdxe: starting boot")) return false
            return low.contains("usb") ||
                low.contains("cdrom") ||
                low.contains("cd-rom") ||
                low.contains("dvd") ||
                low.contains("scsi") ||
                low.contains("optical")
        }

        /**
         * Identifies benign QEMU/libspice-server stderr notices and normal EDK2/AAVMF UEFI boot
         * progress lines (such as optional DXE driver probes or `ConvertPages` during Windows
         * ARM64 `SetVirtualAddressMap` handoff) that remain in the full console log without
         * triggering false-positive red Runtime Error alerts.
         */
        fun isBenignStderrWarning(text: String): Boolean {
            val trimmed = text.trimStart()
            val low = trimmed.lowercase()
            // Never suppress explicit errors, failures, watchdogs, HRESULT failures, Vulkan errors, or crashes
            if (low.startsWith("err:") ||
                low.startsWith("[dxvk] err:") ||
                trimmed.startsWith("[SNAPVM-VMVGA-D3D9]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-CMD]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-WATCHDOG]") ||
                trimmed.startsWith("[SNAPVM-QGE-WATCHDOG]")
            ) {
                return false
            }
            val hasErrorSignal = low.contains("fatal") ||
                low.contains("panic") ||
                low.contains("segfault") ||
                low.contains("sigsegv") ||
                low.contains("sigbus") ||
                low.contains("failed") ||
                low.contains("error") ||
                low.contains("err=") ||
                low.contains("hr=0x8") ||
                low.contains("rc=-") ||
                low.contains("vk_error") ||
                low.contains("vkresult=-") ||
                low.contains("errno=") ||
                low.contains("dlopen_failed") ||
                low.contains("dropped_abs_pointer") ||
                low.contains("xrun")
            val isDxvkWarn = (low.startsWith("warn:") || low.startsWith("[dxvk] warn:")) &&
                !low.contains("fatal") &&
                !low.contains("panic") &&
                !low.contains("segfault") &&
                !low.contains("sigsegv") &&
                !low.contains("sigbus") &&
                !low.contains("vk_error")
            if (low.startsWith("info:") || isDxvkWarn) {
                return true
            }
            val isTelemetryInfoPrefix = trimmed.startsWith("[SNAPVM-VNC-SRV]") ||
                trimmed.startsWith("[SNAPVM-DPY]") ||
                trimmed.startsWith("[SNAPVM-VMVGA]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-BUILD]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-DIAG]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-CMDS]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-SID]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-SURF]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-MOB]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-ZERO]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-EVICT]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-DRAW-DIV]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-VK]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-WSI]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-D3D11]") ||
                trimmed.startsWith("[SNAPVM-VMVGA-READBACK]") ||
                trimmed.startsWith("[SNAPVM-WSI]") ||
                trimmed.startsWith("[SNAPVM-QGE]") ||
                trimmed.startsWith("[SNAPVM-QGE-INPUT]") ||
                trimmed.startsWith("[SNAPVM-QGE-DIAG]") ||
                trimmed.startsWith("[SNAPVM-AAUDIO]") ||
                trimmed.startsWith("[SNAPVM-PRIO]") ||
                trimmed.startsWith("[RAM-RECLAIM") ||
                trimmed.startsWith("SnapVM Vulkan Filter:")
            if (isTelemetryInfoPrefix) {
                // Keep DIAG/CMDS summaries out of the red error list even though they print cbErr=0 / readbackFail=0 / lastVkResult=0
                if (trimmed.startsWith("[SNAPVM-VMVGA-DIAG]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-CMDS]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-BUILD]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-SID]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-SURF]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-MOB]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-ZERO]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-EVICT]") ||
                    trimmed.startsWith("[SNAPVM-VMVGA-DRAW-DIV]") ||
                    trimmed.startsWith("[RAM-RECLAIM")
                ) {
                    return true
                }
                return !hasErrorSignal
            }
            return low.contains("warning: tcg doesn't support requested feature") ||
                low.contains("vd_interface_removing unsupported") ||
                low.contains("spice_server_remove_interface") ||
                low.contains("warning: spice:") ||
                low.contains("convertpages: failed to find range") ||
                (low.contains("error: image at ") && (
                    low.contains("start failed: unsupported") ||
                        low.contains("start failed: not found") ||
                        low.contains("start failed: 00000001") ||
                        low.contains("start failed: aborted") ||
                        low.contains("start failed: time out")
                    ))
        }

        fun isRuntimeErrorOrWarningLine(stream: String, text: String): Boolean {
            if (isBenignStderrWarning(text) || WineContainerProcessManager.isBenignWineDiagnosticLine(text)) return false
            if (stream == "STDERR" || stream == "EGL_ERR" || stream == "VNC_ERR") return true
            val trimmed = text.trimStart()
            val low = trimmed.lowercase()
            if (stream == "SYSTEM" && (
                    trimmed.startsWith("[AVF") ||
                    trimmed.startsWith("[ADB") ||
                    trimmed.startsWith("[AUTO-BOOT]") ||
                    trimmed.startsWith("[TCG]") ||
                    trimmed.startsWith("[SPICE]") ||
                    trimmed.startsWith("[RAM-RECLAIM") ||
                    trimmed.startsWith("[SNAPVM-QGE") ||
                    trimmed.startsWith("[DXVK]") ||
                    trimmed.startsWith("[LIVE-TUNER]") ||
                    trimmed.startsWith("[AUTO-HEAL]") ||
                    low.contains("avf fallback:") ||
                    low.contains("bridging seamlessly via") ||
                    low.contains("started (pid=")
                )
            ) {
                return false
            }
            if (stream == "VIRGL") {
                return low.contains("fail") || low.contains("error") || low.contains("warn") ||
                    low.contains("missing") || low.contains("unable") || low.contains("denied")
            }
            return low.contains("error:") ||
                low.contains("qmp error") ||
                low.contains("failed") ||
                low.contains("cannot ") ||
                low.contains("not available") ||
                low.contains("not supported") ||
                low.contains("fatal") ||
                low.contains("crash") ||
                low.contains("permission denied")
        }

        const val MADV_HUGEPAGE: Int = 14

        /**
         * Pass 11 #7: Queries runtime page size dynamically via `Os.sysconf(_SC_PAGESIZE)`
         * so 16 KB page-size Android 15/16 kernels are respected automatically.
         */
        fun querySystemPageSizeBytes(): Long {
            return runCatching {
                android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE).takeIf { it > 0L } ?: 16384L
            }.getOrDefault(16384L)
        }

        /**
         * Pass 9 #4: Opt-in `MADV_HUGEPAGE` hint for large guest RAM / JIT translation-block regions.
         */
        fun applyMadvHugepageHintIfEnabled(enabled: Boolean, regionBytes: Long): Map<String, String> {
            if (!enabled || regionBytes < 2L * 1024L * 1024L) return emptyMap()
            return mapOf(
                "SNAPVM_MADV_HUGEPAGE" to "1",
                "SNAPVM_THP_REGION_BYTES" to regionBytes.toString(),
                "QEMU_MADV_HUGEPAGE" to MADV_HUGEPAGE.toString()
            )
        }

        /**
         * Pass 9 #4: LMKD survival hook trimming non-essential UI log buffers and thumbnail caches
         * during `ComponentCallbacks2.onTrimMemory()` so Android's `lmkd` does not kill 6–8 GB VMs.
         */
        fun trimUiCachesOnMemoryPressure(context: Context, level: Int): Int {
            var trimmedCount = 0
            runCatching {
                val thumbCache = File(context.cacheDir, "vm_thumbnails")
                if (thumbCache.exists()) {
                    trimmedCount += thumbCache.listFiles()?.count { it.delete() } ?: 0
                }
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    System.gc()
                }
            }
            return trimmedCount
        }

        /**
         * Maps POSIX signal exit codes (`128 + sig`) to human-readable signal names
         * (e.g., 132 -> SIGILL, 134 -> SIGABRT, 135 -> SIGBUS, 139 -> SIGSEGV).
         */
        fun signalNameForExitCode(exitCode: Int): String? = when (exitCode) {
            132 -> "SIGILL"
            133 -> "SIGTRAP"
            134 -> "SIGABRT"
            135 -> "SIGBUS"
            136 -> "SIGFPE"
            137 -> "SIGKILL"
            139 -> "SIGSEGV"
            141 -> "SIGPIPE"
            143 -> "SIGTERM"
            else -> if (exitCode in 129..192) "SIG(${exitCode - 128})" else null
        }

        /**
         * Captures recent Android tombstoned/DEBUG/libc crash lines (faulting PC, `.so` library,
         * and symbol) after a fatal native signal exit so users see the exact crash site in VM logs.
         */
        fun captureFatalSignalLogcatLines(binaryNameHint: String = ""): List<String> {
            return runCatching {
                val proc = ProcessBuilder("logcat", "-d", "-t", "40", "-s", "DEBUG:*", "libc:*")
                    .redirectErrorStream(true)
                    .start()
                val raw = proc.inputStream.bufferedReader().use { it.readText() }
                if (!proc.waitFor(2_000L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
                val hintLower = binaryNameHint.lowercase()
                raw.lineSequence()
                    .map { it.trim() }
                    .filter { line ->
                        line.isNotBlank() && (
                            line.contains("signal ", ignoreCase = true) ||
                                line.contains("pc ", ignoreCase = true) ||
                                line.contains("backtrace:", ignoreCase = true) ||
                                line.contains("#00", ignoreCase = true) ||
                                line.contains("#01", ignoreCase = true) ||
                                line.contains("#02", ignoreCase = true) ||
                                line.contains("Fatal signal", ignoreCase = true) ||
                                line.contains("SNAPVM-CRASH", ignoreCase = true) ||
                                line.contains("libqemu", ignoreCase = true) ||
                                line.contains("libdxvk", ignoreCase = true) ||
                                (hintLower.isNotBlank() && line.lowercase().contains(hintLower))
                            )
                    }
                    .take(12)
                    .toList()
            }.getOrDefault(emptyList())
        }

        /**
         * Builds deterministic AF_UNIX socket specs for user-attached USB OTG devices.
         * Returns `emptyList()` when no USB devices are staged so `vm_15` and all non-USB VMs
         * keep their exact QEMU command line untouched.
         */
        fun buildAttachedUsbRedirSpecsForVm(
            vmId: Int,
            usbRuntimeDir: File,
            devices: Collection<UsbOtgDeviceInfo>
        ): List<AttachedUsbRedirDevice> {
            if (devices.isEmpty()) return emptyList()
            usbRuntimeDir.mkdirs()
            return devices
                .sortedBy { it.deviceId }
                .map { dev ->
                    AttachedUsbRedirDevice(
                        deviceId = dev.deviceId,
                        vidPidHex = dev.vidPidHex,
                        socketPath = File(usbRuntimeDir, "usbredir_vm_${vmId}_dev_${dev.deviceId}.sock").absolutePath,
                        displayLabel = dev.displayLabel
                    )
                }
        }

        internal fun resolveQmpUsbBusName(activeUsbController: String?): String? =
            when (activeUsbController?.lowercase()?.trim()) {
                "qemu-xhci", "xhci", "nec-usb-xhci" -> "xhci.0"
                "usb-ehci", "ich9-usb-ehci1", "ehci" -> "ehci.0"
                "piix3-usb-uhci", "piix4-usb-uhci", "uhci" -> "uhci.0"
                "pci-ohci", "ohci" -> "ohci.0"
                else -> null
            }

        /**
         * Resolves a staged Turnip/Freedreno Vulkan ICD manifest (`freedreno_icd.json` or
         * `freedreno_icd.aarch64.json`) strictly for `vmvga-aero-dxvk` DXVK fallback without
         * touching VirGL or SnapLinux container ICD configurations.
         * Checks both [TurnipDriverManager] (`turnip_drivers/`) and [VulkanDriverManager] (`drivers/`).
         */
        private fun ensureIcdJsonForTurnipSo(icdDir: File, soFile: File): File? {
            if (!soFile.isFile || soFile.length() < 16L) return null
            icdDir.mkdirs()
            val icdFile = File(icdDir, TurnipDriverManager.ICD_FILE_NAME)
            val json = """
                {
                  "file_format_version": "1.0.0",
                  "ICD": {
                    "library_path": "${soFile.absolutePath}",
                    "api_version": "1.3.0"
                  }
                }
            """.trimIndent()
            runCatching { icdFile.writeText(json, Charsets.UTF_8) }
            return icdFile.takeIf { it.isFile }
        }

        private fun findTurnipIcdInDirectory(dir: File): File? {
            if (!dir.isDirectory) return null
            listOf(
                File(dir, "freedreno_icd.aarch64.json"),
                File(dir, "freedreno_icd.json"),
                File(dir, "snap_icd.json")
            ).firstOrNull { it.isFile }?.let { return it }
            val soFile = dir.walkTopDown()
                .maxDepth(3)
                .filter { f -> f.isFile && f.name.endsWith(".so", ignoreCase = true) && f.length() >= 1024L }
                .sortedByDescending { f ->
                    when {
                        f.name.startsWith("libvulkan_freedreno", ignoreCase = true) -> 3
                        f.name.startsWith("vulkan.", ignoreCase = true) -> 2
                        f.name.contains("vulkan", ignoreCase = true) -> 1
                        else -> 0
                    }
                }
                .firstOrNull()
            return soFile?.let { ensureIcdJsonForTurnipSo(dir, it) }
        }

        fun resolveVmvgaTurnipIcdJson(
            filesDir: File,
            nativeLibraryDir: String,
            activeTurnipDriverId: String = ""
        ): File? {
            if (activeTurnipDriverId.isNotBlank()) {
                val selected = TurnipDriverManager.findDriverById(filesDir, activeTurnipDriverId)
                val selectedIcd = selected?.icdJsonPath?.let { File(it) }
                if (selectedIcd != null && selectedIcd.isFile) {
                    return selectedIcd
                }
                val customDriverDir = File(File(filesDir, TurnipDriverManager.GPU_DRIVERS_DIR_NAME), activeTurnipDriverId)
                findTurnipIcdInDirectory(customDriverDir)?.let { return it }
                val vkDriverDir = File(File(filesDir, "drivers"), activeTurnipDriverId)
                findTurnipIcdInDirectory(vkDriverDir)?.let { return it }
            }
            val installedCustom = TurnipDriverManager.listCustomDrivers(filesDir)
                .map { File(it.icdJsonPath) }
                .firstOrNull { it.isFile }
            if (installedCustom != null) {
                return installedCustom
            }
            val customDriversRoot = File(filesDir, TurnipDriverManager.GPU_DRIVERS_DIR_NAME)
            if (customDriversRoot.isDirectory) {
                customDriversRoot.listFiles { f -> f.isDirectory }
                    ?.sortedByDescending { it.lastModified() }
                    ?.forEach { dir ->
                        findTurnipIcdInDirectory(dir)?.let { return it }
                    }
            }
            val vkDriversRoot = File(filesDir, "drivers")
            if (vkDriversRoot.isDirectory) {
                vkDriversRoot.listFiles { f -> f.isDirectory }
                    ?.sortedByDescending { it.lastModified() }
                    ?.forEach { dir ->
                        findTurnipIcdInDirectory(dir)?.let { return it }
                    }
            }
            val gpuDriverSlots = listOf(
                File(filesDir, "gpu_drivers/slots/adrenotools_x11_wsi"),
                File(filesDir, "gpu_drivers/slots/bionic_wayland_kgsl"),
                File(filesDir, "gpu_drivers/slots/glibc_linux_icd"),
                File(filesDir, "wine_turnip_a8xx"),
                File(filesDir, "wine_turnip_vk")
            )
            gpuDriverSlots.forEach { slotDir ->
                findTurnipIcdInDirectory(slotDir)?.let { return it }
            }
            val candidateFiles = listOf(
                File(filesDir, "vmvga_vk_icd/freedreno_icd.json"),
                File(filesDir, "vulkan_drivers/freedreno_icd.json"),
                File(filesDir, "vulkan_drivers/freedreno_icd.aarch64.json"),
                File(nativeLibraryDir, "freedreno_icd.json"),
                File(nativeLibraryDir, "freedreno_icd.aarch64.json")
            )
            candidateFiles.firstOrNull { it.isFile }?.let { return it }

            val bundledFreedrenoSo = File(nativeLibraryDir, "libvulkan_freedreno.so")
            if (bundledFreedrenoSo.isFile) {
                ensureIcdJsonForTurnipSo(File(filesDir, "vmvga_vk_icd"), bundledFreedrenoSo)?.let { return it }
            }
            return null
        }

        /**
         * Stages an isolated per-session directory containing `libvulkan.so -> libvulkan_loader_generic.so`
         * so `dlopen("libvulkan.so")` in `libqemu-system-x86_64-vmvga.so` loads the Khronos Vulkan loader
         * (which honors `VK_ICD_FILENAMES`) ONLY during VMVGA Turnip fallback without affecting any other VM.
         */
        fun stageVmvgaTurnipVulkanLoaderDir(vmSessionDir: File, nativeLibraryDir: String): File? {
            val genericLoader = File(nativeLibraryDir, "libvulkan_loader_generic.so")
            if (!genericLoader.isFile) return null
            val loaderDir = File(vmSessionDir, "vmvga_vk_loader").apply { mkdirs() }
            val linkFile = File(loaderDir, "libvulkan.so")
            return runCatching {
                if (linkFile.exists() || java.nio.file.Files.isSymbolicLink(linkFile.toPath())) {
                    linkFile.delete()
                }
                java.nio.file.Files.createSymbolicLink(linkFile.toPath(), genericLoader.toPath())
                loaderDir
            }.getOrNull()
        }

        data class TurnipIcdCapabilities(
            val icdFile: File,
            val libraryPath: String,
            val hasEntryPoints: Boolean,
            val hasKhrSurface: Boolean,
            val hasAndroidSurface: Boolean,
            val hasAndroidAhb: Boolean,
            val hasIcdGetInstanceProcAddr: Boolean = false,
            val hasIcdNegotiateVersion: Boolean = false,
            val hasAndroidHalMarkers: Boolean = false,
            val isRealElfBinary: Boolean = false,
            val driverKind: TurnipDriverKind = TurnipDriverKind.INCOMPATIBLE
        ) {
            val isAdrenoToolsHalCandidate: Boolean
                get() = hasEntryPoints && hasKhrSurface &&
                    (hasAndroidSurface || hasAndroidAhb || hasAndroidHalMarkers)

            val isKhronosIcdV5Candidate: Boolean
                get() = hasIcdGetInstanceProcAddr && hasKhrSurface &&
                    (hasIcdNegotiateVersion || !isRealElfBinary)

            val supportsSurface: Boolean
                get() = driverKind != TurnipDriverKind.INCOMPATIBLE

            fun formatExtensionSummary(): String =
                "kind=${driverKind.name}, " +
                    "VK_KHR_surface=${if (hasKhrSurface) "yes" else "no"}, " +
                    "VK_KHR_android_surface=${if (hasAndroidSurface) "yes" else "no"}, " +
                    "VK_ANDROID_external_memory_android_hardware_buffer=${if (hasAndroidAhb) "yes" else "no"}"
        }

        data class VmvgaVulkanAttemptConfig(
            val cleanEnv: MutableMap<String, String>,
            val usingTurnipFallback: Boolean,
            val loaderDir: File?,
            val diagnosticSummary: String,
            val turnipIcdCapabilities: TurnipIcdCapabilities? = null,
            val loaderBackend: TurnipLoaderBackend = TurnipLoaderBackend.NONE
        )

        private const val SNAP_ADRENOTOOLS_VK_SHIM_SO = "libsnap_adrenotools_vk.so"

        private val SNAP_ADRENOTOOLS_ENV_KEYS = listOf(
            "SNAPVM_ADRENOTOOLS_DRIVER_DIR",
            "SNAPVM_ADRENOTOOLS_DRIVER_NAME",
            "SNAPVM_ADRENOTOOLS_HOOK_DIR",
            "SNAPVM_ADRENOTOOLS_TMP_DIR",
            "SNAPVM_ADRENOTOOLS_TURBO"
        )

        private fun ensureTrailingSlash(path: String): String =
            if (path.endsWith("/")) path else "$path/"

        internal fun hasAdrenoToolsShimStack(nativeLibraryDir: String): Boolean {
            if (nativeLibraryDir.isBlank()) return false
            val dir = File(nativeLibraryDir)
            if (!dir.isDirectory) return false
            return listOf(
                SNAP_ADRENOTOOLS_VK_SHIM_SO,
                "libadrenotools.so",
                "libhook_impl.so",
                "libmain_hook.so"
            ).all { File(dir, it).isFile }
        }

        /**
         * Inspects a Turnip/Freedreno ICD manifest and its referenced `.so` binary to classify
         * whether it is an Android HAL / AdrenoTools driver (`ANDROID_HAL_ADRENOTOOLS`, routed
         * through `libsnap_adrenotools_vk.so` for Android WSI + 3D-AHB) or a desktop Khronos v5
         * ICD (`KHRONOS_ICD_V5`, requiring `vk_icdNegotiateLoaderICDInterfaceVersion` +
         * `vk_icdGetInstanceProcAddr`).
         */
        fun inspectTurnipIcdCapabilities(icdFile: File): TurnipIcdCapabilities? {
            if (!icdFile.isFile) return null
            val text = runCatching { icdFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            // Parse via JSONObject first so Android JSONObject.toString() escaped slashes ("\/data\/...")
            // are properly unescaped; fall back to unescaped regex if JSONObject is unavailable/malformed.
            val rawPathFromJson = runCatching {
                org.json.JSONObject(text)
                    .optJSONObject("ICD")
                    ?.optString("library_path", "")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }.getOrNull()
            val rawPath = rawPathFromJson ?: Regex("\"library_path\"\\s*:\\s*\"([^\"]+)\"")
                .find(text)
                ?.groupValues
                ?.getOrNull(1)
                ?.replace("\\/", "/")
                ?.replace("\\\\", "\\")
                ?.trim()
                ?: return null
            if (rawPath.isEmpty()) return null
            val libFile = File(rawPath).let { candidate ->
                if (candidate.isAbsolute) candidate else File(icdFile.parentFile ?: File("."), rawPath)
            }
            if (!libFile.isFile || libFile.length() < 16L) return null
            return runCatching {
                val bytes = libFile.readBytes()
                val isRealElf = bytes.size >= 64 &&
                    bytes[0] == 0x7F.toByte() &&
                    bytes[1] == 'E'.code.toByte() &&
                    bytes[2] == 'L'.code.toByte() &&
                    bytes[3] == 'F'.code.toByte()
                val content = bytes.toString(Charsets.ISO_8859_1)
                val hasIcdGipa = content.contains("vk_icdGetInstanceProcAddr")
                val hasVkGipa = content.contains("vkGetInstanceProcAddr")
                val hasEntryPoints = hasIcdGipa || hasVkGipa
                val hasIcdNegotiate = content.contains("vk_icdNegotiateLoaderICDInterfaceVersion")
                val hasKhrSurface = content.contains("VK_KHR_surface")
                val hasAndroidSurface = content.contains("VK_KHR_android_surface")
                val hasAndroidAhb = content.contains("VK_ANDROID_external_memory_android_hardware_buffer")
                val lowerName = libFile.name.lowercase(Locale.US)
                val hasAndroidHalMarkers = lowerName.startsWith("vulkan.") ||
                    content.contains("HMI\u0000") ||
                    content.contains("libnativewindow.so") ||
                    content.contains("libhardware.so") ||
                    content.contains("libandroid.so") ||
                    content.contains("android_get_application_target_sdk_version")

                val isHal = hasEntryPoints && hasKhrSurface &&
                    (hasAndroidSurface || hasAndroidAhb || hasAndroidHalMarkers)
                val isKhronosV5 = hasIcdGipa && hasKhrSurface && (hasIcdNegotiate || !isRealElf)
                val kind = when {
                    isHal -> TurnipDriverKind.ANDROID_HAL_ADRENOTOOLS
                    isKhronosV5 -> TurnipDriverKind.KHRONOS_ICD_V5
                    else -> TurnipDriverKind.INCOMPATIBLE
                }
                TurnipIcdCapabilities(
                    icdFile = icdFile,
                    libraryPath = libFile.absolutePath,
                    hasEntryPoints = hasEntryPoints,
                    hasKhrSurface = hasKhrSurface,
                    hasAndroidSurface = hasAndroidSurface,
                    hasAndroidAhb = hasAndroidAhb,
                    hasIcdGetInstanceProcAddr = hasIcdGipa,
                    hasIcdNegotiateVersion = hasIcdNegotiate,
                    hasAndroidHalMarkers = hasAndroidHalMarkers,
                    isRealElfBinary = isRealElf,
                    driverKind = kind
                )
            }.getOrNull()
        }

        internal fun describeTurnipIcdFailure(
            icdFile: File?,
            caps: TurnipIcdCapabilities?,
            cleanEnvIcd: String?,
            isAdrenoHost: Boolean = true,
            hasAdrenoToolsStack: Boolean = false,
            hasGenericLoader: Boolean = false
        ): String = when {
            icdFile == null ->
                "no Turnip ICD JSON or libvulkan_freedreno.so staged in drivers/custom_gpu_drivers/gpu_drivers/jniLibs"
            caps == null ->
                "ICD ${icdFile.name} references missing or unreadable library_path"
            !caps.hasEntryPoints ->
                "${File(caps.libraryPath).name} missing vk_icdGetInstanceProcAddr/vkGetInstanceProcAddr"
            !caps.hasKhrSurface ->
                "${File(caps.libraryPath).name} missing VK_KHR_surface (${caps.formatExtensionSummary()})"
            caps.isAdrenoToolsHalCandidate && !isAdrenoHost && !caps.isKhronosIcdV5Candidate ->
                "${File(caps.libraryPath).name} is an Android Adreno HAL driver (non-Adreno host and missing Khronos v5 vk_icdNegotiateLoaderICDInterfaceVersion)"
            caps.isAdrenoToolsHalCandidate && !hasAdrenoToolsStack && !caps.isKhronosIcdV5Candidate ->
                "${File(caps.libraryPath).name} is an Android HAL driver requiring $SNAP_ADRENOTOOLS_VK_SHIM_SO/libadrenotools.so and lacks Khronos v5 vk_icdNegotiateLoaderICDInterfaceVersion"
            !caps.isAdrenoToolsHalCandidate && !caps.isKhronosIcdV5Candidate ->
                "${File(caps.libraryPath).name} missing Khronos v5 vk_icdNegotiateLoaderICDInterfaceVersion + vk_icdGetInstanceProcAddr (${caps.formatExtensionSummary()})"
            caps.isKhronosIcdV5Candidate && !hasGenericLoader ->
                "Khronos ICD ${File(caps.libraryPath).name} ready but libvulkan_loader_generic.so missing in nativeLibraryDir"
            cleanEnvIcd.isNullOrBlank() ->
                "ICD path ${icdFile.absolutePath} blocked by EngineModeRouter path policy"
            else -> "unknown"
        }

        /**
         * Verifies that a Turnip/Freedreno ICD manifest points to an existing `.so` library that
         * qualifies as either an Android HAL AdrenoTools driver or a Khronos v5 ICD with
         * `VK_KHR_surface`, preventing Attempt 2 from loading an incompatible headless-only ICD.
         */
        fun verifyTurnipIcdSupportsSurface(icdFile: File): Boolean =
            inspectTurnipIcdCapabilities(icdFile)?.supportsSurface == true

        /**
         * Builds the isolated VMVGA QEMU environment enforcing strict Vulkan loader priority:
         * - **Attempt 1 (`useVmvgaTurnipIcdFallback == false`):** ALWAYS leaves `VK_ICD_FILENAMES`
         *   and `VK_DRIVER_FILES` unset and NEVER prepends `vmvga_vk_loader` to `LD_LIBRARY_PATH`
         *   (even if `useCustomTurnipDriver` or `vulkanIcdMode=ADRENO_TURNIP` is set on the VM),
         *   so `dlopen("libvulkan.so")` hits Android's `/system/lib64/libvulkan.so` first.
         * - **Attempt 2 (`useVmvgaTurnipIcdFallback == true`):** ONLY engages Turnip/Freedreno ICD
         *   + `vmvga_vk_loader` if the resolved ICD library passes [verifyTurnipIcdSupportsSurface].
         * - Always sets `DXVK_LOG_LEVEL=warn` (unless explicitly overridden) strictly for VMVGA
         *   while non-VMVGA QEMU VMs keep `EngineModeRouter` stripping `DXVK_*`.
         */
        /**
         * Resolves the accurate active GPU mode label for the `Env:` diagnostic banner so VMVGA
         * launches report `AERO_VGPU9`/`AERO_VGPU10`/`AERO_VGPU11`/`VMVGA_DXVK` instead of a stale
         * `VIRGL_OPENGL_ES` value left over from a previous VirtIO-GL configuration.
         */
        private val snapQgeSupportCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

        /**
         * Returns true only if [binaryFile] actually embeds the SnapQGE bridge (`SNAPVM_QGE_SOCK`),
         * avoiding a 4.5s socket timeout and false Auto-Heal quirk on stock QEMU binaries.
         */
        internal fun binarySupportsSnapQge(binaryFile: File): Boolean {
            if (!binaryFile.isFile) return false
            val cacheKey = "${binaryFile.absolutePath}:${binaryFile.length()}:${binaryFile.lastModified()}"
            snapQgeSupportCache[cacheKey]?.let { return it }
            val marker = "SNAPVM_QGE_SOCK".toByteArray(Charsets.US_ASCII)
            var found = false
            runCatching {
                val buf = ByteArray(64 * 1024)
                var carry = 0
                binaryFile.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buf, carry, buf.size - carry)
                        if (read <= 0) break
                        val total = carry + read
                        outer@ for (i in 0..(total - marker.size)) {
                            if (buf[i] != marker[0]) continue
                            for (j in 1 until marker.size) {
                                if (buf[i + j] != marker[j]) continue@outer
                            }
                            found = true
                            break
                        }
                        if (found) break
                        carry = (marker.size - 1).coerceAtMost(total)
                        System.arraycopy(buf, total - carry, buf, 0, carry)
                    }
                }
            }
            snapQgeSupportCache[cacheKey] = found
            return found
        }

        fun resolveLoggedGpuModeLabel(
            effectiveVm: VirtualMachineEntity,
            commandArgs: List<String>,
            usesVmvgaSideBySideBinary: Boolean
        ): String {
            if (!usesVmvgaSideBySideBinary) {
                val vgaArgIdx = commandArgs.indexOf("-vga")
                val vgaArgVal = if (vgaArgIdx >= 0 && vgaArgIdx + 1 < commandArgs.size) {
                    commandArgs[vgaArgIdx + 1].trim()
                } else {
                    ""
                }
                if (effectiveVm.vgaCard.equals("std", ignoreCase = true) ||
                    vgaArgVal.equals("std", ignoreCase = true)
                ) {
                    return "STANDARD_2D"
                }
                return effectiveVm.gpuAccelMode
            }
            val vgpuArg = commandArgs.firstOrNull { it.startsWith("vmvga.vgpu=") }
                ?.substringAfter("vmvga.vgpu=")
                ?.trim()
                ?.toIntOrNull()
            return if (vgpuArg != null && vgpuArg > 0) {
                "AERO_VGPU$vgpuArg"
            } else {
                "VMVGA_DXVK"
            }
        }

        private val VMVGA_BLOCKED_VIRGL_ENV_PREFIXES = listOf(
            "VIRGL_",
            "MESA_GL",
            "MESA_GLES",
            "MESA_LOADER_",
            "EGL_"
        )

        private val VMVGA_BLOCKED_VIRGL_ENV_KEYS = setOf(
            "VIRGL_RENDER_SERVER_PATH",
            "GALLIUM_DRIVER",
            "LIBGL_ALWAYS_SOFTWARE"
        )

        fun buildVmvgaAttemptEnvironment(
            nativeLibraryDir: String,
            cacheDir: File,
            vmSessionDir: File,
            filesDir: File,
            extraEnv: Map<String, String> = emptyMap(),
            useVmvgaTurnipIcdFallback: Boolean = false,
            disableGlAndSdlFallback: Boolean = false,
            activeTurnipDriverId: String = "",
            enableTurnipSysmemFallback: Boolean = false,
            forceSyncReadback: Boolean = false,
            enableD3d9AhbPresent: Boolean = false,
            isAdrenoHost: Boolean = true
        ): VmvgaVulkanAttemptConfig {
            val vmvgaExtra = linkedMapOf<String, String>()
            extraEnv.forEach { (k, v) ->
                val upper = k.uppercase()
                val isVirglOnlyVar = upper in VMVGA_BLOCKED_VIRGL_ENV_KEYS ||
                    VMVGA_BLOCKED_VIRGL_ENV_PREFIXES.any { upper.startsWith(it) }
                if (!isVirglOnlyVar && EngineModeRouter.isAllowedQemuEnvEntry(k, v)) {
                    vmvgaExtra[k] = v
                }
            }
            val requestedDxvkLogLevel = extraEnv["DXVK_LOG_LEVEL"]
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.matches(Regex("[a-zA-Z0-9_-]+")) }
                ?: "warn"
            val requestedDxvkLogPath = extraEnv["DXVK_LOG_PATH"]
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "none"
            val applyVmvgaDxvkEnv: (MutableMap<String, String>) -> Unit = { envMap ->
                VMVGA_BLOCKED_VIRGL_ENV_KEYS.forEach { envMap.remove(it) }
                envMap.keys.toList().forEach { key ->
                    val upper = key.uppercase()
                    if (VMVGA_BLOCKED_VIRGL_ENV_PREFIXES.any { upper.startsWith(it) }) {
                        envMap.remove(key)
                    }
                }
                envMap["DXVK_LOG_LEVEL"] = requestedDxvkLogLevel
                envMap["DXVK_LOG_PATH"] = requestedDxvkLogPath
                envMap.putIfAbsent("DXVK_STATE_CACHE", "1")
                envMap.remove("DXVK_ASYNC")
                if (forceSyncReadback) {
                    envMap["SNAPVM_VMVGA_FORCE_SYNC_RB"] = "1"
                    envMap["SNAPVM_FORCE_SYNC_READBACK"] = "1"
                }
                val qgeAhbDisabled = envMap["SNAPVM_QGE_AHB"] == "0"
                val qgeSockMissing = envMap["SNAPVM_QGE_SOCK"].isNullOrBlank()
                if (enableD3d9AhbPresent && !forceSyncReadback && !qgeAhbDisabled && !qgeSockMissing) {
                    envMap["SNAPVM_VMVGA_D3D9_AHB_PRESENT"] = "1"
                    envMap["DXVK_WSI_DRIVER"] = "SDL2"
                    envMap.putIfAbsent("DXVK_CONFIG", "d3d9.maxFrameLatency = 2; d3d9.presentInterval = 0")
                } else {
                    envMap.remove("SNAPVM_VMVGA_D3D9_AHB_PRESENT")
                    envMap["DXVK_WSI_DRIVER"] = "HEADLESS"
                }
                listOf("DXVK_STATE_CACHE_PATH", "DXVK_SHADER_CACHE_PATH").forEach { key ->
                    val candidate = extraEnv[key]?.trim()
                    if (!candidate.isNullOrEmpty() &&
                        !candidate.lowercase().contains("wine_rootfs") &&
                        !candidate.lowercase().contains("bionic_arm64_sysroot")
                    ) {
                        val dir = File(candidate).apply { runCatching { mkdirs() } }
                        if (dir.isDirectory && dir.canWrite()) {
                            envMap[key] = dir.absolutePath
                        }
                    }
                }
                if (envMap["DXVK_STATE_CACHE_PATH"].isNullOrBlank()) {
                    val persistentDxvkCacheDir = File(filesDir, "dxvk_state_cache").apply { runCatching { mkdirs() } }
                    val resolvedCacheDir = when {
                        persistentDxvkCacheDir.isDirectory && persistentDxvkCacheDir.canWrite() -> persistentDxvkCacheDir
                        else -> File(cacheDir, "dxvk_state_cache").apply { runCatching { mkdirs() } }
                            .takeIf { it.isDirectory && it.canWrite() }
                    }
                    if (resolvedCacheDir != null) {
                        envMap["DXVK_STATE_CACHE_PATH"] = resolvedCacheDir.absolutePath
                    }
                }
                val dxvkNativeCandidate = extraEnv["SNAPVM_DXVK_NATIVE_DIR"]?.trim()
                if (!dxvkNativeCandidate.isNullOrEmpty() &&
                    EngineModeRouter.isAllowedQemuEnvEntry("SNAPVM_DXVK_NATIVE_DIR", dxvkNativeCandidate)
                ) {
                    val dxvkDirFile = File(dxvkNativeCandidate)
                    if (dxvkDirFile.isDirectory) {
                        envMap["SNAPVM_DXVK_NATIVE_DIR"] = dxvkDirFile.absolutePath
                        val normalizedNative = runCatching { File(nativeLibraryDir).canonicalPath }
                            .getOrDefault(nativeLibraryDir.trim())
                        val normalizedDxvk = runCatching { dxvkDirFile.canonicalPath }
                            .getOrDefault(dxvkDirFile.absolutePath)
                        if (normalizedDxvk != normalizedNative) {
                            val currentLd = envMap["LD_LIBRARY_PATH"].orEmpty()
                            if (!currentLd.split(':').contains(dxvkDirFile.absolutePath)) {
                                envMap["LD_LIBRARY_PATH"] = listOf(dxvkDirFile.absolutePath, currentLd)
                                    .filter { it.isNotBlank() }
                                    .joinToString(":")
                            }
                        }
                    }
                }
            }

            if (!useVmvgaTurnipIcdFallback || disableGlAndSdlFallback) {
                val cleanEnv = EngineModeRouter.buildCleanQemuEnvironment(
                    nativeLibraryDir = nativeLibraryDir,
                    cacheDir = cacheDir,
                    filesDir = vmSessionDir,
                    extraEnv = vmvgaExtra,
                    vmvgaTurnipIcdJsonPath = null
                ).also(applyVmvgaDxvkEnv)
                cleanEnv.remove("SNAPVM_DXVK_VULKAN_LIB")
                cleanEnv.remove("TU_DEBUG")
                cleanEnv.remove("VK_LOADER_DEBUG")
                SNAP_ADRENOTOOLS_ENV_KEYS.forEach { cleanEnv.remove(it) }
                val cacheDiag = "DXVK_STATE_CACHE=${cleanEnv["DXVK_STATE_CACHE"] ?: "0"}, DXVK_STATE_CACHE_PATH=${cleanEnv["DXVK_STATE_CACHE_PATH"] ?: "UNWRITABLE"}"
                return VmvgaVulkanAttemptConfig(
                    cleanEnv = cleanEnv,
                    usingTurnipFallback = false,
                    loaderDir = null,
                    diagnosticSummary = "[VMVGA-VULKAN] Attempt 1: using Android system /system/lib64/libvulkan.so (VK_ICD_FILENAMES unset, vmvga_vk_loader disabled, $cacheDiag, DXVK_LOG_LEVEL=${cleanEnv["DXVK_LOG_LEVEL"]}, DXVK_LOG_PATH=${cleanEnv["DXVK_LOG_PATH"]})",
                    loaderBackend = TurnipLoaderBackend.NONE
                )
            }

            val turnipIcd = resolveVmvgaTurnipIcdJson(
                filesDir = filesDir,
                nativeLibraryDir = nativeLibraryDir,
                activeTurnipDriverId = activeTurnipDriverId
            )
            val turnipCaps = turnipIcd?.let { inspectTurnipIcdCapabilities(it) }
            val hasAdrenoToolsStack = hasAdrenoToolsShimStack(nativeLibraryDir)
            val hasGenericLoader = File(nativeLibraryDir, "libvulkan_loader_generic.so").isFile

            // Path 2: Route AdrenoTools / Android-HAL Turnip drivers on Adreno devices through our
            // 16 KB-aligned libsnap_adrenotools_vk.so shim (preserving VK_KHR_android_surface +
            // VK_ANDROID_external_memory_android_hardware_buffer for 3D-AHB).
            // CRITICAL recursion guard: NEVER stage a shadowing vmvga_vk_loader/libvulkan.so on
            // LD_LIBRARY_PATH so adrenotools_open_libvulkan() opens /system/lib64/libvulkan.so cleanly.
            if (isAdrenoHost && turnipCaps != null && turnipCaps.isAdrenoToolsHalCandidate && hasAdrenoToolsStack) {
                val driverSoFile = File(turnipCaps.libraryPath)
                val driverParentDir = driverSoFile.parentFile
                val driverPathAllowed = driverParentDir != null &&
                    EngineModeRouter.isAllowedQemuEnvEntry("SNAPVM_ADRENOTOOLS_DRIVER_DIR", driverParentDir.absolutePath)
                if (driverPathAllowed) {
                    val cleanEnv = EngineModeRouter.buildCleanQemuEnvironment(
                        nativeLibraryDir = nativeLibraryDir,
                        cacheDir = cacheDir,
                        filesDir = vmSessionDir,
                        extraEnv = vmvgaExtra,
                        vmvgaTurnipIcdJsonPath = null
                    ).also(applyVmvgaDxvkEnv)
                    cleanEnv.remove("VK_ICD_FILENAMES")
                    cleanEnv.remove("VK_DRIVER_FILES")
                    cleanEnv.remove("VK_LOADER_DEBUG")
                    val adrenoTmpDir = File(cacheDir, "adrenotools_tmp").apply { runCatching { mkdirs() } }
                    val shimFile = File(nativeLibraryDir, SNAP_ADRENOTOOLS_VK_SHIM_SO)
                    cleanEnv["SNAPVM_DXVK_VULKAN_LIB"] = shimFile.absolutePath
                    cleanEnv["SNAPVM_ADRENOTOOLS_DRIVER_DIR"] = ensureTrailingSlash(driverParentDir.absolutePath)
                    cleanEnv["SNAPVM_ADRENOTOOLS_DRIVER_NAME"] = driverSoFile.name
                    cleanEnv["SNAPVM_ADRENOTOOLS_HOOK_DIR"] = ensureTrailingSlash(nativeLibraryDir.trim())
                    cleanEnv["SNAPVM_ADRENOTOOLS_TMP_DIR"] = ensureTrailingSlash(adrenoTmpDir.absolutePath)
                    if (enableTurnipSysmemFallback) {
                        cleanEnv["TU_DEBUG"] = "sysmem"
                    } else {
                        cleanEnv.remove("TU_DEBUG")
                    }
                    val cacheDiag = "DXVK_STATE_CACHE=${cleanEnv["DXVK_STATE_CACHE"] ?: "0"}, DXVK_STATE_CACHE_PATH=${cleanEnv["DXVK_STATE_CACHE_PATH"] ?: "UNWRITABLE"}"
                    val extDiag = ", ${turnipCaps.formatExtensionSummary()}"
                    val sysmemDiag = if (enableTurnipSysmemFallback) ", TU_DEBUG=sysmem" else ""
                    return VmvgaVulkanAttemptConfig(
                        cleanEnv = cleanEnv,
                        usingTurnipFallback = true,
                        loaderDir = null,
                        diagnosticSummary = "[VMVGA-VULKAN] Attempt 2 (AdrenoTools Android-WSI HAL): driver=${driverSoFile.name}, SNAPVM_DXVK_VULKAN_LIB=${shimFile.absolutePath} (no vmvga_vk_loader shadowing)$extDiag$sysmemDiag, $cacheDiag, DXVK_LOG_LEVEL=${cleanEnv["DXVK_LOG_LEVEL"]}, DXVK_LOG_PATH=${cleanEnv["DXVK_LOG_PATH"]}",
                        turnipIcdCapabilities = turnipCaps,
                        loaderBackend = TurnipLoaderBackend.ADRENOTOOLS_SHIM
                    )
                }
            }

            // Path 1: Khronos v5 ICD fallback via libvulkan_loader_generic.so with driver-dir
            // LD_LIBRARY_PATH + VK_LOADER_DEBUG=error,warn,driver diagnostics.
            val khronosVerifiedIcd = turnipIcd?.takeIf { turnipCaps?.isKhronosIcdV5Candidate == true }
            val cleanEnv = EngineModeRouter.buildCleanQemuEnvironment(
                nativeLibraryDir = nativeLibraryDir,
                cacheDir = cacheDir,
                filesDir = vmSessionDir,
                extraEnv = vmvgaExtra,
                vmvgaTurnipIcdJsonPath = khronosVerifiedIcd?.absolutePath
            ).also(applyVmvgaDxvkEnv)
            SNAP_ADRENOTOOLS_ENV_KEYS.forEach { cleanEnv.remove(it) }
            val cacheDiag = "DXVK_STATE_CACHE=${cleanEnv["DXVK_STATE_CACHE"] ?: "0"}, DXVK_STATE_CACHE_PATH=${cleanEnv["DXVK_STATE_CACHE_PATH"] ?: "UNWRITABLE"}"
            if (khronosVerifiedIcd != null && turnipCaps != null && cleanEnv["VK_ICD_FILENAMES"] != null && hasGenericLoader) {
                val loaderDir = stageVmvgaTurnipVulkanLoaderDir(vmSessionDir, nativeLibraryDir)
                if (loaderDir != null) {
                    val driverParentDir = File(turnipCaps.libraryPath).parentFile?.absolutePath
                        ?.takeIf { it.isNotBlank() && EngineModeRouter.isAllowedQemuEnvEntry("LD_LIBRARY_PATH", it) }
                    val ldParts = linkedSetOf<String>()
                    ldParts.add(loaderDir.absolutePath)
                    cleanEnv["LD_LIBRARY_PATH"].orEmpty()
                        .split(':')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { ldParts.add(it) }
                    if (!driverParentDir.isNullOrBlank()) {
                        ldParts.add(driverParentDir)
                    }
                    cleanEnv["LD_LIBRARY_PATH"] = ldParts.joinToString(":")
                    val stagedVulkanSo = File(loaderDir, "libvulkan.so")
                    cleanEnv["SNAPVM_DXVK_VULKAN_LIB"] = stagedVulkanSo.absolutePath
                    cleanEnv["VK_LOADER_DEBUG"] = "error,warn,driver"
                } else {
                    cleanEnv.remove("SNAPVM_DXVK_VULKAN_LIB")
                    cleanEnv.remove("VK_LOADER_DEBUG")
                }
                if (enableTurnipSysmemFallback) {
                    cleanEnv["TU_DEBUG"] = "sysmem"
                } else {
                    cleanEnv.remove("TU_DEBUG")
                }
                val extDiag = ", ${turnipCaps.formatExtensionSummary()}"
                val sysmemDiag = if (enableTurnipSysmemFallback) ", TU_DEBUG=sysmem" else ""
                return VmvgaVulkanAttemptConfig(
                    cleanEnv = cleanEnv,
                    usingTurnipFallback = true,
                    loaderDir = loaderDir,
                    diagnosticSummary = "[VMVGA-VULKAN] Attempt 2 (Khronos ICD v5): verified Turnip/Freedreno ICD active for DXVK: VK_ICD_FILENAMES=${cleanEnv["VK_ICD_FILENAMES"]}" +
                        (if (loaderDir != null) " (Khronos loader=${loaderDir.name}, SNAPVM_DXVK_VULKAN_LIB=${cleanEnv["SNAPVM_DXVK_VULKAN_LIB"]}, VK_LOADER_DEBUG=error,warn,driver)" else "") +
                        "$extDiag$sysmemDiag, $cacheDiag, DXVK_LOG_LEVEL=${cleanEnv["DXVK_LOG_LEVEL"]}, DXVK_LOG_PATH=${cleanEnv["DXVK_LOG_PATH"]}",
                    turnipIcdCapabilities = turnipCaps,
                    loaderBackend = TurnipLoaderBackend.KHRONOS_GENERIC_LOADER
                )
            }
            val preCleanEnvIcd = cleanEnv["VK_ICD_FILENAMES"]
            cleanEnv.remove("VK_ICD_FILENAMES")
            cleanEnv.remove("VK_DRIVER_FILES")
            cleanEnv.remove("VK_LOADER_DEBUG")
            cleanEnv.remove("SNAPVM_DXVK_VULKAN_LIB")
            cleanEnv.remove("TU_DEBUG")
            SNAP_ADRENOTOOLS_ENV_KEYS.forEach { cleanEnv.remove(it) }
            val failureReason = describeTurnipIcdFailure(
                icdFile = turnipIcd,
                caps = turnipCaps,
                cleanEnvIcd = if (khronosVerifiedIcd != null) preCleanEnvIcd else null,
                isAdrenoHost = isAdrenoHost,
                hasAdrenoToolsStack = hasAdrenoToolsStack,
                hasGenericLoader = hasGenericLoader
            )
            return VmvgaVulkanAttemptConfig(
                cleanEnv = cleanEnv,
                usingTurnipFallback = false,
                loaderDir = null,
                diagnosticSummary = "[VMVGA-VULKAN] Attempt 2 Turnip ICD unavailable or incompatible — keeping Android system /system/lib64/libvulkan.so (reason=$failureReason, $cacheDiag, DXVK_LOG_LEVEL=${cleanEnv["DXVK_LOG_LEVEL"]}, DXVK_LOG_PATH=${cleanEnv["DXVK_LOG_PATH"]})",
                turnipIcdCapabilities = turnipCaps,
                loaderBackend = TurnipLoaderBackend.NONE
            )
        }

        const val BACKGROUND_BALLOON_DEBOUNCE_MS = 15_000L

        private val VGPU_ARG_REGEX = Regex("""vgpu=(\d+)""")
        private val binarySha256Cache = java.util.concurrent.ConcurrentHashMap<String, String>()

        data class BackgroundBalloonDecision(
            val shouldApply: Boolean,
            val targetMb: Int,
            val pressure: SnapResourceFocusEngine.MemoryPressureLevel,
            val reason: String
        )

        fun shouldPersistAhbQuirk(
            launchAhbEnabled: Boolean,
            alreadyRecorded: Boolean,
            currentMode: LiveDisplayPathMode
        ): Boolean = launchAhbEnabled &&
            !alreadyRecorded &&
            currentMode == LiveDisplayPathMode.AUTO_AHB_TO_MEMFD

        /**
         * Distinguishes genuine AHB/WSI/Vulkan presentation failures from early-boot Win7 WDDM
         * vGPU9 readback transitions (`zero_presents_and_zero_ahb` / `sustained_all_black` with
         * `lastVkResult=0` and `lastWsiRc=0`) so healthy D3D9+2D-memfd sessions do not permanently
         * poison the VM with an Auto-Heal AHB quirk.
         */
        fun isAhbOrWsiWatchdogFailure(line: String): Boolean {
            if (line.contains("recovered", ignoreCase = true)) return false
            val isEarlyBlackOrZeroPresent =
                line.contains("zero_presents_and_zero_ahb") ||
                    line.contains("sustained_all_black")
            if (!isEarlyBlackOrZeroPresent) return true
            val hasExplicitAhbError =
                line.contains("ahb_recv_handle_failed") ||
                    line.contains("unsupported_ahb_format") ||
                    line.contains("invalid_acquire_fence") ||
                    line.contains("surface_control_create_failed") ||
                    line.contains("surface_tx_create_failed")
            if (hasExplicitAhbError) return true
            val vkErr = Regex("""lastVkResult=(-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val wsiErr = Regex("""lastWsiRc=(-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            return vkErr != 0 || wsiErr != 0
        }

        fun shouldDemoteLiveDisplayPathOnWatchdog(
            line: String,
            currentMode: LiveDisplayPathMode
        ): Boolean = currentMode == LiveDisplayPathMode.AUTO_AHB_TO_MEMFD &&
            isAhbOrWsiWatchdogFailure(line)

        fun shouldRestoreAutoAhbOnLiveFrame(
            line: String,
            launchDisplayPath: LiveDisplayPathMode,
            currentMode: LiveDisplayPathMode
        ): Boolean = launchDisplayPath == LiveDisplayPathMode.AUTO_AHB_TO_MEMFD &&
            currentMode == LiveDisplayPathMode.MEMFD_2D_SAFE &&
            line.contains("[SNAPVM-QGE] Active frame path -> 3D-AHB-ZeroCopy")

        fun evaluateBackgroundBalloonShrink(
            isBackground: Boolean,
            ceilingMb: Int,
            memAvailableMb: Int,
            memTotalMb: Int,
            qgeAhbActive: Boolean = false
        ): BackgroundBalloonDecision {
            val clampedCeiling = QemuCommandBuilder.clampBalloonTargetMb(ceilingMb, ceilingMb)
            if (!isBackground) {
                return BackgroundBalloonDecision(
                    shouldApply = true,
                    targetMb = clampedCeiling,
                    pressure = SnapResourceFocusEngine.MemoryPressureLevel.HEALTHY,
                    reason = "foreground_restore"
                )
            }
            if (memTotalMb <= 0) {
                return BackgroundBalloonDecision(
                    shouldApply = false,
                    targetMb = clampedCeiling,
                    pressure = SnapResourceFocusEngine.MemoryPressureLevel.HEALTHY,
                    reason = "meminfo_unreadable"
                )
            }
            val eval = SnapResourceFocusEngine.evaluateOomShield(memAvailableMb, memTotalMb)
            return when {
                eval.pressure == SnapResourceFocusEngine.MemoryPressureLevel.HEALTHY -> {
                    BackgroundBalloonDecision(
                        shouldApply = false,
                        targetMb = clampedCeiling,
                        pressure = eval.pressure,
                        reason = "host_ram_healthy"
                    )
                }
                qgeAhbActive && eval.pressure != SnapResourceFocusEngine.MemoryPressureLevel.CRITICAL -> {
                    BackgroundBalloonDecision(
                        shouldApply = false,
                        targetMb = clampedCeiling,
                        pressure = eval.pressure,
                        reason = "qge_3d_ahb_active_defer_${eval.pressure.name.lowercase()}"
                    )
                }
                else -> {
                    val targetMb = QemuCommandBuilder.clampBalloonTargetMb(ceilingMb / 2, ceilingMb)
                    BackgroundBalloonDecision(
                        shouldApply = true,
                        targetMb = targetMb,
                        pressure = eval.pressure,
                        reason = "host_ram_pressure_${eval.pressure.name.lowercase()}"
                    )
                }
            }
        }

        fun shouldApplyOomShieldBalloonReclaim(
            memAvailableMb: Int,
            memTotalMb: Int,
            qgeAhbActive: Boolean
        ): Boolean {
            if (!qgeAhbActive || memTotalMb <= 0) return true
            val eval = SnapResourceFocusEngine.evaluateOomShield(memAvailableMb, memTotalMb)
            return eval.pressure == SnapResourceFocusEngine.MemoryPressureLevel.CRITICAL
        }

        fun extractVgpuGenFromArgs(commandArgs: List<String>): String {
            for (arg in commandArgs) {
                val match = VGPU_ARG_REGEX.find(arg)
                if (match != null) return match.groupValues[1]
            }
            return "none"
        }

        fun formatBuildFingerprintLine(
            appVersionName: String,
            appVersionCode: Int,
            binaryName: String,
            binarySizeBytes: Long,
            sha256Prefix12: String,
            hasQge: Boolean,
            vgpuGen: String,
            displayMode: LiveDisplayPathMode,
            ahbEnabled: Boolean
        ): String =
            "[SNAPVM-BUILD-FP] app=$appVersionName($appVersionCode) bin=$binaryName size=$binarySizeBytes sha256=$sha256Prefix12 hasQge=${if (hasQge) 1 else 0} vgpu=$vgpuGen display=${displayMode.storageKey} ahb=${if (ahbEnabled) 1 else 0}"

        fun computeCachedBinarySha256Prefix(file: File): String {
            if (!file.isFile || !file.canRead()) return "unreadable"
            val size = runCatching { file.length() }.getOrDefault(-1L)
            val mtime = runCatching { file.lastModified() }.getOrDefault(-1L)
            val cacheKey = "${file.absolutePath}:$size:$mtime"
            binarySha256Cache[cacheKey]?.let { return it }
            val digestHex = runCatching {
                val md = java.security.MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(64 * 1024)
                file.inputStream().use { ins ->
                    while (true) {
                        val read = ins.read(buf)
                        if (read <= 0) break
                        md.update(buf, 0, read)
                    }
                }
                md.digest().take(6).joinToString("") { "%02x".format(it) }
            }.getOrElse { err ->
                "err_${err.javaClass.simpleName}"
            }
            binarySha256Cache[cacheKey] = digestHex
            return digestHex
        }
    }
}

/**
 * Application-scoped runtime host holding the live QEMU process manager and VNC client
 * so active VMs continue running uninterrupted in the background even if MainActivity is paused,
 * moved to back, or recreated.
 */
object SnapVmRuntimeHost {
    private val runtimeExceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
        android.util.Log.e("SnapVmRuntimeHost", "Uncaught runtime coroutine error", throwable)
    }
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + runtimeExceptionHandler)

    @Volatile
    private var safHelper: SafStorageHelper? = null

    @Volatile
    private var processManager: QemuProcessManager? = null

    @Volatile
    private var secondaryProcessManager: QemuProcessManager? = null

    @Volatile
    private var wineProcessManager: WineContainerProcessManager? = null

    @Volatile
    private var vncClient: VncClient? = null

    @Volatile
    private var secondaryVncClient: VncClient? = null

    @Synchronized
    fun getSafHelper(context: Context): SafStorageHelper {
        return safHelper ?: SafStorageHelper(context.applicationContext).also { safHelper = it }
    }

    @Synchronized
    fun getProcessManager(context: Context): QemuProcessManager {
        return processManager ?: QemuProcessManager(
            context = context.applicationContext,
            safHelper = getSafHelper(context),
            scope = runtimeScope
        ).also { processManager = it }
    }

    @Synchronized
    fun getSecondaryProcessManager(context: Context): QemuProcessManager {
        return secondaryProcessManager ?: QemuProcessManager(
            context = context.applicationContext,
            safHelper = getSafHelper(context),
            scope = runtimeScope
        ).also { secondaryProcessManager = it }
    }

    @Synchronized
    fun getWineProcessManager(context: Context): WineContainerProcessManager {
        return wineProcessManager ?: WineContainerProcessManager(
            context = context.applicationContext,
            safHelper = getSafHelper(context),
            scope = runtimeScope
        ).also { wineProcessManager = it }
    }

    fun getProcessManagerForSlot(context: Context, slotIndex: Int): QemuProcessManager =
        if (slotIndex == 1) getSecondaryProcessManager(context) else getProcessManager(context)

    @Synchronized
    fun getVncClient(): VncClient {
        return vncClient ?: VncClient(runtimeScope).also { vncClient = it }
    }

    @Synchronized
    fun getSecondaryVncClient(): VncClient {
        return secondaryVncClient ?: VncClient(runtimeScope).also { secondaryVncClient = it }
    }

    fun getVncClientForSlot(slotIndex: Int): VncClient =
        if (slotIndex == 1) getSecondaryVncClient() else getVncClient()

    fun hasAvailableRamForDualVm(context: Context, requestedGuestRamMb: Int): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val availMb = (mi.availMem / (1024L * 1024L)).toInt()
            availMb >= requestedGuestRamMb + 512
        } catch (_: Exception) {
            true
        }
    }
}
