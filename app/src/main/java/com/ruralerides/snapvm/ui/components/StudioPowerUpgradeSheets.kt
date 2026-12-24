package com.ruralerides.snapvm.ui.components

import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.SnappyVmFeaturePack
import com.ruralerides.snapvm.engine.TurnipDriverManager
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Wine Power Inspector Bottom Sheet — houses live C: prefix disk analyzer,
 * Windows version & DPI switcher, .reg backup restore, interactive DLL overrides,
 * custom env vars, DosDevices symlink repair, font audit, crash history, and JSON export.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WinePowerInspectorSheet(
    vm: VirtualMachineEntity,
    filesDir: File,
    prefixDir: File,
    isContainerRunning: Boolean,
    onStopContainer: () -> Unit,
    onLaunchCommand: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var refreshTick by remember { mutableIntStateOf(0) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    var config by remember(vm.id) {
        mutableStateOf(
            WineContainerConfig.presetFor(
                containerId = vm.id,
                name = vm.name.ifBlank { "Wine Container" },
                envType = WineEnvironmentType.SOFTWARE
            )
        )
    }
    var currentWinVer by remember(vm.id) { mutableStateOf("win10") }
    var currentDpi by remember(vm.id) { mutableFloatStateOf(96f) }
    var diskUsage by remember(prefixDir) { mutableStateOf<SnappyVmFeaturePack.PrefixDiskUsage?>(null) }
    var regBackups by remember(prefixDir) { mutableStateOf<List<SnappyVmFeaturePack.RegBackupEntry>>(emptyList()) }
    var fontAudit by remember(prefixDir) { mutableStateOf<SnappyVmFeaturePack.FontAuditReport?>(null) }
    var crashHistory by remember(filesDir, vm.id) { mutableStateOf<List<SnappyVmFeaturePack.WineCrashRecord>>(emptyList()) }

    androidx.compose.runtime.LaunchedEffect(vm.id, prefixDir, refreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            val cfg = WineContainerConfigStore.loadOrCreate(context, vm)
            val winVer = SnappyVmFeaturePack.readWineWindowsVersion(prefixDir, cfg)
            val dpi = SnappyVmFeaturePack.readWineVirtualDesktopDpi(prefixDir, cfg).toFloat()
            val usage = SnappyVmFeaturePack.analyzeWinePrefixDiskUsage(prefixDir)
            val backups = SnappyVmFeaturePack.listWineRegistryBackups(prefixDir)
            val fonts = SnappyVmFeaturePack.auditWineInstalledFonts(prefixDir)
            val crashes = SnappyVmFeaturePack.loadWineCrashHistory(filesDir, vm.id)
            listOf(cfg, winVer, dpi, usage, backups, fonts, crashes)
        }
        @Suppress("UNCHECKED_CAST")
        run {
            config = loaded[0] as WineContainerConfig
            currentWinVer = loaded[1] as String
            currentDpi = loaded[2] as Float
            diskUsage = loaded[3] as? SnappyVmFeaturePack.PrefixDiskUsage
            regBackups = (loaded[4] as? List<*>)?.filterIsInstance<SnappyVmFeaturePack.RegBackupEntry>().orEmpty()
            fontAudit = loaded[5] as? SnappyVmFeaturePack.FontAuditReport
            crashHistory = (loaded[6] as? List<*>)?.filterIsInstance<SnappyVmFeaturePack.WineCrashRecord>().orEmpty()
        }
    }

    var envKeyDraft by remember { mutableStateOf("") }
    var envValDraft by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        modifier = Modifier.testTag("wine_power_inspector_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wine Power Inspector • ${vm.name}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Live prefix storage, Windows version/DPI, DLL overrides, .reg backups & crash triage",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp).testTag("wine_power_close_btn")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close Inspector", tint = tokens.textSecondary)
                }
            }

            if (!statusBanner.isNullOrBlank()) {
                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = tokens.primaryAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusBanner.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.textPrimary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // 1. Live Prefix Disk Breakdown & Shader Cleaner
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmSunkenPanel(tokens)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Storage, contentDescription = null, tint = tokens.primaryAccent, modifier = Modifier.size(18.dp))
                    Text("Prefix Storage Analyzer", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "Total: %.1f MB • Programs: %s • Users: %s • Windows: %s • Shader/Temp: %.1f MB",
                        diskUsage?.totalMb() ?: 0.0,
                        DiskImageParser.formatSize(diskUsage?.programFilesBytes ?: 0L),
                        DiskImageParser.formatSize(diskUsage?.usersBytes ?: 0L),
                        DiskImageParser.formatSize(diskUsage?.windowsBytes ?: 0L),
                        diskUsage?.shaderAndTempMb() ?: 0.0
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                FilledTonalButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val clearRes = TurnipDriverManager.clearShaderCache(filesDir)
                            withContext(Dispatchers.Main) {
                                statusBanner = "Cleared ${clearRes.deletedFiles} shader/temp files (${DiskImageParser.formatSize(clearRes.freedBytes)} freed)."
                                refreshTick++
                            }
                        }
                    },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_power_clear_shaders_btn")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Clear Shader & Temp Cache")
                }
            }

            // 2. Windows Version & DPI Switcher
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmSunkenPanel(tokens)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Windows Version & Virtual Desktop DPI", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SnappyVmFeaturePack.SUPPORTED_WINDOWS_VERSIONS.forEach { ver ->
                        val selected = currentWinVer.equals(ver, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val (_, updated) = SnappyVmFeaturePack.writeWineWindowsVersion(filesDir, prefixDir, config, ver)
                                    withContext(Dispatchers.Main) {
                                        config = updated
                                        currentWinVer = ver
                                        statusBanner = "Set Windows compatibility version to ${ver.uppercase(Locale.ROOT)} in user.reg & config."
                                        refreshTick++
                                    }
                                }
                            },
                            label = { Text(ver.uppercase(Locale.ROOT), style = MaterialTheme.typography.labelSmall) },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, selected),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("wine_winver_chip_$ver")
                        )
                    }
                }

                Text(
                    text = "DPI Scale: ${currentDpi.roundToInt()} DPI (${(currentDpi.roundToInt() * 100 / 96)}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                Slider(
                    value = currentDpi,
                    onValueChange = { currentDpi = it },
                    onValueChangeFinished = {
                        val dpiInt = currentDpi.roundToInt()
                        scope.launch(Dispatchers.IO) {
                            val (_, updated) = SnappyVmFeaturePack.writeWineVirtualDesktopDpi(filesDir, prefixDir, config, dpiInt)
                            withContext(Dispatchers.Main) {
                                config = updated
                                statusBanner = "Saved LogPixels=${dpiInt} DPI to user.reg."
                                refreshTick++
                            }
                        }
                    },
                    valueRange = 72f..240f,
                    modifier = Modifier.testTag("wine_dpi_slider")
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(96, 120, 144, 192).forEach { preset ->
                        OutlinedButton(
                            onClick = {
                                currentDpi = preset.toFloat()
                                scope.launch(Dispatchers.IO) {
                                    val (_, updated) = SnappyVmFeaturePack.writeWineVirtualDesktopDpi(filesDir, prefixDir, config, preset)
                                    withContext(Dispatchers.Main) {
                                        config = updated
                                        statusBanner = "Applied ${preset} DPI preset."
                                        refreshTick++
                                    }
                                }
                            },
                            shape = tokens.buttonShape(),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("wine_dpi_preset_$preset")
                        ) {
                            Text("$preset DPI", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            // 3. Registry Backup Checkpoints & Restore
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmSunkenPanel(tokens)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Restore, contentDescription = null, tint = tokens.primaryAccent, modifier = Modifier.size(18.dp))
                    Text("Registry Checkpoints (${regBackups.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                }
                if (regBackups.isEmpty()) {
                    Text(
                        text = "Automatic .reg checkpoints are saved when repairing or booting healthy prefixes.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                } else {
                    regBackups.take(5).forEach { entry ->
                        val dateText = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(entry.timestampMs))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.id, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("$dateText • ${DiskImageParser.formatSize(entry.sizeBytes)}", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            }
                            FilledTonalButton(
                                onClick = {
                                    if (isContainerRunning) {
                                        onStopContainer()
                                    }
                                    scope.launch(Dispatchers.IO) {
                                        val (_, msg) = SnappyVmFeaturePack.restoreWineRegistryBackup(prefixDir, entry.id)
                                        withContext(Dispatchers.Main) {
                                            statusBanner = msg
                                            refreshTick++
                                        }
                                    }
                                },
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("wine_restore_reg_${entry.id}")
                            ) {
                                Text("Restore", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // 4. Interactive DLL Override Matrix
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmSunkenPanel(tokens)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Interactive DLL Override Matrix (WINEDLLOVERRIDES)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Text(
                    text = "Tap any DLL to cycle Default -> Native,Builtin (n,b) -> Disabled (d)",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                val matrixDlls = listOf("d3d11", "dxgi", "d3d9", "dxvk_config", "nvapi64", "msvcp140", "vcruntime140", "mfplat")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    matrixDlls.forEach { dll ->
                        val currentMode = config.customDllOverrides[dll].orEmpty()
                        val selected = currentMode.isNotBlank()
                        val modeLabel = if (selected) "$dll ($currentMode)" else "$dll (auto)"
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val nextMode = when (currentMode) {
                                    "" -> "n,b"
                                    "n,b" -> "b,n"
                                    "b,n" -> "d"
                                    else -> ""
                                }
                                val nextCfg = SnappyVmFeaturePack.toggleCommonWineDllOverride(config, dll, nextMode)
                                scope.launch(Dispatchers.IO) {
                                    WineContainerConfigStore.save(filesDir, nextCfg)
                                    withContext(Dispatchers.Main) {
                                        config = nextCfg
                                        statusBanner = if (nextMode.isEmpty()) "Reset $dll override to default." else "Set $dll=$nextMode override."
                                    }
                                }
                            },
                            label = { Text(modeLabel, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace) },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, selected),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("wine_dll_override_chip_$dll")
                        )
                    }
                }
            }

            // 5. Custom Env Vars Editor
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmSunkenPanel(tokens)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Container Environment Variables (${config.customEnvVars.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                config.customEnvVars.entries.take(10).forEach { (k, v) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$k=$v",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val map = LinkedHashMap(config.customEnvVars).apply { remove(k) }
                                val nextCfg = config.copy(customEnvVars = map)
                                scope.launch(Dispatchers.IO) {
                                    WineContainerConfigStore.save(filesDir, nextCfg)
                                    withContext(Dispatchers.Main) { config = nextCfg }
                                }
                            },
                            modifier = Modifier.size(48.dp).testTag("wine_remove_env_$k")
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove $k", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = envKeyDraft,
                        onValueChange = { envKeyDraft = it },
                        label = { Text("KEY") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("wine_env_key_input")
                    )
                    OutlinedTextField(
                        value = envValDraft,
                        onValueChange = { envValDraft = it },
                        label = { Text("VALUE") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("wine_env_val_input")
                    )
                    Button(
                        onClick = {
                            val k = envKeyDraft.trim()
                            val v = envValDraft.trim()
                            if (k.isNotBlank()) {
                                val map = LinkedHashMap(config.customEnvVars).apply { put(k, v) }
                                val nextCfg = config.copy(customEnvVars = map)
                                scope.launch(Dispatchers.IO) {
                                    WineContainerConfigStore.save(filesDir, nextCfg)
                                    withContext(Dispatchers.Main) {
                                        config = nextCfg
                                        envKeyDraft = ""
                                        envValDraft = ""
                                        statusBanner = "Saved environment variable $k."
                                    }
                                }
                            }
                        },
                        enabled = envKeyDraft.isNotBlank(),
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("wine_env_add_btn")
                    ) {
                        Text("Add")
                    }
                }
            }

            // 6. DosDevices Repair & Fonts Audit
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmSunkenPanel(tokens)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.FontDownload, contentDescription = null, tint = tokens.primaryAccent, modifier = Modifier.size(18.dp))
                    Text("Drives & Font Readiness", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                }
                Text(fontAudit?.summary ?: "Checking fonts...", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val msg = SnappyVmFeaturePack.repairWineDosDevicesSymlinks(filesDir, prefixDir, config)
                                withContext(Dispatchers.Main) {
                                    statusBanner = msg
                                    refreshTick++
                                }
                            }
                        },
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("wine_repair_dosdevices_btn")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Repair C:/D:/Z: Links")
                    }
                    OutlinedButton(
                        onClick = { onLaunchCommand("winecfg.exe") },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("wine_power_open_winecfg_btn")
                    ) {
                        Text("Open winecfg")
                    }
                    OutlinedButton(
                        onClick = {
                            val json = SnappyVmFeaturePack.buildWineConfigShareJson(config)
                            runCatching {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("${vm.name} Wine Config", json))
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "${vm.name} Wine Container Config")
                                    putExtra(Intent.EXTRA_TEXT, json)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Share Wine Container JSON"))
                            }
                            statusBanner = "Copied & opened share sheet for Wine container JSON."
                        },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("wine_power_share_json_btn")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export JSON")
                    }
                }
            }

            // 7. Crash Triage History
            if (crashHistory.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .snapVmSunkenPanel(tokens)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Recent Wine Crash Triage (${crashHistory.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    crashHistory.take(4).forEach { rec ->
                        Text(
                            text = "${rec.exeName} (exit ${rec.exitCode}): ${rec.summary}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/**
 * VM Deep Hypervisor Inspector — live bottleneck audit, QEMU flag explainer,
 * async TCP port-forward prober, Cloud-Init / Windows Unattended preview,
 * Warm-Boot readiness validator, QMP balloon reclaim & ACPI wake controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VmDeepInspectorDialog(
    vm: VirtualMachineEntity,
    hostSpecs: HostSystemSpecs,
    snapshotsCount: Int,
    onAutoOptimize: () -> Unit,
    onQmpBalloonReclaim: () -> Unit,
    onQmpWakeup: () -> Unit,
    onRepairBundle: () -> Unit = {},
    onRepairDiskLeaks: () -> Unit = {},
    onResetNvram: () -> Unit = {},
    onLaunchCowSandbox: () -> Unit = {},
    onCommitCowOverlay: () -> Unit = {},
    onDiscardCowOverlay: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()

    val report = remember(vm, hostSpecs) {
        SnappyVmFeaturePack.analyzeVmHardwareBottlenecks(vm, hostSpecs)
    }
    val flagExplanations = remember(vm) {
        SnappyVmFeaturePack.explainQemuCommandLine(vm)
    }
    val warmReady = remember(vm, snapshotsCount) {
        SnappyVmFeaturePack.validateWarmBootReadiness(vm, snapshotsCount)
    }
    val provisionPreview = remember(vm) {
        SnappyVmFeaturePack.buildCloudInitOrUnattendedPreview(vm)
    }
    var bundleRefreshTick by remember { mutableStateOf(0) }
    val bundleHealth = remember(vm, bundleRefreshTick) {
        com.ruralerides.snapvm.engine.QemuVmBundleManager.inspectBundleHealth(context.filesDir, vm)
    }
    var showSessionLogPreview by remember { mutableStateOf(false) }
    val sessionLogPreview = remember(vm.id, showSessionLogPreview, bundleRefreshTick) {
        if (showSessionLogPreview) {
            com.ruralerides.snapvm.engine.QemuVmBundleManager.readRecentSessionLog(context.filesDir, vm.id, 6_000)
        } else {
            ""
        }
    }
    var portProbeResults by remember(vm.id, vm.portForwardRules) {
        mutableStateOf<List<SnappyVmFeaturePack.PortProbeResult>>(emptyList())
    }
    var portProbeRunning by remember { mutableStateOf(false) }
    var actionNote by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.DeveloperBoard, contentDescription = null, tint = tokens.primaryAccent)
                Text(
                    text = "VM Deep Inspector • ${vm.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!actionNote.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = tokens.primaryAccent.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = actionNote.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textPrimary,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                // 0. Self-Contained Bundle Health & 1-Tap Repair
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Bundle Health: ${bundleHealth.scorePercent}%",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            FilledTonalButton(
                                onClick = {
                                    onRepairBundle()
                                    bundleRefreshTick++
                                    actionNote = "Healed bundle manifest.json & cleaned runtime sockets."
                                },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_heal_bundle_btn")
                            ) {
                                Text("Heal Bundle", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text(
                            text = "Path: vms/vm_${vm.id}/ (Log: ${bundleHealth.sessionLogBytes / 1024} KB)",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        bundleHealth.findings.forEach { finding ->
                            val tint = when (finding.severity) {
                                "ERROR" -> MaterialTheme.colorScheme.error
                                "WARN" -> Color(0xFFF59E0B)
                                else -> Color(0xFF10B981)
                            }
                            Text(
                                text = "[${finding.code}] ${finding.message}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tint
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (vm.primaryImageUri.startsWith("/") && vm.primaryImageFormat.equals("QCOW2", ignoreCase = true)) {
                                OutlinedButton(
                                    onClick = {
                                        onRepairDiskLeaks()
                                        actionNote = "Started qemu-img check -r leaks on ${vm.primaryImageName}."
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_repair_disk_btn")
                                ) {
                                    Text("Repair Disk (-r leaks)", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    onResetNvram()
                                    bundleRefreshTick++
                                    actionNote = "Reset per-VM ovmf_vars.fd NVRAM."
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_reset_nvram_btn")
                            ) {
                                Text("Reset NVRAM", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    showSessionLogPreview = !showSessionLogPreview
                                    bundleRefreshTick++
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_session_log_btn")
                            ) {
                                Text(
                                    if (showSessionLogPreview) "Hide Session Log" else "Session Log",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            if (vm.primaryImageUri.startsWith("/") && !vm.primaryImageUri.endsWith(".iso", ignoreCase = true)) {
                                val hasOverlay = remember(vm.id, bundleRefreshTick) {
                                    com.ruralerides.snapvm.engine.QemuVmBundleManager.hasSandboxOverlay(context.filesDir, vm.id)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        onLaunchCowSandbox()
                                        onDismiss()
                                    },
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_cow_sandbox_launch_btn")
                                ) {
                                    Text(
                                        if (hasOverlay) "Resume CoW Sandbox" else "Launch CoW Sandbox",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                if (hasOverlay) {
                                    OutlinedButton(
                                        onClick = {
                                            onCommitCowOverlay()
                                            bundleRefreshTick++
                                            actionNote = "Committing CoW sandbox overlay into base disk..."
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_cow_commit_btn")
                                    ) {
                                        Text("Commit Overlay", style = MaterialTheme.typography.labelSmall)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onDiscardCowOverlay()
                                            bundleRefreshTick++
                                            actionNote = "Discarded CoW sandbox overlay (base disk untouched)."
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_cow_discard_btn")
                                    ) {
                                        Text("Discard Overlay", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        if (showSessionLogPreview) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF0A0F1A),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = sessionLogPreview.ifBlank { "No qemu-session.log recorded yet for vm_${vm.id}." },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF93C5FD),
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    }
                }

                // 1. Hardware Bottleneck Audit
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Bottleneck Score: ${report.score}/100", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            FilledTonalButton(
                                onClick = {
                                    onAutoOptimize()
                                    actionNote = "Applied Safe Hardware & I/O Auto-Optimization."
                                },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_auto_optimize_btn")
                            ) {
                                Text("Auto-Fix", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        report.findings.forEach { f ->
                            val tint = when (f.severity) {
                                "CRITICAL" -> MaterialTheme.colorScheme.error
                                "WARN" -> Color(0xFFF59E0B)
                                else -> Color(0xFF10B981)
                            }
                            Text(
                                text = "[${f.area}] ${f.finding} -> ${f.remediation}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tint
                            )
                        }
                    }
                }

                // 2. Warm Boot & QMP Actions
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                imageVector = if (warmReady.ready) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = if (warmReady.ready) Color(0xFF10B981) else Color(0xFFF59E0B),
                                modifier = Modifier.size(16.dp)
                            )
                            Text("Warm-Boot & Live QMP Controls", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Text(warmReady.summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onQmpBalloonReclaim()
                                    actionNote = "Triggered QMP VirtIO-Balloon RAM reclaim."
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_balloon_btn")
                            ) {
                                Text("Balloon RAM", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    onQmpWakeup()
                                    actionNote = "Sent ACPI System Wakeup pulse via QMP."
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_wakeup_btn")
                            ) {
                                Text("ACPI Wakeup", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    val json = SnappyVmFeaturePack.exportVmJsonSummary(vm)
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("${vm.name} Spec", json))
                                    actionNote = "Copied VM JSON specification to clipboard."
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_export_json_btn")
                            ) {
                                Text("Copy Spec JSON", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                // 3. Port Forward Prober
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.Router, contentDescription = null, tint = tokens.primaryAccent, modifier = Modifier.size(16.dp))
                                Text("Port-Forward Prober", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                            FilledTonalButton(
                                enabled = !portProbeRunning,
                                onClick = {
                                    portProbeRunning = true
                                    scope.launch(Dispatchers.IO) {
                                        val res = SnappyVmFeaturePack.probeLocalTcpPorts(vm.portForwardRules)
                                        withContext(Dispatchers.Main) {
                                            portProbeResults = res
                                            portProbeRunning = false
                                            if (res.isEmpty()) {
                                                actionNote = "No SLIRP port-forward rules configured on this VM."
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_probe_ports_btn")
                            ) {
                                Text(if (portProbeRunning) "Probing..." else "Probe Ports", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text(
                            text = "Rules: ${vm.portForwardRules.ifBlank { "None (e.g. tcp::2222-:22)" }}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                        portProbeResults.forEach { p ->
                            Text(
                                text = p.detail,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = if (p.reachableOnLocalhost) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 4. QEMU Flag Explainer
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("QEMU Hardware Flag Breakdown", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        flagExplanations.forEach { item ->
                            Text(
                                text = "${item.flag} — ${item.explanation}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 5. Cloud-Init / Unattended Preview
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF0A0F1D),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (vm.osFamily.equals("Windows", true)) "Windows Unattended XML Preview" else "Linux Cloud-Init Preview",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF38BDF8)
                            )
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Provisioning Preview", provisionPreview))
                                    actionNote = "Copied provisioning template to clipboard."
                                },
                                modifier = Modifier.size(48.dp).testTag("vm_inspector_copy_cloudinit_btn")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Template", tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                            }
                        }
                        Text(
                            text = provisionPreview,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFE2E8F0)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("vm_inspector_done_btn")
            ) {
                Text("Done")
            }
        }
    )
}

/**
 * AI Hardware & Wine Spec Advisor Dialog — converts a natural language goal
 * into a tailored VM or Wine container spec tuned to live host RAM & CPU cores.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiVmAdvisorDialog(
    hostSpecs: HostSystemSpecs,
    onApplyRecommendation: (SnappyVmFeaturePack.SpecRecommendation) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var goalText by remember { mutableStateOf("Windows 11 ARM64 Desktop") }
    val recommendation = remember(goalText, hostSpecs) {
        SnappyVmFeaturePack.recommendVmSpecFromGoal(goalText, hostSpecs)
    }
    val quickGoals = remember {
        listOf(
            "Windows 11 ARM64",
            "Steam / DirectX Wine",
            "Windows XP Retro",
            "Ubuntu Dev Server",
            "Lightweight Linux"
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = tokens.primaryAccent)
                Text("AI Spec & Environment Advisor", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = goalText,
                    onValueChange = { goalText = it },
                    label = { Text("What do you want to run?") },
                    placeholder = { Text("e.g. Windows 11, Steam Wine, Ubuntu Docker...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("ai_advisor_goal_input")
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickGoals.forEach { preset ->
                        FilterChip(
                            selected = goalText.equals(preset, ignoreCase = true),
                            onClick = { goalText = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, goalText.equals(preset, ignoreCase = true)),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ai_advisor_chip_${preset.lowercase().replace(" ", "_")}")
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = tokens.primaryAccent.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = recommendation.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = if (recommendation.targetIsWineContainer) {
                                "Wine Userspace • ${recommendation.wineEnvironmentType} • ${recommendation.wineDxWrapper.name} • ${recommendation.ramMb} MB"
                            } else {
                                "${recommendation.engineType} • ${recommendation.architecture} • ${recommendation.cpuCores} vCPU • ${recommendation.ramMb} MB • ${recommendation.vgaCard} • ${recommendation.bootloaderMode}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.primaryAccent
                        )
                        Text(
                            text = recommendation.rationale,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onApplyRecommendation(recommendation) },
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier.heightIn(min = 48.dp).testTag("ai_advisor_create_btn")
            ) {
                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (recommendation.targetIsWineContainer) "Create Wine Container" else "Create Recommended VM")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("ai_advisor_cancel_btn")
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Global Studio Command Palette — instant search & jump across all VM, Wine,
 * AI, Display, Telemetry, and Maintenance workflows.
 */
@Composable
fun StudioCommandPaletteDialog(
    onExecuteCommand: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var query by remember { mutableStateOf("") }
    val entries = remember(query) {
        SnappyVmFeaturePack.buildStudioCommandPalette(query)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Search, contentDescription = null, tint = tokens.primaryAccent)
                Text("SnapVM Command Palette", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Jump to tab, test AI API, clean sockets...") },
                    leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("command_palette_search_input")
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    entries.forEach { entry ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onExecuteCommand(entry.id) }
                                .testTag("cmd_palette_item_${entry.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text(entry.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    text = entry.category,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.primaryAccent,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    if (entries.isEmpty()) {
                        Text(
                            text = "No matching commands found.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("command_palette_close_btn")
            ) {
                Text("Close")
            }
        }
    )
}
