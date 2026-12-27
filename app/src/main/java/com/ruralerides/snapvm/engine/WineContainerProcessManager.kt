package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process as AndroidProcess
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.service.SnapVmSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dedicated Process Manager for **Wine / Proton Containers ONLY** (`EngineMode.WINE_CONTAINER`).
 *
 * Strictly isolated from [QemuProcessManager]:
 * - Owns its own `[SNAPVM-X11]` display server (`DISPLAY=127.0.0.1:0`), PulseAudio bridge (`127.0.0.1:4713`),
 *   `wine_prefixes/` storage directories, `wineboot --init`, Box64/FEXCore ELF arch routing,
 *   Vulkan/DXVK/Mali driver wiring, `bionic_arm64_sysroot` `LD_LIBRARY_PATH`, `.reg` sanitizers,
 *   `[WINE-CRASH-PROBE]`, and `wineserver -k` cleanup.
 * - Exposes strictly Wine-scoped UI state (`wineRuntimeState`, `wineLogs`, `wineErrorBanner`,
 *   `activeWineContainerId`, `wineX11Framebuffer`, etc.) so Wine errors and logs can NEVER
 *   leak onto the Virtual Machines tab or VNC viewer.
 */
class WineContainerProcessManager(
    private val context: Context,
    private val safHelper: SafStorageHelper,
    private val scope: CoroutineScope
) {
    private val timeFormatThreadLocal = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }
    private val logUpdateLock = Any()
    private val hostDnsSync = AndroidHostDnsSync(context)

    private val _wineLogs = MutableStateFlow<List<ConsoleLogLine>>(emptyList())
    val wineLogs: StateFlow<List<ConsoleLogLine>> = _wineLogs.asStateFlow()

    private val _wineRuntimeState = MutableStateFlow(QemuProcessState.STOPPED)
    val wineRuntimeState: StateFlow<QemuProcessState> = _wineRuntimeState.asStateFlow()

    private val _activeWineContainerId = MutableStateFlow<Int?>(null)
    val activeWineContainerId: StateFlow<Int?> = _activeWineContainerId.asStateFlow()

    private val _activeWineContainerName = MutableStateFlow<String?>(null)
    val activeWineContainerName: StateFlow<String?> = _activeWineContainerName.asStateFlow()

    private val _activeWineEngineId = MutableStateFlow(VirtualizationEngineType.FEX_WINE_DXVK)
    val activeWineEngineId: StateFlow<String> = _activeWineEngineId.asStateFlow()

    private val _activeWineAccelStatus = MutableStateFlow("")
    val activeWineAccelStatus: StateFlow<String> = _activeWineAccelStatus.asStateFlow()

    private val _activeWinePid = MutableStateFlow<Int?>(null)
    val activeWinePid: StateFlow<Int?> = _activeWinePid.asStateFlow()

    private val _activeWineCommandLine = MutableStateFlow("")
    val activeWineCommandLine: StateFlow<String> = _activeWineCommandLine.asStateFlow()

    private val _wineErrorBanner = MutableStateFlow<String?>(null)
    val wineErrorBanner: StateFlow<String?> = _wineErrorBanner.asStateFlow()

    private val _wineLastExitCode = MutableStateFlow<Int?>(null)
    val wineLastExitCode: StateFlow<Int?> = _wineLastExitCode.asStateFlow()

    private val _wineContainerErrors = MutableStateFlow<Map<Int, List<ConsoleLogLine>>>(emptyMap())
    val wineContainerErrors: StateFlow<Map<Int, List<ConsoleLogLine>>> = _wineContainerErrors.asStateFlow()

    private val _lastLaunchedContainer = MutableStateFlow<VirtualMachineEntity?>(null)
    val lastLaunchedContainer: StateFlow<VirtualMachineEntity?> = _lastLaunchedContainer.asStateFlow()

    private val _wineAudioMuted = MutableStateFlow(false)
    val wineAudioMuted: StateFlow<Boolean> = _wineAudioMuted.asStateFlow()

    private val _wineX11Framebuffer = MutableStateFlow<ImageBitmap?>(null)
    val wineX11Framebuffer: StateFlow<ImageBitmap?> = _wineX11Framebuffer.asStateFlow()

    private val _activeXServerFlow = MutableStateFlow<WinlatorXServer?>(null)
    val activeXServerFlow: StateFlow<WinlatorXServer?> = _activeXServerFlow.asStateFlow()

    private val _activeVncClientFlow = MutableStateFlow<VncClient?>(null)
    val activeVncClientFlow: StateFlow<VncClient?> = _activeVncClientFlow.asStateFlow()

    private val _activeDisplayBackend = MutableStateFlow(WineDisplayBackend.SNAPVM_X11)
    val activeDisplayBackend: StateFlow<WineDisplayBackend> = _activeDisplayBackend.asStateFlow()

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

    private var currentProcess: Process? = null
    private var activeXServer: WinlatorXServer? = null
    private var activeVncClient: VncClient? = null
    private var activeTigerVncProcess: Process? = null
    private var activeTigerVncFrameListener: VncClient.NativeFrameListener? = null
    private var activeVncObserverJob: Job? = null
    @Volatile
    private var activeWineDisplayLease: SnapDisplayPortPool.DisplayLease? = null
    private var activeWineServerProcess: Process? = null
    private var wineMappedWindowObserverJob: Job? = null
    private var monitorJob: Job? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var userRequestedStop: Boolean = false
    private var lastLogStream: String? = null
    private var lastLogText: String? = null
    private var lastLogAtMs: Long = 0L
    @Volatile
    private var processLaunchedAtMs: Long = 0L
    @Volatile
    private var activeWineTranslatorPath: String? = null
    @Volatile
    private var activeWineRootfsDir: File? = null
    @Volatile
    private var activeWinePrefixDir: File? = null
    @Volatile
    private var activeWineEnvSnapshot: Map<String, String> = emptyMap()
    @Volatile
    private var hwSignalRetryStage: Int = 0
    @Volatile
    private var activeHwSafeStageLabel: String = "Standard"

    private val launchInFlight = AtomicBoolean(false)
    private val inFlightContainerIds = ConcurrentHashMap.newKeySet<Int>()
    private val uacLiveRegSyncedPrefixes = ConcurrentHashMap.newKeySet<String>()
    private val containerLaunchMutex = Mutex()

    init {
        activeManagerInstances.add(this)
    }

    fun isWineSessionActive(): Boolean =
        activeXServer?.isRunning() == true || activeVncClient != null

    private fun isWineAbstractUnixDisplayBound(): Boolean =
        activeXServer?.isAbstractUnixListening() == true

    private fun isWineTcpDisplayBound(): Boolean =
        if (activeVncClient != null) true else activeXServer?.isTcpListening() != false

    private fun isWineFsUnixDisplayBound(): Boolean =
        activeXServer?.isFilesystemUnixListening() == true

    private fun activeWineDisplayNumber(): Int =
        activeWineDisplayLease?.displayNumber ?: activeXServer?.displayNumber ?: 1

    fun copyActiveX11Bitmap(): android.graphics.Bitmap? =
        activeXServer?.copyCurrentFramebuffer()
            ?: activeXServer?.latestNativeBitmap()
            ?: activeVncClient?.copyCurrentFramebuffer()

    fun isLaunchInFlight(containerId: Int? = null): Boolean =
        if (containerId != null) {
            inFlightContainerIds.contains(containerId) || launchInFlight.get()
        } else {
            launchInFlight.get()
        }

    fun dismissSafeModeCrashPrompt() {
        _safeModeCrashPrompt.value = null
    }

    fun clearDetectedMissingDll() {
        _detectedMissingDll.value = null
    }

    fun dismissPendingDotNetMonoPrompt() {
        _pendingDotNetMonoPrompt.value = null
    }

    fun setAudioMuted(muted: Boolean) {
        _wineAudioMuted.value = muted
        WineAudioBridgeServer.isMuted = muted
    }

    fun toggleAudioMute(): Boolean {
        val next = !_wineAudioMuted.value
        _wineAudioMuted.value = next
        WineAudioBridgeServer.isMuted = next
        return next
    }

    fun sendWinePointerEvent(buttonMask: Int, x: Int, y: Int) {
        val srv = activeXServer
        if (srv != null) {
            srv.injectPointerEvent(x, y, buttonMask)
        } else {
            activeVncClient?.sendPointerEvent(buttonMask, x, y)
        }
    }

    fun sendWinePointerButtonState(buttonBit: Int, pressed: Boolean) {
        val srv = activeXServer
        if (srv != null) {
            srv.injectPointerButtonState(buttonBit, pressed)
        } else {
            activeVncClient?.setPointerButtonState(buttonBit, pressed)
        }
    }

    fun sendWineMultiTouchEvent(pointers: List<WinlatorXServer.TouchPointerSample>) {
        activeXServer?.injectMultiTouchEvent(pointers)
    }

    fun sendWineKeyEvent(keysym: Int, down: Boolean) {
        val srv = activeXServer
        if (srv != null) {
            srv.injectKeyEvent(keysym, down)
        } else {
            activeVncClient?.sendKeyEvent(keysym, down)
        }
    }

    fun focusWineWindow(windowId: Int) {
        activeXServer?.focusAndRaiseWindow(windowId)
    }

    fun toggleMinimizeWineWindow(windowId: Int) {
        activeXServer?.toggleMinimizeWindow(windowId)
    }

    fun toggleMaximizeWineWindow(windowId: Int) {
        activeXServer?.toggleMaximizeWindow(windowId)
    }

    fun closeWineWindow(windowId: Int) {
        activeXServer?.closeWindowById(windowId)
    }

    fun snapWineWindowLeft(windowId: Int) {
        activeXServer?.snapWindowLeft(windowId)
    }

    fun snapWineWindowRight(windowId: Int) {
        activeXServer?.snapWindowRight(windowId)
    }

    fun tileWineWindows() {
        activeXServer?.tileAllWindows()
    }

    fun cascadeWineWindows() {
        activeXServer?.cascadeAllWindows()
    }

    fun minimizeAllWineWindows() {
        activeXServer?.minimizeAllWindows()
    }

    fun toggleAlwaysOnTopWineWindow(windowId: Int) {
        activeXServer?.toggleAlwaysOnTop(windowId)
    }

    fun setWineEraTheme(era: SnapVmWindowDecorator.WindowsEraTheme) {
        activeXServer?.activeEraTheme = era
    }

    fun clearErrorsForContainer(containerId: Int) {
        _wineContainerErrors.value = _wineContainerErrors.value + (containerId to emptyList())
    }

    fun clearLogs() {
        _wineLogs.value = emptyList()
        _wineErrorBanner.value = null
    }

    fun clearWineRuntimeError() {
        _wineErrorBanner.value = null
        if (_wineRuntimeState.value == QemuProcessState.ERROR) {
            _wineRuntimeState.value = QemuProcessState.STOPPED
        }
    }

    fun appendLog(stream: String, text: String) {
        if (isBox64DynarecNoise(text)) return
        val timestamp = timeFormatThreadLocal.get()?.format(Date()) ?: "00:00:00.000"
        val entry = ConsoleLogLine(
            timestamp = timestamp,
            stream = stream,
            text = text
        )
        val nowMs = System.currentTimeMillis()
        synchronized(logUpdateLock) {
            if (stream == lastLogStream && text == lastLogText && (nowMs - lastLogAtMs) < 2_500L) {
                return
            }
            lastLogStream = stream
            lastLogText = text
            lastLogAtMs = nowMs
            _wineLogs.value = (_wineLogs.value + entry).takeLast(400)
            val curId = _activeWineContainerId.value
            if (curId != null && (stream == "STDERR" || stream == "ERROR") && !isBenignWineDiagnosticLine(text)) {
                val prev = _wineContainerErrors.value[curId].orEmpty()
                _wineContainerErrors.value = _wineContainerErrors.value + (curId to (prev + entry).takeLast(150))
            }
            if (curId != null) {
                runCatching {
                    SnapLinuxContainerLogStore.appendWineAuto(context.filesDir, curId.toString(), "[$stream] $text")
                }
            }
        }
    }

    /**
     * Records a Wine/Box64 process exit cleanly inside Wine-only state.
     * Used by the live process monitor and directly testable for exit codes such as `1` or `139`.
     */
    internal fun recordWineProcessExit(
        exitCode: Int,
        stderrLines: List<String> = emptyList(),
        userStopped: Boolean = false
    ) {
        val normalizedExit = normalizeWineExitCode(exitCode, userStopped)
        _wineLastExitCode.value = normalizedExit
        if (shouldSuppressWineExitError(exitCode, userStopped)) {
            val rawSuffix = if (exitCode != 0) " (normalized from raw code $exitCode)" else ""
            appendLog("SYSTEM", "[EXIT] Wine/Box64 stopped cleanly by user request (code 0)$rawSuffix")
            _wineErrorBanner.value = null
            _wineRuntimeState.value = QemuProcessState.STOPPED
            return
        }
        appendLog("SYSTEM", "[EXIT] Wine/Box64 exited with code $exitCode")
        if (exitCode != 0) {
            val stderrTail = stderrLines.filter { it.isNotBlank() && !isBenignWineDiagnosticLine(it) }
                .takeLast(3)
                .joinToString(" | ")
            val msg = if (stderrTail.isNotBlank()) {
                "[WINE-CRASH-PROBE] Wine/Box64 exited (code $exitCode): $stderrTail"
            } else {
                "[WINE-CRASH-PROBE] Wine/Box64 exited with code $exitCode"
            }
            appendLog("STDERR", msg)
            _wineErrorBanner.value = msg
            _wineRuntimeState.value = QemuProcessState.ERROR
        } else {
            _wineRuntimeState.value = QemuProcessState.STOPPED
        }
    }

    fun playWineTestSound(onComplete: ((Boolean, String) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val started = WineAudioBridgeServer.start { line -> appendLog("SYSTEM", line) }
            val played = WineAudioBridgeServer.playTestSoundTone()
            val endpoint = WineAudioBridgeServer.currentServerEndpoint()
            val msg = if (played) {
                "[WINE-AUDIO] Test sound played via AudioTrack ($endpoint, 48kHz stereo)"
            } else {
                "[WINE-AUDIO] Audio bridge $endpoint active=$started; audio hardware unavailable in current environment"
            }
            appendLog("SYSTEM", msg)
            onComplete?.invoke(played, msg)
        }
    }

    fun restartWineExplorerDesktop(vm: VirtualMachineEntity): Boolean {
        val cfg = runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
        val cmd = WineToolsLauncher.buildRestartExplorerCommand(cfg)
        return launchWineExecutableInActiveSession(vm, cmd)
    }

    fun forceKillHungWineAppsAndRestartDesktop(
        vm: VirtualMachineEntity,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        scope.launch(Dispatchers.IO) {
            val prefixDir = EngineModeRouter.winePrefixDir(context.filesDir, vm.id)
            if (!prefixDir.isDirectory) {
                onComplete?.invoke(false, "Prefix directory not initialized yet.")
                return@launch
            }
            val killed = restartActiveWineserver(prefixDir)
            delay(450L)
            val cfg = runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
            val relaunched = launchWineExecutableInActiveSession(vm, WineToolsLauncher.buildRestartExplorerCommand(cfg))
            val msg = when {
                relaunched -> "Killed hung Wine apps via wineserver -k and restarted SnapVM desktop."
                killed -> "Ran wineserver -k to terminate hung apps."
                else -> "No active wineserver process to terminate."
            }
            appendLog("SYSTEM", "[WINE-STABILITY] $msg")
            onComplete?.invoke(killed || relaunched, msg)
        }
    }

    fun repairWineRegistryAndShortcuts(vm: VirtualMachineEntity, onResult: ((Boolean, String) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val prefixDir = EngineModeRouter.winePrefixDir(context.filesDir, vm.id)
            if (!prefixDir.isDirectory) {
                onResult?.invoke(false, "Container prefix has not been initialized yet.")
                return@launch
            }
            val nativeLibDir = context.applicationInfo.nativeLibraryDir ?: ""
            val wineCfg = WineContainerConfigStore.loadOrCreate(context, vm)
            val resolvedRuntime = Box64WineRootfsHelper.resolveRuntimeForContainer(context, wineCfg)
            val readyWineRootfs = resolvedRuntime?.rootfsDir ?: Box64WineRootfsHelper.findReadyWineRootfs(context)
            val effectiveTranslatorPref = if (resolvedRuntime?.slot == BionicWineRuntimeOption.PROTON_11_ARM64EC &&
                wineCfg.translatorEngine == WineTranslatorOption.AUTO
            ) {
                WineTranslatorOption.FEX_EMU
            } else {
                wineCfg.translatorEngine
            }
            val resolved = WineUserspaceTranslatorPipeline.resolveTranslator(
                nativeLibraryDir = nativeLibDir,
                filesDir = context.filesDir,
                preference = effectiveTranslatorPref
            )
            if (readyWineRootfs == null || resolved == null) {
                onResult?.invoke(false, "Wine runtime or Box64/FEX translator not installed.")
                return@launch
            }
            val wineBin = WineEngineFutureGuard.resolveWineBinary(readyWineRootfs)
                ?: File(readyWineRootfs, "bin/wine")
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = linkedMapOf(),
                filesDir = context.filesDir,
                wineRootfs = readyWineRootfs,
                nativeLibraryDir = nativeLibDir,
                prefixDir = prefixDir,
                isWinebootInit = false,
                displayNumber = activeWineDisplayNumber()
            )
            val netDiag = WineNetworkBridgeManager.applyNetworkEnvironment(
                filesDir = context.filesDir,
                envMap = env,
                context = context,
                nativeLibraryDir = nativeLibDir
            )
            appendLog("SYSTEM", netDiag.logLine)
            appendLog("SYSTEM", "[WINE-REPAIR] Running wineboot -u and regsvr32 COM/OLE registration for ${vm.name}...")
            val okBoot = runCatching {
                val bootCmd = buildArchRoutedWineCommand(resolved.binary, wineBin, listOf("wineboot", "-u"))
                val pb = ProcessBuilder(bootCmd)
                pb.directory(prefixDir)
                pb.environment().apply { clear(); putAll(env) }
                pb.redirectErrorStream(true)
                val p = pb.start()
                p.waitFor(45L, TimeUnit.SECONDS)
            }.getOrDefault(false)
            for (dll in WineToolsLauncher.CORE_DXDIAG_REPAIR_DLLS) {
                runCatching {
                    val regCmd = buildArchRoutedWineCommand(resolved.binary, wineBin, listOf("regsvr32", "/s", dll))
                    val pb = ProcessBuilder(regCmd)
                    pb.directory(prefixDir)
                    pb.environment().apply { clear(); putAll(env) }
                    pb.redirectErrorStream(true)
                    val p = pb.start()
                    p.waitFor(15L, TimeUnit.SECONDS)
                }
            }
            if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                WineSoftwareHubCatalog.applyCoreFontSubstitutes(prefixDir)
                WineContainerConfigStore.ensureWineDriversAndCleanX11Reg(prefixDir)
                WineAudioBridgeServer.syncWineAudioDriverRegistry(prefixDir, wineCfg)
            }
            val healthy = WineNetworkBridgeManager.ensureWineComRegistryHealthy(prefixDir)
            val msg = when {
                healthy -> "Windows COM/OLE registry, dxdiagn.dll & CLSID_ShellLink verified healthy."
                okBoot -> "Registry update & dxdiagn.dll registration completed."
                else -> "Registry repair ran with warnings — inspect logs for details."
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

    fun launchContainer(
        vm: VirtualMachineEntity,
        recoveryAttemptCount: Int = 0,
        sandboxSnapshotMode: Boolean = false
    ) {
        if (!EngineModeRouter.isWineContainer(vm)) {
            val msg = "[WINE-ROUTER] Refused to launch QEMU VM '${vm.name}' inside WineContainerProcessManager."
            appendLog("STDERR", msg)
            return
        }
        if (!launchInFlight.compareAndSet(false, true)) {
            appendLog(
                "SYSTEM",
                "[WINE-LAUNCH-GUARD] Ignored duplicate concurrent launch for container #${vm.id} ('${vm.name}') — launch already in flight"
            )
            return
        }
        inFlightContainerIds.add(vm.id)
        scope.launch(Dispatchers.IO) {
            containerLaunchMutex.withLock {
                try {
                    launchContainerInternal(vm, recoveryAttemptCount, sandboxSnapshotMode)
                } finally {
                    inFlightContainerIds.remove(vm.id)
                    launchInFlight.set(false)
                }
            }
        }
    }

    private suspend fun launchContainerInternal(
        vm: VirtualMachineEntity,
        recoveryAttemptCount: Int = 0,
        sandboxSnapshotMode: Boolean = false
    ) {
        if (currentProcess != null || activeXServer != null) {
            forceKillContainerInternal()
        }
        userRequestedStop = false
        if (recoveryAttemptCount == 0) {
            hwSignalRetryStage = 0
            activeHwSafeStageLabel = "Standard"
        }
        _wineErrorBanner.value = null
        _lastLaunchedContainer.value = vm
        _activeWineContainerId.value = vm.id
        _activeWineContainerName.value = vm.name
        _activeWineEngineId.value = VirtualizationEngineType.FEX_WINE_DXVK
        _wineContainerErrors.value = _wineContainerErrors.value + (vm.id to emptyList())
        _wineRuntimeState.value = QemuProcessState.STARTING

        val nativeLibDir = context.applicationInfo.nativeLibraryDir ?: ""
        // Refresh nativeLibraryDir-backed SONAME aliases FIRST so APK updates (new /data/app/~~<hash>/ path)
        // relink cleanly in place instead of appearing as 138 dangling symlinks to purgeBrokenBionicSysrootLibraries.
        if (File(context.filesDir, "bionic_arm64_sysroot/usr/lib").isDirectory || nativeLibDir.isNotBlank()) {
            runCatching {
                WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, nativeLibDir)
            }
            runCatching {
                SnapVirgl3dSidecar.ensureRuntimeSonameAliases(context.filesDir, nativeLibDir)
            }
        }
        val purgedBrokenSos = purgeBrokenBionicSysrootLibraries(context.filesDir)
        if (purgedBrokenSos.isNotEmpty()) {
            appendLog(
                "SYSTEM",
                "[WINE-HW-HEAL] Purged ${purgedBrokenSos.size} broken/0-byte sysroot .so file(s) before launch: ${purgedBrokenSos.take(5).joinToString(", ")} — re-syncing aliases & missing packages..."
            )
            runCatching {
                WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, nativeLibDir)
            }
            val sysLibAfterRepair = File(context.filesDir, "bionic_arm64_sysroot/usr/lib")
            val packagesToResync = resolvePackagesToResyncAfterSysrootPurge(
                purgedSos = purgedBrokenSos,
                sysLibAfterRepair = sysLibAfterRepair
            )
            if (packagesToResync.isNotEmpty()) {
                appendLog(
                    "SYSTEM",
                    "[WINE-HW-HEAL] Re-syncing ${packagesToResync.size} Bionic sysroot package(s) after purge: ${packagesToResync.joinToString(", ")}"
                )
                WinlatorSysrootProvisioner.ensureSpecificTermuxBionicPackages(
                    filesDir = context.filesDir,
                    packages = packagesToResync,
                    onProgress = { msg -> appendLog("SYSTEM", "[WINE-HW-HEAL] $msg") }
                ).onFailure { err ->
                    appendLog("STDERR", "[WINE-HW-HEAL] Package re-sync warning: ${err.message}")
                }
                runCatching {
                    WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, nativeLibDir)
                }
            }
        }

        val prelaunchWineCfg = WineContainerConfigStore.loadOrCreate(context, vm)
        val resolvedContainerRuntime = Box64WineRootfsHelper.resolveRuntimeForContainer(context, prelaunchWineCfg)
        val readyWineRootfs = resolvedContainerRuntime?.rootfsDir ?: Box64WineRootfsHelper.findReadyWineRootfs(context)
        if (readyWineRootfs == null || !Box64WineRootfsHelper.hasRealWineElfBinaries(readyWineRootfs)) {
            val errMsg = "Wine Runtime Pack Required: Android Bionic Vanilla Wine / Proton ELF binaries are not installed yet. Open Wine -> Binaries to download Wine, Box64/FEXCore, & Bionic ARM64 Sysroot."
            appendLog("STDERR", errMsg)
            _wineErrorBanner.value = errMsg
            _wineRuntimeState.value = QemuProcessState.ERROR
            return
        }
        if (resolvedContainerRuntime?.didFallback == true && !resolvedContainerRuntime.warningMessage.isNullOrBlank()) {
            val warn = "[RUNTIME-FALLBACK] ${resolvedContainerRuntime.warningMessage}"
            appendLog("SYSTEM", warn)
        } else if (resolvedContainerRuntime != null) {
            val slotSource = if (resolvedContainerRuntime.requestedSlot != null) "pinned" else "global-default"
            appendLog(
                "SYSTEM",
                "[WINE-RUNTIME-SLOT] Container '${vm.name}' resolved slot=${resolvedContainerRuntime.slot.label} (${readyWineRootfs.name}, source=$slotSource)"
            )
        }

        val loaderAudit = WineEngineFutureGuard.auditWineLoader(readyWineRootfs)
        appendLog("SYSTEM", loaderAudit.logLine)

        val engine = VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.FEX_WINE_DXVK)
        val primaryTarget = if (vm.primaryImageUri.isNotBlank()) {
            safHelper.resolveForQemuProcess(vm.primaryImageUri, readOnly = false) { msg -> appendLog("SYSTEM", msg) }
        } else {
            null
        }
        val primaryPath = primaryTarget?.pathForQemu.orEmpty()

        val plan = try {
            if (engine is FexWineDxvkGamingEngine) {
                engine.prepareLaunchPlanForContainer(
                    context = context,
                    vm = vm,
                    nativeLibraryDir = nativeLibDir,
                    primaryImagePath = primaryPath,
                    preResolvedRuntimeDir = readyWineRootfs
                )
            } else {
                engine.prepareLaunchPlan(
                    context = context,
                    vm = vm,
                    nativeLibraryDir = nativeLibDir,
                    kvmAccessible = false,
                    primaryImagePath = primaryPath,
                    driverIsoPath = null,
                    uefiBiosPath = null,
                    qmpSocketPath = null,
                    sharedFolderHostPath = safHelper.resolveDirectoryPathForQemu(vm.sharedFolderUri),
                    kernelPath = null,
                    initrdPath = null,
                    dtbPath = null,
                    guestAgentSocketPath = null,
                    audioStreamWavPath = null,
                    qemuCapabilities = QemuCapabilities(),
                    vncUnixSocketPath = null,
                    loadVmTag = null,
                    sandboxSnapshotMode = false,
                    luksPassphrase = null,
                    lanVncBindAll = false
                )
            }
        } catch (e: Exception) {
            val err = e.message ?: "Failed to prepare Wine container launch plan"
            appendLog("STDERR", "[WINE-PLAN] $err")
            _wineErrorBanner.value = err
            _wineRuntimeState.value = QemuProcessState.ERROR
            return
        }

        val binaryFile = File(plan.binaryPath)
        if (!QemuVirtualizationEngine.isValidElfBinary(binaryFile)) {
            val err = "Wine translator/loader ELF binary missing at ${binaryFile.absolutePath}."
            appendLog("STDERR", err)
            _wineErrorBanner.value = err
            _wineRuntimeState.value = QemuProcessState.ERROR
            return
        }
        if (!binaryFile.canExecute()) {
            binaryFile.setExecutable(true)
        }

        val dnsSync = hostDnsSync.syncNow()
        appendLog(
            "SYSTEM",
            "[NET] Synced live Android DNS (${dnsSync.hostDetectedCount} host + fallback) -> ${dnsSync.resolvConfFile.name}: ${dnsSync.activeDnsServers.joinToString(", ")}"
        )
        hostDnsSync.startLiveMonitoring { updated ->
            appendLog(
                "SYSTEM",
                "[NET] Host network changed — updated ${updated.resolvConfFile.name}: ${updated.activeDnsServers.joinToString(", ")}"
            )
        }

        EngineModeRouter.ensureWorkspaceDirectories(context.filesDir)
        val basePrefixDir = EngineModeRouter.winePrefixDir(context.filesDir, vm.id).apply { mkdirs() }
        val activeSandbox = SandboxContainerManager.getActiveSandboxForContainer(vm.id)
            ?: if (sandboxSnapshotMode) {
                val created = SandboxContainerManager.createSandboxSession(
                    cacheDir = context.cacheDir,
                    sourceContainerId = vm.id,
                    sourcePrefixDir = basePrefixDir,
                    targetHostExe = null,
                    fallbackGuestCommand = "explorer.exe"
                )
                if (created.success && created.session != null) {
                    appendLog("SYSTEM", "[SNAPVM-SANDBOX] ${created.message}")
                    created.session
                } else {
                    appendLog("STDERR", "[SNAPVM-SANDBOX] Could not arm disposable sandbox: ${created.message}")
                    null
                }
            } else {
                null
            }
        val prefixDir = if (activeSandbox != null) {
            SandboxContainerManager.enforceHostStorageIsolation(activeSandbox.sandboxPrefixDir)
            activeSandbox.sandboxPrefixDir
        } else {
            basePrefixDir
        }
        val preSweepKilled = sweepOrphanWinePrefixProcesses(prefixDir)
        var staleSocketsRemoved = 0
        runCatching {
            val uid = AndroidProcess.myUid()
            val wineUidDir = File(File(prefixDir, "tmp"), ".wine-$uid")
            if (wineUidDir.isDirectory) {
                wineUidDir.listFiles()?.forEach { serverDir ->
                    if (serverDir.isDirectory && serverDir.name.startsWith("server-")) {
                        if (File(serverDir, "socket").delete()) staleSocketsRemoved++
                        if (File(serverDir, "lock").delete()) staleSocketsRemoved++
                    }
                }
            }
            val prefixTmp = File(prefixDir, "tmp")
            if (prefixTmp.isDirectory) {
                prefixTmp.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.startsWith("snapvm_xshm_") || f.name.endsWith(".reg.tmp"))) {
                        if (f.delete()) staleSocketsRemoved++
                    }
                }
            }
        }
        if (preSweepKilled > 0 || staleSocketsRemoved > 0) {
            appendLog(
                "SYSTEM",
                "[WINE-PRELAUNCH-SWEEP] Cleared orphan processes=$preSweepKilled and stale wineserver/tmp files=$staleSocketsRemoved for ${prefixDir.name}"
            )
        }
        val isWineDirectSafe = vm.customCliFlags.contains("--snapvm-wine-direct-safe")
        val sysRegFilePre = File(prefixDir, "system.reg")
        if (sysRegFilePre.exists() && !WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            if (WineEngineFutureGuard.restoreLatestHealthyRegBackup(prefixDir)) {
                appendLog(
                    "SYSTEM",
                    "[WINE-REG-HEAL] Detected corrupted system.reg in ${prefixDir.name} — restored latest verified registry checkpoint backup cleanly."
                )
            }
        }
        val isSystemRegInitialized = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        val wineCfg = WineContainerConfigStore.loadOrCreate(context, vm)

        runCatching {
            val drivesAudit = WineContainerConfigStore.ensureWineDosDevices(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                config = wineCfg
            )
            appendLog("SYSTEM", drivesAudit.logLine)
            WineContainerConfigStore.syncCatalogToWinePrefix(
                filesDir = context.filesDir,
                containerId = vm.id,
                prefixDir = prefixDir,
                isArm64Wine = WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs)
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

        runCatching { File(context.filesDir, "winlator_sysroot_amd64").deleteRecursively() }
        val wineSysrootDir = File(context.filesDir, "bionic_arm64_sysroot")
        if (WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, nativeLibDir)) {
            appendLog("SYSTEM", "[WINE-BIONIC] Synced native 16KB Bionic .so aliases (libexpat, libfontconfig, libandroid-sysvshm, X11 extensions, GnuTLS, Pulse/ALSA, DRM)")
        }
        val shmX11Report = WinlatorSysrootProvisioner.ensureAndroidSysvShmAndX11Aliases(
            filesDir = context.filesDir,
            nativeLibraryDir = nativeLibDir,
            wineRootfs = readyWineRootfs
        )
        appendLog("SYSTEM", shmX11Report.logLine)
        WinlatorSysrootProvisioner.ensureWineRootfsRelativeTmpPaths(readyWineRootfs)
        val prelaunchArchHeal = WineEngineFutureGuard.healPrefixCrossArchPeMismatch(
            filesDir = context.filesDir,
            wineRoot = readyWineRootfs,
            prefixDir = prefixDir
        ) { stream, msg -> appendLog(stream, msg) }
        if (prelaunchArchHeal.healed) {
            appendLog("SYSTEM", prelaunchArchHeal.logLine)
        }
        WinlatorSysrootProvisioner.populatePrefixSystem32FromWineRootfs(readyWineRootfs, prefixDir)
        runCatching {
            val wireResult = WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
                filesDir = context.filesDir,
                nativeLibraryDir = nativeLibDir,
                prefixDir = prefixDir,
                config = wineCfg,
                resolvedRuntime = resolvedContainerRuntime
            )
            appendLog("SYSTEM", wireResult.logSummary)
        }
        val x11DrvAudit = WinlatorSysrootProvisioner.auditAndRepairWineX11Driver(
            filesDir = context.filesDir,
            wineRootfs = readyWineRootfs,
            prefixDir = prefixDir
        )
        appendLog(if (x11DrvAudit.missingCritical.isEmpty()) "SYSTEM" else "STDERR", x11DrvAudit.logLine)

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
            WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, nativeLibDir)
            fileAudit = WinlatorSysrootProvisioner.auditWineRuntimeFiles(
                filesDir = context.filesDir,
                wineRootfs = readyWineRootfs,
                prefixDir = prefixDir
            )
        }
        val regState = if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) "initialized" else "first-boot-wineboot"
        appendLog(
            "SYSTEM",
            "[WINE-FILES-AUDIT] .so: ${fileAudit.bionicSoCount} Bionic ARM64 + ${fileAudit.wineUnixSoCount} Wine Unix | .dll/.drv: ${fileAudit.sys32DllCount} (x64) + ${fileAudit.syswow64DllCount} (x86) | .exe: ${fileAudit.sys32ExeCount} | missing=${fileAudit.totalMissing} | registry=$regState"
        )
        val requiredCoreFiles = listOf("ntdll.dll", "kernel32.dll", "wineboot.exe", "explorer.exe")
        val missingCoreFiles = requiredCoreFiles.filter { coreFile ->
            val f = File(prefixDir, "drive_c/windows/system32/$coreFile")
            !f.isFile || f.length() == 0L
        }
        if (WineEngineFutureGuard.ensureWine64Alias(readyWineRootfs)) {
            appendLog("SYSTEM", "[WINE-BIN-ALIAS] Provisioned bin/wine64 -> bin/wine alias in ${readyWineRootfs.name}")
        }
        val runtimeLoaderAudit = WineEngineFutureGuard.auditWineLoader(readyWineRootfs)
        val slotName = readyWineRootfs.name.lowercase()
        val slotExpectedArch = when {
            slotName.contains("x86_64") -> "x86_64"
            slotName.contains("arm64ec") || slotName.contains("aarch64") -> "ARM64"
            else -> null
        }
        val detectedWineArch = runtimeLoaderAudit.wineArch
        val isBionicProton = slotName.contains("proton") || slotName.contains("bionic")
        val hasArm64EcWinex11So = listOf(
            "lib/wine/aarch64-unix/winex11.so",
            "lib/wine/aarch64-unix/winex11.drv.so",
            "lib/wine/arm64ec-unix/winex11.so",
            "lib/wine/arm64ec-unix/winex11.drv.so"
        ).any { File(readyWineRootfs, it).exists() }
        val hasValidArm64EcBuild = isBionicProton &&
            detectedWineArch.equals("ARM64", ignoreCase = true) &&
            hasArm64EcWinex11So &&
            missingCoreFiles.isEmpty()

        val archMismatch = !hasValidArm64EcBuild && slotExpectedArch != null && !detectedWineArch.equals(slotExpectedArch, ignoreCase = true)
        val isBrokenBinary = (detectedWineArch == "UNKNOWN" || detectedWineArch == "SCRIPT") && !hasValidArm64EcBuild

        if (missingCoreFiles.isNotEmpty() || archMismatch || isBrokenBinary) {
            val corruptMsg = "[WINE-RUNTIME-CORRUPT] Runtime slot '${readyWineRootfs.name}' is corrupted: missingCoreFiles=$missingCoreFiles, slotExpected=$slotExpectedArch, detectedArch=$detectedWineArch. Aborting launch. Please use 'Wipe & Reinstall Runtime' in Binaries settings."
            appendLog("STDERR", corruptMsg)
            _wineErrorBanner.value = corruptMsg
            recordWineProcessExit(exitCode = -1, stderrLines = listOf(corruptMsg), userStopped = false)
            cleanupAfterExit()
            return
        }


        if (fileAudit.totalMissing > 0) {
            val parts = buildList {
                if (fileAudit.missingSo.isNotEmpty()) add(".so(${fileAudit.missingSo.joinToString(", ")})")
                if (fileAudit.missingDll.isNotEmpty()) add(".dll(${fileAudit.missingDll.joinToString(", ")})")
                if (fileAudit.missingExe.isNotEmpty()) add(".exe(${fileAudit.missingExe.joinToString(", ")})")
            }
            val missingMsg = "[WINE-DIAG-ERROR] Missing runtime files (${fileAudit.totalMissing}): ${parts.joinToString(" | ")}"
            appendLog("STDERR", missingMsg)
            _wineErrorBanner.value = missingMsg
        }

        plan.environmentVars["SNAPVM_WINE_PROBE_NOTES"]?.takeIf { it.isNotBlank() }?.let { notes ->
            appendLog("SYSTEM", "[WINE-PROBE] $notes")
        }

        // Start display backend exclusively for Wine from disjoint pool (:1..:9, TCP 6001..6009).
        // When XORG_TIGER_VNC is selected and an installed Linux container provides Xtigervnc/Xvnc,
        // host real upstream X.Org over loopback TCP + RFB (5921..5929) and seamlessly fall back to
        // Embedded SNAPVM-X11 if unavailable.
        val recentExplorerX11Lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val arm64EcUnmappedFallbackTriggered = java.util.concurrent.atomic.AtomicBoolean(false)
        val lastWineLdPreloadRef = java.util.concurrent.atomic.AtomicReference("")
        activeXServer?.stop()
        activeVncObserverJob?.cancel()
        activeVncObserverJob = null
        activeVncClient?.let { prevVnc ->
            activeTigerVncFrameListener?.let { prevVnc.removeNativeFrameListener(it) }
            activeTigerVncFrameListener = null
            runCatching { prevVnc.disconnect() }
        }
        activeVncClient = null
        _activeVncClientFlow.value = null
        activeTigerVncProcess?.let { proc ->
            activeTigerVncProcess = null
            runCatching { proc.destroy() }
        }
        activeWineDisplayLease?.let { SnapDisplayPortPool.releaseWineDisplay(it.ownerId) }
        activeWineDisplayLease = null
        val wineOwnerKey = "prefix_${vm.id}"
        val effectiveWineRes = wineCfg.screenSize.ifBlank { vm.displayResolution.ifBlank { "1280x720" } }
        val (winW, winH) = QemuCommandBuilder.parseResolution(effectiveWineRes)
        val wallpaperBmp = File(prefixDir, "drive_c/windows/web/wallpaper/snapvm_cyber_wallpaper.bmp")
            .takeIf { it.exists() && it.length() > 54L }
        val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager

        var xServer: WinlatorXServer? = null
        var tigerVncClient: VncClient? = null
        var tigerVncProc: Process? = null
        var wineLease: SnapDisplayPortPool.DisplayLease? = null
        var lastBindError = ""

        if (wineCfg.displayBackend == WineDisplayBackend.XORG_TIGER_VNC) {
            val xorgHostRoot = WineTigerVncBridge.findXorgHostRootfs(context.filesDir)
            if (xorgHostRoot == null) {
                appendLog(
                    "SYSTEM",
                    "[WINE-TIGERVNC] No installed Linux container has Xtigervnc/Xvnc yet — falling back to Embedded SNAPVM-X11."
                )
            } else {
                val prootRes = SnapLinuxContainerEngine.ensureProotBinary(context.applicationContext) { line ->
                    appendLog("SYSTEM", line)
                }
                val prootBin = prootRes.getOrNull()
                if (prootBin == null) {
                    appendLog(
                        "SYSTEM",
                        "[WINE-TIGERVNC] PRoot runtime unavailable (${prootRes.exceptionOrNull()?.message}) — falling back to Embedded SNAPVM-X11."
                    )
                } else {
                    for (attempt in 1..4) {
                        val candidateLease = if (attempt == 1) {
                            SnapDisplayPortPool.acquireWineDisplay(context.cacheDir, wineOwnerKey)
                        } else {
                            SnapDisplayPortPool.advanceWineDisplay(context.cacheDir, wineOwnerKey)
                        } ?: break
                        val rfbPort = WineTigerVncBridge.rfbPortForDisplay(candidateLease.displayNumber)
                        if (!SnapDisplayPortPool.isLoopbackTcpPortFree(rfbPort)) {
                            appendLog("SYSTEM", "[WINE-TIGERVNC] RFB port 127.0.0.1:$rfbPort busy — trying next Wine slot...")
                            SnapDisplayPortPool.releaseWineDisplay(candidateLease.ownerId)
                            continue
                        }
                        val launchScript = WineTigerVncBridge.buildTigerVncLaunchScript(
                            displayNumber = candidateLease.displayNumber,
                            rfbPort = rfbPort,
                            width = winW,
                            height = winH,
                            dpi = wineCfg.resolveEffectiveDpiScale(context),
                            startWindowManager = wineCfg.windowManagerMode == WineWindowManagerMode.SEAMLESS_WINDOWS
                        )
                        val scriptRel = "tmp/snap_wine_tigervnc_${candidateLease.displayNumber}.sh"
                        val guestScript = "/$scriptRel"
                        val wroteOk = runCatching {
                            RootfsSafeIo.safeWriteRootfsText(
                                rootfsDir = xorgHostRoot,
                                relativePath = scriptRel,
                                content = launchScript,
                                executable = true
                            )
                        }.isSuccess
                        if (!wroteOk) {
                            SnapDisplayPortPool.releaseWineDisplay(candidateLease.ownerId)
                            lastBindError = "Could not write TigerVNC launcher script inside ${xorgHostRoot.name}."
                            break
                        }
                        val startedProc = runCatching {
                            val (cmd, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                                prootBinary = prootBin,
                                filesDir = context.filesDir,
                                cacheDir = context.cacheDir,
                                distroRoot = xorgHostRoot,
                                guestCommand = listOf("/bin/sh", guestScript),
                                displayNumber = candidateLease.displayNumber
                            )
                            val vncPb = ProcessBuilder(cmd)
                                .directory(xorgHostRoot)
                                .redirectErrorStream(true)
                            vncPb.environment().putAll(hostEnv)
                            vncPb.start()
                        }.getOrNull()
                        if (startedProc == null) {
                            SnapDisplayPortPool.releaseWineDisplay(candidateLease.ownerId)
                            continue
                        }
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                BufferedReader(InputStreamReader(startedProc.inputStream, Charsets.UTF_8)).use { r ->
                                    var ln: String?
                                    while (r.readLine().also { ln = it } != null) {
                                        val txt = ln?.trim().orEmpty()
                                        if (txt.isNotEmpty()) appendLog("SYSTEM", txt)
                                    }
                                }
                            }
                        }
                        val ready = WineTigerVncBridge.waitForPortsReady(
                            x11Port = candidateLease.tcpPort,
                            rfbPort = rfbPort,
                            process = startedProc,
                            timeoutMs = 10_000L
                        )
                        if (ready) {
                            val vnc = VncClient(scope)
                            vnc.setTurboVideoMode(false)
                            val frameCb = VncClient.NativeFrameListener { bmp, fw, fh ->
                                val curCompose = _wineX11Framebuffer.value
                                if ((curCompose == null || curCompose.width != fw || curCompose.height != fh) && !bmp.isRecycled) {
                                    runCatching {
                                        _wineX11Framebuffer.value = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false).asImageBitmap()
                                    }
                                }
                            }
                            activeTigerVncFrameListener = frameCb
                            vnc.addNativeFrameListener(frameCb)
                            activeVncObserverJob = scope.launch(Dispatchers.IO) {
                                launch {
                                    vnc.connectionState.collect { st ->
                                        if (st is VncConnectionState.Connected && activeVncClient === vnc) {
                                            appendLog(
                                                "SYSTEM",
                                                "[WINE-TIGERVNC] RFB 3.8 TrueColor attached on 127.0.0.1:$rfbPort (${st.width}×${st.height})"
                                            )
                                            if (currentProcess != null && _wineRuntimeState.value == QemuProcessState.STARTING) {
                                                _wineRuntimeState.value = QemuProcessState.RUNNING
                                            }
                                        } else if (st is VncConnectionState.Error && activeVncClient === vnc && !userRequestedStop) {
                                            appendLog("SYSTEM", "[WINE-TIGERVNC WARN] RFB notice: ${st.message}")
                                        }
                                    }
                                }
                                launch {
                                    vnc.guestClipboardText.collect { clipTxt ->
                                        if (SandboxContainerManager.shouldAllowClipboardSync(wineCfg.clipboardSyncEnabled) && !clipTxt.isNullOrEmpty()) {
                                            runCatching {
                                                clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("SnapVM Wine", clipTxt))
                                            }
                                        }
                                    }
                                }
                            }
                            vnc.connect(
                                host = "127.0.0.1",
                                port = rfbPort,
                                retryDurationMs = 12_000L
                            )
                            tigerVncClient = vnc
                            tigerVncProc = startedProc
                            wineLease = candidateLease
                            appendLog(
                                "SYSTEM",
                                "[WINE-TIGERVNC] Using real upstream X.Org from ${xorgHostRoot.parentFile?.name ?: xorgHostRoot.name} (DISPLAY=127.0.0.1:${candidateLease.displayNumber}, RFB=127.0.0.1:$rfbPort)"
                            )
                            break
                        } else {
                            runCatching { startedProc.destroyForcibly() }
                            SnapDisplayPortPool.releaseWineDisplay(candidateLease.ownerId)
                            lastBindError = "TigerVNC failed to bind X11 127.0.0.1:${candidateLease.tcpPort} / RFB 127.0.0.1:$rfbPort."
                            appendLog("SYSTEM", "[WINE-TIGERVNC] $lastBindError — retrying...")
                        }
                    }
                    if (tigerVncClient == null) {
                        appendLog(
                            "SYSTEM",
                            "[WINE-TIGERVNC] Could not start TigerVNC (${lastBindError.ifBlank { "unavailable" }}) — seamlessly falling back to Embedded SNAPVM-X11."
                        )
                    }
                }
            }
        }

        if (tigerVncClient == null) {
            for (attempt in 1..4) {
                val candidateLease = if (attempt == 1) {
                    SnapDisplayPortPool.acquireWineDisplay(context.cacheDir, wineOwnerKey)
                } else {
                    SnapDisplayPortPool.advanceWineDisplay(context.cacheDir, wineOwnerKey)
                } ?: run {
                    lastBindError = "No free Wine X11 display slot in :1–:9 (TCP 6001–6009)."
                    break
                }
                val privateTmpDir = candidateLease.privateSocketTmpDir
                    ?: SnapDisplayPortPool.wineSocketDir(context.cacheDir, wineOwnerKey)
                val candidateServer = WinlatorXServer(
                    screenWidth = winW,
                    screenHeight = winH,
                    displayNumber = candidateLease.displayNumber,
                    containerName = vm.name,
                    wallpaperBmpFile = wallpaperBmp,
                    ownerName = wineCfg.wallpaperOwnerName.ifBlank { "Lord Bradley Callison" },
                    onLog = { stream, msg -> appendLog(stream, msg) },
                    onClientConnected = { clientId ->
                        if (currentProcess != null && _wineRuntimeState.value == QemuProcessState.STARTING) {
                            _wineRuntimeState.value = QemuProcessState.RUNNING
                            appendLog(
                                "SYSTEM",
                                "[SNAPVM-X11] Client #$clientId connected on ${candidateLease.displayEnvTcp} — Wine desktop status switched to RUNNING"
                            )
                        }
                    },
                    onZeroMappedWindowsWarning = { clientId, elapsedSec ->
                        val diagSnap = synchronized(recentExplorerX11Lines) { recentExplorerX11Lines.takeLast(25) }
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
                        val activeSrv = activeXServer
                        val diagMsg = buildUnmappedWindowDiagnostic(
                            elapsedSec = elapsedSec,
                            clientId = clientId,
                            isArm64Ec = WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs),
                            runtimeName = readyWineRootfs.name,
                            shmBlits = activeSrv?.totalShmBlits() ?: 0L,
                            putImageCount = activeSrv?.totalPutImages() ?: 0L,
                            ldPreload = lastWineLdPreloadRef.get(),
                            hasSysvShmOnDisk = WineLaunchSpecBuilder.resolveVerifiedAndroidSysvShmPath(context.filesDir, nativeLibDir) != null
                        )
                        appendLog("SYSTEM", diagMsg)
                        if (elapsedSec >= 10 &&
                            WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs) &&
                            arm64EcUnmappedFallbackTriggered.compareAndSet(false, true) &&
                            currentProcess != null &&
                            activeSrv != null &&
                            !activeSrv.hasMappedWindow()
                        ) {
                            appendLog(
                                "SYSTEM",
                                "[WINE-ARM64EC-FALLBACK] 0 mapped windows @${elapsedSec}s on ${readyWineRootfs.name}; launching winefile.exe fallback shell (no-SHM safe hint)."
                            )
                            launchWineExecutableInActiveSession("winefile.exe")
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
                                clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("SnapVM Wine", text))
                            }
                        }
                    },
                    tmpDirsForSocketCleanup = listOf(
                        privateTmpDir,
                        WineLaunchSpecBuilder.shortTmpDir(context.filesDir),
                        File(context.filesDir, "tmp"),
                        File(context.filesDir, "bionic_arm64_sysroot/tmp")
                    ),
                    filesystemUnixTmpDir = privateTmpDir
                )
                candidateServer.activeEraTheme = SnapVmWindowDecorator.loadSelectedEra(context)
                candidateServer.addNativeFrameListener { bmp, w, h ->
                    val curCompose = _wineX11Framebuffer.value
                    val shouldPublishCompose = curCompose == null ||
                        curCompose.width != w ||
                        curCompose.height != h ||
                        candidateServer.nativeListenerCount() <= 1
                    if (shouldPublishCompose && !bmp.isRecycled) {
                        runCatching {
                            _wineX11Framebuffer.value = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false).asImageBitmap()
                        }
                    }
                }
                val xStarted = runCatching { candidateServer.start() }.getOrDefault(false)
                if (xStarted && candidateServer.isTcpListening()) {
                    xServer = candidateServer
                    wineLease = candidateLease
                    break
                } else {
                    lastBindError = "SnapVM X11 Server failed to bind loopback TCP 127.0.0.1:${candidateServer.tcpPort} (DISPLAY=${candidateServer.displayEnvValue})."
                    appendLog("SYSTEM", "[SNAPVM-X11] $lastBindError — retrying next free Wine display slot...")
                    runCatching { candidateServer.stop() }
                    SnapDisplayPortPool.releaseWineDisplay(candidateLease.ownerId)
                }
            }
        }
        if ((xServer == null && tigerVncClient == null) || wineLease == null) {
            wineLease?.let { SnapDisplayPortPool.releaseWineDisplay(it.ownerId) }
            val err = lastBindError.ifBlank { "SnapVM X11 Server failed to bind any slot in Wine pool :1–:9 (TCP 6001–6009)." }
            appendLog("STDERR", "[SNAPVM-X11] $err")
            _wineErrorBanner.value = err
            _wineRuntimeState.value = QemuProcessState.ERROR
            return
        }
        activeXServer = xServer
        _activeXServerFlow.value = xServer
        activeVncClient = tigerVncClient
        _activeVncClientFlow.value = tigerVncClient
        activeTigerVncProcess = tigerVncProc
        _activeDisplayBackend.value = if (tigerVncClient != null) {
            WineDisplayBackend.XORG_TIGER_VNC
        } else {
            WineDisplayBackend.SNAPVM_X11
        }
        activeWineDisplayLease = wineLease
        val sessionEndpointLabel = if (tigerVncClient != null) {
            "TigerVNC :${wineLease.displayNumber} (${wineLease.tcpPort}/${WineTigerVncBridge.rfbPortForDisplay(wineLease.displayNumber)})"
        } else {
            wineLease.badgeLabel
        }
        SnapDisplayPortPool.registerActiveSession(
            engine = SnapDisplayPortPool.EngineKind.WINE,
            ownerId = wineOwnerKey,
            title = vm.name,
            endpointLabel = sessionEndpointLabel
        )
        wineMappedWindowObserverJob?.cancel()
        if (xServer != null) {
            _wineMappedWindowCount.value = xServer.mappedWindowCount()
            _wineMappedWindows.value = xServer.mappedWindows.value
            wineMappedWindowObserverJob = scope.launch(Dispatchers.IO) {
                launch {
                    xServer.mappedWindowCountFlow.collect { mapped ->
                        if (activeXServer === xServer) _wineMappedWindowCount.value = mapped
                    }
                }
                launch {
                    xServer.mappedWindows.collect { list ->
                        if (activeXServer === xServer) _wineMappedWindows.value = list
                    }
                }
                launch {
                    xServer.livePerfMetrics.collect { perf ->
                        if (activeXServer === xServer) _wineLivePerfMetrics.value = perf
                    }
                }
            }
        } else {
            _wineMappedWindowCount.value = 1
            _wineMappedWindows.value = emptyList()
        }

        val pb = ProcessBuilder(plan.commandArgs)
        val targetExeArg = plan.commandArgs.firstOrNull { arg ->
            (arg.endsWith(".exe", ignoreCase = true) || arg.endsWith(".bat", ignoreCase = true) || arg.endsWith(".msi", ignoreCase = true)) &&
                (File(arg).isFile || arg.contains("drive_c/", ignoreCase = true) || arg.contains("Program Files", ignoreCase = true))
        }
        val targetParent = targetExeArg?.let { arg ->
            val f = File(arg)
            if (f.isDirectory) f else f.parentFile ?: f.absoluteFile.parentFile
        }
        pb.directory(targetParent?.takeIf { it.isDirectory } ?: prefixDir)

        val env = pb.environment()
        env.remove("LD_PRELOAD")
        env.remove("LD_CONFIG_FILE")
        env.remove("CLASSPATH")
        env.remove("BOOTCLASSPATH")
        env.remove("DEX2OATBOOTCLASSPATH")
        env.remove("SYSTEMSERVERCLASSPATH")
        env.putAll(plan.environmentVars)

        WineRuntimeDoctor.quarantineGstGlIfNoLibGl(context.filesDir)
        WineRuntimeDoctor.ensureMachineId(context.filesDir)
        val rtX11Aliases = BionicSoRepositoryManager.ensureRuntimeX11SonameAliases(readyWineRootfs)
        val runtimeHasBundledLibX11 = listOf(
            File(readyWineRootfs, "lib/libX11.so.6"),
            File(readyWineRootfs, "lib/libX11.so"),
            File(readyWineRootfs, "lib64/libX11.so.6"),
            File(readyWineRootfs, "lib64/libX11.so"),
            File(readyWineRootfs, "usr/lib/libX11.so.6"),
            File(readyWineRootfs, "usr/lib/libX11.so"),
            File(readyWineRootfs, "lib/wine/bionic_proton_11_arm64ec/lib/libX11.so.6")
        ).any { it.exists() && it.length() > 0L }
        if (rtX11Aliases.isNotEmpty()) {
            appendLog("SYSTEM", "[WINE-X11-ALIASES] Created ${rtX11Aliases.size} runtime-local X11 SONAME alias(es): ${rtX11Aliases.joinToString(", ")}")
        } else if (!runtimeHasBundledLibX11) {
            appendLog("SYSTEM", "[WINE-X11-ALIASES] ${readyWineRootfs.name} does not bundle libX11.so.6 in lib/ — delegating X11 client libs to bionic_arm64_sysroot/usr/lib (DISPLAY=:${wineLease.displayNumber} / TCP 127.0.0.1:${wineLease.displayNumber})")
        }
        val abstractUnixListening = xServer?.isAbstractUnixListening() == true
        val tcpListening = if (tigerVncClient != null) true else (xServer?.isTcpListening() == true)
        val fsUnixListening = xServer?.isFilesystemUnixListening() == true
        WineLaunchSpecBuilder.applySharedWineBionicEnv(
            env = env,
            filesDir = context.filesDir,
            wineRootfs = readyWineRootfs,
            nativeLibraryDir = nativeLibDir,
            prefixDir = prefixDir,
            isWinebootInit = false,
            preferAbstractUnixDisplay = abstractUnixListening,
            tcpDisplayBound = tcpListening,
            filesystemUnixDisplayBound = fsUnixListening,
            displayNumber = wineLease.displayNumber,
            filesystemUnixSocketPath = xServer?.filesystemUnixSocketPath()
        )
        if (tigerVncClient != null) {
            val sockPath = xServer?.filesystemUnixSocketPath()?.trim()?.takeIf {
                it.startsWith("/") && it.toByteArray(Charsets.UTF_8).size < 104
            }
            if (fsUnixListening && sockPath != null) {
                env["DISPLAY"] = sockPath
                env["QT_X11_NO_MITSHM"] = "0"
                env["GDK_DISABLE_SHM"] = "0"
            } else if (abstractUnixListening) {
                env["DISPLAY"] = ":${wineLease.displayNumber}"
                env["QT_X11_NO_MITSHM"] = "0"
                env["GDK_DISABLE_SHM"] = "0"
            } else {
                env["DISPLAY"] = "127.0.0.1:${wineLease.displayNumber}"
            }
        }

        // Always populate W^X-safe versioned soname symlinks (libkrb5.so.3, libcom_err.so.3,
        // libepoxy.so.0, libvirglrenderer.so.1, libandroid-glob.so, etc.) for Wine/Box64/host libs.
        SnapVirgl3dSidecar.ensureRuntimeSonameAliases(context.filesDir, nativeLibDir)

        // Start bundled host-GPU VirGL 3D sidecar (libvirgl_test_server_android.so) when requested by
        // VIRGL_OPENGL or as the universal fallback on ANY non-Adreno GPU (Mali, PowerVR, Xclipse)
        // while keeping Bionic Turnip + DXVK intact on Adreno devices.
        val wineVirglTag = "wine_${vm.id}"
        val hostGpuSupportsTurnip = VulkanDriverManager.probeHostGpu(allowEglProbe = false).family.supportsTurnip
        val wantsWineVirgl = !isWineDirectSafe &&
            (wineCfg.graphicsDriver == WineGraphicsDriverOption.VIRGL_OPENGL || !hostGpuSupportsTurnip)
        if (wantsWineVirgl) {
            val virglSock = SnapVirgl3dSidecar.socketFileForWine(context.filesDir, vm.id)
            val virglReady = SnapVirgl3dSidecar.start(
                tag = wineVirglTag,
                nativeLibraryDir = nativeLibDir,
                cacheDir = context.cacheDir,
                socketFile = virglSock,
                scope = scope,
                filesDir = context.filesDir,
                onLog = { appendLog("SYSTEM", it) }
            )
            if (virglReady) {
                env["VTEST_SOCKET_NAME"] = virglSock.absolutePath
                env["VTEST_USE_EGL_SURFACE"] = "1"
                if (wineCfg.graphicsDriver == WineGraphicsDriverOption.VIRGL_OPENGL || !hostGpuSupportsTurnip) {
                    env["GALLIUM_DRIVER"] = "virpipe"
                    env["MESA_GL_VERSION_OVERRIDE"] = "4.5"
                }
            } else {
                val tail = SnapVirgl3dSidecar.readServerLogTail(context.cacheDir, wineVirglTag, 6)
                if (tail.isNotBlank()) {
                    appendLog("SYSTEM", "[VIRGL-3D:$wineVirglTag] Fallback active — server log tail: ${tail.replace("\n", " | ")}")
                }
            }
        } else {
            SnapVirgl3dSidecar.stop(wineVirglTag)
        }
        WineEngineFutureGuard.applyOptionalVulkanValidationLayers(
            env = env,
            filesDir = context.filesDir,
            cacheDir = context.cacheDir,
            tag = wineVirglTag,
            onLog = { tag, msg -> appendLog(tag, msg) }
        )

        val detectedRtKind = ProtonRuntimeAuditor.detectRuntimeKind(readyWineRootfs)
        val isProtonRuntime = detectedRtKind in setOf(
            ProtonRuntimeAuditor.RuntimeKind.PROTON_9,
            ProtonRuntimeAuditor.RuntimeKind.PROTON_10,
            ProtonRuntimeAuditor.RuntimeKind.PROTON_11
        )
        WineAudioBridgeServer.start { line -> appendLog("SYSTEM", line) }
        runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.ensureStarted(context) }
        val audioBridgeCfg = WineAudioBridgeServer.configureAudioEnvironmentAndRegistry(
            filesDir = context.filesDir,
            prefixDir = prefixDir,
            config = wineCfg,
            env = env,
            isProton = isProtonRuntime
        )
        appendLog("SYSTEM", audioBridgeCfg.logLine)

        if (wineCfg.effectiveGpuDriverSource() != WineGpuDriverSource.SYSTEM_VULKAN) {
            if (VulkanLoaderManager.findKhronosLoader(context.filesDir) == null) {
                appendLog("SYSTEM", "[WINE-VULKAN] Khronos libvulkan.so.1 missing — attempting automatic download...")
                runCatching {
                    VulkanLoaderManager.provisionKhronosLoader(
                        filesDir = context.filesDir,
                        cacheDir = context.cacheDir,
                        onProgress = { msg -> appendLog("SYSTEM", "[WINE-VULKAN] $msg") }
                    ).getOrThrow()
                }.onFailure { dlErr ->
                    appendLog("SYSTEM", "[WINE-VULKAN] Online download unavailable (${dlErr.message}) — offline fallback active")
                }
            }
        }
        val gpuResolution = WineEngineFutureGuard.resolveVerifiedGpuStack(
            filesDir = context.filesDir,
            nativeLibraryDir = nativeLibDir,
            config = wineCfg,
            env = env,
            forceSafeMode = isWineDirectSafe,
            onLog = { stream, line -> appendLog(stream, line) },
            context = context
        )
        _verifiedGpuTier.value = gpuResolution.tier

        val userProvidedNativeMf = ExePreflightAutoDetector.hasUserProvidedNativeMf(prefixDir, wineCfg)
        val rtAudit = ProtonRuntimeAuditor.auditRuntime(readyWineRootfs)
        ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
            wineRoot = readyWineRootfs,
            env = env,
            useWineD3dFallback = gpuResolution.tier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                gpuResolution.tier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL,
            filesDir = context.filesDir,
            nativeLibraryDir = nativeLibDir,
            userProvidedNativeMf = userProvidedNativeMf
        )
        val x11SoAudit = ProtonRuntimeAuditor.auditAndEnsureX11ClientLibsInLdPath(
            wineRoot = readyWineRootfs,
            env = env,
            filesDir = context.filesDir,
            nativeLibraryDir = nativeLibDir
        )
        appendLog(if (x11SoAudit.missingLibs.isEmpty()) "SYSTEM" else "STDERR", x11SoAudit.logLine)
        val earlyWineBin = WineEngineFutureGuard.resolveWineBinary(readyWineRootfs)
        val earlyWineMachine = earlyWineBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
        if (earlyWineMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64 || WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs)) {
            ProtonRuntimeAuditor.auditArm64EcNativeLinker(readyWineRootfs, env) { stream, line ->
                appendLog(stream, line)
            }
        }
        val bootNetDiag = WineNetworkBridgeManager.applyNetworkEnvironment(
            filesDir = context.filesDir,
            envMap = env,
            context = context,
            nativeLibraryDir = nativeLibDir,
            prefixDir = prefixDir,
            wineRoot = readyWineRootfs
        )
        WineNetworkBridgeManager.configureInternetSettingsRegistry(
            prefixDir = prefixDir,
            dnsServers = bootNetDiag.dnsServers,
            filesDir = context.filesDir
        )
        appendLog(if (bootNetDiag.gnutlsOk && bootNetDiag.tlsCaOk) "SYSTEM" else "STDERR", bootNetDiag.logLine)
        if (!bootNetDiag.gnutlsOk) {
            appendLog(
                "STDERR",
                "[WINE-NET-WARN] libgnutls.so.30 missing — WinHTTP/WinINet HTTPS apps (Steam, installers) may report offline even while Firefox works."
            )
        }
        val bionicNetOk = WineNetworkBridgeManager.verifyBionicNetworkStack(readyWineRootfs)
        val hidOk = listOf(
            "lib/wine/aarch64-unix",
            "lib/wine/arm64ec-unix",
            "lib/wine/x86_64-unix",
            "lib64/wine/aarch64-unix",
            "lib64/wine/arm64ec-unix",
            "lib64/wine/x86_64-unix"
        ).any { rel -> File(readyWineRootfs, "$rel/winebus.so").isFile || File(readyWineRootfs, "$rel/winehid.so").isFile }
        appendLog("SYSTEM", "[WINE-RUNTIME] ${rtAudit.summary} | bionicNet=$bionicNetOk | hid=$hidOk")

        VirtualAddressSpaceProber.applyProtonMemoryAndPacingEnvironment(
            env = env,
            runtimeDir = readyWineRootfs,
            isProton = isProtonRuntime
        )
        val syncProbe = WineSyncAndTopologyEngine.probeKernelSync(wineCfg.syncPrimitive)
        WineSyncAndTopologyEngine.applySyncEnvironment(
            probe = syncProbe,
            env = env,
            enableLargeAddressAware = wineCfg.enableLargeAddressAware,
            enableStagingSharedMemory = true,
            enableStagingWriteCopy = wineCfg.enableStagingWriteCopy
        )
        val cpuTopo = WineSyncAndTopologyEngine.probeCpuTopology()
        WineSyncAndTopologyEngine.applyCpuTopologyEnvironment(cpuTopo, env, pinBigCores = true)
        appendLog("SYSTEM", "[WINE-SYNC] ${syncProbe.activeMode.label} (${syncProbe.reason}) | [WINE-CPU] ${cpuTopo.summary}")

        val vkCaps = VulkanCapabilityProber.probeHostCapabilities(context)
        val d3dRoute = VulkanCapabilityProber.resolveD3dRouting(
            caps = vkCaps,
            requestedWrapper = wineCfg.dxWrapper,
            vulkanAvailable = gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL &&
                gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL
        )
        VulkanCapabilityProber.applyVulkan14AndX11ChildWindowEnv(
            caps = vkCaps,
            check7Passed = gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL &&
                gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL,
            env = env,
            forceSafeMode = isWineDirectSafe
        )
        appendLog("SYSTEM", "[WINE-D3D] ${d3dRoute.summary} | vk1.4=${vkCaps.isVulkan14Capable}")

        val dxvkConf = VulkanCapabilityProber.writeTailoredDxvkConf(
            prefixDir = prefixDir,
            caps = vkCaps,
            performanceCores = cpuTopo.recommendedCores.size.coerceAtLeast(2),
            enableAsync = wineCfg.dxvkAsyncEnabled
        )
        val shaderDir = VulkanCapabilityProber.getShaderCacheDir(prefixDir)
        env["DXVK_CONFIG_FILE"] = dxvkConf.absolutePath
        env["DXVK_STATE_CACHE_PATH"] = shaderDir.absolutePath
        env["MESA_SHADER_CACHE_DIR"] = shaderDir.absolutePath
        WinePerformanceManager.applyRuntimeSpeedups(
            envMap = env,
            pacerMode = SnapVmFramePacer.loadMode(context)
        )

        val readyWineBin = WineEngineFutureGuard.resolveWineBinary(readyWineRootfs)
        val readyWineMachine = readyWineBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
        val useFexArm64Ec = when {
            wineCfg.translatorEngine == WineTranslatorOption.BOX64 -> false
            readyWineMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64 -> true
            readyWineMachine == WineEngineFutureGuard.ELF_MACHINE_X86_64 -> false
            else -> resolvedContainerRuntime?.slot == BionicWineRuntimeOption.PROTON_11_ARM64EC ||
                wineCfg.translatorEngine == WineTranslatorOption.FEX_EMU
        }
        var hodllProbe = WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
            wineRoot = readyWineRootfs,
            prefixDir = prefixDir,
            env = env,
            preferArm64Ec = useFexArm64Ec,
            enableAvx = true,
            filesDir = context.filesDir
        )
        var fexSync = if (useFexArm64Ec) {
            WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                containerId = vm.id,
                wineRoot = readyWineRootfs,
                prefixDir = prefixDir,
                filesDir = context.filesDir
            )
        } else {
            val cleanedFex = WineEngineFutureGuard.clearStaleFexUnixLibsAndDlls(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                wineRoot = readyWineRootfs
            )
            env.remove("HODLL")
            env.remove("HODLL64")
            env.remove("SNAPVM_ARM64EC_ACTIVE")
            appendLog("SYSTEM", "[WINE-FEX] Box64/Vanilla active (e_machine=0x${readyWineMachine.toString(16)}) — cleared $cleanedFex stale FEX file(s)")
            WineEngineFutureGuard.FexWow64SyncResult(emptyList(), false, false, false)
        }
        val hasAnyFexHodll = !env["HODLL"].isNullOrBlank() || !env["HODLL64"].isNullOrBlank()
        if (useFexArm64Ec && !hasAnyFexHodll) {
            appendLog(
                "SYSTEM",
                "[WINE-FEX-AUTO] FEXCore ARM64EC / WoW64 DLL Pack missing for '${readyWineRootfs.name}' — downloading and wiring automatically..."
            )
            val autoProv = runCatching {
                VmAssetDownloadManager.provisionAssetAndAwait(
                    context = context,
                    scope = scope,
                    assetId = VmAssetId.FEXCORE_ARM64EC_DLL_PACK,
                    timeoutMs = 90_000L
                )
            }.getOrNull()
            if (autoProv?.phase == AssetDownloadPhase.VERIFIED_READY) {
                runCatching {
                    val rewire = WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
                        filesDir = context.filesDir,
                        nativeLibraryDir = nativeLibDir,
                        prefixDir = prefixDir,
                        config = wineCfg,
                        resolvedRuntime = resolvedContainerRuntime
                    )
                    appendLog("SYSTEM", "[WINE-FEX-AUTO] Wired FEXCore pack into runtime & prefix (${rewire.logSummary})")
                }
                hodllProbe = WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                    wineRoot = readyWineRootfs,
                    prefixDir = prefixDir,
                    env = env,
                    preferArm64Ec = true,
                    enableAvx = true,
                    filesDir = context.filesDir
                )
                fexSync = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                    containerId = vm.id,
                    wineRoot = readyWineRootfs,
                    prefixDir = prefixDir,
                    filesDir = context.filesDir
                )
            } else {
                appendLog(
                    "STDERR",
                    "[WINE-FEX-AUTO] Automatic FEXCore download did not complete (${autoProv?.errorMessage ?: autoProv?.phase?.name ?: "offline/timeout"})."
                )
            }
        }
        appendLog(
            "SYSTEM",
            "[WINE-FEX] translator=${hodllProbe.activeTranslatorLabel} hodll=${env["HODLL"] ?: "none"} hodll64=${env["HODLL64"] ?: "none"} regUpdated=${fexSync.registryUpdated} amd64=${fexSync.amd64Registered} x86=${fexSync.x86Registered}"
        )
        if (useFexArm64Ec && env["HODLL"].isNullOrBlank() && env["HODLL64"].isNullOrBlank()) {
            appendLog(
                "STDERR",
                "[WINE-FEX-MISSING] ARM64EC/WoW64 runtime '${readyWineRootfs.name}' has no libarm64ecfex.dll / libwow64fex.dll / box64cpu.dll — x86_64 Windows apps (e.g. vc_redist.x64.exe) will fail with c0000135 until the FEXCore ARM64EC / WoW64 DLL Pack is installed."
            )
        }
        val rcFile = WineEngineFutureGuard.writeBox64Rc(
            prefixDir = prefixDir,
            appName = "*",
            rc = WineEngineFutureGuard.Box64RcConfig(mmap32 = wineCfg.box64Mmap32)
        )
        env["BOX64_RCFILE"] = rcFile.absolutePath

        val downloadsDir = runCatching {
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        }.getOrNull()
        WineEngineFutureGuard.ensureWindowsShellFoldersAndDrives(
            prefixDir = prefixDir,
            androidDownloadsDir = downloadsDir
        )

        val bootAccount = WineUserAccountManager.resolveAccount(wineCfg)
        WineUserAccountManager.applyAccountEnv(env, bootAccount, prefixDir)
        appendLog(
            "SYSTEM",
            "[WINE-ACCOUNT] Active user=${bootAccount.domain}\\${bootAccount.username} passwordless=${bootAccount.passwordless} autoFill=${bootAccount.autoFillUsername}"
        )

        env.putIfAbsent("TZ", java.util.TimeZone.getDefault().id)
        env.putIfAbsent("LANG", "en_US.UTF-8")
        SnapVmAdaptiveGovernor.notifyAppLaunchBurst()
        runCatching {
            SnapVmSessionService.start(
                context = context,
                containerName = vm.name,
                statusText = gpuResolution.tier.chipLabel
            )
        }

        WineLaunchSpecBuilder.applyOptInFfmpegMediaBackend(
            env = env,
            mediaBackend = wineCfg.mediaBackend,
            filesDir = context.filesDir,
            userProvidedNativeMf = userProvidedNativeMf
        )
        val gstreamerMissing = !userProvidedNativeMf && !WineEngineFutureGuard.hasNativeGstreamerLibs(context.filesDir, nativeLibDir)
        var stagedDllKeys: Set<String> = emptySet()
        runCatching {
            val isArm64EcLaunch = WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs)
            val gpuForcedWineD3d = gpuResolution.tier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                gpuResolution.tier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL
            val effectiveAutoDllCfg = if (gpuForcedWineD3d) {
                wineCfg.copy(dxWrapper = WineDxWrapperOption.WINED3D_OPENGL)
            } else {
                wineCfg
            }
            val autoDllResult = WineAutoDllManager.syncPrefixDlls(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                config = effectiveAutoDllCfg,
                isArm64EcRuntime = isArm64EcLaunch,
                existingEnvOverrides = env["WINEDLLOVERRIDES"],
                gstreamerMissing = gstreamerMissing
            )
            stagedDllKeys = (autoDllResult.stagedSystem32 + autoDllResult.stagedSyswow64)
                .filter { WineAutoDllManager.isValidStagedOverrideEntry(it, isArm64EcLaunch) }
                .map { WineDllCatalog.normalizeOverrideKey(it.fileName) }
                .filter { it.isNotEmpty() }
                .toSet()
            env["WINEDLLOVERRIDES"] = WineAutoDllManager.stripUnstagedNvapiOverrides(
                rawOverrides = autoDllResult.mergedOverrides,
                stagedKeys = stagedDllKeys,
                userCustomOverrides = effectiveAutoDllCfg.customDllOverrides
            )
            appendLog("SYSTEM", autoDllResult.logLine)
            val shaderIso = WineAutoDllManager.ensureShaderCacheIsolation(
                prefixDir = prefixDir,
                gpuDriverKey = gpuResolution.tier.name,
                wrapperId = wineCfg.dxWrapper.id
            )
            WineAutoDllManager.applyShaderCacheEnvironment(env, shaderIso)
        }.onFailure {
            if (gstreamerMissing) {
                env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    env["WINEDLLOVERRIDES"],
                    WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
                )
            }
        }

        val geckoLaunchInPlan = plan.commandArgs.any { ExePreflightAutoDetector.isGeckoBrowserLaunch(it) }
        val bootAutoCfgDirs = ExePreflightAutoDetector.writeFirefoxAutoConfigAndUserJs(prefixDir).first
        if (geckoLaunchInPlan || bootAutoCfgDirs.isNotEmpty()) {
            ExePreflightAutoDetector.applyGeckoEnvironment(env, userProvidedNativeMf = userProvidedNativeMf)
            appendLog(
                "SYSTEM",
                "[WINE-GECKO-PREFLIGHT] Session armed Firefox/Gecko AutoConfig (dirs=${bootAutoCfgDirs.size}, mfDisabled=${!userProvidedNativeMf})"
            )
        }

        val doctorReport = WineRuntimeDoctor.runPreFlightSelfHeal(
            filesDir = context.filesDir,
            env = env,
            wineRootfs = readyWineRootfs,
            tcpPort = activeWineDisplayLease?.tcpPort ?: activeXServer?.tcpPort ?: 6000,
            checkTcp = true
        )
        appendLog(if (doctorReport.passed) "SYSTEM" else "STDERR", doctorReport.logLine)
        if (!doctorReport.tcpReachable) {
            _wineErrorBanner.value = doctorReport.logLine
            _wineRuntimeState.value = QemuProcessState.ERROR
            cleanupAfterExit()
            return
        }

        if (activeSandbox != null) {
            SandboxContainerManager.applySandboxEnvironment(env, activeSandbox)
            SandboxContainerManager.enforceHostStorageIsolation(activeSandbox.sandboxPrefixDir)
            appendLog(
                "SYSTEM",
                "[SNAPVM-SANDBOX] Isolated prefix armed (${activeSandbox.sandboxPrefixDir.name}; clipboard=${activeSandbox.options.clipboardSyncEnabled}; offline=${activeSandbox.options.offlineNetworkKillSwitch}; z:/e: unmounted)"
            )
        }

        val fexInstallerGuardSummary = applyArm64EcInstallerGuard(env, plan.commandArgs)
        env["WINEDLLOVERRIDES"]?.takeIf { it.isNotBlank() }?.let { rawOverrides ->
            env["WINEDLLOVERRIDES"] = WineAutoDllManager.stripUnstagedNvapiOverrides(
                rawOverrides = rawOverrides,
                stagedKeys = stagedDllKeys,
                userCustomOverrides = wineCfg.customDllOverrides
            )
        }
        val cmdString = plan.commandArgs.joinToString(" ")
        _activeWineCommandLine.value = cmdString
        if (recoveryAttemptCount == 0) {
            _wineLastExitCode.value = null
        }

        activeWineTranslatorPath = plan.binaryPath
        activeWineRootfsDir = readyWineRootfs
        activeWinePrefixDir = prefixDir
        activeWineEnvSnapshot = LinkedHashMap(env)
        pb.redirectErrorStream(true)

        val translatorKindName = plan.environmentVars["SNAPVM_WINE_TRANSLATOR_KIND"]
        val translatorSummary = when (translatorKindName) {
            WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64.name ->
                "Userspace x86_64 (${File(plan.binaryPath).name})"
            WineUserspaceTranslatorPipeline.TranslatorKind.BOX64.name ->
                "Box64 (${File(plan.binaryPath).name})"
            WineUserspaceTranslatorPipeline.TranslatorKind.FEX_EMU.name ->
                "FEX-Emu (${File(plan.binaryPath).name})"
            else -> File(plan.binaryPath).name
        }
        _activeWineAccelStatus.value = if (tigerVncClient != null) {
            "Wine WoW64 TigerVNC • $translatorSummary"
        } else {
            "Wine WoW64 X11 • $translatorSummary"
        }
        appendLog("CMD", "[WINE] $cmdString")
        appendLog("CMD", "WINEVERPATH=${env["WINEVERPATH"]} | WINELOADER=${env["WINELOADER"]} | WINESERVER=${env["WINESERVER"]} | WINEDLLPATH=${env["WINEDLLPATH"]}")
        appendLog("CMD", "LD_LIBRARY_PATH=${env["LD_LIBRARY_PATH"]}")
        appendLog("CMD", "BOX64_LD_LIBRARY_PATH=${env["BOX64_LD_LIBRARY_PATH"]} | BOX64_PATH=${env["BOX64_PATH"]} | BOX64_BOX64=${env["BOX64_BOX64"]} | HODLL=${env["HODLL"]} | HODLL64=${env["HODLL64"]}")
        if (fexInstallerGuardSummary != null) {
            appendLog("SYSTEM", fexInstallerGuardSummary)
        }
        val fsSocketPath = xServer?.filesystemUnixSocketPath() ?: "/tmp/.X11-unix/X${wineLease.displayNumber}"
        val fsSocketExists = runCatching { File(fsSocketPath).exists() }.getOrDefault(false)
        lastWineLdPreloadRef.set(env["LD_PRELOAD"].orEmpty())
        appendLog(
            "CMD",
            "DISPLAY=${env["DISPLAY"]} (unix:${xServer?.isAbstractUnixListening() == true}, fsUnix:${xServer?.isFilesystemUnixListening() == true}, tcp:${if (tigerVncClient != null) true else xServer?.isTcpListening() == true}, $fsSocketPath exists=$fsSocketExists) | LD_PRELOAD=${env["LD_PRELOAD"] ?: "none"} | TMPDIR=${env["TMPDIR"]} | XDG_RUNTIME_DIR=${env["XDG_RUNTIME_DIR"]}"
        )

        // [WINE-ARM64EC-CXX-AUDIT] Audit libc++_shared.so & quarantine any app-private libc++.so shadow
        // before winex11.so / GStreamer dlopen so Android 14+ /system/lib64/liblog.so resolves platform libc++.so.
        val cxxAudit = ProtonRuntimeAuditor.auditArm64EcCxxRuntime(
            wineRoot = readyWineRootfs,
            env = env,
            filesDir = context.filesDir,
            nativeLibraryDir = nativeLibDir
        )
        appendLog("SYSTEM", cxxAudit.logLine)

        // [WINE-X11-DRV-AUDIT] Parse winex11.so DT_NEEDED against every directory in LD_LIBRARY_PATH
        val dtAudit = auditWinex11DtNeededAgainstLdPath(readyWineRootfs, env)
        appendLog(if (dtAudit.missingLibs.isEmpty()) "SYSTEM" else "STDERR", dtAudit.logLine)

        // Surface PT_INTERP classification when Box64 wraps an x86_64 wine ELF
        readyWineBin?.let { wBin ->
            val interpDiag = WineRuntimeElfValidator.classifyBox64WrappedBinaryInterpreter(wBin)
            appendLog("SYSTEM", "[WINE-ELF-INTERP] ${interpDiag.summary}")
            interpDiag.warningMessage?.let { warn ->
                appendLog("SYSTEM", "[WINE-ELF-INTERP-INFO] $warn")
            }
        }

        // Hardware-level 16KB page-size / 39-bit VA / SIGBUS (135) guard before wineboot & process start
        val hostPageSize = detectHostPageSizeBytes()
        val hostVaBits = runCatching { if (VirtualAddressSpaceProber.probe().is39BitKernel) 39 else 48 }.getOrDefault(48)
        val hwGuardSummary = applyHardwareSafeWineEnv(
            env = env,
            pageSizeBytes = hostPageSize,
            vaBits = hostVaBits,
            hwSafeRetryStage = hwSignalRetryStage,
            forceSafeMode = isWineDirectSafe
        )
        activeHwSafeStageLabel = hwGuardSummary.stageLabel
        if (hwGuardSummary.appliedGuards.isNotEmpty()) {
            appendLog(
                "SYSTEM",
                "[WINE-HW-GUARD] pageSize=${hostPageSize}B vaBits=$hostVaBits stage=${hwGuardSummary.stageLabel} | ${hwGuardSummary.appliedGuards.joinToString(", ")}"
            )
        }

        // Run transactional wineboot --init if prefix system.reg is absent or unhealthy
        val prefixBootReady = runPrefixSanitizerAndBootInit(
            vm = vm,
            wineCfg = wineCfg,
            prefixDir = prefixDir,
            wineRootfs = readyWineRootfs,
            translatorBin = File(plan.binaryPath),
            nativeLibDir = nativeLibDir,
            baseEnv = env,
            activeSandbox = activeSandbox,
            prelaunchNeedsWinebootUpdate = prelaunchArchHeal.needsWinebootUpdate
        )
        if (!prefixBootReady) {
            val abortMsg = _wineErrorBanner.value
                ?: "wineboot --init failed to initialize a healthy win64 prefix; aborted explorer.exe launch."
            appendLog("STDERR", "[WINE-INIT-ABORT] $abortMsg")
            _wineRuntimeState.value = QemuProcessState.ERROR
            recordWineProcessExit(exitCode = -1, stderrLines = listOf(abortMsg), userStopped = false)
            cleanupAfterExit()
            return
        }
        val vulkanTierActive = gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL &&
            gpuResolution.tier != WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL
        if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            if (useFexArm64Ec && (!fexSync.registryUpdated || !fexSync.amd64Registered)) {
                val postInitFexSync = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                    containerId = vm.id,
                    wineRoot = readyWineRootfs,
                    prefixDir = prefixDir,
                    filesDir = context.filesDir
                )
                fexSync = postInitFexSync
                appendLog(
                    "SYSTEM",
                    "[WINE-FEX-POSTINIT] Post-wineboot Wow64 sync: regUpdated=${postInitFexSync.registryUpdated} amd64=${postInitFexSync.amd64Registered} x86=${postInitFexSync.x86Registered} copied=${postInitFexSync.copiedDlls.size}"
                )
            }
            uacLiveRegSyncedPrefixes.remove(prefixDir.absolutePath)
            val postBootAccount = WineUserAccountManager.resolveAccount(wineCfg)
            WineUserAccountManager.upsertWinlogonInSystemReg(prefixDir, postBootAccount)
            WineUserAccountManager.writeLiveUacAndAccountRegFile(prefixDir, postBootAccount)
            if (WineOleShortcutShim.disableUnsupportedAndroidDriversInSystemReg(prefixDir)) {
                appendLog("SYSTEM", "[WINE-DRV-GUARD] Disabled unsupported winebth service (Start=4) in system.reg")
            }
            if (WineContainerConfigStore.ensureWineDriversAndCleanX11Reg(prefixDir, cleanDisabledVulkan = vulkanTierActive)) {
                appendLog("SYSTEM", "[WINE-X11-DRV-AUDIT] Verified user.reg/system.reg [Software\\\\Wine\\\\Drivers] Graphics=x11")
                appendLog(
                    "SYSTEM",
                    "[WINE-UAC-BYPASS] Verified UAC/Winlogon policies (user=${postBootAccount.domain}\\${postBootAccount.username}, passwordless=${postBootAccount.passwordless}, EnableLUA=0, RunAsInvoker=${postBootAccount.passwordless})"
                )
            }
            val displayConfigDiag = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(
                prefixDir = prefixDir,
                screenSize = wineCfg.screenSize,
                cleanDisabledVulkan = vulkanTierActive
            )
            appendLog("SYSTEM", displayConfigDiag.logLine)
        }

        val isArm64EcLaunch = WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs)
        env["WINEDEBUG"] = WineLaunchSpecBuilder.resolveEffectiveWineDebug(
            rawDebug = wineCfg.resolveWineDebugChannels(),
            verboseX11DebugLog = wineCfg.verboseX11DebugLog,
            isArm64EcProton = isArm64EcLaunch
        )
        appendLog("CMD", "WINEDEBUG=${env["WINEDEBUG"]} | WINEDLLOVERRIDES=${env["WINEDLLOVERRIDES"]}")
        env["BOX64_CPUNAME"] = WineLaunchSpecBuilder.BOX64_CPU_NAME
        // Re-apply hardware guard after wineboot in case any helper modified WINEPRELOADRESERVE or BOX64_*
        applyHardwareSafeWineEnv(
            env = env,
            pageSizeBytes = hostPageSize,
            vaBits = hostVaBits,
            hwSafeRetryStage = hwSignalRetryStage,
            forceSafeMode = isWineDirectSafe
        )
        appendLog("CMD", buildVulkanAndDisplayLaunchDiagLine(prefixDir, env, vm.name))
        appendLog("SYSTEM", auditBox64SeccompAndStackLimit(env))

        val process = try {
            pb.start()
        } catch (startErr: Throwable) {
            val execMsg = "[EXEC-ERR] ProcessBuilder.start() failed for ${plan.binaryPath}: ${startErr.javaClass.simpleName}: ${startErr.message}"
            appendLog("STDERR", execMsg)
            recordWineProcessExit(exitCode = -1, stderrLines = listOf(execMsg), userStopped = false)
            cleanupAfterExit()
            return
        }

        currentProcess = process
        processLaunchedAtMs = System.currentTimeMillis()
        acquireCpuWakeLock()

        val pid = extractChildPid(process)
        _activeWinePid.value = pid
        if ((activeXServer?.connectedClientCount ?: 0) > 0 || activeVncClient != null) {
            _wineRuntimeState.value = QemuProcessState.RUNNING
        } else {
            _wineRuntimeState.value = QemuProcessState.STARTING
        }
        val activeXRes = activeXServer?.let { "${it.screenWidth}x${it.screenHeight}" } ?: effectiveWineRes
        val activeBackendLabel = if (activeVncClient != null) {
            "TigerVNC X.Org :${wineLease.displayNumber} (RFB ${WineTigerVncBridge.rfbPortForDisplay(wineLease.displayNumber)})"
        } else {
            "SnapVM X11 :${wineLease.displayNumber}"
        }
        appendLog(
            "SYSTEM",
            "[WINE-RUNTIME] ${vm.name} spawned (PID=${pid ?: "unknown"}, Translator=$translatorSummary, Display=$activeBackendLabel, Resolution=$activeXRes) — waiting for X11 client #0..."
        )

        val stderrBuffer = java.util.Collections.synchronizedList(mutableListOf<String>())
        val recentDiagnosticTraceLines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val stdoutJob = scope.launch(Dispatchers.IO) {
            val reportedDiagCategories = java.util.Collections.synchronizedSet(mutableSetOf<String>())
            val emittedRepeatedBanners = java.util.Collections.synchronizedSet(mutableSetOf<String>())
            try {
                BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val clean = stripAnsiControlSequences(line ?: "").trimEnd()
                        if (clean.isNotEmpty() && !isBox64DynarecNoise(clean)) {
                            val bannerKey = repeatedBenignBannerKey(clean)
                            if (bannerKey != null && !emittedRepeatedBanners.add(bannerKey)) {
                                continue
                            }
                            val low = clean.lowercase()
                            val classification = classifyWineDiagnosticLine(clean)
                            if (!classification.isBenign) {
                                stderrBuffer.add(clean)
                            }
                            val isDiagTraceMatch = low.contains(":explorer:") ||
                                low.contains(":x11drv:") ||
                                low.contains("trace:explorer") ||
                                low.contains("trace:x11drv") ||
                                low.contains(":wgl:") ||
                                low.contains("wineserver") ||
                                low.contains("llvmpipe")
                            if (isDiagTraceMatch) {
                                synchronized(recentExplorerX11Lines) {
                                    if (recentExplorerX11Lines.size >= 40) recentExplorerX11Lines.removeAt(0)
                                    recentExplorerX11Lines.add(clean.take(240))
                                }
                            }
                            if (low.contains("x11drv") ||
                                low.contains("module") ||
                                low.contains(":system:") ||
                                low.contains("trace:") ||
                                low.contains("warn:") ||
                                low.contains("win32u") ||
                                low.contains("explorer") ||
                                low.contains("dlopen")
                            ) {
                                synchronized(recentDiagnosticTraceLines) {
                                    if (recentDiagnosticTraceLines.size >= 60) recentDiagnosticTraceLines.removeAt(0)
                                    recentDiagnosticTraceLines.add(clean.take(240))
                                }
                            }
                            if (shouldEmitWineDiagnosticLogLine(clean, classification)) {
                                appendLog(if (classification.isErrorLine) "STDERR" else "STDOUT", clean)
                            }
                            classification.diagAlert?.let { alert ->
                                if (reportedDiagCategories.add(alert.first)) {
                                    appendLog("STDERR", alert.second)
                                    _wineErrorBanner.value = alert.second
                                }
                            }
                            val isX11FailureTrigger = low.contains("nodrv_createwindow") ||
                                low.contains("the explorer process failed to start") ||
                                low.contains("lock_display_devices") ||
                                low.contains("aborted by wm_nccreate")
                            if (isX11FailureTrigger && reportedDiagCategories.add("x11_debug_files")) {
                                val x11DebugLine = WinlatorSysrootProvisioner.buildWineX11DebugDiagnostic(
                                    wineRootfs = readyWineRootfs,
                                    prefixDir = prefixDir,
                                    sysrootDir = wineSysrootDir,
                                    triggerLine = clean
                                )
                                appendLog("STDERR", x11DebugLine)
                                val displayDiag = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(
                                    prefixDir = prefixDir,
                                    screenSize = wineCfg.screenSize
                                )
                                appendLog("STDERR", displayDiag.logLine)
                            }
                            if (isX11FailureTrigger && reportedDiagCategories.add("x11_trace_tail")) {
                                val tailSnapshot = synchronized(recentDiagnosticTraceLines) {
                                    recentDiagnosticTraceLines.takeLast(30)
                                }
                                if (tailSnapshot.isNotEmpty()) {
                                    appendLog(
                                        "STDERR",
                                        "[WINE-X11-TRACE-TAIL] (${tailSnapshot.size} recent lines) ${tailSnapshot.joinToString(" || ")}"
                                    )
                                } else {
                                    appendLog("STDERR", "[WINE-X11-TRACE-TAIL] (0 trace/warn lines captured prior to $clean)")
                                }
                            }
                        }
                    }
                }
            } catch (ioErr: Throwable) {
                appendLog("STDERR", "[WINE-IO] Output stream reader ended: ${ioErr.javaClass.simpleName}: ${ioErr.message}")
            }
        }

        monitorJob = scope.launch(Dispatchers.IO) {
            val exitCode = try {
                process.waitFor()
            } catch (_: InterruptedException) {
                -1
            }
            kotlinx.coroutines.withTimeoutOrNull(850L) {
                stdoutJob.join()
            }
            val normalizedExit = normalizeWineExitCode(exitCode, userRequestedStop)
            _wineLastExitCode.value = normalizedExit
            if (shouldSuppressWineExitError(exitCode, userRequestedStop)) {
                val rawSuffix = if (exitCode != 0) " (normalized from raw code $exitCode)" else ""
                appendLog("SYSTEM", "[EXIT] Wine/Box64 stopped cleanly by user request (code 0)$rawSuffix")
                _wineErrorBanner.value = null
                _wineRuntimeState.value = QemuProcessState.STOPPED
                cleanupAfterExit()
                return@launch
            }
            appendLog("SYSTEM", "[EXIT] Wine/Box64 exited with code $exitCode")
            if (exitCode == 0 && isWineSessionActive()) {
                val liveBackendName = if (activeVncClient != null) "TigerVNC X.Org" else "SNAPVM-X11"
                appendLog(
                    "SYSTEM",
                    "[WINE-SESSION] Initial Wine launcher exited cleanly (code 0); keeping [$liveBackendName] desktop alive until user Shut Down."
                )
                if (_wineRuntimeState.value == QemuProcessState.STARTING) {
                    _wineRuntimeState.value = QemuProcessState.RUNNING
                }
                while (isWineSessionActive() &&
                    !userRequestedStop &&
                    currentProcess === process &&
                    (_wineRuntimeState.value == QemuProcessState.RUNNING ||
                        _wineRuntimeState.value == QemuProcessState.STARTING ||
                        _wineRuntimeState.value == QemuProcessState.PAUSED)
                ) {
                    delay(400L)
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
            if (shouldSuppressWineExitError(exitCode, userRequestedStop)) {
                _wineErrorBanner.value = null
                _wineRuntimeState.value = QemuProcessState.STOPPED
                cleanupAfterExit()
                return@launch
            }
            // Automatic 2-stage hardware self-heal for early SIGBUS (135), SIGSEGV (139), or SIGILL (132)
            // so Android 15/16 16KB page-size / strict ARM64 alignment / 39-bit VA devices recover automatically!
            val isHardwareSignalExit = exitCode == 135 || exitCode == 139 || exitCode == 132
            if (isHardwareSignalExit && !userRequestedStop && elapsedExitMs < 15_000L && hwSignalRetryStage < 2) {
                val nextStage = hwSignalRetryStage + 1
                hwSignalRetryStage = nextStage
                val signalName = when (exitCode) {
                    135 -> "SIGBUS (135 — ARM64 alignment / 16KB page / mmap fault)"
                    139 -> "SIGSEGV (139 — VA / dynarec memory fault)"
                    else -> "SIGILL (132 — unsupported host CPU instruction)"
                }
                val nextPlanDesc = if (nextStage == 1) {
                    "Stage 1: Strict Aligned Atomics + StrongMem=2 + MMAP32=0 + WineD3D OpenGL"
                } else {
                    "Stage 2: Pure Box64 Interpreter (BOX64_DYNAREC=0) + WineD3D OpenGL"
                }
                appendLog(
                    "SYSTEM",
                    "[WINE-HW-HEAL] Detected early $signalName after ${elapsedExitMs}ms (pageSize=${hostPageSize}B, vaBits=$hostVaBits). Auto-healing -> $nextPlanDesc..."
                )
                cleanupAfterExit()
                if (launchInFlight.compareAndSet(false, true)) {
                    inFlightContainerIds.add(vm.id)
                    containerLaunchMutex.withLock {
                        try {
                            launchContainerInternal(vm = vm, recoveryAttemptCount = recoveryAttemptCount + 1)
                        } finally {
                            inFlightContainerIds.remove(vm.id)
                            launchInFlight.set(false)
                        }
                    }
                }
                return@launch
            }

            if (exitCode != 0 && !userRequestedStop && elapsedExitMs < 8000L && !hasRealErrorText) {
                appendLog("STDERR", "[WINE-CRASH-PROBE] Silent early exit detected (code $exitCode after ${elapsedExitMs}ms). Running 1-shot verbose diagnostic probe...")
                runCatching {
                    val probeWineElf = WineEngineFutureGuard.resolveWineBinary(readyWineRootfs)
                        ?: File(readyWineRootfs, "bin/wine")
                    val probeArgs = buildArchRoutedWineCommand(File(plan.binaryPath), probeWineElf, listOf("wineboot", "--init"))
                    val probePb = ProcessBuilder(probeArgs)
                    probePb.directory(prefixDir)
                    probePb.redirectErrorStream(true)
                    val probeEnv = probePb.environment()
                    probeEnv.putAll(env)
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
                    probeProc.waitFor(4L, TimeUnit.SECONDS)
                    val lastProbeTail = extractCrashProbeHeadline(probeLines, exitCode)
                    val hwHint = if (exitCode == 135) {
                        " (SIGBUS on ${hostPageSize / 1024}KB kernel — switch to Pure Interpreter / Safe WineD3D GL)"
                    } else {
                        ""
                    }
                    _wineErrorBanner.value = "[WINE-CRASH-PROBE] $lastProbeTail$hwHint"
                }.onFailure { ex ->
                    appendLog("STDERR", "[WINE-CRASH-PROBE] Probe failed: ${ex.message}")
                    _wineErrorBanner.value = "[WINE-CRASH-PROBE] Wine/Box64 exited with code $exitCode"
                }
            } else if (exitCode != 0) {
                _wineErrorBanner.value = if (stderrTail.isNotBlank()) {
                    "Wine/Box64 exited (code $exitCode): $stderrTail"
                } else {
                    "Wine/Box64 exited with code $exitCode"
                }
            }
            _wineRuntimeState.value = if (exitCode != 0) QemuProcessState.ERROR else QemuProcessState.STOPPED
            cleanupAfterExit()
        }
    }

    private suspend fun runPrefixSanitizerAndBootInit(
        vm: VirtualMachineEntity,
        wineCfg: WineContainerConfig,
        prefixDir: File,
        wineRootfs: File,
        translatorBin: File,
        nativeLibDir: String,
        baseEnv: Map<String, String>,
        activeSandbox: SandboxContainerManager.ActiveSandboxSession?,
        prelaunchNeedsWinebootUpdate: Boolean = false
    ): Boolean {
        val systemRegFile = File(prefixDir, "system.reg")
        val sysBytes = systemRegFile.takeIf { it.isFile }?.length() ?: 0L
        val hasWin64Header = WineContainerConfigStore.hasArchWin64Header(systemRegFile)
        appendLog(
            "SYSTEM",
            "[WINE-FIX-V2] Sanitizer active | system.reg=${sysBytes}B (win64=$hasWin64Header)"
        )

        val currentRuntimeId = wineRootfs.name
        val existingMeta = WineEngineFutureGuard.readPrefixMeta(prefixDir)
        val legacyRuntimeIdFile = File(prefixDir, ".snapvm_runtime_id")
        val previousRuntimeId = existingMeta?.runtimeId
            ?: runCatching { legacyRuntimeIdFile.readText(Charsets.UTF_8).trim() }.getOrDefault("")
        val archHealResult = WineEngineFutureGuard.healPrefixCrossArchPeMismatch(
            filesDir = context.filesDir,
            wineRoot = wineRootfs,
            prefixDir = prefixDir
        ) { stream, msg -> appendLog(stream, msg) }
        if (archHealResult.healed) {
            appendLog("SYSTEM", archHealResult.logLine)
        }
        val preBootDisplayDiag = if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            WineContainerConfigStore.auditAndRepairSystemDisplayConfig(
                prefixDir = prefixDir,
                screenSize = wineCfg.screenSize
            ).also { diag ->
                if (diag.repaired || diag.needsWinebootUpdate) {
                    appendLog("SYSTEM", diag.logLine)
                }
            }
        } else {
            null
        }
        val runtimeChanged = previousRuntimeId.isNotBlank() && previousRuntimeId != currentRuntimeId
        val familyOrArchChanged = runtimeChanged && (
            (previousRuntimeId.contains("vanilla", ignoreCase = true) && currentRuntimeId.contains("proton", ignoreCase = true)) ||
            (previousRuntimeId.contains("proton", ignoreCase = true) && currentRuntimeId.contains("vanilla", ignoreCase = true)) ||
            (previousRuntimeId.contains("arm64ec", ignoreCase = true) && currentRuntimeId.contains("x86_64", ignoreCase = true)) ||
            (previousRuntimeId.contains("x86_64", ignoreCase = true) && currentRuntimeId.contains("arm64ec", ignoreCase = true))
        )
        if (familyOrArchChanged) {
            appendLog(
                "SYSTEM",
                "[WINE-RUNTIME-SWITCH] Detected family/architecture runtime switch ($previousRuntimeId -> $currentRuntimeId) — clearing stale system32/syswow64 PE binaries and .update-timestamp"
            )
            clearRuntimeSwitchStalePrefixPeBinariesAndTimestamp(prefixDir)
        }

        val needsWinebootRefresh = runtimeChanged ||
            archHealResult.needsWinebootUpdate ||
            prelaunchNeedsWinebootUpdate ||
            (preBootDisplayDiag?.needsWinebootUpdate == true)
        var forceWinebootInitFallback = false
        if (needsWinebootRefresh && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            val timestampDeleted = deletePrefixUpdateTimestamp(prefixDir)
            appendLog(
                "SYSTEM",
                "[WINE-RUNTIME-SWITCH] Refreshing prefix (${previousRuntimeId.ifBlank { "existing" }} -> $currentRuntimeId, archHealed=${archHealResult.healed || prelaunchNeedsWinebootUpdate}, displayNeedsBoot=${preBootDisplayDiag?.needsWinebootUpdate == true}, timestampCleared=$timestampDeleted) — backing up registry & running wineboot -u"
            )
            val targetWineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
            if (targetWineBin == null || WineEngineFutureGuard.getElfMachine(targetWineBin) != WineEngineFutureGuard.ELF_MACHINE_AARCH64) {
                WineEngineFutureGuard.clearStaleFexUnixLibsAndDlls(context.filesDir, prefixDir, wineRootfs)
            }
            if (familyOrArchChanged) {
                runCatching {
                    val wireResult = WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
                        filesDir = context.filesDir,
                        nativeLibraryDir = nativeLibDir,
                        prefixDir = prefixDir,
                        config = wineCfg,
                        resolvedRuntime = Box64WineRootfsHelper.resolveRuntimeForContainer(context, wineCfg)
                    )
                    appendLog("SYSTEM", "[WINE-AUTO-WIRE] " + wireResult.logSummary)
                }
            }
            WineEngineFutureGuard.snapshotRegBackup(prefixDir)
            val updateCapturedOutput = java.util.Collections.synchronizedList(mutableListOf<String>())
            var updateExitCode: Int? = null
            runCatching {
                val wineElf = WineEngineFutureGuard.resolveWineBinary(wineRootfs) ?: File(wineRootfs, "bin/wine")
                val updateEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                    baseEnv = baseEnv,
                    filesDir = context.filesDir,
                    wineRootfs = wineRootfs,
                    nativeLibraryDir = nativeLibDir,
                    prefixDir = prefixDir,
                    isWinebootInit = true,
                    preferAbstractUnixDisplay = isWineAbstractUnixDisplayBound(),
                    tcpDisplayBound = isWineTcpDisplayBound(),
                    filesystemUnixDisplayBound = isWineFsUnixDisplayBound(),
                    displayNumber = activeWineDisplayNumber(),
                    filesystemUnixSocketPath = activeXServer?.filesystemUnixSocketPath()
                )
                ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                    wineRoot = wineRootfs,
                    env = updateEnv,
                    filesDir = context.filesDir,
                    nativeLibraryDir = nativeLibDir
                )
                updateEnv["WINEARCH"] = "win64"
                updateEnv["WINEPREFIX"] = prefixDir.absolutePath
                updateEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                updateEnv["WINEDEBUG"] = if (isProton11Runtime(wineRootfs)) {
                    resolveWinebootFailureDiagDebugChannels(wineRootfs)
                } else {
                    WineLaunchSpecBuilder.ensureX11AndModuleDebugChannels(
                        updateEnv["WINEDEBUG"],
                        includeX11Warnings = true,
                        includeArm64EcTraces = WineLaunchSpecBuilder.isArm64EcRuntime(wineRootfs)
                    )
                }
                updateEnv["WINEDLLOVERRIDES"] = WineLaunchSpecBuilder.buildWineDllOverrides(
                    existingOverrides = updateEnv["WINEDLLOVERRIDES"],
                    isWinebootInit = true,
                    hasLibGl = WineLaunchSpecBuilder.hasBionicLibGl(context.filesDir),
                    disableWineVulkan = baseEnv["PROTON_USE_WINED3D"] == "1" || baseEnv["WINE_D3D_CONFIG"] == "renderer=gl",
                    filesDir = context.filesDir
                )
                val updateArgs = buildArchRoutedWineCommand(translatorBin, wineElf, listOf("wineboot", "-u"))
                val updateProc = ProcessBuilder(updateArgs).apply {
                    directory(prefixDir)
                    redirectErrorStream(true)
                    File("/dev/null").takeIf { it.exists() }?.let { redirectInput(it) }
                    environment().clear()
                    environment().putAll(updateEnv)
                }.start()
                runCatching { updateProc.outputStream.close() }
                val updateDrainThread = Thread {
                    runCatching {
                        updateProc.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { rawLine ->
                            val clean = stripAnsiControlSequences(rawLine).trimEnd()
                            if (clean.isNotEmpty() && !isBox64DynarecNoise(clean)) {
                                addBoundedCapturedLine(updateCapturedOutput, clean, 160)
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
                updateProc.waitFor(35L, TimeUnit.SECONDS)
                if (updateProc.isAlive) {
                    runCatching { updateProc.inputStream.close() }
                    runCatching { updateProc.destroyForcibly() }
                } else {
                    updateExitCode = runCatching { updateProc.exitValue() }.getOrNull()
                }
                runCatching { updateDrainThread.join(1000L) }
                flushAndStopPrefixWineserverOnly(
                    translatorBin = translatorBin,
                    wineRootfs = wineRootfs,
                    prefixDir = prefixDir,
                    env = updateEnv,
                    runWinebootEndSession = false,
                    reason = "wineboot-update",
                    capturedOutput = updateCapturedOutput
                )
            }
            val updateLinesSnap = snapshotCapturedTail(updateCapturedOutput, 80)
            val updateReportedBootFailure = (updateExitCode != null && updateExitCode != 0) ||
                updateLinesSnap.any { it.contains("failed to start wineboot", ignoreCase = true) }
            var corePeStatus = verifyCorePrefixPeFilesExist(prefixDir)
            if (updateReportedBootFailure || !corePeStatus.kernel32Exists || !corePeStatus.ntdllExists) {
                if (updateLinesSnap.isNotEmpty()) {
                    appendLog(
                        "STDERR",
                        "[WINE-UPDATE-DIAG] wineboot -u diagnostics (exit=$updateExitCode, WINEDEBUG=${if (isProton11Runtime(wineRootfs)) resolveWinebootFailureDiagDebugChannels(wineRootfs) else "standard"}):\n" +
                            updateLinesSnap.joinToString("\n")
                    )
                }
                if (updateReportedBootFailure && !isProton11Runtime(wineRootfs)) {
                    // Capture targeted +loaddll,+process,+environ,+wineboot trace if initial wineboot -u did not include +loaddll
                    val retryDiagLines = java.util.Collections.synchronizedList(mutableListOf<String>())
                    runCatching {
                        val wineElfRetry = WineEngineFutureGuard.resolveWineBinary(wineRootfs) ?: File(wineRootfs, "bin/wine")
                        val retryEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                            baseEnv = baseEnv,
                            filesDir = context.filesDir,
                            wineRootfs = wineRootfs,
                            nativeLibraryDir = nativeLibDir,
                            prefixDir = prefixDir,
                            isWinebootInit = true,
                            preferAbstractUnixDisplay = isWineAbstractUnixDisplayBound(),
                            tcpDisplayBound = isWineTcpDisplayBound(),
                            filesystemUnixDisplayBound = isWineFsUnixDisplayBound(),
                            displayNumber = activeWineDisplayNumber(),
                            filesystemUnixSocketPath = activeXServer?.filesystemUnixSocketPath()
                        )
                        ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                            wineRoot = wineRootfs,
                            env = retryEnv,
                            filesDir = context.filesDir,
                            nativeLibraryDir = nativeLibDir
                        )
                        retryEnv["WINEARCH"] = "win64"
                        retryEnv["WINEPREFIX"] = prefixDir.absolutePath
                        retryEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                        retryEnv["WINEDEBUG"] = resolveWinebootFailureDiagDebugChannels(wineRootfs)
                        retryEnv["WINEDLLOVERRIDES"] = WineLaunchSpecBuilder.buildWineDllOverrides(
                            existingOverrides = null,
                            isWinebootInit = true,
                            hasLibGl = WineLaunchSpecBuilder.hasBionicLibGl(context.filesDir),
                            disableWineVulkan = baseEnv["PROTON_USE_WINED3D"] == "1" || baseEnv["WINE_D3D_CONFIG"] == "renderer=gl",
                            filesDir = context.filesDir
                        )
                        val retryArgs = buildArchRoutedWineCommand(translatorBin, wineElfRetry, listOf("wineboot", "-u"))
                        val retryProc = ProcessBuilder(retryArgs).apply {
                            directory(prefixDir)
                            redirectErrorStream(true)
                            File("/dev/null").takeIf { it.exists() }?.let { redirectInput(it) }
                            environment().clear()
                            environment().putAll(retryEnv)
                        }.start()
                        runCatching { retryProc.outputStream.close() }
                        val retryThread = Thread {
                            runCatching {
                                retryProc.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { raw ->
                                    val clean = stripAnsiControlSequences(raw).trimEnd()
                                    if (clean.isNotEmpty() && !isBox64DynarecNoise(clean)) {
                                        addBoundedCapturedLine(retryDiagLines, clean, 160)
                                    }
                                }
                            }
                        }.apply { isDaemon = true; start() }
                        retryProc.waitFor(20L, TimeUnit.SECONDS)
                        if (retryProc.isAlive) {
                            runCatching { retryProc.inputStream.close() }
                            runCatching { retryProc.destroyForcibly() }
                        }
                        runCatching { retryThread.join(1000L) }
                        flushAndStopPrefixWineserverOnly(
                            translatorBin = translatorBin,
                            wineRootfs = wineRootfs,
                            prefixDir = prefixDir,
                            env = retryEnv,
                            runWinebootEndSession = false,
                            reason = "wineboot-update-diag",
                            capturedOutput = retryDiagLines
                        )
                    }
                    val retrySnap = snapshotCapturedTail(retryDiagLines, 80)
                    if (retrySnap.isNotEmpty()) {
                        appendLog("STDERR", "[WINE-UPDATE-DIAG] (${resolveWinebootFailureDiagDebugChannels(wineRootfs)}):\n" + retrySnap.joinToString("\n"))
                    }
                }
            }
            if (!corePeStatus.kernel32Exists || !corePeStatus.ntdllExists) {
                appendLog(
                    "STDERR",
                    "[WINE-RUNTIME-SWITCH] Core PE files missing after wineboot -u (${corePeStatus.missingFiles}) — restoring from ${wineRootfs.name} PE dirs and falling back to wineboot --init"
                )
                deletePrefixUpdateTimestamp(prefixDir)
                corePeStatus = verifyAndRepairCorePrefixPeFiles(prefixDir, wineRootfs)
                appendLog(
                    if (corePeStatus.kernel32Exists && corePeStatus.ntdllExists) "SYSTEM" else "STDERR",
                    "[WINE-RUNTIME-SWITCH] Core PE restore: kernel32=${corePeStatus.kernel32Exists}, ntdll=${corePeStatus.ntdllExists}, copied=${corePeStatus.repairedCount}"
                )
                forceWinebootInitFallback = true
            }
        }

        val hadHealthySysRegBeforeInit = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        var prefixHealthy = hadHealthySysRegBeforeInit
        if (!prefixHealthy && WineEngineFutureGuard.restoreLatestHealthyRegBackup(prefixDir)) {
            appendLog("SYSTEM", "[WINE-BACKUP] Restored healthy win64 registry hives from .reg_backups/ checkpoint")
            prefixHealthy = true
        }

        if (!prefixHealthy || forceWinebootInitFallback) {
            appendLog(
                "SYSTEM",
                if (!prefixHealthy) {
                    "[WINE-FIX-V2] Cleared incomplete/mismatched .reg files (bytes=$sysBytes) — running fresh WINEARCH=win64 wineboot --init"
                } else {
                    "[WINE-RUNTIME-SWITCH] Running wineboot --init fallback after wineboot -u left missing core PE files"
                }
            )
            WineLaunchSpecBuilder.buildBox64WineserverKillCommand(translatorBin, wineRootfs)?.let { killCmd ->
                runCatching { ProcessBuilder(killCmd).directory(prefixDir).start().waitFor(5L, TimeUnit.SECONDS) }
            }
            if (!hadHealthySysRegBeforeInit) {
                WineEngineFutureGuard.clearBrokenRegistryHivesOnly(prefixDir)
            } else {
                deletePrefixUpdateTimestamp(prefixDir)
            }

            val capturedBootOutput = java.util.Collections.synchronizedList(mutableListOf<String>())
            var bootExitCode: Int? = null
            var bootInterpDiag: WineRuntimeElfValidator.Box64BinaryInterpDiagnosis? = null

            runCatching {
                val wineElfInit = WineEngineFutureGuard.resolveWineBinary(wineRootfs) ?: File(wineRootfs, "bin/wine")
                val initWineMachine = WineEngineFutureGuard.getElfMachine(wineElfInit)
                val isX86_64InitWine = initWineMachine == WineEngineFutureGuard.ELF_MACHINE_X86_64
                if (hasMismatchedArchPrefixPeBinaries(prefixDir, wineRootfs)) {
                    clearRuntimeSwitchStalePrefixPeBinariesAndTimestamp(prefixDir)
                    appendLog(
                        "SYSTEM",
                        "[WINE-INIT-ARCH-CLEAN] Purged cross-architecture PE binaries in ${prefixDir.name}/drive_c/windows/system32 before ${wineRootfs.name} wineboot.exe --init"
                    )
                }
                val diag = WineRuntimeElfValidator.classifyBox64WrappedBinaryInterpreter(wineElfInit)
                bootInterpDiag = diag
                appendLog("SYSTEM", "[WINE-INIT-ELF] ${diag.summary}")
                diag.warningMessage?.let { warn -> appendLog("SYSTEM", "[WINE-ELF-INTERP-INFO] $warn") }
                val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                    baseEnv = baseEnv,
                    filesDir = context.filesDir,
                    wineRootfs = wineRootfs,
                    nativeLibraryDir = nativeLibDir,
                    prefixDir = prefixDir,
                    isWinebootInit = true,
                    preferAbstractUnixDisplay = isWineAbstractUnixDisplayBound(),
                    tcpDisplayBound = isWineTcpDisplayBound(),
                    filesystemUnixDisplayBound = isWineFsUnixDisplayBound(),
                    displayNumber = activeWineDisplayNumber(),
                    filesystemUnixSocketPath = activeXServer?.filesystemUnixSocketPath()
                )
                ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                    wineRoot = wineRootfs,
                    env = initEnv,
                    filesDir = context.filesDir,
                    nativeLibraryDir = nativeLibDir
                )
                initEnv["WINEARCH"] = "win64"
                initEnv["WINEPREFIX"] = prefixDir.absolutePath
                initEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                baseEnv["WINE_CPU_TOPOLOGY"]?.takeIf { it.isNotBlank() }?.let { topo ->
                    initEnv["WINE_CPU_TOPOLOGY"] = topo
                }
                if (isX86_64InitWine && translatorBin.isFile && translatorBin.name.contains("box64", ignoreCase = true)) {
                    initEnv["BOX64_BOX64"] = translatorBin.absolutePath
                }
                initEnv["WINEDEBUG"] = WineLaunchSpecBuilder.ensureX11AndModuleDebugChannels(
                    initEnv["WINEDEBUG"],
                    includeX11Warnings = true,
                    includeArm64EcTraces = WineLaunchSpecBuilder.isArm64EcRuntime(wineRootfs)
                )
                initEnv["WINEDLLOVERRIDES"] = WineLaunchSpecBuilder.buildWineDllOverrides(
                    existingOverrides = initEnv["WINEDLLOVERRIDES"],
                    isWinebootInit = true,
                    hasLibGl = WineLaunchSpecBuilder.hasBionicLibGl(context.filesDir),
                    disableWineVulkan = baseEnv["PROTON_USE_WINED3D"] == "1" || baseEnv["WINE_D3D_CONFIG"] == "renderer=gl",
                    filesDir = context.filesDir
                )
                val winebootExe = File(prefixDir, "drive_c/windows/system32/wineboot.exe")
                val preloader = File(wineRootfs, "bin/wine-preloader")
                val wine64Preloader = File(wineRootfs, "bin/wine64-preloader")
                val preloaderElf = WineEngineFutureGuard.isValidElfMagic(preloader)
                val wine64PreloaderElf = WineEngineFutureGuard.isValidElfMagic(wine64Preloader)
                val preloaderAliasesWine = isPreloaderAliasToWineBinary(preloader, wineElfInit)
                initEnv["WINELOADERNOEXEC"] = "0"
                val winebootPeMachine = if (winebootExe.exists() && winebootExe.length() > 0L) {
                    WineEngineFutureGuard.inspectPeMachine(winebootExe)
                } else {
                    null
                }
                val winebootValidPe = winebootPeMachine != null
                appendLog(
                    "SYSTEM",
                    "[WINE-INIT-AUDIT] Runtime: ${wineRootfs.name} | wineboot.exe exists=${winebootExe.exists()} (size=${winebootExe.length()}B, validPe=$winebootValidPe, peMachine=${winebootPeMachine?.let { "0x${it.toString(16)}" } ?: "none"}) | wine-preloader elf=$preloaderElf (symlink=${java.nio.file.Files.isSymbolicLink(preloader.toPath())}, aliasesWine=$preloaderAliasesWine) | wine64-preloader elf=$wine64PreloaderElf (symlink=${java.nio.file.Files.isSymbolicLink(wine64Preloader.toPath())})"
                )
                val keysToCheck = listOf("WINELOADER", "WINELOADERNOEXEC", "BOX64_BOX64", "WINEESYNC", "WINEFSYNC", "PROTON_NO_KERNEL_NTSYNC", "LD_LIBRARY_PATH", "BOX64_LD_LIBRARY_PATH", "BOX64_DYNAREC_STRONGMEM", "PATHEXT")
                val envSummary = keysToCheck.joinToString(" | ") { k -> "$k=${initEnv[k] ?: "missing"}" }
                appendLog("SYSTEM", "[WINE-INIT-ENV-SUMMARY] $envSummary")

                val dosdevices = File(prefixDir, "dosdevices")
                val cSym = File(dosdevices, "c:")
                val zSym = File(dosdevices, "z:")
                val cValid = cSym.exists() && (cSym.isDirectory || java.nio.file.Files.isSymbolicLink(cSym.toPath()))
                val zValid = zSym.exists() && (zSym.isDirectory || java.nio.file.Files.isSymbolicLink(zSym.toPath()))
                appendLog("SYSTEM", "[WINE-PREFIX-AUDIT] WINEPREFIX=${prefixDir.absolutePath} | dosdevices/c: valid=$cValid | dosdevices/z: valid=$zValid")

                val winebootCommandTarget = resolveWinebootCommandTarget(prefixDir)
                val bootArgs = buildArchRoutedWineCommand(translatorBin, wineElfInit, listOf(winebootCommandTarget, "--init"))
                appendLog(
                    "SYSTEM",
                    "[WINE-INIT] Running wineboot.exe --init (STRONGMEM=${initEnv["BOX64_DYNAREC_STRONGMEM"]} | WINEDLLPATH=${initEnv["WINEDLLPATH"]} | BOX64_LD=${initEnv["BOX64_LD_LIBRARY_PATH"] ?: "none"})..."
                )
                val proc = ProcessBuilder(bootArgs).apply {
                    directory(prefixDir)
                    redirectErrorStream(true)
                    File("/dev/null").takeIf { it.exists() }?.let { redirectInput(it) }
                    environment().clear()
                    environment().putAll(initEnv)
                }.start()
                // Close stdin immediately so background Wine daemons (services.exe/rpcss.exe) never inherit an open pipe
                runCatching { proc.outputStream.close() }
                val readerThread = Thread {
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                val clean = stripAnsiControlSequences(line ?: "").trimEnd()
                                if (clean.isNotEmpty() && !isBox64DynarecNoise(clean)) {
                                    addBoundedCapturedLine(capturedBootOutput, clean, 120)
                                }
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }

                var waitedSec = 0L
                var lastHealthyRegBytes = -1L
                var healthyStableTicks = 0
                var completedEarlyViaHealthyReg = false
                val winebootTimeoutSec = 75L
                while (waitedSec < winebootTimeoutSec) {
                    if (proc.waitFor(1L, TimeUnit.SECONDS)) break
                    waitedSec++
                    if (waitedSec >= 4L && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                        val curBytes = systemRegFile.takeIf { it.isFile }?.length() ?: 0L
                        if (curBytes == lastHealthyRegBytes) {
                            healthyStableTicks++
                        } else {
                            lastHealthyRegBytes = curBytes
                            healthyStableTicks = 1
                        }
                        if (healthyStableTicks >= 3) {
                            completedEarlyViaHealthyReg = true
                            appendLog(
                                "SYSTEM",
                                "[WINE-INIT] system.reg healthy and stable (${curBytes}B after ${waitedSec}s) — releasing inherited wineboot handles without waiting for timeout"
                            )
                            break
                        }
                    }
                }
                if (proc.isAlive) {
                    runCatching { proc.inputStream.close() }
                    runCatching { proc.destroy() }
                    if (!proc.waitFor(2L, TimeUnit.SECONDS)) {
                        runCatching { proc.destroyForcibly() }
                    }
                    if (!completedEarlyViaHealthyReg) {
                        addBoundedCapturedLine(capturedBootOutput, "[WINE-INIT] Timed out after ${winebootTimeoutSec}s and killed wineboot --init", 120)
                    } else {
                        bootExitCode = 0
                    }
                } else {
                    bootExitCode = runCatching { proc.exitValue() }.getOrNull()
                }
                runCatching { readerThread.join(1500L) }

                // Flush & stop ONLY wineserver for this prefix — NEVER invoke wine-container-stop or stop SnapVM-X11!
                flushAndStopPrefixWineserverOnly(
                    translatorBin = translatorBin,
                    wineRootfs = wineRootfs,
                    prefixDir = prefixDir,
                    env = initEnv,
                    runWinebootEndSession = true,
                    reason = "wineboot-init-flush",
                    capturedOutput = capturedBootOutput
                )
            }.onFailure { err ->
                addBoundedCapturedLine(capturedBootOutput, "[WINE-INIT-EX] ${err.javaClass.simpleName}: ${err.message}", 120)
            }

            val newSysBytes = systemRegFile.takeIf { it.isFile }?.length() ?: 0L
            val newHasWin64 = WineContainerConfigStore.hasArchWin64Header(systemRegFile)
            var postHealthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
            val initFailedOutput = !postHealthy || (bootExitCode != null && bootExitCode != 0)
            appendLog(
                if (postHealthy) "SYSTEM" else "STDERR",
                "[WINE-FIX-V2] Post-init system.reg=${newSysBytes}B (win64Header=$newHasWin64, healthy=$postHealthy, exitCode=${bootExitCode ?: "timeout"})"
            )
            if (initFailedOutput) {
                val bootLinesSnap = snapshotCapturedTail(capturedBootOutput, 80)
                if (bootLinesSnap.isNotEmpty()) {
                    appendLog(
                        "STDERR",
                        "[WINE-INIT-OUTPUT] wineboot --init diagnostics (${newSysBytes}B system.reg, exit=$bootExitCode). Captured output (${bootLinesSnap.size} lines):\n" +
                            bootLinesSnap.joinToString("\n")
                    )
                } else {
                    appendLog(
                        "STDERR",
                        "[WINE-INIT-OUTPUT] wineboot --init left incomplete system.reg (${newSysBytes}B < 50000B) with no stdout/stderr output."
                    )
                }
                // Run a targeted diagnostic capture with WINEDEBUG=+loaddll,+process,+environ,+wineboot
                // (especially for bionic_proton_11_x86_64) and clean builtin overrides to pinpoint why wineboot failed.
                if (!hadHealthySysRegBeforeInit) {
                    WineEngineFutureGuard.clearBrokenRegistryHivesOnly(prefixDir)
                } else {
                    deletePrefixUpdateTimestamp(prefixDir)
                }
                val diagDebugChannels = resolveWinebootFailureDiagDebugChannels(wineRootfs)
                val diagLines = java.util.Collections.synchronizedList(mutableListOf<String>())
                var diagExitCode: Int? = null
                runCatching {
                    val wineElfDiag = WineEngineFutureGuard.resolveWineBinary(wineRootfs) ?: File(wineRootfs, "bin/wine")
                    val diagEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                        baseEnv = baseEnv,
                        filesDir = context.filesDir,
                        wineRootfs = wineRootfs,
                        nativeLibraryDir = nativeLibDir,
                        prefixDir = prefixDir,
                        isWinebootInit = true,
                        preferAbstractUnixDisplay = isWineAbstractUnixDisplayBound(),
                        tcpDisplayBound = isWineTcpDisplayBound(),
                        filesystemUnixDisplayBound = isWineFsUnixDisplayBound(),
                        displayNumber = activeWineDisplayNumber(),
                        filesystemUnixSocketPath = activeXServer?.filesystemUnixSocketPath()
                    )
                    ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                        wineRoot = wineRootfs,
                        env = diagEnv,
                        filesDir = context.filesDir,
                        nativeLibraryDir = nativeLibDir
                    )
                    diagEnv["WINEARCH"] = "win64"
                    diagEnv["WINEPREFIX"] = prefixDir.absolutePath
                    diagEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                    val isX86_64DiagWine = WineEngineFutureGuard.getElfMachine(wineElfDiag) == WineEngineFutureGuard.ELF_MACHINE_X86_64
                    if (isX86_64DiagWine && translatorBin.isFile && translatorBin.name.contains("box64", ignoreCase = true)) {
                        diagEnv["BOX64_BOX64"] = translatorBin.absolutePath
                    }
                    diagEnv["WINELOADERNOEXEC"] = "0"
                    diagEnv["WINEDEBUG"] = diagDebugChannels
                    diagEnv["WINEDLLOVERRIDES"] = WineLaunchSpecBuilder.buildWineDllOverrides(
                        existingOverrides = null,
                        isWinebootInit = true,
                        hasLibGl = WineLaunchSpecBuilder.hasBionicLibGl(context.filesDir),
                        disableWineVulkan = baseEnv["PROTON_USE_WINED3D"] == "1" || baseEnv["WINE_D3D_CONFIG"] == "renderer=gl",
                        filesDir = context.filesDir
                    )
                    diagEnv["PATHEXT"] = ".COM;.EXE;.BAT;.CMD"
                    val diagTarget = resolveWinebootCommandTarget(prefixDir)
                    val diagArgs = buildArchRoutedWineCommand(translatorBin, wineElfDiag, listOf(diagTarget, "--init"))
                    val hasPreloader = File(wineRootfs, "bin/wine-preloader").exists()
                    val hasWine = File(wineRootfs, "bin/wine").exists()
                    val hasWine64 = File(wineRootfs, "bin/wine64").exists()
                    appendLog(
                        "STDERR",
                        "[WINE-INIT-DIAG] Capturing WINEDEBUG=$diagDebugChannels diagnostics | WINELOADER=${diagEnv["WINELOADER"]} | WINELOADERNOEXEC=${diagEnv["WINELOADERNOEXEC"] ?: "unset"} | BOX64_BOX64=${diagEnv["BOX64_BOX64"] ?: "unset"} | WINESERVER=${diagEnv["WINESERVER"]} | WINEDLLPATH=${diagEnv["WINEDLLPATH"]} | PATHEXT=${diagEnv["PATHEXT"]} | winePreloader=$hasPreloader (wine=$hasWine, wine64=$hasWine64) | BOX64_PATH=${diagEnv["BOX64_PATH"] ?: "none"} | BOX64_LD=${diagEnv["BOX64_LD_LIBRARY_PATH"] ?: "none"}"
                    )
                    val diagProc = ProcessBuilder(diagArgs).apply {
                        directory(prefixDir)
                        redirectErrorStream(true)
                        File("/dev/null").takeIf { it.exists() }?.let { redirectInput(it) }
                        environment().clear()
                        environment().putAll(diagEnv)
                    }.start()
                    runCatching { diagProc.outputStream.close() }
                    val diagReader = Thread {
                        runCatching {
                            BufferedReader(InputStreamReader(diagProc.inputStream, Charsets.UTF_8)).use { r ->
                                var l: String?
                                while (r.readLine().also { l = it } != null) {
                                    val clean = stripAnsiControlSequences(l ?: "").trimEnd()
                                    if (clean.isNotEmpty() &&
                                        !isBox64DynarecNoise(clean) &&
                                        !isNoisyWinebootTraceSuccessLine(clean)
                                    ) {
                                        captureBoundedWinebootDiagLine(diagLines, clean)
                                    }
                                }
                            }
                        }
                    }.apply { isDaemon = true; start() }
                    diagProc.waitFor(25L, TimeUnit.SECONDS)
                    if (diagProc.isAlive) {
                        runCatching { diagProc.inputStream.close() }
                        runCatching { diagProc.destroyForcibly() }
                    } else {
                        diagExitCode = runCatching { diagProc.exitValue() }.getOrNull()
                    }
                    runCatching { diagReader.join(1000L) }
                    flushAndStopPrefixWineserverOnly(
                        translatorBin = translatorBin,
                        wineRootfs = wineRootfs,
                        prefixDir = prefixDir,
                        env = diagEnv,
                        runWinebootEndSession = true,
                        reason = "wineboot-diag-flush",
                        capturedOutput = diagLines
                    )
                }
                val diagSnap = snapshotHeadAndTail(diagLines)
                if (diagSnap.isNotEmpty()) {
                    appendLog("STDERR", "[WINE-INIT-DIAG] ($diagDebugChannels exit=$diagExitCode):\n" + diagSnap.joinToString("\n"))
                }
                postHealthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
                if (!postHealthy) {
                    val stubBytes = systemRegFile.takeIf { it.isFile }?.length() ?: 0L
                    cleanupFailedWinebootPrefixStub(prefixDir)
                    val headline = selectWinebootFailureHeadline(
                        diagSnap = diagSnap,
                        bootLinesSnap = bootLinesSnap,
                        fallbackExitCode = diagExitCode ?: bootExitCode ?: -1
                    )
                    val errMsg = "wineboot --init failed (${stubBytes}B system.reg stub removed; ${wineRootfs.name}): $headline"
                    _wineErrorBanner.value = errMsg
                    appendLog("STDERR", "[WINE-INIT-CLEANUP] Removed incomplete ${stubBytes}B system.reg stub in ${prefixDir.name}; aborting explorer.exe launch.")
                    return false
                }
            }

            if (postHealthy) {
                prefixHealthy = true
                if (activeSandbox != null) {
                    SandboxContainerManager.enforceHostStorageIsolation(prefixDir)
                } else {
                    WineContainerConfigStore.ensureWineDosDevices(context.filesDir, prefixDir, wineCfg)
                    WineContainerConfigStore.syncCatalogToWinePrefix(
                        filesDir = context.filesDir,
                        containerId = vm.id,
                        prefixDir = prefixDir,
                        isArm64Wine = WineLaunchSpecBuilder.isArm64EcRuntime(wineRootfs)
                    ) { _, _ -> }
                }
                WineContainerConfigStore.applyConfigToPrefix(
                    filesDir = context.filesDir,
                    prefixDir = prefixDir,
                    config = wineCfg,
                    context = context,
                    virtualDesktopEnabled = !vm.customCliFlags.contains("--snapvm-wine-direct-safe"),
                    writeUserReg = true
                )
                runCatching {
                    WineBrowserReadinessManager.fixAllForBrowsers(
                        filesDir = context.filesDir,
                        prefixDir = prefixDir,
                        containerId = vm.id,
                        nativeLibraryDir = nativeLibDir,
                        config = wineCfg,
                        context = context
                    )
                }
            }
        }

        if (prefixHealthy) {
            val activeWineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
            val isArm64Wine = activeWineBin != null && WineEngineFutureGuard.getElfMachine(activeWineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
            val isArm64EcSlot = isArm64Wine || WineLaunchSpecBuilder.isArm64EcRuntime(wineRootfs)
            if (isArm64EcSlot) {
                val fexPostSync = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                    containerId = vm.id,
                    wineRoot = wineRootfs,
                    prefixDir = prefixDir,
                    filesDir = context.filesDir
                )
                appendLog(
                    "SYSTEM",
                    "[WINE-FEX-POST-INIT] Re-ran FEXCore registry wiring: regUpdated=${fexPostSync.registryUpdated} amd64=${fexPostSync.amd64Registered} x86=${fexPostSync.x86Registered} copied=${fexPostSync.copiedDlls}"
                )
            } else {
                WineEngineFutureGuard.clearStaleFexUnixLibsAndDlls(context.filesDir, prefixDir, wineRootfs)
            }
            var finalCorePeCheck = verifyCorePrefixPeFilesExist(prefixDir)
            if (!finalCorePeCheck.kernel32Exists || !finalCorePeCheck.ntdllExists) {
                finalCorePeCheck = verifyAndRepairCorePrefixPeFiles(prefixDir, wineRootfs)
                appendLog(
                    if (finalCorePeCheck.kernel32Exists && finalCorePeCheck.ntdllExists) "SYSTEM" else "STDERR",
                    "[WINE-RUNTIME-SWITCH] Final pre-explorer core PE guard: kernel32=${finalCorePeCheck.kernel32Exists}, ntdll=${finalCorePeCheck.ntdllExists}, copied=${finalCorePeCheck.repairedCount}"
                )
            }
            if (!finalCorePeCheck.kernel32Exists || !finalCorePeCheck.ntdllExists) {
                val errMsg = "Missing core PE file(s) ${finalCorePeCheck.missingFiles} in ${prefixDir.name}/drive_c/windows/system32 after runtime switch; aborting explorer.exe launch."
                _wineErrorBanner.value = errMsg
                appendLog("STDERR", "[WINE-RUNTIME-SWITCH] $errMsg")
                return false
            }
            val coreDllReport = runCatching {
                WineV2SharpnessAndStorageEngine.preflightVerifyCoreRuntimeDlls(prefixDir, wineRootfs)
            }.getOrNull()
            if (coreDllReport != null) {
                appendLog("SYSTEM", "[WINE-CORE-DLL] ${coreDllReport.summary}")
            }
            WineEngineFutureGuard.writePrefixMeta(
                prefixDir,
                WineEngineFutureGuard.PrefixMeta(
                    runtimeId = currentRuntimeId,
                    wineVersion = WineEngineFutureGuard.detectWineVersionLabel(wineRootfs),
                    box64Version = translatorBin.name
                )
            )
            runCatching { legacyRuntimeIdFile.writeText(currentRuntimeId, Charsets.UTF_8) }
            WineEngineFutureGuard.snapshotRegBackup(prefixDir)
        }
        return prefixHealthy
    }

    fun launchWineExecutableInActiveSession(guestExecutable: String): Boolean =
        launchWineExecutableInActiveSession(guestExecutable, forceSafeMode = false)

    fun launchWineExecutableInActiveSession(
        vm: VirtualMachineEntity,
        guestExecutable: String,
        forceSafeMode: Boolean = false
    ): Boolean {
        _lastLaunchedContainer.value = vm
        return launchWineExecutableInActiveSession(guestExecutable, forceSafeMode)
    }

    fun launchWineExecutableInActiveSession(
        guestExecutable: String,
        forceSafeMode: Boolean = false
    ): Boolean {
        val vm = _lastLaunchedContainer.value ?: return false
        if (_wineRuntimeState.value != QemuProcessState.RUNNING && _wineRuntimeState.value != QemuProcessState.STARTING) return false
        val sandboxPrefix = SandboxContainerManager.activeSandboxSession.value
            ?.takeIf { it.sourceContainerId == vm.id && it.sandboxPrefixDir.isDirectory }
            ?.sandboxPrefixDir
        val prefixDir = activeWinePrefixDir?.takeIf { it.isDirectory }
            ?: sandboxPrefix
            ?: EngineModeRouter.winePrefixDir(context.filesDir, vm.id)
        if (!prefixDir.isDirectory) return false
        val wineCfg = WineContainerConfigStore.loadOrCreate(context, vm)
        val resolvedRuntime = Box64WineRootfsHelper.resolveRuntimeForContainer(context, wineCfg)
        val readyWineRootfs = activeWineRootfsDir
            ?: resolvedRuntime?.rootfsDir
            ?: Box64WineRootfsHelper.findReadyWineRootfs(context)
            ?: return false
        val wineBin = WineEngineFutureGuard.resolveWineBinary(readyWineRootfs)
            ?: File(readyWineRootfs, "bin/wine").takeIf { it.exists() }
            ?: File(readyWineRootfs, "bin/wine64")
        val wineBinMachine = WineEngineFutureGuard.getElfMachine(wineBin)
        val isArm64WineBinary = wineBinMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        val isX86_64WineBinary = wineBinMachine == WineEngineFutureGuard.ELF_MACHINE_X86_64
        val nativeLibDir = context.applicationInfo.nativeLibraryDir ?: ""
        val effectiveTranslatorPref = when {
            isX86_64WineBinary && wineCfg.translatorEngine == WineTranslatorOption.AUTO -> WineTranslatorOption.BOX64
            (isArm64WineBinary || (wineBinMachine == 0 && resolvedRuntime?.slot == BionicWineRuntimeOption.PROTON_11_ARM64EC)) &&
                wineCfg.translatorEngine == WineTranslatorOption.AUTO -> WineTranslatorOption.FEX_EMU
            else -> wineCfg.translatorEngine
        }
        if (!isArm64WineBinary && effectiveTranslatorPref != WineTranslatorOption.FEX_EMU) {
            WineEngineFutureGuard.clearStaleFexUnixLibsAndDlls(context.filesDir, prefixDir, readyWineRootfs)
        }
        val resolved = WineUserspaceTranslatorPipeline.resolveTranslator(
            nativeLibraryDir = nativeLibDir,
            filesDir = context.filesDir,
            preference = effectiveTranslatorPref
        )
        if (resolved == null && !isArm64WineBinary) return false
        val translatorBinaryForCmd = resolved?.binary ?: wineBin
        WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(context.filesDir, nativeLibDir)

        val hostTargetFile = WineEngineFutureGuard.resolveGuestPathToHostFile(guestExecutable, prefixDir)
        if (hostTargetFile != null && hostTargetFile.name.endsWith(".zip", ignoreCase = true)) {
            appendLog("SYSTEM", "[WINE-ZIP] Intercepted .zip launch (${hostTargetFile.name}) — extracting cleanly")
            val extractedExe = extractZipAndResolveLaunchGuestPath(hostTargetFile, prefixDir)
            if (extractedExe != null) {
                appendLog("SYSTEM", "[WINE-ZIP] Extracted ${hostTargetFile.name} -> launching $extractedExe")
                return launchWineExecutableInActiveSession(extractedExe, forceSafeMode)
            }
            _wineAppExitTick.value = System.currentTimeMillis()
            return true
        }
        if (guestExecutable.trim().trim('"').endsWith(".zip", ignoreCase = true)) {
            appendLog("STDERR", "[WINE-ZIP] Blocked direct Wine launch of missing .zip archive: $guestExecutable")
            return false
        }

        val peMachine = WineEngineFutureGuard.inspectPeMachine(hostTargetFile)
        if (WineEngineFutureGuard.shouldBlockArm64PeLaunch(
                guestCommand = guestExecutable,
                hostTargetFile = hostTargetFile,
                prefixDir = prefixDir,
                isArm64WineRuntime = isArm64WineBinary
            )
        ) {
            val exeKey = WineAppProfileStore.normalizeExeKey(guestExecutable)
            val diag = WineEngineFutureGuard.diagnoseAppExit(
                exeName = exeKey,
                exitCode = 193,
                peMachine = peMachine,
                activeGpuTier = _verifiedGpuTier.value
            )
            appendLog("STDERR", "[WINE-PE-GUARD] Blocked third-party ARM64 PE (0xAA64): $guestExecutable — ${diag.message}")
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
        preScan.missingDlls.firstOrNull { !ExePreflightAutoDetector.isAppPrivateOrWildcardDll(it) }?.let { firstMissing ->
            _detectedMissingDll.value = WineMissingDllDetector.buildDetectedMissingDll(firstMissing, preScan.exeName)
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
        val cmd = buildArchRoutedWineCommand(translatorBinaryForCmd, wineBin, execTokens + shimResult.extraArgs)
        val launchStartMs = System.currentTimeMillis()

        return runCatching {
            val pb = ProcessBuilder(cmd)
            val workingDir = hostTargetFile?.parentFile?.takeIf { it.isDirectory } ?: prefixDir
            pb.directory(workingDir)
            val cfgEnv = wineCfg.buildRuntimeEnvironment(
                baseEnv = linkedMapOf(),
                cacheDir = context.cacheDir,
                nativeLibraryDir = nativeLibDir
            )
            val builtEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = cfgEnv,
                filesDir = context.filesDir,
                wineRootfs = readyWineRootfs,
                nativeLibraryDir = nativeLibDir,
                prefixDir = prefixDir,
                isWinebootInit = false,
                preferAbstractUnixDisplay = isWineAbstractUnixDisplayBound(),
                tcpDisplayBound = isWineTcpDisplayBound(),
                filesystemUnixDisplayBound = isWineFsUnixDisplayBound(),
                displayNumber = activeWineDisplayNumber(),
                filesystemUnixSocketPath = activeXServer?.filesystemUnixSocketPath()
            )
            builtEnv["WINEDEBUG"] = WineLaunchSpecBuilder.resolveEffectiveWineDebug(
                rawDebug = wineCfg.resolveWineDebugChannels(),
                verboseX11DebugLog = wineCfg.verboseX11DebugLog,
                isArm64EcProton = WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs)
            )
            val resolvedLocale = wineCfg.wineLocale.trim().ifBlank { "C.UTF-8" }
            builtEnv["LC_ALL"] = resolvedLocale
            builtEnv["LANG"] = resolvedLocale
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
            }
            val execRtKind = ProtonRuntimeAuditor.detectRuntimeKind(readyWineRootfs)
            val isProtonExec = execRtKind in setOf(
                ProtonRuntimeAuditor.RuntimeKind.PROTON_9,
                ProtonRuntimeAuditor.RuntimeKind.PROTON_10,
                ProtonRuntimeAuditor.RuntimeKind.PROTON_11
            )
            val execNetDiag = WineNetworkBridgeManager.applyNetworkEnvironment(
                filesDir = context.filesDir,
                envMap = builtEnv,
                context = context,
                nativeLibraryDir = nativeLibDir,
                prefixDir = prefixDir,
                wineRoot = readyWineRootfs
            )
            WineNetworkBridgeManager.configureInternetSettingsRegistry(
                prefixDir = prefixDir,
                dnsServers = execNetDiag.dnsServers,
                filesDir = context.filesDir
            )
            appendLog(if (execNetDiag.gnutlsOk && execNetDiag.tlsCaOk) "SYSTEM" else "STDERR", execNetDiag.logLine)
            val execBaseName = guestExecutable.replace('\\', '/').substringAfterLast('/').lowercase()
            if (execBaseName == "steam.exe" || execBaseName.startsWith("steamsetup")) {
                val (tcpOk, tcpDetail) = WineNetworkBridgeManager.probeSteamEndpointTcp()
                appendLog(
                    if (tcpOk) "SYSTEM" else "STDERR",
                    "[WINE-STEAM-NET] host_cdn=$tcpOk ($tcpDetail) cert_pem=${execNetDiag.certPemOk} gnutls=${execNetDiag.gnutlsOk} netprofm=${if (execNetDiag.netprofmRegistered) "OK" else "PENDING(builtin)"}"
                )
            }
            WineAudioBridgeServer.start { line -> appendLog("SYSTEM", line) }
            runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.ensureStarted(context) }
            val execAudioCfg = WineAudioBridgeServer.configureAudioEnvironmentAndRegistry(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                config = wineCfg,
                env = builtEnv,
                isProton = isProtonExec
            )
            appendLog("SYSTEM", execAudioCfg.logLine)

            val execGpu = WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = context.filesDir,
                nativeLibraryDir = nativeLibDir,
                config = wineCfg,
                env = builtEnv,
                forceSafeMode = forceSafeMode,
                onLog = { stream, line -> appendLog(stream, line) },
                context = context
            )
            _verifiedGpuTier.value = execGpu.tier

            val execUseWineD3d = forceSafeMode ||
                execGpu.tier == WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL ||
                execGpu.tier == WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = readyWineRootfs,
                env = builtEnv,
                useWineD3dFallback = execUseWineD3d,
                filesDir = context.filesDir,
                nativeLibraryDir = nativeLibDir,
                userProvidedNativeMf = userProvidedNativeMf
            )
            val execGstreamerMissing = !userProvidedNativeMf && !WineEngineFutureGuard.hasNativeGstreamerLibs(context.filesDir, nativeLibDir)
            var execStagedKeys: Set<String> = emptySet()
            runCatching {
                val effectiveExecDllCfg = if (execUseWineD3d) {
                    wineCfg.copy(dxWrapper = WineDxWrapperOption.WINED3D_OPENGL)
                } else {
                    wineCfg
                }
                val execIsArm64Ec = WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs)
                val execAutoDll = WineAutoDllManager.syncPrefixDlls(
                    filesDir = context.filesDir,
                    prefixDir = prefixDir,
                    config = effectiveExecDllCfg,
                    isArm64EcRuntime = execIsArm64Ec,
                    existingEnvOverrides = builtEnv["WINEDLLOVERRIDES"],
                    gstreamerMissing = execGstreamerMissing
                )
                execStagedKeys = (execAutoDll.stagedSystem32 + execAutoDll.stagedSyswow64)
                    .filter { WineAutoDllManager.isValidStagedOverrideEntry(it, execIsArm64Ec) }
                    .map { WineDllCatalog.normalizeOverrideKey(it.fileName) }
                    .filter { it.isNotEmpty() }
                    .toSet()
                builtEnv["WINEDLLOVERRIDES"] = WineAutoDllManager.stripUnstagedNvapiOverrides(
                    rawOverrides = execAutoDll.mergedOverrides,
                    stagedKeys = execStagedKeys,
                    userCustomOverrides = effectiveExecDllCfg.customDllOverrides
                )
            }
            val execX11SoAudit = ProtonRuntimeAuditor.auditAndEnsureX11ClientLibsInLdPath(
                wineRoot = readyWineRootfs,
                env = builtEnv,
                filesDir = context.filesDir,
                nativeLibraryDir = nativeLibDir
            )
            if (execX11SoAudit.missingLibs.isNotEmpty()) {
                appendLog("STDERR", execX11SoAudit.logLine)
            }
            if (isArm64WineBinary && effectiveTranslatorPref != WineTranslatorOption.BOX64) {
                WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                    wineRoot = readyWineRootfs,
                    prefixDir = prefixDir,
                    env = builtEnv,
                    preferArm64Ec = true,
                    enableAvx = true,
                    filesDir = context.filesDir
                )
            } else {
                builtEnv.remove("HODLL")
                builtEnv.remove("HODLL64")
                builtEnv.remove("SNAPVM_ARM64EC_ACTIVE")
            }
            VirtualAddressSpaceProber.applyProtonMemoryAndPacingEnvironment(builtEnv, readyWineRootfs, isProtonExec)
            val execSyncProbe = WineSyncAndTopologyEngine.probeKernelSync(wineCfg.syncPrimitive)
            WineSyncAndTopologyEngine.applySyncEnvironment(
                probe = execSyncProbe,
                env = builtEnv,
                enableLargeAddressAware = wineCfg.enableLargeAddressAware,
                enableStagingSharedMemory = false,
                enableStagingWriteCopy = wineCfg.enableStagingWriteCopy
            )
            val execCpuTopo = WineSyncAndTopologyEngine.probeCpuTopology()
            WineSyncAndTopologyEngine.applyCpuTopologyEnvironment(execCpuTopo, builtEnv, pinBigCores = true)
            val execShaderDir = VulkanCapabilityProber.getShaderCacheDir(prefixDir)
            builtEnv.putIfAbsent("DXVK_STATE_CACHE_PATH", execShaderDir.absolutePath)
            builtEnv.putIfAbsent("MESA_SHADER_CACHE_DIR", execShaderDir.absolutePath)
            WinePerformanceManager.applyRuntimeSpeedups(
                envMap = builtEnv,
                pacerMode = SnapVmFramePacer.loadMode(context)
            )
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

            val workloadCategory = UniversalCompatibilityMatrix.classifyWindowsWorkload(
                exeName = guestExecutable,
                peMachine = peMachine,
                importedDlls = preScan.missingDlls
            )
            val hostHwProfile = UniversalCompatibilityMatrix.probeHostHardware(context)
            val workloadEnv = UniversalCompatibilityMatrix.buildWorkloadCompatEnv(workloadCategory, hostHwProfile)
            workloadEnv.forEach { (k, v) ->
                if (k == "WINEDLLOVERRIDES") {
                    builtEnv[k] = WineEngineFutureGuard.appendOverrideEntries(builtEnv[k], v)
                } else {
                    builtEnv.putIfAbsent(k, v)
                }
            }
            val appProfiles = WineAppProfileStore.loadProfiles(context.filesDir, vm.id)
            WineAppProfileStore.findOverrideForCommand(appProfiles, guestExecutable)?.let { overrideProfile ->
                WineAppProfileStore.applyProfileToLaunchEnv(builtEnv, overrideProfile)
                overrideProfile.audioLatencyPresetId?.takeIf { it.isNotBlank() }?.let { presetId ->
                    val preset = WineAudioBridgeServer.AudioLatencyPreset.fromId(presetId)
                    WineAudioBridgeServer.applyLatencyPreset(preset)
                    appendLog("SYSTEM", "[WINE-APP-PROFILE] Applied audio latency preset ${preset.label} for ${overrideProfile.normalizedKey()}")
                }
                val effectiveFpsCap = overrideProfile.fpsLimit ?: wineCfg.fpsLimit
                activeXServer?.targetFpsCap = effectiveFpsCap.coerceAtLeast(0)
                if (effectiveFpsCap > 0) {
                    appendLog("SYSTEM", "[WINE-APP-PROFILE] X11 + DXVK frame pacing capped at ${effectiveFpsCap} FPS for ${overrideProfile.normalizedKey()}")
                }
                if (!overrideProfile.bypassAllShims && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                    WineAppProfileStore.applyProfilesToUserReg(prefixDir, appProfiles)
                }
            } ?: run {
                activeXServer?.targetFpsCap = wineCfg.fpsLimit.coerceAtLeast(0)
            }
            if (forceSafeMode) {
                builtEnv.putAll(WineAppProfileStore.SAFE_MODE_ENV_VARS)
                builtEnv["WINE_D3D_CONFIG"] = "renderer=gl"
                builtEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    builtEnv["WINEDLLOVERRIDES"],
                    "${WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES};${WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES}"
                )
            }
            val childHwGuard = applyHardwareSafeWineEnv(
                env = builtEnv,
                pageSizeBytes = hostHwProfile.pageSizeBytes,
                vaBits = hostHwProfile.virtualAddressBits,
                hwSafeRetryStage = hwSignalRetryStage,
                forceSafeMode = forceSafeMode
            )
            val execVulkanActive = !forceSafeMode &&
                execGpu.tier != WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL &&
                execGpu.tier != WineEngineFutureGuard.VerifiedGpuTier.SOFTWARE_GL
            val execVkCaps = VulkanCapabilityProber.probeHostCapabilities(context)
            VulkanCapabilityProber.applyVulkan14AndX11ChildWindowEnv(
                caps = execVkCaps,
                check7Passed = execVulkanActive,
                env = builtEnv,
                forceSafeMode = forceSafeMode
            )
            builtEnv["WINEDLLOVERRIDES"]?.takeIf { it.isNotBlank() }?.let { rawOverrides ->
                builtEnv["WINEDLLOVERRIDES"] = WineAutoDllManager.stripUnstagedNvapiOverrides(
                    rawOverrides = rawOverrides,
                    stagedKeys = execStagedKeys,
                    userCustomOverrides = wineCfg.customDllOverrides
                )
            }
            val execX11Audit = WinlatorSysrootProvisioner.auditAndRepairWineX11Driver(
                filesDir = context.filesDir,
                wineRootfs = readyWineRootfs,
                prefixDir = prefixDir
            )
            if (execX11Audit.repairedActions.isNotEmpty() || execX11Audit.missingCritical.isNotEmpty()) {
                appendLog(if (execX11Audit.missingCritical.isEmpty()) "SYSTEM" else "STDERR", execX11Audit.logLine)
            }
            val execAccount = WineUserAccountManager.resolveAccount(wineCfg)
            WineUserAccountManager.applyAccountEnv(builtEnv, execAccount, prefixDir)
            if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                WineContainerConfigStore.ensureWineDriversAndCleanX11Reg(prefixDir, cleanDisabledVulkan = execVulkanActive)
                WineUserAccountManager.upsertWinlogonInSystemReg(prefixDir, execAccount)
                WineUserAccountManager.writeLiveUacAndAccountRegFile(prefixDir, execAccount)
                WineOleShortcutShim.disableUnsupportedAndroidDriversInSystemReg(prefixDir)
                val preExecDisplayDiag = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(
                    prefixDir = prefixDir,
                    screenSize = wineCfg.screenSize,
                    cleanDisabledVulkan = execVulkanActive
                )
                appendLog("SYSTEM", preExecDisplayDiag.logLine)
                val firstExecLow = execTokens.firstOrNull()
                    ?.replace('\\', '/')
                    ?.substringAfterLast('/')
                    ?.lowercase(Locale.ROOT)
                    .orEmpty()
                val skipLiveUacSync = firstExecLow == "reg.exe" ||
                    firstExecLow == "regedit.exe" ||
                    firstExecLow == "wineboot.exe"
                if (!skipLiveUacSync) {
                    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                        val envSnapshot = HashMap(builtEnv)
                        scope.launch(Dispatchers.IO) {
                            syncLiveWineUacBypassViaRegExe(
                                prefixDir = prefixDir,
                                translatorBinaryForCmd = translatorBinaryForCmd,
                                wineBin = wineBin,
                                baseEnv = envSnapshot,
                                account = execAccount
                            )
                        }
                    } else {
                        syncLiveWineUacBypassViaRegExe(
                            prefixDir = prefixDir,
                            translatorBinaryForCmd = translatorBinaryForCmd,
                            wineBin = wineBin,
                            baseEnv = builtEnv,
                            account = execAccount
                        )
                    }
                }
            }
            builtEnv["WINEDEBUG"] = WineLaunchSpecBuilder.resolveEffectiveWineDebug(
                rawDebug = builtEnv["WINEDEBUG"],
                verboseX11DebugLog = wineCfg.verboseX11DebugLog,
                isArm64EcProton = WineLaunchSpecBuilder.isArm64EcRuntime(readyWineRootfs)
            )
            val execDtAudit = auditWinex11DtNeededAgainstLdPath(readyWineRootfs, builtEnv)
            if (execDtAudit.missingLibs.isNotEmpty()) {
                appendLog("STDERR", execDtAudit.logLine)
            }
            appendLog(
                "SYSTEM",
                "[WINE-COMPAT] Workload=${workloadCategory.badge} | GPU=${hostHwProfile.gpuTier.label} | Guard=${childHwGuard.stageLabel}"
            )
            appendLog("CMD", buildVulkanAndDisplayLaunchDiagLine(prefixDir, builtEnv, execTokens.firstOrNull() ?: guestExecutable))
            pb.environment().apply {
                clear()
                putAll(builtEnv)
            }
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val pid = extractChildPid(proc) ?: -1
            appendLog("SYSTEM", "[WINE-EXEC] Launched Windows app: $guestExecutable (PID=$pid, display=${builtEnv["DISPLAY"]}, cwd=${workingDir.name}, gpu=${execGpu.tier.chipLabel})")
            scope.launch(Dispatchers.IO) {
                runCatching {
                    var lastErrLine: String? = null
                    var lastMemoryLimitLine: String? = null
                    var lastMissingDll: String? = null
                    val msiCapturedLines = java.util.Collections.synchronizedList(mutableListOf<String>())
                    val emittedExecBanners = HashSet<String>()
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            val trimmed = line.trim()
                            val lowLine = trimmed.lowercase()
                            if (isMsiLaunch && trimmed.isNotEmpty() && !isBox64DynarecNoise(trimmed)) {
                                addBoundedCapturedLine(msiCapturedLines, trimmed, 24)
                            }
                            if (lowLine.contains("map_fixed_area") || lowLine.contains("try_map_free_area")) {
                                lastMemoryLimitLine = trimmed
                            }
                            if (!isBox64DynarecNoise(line)) {
                                val bannerKey = repeatedBenignBannerKey(trimmed)
                                val isBenign = isBenignWineDiagnosticLine(trimmed)
                                if (bannerKey == null || emittedExecBanners.add(bannerKey)) {
                                    if (!isBenign || emittedExecBanners.add("benign:${trimmed.substringAfter(':').take(48)}")) {
                                        appendLog("STDOUT", "[${execTokens.first()}] $line")
                                    }
                                }
                                if (!isBenign && (
                                        trimmed.contains("err:", ignoreCase = true) ||
                                            trimmed.contains("vkCreate", ignoreCase = true) ||
                                            trimmed.contains("failed to initialize", ignoreCase = true)
                                        )
                                ) {
                                    lastErrLine = trimmed
                                }
                                if (lowLine.contains("nodrv_createwindow") ||
                                    lowLine.contains("the explorer process failed to start") ||
                                    lowLine.contains("lock_display_devices") ||
                                    lowLine.contains("aborted by wm_nccreate")
                                ) {
                                    val x11DebugLine = WinlatorSysrootProvisioner.buildWineX11DebugDiagnostic(
                                        wineRootfs = readyWineRootfs,
                                        prefixDir = prefixDir,
                                        sysrootDir = File(context.filesDir, "bionic_arm64_sysroot"),
                                        triggerLine = trimmed
                                    )
                                    appendLog("STDERR", x11DebugLine)
                                    val displayDiag = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(
                                        prefixDir = prefixDir,
                                        screenSize = wineCfg.screenSize
                                    )
                                    appendLog("STDERR", displayDiag.logLine)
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
                        var finalMsiCode = code
                        if (finalMsiCode == 1 && pkgName.contains("wine-mono", ignoreCase = true)) {
                            appendLog("SYSTEM", "[WINE-MSI] Retrying $pkgName once with /qn /norestart and stderr capture...")
                            runCatching {
                                val retryEnv = LinkedHashMap(builtEnv).apply {
                                    this["WINEDLLOVERRIDES"] = WineLaunchSpecBuilder.buildWineDllOverrides(
                                        existingOverrides = this["WINEDLLOVERRIDES"],
                                        isWinebootInit = false,
                                        hasLibGl = WineLaunchSpecBuilder.hasBionicLibGl(context.filesDir)
                                    )
                                }
                                val retryArgs = buildArchRoutedWineCommand(
                                    translatorBin = translatorBinaryForCmd,
                                    wineBin = wineBin,
                                    args = listOf("msiexec.exe", "/i", guestExecutable, "/qn", "/norestart")
                                )
                                val retryProc = ProcessBuilder(retryArgs).apply {
                                    directory(workingDir)
                                    redirectErrorStream(true)
                                    environment().clear()
                                    environment().putAll(retryEnv)
                                }.start()
                                val retryLines = java.util.Collections.synchronizedList(mutableListOf<String>())
                                retryProc.inputStream.bufferedReader().useLines { rLines ->
                                    rLines.forEach { rl ->
                                        val cl = stripAnsiControlSequences(rl).trim()
                                        if (cl.isNotEmpty() && !isBox64DynarecNoise(cl)) {
                                            addBoundedCapturedLine(retryLines, cl, 24)
                                        }
                                    }
                                }
                                if (retryProc.waitFor(90L, TimeUnit.SECONDS)) {
                                    finalMsiCode = retryProc.exitValue()
                                } else {
                                    runCatching { retryProc.destroyForcibly() }
                                }
                                val retryTail = synchronized(retryLines) { retryLines.takeLast(6).joinToString(" | ") }
                                if (retryTail.isNotBlank()) {
                                    addBoundedCapturedLine(msiCapturedLines, "retry: $retryTail", 36)
                                }
                            }
                        }
                        val tailSuffix = synchronized(msiCapturedLines) {
                            msiCapturedLines.takeLast(6).joinToString(" | ").takeIf { it.isNotBlank() }?.let { " — stderr: $it" }.orEmpty()
                        }
                        when (finalMsiCode) {
                            0, 1641, 3010 -> appendLog("SYSTEM", "[WINE-MSI] Installed $pkgName cleanly (exitCode=$finalMsiCode)")
                            1638 -> appendLog("SYSTEM", "[WINE-MSI] $pkgName already installed or newer version present (exitCode=1638)")
                            else -> appendLog("STDERR", "[WINE-MSI] $pkgName failed with exitCode=$finalMsiCode (check if already installed or partially registered)$tailSuffix")
                        }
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

    fun stopActiveContainer(
        force: Boolean = false,
        onProgress: ((String) -> Unit)? = null
    ) {
        scope.launch(Dispatchers.IO) {
            containerLaunchMutex.withLock {
                userRequestedStop = true
                _wineErrorBanner.value = null
                if (!force) {
                    val prefixDir = activeWinePrefixDir
                    val wineRoot = activeWineRootfsDir
                    val translator = activeWineTranslatorPath
                    if (prefixDir != null && wineRoot != null) {
                        appendLog("SYSTEM", "[WINE-SHUTDOWN] Flushing Windows registry cleanly via wineboot -e && wineserver -w...")
                        val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRoot)
                        val translatorFile = translator?.takeIf { it.isNotBlank() }?.let { File(it) } ?: wineBin
                        if (translatorFile != null) {
                            val shutdownEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                                baseEnv = activeWineEnvSnapshot,
                                filesDir = context.filesDir,
                                wineRootfs = wineRoot,
                                nativeLibraryDir = context.applicationInfo.nativeLibraryDir ?: "",
                                prefixDir = prefixDir,
                                isWinebootInit = false,
                                displayNumber = activeWineDisplayNumber()
                            )
                            flushAndStopPrefixWineserverOnly(
                                translatorBin = translatorFile,
                                wineRootfs = wineRoot,
                                prefixDir = prefixDir,
                                env = shutdownEnv,
                                runWinebootEndSession = true,
                                reason = "wine-shutdown-flush"
                            )
                        }
                    }
                }
                if (SnapDisplayPortPool.activeSessions.value.none { it.engine != SnapDisplayPortPool.EngineKind.WINE }) {
                    runCatching { SnapVmSessionService.stop(context) }
                }
                forceKillContainerInternal()
                _wineErrorBanner.value = null
                _wineRuntimeState.value = QemuProcessState.STOPPED
                onProgress?.invoke("Stopped Wine container cleanly")
            }
        }
    }

    /**
     * Flushes registry hives (`wineboot -e` when requested) and waits for/terminates ONLY the
     * prefix-scoped `wineserver` (`wineserver -w` then `wineserver -k`).
     *
     * CRITICAL: Never tears down `activeXServer` (`SnapVM-X11`), `WineAudioBridgeServer`, or
     * `SnapVmSessionService`, so `wineboot --init` can flush cleanly right before `explorer.exe`
     * spawns on the already-running X11 display server.
     */
    internal fun flushAndStopPrefixWineserverOnly(
        translatorBin: File,
        wineRootfs: File,
        prefixDir: File,
        env: Map<String, String>,
        runWinebootEndSession: Boolean,
        reason: String,
        capturedOutput: MutableList<String>? = null
    ): Boolean {
        val result = stopPrefixWineserverOnly(
            translatorBin = translatorBin,
            wineRootfs = wineRootfs,
            prefixDir = prefixDir,
            env = env,
            runWinebootEndSession = runWinebootEndSession,
            capturedOutput = capturedOutput
        )
        appendLog("SYSTEM", "[WINE-SERVER-FLUSH] $reason | ${result.logSummary} | x11Preserved=${activeXServer?.isRunning() == true}")
        return result.wineserverStopped
    }

    private fun forceKillContainerInternal() {
        userRequestedStop = true
        _wineErrorBanner.value = null
        currentProcess?.let { proc ->
            appendLog("SYSTEM", "[WINE-STOP] Terminating Wine container process (PID=${_activeWinePid.value ?: "?"})...")
            runCatching { proc.destroyForcibly() }
        }
        cleanupAfterExit()
    }

    private fun runWineRegCommand(
        prefixDir: File,
        translatorBinaryForCmd: File,
        wineBin: File,
        baseEnv: Map<String, String>,
        account: WineUserAccount,
        regArgs: List<String>,
        timeoutSec: Long = 10L
    ): Pair<Int, String> {
        val cmd = buildArchRoutedWineCommand(translatorBinaryForCmd, wineBin, regArgs)
        val pb = ProcessBuilder(cmd)
        pb.directory(prefixDir)
        pb.environment().apply {
            clear()
            putAll(baseEnv)
            put("WINEDEBUG", "-all")
            if (account.passwordless) {
                put(
                    "__COMPAT_LAYER",
                    WineLaunchSpecBuilder.appendCompatLayerToken(baseEnv["__COMPAT_LAYER"], "RunAsInvoker")
                )
            }
        }
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val outputRef = java.util.concurrent.atomic.AtomicReference("")
        val drainer = Thread {
            runCatching {
                outputRef.set(proc.inputStream.bufferedReader().use { it.readText() })
            }
        }.apply {
            isDaemon = true
            start()
        }
        val finished = proc.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) {
            runCatching { proc.destroyForcibly() }
        }
        runCatching { drainer.join(250L) }
        val rc = if (finished) proc.exitValue() else -1
        val snippet = stripAnsiControlSequences(outputRef.get())
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isBox64DynarecNoise(it) }
            .take(2)
            .joinToString(" | ")
            .take(180)
        return rc to snippet
    }

    private fun syncLiveWineUacBypassViaRegExe(
        prefixDir: File,
        translatorBinaryForCmd: File,
        wineBin: File,
        baseEnv: Map<String, String>,
        account: WineUserAccount = WineUserAccount()
    ) {
        if (!uacLiveRegSyncedPrefixes.add(prefixDir.absolutePath)) return
        val startMs = System.currentTimeMillis()
        runCatching {
            val regFile = WineUserAccountManager.writeLiveUacAndAccountRegFile(prefixDir, account)
            val (importRc, importDetail) = runWineRegCommand(
                prefixDir = prefixDir,
                translatorBinaryForCmd = translatorBinaryForCmd,
                wineBin = wineBin,
                baseEnv = baseEnv,
                account = account,
                regArgs = WineUserAccountManager.buildRegImportArgs(regFile),
                timeoutSec = 10L
            )
            var effectiveRc = importRc
            var detail = importDetail
            if (importRc != 0 && account.passwordless) {
                // Fallback: write HKCU\Environment directly without cmd.exe chaining so RunAsInvoker is live
                val (hkcuRc, hkcuDetail) = runWineRegCommand(
                    prefixDir = prefixDir,
                    translatorBinaryForCmd = translatorBinaryForCmd,
                    wineBin = wineBin,
                    baseEnv = baseEnv,
                    account = account,
                    regArgs = listOf(
                        "reg.exe", "add", """HKCU\Environment""",
                        "/v", "__COMPAT_LAYER", "/t", "REG_SZ", "/d", "RunAsInvoker", "/f"
                    ),
                    timeoutSec = 6L
                )
                effectiveRc = hkcuRc
                detail = listOfNotNull(
                    importDetail.takeIf { it.isNotBlank() }?.let { "import=$importRc:$it" },
                    hkcuDetail.takeIf { it.isNotBlank() }?.let { "hkcu=$hkcuRc:$it" }
                ).joinToString(" ; ")
            }
            val elapsed = System.currentTimeMillis() - startMs
            val suffix = if (detail.isNotBlank() && effectiveRc != 0) " [$detail]" else ""
            appendLog(
                "SYSTEM",
                "[WINE-UAC-BYPASS] Synced live wineserver UAC/account policies via reg.exe import (user=${account.domain}\\${account.username}, passwordless=${account.passwordless}, exit=$effectiveRc, ${elapsed}ms)$suffix"
            )
        }.onFailure { err ->
            uacLiveRegSyncedPrefixes.remove(prefixDir.absolutePath)
            appendLog("SYSTEM", "[WINE-UAC-BYPASS] Live wineserver UAC policy sync skipped (${err.message})")
        }
    }

    private fun cleanupAfterExit() {
        releaseCpuWakeLock()
        hostDnsSync.stopLiveMonitoring()

        val wineTranslator = activeWineTranslatorPath
        val wineRootfs = activeWineRootfsDir
        val winePrefix = activeWinePrefixDir
        val wineEnv = activeWineEnvSnapshot
        activeWineTranslatorPath = null
        activeWineRootfsDir = null
        activeWinePrefixDir = null
        activeWineEnvSnapshot = emptyMap()
        uacLiveRegSyncedPrefixes.clear()

        activeWineServerProcess?.let { wsProc ->
            activeWineServerProcess = null
            runCatching {
                wsProc.destroy()
                if (wsProc.isAlive) wsProc.destroyForcibly()
            }
        }
        if (winePrefix != null) {
            val activeSandboxToClose = SandboxContainerManager.activeSandboxSession.value
                ?.takeIf { it.sandboxPrefixDir.absolutePath == winePrefix.absolutePath }
            val runCleanup = {
                killWinePrefixProcesses(
                    translatorPath = wineTranslator,
                    wineRootfs = wineRootfs,
                    prefixDir = winePrefix,
                    env = wineEnv,
                    reason = "wine-container-stop"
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
        activeVncObserverJob?.cancel()
        activeVncObserverJob = null
        _activeXServerFlow.value = null
        activeXServer?.let { xServer ->
            xServer.targetFpsCap = 0
            activeXServer = null
            runCatching { xServer.stop() }
        }
        _activeVncClientFlow.value = null
        activeVncClient?.let { vnc ->
            activeTigerVncFrameListener?.let { vnc.removeNativeFrameListener(it) }
            activeTigerVncFrameListener = null
            activeVncClient = null
            runCatching { vnc.disconnect() }
        }
        activeTigerVncProcess?.let { proc ->
            activeTigerVncProcess = null
            runCatching {
                proc.destroy()
                if (proc.isAlive) proc.destroyForcibly()
            }
        }
        _activeDisplayBackend.value = WineDisplayBackend.SNAPVM_X11
        _activeWineContainerId.value?.let { cid ->
            SnapVirgl3dSidecar.stop("wine_$cid")
        }
        activeWineDisplayLease?.let { lease ->
            activeWineDisplayLease = null
            SnapDisplayPortPool.releaseWineDisplay(lease.ownerId)
        }
        // Keep shared multi-client PulseAudio alive if SnapLinux or QEMU still has an active session
        if (SnapDisplayPortPool.activeSessions.value.none { it.engine != SnapDisplayPortPool.EngineKind.WINE }) {
            runCatching { WineAudioBridgeServer.stop() }
            runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.stop() }
        }
        _wineMappedWindowCount.value = 0
        _wineMappedWindows.value = emptyList()
        _wineLivePerfMetrics.value = WineLivePerfMetrics()
        _wineX11Framebuffer.value = null
        currentProcess = null
        _activeWinePid.value = null
        _activeWineContainerId.value = null
        _activeWineContainerName.value = null
        _activeWineAccelStatus.value = ""
        if (_wineRuntimeState.value != QemuProcessState.ERROR) {
            _wineRuntimeState.value = QemuProcessState.STOPPED
        }
        if (SnapDisplayPortPool.activeSessions.value.isEmpty()) {
            runCatching { SnapVmSessionService.stop(context) }
        }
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
            ?: wineRootfs?.let { WineLaunchSpecBuilder.resolveWineserverBinary(it) }
        if (translatorFile != null && wineRootfs != null) {
            val killCmd = WineLaunchSpecBuilder.buildBox64WineserverKillCommand(translatorFile, wineRootfs)
            if (killCmd != null) {
                killCmdRan = true
                runCatching {
                    val killEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                        baseEnv = env,
                        filesDir = context.filesDir,
                        wineRootfs = wineRootfs,
                        nativeLibraryDir = context.applicationInfo.nativeLibraryDir ?: "",
                        prefixDir = prefixDir,
                        isWinebootInit = false,
                        displayNumber = activeWineDisplayNumber()
                    )
                    killEnv["WINEPREFIX"] = prefixDir.absolutePath
                    val wsKill = ProcessBuilder(killCmd).apply {
                        directory(prefixDir)
                        redirectErrorStream(true)
                        environment().clear()
                        environment().putAll(killEnv)
                    }.start()
                    if (!wsKill.waitFor(4L, TimeUnit.SECONDS)) {
                        runCatching { wsKill.destroyForcibly() }
                    }
                    // Allow exiting wine/box64 children a short grace window after wineserver -k
                    // so normal shutdown settles with orphanPidsKilled=0 instead of racing termination.
                    val drainDeadline = System.currentTimeMillis() + 750L
                    while (System.currentTimeMillis() < drainDeadline && hasActiveOrphanWinePrefixProcesses(prefixDir)) {
                        Thread.sleep(150L)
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
            val prefixTmp = File(prefixDir, "tmp")
            if (prefixTmp.isDirectory) {
                prefixTmp.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.startsWith("snapvm_xshm_") || f.name.endsWith(".reg.tmp"))) {
                        f.delete()
                    }
                }
            }
        }
        appendLog(
            "SYSTEM",
            "[WINE-CLEANUP] wineserver -k=${if (killCmdRan) "ran" else "skipped"} ($reason) | orphanPidsKilled=$killedOrphans | prefix=${prefixDir.name}"
        )
    }

    fun buildExportableWineCrashReport(): String {
        val sb = StringBuilder()
        sb.appendLine("=== SnapVM Studio Wine / Proton Container Diagnostic Report ===")
        sb.appendLine("Timestamp: ${Date()}")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("Active Container: ${_activeWineContainerName.value ?: "none"} (ID=${_activeWineContainerId.value ?: "none"})")
        sb.appendLine("State: ${_wineRuntimeState.value} | PID: ${_activeWinePid.value ?: "none"} | Exit: ${_wineLastExitCode.value ?: "none"}")
        sb.appendLine("Command: ${_activeWineCommandLine.value}")
        sb.appendLine("Last Error: ${_wineErrorBanner.value ?: "none"}")
        sb.appendLine("--- Wine Console Output ---")
        for (line in _wineLogs.value) {
            sb.appendLine("[${line.timestamp}] [${line.stream}] ${line.text}")
        }
        return sb.toString()
    }

    private fun extractZipAndResolveLaunchGuestPath(zipFile: File, prefixDir: File): String? {
        return runCatching {
            val entries = mutableListOf<String>()
            java.util.zip.ZipFile(zipFile).use { zf ->
                val e = zf.entries()
                while (e.hasMoreElements()) {
                    val ze = e.nextElement()
                    val normalized = ze.name.replace('\\', '/')
                    if (normalized.contains("..") || normalized.startsWith("/")) {
                        appendLog("STDERR", "[WINE-ZIP] Blocked Zip-Slip path entry: ${ze.name}")
                        return@runCatching null
                    }
                    if (!ze.isDirectory) entries.add(normalized)
                }
            }
            val exeEntries = entries.filter { it.endsWith(".exe", ignoreCase = true) }
            val dllEntries = entries.filter { it.endsWith(".dll", ignoreCase = true) }
            val driveC = File(prefixDir, "drive_c")
            if (exeEntries.isEmpty() && dllEntries.isNotEmpty()) {
                val sys32 = File(driveC, "windows/system32").apply { mkdirs() }
                val syswow64 = File(driveC, "windows/syswow64").apply { mkdirs() }
                val sys32Canon = sys32.canonicalPath
                val syswowCanon = syswow64.canonicalPath
                val tmpDir = File(context.cacheDir, "wine_zip_dll_${System.nanoTime()}").apply { mkdirs() }
                var stagedCount = 0
                try {
                    java.util.zip.ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val normalized = entry.name.replace('\\', '/')
                            if (!entry.isDirectory &&
                                !normalized.contains("..") &&
                                !normalized.startsWith("/") &&
                                normalized.endsWith(".dll", ignoreCase = true)
                            ) {
                                val nameOnly = normalized.substringAfterLast('/')
                                if (nameOnly.isNotBlank() && !nameOnly.contains("..")) {
                                    val tmpFile = File(tmpDir, nameOnly)
                                    tmpFile.outputStream().use { out -> zis.copyTo(out) }
                                    val peMachine = WineEngineFutureGuard.inspectPeMachine(tmpFile)
                                    val destDir = when (peMachine) {
                                        WineEngineFutureGuard.PE_MACHINE_ARM64 -> {
                                            appendLog("STDERR", "[WINE-ZIP] Blocked ARM64 (0xAA64) DLL inside archive: $nameOnly")
                                            null
                                        }
                                        WineEngineFutureGuard.PE_MACHINE_I386 -> syswow64
                                        WineEngineFutureGuard.PE_MACHINE_AMD64 -> sys32
                                        else -> {
                                            val lowPath = normalized.lowercase()
                                            if (lowPath.contains("x86/") || lowPath.contains("x32/") || lowPath.contains("syswow64")) {
                                                syswow64
                                            } else {
                                                sys32
                                            }
                                        }
                                    }
                                    if (destDir != null) {
                                        val destFile = File(destDir, nameOnly)
                                        val destCanon = destFile.canonicalPath
                                        val expectedPrefix = if (destDir == syswow64) "$syswowCanon/" else "$sys32Canon/"
                                        if (destCanon.startsWith(expectedPrefix)) {
                                            ContainerLockManager.unlinkBeforeWrite(destFile)
                                            if (ContainerLockManager.atomicCopy(tmpFile, destFile)) {
                                                stagedCount++
                                            }
                                        }
                                    }
                                    tmpFile.delete()
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                } finally {
                    tmpDir.deleteRecursively()
                }
                appendLog("SYSTEM", "[WINE-ZIP] Staged $stagedCount DLL(s) from ${zipFile.name} into system32/syswow64 (no executable to launch)")
                return@runCatching null
            }
            val appName = zipFile.nameWithoutExtension.ifBlank { "PortableApp" }
            val extractedDir = WineSoftwareHubCatalog.extractPortableZipToProgramFiles(zipFile, prefixDir, appName).getOrThrow()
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

    private fun buildArchRoutedWineCommand(translatorBin: File, wineBin: File, args: List<String>): List<String> {
        val isArm64Elf = WineEngineFutureGuard.getElfMachine(wineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        return buildList {
            if (!isArm64Elf && translatorBin.absolutePath != wineBin.absolutePath) {
                add(translatorBin.absolutePath)
            }
            add(wineBin.absolutePath)
            addAll(args)
        }
    }

    private fun acquireCpuWakeLock() {
        runCatching {
            if (cpuWakeLock?.isHeld == true) return
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SnapVMStudio:WineContainerCpuLock")
            lock.setReferenceCounted(false)
            lock.acquire(4L * 60L * 60L * 1000L)
            cpuWakeLock = lock
        }
    }

    private fun releaseCpuWakeLock() {
        runCatching {
            cpuWakeLock?.let { if (it.isHeld) it.release() }
        }
        cpuWakeLock = null
    }

    private fun extractChildPid(process: Process): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val pidLong = Process::class.java.getMethod("pid").invoke(process) as? Long
                if (pidLong != null && pidLong > 0L) return pidLong.toInt()
            }
        }
        return runCatching {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            (field.get(process) as? Number)?.toInt()
        }.getOrNull()
    }

    fun shutdown() {
        monitorJob?.cancel()
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            scope.launch(Dispatchers.IO) { forceKillContainerInternal() }
        } else {
            forceKillContainerInternal()
        }
    }

    companion object {
        private val activeManagerInstances = java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(java.util.WeakHashMap<WineContainerProcessManager, Boolean>())
        )

        fun setWineEraTheme(era: SnapVmWindowDecorator.WindowsEraTheme) {
            synchronized(activeManagerInstances) {
                activeManagerInstances.forEach { it.setWineEraTheme(era) }
            }
        }

        private val ANSI_CSI_OSC_REGEX = Regex("\\u001B\\[[0-9;?=<>]*[A-Za-z]|\\u001B\\][^\\u0007]*\\u0007|\\u001B[()AB012]")

        fun stripAnsiControlSequences(raw: String): String =
            raw.replace(ANSI_CSI_OSC_REGEX, "")

        internal fun shouldSuppressWineExitError(exitCode: Int, userRequestedStop: Boolean): Boolean =
            userRequestedStop && (exitCode == 0 || exitCode == 1 || exitCode == 129 || exitCode == 130 || exitCode == 137 || exitCode == 143 || exitCode == -1)

        internal fun normalizeWineExitCode(exitCode: Int, userRequestedStop: Boolean): Int =
            if (shouldSuppressWineExitError(exitCode, userRequestedStop)) 0 else exitCode

        /**
         * Reads `Max stack size` from `/proc/self/limits` and `/proc/sys/vm/legacy_va_layout` so
         * Box64 spawn diagnostics surface tight stack limits or Android seccomp state before launch.
         */
        fun auditBox64SeccompAndStackLimit(env: Map<String, String>): String {
            val stackLine = runCatching {
                File("/proc/self/limits").takeIf { it.isFile }?.useLines { lines ->
                    lines.firstOrNull { it.startsWith("Max stack size") }?.trim()
                }
            }.getOrNull() ?: "unknown"
            val legacyVa = runCatching {
                File("/proc/sys/vm/legacy_va_layout").takeIf { it.isFile }?.readText()?.trim()
            }.getOrNull() ?: "n/a"
            val seccomp = WineSyncAndTopologyEngine.isAndroidSeccompActive()
            return "[WINE-SECCOMP-AUDIT] seccomp=$seccomp legacyVa=$legacyVa limits=($stackLine) strongmem=${env["BOX64_DYNAREC_STRONGMEM"] ?: "default"}"
        }

        /**
         * Reaps lingering orphan `box64`/`wine`/`wineserver` child PIDs strictly matching
         * `WINEPREFIX=<prefixDir.absolutePath>` inside `/proc/<pid>/environ`.
         */
        fun hasActiveOrphanWinePrefixProcesses(prefixDir: File): Boolean =
            prefixDir.isDirectory && sweepOrphanWinePrefixProcesses(prefixDir = prefixDir, killer = {}) > 0

        fun drainOrphanPrefixProcesses(prefixDir: File): Int {
            val targetEnv = "WINEPREFIX=${prefixDir.absolutePath}"
            val selfPid = android.os.Process.myPid()
            val procRoot = File("/proc")
            if (!procRoot.isDirectory) return 0
            var drained = 0
            procRoot.listFiles()?.forEach { entry ->
                val pid = entry.name.toIntOrNull() ?: return@forEach
                if (pid <= 1 || pid == selfPid) return@forEach
                val matched = runCatching {
                    val cmdline = File(entry, "cmdline").readBytes().toString(Charsets.UTF_8)
                    val isWineProc = cmdline.contains("box64", ignoreCase = true) ||
                        cmdline.contains("wine", ignoreCase = true)
                    if (!isWineProc) return@runCatching false
                    val environ = File(entry, "environ").readBytes().toString(Charsets.UTF_8)
                    environ.split('\u0000').any { it == targetEnv }
                }.getOrDefault(false)
                if (matched) {
                    runCatching {
                        android.os.Process.sendSignal(pid, android.system.OsConstants.SIGTERM)
                        drained++
                    }
                }
            }
            return drained
        }

        internal fun shouldTriggerSystemRegRepair(systemRegSizeBytes: Long): Boolean =
            systemRegSizeBytes < WineContainerConfigStore.MIN_HEALTHY_SYSTEM_REG_BYTES

        data class HardwareSafeEnvReport(
            val stageLabel: String,
            val appliedGuards: List<String>
        )

        fun detectHostPageSizeBytes(): Long = runCatching {
            android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
        }.getOrDefault(4096L).takeIf { it > 0L } ?: 4096L

        private fun isValidGnuLdScript(file: File): Boolean {
            if (!file.isFile) return false
            val len = file.length()
            if (len !in 4L..4096L) return false
            val sample = runCatching {
                file.inputStream().use { ins ->
                    val buf = ByteArray(minOf(len.toInt(), 512))
                    val read = ins.read(buf)
                    if (read <= 0) "" else String(buf, 0, read, Charsets.US_ASCII)
                }
            }.getOrDefault("")
            if (sample.isBlank()) return false
            return sample.contains("GNU ld script", ignoreCase = true) ||
                sample.contains("GROUP(", ignoreCase = true) ||
                sample.contains("GROUP (", ignoreCase = true) ||
                sample.contains("INPUT(", ignoreCase = true) ||
                sample.contains("INPUT (", ignoreCase = true) ||
                sample.contains("OUTPUT_FORMAT(", ignoreCase = true)
        }

        private fun hasElfMagicHeader(file: File): Boolean {
            if (!file.isFile || file.length() < 4L) return false
            return runCatching {
                file.inputStream().use { ins ->
                    val magic = ByteArray(4)
                    ins.read(magic) == 4 &&
                        magic[0] == 0x7F.toByte() &&
                        magic[1] == 'E'.code.toByte() &&
                        magic[2] == 'L'.code.toByte() &&
                        magic[3] == 'F'.code.toByte()
                }
            }.getOrDefault(false)
        }

        /**
         * Scans `bionic_arm64_sysroot/usr/lib` for genuinely dangling symlinks, 0-byte regular `.so`
         * files, or truncated non-ELF non-ld-script stubs that cause Android's `linker64` to raise
         * `SIGBUS` (135) on `mmap`.
         *
         * CRITICAL: NEVER deletes valid symbolic links whose resolved target exists and is valid,
         * valid small GNU ld scripts (`GROUP(...)`/`INPUT(...)`), or valid ELF stubs.
         */
        fun purgeBrokenBionicSysrootLibraries(filesDir: File): List<String> {
            val libDir = File(filesDir, "bionic_arm64_sysroot/usr/lib")
            if (!libDir.isDirectory) return emptyList()
            val removed = mutableListOf<String>()
            val entries = libDir.listFiles() ?: return emptyList()
            for (f in entries) {
                val name = f.name
                if (!name.endsWith(".so") && !name.contains(".so.")) continue
                val path = f.toPath()
                val isSym = runCatching { Files.isSymbolicLink(path) }.getOrDefault(false)
                if (isSym) {
                    // Validate symlink target via direct stat (f.isFile/length) & readSymbolicLink
                    // instead of relying solely on Path.toRealPath(), which can throw
                    // AccessDeniedException across Android's 0711 /data/app/~~<hash>/ directories
                    // and falsely purge valid 16KB symlinks (libk5crypto.so.3, libtalloc.so.2, etc.).
                    val directTargetValid = runCatching {
                        f.isFile && f.length() > 0L &&
                            (f.length() >= 52L || hasElfMagicHeader(f) || isValidGnuLdScript(f))
                    }.getOrDefault(false)
                    val resolvedTargetValid = directTargetValid || runCatching {
                        val rawTarget = Files.readSymbolicLink(path).toString()
                        val targetFile = if (rawTarget.startsWith("/")) File(rawTarget) else File(libDir, rawTarget)
                        targetFile.isFile && targetFile.length() > 0L &&
                            (targetFile.length() >= 52L || hasElfMagicHeader(targetFile) || isValidGnuLdScript(targetFile))
                    }.getOrDefault(false)
                    if (!resolvedTargetValid) {
                        if (runCatching { Files.deleteIfExists(path) }.getOrDefault(false)) {
                            removed.add(name)
                        }
                    }
                    continue
                }
                if (!f.isFile) continue
                val len = f.length()
                val isZeroByteFile = len == 0L
                val isTruncatedGarbage = len in 1L..51L && !hasElfMagicHeader(f) && !isValidGnuLdScript(f)
                if (isZeroByteFile || isTruncatedGarbage) {
                    if (runCatching { Files.deleteIfExists(path) }.getOrDefault(false)) {
                        removed.add(name)
                    }
                }
            }
            return removed
        }

        data class PrefixWineserverFlushResult(
            val ranWinebootEndSession: Boolean,
            val ranWineserverWait: Boolean,
            val ranWineserverKill: Boolean,
            val wineserverStopped: Boolean,
            val touchedXServer: Boolean,
            val logSummary: String
        )

        /**
         * Prefix-only `wineserver` flush/stop helper used by `wineboot --init` and `wineboot -u`.
         * Strictly scoped to `prefixDir` and NEVER touches any `WinlatorXServer` (`SnapVM-X11`) instance.
         */
        fun stopPrefixWineserverOnly(
            translatorBin: File,
            wineRootfs: File,
            prefixDir: File,
            env: Map<String, String>,
            runWinebootEndSession: Boolean = true,
            capturedOutput: MutableList<String>? = null
        ): PrefixWineserverFlushResult {
            val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
            var ranEndSession = false
            var ranWait = false
            var ranKill = false
            var waitFinishedCleanly = false

            val flushEnv = LinkedHashMap(env).apply {
                this["WINEPREFIX"] = prefixDir.absolutePath
                this["WINEDLLOVERRIDES"] = WineLaunchSpecBuilder.buildWineDllOverrides(
                    existingOverrides = this["WINEDLLOVERRIDES"],
                    isWinebootInit = false,
                    hasLibGl = false
                )
            }
            val devNull = File("/dev/null").takeIf { it.exists() }

            if (runWinebootEndSession && wineBin != null && wineBin.isFile) {
                ranEndSession = true
                runCatching {
                    val isArm64 = WineEngineFutureGuard.getElfMachine(wineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
                    val cmd = if (isArm64 || translatorBin.absolutePath == wineBin.absolutePath) {
                        listOf(wineBin.absolutePath, "wineboot", "-e")
                    } else {
                        listOf(translatorBin.absolutePath, wineBin.absolutePath, "wineboot", "-e")
                    }
                    val p = ProcessBuilder(cmd).apply {
                        directory(prefixDir)
                        redirectErrorStream(true)
                        devNull?.let { redirectInput(it) }
                        environment().clear()
                        environment().putAll(flushEnv)
                    }.start()
                    runCatching { p.outputStream.close() }
                    val drain = Thread {
                        runCatching { p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { } }
                    }.apply { isDaemon = true; start() }
                    if (!p.waitFor(4L, TimeUnit.SECONDS)) {
                        runCatching { p.inputStream.close() }
                        runCatching { p.destroyForcibly() }
                    }
                    runCatching { drain.join(500L) }
                }
            }

            WineLaunchSpecBuilder.buildBox64WineserverWaitCommand(translatorBin, wineRootfs)?.let { waitCmd ->
                ranWait = true
                runCatching {
                    val wProc = ProcessBuilder(waitCmd).apply {
                        directory(prefixDir)
                        redirectErrorStream(true)
                        devNull?.let { redirectInput(it) }
                        environment().clear()
                        environment().putAll(flushEnv)
                    }.start()
                    runCatching { wProc.outputStream.close() }
                    val wReader = Thread {
                        runCatching {
                            BufferedReader(InputStreamReader(wProc.inputStream, Charsets.UTF_8)).use { r ->
                                var l: String?
                                while (r.readLine().also { l = it } != null) {
                                    val c = stripAnsiControlSequences(l ?: "").trimEnd()
                                    if (c.isNotEmpty() && capturedOutput != null) {
                                        synchronized(capturedOutput) {
                                            if (capturedOutput.size >= 120) capturedOutput.removeAt(0)
                                            capturedOutput.add("[wineserver-w] $c")
                                        }
                                    }
                                }
                            }
                        }
                    }.apply { isDaemon = true; start() }
                    waitFinishedCleanly = wProc.waitFor(8L, TimeUnit.SECONDS)
                    if (!waitFinishedCleanly && wProc.isAlive) {
                        runCatching { wProc.inputStream.close() }
                        runCatching { wProc.destroyForcibly() }
                    }
                    runCatching { wReader.join(500L) }
                }
            }

            var orphanDrained = 0
            if (!waitFinishedCleanly) {
                WineLaunchSpecBuilder.buildBox64WineserverKillCommand(translatorBin, wineRootfs)?.let { killCmd ->
                    ranKill = true
                    runCatching {
                        val kProc = ProcessBuilder(killCmd).apply {
                            directory(prefixDir)
                            redirectErrorStream(true)
                            devNull?.let { redirectInput(it) }
                            environment().clear()
                            environment().putAll(flushEnv)
                        }.start()
                        runCatching { kProc.outputStream.close() }
                        if (!kProc.waitFor(4L, TimeUnit.SECONDS)) {
                            runCatching { kProc.destroyForcibly() }
                        } else if (kProc.exitValue() == 0) {
                            waitFinishedCleanly = true
                        }
                    }
                }
                orphanDrained = drainOrphanPrefixProcesses(prefixDir)
                if (orphanDrained > 0) {
                    runCatching { Thread.sleep(150L) }
                } else if (ranKill && !waitFinishedCleanly) {
                    val residual = drainOrphanPrefixProcesses(prefixDir)
                    if (residual == 0) {
                        waitFinishedCleanly = true
                    }
                    orphanDrained = residual
                }
            } else {
                orphanDrained = drainOrphanPrefixProcesses(prefixDir)
            }

            val summary = "wineboot-e=$ranEndSession wineserver-w=$ranWait(clean=$waitFinishedCleanly) wineserver-k=$ranKill orphansDrained=$orphanDrained prefix=${prefixDir.name}"
            return PrefixWineserverFlushResult(
                ranWinebootEndSession = ranEndSession,
                ranWineserverWait = ranWait,
                ranWineserverKill = ranKill,
                wineserverStopped = waitFinishedCleanly || ranKill,
                touchedXServer = false,
                logSummary = summary
            )
        }

        /**
         * Hardware-level Wine/Box64 environment guard that eliminates early `SIGBUS (135)` /
         * `SIGSEGV (139)` crashes on 16KB page-size kernels (Android 15/16), strict ARM64 unaligned
         * atomics, and 39-bit VA kernels (`0x7f00000000` preload reserve faults).
         */
        fun applyHardwareSafeWineEnv(
            env: MutableMap<String, String>,
            pageSizeBytes: Long,
            vaBits: Int,
            hwSafeRetryStage: Int = 0,
            forceSafeMode: Boolean = false
        ): HardwareSafeEnvReport {
            val guards = mutableListOf<String>()
            val is16KbKernel = pageSizeBytes >= 16384L

            // 1. Sanitize WINEPRELOADRESERVE so 39-bit kernels never fault on >39-bit upper bounds
            val preload = env["WINEPRELOADRESERVE"].orEmpty().trim()
            if (preload.isNotBlank()) {
                val upperHex = preload.substringAfter('-', "").trim().removePrefix("0x").removePrefix("0X")
                val upperVal = upperHex.toLongOrNull(16)
                val exceeds39Bit = upperVal != null && upperVal >= 0x40_0000_0000L
                if (vaBits <= 39 || exceeds39Bit || is16KbKernel || hwSafeRetryStage >= 1) {
                    env.remove("WINEPRELOADRESERVE")
                    guards.add("stripped_WINEPRELOADRESERVE")
                }
            }

            val isFexActive = env["SNAPVM_ARM64EC_ACTIVE"] == "1" ||
                env["HODLL"].orEmpty().contains("fex", ignoreCase = true) ||
                env["HODLL64"].orEmpty().contains("fex", ignoreCase = true)

            // 2. 16KB page-size kernels require aligned atomics & disabled MAP_32BIT assumptions
            if (is16KbKernel) {
                env["BOX64_DYNAREC_ALIGNED_ATOMICS"] = "1"
                env["BOX64_MMAP32"] = "0"
                env.putIfAbsent("BOX64_DYNAREC_STRONGMEM", "1")
                env["BOX64_NOBANNER"] = "1"
                if (isFexActive) {
                    env["FEX_TSOENABLED"] = "1"
                    env["FEX_HALFBARRIERTSOENABLED"] = "0"
                }
                guards.add("16KB_aligned_atomics+mmap32=0")
            }

            // 3. Stage 1 auto-heal (after first early SIGBUS/SIGSEGV/SIGILL) or explicit Safe Mode
            if (hwSafeRetryStage >= 1 || forceSafeMode) {
                env["BOX64_DYNAREC_ALIGNED_ATOMICS"] = "1"
                env["BOX64_DYNAREC_STRONGMEM"] = "2"
                env["BOX64_DYNAREC_BIGBLOCK"] = "0"
                env["BOX64_DYNAREC_SAFEFLAGS"] = "2"
                env["BOX64_DYNAREC_CALLRET"] = "0"
                env["BOX64_MMAP32"] = "0"
                env["BOX64_NOBANNER"] = "1"
                if (isFexActive) {
                    env["FEX_TSOENABLED"] = "1"
                    env["FEX_VECTORTSOENABLED"] = "1"
                    env["FEX_MEMCPYSETTSOENABLED"] = "1"
                    env["FEX_HALFBARRIERTSOENABLED"] = "0"
                    env["FEX_MULTIBLOCK"] = "0"
                    env["FEX_X87REDUCEDPRECISION"] = "0"
                }
                env["WINE_D3D_CONFIG"] = "renderer=gl"
                env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    env["WINEDLLOVERRIDES"],
                    "${WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES};${WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES}"
                )
                guards.add("strict_aligned_dynarec+wined3d_gl")
            }

            // 4. Stage 2 auto-heal: Pure Box64 interpreter (immune to ARM64 dynarec alignment SIGBUS)
            if (hwSafeRetryStage >= 2) {
                env["BOX64_DYNAREC"] = "0"
                if (isFexActive) {
                    env["FEX_TSOENABLED"] = "1"
                    env["FEX_MULTIBLOCK"] = "0"
                    env["FEX_X87REDUCEDPRECISION"] = "0"
                }
                guards.add("pure_box64_interpreter")
            }

            val stageLabel = when {
                hwSafeRetryStage >= 2 -> "Pure Interpreter (SIGBUS-Proof)"
                hwSafeRetryStage == 1 -> "Strict Aligned Dynarec + GL"
                forceSafeMode -> "Safe Mode + GL"
                is16KbKernel -> "16KB Page-Safe Dynarec"
                else -> "Standard"
            }
            return HardwareSafeEnvReport(stageLabel = stageLabel, appliedGuards = guards)
        }

        private val ARM64EC_STRICT_INSTALLER_TOKENS = listOf(
            "vc_redist",
            "vcredist",
            "directx",
            "dxsetup",
            "msiexec",
            "dotnet",
            "ndp4",
            "setup.exe",
            "install"
        )

        /**
         * Hardens ARM64EC / FEXCore launches against `virtual_setup_exception stack overflow addr 0x0`:
         * 1. Always enforces builtin `ole32=b;shell32=b` on ARM64EC so native COM/Shell overrides
         *    cannot corrupt Wine's ARM64EC thunks.
         * 2. Detects WiX Burn / MSVC / DirectX / MSI installers (such as `vc_redist.x64.exe`) and
         *    switches FEXCore to Strict Installer Mode (`FEX_TSOENABLED=1`, `FEX_VECTORTSOENABLED=1`,
         *    `FEX_MEMCPYSETTSOENABLED=1`, `FEX_HALFBARRIERTSOENABLED=0`, `FEX_MULTIBLOCK=0`,
         *    `FEX_VOLATILEMETADATA=0`, `FEX_X87REDUCEDPRECISION=0`) with builtin-first CRT overrides
         *    so the installer never faults on half-replaced native CRT DLLs during self-extraction.
         */
        internal fun applyArm64EcInstallerGuard(
            env: MutableMap<String, String>,
            commandArgs: List<String>
        ): String? {
            // Defense-in-depth: NEVER allow 64-bit libarm64ecfex.dll in 32-bit WoW64 HODLL
            // (crashes 32-bit x86 installers/browsers with virtual_setup_exception stack overflow addr 0x0).
            if (env["HODLL"].equals("libarm64ecfex.dll", ignoreCase = true)) {
                env.putIfAbsent("HODLL64", "libarm64ecfex.dll")
                env.remove("HODLL")
            }
            val isFexActive = env["SNAPVM_ARM64EC_ACTIVE"] == "1" ||
                env["HODLL"].orEmpty().contains("fex", ignoreCase = true) ||
                env["HODLL64"].orEmpty().contains("fex", ignoreCase = true)
            if (!isFexActive) return null

            env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                env["WINEDLLOVERRIDES"],
                "ole32=b;shell32=b"
            )
            env.putIfAbsent("FEX_TSOENABLED", "1")
            env.putIfAbsent("FEX_VECTORTSOENABLED", "1")
            env.putIfAbsent("FEX_HALFBARRIERTSOENABLED", "0")
            env.putIfAbsent("FEX_VOLATILEMETADATA", "0")

            val joinedArgs = commandArgs.joinToString(" ").lowercase(Locale.ROOT)
            val isInstaller = ARM64EC_STRICT_INSTALLER_TOKENS.any { joinedArgs.contains(it) }
            if (isInstaller) {
                env["FEX_TSOENABLED"] = "1"
                env["FEX_VECTORTSOENABLED"] = "1"
                env["FEX_MEMCPYSETTSOENABLED"] = "1"
                env["FEX_HALFBARRIERTSOENABLED"] = "0"
                env["FEX_MULTIBLOCK"] = "0"
                env["FEX_VOLATILEMETADATA"] = "0"
                env["FEX_X87REDUCEDPRECISION"] = "0"
                env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    env["WINEDLLOVERRIDES"],
                    "ucrtbase=b,n;vcruntime140=b,n;vcruntime140_1=b,n;msvcp140=b,n;concrt140=b,n;vcomp140=b,n;ole32=b;shell32=b"
                )
            }
            return "[WINE-FEX-ENV] strictInstaller=$isInstaller HODLL=${env["HODLL"] ?: "unset"} HODLL64=${env["HODLL64"] ?: "unset"} TSO=${env["FEX_TSOENABLED"]} vecTSO=${env["FEX_VECTORTSOENABLED"]} halfBarrier=${env["FEX_HALFBARRIERTSOENABLED"]} multiblock=${env["FEX_MULTIBLOCK"]} volatileMeta=${env["FEX_VOLATILEMETADATA"]} x87Reduced=${env["FEX_X87REDUCEDPRECISION"]}"
        }

        /**
         * Returns true when `drive_c/windows/system32` holds ARM64 PE binaries (`0xAA64`) while
         * booting an x86_64 Wine runtime (`bionic_proton_11_x86_64`), which otherwise causes
         * `NtCreateUserProcess` to fail with `run_wineboot failed to start wineboot 1`.
         */
        internal fun hasMismatchedArchPrefixPeBinaries(prefixDir: File, wineRootfs: File): Boolean {
            val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs) ?: return false
            val wineMachine = WineEngineFutureGuard.getElfMachine(wineBin)
            if (wineMachine != WineEngineFutureGuard.ELF_MACHINE_X86_64) return false
            val sys32 = File(prefixDir, "drive_c/windows/system32")
            if (!sys32.isDirectory) return false
            return listOf("wineboot.exe", "ntdll.dll", "kernel32.dll").any { name ->
                val f = File(sys32, name)
                f.isFile && WineEngineFutureGuard.inspectPeMachine(f) == WineEngineFutureGuard.PE_MACHINE_ARM64
            }
        }

        internal fun isPreloaderAliasToWineBinary(preloader: File, wineBin: File): Boolean {
            if (!preloader.exists() || !wineBin.exists()) return false
            return runCatching {
                java.nio.file.Files.isSameFile(preloader.toPath(), wineBin.toPath()) ||
                    preloader.canonicalFile == wineBin.canonicalFile
            }.getOrDefault(false)
        }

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
            "conhost.exe",
            "tabtip.exe",
            "steamwebhelper.exe",
            "wine64-preloader",
            "wine-preloader",
            "wine64",
            "/bin/wine",
            "libbox64.so",
            "box64",
            "fex-emu",
            "libfex"
        )

        private fun containsExactPrefixPath(haystack: String, prefixPath: String): Boolean {
            if (haystack.isEmpty() || prefixPath.isEmpty()) return false
            val cleanPrefix = prefixPath.trimEnd('/')
            var idx = haystack.indexOf(cleanPrefix)
            while (idx >= 0) {
                val endIdx = idx + cleanPrefix.length
                val afterOk = endIdx >= haystack.length ||
                    haystack[endIdx] in charArrayOf('/', ' ', '\u0000', ':', '"', '\'', '\n', '\r', '\t')
                val beforeOk = idx == 0 ||
                    haystack[idx - 1] in charArrayOf('=', ' ', '\u0000', ':', '"', '\'', '\n', '\r', '\t')
                if (beforeOk && afterOk) return true
                idx = haystack.indexOf(cleanPrefix, idx + 1)
            }
            return false
        }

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
                val matchesPrefix = containsExactPrefixPath(cmdRaw, prefixPath) ||
                    containsExactPrefixPath(envRaw, prefixPath)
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

        fun isBox64DynarecNoise(text: String): Boolean =
            text.contains("Special unaligned case fixed", ignoreCase = true) ||
                text.contains("Marked db ", ignoreCase = true) ||
                text.contains("program break not found", ignoreCase = true)

        fun isNormalBox64WrapInfoLine(text: String): Boolean {
            val low = text.lowercase()
            return low.contains("using emulated ") ||
                low.contains("using native(wrapped)") ||
                (low.contains("ntdll.so") && low.contains("using "))
        }

        fun extractCrashProbeHeadline(probeLines: List<String>, exitCode: Int): String {
            if (exitCode == 137) {
                val memLine = probeLines.takeLast(40).lastOrNull { line ->
                    val low = line.lowercase()
                    low.contains("map_fixed_area") || low.contains("try_map_free_area")
                }
                if (memLine != null) return memLine
            }
            return probeLines.takeLast(40).lastOrNull { line ->
                !isBox64DynarecNoise(line) &&
                    !isNormalBox64WrapInfoLine(line) &&
                    !isBenignWineDiagnosticLine(line)
            } ?: "Wine/Box64 exited with code $exitCode"
        }

        fun buildUnmappedWindowDiagnostic(
            elapsedSec: Int,
            clientId: Int,
            isArm64Ec: Boolean,
            runtimeName: String,
            shmBlits: Long,
            putImageCount: Long,
            ldPreload: String,
            hasSysvShmOnDisk: Boolean
        ): String {
            val shmStatus = when {
                shmBlits > 0L -> "active($shmBlits)"
                ldPreload.contains("libandroid-sysvshm", ignoreCase = true) ||
                    ldPreload.contains("libandroid-shmem", ignoreCase = true) ->
                    "preloaded_but_0_blits"
                hasSysvShmOnDisk -> "not_preloaded(alias_ready)"
                else -> "missing_on_disk"
            }
            val hint = when {
                isArm64Ec && shmBlits == 0L && putImageCount == 0L ->
                    "ARM64EC Proton/FEXCore created X11 window(s) with 0 SHM/PutImage blits — verify aarch64-unix/winex11.so uses libandroid-shmem.so (shmget/shmat/shmdt/shmctl) and retry with winefile.exe fallback or QT_X11_NO_MITSHM=1."
                shmBlits == 0L && putImageCount == 0L ->
                    "X11 client connected with 0 SHM/PutImage blits; explorer.exe may be stalling before mapping its top-level window."
                else ->
                    "X11 drawing ops detected (putImg=$putImageCount shm=$shmBlits) but 0 windows mapped yet."
            }
            return "[WINE-X11-UNMAPPED-DIAG @${elapsedSec}s client=#$clientId runtime=$runtimeName arm64ec=$isArm64Ec] shm=$shmStatus putImg=$putImageCount | $hint"
        }

        data class WineStdoutClassification(
            val diagAlert: Pair<String, String>?,
            val isErrorLine: Boolean,
            val isBenign: Boolean
        )

        fun repeatedBenignBannerKey(text: String): String? {
            val low = text.lowercase(Locale.ROOT)
            return when {
                low.startsWith("[box64] box64 ") -> "box64_banner"
                low.startsWith("wine: overriding cpu configuration") -> "wine_cpu_override"
                low.contains("err:seh:install_bpf") && low.contains("not installing seccomp") -> "seh_install_bpf_1"
                low.contains("err:seh:install_bpf") && low.contains("legacy_va_layout") -> "seh_install_bpf_2"
                low.contains("err:kerberos:kerberos_lsaapinitializepackage") -> "kerberos_stub"
                low.contains("err:wgl:x11drv_winegl_initopenglinfo") -> "wgl_init_opengl"
                else -> null
            }
        }

        fun isBenignWineDiagnosticLine(text: String): Boolean {
            val low = text.lowercase()
            if ((low.contains("try_map_free_area") || low.contains("map_fixed_area")) &&
                !((low.contains("anon mmap") || low.contains("map_view")) && low.contains("out of memory"))
            ) return true
            if (low.contains("read access denied for device") &&
                (low.contains("\\??\\z:") || low.contains("\\\\??\\\\z:"))
            ) {
                return true
            }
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
                low.contains("err:seh:install_bpf") ||
                low.contains("err:kerberos:kerberos_lsaapinitializepackage") ||
                low.contains("err:wgl:x11drv_winegl_initopenglinfo") ||
                (low.contains("err:ntoskrnl:zwloaddriver") &&
                    (low.contains("services\\winebth") || low.contains("services\\\\winebth") || low.contains("services\\bthserv"))) ||
                low.contains("sh: lscpu: inaccessible or not found") ||
                low.contains("nsi:poll_events") ||
                (low.contains("err:nsi:") && (low.contains("bind failed") || low.contains("errno 13")))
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
                    low.contains("the explorer process failed to start") ||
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
                (low.contains("map_view") || low.contains("anon mmap")) &&
                    (low.contains("out of memory") || low.contains("0x15800") || low.contains("0x80000") || low.contains("0x40000")) ->
                    "electron_mmap" to "[WINE-DIAG-INFO] Electron/Chromium virtual-memory reservation exceeded Box64 WoW64/Android mmap limits (use --js-flags=--max-old-space-size=512 --disable-gpu-sandbox or a native Android app): $clean"
                (low.contains("winedbg") && (low.contains("731") || low.contains("--auto") || low.contains("couldn't start debugger"))) ||
                    (low.contains("start_debugger") && (low.contains("731") || low.contains("failed"))) ->
                    "winedbg_731" to "[WINE-DIAG-ERROR] winedbg --auto failed (code 731): Wine's crash debugger could not attach — usually follows an unhandled fault or Electron/Chromium multi-TB V8 anon mmap OOM on Android's 39-bit VA limit. Retry with Electron VA Guard flags (--js-flags=--max-old-space-size=512 --disable-gpu-sandbox) or use a native Linux/Android client: $clean"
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

        private val RELEVANT_MODULE_TRACE_KEYWORDS = listOf(
            "winex11",
            "x11",
            "win32u",
            "user32",
            "gdi32",
            "explorer",
            "nulldrv",
            "nodrv",
            "vulkan",
            "fex",
            "wow64",
            "drv",
            ".so",
            "unix",
            "dlopen",
            "fail",
            "not found",
            "error",
            "abort",
            "status_",
            "0044:"
        )

        private val CRITICAL_LOAD_DLL_KEYWORDS = listOf(
            "winex11",
            "win32u",
            "x11",
            "vulkan",
            "fex",
            "wow64",
            "dlopen",
            "fail",
            "error"
        )

        /**
         * Determines whether a Wine stdout/stderr line should be emitted to `_wineLogs`.
         * Preserves `:trace:loaddll:`, `:trace:gdi:`, `:trace:x11drv:`, `:trace:explorer:`,
         * `:trace:winediag:`, `:trace:system:`, `:trace:driver:`, `:trace:vulkan:`, and `XOpenDisplay`
         * init lines while suppressing repetitive `:trace:module:load_dll` spam so
         * `[WINE-LAUNCH-VULKAN-DIAG]` and X11 init diagnostics are never pushed out of the buffer.
         */
        fun shouldEmitWineDiagnosticLogLine(
            clean: String,
            classification: WineStdoutClassification = classifyWineDiagnosticLine(clean)
        ): Boolean {
            if (classification.isErrorLine) return true
            val low = clean.lowercase(Locale.ROOT)
            if (low.contains("xopendisplay")) return true
            val isTraceLine = low.contains(":trace:") || low.startsWith("trace:")
            if (!isTraceLine) return true
            if (low.contains(":trace:module:load_dll") || low.startsWith("trace:module:load_dll")) {
                return CRITICAL_LOAD_DLL_KEYWORDS.any { low.contains(it) }
            }
            if (low.contains(":trace:x11drv:") ||
                low.startsWith("trace:x11drv") ||
                low.contains(":trace:loaddll:") ||
                low.startsWith("trace:loaddll") ||
                low.contains(":trace:gdi:") ||
                low.startsWith("trace:gdi") ||
                low.contains(":trace:explorer:") ||
                low.startsWith("trace:explorer") ||
                low.contains(":trace:winediag:") ||
                low.startsWith("trace:winediag") ||
                low.contains(":trace:system:") ||
                low.startsWith("trace:system") ||
                low.contains(":trace:driver:") ||
                low.startsWith("trace:driver") ||
                low.contains(":trace:vulkan:") ||
                low.startsWith("trace:vulkan")
            ) {
                return true
            }
            if (low.contains(":trace:module:") || low.startsWith("trace:module")) {
                return RELEVANT_MODULE_TRACE_KEYWORDS.any { low.contains(it) }
            }
            return false
        }

        /**
         * Cleans up incomplete `< 50 KB` `system.reg` stubs after a failed `wineboot --init`
         * so `explorer.exe` is never launched into a half-initialized prefix.
         */
        fun addBoundedCapturedLine(buf: MutableList<String>, line: String, cap: Int) {
            synchronized(buf) {
                if (buf.size >= cap) buf.removeAt(0)
                buf.add(line)
            }
        }

        fun snapshotCapturedTail(buf: List<String>, count: Int): List<String> = synchronized(buf) {
            buf.takeLast(count)
        }

        fun cleanupFailedWinebootPrefixStub(prefixDir: File): Boolean {
            if (!prefixDir.isDirectory || WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                return false
            }
            WineEngineFutureGuard.clearBrokenRegistryHivesOnly(prefixDir)
            return !File(prefixDir, "system.reg").exists()
        }

        fun isProton11Runtime(wineRootfs: File?): Boolean {
            val nameLow = wineRootfs?.name?.lowercase(Locale.ROOT).orEmpty()
            return nameLow.contains("proton_11") || nameLow.contains("proton-11")
        }

        /**
         * Selects `WINEDEBUG` channels when `wineboot` fails; for `bionic_proton_11_x86_64`
         * (`proton-11.0-3-x86_64`) explicitly captures `+loaddll,+process,+environ,+wineboot` so any
         * missing shared library or binary triggering `run_wineboot failed to start wineboot 1` is surfaced.
         */
        internal val QUARANTINED_SYSTEM_SHADOW_SOS = setOf("libc++.so", "liblzma.so")

        /**
         * Resolves Termux Bionic packages to re-sync after [purgeBrokenBionicSysrootLibraries],
         * excluding unversioned Android system shadows (`libc++.so`, `liblzma.so`) so every launch
         * does not endlessly purge and re-download `xz-utils` when `liblzma.so.5` is already present.
         */
        fun resolvePackagesToResyncAfterSysrootPurge(
            purgedSos: List<String>,
            sysLibAfterRepair: File
        ): List<String> {
            return purgedSos
                .filterNot { soName ->
                    if (soName in QUARANTINED_SYSTEM_SHADOW_SOS) {
                        true
                    } else {
                        val restored = File(sysLibAfterRepair, soName)
                        restored.exists() && restored.length() > 0L
                    }
                }
                .mapNotNull { soName -> BionicSoRepositoryManager.mapSonameToTermuxPackage(soName) }
                .distinct()
        }

        /**
         * Returns `"C:\\windows\\system32\\wineboot.exe"` whenever the prefix already holds a valid
         * PE `wineboot.exe`, avoiding relative CWD lookups from `$WINEPREFIX` before `system.reg` exists.
         */
        fun resolveWinebootCommandTarget(prefixDir: File): String {
            val sys32Wineboot = File(prefixDir, "drive_c/windows/system32/wineboot.exe")
            return if (sys32Wineboot.isFile &&
                sys32Wineboot.length() > 0L &&
                WineEngineFutureGuard.inspectPeMachine(sys32Wineboot) != null
            ) {
                "C:\\windows\\system32\\wineboot.exe"
            } else {
                "wineboot.exe"
            }
        }

        /**
         * Filters high-volume `:trace:file:` / `:trace:ntdll:` success chatter (such as
         * `NtWriteFile = SUCCESS`) that otherwise evicts early `err:` / `run_wineboot` errors.
         */
        fun isNoisyWinebootTraceSuccessLine(line: String): Boolean {
            val low = line.lowercase(Locale.ROOT)
            val isSuccessStatus = low.contains("= success") ||
                low.contains("status_success") ||
                low.contains("= 00000000") ||
                low.contains("ntwritefile") ||
                low.contains("ntreadfile")
            if (!isSuccessStatus) return false
            return low.contains(":trace:file:") ||
                low.contains(":trace:ntdll:") ||
                low.startsWith("trace:file:") ||
                low.startsWith("trace:ntdll:")
        }

        /**
         * Retains the first [headReserve] lines verbatim (early startup & `err:` lines) plus the
         * trailing window up to [totalCap] lines so ring eviction never discards root causes.
         */
        fun captureBoundedWinebootDiagLine(
            buf: MutableList<String>,
            line: String,
            headReserve: Int = 80,
            totalCap: Int = 280
        ) {
            synchronized(buf) {
                if (buf.size < totalCap) {
                    buf.add(line)
                } else if (headReserve in 1 until buf.size) {
                    buf.removeAt(headReserve)
                    buf.add(line)
                } else {
                    buf.removeAt(0)
                    buf.add(line)
                }
            }
        }

        fun snapshotHeadAndTail(
            buf: List<String>,
            headCount: Int = 60,
            tailCount: Int = 120
        ): List<String> = synchronized(buf) {
            if (buf.size <= headCount + tailCount) {
                buf.toList()
            } else {
                val head = buf.take(headCount)
                val tail = buf.takeLast(tailCount)
                head + listOf("[... omitted ${buf.size - headCount - tailCount} middle diagnostic lines ...]") + tail
            }
        }

        private val INLINE_WINE_TRACE_SUFFIX_REGEX = Regex("""\s*[0-9a-fA-F]{4}:trace:(?:file|ntdll):.*$""")

        /**
         * Selects the clearest root-cause headline from captured `wineboot --init` output,
         * prioritizing explicit `:err:` / `run_wineboot` / `failed` lines and stripping any
         * concatenated `:trace:file:` / `:trace:ntdll:` carriage-return artifacts.
         */
        fun selectWinebootFailureHeadline(
            diagSnap: List<String>,
            bootLinesSnap: List<String>,
            fallbackExitCode: Int
        ): String {
            fun sanitize(s: String): String =
                s.replace(INLINE_WINE_TRACE_SUFFIX_REGEX, "").trim()

            val allCandidates = (diagSnap + bootLinesSnap)
                .map(::sanitize)
                .filter { it.isNotEmpty() && !isNoisyWinebootTraceSuccessLine(it) }

            val errLine = allCandidates.firstOrNull {
                val low = it.lowercase(Locale.ROOT)
                low.contains(":err:") || low.contains("run_wineboot") || low.contains("dlopen") || low.contains("cannot locate symbol")
            }
            if (errLine != null) return errLine

            val warnOrFail = allCandidates.lastOrNull {
                val low = it.lowercase(Locale.ROOT)
                low.contains("failed") || low.contains("fault") || low.contains("wineboot") || low.contains("error")
            }
            return warnOrFail ?: allCandidates.lastOrNull() ?: "wineboot exited with code $fallbackExitCode"
        }

        fun resolveWinebootFailureDiagDebugChannels(wineRootfs: File?): String {
            return if (isProton11Runtime(wineRootfs)) {
                "err+all,warn+process,trace+process,warn+module,+ntdll,+file,+seh"
            } else {
                "+loaddll,+process,+environ,+wineboot,err+all"
            }
        }

        fun deletePrefixUpdateTimestamp(prefixDir: File): Boolean {
            if (!prefixDir.isDirectory) return false
            val ts = File(prefixDir, ".update-timestamp")
            val existed = ts.exists() || runCatching { java.nio.file.Files.isSymbolicLink(ts.toPath()) }.getOrDefault(false)
            if (existed) {
                ContainerLockManager.unlinkBeforeWrite(ts)
                runCatching { ts.delete() }
            }
            prefixDir.listFiles()?.forEach { f ->
                if (f.name.startsWith(".snapvm_pe_links_v")) {
                    ContainerLockManager.unlinkBeforeWrite(f)
                    runCatching { f.delete() }
                }
            }
            return !ts.exists()
        }

        /**
         * Clears stale `.dll`/`.exe`/`.drv`/`.sys` PE files from `drive_c/windows/system32` and
         * `syswow64` on `[WINE-RUNTIME-SWITCH]` and ALWAYS deletes `$WINEPREFIX/.update-timestamp`
         * so Wine is forced to repopulate `system32`/`syswow64` during `wineboot -u`.
         */
        fun clearRuntimeSwitchStalePrefixPeBinariesAndTimestamp(prefixDir: File): Boolean {
            val sys32 = File(prefixDir, "drive_c/windows/system32")
            val syswow = File(prefixDir, "drive_c/windows/syswow64")
            listOf(sys32, syswow).filter { it.isDirectory }.forEach { dir ->
                dir.listFiles()?.forEach { f ->
                    val isSymlink = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
                    if (f.isFile || isSymlink) {
                        val low = f.name.lowercase(Locale.ROOT)
                        val isPe = low.endsWith(".dll") || low.endsWith(".exe") || low.endsWith(".drv") || low.endsWith(".sys")
                        if (isPe) {
                            ContainerLockManager.unlinkBeforeWrite(f)
                            runCatching { f.delete() }
                        }
                    }
                }
            }
            return deletePrefixUpdateTimestamp(prefixDir)
        }

        data class CorePrefixPeStatus(
            val kernel32Exists: Boolean,
            val ntdllExists: Boolean,
            val missingFiles: List<String>,
            val repairedCount: Int = 0
        )

        fun verifyCorePrefixPeFilesExist(prefixDir: File): CorePrefixPeStatus {
            val sys32 = File(prefixDir, "drive_c/windows/system32")
            fun isValidCorePe(name: String): Boolean {
                val f = File(sys32, name)
                val isSym = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
                return f.isFile && f.length() > 0L && !isSym
            }
            val hasKernel32 = isValidCorePe("kernel32.dll")
            val hasNtdll = isValidCorePe("ntdll.dll")
            val missing = buildList {
                if (!hasKernel32) add("kernel32.dll")
                if (!hasNtdll) add("ntdll.dll")
            }
            return CorePrefixPeStatus(
                kernel32Exists = hasKernel32,
                ntdllExists = hasNtdll,
                missingFiles = missing,
                repairedCount = 0
            )
        }

        /**
         * Verifies `drive_c/windows/system32/kernel32.dll` and `ntdll.dll` exist; if either is missing
         * (e.g. after a runtime switch `wineboot -u` failed or skipped copying files), copies core PE
         * files from the active runtime's `x86_64-windows` / `aarch64-windows` / `arm64ec-windows`
         * and `i386-windows` directories before `explorer.exe` launches.
         */
        fun verifyAndRepairCorePrefixPeFiles(
            prefixDir: File,
            wineRootfs: File
        ): CorePrefixPeStatus {
            val initial = verifyCorePrefixPeFilesExist(prefixDir)
            if (initial.kernel32Exists && initial.ntdllExists) {
                return initial
            }
            var copied = 0
            val activeWineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
            val isArm64Wine = activeWineBin != null &&
                WineEngineFutureGuard.getElfMachine(activeWineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
            val x64WinSrc = listOf(
                File(wineRootfs, "lib/wine/x86_64-windows"),
                File(wineRootfs, "lib64/wine/x86_64-windows"),
                File(wineRootfs, "lib/wine/x86_64-pe"),
                File(wineRootfs, "x86_64-windows")
            ).firstOrNull { it.isDirectory }
            val arm64WinSrc = listOf(
                File(wineRootfs, "lib/wine/aarch64-windows"),
                File(wineRootfs, "lib/wine/arm64ec-windows"),
                File(wineRootfs, "lib64/wine/aarch64-windows"),
                File(wineRootfs, "aarch64-windows")
            ).firstOrNull { it.isDirectory }
            val i386WinSrc = listOf(
                File(wineRootfs, "lib/wine/i386-windows"),
                File(wineRootfs, "lib64/wine/i386-windows"),
                File(wineRootfs, "lib/wine/i386-pe"),
                File(wineRootfs, "i386-windows")
            ).firstOrNull { it.isDirectory }

            fun copyMissingPes(srcDir: File?, dstDir: File): Int {
                if (srcDir == null || !srcDir.isDirectory) return 0
                dstDir.mkdirs()
                var count = 0
                srcDir.listFiles()?.forEach { src ->
                    if (!src.isFile || src.length() == 0L) return@forEach
                    val low = src.name.lowercase(Locale.ROOT)
                    if (!low.endsWith(".dll") && !low.endsWith(".exe") && !low.endsWith(".drv") && !low.endsWith(".sys")) {
                        return@forEach
                    }
                    val dst = File(dstDir, src.name)
                    val isSym = runCatching { java.nio.file.Files.isSymbolicLink(dst.toPath()) }.getOrDefault(false)
                    if (!dst.isFile || dst.length() == 0L || isSym) {
                        ContainerLockManager.unlinkBeforeWrite(dst)
                        if (ContainerLockManager.atomicCopy(src, dst)) {
                            count++
                        }
                    }
                }
                return count
            }

            val sys32 = File(prefixDir, "drive_c/windows/system32")
            val syswow64 = File(prefixDir, "drive_c/windows/syswow64")
            val primarySys32Src = if (isArm64Wine) (arm64WinSrc ?: x64WinSrc) else (x64WinSrc ?: arm64WinSrc)
            copied += copyMissingPes(primarySys32Src, sys32)
            copied += copyMissingPes(i386WinSrc, syswow64)
            if (copied == 0) {
                copied += WinlatorSysrootProvisioner.populatePrefixSystem32FromWineRootfs(wineRootfs, prefixDir)
            }
            val after = verifyCorePrefixPeFilesExist(prefixDir)
            return after.copy(repairedCount = copied)
        }

        private val ANDROID_SYSTEM_CORE_SONAMES = setOf(
            "libc.so",
            "libm.so",
            "libdl.so",
            "liblog.so",
            "libz.so",
            "libandroid.so",
            "libvulkan.so",
            "libEGL.so",
            "libGLESv2.so",
            "libGLESv3.so",
            "libOpenSLES.so",
            "libaaudio.so",
            "libstdc++.so",
            "libc++_shared.so",
            "ld-android.so",
            "libnativewindow.so",
            "libsync.so"
        )

        data class Winex11DtAuditResult(
            val winex11Path: String?,
            val arch: String,
            val neededLibs: List<String>,
            val missingLibs: List<String>,
            val libX11ResolvedPath: String?,
            val logLine: String,
            val transitiveInspectedCount: Int = 1,
            val missingEdges: List<String> = emptyList()
        )

        /**
         * `[WINE-X11-DRV-AUDIT]` Performs a cycle-safe recursive BFS `DT_NEEDED` walk starting at
         * the active runtime's `winex11.so` and traversing every resolved non-system `.so` across
         * `LD_LIBRARY_PATH` (and `BOX64_LD_LIBRARY_PATH` for x86_64 builds) in exact linker search
         * order, logging any missing direct or transitive `.so` library in one clear diagnostic line.
         */
        fun auditWinex11DtNeededAgainstLdPath(
            wineRootfs: File,
            env: Map<String, String>
        ): Winex11DtAuditResult {
            val loaderAudit = WineEngineFutureGuard.auditWineLoader(wineRootfs)
            val orderedCandidates = when (loaderAudit.wineArch) {
                "ARM64" -> listOf(
                    File(wineRootfs, "lib/wine/aarch64-unix/winex11.so"),
                    File(wineRootfs, "lib/wine/aarch64-unix/winex11.drv.so"),
                    File(wineRootfs, "lib/wine/arm64ec-unix/winex11.so"),
                    File(wineRootfs, "lib/wine/arm64ec-unix/winex11.drv.so"),
                    File(wineRootfs, "lib64/wine/aarch64-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/aarch64-unix/winex11.drv.so"),
                    File(wineRootfs, "lib64/wine/arm64ec-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/arm64ec-unix/winex11.drv.so"),
                    File(wineRootfs, "lib/wine/x86_64-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/x86_64-unix/winex11.so")
                )
                "x86_64" -> listOf(
                    File(wineRootfs, "lib/wine/x86_64-unix/winex11.so"),
                    File(wineRootfs, "lib/wine/x86_64-unix/winex11.drv.so"),
                    File(wineRootfs, "lib64/wine/x86_64-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/x86_64-unix/winex11.drv.so"),
                    File(wineRootfs, "lib/wine/aarch64-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/aarch64-unix/winex11.so")
                )
                else -> listOf(
                    File(wineRootfs, "lib/wine/aarch64-unix/winex11.so"),
                    File(wineRootfs, "lib/wine/arm64ec-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/aarch64-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/arm64ec-unix/winex11.so"),
                    File(wineRootfs, "lib/wine/x86_64-unix/winex11.so"),
                    File(wineRootfs, "lib64/wine/x86_64-unix/winex11.so")
                )
            }
            val winex11So = orderedCandidates.firstOrNull {
                it.isFile || Files.isSymbolicLink(it.toPath())
            }
            if (winex11So == null) {
                val msg = "[WINE-X11-DRV-AUDIT] MISSING winex11.so in ${wineRootfs.name} (arch=${loaderAudit.wineArch}) — Wine will fall back to nodrv_CreateWindow"
                return Winex11DtAuditResult(
                    winex11Path = null,
                    arch = loaderAudit.wineArch,
                    neededLibs = emptyList(),
                    missingLibs = listOf("winex11.so"),
                    libX11ResolvedPath = null,
                    logLine = msg,
                    transitiveInspectedCount = 0,
                    missingEdges = listOf("runtime->winex11.so")
                )
            }

            val rootElfInfo = ElfSoInspector.inspect(winex11So)
            val archLabel = when (rootElfInfo.eMachine) {
                WineEngineFutureGuard.ELF_MACHINE_AARCH64 -> "ARM64"
                WineEngineFutureGuard.ELF_MACHINE_X86_64 -> "x86_64"
                else -> loaderAudit.wineArch
            }
            val ldDirs = env["LD_LIBRARY_PATH"].orEmpty()
                .split(':')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val box64Dirs = if (archLabel == "x86_64") {
                env["BOX64_LD_LIBRARY_PATH"].orEmpty()
                    .split(':')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            } else {
                emptyList()
            }
            val baseSearchDirs = LinkedHashSet<String>().apply {
                addAll(box64Dirs)
                addAll(ldDirs)
                winex11So.parentFile?.absolutePath?.let { add(it) }
                add("/system/lib64")
                add("/vendor/lib64")
            }.toList()

            val queue = ArrayDeque<Pair<String, File>>()
            val visitedCanonical = HashSet<String>()
            val missing = LinkedHashSet<String>()
            val missingEdges = LinkedHashSet<String>()
            val allDirectNeeded = rootElfInfo.neededLibs
            var libX11Resolved: String? = null
            var inspectedCount = 0

            val rootCanon = runCatching { winex11So.canonicalPath }.getOrDefault(winex11So.absolutePath)
            visitedCanonical.add(rootCanon)
            queue.addLast(winex11So.name to winex11So)

            while (queue.isNotEmpty() && inspectedCount < 256) {
                val (label, currentFile) = queue.removeFirst()
                val elfInfo = if (inspectedCount == 0) rootElfInfo else ElfSoInspector.inspect(currentFile)
                inspectedCount++
                if (!elfInfo.isValidElf) continue

                val localSearchDirs = LinkedHashSet<String>().apply {
                    addAll(baseSearchDirs)
                    currentFile.parentFile?.absolutePath?.let { add(it) }
                }

                for (soname in elfInfo.neededLibs) {
                    if (soname.isBlank()) continue
                    if (soname in ANDROID_SYSTEM_CORE_SONAMES) continue
                    var foundFile: File? = null
                    for (dirPath in localSearchDirs) {
                        val candidate = File(dirPath, soname)
                        val exists = candidate.exists() && candidate.length() > 0L
                        val symExists = !exists && Files.isSymbolicLink(candidate.toPath()) &&
                            runCatching { Files.exists(candidate.toPath()) }.getOrDefault(false)
                        if (exists || symExists) {
                            foundFile = candidate
                            break
                        }
                    }
                    if (foundFile == null) {
                        missing.add(soname)
                        missingEdges.add("$label->$soname")
                    } else {
                        if (libX11Resolved == null && (soname == "libX11.so.6" || soname == "libX11.so")) {
                            libX11Resolved = foundFile.absolutePath
                        }
                        val resolvedCanon = runCatching { foundFile.canonicalPath }.getOrDefault(foundFile.absolutePath)
                        val isSystemPath = resolvedCanon.startsWith("/system/") || resolvedCanon.startsWith("/vendor/")
                        if (!isSystemPath && visitedCanonical.add(resolvedCanon)) {
                            queue.addLast(soname to foundFile)
                        }
                    }
                }
            }

            val missingList = missing.toList()
            val edgeList = missingEdges.toList()
            val logLine = if (missingList.isEmpty()) {
                "[WINE-X11-DRV-AUDIT] OK winex11=${winex11So.absolutePath} arch=$archLabel " +
                    "directNeeded=${allDirectNeeded.size} bfsInspected=$inspectedCount " +
                    "libX11=${libX11Resolved ?: "not-required"} ldDirs=${ldDirs.size}"
            } else {
                "[WINE-X11-DRV-AUDIT] MISSING_DT_NEEDED=${missingList.joinToString(",")} " +
                    "edges=[${edgeList.joinToString(", ")}] " +
                    "winex11=${winex11So.absolutePath} arch=$archLabel " +
                    "bfsInspected=$inspectedCount libX11=${libX11Resolved ?: "NOT_FOUND"} ldDirs=${ldDirs.size}"
            }
            return Winex11DtAuditResult(
                winex11Path = winex11So.absolutePath,
                arch = archLabel,
                neededLibs = allDirectNeeded,
                missingLibs = missingList,
                libX11ResolvedPath = libX11Resolved,
                logLine = logLine,
                transitiveInspectedCount = inspectedCount,
                missingEdges = edgeList
            )
        }

        /**
         * Builds a focused pre-launch `[WINE-LAUNCH-VULKAN-DIAG]` log line capturing the exact
         * `VK_ICD_FILENAMES`, `VK_DRIVER_FILES`, ordered `LD_LIBRARY_PATH` Vulkan/runtime entries,
         * `WINEDLLOVERRIDES` display/Vulkan tokens, and `system.reg` display/GPU state visible to
         * the Wine/ARM64EC child process right before `ProcessBuilder.start()`.
         */
        fun buildVulkanAndDisplayLaunchDiagLine(
            prefixDir: File,
            env: Map<String, String>,
            targetLabel: String
        ): String {
            val icdFilenames = env["VK_ICD_FILENAMES"]?.trim().orEmpty()
            val icdExists = icdFilenames.isNotEmpty() && icdFilenames.split(':').any { p ->
                p != "/dev/null" && File(p).let { it.isFile && it.length() > 0L }
            }
            val vkDriverFiles = env["VK_DRIVER_FILES"]?.trim().orEmpty()
            val protonUseWined3d = env["PROTON_USE_WINED3D"] ?: "unset"
            val d3dConfig = env["WINE_D3D_CONFIG"] ?: "unset"
            val ldEntries = env["LD_LIBRARY_PATH"].orEmpty()
                .split(':')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val ldVulkanEntries = ldEntries.mapIndexedNotNull { idx, path ->
                val low = path.lowercase(Locale.ROOT)
                val isRelevant = low.contains("vulkan") ||
                    low.contains("turnip") ||
                    low.contains("adreno") ||
                    low.contains("freedreno") ||
                    low.contains("gpu_drivers") ||
                    low.contains("custom_so") ||
                    low.contains("aarch64-unix") ||
                    low.contains("bionic_proton") ||
                    low == "/system/lib64" ||
                    low == "/vendor/lib64"
                if (isRelevant) "#$idx:$path" else null
            }
            val overrideTokens = env["WINEDLLOVERRIDES"].orEmpty()
                .split(';')
                .map { it.trim() }
                .filter { tok ->
                    val low = tok.lowercase(Locale.ROOT)
                    low.contains("winex11") ||
                        low.contains("winevulkan") ||
                        low.contains("winewayland") ||
                        low.contains("winemac")
                }
            val regSummary = WineContainerConfigStore.inspectSystemDisplayConfigSummary(prefixDir)
            return "[WINE-LAUNCH-VULKAN-DIAG] target=$targetLabel " +
                "VK_ICD_FILENAMES=${icdFilenames.ifEmpty { "unset" }}(exists=$icdExists) " +
                "VK_DRIVER_FILES=${vkDriverFiles.ifEmpty { "unset" }} " +
                "PROTON_USE_WINED3D=$protonUseWined3d WINE_D3D_CONFIG=$d3dConfig " +
                "ldVulkan=[${ldVulkanEntries.joinToString(",")}] " +
                "x11VkOverrides=[${overrideTokens.joinToString(";")}] " +
                "reg=[$regSummary]"
        }
    }
}
