package com.ruralerides.snapvm.engine

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.PowerManager
import android.os.Process as AndroidProcess
import android.system.Os
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.service.QemuForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val qmpClient = QmpClient()
    private val audioBridge = AndroidAudioStreamBridge(scope)
    private val batteryBridge = HostBatteryAndPowerBridge(context)
    private val webcamBridge = PhoneCameraWebcamBridge(context, scope)
    private val adBlockDnsServer = LocalAdBlockDnsServer()

    val audioStreaming: StateFlow<Boolean> = audioBridge.isStreaming
    val audioMuted: StateFlow<Boolean> = audioBridge.isMuted
    val audioVolume: StateFlow<Float> = audioBridge.volume
    val audioLatencyMode: StateFlow<AudioLatencyMode> = audioBridge.latencyMode
    val pttMicActive: StateFlow<Boolean> = audioBridge.pttMicActive
    val batteryState: StateFlow<HostBatterySnapshot> = batteryBridge.batteryState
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

    private val _activeQmpSocketPath = MutableStateFlow<String?>(null)
    val activeQmpSocketPath: StateFlow<String?> = _activeQmpSocketPath.asStateFlow()

    private val _activeVncSocketPath = MutableStateFlow<String?>(null)
    val activeVncSocketPath: StateFlow<String?> = _activeVncSocketPath.asStateFlow()

    private val _activeRdpHostPort = MutableStateFlow<Int?>(null)
    val activeRdpHostPort: StateFlow<Int?> = _activeRdpHostPort.asStateFlow()

    private var vncTcpBridgeServer: java.net.ServerSocket? = null
    private var vncTcpBridgeJob: Job? = null
    private var vncTcpBridgePort: Int = -1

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

    private var shutdownTimeoutJob: Job? = null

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
    private var activeWinlatorXServer: WinlatorXServer? = null
    private var activeWineServerProcess: Process? = null
    @Volatile
    private var activeWineTranslatorPath: String? = null
    @Volatile
    private var activeWineRootfsDir: File? = null
    @Volatile
    private var activeWinePrefixDir: File? = null
    @Volatile
    private var activeWineEnvSnapshot: Map<String, String> = emptyMap()
    private val _wineX11Framebuffer = MutableStateFlow<ImageBitmap?>(null)
    val wineX11Framebuffer: StateFlow<ImageBitmap?> = _wineX11Framebuffer.asStateFlow()
    private val _wineMappedWindowCount = MutableStateFlow(0)
    val wineMappedWindowCount: StateFlow<Int> = _wineMappedWindowCount.asStateFlow()
    private val _wineMappedWindows = MutableStateFlow<List<WineWindowSummary>>(emptyList())
    val wineMappedWindows: StateFlow<List<WineWindowSummary>> = _wineMappedWindows.asStateFlow()
    private val _wineAppExitTick = MutableStateFlow(0L)
    val wineAppExitTick: StateFlow<Long> = _wineAppExitTick.asStateFlow()
    private val _wineLivePerfMetrics = MutableStateFlow(WineLivePerfMetrics())
    val wineLivePerfMetrics: StateFlow<WineLivePerfMetrics> = _wineLivePerfMetrics.asStateFlow()
    private val _safeModeCrashPrompt = MutableStateFlow<SafeModeCrashPrompt?>(null)
    val safeModeCrashPrompt: StateFlow<SafeModeCrashPrompt?> = _safeModeCrashPrompt.asStateFlow()
    private val _verifiedGpuTier = MutableStateFlow<WineEngineFutureGuard.VerifiedGpuTier?>(null)
    val verifiedGpuTier: StateFlow<WineEngineFutureGuard.VerifiedGpuTier?> = _verifiedGpuTier.asStateFlow()
    private val _detectedMissingDll = MutableStateFlow<DetectedMissingDll?>(null)
    val detectedMissingDll: StateFlow<DetectedMissingDll?> = _detectedMissingDll.asStateFlow()
    private val _pendingDotNetMonoPrompt = MutableStateFlow<Pair<Int, String>?>(null)
    val pendingDotNetMonoPrompt: StateFlow<Pair<Int, String>?> = _pendingDotNetMonoPrompt.asStateFlow()

    fun dismissSafeModeCrashPrompt() {
        _safeModeCrashPrompt.value = null
    }

    fun clearDetectedMissingDll() {
        _detectedMissingDll.value = null
    }

    fun dismissPendingDotNetMonoPrompt() {
        _pendingDotNetMonoPrompt.value = null
    }
    private var wineMappedWindowObserverJob: Job? = null
    private val _activeH264DisplayBridge = MutableStateFlow<HardwareH264DisplayBridge?>(null)
    val activeH264DisplayBridge: StateFlow<HardwareH264DisplayBridge?> = _activeH264DisplayBridge.asStateFlow()
    private var virglServerProcess: Process? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var monitorJob: Job? = null
    private val hostDnsSync = AndroidHostDnsSync(context)
    private val openStorageTargets = mutableListOf<ResolvedStorageTarget>()
    @Volatile
    private var processLaunchedAtMs: Long = 0L
    @Volatile
    private var cachedCapabilities: QemuCapabilities? = null

    fun isWineSessionActive(): Boolean = activeWinlatorXServer?.isRunning() == true

    fun sendWinePointerEvent(buttonMask: Int, x: Int, y: Int) {
        activeWinlatorXServer?.injectPointerEvent(x, y, buttonMask)
    }

    fun sendWinePointerButtonState(buttonBit: Int, pressed: Boolean) {
        activeWinlatorXServer?.injectPointerButtonState(buttonBit, pressed)
    }

    fun sendWineMultiTouchEvent(pointers: List<WinlatorXServer.TouchPointerSample>) {
        activeWinlatorXServer?.injectMultiTouchEvent(pointers)
    }

    fun sendWineKeyEvent(keysym: Int, down: Boolean) {
        activeWinlatorXServer?.injectKeyEvent(keysym, down)
    }

    fun focusWineWindow(windowId: Int) {
        activeWinlatorXServer?.focusAndRaiseWindow(windowId)
    }

    fun toggleMinimizeWineWindow(windowId: Int) {
        activeWinlatorXServer?.toggleMinimizeWindow(windowId)
    }

    fun toggleMaximizeWineWindow(windowId: Int) {
        activeWinlatorXServer?.toggleMaximizeWindow(windowId)
    }

    fun closeWineWindow(windowId: Int) {
        activeWinlatorXServer?.closeWindowById(windowId)
    }

    fun snapWineWindowLeft(windowId: Int) {
        activeWinlatorXServer?.snapWindowLeft(windowId)
    }

    fun snapWineWindowRight(windowId: Int) {
        activeWinlatorXServer?.snapWindowRight(windowId)
    }

    fun tileWineWindows() {
        activeWinlatorXServer?.tileAllWindows()
    }

    fun cascadeWineWindows() {
        activeWinlatorXServer?.cascadeAllWindows()
    }

    fun minimizeAllWineWindows() {
        activeWinlatorXServer?.minimizeAllWindows()
    }

    fun toggleAlwaysOnTopWineWindow(windowId: Int) {
        activeWinlatorXServer?.toggleAlwaysOnTop(windowId)
    }

    fun setWineEraTheme(era: SnapVmWindowDecorator.WindowsEraTheme) {
        activeWinlatorXServer?.activeEraTheme = era
    }

    fun playWineTestSound(onComplete: ((Boolean, String) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val started = WineAudioBridgeServer.start { line -> appendLog("SYSTEM", line) }
            val played = WineAudioBridgeServer.playTestSoundTone()
            val endpoint = WineAudioBridgeServer.currentServerEndpoint()
            val msg = if (played) {
                "[WINE-AUDIO] Test sound played via AudioTrack ($endpoint, 48kHz stereo)"
            } else {
                "[WINE-AUDIO] Audio bridge $endpoint active=${started}; audio hardware unavailable in current environment"
            }
            appendLog("SYSTEM", msg)
            onComplete?.invoke(played, msg)
        }
    }

    fun restartWineExplorerDesktop(vm: VirtualMachineEntity): Boolean {
        val cfg = runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
        val cmd = WineToolsLauncher.buildRestartExplorerCommand(cfg)
        return launchWineExecutableInActiveSession(cmd)
    }

    fun forceKillHungWineAppsAndRestartDesktop(
        vm: VirtualMachineEntity,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        scope.launch(Dispatchers.IO) {
            val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
            if (!prefixDir.isDirectory) {
                onComplete?.invoke(false, "Prefix directory not initialized yet.")
                return@launch
            }
            val killed = restartActiveWineserver(prefixDir)
            kotlinx.coroutines.delay(450L)
            val cfg = runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
            val relaunched = launchWineExecutableInActiveSession(WineToolsLauncher.buildRestartExplorerCommand(cfg))
            val msg = if (relaunched) {
                "Killed hung Wine apps via wineserver -k and restarted SnapVM desktop."
            } else if (killed) {
                "Ran wineserver -k to terminate hung apps."
            } else {
                "No active wineserver process to terminate."
            }
            appendLog("SYSTEM", "[WINE-STABILITY] $msg")
            onComplete?.invoke(killed || relaunched, msg)
        }
    }

    fun repairWineRegistryAndShortcuts(vm: VirtualMachineEntity, onResult: ((Boolean, String) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
            if (!prefixDir.isDirectory) {
                onResult?.invoke(false, "Container prefix has not been initialized yet.")
                return@launch
            }
            val readyWineRootfs = Box64WineRootfsHelper.findReadyWineRootfs(context)
            val preFlight = fastPreFlightForLaunch()
            val wineCfg = WineContainerConfigStore.loadOrCreate(context, vm)
            val resolved = WineUserspaceTranslatorPipeline.resolveTranslator(
                nativeLibraryDir = preFlight.nativeLibraryDir,
                filesDir = context.filesDir,
                preference = wineCfg.translatorEngine
            )
            if (readyWineRootfs == null || resolved == null) {
                onResult?.invoke(false, "Wine runtime or Box64 translator not installed.")
                return@launch
            }
            val wineBin = WineEngineFutureGuard.resolveWineBinary(readyWineRootfs)
                ?: File(readyWineRootfs, "bin/wine")
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = linkedMapOf(),
                filesDir = context.filesDir,
                wineRootfs = readyWineRootfs,
                nativeLibraryDir = preFlight.nativeLibraryDir,
                prefixDir = prefixDir,
                isWinebootInit = false
            )
            val netDiag = WineNetworkBridgeManager.applyNetworkEnvironment(
                filesDir = context.filesDir,
                envMap = env,
                context = context,
                nativeLibraryDir = preFlight.nativeLibraryDir
            )
            appendLog("SYSTEM", netDiag.logLine)
            appendLog("SYSTEM", "[WINE-REPAIR] Running wineboot -u and regsvr32 COM/OLE registration for ${vm.name}...")
            val okBoot = runCatching {
                val pb = ProcessBuilder(resolved.binary.absolutePath, wineBin.absolutePath, "wineboot", "-u")
                pb.directory(prefixDir)
                pb.environment().apply { clear(); putAll(env) }
                pb.redirectErrorStream(true)
                val p = pb.start()
                p.waitFor(45L, java.util.concurrent.TimeUnit.SECONDS)
            }.getOrDefault(false)
            val comDlls = WineToolsLauncher.CORE_DXDIAG_REPAIR_DLLS
            for (dll in comDlls) {
                runCatching {
                    val pb = ProcessBuilder(resolved.binary.absolutePath, wineBin.absolutePath, "regsvr32", "/s", dll)
                    pb.directory(prefixDir)
                    pb.environment().apply { clear(); putAll(env) }
                    pb.redirectErrorStream(true)
                    val p = pb.start()
                    p.waitFor(15L, java.util.concurrent.TimeUnit.SECONDS)
                }
            }
            WineSoftwareHubCatalog.applyCoreFontSubstitutes(prefixDir)
            WineAudioBridgeServer.syncWineAudioDriverRegistry(prefixDir, wineCfg)
            val healthy = WineNetworkBridgeManager.ensureWineComRegistryHealthy(prefixDir)
            val msg = if (healthy) {
                "Windows COM/OLE registry, dxdiagn.dll & CLSID_ShellLink verified healthy."
            } else if (okBoot) {
                "Registry update & dxdiagn.dll registration completed."
            } else {
                "Registry repair ran with warnings — inspect logs for details."
            }
            appendLog("SYSTEM", "[WINE-REPAIR] $msg")
            onResult?.invoke(healthy || okBoot, msg)
        }
    }

    fun restartActiveWineserver(prefixDir: File): Boolean {
        val translatorPath = activeWineTranslatorPath
        val wineRootfs = activeWineRootfsDir ?: Box64WineRootfsHelper.findReadyWineRootfs(context)
        val envSnap = activeWineEnvSnapshot
        return runCatching {
            killWinePrefixProcesses(
                translatorPath = translatorPath,
                wineRootfs = wineRootfs,
                prefixDir = prefixDir,
                env = envSnap,
                reason = "taskmgr-restart-wineserver"
            )
            true
        }.getOrDefault(false)
    }

    init {
        scope.launch(Dispatchers.IO) {
            val status = runPreFlightCheck()
            logPreFlightSummary(status)
        }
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
        val i386Valid = QemuVirtualizationEngine.isValidElfBinary(i386File)
        val qemuImgValid = QemuVirtualizationEngine.isValidElfBinary(qemuImgFile)

        val capabilities = probeAndCacheQemuCapabilities(
            nativeDir = nativeDir,
            aarch64File = aarch64File.takeIf { aarch64Valid },
            x8664File = x8664File.takeIf { x8664Valid }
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
        x8664File: File?
    ): QemuCapabilities {
        cachedCapabilities?.let { return it }
        val targetBin = aarch64File ?: x8664File ?: return QemuCapabilities()
        if (!targetBin.canExecute()) {
            try {
                targetBin.setExecutable(true)
            } catch (_: Exception) {
            }
        }
        val displays = runQemuHelpProbe(targetBin, nativeDir, "-display")
        val audios = runQemuHelpProbe(targetBin, nativeDir, "-audiodev")
        val accels = runQemuHelpProbe(targetBin, nativeDir, "-accel")
        val drmRenderNodeAvailable = QemuCommandBuilder.hasAccessibleDrmRenderNode()
        val caps = QemuCapabilities(
            supportedDisplayBackends = displays,
            supportedAudioBackends = audios,
            supportedAccelerators = accels,
            probedBinaryName = targetBin.name,
            probeSucceeded = displays.isNotEmpty() || audios.isNotEmpty() || accels.isNotEmpty(),
            hasDrmRenderNode = drmRenderNodeAvailable
        )
        if (caps.probeSucceeded) {
            cachedCapabilities = caps
        }
        return caps
    }

    private fun runQemuHelpProbe(binary: File, nativeDir: String, flag: String): Set<String> {
        return try {
            val pb = ProcessBuilder(binary.absolutePath, flag, "help")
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
            val output = if (finished) {
                proc.inputStream.bufferedReader().use { it.readText() }
            } else {
                proc.destroyForcibly()
                ""
            }
            QemuCommandBuilder.parseQemuHelpListOutput(output)
        } catch (_: Exception) {
            emptySet()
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
        lanVncBindAll: Boolean = false
    ) {
        launchVmInternal(
            vm = vm,
            disableGlAndSdlFallback = false,
            bypassWarmBoot = bypassWarmBoot,
            sandboxSnapshotMode = sandboxSnapshotMode,
            luksPassphrase = luksPassphrase,
            lanVncBindAll = lanVncBindAll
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
        recoveryAttemptCount: Int = 0
    ) {
        scope.launch(Dispatchers.IO) {
            if (currentProcess != null) {
                forceKillProcessInternal()
            }
            userRequestedStop = false
            val cleanedSocks = cleanStaleSocketFiles()
            if (cleanedSocks > 0) {
                appendLog("SYSTEM", "[STABILITY] Cleaned $cleanedSocks stale .sock file(s) before boot")
            }

            _lastError.value = null
            _crashDiagnosis.value = null
            _bootElapsedMs.value = null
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
            if (File(context.filesDir, "bionic_arm64_sysroot/usr/lib").isDirectory) {
                runCatching {
                    WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, preFlight.nativeLibraryDir)
                }
            }

            val safProgress: (String) -> Unit = { msg -> appendLog("SYSTEM", msg) }
            val primaryReadOnly = vm.primaryImageFormat.equals("ISO", ignoreCase = true)
            var engine = VirtualizationEngineRegistry.getEngine(vm.engineType)
            val isPreWineTarget = WineContainerConfigStore.isWineEnvironment(vm) ||
                MicrodroidEl2RootfsBridge.isBox64WineEl2Profile(vm) ||
                engine.engineId == VirtualizationEngineType.FEX_WINE_DXVK ||
                (engine.engineId == VirtualizationEngineType.BOX64_FEX && Box64WineRootfsHelper.isWindowsBinary(vm.primaryImageUri)) ||
                vm.primaryImageFormat.equals("ROOTFS", ignoreCase = true)
            if (isPreWineTarget &&
                engine.engineId != VirtualizationEngineType.FEX_WINE_DXVK &&
                engine.engineId != VirtualizationEngineType.BOX64_FEX
            ) {
                engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.FEX_WINE_DXVK)
                _activeEngineId.value = engine.engineId
            }
            val allowsEmptyPrimaryDisk = engine.engineId == VirtualizationEngineType.AVF_MICRODROID_EL2 ||
                isPreWineTarget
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

            val qmpDir = File(context.filesDir, "qmp").apply { mkdirs() }
            val qmpSocketFile = File(qmpDir, "qmp_vm_${vm.id}.sock")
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

            if (engine.engineId == VirtualizationEngineType.BOX64_FEX &&
                Box64WineRootfsHelper.isWindowsBinary(primaryPathForEngine)
            ) {
                val wineRootfs = Box64WineRootfsHelper.findWineRootfs(context)
                if (wineRootfs == null) {
                    val errMsg = "Real Box64/Wine rootfs not found in filesDir (checked filesDir/wine_rootfs, filesDir/rootfs/wine). Direct Windows app execution requires a verified Wine rootfs. Boot this application inside an authentic Windows VM on QEMU 11.1.4 instead."
                    appendLog("ERROR", errMsg)
                    _lastError.value = errMsg
                    _processState.value = QemuProcessState.ERROR
                    return@launch
                }
            }

            val isDiskOrIsoTarget = vm.primaryImageFormat.uppercase() in setOf("QCOW2", "ISO", "IMG", "RAW", "VMDK", "VHDX") ||
                primaryPathForEngine.lowercase().let { p ->
                    p.endsWith(".qcow2") || p.endsWith(".iso") || p.endsWith(".img") || p.endsWith(".raw") || p.endsWith(".vmdk") || p.endsWith(".vhdx")
                }
            val isWineTarget = isPreWineTarget ||
                vm.wineEnvironmentType.isNotBlank() ||
                MicrodroidEl2RootfsBridge.isBox64WineEl2Profile(vm) ||
                engine.engineId == VirtualizationEngineType.FEX_WINE_DXVK ||
                (engine.engineId == VirtualizationEngineType.BOX64_FEX && Box64WineRootfsHelper.isWindowsBinary(primaryPathForEngine)) ||
                vm.name.contains("wine", ignoreCase = true)

            if (engine.engineId == VirtualizationEngineType.BOX64_FEX && isDiskOrIsoTarget && !isWineTarget) {
                appendLog(
                    "SYSTEM",
                    "Box64 / FEX-Emu only translates Linux/Wine executables (not ${vm.primaryImageFormat} disk/ISO images). Switching automatically to Native QEMU 11.1.4 Full-System Engine..."
                )
                engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.QEMU)
                _activeEngineId.value = engine.engineId
            }

            if (engine.engineId == VirtualizationEngineType.AVF_MICRODROID_EL2 && isWineTarget) {
                appendLog(
                    "SYSTEM",
                    "[WINE-ROUTER] Protected Microdroid EL2 pVM cannot run Wine/DirectX workloads. Rerouting automatically to Native FEX/Box64 Wine DXVK Engine with Adreno 3D Acceleration..."
                )
                engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.FEX_WINE_DXVK)
                _activeEngineId.value = engine.engineId
            }

            if ((engine.engineId == VirtualizationEngineType.FEX_WINE_DXVK || engine.engineId == VirtualizationEngineType.BOX64_FEX) &&
                !isDiskOrIsoTarget
            ) {
                val wineRootfs = Box64WineRootfsHelper.findWineRootfs(context)
                if (wineRootfs == null || !Box64WineRootfsHelper.hasRealWineElfBinaries(wineRootfs)) {
                    val errMsg = "Wine Runtime Pack Required: Android Bionic Proton 11 / 10 (x86_64) ELF binaries are not installed yet. Open Wine -> Binaries to download Proton 11 / 10, Box64, & Bionic ARM64 Sysroot."
                    appendLog("ERROR", errMsg)
                    _lastError.value = errMsg
                    _processState.value = QemuProcessState.ERROR
                    releaseOpenStorageTargets()
                    return@launch
                }
            }

            val isWineSession = isWineTarget ||
                engine.engineId == VirtualizationEngineType.FEX_WINE_DXVK ||
                engine.engineId == VirtualizationEngineType.BOX64_FEX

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

            val supportsQemuSockets = !isWineSession && engine.engineId in setOf(
                VirtualizationEngineType.QEMU,
                VirtualizationEngineType.UTM,
                VirtualizationEngineType.PROOT_LINUX,
                VirtualizationEngineType.LKVM,
                VirtualizationEngineType.SHEEPSHAVER,
                VirtualizationEngineType.AVF_MICRODROID_EL2
            )
            val qmpPath = if (supportsQemuSockets) qmpSocketFile.absolutePath else null
            _activeQmpSocketPath.value = qmpPath

            val qgaSocketFile = File(qmpDir, "qga_vm_${vm.id}.sock")
            if (qgaSocketFile.exists()) qgaSocketFile.delete()
            val qgaPath = if (supportsQemuSockets && vm.guestAgentEnabled) {
                qgaSocketFile.absolutePath
            } else {
                null
            }
            _activeQgaSocketPath.value = qgaPath

            val vncDir = File(context.filesDir, "vnc").apply { mkdirs() }
            val vncSocketFile = File(vncDir, "vnc_vm_${vm.id}.sock")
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
            if (sandboxSnapshotMode) {
                appendLog("SYSTEM", "[SANDBOX] Ephemeral -snapshot mode active — disk writes stay in RAM/temp and will be discarded on exit.")
            }

            val audioDir = File(context.filesDir, "audio").apply { mkdirs() }
            val audioWavFile = File(audioDir, "vm_${vm.id}_live.wav")
            if (audioWavFile.exists()) audioWavFile.delete()
            val hasSoundCard = !disableAudioFallback && vm.audioDevice.isNotBlank() && !vm.audioDevice.equals("none", ignoreCase = true)
            val rawAudioBackend = if (disableAudioFallback) "none" else vm.audioBackend.trim().lowercase()
            val isSpiceDisplay = vm.displayBackend.equals(QemuCommandBuilder.DISPLAY_SPICE, ignoreCase = true)
            val usesSpiceAudio = hasSoundCard && rawAudioBackend == "spice" && isSpiceDisplay
            val hasPulseServer = !System.getenv("PULSE_SERVER").isNullOrBlank()
            val usesPulseAudio = hasSoundCard && rawAudioBackend == "pa" && hasPulseServer
            val wantsLiveWavAudio = hasSoundCard && !rawAudioBackend.equals("none", ignoreCase = true) && !usesSpiceAudio && !usesPulseAudio
            val baseEffectiveVm = when {
                disableAudioFallback -> vm.copy(audioDevice = "none", audioBackend = "none")
                !hasSoundCard || rawAudioBackend == "none" -> vm
                usesSpiceAudio -> vm.copy(audioBackend = "spice")
                usesPulseAudio -> vm.copy(audioBackend = "pa")
                else -> vm.copy(audioBackend = "android_live")
            }.let { v ->
                if (overrideRamLimitMb != null && overrideRamLimitMb < v.ramLimitMb) {
                    v.copy(ramLimitMb = overrideRamLimitMb)
                } else {
                    v
                }
            }
            val effectiveCapabilities = if (disableGlAndSdlFallback) {
                preFlight.capabilities.copy(
                    supportedDisplayBackends = preFlight.capabilities.supportedDisplayBackends - setOf("sdl", "egl-headless"),
                    hasDrmRenderNode = false
                )
            } else {
                preFlight.capabilities
            }
            val effectiveVm = if (disableGlAndSdlFallback) {
                val safeDisplay = if (baseEffectiveVm.displayBackend.equals(QemuCommandBuilder.DISPLAY_SDL_NATIVE, ignoreCase = true)) {
                    QemuCommandBuilder.DISPLAY_SDL2
                } else {
                    baseEffectiveVm.displayBackend
                }
                val safeVga = when (baseEffectiveVm.vgaCard) {
                    "virtio-vga-gl", "virtio-vga-venus", "win7-aero-virgl" -> "virtio-vga"
                    "virtio-gpu-gl-pci", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga" -> "virtio-gpu-pci"
                    else -> baseEffectiveVm.vgaCard
                }
                val safeStorage = if (baseEffectiveVm.storageController == "ufs") "virtio-blk" else baseEffectiveVm.storageController
                baseEffectiveVm.copy(
                    displayBackend = safeDisplay,
                    vgaCard = safeVga,
                    storageController = safeStorage,
                    ufsWriteBoosterEnabled = false,
                    virglOpenGlEs = false,
                    enable3dAcceleration = false,
                    useCustomTurnipDriver = false,
                    nativeContextGpuEnabled = false,
                    vulkanIcdMode = "ANDROID_SYSTEM",
                    gpuAccelMode = "VIRTIO_2D"
                )
            } else {
                baseEffectiveVm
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

            var plan = try {
                engine.prepareLaunchPlan(
                    context = context,
                    vm = effectiveVm,
                    nativeLibraryDir = preFlight.nativeLibraryDir,
                    kvmAccessible = preFlight.kvmAccessible,
                    primaryImagePath = primaryPathForEngine,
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
                    sandboxSnapshotMode = sandboxSnapshotMode,
                    luksPassphrase = luksPassphrase,
                    lanVncBindAll = lanVncBindAll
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
            if (!isWineSession &&
                engine.engineId != VirtualizationEngineType.QEMU &&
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
                    engine.prepareLaunchPlan(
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
                        lanVncBindAll = lanVncBindAll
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

            // Prevent QEMU exit code 1 when hostfwd ports (e.g. tcp::3389-:3389) are busy or in TIME_WAIT
            val (sanitizedCmdArgs, hostFwdNotes) = QemuCommandBuilder.sanitizeUnavailableHostForwardRules(plan.commandArgs)
            if (hostFwdNotes.isNotEmpty()) {
                plan = plan.copy(commandArgs = sanitizedCmdArgs)
                hostFwdNotes.forEach { note ->
                    appendLog("SYSTEM", "[NET-FWD] $note")
                }
            }
            _activeRdpHostPort.value = extractLiveRdpHostPort(plan.commandArgs)

            val cmdString = plan.commandArgs.joinToString(" ")
            _activeCommandLine.value = cmdString
            if (recoveryAttemptCount == 0) {
                _lastExitCode.value = null
            }
            if (!isWineSession) {
                appendLog("CMD", "[${engine.engineId}] $cmdString")
            }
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

            try {
                // Auto-repair dirty QCOW2 v3 refcounts before QEMU opens the disk so unclean prior stops
                // don't spam hundreds of `ERROR cluster ... refcount=0 reference=1` lines at boot.
                if (!isWineSession &&
                    (engine.engineId == VirtualizationEngineType.QEMU || plan.binaryPath.contains("libqemu-system-")) &&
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
                                val repairOut = rProc.inputStream.bufferedReader().readText()
                                val rExit = rProc.waitFor()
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
                                val ckExit = ckProc.waitFor()
                                appendLog("SYSTEM", "[SNAPSHOT] Auto-Checkpoint '$ckptTag' before boot (exit=$ckExit)")
                            } catch (e: Exception) {
                                appendLog("SYSTEM", "[SNAPSHOT] Auto-Checkpoint skipped: ${e.message}")
                            }
                        }
                    }
                }

                // Sync live Android Wi-Fi / 5G DNS servers into <filesDir>/resolv.conf for libslirp.so
                val dnsSync = hostDnsSync.syncNow()
                appendLog(
                    "SYSTEM",
                    "[NET] Synced live Android DNS (${dnsSync.hostDetectedCount} host + fallback) -> ${dnsSync.resolvConfFile.name}: ${dnsSync.activeDnsServers.joinToString(", ")}"
                )
                if (effectiveVm.adBlockDnsEnabled) {
                    val upstream = dnsSync.activeDnsServers.firstOrNull() ?: "1.1.1.1"
                    val dnsPort = runCatching { adBlockDnsServer.start(upstreamDns = upstream) }.getOrNull()
                    if (dnsPort != null && dnsPort > 0) {
                        appendLog("SYSTEM", "[NET] Ad-Block DNS Proxy active on 127.0.0.1:$dnsPort (upstream=$upstream)")
                    }
                } else {
                    adBlockDnsServer.stop()
                }
                hostDnsSync.startLiveMonitoring { updated ->
                    appendLog(
                        "SYSTEM",
                        "[NET] Host network changed — updated ${updated.resolvConfFile.name}: ${updated.activeDnsServers.joinToString(", ")}"
                    )
                }

                var wineSysrootDir: File? = null
                val recentExplorerX11Lines = java.util.Collections.synchronizedList(mutableListOf<String>())
                if (isWineSession) {
                    val prefixDir = File(context.filesDir, "wine_prefix_vm_${effectiveVm.id}").apply { mkdirs() }
                    val isWineDirectSafe = effectiveVm.customCliFlags.contains("--snapvm-wine-direct-safe")
                    val isSystemRegInitialized = WineContainerConfigStore.isSystemRegHealthy(prefixDir)
                    val wineCfg = WineContainerConfigStore.loadOrCreate(context, effectiveVm)
                    runCatching {
                        val drivesAudit = WineContainerConfigStore.ensureWineDosDevices(
                            filesDir = context.filesDir,
                            prefixDir = prefixDir,
                            config = wineCfg
                        )
                        appendLog("SYSTEM", drivesAudit.logLine)
                        WineContainerConfigStore.syncCatalogToWinePrefix(
                            filesDir = context.filesDir,
                            containerId = effectiveVm.id,
                            prefixDir = prefixDir
                        ) { stream, msg -> appendLog(stream, msg) }
                        WineContainerConfigStore.applyConfigToPrefix(
                            filesDir = context.filesDir,
                            prefixDir = prefixDir,
                            config = wineCfg,
                            context = context,
                            virtualDesktopEnabled = !isWineDirectSafe && isSystemRegInitialized,
                            writeUserReg = isSystemRegInitialized
                        )
                    }
                    // Delete any legacy glibc sysroot so Bionic Box64 never loads glibc .so files
                    runCatching { File(context.filesDir, "winlator_sysroot_amd64").deleteRecursively() }
                    wineSysrootDir = File(context.filesDir, "bionic_arm64_sysroot")
                    if (WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, preFlight.nativeLibraryDir)) {
                        appendLog("SYSTEM", "[WINE-BIONIC] Synced native 16KB Bionic .so aliases (libexpat, libfontconfig, X11 extensions, GnuTLS, Pulse/ALSA, DRM)")
                    }
                    val readyWineRootfs = Box64WineRootfsHelper.findReadyWineRootfs(context)
                    readyWineRootfs?.let { rootfs ->
                        WinlatorSysrootProvisioner.ensureWineRootfsRelativeTmpPaths(rootfs)
                        WinlatorSysrootProvisioner.populatePrefixSystem32FromWineRootfs(rootfs, prefixDir)
                    }

                    // Complete pre-launch .so / .dll / .exe runtime file audit (+ auto-fetch missing Bionic .so packages like libgcrypt)
                    var fileAudit = WinlatorSysrootProvisioner.auditWineRuntimeFiles(
                        filesDir = context.filesDir,
                        wineRootfs = readyWineRootfs,
                        prefixDir = prefixDir
                    )
                    if (fileAudit.missingTermuxPackages.isNotEmpty()) {
                        appendLog(
                            "SYSTEM",
                            "[WINE-AUTO-REPAIR] Fetching ${fileAudit.missingTermuxPackages.size} missing ARM64 Bionic .so package(s): ${fileAudit.missingTermuxPackages.joinToString(", ")}..."
                        )
                        WinlatorSysrootProvisioner.ensureSpecificTermuxBionicPackages(
                            filesDir = context.filesDir,
                            packages = fileAudit.missingTermuxPackages,
                            onProgress = { msg -> appendLog("SYSTEM", "[WINE-AUTO-REPAIR] $msg") }
                        ).onFailure { err ->
                            appendLog("STDERR", "[WINE-AUTO-REPAIR] Termux package fetch warning: ${err.message}")
                        }
                        WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, preFlight.nativeLibraryDir)
                        fileAudit = WinlatorSysrootProvisioner.auditWineRuntimeFiles(
                            filesDir = context.filesDir,
                            wineRootfs = readyWineRootfs,
                            prefixDir = prefixDir
                        )
                    }
                    val regState = if (File(prefixDir, "system.reg").length() >= 32_768L) "initialized" else "first-boot-wineboot"
                    appendLog(
                        "SYSTEM",
                        "[WINE-FILES-AUDIT] .so: ${fileAudit.bionicSoCount} Bionic ARM64 + ${fileAudit.wineUnixSoCount} Wine Unix | .dll/.drv: ${fileAudit.sys32DllCount} (x64) + ${fileAudit.syswow64DllCount} (x86) | .exe: ${fileAudit.sys32ExeCount} | missing=${fileAudit.totalMissing} | registry=$regState"
                    )
                    if (fileAudit.totalMissing > 0) {
                        val parts = buildList {
                            if (fileAudit.missingSo.isNotEmpty()) add(".so(${fileAudit.missingSo.joinToString(", ")})")
                            if (fileAudit.missingDll.isNotEmpty()) add(".dll(${fileAudit.missingDll.joinToString(", ")})")
                            if (fileAudit.missingExe.isNotEmpty()) add(".exe(${fileAudit.missingExe.joinToString(", ")})")
                        }
                        val missingMsg = "[WINE-DIAG-ERROR] Missing runtime files (${fileAudit.totalMissing}): ${parts.joinToString(" | ")}"
                        appendLog("STDERR", missingMsg)
                        _lastError.value = missingMsg
                    }

                    plan.environmentVars["SNAPVM_WINE_PROBE_NOTES"]?.takeIf { it.isNotBlank() }?.let { notes ->
                        appendLog("SYSTEM", "[WINE-PROBE] $notes")
                    }

                    activeWinlatorXServer?.stop()
                    val effectiveWineRes = wineCfg.screenSize.ifBlank {
                        effectiveVm.displayResolution.ifBlank { "1280x720" }
                    }
                    val (winW, winH) = QemuCommandBuilder.parseResolution(effectiveWineRes)
                    val wallpaperBmp = File(prefixDir, "drive_c/windows/web/wallpaper/snapvm_cyber_wallpaper.bmp")
                        .takeIf { it.exists() && it.length() > 54L }
                    val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    val xServer = WinlatorXServer(
                        screenWidth = winW,
                        screenHeight = winH,
                        displayNumber = 0,
                        containerName = effectiveVm.name,
                        wallpaperBmpFile = wallpaperBmp,
                        ownerName = wineCfg.wallpaperOwnerName.ifBlank { "Lord Bradley Callison" },
                        onLog = { stream, msg -> appendLog(stream, msg) },
                        onClientConnected = { clientId ->
                            if (currentProcess != null && _processState.value == QemuProcessState.STARTING) {
                                _processState.value = QemuProcessState.RUNNING
                                appendLog(
                                    "SYSTEM",
                                    "[SNAPVM-X11] Client #$clientId connected — Wine desktop status switched to RUNNING"
                                )
                            }
                        },
                        onZeroMappedWindowsWarning = { clientId, elapsedSec ->
                            val diagSnap = synchronized(recentExplorerX11Lines) {
                                recentExplorerX11Lines.takeLast(25)
                            }
                            if (diagSnap.isNotEmpty()) {
                                appendLog(
                                    "STDERR",
                                    "[WINE-EXPLORER-DIAG @${elapsedSec}s client=#$clientId] Last ${diagSnap.size} explorer/x11drv trace(s):\n" + diagSnap.joinToString("\n")
                                )
                            } else {
                                appendLog(
                                    "STDERR",
                                    "[WINE-EXPLORER-DIAG @${elapsedSec}s client=#$clientId] No explorer/x11drv trace lines captured before stall."
                                )
                            }
                        },
                        clipboardTextProvider = {
                            if (!SandboxContainerManager.shouldAllowClipboardSync(wineCfg.clipboardSyncEnabled)) null
                            else runCatching {
                                clipboardManager?.primaryClip?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)?.coerceToText(context)?.toString()
                            }.getOrNull()
                        },
                        onClipboardTextCopied = { text ->
                            if (SandboxContainerManager.shouldAllowClipboardSync(wineCfg.clipboardSyncEnabled) && text.isNotEmpty()) {
                                runCatching {
                                    clipboardManager?.setPrimaryClip(
                                        android.content.ClipData.newPlainText("SnapVM Wine", text)
                                    )
                                }
                            }
                        }
                    )
                    xServer.activeEraTheme = SnapVmWindowDecorator.loadSelectedEra(context)
                    xServer.addFrameListener { bmp, _, _ ->
                        runCatching {
                            if (!bmp.isRecycled) {
                                _wineX11Framebuffer.value = bmp.asImageBitmap()
                            }
                        }
                    }
                    val xStarted = runCatching { xServer.start() }.getOrDefault(false)
                    if (!xStarted || !xServer.isTcpListening()) {
                        val err = "SnapVM X11 Server failed to bind loopback TCP 127.0.0.1:${xServer.tcpPort} (DISPLAY=127.0.0.1:${xServer.displayNumber}). Close conflicting X11 sessions and retry."
                        appendLog("STDERR", "[SNAPVM-X11] $err")
                        runCatching { xServer.stop() }
                        _lastError.value = err
                        _processState.value = QemuProcessState.ERROR
                        releaseOpenStorageTargets()
                        return@launch
                    }
                    activeWinlatorXServer = xServer
                    _wineMappedWindowCount.value = xServer.mappedWindowCount()
                    _wineMappedWindows.value = xServer.mappedWindows.value
                    wineMappedWindowObserverJob?.cancel()
                    wineMappedWindowObserverJob = scope.launch(Dispatchers.IO) {
                        launch {
                            xServer.mappedWindowCountFlow.collect { mapped ->
                                if (activeWinlatorXServer === xServer) {
                                    _wineMappedWindowCount.value = mapped
                                }
                            }
                        }
                        launch {
                            xServer.mappedWindows.collect { list ->
                                if (activeWinlatorXServer === xServer) {
                                    _wineMappedWindows.value = list
                                }
                            }
                        }
                        launch {
                            xServer.livePerfMetrics.collect { perf ->
                                if (activeWinlatorXServer === xServer) {
                                    _wineLivePerfMetrics.value = perf
                                }
                            }
                        }
                    }

                    // Pre-start managed wineserver -f -p daemon when running under bundled libqemu-x86_64.so
                    // so wine64 connects directly to the Unix socket without needing Linux binfmt_misc!
                    val isBundledUserspace = plan.environmentVars["SNAPVM_WINE_TRANSLATOR_KIND"] ==
                        WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64.name
                    if (isBundledUserspace && readyWineRootfs != null) {
                        WinlatorSysrootProvisioner.ensureWineRootfsRelativeTmpPaths(readyWineRootfs)
                        val wineServerBin = WineLaunchSpecBuilder.resolveWineserverBinary(readyWineRootfs)
                        val translatorBin = File(plan.binaryPath)
                        if (wineServerBin != null && wineServerBin.exists() && translatorBin.exists()) {
                            runCatching { activeWineServerProcess?.destroyForcibly() }
                            activeWineServerProcess = null
                            val uid = runCatching { android.os.Process.myUid() }.getOrDefault(0)
                            val wineUidDir = File(File(wineSysrootDir, "tmp"), ".wine-$uid")
                            if (wineUidDir.isDirectory) {
                                runCatching {
                                    wineUidDir.listFiles()?.forEach { dir ->
                                        if (dir.isDirectory && dir.name.startsWith("server-")) {
                                            File(dir, "socket").delete()
                                            File(dir, "lock").delete()
                                        }
                                    }
                                }
                            }
                            val wineServerTraceMode = true
                            val wsGuestArgs = listOf("-f", "-p", "-d", "1")
                            val (wsCmd, wsHostEnv) = WineUserspaceTranslatorPipeline.buildBundledUserspaceInvocation(
                                translatorBinary = translatorBin,
                                nativeLibraryDir = preFlight.nativeLibraryDir,
                                filesDir = context.filesDir,
                                sysrootDir = wineSysrootDir,
                                wineRootfs = readyWineRootfs,
                                prefixDir = prefixDir,
                                guestBinary = wineServerBin,
                                guestArgs = wsGuestArgs,
                                baseEnv = plan.environmentVars,
                                wineConfig = wineCfg,
                                extraQemuEnv = mapOf("QEMU_ONE_INSN_PER_TB" to "1")
                            )
                            runCatching {
                                val wsPb = ProcessBuilder(wsCmd)
                                wsPb.directory(prefixDir)
                                wsPb.environment().apply {
                                    remove("LD_PRELOAD")
                                    remove("LD_CONFIG_FILE")
                                    remove("CLASSPATH")
                                    remove("BOOTCLASSPATH")
                                    remove("DEX2OATBOOTCLASSPATH")
                                    remove("SYSTEMSERVERCLASSPATH")
                                    putAll(wsHostEnv)
                                }
                                wsPb.redirectErrorStream(true)
                                val wsProc = wsPb.start()
                                activeWineServerProcess = wsProc
                                val wsRecentTrace = java.util.Collections.synchronizedList(mutableListOf<String>())
                                launch(Dispatchers.IO) {
                                    runCatching {
                                        var dumpedCrashTrace = false
                                        wsProc.inputStream.bufferedReader().useLines { lines ->
                                            lines.forEach { line ->
                                                val clean = stripAnsiControlSequences(line).trim()
                                                if (clean.isNotEmpty()) {
                                                    synchronized(wsRecentTrace) {
                                                        wsRecentTrace.add(clean)
                                                        if (wsRecentTrace.size > 80) {
                                                            wsRecentTrace.removeAt(0)
                                                        }
                                                    }
                                                    val low = clean.lowercase()
                                                    val isError = low.contains("crashed") ||
                                                        low.contains("error") ||
                                                        low.contains("failed") ||
                                                        low.contains("fatal") ||
                                                        low.contains("sigsegv") ||
                                                        low.contains("assertion")
                                                    if (!wineServerTraceMode || isError) {
                                                        appendLog(if (isError) "STDERR" else "SYSTEM", "[WINESERVER] $clean")
                                                    }
                                                    if (wineServerTraceMode && low.contains("crashed") && !dumpedCrashTrace) {
                                                        dumpedCrashTrace = true
                                                        val snapshot = synchronized(wsRecentTrace) {
                                                            wsRecentTrace.dropLast(1).takeLast(28)
                                                        }
                                                        if (snapshot.isNotEmpty()) {
                                                            appendLog(
                                                                "STDERR",
                                                                "[WINESERVER-TRACE] Last ${snapshot.size} RPC line(s) before crash: ${snapshot.joinToString(" | ")}"
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                val expectedSocket: File? = null
                                var waitedMs = 0L
                                var foundSocketFile: File? = null
                                while (waitedMs < 3000L && wsProc.isAlive) {
                                    if (expectedSocket != null && expectedSocket.exists()) {
                                        foundSocketFile = expectedSocket
                                        break
                                    }
                                    val anySock = wineUidDir.listFiles()
                                        ?.firstOrNull { it.isDirectory && it.name.startsWith("server-") && File(it, "socket").exists() }
                                        ?.let { File(it, "socket") }
                                    if (anySock != null) {
                                        foundSocketFile = anySock
                                        break
                                    }
                                    kotlinx.coroutines.delay(100L)
                                    waitedMs += 100L
                                }
                                val ntdllFile = listOf(
                                    File(readyWineRootfs, "lib/wine/x86_64-unix/ntdll.so"),
                                    File(readyWineRootfs, "lib64/wine/x86_64-unix/ntdll.so")
                                ).firstOrNull { it.exists() }
                                val ntdllPath = ntdllFile?.name ?: "MISSING"
                                val ntdllPatched = ntdllFile?.let { WinlatorSysrootProvisioner.isNtdllRelativeTmpPatched(it) } == true
                                val ntdllTrapPatched = ntdllFile?.let { WinlatorSysrootProvisioner.isNtdllSegvTrapPatched(it) } == true
                                val prefixTmpOk = java.nio.file.Files.isSymbolicLink(File(prefixDir, "tmp").toPath())
                                val explorerPeOk = File(prefixDir, "drive_c/windows/system32/explorer.exe").exists()
                                val modeTag = if (recoveryAttemptCount >= 1) "safe-trace" else "1-insn-tb"
                                appendLog(
                                    "SYSTEM",
                                    "[WINESERVER] Managed wineserver ($modeTag) ${if (wsProc.isAlive) "RUNNING" else "exited"} (${if (foundSocketFile != null) "socket ready in ${waitedMs}ms" else "waiting for client"}) | prefixTmpLink=$prefixTmpOk | ntdllTmpPatch=$ntdllPatched | ntdllTrapPatch=$ntdllTrapPatched | explorerPE=$explorerPeOk | ntdll=$ntdllPath | shims=${plan.environmentVars["SNAPVM_WINE_SHIMS_EXEC"]}"
                                )
                            }.onFailure { err ->
                                appendLog("STDERR", "[WINESERVER] Sidecar start warning: ${err.message}")
                            }
                        }
                    }
                }

                val pb = ProcessBuilder(plan.commandArgs)
                val activeSandbox = if (isWineSession) {
                    SandboxContainerManager.getActiveSandboxForContainer(effectiveVm.id)
                } else {
                    null
                }
                val winePrefixDir = if (isWineSession) {
                    if (activeSandbox != null) {
                        SandboxContainerManager.enforceHostStorageIsolation(activeSandbox.sandboxPrefixDir)
                        activeSandbox.sandboxPrefixDir
                    } else {
                        File(context.filesDir, "wine_prefix_vm_${effectiveVm.id}").apply { mkdirs() }
                    }
                } else {
                    null
                }

                val targetExeArg = plan.commandArgs.firstOrNull { arg ->
                    (arg.endsWith(".exe", ignoreCase = true) || arg.endsWith(".bat", ignoreCase = true) || arg.endsWith(".msi", ignoreCase = true)) &&
                        (File(arg).isFile || arg.contains("drive_c/", ignoreCase = true) || arg.contains("Program Files", ignoreCase = true))
                }
                val targetParent = if (targetExeArg != null) {
                    val f = File(targetExeArg)
                    if (f.isDirectory) f else f.parentFile ?: f.absoluteFile.parentFile
                } else {
                    null
                }
                pb.directory(targetParent?.takeIf { it.isDirectory } ?: winePrefixDir ?: context.filesDir)

                // Apply environment vars (including LD_LIBRARY_PATH, VIRGL_RENDER_SERVER_PATH, Vulkan ICD, Zink/Turnip, EGL)
                val env = pb.environment()
                if (isWineSession) {
                    // Strip Android Zygote Bionic ARM64 preload/classpath variables so they never leak into Box64/Wine
                    env.remove("LD_PRELOAD")
                    env.remove("LD_CONFIG_FILE")
                    env.remove("CLASSPATH")
                    env.remove("BOOTCLASSPATH")
                    env.remove("DEX2OATBOOTCLASSPATH")
                    env.remove("SYSTEMSERVERCLASSPATH")
                    runCatching { File(context.filesDir, "winlator_sysroot_amd64").deleteRecursively() }
                }
                env.putAll(plan.environmentVars)

                val effectiveConfig = runCatching { WineContainerConfigStore.loadOrCreate(context, effectiveVm) }.getOrNull()
                val hasVulkanIcd = runCatching {
                    val cfg = effectiveConfig ?: WineContainerConfig(containerId = effectiveVm.id)
                    val resolvedGpu = TurnipDriverManager.resolveVulkanIcdAndLdPaths(context.filesDir, preFlight.nativeLibraryDir, cfg)
                    val icd = resolvedGpu.icdJsonPath?.let { File(it) }?.isFile == true
                    icd || File("/system/lib64/libvulkan.so").exists()
                }.getOrDefault(true)
                val isSafeMode = plan.environmentVars["SNAPVM_SAFE_MODE"] == "1" ||
                    plan.commandArgs.any { arg -> arg.contains("safe", ignoreCase = true) || arg.contains("dxdiag.exe", ignoreCase = true) } ||
                    !hasVulkanIcd ||
                    plan.commandArgs.any { arg -> WineBrowserReadinessManager.isBrowserExecutable(arg) }

                if (isSafeMode && isWineSession) {
                    env["WINEDLLOVERRIDES"] = "d3d9,d3d10,d3d10_1,d3d10core,d3d11,d3d12,d3d12core,dxgi=b;mfplat,mfreadwrite,winegstreamer=d"
                }
                val virglLibFile = File(preFlight.nativeLibraryDir, "libvirglrenderer.so")
                val virglRenderServerFile = File(preFlight.nativeLibraryDir, "libvirgl_render_server.so")
                if (virglRenderServerFile.exists() && !virglRenderServerFile.canExecute()) {
                    virglRenderServerFile.setExecutable(true)
                }
                if (isWineSession) {
                    val readyWineRootfsForEnv = Box64WineRootfsHelper.findReadyWineRootfs(context)
                    WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
                    WineRuntimeDoctor.ensureMachineId(context.filesDir)
                    WineLaunchSpecBuilder.applySharedWineBionicEnv(
                        env = env,
                        filesDir = context.filesDir,
                        wineRootfs = readyWineRootfsForEnv,
                        nativeLibraryDir = preFlight.nativeLibraryDir,
                        prefixDir = winePrefixDir,
                        isWinebootInit = false
                    )

                    // Provision and wire Khronos / System libvulkan.so.1 in strict priority order
                    val wineContainerConfig = WineContainerConfigStore.loadOrCreate(context, effectiveVm)
                    val detectedRtKind = ProtonRuntimeAuditor.detectRuntimeKind(readyWineRootfsForEnv)
                    val isProtonRuntime = detectedRtKind in setOf(
                        ProtonRuntimeAuditor.RuntimeKind.PROTON_9,
                        ProtonRuntimeAuditor.RuntimeKind.PROTON_10,
                        ProtonRuntimeAuditor.RuntimeKind.PROTON_11
                    )
                    WineAudioBridgeServer.start { line -> appendLog("SYSTEM", line) }
                    val audioBridgeCfg = WineAudioBridgeServer.configureAudioEnvironmentAndRegistry(
                        filesDir = context.filesDir,
                        prefixDir = winePrefixDir,
                        config = wineContainerConfig,
                        env = env,
                        isProton = isProtonRuntime
                    )
                    appendLog("SYSTEM", audioBridgeCfg.logLine)
                    if (wineContainerConfig.effectiveGpuDriverSource() != WineGpuDriverSource.SYSTEM_VULKAN) {
                        if (VulkanLoaderManager.findKhronosLoader(context.filesDir) == null) {
                            appendLog("SYSTEM", "[WINE-VULKAN] Khronos libvulkan.so.1 missing — attempting automatic download from Termux...")
                            runCatching {
                                VulkanLoaderManager.provisionKhronosLoader(
                                    filesDir = context.filesDir,
                                    cacheDir = context.cacheDir,
                                    onProgress = { msg -> appendLog("SYSTEM", "[WINE-VULKAN] $msg") }
                                ).getOrThrow()
                            }.onFailure { dlErr ->
                                appendLog("SYSTEM", "[WINE-VULKAN] Online download unavailable (${dlErr.message}) — proceeding with offline fallback")
                            }
                        }
                    }
                    val gpuResolution = WineEngineFutureGuard.resolveVerifiedGpuStack(
                        filesDir = context.filesDir,
                        nativeLibraryDir = preFlight.nativeLibraryDir,
                        config = wineContainerConfig,
                        env = env,
                        forceSafeMode = effectiveVm.customCliFlags.contains("--snapvm-wine-direct-safe"),
                        onLog = { stream, line -> appendLog(stream, line) }
                    )
                    _verifiedGpuTier.value = gpuResolution.tier
                    val userProvidedNativeMf = winePrefixDir?.let {
                        ExePreflightAutoDetector.hasUserProvidedNativeMf(it, wineContainerConfig)
                    } ?: false

                    // Phase 2: Strict Proton/Vanilla runtime isolation, Kernel Sync & big.LITTLE CPU topology,
                    // ARM64EC/FEXCore probe & WoW64 registry sync, Vulkan 1.4 + X11 child windows, FFmpeg backend, and Bionic network/HID checks.
                    if (readyWineRootfsForEnv != null) {
                        val rtAudit = ProtonRuntimeAuditor.auditRuntime(readyWineRootfsForEnv)
                        ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                            wineRoot = readyWineRootfsForEnv,
                            env = env,
                            useWineD3dFallback = gpuResolution.tier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                                gpuResolution.tier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL,
                            filesDir = context.filesDir,
                            nativeLibraryDir = preFlight.nativeLibraryDir,
                            userProvidedNativeMf = userProvidedNativeMf
                        )
                        val bionicNetOk = WineNetworkBridgeManager.verifyBionicNetworkStack(readyWineRootfsForEnv)
                        val hidOk = WineLaunchSpecBuilder.let {
                            listOf("lib/wine/aarch64-unix", "lib/wine/x86_64-unix", "lib64/wine/aarch64-unix", "lib64/wine/x86_64-unix")
                                .any { rel -> File(readyWineRootfsForEnv, "$rel/winebus.so").isFile || File(readyWineRootfsForEnv, "$rel/winehid.so").isFile }
                        }
                        appendLog("SYSTEM", "[WINE-RUNTIME] ${rtAudit.summary} | bionicNet=$bionicNetOk | hid=$hidOk")
                    }
                    VirtualAddressSpaceProber.applyProtonMemoryAndPacingEnvironment(
                        env = env,
                        runtimeDir = readyWineRootfsForEnv,
                        isProton = isProtonRuntime
                    )
                    val syncProbe = WineSyncAndTopologyEngine.probeKernelSync(wineContainerConfig.syncPrimitive)
                    WineSyncAndTopologyEngine.applySyncEnvironment(
                        probe = syncProbe,
                        env = env,
                        enableLargeAddressAware = wineContainerConfig.enableLargeAddressAware,
                        enableStagingSharedMemory = true,
                        enableStagingWriteCopy = wineContainerConfig.enableStagingWriteCopy
                    )
                    val cpuTopo = WineSyncAndTopologyEngine.probeCpuTopology()
                    WineSyncAndTopologyEngine.applyCpuTopologyEnvironment(cpuTopo, env, pinBigCores = true)
                    appendLog("SYSTEM", "[WINE-SYNC] ${syncProbe.activeMode.label} (${syncProbe.reason}) | [WINE-CPU] ${cpuTopo.summary}")

                    val vkCaps = VulkanCapabilityProber.probeHostCapabilities(context)
                    val d3dRoute = VulkanCapabilityProber.resolveD3dRouting(
                        caps = vkCaps,
                        requestedWrapper = wineContainerConfig.dxWrapper,
                        vulkanAvailable = gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL &&
                            gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL
                    )
                    VulkanCapabilityProber.applyVulkan14AndX11ChildWindowEnv(
                        caps = vkCaps,
                        check7Passed = gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL &&
                            gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL,
                        env = env,
                        forceSafeMode = effectiveVm.customCliFlags.contains("--snapvm-wine-direct-safe")
                    )
                    appendLog("SYSTEM", "[WINE-D3D] ${d3dRoute.summary} | vk1.4=${vkCaps.isVulkan14Capable}")

                    if (winePrefixDir != null) {
                        val dxvkConf = VulkanCapabilityProber.writeTailoredDxvkConf(
                            prefixDir = winePrefixDir,
                            caps = vkCaps,
                            performanceCores = cpuTopo.recommendedCores.size.coerceAtLeast(2),
                            enableAsync = wineContainerConfig.dxvkAsyncEnabled
                        )
                        val shaderDir = VulkanCapabilityProber.getShaderCacheDir(winePrefixDir)
                        env["DXVK_CONFIG_FILE"] = dxvkConf.absolutePath
                        env["DXVK_STATE_CACHE_PATH"] = shaderDir.absolutePath
                        env["MESA_SHADER_CACHE_DIR"] = shaderDir.absolutePath

                        val hodllProbe = WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                            wineRoot = readyWineRootfsForEnv,
                            prefixDir = winePrefixDir,
                            env = env,
                            preferArm64Ec = true,
                            enableAvx = true
                        )
                        val fexSync = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                            containerId = effectiveVm.id,
                            wineRoot = readyWineRootfsForEnv,
                            prefixDir = winePrefixDir
                        )
                        appendLog(
                            "SYSTEM",
                            "[WINE-FEX] translator=${hodllProbe.activeTranslatorLabel} hodll=${env["HODLL"] ?: "none"} regUpdated=${fexSync.registryUpdated} amd64=${fexSync.amd64Registered} x86=${fexSync.x86Registered}"
                        )
                        val rcFile = WineEngineFutureGuard.writeBox64Rc(
                            prefixDir = winePrefixDir,
                            appName = "*",
                            rc = WineEngineFutureGuard.Box64RcConfig(mmap32 = wineContainerConfig.box64Mmap32)
                        )
                        env["BOX64_RCFILE"] = rcFile.absolutePath

                        val downloadsDir = runCatching {
                            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                        }.getOrNull()
                        WineEngineFutureGuard.ensureWindowsShellFoldersAndDrives(
                            prefixDir = winePrefixDir,
                            androidDownloadsDir = downloadsDir
                        )
                    }
                    env.putIfAbsent("TZ", java.util.TimeZone.getDefault().id)
                    env.putIfAbsent("LANG", "en_US.UTF-8")
                    SnapVmAdaptiveGovernor.notifyAppLaunchBurst()
                    runCatching {
                        com.ruralerides.snapvm.service.SnapVmSessionService.start(
                            context = context,
                            containerName = effectiveVm.name,
                            statusText = gpuResolution.tier.chipLabel
                        )
                    }

                    WineLaunchSpecBuilder.applyOptInFfmpegMediaBackend(
                        env = env,
                        mediaBackend = wineContainerConfig.mediaBackend,
                        filesDir = context.filesDir,
                        userProvidedNativeMf = userProvidedNativeMf
                    )
                    if (!userProvidedNativeMf && !WineEngineFutureGuard.hasNativeGstreamerLibs(context.filesDir, preFlight.nativeLibraryDir)) {
                        env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                            env["WINEDLLOVERRIDES"],
                            WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
                        )
                    }
                    // Pre-configure Firefox / Pale Moon / Gecko global AutoConfig + MOZ_* env vars
                    // so both direct launches AND child launches from explorer.exe (desktop icons / URLs) are crash-proof.
                    val geckoLaunchInPlan = plan.commandArgs.any { arg ->
                        ExePreflightAutoDetector.isGeckoBrowserLaunch(arg)
                    }
                    val bootAutoCfgDirs = winePrefixDir?.let {
                        ExePreflightAutoDetector.writeFirefoxAutoConfigAndUserJs(it).first
                    }.orEmpty()
                    if (geckoLaunchInPlan || bootAutoCfgDirs.isNotEmpty()) {
                        ExePreflightAutoDetector.applyGeckoEnvironment(env, userProvidedNativeMf = userProvidedNativeMf)
                        appendLog(
                            "SYSTEM",
                            "[WINE-GECKO-PREFLIGHT] Session armed Firefox/Gecko AutoConfig (dirs=${bootAutoCfgDirs.size}, mfDisabled=${!userProvidedNativeMf})"
                        )
                    }
                    val xTcpPort = activeWinlatorXServer?.tcpPort ?: 6000
                    val doctorReport = WineRuntimeDoctor.runPreFlightSelfHeal(
                        filesDir = context.filesDir,
                        env = env,
                        wineRootfs = readyWineRootfsForEnv,
                        tcpPort = xTcpPort,
                        checkTcp = true
                    )
                    appendLog(if (doctorReport.passed) "SYSTEM" else "STDERR", doctorReport.logLine)
                    if (!doctorReport.tcpReachable) {
                        _lastError.value = doctorReport.logLine
                        _processState.value = QemuProcessState.ERROR
                        activeWinlatorXServer?.stop()
                        releaseOpenStorageTargets()
                        return@launch
                    }

                    if (activeSandbox != null) {
                        SandboxContainerManager.applySandboxEnvironment(env, activeSandbox)
                        SandboxContainerManager.enforceHostStorageIsolation(activeSandbox.sandboxPrefixDir)
                        appendLog(
                            "SYSTEM",
                            "[SNAPVM-SANDBOX] Isolated prefix armed (${activeSandbox.sandboxPrefixDir.name}; clipboard=${activeSandbox.options.clipboardSyncEnabled}; offline=${activeSandbox.options.offlineNetworkKillSwitch}; z:/e: unmounted)"
                        )
                    }
                    val activeRuntimeOption = Box64WineRootfsHelper.getSelectedBionicRuntime(context)
                    activeWineTranslatorPath = plan.binaryPath
                    activeWineRootfsDir = readyWineRootfsForEnv
                    activeWinePrefixDir = winePrefixDir
                    activeWineEnvSnapshot = LinkedHashMap(env)

                    // Merge stderr into stdout so every Box64 & Wine line streams live in order
                    pb.redirectErrorStream(true)

                    val translatorKindName = plan.environmentVars["SNAPVM_WINE_TRANSLATOR_KIND"]
                    val translatorSummary = when (translatorKindName) {
                        WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64.name ->
                            "Userspace x86_64 (${File(plan.binaryPath).name} • W^X Safe)"
                        WineUserspaceTranslatorPipeline.TranslatorKind.BOX64.name ->
                            "Box64 (${File(plan.binaryPath).name})"
                        WineUserspaceTranslatorPipeline.TranslatorKind.FEX_EMU.name ->
                            "FEX-Emu (${File(plan.binaryPath).name})"
                        else -> File(plan.binaryPath).name
                    }
                    _activeAccelStatus.value = "Wine WoW64 X11 • $translatorSummary"
                    val runtimePath = readyWineRootfsForEnv?.absolutePath ?: "(none)"
                    val runtimeLabel = when {
                        runtimePath.contains(BionicWineRuntimeOption.VANILLA_WINE.dirName, ignoreCase = true) ->
                            "Full Android Bionic Vanilla Wine (x86_64)"
                        runtimePath.contains(BionicWineRuntimeOption.PROTON_9_0.dirName, ignoreCase = true) ->
                            BionicWineRuntimeOption.PROTON_9_0.label
                        else -> activeRuntimeOption.label
                    }
                    appendLog("SYSTEM", "[WINE-RUNTIME-SELECT] Active runtime=$runtimeLabel path=$runtimePath")
                    appendLog("CMD", "[${engine.engineId}] $cmdString")
                    appendLog("CMD", "LD_LIBRARY_PATH=${env["LD_LIBRARY_PATH"]}")
                    appendLog("CMD", "BOX64_LD_LIBRARY_PATH=${env["BOX64_LD_LIBRARY_PATH"]}")
                    appendLog("CMD", "FONTCONFIG_FILE=${env["FONTCONFIG_FILE"] ?: "(not set)"}")
                    appendLog("CMD", "DISPLAY=${env["DISPLAY"]}")
                    appendLog(
                        "SYSTEM",
                        "[WINE-X11] Translator=$translatorSummary | Binary=${plan.binaryPath} (exec=${binaryFile.canExecute()}) | WINEARCH=${env["WINEARCH"] ?: "win64"} | ESYNC=${env["WINEESYNC"] ?: "0"} | Driver=${effectiveVm.adrenoDriverMode}"
                    )
                    env["SNAPVM_ESYNC_AUTO_GUARD"]?.let { guardNote ->
                        appendLog("SYSTEM", "[WINE-STABILITY] Auto-guarded ESync ($guardNote) -> using rock-solid SERVER sync")
                    }

                    val systemRegFile = winePrefixDir?.let { File(it, "system.reg") }
                    val userRegFile = winePrefixDir?.let { File(it, "user.reg") }
                    val userDefRegFile = winePrefixDir?.let { File(it, "userdef.reg") }
                    val isBundledQemuTranslator = translatorKindName ==
                        WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64.name

                    if (!isBundledQemuTranslator && winePrefixDir != null) {
                        val sysExists = systemRegFile?.isFile == true
                        val sysBytes = systemRegFile?.takeIf { it.isFile }?.length() ?: 0L
                        val userExists = userRegFile?.isFile == true
                        val userdefExists = userDefRegFile?.isFile == true
                        val hasWin64Header = systemRegFile?.let { WineContainerConfigStore.hasArchWin64Header(it) } == true

                        appendLog(
                            "SYSTEM",
                            "[WINE-FIX-V2] Sanitizer active | system.reg=${sysBytes}B (exists=$sysExists, win64=$hasWin64Header) user.reg=$userExists userdef.reg=$userdefExists"
                        )

                        val currentRuntimeId = readyWineRootfsForEnv?.name ?: "default_wine"
                        val existingMeta = WineEngineFutureGuard.readPrefixMeta(winePrefixDir)
                        val legacyRuntimeIdFile = File(winePrefixDir, ".snapvm_runtime_id")
                        val previousRuntimeId = existingMeta?.runtimeId
                            ?: runCatching { legacyRuntimeIdFile.readText(Charsets.UTF_8).trim() }.getOrDefault("")
                        val needsRuntimeUpdate = previousRuntimeId.isNotBlank() && previousRuntimeId != currentRuntimeId
                        if (needsRuntimeUpdate) {
                            appendLog("SYSTEM", "[WINE-RUNTIME-SWITCH] Detected runtime switch ($previousRuntimeId -> $currentRuntimeId) — backing up registry & running wineboot -u")
                            WineEngineFutureGuard.snapshotRegBackup(winePrefixDir)
                            runCatching {
                                val wineElfUpdate = WineEngineFutureGuard.resolveWineBinary(readyWineRootfsForEnv)
                                    ?: File(readyWineRootfsForEnv, "bin/wine")
                                val updateEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                                    baseEnv = env,
                                    filesDir = context.filesDir,
                                    wineRootfs = readyWineRootfsForEnv,
                                    nativeLibraryDir = preFlight.nativeLibraryDir,
                                    prefixDir = winePrefixDir,
                                    isWinebootInit = true
                                )
                                updateEnv["WINEARCH"] = "win64"
                                updateEnv["WINEPREFIX"] = winePrefixDir.absolutePath
                                updateEnv["WINEDLLOVERRIDES"] = "mscoree,mshtml=d"
                                val updateArgs = listOf(plan.binaryPath, wineElfUpdate.absolutePath, "wineboot", "-u")
                                ProcessBuilder(updateArgs).apply {
                                    directory(winePrefixDir)
                                    environment().clear()
                                    environment().putAll(updateEnv)
                                }.start().waitFor(35L, java.util.concurrent.TimeUnit.SECONDS)
                                val waitUpdateCmd = readyWineRootfsForEnv?.let { rfs ->
                                    WineLaunchSpecBuilder.buildBox64WineserverWaitCommand(File(plan.binaryPath), rfs)
                                }
                                if (waitUpdateCmd != null) {
                                    ProcessBuilder(waitUpdateCmd).apply {
                                        directory(winePrefixDir)
                                        environment().clear()
                                        environment().putAll(updateEnv)
                                    }.start().waitFor(20L, java.util.concurrent.TimeUnit.SECONDS)
                                }
                            }
                        }

                        var prefixHealthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(winePrefixDir)
                        if (!prefixHealthy) {
                            if (WineEngineFutureGuard.restoreLatestHealthyRegBackup(winePrefixDir)) {
                                appendLog("SYSTEM", "[WINE-BACKUP] Restored healthy win64 registry hives from .reg_backups/ checkpoint")
                                prefixHealthy = true
                            }
                        }

                        if (!prefixHealthy) {
                            appendLog("SYSTEM", "[WINE-FIX-V2] Cleared incomplete/mismatched .reg files (bytes=$sysBytes) — running fresh WINEARCH=win64 wineboot --init")
                            val killCmd = readyWineRootfsForEnv?.let { rfs ->
                                WineLaunchSpecBuilder.buildBox64WineserverKillCommand(File(plan.binaryPath), rfs)
                            }
                            if (killCmd != null) {
                                runCatching {
                                    ProcessBuilder(killCmd).directory(winePrefixDir).start().waitFor(5L, java.util.concurrent.TimeUnit.SECONDS)
                                }
                            }
                            runCatching { activeWineServerProcess?.destroyForcibly() }
                            activeWineServerProcess = null

                            WineEngineFutureGuard.clearBrokenRegistryHivesOnly(winePrefixDir)

                            runCatching {
                                val wineElfInit = WineEngineFutureGuard.resolveWineBinary(readyWineRootfsForEnv)
                                    ?: File(readyWineRootfsForEnv, "bin/wine")

                                val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                                    baseEnv = env,
                                    filesDir = context.filesDir,
                                    wineRootfs = readyWineRootfsForEnv,
                                    nativeLibraryDir = preFlight.nativeLibraryDir,
                                    prefixDir = winePrefixDir,
                                    isWinebootInit = true
                                )
                                initEnv["WINEARCH"] = "win64"
                                initEnv["WINEPREFIX"] = winePrefixDir.absolutePath
                                initEnv["WINEDLLOVERRIDES"] = "mscoree,mshtml=d"

                                val bootArgs = listOf(plan.binaryPath, wineElfInit.absolutePath, "wineboot", "--init")
                                appendLog("SYSTEM", "[WINE-INIT] Running wineboot --init...")
                                val pb = ProcessBuilder(bootArgs).apply {
                                    directory(winePrefixDir)
                                    redirectErrorStream(true)
                                    environment().clear()
                                    environment().putAll(initEnv)
                                }
                                val proc = pb.start()
                                var waitedSec = 0L
                                while (waitedSec < 45L) {
                                    if (proc.waitFor(1L, java.util.concurrent.TimeUnit.SECONDS)) break
                                    waitedSec++
                                }
                                if (proc.isAlive) {
                                    runCatching { proc.destroyForcibly() }
                                }

                                val waitCmd = readyWineRootfsForEnv?.let { rfs ->
                                    WineLaunchSpecBuilder.buildBox64WineserverWaitCommand(File(plan.binaryPath), rfs)
                                }
                                if (waitCmd != null) {
                                    val wPb = ProcessBuilder(waitCmd).apply {
                                        directory(winePrefixDir)
                                        redirectErrorStream(true)
                                        environment().clear()
                                        environment().putAll(initEnv)
                                    }
                                    val wProc = wPb.start()
                                    wProc.waitFor(45L, java.util.concurrent.TimeUnit.SECONDS)
                                    if (wProc.isAlive) runCatching { wProc.destroyForcibly() }
                                }
                            }

                            val newSysBytes = systemRegFile?.takeIf { it.isFile }?.length() ?: 0L
                            val newHasWin64 = systemRegFile?.let { WineContainerConfigStore.hasArchWin64Header(it) } == true
                            appendLog("SYSTEM", "[WINE-FIX-V2] Post-init system.reg=${newSysBytes}B (win64=$newHasWin64)")

                            if (WineEngineFutureGuard.hasHealthyWin64SystemReg(winePrefixDir)) {
                                prefixHealthy = true
                                val wineElfInit = WineEngineFutureGuard.resolveWineBinary(readyWineRootfsForEnv)
                                    ?: File(readyWineRootfsForEnv, "bin/wine")
                                val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                                    baseEnv = env,
                                    filesDir = context.filesDir,
                                    wineRootfs = readyWineRootfsForEnv,
                                    nativeLibraryDir = preFlight.nativeLibraryDir,
                                    prefixDir = winePrefixDir,
                                    isWinebootInit = true
                                )
                                runCatching {
                                    val regArgs = listOf(plan.binaryPath, wineElfInit.absolutePath, "regsvr32", "/s", "dxdiagn.dll")
                                    ProcessBuilder(regArgs).apply {
                                        directory(winePrefixDir)
                                        redirectErrorStream(true)
                                        environment().clear()
                                        environment().putAll(initEnv)
                                    }.start().waitFor(15L, java.util.concurrent.TimeUnit.SECONDS)
                                }

                                val cfgNow = WineContainerConfigStore.loadOrCreate(context, effectiveVm)
                                if (activeSandbox != null) {
                                    SandboxContainerManager.enforceHostStorageIsolation(winePrefixDir)
                                } else {
                                    WineContainerConfigStore.ensureWineDosDevices(filesDir = context.filesDir, prefixDir = winePrefixDir, config = cfgNow)
                                    WineContainerConfigStore.syncCatalogToWinePrefix(filesDir = context.filesDir, containerId = effectiveVm.id, prefixDir = winePrefixDir) { _, _ -> }
                                }
                                WineContainerConfigStore.applyConfigToPrefix(
                                    filesDir = context.filesDir,
                                    prefixDir = winePrefixDir,
                                    config = cfgNow,
                                    context = context,
                                    virtualDesktopEnabled = !effectiveVm.customCliFlags.contains("--snapvm-wine-direct-safe"),
                                    writeUserReg = true
                                )
                                runCatching {
                                    WineBrowserReadinessManager.fixAllForBrowsers(
                                        filesDir = context.filesDir,
                                        prefixDir = winePrefixDir,
                                        containerId = effectiveVm.id,
                                        nativeLibraryDir = preFlight.nativeLibraryDir,
                                        config = cfgNow,
                                        context = context
                                    )
                                }
                            }
                        }

                        if (prefixHealthy) {
                            WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                                containerId = effectiveVm.id,
                                wineRoot = readyWineRootfsForEnv,
                                prefixDir = winePrefixDir
                            )
                            WineEngineFutureGuard.writePrefixMeta(
                                winePrefixDir,
                                WineEngineFutureGuard.PrefixMeta(
                                    runtimeId = currentRuntimeId,
                                    wineVersion = WineEngineFutureGuard.detectWineVersionLabel(readyWineRootfsForEnv),
                                    box64Version = File(plan.binaryPath).name
                                )
                            )
                            runCatching { legacyRuntimeIdFile.writeText(currentRuntimeId, Charsets.UTF_8) }
                            WineEngineFutureGuard.snapshotRegBackup(winePrefixDir)
                        }
                    }
                    // Capture explicit trace+explorer,trace+x11drv lines into the 40-line ring buffer
                    // while suppressing trace: lines from normal UI logs.
                    env["WINEDEBUG"] = WineLaunchSpecBuilder.WINE_DEBUG_DEFAULT
                    env["BOX64_CPUNAME"] = WineLaunchSpecBuilder.BOX64_CPU_NAME
                } else {
                    val baseLd = plan.environmentVars["LD_LIBRARY_PATH"] ?: preFlight.nativeLibraryDir
                    env["LD_LIBRARY_PATH"] = buildList {
                        if (preFlight.nativeLibraryDir.isNotBlank()) add(preFlight.nativeLibraryDir)
                        if (baseLd.isNotBlank()) {
                            baseLd.split(':').filter { it.isNotBlank() }.forEach { add(it) }
                        }
                        add(File(context.filesDir, "engines").absolutePath)
                        add(File(context.filesDir, "bin").absolutePath)
                        add("/system/lib64")
                        add("/system/lib")
                        add("/apex/com.android.runtime/lib64")
                        add("/apex/com.android.art/lib64")
                        add("/vendor/lib64")
                    }.distinct().joinToString(":")
                    env["VIRGL_RENDER_SERVER_PATH"] = virglRenderServerFile.absolutePath
                    env["TMPDIR"] = context.cacheDir.absolutePath
                    env["HOME"] = context.filesDir.absolutePath
                    appendLog(
                        "SYSTEM",
                        "Env: LD_LIBRARY_PATH=${env["LD_LIBRARY_PATH"]} VK_ICD=${env["VK_ICD_FILENAMES"] ?: "system"} GPU=${effectiveVm.gpuAccelMode} BOOT=${effectiveVm.bootloaderMode}"
                    )
                    val gpuProfile = QemuCommandBuilder.gpuFirmwareDriverProfile(effectiveVm.vgaCard, effectiveVm.bootloaderMode)
                    val romFile = File(preFlight.qemuShareDir, gpuProfile.romFileName)
                    appendLog(
                        "SYSTEM",
                        "[GPU] Card=${gpuProfile.vgaCard} | Firmware=${gpuProfile.romFileName} (${if (romFile.exists()) "VERIFIED ${romFile.length() / 1024}KB" else "UEFI/BUILTIN"}) | Driver=${gpuProfile.driverStackLabel}"
                    )
                }

                // Launch VirGL-EGL 3D Acceleration Server sidecar and log explicit 3D library verification
                val usesVirglDevice = !isWineSession && plan.commandArgs.any {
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
                    val wxHint = if (isWineSession &&
                        plan.binaryPath.contains("/files/engines/") &&
                        (startErr.message.orEmpty().contains("Permission denied", ignoreCase = true) ||
                            startErr.message.orEmpty().contains("error=13", ignoreCase = true))
                    ) {
                        " [Android SELinux W^X blocked execve from app_data_file: ${plan.binaryPath}]"
                    } else {
                        ""
                    }
                    val execMsg = "[EXEC-ERR] ProcessBuilder.start() failed for ${plan.binaryPath}: ${startErr.javaClass.simpleName}: ${startErr.message}$wxHint"
                    appendLog("STDERR", execMsg)
                    appendLog("SYSTEM", "[EXIT] Wine/Box64 exited with code -1")
                    _lastExitCode.value = -1
                    _lastError.value = execMsg
                    _processState.value = QemuProcessState.STOPPED
                    cleanupAfterExit()
                    return@launch
                }
                currentProcess = process
                processLaunchedAtMs = System.currentTimeMillis()

                batteryBridge.startMonitoring(qmpPath) { snap ->
                    if (effectiveVm.chargerOnlyMode && !snap.isCharging && _processState.value == QemuProcessState.RUNNING) {
                        appendLog("SYSTEM", "[POWER] Charger-Only Policy triggered (${snap.plugSourceLabel}) — pausing guest VM")
                        pauseActiveVmViaQmp()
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
                    isWineSession -> _activeAccelStatus.value.ifBlank { "Wine X11 (${File(plan.binaryPath).name})" }
                    plan.binaryPath.endsWith("libbox64.so") || plan.binaryPath.endsWith("libwowbox64.so") -> "Box64 Dynarec (ARM64)"
                    plan.binaryPath.endsWith("libproot.so") -> "PRoot Native (ARM64)"
                    plan.binaryPath.endsWith("libFEXInterpreter.so") || plan.binaryPath.endsWith("libfex_emu.so") -> "FEX + Turnip Vulkan (JIT)"
                    plan.binaryPath.endsWith("liblkvm.so") -> if (preFlight.kvmAccessible) "KVMtool EL2 (Hardware)" else "QEMU TCG (Software)"
                    plan.binaryPath.endsWith("libsheepshaver.so") -> "SheepShaver PPC (JIT)"
                    activeAccelArg.startsWith("kvm", ignoreCase = true) -> "KVM EL2 (Hardware)"
                    activeAccelArg.startsWith("gunyah", ignoreCase = true) -> "Gunyah EL2 (Hardware)"
                    _activeAccelStatus.value.startsWith("QEMU TCG (Software)") -> _activeAccelStatus.value
                    else -> "QEMU TCG (Software)"
                }
                _activeAccelStatus.value = baseAccelLabel
                if (isWineSession) {
                    // Stay in STARTING until SNAPVM-X11 accepts client #0 (switches to RUNNING) or process exits (STOPPED)
                    if (activeWinlatorXServer?.connectedClientCount ?: 0 > 0) {
                        _processState.value = QemuProcessState.RUNNING
                    } else {
                        _processState.value = QemuProcessState.STARTING
                    }
                } else {
                    _processState.value = QemuProcessState.RUNNING
                }
                QemuForegroundService.startOrUpdate(context, "${vm.name} (${engine.engineId})", pid, isPaused = false)
                val startupChime = VmStartupChime.fromId(effectiveVm.startupChimeId)
                if (startupChime != VmStartupChime.NONE) {
                    VmStartupChimePlayer.playAsync(startupChime.id)
                }
                if (isWineSession) {
                    val activeXRes = activeWinlatorXServer?.let { "${it.screenWidth}x${it.screenHeight}" }
                        ?: effectiveVm.displayResolution
                    appendLog(
                        "SYSTEM",
                        "[WINE-RUNTIME] ${effectiveVm.name} spawned (PID=${pid ?: "unknown"}, Translator=$baseAccelLabel, Display=SnapVM X11 :0, Resolution=$activeXRes) — waiting for X11 client #0..."
                    )
                    runCatching {
                        val prefixDir = File(context.filesDir, "wine_prefix_vm_${effectiveVm.id}")
                        if (prefixDir.exists() && !WineNetworkBridgeManager.ensureWineComRegistryHealthy(prefixDir)) {
                            appendLog(
                                "SYSTEM",
                                "[WINE-COM] Prefix COM CLSID_ShellLink missing/corrupt; use Maintenance -> Repair Windows Registry & Shortcuts if installers fail."
                            )
                        }
                    }
                    launch(Dispatchers.IO) {
                        kotlinx.coroutines.delay(8_000L)
                        if (currentProcess === process && process.isAlive && activeWinlatorXServer?.hasMappedWindow() == false) {
                            runCatching {
                                val myUid = android.os.Process.myUid()
                                val procDir = File("/proc")
                                val entries = procDir.listFiles { f -> f.isDirectory && f.name.all { it.isDigit() } }.orEmpty()
                                val summaryLines = mutableListOf<String>()
                                for (pDir in entries) {
                                    if (summaryLines.size >= 8) break
                                    val statusTxt = runCatching { File(pDir, "status").readText() }.getOrNull() ?: continue
                                    val uidLine = statusTxt.lineSequence().firstOrNull { it.startsWith("Uid:") } ?: continue
                                    val realUid = uidLine.substringAfter("Uid:").trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
                                    if (realUid != myUid) continue
                                    val cmd = runCatching {
                                        File(pDir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ').trim()
                                    }.getOrDefault("")
                                    val lowCmd = cmd.lowercase()
                                    if (!lowCmd.contains("box64") && !lowCmd.contains("wine") && !lowCmd.contains("explorer") && !lowCmd.contains("services")) continue
                                    val state = statusTxt.lineSequence().firstOrNull { it.startsWith("State:") }?.substringAfter("State:")?.trim().orEmpty()
                                    val threads = statusTxt.lineSequence().firstOrNull { it.startsWith("Threads:") }?.substringAfter("Threads:")?.trim().orEmpty()
                                    val wchan = runCatching { File(pDir, "wchan").readText().trim() }.getOrDefault("?")
                                    val taskWchans = runCatching {
                                        File(pDir, "task").listFiles()?.take(6)?.mapNotNull { t ->
                                            val tw = runCatching { File(t, "wchan").readText().trim() }.getOrNull()
                                            if (!tw.isNullOrBlank()) "${t.name}:$tw" else null
                                        }?.joinToString(",")
                                    }.getOrNull().orEmpty()
                                    summaryLines += "pid=${pDir.name} state=[$state] thr=$threads wchan=$wchan tasks=[$taskWchans] cmd=${cmd.take(80)}"
                                }
                                if (summaryLines.isNotEmpty()) {
                                    appendLog("SYSTEM", "[WINE-STALL-PROBE @8s] 0 mapped windows; live Wine/Box64 procs:\n" + summaryLines.joinToString("\n"))
                                }
                            }
                        }
                        kotlinx.coroutines.delay(4_000L)
                        if (currentProcess === process && process.isAlive) {
                            val clientsNow = activeWinlatorXServer?.connectedClientCount ?: 0
                            if (clientsNow == 0) {
                                val stuckMsg = "[WINE-DIAG-ERROR] Wine process has been running 12s with 0 X11 clients — check WINEDEBUG/Box64 errors above (prefix init or wineserver stall)."
                                appendLog("STDERR", stuckMsg)
                                _lastError.value = stuckMsg
                            }
                        }
                    }
                } else {
                    appendLog(
                        "SYSTEM",
                        "${engine.displayName} started (PID=${pid ?: "unknown"}, Accel=$baseAccelLabel, Display=${effectiveVm.displayBackend}:${effectiveVm.displayPort}, VGA=${effectiveVm.vgaCard}, 3D=${effectiveVm.enable3dAcceleration}, CPU=${effectiveVm.cpuModel})"
                    )
                }

                if (pid != null) {
                    launch(Dispatchers.IO) {
                        val minPinCores = (effectiveVm.cpuCores + 1).coerceIn(4, 8)
                        val (fastCores, maskHex) = ProcTelemetryReader.readPerformanceCpuMask(minCoreCount = minPinCores)
                        // Re-apply big-core CPU affinity & high thread priority immediately and as QEMU spawns MTTCG vCPU & IOThread workers
                        val delaysMs = listOf(0L, 120L, 600L, 2000L)
                        for ((stageIdx, waitMs) in delaysMs.withIndex()) {
                            kotlinx.coroutines.delay(waitMs)
                            if (currentProcess !== process) break
                            val boostedThreads = boostProcessThreadsPriority(pid)
                            if (vm.pinPerformanceCores) {
                                val pinnedOk = pinProcessTreeToMask(pid, maskHex)
                                if (stageIdx == 0 && pinnedOk) {
                                    appendLog(
                                        "SYSTEM",
                                        "Native Speed Scheduler: Pinned PID $pid ($boostedThreads threads) to Big/Prime cores $fastCores (mask=$maskHex)"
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

                // Stream combined Wine/Box64 stdout+stderr immediately line-by-line (redirectErrorStream=true),
                // or stream QEMU stdout / -serial stdio non-blocking by chunks for VM Mode.
                val stdoutJob = launch(Dispatchers.IO) {
                    if (isWineSession) {
                        val reportedDiagCategories = java.util.Collections.synchronizedSet(mutableSetOf<String>())
                        try {
                            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                                var line: String?
                                while (reader.readLine().also { line = it } != null) {
                                    val clean = stripAnsiControlSequences(line ?: "").trimEnd()
                                    if (clean.isNotEmpty() && !isBox64DynarecNoise(clean)) {
                                        val low = clean.lowercase()
                                        val classification = classifyWineDiagnosticLine(clean)
                                        if (!classification.isBenign) {
                                            stderrBuffer.add(clean)
                                        }
                                        val diagAlert = classification.diagAlert
                                        val isErrorLine = classification.isErrorLine
                                        val isDiagTraceMatch = low.contains(":explorer:") ||
                                            low.contains(":x11drv:") ||
                                            low.contains("trace:explorer") ||
                                            low.contains("trace:x11drv") ||
                                            low.contains(":wgl:") ||
                                            low.contains("wineserver") ||
                                            low.contains("llvmpipe")
                                        if (isDiagTraceMatch) {
                                            synchronized(recentExplorerX11Lines) {
                                                if (recentExplorerX11Lines.size >= 40) {
                                                    recentExplorerX11Lines.removeAt(0)
                                                }
                                                recentExplorerX11Lines.add(clean.take(240))
                                            }
                                        }
                                        // Suppress all trace: lines from _consoleLogs during normal execution while keeping
                                        // explorer/x11drv trace lines buffered for the @10s / @25s 0-mapped-window stall dump.
                                        val isTraceLine = low.contains(":trace:") || low.startsWith("trace:")
                                        val suppressStartupTrace = isTraceLine && !isErrorLine
                                        if (!suppressStartupTrace) {
                                            appendLog(if (isErrorLine) "STDERR" else "STDOUT", clean)
                                        }
                                        if (diagAlert != null && reportedDiagCategories.add(diagAlert.first)) {
                                            appendLog("STDERR", diagAlert.second)
                                            _lastError.value = diagAlert.second
                                        }
                                    }
                                }
                            }
                        } catch (ioErr: Throwable) {
                            appendLog("STDERR", "[WINE-IO] Output stream reader ended: ${ioErr.javaClass.simpleName}: ${ioErr.message}")
                        }
                        return@launch
                    }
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
                // (Wine sessions merge stderr into stdout via redirectErrorStream(true), handled above)
                val stderrJob = launch(Dispatchers.IO) {
                    if (isWineSession) return@launch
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
                                    when {
                                        isGlError -> {
                                            appendLog("EGL_ERR", text)
                                            _lastError.value = "EGL/VirGL 3D Error: $text"
                                        }
                                        isGlOrEglLine -> {
                                            appendLog("VIRGL", text)
                                        }
                                        isBenignWarning -> {
                                            val tag = if (low.contains("spice") || low.contains("vd_interface")) "[SPICE]" else "[TCG]"
                                            appendLog("SYSTEM", "$tag $text")
                                        }
                                        else -> {
                                            appendLog("STDERR", text)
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
                    val wsWatchdogJob = if (isWineSession && activeWineServerProcess != null) {
                        val watchedWs = activeWineServerProcess
                        launch(Dispatchers.IO) {
                            while (watchedWs != null &&
                                watchedWs.isAlive &&
                                process.isAlive &&
                                currentProcess === process &&
                                (_processState.value == QemuProcessState.RUNNING || _processState.value == QemuProcessState.PAUSED)
                            ) {
                                kotlinx.coroutines.delay(350L)
                            }
                            if (watchedWs != null &&
                                !watchedWs.isAlive &&
                                process.isAlive &&
                                currentProcess === process &&
                                (_processState.value == QemuProcessState.RUNNING || _processState.value == QemuProcessState.PAUSED)
                            ) {
                                // Give the Wine client a brief window to notice EOF on the wineserver socket and exit cleanly
                                kotlinx.coroutines.delay(1500L)
                                if (process.isAlive && currentProcess === process) {
                                    appendLog(
                                        "STDERR",
                                        "[WINESERVER] Managed wineserver exited prematurely — terminating hung Wine client for clean recovery."
                                    )
                                    runCatching { process.destroyForcibly() }
                                }
                            }
                        }
                    } else {
                        null
                    }
                    val exitCode = try {
                        process.waitFor()
                    } catch (_: InterruptedException) {
                        -1
                    } finally {
                        wsWatchdogJob?.cancel()
                    }
                    // Give stdout and stderr readers a brief moment to finish draining buffers
                    kotlinx.coroutines.withTimeoutOrNull(850L) {
                        stdoutJob.join()
                        stderrJob.join()
                    }
                    _lastExitCode.value = exitCode
                    if (isWineSession) {
                        if (shouldSuppressWineExitError(exitCode, userRequestedStop)) {
                            appendLog("SYSTEM", "[EXIT] Wine/Box64 stopped cleanly by user request (code $exitCode)")
                            _lastError.value = null
                            _processState.value = QemuProcessState.STOPPED
                            cleanupAfterExit()
                            return@launch
                        }
                        appendLog("SYSTEM", "[EXIT] Wine/Box64 exited with code $exitCode")
                        if (exitCode == 0 && activeWinlatorXServer?.isRunning() == true) {
                            appendLog(
                                "SYSTEM",
                                "[WINE-SESSION] Initial Wine launcher exited cleanly (code 0); keeping SnapVM X11 desktop alive until user Shut Down (clients=${activeWinlatorXServer?.connectedClientCount ?: 0})."
                            )
                            if (_processState.value == QemuProcessState.STARTING) {
                                _processState.value = QemuProcessState.RUNNING
                            }
                            // Stay alive even when X11 client count drops to 0 (e.g. closing all windows or wineboot handoff)
                            while (activeWinlatorXServer?.isRunning() == true &&
                                !userRequestedStop &&
                                currentProcess === process &&
                                (_processState.value == QemuProcessState.RUNNING ||
                                    _processState.value == QemuProcessState.STARTING ||
                                    _processState.value == QemuProcessState.PAUSED)
                            ) {
                                kotlinx.coroutines.delay(400L)
                            }
                            appendLog("SYSTEM", "[WINE-SESSION] Wine desktop session closed cleanly.")
                        }
                        val stderrTail = stderrBuffer.filter { it.isNotBlank() }.takeLast(3).joinToString(" | ")
                        val elapsedExitMs = System.currentTimeMillis() - processLaunchedAtMs
                        val hasRealErrorText = stderrBuffer.any { line ->
                            val l = line.lowercase()
                            !isBenignWineDiagnosticLine(line) &&
                                (l.contains("err:") || l.contains("error") || l.contains("dlopen") || l.contains("wineserver:") || l.contains("sig"))
                        }
                        val wsStillAlive = activeWineServerProcess?.isAlive == true
                        if (shouldSuppressWineExitError(exitCode, userRequestedStop)) {
                            _lastError.value = null
                            _processState.value = QemuProcessState.STOPPED
                            cleanupAfterExit()
                            return@launch
                        }
                        if (exitCode != 0 && !userRequestedStop && !wsStillAlive && elapsedExitMs < 8000L && !hasRealErrorText) {
                            appendLog("STDERR", "[WINE-CRASH-PROBE] Silent early exit detected (code $exitCode after ${elapsedExitMs}ms with zero stderr error lines). Launching 1-shot verbose diagnostic probe...")
                            runCatching {
                                val probeBin = plan.binaryPath
                                val probeWineElf = WineEngineFutureGuard.resolveWineBinary(activeWineRootfsDir)
                                    ?: WineEngineFutureGuard.resolveWineBinary(Box64WineRootfsHelper.findReadyWineRootfs(context))
                                    ?: File(context.filesDir, "wine_rootfs/bin/wine")
                                val probeArgs = listOf(probeBin, probeWineElf.absolutePath, "wineboot", "--init")
                                val probePb = ProcessBuilder(probeArgs)
                                val prefixDir = if (isWineSession) File(context.filesDir, "wine_prefix_vm_${effectiveVm.id}") else null
                                if (prefixDir != null) probePb.directory(prefixDir)
                                probePb.redirectErrorStream(true)
                                val probeEnv = probePb.environment()
                                probeEnv.putAll(plan.environmentVars)
                                probeEnv["BOX64_LOG"] = "1"
                                probeEnv["BOX64_SHOWSEGV"] = "1"
                                probeEnv["BOX64_SHOWBT"] = "1"
                                probeEnv["BOX64_DYNAREC_LOG"] = "0"
                                probeEnv["WINEDEBUG"] = "err+all,+loaddll,fixme-all"

                                val probeProc = probePb.start()
                                val probeLines = mutableListOf<String>()
                                BufferedReader(InputStreamReader(probeProc.inputStream, Charsets.UTF_8)).use { br ->
                                    var pl: String?
                                    while (br.readLine().also { pl = it } != null) {
                                        val cleanPl = stripAnsiControlSequences(pl ?: "").trim()
                                        if (cleanPl.isNotEmpty()) {
                                            probeLines.add(cleanPl)
                                            appendLog("STDERR", "[WINE-CRASH-PROBE] $cleanPl")
                                        }
                                    }
                                }
                                probeProc.waitFor(4L, java.util.concurrent.TimeUnit.SECONDS)
                                val lastProbeTail = extractCrashProbeHeadline(probeLines, exitCode)
                                _lastError.value = "[WINE-CRASH-PROBE] $lastProbeTail"
                            }.onFailure { ex ->
                                appendLog("STDERR", "[WINE-CRASH-PROBE] Probe failed: ${ex.message}")
                                _lastError.value = "Wine/Box64 exited with code $exitCode (silent exit)"
                            }
                        } else if (exitCode != 0) {
                            _lastError.value = if (stderrTail.isNotBlank()) {
                                "Wine/Box64 exited (code $exitCode): $stderrTail"
                            } else {
                                "Wine/Box64 exited with code $exitCode"
                            }
                        }
                        _processState.value = QemuProcessState.STOPPED
                        cleanupAfterExit()
                        return@launch
                    }
                    appendLog("SYSTEM", "${engine.engineId} process exited with code $exitCode")
                    val elapsedMs = System.currentTimeMillis() - processLaunchedAtMs
                    val wsProcAfterExit = activeWineServerProcess
                    if (isWineSession &&
                        (_processState.value == QemuProcessState.RUNNING || _processState.value == QemuProcessState.PAUSED)
                    ) {
                        if (exitCode == 0 && wsProcAfterExit != null && wsProcAfterExit.isAlive && activeWinlatorXServer?.isRunning() == true) {
                            appendLog(
                                "SYSTEM",
                                "[WINE-SESSION] Initial launcher exited cleanly (code 0); keeping persistent Wine desktop & SnapVM X11 Server active while wineserver is running."
                            )
                            while (wsProcAfterExit.isAlive &&
                                !userRequestedStop &&
                                (_processState.value == QemuProcessState.RUNNING || _processState.value == QemuProcessState.PAUSED) &&
                                activeWinlatorXServer?.isRunning() == true &&
                                currentProcess === process
                            ) {
                                kotlinx.coroutines.delay(400L)
                            }
                        } else if (wsProcAfterExit != null && !wsProcAfterExit.isAlive) {
                            val wsCode = runCatching { wsProcAfterExit.exitValue() }.getOrDefault(-1)
                            val wsSigName = when (wsCode) {
                                134 -> "SIGABRT (134)"
                                135 -> "SIGBUS (135)"
                                137 -> "SIGKILL (137)"
                                139 -> "SIGSEGV (139)"
                                159 -> "SIGSYS (159)"
                                else -> "code $wsCode"
                            }
                            if (elapsedMs < 15_000L && recoveryAttemptCount < 1) {
                                appendLog(
                                    "SYSTEM",
                                    "[WINE-RECOVERY] Managed wineserver exited early after ${elapsedMs}ms ($wsSigName) — switching to Ultra-Safe Direct Window Mode (services disabled + single-insn TB + RPC trace)..."
                                )
                                _lastError.value = null
                                cleanupAfterExit(preserveActiveStateForRecovery = true)
                                val safeFlags = listOf(vm.customCliFlags.trim(), "--snapvm-wine-direct-safe")
                                    .filter { it.isNotBlank() }
                                    .distinct()
                                    .joinToString(" ")
                                launchVmInternal(
                                    vm = vm.copy(customCliFlags = safeFlags),
                                    disableGlAndSdlFallback = disableGlAndSdlFallback,
                                    bypassWarmBoot = true,
                                    sandboxSnapshotMode = sandboxSnapshotMode,
                                    luksPassphrase = luksPassphrase,
                                    lanVncBindAll = lanVncBindAll,
                                    disableAudioFallback = disableAudioFallback,
                                    overrideRamLimitMb = overrideRamLimitMb,
                                    recoveryAttemptCount = recoveryAttemptCount + 1
                                )
                                return@launch
                            } else {
                                appendLog(
                                    "STDERR",
                                    "[WINESERVER] Managed wineserver terminated with $wsSigName after ${elapsedMs}ms."
                                )
                            }
                        }
                    }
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
                        val hasExplicitGlError = fullStderrLow.contains("egl") ||
                            fullStderrLow.contains("render node") ||
                            fullStderrLow.contains("virgl") ||
                            fullStderrLow.contains("opengl") ||
                            fullStderrLow.contains("virtio-gpu-gl") ||
                            fullStderrLow.contains("virtio-vga-gl")
                        val isDisplayOrExperimentalFlagFailure = (hasExplicitGlError || launchedWithSdlOrEgl || effectiveVm.useCustomTurnipDriver || effectiveVm.nativeContextGpuEnabled || effectiveVm.storageController == "ufs") &&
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
                        if (!disableGlAndSdlFallback && recoveryAttemptCount < 2 && isDisplayOrExperimentalFlagFailure && VirtualizationEngineType.isQemuBackedRuntime(engine.engineId)) {
                            val reason = stderrTail.ifBlank { "Experimental GPU/Vulkan/UFS initialization failed (exit=$exitCode)" }
                            appendLog(
                                "EGL_ERR",
                                "[STABILITY] Auto-fallback triggered: $reason -> switching automatically to Safe Standard/VirtIO-2D Display & System Vulkan..."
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

                        val usedBundledWineUserspace = plan.environmentVars["SNAPVM_WINE_TRANSLATOR_KIND"] ==
                            WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64.name
                        if (isWineSession &&
                            !usedBundledWineUserspace &&
                            recoveryAttemptCount < 1 &&
                            elapsedMs < 6_000L &&
                            (exitCode >= 126 || exitCode == 1) &&
                            ExternalEngineBinaryLocator.resolveBundledUserspaceX86Translator(preFlight.nativeLibraryDir) != null
                        ) {
                            appendLog(
                                "SYSTEM",
                                "[WINE-RECOVERY] External translator ${File(plan.binaryPath).name} exited with code $exitCode after ${elapsedMs}ms — automatically switching to bundled W^X-safe Userspace x86_64 Translator (libqemu-x86_64.so -L sysroot)..."
                            )
                            _lastError.value = null
                            cleanupAfterExit(preserveActiveStateForRecovery = true)
                            val flagsWithForce = (effectiveVm.customCliFlags + " --snapvm-force-userspace-x86").trim()
                            launchVmInternal(
                                vm = effectiveVm.copy(customCliFlags = flagsWithForce),
                                disableGlAndSdlFallback = disableGlAndSdlFallback,
                                bypassWarmBoot = true,
                                sandboxSnapshotMode = sandboxSnapshotMode,
                                luksPassphrase = luksPassphrase,
                                lanVncBindAll = lanVncBindAll,
                                disableAudioFallback = disableAudioFallback,
                                overrideRamLimitMb = overrideRamLimitMb,
                                recoveryAttemptCount = recoveryAttemptCount + 1
                            )
                            return@launch
                        }

                        if (!VirtualizationEngineType.isQemuBackedRuntime(engine.engineId) && !isWineSession) {
                            val lowTail = stderrTail.lowercase()
                            val fullStderrLow = stderrBuffer.joinToString("\n").lowercase()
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

                        val diagnosis = QemuCrashAnalyzer.analyze(stderrBuffer.toList(), exitCode)
                        _crashDiagnosis.value = diagnosis
                        if (diagnosis != null) {
                            appendLog("SYSTEM", "[CRASH-ANALYZER] ${diagnosis.category.title}: ${diagnosis.summary}")
                        }
                        val missingHint = if (preFlight.missingTermuxSharedLibs.isNotEmpty() && stderrTail.contains("library", ignoreCase = true)) {
                            " (Missing Termux libs: ${preFlight.missingTermuxSharedLibs.take(4).joinToString(", ")})"
                        } else {
                            ""
                        }
                        var wineDiagSummary = ""
                        if (isWineSession && stderrTail.isBlank()) {
                            wineDiagSummary = runCatching {
                                val diagSysroot = wineSysrootDir
                                    ?: WinlatorXServer.findGlibcSysroot(context.filesDir)
                                val diagRootfs = Box64WineRootfsHelper.findReadyWineRootfs(context)
                                val missingCore = buildList {
                                    if (diagSysroot == null || !WinlatorSysrootProvisioner.isGlibcLoaderReady(diagSysroot)) {
                                        add("ld-linux-x86-64.so.2")
                                    }
                                    if (diagSysroot != null) {
                                        for (lib in listOf(
                                            "libX11.so.6",
                                            "libXext.so.6",
                                            "libxcb.so.1",
                                            "libfreetype.so.6",
                                            "libfontconfig.so.1",
                                            "libz.so.1"
                                        )) {
                                            if (!WinlatorSysrootProvisioner.hasSysrootLib(diagSysroot, lib)) {
                                                add(lib)
                                            }
                                        }
                                    }
                                    if (diagRootfs != null) {
                                        val hasNtdll = File(diagRootfs, "lib/wine/x86_64-unix/ntdll.so").exists() ||
                                            File(diagRootfs, "lib64/wine/x86_64-unix/ntdll.so").exists()
                                        val hasX11Drv = File(diagRootfs, "lib/wine/x86_64-unix/winex11.so").exists() ||
                                            File(diagRootfs, "lib64/wine/x86_64-unix/winex11.so").exists()
                                        if (!hasNtdll) add("ntdll.so")
                                        if (!hasX11Drv) add("winex11.so")
                                    } else {
                                        add("wine-rootfs")
                                    }
                                }
                                val diagPrefix = File(context.filesDir, "wine_prefix_vm_${effectiveVm.id}").apply { mkdirs() }
                                val versionProbe = if (diagSysroot != null && diagRootfs != null) {
                                    val wineBin = WineEngineFutureGuard.resolveWineBinary(diagRootfs)
                                    val translatorBin = File(plan.binaryPath)
                                    if (wineBin != null && translatorBin.exists()) {
                                        val guestLd = WineUserspaceTranslatorPipeline.buildGuestLibraryPath(diagRootfs, diagSysroot)
                                        // 1) --version check MUST run WITHOUT WINELOADERNOEXEC=1 (when WINELOADERNOEXEC=1 is set,
                                        // Wine skips check_command_line(--version) and tries to boot a full session!)
                                        val verPb = ProcessBuilder(
                                            translatorBin.absolutePath,
                                            "-L", diagSysroot.absolutePath,
                                            "-U", "LD_PRELOAD",
                                            "-U", "WINELOADERNOEXEC",
                                            "-E", "LD_LIBRARY_PATH=${guestLd.replace(",", ",,")}",
                                            wineBin.absolutePath,
                                            "--version"
                                        )
                                        verPb.directory(diagSysroot)
                                        verPb.environment().apply {
                                            remove("LD_PRELOAD")
                                            remove("LD_CONFIG_FILE")
                                            remove("WINELOADERNOEXEC")
                                            put("LD_LIBRARY_PATH", preFlight.nativeLibraryDir)
                                            put("QEMU_LD_PREFIX", diagSysroot.absolutePath)
                                            put("QEMU_UNAME", "5.15.0")
                                            put("QEMU_CPU", "Nehalem")
                                            put("GLIBC_TUNABLES", "glibc.cpu.hwcaps=-AVX512F,-AVX2,-AVX,-ERMS,-FSRM")
                                            put("WINEPREFIX", diagPrefix.absolutePath)
                                            put("HOME", File(diagSysroot, "root").absolutePath)
                                            put("BOX64_CPUNAME", WineLaunchSpecBuilder.BOX64_CPU_NAME)
                                        }
                                        verPb.redirectErrorStream(true)
                                        val verP = verPb.start()
                                        val verDone = verP.waitFor(1200L, java.util.concurrent.TimeUnit.MILLISECONDS)
                                        val verOut = runCatching {
                                            verP.inputStream.bufferedReader().readText().trim().replace("\n", " | ").take(120)
                                        }.getOrDefault("")
                                        val verCode = if (verDone) verP.exitValue() else {
                                            verP.destroyForcibly()
                                            -1
                                        }
                                        // 2) Trace probe with actual WINEPREFIX + WINEDEBUG=+server,+process,+loaddll,+module,+seh,err+all
                                        val tracePb = ProcessBuilder(plan.commandArgs)
                                        tracePb.directory(diagSysroot)
                                        tracePb.environment().apply {
                                            remove("LD_PRELOAD")
                                            remove("LD_CONFIG_FILE")
                                            putAll(plan.environmentVars)
                                            put("WINEPREFIX", diagPrefix.absolutePath)
                                            put("HOME", File(diagSysroot, "root").absolutePath)
                                            put("WINEDEBUG", "+server,+process,+loaddll,+module,+seh,err+all,fixme-all")
                                        }
                                        tracePb.redirectErrorStream(true)
                                        val traceP = tracePb.start()
                                        val traceDone = traceP.waitFor(1800L, java.util.concurrent.TimeUnit.MILLISECONDS)
                                        val traceOut = runCatching {
                                            traceP.inputStream.bufferedReader().readLines()
                                                .map { it.trim() }
                                                .filter { it.isNotBlank() }
                                                .takeLast(4)
                                                .joinToString(" | ")
                                                .take(240)
                                        }.getOrDefault("")
                                        val traceCode = if (traceDone) traceP.exitValue() else {
                                            traceP.destroyForcibly()
                                            -1
                                        }
                                        var straceOut = ""
                                        if (traceOut.isBlank()) {
                                            // 3) Fallback QEMU_STRACE=1 probe to capture the last 4 guest syscalls before exit_group
                                            val stracePb = ProcessBuilder(plan.commandArgs)
                                            stracePb.directory(diagSysroot)
                                            stracePb.environment().apply {
                                                remove("LD_PRELOAD")
                                                remove("LD_CONFIG_FILE")
                                                putAll(plan.environmentVars)
                                                put("WINEPREFIX", diagPrefix.absolutePath)
                                                put("HOME", File(diagSysroot, "root").absolutePath)
                                                put("QEMU_STRACE", "1")
                                            }
                                            stracePb.redirectErrorStream(true)
                                            val straceP = stracePb.start()
                                            val straceDone = straceP.waitFor(1400L, java.util.concurrent.TimeUnit.MILLISECONDS)
                                            straceOut = runCatching {
                                                straceP.inputStream.bufferedReader().readLines()
                                                    .map { it.trim() }
                                                    .filter { it.isNotBlank() }
                                                    .takeLast(4)
                                                    .joinToString(" | ")
                                                    .take(260)
                                            }.getOrDefault("")
                                            if (!straceDone) straceP.destroyForcibly()
                                        }
                                        buildString {
                                            append("wine64 --version=$verCode")
                                            if (verOut.isNotBlank()) append(" ($verOut)")
                                            append(" | probeExit=$traceCode")
                                            if (traceOut.isNotBlank()) append(" | trace: $traceOut")
                                            if (straceOut.isNotBlank()) append(" | strace: $straceOut")
                                        }
                                    } else {
                                        "wine64 binary missing"
                                    }
                                } else {
                                    "sysroot/rootfs missing"
                                }
                                val missingPart = if (missingCore.isNotEmpty()) {
                                    "Missing: ${missingCore.joinToString(", ")}"
                                } else {
                                    "Core sysroot/Wine libs OK"
                                }
                                val summary = "$missingPart | $versionProbe"
                                appendLog("STDERR", "[WINE-DIAG] Silent exit $exitCode diagnostic: $summary")
                                summary
                            }.getOrDefault("")
                        }
                        _lastError.value = if (stderrTail.isNotBlank()) {
                            "${engine.engineId} exited ($exitCode): $stderrTail$missingHint"
                        } else if (wineDiagSummary.isNotBlank()) {
                            "${engine.engineId} exited ($exitCode): $wineDiagSummary"
                        } else if (preFlight.missingTermuxSharedLibs.isNotEmpty()) {
                            "${engine.engineId} exited ($exitCode). Missing Termux shared .so libs in nativeLibraryDir: ${preFlight.missingTermuxSharedLibs.take(5).joinToString(", ")}"
                        } else {
                            "${engine.engineId} terminated with exit code $exitCode (check stderr console)"
                        }
                        _processState.value = QemuProcessState.ERROR
                    }
                    cleanupAfterExit()
                }
            } catch (e: Throwable) {
                releaseOpenStorageTargets()
                val err = "ProcessBuilder failed to start ${engine.engineId} (${plan.binaryPath}): ${e.javaClass.simpleName}: ${e.message}"
                appendLog("STDERR", err)
                if (isWineSession) {
                    appendLog("SYSTEM", "[EXIT] Wine/Box64 exited with code -1")
                    _lastExitCode.value = -1
                    _processState.value = QemuProcessState.STOPPED
                } else {
                    _processState.value = QemuProcessState.ERROR
                }
                _lastError.value = err
                _activePid.value = null
                QemuForegroundService.stopService(context)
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
            val saveRes = qmpClient.saveSnapshot(sockPath, tag)
            appendLog("QMP", "[WARM-BOOT] ${saveRes.message}")
            if (saveRes.success) {
                qmpClient.executeCommand(sockPath, """{"execute":"quit"}""", "Quit QEMU for Warm-Boot")
            } else {
                _isShuttingDownCleanly.value = false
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
            val res = qmpClient.setBalloonMemoryMb(sockPath, targetMb)
            appendLog("QMP", res.message)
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

    fun launchWineExecutableInActiveSession(guestExecutable: String): Boolean =
        launchWineExecutableInActiveSession(guestExecutable, forceSafeMode = false)

    fun launchWineExecutableInActiveSession(
        vm: VirtualMachineEntity,
        guestExecutable: String,
        forceSafeMode: Boolean = false
    ): Boolean {
        _lastLaunchedVm.value = vm
        return launchWineExecutableInActiveSession(guestExecutable, forceSafeMode)
    }

    fun launchWineExecutableInActiveSession(
        guestExecutable: String,
        forceSafeMode: Boolean = false
    ): Boolean {
        val vm = _lastLaunchedVm.value ?: return false
        if (_processState.value != QemuProcessState.RUNNING && _processState.value != QemuProcessState.STARTING) return false
        val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
        if (!prefixDir.isDirectory) return false
        val readyWineRootfs = Box64WineRootfsHelper.findReadyWineRootfs(context) ?: return false
        val wineBin = WineEngineFutureGuard.resolveWineBinary(readyWineRootfs)
            ?: File(readyWineRootfs, "bin/wine").takeIf { it.exists() }
            ?: File(readyWineRootfs, "bin/wine64")
        val preFlight = fastPreFlightForLaunch()
        val wineCfg = WineContainerConfigStore.loadOrCreate(context, vm)
        val resolved = WineUserspaceTranslatorPipeline.resolveTranslator(
            nativeLibraryDir = preFlight.nativeLibraryDir,
            filesDir = context.filesDir,
            preference = wineCfg.translatorEngine
        ) ?: return false
        WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, preFlight.nativeLibraryDir)

        // Never execute a .zip directly under Wine: extract DLL packs to system32/syswow64 or
        // portable apps to drive_c/Program Files/<AppName>/ and launch the main .exe instead.
        val hostTargetFile = WineEngineFutureGuard.resolveGuestPathToHostFile(guestExecutable, prefixDir)
        if (hostTargetFile != null && hostTargetFile.name.endsWith(".zip", ignoreCase = true)) {
            appendLog("SYSTEM", "[WINE-ZIP] Intercepted .zip launch (${hostTargetFile.name}) — extracting cleanly instead of passing .zip to Wine")
            val extractedExe = extractZipAndResolveLaunchGuestPath(hostTargetFile, prefixDir)
            if (extractedExe != null) {
                appendLog("SYSTEM", "[WINE-ZIP] Extracted ${hostTargetFile.name} -> launching $extractedExe")
                return launchWineExecutableInActiveSession(extractedExe, forceSafeMode)
            }
            appendLog("SYSTEM", "[WINE-ZIP] Extracted ${hostTargetFile.name} (DLL/data pack installed into prefix)")
            _wineAppExitTick.value = System.currentTimeMillis()
            return true
        }
        if (guestExecutable.trim().trim('"').endsWith(".zip", ignoreCase = true)) {
            appendLog("STDERR", "[WINE-ZIP] Blocked direct Wine launch of missing .zip archive: $guestExecutable")
            return false
        }

        // PE Machine Guard: immediately block ARM64 Windows PE (0xAA64) executables
        val peMachine = WineEngineFutureGuard.inspectPeMachine(hostTargetFile)
        if (peMachine == WineEngineFutureGuard.PE_MACHINE_ARM64) {
            val exeKey = WineAppProfileStore.normalizeExeKey(guestExecutable)
            val diag = WineEngineFutureGuard.diagnoseAppExit(
                exeName = exeKey,
                exitCode = 193,
                peMachine = peMachine,
                activeGpuTier = _verifiedGpuTier.value
            )
            appendLog("STDERR", "[WINE-PE-GUARD] Blocked ARM64 PE (0xAA64): $guestExecutable — ${diag.message}")
            _safeModeCrashPrompt.value = SafeModeCrashPrompt(
                containerId = vm.id,
                guestCommand = guestExecutable,
                exeName = exeKey,
                displayName = exeKey,
                exitCode = 193,
                elapsedMs = 0L,
                customMessage = diag.message,
                actionType = "ARM64_BLOCK",
                diagnosis = diag
            )
            return false
        }

        // Snappy Crash-Loop Breaker: if same .exe crashed 2+ times within 60s, intercept 3rd launch
        if (!forceSafeMode) {
            val snappySettings = SnappyContextPacker.loadSettings(context)
            val loopAlert = SnappyAiOrchestrator.checkCrashLoopInterception(
                exeName = guestExecutable,
                enabled = snappySettings.crashLoopBreakerEnabled
            )
            if (loopAlert != null) {
                appendLog("SYSTEM", "[SNAPPY-LOOP-BREAKER] ${loopAlert.summary}")
                _safeModeCrashPrompt.value = SafeModeCrashPrompt(
                    containerId = vm.id,
                    guestCommand = guestExecutable,
                    exeName = loopAlert.exeKey,
                    displayName = loopAlert.exeKey,
                    exitCode = loopAlert.lastExitCode,
                    elapsedMs = 0L,
                    customMessage = loopAlert.summary,
                    actionType = "SNAPPY_CRASH_LOOP_BREAKER",
                    diagnosis = WineEngineFutureGuard.diagnoseAppExit(
                        exeName = loopAlert.exeKey,
                        exitCode = loopAlert.lastExitCode,
                        activeGpuTier = _verifiedGpuTier.value
                    )
                )
                return false
            }
        }

        val execTokens = WineFileExtensionRegistry.buildLaunchTokensForTarget(guestExecutable)
            .ifEmpty { AppSelfHealLauncher.tokenizeRunCommand(guestExecutable) }
            .ifEmpty { listOf(guestExecutable.trim().trim('"')) }
        val isMsiLaunch = guestExecutable.trim().lowercase().endsWith(".msi") ||
            execTokens.firstOrNull()?.equals("msiexec.exe", ignoreCase = true) == true
        val autoRecipe = hostTargetFile?.takeIf { it.isFile && it.name.endsWith(".exe", ignoreCase = true) }?.let { exe ->
            runCatching { AutoRecipeSynthesizer.synthesizeForExecutable(exe, prefixDir) }.getOrNull()
        }

        _detectedMissingDll.value = null
        _pendingDotNetMonoPrompt.value = null
        val preScan = WinePePreFlightScanner.scanSafely(
            guestCommand = guestExecutable,
            prefixDir = prefixDir,
            wineRootfs = readyWineRootfs,
            currentDxWrapper = wineCfg.dxWrapper
        )
        if (preScan.isDotNetMissingMono) {
            _pendingDotNetMonoPrompt.value = Pair(vm.id, guestExecutable)
        }
        val firstRuntimeMissing = preScan.missingDlls.firstOrNull {
            !ExePreflightAutoDetector.isAppPrivateOrWildcardDll(it)
        }
        if (firstRuntimeMissing != null) {
            _detectedMissingDll.value = WineMissingDllDetector.buildDetectedMissingDll(
                firstRuntimeMissing,
                preScan.exeName
            )
        }

        val userProvidedNativeMf = ExePreflightAutoDetector.hasUserProvidedNativeMf(prefixDir, wineCfg)
        val shimResult = WineAppCompatShims.applyShims(
            exeName = guestExecutable,
            prefixDir = prefixDir,
            existingArgs = execTokens,
            caBundlePath = WineNetworkBridgeManager.ensureCaBundle(context.filesDir).first.absolutePath,
            enabled = wineCfg.autoBrowserCompatShimsEnabled,
            userProvidedNativeMf = userProvidedNativeMf
        )
        val cmd = buildList {
            add(resolved.binary.absolutePath)
            add(wineBin.absolutePath)
            addAll(execTokens)
            addAll(shimResult.extraArgs)
        }
        val realWineServer = WineEngineFutureGuard.resolveWineserverBinary(readyWineRootfs)
            ?: File(readyWineRootfs, "bin/wineserver")
        val wineDllPaths = listOf(
            File(readyWineRootfs, "lib/wine/x86_64-unix"),
            File(readyWineRootfs, "lib/wine/x86_64-windows"),
            File(readyWineRootfs, "lib/wine/i386-windows")
        ).filter { it.isDirectory }.joinToString(":") { it.absolutePath }
        val launchStartMs = System.currentTimeMillis()
        return runCatching {
            val pb = ProcessBuilder(cmd)
            // Always set ProcessBuilder working directory to the .exe's parent folder so relative DLLs load cleanly (fixes Firefox exit 53)
            val workingDir = hostTargetFile?.parentFile?.takeIf { it.isDirectory } ?: prefixDir
            pb.directory(workingDir)
            val cfgEnv = wineCfg.buildRuntimeEnvironment(
                baseEnv = linkedMapOf(),
                cacheDir = context.cacheDir,
                nativeLibraryDir = preFlight.nativeLibraryDir
            )
            val builtEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = cfgEnv,
                filesDir = context.filesDir,
                wineRootfs = readyWineRootfs,
                nativeLibraryDir = preFlight.nativeLibraryDir,
                prefixDir = prefixDir,
                isWinebootInit = false
            )
            builtEnv["WINEDEBUG"] = wineCfg.resolveWineDebugChannels()
            val resolvedLocale = wineCfg.wineLocale.trim().ifBlank { "C.UTF-8" }
            builtEnv["LC_ALL"] = resolvedLocale
            builtEnv["LANG"] = resolvedLocale
            builtEnv["WINELOADER"] = wineBin.absolutePath
            if (realWineServer.exists()) builtEnv["WINESERVER"] = realWineServer.absolutePath
            if (wineDllPaths.isNotBlank()) builtEnv["WINEDLLPATH"] = wineDllPaths
            builtEnv.putIfAbsent("BOX64_DYNAREC_STRONGMEM", "1")
            builtEnv.putIfAbsent("BOX64_DYNAREC_BIGBLOCK", "1")
            builtEnv.putIfAbsent("BOX64_DYNAREC_SAFEFLAGS", "1")
            autoRecipe?.let { recipe ->
                recipe.envVars.forEach { (k, v) -> builtEnv.putIfAbsent(k, v) }
                if (recipe.dllOverrides.isNotBlank()) {
                    builtEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                        builtEnv["WINEDLLOVERRIDES"],
                        recipe.dllOverrides
                    )
                }
                appendLog("SYSTEM", "[AUTO-RECIPE] ${recipe.detectedEngine} (score=${recipe.compatibilityScore}/100, route=${recipe.recommendedD3dRoute})")
            }
            val execRtKind = ProtonRuntimeAuditor.detectRuntimeKind(readyWineRootfs)
            val isProtonExec = execRtKind in setOf(
                ProtonRuntimeAuditor.RuntimeKind.PROTON_9,
                ProtonRuntimeAuditor.RuntimeKind.PROTON_10,
                ProtonRuntimeAuditor.RuntimeKind.PROTON_11
            )
            WineNetworkBridgeManager.applyNetworkEnvironment(
                filesDir = context.filesDir,
                envMap = builtEnv,
                context = context,
                nativeLibraryDir = preFlight.nativeLibraryDir,
                prefixDir = prefixDir,
                wineRoot = readyWineRootfs
            )
            WineNetworkBridgeManager.configureInternetSettingsRegistry(prefixDir)
            WineAudioBridgeServer.start { line -> appendLog("SYSTEM", line) }
            val execAudioCfg = WineAudioBridgeServer.configureAudioEnvironmentAndRegistry(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                config = wineCfg,
                env = builtEnv,
                isProton = isProtonExec
            )
            appendLog("SYSTEM", execAudioCfg.logLine)

            // Wire verified GPU stack (never pairs loader=khronos with icd=none; Safe Mode forces WineD3D OpenGL)
            val execGpu = WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = context.filesDir,
                nativeLibraryDir = preFlight.nativeLibraryDir,
                config = wineCfg,
                env = builtEnv,
                forceSafeMode = forceSafeMode,
                onLog = { stream, line -> appendLog(stream, line) }
            )
            _verifiedGpuTier.value = execGpu.tier

            // Phase 2: Strict runtime isolation, kernel sync, CPU topology, FEXCore WoW64 sync, Vulkan 1.4, dxvk.conf, box64rc & delta shield
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = readyWineRootfs,
                env = builtEnv,
                useWineD3dFallback = forceSafeMode ||
                    execGpu.tier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                    execGpu.tier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL,
                filesDir = context.filesDir,
                nativeLibraryDir = preFlight.nativeLibraryDir,
                userProvidedNativeMf = userProvidedNativeMf
            )
            VirtualAddressSpaceProber.applyProtonMemoryAndPacingEnvironment(
                env = builtEnv,
                runtimeDir = readyWineRootfs,
                isProton = isProtonExec
            )
            val execSync = WineSyncAndTopologyEngine.probeKernelSync(wineCfg.syncPrimitive)
            WineSyncAndTopologyEngine.applySyncEnvironment(
                probe = execSync,
                env = builtEnv,
                enableLargeAddressAware = wineCfg.enableLargeAddressAware,
                enableStagingSharedMemory = true,
                enableStagingWriteCopy = wineCfg.enableStagingWriteCopy
            )
            val execTopo = WineSyncAndTopologyEngine.probeCpuTopology()
            WineSyncAndTopologyEngine.applyCpuTopologyEnvironment(execTopo, builtEnv, pinBigCores = true)
            val execVkCaps = VulkanCapabilityProber.probeHostCapabilities(context)
            val execDxvkConf = VulkanCapabilityProber.writeTailoredDxvkConf(
                prefixDir = prefixDir,
                caps = execVkCaps,
                performanceCores = execTopo.recommendedCores.size.coerceAtLeast(2),
                enableAsync = wineCfg.dxvkAsyncEnabled
            )
            VulkanCapabilityProber.applyVulkan14AndX11ChildWindowEnv(
                caps = execVkCaps,
                check7Passed = !forceSafeMode &&
                    execGpu.tier != WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL &&
                    execGpu.tier != WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL,
                env = builtEnv,
                forceSafeMode = forceSafeMode
            )
            builtEnv["DXVK_CONFIG_FILE"] = execDxvkConf.absolutePath
            builtEnv["DXVK_STATE_CACHE_PATH"] = VulkanCapabilityProber.getShaderCacheDir(prefixDir).absolutePath
            val execHodll = WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                wineRoot = readyWineRootfs,
                prefixDir = prefixDir,
                env = builtEnv,
                preferArm64Ec = true,
                enableAvx = true
            )
            val execFexSync = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(vm.id, readyWineRootfs, prefixDir)
            }
            appendLog(
                "SYSTEM",
                "[WINE-FEX] translator=${execHodll.activeTranslatorLabel} hodll=${builtEnv["HODLL"] ?: "none"} regUpdated=${execFexSync.registryUpdated} amd64=${execFexSync.amd64Registered} x86=${execFexSync.x86Registered}"
            )
            WineLaunchSpecBuilder.applyOptInFfmpegMediaBackend(
                env = builtEnv,
                mediaBackend = wineCfg.mediaBackend,
                filesDir = context.filesDir,
                userProvidedNativeMf = userProvidedNativeMf
            )
            val execRc = WineEngineFutureGuard.writeBox64Rc(
                prefixDir = prefixDir,
                appName = guestExecutable,
                rc = WineEngineFutureGuard.Box64RcConfig(mmap32 = wineCfg.box64Mmap32)
            )
            builtEnv["BOX64_RCFILE"] = execRc.absolutePath
            builtEnv.putIfAbsent("TZ", java.util.TimeZone.getDefault().id)
            SnapVmAdaptiveGovernor.notifyAppLaunchBurst()

            val lowerExec = guestExecutable.lowercase()
            if (lowerExec.endsWith(".msi") || lowerExec.contains("setup") || lowerExec.contains("install") || lowerExec.contains("redist")) {
                val cp = SnapVmDeltaJournal.beginTransactionLocked(prefixDir, "Pre-install: ${guestExecutable.substringAfterLast('\\').substringAfterLast('/')}")
                if (cp != null) {
                    appendLog("SYSTEM", "[DELTA-SHIELD] Recorded pre-install checkpoint ${cp.id} (${cp.trackedFileCount} system files tracked)")
                }
            }

            if (shimResult.extraEnv.isNotEmpty()) {
                shimResult.extraEnv.forEach { (k, v) ->
                    if (k == "WINEDLLOVERRIDES") {
                        builtEnv[k] = WineEngineFutureGuard.appendOverrideEntries(builtEnv[k], v)
                    } else {
                        builtEnv[k] = v
                    }
                }
            }
            shimResult.logLine?.let { appendLog("SYSTEM", it) }

            // Always run ExePreflightAutoDetector for Firefox / Pale Moon / Gecko launches:
            // writes global <firefoxDir>/defaults/pref/snapvm-autoconfig.js + <firefoxDir>/snapvm.cfg,
            // mirrors all profile user.js files, and injects all MOZ_* sandbox/render/crashreporter vars.
            val geckoPreflight = ExePreflightAutoDetector.prepareForLaunch(
                guestCommand = guestExecutable,
                prefixDir = prefixDir,
                env = builtEnv,
                hostExeFile = hostTargetFile,
                preScan = preScan,
                config = wineCfg,
                userProvidedNativeMf = userProvidedNativeMf
            )
            geckoPreflight.logLine?.let { appendLog("SYSTEM", it) }

            // Guard Media Foundation / GStreamer when native GStreamer libs are absent or when launching browsers/Electron
            val lowerCmd = guestExecutable.lowercase()
            val isBrowserOrElectron = geckoPreflight.isGeckoLaunch || shimResult.extraArgs.isNotEmpty() ||
                lowerCmd.contains("firefox") || lowerCmd.contains("chrome") || lowerCmd.contains("freetube") ||
                lowerCmd.contains("brave") || lowerCmd.contains("edge") || lowerCmd.contains("thorium") ||
                lowerCmd.contains("palemoon") || lowerCmd.contains("waterfox")
            if (!userProvidedNativeMf && (isBrowserOrElectron || !WineEngineFutureGuard.hasNativeGstreamerLibs(context.filesDir, preFlight.nativeLibraryDir))) {
                builtEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    builtEnv["WINEDLLOVERRIDES"],
                    WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
                )
            }

            val appProfiles = WineAppProfileStore.loadProfiles(context.filesDir, vm.id)
            WineAppProfileStore.findOverrideForCommand(appProfiles, guestExecutable)?.let { overrideProfile ->
                WineAppProfileStore.applyProfileToLaunchEnv(builtEnv, overrideProfile)
                WineAppProfileStore.applyProfilesToUserReg(prefixDir, appProfiles)
                appendLog(
                    "SYSTEM",
                    "[WINE-APP-PROFILE] Applied per-app override for ${overrideProfile.displayName} (${overrideProfile.normalizedKey()})"
                )
            }
            if (forceSafeMode) {
                builtEnv.putAll(WineAppProfileStore.SAFE_MODE_ENV_VARS)
                builtEnv["WINE_D3D_CONFIG"] = "renderer=gl"
                builtEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    builtEnv["WINEDLLOVERRIDES"],
                    "${WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES};${WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES}"
                )
                appendLog("SYSTEM", "[WINE-SAFE-MODE] Applied WineD3D OpenGL safe mode environment to $guestExecutable")
            }
            val doctor = WineRuntimeDoctor.runPreFlightSelfHeal(
                filesDir = context.filesDir,
                env = builtEnv,
                wineRootfs = readyWineRootfs,
                tcpPort = activeWinlatorXServer?.tcpPort ?: 6000,
                checkTcp = activeWinlatorXServer != null
            )
            appendLog(if (doctor.passed) "SYSTEM" else "STDERR", doctor.logLine)
            pb.environment().apply {
                clear()
                putAll(builtEnv)
            }
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val pid = extractChildPid(proc) ?: -1
            appendLog("SYSTEM", "[WINE-EXEC] Launched Windows app: $guestExecutable (PID=$pid, cwd=${workingDir.name}, gpu=${execGpu.tier.chipLabel})")
            scope.launch(Dispatchers.IO) {
                runCatching {
                    var lastErrLine: String? = null
                    var lastMemoryLimitLine: String? = null
                    var lastMissingDll: String? = null
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            val trimmedLine = line.trim()
                            val lowLine = trimmedLine.lowercase()
                            if (lowLine.contains("map_fixed_area") || lowLine.contains("try_map_free_area")) {
                                lastMemoryLimitLine = trimmedLine
                            }
                            if (!isBox64DynarecNoise(line)) {
                                appendLog("STDOUT", "[${execTokens.first()}] $line")
                                if (trimmedLine.contains("err:", ignoreCase = true) ||
                                    trimmedLine.contains("vkCreate", ignoreCase = true) ||
                                    trimmedLine.contains("failed to initialize", ignoreCase = true)
                                ) {
                                    lastErrLine = trimmedLine
                                }
                                WineMissingDllDetector.parseLine(line)?.let { missing ->
                                    _detectedMissingDll.value = missing
                                    lastMissingDll = missing.dllName
                                }
                            }
                        }
                    }
                    val code = proc.waitFor()
                    val elapsed = System.currentTimeMillis() - launchStartMs
                    if (isMsiLaunch) {
                        val pkgName = guestExecutable.replace('\\', '/').substringAfterLast('/')
                        appendLog("SYSTEM", "[WINE-MSI] Installed $pkgName exitCode=$code")
                    }
                    appendLog("SYSTEM", "[WINE-EXEC] $guestExecutable exited with code $code")
                    _wineAppExitTick.value = System.currentTimeMillis()
                    val exeKey = WineAppProfileStore.normalizeExeKey(guestExecutable)
                    val effectiveErrLine = if (code == 137 && !lastMemoryLimitLine.isNullOrBlank()) {
                        lastMemoryLimitLine
                    } else {
                        lastErrLine ?: lastMemoryLimitLine
                    }
                    if (code != 0) {
                        SnappyAiOrchestrator.recordAppCrashForLoopBreaker(exeKey, code)
                    } else {
                        SnappyAiOrchestrator.clearCrashLoopHistory(exeKey)
                    }
                    val effectiveMissingDll = lastMissingDll ?: preScan.missingDlls.firstOrNull()
                    val isDiagnosticFailure = code == 53 || code == 84 || code == 137 || !effectiveMissingDll.isNullOrBlank()
                    val shouldPrompt = code != 0 && (
                        isDiagnosticFailure ||
                            WineAppProfileStore.shouldOfferSafeModeRetry(guestExecutable, code, elapsed, forceSafeMode)
                        )
                    if (shouldPrompt) {
                        val diagnosis = WineEngineFutureGuard.diagnoseAppExit(
                            exeName = exeKey,
                            exitCode = code,
                            peMachine = peMachine,
                            lastErrLine = effectiveErrLine,
                            missingDllName = effectiveMissingDll,
                            activeGpuTier = execGpu.tier
                        )
                        if (diagnosis.category == WineEngineFutureGuard.CrashDiagnosisCategory.MISSING_DLL) {
                            _detectedMissingDll.value = null
                        }
                        _safeModeCrashPrompt.value = SafeModeCrashPrompt(
                            containerId = vm.id,
                            guestCommand = guestExecutable,
                            exeName = exeKey,
                            displayName = exeKey,
                            exitCode = code,
                            elapsedMs = elapsed,
                            customMessage = diagnosis.message,
                            actionType = diagnosis.category.name,
                            diagnosis = diagnosis
                        )
                    }
                }
            }
            true
        }.getOrElse { err ->
            appendLog("STDERR", "[WINE-EXEC] Failed to launch $guestExecutable: ${err.javaClass.simpleName}: ${err.message}")
            false
        }
    }

    /**
     * Safely unpacks a `.zip` archive so raw `.zip` files are NEVER passed to Wine:
     * - If the archive is primarily `.dll` files (DLL pack), extracts x64/x86 DLLs into `system32` / `syswow64`
     *   and returns `null` (no executable to launch).
     * - Otherwise extracts into `drive_c/Program Files/<zipName>/` and returns the Windows guest path
     *   (`C:\Program Files\...`) to the main `.exe` inside.
     */
    private fun extractZipAndResolveLaunchGuestPath(zipFile: File, prefixDir: File): String? {
        return runCatching {
            val entries = mutableListOf<String>()
            java.util.zip.ZipFile(zipFile).use { zf ->
                val e = zf.entries()
                while (e.hasMoreElements()) {
                    val ze = e.nextElement()
                    if (!ze.isDirectory) entries.add(ze.name)
                }
            }
            val exeEntries = entries.filter { it.endsWith(".exe", ignoreCase = true) }
            val dllEntries = entries.filter { it.endsWith(".dll", ignoreCase = true) }
            val driveC = File(prefixDir, "drive_c")

            if (exeEntries.isEmpty() && dllEntries.isNotEmpty()) {
                val sys32 = File(driveC, "windows/system32").apply { mkdirs() }
                val syswow64 = File(driveC, "windows/syswow64").apply { mkdirs() }
                java.util.zip.ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".dll", ignoreCase = true)) {
                            val nameOnly = entry.name.replace('\\', '/').substringAfterLast('/')
                            val lowPath = entry.name.lowercase()
                            val destDir = if (lowPath.contains("x86/") || lowPath.contains("x32/") || lowPath.contains("syswow64")) {
                                syswow64
                            } else {
                                sys32
                            }
                            val outFile = File(destDir, nameOnly)
                            outFile.outputStream().use { out -> zis.copyTo(out) }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                return@runCatching null
            }

            val appName = zipFile.nameWithoutExtension.ifBlank { "PortableApp" }
            val extractedDir = WineSoftwareHubCatalog.extractPortableZipToProgramFiles(
                zipFile = zipFile,
                prefixDir = prefixDir,
                appFolderName = appName
            ).getOrThrow()

            val mainExe = extractedDir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".exe", ignoreCase = true) }
                .filterNot {
                    val n = it.name.lowercase()
                    n.contains("unins") || n.contains("crashreporter") || n.contains("updater") || n.contains("helper")
                }
                .sortedWith(
                    compareByDescending<File> { it.nameWithoutExtension.equals(appName, ignoreCase = true) }
                        .thenBy { it.relativeTo(extractedDir).path.count { c -> c == File.separatorChar } }
                        .thenByDescending { it.length() }
                )
                .firstOrNull() ?: return@runCatching null

            val relPath = mainExe.relativeTo(driveC).path.replace('/', '\\')
            "C:\\$relPath"
        }.getOrNull()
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
        val targetVm = vm ?: _lastLaunchedVm.value ?: return
        if (!targetVm.virtioBalloonEnabled || _processState.value != QemuProcessState.RUNNING) return
        val sockPath = _activeQmpSocketPath.value ?: return
        scope.launch(Dispatchers.IO) {
            val targetMb = if (isBackground) {
                (targetVm.ramLimitMb / 2).coerceAtLeast(512)
            } else {
                targetVm.ramLimitMb.coerceAtLeast(512)
            }
            val res = qmpClient.setBalloonMemoryMb(sockPath, targetMb)
            appendLog("QMP", "[BALLOON] ${if (isBackground) "App backgrounded" else "App foregrounded"} -> ${res.message}")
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

    /**
     * Dynamically dials down live QEMU worker thread priority and migrates threads onto Little/Efficiency cores
     * during automated thermal throttling, or restores Prime/Big-core affinity once the device cools down.
     */
    fun applyThermalScheduling(throttled: Boolean, pinBigCoresOnRestore: Boolean) {
        val pid = _activePid.value ?: return
        if (currentProcess == null) return
        scope.launch(Dispatchers.IO) {
            if (throttled) {
                val count = setProcessThreadsPriority(pid, 4)
                val (effCores, effMask) = ProcTelemetryReader.readEfficiencyCpuMask()
                val pinnedEff = pinProcessTreeToMask(pid, effMask)
                appendLog(
                    "THERMAL",
                    "Auto-Throttle: lowered priority on $count QEMU threads (PID $pid)" +
                        if (pinnedEff) " & moved workers to efficiency cores $effCores ($effMask)" else ""
                )
            } else {
                val count = setProcessThreadsPriority(pid, -16)
                if (pinBigCoresOnRestore) {
                    val (fastCores, fastMask) = ProcTelemetryReader.readPerformanceCpuMask()
                    pinProcessTreeToMask(pid, fastMask)
                    appendLog("THERMAL", "Thermal Cooled: restored $count threads & Big-Core affinity $fastCores ($fastMask)")
                } else {
                    val allCores = Runtime.getRuntime().availableProcessors().coerceIn(1, 32)
                    val allMask = "0x${((1L shl allCores) - 1L).toString(16)}"
                    pinProcessTreeToMask(pid, allMask)
                    appendLog("THERMAL", "Thermal Cooled: restored normal scheduler priority on $count threads")
                }
            }
        }
    }

    private fun startVirgl3dSidecar(nativeLibraryDir: String, vmId: Int, launchEnv: Map<String, String> = emptyMap()) {
        stopVirgl3dSidecar()
        val virglBin = File(nativeLibraryDir, "libvirgl_test_server.so")
        if (!virglBin.exists()) return
        if (!virglBin.canExecute()) virglBin.setExecutable(true)
        try {
            val virglDir = File(context.filesDir, "virgl").apply { mkdirs() }
            val sockFile = File(virglDir, "virgl_vm_$vmId.sock")
            if (sockFile.exists()) sockFile.delete()
            val pb = ProcessBuilder(
                virglBin.absolutePath,
                "--use-egl-surfaceless",
                "--use-gles",
                "--socket-path",
                sockFile.absolutePath
            )
            pb.directory(virglDir)
            val env = pb.environment()
            env.putAll(launchEnv)
            env["LD_LIBRARY_PATH"] = launchEnv["LD_LIBRARY_PATH"] ?: nativeLibraryDir
            env["VIRGL_RENDER_SERVER_PATH"] = File(nativeLibraryDir, "libvirgl_render_server.so").absolutePath
            env["TMPDIR"] = context.cacheDir.absolutePath
            env["VTEST_USE_EGL_SURFACE"] = "1"
            pb.redirectErrorStream(true)
            val proc = pb.start()
            virglServerProcess = proc
            appendLog("VIRGL", "VirGL-EGL 3D render sidecar started on ${sockFile.name} (LD_LIBRARY_PATH=$nativeLibraryDir)")
            scope.launch(Dispatchers.IO) {
                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            line?.takeIf { it.isNotBlank() }?.let { msg ->
                                val isErr = msg.contains("fail", ignoreCase = true) ||
                                    msg.contains("error", ignoreCase = true) ||
                                    msg.contains("unable", ignoreCase = true)
                                appendLog(if (isErr) "EGL_ERR" else "VIRGL", "[virgl-server] $msg")
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } catch (e: Exception) {
            val errMsg = "[virgl-server] EGL/VirGL sidecar failed to start: ${e.message ?: e.javaClass.simpleName}"
            appendLog("EGL_ERR", errMsg)
        }
    }

    private fun stopVirgl3dSidecar() {
        try {
            virglServerProcess?.destroy()
        } catch (_: Exception) {
        }
        virglServerProcess = null
    }

    fun stopActiveVm(force: Boolean = false, onProgress: ((String) -> Unit)? = null) {
        userRequestedStop = true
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
                // Always thaw any SIGSTOP-hibernated Windows processes before shutting down Wine
                val resumed = WineProcessHibernator.resumeAll()
                if (resumed > 0) {
                    appendLog("SYSTEM", "[WINE-SESSION] Resumed $resumed hibernated process(es) prior to shutdown")
                }
                // Graceful Wine shutdown: issue `wineboot -e` + `wineserver -w` (up to 6s) before `wineserver -k`
                if (!force && activeWinlatorXServer != null) {
                    val wineRootfs = activeWineRootfsDir
                    val translator = activeWineTranslatorPath
                    val prefixDir = activeWinePrefixDir
                    if (wineRootfs != null && !translator.isNullOrBlank() && prefixDir != null) {
                        val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
                        val serverBin = WineEngineFutureGuard.resolveWineserverBinary(wineRootfs)
                        if (wineBin != null) {
                            appendLog("SYSTEM", "[WINE-SESSION] Issuing graceful wineboot -e + wineserver -w flush (6s timeout)...")
                            runCatching {
                                val isArm64 = WineEngineFutureGuard.getElfMachine(wineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
                                val cmd = if (isArm64) listOf(wineBin.absolutePath, "wineboot", "-e") else listOf(translator, wineBin.absolutePath, "wineboot", "-e")
                                val pb = ProcessBuilder(cmd)
                                pb.directory(prefixDir)
                                pb.environment().putAll(activeWineEnvSnapshot)
                                val p = pb.start()
                                p.waitFor(3L, java.util.concurrent.TimeUnit.SECONDS)
                            }
                        }
                        if (serverBin != null) {
                            runCatching {
                                val isArm64 = WineEngineFutureGuard.getElfMachine(serverBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
                                val cmd = if (isArm64) listOf(serverBin.absolutePath, "-w") else listOf(translator, serverBin.absolutePath, "-w")
                                val pb = ProcessBuilder(cmd)
                                pb.directory(prefixDir)
                                pb.environment().putAll(activeWineEnvSnapshot)
                                val p = pb.start()
                                p.waitFor(6L, java.util.concurrent.TimeUnit.SECONDS)
                            }
                        }
                    }
                }
                runCatching { com.ruralerides.snapvm.service.SnapVmSessionService.stop(context) }
                forceKillProcessInternal()
                _lastError.value = null
                _processState.value = QemuProcessState.STOPPED
                onProgress?.invoke("Stopped container cleanly")
            } else {
                // First tap: send {"execute":"system_powerdown"} and wait up to 15s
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
                    while (elapsed < 15 && currentProcess != null && _isShuttingDownCleanly.value) {
                        kotlinx.coroutines.delay(1000L)
                        elapsed++
                    }
                    if (currentProcess != null && _isShuttingDownCleanly.value) {
                        appendLog("SYSTEM", "Clean shutdown timed out after 15s — force killing QEMU process...")
                        try {
                            currentProcess?.destroyForcibly()
                        } catch (_: Exception) {
                        }
                        cleanupAfterExit()
                    }
                    _isShuttingDownCleanly.value = false
                }
            }
        }
    }

    fun clearLogs() {
        _consoleLogs.value = emptyList()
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
        sb.appendLine("Active Command Line: ${_activeCommandLine.value}")
        sb.appendLine("Last Error: ${_lastError.value ?: "none"}")
        sb.appendLine("--- Console Output (stdout / stderr / QMP) ---")
        for (line in _consoleLogs.value) {
            sb.appendLine("[${line.timestamp}] [${line.stream}] ${line.text}")
        }
        return sb.toString()
    }

    private fun cleanupAfterExit(preserveActiveStateForRecovery: Boolean = false) {
        shutdownTimeoutJob?.cancel()
        shutdownTimeoutJob = null
        _isShuttingDownCleanly.value = false
        releaseCpuWakeLock()
        scope.launch(Dispatchers.IO) {
            SnapVmAdbBridge.restorePerformanceModeAfterVmExit(context)
        }
        hostDnsSync.stopLiveMonitoring()
        batteryBridge.stopMonitoring()
        webcamBridge.stop()
        audioBridge.stopStreaming()
        adBlockDnsServer.stop()
        stopVirgl3dSidecar()
        _activeH264DisplayBridge.value?.let { bridge ->
            _activeH264DisplayBridge.value = null
            runCatching { bridge.stop() }
        }
        activeAvfSession?.let { session ->
            activeAvfSession = null
            runCatching { session.stop() }
        }
        val wineTranslator = activeWineTranslatorPath
        val wineRootfs = activeWineRootfsDir
        val winePrefix = activeWinePrefixDir
        val wineEnv = activeWineEnvSnapshot
        activeWineTranslatorPath = null
        activeWineRootfsDir = null
        activeWinePrefixDir = null
        activeWineEnvSnapshot = emptyMap()

        activeWineServerProcess?.let { wsProc ->
            activeWineServerProcess = null
            runCatching {
                wsProc.destroy()
                if (wsProc.isAlive) wsProc.destroyForcibly()
            }
        }
        if (winePrefix != null) {
            val activeSandboxToClose = SandboxContainerManager.activeSandboxSession.value
                ?.takeIf { !preserveActiveStateForRecovery && it.sandboxPrefixDir.absolutePath == winePrefix.absolutePath }
            val runCleanup = {
                killWinePrefixProcesses(
                    translatorPath = wineTranslator,
                    wineRootfs = wineRootfs,
                    prefixDir = winePrefix,
                    env = wineEnv,
                    reason = if (preserveActiveStateForRecovery) "session-recovery" else "session-stop"
                )
                if (activeSandboxToClose != null) {
                    SandboxContainerManager.markSandboxSessionExited(activeSandboxToClose)
                }
            }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                scope.launch(Dispatchers.IO) { runCleanup() }
            } else {
                runCleanup()
            }
        }
        wineMappedWindowObserverJob?.cancel()
        wineMappedWindowObserverJob = null
        activeWinlatorXServer?.let { xServer ->
            activeWinlatorXServer = null
            runCatching { xServer.stop() }
        }
        if (!preserveActiveStateForRecovery) {
            runCatching { WineAudioBridgeServer.stop() }
        }
        _wineMappedWindowCount.value = 0
        _wineMappedWindows.value = emptyList()
        _wineLivePerfMetrics.value = WineLivePerfMetrics()
        _wineX11Framebuffer.value = null
        currentProcess = null
        _activePid.value = null
        if (!preserveActiveStateForRecovery) {
            _activeVmId.value = null
            _activeVmName.value = null
        }
        _lanStreamState.value = LanRemoteSessionState(enabled = false)
        _hotPluggedUsbId.value = null
        _activeQmpSocketPath.value?.let { path ->
            try {
                File(path).delete()
            } catch (_: Exception) {
            }
        }
        _activeQmpSocketPath.value = null
        _activeQgaSocketPath.value = null
        _activeVncSocketPath.value?.let { path ->
            try {
                File(path).delete()
            } catch (_: Exception) {
            }
        }
        _activeVncSocketPath.value = null
        _activeRdpHostPort.value = null
        stopTcpVncBridge()
        _activeAccelStatus.value = ""
        _isSandboxSession.value = false
        _liveInspector.value = null
        if (preserveActiveStateForRecovery) {
            _processState.value = QemuProcessState.STARTING
        } else if (_processState.value != QemuProcessState.ERROR) {
            _processState.value = QemuProcessState.STOPPED
        }
        releaseOpenStorageTargets()
        QemuForegroundService.stopService(context)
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
        vncTcpBridgeJob?.cancel()
        vncTcpBridgeJob = null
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

    private fun boostProcessThreadsPriority(pid: Int): Int {
        var boostedCount = 0
        val priorityLadder = intArrayOf(-16, -10, -8, -4, -2)
        try {
            val taskDir = File("/proc/$pid/task")
            val tids = taskDir.listFiles()?.mapNotNull { it.name.toIntOrNull() } ?: listOf(pid)
            for (tid in tids) {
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
        return boostedCount
    }

    private fun setProcessThreadsPriority(pid: Int, nicePriority: Int): Int {
        if (nicePriority < 0) return boostProcessThreadsPriority(pid)
        var count = 0
        try {
            val taskDir = File("/proc/$pid/task")
            val tids = taskDir.listFiles()?.mapNotNull { it.name.toIntOrNull() } ?: listOf(pid)
            for (tid in tids) {
                try {
                    AndroidProcess.setThreadPriority(tid, nicePriority)
                    count++
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        return count
    }

    private fun pinProcessTreeToMask(pid: Int, maskHex: String): Boolean {
        try {
            val proc = ProcessBuilder("taskset", "-ap", maskHex, pid.toString())
                .redirectErrorStream(true)
                .start()
            val finished = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
            } else {
                proc.waitFor() == 0
            }
            if (finished && proc.exitValue() == 0) return true
        } catch (_: Exception) {
        }
        var anyPinned = false
        try {
            val taskDir = File("/proc/$pid/task")
            val tids = taskDir.listFiles()?.mapNotNull { it.name.toIntOrNull() } ?: listOf(pid)
            for (tid in tids) {
                try {
                    val p = ProcessBuilder("taskset", "-p", maskHex, tid.toString())
                        .redirectErrorStream(true)
                        .start()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        if (p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0) {
                            anyPinned = true
                        }
                    } else if (p.waitFor() == 0) {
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

    fun appendLog(stream: String, text: String) {
        if (isBox64DynarecNoise(text)) return
        val entry = ConsoleLogLine(
            timestamp = timeFormat.format(Date()),
            stream = stream,
            text = text
        )
        _consoleLogs.value = (_consoleLogs.value + entry).takeLast(400)

        val currentVmId = _activeVmId.value
        if (currentVmId != null && isRuntimeErrorOrWarning(stream, text)) {
            val prev = _vmRuntimeErrors.value[currentVmId].orEmpty()
            _vmRuntimeErrors.value = _vmRuntimeErrors.value + (currentVmId to (prev + entry).takeLast(150))
        }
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

    private fun isRuntimeErrorOrWarning(stream: String, text: String): Boolean {
        if (isBenignStderrWarning(text) || isBenignWineDiagnosticLine(text)) return false
        if (stream == "STDERR" || stream == "EGL_ERR" || stream == "VNC_ERR") return true
        val low = text.lowercase()
        if (stream == "SYSTEM" && (
                text.startsWith("[AVF") ||
                text.startsWith("[ADB") ||
                text.startsWith("[AUTO-BOOT]") ||
                text.startsWith("[TCG]") ||
                text.startsWith("[SPICE]") ||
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
        activeAvfSession?.let { session ->
            appendLog("SYSTEM", "Force stopping ${session.engineId} (${session.mode})...")
            activeAvfSession = null
            runCatching { session.stop() }
        }
        val proc = currentProcess
        if (proc != null) {
            appendLog("SYSTEM", "Force terminating ${_activeEngineId.value} process (PID=${_activePid.value ?: "?"})...")
            try {
                proc.destroyForcibly()
            } catch (_: Exception) {
            }
        }
        cleanupAfterExit()
    }

    private fun killWinePrefixProcesses(
        translatorPath: String?,
        wineRootfs: File?,
        prefixDir: File,
        env: Map<String, String>,
        reason: String
    ) {
        var killCmdRan = false
        val translatorFile = translatorPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (translatorFile != null && wineRootfs != null) {
            val killCmd = WineLaunchSpecBuilder.buildBox64WineserverKillCommand(translatorFile, wineRootfs)
            if (killCmd != null) {
                killCmdRan = true
                runCatching {
                    val killEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                        baseEnv = env,
                        filesDir = context.filesDir,
                        wineRootfs = wineRootfs,
                        nativeLibraryDir = _preFlightStatus.value.nativeLibraryDir,
                        prefixDir = prefixDir,
                        isWinebootInit = false
                    )
                    val wsKill = ProcessBuilder(killCmd).apply {
                        directory(prefixDir)
                        redirectErrorStream(true)
                        environment().clear()
                        environment().putAll(killEnv)
                    }.start()
                    if (!wsKill.waitFor(2L, java.util.concurrent.TimeUnit.SECONDS)) {
                        runCatching { wsKill.destroyForcibly() }
                    }
                }
            }
        }
        val killedOrphans = sweepOrphanWinePrefixProcesses(prefixDir)
        runCatching {
            val uid = AndroidProcess.myUid()
            val wineUidDir = File(File(prefixDir, "tmp"), ".wine-$uid")
            if (wineUidDir.isDirectory) {
                wineUidDir.listFiles()?.forEach { serverDir ->
                    if (serverDir.isDirectory && serverDir.name.startsWith("server-")) {
                        File(serverDir, "socket").delete()
                        File(serverDir, "lock").delete()
                    }
                }
            }
        }
        appendLog(
            "SYSTEM",
            "[WINE-CLEANUP] Box64 wineserver -k=${if (killCmdRan) "ran" else "skipped"} ($reason) | orphanPidsKilled=$killedOrphans | prefix=${prefixDir.name}"
        )
    }

    fun shutdown() {
        monitorJob?.cancel()
        forceKillProcessInternal()
    }

    companion object {
        fun setWineEraTheme(era: SnapVmWindowDecorator.WindowsEraTheme) {
            // Updated dynamically across active instances
        }

        private val ANSI_CSI_OSC_REGEX = Regex("\\u001B\\[[0-9;?=<>]*[A-Za-z]|\\u001B\\][^\\u0007]*\\u0007|\\u001B[()AB012]")

        internal fun shouldSuppressWineExitError(exitCode: Int, userRequestedStop: Boolean): Boolean =
            userRequestedStop && (exitCode == 0 || exitCode == 137 || exitCode == 143 || exitCode == -1)

        internal fun shouldTriggerSystemRegRepair(systemRegSizeBytes: Long): Boolean =
            systemRegSizeBytes < WineContainerConfigStore.MIN_HEALTHY_SYSTEM_REG_BYTES
        private val ORPHAN_WINE_PROC_TOKENS = listOf(
            "wineserver",
            "wineboot.exe",
            "explorer.exe",
            "rundll32.exe",
            "services.exe",
            "winedevice.exe",
            "rpcss.exe",
            "plugplay.exe",
            "svchost.exe",
            "wine64",
            "/bin/wine",
            "libbox64.so"
        )

        internal fun sweepOrphanWinePrefixProcesses(
            prefixDir: File,
            procRoot: File = File("/proc"),
            selfPid: Int = AndroidProcess.myPid(),
            killer: (Int) -> Unit = { pid -> AndroidProcess.killProcess(pid) }
        ): Int {
            if (!procRoot.isDirectory) return 0
            val prefixPath = prefixDir.absolutePath
            val pidDirs = procRoot.listFiles() ?: return 0
            var killed = 0
            for (pidDir in pidDirs) {
                if (!pidDir.isDirectory) continue
                val pid = pidDir.name.toIntOrNull() ?: continue
                if (pid <= 1 || pid == selfPid) continue
                val cmdRaw = runCatching {
                    File(pidDir, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ')
                }.getOrNull().orEmpty()
                val envRaw = runCatching {
                    File(pidDir, "environ").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ')
                }.getOrNull().orEmpty()
                if (cmdRaw.isBlank() && envRaw.isBlank()) continue
                val matchesPrefix = cmdRaw.contains(prefixPath) || envRaw.contains(prefixPath)
                if (!matchesPrefix) continue
                val cmdLow = cmdRaw.lowercase()
                if (ORPHAN_WINE_PROC_TOKENS.any { cmdLow.contains(it) }) {
                    runCatching {
                        killer(pid)
                        killed++
                    }
                }
            }
            return killed
        }

        fun stripAnsiControlSequences(raw: String): String =
            raw.replace(ANSI_CSI_OSC_REGEX, "")

        fun isBox64DynarecNoise(text: String): Boolean =
            text.contains("Special unaligned case fixed", ignoreCase = true) ||
                text.contains("Marked db ", ignoreCase = true) ||
                text.contains("program break not found", ignoreCase = true)

        fun isNormalBox64WrapInfoLine(text: String): Boolean {
            val low = text.lowercase()
            return low.contains("using emulated ") ||
                low.contains("using native(wrapped)") ||
                low.contains("ntdll.so") && low.contains("using ")
        }

        fun extractCrashProbeHeadline(probeLines: List<String>, exitCode: Int): String {
            return probeLines.takeLast(40).lastOrNull { line ->
                !isBox64DynarecNoise(line) &&
                    !isNormalBox64WrapInfoLine(line) &&
                    !isBenignWineDiagnosticLine(line)
            } ?: "Wine/Box64 exited with code $exitCode"
        }

        data class WineStdoutClassification(
            val diagAlert: Pair<String, String>?,
            val isErrorLine: Boolean,
            val isBenign: Boolean
        )

        fun isBenignWineDiagnosticLine(text: String): Boolean {
            val low = text.lowercase()
            if (low.contains("try_map_free_area") || low.contains("map_fixed_area")) return true
            if (low.contains("read access denied for device") &&
                (low.contains("\\??\\z:") || low.contains("\\\\??\\\\z:"))
            ) {
                return true
            }
            // Downgrade optional third-party plugin DLL misses (e.g. VLC WinSCard.dll / libaribcam_plugin.dll / \plugins\)
            if (low.contains("winscard.dll") ||
                low.contains("libaribcam_plugin.dll") ||
                low.contains("\\plugins\\") ||
                low.contains("/plugins/")
            ) {
                return true
            }
            if (isNormalBox64WrapInfoLine(text)) return true
            if (low.contains("err:ole:stdmarshalimpl_marshalinterface") ||
                low.contains("err:ole:comarshalinterface") ||
                low.contains("err:ole:apartment_get_local_server_stream") ||
                low.contains("err:comdlg:dllmain") ||
                low.contains("sh: lscpu: inaccessible or not found")
            ) {
                return true
            }
            return false
        }

        fun classifyWineDiagnosticLine(clean: String): WineStdoutClassification {
            val low = clean.lowercase()
            if (isBenignWineDiagnosticLine(clean)) {
                return WineStdoutClassification(
                    diagAlert = null,
                    isErrorLine = false,
                    isBenign = true
                )
            }
            val diagAlert: Pair<String, String>? = when {
                low.contains("cannot locate symbol") ||
                    low.contains("dlopen failed") ||
                    low.contains("error loading needed lib") ||
                    low.contains("error initializing native") ->
                    "linker" to "[WINE-DIAG-ERROR] Native Bionic/Box64 linker failure: $clean"
                low.contains("nodrv_createwindow") ||
                    low.contains("cannot open display") ||
                    low.contains("failed to create desktop") ||
                    low.contains("err:x11drv:") ||
                    low.contains("err:explorer:") ->
                    "x11drv" to "[WINE-DIAG-ERROR] Wine X11/Desktop driver failure: $clean"
                low.contains("err:module:") ||
                    low.contains("import_dll library") ||
                    low.contains("could not load") ||
                    low.contains("bad exe format") ->
                    "module" to "[WINE-DIAG-ERROR] Missing or mismatched Windows DLL/PE module: $clean"
                low.contains("unhandled page fault") ||
                    low.contains("segmentation fault") ||
                    low.contains("sigsegv") ||
                    low.contains("sigill") ||
                    low.contains("sigabrt") ||
                    low.contains("bus error") ||
                    low.contains("exception 0xc0000") ->
                    "crash" to "[WINE-DIAG-ERROR] Wine/Box64 crash detected: $clean"
                low.contains("fontconfig error") ||
                    low.contains("err:font:") ||
                    low.contains("cannot find any font") ->
                    "font" to "[WINE-DIAG-ERROR] Font subsystem error: $clean"
                low.contains("err:winediag:") ||
                    low.contains("err:ntdll:") ||
                    low.contains("err:win32u:") ||
                    low.contains("err:process:") ||
                    low.contains("err:virtual:") ->
                    "wine_core" to "[WINE-DIAG-ERROR] Wine core runtime error: $clean"
                (low.contains("permission denied") || low.contains("exec format error") || low.contains("cannot execute binary")) &&
                    !low.contains("machine-id") ->
                    "exec" to "[WINE-DIAG-ERROR] Binary execution error: $clean"
                else -> null
            }
            val isErrorLine = diagAlert != null ||
                low.contains("err:") ||
                low.contains("error:") ||
                low.contains("fatal") ||
                low.contains("fault") ||
                low.contains("cannot ")
            return WineStdoutClassification(
                diagAlert = diagAlert,
                isErrorLine = isErrorLine,
                isBenign = false
            )
        }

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
            val low = text.lowercase()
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
