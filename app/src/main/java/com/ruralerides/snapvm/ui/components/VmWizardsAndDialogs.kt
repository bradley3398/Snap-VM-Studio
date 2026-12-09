package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.LinuxCloudInitConfig
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.WindowsUnattendedConfig
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmSwitchColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WindowsUnattendedWizardDialog(
    architecture: String,
    onGenerate: (WindowsUnattendedConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var username by remember { mutableStateOf("SnapUser") }
    var password by remember { mutableStateOf("") }
    var bypassOobe by remember { mutableStateOf(true) }
    var bypassTpmRamSecureBoot by remember { mutableStateOf(true) }
    var autoLoadVirtio by remember { mutableStateOf(true) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .testTag("windows_unattended_wizard_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Quick Unattended Windows Setup",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Builds autounattend.xml ISO (${if (architecture == QemuCommandBuilder.ARCH_AARCH64) "ARM64" else "AMD64"}) & mounts on first boot",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close wizard")
                    }
                }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Local Windows Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("unattend_username_input")
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (optional — leave blank for auto-logon)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("unattend_password_input")
                )

                WizardSwitchRow(
                    title = "Bypass Microsoft Account (OOBE / BypassNRO)",
                    subtitle = "Skips online login requirement and sets up a local Administrator",
                    checked = bypassOobe,
                    onCheckedChange = { bypassOobe = it },
                    testTag = "unattend_bypass_oobe"
                )
                WizardSwitchRow(
                    title = "Bypass TPM 2.0 / RAM / SecureBoot Checks",
                    subtitle = "Injects Windows Setup LabConfig registry bypass keys",
                    checked = bypassTpmRamSecureBoot,
                    onCheckedChange = { bypassTpmRamSecureBoot = it },
                    testTag = "unattend_bypass_tpm"
                )
                WizardSwitchRow(
                    title = "Auto-Load VirtIO Storage & Network Drivers",
                    subtitle = "Pre-loads viostor, vioscsi, and NetKVM during WinPE stage",
                    checked = autoLoadVirtio,
                    onCheckedChange = { autoLoadVirtio = it },
                    testTag = "unattend_autoload_virtio"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    OutlinedButton(onClick = onDismiss, shape = tokens.buttonShape()) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            onGenerate(
                                WindowsUnattendedConfig(
                                    username = username,
                                    password = password,
                                    architecture = architecture,
                                    bypassMicrosoftAccountOobe = bypassOobe,
                                    bypassTpmRamSecureBoot = bypassTpmRamSecureBoot,
                                    autoLoadVirtioDrivers = autoLoadVirtio
                                )
                            )
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("generate_unattend_iso_btn")
                    ) {
                        Text("Generate & Attach ISO", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
fun LinuxCloudInitWizardDialog(
    onGenerate: (LinuxCloudInitConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var username by remember { mutableStateOf("snapvm") }
    var password by remember { mutableStateOf("snapvm") }
    var hostname by remember { mutableStateOf("snapvm-linux") }
    var sshKey by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .testTag("linux_cloudinit_wizard_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Quick Linux Cloud-Init (cidata ISO)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Packages user-data + meta-data into CIDATA ISO for Ubuntu/Debian/Alpine cloud images",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close wizard")
                    }
                }

                OutlinedTextField(
                    value = hostname,
                    onValueChange = { hostname = it },
                    label = { Text("Linux Hostname") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("cloudinit_hostname_input")
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (sudoer)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("cloudinit_username_input")
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Login Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("cloudinit_password_input")
                )
                OutlinedTextField(
                    value = sshKey,
                    onValueChange = { sshKey = it },
                    label = { Text("Optional SSH Public Key (ssh-ed25519 / ssh-rsa)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("cloudinit_ssh_key_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    OutlinedButton(onClick = onDismiss, shape = tokens.buttonShape()) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            onGenerate(
                                LinuxCloudInitConfig(
                                    username = username,
                                    password = password,
                                    sshPublicKey = sshKey,
                                    hostname = hostname
                                )
                            )
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("generate_cloudinit_iso_btn")
                    ) {
                        Text("Build & Attach cidata ISO", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
fun LuksPassphrasePromptDialog(
    vmName: String,
    biometricAvailable: Boolean,
    onUnlockWithBiometric: ((passphrase: String) -> Unit) -> Unit,
    onSubmitPassphrase: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var passphrase by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth().testTag("luks_passphrase_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Encrypted QCOW2 Unlock", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(vmName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("AES-256 LUKS Disk Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("luks_passphrase_input")
                )

                if (biometricAvailable) {
                    OutlinedButton(
                        onClick = {
                            onUnlockWithBiometric { recovered ->
                                passphrase = recovered
                                onSubmitPassphrase(recovered)
                            }
                        },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.fillMaxWidth().testTag("luks_biometric_unlock_btn")
                    ) {
                        Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Unlock Saved Key with Biometrics", maxLines = 1, softWrap = false)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    OutlinedButton(onClick = onDismiss, shape = tokens.buttonShape()) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onSubmitPassphrase(passphrase) },
                        enabled = passphrase.isNotBlank(),
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("luks_unlock_launch_btn")
                    ) {
                        Text("Decrypt & Boot", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
fun ExportSnapVmPackageDialog(
    vm: VirtualMachineEntity,
    onExportToDownloads: (includeDisk: Boolean) -> Unit,
    onPickSafDestination: (includeDisk: Boolean) -> Unit,
    onExportUtmToDownloads: ((includeDisk: Boolean) -> Unit)? = null,
    onExportUtmPickSaf: ((includeDisk: Boolean) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var includeDisk by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().testTag("export_snapvm_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Archive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Export VM Bundle", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(vm.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Text(
                    text = "Exports complete hardware config (vm_config.json / NVRAM vars.fd) or a macOS/iOS UTM (.utm.zip) bundle with config.plist.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                WizardSwitchRow(
                    title = "Include Virtual Disk Image",
                    subtitle = "Bundles ${vm.primaryImageName.ifBlank { "disk" }} inside the archive (may take time for large GB disks)",
                    checked = includeDisk,
                    onCheckedChange = { includeDisk = it },
                    testTag = "export_include_disk_switch"
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onExportToDownloads(includeDisk) },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("export_to_downloads_btn")
                    ) {
                        Text("Save .snapvm to Download/SnapVM_Exports", maxLines = 1, softWrap = false)
                    }
                    if (onExportUtmToDownloads != null) {
                        FilledTonalButton(
                            onClick = { onExportUtmToDownloads(includeDisk) },
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("export_utm_to_downloads_btn")
                        ) {
                            Text("Save as UTM Bundle (.utm.zip)", maxLines = 1, softWrap = false)
                        }
                    }
                    if (onExportUtmPickSaf != null) {
                        OutlinedButton(
                            onClick = { onExportUtmPickSaf(includeDisk) },
                            shape = tokens.buttonShape(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("export_utm_pick_folder_btn")
                        ) {
                            Text("Save .utm.zip to Custom Folder (SAF)", maxLines = 1, softWrap = false)
                        }
                    }
                    OutlinedButton(
                        onClick = { onPickSafDestination(includeDisk) },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("export_pick_folder_btn")
                    ) {
                        Text("Save .snapvm to Custom Folder (SAF)", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = tokens.buttonShape(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@Composable
fun SnapshotTimelineDialog(
    vm: VirtualMachineEntity,
    isVmRunning: Boolean,
    snapshots: List<VmSnapshotEntity>,
    onToggleAutoCheckpoint: (Boolean) -> Unit,
    onCreateCheckpoint: (tag: String, description: String) -> Unit,
    onRestoreCheckpoint: (VmSnapshotEntity) -> Unit,
    onDeleteCheckpoint: (VmSnapshotEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val vmSnapshots = remember(snapshots, vm.id) {
        snapshots.filter { it.vmId == vm.id }.sortedByDescending { it.createdAt }
    }
    var newTag by remember { mutableStateOf("") }
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }

    val isWineEnv = remember(vm) {
        com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(vm)
    }
    val hasLocalQcow2 = remember(vm.primaryImageUri, vm.primaryImageFormat) {
        vm.primaryImageUri.isNotBlank() && !vm.primaryImageUri.startsWith("content://") &&
            (vm.primaryImageFormat.equals("QCOW2", ignoreCase = true) ||
                vm.primaryImageUri.endsWith(".qcow2", ignoreCase = true))
    }
    val canRestoreNow = isVmRunning || (isWineEnv && !isVmRunning) || (!isVmRunning && hasLocalQcow2)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .testTag("snapshot_timeline_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isWineEnv) "Wine Container Checkpoints — ${vm.name}" else "QCOW2 Snapshots — ${vm.name}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${vmSnapshots.size} checkpoint(s) • " + when {
                                isWineEnv -> if (isVmRunning) "Stop container before reverting" else "Environment prefix checkpoint ready"
                                isVmRunning -> "Live QMP savevm/loadvm active"
                                hasLocalQcow2 -> "Offline QCOW2 snapshot mode ready"
                                else -> "Attach local QCOW2 disk or boot VM"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close Snapshot Timeline")
                    }
                }

                WizardSwitchRow(
                    title = "Auto-Checkpoint before Boot",
                    subtitle = "Automatically records a recovery point when launching this VM",
                    checked = vm.autoCheckpointOnBoot,
                    onCheckedChange = onToggleAutoCheckpoint,
                    testTag = "toggle_auto_checkpoint"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newTag,
                        onValueChange = { newTag = it },
                        label = { Text("Snapshot / checkpoint name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("timeline_new_tag_input")
                    )
                    Button(
                        onClick = {
                            val tag = newTag.trim().ifBlank { "snap_${System.currentTimeMillis() / 1000}" }
                            val desc = when {
                                isWineEnv -> "Wine prefix checkpoint"
                                isVmRunning -> "Live QMP checkpoint"
                                else -> "Offline QCOW2 snapshot"
                            }
                            onCreateCheckpoint(tag, desc)
                            newTag = ""
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("timeline_create_btn")
                    ) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Save", maxLines = 1)
                    }
                }

                if (vmSnapshots.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .snapVmSunkenPanel(tokens)
                            .padding(14.dp)
                    ) {
                        Text(
                            text = if (isWineEnv) {
                                "No container checkpoints yet for '${vm.name}'. Save a named checkpoint before experimenting with Wine packages or DLL overrides."
                            } else {
                                "No snapshots yet for '${vm.name}'. Create a named QCOW2 snapshot above before risky driver or Windows updates."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp, max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(vmSnapshots, key = { it.id }) { snap ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(tokens.nestedPanelShape())
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .border(1.dp, tokens.borderColor.copy(alpha = 0.4f), tokens.nestedPanelShape())
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.secondary)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = snap.tag,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${dateFmt.format(Date(snap.createdAt))} • ${snap.description}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onRestoreCheckpoint(snap) },
                                    enabled = canRestoreNow,
                                    shape = tokens.buttonShape(),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("restore_snapshot_${snap.id}")
                                ) {
                                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Revert", style = MaterialTheme.typography.labelSmall)
                                }
                                IconButton(
                                    onClick = { onDeleteCheckpoint(snap) },
                                    modifier = Modifier.size(48.dp).testTag("delete_snapshot_${snap.id}")
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete snapshot ${snap.tag}", tint = MaterialTheme.colorScheme.error)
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
private fun WizardSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmSunkenPanel(tokens)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = snapVmSwitchColors(tokens),
            modifier = Modifier.testTag(testTag)
        )
    }
}
