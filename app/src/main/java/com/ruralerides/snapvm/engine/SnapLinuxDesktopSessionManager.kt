package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    data class DesktopSessionState(
        val phase: DesktopPhase = DesktopPhase.IDLE,
        val activeContainerId: String? = null,
        val activeDistroId: String? = null,
        val activeDistroName: String = "",
        val desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
        val statusMessage: String = "Ready to deploy Linux GUI desktop.",
        val isViewerOpen: Boolean = false,
        val isFullscreen: Boolean = false,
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
        val activeConfig: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig? = null,
        val logs: List<String> = emptyList()
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(DesktopSessionState())
    val state: StateFlow<DesktopSessionState> = _state.asStateFlow()

    @Volatile
    var activeXServer: WinlatorXServer? = null
        private set

    @Volatile
    var activeInstance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance? = null
        private set

    @Volatile
    private var desktopProcess: Process? = null

    private var launchJob: Job? = null
    private var watchdogId: String? = null

    private fun appendLog(line: String) {
        val current = _state.value.logs
        val next = (current + line).takeLast(300)
        _state.value = _state.value.copy(logs = next)
    }

    fun openViewer() {
        if (activeXServer != null) {
            _state.value = _state.value.copy(isViewerOpen = true)
        }
    }

    fun minimizeViewer() {
        _state.value = _state.value.copy(isViewerOpen = false, isFullscreen = false)
    }

    fun setFullscreen(fullscreen: Boolean) {
        _state.value = _state.value.copy(isFullscreen = fullscreen)
    }

    fun toggleFullscreen() {
        _state.value = _state.value.copy(isFullscreen = !_state.value.isFullscreen)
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

    /**
     * Builds the guest command string launched inside PRoot to start the selected Desktop Environment.
     *
     * CRITICAL BORDERLESS DESKTOP FIX:
     * For XFCE4, starts `xfwm4 --compositor=off --daemon` FIRST and waits until the window manager
     * registers on SNAPVM-X11 before launching `xfce4-panel` and `xfdesktop --disable-wm-check`,
     * preventing `xfdesktop` from ever rendering inside a separate framed "Desktop" window!
     */
    fun buildDesktopSessionShellCommand(
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        enableConkyHud: Boolean = false
    ): String {
        val startCmd = desktopProfile.startCommand
        return buildString {
            append("export DISPLAY=127.0.0.1:0; ")
            append("export PULSE_SERVER=tcp:127.0.0.1:4713; ")
            append("export XDG_RUNTIME_DIR=/tmp; ")
            append("export XDG_CURRENT_DESKTOP=XFCE; ")
            append("if [ -f /etc/profile.d/snapvm_hidpi.sh ]; then . /etc/profile.d/snapvm_hidpi.sh; fi; ")
            append("if [ -f /root/.Xresources ] && command -v xrdb >/dev/null 2>&1; then xrdb -merge /root/.Xresources 2>/dev/null || true; fi; ")
            append("if command -v gio >/dev/null 2>&1; then ")
            append("for f in /root/Desktop/*.desktop; do [ -f \"\$f\" ] && gio set \"\$f\" metadata::trusted true 2>/dev/null || true; done; ")
            append("fi; ")
            append("if [ -x /root/.config/snapos/on_boot.sh ]; then /root/.config/snapos/on_boot.sh >/tmp/snapos_onboot.log 2>&1 & fi; ")
            if (desktopProfile == SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20) {
                val xfceBody = buildString {
                    append("if command -v xfconfd >/dev/null 2>&1; then xfconfd >/dev/null 2>&1 & fi; ")
                    append("if command -v xfwm4 >/dev/null 2>&1; then ")
                    append("xfwm4 --compositor=off --daemon >/tmp/xfwm4.log 2>&1 & ")
                    append("i=0; while [ \$i -lt 20 ]; do pgrep -x xfwm4 >/dev/null 2>&1 && break; sleep 0.1; i=\$((i+1)); done; ")
                    append("if command -v xfce4-panel >/dev/null 2>&1; then xfce4-panel --disable-wm-check >/tmp/xfce4-panel.log 2>&1 & fi; ")
                    append("if command -v xfdesktop >/dev/null 2>&1; then xfdesktop --disable-wm-check >/tmp/xfdesktop.log 2>&1 & fi; ")
                    append("if command -v xfce4-notifyd >/dev/null 2>&1; then xfce4-notifyd >/dev/null 2>&1 & fi; ")
                    if (enableConkyHud) {
                        append("if command -v conky >/dev/null 2>&1; then conky -d -c /root/.config/conky/conky.conf >/dev/null 2>&1 & fi; ")
                    }
                    append("wait; ")
                    append("else exec startxfce4; fi")
                }
                append("if command -v dbus-run-session >/dev/null 2>&1; then ")
                append("exec dbus-run-session -- sh -c '$xfceBody'; ")
                append("else ")
                append(xfceBody)
                append("fi")
            } else {
                append("if command -v dbus-run-session >/dev/null 2>&1; then ")
                append("exec dbus-run-session -- $startCmd; ")
                append("else ")
                append("exec $startCmd; ")
                append("fi")
            }
        }
    }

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
        dpi: Int = distro.config.dpi
    ) {
        val effectiveConfig = distro.config.copy(
            desktopProfileId = desktopProfile.id,
            themeId = themeId,
            screenWidth = screenWidth.coerceIn(640, 4096),
            screenHeight = screenHeight.coerceIn(480, 2160),
            dpi = dpi.coerceIn(96, 240)
        )
        val effectiveInstance = distro.copy(
            desktopProfile = desktopProfile,
            hidpiScale = effectiveConfig.hidpiScale,
            config = effectiveConfig
        )
        activeInstance = effectiveInstance

        launchJob?.cancel()
        launchJob = scope.launch {
            val deviceProfile = runCatching { UniversalDeviceProfiler.probeDevice(context) }.getOrNull()
            val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
            stopInternal(clearLogs = false)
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
                activeConfig = effectiveConfig,
                logs = listOf(
                    "[SNAPVM-X11] Deploying '${effectiveInstance.displayTitle}' (${effectiveInstance.distro.displayName} • ${desktopProfile.label} • ${effectiveConfig.resolutionLabel} @ ${effectiveConfig.dpi} DPI)..."
                )
            )

            // 1. Start PulseAudio bridge (127.0.0.1:4713) when enabled
            if (effectiveConfig.pulseAudioEnabled) {
                val audioOk = WineAudioBridgeServer.start(preferredPort = 4713) { msg ->
                    appendLog(msg)
                }
                appendLog("[SNAPVM-AUDIO] PulseAudio bridge started=$audioOk endpoint=${WineAudioBridgeServer.currentServerEndpoint()}")
            } else {
                appendLog("[SNAPVM-AUDIO] PulseAudio disabled in container config.")
            }

            // 2. Start embedded SNAPVM-X11 server (127.0.0.1:6000 -> DISPLAY=127.0.0.1:0 + rootfs /tmp/.X11-unix/X0)
            val guestTmpDir = File(effectiveInstance.rootDir, "tmp").apply { mkdirs() }
            val xServer = WinlatorXServer(
                screenWidth = effectiveConfig.screenWidth,
                screenHeight = effectiveConfig.screenHeight,
                displayNumber = 0,
                containerName = "${effectiveInstance.displayTitle} • SnapOS",
                ownerName = AppBrandConfig.CREATOR_NAME,
                onLog = { level, msg ->
                    if (level == "E" || level == "W" || msg.contains("connected", ignoreCase = true) || msg.contains("listening", ignoreCase = true)) {
                        appendLog("[SNAPVM-X11] $msg")
                    }
                },
                onClientConnected = { clientId ->
                    val nextCount = _state.value.clientCount + 1
                    _state.value = _state.value.copy(
                        clientCount = nextCount,
                        phase = DesktopPhase.RUNNING,
                        statusMessage = "${effectiveInstance.displayTitle} Live ($nextCount X11 clients • ${effectiveConfig.resolutionLabel})"
                    )
                    appendLog("[SNAPVM-X11] X11 client #$clientId connected to DISPLAY=127.0.0.1:0")
                },
                clipboardTextProvider = { SnapApiBridgeServer.readClipboardText(context) },
                onClipboardTextCopied = { txt -> SnapApiBridgeServer.writeClipboardText(context, txt) },
                tmpDirsForSocketCleanup = listOf(guestTmpDir),
                filesystemUnixTmpDir = guestTmpDir
            )
            if (!xServer.start()) {
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    statusMessage = "Failed to bind SNAPVM-X11 server on 127.0.0.1:6000"
                )
                appendLog("[SNAPVM-X11 ERROR] Could not start embedded X11 display server.")
                return@launch
            }
            activeXServer = xServer
            appendLog("[SNAPVM-X11] Listening on DISPLAY=${xServer.displayEnvValue} (TCP ${xServer.tcpPort}, ${effectiveConfig.resolutionLabel})")

            // 3. Provision ARM64 proot binary
            val prootRes = SnapLinuxContainerEngine.ensureArm64ProotBinary(context) { line ->
                appendLog(line)
            }
            val prootBin = prootRes.getOrElse { err ->
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    statusMessage = "PRoot unavailable: ${err.message}"
                )
                return@launch
            }

            // 4. Refresh DNS, machine-id, HiDPI, Theme, SVG Icons, Wallpaper, Borderless XFCE4 XMLs & Power-OS Suite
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
                onBootScript = effectiveConfig.onBootScript
            )
            appendLog("[SnapOS-Theme] Applied ${effectiveConfig.themeId.displayName} + ${effectiveConfig.desktopLayout.label} borderless layout.")

            // 5. Check if desktop binary exists; if missing, run real package manager install inside PRoot!
            if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY &&
                !SnapLinuxContainerEngine.hasGuestBinary(effectiveInstance.rootDir, desktopProfile.binaryCheckName)
            ) {
                val pm = SnapLinuxContainerEngine.detectPackageManager(effectiveInstance.rootDir, effectiveInstance.distro.pkgManager)
                val pkgs = desktopProfile.packagesFor(pm)
                val installCmd = SnapStoreAndAppHubEngine.buildInstallCommand(pm, pkgs)
                _state.value = _state.value.copy(
                    phase = DesktopPhase.INSTALLING_DESKTOP,
                    statusMessage = "Installing ${desktopProfile.label} via ${pm.binary}..."
                )
                appendLog("[SnapLinux] '${desktopProfile.binaryCheckName}' not found — installing ${desktopProfile.label}...")
                appendLog("[SnapLinux] $ $installCmd")

                val installResult = SnapLinuxContainerEngine.runProotCommandStreaming(
                    context = context,
                    distroRoot = effectiveInstance.rootDir,
                    shellCommand = installCmd,
                    processTag = "snaplinux_de_install"
                ) { line ->
                    appendLog(line)
                }

                if (installResult.exitCode != 0 && !SnapLinuxContainerEngine.hasGuestBinary(effectiveInstance.rootDir, desktopProfile.binaryCheckName)) {
                    _state.value = _state.value.copy(
                        phase = DesktopPhase.ERROR,
                        statusMessage = "Desktop install exited with code ${installResult.exitCode}. Check live logs."
                    )
                    appendLog("[SnapLinux ERROR] Package install failed (exit=${installResult.exitCode}).")
                    return@launch
                }

                // Re-inject theme & borderless XFCE4 XMLs after DE install so custom theme/panel/wallpaper win over defaults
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
                    enableMangoHud = effectiveConfig.enableMangoHud
                )
            }

            // 6. Launch desktop session inside PRoot targeting DISPLAY=127.0.0.1:0
            _state.value = _state.value.copy(
                phase = DesktopPhase.LAUNCHING_SESSION,
                statusMessage = "Booting ${desktopProfile.label} (${effectiveConfig.desktopLayout.label}) on DISPLAY=127.0.0.1:0..."
            )
            val guestShell = if (SnapLinuxContainerEngine.hasGuestBinary(effectiveInstance.rootDir, "bash")) "/bin/bash" else "/bin/sh"
            val sessionCmd = buildDesktopSessionShellCommand(
                desktopProfile = desktopProfile,
                enableConkyHud = effectiveConfig.enableConkyHud
            )
            val pulseEndpoint = WineAudioBridgeServer.currentServerEndpoint()
            val extraEnv = linkedMapOf(
                "DISPLAY" to "127.0.0.1:0",
                "GTK_THEME" to SnapOsThemeAndBrandingEngine.LINUX_THEME_NAME
            )
            if (effectiveConfig.pulseAudioEnabled) {
                extraEnv["PULSE_SERVER"] = "tcp:$pulseEndpoint"
            }
            val (cmd, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = context.filesDir,
                cacheDir = context.cacheDir,
                distroRoot = effectiveInstance.rootDir,
                guestCommand = listOf(guestShell, "-c", sessionCmd),
                extraEnv = extraEnv,
                config = effectiveConfig,
                isAdrenoGpu = isAdreno
            )
            appendLog("[SnapLinux] Executing borderless PRoot desktop session: ${desktopProfile.startCommand} (gpu=${effectiveConfig.gpuBackend.id}, safeMode=${effectiveConfig.safeModeForced})")

            runCatching {
                val pb = ProcessBuilder(cmd)
                pb.redirectErrorStream(true)
                pb.environment().putAll(hostEnv)
                val proc = pb.start()
                desktopProcess = proc
                val wid = "snaplinux_desktop_${effectiveInstance.containerId}_${System.currentTimeMillis()}"
                watchdogId = wid
                SessionProcessWatchdog.register(
                    id = wid,
                    domain = SessionProcessWatchdog.EngineDomain.SNAPLINUX,
                    label = "SnapLinux Desktop (${effectiveInstance.displayTitle})",
                    process = proc,
                    loopbackPorts = listOf(xServer.tcpPort, 4713)
                )
                _state.value = _state.value.copy(
                    phase = DesktopPhase.RUNNING,
                    statusMessage = "${effectiveInstance.displayTitle} (${desktopProfile.label}) active on SNAPVM-X11"
                )
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> appendLog(line) }
                }
                val code = proc.waitFor()
                appendLog("[SnapLinux] Desktop session exited (code=$code).")
                if (_state.value.phase == DesktopPhase.RUNNING || _state.value.phase == DesktopPhase.LAUNCHING_SESSION) {
                    _state.value = _state.value.copy(
                        phase = if (code == 0) DesktopPhase.IDLE else DesktopPhase.ERROR,
                        statusMessage = if (code == 0) "Desktop session closed cleanly." else "Desktop exited with code $code."
                    )
                }
            }.onFailure { err ->
                appendLog("[SnapLinux ERROR] ${err.message}")
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    statusMessage = "Failed to launch desktop: ${err.message}"
                )
            }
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
            val resChanged = savedInst.config.screenWidth != _state.value.screenWidth ||
                savedInst.config.screenHeight != _state.value.screenHeight ||
                savedInst.config.dpi != _state.value.dpi ||
                savedInst.config.safeModeForced != _state.value.safeModeActive

            _state.value = _state.value.copy(
                activeDistroName = savedInst.displayTitle,
                scalingMode = savedInst.config.scalingMode,
                desktopLayout = savedInst.config.desktopLayout,
                safeModeActive = savedInst.config.safeModeForced,
                activeConfig = savedInst.config,
                needsRestartForDisplay = if (restartNow) false else (resChanged || _state.value.needsRestartForDisplay)
            )
            appendLog("[SnapLinux-Config] Saved config.json (${savedInst.config.resolutionLabel}, ${savedInst.config.dpi} DPI, ${savedInst.config.desktopLayout.label}).")

            if (restartNow) {
                deployDesktop(context = context, distro = savedInst)
            } else {
                // Live hot-apply layout & xrandr hint inside running PRoot without dropping open apps
                val liveCmd = buildString {
                    append("export DISPLAY=127.0.0.1:0; ")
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
            val cmd = "export DISPLAY=127.0.0.1:0; " +
                "if command -v sct >/dev/null 2>&1; then sct $clamped 2>/dev/null || true; " +
                "elif command -v xrandr >/dev/null 2>&1; then xrandr --output default --gamma $gamma 2>/dev/null || true; fi"
            SnapLinuxContainerEngine.runProotCommandStreaming(
                context = context,
                distroRoot = inst.rootDir,
                shellCommand = cmd,
                processTag = "snaplinux_night_light"
            )
            appendLog("[SNAPVM-X11] Night Light set to ${clamped}K (gamma=$gamma).")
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
     * Restarts the currently running Linux container with its latest saved `config.json`.
     */
    fun restartActiveSession(context: Context) {
        val inst = activeInstance ?: return
        val freshCfg = SnapLinuxContainerConfigStore.loadConfig(inst.containerDir) ?: inst.config
        deployDesktop(context = context, distro = inst.copy(config = freshCfg, desktopProfile = freshCfg.desktopProfile))
    }

    suspend fun stopDesktop() = withContext(Dispatchers.IO) {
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
        val p = desktopProcess
        desktopProcess = null
        if (p != null) {
            runCatching {
                if (p.isAlive) p.destroy()
                if (p.isAlive) p.destroyForcibly()
            }
        }
        watchdogId?.let { SessionProcessWatchdog.unregister(it) }
        watchdogId = null

        val srv = activeXServer
        activeXServer = null
        if (srv != null) {
            runCatching { srv.stop() }
        }
        if (clearLogs) {
            _state.value = DesktopSessionState()
        }
    }
}
