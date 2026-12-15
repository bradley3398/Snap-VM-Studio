package com.ruralerides.snapvm.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.CrossOsSmartBridge
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.SnapVmAssistantExpertEngine
import com.ruralerides.snapvm.engine.SnapVmCrashShield
import com.ruralerides.snapvm.engine.SnapVmLocalDoctor
import com.ruralerides.snapvm.engine.SnappyAiOrchestrator
import com.ruralerides.snapvm.engine.SnappyCloudClient
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.ui.theme.CoralError
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Smart Assistant 3.0 Expert Toolkit wired directly into SmartAssistantScreen:
 * - Plain-English Symptom & Question Intent Bar (Zero-LLM, Technical Proof + Dry-Run Preview)
 * - 16-Point Live On-Device Smoke Test ("Verify Everything Works") + Auto-Fix All Failures
 * - 1-Tap Undo Last Fix + Sanitized Bug Report (.zip) Export
 */
@Composable
fun SmartAssistantExpert30Panel(
    selectedVm: VirtualMachineEntity?,
    activeGpuTier: WineEngineFutureGuard.VerifiedGpuTier?,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onRefresh: () -> Unit,
    recentLogLines: List<String> = emptyList(),
    lastExitCode: Int? = null,
    liveFps: Float = 0f,
    hostSpecs: HostSystemSpecs? = null,
    captureViewerBitmap: (() -> Bitmap?)? = null,
    onUpdateVmEntity: (suspend (VirtualMachineEntity) -> Unit)? = null,
    onVmActionCallback: (suspend (SnappyAiOrchestrator.SnappyActionId, VirtualMachineEntity?) -> Pair<Boolean, String>)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()

    var symptomQuery by remember { mutableStateOf("") }
    var showProof by remember { mutableStateOf(false) }
    val matchedIntent = remember(symptomQuery) {
        if (symptomQuery.isBlank()) null else SnapVmLocalDoctor.matchSymptomIntent(symptomQuery)
    }

    var smokeReport by remember { mutableStateOf<SnapVmAssistantExpertEngine.SixteenPointSmokeTestReport?>(null) }
    var isRunningSmoke by remember { mutableStateOf(false) }
    var exportNotice by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Snappy Hybrid AI Co-Pilot (Chat, Vision, Two-Way Voice, Auto-Downloader, Playbooks & Cheat-Sheet)
        SnappyAssistantPanel(
            selectedVm = selectedVm,
            activeGpuTier = activeGpuTier,
            recentLogLines = recentLogLines,
            lastExitCode = lastExitCode,
            liveFps = liveFps,
            captureViewerBitmap = captureViewerBitmap,
            onConfigUpdated = onRefresh,
            onUpdateVmEntity = onUpdateVmEntity,
            onVmActionCallback = onVmActionCallback
        )

        // 1. Plain-English Symptom & Question Search Bar
        Surface(
            shape = RoundedCornerShape(tokens.cardTopCornerRadius),
            color = tokens.cardContainerColor,
            border = BorderStroke(tokens.borderWidth, tokens.borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("smart_assistant_symptom_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Ask Smart Assistant (Offline Expert 3.0)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                OutlinedTextField(
                    value = symptomQuery,
                    onValueChange = { symptomQuery = it },
                    placeholder = { Text("Try: 'firefox black screen', 'missing dll', 'game stuttering'...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search symptoms") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("smart_assistant_symptom_input")
                )
                AnimatedVisibility(visible = matchedIntent != null) {
                    matchedIntent?.let { match ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = tokens.elevatedSurfaceColor,
                            border = BorderStroke(1.dp, tokens.borderColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = match.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    AssistantMiniBadge(
                                        text = "${match.confidencePercent}% match",
                                        accent = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = match.plainEnglishAnswer,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary
                                )
                                if (match.dryRunPreview.isNotEmpty()) {
                                    Text(
                                        text = "Dry-Run Preview: ${match.dryRunPreview.joinToString(" • ")}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                AnimatedVisibility(visible = showProof) {
                                    Text(
                                        text = "Why this works: ${match.technicalProof}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { showProof = !showProof },
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Text(if (showProof) "Hide Proof" else "Why This Works")
                                    }
                                    if (match.recommendedFixAction != null && selectedVm != null) {
                                        Button(
                                            onClick = { onApplyFix(selectedVm, match.recommendedFixAction) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = tokens.primaryActionContainer,
                                                contentColor = tokens.primaryActionContent
                                            ),
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("smart_assistant_symptom_fix_btn")
                                        ) {
                                            Text("Fix It For Me")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. 16-Point Live On-Device Smoke Test & Bug Report / Undo Bar
        Surface(
            shape = RoundedCornerShape(tokens.cardTopCornerRadius),
            color = tokens.cardContainerColor,
            border = BorderStroke(tokens.borderWidth, tokens.borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("smart_assistant_smoke_test_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "16-Point Live Smoke Test",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = smokeReport?.let { "${it.passedCount}/${it.totalCount} checks passed" }
                                ?: "Verify signing, ELFs, sync, topology, Vulkan/BCn, registry & audio",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            val vm = selectedVm ?: return@FilledTonalButton
                            isRunningSmoke = true
                            scope.launch {
                                val report = withContext(Dispatchers.IO) {
                                    val prefix = File(context.filesDir, "wine_prefix_vm_${vm.id}")
                                    val cfg = WineContainerConfigStore.loadOrCreate(context, vm)
                                    SnapVmLocalDoctor.runSixteenPointSmokeTest(context, prefix, cfg, activeGpuTier)
                                }
                                smokeReport = report
                                isRunningSmoke = false
                            }
                        },
                        enabled = !isRunningSmoke && selectedVm != null,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("run_16_point_smoke_test_btn")
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isRunningSmoke) "Checking..." else "Verify All")
                    }
                }

                smokeReport?.let { report ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        report.checks.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (item.passed) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (item.passed) Color(0xFF10B981) else CoralError,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${item.index}. ${item.title}",
                                        style = MaterialTheme.typography.labelMedium,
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
                        }
                        val fixable = report.checks.filter { !it.passed && it.autoFixAction != null }
                        if (fixable.isNotEmpty() && selectedVm != null) {
                            Button(
                                onClick = {
                                    fixable.mapNotNull { it.autoFixAction }.distinct().forEach { action ->
                                        onApplyFix(selectedVm, action)
                                    }
                                    onRefresh()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("smoke_test_autofix_all_btn")
                            ) {
                                Text("Auto-Fix All ${fixable.size} Failure(s)")
                            }
                        }
                    }
                }

                // Undo Last Fix + Sanitized Bug Report Export Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val vm = selectedVm ?: return@OutlinedButton
                            scope.launch {
                                val (ok, _) = withContext(Dispatchers.IO) {
                                    SnapVmAssistantExpertEngine.undoLastFix(context.filesDir, vm.id)
                                }
                                exportNotice = if (ok) "Undid last Smart Assistant change." else "No previous change in undo history."
                                if (ok) onRefresh()
                            }
                        },
                        enabled = selectedVm != null,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("smart_assistant_undo_btn")
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Undo Fix")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val zip = withContext(Dispatchers.IO) {
                                    SnapVmCrashShield.exportSanitizedBugReportZip(
                                        filesDir = context.filesDir,
                                        recentWineLogs = recentLogLines,
                                        diagnosticsSummary = "Target=${selectedVm?.name ?: "None"}, Arch=${selectedVm?.architecture ?: "N/A"}, Engine=${selectedVm?.engineType ?: "N/A"}, GPU=${activeGpuTier?.chipLabel ?: "Auto"}, API=${SnappyCloudClient.apiOnlineStatus.value.badgeLabel}"
                                    )
                                }
                                if (zip.isFile) {
                                    CrossOsSmartBridge.sharePrintedPdfOrFile(context, zip, "application/zip")
                                    exportNotice = "Exported sanitized bug report (${zip.name})."
                                } else {
                                    exportNotice = "Failed to build bug report zip."
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("smart_assistant_bug_report_btn")
                    ) {
                        Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Bug Report .zip")
                    }
                }

                exportNotice?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }
    }
}
