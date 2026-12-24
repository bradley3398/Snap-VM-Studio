package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import com.ruralerides.snapvm.engine.WineContainerConfig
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineToolsLauncher
import com.ruralerides.snapvm.engine.WineToolsLauncher.DxDiagStructuredReport
import com.ruralerides.snapvm.engine.WineToolsLauncher.QuickPrefixUtility
import com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool
import com.ruralerides.snapvm.ui.SnapVmUiCopy
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full Wine System Tools / Windows Tools Panel + DirectX Diagnostics (`dxdiag.exe`) Report Viewer,
 * Audio Bridge Test Sound, and Quick Prefix Utilities.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineToolsPanelSheet(
    vm: VirtualMachineEntity,
    prefixDir: File,
    isAdvancedMode: Boolean,
    isContainerRunning: Boolean,
    onRunWineCommand: (String) -> Unit,
    onRunBackgroundCommand: (String) -> Unit,
    onRestartExplorer: () -> Unit,
    onRepairRegistryAndDxdiagn: () -> Unit,
    onForceKillHungApps: (((Boolean, String) -> Unit)?) -> Unit,
    onTestSound: (((Boolean, String) -> Unit)?) -> Unit,
    onDismiss: () -> Unit,
    onInstallRuntimePackage: (VmSoftwarePackageId) -> Unit = {},
    onRunBrowserFixAll: (() -> Unit)? = null,
    onInstallWebCodecs: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var containerConfig by remember(vm.id) { mutableStateOf<WineContainerConfig?>(null) }

    var selectedCategory by remember { mutableStateOf("All") }
    var dxDiagReport by remember(vm.id) { mutableStateOf<WineToolsLauncher.DxDiagStructuredReport?>(null) }
    var isExportingDxDiag by remember { mutableStateOf(false) }
    var dxDiagStatusMsg by remember { mutableStateOf<String?>(null) }
    var showRawDxDiag by remember { mutableStateOf(false) }
    var copiedReportNotice by remember { mutableStateOf(false) }
    var testSoundStatus by remember { mutableStateOf<String?>(null) }
    var utilityStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.id) {
        val (loadedCfg, existing) = withContext(Dispatchers.IO) {
            val cfg = runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
            val diag = WineToolsLauncher.parseDxDiagReport(prefixDir, cfg)
            cfg to diag
        }
        containerConfig = loadedCfg
        if (existing != null) {
            dxDiagReport = existing
        }
    }

    val categories = remember {
        listOf("All", "Diagnostics", "System", "Applications", "Files & Apps")
    }
    val filteredTools = remember(selectedCategory) {
        if (selectedCategory == "All") {
            WineToolsLauncher.allSystemTools()
        } else {
            WineToolsLauncher.allSystemTools().filter { it.category == selectedCategory }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("wine_tools_panel_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Build,
                        contentDescription = null,
                        tint = tokens.primaryAccent,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = SnapVmUiCopy.wineToolsLabel(isAdvancedMode),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "${vm.name} • DirectX Diagnostics, Wine utilities & prefix repair",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("wine_tools_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close ${SnapVmUiCopy.wineToolsLabel(isAdvancedMode)}",
                        tint = tokens.textSecondary
                    )
                }
            }

            // Browser Compatibility & Readiness Card
            WineBrowserReadinessCard(
                vm = vm,
                prefixDir = prefixDir,
                isAdvancedMode = isAdvancedMode,
                containerConfig = containerConfig,
                nativeLibraryDir = context.applicationInfo.nativeLibraryDir ?: "",
                onInstallRuntimePackage = onInstallRuntimePackage,
                onRunFixAll = onRunBrowserFixAll,
                onInstallWebCodecs = onInstallWebCodecs
            )

            // 1. DirectX Diagnostics (dxdiag.exe) & In-App Report Viewer
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "DirectX Diagnostics (dxdiag.exe)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Inspect Display Adapter, Turnip/DXVK vs WineD3D & Sound Device",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onDismiss()
                            onRunWineCommand(WineSystemTool.DXDIAG.command)
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_tools_dxdiag_launch_btn")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Launch dxdiag.exe", fontWeight = FontWeight.Bold)
                    }

                    FilledTonalButton(
                        enabled = !isExportingDxDiag,
                        onClick = {
                            isExportingDxDiag = true
                            dxDiagStatusMsg = if (isContainerRunning) {
                                "Running dxdiag.exe /t C:\\dxdiag_report.txt..."
                            } else {
                                "Booting Wine desktop & exporting dxdiag report..."
                            }
                            scope.launch {
                                val reportFile = WineToolsLauncher.dxdiagReportFile(prefixDir)
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        if (reportFile.exists()) reportFile.delete()
                                    }
                                }
                                onRunBackgroundCommand(WineToolsLauncher.DXDIAG_REPORT_CMD)
                                var parsed: DxDiagStructuredReport? = null
                                val deadline = System.currentTimeMillis() + 25_000L
                                while (System.currentTimeMillis() < deadline && parsed == null) {
                                    delay(750L)
                                    parsed = withContext(Dispatchers.IO) {
                                        WineToolsLauncher.parseDxDiagReport(prefixDir, containerConfig)
                                    }
                                }
                                isExportingDxDiag = false
                                if (parsed != null) {
                                    dxDiagReport = parsed
                                    dxDiagStatusMsg = "Loaded C:\\dxdiag_report.txt (${parsed.reportFile.length()} bytes)"
                                } else {
                                    dxDiagStatusMsg = "Timed out waiting for C:\\dxdiag_report.txt — ensure Wine desktop is active or tap Repair Registry & dxdiagn.dll."
                                }
                            }
                        },
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_tools_dxdiag_export_btn")
                    ) {
                        if (isExportingDxDiag) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isExportingDxDiag) "Exporting..." else "Export & View dxdiag Report")
                    }
                }

                if (!dxDiagStatusMsg.isNullOrBlank()) {
                    Text(
                        text = dxDiagStatusMsg.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (dxDiagReport != null) Color(0xFF34D399) else Color(0xFFFBBF24)
                    )
                }

                dxDiagReport?.let { report ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0A1220), tokens.nestedPanelShape())
                            .padding(12.dp)
                            .testTag("wine_tools_dxdiag_report_card"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "DXDIAG REPORT SUMMARY",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF38BDF8)
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { showRawDxDiag = !showRawDxDiag },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .testTag("wine_tools_dxdiag_raw_toggle_btn")
                                ) {
                                    Text(if (showRawDxDiag) "Hide Raw" else "Raw Text", fontSize = 11.sp)
                                }
                                IconButton(
                                    onClick = {
                                        runCatching {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("SnapVM dxdiag", report.rawText))
                                            copiedReportNotice = true
                                        }
                                        scope.launch {
                                            delay(2000L)
                                            copiedReportNotice = false
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("wine_tools_dxdiag_copy_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy dxdiag report",
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        if (copiedReportNotice) {
                            Text(
                                text = "Copied C:\\dxdiag_report.txt to clipboard.",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF34D399)
                            )
                        }

                        DxDiagFieldRow("Display Adapter", report.displayAdapter)
                        DxDiagFieldRow("Display Memory", report.displayMemory)
                        DxDiagFieldRow("Renderer Stack", report.rendererStack)
                        DxDiagFieldRow("DirectDraw Status", report.directDrawStatus)
                        DxDiagFieldRow("Direct3D Status", report.direct3DStatus)
                        DxDiagFieldRow("Sound Device", report.soundDevice)
                        DxDiagFieldRow("Operating System", report.operatingSystem)
                        DxDiagFieldRow("Processor / RAM", "${report.processor} • ${report.memory}")
                        DxDiagFieldRow("DirectX Version", report.directXVersion)

                        AnimatedVisibility(visible = showRawDxDiag) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF050A14),
                                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp)
                            ) {
                                Text(
                                    text = report.rawText.take(6000),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    ),
                                    color = Color(0xFFCBD5E1),
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Audio Bridge & 1-Tap Test Sound
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = Color(0xFFA78BFA),
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Wine Audio Bridge (PulseAudio / ALSA)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            val driverName = containerConfig?.audioDriver?.name ?: "PULSE_AAUDIO"
                            val rateHz = containerConfig?.audioSampleRateHz ?: WineAudioBridgeServer.DEFAULT_SAMPLE_RATE_HZ
                            Text(
                                text = "Endpoint: tcp:${WineAudioBridgeServer.currentServerEndpoint()} • $driverName • ${rateHz}Hz",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            testSoundStatus = "Playing verification chime..."
                            onTestSound { _, msg -> testSoundStatus = msg }
                        },
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_tools_test_sound_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test Sound")
                    }
                }
                if (!testSoundStatus.isNullOrBlank()) {
                    Text(
                        text = testSoundStatus.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF34D399)
                    )
                }
            }

            // 3. Built-in Wine / Windows Utilities (all 13 tools)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Built-In Windows & Wine Utilities",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, selectedCategory == cat),
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("wine_tools_cat_${cat.lowercase().replace(' ', '_').replace('&', '_')}")
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredTools.forEach { tool ->
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = tokens.elevatedSurfaceColor,
                            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    onDismiss()
                                    onRunWineCommand(tool.command)
                                }
                                .testTag("wine_tool_${tool.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = toolIconFor(tool),
                                    contentDescription = tool.title,
                                    tint = tokens.primaryAccent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tool.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = tool.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = tool.command,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    color = Color(0xFF38BDF8)
                                )
                            }
                        }
                    }
                }
            }

            // 4. Quick Prefix Utilities
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Quick Prefix Utilities",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )

                if (!utilityStatus.isNullOrBlank()) {
                    Text(
                        text = utilityStatus.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF34D399)
                    )
                }

                QuickPrefixUtility.entries.forEach { util ->
                    val tag = when (util) {
                        QuickPrefixUtility.RESTART_EXPLORER -> "wine_util_restart_explorer"
                        QuickPrefixUtility.REPAIR_REGISTRY_DXDIAGN -> "wine_util_repair_registry_dxdiagn"
                        QuickPrefixUtility.OPEN_DRIVE_C -> "wine_util_open_drive_c"
                        QuickPrefixUtility.OPEN_DRIVE_E -> "wine_util_open_drive_e"
                        QuickPrefixUtility.FORCE_KILL_HUNG_APPS -> "wine_util_force_kill_hung"
                    }
                    val icon = when (util) {
                        QuickPrefixUtility.RESTART_EXPLORER -> Icons.Default.Refresh
                        QuickPrefixUtility.REPAIR_REGISTRY_DXDIAGN -> Icons.Default.CheckCircle
                        QuickPrefixUtility.OPEN_DRIVE_C,
                        QuickPrefixUtility.OPEN_DRIVE_E -> Icons.Default.FolderOpen
                        QuickPrefixUtility.FORCE_KILL_HUNG_APPS -> Icons.Default.PowerSettingsNew
                    }
                    val tint = when (util) {
                        QuickPrefixUtility.FORCE_KILL_HUNG_APPS -> Color(0xFFF87171)
                        QuickPrefixUtility.REPAIR_REGISTRY_DXDIAGN -> Color(0xFF34D399)
                        else -> tokens.primaryAccent
                    }

                    Surface(
                        shape = tokens.nestedPanelShape(),
                        color = tokens.elevatedSurfaceColor,
                        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                when (util) {
                                    QuickPrefixUtility.RESTART_EXPLORER -> {
                                        utilityStatus = "Restarting Explorer desktop..."
                                        onRestartExplorer()
                                    }
                                    QuickPrefixUtility.REPAIR_REGISTRY_DXDIAGN -> {
                                        utilityStatus = "Repairing registry & registering dxdiagn.dll..."
                                        onRepairRegistryAndDxdiagn()
                                    }
                                    QuickPrefixUtility.OPEN_DRIVE_C -> {
                                        onDismiss()
                                        onRunWineCommand(WineToolsLauncher.buildOpenDriveCommand('C'))
                                    }
                                    QuickPrefixUtility.OPEN_DRIVE_E -> {
                                        onDismiss()
                                        onRunWineCommand(WineToolsLauncher.buildOpenDriveCommand('E'))
                                    }
                                    QuickPrefixUtility.FORCE_KILL_HUNG_APPS -> {
                                        utilityStatus = "Running wineserver -k and restarting desktop..."
                                        onForceKillHungApps { _, msg -> utilityStatus = msg }
                                    }
                                }
                            }
                            .testTag(tag)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = util.title,
                                tint = tint,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = util.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = util.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun DxDiagFieldRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF94A3B8),
            modifier = Modifier.width(120.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun toolIconFor(tool: WineSystemTool): ImageVector = when (tool) {
    WineSystemTool.DXDIAG -> Icons.Default.Description
    WineSystemTool.WINECFG -> Icons.Default.Tune
    WineSystemTool.TASKMGR -> Icons.Default.Memory
    WineSystemTool.UNINSTALLER -> Icons.Default.Settings
    WineSystemTool.CONTROL -> Icons.Default.Settings
    WineSystemTool.JOY_CPL -> Icons.Default.Gamepad
    WineSystemTool.REGEDIT -> Icons.Default.Build
    WineSystemTool.CMD -> Icons.Default.Terminal
    WineSystemTool.WINEFILE -> Icons.Default.FolderOpen
    WineSystemTool.NOTEPAD,
    WineSystemTool.WORDPAD -> Icons.Default.Description
    WineSystemTool.CLOCK -> Icons.Default.DesktopWindows
    WineSystemTool.WINEMINE -> Icons.Default.Gamepad
}
