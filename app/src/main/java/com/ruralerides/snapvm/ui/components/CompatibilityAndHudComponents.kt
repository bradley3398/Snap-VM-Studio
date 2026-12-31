package com.ruralerides.snapvm.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.EngineMode
import com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix
import com.ruralerides.snapvm.engine.WineAppProfileOverride
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineProToolsEngine
import com.ruralerides.snapvm.engine.WinlatorBox64Preset
import com.ruralerides.snapvm.ui.theme.AmberWarning
import com.ruralerides.snapvm.ui.theme.CoralError
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import java.io.File

/**
 * Live Hardware, Peripheral & Upstream Runtime Readiness Card shared across
 * Virtual Machines (`EngineMode.QEMU_VM`) and Wine/Proton (`EngineMode.WINE_CONTAINER`).
 */
@Composable
fun UniversalCompatibilityReadinessCard(
    report: UniversalCompatibilityMatrix.UniversalCompatibilityReport?,
    onRefresh: () -> Unit,
    onAutoFetchDownload: (UniversalCompatibilityMatrix.CompatibilityDownloadItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    Surface(
        shape = RoundedCornerShape(tokens.cardTopCornerRadius),
        color = tokens.cardContainerColor,
        border = BorderStroke(tokens.borderWidth, tokens.borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag("universal_compat_readiness_card")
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
                        text = if (report?.engineMode == EngineMode.WINE_CONTAINER) {
                            "Wine & Proton Hardware Readiness"
                        } else {
                            "VM Hardware & Firmware Readiness"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = report?.let {
                            "Score ${it.readinessScore}% • ${it.hostProfile.gpuRenderer} • ${it.hostProfile.pageSizeBytes / 1024}KB Pages"
                        } ?: "Tap refresh to probe live GPU, peripherals & runtimes",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("universal_compat_refresh_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh hardware readiness",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (report != null) {
                LinearProgressIndicator(
                    progress = { (report.readinessScore / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = when {
                        report.readinessScore >= 85 -> MaterialTheme.colorScheme.secondary
                        report.readinessScore >= 60 -> AmberWarning
                        else -> CoralError
                    }
                )

                // Live probed hardware & peripheral chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompatPill(
                        label = "${report.hostProfile.pageSizeBytes / 1024}KB Kernel",
                        accent = if (report.hostProfile.is16KbPageKernel) AmberWarning else MaterialTheme.colorScheme.secondary
                    )
                    CompatPill(
                        label = "${report.hostProfile.virtualAddressBits}-bit VA",
                        accent = MaterialTheme.colorScheme.primary
                    )
                    CompatPill(
                        label = "USB: ${report.peripherals.usbOtgCount}",
                        accent = MaterialTheme.colorScheme.secondary
                    )
                    CompatPill(
                        label = "Gamepads: ${report.peripherals.gamepadCount}",
                        accent = if (report.peripherals.gamepadCount > 0) MaterialTheme.colorScheme.secondary else tokens.textSecondary
                    )
                    CompatPill(
                        label = "Displays: ${report.peripherals.externalDisplayCount}",
                        accent = MaterialTheme.colorScheme.primary
                    )
                }

                // Missing upstream downloads with real 1-tap auto-fetch
                if (report.missingDownloads.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        report.missingDownloads.take(3).forEach { dl ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, tokens.borderColor)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = dl.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = tokens.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = dl.reason,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = { onAutoFetchDownload(dl) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("compat_autofetch_${dl.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = "Auto-fetch ${dl.title}",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Fetch", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompatPill(label: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * Snappy Pro Actions Strip for Smart Assistant:
 * - Natural-Language VM / Wine Setup Dialog
 * - Live Screen Vision Analysis (VNC / [SNAPVM-X11])
 * - Hands-Free Voice Command Mic (runtime RECORD_AUDIO permission-gated)
 * - Export Sanitized Bug Report (.zip)
 */
@Composable
fun SnappyProActionsStrip(
    selectedVm: VirtualMachineEntity?,
    onCreateFromNaturalLanguage: ((String) -> Unit)?,
    onAnalyzeLiveScreen: ((VirtualMachineEntity?) -> Unit)?,
    onStartVoiceCommand: ((VirtualMachineEntity?) -> Unit)?,
    onExportDiagnosticReport: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    var showNlSetupDialog by remember { mutableStateOf(false) }
    var nlPrompt by remember { mutableStateOf("") }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartVoiceCommand?.invoke(selectedVm)
        }
    }

    if (onCreateFromNaturalLanguage == null &&
        onAnalyzeLiveScreen == null &&
        onStartVoiceCommand == null &&
        onExportDiagnosticReport == null
    ) {
        return
    }

    Surface(
        shape = RoundedCornerShape(tokens.cardTopCornerRadius),
        color = tokens.cardContainerColor,
        border = BorderStroke(tokens.borderWidth, tokens.borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag("snappy_pro_actions_strip")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Snappy AI Pro Tools",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onCreateFromNaturalLanguage != null) {
                    FilledTonalButton(
                        onClick = { showNlSetupDialog = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snappy_nl_setup_btn")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("AI Setup", maxLines = 1)
                    }
                }
                if (onAnalyzeLiveScreen != null) {
                    FilledTonalButton(
                        onClick = { onAnalyzeLiveScreen(selectedVm) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snappy_vision_screen_btn")
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Vision Scan", maxLines = 1)
                    }
                }
                if (onStartVoiceCommand != null) {
                    FilledTonalButton(
                        onClick = {
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                onStartVoiceCommand(selectedVm)
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snappy_voice_cmd_btn")
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Voice Cmd", maxLines = 1)
                    }
                }
                if (onExportDiagnosticReport != null) {
                    OutlinedButton(
                        onClick = onExportDiagnosticReport,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snappy_export_bugreport_btn")
                    ) {
                        Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Bug Report", maxLines = 1)
                    }
                }
            }
        }
    }

    if (showNlSetupDialog) {
        AlertDialog(
            onDismissRequest = { showNlSetupDialog = false },
            title = { Text("Natural-Language Setup Assistant") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Describe the VM or Wine/Proton container you want (for example: \"Create a Proton 11 ARM64EC gaming container with DXVK at 720p\" or \"Create a Windows 11 VM with 4GB RAM and 4 cores\").",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = nlPrompt,
                        onValueChange = { nlPrompt = it },
                        label = { Text("Describe VM or Wine setup") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snappy_nl_setup_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (nlPrompt.isNotBlank()) {
                            onCreateFromNaturalLanguage?.invoke(nlPrompt.trim())
                            nlPrompt = ""
                            showNlSetupDialog = false
                        }
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("snappy_nl_setup_confirm")
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNlSetupDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Unified collapsible floating HUD dock for BOTH QEMU Virtual Machines and Wine/Proton sessions.
 * All controls preserve >= 48.dp touch targets and respect navigation bar insets.
 */
@Composable
fun AdaptiveSessionControlDock(
    engineMode: EngineMode,
    fps: Float,
    gpuLabel: String,
    isTrackpadMode: Boolean,
    isAudioMuted: Boolean,
    scalingLabel: String,
    gamepadCount: Int,
    onToggleTouchMode: () -> Unit,
    onCycleScaling: () -> Unit,
    onToggleAudioMute: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onOpenProTools: () -> Unit,
    onTriggerVisionScan: () -> Unit,
    onQuickCheckpoint: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    var expanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = tokens.cardContainerColor.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, tokens.borderColor),
        modifier = modifier
            .navigationBarsPadding()
            .testTag("adaptive_session_control_dock")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = "${fps.toInt()} FPS • $gpuLabel",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                if (gamepadCount > 0) {
                    Icon(
                        imageVector = Icons.Default.Gamepad,
                        contentDescription = "$gamepadCount gamepad(s) connected",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("hud_dock_toggle_btn")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "Collapse session HUD" else "Expand session HUD",
                        tint = tokens.textPrimary
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onToggleTouchMode,
                        modifier = Modifier.testTag("hud_touch_mode_btn")
                    ) {
                        Icon(
                            imageVector = if (isTrackpadMode) Icons.Default.Mouse else Icons.Default.TouchApp,
                            contentDescription = if (isTrackpadMode) "Switch to Direct Touch" else "Switch to Trackpad",
                            tint = tokens.textPrimary
                        )
                    }
                    IconButton(
                        onClick = onToggleKeyboard,
                        modifier = Modifier.testTag("hud_keyboard_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Keyboard,
                            contentDescription = "Toggle on-screen keyboard",
                            tint = tokens.textPrimary
                        )
                    }
                    IconButton(
                        onClick = onCycleScaling,
                        modifier = Modifier.testTag("hud_scaling_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AspectRatio,
                            contentDescription = "Cycle scaling ($scalingLabel)",
                            tint = tokens.textPrimary
                        )
                    }
                    IconButton(
                        onClick = onToggleAudioMute,
                        modifier = Modifier.testTag("hud_audio_btn")
                    ) {
                        Icon(
                            imageVector = if (isAudioMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isAudioMuted) "Unmute audio" else "Mute audio",
                            tint = if (isAudioMuted) AmberWarning else tokens.textPrimary
                        )
                    }
                    if (onQuickCheckpoint != null) {
                        IconButton(
                            onClick = onQuickCheckpoint,
                            modifier = Modifier.testTag("hud_quick_checkpoint_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = if (engineMode == EngineMode.WINE_CONTAINER) "Backup prefix" else "Quick VM snapshot",
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                    IconButton(
                        onClick = onTriggerVisionScan,
                        modifier = Modifier.testTag("hud_vision_scan_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoCamera,
                            contentDescription = "Analyze live screen with Snappy Vision",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onOpenProTools,
                        modifier = Modifier.testTag("hud_pro_tools_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = if (engineMode == EngineMode.WINE_CONTAINER) "Open Wine Pro Tools" else "Open VM Pro Tools",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

/**
 * Real Wine & Vanilla Proton Pro Tools Sheet:
 * - Proton / Vanilla Wine side-by-side switcher + DLL Override Manager
 * - Per-App Game Profiles (DXVK / VKD3D / WineD3D + Box64 Preset)
 * - Live Wine Task Manager (/proc + X11 windows + PID SIGTERM)
 * - Win64-Guarded Safe Registry Editor (enforces hasHealthyWin64SystemReg)
 * - Compressed Prefix Backup / Restore (.zip) + Live Shader Cache Stats & Clear
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WineProToolsSheet(
    vm: VirtualMachineEntity,
    selectedRuntime: BionicWineRuntimeOption,
    currentDllOverrides: String,
    liveTasks: List<WineProToolsEngine.LiveWineTask>,
    regEntries: List<WineProToolsEngine.SafeRegEntry>,
    regHealthy: Boolean,
    backups: List<WineProToolsEngine.PrefixBackupInfo>,
    shaderStats: WineProToolsEngine.ShaderCacheStats,
    appProfiles: List<WineAppProfileOverride>,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSelectRuntime: (BionicWineRuntimeOption) -> Unit,
    onSaveDllOverrides: (String) -> Unit,
    onKillTask: (WineProToolsEngine.LiveWineTask) -> Unit,
    onUpdateRegEntry: (section: String, key: String, value: String, isDword: Boolean) -> Unit,
    onCreateBackup: (String) -> Unit,
    onRestoreBackup: (File) -> Unit,
    onClearShaderCache: () -> Unit,
    onSaveAppProfile: (WineAppProfileOverride) -> Unit,
    onDeleteAppProfile: (String) -> Unit,
    onOpenVersionPicker: () -> Unit = {}
) {
    val tokens = LocalSnapVmThemeTokens.current
    var activeTab by remember { mutableIntStateOf(0) }
    var dllOverridesDraft by remember(currentDllOverrides) { mutableStateOf(currentDllOverrides) }
    var newProfileExe by remember { mutableStateOf("") }
    var newProfileWrapper by remember { mutableStateOf(WineDxWrapperOption.DXVK_GPLASYNC) }
    var newProfileBox64 by remember { mutableStateOf(WinlatorBox64Preset.PERFORMANCE) }
    var regKeyDraft by remember { mutableStateOf("ShowCrashDialog") }
    var regValDraft by remember { mutableStateOf("00000000") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardContainerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wine & Proton Pro Studio",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = vm.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
                IconButton(onClick = onRefresh, modifier = Modifier.testTag("wine_pro_refresh_btn")) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Wine Pro Tools", tint = MaterialTheme.colorScheme.primary)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("Proton & DLLs", "Per-App", "Tasks (${liveTasks.size})", "RegEdit", "Backups").forEachIndexed { i, title ->
                    FilterChip(
                        selected = activeTab == i,
                        onClick = { activeTab = i },
                        label = { Text(title, maxLines = 1) },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("wine_pro_tab_$i")
                    )
                }
            }

            when (activeTab) {
                0 -> {
                    Text("Side-by-Side Wine & Proton Slot", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    BionicWineRuntimeOption.visibleUserOptions.forEach { opt ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (opt == selectedRuntime) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else tokens.elevatedSurfaceColor,
                            border = BorderStroke(1.dp, if (opt == selectedRuntime) MaterialTheme.colorScheme.primary else tokens.borderColor),
                            onClick = { onSelectRuntime(opt) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("wine_pro_runtime_${opt.id.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(opt.label, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary, modifier = Modifier.weight(1f))
                                if (opt == selectedRuntime) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = "Active runtime", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenVersionPicker,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("wine_pro_pick_version_btn")
                    ) {
                        Text("Pick Different Wine / Proton Version (Live GitHub)")
                    }
                    HorizontalDivider(color = tokens.borderColor)
                    Text("WINEDLLOVERRIDES Manager", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    OutlinedTextField(
                        value = dllOverridesDraft,
                        onValueChange = { dllOverridesDraft = it },
                        label = { Text("e.g. d3d11,dxgi=n,b;mscoree=d") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wine_pro_dll_input")
                    )
                    Button(
                        onClick = { onSaveDllOverrides(dllOverridesDraft) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("wine_pro_dll_save_btn")
                    ) {
                        Text("Save DLL Overrides")
                    }
                }

                1 -> {
                    Text("Add Per-Game / Per-App Profile", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    OutlinedTextField(
                        value = newProfileExe,
                        onValueChange = { newProfileExe = it },
                        label = { Text("Executable name (e.g. game.exe)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wine_pro_app_exe_input")
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            WineDxWrapperOption.DXVK_GPLASYNC,
                            WineDxWrapperOption.VKD3D_PROTON,
                            WineDxWrapperOption.WINED3D_OPENGL
                        ).forEach { w ->
                            FilterChip(
                                selected = newProfileWrapper == w,
                                onClick = { newProfileWrapper = w },
                                label = { Text(w.label, maxLines = 1) },
                                modifier = Modifier.height(48.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            WinlatorBox64Preset.COMPATIBILITY,
                            WinlatorBox64Preset.INTERMEDIATE,
                            WinlatorBox64Preset.PERFORMANCE
                        ).forEach { p ->
                            FilterChip(
                                selected = newProfileBox64 == p,
                                onClick = { newProfileBox64 = p },
                                label = { Text("Box64 ${p.label}", maxLines = 1) },
                                modifier = Modifier.height(48.dp)
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val cleanExe = newProfileExe.trim()
                            if (cleanExe.isNotBlank()) {
                                onSaveAppProfile(
                                    WineAppProfileOverride(
                                        executableKey = WineAppProfileOverride.normalizeExecutableKey(cleanExe),
                                        displayName = cleanExe,
                                        dxWrapper = newProfileWrapper,
                                        box64Preset = newProfileBox64
                                    )
                                )
                                newProfileExe = ""
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("wine_pro_save_profile_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Per-App Profile")
                    }
                    appProfiles.forEach { prof ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = tokens.elevatedSurfaceColor,
                            border = BorderStroke(1.dp, tokens.borderColor)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(prof.displayName, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                                    Text(
                                        "${prof.dxWrapper?.label ?: "Default DX"} • Box64 ${prof.box64Preset?.label ?: "Default"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                IconButton(onClick = { onDeleteAppProfile(prof.executableKey) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete profile ${prof.displayName}", tint = CoralError)
                                }
                            }
                        }
                    }
                }

                2 -> {
                    Text("Live Wine Task Manager (/proc + [SNAPVM-X11])", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    if (liveTasks.isEmpty()) {
                        Text("No active Wine processes detected right now.", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                    } else {
                        liveTasks.forEach { task ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, tokens.borderColor)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        val pidTag = task.pid?.let { " (PID $it)" } ?: ""
                                        Text("${task.name}$pidTag", fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                                        Text(
                                            if (task.memoryMb > 0) "${task.memoryMb} MB RAM • ${task.detail}" else task.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (task.pid != null) {
                                        IconButton(onClick = { onKillTask(task) }) {
                                            Icon(Icons.Default.Close, contentDescription = "Kill ${task.name}", tint = CoralError)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                3 -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            imageVector = if (regHealthy) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (regHealthy) MaterialTheme.colorScheme.secondary else AmberWarning,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (regHealthy) "Win64 system.reg verified — safe atomic writes unlocked" else "Prefix uninitialized — boot Wine once before editing registry",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textPrimary
                        )
                    }
                    OutlinedTextField(
                        value = regKeyDraft,
                        onValueChange = { regKeyDraft = it },
                        label = { Text("HKCU\\Software\\Wine\\WineDbg key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = regValDraft,
                        onValueChange = { regValDraft = it },
                        label = { Text("DWORD hex value (e.g. 00000000)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onUpdateRegEntry("Software\\\\Wine\\\\WineDbg", regKeyDraft.trim(), regValDraft.trim(), true) },
                        enabled = regHealthy && regKeyDraft.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("wine_pro_reg_write_btn")
                    ) {
                        Text("Write Guarded Registry Key")
                    }
                    regEntries.take(8).forEach { e ->
                        Text(
                            text = "[${e.section}] ${e.key} = ${e.value}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                4 -> {
                    Text(
                        text = "Shader Cache: ${shaderStats.fileCount} files (${shaderStats.sizeMbLabel})",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = { onCreateBackup("manual") },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("wine_pro_backup_btn")
                        ) {
                            Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Backup .zip", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onClearShaderCache,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("wine_pro_clear_shader_btn")
                        ) {
                            Text("Clear Shaders", maxLines = 1)
                        }
                    }
                    backups.forEach { b ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = tokens.elevatedSurfaceColor,
                            border = BorderStroke(1.dp, tokens.borderColor)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(b.fileName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                                    Text(b.sizeMbLabel, style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                }
                                TextButton(
                                    onClick = { onRestoreBackup(File(b.filePath)) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Restore")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

/**
 * Real QEMU Virtual Machine Power Workbench Sheet:
 * - Live Snapshots & Warm-Boot
 * - QMP Hardware Inspector & Dynamic RAM Ballooning
 * - Live ISO / USB Hot-Plug & Host Clipboard Push
 * - LAN VNC Stream, Host Webcam & Mic Passthrough (runtime CAMERA / RECORD_AUDIO gated)
 * - Guest Agent Ping/Clock Sync, Guided OS Preset & ACPI Power Controls
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VmProToolsSheet(
    vm: VirtualMachineEntity,
    lanStreamingActive: Boolean,
    webcamActive: Boolean,
    onDismiss: () -> Unit,
    onQuickSnapshot: () -> Unit,
    onWarmBootSave: () -> Unit,
    onReclaimRamBalloon: () -> Unit,
    onRefreshQmpInspector: () -> Unit,
    onPasteHostClipboard: () -> Unit,
    onPickIsoToMount: () -> Unit,
    onPickUsbToHotPlug: () -> Unit,
    onToggleLanStreaming: (Boolean) -> Unit,
    onToggleWebcamBridge: (Boolean) -> Unit,
    onPingGuestAgent: () -> Unit,
    onSyncGuestClock: () -> Unit,
    onApplyGuidedOsPreset: () -> Unit,
    onAcpiPowerdown: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleWebcamBridge(true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardContainerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "VM Power Workbench",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = "${vm.name} • ${vm.architecture} • ${com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine.formatVmSpecSummary(vm)}",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )

            VmProActionRow(
                primaryLabel = "Quick Snapshot",
                primaryIcon = Icons.Default.Save,
                primaryTag = "vm_pro_snapshot_btn",
                onPrimary = onQuickSnapshot,
                secondaryLabel = "Warm-Boot Save",
                secondaryIcon = Icons.Default.Backup,
                secondaryTag = "vm_pro_warmboot_btn",
                onSecondary = onWarmBootSave
            )

            VmProActionRow(
                primaryLabel = "RAM Balloon",
                primaryIcon = Icons.Default.Memory,
                primaryTag = "vm_pro_balloon_btn",
                onPrimary = onReclaimRamBalloon,
                secondaryLabel = "QMP Inspect",
                secondaryIcon = Icons.Default.Build,
                secondaryTag = "vm_pro_qmp_btn",
                onSecondary = onRefreshQmpInspector
            )

            VmProActionRow(
                primaryLabel = "Hot-Plug ISO",
                primaryIcon = Icons.Default.Settings,
                primaryTag = "vm_pro_iso_btn",
                onPrimary = onPickIsoToMount,
                secondaryLabel = "Hot-Plug USB",
                secondaryIcon = Icons.Default.Usb,
                secondaryTag = "vm_pro_usb_btn",
                onSecondary = onPickUsbToHotPlug
            )

            VmProActionRow(
                primaryLabel = "Push Clipboard",
                primaryIcon = Icons.Default.ContentPaste,
                primaryTag = "vm_pro_clipboard_btn",
                onPrimary = onPasteHostClipboard,
                secondaryLabel = "Guided OS Tune",
                secondaryIcon = Icons.Default.AutoAwesome,
                secondaryTag = "vm_pro_guided_preset_btn",
                onSecondary = onApplyGuidedOsPreset
            )

            VmProActionRow(
                primaryLabel = if (lanStreamingActive) "Stop LAN Stream" else "LAN Stream",
                primaryIcon = Icons.Default.WifiTethering,
                primaryTag = "vm_pro_lan_btn",
                onPrimary = { onToggleLanStreaming(!lanStreamingActive) },
                secondaryLabel = if (webcamActive) "Stop Webcam" else "Webcam Bridge",
                secondaryIcon = Icons.Default.Videocam,
                secondaryTag = "vm_pro_webcam_btn",
                onSecondary = {
                    if (webcamActive) {
                        onToggleWebcamBridge(false)
                    } else {
                        val hasCam = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasCam) {
                            onToggleWebcamBridge(true)
                        } else {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        }
                    }
                }
            )

            VmProActionRow(
                primaryLabel = "Ping Guest Agent",
                primaryIcon = Icons.Default.CheckCircle,
                primaryTag = "vm_pro_agent_ping_btn",
                onPrimary = onPingGuestAgent,
                secondaryLabel = "Sync Guest Clock",
                secondaryIcon = Icons.Default.Refresh,
                secondaryTag = "vm_pro_agent_clock_btn",
                onSecondary = onSyncGuestClock
            )

            Button(
                onClick = onAcpiPowerdown,
                colors = ButtonDefaults.buttonColors(containerColor = CoralError, contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("vm_pro_acpi_powerdown_btn")
            ) {
                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("ACPI Graceful Shutdown")
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun VmProActionRow(
    primaryLabel: String,
    primaryIcon: ImageVector,
    primaryTag: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    secondaryIcon: ImageVector,
    secondaryTag: String,
    onSecondary: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilledTonalButton(
            onClick = onPrimary,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag(primaryTag)
        ) {
            Icon(primaryIcon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(primaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(
            onClick = onSecondary,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag(secondaryTag)
        ) {
            Icon(secondaryIcon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
