package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.QmpLiveInspectorSnapshot
import com.ruralerides.snapvm.engine.QmpSnapshotDiffEngine
import kotlin.math.roundToInt

/**
 * Live QEMU Monitor Protocol (QMP) Hotplug, Memory Balloon, Block Chain & Snapshot Diff Modal Sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QmpHotplugAndSnapshotDiffSheet(
    vm: VirtualMachineEntity?,
    inspector: QmpLiveInspectorSnapshot?,
    snapshots: List<VmSnapshotEntity>,
    onDismiss: () -> Unit,
    onRefreshInspector: () -> Unit,
    onSwapCdromIso: () -> Unit,
    onEjectCdrom: () -> Unit,
    onPlugUsbImage: () -> Unit,
    onUnplugUsb: () -> Unit,
    onToggleNicLink: (Boolean) -> Unit,
    onApplyBalloonMb: (Int) -> Unit,
    onSaveSnapshot: (String) -> Unit,
    onLoadSnapshot: (VmSnapshotEntity) -> Unit,
    onDeleteSnapshot: (VmSnapshotEntity) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val maxRam = (vm?.ramLimitMb ?: 2048).coerceAtLeast(512)
    var balloonTargetMb by remember(inspector?.balloonActualMb, maxRam) {
        mutableFloatStateOf((inspector?.balloonActualMb ?: maxRam).toFloat().coerceIn(256f, maxRam.toFloat()))
    }
    var nicLinkUp by remember { mutableStateOf(vm?.ethernetEnabled ?: true) }
    var leftSnap by remember(snapshots) { mutableStateOf(snapshots.getOrNull(1)) }
    var rightSnap by remember(snapshots) { mutableStateOf(snapshots.firstOrNull()) }
    var leftMenuExpanded by remember { mutableStateOf(false) }
    var rightMenuExpanded by remember { mutableStateOf(false) }

    val diffReport = remember(leftSnap, rightSnap, vm, inspector) {
        QmpSnapshotDiffEngine.compareVmSnapshots(leftSnap, rightSnap, vm, inspector)
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "QMP Hotplug & Snapshot Deck",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = buildString {
                            append("Status: ${inspector?.status ?: "stopped"}")
                            append(" • QEMU ${inspector?.qemuVersion ?: "ready"}")
                            if (inspector?.kvmEnabled == true) append(" • KVM")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRefreshInspector,
                    modifier = Modifier.testTag("qmp_deck_refresh_button")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh QMP state")
                }
            }

            // Live CD-ROM & USB Hotplug Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Live Media & Device Hotplug",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onSwapCdromIso,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("qmp_swap_iso_button")
                        ) {
                            Icon(Icons.Filled.Album, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Swap ISO")
                        }
                        OutlinedButton(
                            onClick = onEjectCdrom,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("qmp_eject_iso_button")
                        ) {
                            Text("Eject")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onPlugUsbImage,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("qmp_plug_usb_button")
                        ) {
                            Icon(Icons.Filled.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Plug USB Img")
                        }
                        OutlinedButton(
                            onClick = onUnplugUsb,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("qmp_unplug_usb_button")
                        ) {
                            Text("Unplug")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Dns, contentDescription = null, tint = scheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Guest NIC Link (net0)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (nicLinkUp) "Virtual cable connected" else "Link unplugged via QMP",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = nicLinkUp,
                            onCheckedChange = {
                                nicLinkUp = it
                                onToggleNicLink(it)
                            },
                            modifier = Modifier.testTag("qmp_nic_link_switch")
                        )
                    }
                }
            }

            // VirtIO Memory Balloon & vCPU Threads
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f))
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Memory, contentDescription = null, tint = scheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("VirtIO Memory Balloon", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            text = "${balloonTargetMb.roundToInt()} / $maxRam MB",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.primary
                        )
                    }
                    Slider(
                        value = balloonTargetMb,
                        onValueChange = { balloonTargetMb = it },
                        valueRange = 256f..maxRam.toFloat().coerceAtLeast(512f),
                        modifier = Modifier.testTag("qmp_balloon_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "vCPU Threads: ${inspector?.cpuThreads?.size ?: (vm?.cpuCores ?: 0)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { onApplyBalloonMb(balloonTargetMb.roundToInt()) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("qmp_apply_balloon_button")
                        ) {
                            Text("Apply Balloon")
                        }
                    }
                }
            }

            // QCOW2 Snapshot Diff & Actions
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f))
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CompareArrows, contentDescription = null, tint = scheme.secondary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Snapshot Diff & Backing Chain", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(
                            onClick = { onSaveSnapshot("snap_${System.currentTimeMillis() / 1000}") },
                            modifier = Modifier.testTag("qmp_quick_save_snapshot_button")
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { leftMenuExpanded = true },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("qmp_diff_left_picker")
                        ) {
                            Text(leftSnap?.tag ?: "Baseline", maxLines = 1)
                            DropdownMenu(expanded = leftMenuExpanded, onDismissRequest = { leftMenuExpanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("Baseline") },
                                    onClick = { leftSnap = null; leftMenuExpanded = false }
                                )
                                snapshots.forEach { snap ->
                                    DropdownMenuItem(
                                        text = { Text(snap.tag) },
                                        onClick = { leftSnap = snap; leftMenuExpanded = false }
                                    )
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = { rightMenuExpanded = true },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("qmp_diff_right_picker")
                        ) {
                            Text(rightSnap?.tag ?: "Live State", maxLines = 1)
                            DropdownMenu(expanded = rightMenuExpanded, onDismissRequest = { rightMenuExpanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("Live State") },
                                    onClick = { rightSnap = null; rightMenuExpanded = false }
                                )
                                snapshots.forEach { snap ->
                                    DropdownMenuItem(
                                        text = { Text(snap.tag) },
                                        onClick = { rightSnap = snap; rightMenuExpanded = false }
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = diffReport.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                    diffReport.fieldDeltas.forEach { delta ->
                        HorizontalDivider(color = scheme.outline.copy(alpha = 0.2f))
                        Text(
                            text = "${delta.fieldName}: ${delta.leftValue}  ->  ${delta.rightValue}",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    diffReport.blockDeviceSummaries.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.primary
                        )
                    }

                    if (snapshots.isNotEmpty()) {
                        HorizontalDivider(color = scheme.outline.copy(alpha = 0.25f))
                        snapshots.take(4).forEach { snap ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(snap.tag, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    if (snap.description.isNotBlank()) {
                                        Text(snap.description, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
                                    }
                                }
                                IconButton(
                                    onClick = { onLoadSnapshot(snap) },
                                    modifier = Modifier.testTag("qmp_restore_snap_${snap.id}")
                                ) {
                                    Icon(Icons.Filled.Restore, contentDescription = "Restore ${snap.tag}")
                                }
                                IconButton(
                                    onClick = { onDeleteSnapshot(snap) },
                                    modifier = Modifier.testTag("qmp_delete_snap_${snap.id}")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete ${snap.tag}")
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
