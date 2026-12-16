package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.HealthFindingSeverity
import com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor
import com.ruralerides.snapvm.engine.SnapVmLocalDoctor
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.ui.theme.AmberWarning
import com.ruralerides.snapvm.ui.theme.CoralError
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.viewmodel.SmartAssistantUiState
import java.io.File
import java.util.Locale

@Composable
internal fun HealthAndCrashPane(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onRepairAll: (VirtualMachineEntity) -> Unit,
    onAutoOptimizeVm: (VirtualMachineEntity) -> Unit = {}
) {
    val tokens = LocalSnapVmThemeTokens.current
    val isWineVm = selectedVm != null && (
        WineContainerConfigStore.isWineEnvironment(selectedVm) ||
            selectedVm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
            selectedVm.engineType == VirtualizationEngineType.BOX64_FEX
        )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Active / Recent Wine Crash Doctor Diagnosis (strictly scoped to Wine containers)
        val crash = state.recentCrashDiagnosis
        if (crash != null && (selectedVm == null || isWineVm)) {
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = CoralError.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, CoralError.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("smart_assistant_crash_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Error,
                            contentDescription = "Crash detected",
                            tint = CoralError,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = crash.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                    }
                    Text(
                        text = crash.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                    if (!crash.matchedLogLine.isNullOrBlank()) {
                        MonospaceLogBox(lines = listOf(crash.matchedLogLine))
                    }
                    if (selectedVm != null && (crash.fixAction != null || crash.secondaryFixAction != null)) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            crash.fixAction?.let { action ->
                                Button(
                                    onClick = { onApplyFix(selectedVm, action) },
                                    enabled = !state.isApplyingFix,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CoralError,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("smart_assistant_crash_primary_fix")
                                ) {
                                    Text(
                                        text = action.label,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            crash.secondaryFixAction?.let { sec ->
                                OutlinedButton(
                                    onClick = { onApplyFix(selectedVm, sec) },
                                    enabled = !state.isApplyingFix,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        text = sec.label,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // VM Boot / QEMU Crash Diagnosis Card (strictly scoped to non-Wine VMs)
        val vmCrash = state.vmBootCrashDiagnosis
        if (vmCrash != null && selectedVm != null && !isWineVm) {
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = CoralError.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, CoralError.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("smart_assistant_vm_crash_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Error,
                            contentDescription = "VM crash detected",
                            tint = CoralError,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = vmCrash.category.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                    }
                    Text(
                        text = vmCrash.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                    if (vmCrash.rootCauseLine.isNotBlank()) {
                        MonospaceLogBox(lines = listOf(vmCrash.rootCauseLine))
                    }
                    Button(
                        onClick = { onAutoOptimizeVm(selectedVm) },
                        enabled = !state.isApplyingFix,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CoralError,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("smart_assistant_vm_crash_autofix_btn")
                    ) {
                        Text(
                            text = vmCrash.category.autoFixLabel,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Live Log Anomalies Card
        if (state.logAnomalies.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = AmberWarning.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("smart_assistant_log_anomalies_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Live Log Anomalies (${state.logAnomalies.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    state.logAnomalies.forEach { anomaly ->
                        Text(
                            text = "[${anomaly.severity}] ${anomaly.tag}: ${anomaly.summary}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textPrimary
                        )
                        MonospaceLogBox(lines = listOf(anomaly.sampleLine))
                    }
                }
            }
        }

        if (selectedVm != null && !isWineVm) {
            val vmReport = state.vmHealthReport
            if (vmReport == null) {
                AssistantEmptyCard(
                    title = "VM Pre-Flight Audit Ready",
                    subtitle = "Tap Scan to inspect QEMU/AVF hardware drivers, RAM LMK limits, I/O data-plane, and bootloader compatibility."
                )
            } else {
                if (vmReport.canAutoOptimize) {
                    Button(
                        onClick = { onAutoOptimizeVm(selectedVm) },
                        enabled = !state.isApplyingFix,
                        shape = RoundedCornerShape(tokens.buttonCornerRadius),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.primaryActionContainer,
                            contentColor = tokens.primaryActionContent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("smart_assistant_vm_optimize_btn")
                    ) {
                        Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Auto-Optimize VM (${vmReport.badgeLabel})", fontWeight = FontWeight.Bold)
                    }
                }
                if (vmReport.findings.isEmpty()) {
                    AssistantEmptyCard(
                        title = "${selectedVm.name} — Score ${vmReport.score}/100",
                        subtitle = "Architecture, RAM budget, firmware, storage I/O, and display settings look optimal for this device."
                    )
                } else {
                    vmReport.findings.forEach { finding ->
                        val accent = when (finding.severity) {
                            HealthFindingSeverity.INFO -> MaterialTheme.colorScheme.secondary
                            HealthFindingSeverity.OPTIMIZATION -> AmberWarning
                            HealthFindingSeverity.WARNING -> CoralError
                        }
                        Surface(
                            shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                            color = tokens.cardContainerColor,
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = finding.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = finding.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                }
            }
            return
        }

        val report = state.healthReport
        if (selectedVm == null || report == null) {
            AssistantEmptyCard(
                title = "No VM or Container Selected",
                subtitle = "Create a VM or Wine container to run live boot, RAM, GPU, and registry health checks."
            )
            return
        }

        val repairables = report.repairableActions.filter {
            it != SnapVmLocalDoctor.DoctorFixAction.INSTALL_VCPP_X64 &&
                it != SnapVmLocalDoctor.DoctorFixAction.INSTALL_WINE_MONO
        }
        if (repairables.isNotEmpty()) {
            Button(
                onClick = { onRepairAll(selectedVm) },
                enabled = !state.isApplyingFix,
                shape = RoundedCornerShape(tokens.buttonCornerRadius),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.primaryActionContainer,
                    contentColor = tokens.primaryActionContent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("smart_assistant_repair_all_btn")
            ) {
                Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Repair All ${repairables.size} Safe Issue(s)",
                    fontWeight = FontWeight.Bold
                )
            }
        }

        report.checks.forEach { item ->
            val accent = when (item.status) {
                SnapVmLocalDoctor.HealthStatus.PASS -> MaterialTheme.colorScheme.secondary
                SnapVmLocalDoctor.HealthStatus.WARN -> AmberWarning
                SnapVmLocalDoctor.HealthStatus.FAIL -> CoralError
            }
            val icon = when (item.status) {
                SnapVmLocalDoctor.HealthStatus.PASS -> Icons.Default.CheckCircle
                SnapVmLocalDoctor.HealthStatus.WARN -> Icons.Default.Warning
                SnapVmLocalDoctor.HealthStatus.FAIL -> Icons.Default.Error
            }
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = tokens.cardContainerColor,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("health_check_${item.id}")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = item.status.name,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = item.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                    if (item.fixAction != null && item.status != SnapVmLocalDoctor.HealthStatus.PASS) {
                        FilledTonalButton(
                            onClick = { onApplyFix(selectedVm, item.fixAction) },
                            enabled = !state.isApplyingFix,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("health_fix_${item.id}")
                        ) {
                            Text(item.fixAction.label, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutoTunePresetsPane(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    onApplyPreset: (VirtualMachineEntity, SnapVmAssistantAdvisor.SmartTunePresetId) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    if (selectedVm == null || state.presetPreviews.isEmpty()) {
        AssistantEmptyCard(
            title = "Auto-Tune Presets Ready",
            subtitle = "Select a Wine container to preview and apply Browser, Gaming, OpenGL, or Low-RAM 39-Bit profiles."
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.presetPreviews.forEach { preset ->
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = tokens.cardContainerColor,
                border = BorderStroke(
                    width = if (preset.isAlreadyActive) 1.5.dp else 1.dp,
                    color = if (preset.isAlreadyActive) MaterialTheme.colorScheme.secondary else tokens.borderColor
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("autotune_preset_${preset.id.name.lowercase()}")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preset.id.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = preset.id.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        AssistantMiniBadge(
                            text = if (preset.isAlreadyActive) "Active" else preset.id.badge,
                            accent = if (preset.isAlreadyActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        preset.diffs.forEach { diff ->
                            val chipColor = if (diff.isChanged) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                tokens.textSecondary
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, chipColor.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = if (diff.isChanged) {
                                        "${diff.key}: ${diff.currentValue} → ${diff.targetValue}"
                                    } else {
                                        "${diff.key}: ${diff.targetValue}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = chipColor,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    if (!preset.warningNote.isNullOrBlank()) {
                        Text(
                            text = preset.warningNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = AmberWarning
                        )
                    }

                    Button(
                        onClick = { onApplyPreset(selectedVm, preset.id) },
                        enabled = !state.isApplyingFix && !preset.isAlreadyActive,
                        shape = RoundedCornerShape(tokens.buttonCornerRadius),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("apply_preset_${preset.id.name.lowercase()}")
                    ) {
                        Text(
                            text = if (preset.isAlreadyActive) "Preset Active" else "Apply ${preset.id.title}",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BottleneckAdvisorPane(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onRefresh: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val report = state.bottleneckReport
    if (report == null) {
        AssistantEmptyCard(
            title = "Live Telemetry Ready",
            subtitle = "Tap Scan to inspect real Android RAM pressure, guest RSS, CPU load, GPU tier, and thermal headroom."
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 4 Live Metric Tiles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiveMetricTile(
                label = "Host RAM",
                value = "${report.memoryUsedPercent}%",
                sub = "${report.hostFreeRamMb} MB free",
                accent = if (report.memoryUsedPercent >= 82) CoralError else MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            LiveMetricTile(
                label = "Guest RSS",
                value = "${report.guestRssMb} MB",
                sub = "CPU ${report.cpuLoadPercent}%",
                accent = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f)
            )
            LiveMetricTile(
                label = "Thermal",
                value = if (report.deviceTempC > 0f) "${"%.1f".format(Locale.US, report.deviceTempC)}°C" else "--",
                sub = report.gpuBusyPercent?.let { "GPU $it%" } ?: report.gpuTierLabel,
                accent = if (report.deviceTempC >= 43f) CoralError else AmberWarning,
                modifier = Modifier.weight(1f)
            )
        }

        // Primary Bottleneck Callout
        Surface(
            shape = RoundedCornerShape(tokens.cardTopCornerRadius),
            color = tokens.elevatedSurfaceColor,
            border = BorderStroke(1.dp, tokens.borderColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Primary Bottleneck Analysis",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = report.primaryBottleneck,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh live telemetry",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        report.advisories.forEach { adv ->
            val accent = when (adv.severity) {
                SnapVmAssistantAdvisor.PressureSeverity.OPTIMAL -> MaterialTheme.colorScheme.secondary
                SnapVmAssistantAdvisor.PressureSeverity.ELEVATED -> AmberWarning
                SnapVmAssistantAdvisor.PressureSeverity.CRITICAL -> CoralError
            }
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = tokens.cardContainerColor,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bottleneck_${adv.id}")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = adv.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        AssistantMiniBadge(text = adv.metricValue, accent = accent)
                    }
                    Text(
                        text = adv.recommendation,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                    if (adv.fixAction != null && selectedVm != null) {
                        FilledTonalButton(
                            onClick = { onApplyFix(selectedVm, adv.fixAction) },
                            enabled = !state.isApplyingFix,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("bottleneck_fix_${adv.id}")
                        ) {
                            Text(adv.fixAction.label, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        state.vmBottleneckReport?.let { vmReport ->
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = tokens.cardContainerColor,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vm_bottleneck_report_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "VM Hardware Bottleneck Audit",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        AssistantMiniBadge(
                            text = "Score ${vmReport.score}/100",
                            accent = if (vmReport.score >= 80) MaterialTheme.colorScheme.secondary else AmberWarning
                        )
                    }
                    vmReport.findings.forEach { finding ->
                        val fAccent = when (finding.severity) {
                            "CRITICAL" -> CoralError
                            "WARN" -> AmberWarning
                            else -> MaterialTheme.colorScheme.secondary
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = tokens.elevatedSurfaceColor,
                            border = BorderStroke(1.dp, fAccent.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "${finding.area} • ${finding.severity}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = fAccent
                                )
                                Text(
                                    text = finding.finding,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = finding.remediation,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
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
internal fun PreLaunchInspectorPane(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    onInspectFile: (VirtualMachineEntity, File) -> Unit,
    onPickExternalFile: () -> Unit,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onLaunchInspected: (VirtualMachineEntity, SnapVmAssistantAdvisor.ExeCompatibilityReport) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = onPickExternalFile,
            enabled = selectedVm != null,
            shape = RoundedCornerShape(tokens.buttonCornerRadius),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("smart_inspector_pick_file_btn")
        ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Inspect External .EXE / .MSI / .ZIP", fontWeight = FontWeight.SemiBold)
        }

        // Inspection Report Card
        state.inspectedExeReport?.let { report ->
            val verdictColor = when (report.verdict) {
                SnapVmAssistantAdvisor.CompatibilityVerdict.READY -> MaterialTheme.colorScheme.secondary
                SnapVmAssistantAdvisor.CompatibilityVerdict.NEEDS_PREP -> AmberWarning
                SnapVmAssistantAdvisor.CompatibilityVerdict.BLOCKED -> CoralError
            }
            Surface(
                shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                color = tokens.cardContainerColor,
                border = BorderStroke(1.5.dp, verdictColor.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("smart_inspector_report_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = report.fileName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${report.archLabel} • PE ${report.peMachineHex} • ${report.framework.tag}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = tokens.textSecondary
                            )
                        }
                        AssistantMiniBadge(text = report.verdict.label, accent = verdictColor)
                    }

                    report.notes.forEach { note ->
                        Text(
                            text = "• $note",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }

                    if (report.missingDlls.isNotEmpty()) {
                        Text(
                            text = "Missing DLLs: ${report.missingDlls.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = CoralError
                        )
                    }

                    if (selectedVm != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            report.recommendedFixes.forEach { fix ->
                                FilledTonalButton(
                                    onClick = { onApplyFix(selectedVm, fix) },
                                    enabled = !state.isApplyingFix,
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text(fix.label)
                                }
                            }
                            if (!report.isBlockedArm64 && !report.isZipArchive && File(report.hostPath).isFile) {
                                Button(
                                    onClick = { onLaunchInspected(selectedVm, report) },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("smart_inspector_launch_btn")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Launch")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Discovered Container Executables
        Text(
            text = "Executables Inside Container (${state.discoveredExecutables.size})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )
        if (state.discoveredExecutables.isEmpty()) {
            AssistantEmptyCard(
                title = "No Apps Found in C:\\ or SnapVM_Apps",
                subtitle = "Install software from the Catalog or tap the button above to inspect any external .exe, .msi, or .zip."
            )
        } else if (selectedVm != null) {
            state.discoveredExecutables.forEach { file ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = tokens.cardContainerColor,
                    border = BorderStroke(1.dp, tokens.borderColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onInspectFile(selectedVm, file) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${(file.length() / 1024L).coerceAtLeast(1L)} KB • ${file.parentFile?.name.orEmpty()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        AssistantMiniBadge(text = "Inspect", accent = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun OfflineLogChatPane(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    liveLogCount: Int,
    onSendQuery: (VirtualMachineEntity?, String) -> Unit,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onClearChat: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var draft by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Quick Prompt Chips + Clear
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Offline Live-Log Assistant ($liveLogCount lines)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            if (state.chatMessages.isNotEmpty()) {
                IconButton(
                    onClick = onClearChat,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Clear assistant chat",
                        tint = tokens.textSecondary
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SnapVmAssistantAdvisor.QUICK_PROMPTS.forEachIndexed { idx, prompt ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = tokens.chipUnselectedContainerColor,
                    border = BorderStroke(1.dp, tokens.borderColor),
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onSendQuery(selectedVm, prompt) }
                        .testTag("smart_chat_quick_prompt_$idx")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Chat Transcript
        if (state.chatMessages.isEmpty()) {
            AssistantEmptyCard(
                title = "Ask About Live Wine & Box64 Logs",
                subtitle = "Tap any quick diagnostic chip above or ask about exit codes (137, 53, 84), missing DLLs, Vulkan/Turnip drivers, Firefox crashes, or FPS bottlenecks."
            )
        } else {
            state.chatMessages.forEach { msg ->
                val isUser = msg.isUser
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isUser) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    } else {
                        tokens.cardContainerColor
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else tokens.borderColor
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = msg.headline,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isUser) MaterialTheme.colorScheme.primary else tokens.textPrimary
                        )
                        Text(
                            text = msg.body,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textPrimary
                        )
                        if (msg.matchedLogSnippets.isNotEmpty()) {
                            MonospaceLogBox(lines = msg.matchedLogSnippets)
                        }
                        if (!isUser && msg.actions.isNotEmpty() && selectedVm != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                msg.actions.forEach { action ->
                                    FilledTonalButton(
                                        onClick = { onApplyFix(selectedVm, action) },
                                        enabled = !state.isApplyingFix,
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Text(action.label, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Query Input Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("Ask about logs, crashes, DLLs, FPS...") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("smart_chat_input")
            )
            Button(
                onClick = {
                    val q = draft.trim()
                    if (q.isNotEmpty()) {
                        onSendQuery(selectedVm, q)
                        draft = ""
                    }
                },
                enabled = draft.isNotBlank(),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .size(52.dp)
                    .testTag("smart_chat_send_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send question"
                )
            }
        }
    }
}

@Composable
private fun LiveMetricTile(
    label: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tokens.cardContainerColor,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MonospaceLogBox(lines: List<String>) {
    val tokens = LocalSnapVmThemeTokens.current
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tokens.backgroundColor.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, tokens.borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            lines.take(4).forEach { line ->
                Text(
                    text = line.trim().take(200),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = tokens.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AssistantEmptyCard(
    title: String,
    subtitle: String
) {
    val tokens = LocalSnapVmThemeTokens.current
    Surface(
        shape = RoundedCornerShape(tokens.cardTopCornerRadius),
        color = tokens.cardContainerColor,
        border = BorderStroke(1.dp, tokens.borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
        }
    }
}
