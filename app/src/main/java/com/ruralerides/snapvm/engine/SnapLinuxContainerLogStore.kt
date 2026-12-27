package com.ruralerides.snapvm.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Universal, persistent, per-container / per-prefix / per-VM Advanced Logs Console store.
 *
 * Log directories:
 * - **SnapLinux:** `filesDir/snaplinux_containers/<container_id>/logs/`
 *   (`provision.log`, `desktop.log`, `x11_gpu.log`, `audio_svc.log`, `errors.log`)
 * - **Wine / Proton:** `filesDir/wine_containers/container_<id>/logs/`
 *   (`wine.log`, `dxvk_vkd3d.log`, `x11_wine.log`, `errors.log`)
 * - **QEMU VM:** `filesDir/qemu_logs/<vm_id>/`
 *   (`qemu.log`, `qmp_serial.log`, `errors.log`)
 *
 * Features:
 * - Automatic 5 MB ring-buffer rotation (retains newest ~4 MB cleanly on line boundary).
 * - Automatic `errors.log` extraction for `ERROR`, `FATAL`, `Exception`, `exit!=0`, `E:`, `ERR`,
 *   `SIGSYS`, `ENOENT`, `ENOSPC`, `Address already in use`, and `libc++` linker errors.
 * - Live `StateFlow<LogHealthSummary>` per target (`errorCount`, `warningCount`, `lastExitCode`,
 *   `diagnoses`) powering container card badges & the Smart Error Diagnosis Banner.
 * - Anonymized `.txt` and `.zip` export bundle builder for safe sharing.
 */
object SnapLinuxContainerLogStore {

    const val MAX_LOG_FILE_BYTES: Long = 5L * 1024L * 1024L // 5 MB
    private const val ROTATED_KEEP_BYTES: Long = 4L * 1024L * 1024L // keep newest 4 MB on rotation
    private const val MAX_LINES_PER_READ = 2000

    enum class TargetScope(val label: String) {
        LINUX("SnapLinux"),
        WINE("Wine / Proton"),
        QEMU("QEMU VM")
    }

    enum class LogChannel(val fileName: String, val label: String) {
        PROVISION("provision.log", "APT / Pkg"),
        DESKTOP("desktop.log", "Desktop / PRoot"),
        X11_GPU("x11_gpu.log", "X11 / GPU"),
        AUDIO_SVC("audio_svc.log", "Audio / Svc"),
        WINE("wine.log", "Wine"),
        DXVK_VKD3D("dxvk_vkd3d.log", "DXVK / VKD3D"),
        X11_WINE("x11_wine.log", "X11 Wine"),
        QEMU("qemu.log", "QEMU"),
        QMP_SERIAL("qmp_serial.log", "QMP / Serial"),
        ERRORS("errors.log", "Errors Only")
    }

    enum class LogSeverity {
        INFO,
        WARN,
        ERROR
    }

    enum class AutoFixActionId(val label: String) {
        REPAIR_CONTAINER("Repair Container"),
        BOOT_SAFE_MODE("Boot Safe Mode (llvmpipe)"),
        TOGGLE_NO_SECCOMP("Toggle PROOT_NO_SECCOMP"),
        ADVANCE_X11_DISPLAY("Advance X11 Display"),
        CLEAN_CACHE("Clean Cache")
    }

    data class LogEntry(
        val id: Long,
        val timestamp: String,
        val channel: LogChannel,
        val severity: LogSeverity,
        val message: String,
        val rawLine: String
    )

    data class LogDiagnosis(
        val code: String,
        val title: String,
        val explanation: String,
        val severity: LogSeverity,
        val actions: List<AutoFixActionId>,
        val sampleLine: String
    )

    data class LogHealthSummary(
        val targetKey: String,
        val scope: TargetScope,
        val ownerId: String,
        val errorCount: Int = 0,
        val warningCount: Int = 0,
        val lastExitCode: Int? = null,
        val diagnoses: List<LogDiagnosis> = emptyList(),
        val lastUpdatedMs: Long = 0L
    )

    private val lockMap = ConcurrentHashMap<String, Any>()
    private val healthFlows = ConcurrentHashMap<String, MutableStateFlow<LogHealthSummary>>()
    private val exitCodeRegex = Regex("""exit(?:\s*code)?\s*[=:]\s*(-?\d+)""", RegexOption.IGNORE_CASE)
    private val errorLineRegex = Regex(
        """(\bERROR\b|\bFATAL\b|\bException\b|\bSIGSYS\b|\bENOENT\b|\bENOSPC\b|\bEACCES\b|Address already in use|^E:\s|\berr:[a-z0-9_]+:|libc\+\+\S*\s+(?:not found|error|failed|missing)|cannot locate symbol|dlopen failed|nodrv_CreateWindow|failed to bind|has no installation candidate|anon mmap error|vtest_client_error|resource_create_front|exit(?:\s*code)?\s*[=:]\s*[1-9]\d*)""",
        RegexOption.IGNORE_CASE
    )
    private val warnLineRegex = Regex("""(\bWARN\b|\bWARNING\b|^W:\s|retrying|timeout|fallback)""", RegexOption.IGNORE_CASE)

    fun targetKey(scope: TargetScope, ownerId: String): String =
        "${scope.name}:${sanitizeId(ownerId)}"

    fun logsDir(filesDir: File, scope: TargetScope, ownerId: String): File {
        val safe = sanitizeId(ownerId)
        val dir = when (scope) {
            TargetScope.LINUX -> File(filesDir, "snaplinux_containers/$safe/logs")
            TargetScope.WINE -> File(filesDir, "wine_containers/container_$safe/logs")
            TargetScope.QEMU -> File(filesDir, "qemu_logs/$safe")
        }
        dir.mkdirs()
        return dir
    }

    fun channelsForScope(scope: TargetScope): List<LogChannel> = when (scope) {
        TargetScope.LINUX -> listOf(
            LogChannel.PROVISION,
            LogChannel.DESKTOP,
            LogChannel.X11_GPU,
            LogChannel.AUDIO_SVC,
            LogChannel.ERRORS
        )
        TargetScope.WINE -> listOf(
            LogChannel.WINE,
            LogChannel.DXVK_VKD3D,
            LogChannel.X11_WINE,
            LogChannel.ERRORS
        )
        TargetScope.QEMU -> listOf(
            LogChannel.QEMU,
            LogChannel.QMP_SERIAL,
            LogChannel.ERRORS
        )
    }

    fun healthFlow(scope: TargetScope, ownerId: String): StateFlow<LogHealthSummary> {
        val key = targetKey(scope, ownerId)
        return healthFlows.getOrPut(key) {
            MutableStateFlow(LogHealthSummary(targetKey = key, scope = scope, ownerId = sanitizeId(ownerId)))
        }.asStateFlow()
    }

    /**
     * Classifies a raw SnapLinux message line into its natural log channel.
     */
    fun classifyLinuxLine(line: String): LogChannel {
        val low = line.lowercase(Locale.ROOT)
        return when {
            low.contains("[snapvm-x11]") || low.contains("x11") || low.contains("turnip") ||
                low.contains("zink") || low.contains("virgl") || low.contains("llvmpipe") ||
                low.contains("snap-boot-check") || low.contains("vulkan") || low.contains("mesa") -> LogChannel.X11_GPU
            low.contains("[snapvm-audio]") || low.contains("pulse") || low.contains("snap-svc") ||
                low.contains("syncthing") || low.contains("code-server") || low.contains("sshd") -> LogChannel.AUDIO_SVC
            low.contains("apt") || low.contains("dpkg") || low.contains("apk") || low.contains("pacman") ||
                low.contains("dnf") || low.contains("provision") || low.contains("mirror") ||
                low.contains("extract") || low.contains("tier ") || low.startsWith("e:") -> LogChannel.PROVISION
            else -> LogChannel.DESKTOP
        }
    }

    /**
     * Classifies a raw Wine message line into its natural log channel.
     */
    fun classifyWineLine(line: String): LogChannel {
        val low = line.lowercase(Locale.ROOT)
        return when {
            low.contains("[snapvm-x11]") || low.contains("x11drv") || low.contains("nodrv_createwindow") ||
                low.contains("xopendisplay") -> LogChannel.X11_WINE
            low.contains("dxvk") || low.contains("vkd3d") || low.contains("vulkan") || low.contains("turnip") ||
                low.contains("mesa") || low.contains("shader") -> LogChannel.DXVK_VKD3D
            else -> LogChannel.WINE
        }
    }

    /**
     * Classifies line severity (`ERROR`, `WARN`, or `INFO`).
     */
    fun detectSeverity(line: String): LogSeverity {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return LogSeverity.INFO
        val low = trimmed.lowercase(Locale.ROOT)
        if (low.startsWith("[snaplinux info] (non-fatal)") ||
            low.startsWith("[cmd] ") ||
            low.contains("** message:") ||
            (low.contains("[wine-arm64ec-cxx-audit]") &&
                !low.contains("fail") &&
                !low.contains("missing") &&
                !low.contains("error")) ||
            (low.contains("oom_score_adj") && low.contains("permission denied")) ||
            (low.contains("dbus-daemon") && (
                low.contains("oom_score_adj") ||
                    low.contains("failed to set fd limit") ||
                    low.contains("rlimit")
                ))
        ) {
            return LogSeverity.INFO
        }
        val exitMatch = exitCodeRegex.find(trimmed)
        if (exitMatch != null) {
            val code = exitMatch.groupValues[1].toIntOrNull()
            if (code != null && code != 0) return LogSeverity.ERROR
        }
        // Benign package-manager progress lines (e.g., "Setting up libgpg-error-l10n",
        // "Setting up fonts-droid-fallback") contain words like "error" or "fallback" inside
        // package names; classify them as INFO unless they actually report a failure.
        val isBenignPkgProgress = (
            low.startsWith("setting up ") ||
                low.startsWith("unpacking ") ||
                low.startsWith("preparing to unpack ") ||
                low.startsWith("selecting previously unselected package ") ||
                low.startsWith("processing triggers for ") ||
                low.startsWith("reading package lists") ||
                low.startsWith("building dependency tree") ||
                low.startsWith("reading state information") ||
                low.startsWith("get:") ||
                low.startsWith("hit:") ||
                low.startsWith("ign:") ||
                low.startsWith("installing ") ||
                low.startsWith("upgrading ")
            ) && !low.contains("dpkg: error") &&
            !low.contains("failed") &&
            !low.contains("could not") &&
            !low.contains("unable to") &&
            !low.contains("exit=")
        if (isBenignPkgProgress) return LogSeverity.INFO
        if ((low.contains("vrend_renderer_fill_caps") && low.contains("stale gl error")) ||
            (low.contains("[snapvm-gpu-guest]") &&
                !low.contains("reverting cleanly") &&
                !low.contains("vtest_client_error") &&
                !low.contains("resource_create_front") &&
                (low.contains("ignoring transient x_getimage badmatch") ||
                    low.contains("badmatch_guarded=1") ||
                    low.contains("transient_x_getimage_badmatch(guarded)") ||
                    (low.contains("virgl_s=yes") &&
                        low.contains("gallium_driver=virpipe") &&
                        low.contains("badmatch") &&
                        low.contains("x_getimage"))))
        ) {
            return LogSeverity.WARN
        }
        if (low.contains("gtk-warning") ||
            low.contains("gdk-warning") ||
            low.contains("glib-warning") ||
            low.contains("glib-gio-warning") ||
            low.contains("gdkpixbuf-warning")
        ) {
            return LogSeverity.WARN
        }
        if (errorLineRegex.containsMatchIn(trimmed)) return LogSeverity.ERROR
        if (warnLineRegex.containsMatchIn(trimmed)) return LogSeverity.WARN
        return LogSeverity.INFO
    }

    /**
     * Appends a single log line to [channel], auto-extracts errors into `errors.log`, rotates
     * files exceeding [maxBytes] (default 5 MB), and updates the live [LogHealthSummary] StateFlow.
     */
    fun appendLine(
        filesDir: File,
        scope: TargetScope,
        ownerId: String,
        channel: LogChannel,
        message: String,
        maxBytes: Long = MAX_LOG_FILE_BYTES
    ) {
        val cleanMsg = message.replace("\r\n", "\n").replace("\r", "\n").trimEnd('\n')
        if (cleanMsg.isBlank()) return
        val key = targetKey(scope, ownerId)
        val lock = lockMap.getOrPut(key) { Any() }
        synchronized(lock) {
            val dir = logsDir(filesDir, scope, ownerId)
            val ts = formatTimestamp(System.currentTimeMillis())
            val lines = cleanMsg.split('\n')
            var addedErrors = 0
            var addedWarnings = 0
            var latestExitCode: Int? = null

            val targetFile = File(dir, channel.fileName)
            val errFile = File(dir, LogChannel.ERRORS.fileName)

            val mainBuf = StringBuilder()
            val errBuf = StringBuilder()
            lines.forEach { line ->
                val severity = detectSeverity(line)
                if (severity == LogSeverity.ERROR) addedErrors++
                else if (severity == LogSeverity.WARN) addedWarnings++
                exitCodeRegex.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                    if (it != 0) latestExitCode = it
                }
                val formatted = "[$ts] [${severity.name}] [${channel.fileName.removeSuffix(".log")}] $line\n"
                mainBuf.append(formatted)
                if (severity == LogSeverity.ERROR && channel != LogChannel.ERRORS) {
                    errBuf.append(formatted)
                }
            }

            appendWithRotation(targetFile, mainBuf.toString(), maxBytes)
            if (errBuf.isNotEmpty()) {
                appendWithRotation(errFile, errBuf.toString(), maxBytes)
            }

            val flow = healthFlows.getOrPut(key) {
                MutableStateFlow(LogHealthSummary(targetKey = key, scope = scope, ownerId = sanitizeId(ownerId)))
            }
            val prev = flow.value
            val diagnoses = if (addedErrors > 0) {
                val recentErrors = readTailLines(errFile, 120)
                diagnoseErrors(recentErrors)
            } else {
                prev.diagnoses
            }
            flow.value = prev.copy(
                errorCount = prev.errorCount + addedErrors,
                warningCount = prev.warningCount + addedWarnings,
                lastExitCode = latestExitCode ?: prev.lastExitCode,
                diagnoses = diagnoses,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    /**
     * Convenience wrapper for streaming SnapLinux lines (auto-classifies channel).
     */
    fun appendLinuxAuto(filesDir: File, containerId: String, line: String) {
        appendLine(filesDir, TargetScope.LINUX, containerId, classifyLinuxLine(line), line)
    }

    /**
     * Convenience wrapper for streaming Wine lines (auto-classifies channel).
     */
    fun appendWineAuto(filesDir: File, prefixId: String, line: String) {
        appendLine(filesDir, TargetScope.WINE, prefixId, classifyWineLine(line), line)
    }

    /**
     * Convenience wrapper for streaming QEMU lines.
     */
    fun appendQemu(filesDir: File, vmId: String, line: String, isQmpOrSerial: Boolean = false) {
        val ch = if (isQmpOrSerial) LogChannel.QMP_SERIAL else LogChannel.QEMU
        appendLine(filesDir, TargetScope.QEMU, vmId, ch, line)
    }

    /**
     * Re-scans existing on-disk logs for [scope]/[ownerId] and refreshes the live [LogHealthSummary].
     */
    fun refreshHealthSummary(filesDir: File, scope: TargetScope, ownerId: String): LogHealthSummary {
        val key = targetKey(scope, ownerId)
        val lock = lockMap.getOrPut(key) { Any() }
        return synchronized(lock) {
            val dir = logsDir(filesDir, scope, ownerId)
            val errLines = readTailLines(File(dir, LogChannel.ERRORS.fileName), 400)
            var warnCount = 0
            var lastExit: Int? = null
            channelsForScope(scope).filter { it != LogChannel.ERRORS }.forEach { ch ->
                readTailLines(File(dir, ch.fileName), 400).forEach { ln ->
                    if (ln.contains("[WARN]")) warnCount++
                    exitCodeRegex.find(ln)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                        if (it != 0) lastExit = it
                    }
                }
            }
            val summary = LogHealthSummary(
                targetKey = key,
                scope = scope,
                ownerId = sanitizeId(ownerId),
                errorCount = errLines.size,
                warningCount = warnCount,
                lastExitCode = lastExit,
                diagnoses = diagnoseErrors(errLines),
                lastUpdatedMs = System.currentTimeMillis()
            )
            healthFlows.getOrPut(key) { MutableStateFlow(summary) }.value = summary
            summary
        }
    }

    /**
     * Loads structured [LogEntry] rows across all channels for [scope]/[ownerId] (or a single [channel]).
     */
    fun loadEntries(
        filesDir: File,
        scope: TargetScope,
        ownerId: String,
        channel: LogChannel? = null,
        maxLines: Int = MAX_LINES_PER_READ
    ): List<LogEntry> {
        val key = targetKey(scope, ownerId)
        val lock = lockMap.getOrPut(key) { Any() }
        return synchronized(lock) {
            val dir = logsDir(filesDir, scope, ownerId)
            val targets = if (channel != null) listOf(channel) else channelsForScope(scope).filter { it != LogChannel.ERRORS }
            var nextId = 1L
            val collected = mutableListOf<LogEntry>()
            targets.forEach { ch ->
                val f = File(dir, ch.fileName)
                readTailLines(f, maxLines).forEach { raw ->
                    collected.add(parseEntry(nextId++, ch, raw))
                }
            }
            if (channel == null) {
                collected.sortedBy { it.timestamp }.takeLast(maxLines)
            } else {
                collected.takeLast(maxLines)
            }
        }
    }

    /**
     * Clears all log files for [scope]/[ownerId] and resets its health summary.
     */
    fun clearLogs(filesDir: File, scope: TargetScope, ownerId: String) {
        val key = targetKey(scope, ownerId)
        val lock = lockMap.getOrPut(key) { Any() }
        synchronized(lock) {
            val dir = logsDir(filesDir, scope, ownerId)
            channelsForScope(scope).forEach { ch ->
                runCatching { File(dir, ch.fileName).delete() }
            }
            healthFlows.getOrPut(key) {
                MutableStateFlow(LogHealthSummary(key, scope, sanitizeId(ownerId)))
            }.value = LogHealthSummary(
                targetKey = key,
                scope = scope,
                ownerId = sanitizeId(ownerId),
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    /**
     * Smart root-cause analyzer mapping real `errors.log` signatures to plain-English explanations
     * and one-tap auto-fix action IDs.
     */
    fun diagnoseErrors(errorLines: List<String>): List<LogDiagnosis> {
        if (errorLines.isEmpty()) return emptyList()
        val found = linkedMapOf<String, LogDiagnosis>()
        for (line in errorLines.asReversed()) {
            val low = line.lowercase(Locale.ROOT)
            when {
                !found.containsKey("ENOSPC") && (low.contains("enospc") || low.contains("no space left")) -> {
                    found["ENOSPC"] = LogDiagnosis(
                        code = "ENOSPC",
                        title = "Device Storage Full",
                        explanation = "A write failed because free storage ran out. Clear package/shader caches or free space in Storage Manager.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.CLEAN_CACHE),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("PORT_BUSY") && (low.contains("address already in use") || low.contains("failed to bind")) -> {
                    found["PORT_BUSY"] = LogDiagnosis(
                        code = "PORT_BUSY",
                        title = "X11 / Socket Port Already in Use",
                        explanation = "Another process or TIME_WAIT socket is holding this display port. Advance to the next free display slot.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.ADVANCE_X11_DISPLAY),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("SIGSYS") && (low.contains("sigsys") || low.contains("bad system call") || low.contains("seccomp")) -> {
                    found["SIGSYS"] = LogDiagnosis(
                        code = "SIGSYS",
                        title = "Kernel Seccomp Blocked a Syscall (SIGSYS)",
                        explanation = "Android's seccomp filter intercepted a Linux syscall. Enable PROOT_NO_SECCOMP=1 and relaunch.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.TOGGLE_NO_SECCOMP),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("EXIT_100") && (low.contains("exit=100") || low.contains("exit code 100") || low.contains("has no installation candidate") || low.contains("dpkg was interrupted")) -> {
                    found["EXIT_100"] = LogDiagnosis(
                        code = "EXIT_100",
                        title = "Package Manager Interrupted / Missing Candidate (exit=100)",
                        explanation = "APT/DPKG encountered a missing package candidate, broken lock, or interrupted configure pass.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.REPAIR_CONTAINER, AutoFixActionId.CLEAN_CACHE),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("ENOENT") && low.contains("enoent") -> {
                    found["ENOENT"] = LogDiagnosis(
                        code = "ENOENT",
                        title = "Missing File or Dangling Symlink (ENOENT)",
                        explanation = "A target path or PRoot symlink could not be opened. Run Repair Container to sanitize dangling links.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.REPAIR_CONTAINER),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("PULSE_UNREACHABLE") && (low.contains("pulseaudio") && (low.contains("refused") || low.contains("unreachable") || low.contains("failed"))) -> {
                    found["PULSE_UNREACHABLE"] = LogDiagnosis(
                        code = "PULSE_UNREACHABLE",
                        title = "PulseAudio Bridge Unreachable",
                        explanation = "Guest audio could not reach tcp:127.0.0.1:4713. Restarting audio or repairing the container will restore sound.",
                        severity = LogSeverity.WARN,
                        actions = listOf(AutoFixActionId.REPAIR_CONTAINER),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("MISSING_DE") && (low.contains("startxfce4: not found") || low.contains("startlxqt: not found") || low.contains("command not found") && low.contains("xfce")) -> {
                    found["MISSING_DE"] = LogDiagnosis(
                        code = "MISSING_DE",
                        title = "Desktop Environment Binary Missing",
                        explanation = "The configured desktop session launcher is missing from PATH. Run Repair Container to reinstall Tier 1 desktop packages.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.REPAIR_CONTAINER),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("LIBCPP") && (low.contains("libc++") || low.contains("cannot locate symbol") || low.contains("dlopen failed")) -> {
                    found["LIBCPP"] = LogDiagnosis(
                        code = "LIBCPP",
                        title = "C++ / Linker Symbol Mismatch (libc++)",
                        explanation = "A runtime library conflicted with host/guest libc++. Try Safe Mode or Repair Container.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.BOOT_SAFE_MODE, AutoFixActionId.REPAIR_CONTAINER),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("ELECTRON_VA_OOM") && low.contains("anon mmap error") -> {
                    found["ELECTRON_VA_OOM"] = LogDiagnosis(
                        code = "ELECTRON_VA_OOM",
                        title = "App Exceeded Android Virtual Address Space (39-bit VA)",
                        explanation = "This Windows Electron/Chromium app tried to reserve a massive V8 memory cage larger than Android's 512 GB virtual address ceiling. Use the web version or a native Android/Linux client instead.",
                        severity = LogSeverity.ERROR,
                        actions = emptyList(),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("WINEDBG_731") && (low.contains("winedbg") && (low.contains("731") || low.contains("--auto"))) -> {
                    found["WINEDBG_731"] = LogDiagnosis(
                        code = "WINEDBG_731",
                        title = "Wine Crash Debugger Failed (winedbg --auto, 731)",
                        explanation = "Wine could not attach its crash debugger after a fault (frequently caused by Electron/Chromium V8 anon mmap OOM on Android's 39-bit VA ceiling). Retry with --js-flags=--max-old-space-size=512 --disable-gpu-sandbox or use a native Linux/Android client.",
                        severity = LogSeverity.ERROR,
                        actions = emptyList(),
                        sampleLine = line.take(180)
                    )
                }
                !found.containsKey("GPU_CRASH") && (low.contains("turnip") || low.contains("zink") || low.contains("vk_error") || low.contains("segmentation fault")) -> {
                    found["GPU_CRASH"] = LogDiagnosis(
                        code = "GPU_CRASH",
                        title = "GPU / Vulkan Driver Fault",
                        explanation = "Hardware acceleration faulted. Boot in Safe Mode (llvmpipe software rendering) to recover cleanly.",
                        severity = LogSeverity.ERROR,
                        actions = listOf(AutoFixActionId.BOOT_SAFE_MODE),
                        sampleLine = line.take(180)
                    )
                }
            }
            if (found.size >= 5) break
        }
        return found.values.toList()
    }

    /**
     * Anonymizes absolute app data paths, usernames, and emails before sharing logs publicly.
     */
    fun anonymizeForSharing(raw: String): String =
        raw.replace(Regex("""/data/user/\d+/[^/\s]+"""), "/data/[APP_DATA]")
            .replace(Regex("""/data/data/[^/\s]+"""), "/data/[APP_DATA]")
            .replace(Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""), "[EMAIL_REDACTED]")
            .replace(Regex("""(?i)(api[_-]?key|token|password|secret)\s*[:=]\s*[^\s,;]+"""), "$1=[REDACTED]")

    /**
     * Exports an anonymized `.txt` bundle containing summary, diagnoses, and all channel tails.
     */
    fun exportAnonymizedBundleTxt(
        filesDir: File,
        scope: TargetScope,
        ownerId: String,
        outputFile: File
    ): File {
        val summary = refreshHealthSummary(filesDir, scope, ownerId)
        val dir = logsDir(filesDir, scope, ownerId)
        val sb = StringBuilder()
        sb.appendLine("=== SnapVM Studio Advanced Diagnostics Bundle ===")
        sb.appendLine("Scope: ${scope.label} | Target: ${sanitizeId(ownerId)}")
        sb.appendLine("Generated: ${formatTimestamp(System.currentTimeMillis())}")
        sb.appendLine("Errors: ${summary.errorCount} | Warnings: ${summary.warningCount} | Last Exit: ${summary.lastExitCode ?: "none"}")
        if (summary.diagnoses.isNotEmpty()) {
            sb.appendLine("\n--- Auto-Diagnoses ---")
            summary.diagnoses.forEach { d ->
                sb.appendLine("[${d.code}] ${d.title}: ${d.explanation}")
            }
        }
        channelsForScope(scope).forEach { ch ->
            val f = File(dir, ch.fileName)
            if (f.isFile && f.length() > 0L) {
                sb.appendLine("\n--- ${ch.fileName} ---")
                readTailLines(f, 500).forEach { sb.appendLine(it) }
            }
        }
        return RootfsSafeIo.safeWriteFileAtomic(outputFile, anonymizeForSharing(sb.toString()))
    }

    /**
     * Exports an anonymized `.zip` bundle containing each log channel as a separate file.
     */
    fun exportAnonymizedBundleZip(
        filesDir: File,
        scope: TargetScope,
        ownerId: String,
        outputZip: File
    ): File {
        val dir = logsDir(filesDir, scope, ownerId)
        val summary = refreshHealthSummary(filesDir, scope, ownerId)
        outputZip.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
            val summaryText = buildString {
                appendLine("Scope=${scope.label}")
                appendLine("Target=${sanitizeId(ownerId)}")
                appendLine("Errors=${summary.errorCount}")
                appendLine("Warnings=${summary.warningCount}")
                appendLine("LastExit=${summary.lastExitCode ?: "none"}")
                summary.diagnoses.forEach { appendLine("Diagnosis[${it.code}]=${it.title}") }
            }
            zos.putNextEntry(ZipEntry("summary.txt"))
            zos.write(anonymizeForSharing(summaryText).toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            channelsForScope(scope).forEach { ch ->
                val f = File(dir, ch.fileName)
                if (f.isFile && f.length() > 0L) {
                    val content = readTailLines(f, 1500).joinToString("\n")
                    zos.putNextEntry(ZipEntry(ch.fileName))
                    zos.write(anonymizeForSharing(content).toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                }
            }
        }
        return outputZip
    }

    /**
     * Builds a compact prompt payload containing the `errors.log` tail for SnapAI diagnosis.
     */
    fun buildSnapAiErrorContext(filesDir: File, scope: TargetScope, ownerId: String): String {
        val errFile = File(logsDir(filesDir, scope, ownerId), LogChannel.ERRORS.fileName)
        val tail = readTailLines(errFile, 80)
        val diagnoses = diagnoseErrors(tail)
        return buildString {
            appendLine("Diagnose and fix ${scope.label} (${sanitizeId(ownerId)}):")
            if (diagnoses.isNotEmpty()) {
                appendLine("Detected signatures: ${diagnoses.joinToString(", ") { it.code }}")
            }
            if (tail.isEmpty()) {
                appendLine("No errors recorded in errors.log.")
            } else {
                appendLine("--- errors.log (tail) ---")
                tail.forEach { appendLine(anonymizeForSharing(it)) }
            }
        }
    }

    private fun appendWithRotation(file: File, text: String, maxBytes: Long) {
        file.parentFile?.mkdirs()
        val payload = text.toByteArray(StandardCharsets.UTF_8)
        if (file.isFile && file.length() + payload.size > maxBytes) {
            rotateRingBuffer(file, maxBytes = maxBytes, keepBytes = minOf(ROTATED_KEEP_BYTES, (maxBytes * 4L) / 5L))
        }
        FileOutputStream(file, true).use { fos ->
            fos.write(payload)
            fos.flush()
        }
    }

    private fun rotateRingBuffer(file: File, maxBytes: Long, keepBytes: Long) {
        runCatching {
            if (!file.isFile || file.length() <= maxBytes) return
            val len = file.length()
            val targetKeep = keepBytes.coerceIn(1024L, len)
            val startOffset = (len - targetKeep).coerceAtLeast(0L)
            val keptBytes = RandomAccessFile(file, "r").use { raf ->
                raf.seek(startOffset)
                val buf = ByteArray(targetKeep.toInt())
                raf.readFully(buf)
                buf
            }
            // Snap forward to the first newline so rotated file begins cleanly on a log line
            val nlIdx = keptBytes.indexOf('\n'.code.toByte())
            val sliceStart = if (nlIdx in 0 until keptBytes.size - 1) nlIdx + 1 else 0
            val tmp = File(file.parentFile, ".${file.name}.rot.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(keptBytes, sliceStart, keptBytes.size - sliceStart)
                out.flush()
            }
            if (!tmp.renameTo(file)) {
                file.writeBytes(keptBytes.copyOfRange(sliceStart, keptBytes.size))
                tmp.delete()
            }
        }
    }

    private fun readTailLines(file: File, maxLines: Int): List<String> {
        if (!file.isFile || file.length() == 0L) return emptyList()
        return runCatching {
            // Bound memory read to newest 512 KB for snappy 120 Hz UI reloads
            val len = file.length()
            val readLen = minOf(len, 512L * 1024L).toInt()
            val startOffset = len - readLen
            val bytes = RandomAccessFile(file, "r").use { raf ->
                raf.seek(startOffset)
                val buf = ByteArray(readLen)
                raf.readFully(buf)
                buf
            }
            val text = String(bytes, StandardCharsets.UTF_8)
            val lines = text.split('\n').filter { it.isNotBlank() }
            if (startOffset > 0L && lines.size > 1) lines.drop(1).takeLast(maxLines) else lines.takeLast(maxLines)
        }.getOrDefault(emptyList())
    }

    private fun parseEntry(id: Long, fallbackChannel: LogChannel, raw: String): LogEntry {
        val m = Regex("""^\[([^\]]+)]\s+\[([^\]]+)]\s+\[([^\]]+)]\s*(.*)$""").find(raw)
        if (m != null) {
            val ts = m.groupValues[1]
            val sev = runCatching { LogSeverity.valueOf(m.groupValues[2].uppercase(Locale.ROOT)) }
                .getOrDefault(detectSeverity(raw))
            val chName = m.groupValues[3]
            val msg = m.groupValues[4]
            val ch = LogChannel.entries.firstOrNull { it.fileName.removeSuffix(".log") == chName } ?: fallbackChannel
            return LogEntry(id = id, timestamp = ts, channel = ch, severity = sev, message = msg, rawLine = raw)
        }
        return LogEntry(
            id = id,
            timestamp = "",
            channel = fallbackChannel,
            severity = detectSeverity(raw),
            message = raw,
            rawLine = raw
        )
    }

    private fun formatTimestamp(ms: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return sdf.format(Date(ms))
    }

    private fun sanitizeId(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }
}
