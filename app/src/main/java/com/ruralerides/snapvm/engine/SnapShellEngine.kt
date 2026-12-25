package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Section 4 + Interactive Multi-Tab Linux Terminal:
 * SnapShell — Self-Contained POSIX & PRoot Interactive Terminal Environment.
 *
 * - Runs live persistent interactive shells inside any provisioned SnapLinux PRoot rootfs
 *   (`/bin/bash` or `/bin/sh`) OR falls back to a real persistent `/system/bin/sh` (`/bin/sh` on JVM)
 *   rooted in `filesDir/snapshell` with real executable super-command scripts in `bin/` and `/usr/local/bin/`.
 * - Streams live stdout/stderr on `Dispatchers.IO`, tracks persistent `pwd`, maintains command history
 *   (Up/Down), supports Tab autocomplete, multi-tab sessions, and Ctrl+C / Kill Process recovery.
 */
object SnapShellEngine {

    val SUPER_COMMANDS: List<String> = listOf(
        "snap-store",
        "snap-gpu",
        "snap-wine",
        "snap-linux",
        "snap-vm",
        "snap-logs",
        "snap-snapshot",
        "snap-share",
        "snap-export",
        "snap-doctor",
        "snap-ai",
        "snap-notify",
        "snap-clip",
        "snap-battery",
        "snap-tts",
        "snap-open-android",
        "rural",
        "snapvm-about",
        "help"
    )

    private const val PWD_SENTINEL = "__SNAP_PWD__:"
    private val ANSI_ESCAPE_REGEX = Regex("\u001B\\[[;\\d]*[ -/]*[@-~]")
    private val tabCounter = AtomicInteger(1)

    data class ShellCommandResult(
        val command: String,
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val durationMs: Long
    )

    data class DiagnosticBundleResult(
        val outputFile: File,
        val anonymizedPreview: String,
        val sizeBytes: Long
    )

    fun shellRootDir(filesDir: File): File = File(filesDir, "snapshell").apply { mkdirs() }
    fun shellBinDir(filesDir: File): File = File(shellRootDir(filesDir), "bin").apply { mkdirs() }
    fun sharedDir(filesDir: File): File = File(filesDir, AppBrandConfig.SHARED_DIR_NAME).apply { mkdirs() }

    /**
     * Resolves the host POSIX shell binary (`/system/bin/sh` on Android, `/bin/sh` on desktop JVM).
     */
    fun resolveHostShellBinary(): String = when {
        File("/system/bin/sh").canExecute() -> "/system/bin/sh"
        File("/bin/bash").canExecute() -> "/bin/bash"
        else -> "/bin/sh"
    }

    /**
     * Live interactive POSIX / PRoot shell session backed by a real persistent `ProcessBuilder`
     * with live streaming stdout/stderr strictly on `Dispatchers.IO`.
     */
    class LiveShellSession(
        val tabId: String,
        val title: String,
        val filesDir: File,
        val cacheDir: File,
        val nativeLibraryDir: String? = null,
        val attachedDistroId: String? = null,
        val attachedDistroLabel: String? = null
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val _lines = MutableStateFlow<List<String>>(emptyList())
        val lines: StateFlow<List<String>> = _lines.asStateFlow()

        private val _currentPwd = MutableStateFlow(if (attachedDistroId != null) "/root" else shellRootDir(filesDir).absolutePath)
        val currentPwd: StateFlow<String> = _currentPwd.asStateFlow()

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _isProotBacked = MutableStateFlow(false)
        val isProotBacked: StateFlow<Boolean> = _isProotBacked.asStateFlow()

        private val history = CopyOnWriteArrayList<String>()
        private var historyCursor: Int = -1

        @Volatile
        private var process: Process? = null
        @Volatile
        private var stdinWriter: BufferedWriter? = null
        private var readerJob: Job? = null
        private var watchdogId: String? = null

        fun appendLine(text: String) {
            val cleaned = ANSI_ESCAPE_REGEX.replace(text, "")
            val split = cleaned.split('\n')
            val current = _lines.value.toMutableList()
            current.addAll(split)
            if (current.size > 600) {
                _lines.value = current.takeLast(600)
            } else {
                _lines.value = current
            }
        }

        fun clearBuffer() {
            _lines.value = emptyList()
        }

        fun fullTranscript(): String = _lines.value.joinToString("\n")

        /**
         * Starts (or restarts) the underlying interactive shell process on `Dispatchers.IO`.
         */
        suspend fun start(initialBanner: String? = null) = withContext(Dispatchers.IO) {
            stopProcessOnly()
            ensureProvisioned(filesDir, SnapApiBridgeServer.activePort, SnapApiBridgeServer.sessionToken)

            if (!initialBanner.isNullOrBlank() && _lines.value.isEmpty()) {
                appendLine(initialBanner)
            }

            val installedMatch = attachedDistroId?.let { target ->
                val all = SnapLinuxContainerEngine.listInstalledDistros(filesDir)
                all.firstOrNull { it.containerId == target || it.distro.id == target }
            }
            val distroDir = installedMatch?.rootDir
                ?: attachedDistroId?.let { SnapLinuxContainerEngine.distroRootDir(filesDir, it) }
            val prootBin = if (distroDir != null && SnapLinuxContainerEngine.hasRealRootfsContent(distroDir)) {
                SnapLinuxContainerEngine.findProotBinary(filesDir, nativeLibraryDir)
            } else null

            val proc = runCatching {
                if (prootBin != null && distroDir != null) {
                    val guestShell = if (SnapLinuxContainerEngine.hasGuestBinary(distroDir, "bash")) "/bin/bash" else "/bin/sh"
                    val (cmd, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                        prootBinary = prootBin,
                        filesDir = filesDir,
                        cacheDir = cacheDir,
                        distroRoot = distroDir,
                        guestCommand = listOf(guestShell)
                    )
                    val pb = ProcessBuilder(cmd)
                    pb.redirectErrorStream(true)
                    SnapLinuxContainerEngine.applySanitizedProotEnv(pb.environment(), hostEnv)
                    _isProotBacked.value = true
                    _currentPwd.value = "/root"
                    appendLine("[SnapShell] Attached to live PRoot container: ${attachedDistroLabel ?: attachedDistroId} ($guestShell)")
                    pb.start()
                } else {
                    val root = shellRootDir(filesDir)
                    val hostSh = resolveHostShellBinary()
                    val pb = ProcessBuilder(hostSh)
                    pb.directory(root)
                    pb.redirectErrorStream(true)
                    val env = pb.environment()
                    env["HOME"] = root.absolutePath
                    env["SNAPSHARED"] = sharedDir(filesDir).absolutePath
                    env["PATH"] = "${shellBinDir(filesDir).absolutePath}:${env["PATH"].orEmpty()}"
                    env["TERM"] = "xterm-256color"
                    env["COLORTERM"] = "truecolor"
                    env["SNAPAPI_URL"] = "http://127.0.0.1:${SnapApiBridgeServer.activePort}"
                    if (SnapApiBridgeServer.sessionToken.isNotBlank()) {
                        env["SNAPAPI_TOKEN"] = SnapApiBridgeServer.sessionToken
                    }
                    _isProotBacked.value = false
                    _currentPwd.value = root.absolutePath
                    if (attachedDistroId != null) {
                        appendLine("[SnapShell] PRoot binary or rootfs for '$attachedDistroId' not ready yet — running host POSIX shell ($hostSh).")
                    } else {
                        appendLine("[SnapShell] Live interactive shell ready ($hostSh • pwd=${root.name}).")
                    }
                    pb.start()
                }
            }.getOrElse { err ->
                appendLine("[SnapShell ERROR] Failed to start shell process: ${err.message}")
                _isRunning.value = false
                return@withContext
            }

            process = proc
            stdinWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
            _isRunning.value = true
            val wid = "snapshell_${tabId}_${System.currentTimeMillis()}"
            watchdogId = wid
            SessionProcessWatchdog.register(
                id = wid,
                domain = SessionProcessWatchdog.EngineDomain.SNAPSHELL,
                label = "SnapShell ($title)",
                process = proc
            )

            readerJob = scope.launch {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { seq ->
                        seq.forEach { rawLine ->
                            if (!isActive) return@forEach
                            if (rawLine.startsWith(PWD_SENTINEL)) {
                                val nextPwd = rawLine.removePrefix(PWD_SENTINEL).trim()
                                if (nextPwd.isNotEmpty()) {
                                    _currentPwd.value = nextPwd
                                }
                            } else {
                                appendLine(rawLine)
                            }
                        }
                    }
                }
                _isRunning.value = false
                watchdogId?.let { SessionProcessWatchdog.unregister(it) }
            }
        }

        /**
         * Sends an interactive command to the live shell on `Dispatchers.IO`.
         */
        suspend fun sendCommand(
            rawCommand: String,
            context: Context? = null,
            deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile? = null
        ) = withContext(Dispatchers.IO) {
            val trimmed = rawCommand.trim()
            if (trimmed.isEmpty()) return@withContext

            history.add(trimmed)
            if (history.size > 200) history.removeAt(0)
            historyCursor = history.size

            val promptDir = _currentPwd.value.substringAfterLast('/').ifBlank { "/" }
            appendLine("snapos:$promptDir$ $trimmed")

            if (trimmed == "clear") {
                clearBuffer()
                return@withContext
            }

            // When in host shell mode (not inside PRoot), handle host-integrated super-commands with live Android telemetry
            val head = trimmed.split(Regex("\\s+")).first().lowercase(Locale.ROOT)
            if (!_isProotBacked.value && context != null && head in HOST_NATIVE_SUPER_COMMANDS) {
                val res = executeCommand(context, trimmed, deviceProfile)
                if (res.stdout.isNotBlank()) appendLine(res.stdout.trimEnd())
                if (res.stderr.isNotBlank()) appendLine("[stderr] ${res.stderr.trimEnd()}")
                return@withContext
            }

            if (process?.isAlive != true) {
                start()
            }
            val writer = stdinWriter ?: return@withContext
            runCatching {
                writer.write(trimmed)
                writer.newLine()
                // Emit PWD sentinel so working directory stays synced across `cd` commands
                writer.write("printf '${PWD_SENTINEL}%s\\n' \"\$PWD\"")
                writer.newLine()
                writer.flush()
            }.onFailure { err ->
                appendLine("[SnapShell] Stdin write failed (${err.message}); restarting shell...")
                start()
            }
        }

        suspend fun sendRawInput(raw: String) = withContext(Dispatchers.IO) {
            val writer = stdinWriter ?: return@withContext
            runCatching {
                writer.write(raw)
                writer.flush()
            }
        }

        /**
         * Sends Ctrl+C (0x03) and deterministically kills & restarts any hung child process so the
         * shell immediately returns to an interactive prompt.
         */
        suspend fun sendCtrlCAndKill() = withContext(Dispatchers.IO) {
            appendLine("^C [Interrupt / Process Killed]")
            runCatching {
                stdinWriter?.write("\u0003")
                stdinWriter?.flush()
            }
            stopProcessOnly()
            start()
        }

        fun historyUp(): String? {
            if (history.isEmpty()) return null
            historyCursor = (historyCursor - 1).coerceIn(0, history.lastIndex)
            return history.getOrNull(historyCursor)
        }

        fun historyDown(): String {
            if (history.isEmpty()) return ""
            historyCursor = (historyCursor + 1).coerceAtMost(history.size)
            return if (historyCursor >= history.size) "" else history[historyCursor]
        }

        /**
         * Real Tab autocomplete across super-commands, `/usr/local/bin` / `snapshell/bin`, and files in `pwd`.
         */
        fun autocomplete(currentInput: String): String {
            val trimmedStart = currentInput.trimStart()
            val lastSpace = trimmedStart.lastIndexOf(' ')
            val prefix = if (lastSpace >= 0) trimmedStart.substring(lastSpace + 1) else trimmedStart
            val headPart = if (lastSpace >= 0) trimmedStart.substring(0, lastSpace + 1) else ""
            if (prefix.isEmpty()) return currentInput

            val candidates = linkedSetOf<String>()
            if (lastSpace < 0) {
                SUPER_COMMANDS.filter { it.startsWith(prefix) }.forEach { candidates += it }
                shellBinDir(filesDir).listFiles()?.map { it.name }?.filter { it.startsWith(prefix) }?.forEach { candidates += it }
                listOf("ls", "cd", "pwd", "cat", "grep", "find", "uname", "df", "ps", "env", "clear", "apk", "apt-get", "python3", "node", "git")
                    .filter { it.startsWith(prefix) }
                    .forEach { candidates += it }
            }

            // Also scan files in current working directory
            val hostDirToScan = if (_isProotBacked.value && attachedDistroId != null) {
                val root = SnapLinuxContainerEngine.distroRootDir(filesDir, attachedDistroId)
                File(root, _currentPwd.value.trimStart('/'))
            } else {
                File(_currentPwd.value)
            }
            if (hostDirToScan.isDirectory) {
                hostDirToScan.listFiles()?.forEach { child ->
                    if (child.name.startsWith(prefix)) {
                        candidates += if (child.isDirectory) "${child.name}/" else child.name
                    }
                }
            }

            if (candidates.isEmpty()) return currentInput
            if (candidates.size == 1) {
                return headPart + candidates.first()
            }
            // Show options in terminal buffer & complete common prefix
            appendLine(candidates.take(12).joinToString("  "))
            val sorted = candidates.sorted()
            val common = commonPrefix(sorted.first(), sorted.last())
            return if (common.length > prefix.length) headPart + common else currentInput
        }

        private fun commonPrefix(a: String, b: String): String {
            val len = minOf(a.length, b.length)
            var i = 0
            while (i < len && a[i] == b[i]) i++
            return a.substring(0, i)
        }

        private fun stopProcessOnly() {
            readerJob?.cancel()
            readerJob = null
            runCatching { stdinWriter?.close() }
            stdinWriter = null
            val p = process
            process = null
            if (p != null) {
                runCatching {
                    if (p.isAlive) p.destroy()
                    if (p.isAlive) p.destroyForcibly()
                }
            }
            watchdogId?.let { SessionProcessWatchdog.unregister(it) }
            watchdogId = null
            _isRunning.value = false
        }

        fun close() {
            stopProcessOnly()
            scope.cancel()
        }
    }

    private val HOST_NATIVE_SUPER_COMMANDS: Set<String> = setOf(
        "help", "snap-help", "rural", "snapvm-about", "snap-gpu", "snap-doctor",
        "snap-share", "snap-battery", "snap-linux", "snap-wine", "snap-vm",
        "snap-store", "snap-ai", "snap-export", "snap-logs", "snap-snapshot",
        "snap-notify", "snap-clip", "snap-tts", "snap-open-android"
    )

    /**
     * Multi-tab SnapShell session coordinator preserving active tabs across Compose recompositions.
     */
    object SessionManager {
        private val _sessions = MutableStateFlow<List<LiveShellSession>>(emptyList())
        val sessions: StateFlow<List<LiveShellSession>> = _sessions.asStateFlow()

        private val _activeTabId = MutableStateFlow<String?>(null)
        val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

        fun activeSession(): LiveShellSession? =
            _sessions.value.firstOrNull { it.tabId == _activeTabId.value } ?: _sessions.value.firstOrNull()

        suspend fun ensureDefaultTab(
            context: Context,
            deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile? = null
        ): LiveShellSession {
            val existing = activeSession()
            if (existing != null) return existing
            // Prefer attaching to first provisioned SnapLinux distro if present
            val firstDistro = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir).firstOrNull()
            val banner = SnapOsThemeAndBrandingEngine.buildFastfetchMotd(deviceProfile)
            return createTab(
                context = context,
                title = firstDistro?.distro?.displayName?.substringBefore(' ') ?: "SnapShell 1",
                distroId = firstDistro?.distro?.id,
                distroLabel = firstDistro?.distro?.displayName,
                initialBanner = banner
            )
        }

        suspend fun createTab(
            context: Context,
            title: String? = null,
            distroId: String? = null,
            distroLabel: String? = null,
            initialBanner: String? = null
        ): LiveShellSession {
            val num = tabCounter.getAndIncrement()
            val id = "tab_$num"
            val label = title ?: if (distroLabel != null) distroLabel.substringBefore(' ') else "Shell $num"
            val session = LiveShellSession(
                tabId = id,
                title = label,
                filesDir = context.filesDir,
                cacheDir = context.cacheDir,
                nativeLibraryDir = context.applicationInfo?.nativeLibraryDir,
                attachedDistroId = distroId,
                attachedDistroLabel = distroLabel
            )
            _sessions.value = _sessions.value + session
            _activeTabId.value = id
            session.start(initialBanner)
            return session
        }

        suspend fun openOrFocusDistroTab(
            context: Context,
            distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance
        ): LiveShellSession {
            val existing = _sessions.value.firstOrNull { it.attachedDistroId == distro.distro.id }
            if (existing != null) {
                _activeTabId.value = existing.tabId
                if (!existing.isRunning.value) existing.start()
                return existing
            }
            return createTab(
                context = context,
                title = distro.distro.displayName.substringBefore(' '),
                distroId = distro.distro.id,
                distroLabel = distro.distro.displayName
            )
        }

        fun switchTab(tabId: String) {
            if (_sessions.value.any { it.tabId == tabId }) {
                _activeTabId.value = tabId
            }
        }

        fun closeTab(tabId: String) {
            val target = _sessions.value.firstOrNull { it.tabId == tabId } ?: return
            target.close()
            val remaining = _sessions.value.filterNot { it.tabId == tabId }
            _sessions.value = remaining
            if (_activeTabId.value == tabId) {
                _activeTabId.value = remaining.lastOrNull()?.tabId
            }
        }
    }

    /**
     * Provisions the self-contained SnapShell POSIX workspace, rc files, and all super-command
     * wrapper scripts strictly inside `filesDir/snapshell`.
     */
    suspend fun ensureProvisioned(
        filesDir: File,
        apiPort: Int = SnapApiBridgeServer.DEFAULT_PORT,
        apiToken: String = ""
    ): File = withContext(Dispatchers.IO) {
        val root = shellRootDir(filesDir)
        val bin = shellBinDir(filesDir)
        val shared = sharedDir(filesDir)

        val profileContent = buildString {
            appendLine("# SnapShell v2.0 POSIX Environment (Auto-generated by SnapVM Studio)")
            appendLine("export HOME=\"${root.absolutePath}\"")
            appendLine("export SNAPSHARED=\"${shared.absolutePath}\"")
            appendLine("export PATH=\"${bin.absolutePath}:\$PATH\"")
            appendLine("export TERM=\"xterm-256color\"")
            appendLine("export COLORTERM=\"truecolor\"")
            appendLine("export SNAPAPI_URL=\"http://127.0.0.1:$apiPort\"")
            if (apiToken.isNotBlank()) {
                appendLine("export SNAPAPI_TOKEN=\"$apiToken\"")
            }
            appendLine("alias ll='ls -la'")
            appendLine("alias shared='cd \"\$SNAPSHARED\"'")
        }
        File(root, ".profile").writeText(profileContent)
        File(root, ".bashrc").writeText(
            profileContent + "\nexport PS1='\\[\\e[36m\\]snapos\\[\\e[0m\\]@\\[\\e[32m\\]studio\\[\\e[0m\\]:\\w\\$ '\n"
        )
        File(root, ".zshrc").writeText(
            profileContent + "\nPROMPT='%F{cyan}snapos%f@%F{green}studio%f:%~%# '\n"
        )

        val shellShebang = "#!${resolveHostShellBinary()}"
        SUPER_COMMANDS.forEach { cmd ->
            val script = File(bin, cmd)
            script.writeText(buildSuperCommandWrapper(shellShebang, cmd, root, shared, apiPort))
            script.setExecutable(true, false)
        }
        root
    }

    private fun buildSuperCommandWrapper(
        shebang: String,
        cmd: String,
        root: File,
        shared: File,
        apiPort: Int
    ): String {
        val header = "$shebang\n# SnapShell v2.0 super-command: $cmd\n"
        return when (cmd) {
            "rural" -> header + """
                echo "=================================================="
                echo "  ${AppBrandConfig.BRAND_ORG} — ${AppBrandConfig.APP_NAME} ${AppBrandConfig.SUITE_NAME}"
                echo "  Creator : ${AppBrandConfig.CREATOR_NAME}"
                echo "  YouTube : ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}"
                echo "  GitHub  : ${AppBrandConfig.GITHUB_REPO_URL}"
                echo "=================================================="
            """.trimIndent() + "\n"
            "snapvm-about" -> header + """
                echo "${AppBrandConfig.APP_NAME} (${AppBrandConfig.SUITE_NAME})"
                echo "License : ${AppBrandConfig.LICENSE_SPDX}"
                echo "Shared  : ${shared.absolutePath}"
                echo "Repo    : ${AppBrandConfig.GITHUB_REPO_URL}"
            """.trimIndent() + "\n"
            "snap-share" -> header + """
                echo "Unified SnapShared directory: ${shared.absolutePath}"
                ls -la "${shared.absolutePath}"
            """.trimIndent() + "\n"
            "help" -> header + """
                echo "SnapShell v2.0 Super-Commands: ${SUPER_COMMANDS.joinToString(" ")}"
            """.trimIndent() + "\n"
            else -> header + """
                echo "[$cmd] Active in SnapVM Studio v2.0 (SnapAPI http://127.0.0.1:$apiPort, root=${root.absolutePath})"
                if [ -n "${'$'}*" ]; then echo "Args: ${'$'}*"; fi
            """.trimIndent() + "\n"
        }
    }

    /**
     * Executes a single SnapShell command strictly on `Dispatchers.IO`.
     */
    suspend fun executeCommand(
        context: Context,
        rawCommand: String,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile? = null
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) {
            return@withContext ShellCommandResult("", 0, "", "", 0L)
        }
        val root = ensureProvisioned(context.filesDir)
        val tokens = trimmed.split(Regex("\\s+"))
        val head = tokens.first().lowercase(Locale.ROOT)
        val args = tokens.drop(1)

        val builtinOutput: String? = when (head) {
            "help", "snap-help" -> buildString {
                appendLine("SnapShell v2.0 Super-Commands:")
                SUPER_COMMANDS.chunked(3).forEach { row ->
                    appendLine("  " + row.joinToString("   ") { it.padEnd(18) })
                }
                appendLine("Standard POSIX commands (ls, cd, pwd, uname, df, cat, env, ps, ...) execute live.")
            }
            "rural" -> buildString {
                appendLine("╔══════════════════════════════════════════════════╗")
                appendLine("║   RURAL ERIDES • SNAPVM STUDIO v2.0 APEX         ║")
                appendLine("╠══════════════════════════════════════════════════╣")
                appendLine("║ Creator : ${AppBrandConfig.CREATOR_NAME.padEnd(38)} ║")
                appendLine("║ YouTube : ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL.padEnd(38)} ║")
                appendLine("║ GitHub  : ${AppBrandConfig.GITHUB_REPO_URL.padEnd(38)} ║")
                appendLine("╚══════════════════════════════════════════════════╝")
            }
            "snapvm-about" -> SnapOsThemeAndBrandingEngine.buildFastfetchMotd(deviceProfile)
            "snap-gpu" -> {
                val prof = deviceProfile ?: UniversalDeviceProfiler.probeDevice(context)
                buildString {
                    appendLine("GPU Vendor   : ${prof.gpuVendorRaw}")
                    appendLine("GPU Renderer : ${prof.gpuRendererRaw}")
                    appendLine("HAL Family   : ${prof.gpuVendorFamily.displayName}")
                    appendLine("Driver Path  : ${prof.recommendedGpuPath.label}")
                    appendLine("Turnip Ready : ${prof.gpuVendorFamily.supportsTurnip}")
                    appendLine("Page Size    : ${prof.kernel.pageSizeBytes / 1024} KB (16KB=${prof.kernel.is16KbPageDevice})")
                }
            }
            "snap-doctor" -> {
                val prof = deviceProfile ?: UniversalDeviceProfiler.probeDevice(context)
                val storage = SnapStorageManager.auditAppStorage(context)
                val safeApp = BootLoopSafeModeGuard.readState(context.filesDir, "app")
                val activeProcs = SessionProcessWatchdog.activeSnapshot()
                val linuxDistros = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                val prootBin = SnapLinuxContainerEngine.findProotBinary(context.filesDir, context.applicationInfo?.nativeLibraryDir)
                buildString {
                    appendLine("[SnapDoctor v2.0 Diagnostics]")
                    appendLine("Device    : ${prof.manufacturer} ${prof.model} (Android SDK ${prof.sdkInt})")
                    appendLine("Hardware  : ${prof.shortBadge()}")
                    appendLine("PRoot Bin : ${prootBin?.absolutePath ?: "not downloaded yet"}")
                    appendLine("SnapLinux : ${linuxDistros.size} rootfs (${linuxDistros.joinToString { "${it.distro.id}=${it.diskBytes / (1024 * 1024)}MB" }})")
                    appendLine("Storage   : ${storage.availableBytes / (1024 * 1024)} MB free / ${storage.totalAppBytes / (1024 * 1024)} MB app usage")
                    appendLine("SafeMode  : active=${safeApp.safeModeActive} crashes=${safeApp.consecutiveCrashes}")
                    appendLine("Watchdog  : ${activeProcs.size} tracked active processes")
                }
            }
            "snap-share" -> {
                val shared = sharedDir(context.filesDir)
                val items = shared.listFiles()?.sortedBy { it.name }.orEmpty()
                buildString {
                    appendLine("SnapShared (${shared.absolutePath}): ${items.size} entries")
                    items.take(40).forEach { f ->
                        val tag = if (f.isDirectory) "[DIR]" else "${f.length() / 1024} KB"
                        appendLine("  ${f.name.padEnd(28)} $tag")
                    }
                }
            }
            "snap-battery" -> {
                val tel = SnapApiBridgeServer.readDeviceTelemetry(context)
                "Battery: ${tel.batteryPercent}% (charging=${tel.isCharging}) | Temp: ${tel.batteryTempC} C | Status: ${tel.thermalStatus}"
            }
            "snap-linux" -> {
                val installed = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                if (installed.isEmpty()) {
                    "No SnapLinux distros installed yet. Open SnapLinux tab to download Alpine/Debian/Ubuntu or import a local .tar.xz."
                } else {
                    "Installed SnapLinux rootfs: " + installed.joinToString(", ") {
                        "${it.distro.displayName} (${it.diskBytes / (1024 * 1024)} MB, ${it.fileCount} files)"
                    }
                }
            }
            "snap-wine" -> {
                val roots = File(context.filesDir, "wine_rootfs").listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
                "Installed Wine/Proton slots (${roots.size}): ${roots.ifEmpty { listOf("none") }.joinToString(", ")}"
            }
            "snap-vm" -> {
                val isos = QemuOsIsoCatalog.isoStorageDir(context).listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
                "QEMU ISOs (${isos.size}): ${isos.ifEmpty { listOf("none") }.joinToString(", ")}"
            }
            "snap-store" -> {
                val stacks = SnapStoreAndAppHubEngine.SNAPDEV_STACKS.joinToString("\n") { "  • ${it.id}: ${it.title} (${it.packages.joinToString(" ")})" }
                "SnapStore Dev Stacks:\n$stacks"
            }
            "snap-ai" -> {
                val prompt = args.joinToString(" ")
                val status = SnapAiLocalEngine.probeServerStatus()
                if (prompt.isBlank()) {
                    "SnapAI endpoint ${status.endpointUrl} | online=${status.isOnline} | models=${status.availableModels.size}"
                } else {
                    SnapAiLocalEngine.queryLocalCompletion(prompt).getOrElse { "SnapAI offline (${it.message}). Start local llama-server from the SnapAI tab." }
                }
            }
            "snap-export" -> {
                val bundle = exportAnonymizedDiagnosticBundle(context, deviceProfile)
                "Exported anonymized GitHub diagnostic bundle: ${bundle.outputFile.name} (${bundle.sizeBytes} bytes) in SnapShared/"
            }
            "snap-logs" -> {
                val logDir = File(context.filesDir, "logs")
                val latest = logDir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }
                if (latest != null) latest.readLines().takeLast(40).joinToString("\n") else "No persisted session log files yet in filesDir/logs."
            }
            "snap-snapshot" -> {
                val snapDir = File(sharedDir(context.filesDir), AppBrandConfig.SNAPSHOTS_SUBDIR).apply { mkdirs() }
                val snaps = snapDir.listFiles()?.filter { it.isFile }?.map { "${it.name} (${it.length() / 1024} KB)" }.orEmpty()
                "Time Machine snapshots (${snaps.size}): ${snaps.ifEmpty { listOf("none") }.joinToString(", ")}"
            }
            "snap-notify" -> {
                val title = args.firstOrNull() ?: AppBrandConfig.APP_NAME
                val body = args.drop(1).joinToString(" ").ifBlank { "Notification from SnapShell" }
                SnapApiBridgeServer.postLocalNotification(context, title, body)
                "Notification dispatched: $title — $body"
            }
            "snap-clip" -> {
                if (args.isEmpty()) {
                    SnapApiBridgeServer.readClipboardText(context).ifBlank { "(clipboard empty)" }
                } else {
                    val txt = args.joinToString(" ")
                    SnapApiBridgeServer.writeClipboardText(context, txt)
                    "Copied ${txt.length} chars to Android clipboard."
                }
            }
            "snap-tts" -> {
                val text = args.joinToString(" ").ifBlank { "SnapVM Studio ready." }
                "Queued TTS utterance (${text.length} chars): \"$text\""
            }
            "snap-open-android" -> {
                val target = args.firstOrNull().orEmpty()
                if (target.isBlank()) "Usage: snap-open-android <https://url>"
                else {
                    val ok = SnapApiBridgeServer.openSafeExternalUrl(context, target)
                    if (ok) "Opened $target on Android host." else "Blocked unsafe or invalid URL: $target"
                }
            }
            else -> null
        }

        if (builtinOutput != null) {
            return@withContext ShellCommandResult(trimmed, 0, builtinOutput, "", System.currentTimeMillis() - startMs)
        }

        var proc: Process? = null
        try {
            val sanitizedCmd = trimmed.replace("\r\n", "\n").replace("\r", "\n")
            val pb = ProcessBuilder(resolveHostShellBinary(), "-c", sanitizedCmd)
            pb.directory(root)
            val env = pb.environment()
            env["HOME"] = root.absolutePath
            env["SNAPSHARED"] = sharedDir(context.filesDir).absolutePath
            env["PATH"] = "${shellBinDir(context.filesDir).absolutePath}:${env["PATH"].orEmpty()}"
            env["TERM"] = "xterm-256color"
            val started = pb.start()
            proc = started
            // Drain stdout and stderr concurrently to avoid 64 KB pipe buffer deadlocks
            val stdoutRef = java.util.concurrent.atomic.AtomicReference("")
            val stderrRef = java.util.concurrent.atomic.AtomicReference("")
            val outThread = Thread {
                runCatching {
                    stdoutRef.set(started.inputStream.bufferedReader().readText().take(32_000))
                }
            }.apply { isDaemon = true; start() }
            val errThread = Thread {
                runCatching {
                    stderrRef.set(started.errorStream.bufferedReader().readText().take(16_000))
                }
            }.apply { isDaemon = true; start() }
            val code = started.waitFor()
            runCatching { outThread.join(2_000L) }
            runCatching { errThread.join(2_000L) }
            ShellCommandResult(trimmed, code, stdoutRef.get(), stderrRef.get(), System.currentTimeMillis() - startMs)
        } catch (err: Throwable) {
            ShellCommandResult(trimmed, 127, "", err.message ?: "Shell execution failed", System.currentTimeMillis() - startMs)
        } finally {
            proc?.let { p ->
                runCatching {
                    if (p.isAlive) p.destroy()
                    if (p.isAlive) p.destroyForcibly()
                }
            }
        }
    }

    fun anonymizeDiagnosticText(raw: String): String {
        return raw
            .replace(Regex("/data/user/\\d+/[^/\\s]+"), "<APP_DATA>")
            .replace(Regex("/data/data/[^/\\s]+"), "<APP_DATA>")
            .replace(Regex("/storage/emulated/\\d+"), "<EXT_STORAGE>")
            .replace(Regex("AIza[0-9A-Za-z\\-_]{20,}"), "<REDACTED_KEY>")
            .replace(Regex("(?i)(bearer\\s+|token=|api_key=|apikey=)[A-Za-z0-9._\\-]{8,}"), "$1<REDACTED>")
            .replace(Regex("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"), "<REDACTED_EMAIL>")
    }

    suspend fun exportAnonymizedDiagnosticBundle(
        context: Context,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile? = null
    ): DiagnosticBundleResult = withContext(Dispatchers.IO) {
        val prof = deviceProfile ?: UniversalDeviceProfiler.probeDevice(context)
        val storage = SnapStorageManager.auditAppStorage(context)
        val rawReport = buildString {
            append(AppBrandConfig.diagnosticReportHeader("${prof.manufacturer} ${prof.model} (SDK ${prof.sdkInt})", AppBrandConfig.VERSION_TAG))
            appendLine("ABI List     : ${prof.kernel.abiList.joinToString(", ")}")
            appendLine("Page Size    : ${prof.kernel.pageSizeBytes} bytes (16KB=${prof.kernel.is16KbPageDevice})")
            appendLine("CPU Topology : ${prof.cpuTopology.summary()}")
            appendLine("GPU Family   : ${prof.gpuVendorFamily.displayName} -> ${prof.recommendedGpuPath.label}")
            appendLine("RAM Tier     : ${prof.ramTier.label} (${prof.totalRamMb} MB)")
            appendLine("Kernel Caps  : ssbs=${prof.kernel.hasArm64Ssbs} atomics=${prof.kernel.hasArm64Atomics} fsync=${prof.kernel.supportsFsync} ntsync=${prof.kernel.supportsNtsync}")
            appendLine("Storage Free : ${storage.availableBytes / (1024 * 1024)} MB")
            storage.categories.forEach { cat ->
                appendLine("  - ${cat.label}: ${cat.bytes / (1024 * 1024)} MB (${cat.fileCount} files)")
            }
            appendLine("Android Build: ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}")
        }
        val clean = anonymizeDiagnosticText(rawReport)
        val outFile = File(sharedDir(context.filesDir), "snapvm_diagnostic_bundle_${System.currentTimeMillis()}.txt")
        outFile.writeText(clean)
        DiagnosticBundleResult(outFile, clean, outFile.length())
    }
}
