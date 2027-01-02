package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Real SnapLinux X11 Desktop Session Manager (`Deploy Desktop`).
 *
 * Orchestrates the complete XoDos-style Linux GUI Desktop lifecycle on `Dispatchers.IO`:
 * 1. Starts embedded `WinlatorXServer` (`SNAPVM-X11`, `127.0.0.1:0` / TCP `6000` + Unix socket)
 *    and `WineAudioBridgeServer` (PulseAudio `127.0.0.1:4713`).
 * 2. Ensures ARM64 `proot` binary is provisioned.
 * 3. Checks if the selected DE (`startxfce4` / `startlxqt` / `mate-session` / `startplasma-x11`)
 *    exists inside the rootfs; if missing, runs the real distro package manager (`apk add` / `apt-get install -y` /
 *    `pacman -S` / `dnf install -y`) inside `proot`, streaming live logs.
 * 4. Injects Section 4 `SnapOS-Obsidian-Rural` theme, `SnapOS-Icons`, wallpaper, and XFCE4 XMLs.
 * 5. Launches `dbus-run-session startxfce4` (or selected DE) inside `proot` targeting
 *    `DISPLAY=127.0.0.1:0` & `PULSE_SERVER=tcp:127.0.0.1:4713`, registered with [SessionProcessWatchdog].
 * 6. Opens the live interactive `SNAPVM-X11` Desktop Viewer automatically.
 */
object SnapLinuxDesktopSessionManager {

    enum class DesktopPhase(val label: String) {
        IDLE("Idle"),
        STARTING_X11("Starting SNAPVM-X11 & PulseAudio"),
        INSTALLING_DESKTOP("Installing Desktop Environment"),
        LAUNCHING_SESSION("Booting Linux Desktop"),
        RUNNING("Desktop Running"),
        ERROR("Launch Failed")
    }

    const val EARLY_CRASH_WATCHDOG_MS = 15_000L

    data class DesktopSessionState(
        val phase: DesktopPhase = DesktopPhase.IDLE,
        val activeContainerId: String? = null,
        val activeDistroId: String? = null,
        val activeDistroName: String = "",
        val desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
        val statusMessage: String = "Ready to deploy Linux GUI desktop.",
        val isViewerOpen: Boolean = false,
        val isFullscreen: Boolean = false,
        val isPureFullscreenQuickMenuOpen: Boolean = false,
        val scalingMode: SnapLinuxContainerConfigStore.DisplayScalingMode =
            SnapLinuxContainerConfigStore.DisplayScalingMode.ASPECT_FIT,
        val desktopLayout: SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout =
            SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
        val nightLightKelvin: Int = 6500,
        val safeModeActive: Boolean = false,
        val needsRestartForDisplay: Boolean = false,
        val clientCount: Int = 0,
        val screenWidth: Int = 1280,
        val screenHeight: Int = 720,
        val dpi: Int = 120,
        val autoFitOrientation: Boolean = true,
        val showLivePerfHud: Boolean = true,
        val autoSyncClipboard: Boolean = true,
        val activeConfig: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig? = null,
        // Section 5: 5-Stage Live Splash, X11 First-Frame Handshake & Early-Crash Watchdog
        val bootStageIndex: Int = 1,
        val bootStageLabel: String = "Starting SNAPVM-X11 & Audio",
        val bootStartedAtMs: Long = 0L,
        val isWarmBoot: Boolean = false,
        val hasFirstMappedFrame: Boolean = false,
        val earlyCrashDetected: Boolean = false,
        val lastErrorSummary: String = "",
        val snapAiDiagnosis: String? = null,
        val isSnapAiDiagnosing: Boolean = false,
        val displayNumber: Int = 10,
        val tcpPort: Int = 6010,
        val vncPort: Int = 5910,
        val activeDisplayBackend: SnapLinuxContainerConfigStore.LinuxDisplayBackend =
            SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC,
        val activePackageManager: SnapLinuxContainerEngine.PackageManagerKind = SnapLinuxContainerEngine.PackageManagerKind.APT,
        val logs: List<String> = emptyList()
    )

    fun repairActionLabel(pm: SnapLinuxContainerEngine.PackageManagerKind): String = when (pm) {
        SnapLinuxContainerEngine.PackageManagerKind.APT -> "Repair APT/DPKG"
        SnapLinuxContainerEngine.PackageManagerKind.PACMAN -> "Repair Pacman / Keyring"
        SnapLinuxContainerEngine.PackageManagerKind.APK -> "Repair APK"
        SnapLinuxContainerEngine.PackageManagerKind.DNF -> "Repair DNF"
    }

    private val sessionExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        val summary = RootfsSafeIo.formatIoErrorSummary(throwable)
        appendLog("[SnapLinux ERROR] Uncaught session exception: $summary")
        _state.value = _state.value.copy(
            phase = DesktopPhase.ERROR,
            earlyCrashDetected = true,
            lastErrorSummary = summary,
            statusMessage = summary
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + sessionExceptionHandler)
    private var autoFitResizeJob: Job? = null
    private var deferredCodecsJob: Job? = null
    @Volatile private var pendingDeferredCodecAction: (suspend () -> Unit)? = null
    @Volatile private var desktopSessionReadyAtMs: Long = 0L
    @Volatile private var lastAutoFitSentAtMs: Long = 0L

    private val _state = MutableStateFlow(DesktopSessionState())
    val state: StateFlow<DesktopSessionState> = _state.asStateFlow()

    @Volatile
    var activeXServer: WinlatorXServer? = null
        private set

    private val _activeXServerFlow = MutableStateFlow<WinlatorXServer?>(null)
    val activeXServerFlow: StateFlow<WinlatorXServer?> = _activeXServerFlow.asStateFlow()

    @Volatile
    var activeVncClient: VncClient? = null
        private set

    private val _activeVncClientFlow = MutableStateFlow<VncClient?>(null)
    val activeVncClientFlow: StateFlow<VncClient?> = _activeVncClientFlow.asStateFlow()

    private var vncObserverJob: Job? = null
    private var vncFrameListener: VncClient.NativeFrameListener? = null

    @Volatile
    var activeInstance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance? = null
        private set

    @Volatile
    private var activeDisplayLease: SnapDisplayPortPool.DisplayLease? = null

    @Volatile
    private var activeFilesDir: File? = null

    @Volatile
    private var desktopProcess: Process? = null

    private var launchJob: Job? = null
    private var watchdogId: String? = null
    private val activeLaunchContainerIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val activeLaunchTokens = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val launchTokenCounter = java.util.concurrent.atomic.AtomicLong(0L)

    private val sessionGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    private var stopRequested: Boolean = false

    internal fun shouldBlockDuplicateLaunch(
        containerId: String,
        activeIds: Set<String>,
        currentPhase: DesktopPhase,
        forceRestart: Boolean
    ): Boolean {
        if (forceRestart) return false
        if (!activeIds.contains(containerId)) return false
        return currentPhase == DesktopPhase.STARTING_X11 ||
            currentPhase == DesktopPhase.INSTALLING_DESKTOP ||
            currentPhase == DesktopPhase.LAUNCHING_SESSION
    }

    private fun releaseLaunchLockIfOwner(containerId: String, token: Long) {
        if (activeLaunchTokens.remove(containerId, token)) {
            activeLaunchContainerIds.remove(containerId)
        }
    }

    internal fun hasActiveLaunchLockForTest(containerId: String): Boolean =
        activeLaunchContainerIds.contains(containerId)

    fun isIntentionalStreamInterrupt(
        err: Throwable,
        currentPhase: DesktopPhase,
        stopWasRequested: Boolean = false
    ): Boolean {
        if (err is CancellationException) return true
        val msg = err.message?.lowercase().orEmpty()
        val isInterruptOrClose = err is java.io.InterruptedIOException ||
            err is java.net.SocketException ||
            msg.contains("read interrupted") ||
            msg.contains("interrupted by close") ||
            msg.contains("stream closed") ||
            msg.contains("bad file descriptor") ||
            msg.contains("pipe closed")
        if (!isInterruptOrClose) return false
        return stopWasRequested || currentPhase == DesktopPhase.IDLE
    }

    fun isBenignDbusRlimitWarning(line: String): Boolean {
        val low = line.lowercase()
        return low.contains("dbus-daemon") && (
            low.contains("rlimit") ||
                low.contains("oom_score_adj") ||
                low.contains("failed to set fd limit")
            )
    }

    private fun appendLog(line: String) {
        var resolvedCid: String? = null
        _state.update { cur ->
            resolvedCid = cur.activeContainerId ?: activeInstance?.containerId
            cur.copy(logs = (cur.logs + line).takeLast(300))
        }
        val fDir = activeFilesDir
        val cid = resolvedCid
        if (fDir != null && !cid.isNullOrBlank()) {
            runCatching { SnapLinuxContainerLogStore.appendLinuxAuto(fDir, cid, line) }
        }
    }

    fun hasActiveDisplayBackend(): Boolean = activeXServer != null || activeVncClient != null

    fun openViewer() {
        if (hasActiveDisplayBackend()) {
            val autoFs = _state.value.activeConfig?.autoFullscreenLandscape == true
            _state.value = _state.value.copy(
                isViewerOpen = true,
                isFullscreen = autoFs || _state.value.isFullscreen,
                isPureFullscreenQuickMenuOpen = false
            )
        }
    }

    fun setViewerOpen(open: Boolean, fullscreen: Boolean = _state.value.isFullscreen) {
        _state.value = _state.value.copy(
            isViewerOpen = open,
            isFullscreen = open && fullscreen,
            isPureFullscreenQuickMenuOpen = false
        )
    }

    fun minimizeViewer() {
        _state.value = _state.value.copy(
            isViewerOpen = false,
            isFullscreen = false,
            isPureFullscreenQuickMenuOpen = false
        )
    }

    fun setFullscreen(fullscreen: Boolean) {
        _state.value = _state.value.copy(
            isFullscreen = fullscreen,
            isPureFullscreenQuickMenuOpen = false
        )
    }

    fun toggleFullscreen() {
        _state.value = _state.value.copy(
            isFullscreen = !_state.value.isFullscreen,
            isPureFullscreenQuickMenuOpen = false
        )
    }

    fun setPureFullscreenQuickMenuOpen(open: Boolean) {
        if (open) {
            releaseAllX11Modifiers()
        }
        _state.value = _state.value.copy(isPureFullscreenQuickMenuOpen = open && _state.value.isFullscreen)
    }

    fun releaseAllX11Modifiers() {
        runCatching { activeXServer?.releaseAllModifierKeys() }
        runCatching { activeVncClient?.releaseAllModifierKeys() }
    }

    fun injectPointerEvent(x: Int, y: Int, buttonMask: Int) {
        val vnc = activeVncClient
        if (vnc != null) {
            vnc.sendPointerEvent(buttonMask, x, y)
        } else {
            activeXServer?.injectPointerEvent(x, y, buttonMask)
        }
    }

    fun injectRelativePointerDelta(
        dx: Float,
        dy: Float,
        buttonMask: Int,
        clampedX: Int,
        clampedY: Int
    ) {
        val vnc = activeVncClient
        if (vnc != null) {
            vnc.sendPointerEvent(buttonMask, clampedX, clampedY)
        } else {
            activeXServer?.injectRelativePointerDelta(dx = dx, dy = dy, buttonMask = buttonMask)
        }
    }

    fun injectPointerClick(
        x: Int,
        y: Int,
        buttonMask: Int,
        settleMs: Long = 14L,
        holdMs: Long = 22L
    ) {
        val vnc = activeVncClient
        if (vnc != null) {
            vnc.sendPointerClick(x = x, y = y, buttonMask = buttonMask, settleMs = settleMs, holdMs = holdMs)
        } else {
            activeXServer?.injectPointerClick(x, y, buttonMask, settleMs = settleMs, holdMs = holdMs)
        }
    }

    fun injectPointerButtonState(buttonMask: Int, pressed: Boolean) {
        val vnc = activeVncClient
        if (vnc != null) {
            vnc.setPointerButtonState(buttonMask, pressed)
        } else {
            activeXServer?.injectPointerButtonState(buttonMask, pressed)
        }
    }

    fun injectX11Button(x11Button: Int, pressed: Boolean, x: Int, y: Int) {
        val vnc = activeVncClient
        if (vnc != null) {
            val rfbBit = when (x11Button) {
                1 -> 1
                2 -> 2
                3 -> 4
                else -> 0
            }
            if (rfbBit != 0) {
                vnc.sendPointerEvent(0, x, y)
                vnc.setPointerButtonState(rfbBit, pressed)
            }
        } else {
            activeXServer?.injectX11Button(x11Button = x11Button, pressed = pressed, x = x, y = y)
        }
    }

    fun injectScrollWheel(x: Int, y: Int, verticalSteps: Int, horizontalSteps: Int = 0) {
        val vnc = activeVncClient
        if (vnc != null) {
            vnc.sendScrollWheel(x = x, y = y, verticalSteps = verticalSteps, horizontalSteps = horizontalSteps)
        } else {
            activeXServer?.injectScrollWheel(x, y, verticalSteps = verticalSteps, horizontalSteps = horizontalSteps)
        }
    }

    fun releaseAllPointerButtons() {
        activeVncClient?.releaseAllPointerButtons()
        activeXServer?.releaseAllPointerButtons()
    }

    fun injectKeyEvent(keysym: Int, down: Boolean) {
        val vnc = activeVncClient
        if (vnc != null) {
            vnc.sendKeyEvent(keysym, down)
        } else {
            activeXServer?.injectKeyEvent(keysym, down)
        }
    }

    fun setHostClipboardText(text: String) {
        activeVncClient?.sendClientCutText(text)
        activeXServer?.setHostClipboardText(text)
    }

    fun copyCurrentFramebuffer(): android.graphics.Bitmap? =
        activeVncClient?.copyCurrentFramebuffer() ?: activeXServer?.copyCurrentFramebuffer()

    fun requestLiveResize(width: Int, height: Int) {
        val vnc = activeVncClient
        if (vnc != null) {
            vnc.sendSetDesktopSize(width, height)
        } else {
            activeXServer?.scheduleDebouncedResizeScreen(width, height, settleWindowMs = 300L)
        }
    }

    fun onPureFullscreenBackPressed(): Boolean {
        val cur = _state.value
        if (!cur.isViewerOpen || !cur.isFullscreen) return false
        val nextOpen = !cur.isPureFullscreenQuickMenuOpen
        if (nextOpen) releaseAllX11Modifiers()
        _state.value = cur.copy(isPureFullscreenQuickMenuOpen = nextOpen)
        return true
    }

    fun onPureFullscreenThreeFingerTap() {
        val cur = _state.value
        if (cur.isViewerOpen && cur.isFullscreen) {
            releaseAllX11Modifiers()
            _state.value = cur.copy(isPureFullscreenQuickMenuOpen = true)
        }
    }

    fun isAppChromeHidden(state: DesktopSessionState = _state.value): Boolean = state.isViewerOpen

    fun isPureFullscreenActive(state: DesktopSessionState = _state.value): Boolean =
        state.isViewerOpen && state.isFullscreen

    fun shouldShowPermanentFloatingOverlay(state: DesktopSessionState = _state.value): Boolean =
        !isPureFullscreenActive(state)

    private val BOOT_STAGE_REGEX = Regex("""\[(?:SNAP-)?STAGE:(\d+)]\s*(.*)""")

    /**
     * Parses `[SNAP-STAGE:3] Installing core desktop...` or `[SnapLinux] [STAGE:3] ...`
     * progress markers emitted by `snap-tier-install.sh` and desktop bootstrap scripts.
     */
    fun parseBootStageLine(line: String): Pair<Int, String>? {
        val match = BOOT_STAGE_REGEX.find(line.trim()) ?: return null
        val num = match.groupValues[1].toIntOrNull()?.coerceIn(1, 5) ?: return null
        val label = match.groupValues[2].trim().ifBlank { "Stage $num" }
        return num to label
    }

    /**
     * Determines whether the sleek 5-Stage Boot Splash should remain visible.
     * Hides ONLY once `SNAPVM-X11` reports a real mapped first frame/window (or if an early crash triggers recovery).
     */
    fun shouldShowBootSplash(state: DesktopSessionState = _state.value): Boolean {
        if (state.earlyCrashDetected || state.phase == DesktopPhase.ERROR || state.phase == DesktopPhase.IDLE) {
            return false
        }
        return !state.hasFirstMappedFrame
    }

    /**
     * Evaluates whether a non-zero desktop process exit qualifies for the Early-Crash Watchdog (<15s).
     */
    /**
     * Early-Crash Watchdog: flags non-zero exits before [EARLY_CRASH_WATCHDOG_MS] or without a mapped frame,
     * AND flags silent premature `code=0` exits (<15s with 0 mapped X11 windows) so a forked/failed DE
     * never leaves users staring at a blank backdrop.
     */
    fun evaluateEarlyCrash(exitCode: Int, elapsedMs: Long, hasFirstMappedFrame: Boolean): Boolean =
        when {
            exitCode != 0 -> elapsedMs < EARLY_CRASH_WATCHDOG_MS || !hasFirstMappedFrame
            else -> elapsedMs < EARLY_CRASH_WATCHDOG_MS && !hasFirstMappedFrame
        }

    fun markFirstMappedFrameReceived() {
        var transitioned = false
        _state.update { cur ->
            if (!cur.hasFirstMappedFrame && cur.phase != DesktopPhase.ERROR && cur.phase != DesktopPhase.IDLE) {
                transitioned = true
                cur.copy(
                    hasFirstMappedFrame = true,
                    bootStageIndex = 5,
                    bootStageLabel = "Desktop Frame Live",
                    phase = DesktopPhase.RUNNING
                )
            } else {
                cur
            }
        }
        if (transitioned) {
            if (desktopSessionReadyAtMs == 0L) desktopSessionReadyAtMs = System.currentTimeMillis()
            appendLog("[SNAPVM-X11] First mapped X11 desktop frame received — cross-fading splash to Pure Fullscreen.")
            triggerDeferredVideoCodecsIfPending()
        }
    }

    private fun triggerDeferredVideoCodecsIfPending() {
        val action = pendingDeferredCodecAction ?: return
        pendingDeferredCodecAction = null
        deferredCodecsJob?.cancel()
        deferredCodecsJob = scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(8_000L)
            if (stopRequested) return@launch
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            action()
        }
    }

    @Suppress("DEPRECATION")
    fun resolvePhysicalLandscapeDimensions(context: Context): Pair<Int, Int>? {
        val rawPair = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager ?: return null
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
            val defaultDisplay = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            val dm = android.util.DisplayMetrics()
            if (defaultDisplay != null) {
                defaultDisplay.getRealMetrics(dm)
                dm.widthPixels to dm.heightPixels
            } else {
                val resDm = context.resources.displayMetrics
                resDm.widthPixels to resDm.heightPixels
            }
        }
        val landW = maxOf(rawPair.first, rawPair.second).coerceIn(800, 4096)
        val landH = minOf(rawPair.first, rawPair.second).coerceIn(480, 2160)
        return if (landW >= 800 && landH >= 480) landW to landH else null
    }

    /**
     * Updates the live viewer scaling mode (`1:1 Pixel-Perfect`, `Aspect Fit`, `Fill Screen`)
     * immediately AND persists it into the active container's `config.json` on `Dispatchers.IO`.
     */
    fun setScalingMode(
        context: Context?,
        mode: SnapLinuxContainerConfigStore.DisplayScalingMode
    ) {
        val curCfg = _state.value.activeConfig?.copy(scalingMode = mode)
        _state.value = _state.value.copy(scalingMode = mode, activeConfig = curCfg)
        val inst = activeInstance
        if (context != null && inst != null && curCfg != null) {
            scope.launch {
                val updated = inst.copy(config = curCfg)
                activeInstance = updated
                SnapLinuxContainerConfigStore.saveConfig(inst.containerDir, curCfg)
                appendLog("[SNAPVM-X11] Display scaling mode saved: ${mode.label}")
            }
        }
    }

    const val DESKTOP_SESSION_SCRIPT_GUEST_PATH = "/usr/local/bin/snap-desktop-session.sh"

    /**
     * Generates a clean, standalone POSIX/sh desktop bootstrap script written to
     * `<rootfs>/usr/local/bin/snap-desktop-session.sh` using strict Unix `\n` line endings.
     *
     * Eliminates all fragile inline `/bin/bash -c "..."` and nested `dbus-run-session -- sh -c '...'`
     * quoting by re-executing itself with `--in-dbus` when `dbus-run-session` is available.
     *
     * CRITICAL BORDERLESS DESKTOP FIX:
     * For XFCE4, starts `xfwm4 --compositor=off --daemon` FIRST and waits until the window manager
     * registers on SNAPVM-X11 before launching `xfce4-panel` and `xfdesktop --disable-wm-check`,
     * preventing `xfdesktop` from ever rendering inside a separate framed "Desktop" window.
     */
    fun generateDesktopSessionScript(
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig? = null,
        enableConkyHud: Boolean = config?.enableConkyHud ?: false,
        isAdrenoGpu: Boolean = false,
        pulseServerEndpoint: String = "127.0.0.1:4713",
        dpi: Int = config?.dpi ?: 120,
        scaleFactor: Float = config?.hidpiScale ?: (dpi / 96f).coerceIn(1.0f, 2.5f),
        displayNumber: Int = SnapDisplayPortPool.LINUX_DISPLAY_MIN,
        timezoneId: String = java.util.TimeZone.getDefault().id,
        preferUnixSocket: Boolean = false,
        useNativeXorgVnc: Boolean = false,
        vncPort: Int = 5900 + displayNumber,
        screenWidth: Int = config?.screenWidth ?: 1280,
        screenHeight: Int = config?.screenHeight ?: 720,
        isMaliGpu: Boolean = false
    ): String {
        val resolvedDisplay = if (useNativeXorgVnc || preferUnixSocket) ":$displayNumber" else "127.0.0.1:$displayNumber"
        val disableShmFlag = if (useNativeXorgVnc || preferUnixSocket) "0" else "1"
        val safeW = screenWidth.coerceIn(480, 3840) and 1.inv()
        val safeH = screenHeight.coerceIn(480, 2160) and 1.inv()
        val safeDpi = dpi.coerceIn(96, 240)
        val intScale = if (scaleFactor >= 1.75f) 2 else 1
        val invDpiScale = String.format(java.util.Locale.US, "%.3f", 1.0f / intScale.toFloat())
        val qtScale = String.format(java.util.Locale.US, "%.2f", scaleFactor.coerceIn(1.0f, 2.0f))
        val cursorSize = (24 * scaleFactor).toInt().coerceIn(24, 64)
        val safeTz = timezoneId.trim().takeIf {
            it.isNotEmpty() && !it.contains("..") && it.matches(Regex("[A-Za-z0-9_+\\-/:,]+"))
        } ?: "UTC"
        val pulseEnabled = config?.pulseAudioEnabled ?: true
        val xdgDesktop = when (desktopProfile) {
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> "XFCE"
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> "LXQt"
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> "MATE"
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> "KDE"
            SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> "i3"
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> "X11"
        }

        val effectiveGpuBackend = when {
            config?.safeModeForced == true -> SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE
            config == null -> if (isAdrenoGpu) {
                SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO
            } else {
                SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL
            }
            (config.gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK ||
                config.gpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.FREEDRENO) && !isAdrenoGpu ->
                SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL
            else -> config.gpuBackend
        }

        val gpuExports = buildString {
            // Helper verifying that an ICD JSON exists AND its referenced library_path .so is installed inside the guest
            append("_snap_icd_ok() {\n")
            append("    [ -f \"\$1\" ] || return 1\n")
            append("    _lp=\$(tr '\\042' '\\n' < \"\$1\" 2>/dev/null | awk '/^library_path\$/ { getline; getline; print; exit }')\n")
            append("    [ -n \"\$_lp\" ] || return 1\n")
            append("    if [ \"\${_lp#/}\" != \"\$_lp\" ]; then\n")
            append("        [ -e \"\$_lp\" ] && return 0 || return 1\n")
            append("    else\n")
            append("        for _d in /usr/lib/aarch64-linux-gnu /usr/lib/x86_64-linux-gnu /usr/lib64 /usr/lib /usr/local/lib /lib/aarch64-linux-gnu /lib; do [ -e \"\$_d/\$_lp\" ] && return 0; done\n")
            append("        return 1\n")
            append("    fi\n")
            append("}\n")
            append("_snap_pick_fallback_vk_icd() {\n")
            append("    _mode=\"\${1:-software}\"\n")
            append("    unset VK_ICD_FILENAMES VK_DRIVER_FILES\n")
            append("    _cands=\"\"\n")
            append("    if [ \"\$_mode\" = \"adreno_virgl\" ]; then\n")
            append("        _cands=\"/usr/local/share/vulkan/icd.d/turnip_icd.aarch64.json /usr/local/share/vulkan/icd.d/turnip_icd.json /usr/local/share/vulkan/icd.d/freedreno_icd.aarch64.json /usr/local/share/vulkan/icd.d/freedreno_icd.json /usr/share/vulkan/icd.d/freedreno_icd.aarch64.json /usr/share/vulkan/icd.d/freedreno_icd.json /etc/vulkan/icd.d/freedreno_icd.aarch64.json /etc/vulkan/icd.d/freedreno_icd.json /usr/share/vulkan/icd.d/turnip_icd.aarch64.json /usr/share/vulkan/icd.d/turnip_icd.json /usr/share/vulkan/icd.d/virtio_icd.aarch64.json /usr/share/vulkan/icd.d/virtio_icd.json /etc/vulkan/icd.d/virtio_icd.aarch64.json /etc/vulkan/icd.d/virtio_icd.json\"\n")
            append("    elif [ \"\$_mode\" = \"virgl\" ]; then\n")
            append("        _cands=\"/usr/share/vulkan/icd.d/virtio_icd.aarch64.json /usr/share/vulkan/icd.d/virtio_icd.json /etc/vulkan/icd.d/virtio_icd.aarch64.json /etc/vulkan/icd.d/virtio_icd.json\"\n")
            append("    fi\n")
            append("    _cands=\"\$_cands /usr/share/vulkan/icd.d/lvp_icd.aarch64.json /usr/share/vulkan/icd.d/lvp_icd.json /etc/vulkan/icd.d/lvp_icd.aarch64.json /etc/vulkan/icd.d/lvp_icd.json /usr/local/share/vulkan/icd.d/lvp_icd.aarch64.json /usr/local/share/vulkan/icd.d/lvp_icd.json\"\n")
            append("    for _icd in \$_cands; do\n")
            append("        if _snap_icd_ok \"\$_icd\"; then export VK_ICD_FILENAMES=\"\$_icd\"; export VK_DRIVER_FILES=\"\$_icd\"; break; fi\n")
            append("    done\n")
            append("}\n")
            append("# Re-verify live VirGL socket inode from host socket dir bind-mount so restarted sidecars stay reachable.\n")
            val preferredVirglSock = config?.containerId
                ?.replace(Regex("[^a-zA-Z0-9_-]+"), "_")
                ?.ifBlank { "default" }
                ?.let { "virgl_linux_$it.sock" }
                ?: ""
            append("if [ -d /tmp/snapvm_virgl_sockdir ]; then\n")
            if (preferredVirglSock.isNotEmpty()) {
                append("    if [ -S \"/tmp/snapvm_virgl_sockdir/$preferredVirglSock\" ]; then\n")
                append("        _SNAP_LIVE_VIRGL=\"/tmp/snapvm_virgl_sockdir/$preferredVirglSock\"\n")
                append("    else\n")
                append("        _SNAP_LIVE_VIRGL=\"\$(ls -t /tmp/snapvm_virgl_sockdir/virgl_linux_*.sock 2>/dev/null | head -n1 || true)\"\n")
                append("    fi\n")
            } else {
                append("    _SNAP_LIVE_VIRGL=\"\$(ls -t /tmp/snapvm_virgl_sockdir/virgl_linux_*.sock 2>/dev/null | head -n1 || true)\"\n")
            }
            append("    if [ -n \"\$_SNAP_LIVE_VIRGL\" ] && [ -S \"\$_SNAP_LIVE_VIRGL\" ]; then\n")
            append("        ln -sf \"\$_SNAP_LIVE_VIRGL\" /tmp/.virgl_test 2>/dev/null || true\n")
            append("        export SNAPVM_VIRGL_LIVE_SOCK=\"\$_SNAP_LIVE_VIRGL\"\n")
            append("    fi\n")
            append("fi\n")
            append("_SNAP_DRI_NODE=\"\$(ls /dev/dri/renderD* 2>/dev/null | head -n1 || true)\"\n")
            append("if [ -z \"\$_SNAP_DRI_NODE\" ]; then\n")
            append("    for _dn in /dev/dri/renderD128 /dev/dri/renderD129; do\n")
            append("        if [ -e \"\$_dn\" ]; then _SNAP_DRI_NODE=\"\$_dn\"; break; fi\n")
            append("    done\n")
            append("fi\n")
            append("_SNAP_DRI_DISP=\"\${_SNAP_DRI_NODE:-none}\"\n")
            append("if [ -z \"\$_SNAP_DRI_NODE\" ] && [ -n \"\${SNAPVM_HOST_DRI_NODES:-}\" ] && [ \"\${SNAPVM_HOST_DRI_NODES}\" != \"none\" ]; then\n")
            append("    _SNAP_DRI_DISP=\"none(host=\${SNAPVM_HOST_DRI_NODES})\"\n")
            append("elif [ -n \"\$_SNAP_DRI_NODE\" ] && [ ! -r \"\$_SNAP_DRI_NODE\" ]; then\n")
            append("    _SNAP_DRI_DISP=\"\${_SNAP_DRI_NODE}(unreadable)\"\n")
            append("fi\n")
            when (effectiveGpuBackend) {
                SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE -> {
                    append("export LIBGL_ALWAYS_SOFTWARE=\"1\"\n")
                    append("export GALLIUM_DRIVER=\"llvmpipe\"\n")
                    append("export MESA_LOADER_DRIVER_OVERRIDE=\"swrast\"\n")
                    append("echo \"LLVMpipe (Safe Mode)\" > /tmp/snapvm-gpu-status\n")
                    append("_snap_pick_fallback_vk_icd software\n")
                }
                SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK,
                SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO -> {
                    if (isAdrenoGpu) {
                        append("_SNAP_TURNIP_ICD=\"\"\n")
                        append("for _icd in /usr/local/share/vulkan/icd.d/turnip_icd.aarch64.json /usr/local/share/vulkan/icd.d/turnip_icd.json /usr/local/share/vulkan/icd.d/freedreno_icd.aarch64.json /usr/local/share/vulkan/icd.d/freedreno_icd.json; do\n")
                        append("    if _snap_icd_ok \"\$_icd\"; then\n")
                        append("        if [ ! -S /tmp/.virgl_test ]; then\n")
                        append("            _SNAP_TURNIP_ICD=\"\$_icd\"; break\n")
                        append("        elif command -v vulkaninfo >/dev/null 2>&1 && timeout 3 env VK_ICD_FILENAMES=\"\$_icd\" VK_DRIVER_FILES=\"\$_icd\" vulkaninfo --summary >/dev/null 2>&1; then\n")
                        append("            _SNAP_TURNIP_ICD=\"\$_icd\"; break\n")
                        append("        fi\n")
                        append("    fi\n")
                        append("done\n")
                        append("if [ -n \"\$_SNAP_TURNIP_ICD\" ] && [ -r /dev/kgsl-3d0 ]; then\n")
                        append("    unset LIBGL_ALWAYS_SOFTWARE\n")
                        append("    export VK_ICD_FILENAMES=\"\$_SNAP_TURNIP_ICD\"\n")
                        append("    export VK_DRIVER_FILES=\"\$_SNAP_TURNIP_ICD\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"zink\"\n")
                        append("    export GALLIUM_DRIVER=\"zink\"\n")
                        append("    export TU_DEBUG=\"noconform\"\n")
                        append("    export MESA_VK_WSI_PRESENT_MODE=\"mailbox\"\n")
                        append("    export ZINK_DESCRIPTORS=\"lazy\"\n")
                        append("    echo \"Turnip+Zink (HW)\" > /tmp/snapvm-gpu-status\n")
                        if (effectiveGpuBackend == SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK) {
                            append("    export MESA_GL_VERSION_OVERRIDE=\"4.6\"\n")
                            append("    export MESA_GLES_VERSION_OVERRIDE=\"3.2\"\n")
                        }
                        append("elif [ -S /tmp/.virgl_test ]; then\n")
                        append("    unset TU_DEBUG\n")
                        append("    export LIBGL_ALWAYS_SOFTWARE=\"0\"\n")
                        append("    export LIBGL_DRI3_DISABLE=\"1\"\n")
                        append("    export GALLIUM_DRIVER=\"virpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\"\n")
                        append("    export VTEST_SOCKET_NAME=\"/tmp/.virgl_test\"\n")
                        append("    export MESA_GL_VERSION_OVERRIDE=\"4.0\"\n")
                        append("    export LIBGL_ALWAYS_INDIRECT=\"0\"\n")
                        append("    echo \"VirGL 3D (Host GPU)\" > /tmp/snapvm-gpu-status\n")
                        append("    _snap_pick_fallback_vk_icd adreno_virgl\n")
                        append("else\n")
                        append("    unset TU_DEBUG LIBGL_ALWAYS_SOFTWARE\n")
                        append("    export GALLIUM_DRIVER=\"llvmpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\"\n")
                        append("    if [ -r /dev/kgsl-3d0 ]; then echo \"LLVMpipe (no Turnip ICD)\" > /tmp/snapvm-gpu-status; elif [ -z \"\$_SNAP_DRI_NODE\" ]; then echo \"LLVMpipe (no KGSL/DRI)\" > /tmp/snapvm-gpu-status; else echo \"LLVMpipe (CPU/KGSL)\" > /tmp/snapvm-gpu-status; fi\n")
                        append("    _snap_pick_fallback_vk_icd software\n")
                        append("fi\n")
                    } else {
                        append("if [ -S /tmp/.virgl_test ]; then\n")
                        append("    unset TU_DEBUG\n")
                        append("    export LIBGL_ALWAYS_SOFTWARE=\"0\"\n")
                        append("    export LIBGL_DRI3_DISABLE=\"1\"\n")
                        append("    export GALLIUM_DRIVER=\"virpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\"\n")
                        append("    export VTEST_SOCKET_NAME=\"/tmp/.virgl_test\"\n")
                        append("    export MESA_GL_VERSION_OVERRIDE=\"4.0\"\n")
                        append("    export LIBGL_ALWAYS_INDIRECT=\"0\"\n")
                        append("    echo \"VirGL 3D (Host GPU)\" > /tmp/snapvm-gpu-status\n")
                        append("    _snap_pick_fallback_vk_icd virgl\n")
                        append("else\n")
                        append("    unset TU_DEBUG LIBGL_ALWAYS_SOFTWARE\n")
                        append("    export GALLIUM_DRIVER=\"llvmpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\"\n")
                        append("    if [ ! -e /dev/kgsl-3d0 ] && [ -z \"\$_SNAP_DRI_NODE\" ]; then echo \"LLVMpipe (no KGSL/DRI)\" > /tmp/snapvm-gpu-status; else echo \"LLVMpipe (CPU)\" > /tmp/snapvm-gpu-status; fi\n")
                        append("    _snap_pick_fallback_vk_icd ${if (isMaliGpu) "mali" else "software"}\n")
                        append("fi\n")
                    }
                }
                SnapLinuxContainerConfigStore.LinuxGpuBackend.FREEDRENO -> {
                    if (isAdrenoGpu) {
                        append("if [ -r /dev/kgsl-3d0 ]; then\n")
                        append("    unset LIBGL_ALWAYS_SOFTWARE\n")
                        append("    export GALLIUM_DRIVER=\"freedreno\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"kgsl\"\n")
                        append("    echo \"Freedreno (Adreno HW)\" > /tmp/snapvm-gpu-status\n")
                        append("elif [ -S /tmp/.virgl_test ]; then\n")
                        append("    unset TU_DEBUG\n")
                        append("    export LIBGL_ALWAYS_SOFTWARE=\"0\"\n")
                        append("    export LIBGL_DRI3_DISABLE=\"1\"\n")
                        append("    export GALLIUM_DRIVER=\"virpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\"\n")
                        append("    export VTEST_SOCKET_NAME=\"/tmp/.virgl_test\"\n")
                        append("    export MESA_GL_VERSION_OVERRIDE=\"4.0\"\n")
                        append("    export LIBGL_ALWAYS_INDIRECT=\"0\"\n")
                        append("    echo \"VirGL 3D (Host GPU)\" > /tmp/snapvm-gpu-status\n")
                        append("    _snap_pick_fallback_vk_icd adreno_virgl\n")
                        append("else\n")
                        append("    unset TU_DEBUG LIBGL_ALWAYS_SOFTWARE\n")
                        append("    export GALLIUM_DRIVER=\"llvmpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\"\n")
                        append("    if [ -z \"\$_SNAP_DRI_NODE\" ]; then echo \"LLVMpipe (no KGSL/DRI)\" > /tmp/snapvm-gpu-status; else echo \"LLVMpipe (CPU/KGSL)\" > /tmp/snapvm-gpu-status; fi\n")
                        append("    _snap_pick_fallback_vk_icd software\n")
                        append("fi\n")
                    } else {
                        append("if [ -S /tmp/.virgl_test ]; then\n")
                        append("    unset TU_DEBUG\n")
                        append("    export LIBGL_ALWAYS_SOFTWARE=\"0\"\n")
                        append("    export LIBGL_DRI3_DISABLE=\"1\"\n")
                        append("    export GALLIUM_DRIVER=\"virpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\"\n")
                        append("    export VTEST_SOCKET_NAME=\"/tmp/.virgl_test\"\n")
                        append("    export MESA_GL_VERSION_OVERRIDE=\"4.0\"\n")
                        append("    export LIBGL_ALWAYS_INDIRECT=\"0\"\n")
                        append("    echo \"VirGL 3D (Host GPU)\" > /tmp/snapvm-gpu-status\n")
                        append("    _snap_pick_fallback_vk_icd virgl\n")
                        append("else\n")
                        append("    unset TU_DEBUG LIBGL_ALWAYS_SOFTWARE\n")
                        append("    export GALLIUM_DRIVER=\"llvmpipe\"\n")
                        append("    export MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\"\n")
                        append("    if [ ! -e /dev/kgsl-3d0 ] && [ -z \"\$_SNAP_DRI_NODE\" ]; then echo \"LLVMpipe (no KGSL/DRI)\" > /tmp/snapvm-gpu-status; else echo \"LLVMpipe (CPU)\" > /tmp/snapvm-gpu-status; fi\n")
                        append("    _snap_pick_fallback_vk_icd ${if (isMaliGpu) "mali" else "software"}\n")
                        append("fi\n")
                    }
                }
                SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL -> {
                    append("if [ -S /tmp/.virgl_test ]; then\n")
                    append("    unset TU_DEBUG\n")
                    append("    export LIBGL_ALWAYS_SOFTWARE=\"0\"\n")
                    append("    export LIBGL_DRI3_DISABLE=\"1\"\n")
                    append("    export GALLIUM_DRIVER=\"virpipe\"\n")
                    append("    export MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\"\n")
                    append("    export VTEST_SOCKET_NAME=\"/tmp/.virgl_test\"\n")
                    append("    export MESA_GL_VERSION_OVERRIDE=\"4.0\"\n")
                    append("    export LIBGL_ALWAYS_INDIRECT=\"0\"\n")
                    append("    echo \"VirGL 3D (Host GPU)\" > /tmp/snapvm-gpu-status\n")
                    append("    _snap_pick_fallback_vk_icd ${if (isAdrenoGpu) "adreno_virgl" else "virgl"}\n")
                    append("else\n")
                    append("    unset TU_DEBUG LIBGL_ALWAYS_SOFTWARE\n")
                    append("    export GALLIUM_DRIVER=\"llvmpipe\"\n")
                    append("    export MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\"\n")
                    append("    echo \"LLVMpipe (no live VirGL socket)\" > /tmp/snapvm-gpu-status\n")
                    append("    _snap_pick_fallback_vk_icd ${if (isMaliGpu) "mali" else "software"}\n")
                    append("fi\n")
                }
            }
            if (config?.enableMangoHud == true) {
                append("export MANGOHUD=\"1\"\n")
                append("export MANGOHUD_CONFIGFILE=\"/root/.config/MangoHud/MangoHud.conf\"\n")
            }
        }

        val gpuPostX11Preflight = buildString {
            append("# Tier-3 live GLX/EGL preflight (runs after X11/Xtigervnc is listening): revert cleanly to llvmpipe if HW GLX fails or VirGL disconnects; log exact glxinfo stderr and optional eglinfo/es2_info\n")
            append("_SNAP_REND=\"\"\n")
            append("_SNAP_GLX_ERR=\"\"\n")
            append("_SNAP_EGL_REND=\"\"\n")
            if (effectiveGpuBackend != SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE) {
                append("if [ \"\${GALLIUM_DRIVER:-llvmpipe}\" != \"llvmpipe\" ] && command -v glxinfo >/dev/null 2>&1; then\n")
                append("    _SNAP_GLX_ERR_FILE=\"/tmp/snapvm-glxinfo-err.log\"\n")
                append("    rm -f \"\$_SNAP_GLX_ERR_FILE\" 2>/dev/null || true\n")
                append("    _SNAP_GLX_OUT=\"\$(glxinfo -B 2>\"\$_SNAP_GLX_ERR_FILE\" || true)\"\n")
                append("    _SNAP_GLX_ERR=\"\$(tr '\\r\\n' ' ' < \"\$_SNAP_GLX_ERR_FILE\" 2>/dev/null | sed 's/[[:space:]]\\+/ /g' | cut -c1-240)\"\n")
                append("    _SNAP_REND=\"\$(echo \"\$_SNAP_GLX_OUT\" | sed -n 's/^[[:space:]]*OpenGL renderer string:[[:space:]]*//p' | head -n1)\"\n")
                append("    if command -v eglinfo >/dev/null 2>&1; then\n")
                append("        _SNAP_EGL_REND=\"\$(eglinfo -B 2>/dev/null | sed -n 's/^[[:space:]]*OpenGL ES profile renderer string:[[:space:]]*//p; s/^[[:space:]]*OpenGL renderer string:[[:space:]]*//p' | grep -vi 'llvmpipe' | head -n1)\"\n")
                append("        if [ -z \"\$_SNAP_EGL_REND\" ]; then\n")
                append("            _SNAP_EGL_REND=\"\$(EGL_PLATFORM=surfaceless eglinfo -B 2>/dev/null | sed -n 's/^[[:space:]]*OpenGL ES profile renderer string:[[:space:]]*//p; s/^[[:space:]]*OpenGL renderer string:[[:space:]]*//p' | grep -vi 'llvmpipe' | head -n1)\"\n")
                append("        fi\n")
                append("        if [ -z \"\$_SNAP_EGL_REND\" ]; then\n")
                append("            _SNAP_EGL_REND=\"\$(eglinfo -B 2>/dev/null | sed -n 's/^[[:space:]]*OpenGL ES profile renderer string:[[:space:]]*//p; s/^[[:space:]]*OpenGL renderer string:[[:space:]]*//p' | head -n1)\"\n")
                append("        fi\n")
                append("    elif command -v es2_info >/dev/null 2>&1; then\n")
                append("        _SNAP_EGL_REND=\"\$(es2_info 2>/dev/null | sed -n 's/^[[:space:]]*GL_RENDERER:[[:space:]]*//p' | head -n1)\"\n")
                append("    fi\n")
                append("    _SNAP_GLX_HW=0\n")
                append("    if echo \"\$_SNAP_GLX_OUT\" | grep -qiE 'Accelerated:[[:space:]]*yes'; then\n")
                append("        if ! echo \"\$_SNAP_GLX_OUT\" | grep -qiE 'OpenGL renderer string:.*llvmpipe|couldn.t find RGB GLX visual|fbconfig|Error:'; then\n")
                append("            _SNAP_GLX_HW=1\n")
                append("        fi\n")
                append("    fi\n")
                append("    _SNAP_GLX_BADMATCH=0\n")
                append("    if echo \"\$_SNAP_GLX_ERR\" | grep -qiE 'BadMatch|X_GetImage|Major opcode[^0-9]*73'; then\n")
                append("        _SNAP_GLX_BADMATCH=1\n")
                append("    fi\n")
                append("    if [ \"\$_SNAP_GLX_HW\" -eq 0 ] && [ \"\$_SNAP_GLX_BADMATCH\" -eq 1 ] && [ -S /tmp/.virgl_test ]; then\n")
                append("        # Retry glxinfo once after Xtigervnc RFB SetDesktopSize settles (avoid false llvmpipe fallback on X_GetImage BadMatch)\n")
                append("        sleep 0.35\n")
                append("        _SNAP_GLX_RETRY_OUT=\"\$(MESA_GL_VERSION_OVERRIDE=\"4.1COMPAT\" glxinfo -B 2>\"\$_SNAP_GLX_ERR_FILE\" || true)\"\n")
                append("        _SNAP_GLX_RETRY_ERR=\"\$(tr '\\r\\n' ' ' < \"\$_SNAP_GLX_ERR_FILE\" 2>/dev/null | sed 's/[[:space:]]\\+/ /g' | cut -c1-240)\"\n")
                append("        _SNAP_GLX_RETRY_REND=\"\$(echo \"\$_SNAP_GLX_RETRY_OUT\" | sed -n 's/^[[:space:]]*OpenGL renderer string:[[:space:]]*//p' | head -n1)\"\n")
                append("        if [ -n \"\$_SNAP_GLX_RETRY_REND\" ]; then _SNAP_REND=\"\$_SNAP_GLX_RETRY_REND\"; fi\n")
                append("        if [ -n \"\$_SNAP_GLX_RETRY_ERR\" ]; then _SNAP_GLX_ERR=\"\$_SNAP_GLX_RETRY_ERR\"; fi\n")
                append("        if echo \"\$_SNAP_GLX_RETRY_OUT\" | grep -qiE 'Accelerated:[[:space:]]*yes'; then\n")
                append("            if ! echo \"\$_SNAP_GLX_RETRY_OUT\" | grep -qiE 'OpenGL renderer string:.*llvmpipe|couldn.t find RGB GLX visual|fbconfig|Error:'; then\n")
                append("                _SNAP_GLX_HW=1\n")
                append("            fi\n")
                append("        fi\n")
                append("    fi\n")
                append("    _SNAP_EGL_HW=0\n")
                append("    if echo \"\${_SNAP_EGL_REND:-}\" | grep -qiE 'virgl|virtio|adreno|angle|mali|freedreno'; then\n")
                append("        _SNAP_EGL_HW=1\n")
                append("    fi\n")
                append("    _SNAP_VIRGL_DISC=0\n")
                append("    if echo \"\$_SNAP_GLX_ERR\" | grep -qiE 'resource_create_front|vtest|VTEST_CLIENT_ERROR|failed to initialize vrend|BadValue'; then\n")
                append("        _SNAP_VIRGL_DISC=1\n")
                append("    elif [ \"\$_SNAP_GLX_BADMATCH\" -eq 0 ] && echo \"\$_SNAP_GLX_ERR\" | grep -qiE 'X Error'; then\n")
                append("        _SNAP_VIRGL_DISC=1\n")
                append("    fi\n")
                append("    if [ -s /tmp/snapvm-virgl-server.log ]; then\n")
                append("        if grep -qiE 'failed to initialize vrend|failed to initialise renderer|VTEST_CLIENT_ERROR|resource_create_front|EGL_BAD_|dlopen failed' /tmp/snapvm-virgl-server.log 2>/dev/null; then\n")
                append("            _SNAP_VIRGL_DISC=1\n")
                append("        elif [ \"\$_SNAP_GLX_HW\" -eq 0 ] && [ \"\$_SNAP_GLX_BADMATCH\" -eq 0 ] && [ \"\$_SNAP_EGL_HW\" -eq 0 ] && grep -qiE 'VTEST_CLIENT_DISCONNECTED' /tmp/snapvm-virgl-server.log 2>/dev/null; then\n")
                append("            _SNAP_VIRGL_DISC=1\n")
                append("        fi\n")
                append("    fi\n")
                append("    if [ \"\$_SNAP_VIRGL_DISC\" -eq 0 ] && [ -S /tmp/.virgl_test ] && { [ \"\$_SNAP_GLX_HW\" -eq 1 ] || [ \"\$_SNAP_GLX_BADMATCH\" -eq 1 ] || [ \"\$_SNAP_EGL_HW\" -eq 1 ]; }; then\n")
                append("        if [ -n \"\$_SNAP_REND\" ] && ! echo \"\$_SNAP_REND\" | grep -qi 'llvmpipe'; then\n")
                append("            echo \"\$_SNAP_REND\" > /tmp/snapvm-gpu-status\n")
                append("        elif [ -n \"\$_SNAP_EGL_REND\" ] && ! echo \"\$_SNAP_EGL_REND\" | grep -qi 'llvmpipe'; then\n")
                append("            _SNAP_REND=\"\$_SNAP_EGL_REND\"\n")
                append("            echo \"\$_SNAP_REND\" > /tmp/snapvm-gpu-status\n")
                append("        else\n")
                append("            _SNAP_REND=\"virgl (Host GPU)\"\n")
                append("            echo \"\$_SNAP_REND\" > /tmp/snapvm-gpu-status\n")
                append("        fi\n")
                append("        if [ \"\$_SNAP_GLX_BADMATCH\" -eq 1 ] && [ \"\$_SNAP_GLX_HW\" -eq 0 ]; then\n")
                append("            _SNAP_BADMATCH_GUARDED=1\n")
                append("            _SNAP_GLX_ERR_DISPLAY=\"transient_X_GetImage_BadMatch(guarded)\"\n")
                append("            echo \"[SNAPVM-GPU-GUEST] WARN: Ignoring transient X_GetImage BadMatch from glxinfo while VirGL socket is live — keeping GALLIUM_DRIVER=\${GALLIUM_DRIVER} (REND='\${_SNAP_REND}' EGL_REND='\${_SNAP_EGL_REND:-none}')\"\n")
                append("        fi\n")
                append("    else\n")
                append("        if [ \"\$_SNAP_VIRGL_DISC\" -eq 1 ]; then\n")
                append("            echo \"[SNAPVM-GPU-GUEST] VirGL vtest client disconnected (virpipe/resource_create_front) — reverting cleanly to llvmpipe (glx_err='\${_SNAP_GLX_ERR:-none}' egl_rend='\${_SNAP_EGL_REND:-none}')\"\n")
                append("            tail -n 6 /tmp/snapvm-virgl-server.log 2>/dev/null | sed 's/^/[SNAPVM-VIRGL-LOG] /' || true\n")
                append("            echo \"LLVMpipe (VirGL disconnect fallback)\" > /tmp/snapvm-gpu-status\n")
                append("        else\n")
                append("            echo \"[SNAPVM-GPU-GUEST] glxinfo preflight failed for GALLIUM_DRIVER=\${GALLIUM_DRIVER} — reverting cleanly to llvmpipe (glx_err='\${_SNAP_GLX_ERR:-none}' egl_rend='\${_SNAP_EGL_REND:-none}')\"\n")
                append("            if [ -s /tmp/snapvm-virgl-server.log ]; then tail -n 6 /tmp/snapvm-virgl-server.log 2>/dev/null | sed 's/^/[SNAPVM-VIRGL-LOG] /' || true; fi\n")
                append("            echo \"LLVMpipe (GLX fallback)\" > /tmp/snapvm-gpu-status\n")
                append("        fi\n")
                append("        unset TU_DEBUG LIBGL_KOPPER_DRI2 VTEST_SOCKET_NAME LIBGL_ALWAYS_SOFTWARE\n")
                append("        export GALLIUM_DRIVER=\"llvmpipe\"\n")
                append("        export MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\"\n")
                append("        _SNAP_REND=\"\"\n")
                append("    fi\n")
                append("fi\n")
            }
            append("if [ -z \"\$_SNAP_REND\" ] && command -v glxinfo >/dev/null 2>&1; then\n")
            append("    _SNAP_SW_GLX_OUT=\"\$(glxinfo -B 2>&1 || true)\"\n")
            append("    _SNAP_REND=\"\$(echo \"\$_SNAP_SW_GLX_OUT\" | sed -n 's/^[[:space:]]*OpenGL renderer string:[[:space:]]*//p' | head -n1)\"\n")
            append("    if [ -n \"\$_SNAP_REND\" ]; then echo \"\$_SNAP_REND\" > /tmp/snapvm-gpu-status; fi\n")
            append("fi\n")
            append("if [ -z \"\$_SNAP_REND\" ]; then _SNAP_REND=\"\${GALLIUM_DRIVER:-llvmpipe} (software)\"; fi\n")
            append("echo \"[SNAPVM-GPU-GUEST] kgsl_r=\$([ -r /dev/kgsl-3d0 ] && echo yes || echo no) dri=\${_SNAP_DRI_DISP:-\${_SNAP_DRI_NODE:-none}} host_dri=\${SNAPVM_HOST_DRI_NODES:-unknown} virgl_s=\$([ -S /tmp/.virgl_test ] && echo yes || echo no) VTEST_SOCK=\${VTEST_SOCKET_NAME:-unset} GALLIUM_DRIVER=\${GALLIUM_DRIVER:-unset} MESA_OVERRIDE=\${MESA_LOADER_DRIVER_OVERRIDE:-unset} MESA_GL=\${MESA_GL_VERSION_OVERRIDE:-unset} DRI3_DIS=\${LIBGL_DRI3_DISABLE:-0} REND='\${_SNAP_REND}' EGL_REND='\${_SNAP_EGL_REND:-none}' GLX_ERR='\${_SNAP_GLX_ERR_DISPLAY:-\${_SNAP_GLX_ERR:-none}}' badmatch_guarded=\${_SNAP_BADMATCH_GUARDED:-0} KOPPER=\${LIBGL_KOPPER_DRI2:-0} VK_ICD=\${VK_ICD_FILENAMES:-unset} VK_DRV=\${VK_DRIVER_FILES:-unset} LIBGL_SW=\${LIBGL_ALWAYS_SOFTWARE:-0}\"\n")
        }

        val deLaunchBlock = when (desktopProfile) {
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20 -> buildString {
                append("XFCONFD_BIN=\"\$(command -v xfconfd 2>/dev/null || true)\"\n")
                append("if [ -z \"\$XFCONFD_BIN\" ]; then\n")
                append("    for _xf in /usr/lib/aarch64-linux-gnu/xfce4/xfconf/xfconfd /usr/lib/xfce4/xfconf/xfconfd /usr/libexec/xfce4/xfconf/xfconfd /usr/lib/x86_64-linux-gnu/xfce4/xfconf/xfconfd; do\n")
                append("        if [ -x \"\$_xf\" ]; then XFCONFD_BIN=\"\$_xf\"; break; fi\n")
                append("    done\n")
                append("fi\n")
                append("# Auto-disable XFCE xfwm4 compositing in xfwm4.xml BEFORE xfconfd/xfwm4 starts to prevent virpipe/Xtigervnc black-screen trap\n")
                append("_XFWM4_XML=\"/root/.config/xfce4/xfconf/xfce-perchannel-xml/xfwm4.xml\"\n")
                append("mkdir -p \"\$(dirname \"\$_XFWM4_XML\")\" 2>/dev/null || true\n")
                append("if [ -f \"\$_XFWM4_XML\" ]; then\n")
                append("    if grep -q 'name=\"use_compositing\"' \"\$_XFWM4_XML\" 2>/dev/null; then\n")
                append("        sed -i 's/name=\"use_compositing\" type=\"bool\" value=\"true\"/name=\"use_compositing\" type=\"bool\" value=\"false\"/g' \"\$_XFWM4_XML\" 2>/dev/null || true\n")
                append("    else\n")
                append("        sed -i 's|<property name=\"general\" type=\"empty\">|<property name=\"general\" type=\"empty\"><property name=\"use_compositing\" type=\"bool\" value=\"false\"/>|' \"\$_XFWM4_XML\" 2>/dev/null || true\n")
                append("    fi\n")
                append("else\n")
                append("    printf '<?xml version=\"1.0\" encoding=\"UTF-8\"?>\\n<channel name=\"xfwm4\" version=\"1.0\">\\n  <property name=\"general\" type=\"empty\">\\n    <property name=\"use_compositing\" type=\"bool\" value=\"false\"/>\\n  </property>\\n</channel>\\n' > \"\$_XFWM4_XML\" 2>/dev/null || true\n")
                append("fi\n")
                append("_ensure_xfconfd() {\n")
                append("    if [ -n \"\${XFCONFD_PID:-}\" ] && kill -0 \"\$XFCONFD_PID\" 2>/dev/null; then return 0; fi\n")
                append("    if command -v xfconf-query >/dev/null 2>&1 && xfconf-query -l >/dev/null 2>&1; then return 0; fi\n")
                append("    if command -v pgrep >/dev/null 2>&1 && pgrep -x xfconfd >/dev/null 2>&1; then return 0; fi\n")
                append("    if [ -n \"\$XFCONFD_BIN\" ] && [ -x \"\$XFCONFD_BIN\" ]; then\n")
                append("        \"\$XFCONFD_BIN\" >/tmp/xfconfd.log 2>&1 &\n")
                append("        XFCONFD_PID=\$!\n")
                append("        _xfc_wait=0\n")
                append("        if command -v xfconf-query >/dev/null 2>&1; then\n")
                append("            while [ \"\$_xfc_wait\" -lt 16 ]; do\n")
                append("                kill -0 \"\$XFCONFD_PID\" 2>/dev/null || break\n")
                append("                xfconf-query -l >/dev/null 2>&1 && break\n")
                append("                sleep 0.12\n")
                append("                _xfc_wait=\$((_xfc_wait + 1))\n")
                append("            done\n")
                append("        else\n")
                append("            sleep 0.45\n")
                append("        fi\n")
                append("    fi\n")
                append("}\n")
                append("XFCONFD_PID=\"\"\n")
                append("_ensure_xfconfd\n")
                append("command -v xfconf-query >/dev/null 2>&1 && xfconf-query -c xfwm4 -p /general/use_compositing -n -t bool -s false >/dev/null 2>&1 || true\n")
                append("# Disable desktop/file-manager thumbnail requests so PRoot never spawns tumblerd\n")
                append("command -v xfconf-query >/dev/null 2>&1 && xfconf-query -c xfce4-desktop -p /desktop-icons/file-icons/show-thumbnails -n -t bool -s false >/dev/null 2>&1 || true\n")
                append("command -v xfconf-query >/dev/null 2>&1 && xfconf-query -c xfce4-desktop -p /desktop-icons/show-thumbnails -n -t bool -s false >/dev/null 2>&1 || true\n")
                append("command -v xfconf-query >/dev/null 2>&1 && xfconf-query -c thunar -p /misc-show-thumbnails -n -t bool -s false >/dev/null 2>&1 || true\n")
                append("command -v xfconf-query >/dev/null 2>&1 && xfconf-query -c thunar -p /misc-thumbnail-mode -n -t string -s THUMBNAIL_MODE_NEVER >/dev/null 2>&1 || true\n")
                append("command -v xfconf-query >/dev/null 2>&1 && xfconf-query -c thunar -p /misc-thumbnail-draw-frames -n -t bool -s false >/dev/null 2>&1 || true\n\n")
                append("if command -v xfwm4 >/dev/null 2>&1; then\n")
                append("    echo \"[SnapLinux] Starting XFCE4 components foreground-attached on DISPLAY=\$DISPLAY\"\n")
                append("    env -u MESA_LOADER_DRIVER_OVERRIDE -u GALLIUM_DRIVER -u TU_DEBUG GDK_GL=disable xfwm4 --compositor=off --replace >/tmp/xfwm4.log 2>&1 &\n")
                append("    WM_PID=\$!\n")
                append("    _wm_wait=0\n")
                append("    _wm_registered=0\n")
                append("    _wm_has_xprop=0\n")
                append("    if command -v xprop >/dev/null 2>&1; then\n")
                append("        _wm_has_xprop=1\n")
                append("        while [ \"\$_wm_wait\" -lt 24 ]; do\n")
                append("            if ! kill -0 \"\$WM_PID\" 2>/dev/null; then break; fi\n")
                append("            if xprop -root _NET_SUPPORTING_WM_CHECK 2>/dev/null | grep -q 'window id'; then\n")
                append("                _wm_registered=1\n")
                append("                break\n")
                append("            fi\n")
                append("            sleep 0.25\n")
                append("            _wm_wait=\$((_wm_wait + 1))\n")
                append("        done\n")
                append("    else\n")
                append("        sleep 1.0\n")
                append("    fi\n")
                append("    if ! kill -0 \"\$WM_PID\" 2>/dev/null; then\n")
                append("        echo \"[SnapLinux WARN] xfwm4 exited early; see /tmp/xfwm4.log:\"\n")
                append("        cat /tmp/xfwm4.log 2>/dev/null | head -n 20 || true\n")
                append("        if command -v openbox >/dev/null 2>&1; then\n")
                append("            echo \"[SnapLinux] Starting fallback window manager: openbox\"\n")
                append("            openbox --replace &\n")
                append("            WM_PID=\$!\n")
                append("            sleep 0.3\n")
                append("        fi\n")
                append("    elif [ \"\$_wm_has_xprop\" -eq 1 ] && [ \"\$_wm_registered\" -eq 0 ] && [ -s /tmp/xfwm4.log ]; then\n")
                append("        echo \"[SnapLinux WARN] xfwm4 still initializing _NET_SUPPORTING_WM_CHECK after 6s:\"\n")
                append("        cat /tmp/xfwm4.log 2>/dev/null | head -n 20 || true\n")
                append("    fi\n")
                append("    if command -v xfsettingsd >/dev/null 2>&1; then\n")
                append("        GDK_GL=disable xfsettingsd --sm-client-disable >/tmp/xfsettingsd.log 2>&1 &\n")
                append("        sleep 0.25\n")
                append("    fi\n")
                append("    if command -v thunar >/dev/null 2>&1; then\n")
                append("        GDK_GL=disable thunar --daemon >/dev/null 2>&1 &\n")
                append("        sleep 0.15\n")
                append("    fi\n")
                append("    _ensure_xfconfd\n")
                append("    PANEL_PID=\"\"\n")
                append("    if command -v xfce4-panel >/dev/null 2>&1; then\n")
                append("        GDK_GL=disable xfce4-panel --disable-wm-check --sm-client-disable >/tmp/xfce4-panel.log 2>&1 &\n")
                append("        PANEL_PID=\$!\n")
                append("    fi\n")
                append("    DESKTOP_PID=\"\"\n")
                append("    if command -v xfdesktop >/dev/null 2>&1; then\n")
                append("        GDK_GL=disable xfdesktop --disable-wm-check --sm-client-disable >/tmp/xfdesktop.log 2>&1 &\n")
                append("        DESKTOP_PID=\$!\n")
                append("    fi\n")
                append("    if command -v xfce4-notifyd >/dev/null 2>&1; then\n")
                append("        GDK_GL=disable xfce4-notifyd >/dev/null 2>&1 &\n")
                append("    fi\n")
                if (enableConkyHud) {
                    append("    if command -v conky >/dev/null 2>&1 && [ -f /root/.config/conky/conky.conf ]; then\n")
                    append("        conky -d -c /root/.config/conky/conky.conf >/dev/null 2>&1 &\n")
                    append("    fi\n")
                }
                append("    sleep 1.2\n")
                append("    if [ -n \"\$PANEL_PID\" ] && ! kill -0 \"\$PANEL_PID\" 2>/dev/null; then\n")
                append("        echo \"[SnapLinux WARN] xfce4-panel exited early; retrying with GDK_GL=disable:\"\n")
                append("        cat /tmp/xfce4-panel.log 2>/dev/null | head -n 20 || true\n")
                append("        _ensure_xfconfd\n")
                append("        GDK_GL=disable xfce4-panel --disable-wm-check --sm-client-disable >/tmp/xfce4-panel.log 2>&1 &\n")
                append("        PANEL_PID=\$!\n")
                append("    fi\n")
                append("    if [ -n \"\$DESKTOP_PID\" ] && ! kill -0 \"\$DESKTOP_PID\" 2>/dev/null; then\n")
                append("        echo \"[SnapLinux WARN] xfdesktop exited early; retrying with GDK_GL=disable:\"\n")
                append("        cat /tmp/xfdesktop.log 2>/dev/null | head -n 20 || true\n")
                append("        _ensure_xfconfd\n")
                append("        GDK_GL=disable xfdesktop --disable-wm-check --sm-client-disable >/tmp/xfdesktop.log 2>&1 &\n")
                append("        DESKTOP_PID=\$!\n")
                append("    fi\n")
                append("    if [ -s /tmp/xfdesktop.log ]; then\n")
                append("        _desk_errs=\"\$(grep -viE '\\*\\* message:|unable to migrate' /tmp/xfdesktop.log 2>/dev/null | grep -iE 'critical|error|failed|pixbuf|couldn.t|unable' | head -n 5 || true)\"\n")
                append("        [ -n \"\$_desk_errs\" ] && echo \"[SnapLinux WARN] xfdesktop diagnostics: \$_desk_errs\"\n")
                append("    fi\n")
                append("    if [ -s /tmp/xfce4-panel.log ]; then\n")
                append("        _panel_errs=\"\$(grep -viE '\\*\\* message:' /tmp/xfce4-panel.log 2>/dev/null | grep -iE 'critical|error|failed|pixbuf|couldn.t|unable' | head -n 5 || true)\"\n")
                append("        [ -n \"\$_panel_errs\" ] && echo \"[SnapLinux WARN] xfce4-panel diagnostics: \$_panel_errs\"\n")
                append("    fi\n")
                append("    WM_ALIVE=0\n")
                append("    PANEL_ALIVE=0\n")
                append("    if kill -0 \"\$WM_PID\" 2>/dev/null; then WM_ALIVE=1; fi\n")
                append("    if [ -n \"\$PANEL_PID\" ] && kill -0 \"\$PANEL_PID\" 2>/dev/null; then PANEL_ALIVE=1; fi\n")
                append("    if [ \"\$WM_ALIVE\" -eq 0 ] && [ \"\$PANEL_ALIVE\" -eq 0 ]; then\n")
                append("        echo \"[SnapLinux ERROR] XFCE components failed to stay attached to \$DISPLAY\"\n")
                append("        exit 1\n")
                append("    fi\n")
                append("    # Keep session alive in foreground with crash-loop-capped auto-respawn (max 3 restarts, 5s cooldown, clean teardown order)\n")
                append("    _SNAP_STOPPING=0\n")
                append("    trap '_SNAP_STOPPING=1; kill \"\$DESKTOP_PID\" \"\$PANEL_PID\" \"\$WM_PID\" 2>/dev/null || true; pkill -x xfce4-notifyd 2>/dev/null || true; pkill -x conky 2>/dev/null || true; pkill -x xfsettingsd 2>/dev/null || true; sleep 0.25; kill \"\$XFCONFD_PID\" 2>/dev/null || true; sleep 0.1; kill \"\${SESSION_DBUS_PID:-}\" \"\${SYS_DBUS_PID:-}\" \"\${XORG_VNC_PID:-}\" 2>/dev/null || true; rm -f /tmp/xorg-vnc.pid /tmp/.X11-unix/X$displayNumber /tmp/.X$displayNumber-lock /run/dbus/system_bus_socket /tmp/runtime-root/bus 2>/dev/null || true; exit 0' INT TERM HUP EXIT\n")
                append("    _wm_respawns=0\n")
                append("    _panel_respawns=0\n")
                append("    _desktop_respawns=0\n")
                append("    _panel_last_ts=0\n")
                append("    _desktop_last_ts=0\n")
                append("    while [ \"\$_SNAP_STOPPING\" -eq 0 ] && { kill -0 \"\$WM_PID\" 2>/dev/null || { [ -n \"\$PANEL_PID\" ] && kill -0 \"\$PANEL_PID\" 2>/dev/null; }; }; do\n")
                append("        sleep 2\n")
                append("        [ \"\$_SNAP_STOPPING\" -ne 0 ] && break\n")
                append("        if [ -n \"\${XORG_VNC_PID:-}\" ] && ! kill -0 \"\$XORG_VNC_PID\" 2>/dev/null; then break; fi\n")
                append("        if [ -n \"\${SESSION_DBUS_PID:-}\" ] && ! kill -0 \"\$SESSION_DBUS_PID\" 2>/dev/null; then break; fi\n")
                append("        _now_ts=\$(date +%s 2>/dev/null || echo 0)\n")
                append("        if ! kill -0 \"\$WM_PID\" 2>/dev/null && [ -n \"\$PANEL_PID\" ] && kill -0 \"\$PANEL_PID\" 2>/dev/null && [ \"\$_wm_respawns\" -lt 3 ]; then\n")
                append("            _wm_respawns=\$((_wm_respawns + 1))\n")
                append("            echo \"[SnapLinux WARN] xfwm4 stopped — respawning (#\$_wm_respawns/3)\"\n")
                append("            _ensure_xfconfd\n")
                append("            env -u MESA_LOADER_DRIVER_OVERRIDE -u GALLIUM_DRIVER -u TU_DEBUG GDK_GL=disable xfwm4 --compositor=off --replace >>/tmp/xfwm4.log 2>&1 &\n")
                append("            WM_PID=\$!\n")
                append("        fi\n")
                append("        if kill -0 \"\$WM_PID\" 2>/dev/null; then\n")
                append("            if [ -n \"\$PANEL_PID\" ] && ! kill -0 \"\$PANEL_PID\" 2>/dev/null && [ \"\$_panel_respawns\" -lt 3 ] && [ \$((_now_ts - _panel_last_ts)) -ge 5 ]; then\n")
                append("                _panel_respawns=\$((_panel_respawns + 1))\n")
                append("                _panel_last_ts=\$_now_ts\n")
                append("                echo \"[SnapLinux WARN] xfce4-panel stopped — respawning (#\$_panel_respawns/3)\"\n")
                append("                _ensure_xfconfd\n")
                append("                GDK_GL=disable xfce4-panel --disable-wm-check --sm-client-disable >>/tmp/xfce4-panel.log 2>&1 &\n")
                append("                PANEL_PID=\$!\n")
                append("            fi\n")
                append("            if [ -n \"\$DESKTOP_PID\" ] && ! kill -0 \"\$DESKTOP_PID\" 2>/dev/null && [ \"\$_desktop_respawns\" -lt 3 ] && [ \$((_now_ts - _desktop_last_ts)) -ge 5 ]; then\n")
                append("                _desktop_respawns=\$((_desktop_respawns + 1))\n")
                append("                _desktop_last_ts=\$_now_ts\n")
                append("                echo \"[SnapLinux WARN] xfdesktop stopped — respawning (#\$_desktop_respawns/3)\"\n")
                append("                _ensure_xfconfd\n")
                append("                GDK_GL=disable xfdesktop --disable-wm-check --sm-client-disable >>/tmp/xfdesktop.log 2>&1 &\n")
                append("                DESKTOP_PID=\$!\n")
                append("            fi\n")
                append("        fi\n")
                append("    done\n")
                append("    echo \"[SnapLinux] XFCE4 session ended on \$DISPLAY\"\n")
                append("    exit 0\n")
                append("else\n")
                append("    exec startxfce4\n")
                append("fi\n")
            }
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 -> buildString {
                append("export XDG_CONFIG_HOME=\"/root/.config\"\n")
                append("export XDG_CONFIG_DIRS=\"/etc/xdg\"\n")
                append("export XDG_MENU_PREFIX=\"lxqt-\"\n")
                append("export LXQT_SESSION_CONFIG=\"session\"\n")
                append("pkill -x picom 2>/dev/null || true\n")
                append("pkill -x compton 2>/dev/null || true\n")
                append("_lxqt_fallback() {\n")
                append("    if command -v openbox >/dev/null 2>&1; then\n")
                append("        openbox --replace >/tmp/lxqt_wm.log 2>&1 &\n")
                append("        WM_PID=\$!\n")
                append("        sleep 0.4\n")
                append("        if command -v lxqt-panel >/dev/null 2>&1; then\n")
                append("            lxqt-panel >/tmp/lxqt_panel.log 2>&1 &\n")
                append("        fi\n")
                append("        if command -v pcmanfm-qt >/dev/null 2>&1; then\n")
                append("            pcmanfm-qt --desktop --profile=lxqt >/tmp/lxqt_desktop.log 2>&1 &\n")
                append("        fi\n")
                append("        wait \"\$WM_PID\"\n")
                append("    elif command -v xterm >/dev/null 2>&1; then\n")
                append("        exec xterm\n")
                append("    fi\n")
                append("}\n")
                append("if command -v startlxqt >/dev/null 2>&1; then\n")
                append("    _lxqt_t0=\$(date +%s 2>/dev/null || echo 0)\n")
                append("    startlxqt\n")
                append("    _lxqt_rc=\$?\n")
                append("    _lxqt_t1=\$(date +%s 2>/dev/null || echo 0)\n")
                append("    if [ \"\$_lxqt_rc\" -ne 0 ] || [ \$((_lxqt_t1 - _lxqt_t0)) -lt 5 ]; then\n")
                append("        echo \"[SnapLinux] startlxqt exited early (rc=\$_lxqt_rc); falling back to Openbox + LXQt panel\"\n")
                append("        _lxqt_fallback\n")
                append("    fi\n")
                append("else\n")
                append("    _lxqt_fallback\n")
                append("fi\n")
            }
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28 -> buildString {
                append("export XDG_CONFIG_DIRS=\"/etc/xdg\"\n")
                append("if command -v gsettings >/dev/null 2>&1; then\n")
                append("    gsettings set org.mate.Marco.general compositing-manager false 2>/dev/null || true\n")
                append("fi\n")
                append("_mate_fallback() {\n")
                append("    if command -v marco >/dev/null 2>&1; then\n")
                append("        marco --no-composite --replace >/tmp/mate_wm.log 2>&1 &\n")
                append("        WM_PID=\$!\n")
                append("        sleep 0.4\n")
                append("        if command -v mate-panel >/dev/null 2>&1; then\n")
                append("            mate-panel >/tmp/mate_panel.log 2>&1 &\n")
                append("        fi\n")
                append("        if command -v caja >/dev/null 2>&1; then\n")
                append("            caja --no-default-window --force-desktop >/tmp/mate_caja.log 2>&1 &\n")
                append("        fi\n")
                append("        wait \"\$WM_PID\"\n")
                append("    elif command -v xterm >/dev/null 2>&1; then\n")
                append("        exec xterm\n")
                append("    fi\n")
                append("}\n")
                append("if command -v mate-session >/dev/null 2>&1; then\n")
                append("    _mate_t0=\$(date +%s 2>/dev/null || echo 0)\n")
                append("    mate-session\n")
                append("    _mate_rc=\$?\n")
                append("    _mate_t1=\$(date +%s 2>/dev/null || echo 0)\n")
                append("    if [ \"\$_mate_rc\" -ne 0 ] || [ \$((_mate_t1 - _mate_t0)) -lt 5 ]; then\n")
                append("        echo \"[SnapLinux] mate-session exited early (rc=\$_mate_rc); falling back to Marco + MATE panel\"\n")
                append("        _mate_fallback\n")
                append("    fi\n")
                append("else\n")
                append("    _mate_fallback\n")
                append("fi\n")
            }
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA -> buildString {
                append("export XDG_CONFIG_DIRS=\"/etc/xdg\"\n")
                append("export KWIN_COMPOSE=\"N\"\n")
                append("export KWIN_X11_NO_SYNC_TO_VBLANK=\"1\"\n")
                append("export KWIN_X11_REFRESH_RATE=\"\${KWIN_X11_REFRESH_RATE:-0}\"\n")
                if (config?.safeModeForced == true) {
                    append("export QMLSCENE_DEVICE=\"softwarecontext\"\n")
                    append("export QT_QUICK_BACKEND=\"software\"\n")
                }
                append("export KDE_FULL_SESSION=\"true\"\n")
                append("if command -v plasmashell >/dev/null 2>&1 && plasmashell --version 2>/dev/null | grep -Eq '(^|[[:space:]])6\\.'; then\n")
                append("    export KDE_SESSION_VERSION=\"6\"\n")
                append("else\n")
                append("    export KDE_SESSION_VERSION=\"5\"\n")
                append("fi\n")
                append("if command -v startplasma-x11 >/dev/null 2>&1; then\n")
                append("    exec startplasma-x11\n")
                append("elif command -v kwin_x11 >/dev/null 2>&1; then\n")
                append("    exec kwin_x11\n")
                append("else\n")
                append("    exec konsole\n")
                append("fi\n")
            }
            SnapLinuxContainerEngine.DesktopGuiProfile.TILING_WM -> buildString {
                append("if command -v i3 >/dev/null 2>&1; then\n")
                append("    exec i3\n")
                append("elif command -v openbox-session >/dev/null 2>&1; then\n")
                append("    exec openbox-session\n")
                append("elif command -v openbox >/dev/null 2>&1; then\n")
                append("    exec openbox\n")
                append("elif command -v fluxbox >/dev/null 2>&1; then\n")
                append("    exec fluxbox\n")
                append("else\n")
                append("    exec xterm\n")
                append("fi\n")
            }
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY -> buildString {
                append("if command -v xfce4-terminal >/dev/null 2>&1; then\n")
                append("    exec xfce4-terminal\n")
                append("elif command -v xterm >/dev/null 2>&1; then\n")
                append("    exec xterm\n")
                append("else\n")
                append("    exec /bin/sh\n")
                append("fi\n")
            }
        }

        val script = buildString {
            append("#!/bin/sh\n")
            append("# Auto-generated by SnapVM Studio — SnapLinux X11 Desktop Session Launcher\n")
            append("set +e\n\n")
            append("export PATH=\"/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:\${PATH:-}\"\n")
            append("export DISPLAY=\"$resolvedDisplay\"\n")
            if (pulseEnabled) {
                append("export PULSE_SERVER=\"tcp:$pulseServerEndpoint\"\n")
            } else {
                append("unset PULSE_SERVER\n")
            }
            append("export HOME=\"/root\"\n")
            append("export USER=\"root\"\n")
            append("export LANG=\"C.UTF-8\"\n")
            append("export LC_ALL=\"C.UTF-8\"\n")
            append("export TMPDIR=\"/tmp\"\n")
            append("export TZ=\"$safeTz\"\n")
            append("export XDG_RUNTIME_DIR=\"/tmp/runtime-root\"\n")
            append("export DBUS_FATAL_WARNINGS=\"0\"\n")
            append("export DBUS_VERBOSE=\"0\"\n")
            append("export GTK_USE_PORTAL=\"0\"\n")
            append("export GSETTINGS_BACKEND=\"keyfile\"\n")
            append("export GDK_DISABLE_SHM=\"$disableShmFlag\"\n")
            append("export GIO_USE_PORTAL=\"0\"\n")
            append("export GVFS_DISABLE_FUSE=\"1\"\n")
            append("export GIO_USE_VOLUME_MONITOR=\"unix\"\n")
            append("export GIO_USE_VFS=\"local\"\n")
            append("export GVFS_REMOTE_VOLUME_MONITOR_IGNORE=\"1\"\n")
            append("export XDG_DESKTOP_PORTAL_DIR=\"/dev/null\"\n")
            append("export XDG_DATA_HOME=\"/root/.local/share\"\n")
            append("export XDG_DATA_DIRS=\"/root/.local/share:/usr/local/share:/usr/share\"\n")
            append("export XDG_CONFIG_HOME=\"/root/.config\"\n")
            append("export XDG_CONFIG_DIRS=\"/etc/xdg\"\n")
            append("export XDG_CACHE_HOME=\"/root/.cache\"\n")
            append("export PORTAL_FUSE_DISABLED=\"1\"\n")
            append("export XDG_CURRENT_DESKTOP=\"$xdgDesktop\"\n")
            append("export GTK_THEME=\"${SnapOsThemeAndBrandingEngine.LINUX_THEME_NAME}\"\n")
            append("export GTK_CSD=\"0\"\n")
            append("export GDK_BACKEND=\"x11\"\n")
            append("export GDK_CORE_DEVICE_EVENTS=\"1\"\n")
            append("export GDK_SCALE=\"$intScale\"\n")
            append("export GDK_DPI_SCALE=\"$invDpiScale\"\n")
            append("export NO_AT_BRIDGE=\"1\"\n")
            append("export QT_QPA_PLATFORM=\"xcb\"\n")
            append("export QT_XKB_CONFIG_ROOT=\"/usr/share/X11/xkb\"\n")
            append("export XKB_CONFIG_ROOT=\"/usr/share/X11/xkb\"\n")
            append("export QT_SCALE_FACTOR=\"$qtScale\"\n")
            append("export QT_AUTO_SCREEN_SCALE_FACTOR=\"0\"\n")
            append("export QT_X11_NO_MITSHM=\"$disableShmFlag\"\n")
            append("export QT_XCB_NO_XI2=\"1\"\n")
            append("export SDL_VIDEODRIVER=\"x11\"\n")
            append("export MOZ_ENABLE_WAYLAND=\"0\"\n")
            append("export MOZ_SHM_NO_SEALS=\"1\"\n")
            append("export MOZ_DISABLE_CONTENT_SANDBOX=\"1\"\n")
            append("export MOZ_DISABLE_GPU_SANDBOX=\"1\"\n")
            append("export MOZ_DISABLE_RDD_SANDBOX=\"1\"\n")
            append("export MOZ_DISABLE_GMP_SANDBOX=\"1\"\n")
            append("export MOZ_DISABLE_NPAPI_SANDBOX=\"1\"\n")
            append("export MOZ_DISABLE_SOCKET_PROCESS_SANDBOX=\"1\"\n")
            append("export MOZ_DISABLE_UTILITY_SANDBOX=\"1\"\n")
            append("export MOZ_FAKE_NO_SANDBOX=\"1\"\n")
            append("export MOZ_X11_EGL=\"0\"\n")
            append("export MOZ_WEBRENDER=\"0\"\n")
            append("export MOZ_ACCELERATED=\"0\"\n")
            append("export MOZ_DISABLE_GPU=\"1\"\n")
            append("export MOZ_CRASHREPORTER_DISABLE=\"1\"\n")
            append("export MOZ_USE_XINPUT2=\"0\"\n")
            append("export MOZ_GTK_TITLEBAR_DECORATION=\"system\"\n")
            append("export ELECTRON_DISABLE_SANDBOX=\"1\"\n")
            append("export XCURSOR_THEME=\"SnapOS-Cursor\"\n")
            append("export XCURSOR_SIZE=\"$cursorSize\"\n")
            append("export XFT_DPI=\"$safeDpi\"\n")
            append("unset SESSION_MANAGER\n")
            append("unset XAUTHORITY\n")
            append("if [ -n \"\${LD_LIBRARY_PATH:-}\" ]; then\n")
            append("    _snap_clean_ld=\"\"\n")
            append("    _snap_old_ifs=\"\$IFS\"\n")
            append("    IFS=\":\"\n")
            append("    for _ld in \$LD_LIBRARY_PATH; do\n")
            append("        case \"\$_ld\" in\n")
            append("            (\"\"|*bionic*|*/jniLibs*|/system/*|/vendor/*|/apex/*|/data/data/com.termux/*|/data/user/0/*) ;;\n")
            append("            (*) _snap_clean_ld=\"\${_snap_clean_ld:+\${_snap_clean_ld}:}\${_ld}\" ;;\n")
            append("        esac\n")
            append("    done\n")
            append("    IFS=\"\$_snap_old_ifs\"\n")
            append("    if [ -n \"\$_snap_clean_ld\" ]; then\n")
            append("        export LD_LIBRARY_PATH=\"\$_snap_clean_ld\"\n")
            append("    else\n")
            append("        unset LD_LIBRARY_PATH\n")
            append("    fi\n")
            append("fi\n")
            append(gpuExports)
            append("\n")
            append("rm -rf /tmp/.ICE-unix /tmp/dbus-* /root/.Xauthority /tmp/runtime-root/doc 2>/dev/null || true\n")
            append("mkdir -p /tmp/runtime-root /dev/shm /tmp/.X11-unix /root/Desktop /root/SnapShared /root/.config /root/.config/autostart /root/.cache 2>/dev/null || true\n")
            append("chmod 1777 /tmp /var/tmp /dev/shm 2>/dev/null || true\n")
            append("chmod 0700 /tmp/runtime-root 2>/dev/null || true\n")
            append("mkdir -p /root/.config/xfce4 /root/.local/share/xfce4/helpers\n")
            append("printf '[Default]\\nWebBrowser=custom-WebBrowser\\n' > /root/.config/xfce4/helpers.rc\n")
            append("cat > /root/.local/share/xfce4/helpers/custom-WebBrowser.desktop <<'SNAPWEB'\n")
            append("[Desktop Entry]\n")
            append("Version=1.0\n")
            append("Icon=web-browser\n")
            append("Type=X-XFCE-Helper\n")
            append("Name=SnapOS Web Browser\n")
            append("StartupNotify=false\n")
            append("X-XFCE-Binaries=firefox;\n")
            append("X-XFCE-Category=WebBrowser\n")
            append("X-XFCE-Commands=/usr/local/bin/firefox\n")
            append("X-XFCE-CommandsWithParameter=/usr/local/bin/firefox \"%s\"\n")
            append("SNAPWEB\n")
            append("chmod 0755 /root/Desktop/*.desktop /usr/share/applications/*.desktop /root/.config/xfce4/panel/launcher-*/*.desktop /root/.local/share/xfce4/helpers/*.desktop 2>/dev/null || true\n")
            append("[ -f /usr/share/dbus-1/services/org.freedesktop.thumbnails.Thumbnailer1.service ] && mv -f /usr/share/dbus-1/services/org.freedesktop.thumbnails.Thumbnailer1.service /usr/share/dbus-1/services/org.freedesktop.thumbnails.Thumbnailer1.service.snapvm-disabled 2>/dev/null || true\n")
            append("for _p in org.freedesktop.portal.Documents org.freedesktop.portal.Desktop org.freedesktop.impl.portal.desktop.gtk org.a11y.Bus org.freedesktop.thumbnails.Thumbnailer1 org.freedesktop.thumbnails.Cache1 org.freedesktop.thumbnails.Manager1 org.xfce.Tumbler.Thumbnailer1 org.xfce.Tumbler.Cache1 org.xfce.Tumbler.Manager1 org.freedesktop.PackageKit; do\n")
            append("    [ -f \"/usr/share/dbus-1/services/\${_p}.service\" ] && mv -f \"/usr/share/dbus-1/services/\${_p}.service\" \"/usr/share/dbus-1/services/\${_p}.service.snapvm-disabled\" 2>/dev/null || true\n")
            append("    [ -f \"/usr/local/share/dbus-1/services/\${_p}.service\" ] && mv -f \"/usr/local/share/dbus-1/services/\${_p}.service\" \"/usr/local/share/dbus-1/services/\${_p}.service.snapvm-disabled\" 2>/dev/null || true\n")
            append("    rm -f \"/root/.local/share/dbus-1/services/\${_p}.service\" 2>/dev/null || true\n")
            append("done\n")
            append("for _svc in /usr/share/dbus-1/services/*.service; do\n")
            append("    [ -f \"\$_svc\" ] || continue\n")
            append("    if grep -q 'org\\.freedesktop\\.thumbnails\\.' \"\$_svc\" 2>/dev/null; then\n")
            append("        mv -f \"\$_svc\" \"\${_svc}.snapvm-disabled\" 2>/dev/null || true\n")
            append("    fi\n")
            append("done\n")
            append("# Fast self-heal for Debian 13 (trixie) gdk-pixbuf SVG/PNG loader cache & SnapOS-Icons cache\n")
            append("_need_pixbuf_cache=0\n")
            append("_pixbuf_cache=\"\$(ls /usr/lib/*/gdk-pixbuf-2.0/2.10.0/loaders.cache /usr/lib/gdk-pixbuf-2.0/2.10.0/loaders.cache 2>/dev/null | head -n 1)\"\n")
            append("if [ -z \"\$_pixbuf_cache\" ] || ! grep -qi 'svg' \"\$_pixbuf_cache\" 2>/dev/null; then _need_pixbuf_cache=1; fi\n")
            append("if [ \"\$_need_pixbuf_cache\" -eq 1 ]; then\n")
            append("    if command -v gdk-pixbuf-query-loaders >/dev/null 2>&1; then gdk-pixbuf-query-loaders --update-cache >/dev/null 2>&1 || true; fi\n")
            append("    for _pbl in /usr/lib/*/gdk-pixbuf-2.0/gdk-pixbuf-query-loaders; do\n")
            append("        [ -x \"\$_pbl\" ] && \"\$_pbl\" --update-cache >/dev/null 2>&1 || true\n")
            append("    done\n")
            append("    chmod 0644 /usr/lib/*/gdk-pixbuf-2.0/2.10.0/loaders.cache /usr/lib/gdk-pixbuf-2.0/2.10.0/loaders.cache 2>/dev/null || true\n")
            append("fi\n")
            append("if [ -d /usr/share/icons/SnapOS-Icons ]; then\n")
            append("    if [ ! -f /usr/share/icons/SnapOS-Icons/icon-theme.cache ] || [ /usr/share/icons/SnapOS-Icons/index.theme -nt /usr/share/icons/SnapOS-Icons/icon-theme.cache ]; then\n")
            append("        if command -v gtk-update-icon-cache >/dev/null 2>&1; then\n")
            append("            gtk-update-icon-cache -f -t /usr/share/icons/SnapOS-Icons >/dev/null 2>&1 || rm -f /usr/share/icons/SnapOS-Icons/icon-theme.cache 2>/dev/null || true\n")
            append("        else\n")
            append("            rm -f /usr/share/icons/SnapOS-Icons/icon-theme.cache 2>/dev/null || true\n")
            append("        fi\n")
            append("    fi\n")
            append("fi\n")
            append("mkdir -p /etc/dbus-1/session.d /usr/share/dbus-1/session.d 2>/dev/null || true\n")
            append("cat > /etc/dbus-1/session.d/99-snapvm-timeout.conf <<'SNAPDBUSTIMEOUT'\n")
            append("<!DOCTYPE busconfig PUBLIC \"-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN\"\n")
            append(" \"http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd\">\n")
            append("<busconfig>\n")
            append("  <limit name=\"service_start_timeout\">3000</limit>\n")
            append("</busconfig>\n")
            append("SNAPDBUSTIMEOUT\n")
            append("cp -f /etc/dbus-1/session.d/99-snapvm-timeout.conf /usr/share/dbus-1/session.d/99-snapvm-timeout.conf 2>/dev/null || true\n")
            append("mkdir -p /root/.config/autostart 2>/dev/null || true\n")
            append("for _auto in light-locker.desktop xfce4-power-manager.desktop xscreensaver.desktop xiccd.desktop; do\n")
            append("    printf '[Desktop Entry]\\nHidden=true\\n' > \"/root/.config/autostart/\${_auto}\" 2>/dev/null || true\n")
            append("done\n\n")
            append("SESSION_DBUS_PID=\"\"\n")
            append("if [ \"\${1:-}\" != \"--in-dbus\" ] && command -v dbus-run-session >/dev/null 2>&1; then\n")
            append("    unset DBUS_SESSION_BUS_ADDRESS\n")
            append("    rm -rf /tmp/runtime-root/bus 2>/dev/null || true\n")
            append("    mkdir -p /tmp/runtime-root 2>/dev/null || true\n")
            append("    chmod 0700 /tmp/runtime-root 2>/dev/null || true\n")
            append("    exec env DISPLAY=\"$resolvedDisplay\" dbus-run-session -- /bin/sh $DESKTOP_SESSION_SCRIPT_GUEST_PATH --in-dbus\n")
            append("elif [ -z \"\${DBUS_SESSION_BUS_ADDRESS:-}\" ] && command -v dbus-daemon >/dev/null 2>&1; then\n")
            append("    rm -f /tmp/runtime-root/bus 2>/dev/null || true\n")
            append("    mkdir -p /tmp/runtime-root 2>/dev/null || true\n")
            append("    chmod 0700 /tmp/runtime-root 2>/dev/null || true\n")
            append("    dbus-daemon --session --address=\"unix:path=/tmp/runtime-root/bus\" --nofork --nopidfile >/dev/null 2>&1 &\n")
            append("    SESSION_DBUS_PID=\$!\n")
            append("    _sess_dbus_wait=0\n")
            append("    while [ \"\$_sess_dbus_wait\" -lt 20 ]; do\n")
            append("        [ -S /tmp/runtime-root/bus ] && break\n")
            append("        kill -0 \"\$SESSION_DBUS_PID\" 2>/dev/null || break\n")
            append("        sleep 0.05\n")
            append("        _sess_dbus_wait=\$((_sess_dbus_wait + 1))\n")
            append("    done\n")
            append("    if [ -S /tmp/runtime-root/bus ]; then\n")
            append("        export DBUS_SESSION_BUS_ADDRESS=\"unix:path=/tmp/runtime-root/bus\"\n")
            append("    fi\n")
            append("fi\n\n")
            append("if [ -f /etc/profile.d/snapvm_hidpi.sh ]; then\n")
            append("    _SAVED_DBUS_ADDR=\"\${DBUS_SESSION_BUS_ADDRESS:-}\"\n")
            append("    . /etc/profile.d/snapvm_hidpi.sh\n")
            append("    export DISPLAY=\"$resolvedDisplay\"\n")
            append("    export TZ=\"$safeTz\"\n")
            append("    export GDK_SCALE=\"$intScale\"\n")
            append("    export GDK_DPI_SCALE=\"$invDpiScale\"\n")
            append("    export XFT_DPI=\"$safeDpi\"\n")
            append("    [ -n \"\$_SAVED_DBUS_ADDR\" ] && export DBUS_SESSION_BUS_ADDRESS=\"\$_SAVED_DBUS_ADDR\"\n")
            append("fi\n")
            append("mkdir -p /run/dbus /var/run/dbus 2>/dev/null || true\n")
            append("chmod 0755 /run/dbus /var/run/dbus 2>/dev/null || true\n")
            append("SYS_DBUS_PID=\"\"\n")
            append("if command -v dbus-daemon >/dev/null 2>&1; then\n")
            append("    rm -f /run/dbus/system_bus_socket 2>/dev/null || true\n")
            append("    cat > /tmp/snapvm-system-dbus.conf <<'SNAPDBUS'\n")
            append("<!DOCTYPE busconfig PUBLIC \"-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN\"\n")
            append(" \"http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd\">\n")
            append("<busconfig>\n")
            append("  <type>system</type>\n")
            append("  <listen>unix:path=/run/dbus/system_bus_socket</listen>\n")
            append("  <auth>EXTERNAL</auth>\n")
            append("  <auth>DBUS_COOKIE_SHA1</auth>\n")
            append("  <auth>ANONYMOUS</auth>\n")
            append("  <allow_anonymous/>\n")
            append("  <policy context=\"default\">\n")
            append("    <allow send_destination=\"*\" eavesdrop=\"true\"/>\n")
            append("    <allow eavesdrop=\"true\"/>\n")
            append("    <allow own=\"*\"/>\n")
            append("    <allow user=\"*\"/>\n")
            append("  </policy>\n")
            append("  <limit name=\"service_start_timeout\">3000</limit>\n")
            append("</busconfig>\n")
            append("SNAPDBUS\n")
            append("    dbus-daemon --config-file=/tmp/snapvm-system-dbus.conf --nofork --nopidfile >/dev/null 2>&1 &\n")
            append("    SYS_DBUS_PID=\$!\n")
            append("    trap '[ -n \"\${XORG_VNC_PID:-}\" ] && kill \"\$XORG_VNC_PID\" 2>/dev/null || true; [ -n \"\${SYS_DBUS_PID:-}\" ] && kill \"\$SYS_DBUS_PID\" 2>/dev/null || true; [ -n \"\${SESSION_DBUS_PID:-}\" ] && kill \"\$SESSION_DBUS_PID\" 2>/dev/null || true; rm -f /tmp/xorg-vnc.pid /tmp/.X11-unix/X$displayNumber /tmp/.X$displayNumber-lock /run/dbus/system_bus_socket /tmp/runtime-root/bus 2>/dev/null || true' EXIT INT TERM\n")
            append("    _sys_dbus_wait=0\n")
            append("    while [ \"\$_sys_dbus_wait\" -lt 20 ]; do\n")
            append("        [ -S /run/dbus/system_bus_socket ] && break\n")
            append("        kill -0 \"\$SYS_DBUS_PID\" 2>/dev/null || break\n")
            append("        sleep 0.05\n")
            append("        _sys_dbus_wait=\$((_sys_dbus_wait + 1))\n")
            append("    done\n")
            append("fi\n")
            append("if [ -S /run/dbus/system_bus_socket ]; then\n")
            append("    chmod 0666 /run/dbus/system_bus_socket 2>/dev/null || true\n")
            append("    if [ ! -e /var/run/dbus/system_bus_socket ]; then\n")
            append("        ln -sf /run/dbus/system_bus_socket /var/run/dbus/system_bus_socket 2>/dev/null || true\n")
            append("    fi\n")
            append("    export DBUS_SYSTEM_BUS_ADDRESS=\"unix:path=/run/dbus/system_bus_socket\"\n")
            append("    mkdir -p /var/run/snap-svc 2>/dev/null || true\n")
            append("    [ -n \"\${SYS_DBUS_PID:-}\" ] && echo \"\$SYS_DBUS_PID\" > /var/run/snap-svc/dbus.pid 2>/dev/null || true\n")
            append("elif [ -n \"\${DBUS_SESSION_BUS_ADDRESS:-}\" ]; then\n")
            append("    export DBUS_SYSTEM_BUS_ADDRESS=\"\$DBUS_SESSION_BUS_ADDRESS\"\n")
            append("fi\n")
            append("if [ -x /usr/local/bin/snap-svc ]; then\n")
            append("    /usr/local/bin/snap-svc start clipboard-sync >/dev/null 2>&1 || true\n")
            if (pulseEnabled) {
                append("    /usr/local/bin/snap-svc start pulseaudio-bridge >/dev/null 2>&1 || true\n")
            }
            append("fi\n")
            if (useNativeXorgVnc) {
                append("XORG_VNC_PID=\"\"\n")
                append("XORG_BIN=\"\$(command -v Xtigervnc 2>/dev/null || command -v Xvnc 2>/dev/null || true)\"\n")
                append("if [ -z \"\$XORG_BIN\" ] || [ ! -x \"\$XORG_BIN\" ]; then\n")
                append("    echo \"[XORG-NATIVE ERROR] Neither Xtigervnc nor Xvnc is installed in guest rootfs.\"\n")
                append("    exit 1\n")
                append("fi\n")
                append("rm -f /tmp/xorg-vnc.pid /tmp/.X$displayNumber-lock /tmp/.X11-unix/X$displayNumber 2>/dev/null || true\n")
                append("mkdir -p /tmp/.X11-unix 2>/dev/null || true\n")
                append("chmod 1777 /tmp /tmp/.X11-unix 2>/dev/null || true\n")
                append("echo \"[XORG-NATIVE] Launching real upstream X.Org (\$XORG_BIN :$displayNumber, RFB 127.0.0.1:$vncPort, ${safeW}x${safeH} @ ${safeDpi} DPI)...\"\n")
                append("\"\$XORG_BIN\" :$displayNumber -rfbport $vncPort -localhost -SecurityTypes None -geometry ${safeW}x${safeH} -dpi $safeDpi -depth 24 -AlwaysShared -AcceptSetDesktopSize=1 -pn -nolisten tcp -noreset >/tmp/xorg-vnc.log 2>&1 &\n")
                append("XORG_VNC_PID=\$!\n")
                append("echo \"\$XORG_VNC_PID\" > /tmp/xorg-vnc.pid 2>/dev/null || true\n")
                append("sleep 0.35\n")
                append("if ! kill -0 \"\$XORG_VNC_PID\" 2>/dev/null; then\n")
                append("    echo \"[XORG-NATIVE WARN] Retrying X.Org with compatibility flags; initial log:\"\n")
                append("    cat /tmp/xorg-vnc.log 2>/dev/null | head -n 12 || true\n")
                append("    rm -f /tmp/xorg-vnc.pid /tmp/.X$displayNumber-lock /tmp/.X11-unix/X$displayNumber 2>/dev/null || true\n")
                append("    \"\$XORG_BIN\" :$displayNumber -rfbport $vncPort -localhost -SecurityTypes None -geometry ${safeW}x${safeH} -depth 24 -AlwaysShared -nolisten tcp >/tmp/xorg-vnc.log 2>&1 &\n")
                append("    XORG_VNC_PID=\$!\n")
                append("    echo \"\$XORG_VNC_PID\" > /tmp/xorg-vnc.pid 2>/dev/null || true\n")
                append("fi\n")
                append("_xorg_wait=0\n")
                append("while [ \"\$_xorg_wait\" -lt 30 ]; do\n")
                append("    if [ -S /tmp/.X11-unix/X$displayNumber ]; then break; fi\n")
                append("    if ! kill -0 \"\$XORG_VNC_PID\" 2>/dev/null; then break; fi\n")
                append("    sleep 0.2\n")
                append("    _xorg_wait=\$((_xorg_wait + 1))\n")
                append("done\n")
                append("if ! kill -0 \"\$XORG_VNC_PID\" 2>/dev/null || [ ! -S /tmp/.X11-unix/X$displayNumber ]; then\n")
                append("    echo \"[XORG-NATIVE ERROR] Upstream X.Org failed to initialize DISPLAY=:$displayNumber:\"\n")
                append("    cat /tmp/xorg-vnc.log 2>/dev/null | head -n 20 || true\n")
                append("    exit 1\n")
                append("fi\n")
                append("echo \"[XORG-NATIVE] X.Org Server online (PID=\$XORG_VNC_PID, DISPLAY=:$displayNumber, RFB=127.0.0.1:$vncPort)\"\n")
            }
            append("if [ -f /root/.Xresources ] && command -v xrdb >/dev/null 2>&1; then\n")
            append("    xrdb -merge /root/.Xresources 2>/dev/null || true\n")
            append("fi\n")
            append("if command -v gio >/dev/null 2>&1; then\n")
            append("    for f in /root/Desktop/*.desktop; do\n")
            append("        if [ -f \"\$f\" ]; then\n")
            append("            gio set \"\$f\" metadata::trusted true 2>/dev/null || true\n")
            append("        fi\n")
            append("    done\n")
            append("fi\n")
            append("if [ -x /root/.config/snapos/on_boot.sh ]; then\n")
            append("    /root/.config/snapos/on_boot.sh >/tmp/snapos_onboot.log 2>&1 &\n")
            append("fi\n")
            append("if [ -x /usr/local/bin/snap-boot-check ]; then\n")
            append("    (sleep 3 && /usr/local/bin/snap-boot-check >/dev/null 2>&1) &\n")
            append("fi\n\n")
            if (!useNativeXorgVnc) {
                append("# Bounded TCP readiness wait for 127.0.0.1:$displayNumber before launching DE\n")
                append("SNAP_X11_PORT=\$((6000 + $displayNumber))\n")
                append("_snap_wait_i=0\n")
                append("while [ \"\$_snap_wait_i\" -lt 20 ]; do\n")
                append("    if command -v nc >/dev/null 2>&1; then\n")
                append("        nc -z -w 1 127.0.0.1 \"\$SNAP_X11_PORT\" 2>/dev/null && break\n")
                append("    elif command -v python3 >/dev/null 2>&1; then\n")
                append("        python3 -c \"import socket,sys; s=socket.socket(); s.settimeout(0.2); r=s.connect_ex(('127.0.0.1',\$SNAP_X11_PORT)); s.close(); sys.exit(r)\" 2>/dev/null && break\n")
                append("    else\n")
                append("        break\n")
                append("    fi\n")
                append("    _snap_wait_i=\$((_snap_wait_i + 1))\n")
                append("    sleep 0.2\n")
                append("done\n\n")
            }
            append(gpuPostX11Preflight)
            append(deLaunchBlock)
        }
        return script.replace("\r\n", "\n").replace("\r", "\n")
    }

    /**
     * Writes `<home>/.config/lxqt/session.conf` via [RootfsSafeIo] so `startlxqt` always launches
     * with a real window manager (`openbox` preferred, falling back to `xfwm4`).
     */
    fun writeLxqtSessionConfig(distroRoot: File, homeRelative: String = "root"): File {
        val wm = when {
            SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "openbox") -> "openbox"
            SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "xfwm4") -> "xfwm4"
            else -> "openbox"
        }
        val content = buildString {
            append("[General]\n")
            append("window_manager=$wm\n")
            append("leave_confirmation=false\n")
            append("lock_screen_before_power_actions=false\n")
        }
        return RootfsSafeIo.safeWriteRootfsText(
            rootfsDir = distroRoot,
            relativePath = "${homeRelative.trim('/')}/.config/lxqt/session.conf",
            content = content,
            executable = false
        )
    }

    fun writeDesktopSessionScript(
        distroRoot: File,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig? = null,
        enableConkyHud: Boolean = config?.enableConkyHud ?: false,
        isAdrenoGpu: Boolean = false,
        pulseServerEndpoint: String = "127.0.0.1:4713",
        dpi: Int = config?.dpi ?: 120,
        scaleFactor: Float = config?.hidpiScale ?: (dpi / 96f).coerceIn(1.0f, 2.5f),
        displayNumber: Int = SnapDisplayPortPool.LINUX_DISPLAY_MIN,
        timezoneId: String = SnapLinuxContainerEngine.resolveGuestTzExport(distroRoot),
        preferUnixSocket: Boolean = false,
        useNativeXorgVnc: Boolean = false,
        vncPort: Int = 5900 + displayNumber,
        screenWidth: Int = config?.screenWidth ?: 1280,
        screenHeight: Int = config?.screenHeight ?: 720,
        isMaliGpu: Boolean = false
    ): File {
        runCatching { SnapLinuxUniversalAdapters.ensureThumbnailerDbusService(distroRoot) }
        val distroProfile = SnapLinuxUniversalAdapters.detectDistroRuntime(distroRoot)
        val deAdapter = SnapLinuxUniversalAdapters.resolveDesktopAdapter(desktopProfile.id)
        val accountProvisionBlock = SnapLinuxUniversalAdapters.buildUserAccountProvisionScript(
            username = config?.linuxUserName ?: "root",
            passwordless = config?.passwordlessAccount ?: true,
            autoFillUsername = config?.autoFillUsername ?: true,
            profile = distroProfile
        )
        val baseContent = generateDesktopSessionScript(
            desktopProfile = desktopProfile,
            config = config,
            enableConkyHud = enableConkyHud,
            isAdrenoGpu = isAdrenoGpu,
            pulseServerEndpoint = pulseServerEndpoint,
            dpi = dpi,
            scaleFactor = scaleFactor,
            displayNumber = displayNumber,
            timezoneId = timezoneId,
            preferUnixSocket = preferUnixSocket,
            useNativeXorgVnc = useNativeXorgVnc,
            vncPort = vncPort,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            isMaliGpu = isMaliGpu
        )
        val universalHeader = buildString {
            appendLine("# Universal Distro Adapter: ${distroProfile.prettyName} (${distroProfile.family.id}, ${distroProfile.libc.id}, pm=${distroProfile.packageManager.id})")
            appendLine("# Desktop Adapter: ${deAdapter.displayName}")
            deAdapter.sessionEnv.forEach { (k, v) -> appendLine("export $k='$v'") }
            appendLine(accountProvisionBlock)
        }
        val content = if (baseContent.startsWith("#!")) {
            val firstNl = baseContent.indexOf('\n')
            if (firstNl > 0) {
                baseContent.substring(0, firstNl + 1) + universalHeader + baseContent.substring(firstNl + 1)
            } else {
                baseContent + "\n" + universalHeader
            }
        } else {
            universalHeader + baseContent
        }
        return RootfsSafeIo.safeWriteRootfsText(
            rootfsDir = distroRoot,
            relativePath = DESKTOP_SESSION_SCRIPT_GUEST_PATH.trimStart('/'),
            content = content,
            executable = true
        )
    }

    fun buildDesktopProotLaunchCommand(
        prootBinary: File,
        filesDir: File,
        cacheDir: File,
        distroRoot: File,
        config: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig? = null,
        isAdrenoGpu: Boolean = false,
        extraEnv: Map<String, String> = emptyMap(),
        displayNumber: Int = SnapDisplayPortPool.LINUX_DISPLAY_MIN,
        bypassEnvBinary: Boolean = false,
        isMaliGpu: Boolean = false
    ): Pair<List<String>, Map<String, String>> {
        val guestShell = if (SnapLinuxContainerEngine.hasGuestBinary(distroRoot, "bash")) "/bin/bash" else "/bin/sh"
        return SnapLinuxContainerEngine.buildProotCommand(
            prootBinary = prootBinary,
            filesDir = filesDir,
            cacheDir = cacheDir,
            distroRoot = distroRoot,
            guestCommand = listOf(guestShell, DESKTOP_SESSION_SCRIPT_GUEST_PATH),
            extraEnv = extraEnv,
            config = config,
            isAdrenoGpu = isAdrenoGpu,
            displayNumber = displayNumber,
            bypassEnvBinary = bypassEnvBinary,
            isMaliGpu = isMaliGpu
        )
    }

    fun buildDesktopSessionShellCommand(
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        enableConkyHud: Boolean = false
    ): String = generateDesktopSessionScript(
        desktopProfile = desktopProfile,
        enableConkyHud = enableConkyHud
    )

    /**
     * Deploys and boots a live themed Linux GUI desktop for [distro] on `Dispatchers.IO`.
     * Uses the container's persisted `config.json` (resolution, DPI, scaling mode, auto-fullscreen,
     * 4-mode layout, theme, GPU backend, safe mode, Conky HUD, PulseAudio, mounts, env vars, onBoot).
     */
    fun deployDesktop(
        context: Context,
        distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile = distro.config.desktopProfile,
        themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId = distro.config.themeId,
        screenWidth: Int = distro.config.screenWidth,
        screenHeight: Int = distro.config.screenHeight,
        dpi: Int = distro.config.dpi,
        forceRestart: Boolean = false,
        autoRecoveryAttempt: Int = 0,
        forceBypassEnv: Boolean = false
    ) {
        val shouldMatchPhysicalViewport = distro.config.resolutionPresetId ==
            SnapLinuxContainerConfigStore.ResolutionPreset.MATCH_NATIVE.id ||
            distro.config.scalingMode == SnapLinuxContainerConfigStore.DisplayScalingMode.FILL_SCREEN
        val physicalDims = if (shouldMatchPhysicalViewport) resolvePhysicalLandscapeDimensions(context) else null
        val targetWidth = (physicalDims?.first ?: screenWidth).coerceIn(640, 4096)
        val targetHeight = (physicalDims?.second ?: screenHeight).coerceIn(480, 2160)

        val effectiveConfig = distro.config.copy(
            desktopProfileId = desktopProfile.id,
            themeId = themeId,
            screenWidth = targetWidth,
            screenHeight = targetHeight,
            dpi = dpi.coerceIn(96, 240)
        )
        val effectiveInstance = distro.copy(
            desktopProfile = desktopProfile,
            hidpiScale = effectiveConfig.hidpiScale,
            config = effectiveConfig
        )
        activeInstance = effectiveInstance
        activeFilesDir = context.filesDir

        if (shouldBlockDuplicateLaunch(
                containerId = effectiveInstance.containerId,
                activeIds = activeLaunchContainerIds,
                currentPhase = _state.value.phase,
                forceRestart = forceRestart
            )
        ) {
            appendLog("[SnapLinux WARN] Launch already in progress for '${effectiveInstance.displayTitle}' — ignoring duplicate tap.")
            return
        }
        val launchToken = launchTokenCounter.incrementAndGet()
        activeLaunchTokens[effectiveInstance.containerId] = launchToken
        activeLaunchContainerIds.add(effectiveInstance.containerId)
        launchJob?.cancel()
        launchJob = scope.launch {
            try {
            try {
            val bootStartMs = System.currentTimeMillis()
            val deviceProfile = runCatching { UniversalDeviceProfiler.probeDevice(context) }.getOrNull()
            val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
            val isMali = deviceProfile?.gpuVendorFamily == UniversalDeviceProfiler.GpuVendorFamily.MALI_VALHALL_IMMORTALIS
            val warmReady = SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(
                effectiveInstance.rootDir,
                desktopProfile
            )
            stopInternal(clearLogs = false)
            runCatching { SessionProcessWatchdog.stopDomain(SessionProcessWatchdog.EngineDomain.SNAPLINUX) }
            val myGeneration = sessionGeneration.incrementAndGet()
            stopRequested = false
            _state.value = DesktopSessionState(
                phase = DesktopPhase.STARTING_X11,
                activeContainerId = effectiveInstance.containerId,
                activeDistroId = effectiveInstance.distro.id,
                activeDistroName = effectiveInstance.displayTitle,
                desktopProfile = desktopProfile,
                statusMessage = "Starting SNAPVM-X11 (${effectiveConfig.resolutionLabel}) & PulseAudio...",
                isViewerOpen = true,
                isFullscreen = effectiveConfig.autoFullscreenLandscape,
                scalingMode = effectiveConfig.scalingMode,
                desktopLayout = effectiveConfig.desktopLayout,
                nightLightKelvin = 6500,
                safeModeActive = effectiveConfig.safeModeForced,
                needsRestartForDisplay = false,
                screenWidth = effectiveConfig.screenWidth,
                screenHeight = effectiveConfig.screenHeight,
                dpi = effectiveConfig.dpi,
                autoFitOrientation = effectiveConfig.autoFitOrientation,
                showLivePerfHud = effectiveConfig.showLivePerfHud,
                autoSyncClipboard = effectiveConfig.autoSyncClipboard,
                activeConfig = effectiveConfig,
                bootStageIndex = 1,
                bootStageLabel = "Starting SNAPVM-X11 & Audio",
                bootStartedAtMs = bootStartMs,
                isWarmBoot = warmReady,
                hasFirstMappedFrame = false,
                earlyCrashDetected = false,
                lastErrorSummary = "",
                snapAiDiagnosis = null,
                isSnapAiDiagnosing = false,
                activePackageManager = SnapLinuxContainerEngine.detectPackageManager(
                    effectiveInstance.rootDir,
                    effectiveInstance.distro.pkgManager
                ),
                logs = listOf(
                    "[SNAPVM-X11] Deploying '${effectiveInstance.displayTitle}' (${effectiveInstance.distro.displayName} • ${desktopProfile.label} • ${effectiveConfig.resolutionLabel} @ ${effectiveConfig.dpi} DPI • warmBoot=$warmReady)..."
                )
            )

            // 1. Start PulseAudio bridge (127.0.0.1:4713) with latency preset, watchdog & bounded poll
            if (effectiveConfig.pulseAudioEnabled) {
                WineAudioBridgeServer.applyLatencyPreset(
                    WineAudioBridgeServer.AudioLatencyPreset.fromId(effectiveConfig.audioLatencyPresetId)
                )
                WineAudioBridgeServer.micPassthroughEnabled = effectiveConfig.micPassthroughEnabled
                val audioOk = WineAudioBridgeServer.start(preferredPort = 4713) { msg ->
                    appendLog(msg)
                }
                if (audioOk) {
                    runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.ensureStarted(context) }
                }
                val audioReady = if (audioOk) WineAudioBridgeServer.waitForTcpReady(timeoutMs = 1200L) else false
                appendLog("[SNAPVM-AUDIO] PulseAudio bridge started=$audioOk ready=$audioReady endpoint=${WineAudioBridgeServer.currentServerEndpoint()} latency=${WineAudioBridgeServer.latencyPreset.label}")
            } else {
                appendLog("[SNAPVM-AUDIO] PulseAudio disabled in container config.")
            }
            // 1a. Write PRoot-safe /etc/pulse/client.conf, /etc/asound.conf, /root/.config/pulse/client.conf, and hardened LXQt panel.conf
            val activePulseEndpoint = WineAudioBridgeServer.currentServerEndpoint()
            WineAudioBridgeServer.writeGuestPulseClientConf(
                distroRoot = effectiveInstance.rootDir,
                pulseServerEndpoint = activePulseEndpoint,
                audioEnabled = effectiveConfig.pulseAudioEnabled
            )
            WineAudioBridgeServer.writeGuestAlsaConfig(
                distroRoot = effectiveInstance.rootDir,
                pulseServerEndpoint = activePulseEndpoint,
                audioEnabled = effectiveConfig.pulseAudioEnabled
            )
            if (effectiveConfig.pulseAudioEnabled) {
                WineAudioBridgeServer.registerAudioRouteCallback(context)
            }
            // Start live Wi-Fi <-> 5G DNS hot-sync refreshing guest /etc/resolv.conf atomically
            startLiveLinuxDnsHotSync(context, effectiveInstance.rootDir)
            RootfsSafeIo.safeWriteRootfsText(
                effectiveInstance.rootDir,
                "root/.config/lxqt/panel.conf",
                SnapOsThemeAndBrandingEngine.buildLxqtPanelConf(
                    pulseAudioEnabled = effectiveConfig.pulseAudioEnabled
                )
            )

            // 1b. Clean stale X11 locks/sockets/PIDs & guarantee /etc/hosts, /root, /tmp, /dev/shm (1777), and /root/.config/glib-2.0/settings (0755)
            SnapLinuxContainerEngine.prepareGuestRuntimeBasics(effectiveInstance.rootDir, cleanStaleSessionLocks = true)
            val glibSettingsDir = RootfsSafeIo.resolveInsideRootfs(effectiveInstance.rootDir, "root/.config/glib-2.0/settings/.keep").parentFile
                ?: File(effectiveInstance.rootDir, "root/.config/glib-2.0/settings")
            glibSettingsDir.mkdirs()
            runCatching { android.system.Os.chmod(glibSettingsDir.absolutePath, 0x1ED /* 0755 */) }
                .onFailure {
                    glibSettingsDir.setReadable(true, false)
                    glibSettingsDir.setWritable(true, true)
                    glibSettingsDir.setExecutable(true, false)
                }

            // 1b. Universal Distro/DE Adapter + Thumbnailer1 D-Bus service + 6-Check Preflight
            var missingDebianGlibcPackages: List<String> = emptyList()
            runCatching {
                SnapLinuxUniversalAdapters.ensureThumbnailerDbusService(effectiveInstance.rootDir)
                val preflight = SnapLinuxUniversalAdapters.runSixCheckPreflight(
                    rootDir = effectiveInstance.rootDir,
                    desktopProfileId = effectiveConfig.desktopProfileId,
                    username = effectiveConfig.linuxUserName,
                    passwordless = effectiveConfig.passwordlessAccount
                )
                missingDebianGlibcPackages = preflight.missingGlibcRuntimePackages
                val glibcSummary = if (preflight.dpkgStatusPresent) {
                    " glibcRuntime=${preflight.glibcRuntimePresentCount}/${preflight.glibcRuntimeTotalCount}" +
                        if (preflight.missingGlibcRuntimePackages.isNotEmpty()) {
                            " missing=[${preflight.missingGlibcRuntimePackages.joinToString(",")}]"
                        } else {
                            ""
                        }
                } else {
                    ""
                }
                appendLog(
                    "[SNAP-UNIVERSAL-PREFLIGHT] distro=${preflight.distroProfile.prettyName} " +
                        "(${preflight.distroProfile.libc.id}/${preflight.distroProfile.packageManager.id}) " +
                        "DE=${preflight.desktopDescriptor.displayName} " +
                        "score=${preflight.passedCount}/${preflight.totalCount} (${preflight.scorePercent}%)$glibcSummary"
                )
            }

            // 2. Provision ARM64 proot binary & verify core rootfs shell (Stage 2)
            _state.value = _state.value.copy(
                bootStageIndex = 2,
                bootStageLabel = "Verifying ARM64 PRoot",
                activeDisplayBackend = effectiveConfig.displayBackend
            )
            val prootRes = SnapLinuxContainerEngine.ensureArm64ProotBinary(context) { line ->
                appendLog(line)
            }
            val prootBin = prootRes.getOrElse { err ->
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    earlyCrashDetected = true,
                    lastErrorSummary = "PRoot unavailable: ${err.message}",
                    statusMessage = "PRoot unavailable: ${err.message}"
                )
                return@launch
            }

            // 2b. Pre-launch Rootfs Integrity Guard — fail fast with actionable guidance if rootfs archive was incomplete
            val rootfsHasCoreShell = SnapLinuxContainerEngine.hasGuestBinary(effectiveInstance.rootDir, "sh") ||
                SnapLinuxContainerEngine.hasGuestBinary(effectiveInstance.rootDir, "bash") ||
                SnapLinuxContainerEngine.hasGuestBinary(effectiveInstance.rootDir, "busybox")
            if (!effectiveInstance.rootDir.isDirectory || !rootfsHasCoreShell) {
                val errMsg = "Container rootfs '${effectiveInstance.displayTitle}' is missing core shell (/bin/sh). Re-download or re-extract the distro rootfs before launching."
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    earlyCrashDetected = true,
                    lastErrorSummary = errMsg,
                    statusMessage = errMsg
                )
                appendLog("[SnapLinux ERROR] $errMsg")
                return@launch
            }

            // 4. Refresh live Android DNS, hardened APT/tmp/shm, machine-id, HiDPI, Theme & Power-OS Suite
            val liveDns = AndroidHostDnsSync.readActiveHostDnsServers(context)
            SnapLinuxContainerConfigStore.saveConfig(effectiveInstance.containerDir, effectiveConfig)
            SnapLinuxContainerEngine.writeSharpnessAndIntegrationConfigs(
                filesDir = context.filesDir,
                distroRoot = effectiveInstance.rootDir,
                desktopProfile = desktopProfile,
                dpi = effectiveConfig.dpi,
                scaleFactor = effectiveConfig.hidpiScale,
                themeId = effectiveConfig.themeId,
                desktopLayout = effectiveConfig.desktopLayout,
                screenWidth = effectiveConfig.screenWidth,
                screenHeight = effectiveConfig.screenHeight,
                isAdrenoGpu = isAdreno,
                enableMangoHud = effectiveConfig.enableMangoHud,
                onBootScript = effectiveConfig.onBootScript,
                distroId = effectiveInstance.distro.id,
                dnsServers = liveDns,
                onWarn = { appendLog(it) }
            )
            appendLog("[SnapOS-Theme] Applied ${effectiveConfig.themeId.displayName} + ${effectiveConfig.desktopLayout.label} borderless layout (DNS=${liveDns.joinToString(",")}).")

            // 5. Instant 2-Second Warm Boot vs. Resilient 3-Tier First-Time Installer!
            val preBootAudit = SnapLinuxHardeningAndProvisionEngine.auditContainerIntegrity(effectiveInstance)
            val needsDesktopInstall = !SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(effectiveInstance.rootDir, desktopProfile)

            if (needsDesktopInstall) {
                val pm = SnapLinuxContainerEngine.detectPackageManager(effectiveInstance.rootDir, effectiveInstance.distro.pkgManager)
                val failSummary = preBootAudit.checks.filter { !it.passed }.take(5).joinToString(", ") { it.label }
                _state.value = _state.value.copy(
                    phase = DesktopPhase.INSTALLING_DESKTOP,
                    activePackageManager = pm,
                    bootStageIndex = 3,
                    bootStageLabel = if (desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                        "Preparing Full CLI Workstation (${pm.binary})"
                    } else {
                        "Preparing Core Desktop (${pm.binary})"
                    },
                    statusMessage = "Running resilient 3-tier ${desktopProfile.label} installer (${pm.binary})..."
                )
                appendLog("[SnapLinux] Warm-boot integrity gate triggered install/repair (${pm.binary})${if (failSummary.isNotEmpty()) " — checks: $failSummary" else ""} with wake-lock...")

                // Hold Foreground Service + Partial CPU Wake-Lock during long APT/DPKG job
                com.ruralerides.snapvm.service.SnapVmSessionService.startProvisioningJob(
                    context = context,
                    label = effectiveInstance.displayTitle,
                    statusText = "Installing ${desktopProfile.label} packages..."
                )
                try {
                    SnapLinuxHardeningAndProvisionEngine.writeResilientDesktopInstallScript(
                        distroRoot = effectiveInstance.rootDir,
                        pm = pm,
                        desktopProfile = desktopProfile,
                        distroId = effectiveInstance.distro.id
                    )
                    val installResult = SnapLinuxContainerEngine.runProotScriptFileStreaming(
                        context = context,
                        distroRoot = effectiveInstance.rootDir,
                        guestScriptPath = SnapLinuxHardeningAndProvisionEngine.TIER_INSTALL_SCRIPT_GUEST_PATH,
                        processTag = "snaplinux_tier_install",
                        config = effectiveConfig,
                        isAdrenoGpu = isAdreno
                    ) { line ->
                        appendLog(line)
                        parseBootStageLine(line)?.let { (stageIdx, stageLbl) ->
                            _state.value = _state.value.copy(
                                bootStageIndex = stageIdx,
                                bootStageLabel = stageLbl,
                                statusMessage = stageLbl
                            )
                        }
                    }

                    val binaryReady = if (desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY) {
                        SnapLinuxHardeningAndProvisionEngine.requiredCoreBinariesForProfile(desktopProfile)
                            .all { SnapLinuxContainerEngine.hasGuestBinary(effectiveInstance.rootDir, it) }
                    } else {
                        SnapLinuxContainerEngine.hasGuestBinary(
                            effectiveInstance.rootDir,
                            desktopProfile.binaryCheckName
                        )
                    }
                    if (installResult.exitCode != 0 && !binaryReady) {
                        val repairBtn = repairActionLabel(pm)
                        val errMsg = "Core ${desktopProfile.label} install failed (exit=${installResult.exitCode}). Tap '$repairBtn' or 'Retry Provision'."
                        _state.value = _state.value.copy(
                            phase = DesktopPhase.ERROR,
                            activePackageManager = pm,
                            earlyCrashDetected = true,
                            lastErrorSummary = errMsg,
                            statusMessage = errMsg
                        )
                        appendLog("[SnapLinux ERROR] $errMsg")
                        return@launch
                    }

                    // Refresh hardened /etc/*, PulseAudio client.conf, and GLib keyfile settings BEFORE postAudit!
                    runCatching {
                        SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                            distroRoot = effectiveInstance.rootDir,
                            distroId = effectiveInstance.distro.id,
                            pkgManager = pm,
                            liveDnsServers = liveDns
                        )
                    }

                    // Verify full post-install integrity BEFORE stamping /etc/snapos-desktop-ready!
                    val postAudit = SnapLinuxHardeningAndProvisionEngine.auditRootfsIntegrity(
                        distroRoot = effectiveInstance.rootDir,
                        distroId = effectiveInstance.distro.id,
                        desktopProfile = desktopProfile,
                        pm = pm,
                        containerTitle = effectiveInstance.displayTitle
                    )
                    val postGuiOk = postAudit.missingDeBinaries.isEmpty() &&
                        postAudit.unconfiguredDpkgPackages.isEmpty() &&
                        (desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY ||
                            postAudit.checks.filter { it.category == "GUI Infra" }.all { it.passed })
                    if (postGuiOk) {
                        SnapLinuxHardeningAndProvisionEngine.markDesktopWarmBootReady(
                            distroRoot = effectiveInstance.rootDir,
                            distroId = effectiveInstance.distro.id,
                            desktopProfile = desktopProfile
                        )
                        appendLog("[SnapLinux] Verified integrity (PASS=${postAudit.passCount}) and wrote versioned /etc/snapos-desktop-ready v${SnapLinuxHardeningAndProvisionEngine.WARM_BOOT_SCHEMA_VERSION}.")
                    } else {
                        SnapLinuxHardeningAndProvisionEngine.clearWarmBootMarker(effectiveInstance.rootDir)
                        val missingLabels = postAudit.checks.filter { !it.passed }.take(6).joinToString(", ") { it.label }
                        appendLog("[SnapLinux WARN] Post-install audit incomplete ($missingLabels) — withheld /etc/snapos-desktop-ready so next boot self-heals.")
                    }

                    // Re-inject theme & borderless XFCE4 XMLs after DE install so custom theme/panel/wallpaper win over defaults
                    _state.value = _state.value.copy(
                        bootStageIndex = 4,
                        bootStageLabel = "Applying SnapOS Theme & Layout"
                    )
                    val use24h = runCatching { android.text.format.DateFormat.is24HourFormat(context) }.getOrDefault(false)
                    SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
                        distroRoot = effectiveInstance.rootDir,
                        theme = effectiveConfig.themeId,
                        dpi = effectiveConfig.dpi,
                        apiPort = SnapApiBridgeServer.activePort,
                        apiToken = SnapApiBridgeServer.sessionToken,
                        desktopLayout = effectiveConfig.desktopLayout,
                        screenWidth = effectiveConfig.screenWidth,
                        screenHeight = effectiveConfig.screenHeight,
                        isAdrenoGpu = isAdreno,
                        enableMangoHud = effectiveConfig.enableMangoHud,
                        use24HourClock = use24h,
                        onWarn = { appendLog(it) }
                    )
                } finally {
                    com.ruralerides.snapvm.service.SnapVmSessionService.releaseProvisioningWakeLock(context)
                }
            } else {
                appendLog("[SnapLinux] Instant Warm Boot active (/etc/snapos-desktop-ready verified) — skipping APT!")
                runCatching {
                    val use24h = runCatching { android.text.format.DateFormat.is24HourFormat(context) }.getOrDefault(false)
                    val healed = SnapLinuxPowerOsSuiteEngine.ensureValidThunarCustomActionsXml(
                        File(effectiveInstance.rootDir, "root")
                    )
                    if (healed) {
                        appendLog("[SnapLinux] Self-healed missing/malformed /root/.config/Thunar/uca.xml.")
                    }
                    if (SnapLinuxHardeningAndProvisionEngine.applyProotPortalSuppression(effectiveInstance.rootDir)) {
                        appendLog("[SnapLinux] Suppressed xdg-desktop-portal / xdg-document-portal FUSE activation.")
                    }
                    if (SnapLinuxPowerOsSuiteEngine.sanitizeXfcePanelXmlIfNeeded(
                            distroRoot = effectiveInstance.rootDir,
                            layout = effectiveConfig.desktopLayout,
                            screenWidth = effectiveConfig.screenWidth,
                            screenHeight = effectiveConfig.screenHeight,
                            use24HourClock = use24h
                        )
                    ) {
                        appendLog("[SnapLinux] Sanitized xfce4-panel.xml (upgraded anchor layout & removed PRoot-incompatible actions plugin).")
                    }
                    if (SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(effectiveInstance.rootDir)) {
                        appendLog("[SnapLinux] Upgraded xfce4-desktop.xml with single-click icons & readable labels.")
                    }
                    if (SnapOsThemeAndBrandingEngine.ensureSnapOsIconActionsAndCssUpToDate(
                            distroRoot = effectiveInstance.rootDir,
                            theme = effectiveConfig.themeId
                        )
                    ) {
                        appendLog("[SnapLinux] Refreshed SnapOS-Icons stock action SVGs & desktop icon CSS.")
                    }
                    SnapOsThemeAndBrandingEngine.refreshSnapOsLaunchersAndScripts(
                        distroRoot = effectiveInstance.rootDir,
                        apiPort = SnapApiBridgeServer.activePort,
                        apiToken = SnapApiBridgeServer.sessionToken
                    )
                    SnapLinuxPowerOsSuiteEngine.writeRofiAndConkyConfigs(
                        home = File(effectiveInstance.rootDir, "root"),
                        theme = effectiveConfig.themeId
                    )
                    SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(
                        distroRoot = effectiveInstance.rootDir,
                        apiPort = SnapApiBridgeServer.activePort,
                        apiToken = SnapApiBridgeServer.sessionToken
                    )
                    SnapLinuxPowerOsSuiteEngine.installProotSafeFirefoxPerformanceProfile(
                        distroRoot = effectiveInstance.rootDir
                    )
                    SnapLinuxSteamAndGamingEngine.writeProotSafeSteamLauncher(
                        distroRoot = effectiveInstance.rootDir,
                        isAdrenoGpu = isAdreno,
                        enableMangoHud = effectiveConfig.enableMangoHud
                    )
                    val warmPm = SnapLinuxContainerEngine.detectPackageManager(
                        effectiveInstance.rootDir,
                        effectiveInstance.distro.pkgManager
                    )
                    SnapLinuxHardeningAndProvisionEngine.writeQuickVideoCodecsInstallScript(
                        distroRoot = effectiveInstance.rootDir,
                        pm = warmPm
                    )
                    if (warmPm == SnapLinuxContainerEngine.PackageManagerKind.APT &&
                        missingDebianGlibcPackages.isNotEmpty()
                    ) {
                        val pkgArgs = missingDebianGlibcPackages.joinToString(" ")
                        appendLog("[SnapLinux] Warm-boot APT runtime repair for missing Debian glibc packages: $pkgArgs")
                        runCatching {
                            val repairCmd = listOf(
                                "/bin/sh",
                                "-c",
                                "apt-get update -qq >/dev/null 2>&1 || true; " +
                                    "DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends $pkgArgs >/dev/null 2>&1 || true"
                            )
                            val (cmd, env) = SnapLinuxContainerEngine.buildProotCommand(
                                prootBinary = prootBin,
                                filesDir = context.filesDir,
                                cacheDir = context.cacheDir,
                                distroRoot = effectiveInstance.rootDir,
                                guestCommand = repairCmd,
                                config = effectiveConfig,
                                isAdrenoGpu = isAdreno,
                                isMaliGpu = isMali
                            )
                            val pb = ProcessBuilder(cmd).apply {
                                environment().clear()
                                environment().putAll(env)
                                redirectErrorStream(true)
                            }
                            val p = pb.start()
                            val completed = p.waitFor(45, java.util.concurrent.TimeUnit.SECONDS)
                            if (!completed) {
                                p.destroyForcibly()
                                appendLog("[SnapLinux] Warm-boot APT runtime repair timed out (offline-safe continue).")
                            }
                        }
                    }
                    if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY &&
                        !SnapLinuxHardeningAndProvisionEngine.hasVideoCodecStack(effectiveInstance.rootDir)
                    ) {
                        appendLog("[SNAP-VIDEO] Deferring background FFmpeg + MPV codec upgrade until after desktop readiness...")
                        val appCtxForCodecs = context.applicationContext
                        val rootDirForCodecs = effectiveInstance.rootDir
                        val cfgForCodecs = effectiveConfig
                        val adrenoForCodecs = isAdreno
                        pendingDeferredCodecAction = {
                            runCatching {
                                SnapLinuxContainerEngine.runProotScriptFileStreaming(
                                    context = appCtxForCodecs,
                                    distroRoot = rootDirForCodecs,
                                    guestScriptPath = SnapLinuxHardeningAndProvisionEngine.QUICK_VIDEO_CODECS_INSTALL_GUEST_PATH,
                                    processTag = "snaplinux_video_codecs_bg",
                                    config = cfgForCodecs,
                                    isAdrenoGpu = adrenoForCodecs
                                ) { line ->
                                    if (line.contains("[SNAP-VIDEO]") || line.contains("Unpacking") || line.contains("Setting up")) {
                                        appendLog(line)
                                    }
                                }
                            }
                        }
                    }
                }
                _state.value = _state.value.copy(
                    bootStageIndex = 4,
                    bootStageLabel = "Warm Boot • Applying Theme & Layout"
                )
            }

            // 5b. Resolve Display Server Backend:
            // Prefer real upstream C X.Org (Xtigervnc/Xvnc) + SnapVM RFB VncClient when configured,
            // with automatic 1-package upgrade on existing Warm Boot containers and seamless fallback
            // to Embedded SNAPVM-X11 when offline or explicitly selected.
            val wantsNativeXorg = effectiveConfig.displayBackend == SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC &&
                desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY
            if (wantsNativeXorg && !SnapLinuxHardeningAndProvisionEngine.hasNativeXorgVncBinary(effectiveInstance.rootDir)) {
                val upgradePm = SnapLinuxContainerEngine.detectPackageManager(
                    effectiveInstance.rootDir,
                    effectiveInstance.distro.pkgManager
                )
                appendLog("[XORG-NATIVE] Upgrading container with real upstream X.Org (${SnapLinuxHardeningAndProvisionEngine.nativeXorgVncPackageName(upgradePm)})...")
                _state.value = _state.value.copy(
                    phase = DesktopPhase.INSTALLING_DESKTOP,
                    bootStageIndex = 3,
                    bootStageLabel = "Installing Native X.Org (${upgradePm.binary})",
                    statusMessage = "Installing real upstream X.Org Server (${SnapLinuxHardeningAndProvisionEngine.nativeXorgVncPackageName(upgradePm)})..."
                )
                runCatching {
                    SnapLinuxHardeningAndProvisionEngine.writeQuickXorgVncInstallScript(
                        distroRoot = effectiveInstance.rootDir,
                        pm = upgradePm
                    )
                    SnapLinuxContainerEngine.runProotScriptFileStreaming(
                        context = context,
                        distroRoot = effectiveInstance.rootDir,
                        guestScriptPath = SnapLinuxHardeningAndProvisionEngine.QUICK_XORG_VNC_INSTALL_GUEST_PATH,
                        processTag = "snaplinux_xorg_vnc_upgrade",
                        config = effectiveConfig,
                        isAdrenoGpu = isAdreno
                    ) { line ->
                        appendLog(line)
                    }
                }
            }

            val useNativeXorgVnc = wantsNativeXorg &&
                SnapLinuxHardeningAndProvisionEngine.hasNativeXorgVncBinary(effectiveInstance.rootDir)
            if (wantsNativeXorg && !useNativeXorgVnc) {
                appendLog("[XORG-NATIVE] Upstream Xtigervnc/Xvnc unavailable (offline or repo unreachable) — seamlessly falling back to Embedded SNAPVM-X11.")
            }

            val guestTmpDir = File(effectiveInstance.rootDir, "tmp").apply { mkdirs() }
            var xServer: WinlatorXServer? = null
            var linuxLease: SnapDisplayPortPool.DisplayLease? = null
            var rfbPort = 5910

            if (useNativeXorgVnc) {
                var lastSlotErr = ""
                for (attempt in 1..6) {
                    val candidateLease = if (attempt == 1) {
                        SnapDisplayPortPool.acquireLinuxDisplay(context.cacheDir, effectiveInstance.containerId)
                    } else {
                        SnapDisplayPortPool.advanceLinuxDisplay(context.cacheDir, effectiveInstance.containerId)
                    } ?: run {
                        lastSlotErr = "No free SnapLinux display slot in :10–:19."
                        break
                    }
                    val candidateRfb = 5900 + candidateLease.displayNumber
                    if (SnapDisplayPortPool.isLoopbackTcpPortFree(candidateRfb)) {
                        linuxLease = candidateLease
                        rfbPort = candidateRfb
                        break
                    } else {
                        lastSlotErr = "RFB port 127.0.0.1:$candidateRfb busy — advancing slot..."
                        appendLog("[XORG-NATIVE] $lastSlotErr")
                    }
                }
                if (linuxLease == null) {
                    val errMsg = lastSlotErr.ifBlank { "No free RFB port in 5910–5919 for Native X.Org." }
                    _state.value = _state.value.copy(
                        phase = DesktopPhase.ERROR,
                        earlyCrashDetected = true,
                        lastErrorSummary = errMsg,
                        statusMessage = errMsg
                    )
                    appendLog("[XORG-NATIVE ERROR] $errMsg")
                    return@launch
                }
                activeDisplayLease = linuxLease
                SnapDisplayPortPool.registerActiveSession(
                    engine = SnapDisplayPortPool.EngineKind.LINUX,
                    ownerId = effectiveInstance.containerId,
                    title = effectiveInstance.displayTitle,
                    endpointLabel = "X.Org :${linuxLease.displayNumber} (RFB $rfbPort)"
                )
                _state.value = _state.value.copy(
                    displayNumber = linuxLease.displayNumber,
                    tcpPort = linuxLease.tcpPort,
                    vncPort = rfbPort,
                    activeDisplayBackend = SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC
                )
                appendLog("[XORG-NATIVE] Reserved real upstream X.Org slot DISPLAY=:${linuxLease.displayNumber} (RFB 127.0.0.1:$rfbPort, ${effectiveConfig.resolutionLabel} @ ${effectiveConfig.dpi} DPI)")
            } else {
                var lastX11BindErr = ""
                for (attempt in 1..4) {
                    val candidateLease = if (attempt == 1) {
                        SnapDisplayPortPool.acquireLinuxDisplay(context.cacheDir, effectiveInstance.containerId)
                    } else {
                        SnapDisplayPortPool.advanceLinuxDisplay(context.cacheDir, effectiveInstance.containerId)
                    } ?: run {
                        lastX11BindErr = "No free SnapLinux X11 display slot in :10–:19 (TCP 6010–6019)."
                        break
                    }
                    val privateSocketTmp = candidateLease.privateSocketTmpDir
                        ?: SnapDisplayPortPool.linuxSocketDir(context.cacheDir, effectiveInstance.containerId)
                    val guestWallpaperFile = File(
                        effectiveInstance.rootDir,
                        SnapOsThemeAndBrandingEngine.LINUX_WALLPAPER_GUEST_PATH.trimStart('/')
                    ).takeIf { it.isFile && it.length() > 54L }
                    val candidateServer = WinlatorXServer(
                        screenWidth = effectiveConfig.screenWidth,
                        screenHeight = effectiveConfig.screenHeight,
                        displayNumber = candidateLease.displayNumber,
                        containerName = "${effectiveInstance.displayTitle} • SnapOS",
                        ownerName = AppBrandConfig.CREATOR_NAME,
                        wallpaperBmpFile = guestWallpaperFile,
                        onLog = { level, msg ->
                            if (level == "E" ||
                                level == "W" ||
                                level == "STDERR" ||
                                msg.contains("connected", ignoreCase = true) ||
                                msg.contains("listening", ignoreCase = true) ||
                                msg.contains("Mapped window", ignoreCase = true) ||
                                msg.contains("External WM", ignoreCase = true) ||
                                msg.contains("First live", ignoreCase = true) ||
                                msg.contains("First CopyArea", ignoreCase = true) ||
                                msg.contains("First PolyFillRectangle", ignoreCase = true) ||
                                msg.contains("Live RANDR", ignoreCase = true) ||
                                msg.contains("SNAPVM-X11-DIAG", ignoreCase = true)
                            ) {
                                appendLog(if (msg.startsWith("[SNAPVM-X11")) msg else "[SNAPVM-X11] $msg")
                            }
                        },
                        onClientConnected = { _ ->
                            var nextCount = 0
                            _state.update { cur ->
                                nextCount = cur.clientCount + 1
                                cur.copy(
                                    clientCount = nextCount,
                                    phase = DesktopPhase.RUNNING,
                                    bootStageIndex = 5,
                                    bootStageLabel = "Connecting Desktop Frame",
                                    statusMessage = "${effectiveInstance.displayTitle} Live ($nextCount X11 clients • ${candidateLease.badgeLabel} • ${effectiveConfig.resolutionLabel})"
                                )
                            }
                        },
                        clipboardTextProvider = { SnapApiBridgeServer.readClipboardText(context) },
                        onClipboardTextCopied = { txt -> SnapApiBridgeServer.writeClipboardText(context, txt) },
                        tmpDirsForSocketCleanup = listOf(guestTmpDir, privateSocketTmp),
                        filesystemUnixTmpDir = privateSocketTmp,
                        enableHostWindowDecorations = false
                    )
                    if (candidateServer.start() && candidateServer.isTcpListening()) {
                        xServer = candidateServer
                        linuxLease = candidateLease
                        break
                    } else {
                        lastX11BindErr = "Failed to bind SNAPVM-X11 server on 127.0.0.1:${candidateServer.tcpPort}"
                        appendLog("[SNAPVM-X11] $lastX11BindErr — advancing to next free SnapLinux display slot...")
                        runCatching { candidateServer.stop() }
                    }
                }
                if (xServer == null || linuxLease == null) {
                    val errMsg = lastX11BindErr.ifBlank { "Failed to bind SNAPVM-X11 server in pool :10–:19." }
                    _state.value = _state.value.copy(
                        phase = DesktopPhase.ERROR,
                        earlyCrashDetected = true,
                        lastErrorSummary = errMsg,
                        statusMessage = errMsg
                    )
                    appendLog("[SNAPVM-X11 ERROR] $errMsg")
                    return@launch
                }
                activeXServer = xServer
                _activeXServerFlow.value = xServer
                activeDisplayLease = linuxLease
                SnapDisplayPortPool.registerActiveSession(
                    engine = SnapDisplayPortPool.EngineKind.LINUX,
                    ownerId = effectiveInstance.containerId,
                    title = effectiveInstance.displayTitle,
                    endpointLabel = linuxLease.badgeLabel
                )
                _state.value = _state.value.copy(
                    displayNumber = linuxLease.displayNumber,
                    tcpPort = linuxLease.tcpPort,
                    activeDisplayBackend = SnapLinuxContainerConfigStore.LinuxDisplayBackend.EMBEDDED_X11
                )
                var x11Ready = xServer.waitForTcpReady(timeoutMs = 4500L)
                if (!x11Ready) {
                    appendLog("[SNAPVM-X11] Listener check on ${xServer.displayEnvValue} (TCP ${xServer.tcpPort}) timed out — retrying once...")
                    kotlinx.coroutines.delay(250L)
                    x11Ready = xServer.waitForTcpReady(timeoutMs = 2000L)
                }
                if (!x11Ready) {
                    val errMsg = "SNAPVM-X11 listener did not become ready on ${xServer.displayEnvValue} (TCP ${xServer.tcpPort}). Aborting PRoot launch."
                    appendLog("[SNAPVM-X11 ERROR] $errMsg")
                    _state.value = _state.value.copy(
                        phase = DesktopPhase.ERROR,
                        earlyCrashDetected = true,
                        lastErrorSummary = errMsg,
                        statusMessage = errMsg
                    )
                    stopInternal(clearLogs = false)
                    return@launch
                }
                launch {
                    xServer.mappedWindows.collect { mapped ->
                        if (mapped.isNotEmpty() && !_state.value.hasFirstMappedFrame) {
                            markFirstMappedFrameReceived()
                        }
                    }
                }
                appendLog("[SNAPVM-X11] Verified listening on DISPLAY=${xServer.displayEnvValue} (TCP ${xServer.tcpPort}, ready=true, ${effectiveConfig.resolutionLabel})")
            }

            // 6. Write standalone snap-desktop-session.sh & launch inside PRoot targeting dynamic leased DISPLAY
            val boundDisplay = linuxLease.displayNumber
            val unixSocketReady = useNativeXorgVnc ||
                (xServer?.isAbstractUnixListening() == true || xServer?.isFilesystemUnixListening() == true)
            val boundDisplayEnv = if (unixSocketReady) ":$boundDisplay" else linuxLease.displayEnvTcp
            val deviceTimezone = SnapLinuxContainerEngine.resolveGuestTzExport(effectiveInstance.rootDir)
            val transportTag = when {
                useNativeXorgVnc -> "X.Org Native RFB :$boundDisplay / $rfbPort"
                unixSocketReady -> "MIT-SHM Unix"
                else -> "TCP"
            }
            _state.value = _state.value.copy(
                phase = DesktopPhase.LAUNCHING_SESSION,
                bootStageIndex = 5,
                bootStageLabel = if (useNativeXorgVnc) "Connecting X.Org Frame" else "Connecting Desktop Frame",
                statusMessage = "Booting ${desktopProfile.label} (${effectiveConfig.desktopLayout.label}) on DISPLAY=$boundDisplayEnv ($transportTag)..."
            )
            // Always ensure LXQt has an explicit window manager configured
            if (desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4) {
                runCatching { writeLxqtSessionConfig(effectiveInstance.rootDir) }
            }
            // Refresh writable /dev/shm, /etc/nsswitch.conf, PM hardening & fake_proc while preserving live host DNS
            runCatching {
                val bootPm = SnapLinuxContainerEngine.detectPackageManager(
                    effectiveInstance.rootDir,
                    effectiveInstance.distro.pkgManager
                )
                SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                    distroRoot = effectiveInstance.rootDir,
                    distroId = effectiveInstance.distro.id,
                    pkgManager = bootPm,
                    liveDnsServers = liveDns
                )
            }
            // 5b. Auto-start bundled host-GPU VirGL 3D Renderer Sidecar (libvirgl_test_server.so)
            // whenever SYSTEM_VULKAN_VIRGL is selected OR on non-Adreno GPUs OR on Adreno GPUs when
            // guest Turnip ICD / /dev/kgsl-3d0 isn't ready so SnapLinux gets real host-GPU 3D via
            // GALLIUM_DRIVER=virpipe instead of dropping straight to CPU llvmpipe.
            val virglTag = "linux_${effectiveInstance.containerId}"
            val preBootGuestIcd = SnapLinuxContainerEngine.resolveGuestVulkanIcd(
                distroRoot = effectiveInstance.rootDir,
                preferTurnip = isAdreno,
                isMaliGpu = isMali
            )
            val kgslReadableByApp = runCatching { File("/dev/kgsl-3d0").canRead() }.getOrDefault(false)
            val driNodes = SnapLinuxContainerEngine.detectDriRenderNodes()
            val turnipReadyForGuest = isAdreno && preBootGuestIcd.turnipIcdGuestPath != null && kgslReadableByApp
            val shouldStartVirgl = !effectiveConfig.safeModeForced &&
                effectiveConfig.gpuBackend != SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE
            val virglSock = SnapVirgl3dSidecar.socketFileForLinuxCache(context.cacheDir, effectiveInstance.containerId)
            if (shouldStartVirgl) {
                val virglStarted = SnapVirgl3dSidecar.start(
                    tag = virglTag,
                    nativeLibraryDir = context.applicationInfo.nativeLibraryDir.orEmpty(),
                    cacheDir = context.cacheDir,
                    socketFile = virglSock,
                    scope = scope,
                    filesDir = context.filesDir,
                    onLog = { appendLog(it) }
                )
                val virglLive = virglStarted &&
                    SnapVirgl3dSidecar.isRunning(virglTag) &&
                    virglSock.exists() &&
                    !SnapVirgl3dSidecar.hasFatalError(virglTag)
                if (virglLive) {
                    val vMode = SnapVirgl3dSidecar.activeMode(virglTag)
                    appendLog("[SNAPVM-GPU] Tier-1 host VirGL bridge LIVE ($vMode) at ${virglSock.name} -> bind /tmp/.virgl_test (LIBGL_ALWAYS_SOFTWARE=0 GALLIUM_DRIVER=virpipe MESA_LOADER_DRIVER_OVERRIDE=virpipe VTEST_SOCKET_NAME=/tmp/.virgl_test, turnipReady=$turnipReadyForGuest, kgslReadable=$kgslReadableByApp, hostDri=${if (driNodes.isEmpty()) "none" else driNodes.joinToString(",")})")
                } else {
                    SnapVirgl3dSidecar.stop(virglTag)
                    SnapVirgl3dSidecar.clearGuestVirglSocketArtifacts(effectiveInstance.rootDir, virglSock)
                    val logTail = SnapVirgl3dSidecar.readServerLogTail(context.cacheDir, virglTag, 6).replace("\n", " | ")
                    appendLog("[SNAPVM-GPU] WARN: All VirGL modes failed (angle-vulkan, angle-gl, egl-gles) — falling back to Turnip/LLVMpipe (backend=${effectiveConfig.gpuBackend.id}, kgslReadable=$kgslReadableByApp, hostDri=${if (driNodes.isEmpty()) "none" else driNodes.joinToString(",")}${if (logTail.isNotBlank()) ", tail=$logTail" else ""}).")
                }
            } else {
                SnapVirgl3dSidecar.stop(virglTag)
                SnapVirgl3dSidecar.clearGuestVirglSocketArtifacts(effectiveInstance.rootDir, virglSock)
            }

            val pulseEndpoint = WineAudioBridgeServer.currentServerEndpoint()
            writeDesktopSessionScript(
                distroRoot = effectiveInstance.rootDir,
                desktopProfile = desktopProfile,
                config = effectiveConfig,
                enableConkyHud = effectiveConfig.enableConkyHud,
                isAdrenoGpu = isAdreno,
                pulseServerEndpoint = pulseEndpoint,
                dpi = effectiveConfig.dpi,
                scaleFactor = effectiveConfig.hidpiScale,
                displayNumber = boundDisplay,
                timezoneId = deviceTimezone,
                preferUnixSocket = unixSocketReady,
                useNativeXorgVnc = useNativeXorgVnc,
                vncPort = rfbPort,
                screenWidth = effectiveConfig.screenWidth,
                screenHeight = effectiveConfig.screenHeight,
                isMaliGpu = isMali
            )
            val extraEnv = linkedMapOf(
                "DISPLAY" to boundDisplayEnv,
                "TZ" to deviceTimezone,
                "XDG_CONFIG_DIRS" to "/etc/xdg",
                "XDG_CACHE_HOME" to "/root/.cache",
                "GTK_THEME" to SnapOsThemeAndBrandingEngine.LINUX_THEME_NAME,
                "GTK_CSD" to "0",
                "GDK_BACKEND" to "x11",
                "GDK_DISABLE_SHM" to if (unixSocketReady) "0" else "1",
                "GDK_CORE_DEVICE_EVENTS" to "1",
                "NO_AT_BRIDGE" to "1",
                "LANG" to "C.UTF-8",
                "LC_ALL" to "C.UTF-8",
                "QT_QPA_PLATFORM" to "xcb",
                "QT_XKB_CONFIG_ROOT" to "/usr/share/X11/xkb",
                "XKB_CONFIG_ROOT" to "/usr/share/X11/xkb",
                "QT_X11_NO_MITSHM" to if (unixSocketReady) "0" else "1",
                "QT_XCB_NO_XI2" to "1",
                "SDL_VIDEODRIVER" to "x11",
                "MOZ_ENABLE_WAYLAND" to "0",
                "MOZ_SHM_NO_SEALS" to "1",
                "MOZ_DISABLE_CONTENT_SANDBOX" to "1",
                "MOZ_DISABLE_GPU_SANDBOX" to "1",
                "MOZ_DISABLE_RDD_SANDBOX" to "1",
                "MOZ_DISABLE_GMP_SANDBOX" to "1",
                "MOZ_DISABLE_NPAPI_SANDBOX" to "1",
                "MOZ_DISABLE_SOCKET_PROCESS_SANDBOX" to "1",
                "MOZ_DISABLE_UTILITY_SANDBOX" to "1",
                "MOZ_FAKE_NO_SANDBOX" to "1",
                "MOZ_X11_EGL" to "0",
                "MOZ_WEBRENDER" to "0",
                "MOZ_ACCELERATED" to "0",
                "MOZ_DISABLE_GPU" to "1",
                "MOZ_CRASHREPORTER_DISABLE" to "1",
                "MOZ_USE_XINPUT2" to "0",
                "MOZ_GTK_TITLEBAR_DECORATION" to "system",
                "ELECTRON_DISABLE_SANDBOX" to "1",
                "DBUS_FATAL_WARNINGS" to "0",
                "DBUS_VERBOSE" to "0",
                "GTK_USE_PORTAL" to "0",
                "GSETTINGS_BACKEND" to "keyfile",
                "TMPDIR" to "/tmp",
                "GIO_USE_PORTAL" to "0",
                "GVFS_DISABLE_FUSE" to "1",
                "GIO_USE_VOLUME_MONITOR" to "unix",
                "GIO_USE_VFS" to "local",
                "GVFS_REMOTE_VOLUME_MONITOR_IGNORE" to "1",
                "XDG_DESKTOP_PORTAL_DIR" to "/dev/null",
                "XDG_DATA_HOME" to "/root/.local/share",
                "XDG_DATA_DIRS" to "/root/.local/share:/usr/local/share:/usr/share",
                "XDG_CONFIG_HOME" to "/root/.config",
                "PORTAL_FUSE_DISABLED" to "1",
                "XDG_RUNTIME_DIR" to "/tmp/runtime-root",
                "XCURSOR_THEME" to "SnapOS-Cursor",
                "GDK_GL" to "disable",
                "MALLOC_ARENA_MAX" to "2"
            )
            if (effectiveConfig.pulseAudioEnabled) {
                extraEnv["PULSE_SERVER"] = "tcp:$pulseEndpoint"
            }
            val (cmd, hostEnv) = buildDesktopProotLaunchCommand(
                prootBinary = prootBin,
                filesDir = context.filesDir,
                cacheDir = context.cacheDir,
                distroRoot = effectiveInstance.rootDir,
                config = effectiveConfig,
                isAdrenoGpu = isAdreno,
                extraEnv = extraEnv,
                displayNumber = boundDisplay,
                bypassEnvBinary = forceBypassEnv,
                isMaliGpu = isMali
            )
            runCatching {
                val deviceReport = UniversalDeviceProfileEngine.inspect(context)
                appendLog(deviceReport.toDiagnosticLogLine())
            }
            appendLog(
                SnapLinuxContainerEngine.summarizeGuestGpuEnv(
                    env = hostEnv,
                    distroRoot = effectiveInstance.rootDir,
                    isAdrenoGpu = isAdreno,
                    prootCmd = cmd,
                    isMaliGpu = isMali
                )
            )
            appendLog("[SnapLinux] Executing $DESKTOP_SESSION_SCRIPT_GUEST_PATH (${desktopProfile.startCommand}, DISPLAY=$boundDisplayEnv, backend=${if (useNativeXorgVnc) "xorg_native" else "embedded_x11"}, gpu=${effectiveConfig.gpuBackend.id}, safeMode=${effectiveConfig.safeModeForced})")
            val sessionExecStartMs = System.currentTimeMillis()

            var launchedProc: Process? = null
            var launchedWid: String? = null
            try {
                val pb = ProcessBuilder(cmd)
                pb.redirectErrorStream(true)
                SnapLinuxContainerEngine.applySanitizedProotEnv(pb.environment(), hostEnv)
                val proc = pb.start()
                launchedProc = proc
                desktopProcess = proc
                val wid = "snaplinux_desktop_${effectiveInstance.containerId}_${System.currentTimeMillis()}"
                launchedWid = wid
                watchdogId = wid
                val watchedPort = if (useNativeXorgVnc) rfbPort else (xServer?.tcpPort ?: linuxLease.tcpPort)
                SessionProcessWatchdog.register(
                    id = wid,
                    domain = SessionProcessWatchdog.EngineDomain.SNAPLINUX,
                    label = "SnapLinux Desktop (${effectiveInstance.displayTitle})",
                    process = proc,
                    loopbackPorts = listOf(watchedPort, 4713)
                )
                if (useNativeXorgVnc) {
                    val vncClient = VncClient(scope)
                    // 32-bit TrueColor ARGB_8888 over localhost Raw/CopyRect for razor-sharp X.Org desktop rendering
                    vncClient.setTurboVideoMode(false)
                    activeVncClient = vncClient
                    _activeVncClientFlow.value = vncClient
                    val frameCb = VncClient.NativeFrameListener { _, fw, fh ->
                        if (!_state.value.hasFirstMappedFrame && fw > 0 && fh > 0) {
                            markFirstMappedFrameReceived()
                        }
                    }
                    vncFrameListener = frameCb
                    vncClient.addNativeFrameListener(frameCb)
                    vncObserverJob?.cancel()
                    vncObserverJob = launch {
                        launch {
                            var loggedInitialConnect = false
                            var lastLoggedSize = Pair(0, 0)
                            vncClient.connectionState.collect { st ->
                                when (st) {
                                    is VncConnectionState.Connected -> {
                                        _state.update { cur ->
                                            cur.copy(
                                                clientCount = cur.clientCount.coerceAtLeast(1),
                                                phase = DesktopPhase.RUNNING,
                                                screenWidth = st.width,
                                                screenHeight = st.height,
                                                bootStageIndex = 5,
                                                bootStageLabel = "X.Org Native Live",
                                                statusMessage = "${effectiveInstance.displayTitle} Live (X.Org Native :$boundDisplay • ${st.width}×${st.height})"
                                            )
                                        }
                                        val sizePair = st.width to st.height
                                        if (!loggedInitialConnect) {
                                            loggedInitialConnect = true
                                            lastLoggedSize = sizePair
                                            if (desktopSessionReadyAtMs == 0L) desktopSessionReadyAtMs = System.currentTimeMillis()
                                            appendLog("[XORG-NATIVE] Connected RFB 3.8 TrueColor to 127.0.0.1:$rfbPort (${st.width}×${st.height}, desktop='${st.desktopName}')")
                                            triggerDeferredVideoCodecsIfPending()
                                        } else if (sizePair != lastLoggedSize) {
                                            lastLoggedSize = sizePair
                                            appendLog("[XORG-NATIVE] RFB desktop resized -> ${st.width}×${st.height}")
                                        }
                                    }
                                    is VncConnectionState.Error -> {
                                        if (!stopRequested && sessionGeneration.get() == myGeneration) {
                                            appendLog("[XORG-NATIVE WARN] RFB stream notice: ${st.message}")
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                        launch {
                            vncClient.guestClipboardText.collect { clipTxt ->
                                if (!clipTxt.isNullOrEmpty() && _state.value.autoSyncClipboard) {
                                    runCatching { SnapApiBridgeServer.writeClipboardText(context, clipTxt) }
                                }
                            }
                        }
                    }
                    vncClient.connect(
                        host = "127.0.0.1",
                        port = rfbPort,
                        retryDurationMs = 15_000L
                    )
                }
                activeLaunchContainerIds.remove(effectiveInstance.containerId)
                _state.value = _state.value.copy(
                    phase = DesktopPhase.RUNNING,
                    statusMessage = if (useNativeXorgVnc) {
                        "${effectiveInstance.displayTitle} (${desktopProfile.label}) active on X.Org Native (:$boundDisplay)"
                    } else {
                        "${effectiveInstance.displayTitle} (${desktopProfile.label}) active on SNAPVM-X11"
                    }
                )
                val tailOut = StringBuilder()
                var streamInterruptedIntentionally = false
                try {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (isBenignDbusRlimitWarning(line)) {
                                // Benign Android PRoot kernel restriction on /proc/self/oom_score_adj — do not pollute desktop logs
                                return@forEach
                            }
                            if (tailOut.length < 16_000) {
                                tailOut.appendLine(line)
                            }
                            appendLog(line)
                        }
                    }
                } catch (streamErr: Throwable) {
                    val wasStopped = stopRequested || sessionGeneration.get() != myGeneration
                    if (isIntentionalStreamInterrupt(streamErr, _state.value.phase, wasStopped)) {
                        streamInterruptedIntentionally = true
                        appendLog("[SnapLinux] Session log stream closed cleanly during stop/restart.")
                    } else {
                        throw streamErr
                    }
                }
                if (streamInterruptedIntentionally) {
                    return@launch
                }
                val code = proc.waitFor()
                val elapsed = System.currentTimeMillis() - sessionExecStartMs
                appendLog("[SnapLinux] Desktop session exited (code=$code, elapsed=${elapsed}ms).")

                // Automatic non-executable binary recovery ('/usr/bin/env' is not executable)
                if (code != 0 &&
                    !forceBypassEnv &&
                    autoRecoveryAttempt < 2 &&
                    SnapLinuxContainerEngine.isNotExecutableBinaryFailure(code, tailOut.toString())
                ) {
                    val repaired = SnapLinuxContainerEngine.repairGuestRootfsExecutablesAndSymlinks(
                        effectiveInstance.rootDir,
                        deepScanBinDirs = true
                    )
                    appendLog("[PROOT] Non-executable guest binary detected — repaired $repaired rootfs binaries and relaunching session directly via guest shell...")
                    deployDesktop(
                        context = context,
                        distro = effectiveInstance,
                        forceRestart = true,
                        autoRecoveryAttempt = autoRecoveryAttempt + 1,
                        forceBypassEnv = true
                    )
                    return@launch
                }

                // Automatic SIGSYS/seccomp recovery if container had seccomp bypass disabled
                if (code != 0 &&
                    !effectiveConfig.forceNoSeccomp &&
                    SnapLinuxHardeningAndProvisionEngine.isSeccompSigsysFailure(code, tailOut.toString())
                ) {
                    appendLog("[PROOT] Early SIGSYS detected during desktop session — enabling PROOT_NO_SECCOMP=1 and restarting...")
                    val updatedCfg = effectiveConfig.copy(forceNoSeccomp = true)
                    SnapLinuxContainerConfigStore.saveConfig(effectiveInstance.containerDir, updatedCfg)
                    deployDesktop(
                        context = context,
                        distro = effectiveInstance.copy(config = updatedCfg),
                        forceRestart = true,
                        autoRecoveryAttempt = autoRecoveryAttempt + 1,
                        forceBypassEnv = forceBypassEnv
                    )
                    return@launch
                }

                // Automatic 1-shot early-crash self-heal: purge corrupted XFCE/LXQt session cache + stale locks,
                // and fall back safely to LLVMPIPE_SAFE + forceNoSeccomp if a GPU route crashed before first frame.
                val crashedBeforeFirstFrame = !stopRequested &&
                    sessionGeneration.get() == myGeneration &&
                    autoRecoveryAttempt == 0 &&
                    evaluateEarlyCrash(code, elapsed, _state.value.hasFirstMappedFrame)
                if (crashedBeforeFirstFrame) {
                    val purged = clearStaleDesktopSessionCache(effectiveInstance.rootDir)
                    val healedCfg = effectiveConfig.copy(
                        safeModeForced = true,
                        gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE,
                        forceNoSeccomp = true
                    )
                    appendLog(
                        "[SnapLinux-AutoHeal] Desktop exited early (code=$code, ${elapsed}ms, 0 X11 windows). " +
                            "Cleared $purged stale session/lock file(s) and auto-relaunching in Safe Mode (llvmpipe)..."
                    )
                    deployDesktop(
                        context = context,
                        distro = effectiveInstance.copy(config = healedCfg),
                        forceRestart = true,
                        autoRecoveryAttempt = 1
                    )
                    return@launch
                }

                if (_state.value.phase == DesktopPhase.RUNNING || _state.value.phase == DesktopPhase.LAUNCHING_SESSION) {
                    val isEarlyCrash = evaluateEarlyCrash(code, elapsed, _state.value.hasFirstMappedFrame)
                    if (isEarlyCrash) {
                        appendLog("[SnapLinux ERROR] Desktop session exited prematurely (code=$code, elapsed=${elapsed}ms, 0 X11 windows mapped)")
                    }
                    val summary = when {
                        isEarlyCrash -> "Desktop exited prematurely after ${elapsed / 1000}s (code=$code, 0 X11 windows). Use Recovery Pills below."
                        code == 0 -> "Desktop session closed cleanly."
                        else -> "Desktop exited with code $code."
                    }
                    _state.value = _state.value.copy(
                        phase = if (isEarlyCrash || code != 0) DesktopPhase.ERROR else DesktopPhase.IDLE,
                        earlyCrashDetected = isEarlyCrash,
                        lastErrorSummary = if (isEarlyCrash || code != 0) summary else "",
                        statusMessage = summary
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val wasStopped = stopRequested || sessionGeneration.get() != myGeneration
                if (isIntentionalStreamInterrupt(err, _state.value.phase, wasStopped)) {
                    appendLog("[SnapLinux] Session stream ended cleanly on stop/restart.")
                    return@launch
                }
                val summary = "Failed to launch desktop: ${RootfsSafeIo.formatIoErrorSummary(err)}"
                appendLog("[SnapLinux ERROR] $summary")
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    earlyCrashDetected = true,
                    lastErrorSummary = summary,
                    statusMessage = summary
                )
            } finally {
                activeLaunchContainerIds.remove(effectiveInstance.containerId)
                launchedWid?.let { SessionProcessWatchdog.unregister(it) }
                launchedProc?.let { p ->
                    runCatching {
                        if (p.isAlive) p.destroy()
                        if (p.isAlive) p.destroyForcibly()
                    }
                }
                if (desktopProcess === launchedProc) desktopProcess = null
            }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val summary = RootfsSafeIo.formatIoErrorSummary(t)
                appendLog("[SnapLinux ERROR] $summary")
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    earlyCrashDetected = true,
                    lastErrorSummary = summary,
                    statusMessage = summary
                )
            }
            } finally {
                releaseLaunchLockIfOwner(effectiveInstance.containerId, launchToken)
            }
        }
    }

    // =========================================================================
    // SECTION 5: ONE-TAP EARLY-CRASH RECOVERY ACTIONS
    // =========================================================================

    /**
     * Purges corrupted DE saved-session state (`/root/.cache/sessions`) and stale ICE/X11 locks
     * that frequently cause XFCE4/LXQt session-manager crash loops after an unexpected termination.
     */
    fun clearStaleDesktopSessionCache(distroRoot: File): Int {
        var removed = 0
        val sessionsDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.cache/sessions")
        if (sessionsDir.isDirectory && !java.nio.file.Files.isSymbolicLink(sessionsDir.toPath())) {
            sessionsDir.listFiles()?.forEach { f ->
                if (runCatching { f.deleteRecursively() }.getOrDefault(false)) {
                    removed++
                }
            }
        }
        val iceDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "tmp/.ICE-unix")
        if (iceDir.isDirectory && !java.nio.file.Files.isSymbolicLink(iceDir.toPath())) {
            iceDir.listFiles()?.forEach { f ->
                if (RootfsSafeIo.unlinkQuietly(f.toPath())) {
                    removed++
                }
            }
        }
        runCatching { SnapLinuxContainerEngine.prepareGuestRuntimeBasics(distroRoot, cleanStaleSessionLocks = true) }
        return removed
    }

    fun retryProvision(context: Context) {
        val inst = activeInstance ?: return
        SnapLinuxHardeningAndProvisionEngine.clearWarmBootMarker(inst.rootDir)
        deployDesktop(context = context, distro = inst, forceRestart = true)
    }

    fun repairAptAndRetry(context: Context) {
        val inst = activeInstance ?: return
        scope.launch {
            try {
                val pm = SnapLinuxContainerEngine.detectPackageManager(inst.rootDir, inst.distro.pkgManager)
                val repairTitle = repairActionLabel(pm)
                _state.value = _state.value.copy(
                    earlyCrashDetected = false,
                    phase = DesktopPhase.INSTALLING_DESKTOP,
                    activePackageManager = pm,
                    bootStageIndex = 3,
                    bootStageLabel = "$repairTitle & Mirrors",
                    statusMessage = "Running non-destructive ${pm.binary} repair..."
                )
                appendLog("[SnapLinux-Repair] Starting non-destructive ${pm.binary} container repair...")
                val res = SnapLinuxHardeningAndProvisionEngine.repairContainer(
                    context = context,
                    instance = inst
                ) { line -> appendLog(line) }
                appendLog(
                    res.fold(
                        onSuccess = { "[SnapLinux-Repair] Repair completed (exit=${it.exitCode})." },
                        onFailure = { "[SnapLinux-Repair] Warning: ${it.message}" }
                    )
                )
                deployDesktop(context = context, distro = inst, forceRestart = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val summary = RootfsSafeIo.formatIoErrorSummary(t)
                appendLog("[SnapLinux-Repair ERROR] $summary")
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    earlyCrashDetected = true,
                    lastErrorSummary = summary,
                    statusMessage = summary
                )
            }
        }
    }

    fun bootSafeModeNow(context: Context) {
        val inst = activeInstance ?: return
        val safeCfg = inst.config.copy(
            safeModeForced = true,
            gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE,
            forceNoSeccomp = true
        )
        SnapLinuxContainerConfigStore.saveConfig(inst.containerDir, safeCfg)
        deployDesktop(context = context, distro = inst.copy(config = safeCfg), forceRestart = true)
    }

    fun requestSnapAiCrashDiagnosis(context: Context) {
        if (_state.value.isSnapAiDiagnosing) return
        val tailLines = _state.value.logs.takeLast(40)
        val joined = tailLines.joinToString("\n")
        val activePm = _state.value.activePackageManager
        _state.value = _state.value.copy(isSnapAiDiagnosing = true, snapAiDiagnosis = null)
        scope.launch {
            try {
                val quickRuleHint = diagnoseLinuxCrashHeuristics(joined, activePm)
                val crashReport = SnapAiLocalEngine.analyzeCrashLog(joined)
                val prompt = "Diagnose this Android PRoot SnapLinux crash in 3 concise bullet points and name the exact fix:\n$joined"
                val aiAnswer = runCatching {
                    SnapAiLocalEngine.queryLocalCompletion(prompt).getOrNull()?.takeIf { it.isNotBlank() }
                }.getOrNull()
                val formattedFallback = "[${crashReport.severity}] ${crashReport.rootCauseTitle}\n${quickRuleHint}"
                _state.value = _state.value.copy(
                    isSnapAiDiagnosing = false,
                    snapAiDiagnosis = aiAnswer ?: formattedFallback
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    isSnapAiDiagnosing = false,
                    snapAiDiagnosis = "Diagnosis unavailable: ${RootfsSafeIo.formatIoErrorSummary(t)}"
                )
            }
        }
    }

    fun diagnoseLinuxCrashHeuristics(
        logText: String,
        pm: SnapLinuxContainerEngine.PackageManagerKind = SnapLinuxContainerEngine.PackageManagerKind.APT
    ): String {
        val low = logText.lowercase()
        val inferredPm = when {
            low.contains("pacman") ||
                low.contains("keyring is not writable") ||
                low.contains("required key missing from keyring") ||
                low.contains("exists in filesystem") ->
                SnapLinuxContainerEngine.PackageManagerKind.PACMAN
            low.contains("apk ") || low.contains("(apk)") ->
                SnapLinuxContainerEngine.PackageManagerKind.APK
            low.contains("dnf ") || low.contains("(dnf)") ->
                SnapLinuxContainerEngine.PackageManagerKind.DNF
            else -> pm
        }
        val repairLabel = repairActionLabel(inferredPm)
        val hasRealGpuFault = low.contains("vk_error") ||
            low.contains("failed to load driver") ||
            low.contains("libgl error") ||
            low.contains("glxbad") ||
            low.contains("eglinitialize") ||
            low.contains("zink: could not") ||
            low.contains("dri2") && low.contains("failed") ||
            low.contains("freedreno") && (low.contains("error") || low.contains("fault") || low.contains("segfault"))
        return when {
            low.contains("exists in filesystem") ->
                "Pacman aborted because a pre-seeded desktop or config file already exists on disk. Tap '$repairLabel' to re-run Pacman with --overwrite '*' and finish installing the desktop."
            low.contains("keyring is not writable") ||
                low.contains("required key missing from keyring") ||
                low.contains("unknown trust") ||
                low.contains("pgp signature") ->
                "Arch Linux Pacman GPG keyring is unwritable or missing keys inside PRoot. Tap '$repairLabel' to harden /etc/pacman.conf (SigLevel = Never + DisableSandbox), clean keyring locks, and finish installing the desktop."
            low.contains("failed to commit transaction") ||
                low.contains("errors occurred, no packages were upgraded") ||
                low.contains("failed retrieving file") ||
                (low.contains("install failed (exit=") && !low.contains("exit=159")) ->
                "Package manager transaction failed during desktop provisioning. Tap '$repairLabel' to refresh official ARM64 mirrors, harden PRoot package config, and resume installation."
            low.contains("has no installation candidate") ->
                "Missing optional package candidate in this distro mirror. Tap '$repairLabel' to refresh clean official ARM64 mirrors and run the resilient 3-tier installer."
            low.contains("bad system call") || low.contains("sigsys") || low.contains("exit=159") ->
                "Android kernel seccomp rejected a PRoot syscall (SIGSYS/159). Enable PROOT_NO_SECCOMP=1 in Container Config or tap 'Boot Safe Mode (llvmpipe)'."
            low.contains("could not get lock") ||
                low.contains("dpkg was interrupted") ||
                low.contains("unable to lock database") ||
                low.contains("db.lck") ->
                "Interrupted package manager lock from an earlier aborted run. Tap '$repairLabel' to clear stale locks and finish package configuration."
            hasRealGpuFault ->
                "GPU driver mismatch on this device. Tap 'Boot Safe Mode (llvmpipe)' to start cleanly using software OpenGL."
            low.contains("cannot open display") || low.contains("connection refused") ->
                "X11 display handshake timed out on 127.0.0.1:10+. Tap 'Retry Provision' to restart SNAPVM-X11 and reconnect."
            else ->
                "Check the last 40 log lines above. Recommended order: 1) Tap '$repairLabel', 2) Tap 'Boot Safe Mode (llvmpipe)', or 3) Open SnapShell to inspect /tmp/xfwm4.log."
        }
    }

    /**
     * Persists a live container configuration update from inside the Viewer Options drawer or the
     * full Container Configuration sheet, regenerates XFCE4/theme/layout scripts, and either applies
     * live (`xrandr`/`xfce4-panel -r`) or immediately restarts the active session.
     */
    fun applyLiveConfigUpdate(
        context: Context,
        updatedConfig: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig,
        restartNow: Boolean = false
    ) {
        val inst = activeInstance ?: return

        scope.launch {
            try {
                val deviceProfile = runCatching { UniversalDeviceProfiler.probeDevice(context) }.getOrNull()
                val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                val savedRes = SnapLinuxContainerEngine.saveAndApplyContainerConfig(
                    filesDir = context.filesDir,
                    instance = inst,
                    updatedConfig = updatedConfig,
                    isAdrenoGpu = isAdreno
                )
                val savedInst = savedRes.getOrNull() ?: return@launch
                activeInstance = savedInst
                val backendChanged = savedInst.config.displayBackend != _state.value.activeDisplayBackend
                val resChanged = savedInst.config.screenWidth != _state.value.screenWidth ||
                    savedInst.config.screenHeight != _state.value.screenHeight ||
                    savedInst.config.dpi != _state.value.dpi ||
                    savedInst.config.safeModeForced != _state.value.safeModeActive ||
                    backendChanged

                _state.value = _state.value.copy(
                    activeDistroName = savedInst.displayTitle,
                    scalingMode = savedInst.config.scalingMode,
                    desktopLayout = savedInst.config.desktopLayout,
                    safeModeActive = savedInst.config.safeModeForced,
                    activeConfig = savedInst.config,
                    needsRestartForDisplay = if (restartNow || backendChanged) false else (resChanged || _state.value.needsRestartForDisplay)
                )
                appendLog("[SnapLinux-Config] Saved config.json (${savedInst.config.displayBackend.label}, ${savedInst.config.resolutionLabel}, ${savedInst.config.dpi} DPI, ${savedInst.config.desktopLayout.label}).")

                if (restartNow || backendChanged) {
                    deployDesktop(context = context, distro = savedInst, forceRestart = true)
                } else {
                    // Live hot-apply layout & xrandr hint inside running PRoot without dropping open apps
                    val activeDisp = if (_state.value.activeDisplayBackend == SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC) {
                        ":${_state.value.displayNumber}"
                    } else {
                        activeDisplayLease?.displayEnvTcp ?: "127.0.0.1:${_state.value.displayNumber}"
                    }
                    activeVncClient?.sendSetDesktopSize(savedInst.config.screenWidth, savedInst.config.screenHeight)
                    val liveCmd = buildString {
                        append("export DISPLAY=$activeDisp; ")
                        append("if command -v xrandr >/dev/null 2>&1; then xrandr --fb ${savedInst.config.screenWidth}x${savedInst.config.screenHeight} 2>/dev/null || true; fi; ")
                        append("if command -v xrdb >/dev/null 2>&1 && [ -f /root/.Xresources ]; then xrdb -merge /root/.Xresources 2>/dev/null || true; fi; ")
                        append("if command -v xfce4-panel >/dev/null 2>&1; then xfce4-panel -r >/dev/null 2>&1 & fi; ")
                        append("if command -v xfdesktop >/dev/null 2>&1; then xfdesktop --reload >/dev/null 2>&1 & fi")
                    }
                    SnapLinuxContainerEngine.runProotCommandStreaming(
                        context = context,
                        distroRoot = savedInst.rootDir,
                        shellCommand = liveCmd,
                        processTag = "snaplinux_live_apply"
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                appendLog("[SnapLinux-Config ERROR] ${RootfsSafeIo.formatIoErrorSummary(t)}")
            }
        }
    }

    /**
     * Switches the desktop layout live (`Win11 Centered`, `Classic`, `macOS Dock`, `Ubuntu Left Dock`),
     * persists to `config.json`, rewrites `xfce4-panel.xml`, and reloads `xfce4-panel -r`.
     */
    fun applyLiveDesktopLayout(
        context: Context,
        layout: SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout
    ) {
        val cfg = _state.value.activeConfig ?: activeInstance?.config ?: return
        applyLiveConfigUpdate(context, cfg.copy(desktopLayout = layout), restartNow = false)
    }

    /**
     * Applies a warm color temperature (`6500K` off, `4500K` warm, `3500K` night) via `sct` / `xrandr`
     * on `Dispatchers.IO`.
     */
    fun applyNightLight(context: Context, kelvin: Int) {
        val clamped = kelvin.coerceIn(2500, 6500)
        _state.value = _state.value.copy(nightLightKelvin = clamped)
        val inst = activeInstance ?: return
        val gamma = when {
            clamped <= 3600 -> "1.0:0.78:0.56"
            clamped <= 4800 -> "1.0:0.89:0.74"
            else -> "1.0:1.0:1.0"
        }
        scope.launch {
            try {
                val activeDisp = if (_state.value.activeDisplayBackend == SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC) {
                    ":${_state.value.displayNumber}"
                } else {
                    activeDisplayLease?.displayEnvTcp ?: "127.0.0.1:${_state.value.displayNumber}"
                }
                val cmd = "export DISPLAY=$activeDisp; " +
                    "if command -v sct >/dev/null 2>&1; then sct $clamped 2>/dev/null || true; " +
                    "elif command -v xrandr >/dev/null 2>&1; then xrandr --output default --gamma $gamma 2>/dev/null || true; fi"
                SnapLinuxContainerEngine.runProotCommandStreaming(
                    context = context,
                    distroRoot = inst.rootDir,
                    shellCommand = cmd,
                    processTag = "snaplinux_night_light"
                )
                appendLog("[SNAPVM-X11] Night Light set to ${clamped}K (gamma=$gamma).")
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                appendLog("[SNAPVM-X11 WARN] Night Light update skipped: ${RootfsSafeIo.formatIoErrorSummary(t)}")
            }
        }
    }

    /**
     * Toggles Safe Mode (`llvmpipe` software GL) in `config.json` and restarts the active session cleanly.
     */
    fun toggleSafeMode(context: Context) {
        val cfg = _state.value.activeConfig ?: activeInstance?.config ?: return
        applyLiveConfigUpdate(context, cfg.copy(safeModeForced = !cfg.safeModeForced), restartNow = true)
    }

    /**
     * Installs or repairs `ffmpeg`, `mpv`, and `libpulse0` inside the active Linux
     * container on demand so local MP4/VP9/AV1 playback and SnapOS Video Player work cleanly.
     */
    fun installVideoCodecsInActiveContainer(
        context: Context,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val instance = activeInstance ?: run {
            onComplete(false, "No active Linux container.")
            return
        }
        val cfg = _state.value.activeConfig ?: instance.config
        val pm = SnapLinuxContainerEngine.detectPackageManager(instance.rootDir, instance.distro.pkgManager)
        val isAdreno = VulkanDriverManager.probeHostGpu(allowEglProbe = false).family.supportsTurnip
        appendLog("[SNAP-VIDEO] Starting FFmpeg + MPV local video codec installation (${pm.binary})...")
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                SnapLinuxHardeningAndProvisionEngine.writeQuickVideoCodecsInstallScript(instance.rootDir, pm)
                SnapLinuxPowerOsSuiteEngine.installProotSafeFirefoxPerformanceProfile(instance.rootDir)
                SnapLinuxContainerEngine.runProotScriptFileStreaming(
                    context = context.applicationContext,
                    distroRoot = instance.rootDir,
                    guestScriptPath = SnapLinuxHardeningAndProvisionEngine.QUICK_VIDEO_CODECS_INSTALL_GUEST_PATH,
                    processTag = "snaplinux_video_codecs_manual",
                    config = cfg,
                    isAdrenoGpu = isAdreno
                ) { line ->
                    appendLog(line)
                }
                SnapLinuxHardeningAndProvisionEngine.hasVideoCodecStack(instance.rootDir)
            }
            val ok = result.getOrDefault(false)
            val msg = if (ok) {
                "FFmpeg + MPV video codecs installed! Reload Firefox or open SnapOS Video Player."
            } else {
                "Video codec install finished with warnings — check Live Logs."
            }
            appendLog("[SNAP-VIDEO] $msg")
            withContext(Dispatchers.Main) {
                onComplete(ok, msg)
            }
        }
    }

    /**
     * Returns true when `ffmpeg` and `mpv` are installed in the currently active Linux container.
     */
    fun hasVideoCodecsInActiveContainer(): Boolean {
        val rootDir = activeInstance?.rootDir ?: return false
        return SnapLinuxHardeningAndProvisionEngine.hasVideoCodecStack(rootDir)
    }

    /**
     * Launches `/usr/local/bin/snap-video <urlOrPath>` inside the live running Linux X11 desktop session.
     */
    fun launchVideoInActiveDesktop(
        context: Context,
        targetUrlOrPath: String,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val instance = activeInstance ?: run {
            onResult(false, "Start a Linux Desktop container first.")
            return
        }
        val trimmed = targetUrlOrPath.trim()
        if (trimmed.isEmpty()) {
            onResult(false, "Enter a video URL or file path.")
            return
        }
        val cfg = _state.value.activeConfig ?: instance.config
        val dispNum = _state.value.displayNumber
        val activeDisp = if (_state.value.activeDisplayBackend == SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC) {
            ":$dispNum"
        } else {
            activeDisplayLease?.displayEnvTcp ?: "127.0.0.1:$dispNum"
        }
        val isAdreno = VulkanDriverManager.probeHostGpu(allowEglProbe = false).family.supportsTurnip
        val singleQuoted = "'" + trimmed.replace("'", "'\\''") + "'"
        appendLog("[SNAP-VIDEO] Launching SnapOS Video Player on DISPLAY=$activeDisp -> $trimmed")
        scope.launch(Dispatchers.IO) {
            val launched = runCatching {
                val prootBin = SnapLinuxContainerEngine.ensureProotBinary(context.applicationContext) {
                    appendLog(it)
                }.getOrThrow()
                val (cmd, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                    prootBinary = prootBin,
                    filesDir = context.filesDir,
                    cacheDir = context.cacheDir,
                    distroRoot = instance.rootDir,
                    guestCommand = listOf("/bin/sh", "-c", "/usr/local/bin/snap-video $singleQuoted"),
                    extraEnv = mapOf(
                        "DISPLAY" to activeDisp,
                        "PULSE_SERVER" to "tcp:127.0.0.1:4713"
                    ),
                    config = cfg,
                    isAdrenoGpu = isAdreno,
                    displayNumber = dispNum
                )
                val pb = ProcessBuilder(cmd)
                    .directory(instance.rootDir)
                    .redirectErrorStream(true)
                pb.environment().putAll(hostEnv)
                val proc = pb.start()
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        proc.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                if (line.isNotBlank()) appendLog("[SNAP-VIDEO] $line")
                            }
                        }
                    }
                }
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                onResult(
                    launched,
                    if (launched) "Launched in SnapOS Video Player (MPV)" else "Could not start SnapOS Video Player."
                )
            }
        }
    }

    /**
     * Live Auto-Fit Resolution for Portrait & Landscape: resizes the active display server
     * (via RFB `SetDesktopSize` -> X.Org RandR 1.5 for `Xtigervnc`, or `WinlatorXServer.resizeScreen`)
     * so XFCE/LXQt and open Linux windows adapt seamlessly to portrait or landscape without restarting!
     */
    fun applyAutoFitResolution(viewportWidthPx: Int, viewportHeightPx: Int) {
        if (viewportWidthPx < 320 || viewportHeightPx < 320) return
        val vnc = activeVncClient
        val srv = activeXServer
        if (vnc == null && srv == null) return
        if (!_state.value.autoFitOrientation) return
        val (targetW, targetH) = SnapLinuxContainerConfigStore.computeAutoFitResolution(
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx
        )
        if (targetW < 480 || targetH < 480) return
        val (curW, curH) = if (vnc != null) {
            val sz = vnc.currentFramebufferSize()
            if (sz.first > 0 && sz.second > 0) sz else (_state.value.screenWidth to _state.value.screenHeight)
        } else {
            srv!!.screenWidth to srv.screenHeight
        }
        if (curW == targetW && curH == targetH) return
        autoFitResizeJob?.cancel()
        autoFitResizeJob = scope.launch {
            val now = System.currentTimeMillis()
            val readyAt = desktopSessionReadyAtMs
            val settleRemaining = if (readyAt > 0L) (1_800L - (now - readyAt)).coerceAtLeast(0L) else 1_800L
            val minIntervalRemaining = (700L - (now - lastAutoFitSentAtMs)).coerceAtLeast(0L)
            val delayMs = maxOf(450L, settleRemaining, minIntervalRemaining)
            kotlinx.coroutines.delay(delayMs)
            if (!_state.value.autoFitOrientation) return@launch
            val liveVnc = activeVncClient
            if (liveVnc != null) {
                val (lw, lh) = liveVnc.currentFramebufferSize()
                if (lw == targetW && lh == targetH) return@launch
                if (liveVnc.sendSetDesktopSize(targetW, targetH)) {
                    lastAutoFitSentAtMs = System.currentTimeMillis()
                    _state.update { cur ->
                        cur.copy(
                            screenWidth = targetW,
                            screenHeight = targetH,
                            needsRestartForDisplay = false
                        )
                    }
                    appendLog("[XORG-NATIVE] Auto-Fit RFB SetDesktopSize -> ${targetW}×${targetH} (${if (targetH > targetW) "Portrait" else "Landscape"})")
                }
                return@launch
            }
            val currentSrv = activeXServer ?: return@launch
            if (currentSrv.screenWidth == targetW && currentSrv.screenHeight == targetH) return@launch
            val changed = currentSrv.resizeScreen(targetW, targetH)
            if (changed) {
                _state.update { cur ->
                    cur.copy(
                        screenWidth = targetW,
                        screenHeight = targetH,
                        needsRestartForDisplay = false
                    )
                }
                appendLog("[SNAPVM-X11] Auto-Fit live orientation -> ${targetW}×${targetH} (${if (targetH > targetW) "Portrait" else "Landscape"})")
            }
        }
    }

    fun setAutoFitOrientation(enabled: Boolean) {
        _state.update { cur ->
            cur.copy(
                autoFitOrientation = enabled,
                activeConfig = cur.activeConfig?.copy(autoFitOrientation = enabled)
            )
        }
        persistQuickToggle { it.copy(autoFitOrientation = enabled) }
    }

    fun setShowLivePerfHud(enabled: Boolean) {
        _state.update { cur ->
            cur.copy(
                showLivePerfHud = enabled,
                activeConfig = cur.activeConfig?.copy(showLivePerfHud = enabled)
            )
        }
        persistQuickToggle { it.copy(showLivePerfHud = enabled) }
    }

    fun setAutoSyncClipboard(enabled: Boolean) {
        _state.update { cur ->
            cur.copy(
                autoSyncClipboard = enabled,
                activeConfig = cur.activeConfig?.copy(autoSyncClipboard = enabled)
            )
        }
        persistQuickToggle { it.copy(autoSyncClipboard = enabled) }
    }

    private fun persistQuickToggle(
        transform: (SnapLinuxContainerConfigStore.SnapLinuxContainerConfig) -> SnapLinuxContainerConfigStore.SnapLinuxContainerConfig
    ) {
        val inst = activeInstance ?: return
        val nextCfg = transform(inst.config)
        activeInstance = inst.copy(config = nextCfg)
        scope.launch {
            runCatching { SnapLinuxContainerConfigStore.saveConfig(inst.containerDir, nextCfg) }
        }
    }

    /**
     * Persists lightweight fast-resume state (resolution, open window titles) when minimizing or pausing.
     */
    fun saveFastResumeStateNow() {
        val inst = activeInstance ?: return
        val cur = _state.value
        val openTitles = activeXServer?.mappedWindows?.value?.map { it.title }.orEmpty()
        scope.launch {
            runCatching {
                SnapLinuxFastSnapshotEngine.saveResumeState(
                    containerDir = inst.containerDir,
                    state = SnapLinuxFastSnapshotEngine.FastResumeState(
                        containerId = inst.containerId,
                        savedAtMs = System.currentTimeMillis(),
                        screenWidth = cur.screenWidth,
                        screenHeight = cur.screenHeight,
                        dpi = cur.dpi,
                        openWindows = openTitles
                    )
                )
            }
        }
    }

    /**
     * Creates a 1–2 second Fast Workspace Checkpoint of the active Linux container.
     */
    suspend fun createFastCheckpoint(label: String = ""): Result<SnapLinuxFastSnapshotEngine.FastCheckpoint> =
        withContext(Dispatchers.IO) {
            val inst = activeInstance
                ?: return@withContext Result.failure(IllegalStateException("No active Linux container"))
            val cur = _state.value
            val openTitles = activeXServer?.mappedWindows?.value?.map { it.title }.orEmpty()
            val res = SnapLinuxFastSnapshotEngine.createFastCheckpoint(
                containerDir = inst.containerDir,
                label = label,
                openWindowTitles = openTitles,
                screenWidth = cur.screenWidth,
                screenHeight = cur.screenHeight
            )
            res.onSuccess { chk ->
                appendLog("[SnapLinux-Snapshot] Saved fast checkpoint '${chk.label}' (${chk.formattedSize}, ${chk.fileCount} files).")
            }
            res
        }

    /**
     * Restores a Fast Checkpoint and immediately warm-resumes the Linux desktop session.
     */
    fun restoreCheckpointAndFastResume(
        context: Context,
        checkpointId: String,
        onComplete: (Result<SnapLinuxFastSnapshotEngine.FastCheckpoint>) -> Unit = {}
    ) {
        val inst = activeInstance ?: run {
            onComplete(Result.failure(IllegalStateException("No active Linux container")))
            return
        }
        scope.launch {
            val res = SnapLinuxFastSnapshotEngine.restoreFastCheckpoint(inst.containerDir, checkpointId)
            res.onSuccess { chk ->
                appendLog("[SnapLinux-Snapshot] Restored '${chk.label}' — triggering fast warm-resume...")
                val freshCfg = SnapLinuxContainerConfigStore.loadConfig(inst.containerDir) ?: inst.config
                val resumedInst = inst.copy(config = freshCfg, desktopProfile = freshCfg.desktopProfile)
                activeInstance = resumedInst
                deployDesktop(
                    context = context,
                    distro = resumedInst,
                    forceRestart = true
                )
            }.onFailure { err ->
                appendLog("[SnapLinux-Snapshot ERROR] Restore failed: ${err.message}")
            }
            withContext(Dispatchers.Main) {
                onComplete(res)
            }
        }
    }

    /**
     * Restarts the currently running Linux container with its latest saved `config.json`.
     */
    fun restartActiveSession(context: Context) {
        val inst = activeInstance ?: return
        val appCtx = context.applicationContext
        scope.launch {
            val freshCfg = SnapLinuxContainerConfigStore.loadConfig(inst.containerDir) ?: inst.config
            deployDesktop(
                context = appCtx,
                distro = inst.copy(config = freshCfg, desktopProfile = freshCfg.desktopProfile),
                forceRestart = true
            )
        }
    }

    suspend fun stopDesktop() = withContext(Dispatchers.IO) {
        stopRequested = true
        sessionGeneration.incrementAndGet()
        launchJob?.cancel()
        launchJob = null
        stopInternal(clearLogs = false)
        _state.value = _state.value.copy(
            phase = DesktopPhase.IDLE,
            isViewerOpen = false,
            isFullscreen = false,
            needsRestartForDisplay = false,
            clientCount = 0,
            statusMessage = "SnapLinux desktop stopped."
        )
    }

    private fun stopInternal(clearLogs: Boolean) {
        stopRequested = true
        pendingDeferredCodecAction = null
        deferredCodecsJob?.cancel()
        deferredCodecsJob = null
        autoFitResizeJob?.cancel()
        autoFitResizeJob = null
        desktopSessionReadyAtMs = 0L
        lastAutoFitSentAtMs = 0L
        val rootDirSnapshot = activeInstance?.rootDir
        val xorgPid = rootDirSnapshot?.let { readVerifiedXorgVncPid(it) }
        val p = desktopProcess
        desktopProcess = null
        if (p != null) {
            runCatching {
                if (p.isAlive) {
                    p.destroy()
                    var waitedMs = 0L
                    while (p.isAlive && waitedMs < 900L) {
                        Thread.sleep(50L)
                        waitedMs += 50L
                    }
                }
                if (p.isAlive) p.destroyForcibly()
            }
        }
        // Explicitly reap any detached Xtigervnc/Xvnc child recorded in tmp/xorg-vnc.pid so
        // warm restarts reuse :10/5910 cleanly instead of leaking ports :11, :12, ...
        if (xorgPid != null && xorgPid > 1) {
            runCatching {
                if (isPidMatchingXorgVnc(xorgPid)) {
                    android.os.Process.sendSignal(xorgPid, android.system.OsConstants.SIGTERM)
                    var waitedMs = 0L
                    while (isPidMatchingXorgVnc(xorgPid) && waitedMs < 600L) {
                        Thread.sleep(50L)
                        waitedMs += 50L
                    }
                    if (isPidMatchingXorgVnc(xorgPid)) {
                        android.os.Process.sendSignal(xorgPid, android.os.Process.SIGNAL_KILL)
                    }
                }
            }
        }
        rootDirSnapshot?.let { root ->
            runCatching { File(root, "tmp/xorg-vnc.pid").delete() }
        }
        watchdogId?.let { SessionProcessWatchdog.unregister(it) }
        watchdogId = null

        vncObserverJob?.cancel()
        vncObserverJob = null
        val vnc = activeVncClient
        activeVncClient = null
        _activeVncClientFlow.value = null
        val prevFrameListener = vncFrameListener
        vncFrameListener = null
        if (vnc != null) {
            if (prevFrameListener != null) {
                runCatching { vnc.removeNativeFrameListener(prevFrameListener) }
            }
            runCatching { vnc.disconnect(clearFramebuffer = true) }
        }

        val srv = activeXServer
        activeXServer = null
        _activeXServerFlow.value = null
        if (srv != null) {
            runCatching { srv.stop() }
        }
        activeDisplayLease?.let { lease ->
            activeDisplayLease = null
            SnapDisplayPortPool.releaseLinuxDisplay(lease.ownerId)
            // Clean stale X11 lock, socket, and D-Bus sockets so warm reboots never collide
            rootDirSnapshot?.let { root ->
                runCatching {
                    val tmp = File(root, "tmp")
                    File(tmp, ".X${lease.displayNumber}-lock").delete()
                    File(tmp, ".X11-unix/X${lease.displayNumber}").delete()
                    File(tmp, "xorg-vnc.pid").delete()
                    tmp.listFiles()?.forEach { child ->
                        if (child.name.startsWith("dbus-")) RootfsSafeIo.unlinkQuietly(child.toPath())
                    }
                }
            }
        }
        if (clearLogs) {
            _state.value = DesktopSessionState()
        }
        activeInstance?.let { inst ->
            SnapVirgl3dSidecar.stop("linux_${inst.containerId}")
        }
        stopLiveLinuxDnsHotSync()
        if (SnapDisplayPortPool.activeSessions.value.isEmpty()) {
            runCatching { WineAudioBridgeServer.stop() }
            runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.stop() }
            lastAppContext?.let { ctx ->
                runCatching { com.ruralerides.snapvm.service.SnapVmSessionService.stop(ctx) }
            }
        }
        if (!WineAudioBridgeServer.isRunning()) {
            WineAudioBridgeServer.unregisterAudioRouteCallback()
        }
    }

    @Volatile
    private var lastAppContext: Context? = null

    @Volatile
    private var liveLinuxDnsSync: AndroidHostDnsSync? = null

    /**
     * Registers a live Android [ConnectivityManager.NetworkCallback] that atomically refreshes
     * `<distroRoot>/etc/resolv.conf` whenever Wi-Fi / 5G / VPN networks switch while a container runs.
     */
    fun startLiveLinuxDnsHotSync(context: Context, distroRoot: File) {
        lastAppContext = context.applicationContext
        stopLiveLinuxDnsHotSync()
        val sync = AndroidHostDnsSync(context.applicationContext)
        liveLinuxDnsSync = sync
        runCatching {
            val initial = sync.syncNow()
            writeGuestResolvConfAtomic(distroRoot, initial.activeDnsServers)
            sync.startLiveMonitoring { result ->
                writeGuestResolvConfAtomic(distroRoot, result.activeDnsServers)
                appendLog("[SNAPVM-DNS] Hot-synced /etc/resolv.conf (${result.activeDnsServers.joinToString(",")})")
            }
        }
    }

    fun stopLiveLinuxDnsHotSync() {
        val prev = liveLinuxDnsSync
        liveLinuxDnsSync = null
        runCatching { prev?.stopLiveMonitoring() }
    }

    fun writeGuestResolvConfAtomic(distroRoot: File, dnsServers: List<String>) {
        val content = AndroidHostDnsSync.buildResolvConfContent(dnsServers)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/resolv.conf", content)
    }

    private fun readVerifiedXorgVncPid(rootDir: File): Int? {
        val pidFile = File(rootDir, "tmp/xorg-vnc.pid")
        if (!pidFile.isFile) return null
        val pid = runCatching { pidFile.readText(Charsets.UTF_8).trim().toIntOrNull() }.getOrNull()
        return pid?.takeIf { it > 1 && isPidMatchingXorgVnc(it) }
    }

    private fun isPidMatchingXorgVnc(pid: Int): Boolean {
        val cmdlineFile = File("/proc/$pid/cmdline")
        if (!cmdlineFile.isFile) return false
        val cmd = runCatching { cmdlineFile.readText(Charsets.UTF_8) }.getOrDefault("")
        return cmd.contains("Xtigervnc", ignoreCase = true) || cmd.contains("Xvnc", ignoreCase = true)
    }
}
