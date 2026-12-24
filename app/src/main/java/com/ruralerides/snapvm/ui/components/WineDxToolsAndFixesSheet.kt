package com.ruralerides.snapvm.ui.components

import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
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
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.WineBuiltinExeCatalog
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineFixesAndDxToolkit
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Unified DirectX Diagnostics (`dxdiag`), DirectX Renderer Switcher, 1-Tap Wine Fixes Center,
 * and Expanded Wine Built-in Apps & Tools Sheet.
 *
 * All actions are live: they run real Wine executables (`dxdiag.exe`, `winecfg.exe`, `joy.cpl`,
 * etc.), audit real prefix DLLs & `C:\dxdiag_report.txt`, and write real `dxvk.conf`, `user.reg`,
 * `system.reg`, and `container.json` updates.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineDxToolsAndFixesSheet(
    vm: VirtualMachineEntity,
    filesDir: File,
    prefixDir: File,
    onRunWineCommand: (String) -> Unit,
    onOpenSoftwareCatalog: () -> Unit,
    onOpenBinariesTab: (() -> Unit)? = null,
    onConfigUpdated: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedTab by remember { mutableIntStateOf(0) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var config by remember(vm.id) {
        mutableStateOf(
            WineContainerConfig.presetFor(
                containerId = vm.id,
                name = vm.name.ifBlank { "Wine Container" },
                envType = WineEnvironmentType.SOFTWARE
            )
        )
    }
    var snapshot by remember(vm.id) { mutableStateOf<WineFixesAndDxToolkit.DxDiagSnapshot?>(null) }
    var lastActionStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var showRawDxDiagExcerpt by remember { mutableStateOf(false) }

    var fixCategoryFilter by remember { mutableStateOf("All") }
    var toolSearchQuery by remember { mutableStateOf("") }
    var toolCategoryFilter by remember { mutableStateOf("All") }

    LaunchedEffect(vm.id, refreshTick) {
        val loadedConfig = withContext(Dispatchers.IO) {
            WineContainerConfigStore.loadOrCreate(context, vm)
        }
        config = loadedConfig
        snapshot = withContext(Dispatchers.IO) {
            WineFixesAndDxToolkit.inspectDirectXEnvironment(filesDir, prefixDir, loadedConfig)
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
                .padding(horizontal = 16.dp)
                .testTag("wine_dx_tools_fixes_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "DirectX Tools, dxdiag & Wine Fixes",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "${vm.name} • Live Prefix Audit & DirectX Controls",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { refreshTick++ },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("wine_dx_sheet_refresh_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh DirectX audit",
                        tint = tokens.primaryAccent
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("wine_dx_sheet_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close DirectX & Fixes sheet",
                        tint = tokens.textSecondary
                    )
                }
            }

            // Status Feedback Banner
            lastActionStatus?.let { (ok, message) ->
                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = if (ok) Color(0x2210B981) else Color(0x22F59E0B),
                    border = BorderStroke(1.dp, if (ok) Color(0x6610B981) else Color(0x66F59E0B)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wine_dx_action_status_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = if (ok) Color(0xFF34D399) else Color(0xFFFBBF24),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 3 Tabs
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = tokens.cardContainerColor,
                contentColor = tokens.primaryAccent
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Graphics", fontWeight = FontWeight.Bold, maxLines = 1) },
                    modifier = Modifier.testTag("wine_dx_tab_diag")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Fixes", fontWeight = FontWeight.Bold, maxLines = 1) },
                    modifier = Modifier.testTag("wine_dx_tab_fixes")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Tools", fontWeight = FontWeight.Bold, maxLines = 1) },
                    modifier = Modifier.testTag("wine_dx_tab_tools")
                )
            }

            // Scrollable Tab Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    0 -> DxAndDxDiagTabContent(
                        snapshot = snapshot,
                        activeConfig = config,
                        showRawDxDiagExcerpt = showRawDxDiagExcerpt,
                        onToggleRawExcerpt = { showRawDxDiagExcerpt = !showRawDxDiagExcerpt },
                        onRunWineCommand = { cmd ->
                            onRunWineCommand(cmd)
                            lastActionStatus = true to "Launched live command: $cmd"
                        },
                        onRefresh = { refreshTick++ },
                        onApplyPreset = { preset ->
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    WineFixesAndDxToolkit.applyDxRendererPreset(
                                        filesDir = filesDir,
                                        prefixDir = prefixDir,
                                        config = config,
                                        preset = preset
                                    )
                                }
                                res.updatedConfig?.let { config = it }
                                lastActionStatus = res.success to "${res.title}: ${res.summary}"
                                refreshTick++
                                onConfigUpdated()
                            }
                        },
                        onDeployInstalledDlls = {
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    WineFixesAndDxToolkit.applyWineFix(
                                        filesDir = filesDir,
                                        prefixDir = prefixDir,
                                        config = config,
                                        fixId = WineFixesAndDxToolkit.WineQuickFixId.DEPLOY_INSTALLED_DX_DLLS
                                    )
                                }
                                res.updatedConfig?.let { config = it }
                                lastActionStatus = res.success to res.summary
                                refreshTick++
                                onConfigUpdated()
                            }
                        },
                        onOpenBinariesTab = onOpenBinariesTab
                    )

                    1 -> OneTapWineFixesTabContent(
                        snapshot = snapshot,
                        selectedCategory = fixCategoryFilter,
                        onSelectCategory = { fixCategoryFilter = it },
                        onApplyFix = { fixId ->
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    WineFixesAndDxToolkit.applyWineFix(
                                        filesDir = filesDir,
                                        prefixDir = prefixDir,
                                        config = config,
                                        fixId = fixId
                                    )
                                }
                                res.updatedConfig?.let { config = it }
                                lastActionStatus = res.success to "${res.title}: ${res.summary}"
                                refreshTick++
                                onConfigUpdated()
                            }
                        }
                    )

                    else -> WineBuiltinToolsTabContent(
                        searchQuery = toolSearchQuery,
                        onSearchQueryChange = { toolSearchQuery = it },
                        selectedCategory = toolCategoryFilter,
                        onSelectCategory = { toolCategoryFilter = it },
                        onRunWineCommand = { cmd ->
                            onRunWineCommand(cmd)
                            lastActionStatus = true to "Launched in Wine: $cmd"
                        },
                        onOpenSoftwareCatalog = {
                            onDismiss()
                            onOpenSoftwareCatalog()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DxAndDxDiagTabContent(
    snapshot: WineFixesAndDxToolkit.DxDiagSnapshot?,
    activeConfig: WineContainerConfig,
    showRawDxDiagExcerpt: Boolean,
    onToggleRawExcerpt: () -> Unit,
    onRunWineCommand: (String) -> Unit,
    onRefresh: () -> Unit,
    onApplyPreset: (WineFixesAndDxToolkit.DxRendererPreset) -> Unit,
    onDeployInstalledDlls: () -> Unit,
    onOpenBinariesTab: (() -> Unit)?
) {
    val tokens = LocalSnapVmThemeTokens.current

    // 1. Live DirectX & dxdiag Quick Launch Actions
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Live DirectX & dxdiag Suite",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )
        Text(
            text = "Run authentic Windows DirectX diagnostic tools inside this container or export a live dxdiag report.",
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textSecondary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onRunWineCommand("dxdiag.exe") },
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_dx_launch_dxdiag_btn")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Launch dxdiag.exe", fontWeight = FontWeight.Bold)
            }
            FilledTonalButton(
                onClick = { onRunWineCommand("dxdiag.exe /t C:\\dxdiag_report.txt") },
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_dx_export_dxdiag_btn")
            ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Export dxdiag /t")
            }
            OutlinedButton(
                onClick = {
                    onRunWineCommand("cmd.exe /k wmic path win32_VideoController get Name,AdapterRAM,DriverVersion")
                },
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_dx_gpu_probe_btn")
            ) {
                Text("GPU WMI Probe")
            }
            OutlinedButton(
                onClick = { onRunWineCommand("control.exe joy.cpl") },
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_dx_joy_cpl_btn")
            ) {
                Text("Gamepads (joy.cpl)")
            }
            OutlinedButton(
                onClick = { onRunWineCommand("control.exe mmsys.cpl") },
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_dx_mmsys_cpl_btn")
            ) {
                Text("Audio (mmsys.cpl)")
            }
            OutlinedButton(
                onClick = { onRunWineCommand("winecfg.exe") },
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_dx_winecfg_btn")
            ) {
                Text("winecfg.exe")
            }
        }
    }

    // 2. Live Parsed C:\dxdiag_report.txt Card
    val report = snapshot?.parsedDxDiagReport
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(12.dp)
            .testTag("wine_dx_report_card"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Live C:\\dxdiag_report.txt Reader",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            OutlinedButton(
                onClick = onRefresh,
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 40.dp)
            ) {
                Text("Reload", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (report == null) {
            Text(
                text = "No C:\\dxdiag_report.txt exported yet. Tap \"Export dxdiag /t\" while the container is running, wait a few seconds, then tap Reload to read the live DirectX report.",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
        } else {
            val formattedTime = remember(report.lastModifiedMs) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(report.lastModifiedMs))
            }
            Text(
                text = "Exported: $formattedTime",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF34D399)
            )
            DxInfoLine("DirectX Version", report.directXVersion)
            DxInfoLine("Operating System", report.operatingSystem)
            DxInfoLine("Display Adapter", report.displayCardName)
            DxInfoLine("Display Memory", report.displayMemory)
            DxInfoLine("Display Driver", report.displayDriver)
            DxInfoLine("Sound Device", report.soundDevice)
            OutlinedButton(
                onClick = onToggleRawExcerpt,
                shape = tokens.buttonShape(),
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text(if (showRawDxDiagExcerpt) "Hide Raw dxdiag Output" else "Show Raw dxdiag Output")
            }
            if (showRawDxDiagExcerpt) {
                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = Color(0xFF070B14),
                    border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = report.rawExcerpt,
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

    // 3. Active Graphics & DirectX Stack Summary
    snapshot?.let { snap ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Container DirectX Stack",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            DxInfoLine("Graphics Driver", snap.activeGraphicsDriver)
            DxInfoLine("DX Wrapper", snap.activeDxWrapper)
            DxInfoLine("GPU Spoof", "${snap.spoofedGpuName} (${snap.videoMemoryMb} MB VRAM)")
            DxInfoLine("DXVK Async", if (snap.dxvkAsyncEnabled) "Enabled (dxvk.conf)" else "Disabled")
            DxInfoLine("Registry Hives", "system.reg ${snap.systemRegKb} KB • user.reg ${snap.userRegKb} KB")
            if (snap.installedPacks.isNotEmpty()) {
                Text(
                    text = "Downloaded Packs Ready: ${snap.installedPacks.joinToString(" • ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF34D399)
                )
            } else {
                Text(
                    text = "No optional DXVK/VKD3D/CNC-DDraw packs downloaded yet.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFBBF24)
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onDeployInstalledDlls,
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_dx_deploy_dlls_btn")
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Deploy Downloaded DX DLLs")
                }
                if (onOpenBinariesTab != null) {
                    OutlinedButton(
                        onClick = onOpenBinariesTab,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_dx_open_binaries_btn")
                    ) {
                        Text("Download DX Packs")
                    }
                }
            }
        }
    }

    // 4. DirectX Renderer Preset Switcher
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "1-Tap DirectX Renderer Switcher",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )
        WineFixesAndDxToolkit.DxRendererPreset.entries.forEach { preset ->
            val isActive = activeConfig.dxWrapper == preset.wrapper
            Surface(
                shape = tokens.nestedPanelShape(),
                color = if (isActive) tokens.primaryAccent.copy(alpha = 0.14f) else tokens.cardContainerColor,
                border = BorderStroke(
                    1.dp,
                    if (isActive) tokens.primaryAccent else tokens.borderColor.copy(alpha = 0.45f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onApplyPreset(preset) }
                    .testTag("wine_dx_preset_${preset.id}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = preset.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isActive) tokens.primaryAccent else tokens.textPrimary
                        )
                        Text(
                            text = preset.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = { onApplyPreset(preset) },
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text(if (isActive) "Active" else "Apply")
                    }
                }
            }
        }
    }

    // 5. Live Prefix DirectX DLL Audit Matrix
    snapshot?.let { snap ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(12.dp)
                .testTag("wine_dx_dll_matrix_card"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Prefix DirectX & Vulkan DLL Matrix (${snap.dllMatrix.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            snap.dllMatrix.forEach { dll ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(tokens.cardContainerColor, tokens.nestedPanelShape())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = dll.dllName,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = buildString {
                                append(dll.apiLabel)
                                if (dll.nativePackAvailable) append(" • Pack: ${dll.nativePackSource}")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = when {
                                dll.inSystem32 && dll.inSyswow64 -> "64+32-bit"
                                dll.inSystem32 -> "64-bit (${dll.system32SizeKb} KB)"
                                dll.inSyswow64 -> "32-bit"
                                else -> "Wine Built-in"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (dll.inSystem32 || dll.inSyswow64) Color(0xFF34D399) else Color(0xFF38BDF8)
                        )
                        Text(
                            text = "override: ${dll.overrideMode}",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OneTapWineFixesTabContent(
    snapshot: WineFixesAndDxToolkit.DxDiagSnapshot?,
    selectedCategory: String,
    onSelectCategory: (String) -> Unit,
    onApplyFix: (WineFixesAndDxToolkit.WineQuickFixId) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val categories = remember {
        listOf("All") + WineFixesAndDxToolkit.WineQuickFixId.entries.map { it.category }.distinct()
    }
    val filteredFixes = remember(selectedCategory) {
        if (selectedCategory == "All") {
            WineFixesAndDxToolkit.WineQuickFixId.entries
        } else {
            WineFixesAndDxToolkit.WineQuickFixId.entries.filter { it.category == selectedCategory }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        categories.forEach { cat ->
            val isSelected = selectedCategory == cat
            FilterChip(
                selected = isSelected,
                onClick = { onSelectCategory(cat) },
                label = { Text(cat, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium) },
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, isSelected),
                modifier = Modifier.heightIn(min = 44.dp)
            )
        }
    }

    if (snapshot != null && snapshot.registryBackupCount > 0) {
        Surface(
            shape = tokens.nestedPanelShape(),
            color = Color(0x1F38BDF8),
            border = BorderStroke(1.dp, Color(0x5538BDF8)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Registry Backups Available: ${snapshot.registryBackupCount} (Latest: ${snapshot.latestBackupLabel ?: "—"})",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF38BDF8),
                modifier = Modifier.padding(10.dp)
            )
        }
    }

    filteredFixes.forEach { fix ->
        Surface(
            shape = tokens.nestedPanelShape(),
            color = tokens.cardContainerColor,
            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_fix_card_${fix.name.lowercase(Locale.ROOT)}")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = fix.category.uppercase(Locale.ROOT),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.secondaryAccent
                    )
                    Text(
                        text = fix.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = fix.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                FilledTonalButton(
                    onClick = { onApplyFix(fix) },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_fix_apply_${fix.name.lowercase(Locale.ROOT)}")
                ) {
                    Text("Apply")
                }
            }
        }
    }
}

@Composable
private fun WineBuiltinToolsTabContent(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedCategory: String,
    onSelectCategory: (String) -> Unit,
    onRunWineCommand: (String) -> Unit,
    onOpenSoftwareCatalog: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var showAdvancedTools by remember { mutableStateOf(false) }

    val everydayCommands = setOf(
        "winefile.exe D:\\", "winefile.exe", "explorer.exe", "winecfg.exe",
        "taskmgr.exe", "dxdiag.exe", "wineconsole.exe cmd", "cmd.exe",
        "regedit.exe", "control.exe", "notepad.exe", "control.exe joy.cpl",
        "winemine.exe", "winver.exe", "calc.exe", "write.exe"
    )

    val allTools = WineBuiltinExeCatalog.ALL_EXES
    val visibleTools = remember(allTools, showAdvancedTools, searchQuery, selectedCategory) {
        val base = if (showAdvancedTools) allTools else allTools.filter { it.command in everydayCommands || it.pinToStartMenu }
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        base.filter { tool ->
            val catOk = selectedCategory == "All" || tool.category == selectedCategory
            val qOk = q.isEmpty() ||
                tool.title.lowercase(Locale.ROOT).contains(q) ||
                tool.subtitle.lowercase(Locale.ROOT).contains(q) ||
                tool.command.lowercase(Locale.ROOT).contains(q)
            catOk && qOk
        }
    }

    val categories = remember(allTools) {
        listOf("All") + allTools.map { it.category }.distinct()
    }

    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        placeholder = { Text("Search Wine tools & system applets...") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wine_tools_search_input")
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        categories.forEach { cat ->
            val isSelected = selectedCategory == cat
            FilterChip(
                selected = isSelected,
                onClick = { onSelectCategory(cat) },
                label = { Text(cat, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium) },
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, isSelected),
                modifier = Modifier.heightIn(min = 44.dp)
            )
        }
    }

    // Toggle for Advanced CLI Tools (default collapsed)
    OutlinedButton(
        onClick = { showAdvancedTools = !showAdvancedTools },
        shape = tokens.buttonShape(),
        modifier = Modifier.fillMaxWidth().testTag("toggle_advanced_cli_tools_btn")
    ) {
        Text(
            text = if (showAdvancedTools) "Hide Advanced CLI Tools (71 Utilities)" else "Show Advanced CLI Tools (71 Utilities) — Hidden by default",
            style = MaterialTheme.typography.labelSmall
        )
    }

    // Banner linking to full Windows Software Catalog
    Surface(
        shape = tokens.nestedPanelShape(),
        color = Color(0x1F38BDF8),
        border = BorderStroke(1.dp, Color(0x5538BDF8)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenSoftwareCatalog() }
            .testTag("wine_tools_open_catalog_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Need More Windows Apps & DirectX Runtimes?",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF38BDF8)
                )
                Text(
                    text = "Open the full downloadable Windows Software Catalog (Browsers, VC++, .NET, GPU Tools, Emulators & IDEs).",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(
                onClick = onOpenSoftwareCatalog,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Catalog")
            }
        }
    }

    HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

    visibleTools.forEach { tool ->
        Surface(
            shape = tokens.nestedPanelShape(),
            color = tokens.cardContainerColor,
            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = tool.iconEmoji, fontSize = 20.sp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tool.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = tool.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = tool.command,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = tokens.primaryAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = { onRunWineCommand(tool.command) },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Run")
                }
            }
        }
    }
}

@Composable
private fun DxInfoLine(label: String, value: String) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
