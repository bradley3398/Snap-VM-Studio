package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.DiskImageInfo
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.viewmodel.DiskOperationProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DisksAndSnapshotsScreen(
    virtualMachines: List<VirtualMachineEntity>,
    snapshots: List<VmSnapshotEntity>,
    createdLocalDisks: List<DiskImageInfo>,
    inspectedSafDisks: List<DiskImageInfo>,
    diskTargetDirectoryName: String,
    onPickDiskTargetDirectoryClick: () -> Unit,
    onResetDiskTargetDirectoryClick: () -> Unit,
    onCreateVirtualDisk: (
        name: String,
        format: String,
        sizeGb: Int,
        clusterSizeKb: Int,
        preallocation: String,
        lazyRefcounts: Boolean,
        encryptedLuks: Boolean,
        luksPassphrase: String
    ) -> Unit,
    onDeleteLocalDisk: (String) -> Unit,
    onResizeLocalDisk: (String, Int) -> Unit,
    onConvertLocalDisk: (String, String) -> Unit,
    onCheckLocalDisk: (String) -> Unit,
    onCompactLocalDisk: (String) -> Unit = {},
    onRepairLocalDisk: (String) -> Unit = {},
    onLinkedCloneLocalDisk: (String) -> Unit = {},
    diskOperationProgress: DiskOperationProgress = DiskOperationProgress(),
    onCancelDiskOperation: () -> Unit = {},
    onDismissDiskOperation: () -> Unit = {},
    onInspectSafDiskClick: () -> Unit,
    onHotSwapIsoClick: () -> Unit,
    onCreateSnapshot: (vmId: Int, tag: String, description: String) -> Unit,
    onRestoreSnapshot: (VmSnapshotEntity) -> Unit,
    onDeleteSnapshot: (VmSnapshotEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var diskName by remember { mutableStateOf("guest_root_disk") }
    var diskFormat by remember { mutableStateOf("qcow2") }
    var diskSizeGbSlider by remember { mutableFloatStateOf(32f) }
    var clusterSizeKb by remember { mutableIntStateOf(128) }
    var preallocation by remember { mutableStateOf("off") }
    var lazyRefcounts by remember { mutableStateOf(true) }
    var encryptLuks by remember { mutableStateOf(false) }
    var luksPassphrase by remember { mutableStateOf("") }

    var selectedVmIdForSnap by remember(virtualMachines) {
        mutableIntStateOf(virtualMachines.firstOrNull()?.id ?: -1)
    }
    var snapshotTag by remember { mutableStateOf("clean_boot") }
    var snapshotDesc by remember { mutableStateOf("Baseline state before kernel/driver update") }
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    val tokens = LocalSnapVmThemeTokens.current

    Column(modifier = modifier.fillMaxSize()) {
        if (diskOperationProgress.isRunning || diskOperationProgress.isCompleted || diskOperationProgress.isError) {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                DiskOperationStatusBarCard(
                    progress = diskOperationProgress,
                    onCancel = onCancelDiskOperation,
                    onDismiss = onDismissDiskOperation
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("disks_snapshots_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
        // Section 1: Built-in Disk Image Creation Tool with SAF Directory Picker
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens, isHighlighted = true)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Disk Image Creation Tool (qemu-img)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Pick any output directory and generate .qcow2, .raw, .img, .vmdk, .vhdx, .vhd, or .vdi virtual disks",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Target Directory Picker Row
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Output Directory for Created Disk Images",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = diskTargetDirectoryName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onPickDiskTargetDirectoryClick,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1.25f).testTag("pick_disk_directory_button")
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pick Directory (SAF)", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onResetDiskTargetDirectoryClick,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Internal Dir", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }

                // Quick Size & OS Disk Presets
                Text(
                    text = "Quick OS Disk Size Presets:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        Triple("Alpine 8GB", "alpine_root", 8f),
                        Triple("Ubuntu 32GB", "ubuntu_arm64_root", 32f),
                        Triple("Windows 11 64GB", "win11_arm64_system", 64f),
                        Triple("Data 128GB", "workspace_nvme", 128f)
                    ).forEach { (label, presetName, sizeF) ->
                        FilterChip(
                            selected = diskSizeGbSlider.roundToInt() == sizeF.roundToInt() && diskName == presetName,
                            onClick = {
                                diskName = presetName
                                diskSizeGbSlider = sizeF
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                OutlinedTextField(
                    value = diskName,
                    onValueChange = { diskName = it },
                    label = { Text("Virtual Disk Filename") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_new_disk_name")
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Disk Container Format:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("qcow2", "raw", "img", "vmdk", "vhdx", "vhd", "vdi").forEach { fmt ->
                            FilterChip(
                                selected = diskFormat == fmt,
                                onClick = { diskFormat = fmt },
                                label = { Text(".${fmt.lowercase()}") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.testTag("disk_format_chip_$fmt")
                            )
                        }
                    }
                }

                if (diskFormat == "qcow2") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Cluster Size",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(64 to "64K", 128 to "128K (Fast)", 1024 to "1M (Turbo)").forEach { (kb, label) ->
                                FilterChip(
                                    selected = clusterSizeKb == kb,
                                    onClick = { clusterSizeKb = kb },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Preallocation",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf("off", "metadata", "falloc").forEach { mode ->
                                FilterChip(
                                    selected = preallocation == mode,
                                    onClick = { preallocation = mode },
                                    label = { Text(mode, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Lazy Refcounts (lazy_refcounts=on for faster writes)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = lazyRefcounts,
                            onCheckedChange = { lazyRefcounts = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.secondary)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Encrypt Disk (AES-256 LUKS)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Uses qemu-img encrypt.format=luks; prompts passphrase/Biometric at VM boot",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = encryptLuks,
                            onCheckedChange = { encryptLuks = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.testTag("toggle_encrypt_luks_disk")
                        )
                    }

                    if (encryptLuks) {
                        OutlinedTextField(
                            value = luksPassphrase,
                            onValueChange = { luksPassphrase = it },
                            label = { Text("AES-256 LUKS Passphrase") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_luks_passphrase")
                        )
                    }
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Virtual Capacity (GB)", style = MaterialTheme.typography.labelMedium)
                        Text(
                            "${diskSizeGbSlider.roundToInt()} GB",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = diskSizeGbSlider,
                        onValueChange = { diskSizeGbSlider = it },
                        valueRange = 1f..256f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.secondary,
                            activeTrackColor = MaterialTheme.colorScheme.secondary
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onCreateVirtualDisk(
                                diskName,
                                diskFormat,
                                diskSizeGbSlider.roundToInt(),
                                clusterSizeKb,
                                preallocation,
                                lazyRefcounts,
                                encryptLuks && diskFormat == "qcow2",
                                luksPassphrase
                            )
                        },
                        enabled = !encryptLuks || diskFormat != "qcow2" || luksPassphrase.isNotBlank(),
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1.25f)
                            .testTag("create_virtual_disk_button")
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Create .${diskFormat} Disk",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    OutlinedButton(
                        onClick = onInspectSafDiskClick,
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("inspect_saf_disk_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Inspect SAF File", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }

                OutlinedButton(
                    onClick = onHotSwapIsoClick,
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("disk_tab_hotswap_iso_button")
                ) {
                    Icon(Icons.Default.Album, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Hot-Swap Active VM CD-ROM ISO via QMP", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
            }
        }

        // Section 2: Created & Inspected Disk Images List
        if (createdLocalDisks.isNotEmpty() || inspectedSafDisks.isNotEmpty()) {
            item {
                Text(
                    text = "CREATED & INSPECTED VIRTUAL DISKS",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }

            items(createdLocalDisks, key = { it.uriOrPath }) { info ->
                DiskInfoRowCard(
                    info = info,
                    isDeletable = true,
                    isBusy = diskOperationProgress.isRunning,
                    onResizePlus8Gb = { onResizeLocalDisk(info.uriOrPath, 8) },
                    onConvertToFormat = { targetFmt -> onConvertLocalDisk(info.uriOrPath, targetFmt) },
                    onCheckIntegrity = { onCheckLocalDisk(info.uriOrPath) },
                    onCompactQcow2 = { onCompactLocalDisk(info.uriOrPath) },
                    onRepairQcow2 = { onRepairLocalDisk(info.uriOrPath) },
                    onLinkedCloneQcow2 = { onLinkedCloneLocalDisk(info.uriOrPath) },
                    onDelete = { onDeleteLocalDisk(info.uriOrPath) }
                )
            }

            items(inspectedSafDisks, key = { it.uriOrPath }) { info ->
                DiskInfoRowCard(
                    info = info,
                    isDeletable = false,
                    isBusy = false,
                    onResizePlus8Gb = {},
                    onConvertToFormat = {},
                    onCheckIntegrity = {},
                    onCompactQcow2 = {},
                    onRepairQcow2 = {},
                    onLinkedCloneQcow2 = {},
                    onDelete = {}
                )
            }
        }

        // Section 3: VM Snapshot Manager (QMP savevm / loadvm / delvm)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.BookmarkAdd,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "VM Snapshot Manager (QMP savevm / loadvm)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Create, restore, and delete QCOW2 live snapshots via QMP socket",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (virtualMachines.isEmpty()) {
                    Text(
                        text = "Create a virtual machine with a .qcow2 disk image first to manage snapshots.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        virtualMachines.forEach { vm ->
                            FilterChip(
                                selected = selectedVmIdForSnap == vm.id,
                                onClick = { selectedVmIdForSnap = vm.id },
                                label = { Text(vm.name, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = snapshotTag,
                        onValueChange = { snapshotTag = it },
                        label = { Text("Snapshot Tag (e.g. clean_boot)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_snapshot_tag")
                    )

                    OutlinedTextField(
                        value = snapshotDesc,
                        onValueChange = { snapshotDesc = it },
                        label = { Text("Description") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            val targetId = if (selectedVmIdForSnap != -1) selectedVmIdForSnap else virtualMachines.first().id
                            onCreateSnapshot(targetId, snapshotTag, snapshotDesc)
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_snapshot_button")
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Create Snapshot (QMP savevm)", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (snapshots.isNotEmpty()) {
            item {
                Text(
                    text = "SAVED VM SNAPSHOTS (${snapshots.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Bold
                )
            }

            items(snapshots, key = { it.id }) { snap ->
                val vmName = virtualMachines.firstOrNull { it.id == snap.vmId }?.name ?: "VM #${snap.vmId}"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .snapVmCardChrome(tokens)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${snap.tag} ($vmName)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = snap.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = dateFormat.format(Date(snap.createdAt)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = { onRestoreSnapshot(snap) },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.testTag("restore_snapshot_${snap.id}")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = "Restore", modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("loadvm", style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(
                            onClick = { onDeleteSnapshot(snap) },
                            modifier = Modifier.testTag("delete_snapshot_${snap.id}")
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete Snapshot", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
fun DiskOperationStatusBarCard(
    progress: DiskOperationProgress,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when {
        progress.isError -> MaterialTheme.colorScheme.error
        progress.isCompleted -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                when {
                    progress.isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                    progress.isCompleted -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                }
            )
            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
            .padding(12.dp)
            .testTag("disk_conversion_status_bar"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    imageVector = when {
                        progress.isError -> Icons.Default.ErrorOutline
                        progress.isCompleted -> Icons.Default.CheckCircle
                        else -> Icons.Default.Transform
                    },
                    contentDescription = "Disk Conversion Status",
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = progress.operationTitle.ifBlank { "Disk Operation" },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (progress.sourceName.isNotBlank()) {
                        Text(
                            text = "${progress.sourceName} -> .${progress.targetFormat.ifBlank { "RAW" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (progress.isRunning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${progress.progressPercent}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.testTag("disk_conversion_percent_text")
                    )
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("disk_conversion_cancel_button")
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("disk_conversion_dismiss_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss disk conversion status", modifier = Modifier.size(18.dp))
                }
            }
        }

        if (progress.isRunning) {
            if (progress.progressPercent > 0) {
                LinearProgressIndicator(
                    progress = { (progress.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .testTag("disk_conversion_progress_bar")
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .testTag("disk_conversion_progress_bar")
                )
            }
        }

        if (progress.detailMessage.isNotBlank()) {
            Text(
                text = progress.detailMessage,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiskInfoRowCard(
    info: DiskImageInfo,
    isDeletable: Boolean,
    isBusy: Boolean,
    onResizePlus8Gb: () -> Unit,
    onConvertToFormat: (String) -> Unit,
    onCheckIntegrity: () -> Unit,
    onCompactQcow2: () -> Unit,
    onRepairQcow2: () -> Unit,
    onLinkedCloneQcow2: () -> Unit,
    onDelete: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val isVectrasCvbiImport = info.uriOrPath.contains("cvbi_imports", ignoreCase = true)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = info.detectedFormat,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (isVectrasCvbiImport) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.secondaryContainer)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Vectras .cvbi",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Text(
                        text = info.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = info.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "Path: ${info.uriOrPath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Header Magic: [${info.headerMagicHex}]",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isDeletable) {
                IconButton(onClick = onDelete, enabled = !isBusy) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete Disk", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (isDeletable) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onResizePlus8Gb,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("resize_disk_${info.displayName}")
                ) {
                    Text("+8GB Resize", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { onConvertToFormat("raw") },
                    enabled = !isBusy,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("convert_disk_raw_${info.displayName}")
                ) {
                    Text("Convert -> .RAW", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { onConvertToFormat("img") },
                    enabled = !isBusy,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("convert_disk_img_${info.displayName}")
                ) {
                    Text("Convert -> .IMG", style = MaterialTheme.typography.labelSmall)
                }
                if (!info.detectedFormat.equals("QCOW2", ignoreCase = true) &&
                    !info.displayName.endsWith(".qcow2", ignoreCase = true)
                ) {
                    OutlinedButton(
                        onClick = { onConvertToFormat("qcow2") },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("convert_disk_qcow2_${info.displayName}")
                    ) {
                        Text("Convert -> .QCOW2", style = MaterialTheme.typography.labelSmall)
                    }
                }
                OutlinedButton(
                    onClick = onCheckIntegrity,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("check_disk_${info.displayName}")
                ) {
                    Text("qemu-img check", style = MaterialTheme.typography.labelSmall)
                }
                if (info.detectedFormat.equals("QCOW2", ignoreCase = true) ||
                    info.displayName.endsWith(".qcow2", ignoreCase = true)
                ) {
                    OutlinedButton(
                        onClick = onLinkedCloneQcow2,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("linked_clone_disk_${info.displayName}")
                    ) {
                        Text("Linked Clone (Instant)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                    OutlinedButton(
                        onClick = onCompactQcow2,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("compact_disk_${info.displayName}")
                    ) {
                        Text("Compact QCOW2", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                    OutlinedButton(
                        onClick = onRepairQcow2,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("repair_disk_${info.displayName}")
                    ) {
                        Text("Repair QCOW2", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
