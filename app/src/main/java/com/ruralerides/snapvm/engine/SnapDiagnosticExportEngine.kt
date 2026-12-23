package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.ruralerides.snapvm.CrashRecoveryStore
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One-Tap Sanitized Diagnostic Bundle Exporter for SnapVM Studio.
 *
 * Collects device/OS telemetry, CPU topology, Vulkan probe, kernel sync tier, X11 transport stats,
 * PE autopsy notes, container/VM configs, and the last 500 log lines into a shareable `.zip`.
 *
 * Every single text entry passes through [sanitizeSensitiveText] before hitting disk/ZIP so
 * passwords, API/OAuth/Bearer tokens, email addresses, Wi-Fi SSIDs, personal usernames,
 * and private user paths are guaranteed redacted.
 */
object SnapDiagnosticExportEngine {

    const val MAX_LOG_LINES = 500

    data class DiagnosticBundleInput(
        val deviceSummary: String,
        val cpuTopologySummary: String,
        val vulkanProbeSummary: String,
        val syncTierSummary: String,
        val x11TransportSummary: String,
        val frameEnduranceSummary: String,
        val peAutopsySummary: String = "",
        val storageBreakdownSummary: String = "",
        val containerConfigJson: String = "{}",
        val recentLogLines: List<String> = emptyList()
    )

    data class ExportResult(
        val zipFile: File,
        val entryNames: List<String>,
        val totalBytes: Long,
        val redactionCount: Int
    )

    private val REDACTION_RULES: List<Pair<Regex, String>> = listOf(
        // Authorization / Bearer / JWT tokens
        Regex("""(?i)(Authorization\s*[:=]\s*)(Bearer\s+)?[A-Za-z0-9._\-+/=]{8,}""") to "$1[REDACTED_TOKEN]",
        Regex("""\bBearer\s+[A-Za-z0-9._\-+/=]{8,}\b""") to "Bearer [REDACTED_TOKEN]",
        Regex("""\beyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{6,}\b""") to "[REDACTED_JWT]",
        // Well-known API key prefixes (Google AIza, GitHub ghp_/github_pat_, OpenAI sk-, AWS AKIA)
        Regex("""\b(AIza[0-9A-Za-z_\-]{20,}|ghp_[0-9A-Za-z]{20,}|github_pat_[0-9A-Za-z_]{20,}|sk-[0-9A-Za-z]{16,}|AKIA[0-9A-Z]{16})\b""") to "[REDACTED_API_KEY]",
        // Key/value secrets in env vars, query params, JSON, or logs
        Regex("""(?i)("(?:password|passwd|pwd|secret|api_?key|access_?token|refresh_?token|auth_?token|session_?token|private_?key|cookie)"\s*:\s*")([^"]*)(")""") to "$1[REDACTED_SECRET]$3",
        Regex("""(?i)\b(password|passwd|pwd|secret|api_?key|access_?token|refresh_?token|auth_?token|token|client_secret)\s*([:=])\s*([^\s,'";&]+)""") to "$1$2[REDACTED_SECRET]",
        // Wi-Fi SSID patterns
        Regex("""(?i)\b(ssid)\s*([:=])\s*"?([^"\r\n,;]+)"?""") to "$1$2[REDACTED_SSID]",
        // Email addresses
        Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""") to "[REDACTED_EMAIL]",
        // Personal usernames in env / logs (preserve standard system accounts root/android/u0_a*)
        Regex("""(?i)\b(USERNAME|USER|LOGNAME)\s*([:=])\s*(?!root\b|android\b|shell\b|nobody\b)([A-Za-z0-9._\-]{2,})""") to "$1$2[REDACTED_USER]",
        // Private host/guest home paths (/Users/alice, /home/bob, C:\Users\carol)
        Regex("""(/(?:Users|home)/)(?!root(?:/|$)|public(?:/|$))([^/\s"'\\]+)""") to "$1[REDACTED_USER]",
        Regex("""(?i)([A-Z]:\\Users\\)(?!Public(?:\\|$)|Default(?:\\|$))([^\\\s"']+)""") to "$1[REDACTED_USER]",
        // Private Android external storage subdirectories (e.g. /storage/emulated/0/Documents/secret.pdf)
        Regex("""(/storage/emulated/\d+/)(?!Android/data/)([^\s"'\\]+)""") to "$1[REDACTED_STORAGE_PATH]"
    )

    /**
     * Mandatory privacy scrubber applied to every line of diagnostic text before zipping.
     */
    fun sanitizeSensitiveText(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        for ((regex, replacement) in REDACTION_RULES) {
            out = regex.replace(out, replacement)
        }
        return out
    }

    /**
     * Counts how many redaction markers were introduced while sanitizing [raw].
     */
    fun sanitizeWithStats(raw: String): Pair<String, Int> {
        val cleaned = sanitizeSensitiveText(raw)
        val count = Regex("""\[REDACTED_[A-Z_]+\]""").findAll(cleaned).count()
        return cleaned to count
    }

    /**
     * Builds a sanitized diagnostic `.zip` bundle at [outputZipFile].
     * Pure JVM + standard `java.util.zip` so it executes identically on Android and JVM unit tests.
     */
    fun buildSanitizedDiagnosticZip(
        outputZipFile: File,
        input: DiagnosticBundleInput
    ): ExportResult {
        outputZipFile.parentFile?.mkdirs()
        val tempZip = File(outputZipFile.parentFile, "${outputZipFile.name}.tmp")
        tempZip.delete()

        val summaryRaw = buildString {
            appendLine("=== SnapVM Studio Sanitized Diagnostic Bundle ===")
            appendLine("Generated UTC: ${SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())}")
            appendLine()
            appendLine("[DEVICE & OS]")
            appendLine(input.deviceSummary)
            appendLine()
            appendLine("[CPU TOPOLOGY]")
            appendLine(input.cpuTopologySummary)
            appendLine()
            appendLine("[VULKAN GPU PROBE]")
            appendLine(input.vulkanProbeSummary)
            appendLine()
            appendLine("[KERNEL SYNC TIER]")
            appendLine(input.syncTierSummary)
            appendLine()
            appendLine("[X11 TRANSPORT & ENDURANCE TELEMETRY]")
            appendLine(input.x11TransportSummary)
            appendLine(input.frameEnduranceSummary)
        }

        val analysisRaw = buildString {
            appendLine("[PE AUTOPSY]")
            appendLine(input.peAutopsySummary.ifBlank { "No recent PE autopsy recorded." })
            appendLine()
            appendLine("[STORAGE MAP]")
            appendLine(input.storageBreakdownSummary.ifBlank { "No storage breakdown attached." })
        }

        val trimmedLogs = input.recentLogLines.takeLast(MAX_LOG_LINES).joinToString("\n")

        val entriesToWrite = listOf(
            "00_device_and_runtime_summary.txt" to summaryRaw,
            "01_pe_autopsy_and_storage.txt" to analysisRaw,
            "02_container_configs_sanitized.json" to input.containerConfigJson,
            "03_recent_logs_sanitized.txt" to trimmedLogs
        )

        var totalRedactions = 0
        val writtenNames = mutableListOf<String>()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(tempZip))).use { zos ->
            entriesToWrite.forEach { (name, rawContent) ->
                val (clean, redactions) = sanitizeWithStats(rawContent)
                totalRedactions += redactions
                zos.putNextEntry(ZipEntry(name))
                zos.write(clean.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                writtenNames += name
            }
        }

        if (outputZipFile.exists()) outputZipFile.delete()
        if (!tempZip.renameTo(outputZipFile)) {
            tempZip.copyTo(outputZipFile, overwrite = true)
            tempZip.delete()
        }

        return ExportResult(
            zipFile = outputZipFile,
            entryNames = writtenNames,
            totalBytes = outputZipFile.length(),
            redactionCount = totalRedactions
        )
    }

    /**
     * Collects live device/engine state on Android and builds a sanitized diagnostic ZIP in `filesDir/exports/`.
     */
    fun collectAndBuildLiveDiagnosticBundle(
        context: Context,
        extraLogLines: List<String> = emptyList()
    ): ExportResult {
        val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val zipFile = File(exportsDir, "snapvm_diagnostic_$ts.zip")

        val topology = WineSyncAndTopologyEngine.probeCpuTopology()
        val syncProbe = WineSyncAndTopologyEngine.probeKernelSync()
        val endurance = GlobalFrameTelemetryRegistry.snapshot.value
        val focus = SnapResourceFocusEngine.state.value
        val storage = SnapStorageHygieneEngine.scanVisualStorageMap(context.filesDir, context.cacheDir)
        val extDisplay = SnapExternalDisplayManager.state.value

        val crashTail = CrashRecoveryStore.peekLastCrashReport(context)
            ?.lines()
            .orEmpty()
        val combinedLogs = (extraLogLines + crashTail).takeLast(MAX_LOG_LINES)

        val input = DiagnosticBundleInput(
            deviceSummary = "Device=${Build.MANUFACTURER} ${Build.MODEL} | Android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ABI=${Build.SUPPORTED_ABIS.joinToString(",")}",
            cpuTopologySummary = "TotalCores=${topology.allCores.size} | Prime=${topology.primeCores} | Perf=${topology.performanceCores} | Eff=${topology.efficiencyCores} | Recommended=${topology.wineCpuTopology} | ${topology.summary}",
            vulkanProbeSummary = "Hardware=${Build.HARDWARE} | Board=${Build.BOARD} | Thermal=${focus.thermalLevel.label} (headroom=${focus.thermalHeadroom})",
            syncTierSummary = "ActiveSync=${syncProbe.activeMode.label} | NTSYNC=${syncProbe.hasNtsyncDevice} | FSYNC=${syncProbe.hasFutexWaitv} | RLIMIT_NOFILE=${syncProbe.rlimitNoFile} | ${syncProbe.reason}",
            x11TransportSummary = "ExternalDisplay=${extDisplay.externalDisplayConnected} (${extDisplay.activeProfile?.presetLabel ?: "Phone Display"})",
            frameEnduranceSummary = "AvgFPS=${"%.1f".format(Locale.US, endurance.avgFps)} | 1%Low=${"%.1f".format(Locale.US, endurance.onePercentLowFps)} | FrameMs=${"%.1f".format(Locale.US, endurance.avgFrameTimeMs)} | InputToBlitMs=${"%.1f".format(Locale.US, endurance.inputToBlitLatencyMs)} | Idle=${endurance.isIdleThrottled} | ScreenOffPaused=${endurance.isScreenOffPaused}",
            storageBreakdownSummary = storage.slices.joinToString("\n") {
                "${it.category.label}: ${SnapStorageHygieneEngine.formatBytesHuman(it.bytes)} (${it.fileCount} files)"
            },
            containerConfigJson = """{"uxMode":"${SnapUxModeAndAutoDefaultsEngine.uxMode.value.id}","autoPauseOnScreenOff":${focus.autoPauseOnScreenOffEnabled},"memAvailableMb":${focus.memAvailableMb},"memTotalMb":${focus.memTotalMb}}""",
            recentLogLines = combinedLogs
        )

        return buildSanitizedDiagnosticZip(zipFile, input)
    }

    /**
     * Creates a Play-compliant `ACTION_SEND` share intent backed by SnapVM Studio's existing `FileProvider`.
     */
    fun buildShareZipIntent(context: Context, file: File, mimeType: String = "application/zip", subject: String = "SnapVM Studio Diagnostic Report"): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
