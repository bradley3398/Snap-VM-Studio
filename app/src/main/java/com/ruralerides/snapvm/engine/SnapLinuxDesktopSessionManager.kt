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
        val activeDistroId: String? = null,
        val activeDistroName: String = "",
        val desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
        val statusMessage: String = "Ready to deploy Linux GUI desktop.",
        val isViewerOpen: Boolean = false,
        val clientCount: Int = 0,
        val screenWidth: Int = 1280,
        val screenHeight: Int = 720,
        val logs: List<String> = emptyList()
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(DesktopSessionState())
    val state: StateFlow<DesktopSessionState> = _state.asStateFlow()

    @Volatile
    var activeXServer: WinlatorXServer? = null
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
        _state.value = _state.value.copy(isViewerOpen = false)
    }

    /**
     * Builds the guest command string launched inside PRoot to start the selected Desktop Environment.
     */
    fun buildDesktopSessionShellCommand(
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile
    ): String {
        val startCmd = desktopProfile.startCommand
        return buildString {
            append("export DISPLAY=127.0.0.1:0; ")
            append("export PULSE_SERVER=tcp:127.0.0.1:4713; ")
            append("export XDG_RUNTIME_DIR=/tmp; ")
            append("if [ -f /etc/profile.d/snapvm_hidpi.sh ]; then . /etc/profile.d/snapvm_hidpi.sh; fi; ")
            append("if [ -f /root/.Xresources ] && command -v xrdb >/dev/null 2>&1; then xrdb -merge /root/.Xresources 2>/dev/null || true; fi; ")
            append("if command -v gio >/dev/null 2>&1 && [ -f /root/Desktop/RuralErides.desktop ]; then gio set /root/Desktop/RuralErides.desktop metadata::trusted true 2>/dev/null || true; fi; ")
            append("if command -v dbus-run-session >/dev/null 2>&1; then ")
            append("exec dbus-run-session -- $startCmd; ")
            append("else ")
            append("exec $startCmd; ")
            append("fi")
        }
    }

    /**
     * Deploys and boots a live themed Linux GUI desktop for [distro] on `Dispatchers.IO`.
     * Opens the live `SNAPVM-X11` Desktop Viewer automatically as soon as X11 starts.
     */
    fun deployDesktop(
        context: Context,
        distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile = distro.desktopProfile,
        themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
        screenWidth: Int = 1280,
        screenHeight: Int = 720,
        dpi: Int = 120
    ) {
        launchJob?.cancel()
        launchJob = scope.launch {
            stopInternal(clearLogs = false)
            _state.value = DesktopSessionState(
                phase = DesktopPhase.STARTING_X11,
                activeDistroId = distro.distro.id,
                activeDistroName = distro.distro.displayName,
                desktopProfile = desktopProfile,
                statusMessage = "Starting SNAPVM-X11 (127.0.0.1:0) & PulseAudio (127.0.0.1:4713)...",
                isViewerOpen = true,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                logs = listOf("[SNAPVM-X11] Deploying ${distro.distro.displayName} (${desktopProfile.label})...")
            )

            // 1. Start PulseAudio bridge (127.0.0.1:4713)
            val audioOk = WineAudioBridgeServer.start(preferredPort = 4713) { msg ->
                appendLog(msg)
            }
            appendLog("[SNAPVM-AUDIO] PulseAudio bridge started=$audioOk endpoint=${WineAudioBridgeServer.currentServerEndpoint()}")

            // 2. Start embedded SNAPVM-X11 server (127.0.0.1:6000 -> DISPLAY=127.0.0.1:0 + rootfs /tmp/.X11-unix/X0)
            val guestTmpDir = File(distro.rootDir, "tmp").apply { mkdirs() }
            val xServer = WinlatorXServer(
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                displayNumber = 0,
                containerName = "${distro.distro.displayName} • SnapOS",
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
                        statusMessage = "${distro.distro.displayName} GUI Live ($nextCount X11 clients connected)"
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
            appendLog("[SNAPVM-X11] Listening on DISPLAY=${xServer.displayEnvValue} (TCP ${xServer.tcpPort})")

            // 3. Provision ARM64 proot binary
            val prootRes = SnapLinuxContainerEngine.ensureProotBinary(context) { line ->
                appendLog(line)
            }
            val prootBin = prootRes.getOrElse { err ->
                _state.value = _state.value.copy(
                    phase = DesktopPhase.ERROR,
                    statusMessage = "PRoot unavailable: ${err.message}"
                )
                return@launch
            }

            // 4. Refresh DNS, HiDPI, Theme, SVG Icons, Wallpaper, and XFCE4 XMLs
            SnapLinuxContainerEngine.writeSharpnessAndIntegrationConfigs(
                filesDir = context.filesDir,
                distroRoot = distro.rootDir,
                desktopProfile = desktopProfile,
                dpi = dpi,
                scaleFactor = (dpi / 96f).coerceIn(1.0f, 2.0f),
                themeId = themeId
            )
            appendLog("[SnapOS-Theme] Injected SnapOS-Obsidian-Rural theme, SnapOS-Icons SVGs, wallpaper & XFCE4 XMLs.")

            // 5. Check if desktop binary exists; if missing, run real package manager install inside PRoot!
            if (desktopProfile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY &&
                !SnapLinuxContainerEngine.hasGuestBinary(distro.rootDir, desktopProfile.binaryCheckName)
            ) {
                val pm = SnapLinuxContainerEngine.detectPackageManager(distro.rootDir, distro.distro.pkgManager)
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
                    distroRoot = distro.rootDir,
                    shellCommand = installCmd,
                    processTag = "snaplinux_de_install"
                ) { line ->
                    appendLog(line)
                }

                if (installResult.exitCode != 0 && !SnapLinuxContainerEngine.hasGuestBinary(distro.rootDir, desktopProfile.binaryCheckName)) {
                    _state.value = _state.value.copy(
                        phase = DesktopPhase.ERROR,
                        statusMessage = "Desktop install exited with code ${installResult.exitCode}. Check live logs."
                    )
                    appendLog("[SnapLinux ERROR] Package install failed (exit=${installResult.exitCode}).")
                    return@launch
                }

                // Re-inject theme & XFCE4 XMLs after DE install so custom theme/panel/wallpaper win over defaults
                SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
                    distroRoot = distro.rootDir,
                    theme = themeId,
                    dpi = dpi,
                    apiPort = SnapApiBridgeServer.activePort,
                    apiToken = SnapApiBridgeServer.sessionToken
                )
            }

            // 6. Launch desktop session inside PRoot targeting DISPLAY=127.0.0.1:0
            _state.value = _state.value.copy(
                phase = DesktopPhase.LAUNCHING_SESSION,
                statusMessage = "Booting ${desktopProfile.startCommand} on DISPLAY=127.0.0.1:0..."
            )
            val guestShell = if (SnapLinuxContainerEngine.hasGuestBinary(distro.rootDir, "bash")) "/bin/bash" else "/bin/sh"
            val sessionCmd = buildDesktopSessionShellCommand(desktopProfile)
            val pulseEndpoint = WineAudioBridgeServer.currentServerEndpoint()
            val (cmd, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = context.filesDir,
                cacheDir = context.cacheDir,
                distroRoot = distro.rootDir,
                guestCommand = listOf(guestShell, "-c", sessionCmd),
                extraEnv = mapOf(
                    "DISPLAY" to "127.0.0.1:0",
                    "PULSE_SERVER" to "tcp:$pulseEndpoint",
                    "GTK_THEME" to SnapOsThemeAndBrandingEngine.LINUX_THEME_NAME
                )
            )
            appendLog("[SnapLinux] Executing PRoot desktop session: ${desktopProfile.startCommand}")

            runCatching {
                val pb = ProcessBuilder(cmd)
                pb.redirectErrorStream(true)
                pb.environment().putAll(hostEnv)
                val proc = pb.start()
                desktopProcess = proc
                val wid = "snaplinux_desktop_${distro.distro.id}_${System.currentTimeMillis()}"
                watchdogId = wid
                SessionProcessWatchdog.register(
                    id = wid,
                    domain = SessionProcessWatchdog.EngineDomain.SNAPLINUX,
                    label = "SnapLinux Desktop (${distro.distro.displayName})",
                    process = proc,
                    loopbackPorts = listOf(xServer.tcpPort, 4713)
                )
                _state.value = _state.value.copy(
                    phase = DesktopPhase.RUNNING,
                    statusMessage = "${distro.distro.displayName} (${desktopProfile.label}) active on SNAPVM-X11"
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

    suspend fun stopDesktop() = withContext(Dispatchers.IO) {
        launchJob?.cancel()
        launchJob = null
        stopInternal(clearLogs = false)
        _state.value = _state.value.copy(
            phase = DesktopPhase.IDLE,
            isViewerOpen = false,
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
