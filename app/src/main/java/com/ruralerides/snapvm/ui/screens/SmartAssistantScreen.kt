package com.ruralerides.snapvm.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor
import com.ruralerides.snapvm.engine.SnapVmLocalDoctor
import com.ruralerides.snapvm.engine.SnappyAiOrchestrator
import com.ruralerides.snapvm.engine.SnappyCloudClient
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.ui.theme.AmberWarning
import com.ruralerides.snapvm.ui.theme.CoralError
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.viewmodel.SmartAssistantSection
import com.ruralerides.snapvm.viewmodel.SmartAssistantUiState
import java.io.File

@Composable
fun SmartAssistantScreen(
    state: SmartAssistantUiState,
    containers: List<VirtualMachineEntity>,
    liveLogCount: Int,
    onSelectSection: (SmartAssistantSection) -> Unit,
    onRefresh: (VirtualMachineEntity?) -> Unit,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onRepairAll: (VirtualMachineEntity) -> Unit,
    onApplyPreset: (VirtualMachineEntity, SnapVmAssistantAdvisor.SmartTunePresetId) -> Unit,
    onInspectFile: (VirtualMachineEntity, File) -> Unit,
    onInspectUri: (VirtualMachineEntity, Uri) -> Unit,
    onLaunchInspected: (VirtualMachineEntity, SnapVmAssistantAdvisor.ExeCompatibilityReport) -> Unit,
    onSendQuery: (VirtualMachineEntity?, String) -> Unit,
    onClearChat: () -> Unit,
    apiStatus: SnappyCloudClient.ApiOnlineStatus = SnappyCloudClient.apiOnlineStatus.value,
    onCheckApiStatus: () -> Unit = {},
    onSelectTargetFilter: (String) -> Unit = {},
    recentLogLines: List<String> = emptyList(),
    lastExitCode: Int? = null,
    liveFps: Float = 0f,
    hostSpecs: HostSystemSpecs? = null,
    captureViewerBitmap: (() -> Bitmap?)? = null,
    onAutoOptimizeVm: (VirtualMachineEntity) -> Unit = {},
    onUpdateVmEntity: (suspend (VirtualMachineEntity) -> Unit)? = null,
    onVmActionCallback: (suspend (SnappyAiOrchestrator.SnappyActionId, VirtualMachineEntity?) -> Pair<Boolean, String>)? = null,
    onCreateFromNaturalLanguage: ((String) -> Unit)? = null,
    onAnalyzeLiveScreen: ((VirtualMachineEntity?) -> Unit)? = null,
    onStartVoiceCommand: ((VirtualMachineEntity?) -> Unit)? = null,
    onExportDiagnosticReport: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    val filteredTargets = remember(containers, state.targetFilter) {
        val scoped = when (state.targetFilter.uppercase()) {
            "VM" -> containers.filter {
                !WineContainerConfigStore.isWineEnvironment(it) &&
                    it.engineType != VirtualizationEngineType.FEX_WINE_DXVK &&
                    it.engineType != VirtualizationEngineType.BOX64_FEX
            }
            "WINE" -> containers.filter {
                WineContainerConfigStore.isWineEnvironment(it) ||
                    it.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                    it.engineType == VirtualizationEngineType.BOX64_FEX
            }
            else -> containers
        }
        scoped.ifEmpty { containers }
    }
    val selectedVm = remember(filteredTargets, state.selectedContainerId) {
        filteredTargets.firstOrNull { it.id == state.selectedContainerId } ?: filteredTargets.firstOrNull()
    }

    LaunchedEffect(selectedVm?.id) {
        onRefresh(selectedVm)
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && selectedVm != null) {
            onInspectUri(selectedVm, uri)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.backgroundColor)
    ) {
        val isExpanded = maxWidth >= 840.dp
        if (isExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .width(340.dp)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SmartAssistantHeroHeader(
                        state = state,
                        selectedVm = selectedVm,
                        containers = filteredTargets,
                        liveLogCount = liveLogCount,
                        apiStatus = apiStatus,
                        onCheckApiStatus = onCheckApiStatus,
                        onSelectTargetFilter = onSelectTargetFilter,
                        onSelectContainer = { vm -> onRefresh(vm) },
                        onRefresh = { onRefresh(selectedVm) }
                    )
                    com.ruralerides.snapvm.ui.components.SnappyProActionsStrip(
                        selectedVm = selectedVm,
                        onCreateFromNaturalLanguage = onCreateFromNaturalLanguage,
                        onAnalyzeLiveScreen = onAnalyzeLiveScreen,
                        onStartVoiceCommand = onStartVoiceCommand,
                        onExportDiagnosticReport = onExportDiagnosticReport
                    )
                    SmartAssistantFeedbackBanner(state.lastFixFeedback)
                    SmartAssistantExpert30Panel(
                        selectedVm = selectedVm,
                        activeGpuTier = state.activeGpuTier,
                        onApplyFix = onApplyFix,
                        onRefresh = { onRefresh(selectedVm) },
                        recentLogLines = recentLogLines,
                        lastExitCode = lastExitCode,
                        liveFps = liveFps,
                        hostSpecs = hostSpecs,
                        captureViewerBitmap = captureViewerBitmap,
                        onUpdateVmEntity = onUpdateVmEntity,
                        onVmActionCallback = onVmActionCallback
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SmartAssistantSectionStrip(
                        selected = state.selectedSection,
                        onSelect = onSelectSection
                    )
                    SmartAssistantActivePaneHost(
                        state = state,
                        selectedVm = selectedVm,
                        liveLogCount = liveLogCount,
                        onApplyFix = onApplyFix,
                        onRepairAll = onRepairAll,
                        onAutoOptimizeVm = onAutoOptimizeVm,
                        onApplyPreset = onApplyPreset,
                        onInspectFile = onInspectFile,
                        onPickExternalFile = {
                            openDocLauncher.launch(arrayOf("*/*"))
                        },
                        onLaunchInspected = onLaunchInspected,
                        onRefresh = { onRefresh(selectedVm) },
                        onSendQuery = onSendQuery,
                        onClearChat = onClearChat,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .align(Alignment.TopCenter),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "hero_header") {
                    SmartAssistantHeroHeader(
                        state = state,
                        selectedVm = selectedVm,
                        containers = filteredTargets,
                        liveLogCount = liveLogCount,
                        apiStatus = apiStatus,
                        onCheckApiStatus = onCheckApiStatus,
                        onSelectTargetFilter = onSelectTargetFilter,
                        onSelectContainer = { vm -> onRefresh(vm) },
                        onRefresh = { onRefresh(selectedVm) }
                    )
                }
                item(key = "snappy_pro_strip") {
                    com.ruralerides.snapvm.ui.components.SnappyProActionsStrip(
                        selectedVm = selectedVm,
                        onCreateFromNaturalLanguage = onCreateFromNaturalLanguage,
                        onAnalyzeLiveScreen = onAnalyzeLiveScreen,
                        onStartVoiceCommand = onStartVoiceCommand,
                        onExportDiagnosticReport = onExportDiagnosticReport
                    )
                }
                item(key = "feedback_banner") {
                    SmartAssistantFeedbackBanner(state.lastFixFeedback)
                }
                item(key = "section_strip") {
                    SmartAssistantSectionStrip(
                        selected = state.selectedSection,
                        onSelect = onSelectSection
                    )
                }
                item(key = "active_pane") {
                    SmartAssistantActivePaneContent(
                        state = state,
                        selectedVm = selectedVm,
                        liveLogCount = liveLogCount,
                        onApplyFix = onApplyFix,
                        onRepairAll = onRepairAll,
                        onAutoOptimizeVm = onAutoOptimizeVm,
                        onApplyPreset = onApplyPreset,
                        onInspectFile = onInspectFile,
                        onPickExternalFile = {
                            openDocLauncher.launch(arrayOf("*/*"))
                        },
                        onLaunchInspected = onLaunchInspected,
                        onRefresh = { onRefresh(selectedVm) },
                        onSendQuery = onSendQuery,
                        onClearChat = onClearChat
                    )
                }
                item(key = "expert_30_panel") {
                    SmartAssistantExpert30Panel(
                        selectedVm = selectedVm,
                        activeGpuTier = state.activeGpuTier,
                        onApplyFix = onApplyFix,
                        onRefresh = { onRefresh(selectedVm) },
                        recentLogLines = recentLogLines,
                        lastExitCode = lastExitCode,
                        liveFps = liveFps,
                        hostSpecs = hostSpecs,
                        captureViewerBitmap = captureViewerBitmap,
                        onUpdateVmEntity = onUpdateVmEntity,
                        onVmActionCallback = onVmActionCallback
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartAssistantHeroHeader(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    containers: List<VirtualMachineEntity>,
    liveLogCount: Int,
    apiStatus: SnappyCloudClient.ApiOnlineStatus,
    onCheckApiStatus: () -> Unit,
    onSelectTargetFilter: (String) -> Unit,
    onSelectContainer: (VirtualMachineEntity) -> Unit,
    onRefresh: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val hasAudit = state.healthReport != null || state.vmHealthReport != null
    val score = state.healthReport?.scorePercent ?: state.vmHealthReport?.score ?: 100
    val animatedScore by animateFloatAsState(
        targetValue = (score / 100f).coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.85f),
        label = "health_score_gauge"
    )
    val gaugeColor = when {
        score >= 85 -> MaterialTheme.colorScheme.secondary
        score >= 60 -> AmberWarning
        else -> CoralError
    }
    var dropdownOpen by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(tokens.cardTopCornerRadius),
        color = tokens.cardContainerColor,
        border = BorderStroke(tokens.borderWidth, tokens.borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("smart_assistant_hero_card")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = if (tokens.isLightSurface) {
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                tokens.cardContainerColor
                            )
                        } else {
                            // High-contrast tinted surface gradient (fixes Windows 11 Fluent cyan-on-cyan legibility)
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                                tokens.elevatedSurfaceColor
                            )
                        }
                    )
                )
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Health Score Gauge
                    Box(
                        modifier = Modifier.size(68.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val trackColor = tokens.borderColor.copy(alpha = 0.45f)
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val stroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                            drawArc(
                                color = trackColor,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = stroke
                            )
                            drawArc(
                                color = gaugeColor,
                                startAngle = -90f,
                                sweepAngle = 360f * animatedScore,
                                useCenter = false,
                                style = stroke
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (hasAudit) "$score" else "--",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "SCORE",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoFixHigh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Smart Assistant",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Snappy Hybrid AI + Local Doctor • $liveLogCount log lines",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            val apiAccent = when (apiStatus) {
                                is SnappyCloudClient.ApiOnlineStatus.Online -> Color(0xFF10B981)
                                is SnappyCloudClient.ApiOnlineStatus.Checking -> AmberWarning
                                is SnappyCloudClient.ApiOnlineStatus.RateLimited -> AmberWarning
                                is SnappyCloudClient.ApiOnlineStatus.AuthError,
                                is SnappyCloudClient.ApiOnlineStatus.Offline -> CoralError
                                else -> tokens.textSecondary
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = apiAccent.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, apiAccent.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onCheckApiStatus() }
                                    .testTag("smart_assistant_api_status_chip")
                            ) {
                                Text(
                                    text = apiStatus.badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = apiAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            AssistantMiniBadge(
                                text = state.activeGpuTier?.chipLabel ?: (selectedVm?.architecture ?: "VM/Wine"),
                                accent = MaterialTheme.colorScheme.primary
                            )
                            val issuesCount = (state.healthReport?.failCount ?: 0) +
                                (state.healthReport?.warnCount ?: 0) +
                                (state.vmHealthReport?.findings?.size ?: 0)
                            AssistantMiniBadge(
                                text = if (issuesCount == 0) "All Clear" else "$issuesCount Issue(s)",
                                accent = if (issuesCount == 0) MaterialTheme.colorScheme.secondary else AmberWarning
                            )
                        }
                    }

                    Button(
                        onClick = onRefresh,
                        enabled = !state.isScanning && !state.isApplyingFix,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(tokens.buttonCornerRadius),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.primaryActionContainer,
                            contentColor = tokens.primaryActionContent
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("smart_assistant_scan_btn")
                    ) {
                        if (state.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = tokens.primaryActionContent
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Scan container",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Scan", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Scope Filter Chips: All / VMs / Wine (horizontally scrollable so chips never squish)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    listOf("ALL" to "All Targets", "VM" to "VMs (QEMU/AVF)", "WINE" to "Wine Containers").forEach { (key, label) ->
                        FilterChip(
                            selected = state.targetFilter.equals(key, ignoreCase = true),
                            onClick = { onSelectTargetFilter(key) },
                            label = { Text(label, maxLines = 1, softWrap = false) },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("smart_assistant_filter_${key.lowercase()}")
                        )
                    }
                }

                // Target Selector Row
                Box(modifier = Modifier.fillMaxWidth()) {
                    val targetPrefix = selectedVm?.let {
                        val isWine = WineContainerConfigStore.isWineEnvironment(it) ||
                            it.engineType == VirtualizationEngineType.FEX_WINE_DXVK
                        if (isWine) "[Wine] " else "[VM] "
                    }.orEmpty()
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = tokens.elevatedSurfaceColor.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, tokens.borderColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = containers.isNotEmpty()) { dropdownOpen = true }
                            .testTag("smart_assistant_container_picker")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (selectedVm != null) MaterialTheme.colorScheme.secondary else AmberWarning
                                        )
                                )
                                Text(
                                    text = selectedVm?.let { "$targetPrefix${it.name}" } ?: "No VM or container created yet",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (containers.size > 1) {
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = "Select target",
                                    tint = tokens.textSecondary
                                )
                            }
                        }
                    }

                    DropdownMenu(
                        expanded = dropdownOpen,
                        onDismissRequest = { dropdownOpen = false }
                    ) {
                        containers.forEach { vm ->
                            val isWine = WineContainerConfigStore.isWineEnvironment(vm) ||
                                vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${if (isWine) "[Wine]" else "[VM]"} ${vm.name}",
                                        fontWeight = if (vm.id == selectedVm?.id) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    dropdownOpen = false
                                    onSelectContainer(vm)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartAssistantFeedbackBanner(feedback: String?) {
    val tokens = LocalSnapVmThemeTokens.current
    AnimatedVisibility(visible = !feedback.isNullOrBlank()) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("smart_assistant_feedback_banner")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = feedback.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textPrimary
                )
            }
        }
    }
}

@Composable
private fun SmartAssistantSectionStrip(
    selected: SmartAssistantSection,
    onSelect: (SmartAssistantSection) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val icons: Map<SmartAssistantSection, ImageVector> = remember {
        mapOf(
            SmartAssistantSection.HEALTH_CRASH to Icons.Default.HealthAndSafety,
            SmartAssistantSection.AUTO_TUNE to Icons.Default.Tune,
            SmartAssistantSection.BOTTLENECKS to Icons.Default.Speed,
            SmartAssistantSection.INSPECTOR to Icons.Default.Search,
            SmartAssistantSection.LOG_CHAT to Icons.Default.Terminal
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SmartAssistantSection.entries.forEach { section ->
            val isSelected = section == selected
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(section) },
                leadingIcon = {
                    Icon(
                        imageVector = icons[section] ?: Icons.Default.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(
                        text = section.label,
                        maxLines = 1,
                        softWrap = false,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = tokens.chipSelectedContainerColor,
                    selectedLabelColor = tokens.chipSelectedLabelColor,
                    selectedLeadingIconColor = tokens.chipSelectedLabelColor,
                    containerColor = tokens.chipUnselectedContainerColor,
                    labelColor = tokens.textSecondary,
                    iconColor = tokens.textSecondary
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("smart_assistant_section_${section.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun SmartAssistantActivePaneHost(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    liveLogCount: Int,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onRepairAll: (VirtualMachineEntity) -> Unit,
    onAutoOptimizeVm: (VirtualMachineEntity) -> Unit,
    onApplyPreset: (VirtualMachineEntity, SnapVmAssistantAdvisor.SmartTunePresetId) -> Unit,
    onInspectFile: (VirtualMachineEntity, File) -> Unit,
    onPickExternalFile: () -> Unit,
    onLaunchInspected: (VirtualMachineEntity, SnapVmAssistantAdvisor.ExeCompatibilityReport) -> Unit,
    onRefresh: () -> Unit,
    onSendQuery: (VirtualMachineEntity?, String) -> Unit,
    onClearChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "pane_content") {
            SmartAssistantActivePaneContent(
                state = state,
                selectedVm = selectedVm,
                liveLogCount = liveLogCount,
                onApplyFix = onApplyFix,
                onRepairAll = onRepairAll,
                onAutoOptimizeVm = onAutoOptimizeVm,
                onApplyPreset = onApplyPreset,
                onInspectFile = onInspectFile,
                onPickExternalFile = onPickExternalFile,
                onLaunchInspected = onLaunchInspected,
                onRefresh = onRefresh,
                onSendQuery = onSendQuery,
                onClearChat = onClearChat
            )
        }
    }
}

@Composable
private fun SmartAssistantActivePaneContent(
    state: SmartAssistantUiState,
    selectedVm: VirtualMachineEntity?,
    liveLogCount: Int,
    onApplyFix: (VirtualMachineEntity, SnapVmLocalDoctor.DoctorFixAction) -> Unit,
    onRepairAll: (VirtualMachineEntity) -> Unit,
    onAutoOptimizeVm: (VirtualMachineEntity) -> Unit,
    onApplyPreset: (VirtualMachineEntity, SnapVmAssistantAdvisor.SmartTunePresetId) -> Unit,
    onInspectFile: (VirtualMachineEntity, File) -> Unit,
    onPickExternalFile: () -> Unit,
    onLaunchInspected: (VirtualMachineEntity, SnapVmAssistantAdvisor.ExeCompatibilityReport) -> Unit,
    onRefresh: () -> Unit,
    onSendQuery: (VirtualMachineEntity?, String) -> Unit,
    onClearChat: () -> Unit
) {
    when (state.selectedSection) {
        SmartAssistantSection.HEALTH_CRASH -> HealthAndCrashPane(
            state = state,
            selectedVm = selectedVm,
            onApplyFix = onApplyFix,
            onRepairAll = onRepairAll,
            onAutoOptimizeVm = onAutoOptimizeVm
        )
        SmartAssistantSection.AUTO_TUNE -> AutoTunePresetsPane(
            state = state,
            selectedVm = selectedVm,
            onApplyPreset = onApplyPreset
        )
        SmartAssistantSection.BOTTLENECKS -> BottleneckAdvisorPane(
            state = state,
            selectedVm = selectedVm,
            onApplyFix = onApplyFix,
            onRefresh = onRefresh
        )
        SmartAssistantSection.INSPECTOR -> PreLaunchInspectorPane(
            state = state,
            selectedVm = selectedVm,
            onInspectFile = onInspectFile,
            onPickExternalFile = onPickExternalFile,
            onApplyFix = onApplyFix,
            onLaunchInspected = onLaunchInspected
        )
        SmartAssistantSection.LOG_CHAT -> OfflineLogChatPane(
            state = state,
            selectedVm = selectedVm,
            liveLogCount = liveLogCount,
            onSendQuery = onSendQuery,
            onApplyFix = onApplyFix,
            onClearChat = onClearChat
        )
    }
}

@Composable
internal fun AssistantMiniBadge(
    text: String,
    accent: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
