package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.core.diagnostics.SnapStudioTelemetryAggregator
import com.ruralerides.snapvm.core.diagnostics.SnapUnifiedBenchmarkRunner
import com.ruralerides.snapvm.core.licenses.OpenSourceLicensesRegistry
import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.engine.SnapSpeedBenchmarkEngine
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Phase 5 Unified Studio Diagnostics, Live On-Device Benchmark Runner & Open-Source SPDX
 * Compliance Panel (`StudioPhase5CommandPanel`).
 *
 * Wired directly into [com.ruralerides.snapvm.ui.screens.TelemetryDashboardScreen]. All disk I/O
 * and hardware benchmarks execute off the main thread (`Dispatchers.IO` / `Dispatchers.Default`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudioPhase5CommandPanel(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()

    val aggregator = remember(context) { SnapStudioTelemetryAggregator(context.filesDir) }
    val benchmarkRunner = remember(context) { SnapUnifiedBenchmarkRunner(context.filesDir, context.cacheDir) }
    val licenseAudit = remember { OpenSourceLicensesRegistry.auditLicenseCompliance() }

    var report by remember { mutableStateOf<SnapStudioTelemetryAggregator.StudioDiagnosticsReport?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var isBenchmarkRunning by remember { mutableStateOf(false) }
    var lastSuiteResult by remember { mutableStateOf<SnapUnifiedBenchmarkRunner.HostSuiteResult?>(null) }
    var benchmarkHistory by remember { mutableStateOf<List<SnapSpeedBenchmarkEngine.BenchmarkRecord>>(emptyList()) }

    var licensesExpanded by remember { mutableStateOf(false) }
    var licenseSearch by remember { mutableStateOf("") }

    LaunchedEffect(aggregator) {
        isRefreshing = true
        val captured = withContext(Dispatchers.IO) { aggregator.captureReport() }
        val hist = SnapSpeedBenchmarkEngine.loadHistoryAsync(
            context.filesDir,
            SnapSpeedBenchmarkEngine.BenchmarkEngineKind.QEMU,
            SnapUnifiedBenchmarkRunner.HOST_BENCHMARK_TARGET_ID
        )
        report = captured
        benchmarkHistory = hist
        isRefreshing = false
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("phase5_studio_command_panel"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Unified Multi-Engine Health & Diagnostics Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .testTag("phase5_diagnostics_card")
        ) {
            if (tokens.hasHeaderBar) {
                SnapVmWindowHeaderStrip(
                    title = "Studio Diagnostics • Phases 1–5",
                    subtitle = report?.let { "${it.kernel.hostPageSizeBytes / 1024} KB page • ${it.kernel.openFdCount} FDs" } ?: "Probing host…",
                    tokens = tokens
                )
            }
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.HealthAndSafety,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Unified Multi-Engine Diagnostics",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Live /proc kernel, FD hygiene, Wine, Linux & QEMU inventory",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                val currentReport = report
                if (currentReport != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Phase5MetricChip(
                            label = "RAM Avail",
                            value = "${currentReport.kernel.memAvailableKb / 1024L} MB"
                        )
                        Phase5MetricChip(
                            label = "Open FDs",
                            value = "${currentReport.kernel.openFdCount}/${currentReport.kernel.fdSoftLimit}"
                        )
                        Phase5MetricChip(
                            label = "Page Size",
                            value = "${currentReport.kernel.hostPageSizeBytes / 1024} KB"
                        )
                        Phase5MetricChip(
                            label = "Load 1m",
                            value = String.format(Locale.US, "%.2f", currentReport.kernel.loadAvg1m)
                        )
                    }

                    // Subsystem Inventory Strip
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(tokens.nestedPanelShape())
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "GPU: ${currentReport.inventory.gpuRendererSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Phase 1 Storage: ${currentReport.inventory.storageBaseLayersCount} base layers • ${currentReport.inventory.storageContainersCount} overlays • ${currentReport.inventory.installedGpuDriversCount} GPU slots",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Phase 2 Wine: ${currentReport.inventory.wineRuntimesCount} runtimes • ${currentReport.inventory.wineProfilesCount} profiles • FEX cache ${currentReport.inventory.fexCacheSizeBytes / (1024L * 1024L)} MB",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Phase 3 Linux: ${currentReport.inventory.linuxBestTierLabel} • ${currentReport.inventory.ociCachedManifestsCount} OCI blobs",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Phase 4 QEMU: ${currentReport.inventory.qemuRecommendedTierLabel} • ${currentReport.inventory.qemuProfilesCount} profiles • ${currentReport.inventory.qemuSnapshotsCount} snapshots",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Health Findings
                    currentReport.findings.forEach { finding ->
                        val badgeColor = when (finding.severity) {
                            SnapStudioTelemetryAggregator.FindingSeverity.OK -> MaterialTheme.colorScheme.primaryContainer
                            SnapStudioTelemetryAggregator.FindingSeverity.ADVISORY -> MaterialTheme.colorScheme.secondaryContainer
                            SnapStudioTelemetryAggregator.FindingSeverity.WARNING -> MaterialTheme.colorScheme.errorContainer
                        }
                        val badgeText = when (finding.severity) {
                            SnapStudioTelemetryAggregator.FindingSeverity.OK -> MaterialTheme.colorScheme.onPrimaryContainer
                            SnapStudioTelemetryAggregator.FindingSeverity.ADVISORY -> MaterialTheme.colorScheme.onSecondaryContainer
                            SnapStudioTelemetryAggregator.FindingSeverity.WARNING -> MaterialTheme.colorScheme.onErrorContainer
                        }
                        Surface(
                            color = badgeColor,
                            shape = tokens.nestedPanelShape(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "[${finding.severity.label}] ${finding.title}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeText
                                )
                                Text(
                                    text = finding.detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeText.copy(alpha = 0.9f)
                                )
                            }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                isRefreshing = true
                                report = withContext(Dispatchers.IO) { aggregator.captureReport() }
                                statusMessage = "Live host & multi-engine telemetry refreshed."
                                isRefreshing = false
                            }
                        },
                        enabled = !isRefreshing,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("phase5_refresh_diagnostics_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Refresh Probe")
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.Default) {
                                    SnapMemoryHygieneBridge.onSessionShutdown()
                                }
                                report = withContext(Dispatchers.IO) { aggregator.captureReport() }
                                statusMessage = "Scudo allocator purge & ZRAM decay hint executed."
                            }
                        },
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("phase5_scudo_purge_button")
                    ) {
                        Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Purge Scudo RAM")
                    }

                    OutlinedButton(
                        onClick = {
                            val current = report ?: return@OutlinedButton
                            scope.launch {
                                val exported = withContext(Dispatchers.IO) {
                                    aggregator.exportDiagnosticBundle(current)
                                }
                                statusMessage = "Exported diagnostic bundle: ${exported.name}"
                            }
                        },
                        enabled = report != null,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("phase5_export_diag_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export JSON")
                    }
                }

                statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("phase5_status_message")
                    )
                }
            }
        }

        // 2. Live On-Device Hardware Benchmark Suite Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .testTag("phase5_benchmark_card")
        ) {
            if (tokens.hasHeaderBar) {
                SnapVmWindowHeaderStrip(
                    title = "Live Hardware Benchmark Suite",
                    subtitle = "${benchmarkHistory.size} saved runs",
                    tokens = tokens
                )
            }
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Real On-Device Host Benchmark",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Measures SHA-256 multi-core CPU, fsync + 4K IOPS storage & direct RAM copy",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Button(
                    onClick = {
                        scope.launch {
                            isBenchmarkRunning = true
                            val result = benchmarkRunner.runLiveHostSuite()
                            lastSuiteResult = result
                            benchmarkHistory = SnapSpeedBenchmarkEngine.loadHistoryAsync(
                                context.filesDir,
                                SnapSpeedBenchmarkEngine.BenchmarkEngineKind.QEMU,
                                SnapUnifiedBenchmarkRunner.HOST_BENCHMARK_TARGET_ID
                            )
                            isBenchmarkRunning = false
                        }
                    },
                    enabled = !isBenchmarkRunning,
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("phase5_run_benchmark_button")
                ) {
                    if (isBenchmarkRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Running Real Hardware Benchmark…")
                    } else {
                        Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Run Live CPU / Disk / Memory Suite")
                    }
                }

                lastSuiteResult?.let { res ->
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Phase5MetricChip(
                            label = "CPU (${res.cpuThreadsUsed}T)",
                            value = String.format(Locale.US, "%.1f MB/s", res.cpuThroughputMbPerSec)
                        )
                        Phase5MetricChip(
                            label = "Seq Write",
                            value = String.format(Locale.US, "%.1f MB/s", res.seqWriteMbPerSec)
                        )
                        Phase5MetricChip(
                            label = "Seq Read",
                            value = String.format(Locale.US, "%.1f MB/s", res.seqReadMbPerSec)
                        )
                        Phase5MetricChip(
                            label = "4K Random",
                            value = String.format(Locale.US, "%.0f IOPS", res.random4kReadIops)
                        )
                        Phase5MetricChip(
                            label = "Direct RAM",
                            value = String.format(Locale.US, "%.0f MB/s", res.memoryCopyMbPerSec)
                        )
                    }
                    res.comparisonWithPrevious?.let { cmp ->
                        Text(
                            text = "Delta vs. previous run: ${cmp.summaryLine}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } ?: benchmarkHistory.firstOrNull()?.let { latest ->
                    Text(
                        text = "Latest saved run (${latest.configLabel}): ${latest.rawLogExcerpt}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 3. Open-Source SPDX License Compliance Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .testTag("phase5_licenses_card")
        ) {
            if (tokens.hasHeaderBar) {
                SnapVmWindowHeaderStrip(
                    title = "Open-Source License Compliance",
                    subtitle = "${licenseAudit.totalEntries} components • ${if (licenseAudit.compliant) "SPDX PASS" else "CHECK"}",
                    tokens = tokens
                )
            }
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (licenseAudit.compliant) Icons.Default.Verified else Icons.Default.Gavel,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SPDX Attribution & Isolation Audit",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${licenseAudit.totalEntries} components (${licenseAudit.copyleftIsolatedCount} isolated copyleft • ${licenseAudit.permissiveCount} permissive)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { licensesExpanded = !licensesExpanded },
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("phase5_toggle_licenses_button")
                    ) {
                        Icon(
                            imageVector = if (licensesExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (licensesExpanded) "Hide Registry" else "Inspect Registry")
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val outFile = withContext(Dispatchers.IO) {
                                    val dir = File(context.filesDir, "diagnostics_bundles").apply { mkdirs() }
                                    val target = File(dir, "THIRD_PARTY_NOTICES.txt")
                                    target.writeText(OpenSourceLicensesRegistry.exportNoticeText())
                                    target
                                }
                                statusMessage = "Exported license notices: ${outFile.name}"
                            }
                        },
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("phase5_export_notices_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export Notices")
                    }
                }

                AnimatedVisibility(visible = licensesExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = licenseSearch,
                            onValueChange = { licenseSearch = it },
                            label = { Text("Filter component or SPDX license") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("phase5_license_search_input")
                        )
                        val filtered = remember(licenseSearch) {
                            val q = licenseSearch.trim()
                            if (q.isEmpty()) OpenSourceLicensesRegistry.entries
                            else OpenSourceLicensesRegistry.entries.filter {
                                it.component.contains(q, ignoreCase = true) ||
                                    it.license.contains(q, ignoreCase = true) ||
                                    it.linkingModel.contains(q, ignoreCase = true)
                            }
                        }
                        filtered.forEachIndexed { idx, entry ->
                            if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "${entry.component} (${entry.license})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = entry.linkingModel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "${entry.notice} • ${entry.upstreamUrl}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Phase5MetricChip(
    label: String,
    value: String
) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(
        modifier = Modifier
            .clip(tokens.nestedPanelShape())
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
