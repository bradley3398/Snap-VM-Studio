package com.ruralerides.snapvm.ui.components

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeveloperMode
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfileEngine
import java.util.Locale

private fun Context.findHostActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * Reusable Play-Policy-compliant Resource Focus / Turbo Boost & Universal Device Profile card.
 * Wires live Android ADPF, Sustained Performance, GameState, Thermal Headroom,
 * internal cache reclamation, and one-tap deep links to Android system Focus settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapResourceFocusCard(
    modifier: Modifier = Modifier,
    onPauseIdleEngines: (() -> Int)? = null,
    onReclaimCaches: (() -> Long)? = null
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val focusState by SnapResourceFocusEngine.state.collectAsState()
    val deviceReport = remember(context) { UniversalDeviceProfileEngine.inspect(context) }
    val checklist = remember { SnapResourceFocusEngine.getBackgroundFocusChecklist() }
    var showAdbGuide by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf(false) }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("resource_focus_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(
            width = 1.dp,
            color = if (focusState.isBoostActive) secondary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = "Resource Focus",
                        tint = if (focusState.isBoostActive) secondary else primary
                    )
                    Column {
                        Text(
                            text = "Resource Focus & Universal Profile",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = focusState.statusSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Universal Device Profile telemetry pills
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Memory,
                            contentDescription = "Device Tier",
                            tint = primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = deviceReport.hardwareSummaryLine,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = deviceReport.capabilityBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusBadge("Tier: ${deviceReport.tier.name}", primary)
                        StatusBadge("ABI: ${deviceReport.abiRoute.abi}", secondary)
                        StatusBadge("QEMU Cap: ${deviceReport.recommendedQemuRamMb} MB", primary)
                        StatusBadge("TB: ${deviceReport.recommendedTbSizeMb} MB", primary)
                        StatusBadge(
                            "Thermal: ${focusState.thermalLevel.label}" +
                                if (!focusState.thermalHeadroom.isNaN()) {
                                    " (${String.format(Locale.US, "%.2f", focusState.thermalHeadroom)})"
                                } else "",
                            if (focusState.thermalLevel.shouldReduceEffects) Color(0xFFF59E0B) else secondary
                        )
                    }
                }
            }

            // Active platform hints readout
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusBadge(
                    label = if (focusState.adpfSessionActive) "ADPF Hint: ON" else "ADPF Hint: Ready",
                    accent = if (focusState.adpfSessionActive) secondary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                StatusBadge(
                    label = if (focusState.sustainedPerformanceActive) "Sustained Perf: ON" else "Sustained Perf: Auto",
                    accent = if (focusState.sustainedPerformanceActive) secondary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                StatusBadge(
                    label = if (focusState.gameStateActive) "GameState: Uninterruptible" else "GameState: Idle",
                    accent = if (focusState.gameStateActive) secondary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = {
                    if (focusState.isBoostActive) {
                        SnapResourceFocusEngine.releaseFocus(context, activity)
                    } else {
                        SnapResourceFocusEngine.engageFocus(
                            context = context,
                            activity = activity,
                            reclaimInternalCaches = onReclaimCaches,
                            pauseIdleEngines = onPauseIdleEngines
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("resource_focus_toggle_btn"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (focusState.isBoostActive) Color(0xFF334155) else primary
                )
            ) {
                Icon(
                    imageVector = if (focusState.isBoostActive) Icons.Default.CheckCircle else Icons.Default.Speed,
                    contentDescription = if (focusState.isBoostActive) "Release Resource Focus" else "Engage Resource Focus",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (focusState.isBoostActive) "Release Resource Focus" else "Engage Resource Focus (ADPF + Thermal)",
                    fontWeight = FontWeight.Bold
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            Text(
                text = "Background Focus Checklist (Play-Policy Compliant)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            checklist.forEach { item ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { SnapResourceFocusEngine.openFocusSetting(context, item) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("focus_checklist_${item.id}_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInNew,
                                contentDescription = item.actionLabel,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Open", fontSize = 12.sp)
                        }
                    }
                }
            }

            val phantomStatus = remember { SnapResourceFocusEngine.probePhantomProcessStatus() }
            val phantomAccent = when {
                phantomStatus.isCritical -> Color(0xFFEF4444)
                phantomStatus.isWarning -> Color(0xFFF59E0B)
                else -> Color(0xFF22C55E)
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = phantomAccent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, phantomAccent.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("phantom_process_monitor_card")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Phantom Process Monitor",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = phantomAccent
                        )
                        Text(
                            text = "${phantomStatus.activeChildCount} / ${phantomStatus.limit}",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = phantomAccent
                        )
                    }
                    Text(
                        text = phantomStatus.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (phantomStatus.topProcessNames.isNotEmpty()) {
                        Text(
                            text = "Active: ${phantomStatus.topProcessNames.joinToString(", ")}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (phantomStatus.isWarning || phantomStatus.isCritical) {
                        TextButton(
                            onClick = { showAdbGuide = true },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("phantom_mitigation_guide_btn")
                        ) {
                            Text("View One-Tap Wireless Debugging Mitigation Guide")
                        }
                    }
                }
            }

            TextButton(
                onClick = { showAdbGuide = !showAdbGuide },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("toggle_adb_shizuku_guide_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.DeveloperMode,
                    contentDescription = "Advanced ADB and Shizuku Helper",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (showAdbGuide) "Hide Advanced ADB / Shizuku Helper" else "Advanced ADB / Shizuku Helper (Optional, No Root)")
            }

            AnimatedVisibility(visible = showAdbGuide) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF0A0F16),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = SnapResourceFocusEngine.ADVANCED_ADB_SHIZUKU_GUIDE,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 16.sp
                        )
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("SnapVM ADB Guide", SnapResourceFocusEngine.ADVANCED_ADB_SHIZUKU_GUIDE))
                                copiedNotice = true
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("copy_adb_guide_btn")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy ADB Commands", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (copiedNotice) "Copied Commands" else "Copy Commands")
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Thermostat,
                    contentDescription = "Real Platform APIs",
                    tint = secondary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Uses real Android ADPF, GameState & thermal APIs — zero fake RAM boosters or silent task killing.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(label: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
