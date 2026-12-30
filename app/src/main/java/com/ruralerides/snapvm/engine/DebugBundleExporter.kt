package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pass 11.3 — 1-Tap Sanitized Debug Bundle Exporter (`DebugBundleExporter`).
 *
 * Adds an "Export Diagnostic Bundle" action in the VM console and crash sheet that
 * packages a sanitized `.txt`/`.zip` report via Android's native Share sheet containing:
 * - `DeviceHardwareProfile` (SoC, GPU, RAM tier, page size, thermal status)
 * - Active binary audit status (`NativeBinaryAuditor`)
 * - Sanitized QEMU / Wine launch arguments (stripping personal file paths or credentials)
 * - Vulkan driver & AVF capability report
 * - Last 200 lines of QEMU stderr / serial ring buffer
 */
object DebugBundleExporter {

    private val USER_PATH_REGEX = Regex("""(/storage/emulated/\d+/|/sdcard/|/data/user/\d+/[^/\s]+/files/)([^\s"']*)""")
    private val CREDENTIAL_REGEX = Regex("""(?i)(password|passwd|token|secret|key)\s*[:=]\s*([^\s,"']+)""")

    fun sanitizeDiagnosticString(raw: String): String {
        var sanitized = USER_PATH_REGEX.replace(raw) { matchResult ->
            val prefix = matchResult.groupValues[1]
            val tail = matchResult.groupValues[2].substringAfterLast('/', "<redacted_file>")
            "${prefix}<redacted_path>/$tail"
        }
        sanitized = CREDENTIAL_REGEX.replace(sanitized) { matchResult ->
            "${matchResult.groupValues[1]}=<REDACTED>"
        }
        return sanitized
    }

    fun mergeSessionLogAndRing(
        sessionLogText: String,
        recentLogLines: List<String>,
        maxMergedLines: Int = 2400
    ): List<String> {
        val fileLines = sessionLogText
            .lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .toList()
        if (fileLines.isEmpty()) return recentLogLines
        val combined = if (fileLines.size <= maxMergedLines) {
            fileLines
        } else {
            val headerLines = fileLines.take(200)
            val tailLines = fileLines.takeLast((maxMergedLines - 200).coerceAtLeast(400))
            headerLines + listOf("--- [truncated ${fileLines.size - headerLines.size - tailLines.size} middle session log lines] ---") + tailLines
        }
        if (recentLogLines.isEmpty()) return combined
        val existingTail = combined.takeLast(80).toSet()
        val extraRing = recentLogLines.filterNot { line ->
            existingTail.any { it.endsWith(line) }
        }
        return combined + extraRing
    }

    fun buildSanitizedReportText(
        profile: DeviceHardwareProfile,
        binaryReport: NativeBinaryAuditor.NativeBinaryAuditReport,
        vm: VirtualMachineEntity?,
        rawLaunchCommandArgs: List<String>,
        recentLogLines: List<String>,
        tunerConfig: VmRuntimeTunerConfig? = null
    ): String {
        val sb = StringBuilder()
        val diagReport = Win7VmvgaDiagParser.parse(recentLogLines)
        sb.appendLine("=== SnapVM Studio Diagnostic Bundle (Sanitized) ===")
        sb.appendLine("GeneratedTimestampMs: ${System.currentTimeMillis()}")
        sb.appendLine()
        sb.appendLine(
            sanitizeDiagnosticString(
                diagReport.toFormattedSummary(vmName = vm?.name, tunerConfig = tunerConfig)
            )
        )
        sb.appendLine()
        sb.appendLine("--- 1. DeviceHardwareProfile ---")
        sb.appendLine("DeviceModel: ${profile.deviceModel}")
        sb.appendLine("SoC: ${profile.socModel}")
        sb.appendLine("PrimaryAbi: ${profile.primaryAbi} | SupportedAbis: ${profile.supportedAbis.joinToString()}")
        sb.appendLine("CPU Topology: ${profile.cpuTopology.displayName} (${profile.coreCount} cores: ${profile.bigCoreIndices.size} Big / ${profile.littleCoreIndices.size} Little)")
        sb.appendLine("CPU Features: LSE=${profile.cpuFeatures.hasAtomicsLse}, PAuth=${profile.cpuFeatures.hasPac}, SSBS=${profile.cpuFeatures.hasSsbs}, SVE=${profile.cpuFeatures.hasSve}")
        sb.appendLine("GPU: ${profile.gpuFamily.displayName} (${profile.glRenderer}) | BCnNative=${profile.supportsNativeBcnCompression}")
        sb.appendLine("RAM: ${profile.totalRamMb} MB (${profile.ramTier.displayName}) | Available=${profile.availableRamMb} MB")
        sb.appendLine("VirtualizationTier: ${profile.virtualizationTier.displayName}")
        sb.appendLine("Audio: SampleRate=${profile.nativeAudioSampleRateHz}Hz, Burst=${profile.nativeAudioFramesPerBurst}, AAudioMMAP=${profile.supportsLowLatencyAAudioMmap}")
        sb.appendLine()
        sb.appendLine("--- 2. NativeBinaryAuditor (${binaryReport.readyCount}/${binaryReport.totalCount} ready) ---")
        for ((id, status) in binaryReport.components) {
            sb.appendLine(" - ${id.name}: ready=${status.isReady}, size=${status.fileSizeBytes}, badge=${status.uiBadgeText}")
        }
        sb.appendLine()
        if (vm != null) {
            sb.appendLine("--- 3. Active VM / Wine Profile ---")
            sb.appendLine("VM ID: ${vm.id} | Architecture: ${vm.architecture} | OS Family: ${vm.osFamily}")
            sb.appendLine("WineEnvironmentType: ${vm.wineEnvironmentType} | ExecutionMode: ${vm.userspaceExecutionMode}")
            sb.appendLine("Cores: ${vm.cpuCores} | RAM: ${vm.ramLimitMb} MB | VGA: ${vm.vgaCard}")
            sb.appendLine("Box64Preset: ${vm.box64DynarecPreset} | FEX_SMC: ${vm.fexSmcChecksMode}")
            sb.appendLine("AdrenoDriverMode: ${vm.adrenoDriverMode} | Upscaler: ${vm.displayUpscalerMode} (${vm.guestRenderResolutionScale})")
            sb.appendLine()
        }
        sb.appendLine("--- 4. Sanitized Launch Command Arguments ---")
        val sanitizedArgs = rawLaunchCommandArgs.map { sanitizeDiagnosticString(it) }
        sb.appendLine(sanitizedArgs.joinToString(" "))
        sb.appendLine()
        sb.appendLine("--- 5. Sanitized QEMU / DXVK / QGE Log (Startup Headers + Last 600 Lines) ---")
        val tailLines = recentLogLines.takeLast(600)
        val pinnedHeaders = recentLogLines.dropLast(tailLines.size).filter { line ->
            line.contains("[SNAPVM-BUILD-FP]") ||
                line.contains("[SNAPVM-VMVGA-BUILD]") ||
                line.contains("[VMVGA-VULKAN]") ||
                line.contains("SnapVM Vulkan Filter:") ||
                line.contains("[SNAPVM-VMVGA-VK]") ||
                line.contains("[SNAPVM-VMVGA-D3D11]") ||
                line.contains("[SNAPVM-VMVGA-D3D9]") ||
                line.contains("[SNAPVM-VMVGA-DIAG]") ||
                line.contains("[SNAPVM-VMVGA-CMDS]") ||
                line.contains("[SNAPVM-VMVGA-CMD]")
        }.take(120)
        if (pinnedHeaders.isEmpty() && tailLines.isEmpty()) {
            sb.appendLine("(No recent stderr/serial log entries recorded)")
        } else {
            if (pinnedHeaders.isNotEmpty()) {
                sb.appendLine("# Pinned Earlier Diagnostic Headers (${pinnedHeaders.size}):")
                for (line in pinnedHeaders) {
                    sb.appendLine(sanitizeDiagnosticString(line))
                }
                sb.appendLine("# Recent Session Tail (${tailLines.size} lines):")
            }
            for (line in tailLines) {
                sb.appendLine(sanitizeDiagnosticString(line))
            }
        }
        return sb.toString()
    }

    fun exportDiagnosticBundleFiles(
        context: Context,
        vm: VirtualMachineEntity?,
        rawLaunchCommandArgs: List<String>,
        recentLogLines: List<String>
    ): Pair<File, File> {
        val profile = DeviceHardwareProfiler.getOrProbeProfile(context)
        val binaryReport = NativeBinaryAuditor.auditAllComponents(context)
        val tunerConfig = vm?.let {
            VmRuntimeTunerStore.load(context, it.id, it.targetGuestRefreshRateHz)
        }
        val sessionLogText = vm?.let {
            QemuVmBundleManager.readRecentSessionLog(context.filesDir, it.id, maxChars = 192_000)
        }.orEmpty()
        val effectiveLogs = mergeSessionLogAndRing(sessionLogText, recentLogLines)
        val reportText = buildSanitizedReportText(
            profile = profile,
            binaryReport = binaryReport,
            vm = vm,
            rawLaunchCommandArgs = rawLaunchCommandArgs,
            recentLogLines = effectiveLogs,
            tunerConfig = tunerConfig
        )

        val exportDir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val txtFile = File(exportDir, "snapvm_diagnostic_report.txt")
        txtFile.writeText(reportText)

        val zipFile = File(exportDir, "snapvm_diagnostic_bundle.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("snapvm_diagnostic_report.txt"))
            zos.write(reportText.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return Pair(txtFile, zipFile)
    }

    fun createShareDiagnosticIntent(
        context: Context,
        vm: VirtualMachineEntity?,
        rawLaunchCommandArgs: List<String>,
        recentLogLines: List<String>
    ): Intent {
        val (txtFile, zipFile) = exportDiagnosticBundleFiles(
            context = context,
            vm = vm,
            rawLaunchCommandArgs = rawLaunchCommandArgs,
            recentLogLines = recentLogLines
        )
        val reportText = txtFile.readText()
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "SnapVM Studio Diagnostic Report")
            putExtra(Intent.EXTRA_TEXT, reportText)
            runCatching {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    zipFile
                )
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
