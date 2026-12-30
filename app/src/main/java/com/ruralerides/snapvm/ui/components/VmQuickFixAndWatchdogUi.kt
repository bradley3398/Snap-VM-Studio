package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DebugBundleExporter
import com.ruralerides.snapvm.engine.LiveDisplayPathMode
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.Win7VmvgaDiagParser
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors

/**
 * Exports a sanitized diagnostic bundle with parsed D3D9/D3D11/VMVGA/SnapQGE summary
 * via Android's native Share sheet.
 */
fun launchSanitizedDiagBundleShare(
    context: Context,
    vm: VirtualMachineEntity?,
    rawLaunchCommandArgs: List<String>,
    recentLogLines: List<String>
): Boolean {
    return runCatching {
        val intent = DebugBundleExporter.createShareDiagnosticIntent(
            context = context,
            vm = vm,
            rawLaunchCommandArgs = rawLaunchCommandArgs,
            recentLogLines = recentLogLines
        )
        val chooser = Intent.createChooser(intent, "Share D3D9 / QGE Diagnostic Bundle").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }.isSuccess
}

/**
 * Copies the concise parsed Win7/VMVGA/D3D9/QGE diagnostic summary to the clipboard.
 */
fun copyParsedDiagSummaryToClipboard(
    context: Context,
    vmName: String?,
    tunerConfig: VmRuntimeTunerConfig?,
    recentLogLines: List<String>
): Win7VmvgaDiagParser.Win7VmvgaDiagReport {
    val report = Win7VmvgaDiagParser.parse(recentLogLines)
    val text = DebugBundleExporter.sanitizeDiagnosticString(
        report.toFormattedSummary(vmName = vmName, tunerConfig = tunerConfig)
    )
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("SnapVM D3D9/QGE Diagnostics", text))
    return report
}

/**
 * Non-blocking floating Material 3 banner shown inside the live VM viewport when the
 * display watchdog triggers mid-boot (e.g., Windows 7 Welcome -> DWM black screen or
 * SnapQGE fallback). Lets users retry, switch display modes, or export diagnostics
 * without pausing or obscuring the guest framebuffer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatchdogRecoveryBanner(
    visible: Boolean,
    title: String,
    reasonSummary: String,
    currentMode: LiveDisplayPathMode,
    diagHint: String? = null,
    onRetryAuto3d: () -> Unit,
    onSwitchSafe2d: () -> Unit,
    onSwitchVnc: () -> Unit,
    onExportDiag: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, tokens.secondaryAccent.copy(alpha = 0.65f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("watchdog_recovery_banner")
        ) {
            Column(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = "Display watchdog alert",
                        tint = tokens.secondaryAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = reasonSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("watchdog_banner_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss watchdog banner",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (!diagHint.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f))
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = diagHint,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = tokens.primaryAccent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalButton(
                        onClick = onRetryAuto3d,
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("watchdog_banner_retry_3d_button")
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Retry 3D", maxLines = 1, softWrap = false)
                    }
                    if (currentMode != LiveDisplayPathMode.MEMFD_2D_SAFE) {
                        OutlinedButton(
                            onClick = onSwitchSafe2d,
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("watchdog_banner_switch_2d_button")
                        ) {
                            Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("2D Safe", maxLines = 1, softWrap = false)
                        }
                    }
                    if (currentMode != LiveDisplayPathMode.VNC_FALLBACK) {
                        OutlinedButton(
                            onClick = onSwitchVnc,
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("watchdog_banner_switch_vnc_button")
                        ) {
                            Text("VNC", maxLines = 1, softWrap = false)
                        }
                    }
                    OutlinedButton(
                        onClick = onExportDiag,
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("watchdog_banner_export_diag_button")
                    ) {
                        Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Export Diag", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/**
 * Dedicated per-VM Quick Fix & Quirk Reset panel showing real persisted Auto-Heal quirks,
 * individual quirk clear controls, display-path launch override toggles, and one-tap
 * sanitized D3D9/QGE diagnostic export.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VmQuickFixAndQuirkPanel(
    vmName: String,
    tunerConfig: VmRuntimeTunerConfig,
    onClearAhbQuirk: () -> Unit,
    onClearVncQuirk: () -> Unit,
    onResetAllQuirks: () -> Unit,
    onSelectDisplayMode: (LiveDisplayPathMode) -> Unit,
    onExportDiagBundle: () -> Unit,
    onCopyDiagSummary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    var statusNotice by remember(vmName) { mutableStateOf<String?>(null) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = tokens.nestedPanelShape(),
        tonalElevation = 2.dp,
        border = BorderStroke(
            width = 1.dp,
            color = if (tunerConfig.hasActiveAutoHealQuirk) {
                tokens.secondaryAccent.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("vm_quick_fix_quirk_panel")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Healing,
                    contentDescription = "Quick Fix and Quirk Reset",
                    tint = if (tunerConfig.hasActiveAutoHealQuirk) tokens.secondaryAccent else tokens.primaryAccent,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quick Fix & Quirk Reset",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Effective launch path: ${tunerConfig.effectiveLaunchDisplayPath().label} • ${tunerConfig.refreshRateHz} Hz",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            if (tunerConfig.autoHealAhbFallback) {
                QuirkStatusRow(
                    title = "AHB 3D fallback quirk active",
                    reason = tunerConfig.autoHealAhbReason ?: "Persisted after a previous display watchdog fallback",
                    buttonLabel = "Clear AHB",
                    buttonTag = "quick_fix_clear_ahb_quirk_button",
                    onClear = {
                        onClearAhbQuirk()
                        statusNotice = "Cleared AHB fallback quirk for $vmName."
                    }
                )
            }

            if (tunerConfig.autoHealVncFallback) {
                QuirkStatusRow(
                    title = "VNC fallback quirk active",
                    reason = tunerConfig.autoHealVncReason ?: "Persisted after a previous SnapQGE timeout or fallback",
                    buttonLabel = "Clear VNC",
                    buttonTag = "quick_fix_clear_vnc_quirk_button",
                    onClear = {
                        onClearVncQuirk()
                        statusNotice = "Cleared VNC fallback quirk for $vmName."
                    }
                )
            }

            if (!tunerConfig.hasActiveAutoHealQuirk) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = tokens.primaryAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "No saved Auto-Heal quirks for $vmName.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        onResetAllQuirks()
                        statusNotice = "Reset all quirks and restored Auto 3D-AHB -> 2D-memfd."
                    },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_fix_reset_all_quirks_button")
                ) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reset All Quirks", maxLines = 1, softWrap = false)
                }

                val isSafe2d = tunerConfig.displayPathMode == LiveDisplayPathMode.MEMFD_2D_SAFE
                OutlinedButton(
                    onClick = {
                        val next = if (isSafe2d) {
                            LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
                        } else {
                            LiveDisplayPathMode.MEMFD_2D_SAFE
                        }
                        onSelectDisplayMode(next)
                        statusNotice = "Next launch path set to ${next.label}."
                    },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (isSafe2d) tokens.primaryAccent else MaterialTheme.colorScheme.onSurface
                    ),
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_fix_toggle_2d_safe_button")
                ) {
                    Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isSafe2d) "Switch to Auto 3D-AHB" else "Boot 2D-memfd Safe",
                        maxLines = 1,
                        softWrap = false
                    )
                }

                OutlinedButton(
                    onClick = {
                        onExportDiagBundle()
                        statusNotice = "Prepared sanitized D3D9/QGE diagnostic bundle."
                    },
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_fix_export_diag_button")
                ) {
                    Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Export D3D9/QGE", maxLines = 1, softWrap = false)
                }

                OutlinedButton(
                    onClick = {
                        onCopyDiagSummary()
                        statusNotice = "Copied parsed D3D9/QGE summary to clipboard."
                    },
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_fix_copy_diag_button")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy Summary", maxLines = 1, softWrap = false)
                }
            }

            if (statusNotice != null) {
                Text(
                    text = statusNotice.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.primaryAccent,
                    modifier = Modifier.testTag("quick_fix_status_notice")
                )
            }
        }
    }
}

@Composable
private fun QuirkStatusRow(
    title: String,
    reason: String,
    buttonLabel: String,
    buttonTag: String,
    onClear: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(tokens.secondaryAccent.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = reason,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(
            onClick = onClear,
            shape = tokens.buttonShape(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag(buttonTag)
        ) {
            Text(buttonLabel, maxLines = 1, softWrap = false)
        }
    }
}
