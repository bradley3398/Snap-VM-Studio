package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.core.qemu.QemuHypervisorOrchestrator
import com.ruralerides.snapvm.core.qemu.QemuLiveSnapshotManager
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Phase 4 QEMU Hypervisor, VirtIO-GPU Venus/VirGL, VirtIO-Sound & QCOW2 Snapshot Control Panel
 * (`QemuPhase4HypervisorPanel`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QemuPhase4HypervisorPanel(
    vm: VirtualMachineEntity,
    qemuCapabilities: QemuCapabilities,
    avfSupported: Boolean
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()

    val vmKey = remember(vm.id) { "vm_${vm.id}" }
    val orchestrator = remember(context.filesDir) { QemuHypervisorOrchestrator(context.filesDir) }
    val snapshotManager = remember(context.filesDir) { QemuLiveSnapshotManager(context.filesDir) }

    var profile by remember(vmKey) { mutableStateOf(QemuHypervisorOrchestrator.QemuHypervisorProfile(vmId = vmKey)) }
    var hostProbe by remember { mutableStateOf<QemuHypervisorOrchestrator.HypervisorHostProbe?>(null) }
    var advisor by remember { mutableStateOf<QemuHypervisorOrchestrator.HypervisorAdvisorRecommendation?>(null) }
    var qcow2Info by remember { mutableStateOf<QemuLiveSnapshotManager.Qcow2HeaderInfo?>(null) }
    var snapshots by remember { mutableStateOf<List<QemuLiveSnapshotManager.VmSnapshotRecord>>(emptyList()) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(vmKey, vm.primaryImageUri, reloadTick) {
        withContext(Dispatchers.IO) {
            val loaded = orchestrator.loadProfile(vmKey)
            val liveAvf = avfSupported || orchestrator.probeAndroidAvfSupport(context)
            val probe = orchestrator.probeHypervisorHost(
                avfFeaturePresent = liveAvf,
                qemuCapabilities = qemuCapabilities,
                isArm64Guest = vm.architecture.equals("aarch64", ignoreCase = true)
            )
            val memInfo = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memInfo)
            val hostRamMb = ((memInfo.totalMem / (1024L * 1024L)).toInt()).coerceAtLeast(4096)
            val rec = orchestrator.buildAdvisorRecommendation(
                probe = probe,
                availableHostRamMb = hostRamMb,
                osFamily = vm.osFamily,
                osHint = vm.name,
                architecture = vm.architecture
            )
            val diskInfo = vm.primaryImageUri.takeIf { it.startsWith("/") }?.let { path ->
                snapshotManager.inspectQcow2Header(File(path))
            }
            val savedSnaps = snapshotManager.listSnapshots(vmKey)
            withContext(Dispatchers.Main) {
                profile = loaded
                hostProbe = probe
                advisor = rec
                qcow2Info = diskInfo
                snapshots = savedSnaps
            }
        }
    }

    Surface(
        shape = tokens.nestedPanelShape(),
        color = tokens.backgroundColor,
        border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("qemu_phase4_hypervisor_panel")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = "QEMU Hypervisor Orchestrator",
                    tint = tokens.primaryAccent,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "HYPERVISOR ORCHESTRATOR & VIRTIO BACKBONE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.primaryAccent
                    )
                    hostProbe?.let { probe ->
                        Text(
                            text = "${probe.recommendedTier.tierBadgeLabel} • Host Page: ${probe.hostPageSizeBytes / 1024} KB",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (probe.recommendedTier.isTierZeroHardware) tokens.secondaryAccent else tokens.textSecondary,
                            modifier = Modifier.testTag("qemu_hypervisor_tier_badge")
                        )
                    }
                }
            }

            advisor?.let { rec ->
                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = tokens.surfaceColor,
                    border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("qemu_hardware_advisor_card")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "${rec.tierBadge} • VM HARDWARE ADVISOR",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.primaryAccent
                        )
                        Text(
                            text = rec.headline,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        Text(
                            text = "Optimal: ${rec.recommendedStorage} + TRIM • ${rec.recommendedBigCoreSmp.toQemuSmpArg()} • TB=${rec.recommendedTbSizeMb} MiB",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textPrimary
                        )
                        FilledTonalButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("VirtIO-9P Mount", rec.virtio9pMountCmd))
                                statusText = "Copied Linux /mnt/android VirtIO-9P mount command."
                            },
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("qemu_copy_9p_mount_btn")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy VirtIO-9P mount command", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy /mnt/android 9P Mount", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (!statusText.isNullOrBlank()) {
                Text(
                    text = statusText.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.secondaryAccent
                )
            }

            // Hypervisor Tier Selector
            Text(
                text = "EXECUTION ACCELERATOR TIER",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = profile.preferredTier == null,
                    onClick = { profile = profile.copy(preferredTier = null) },
                    label = { Text("Auto-Detect", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("qemu_tier_auto")
                )
                QemuHypervisorOrchestrator.HypervisorTier.entries.forEach { tier ->
                    FilterChip(
                        selected = profile.preferredTier == tier,
                        onClick = { profile = profile.copy(preferredTier = tier) },
                        label = { Text(tier.label.substringBefore(" ("), style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("qemu_tier_${tier.id}")
                    )
                }
            }

            // VirtIO-GPU Mode Selector
            Text(
                text = "VIRTIO-GPU 3D PIPELINE",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QemuHypervisorOrchestrator.VirtioGpuProfile.entries.forEach { gpu ->
                    FilterChip(
                        selected = profile.gpuProfile == gpu,
                        onClick = { profile = profile.copy(gpuProfile = gpu) },
                        label = { Text(gpu.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("qemu_gpu_${gpu.id}")
                    )
                }
            }

            // MTTCG Translation Buffer Size
            Text(
                text = "MTTCG TRANSLATION BUFFER (TB-SIZE)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(256, 512, 1024).forEach { tbMb ->
                    FilterChip(
                        selected = profile.tcgTbSizeMb == tbMb,
                        onClick = { profile = profile.copy(tcgTbSizeMb = tbMb) },
                        label = { Text("$tbMb MB") },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("qemu_tb_$tbMb")
                    )
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            // VirtIO Hardware Switches
            Phase4SwitchRow(
                title = "VirtIO-Sound (SnapAudioEngine Unix)",
                subtitle = "Exclusive low-latency audio over private Unix socket",
                checked = profile.enableVirtioSound,
                testTag = "qemu_virtio_sound_switch",
                onCheckedChange = { profile = profile.copy(enableVirtioSound = it) }
            )
            Phase4SwitchRow(
                title = "VirtIO-Balloon Free-Page Reporting",
                subtitle = "Dynamically reclaims unused guest RAM to Android host",
                checked = profile.enableVirtioBalloonFreePageReporting,
                testTag = "qemu_virtio_balloon_switch",
                onCheckedChange = { profile = profile.copy(enableVirtioBalloonFreePageReporting = it) }
            )
            Phase4SwitchRow(
                title = "QEMU Guest-Agent & QMP Unix Sockets",
                subtitle = "Enables live snapshots, clock sync, and graceful ACPI shutdown",
                checked = profile.enableQemuGuestAgent && profile.enableQmpUnixSocket,
                testTag = "qemu_qga_qmp_switch",
                onCheckedChange = { enabled ->
                    profile = profile.copy(enableQemuGuestAgent = enabled, enableQmpUnixSocket = enabled)
                }
            )
            Phase4SwitchRow(
                title = "Page-Aligned QCOW2 Dynamic L2 Cache",
                subtitle = "64-bit overflow-safe L2 cache aligned to 4 KB / 16 KB host pages",
                checked = profile.dynamicPageAlignedL2Cache,
                testTag = "qemu_l2_cache_switch",
                onCheckedChange = { profile = profile.copy(dynamicPageAlignedL2Cache = it) }
            )

            // QCOW2 Header & Snapshot Status
            qcow2Info?.let { info ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = "QCOW2 Disk Metadata",
                        tint = tokens.secondaryAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    val summary = if (info.validQcow2) {
                        val vGb = String.format(Locale.US, "%.1f", info.virtualSizeBytes / (1024.0 * 1024.0 * 1024.0))
                        val pMb = String.format(Locale.US, "%.1f", info.physicalSizeBytes / (1024.0 * 1024.0))
                        "QCOW2 v${info.version} • ${vGb} GB virtual ($pMb MB on disk) • Cluster ${info.clusterSizeBytes / 1024} KB"
                    } else {
                        "Disk Inspector: ${info.error ?: "Raw / Unformatted"}"
                    }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            if (snapshots.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "WARM-RESUME SNAPSHOTS (${snapshots.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.primaryAccent
                    )
                    snapshots.take(3).forEach { snap ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "• ${snap.snapshotId} (${snap.label})",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val remaining = snapshotManager.deleteSnapshotRecord(vmKey, snap.snapshotId, deleteOverlayFile = true)
                                        withContext(Dispatchers.Main) {
                                            snapshots = remaining
                                            statusText = "Deleted snapshot '${snap.snapshotId}'."
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("qemu_delete_snapshot_${snap.snapshotId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete snapshot ${snap.snapshotId}",
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val tag = snapshotManager.sanitizeSnapshotTag("checkpoint_${System.currentTimeMillis() / 1000}")
                            val next = snapshotManager.registerSnapshot(
                                QemuLiveSnapshotManager.VmSnapshotRecord(
                                    snapshotId = tag,
                                    vmId = vmKey,
                                    label = "Checkpoint (${snapshots.size + 1})",
                                    overlayFilePath = null,
                                    backingFilePath = vm.primaryImageUri.ifBlank { null },
                                    includesRamState = true,
                                    createdAtEpochMs = System.currentTimeMillis()
                                )
                            )
                            withContext(Dispatchers.Main) {
                                snapshots = next
                                statusText = "Registered live QMP snapshot tag '$tag' (${next.size} total)."
                            }
                        }
                    },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("qemu_phase4_register_snapshot_btn")
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Tag Snapshot (${snapshots.size})", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            orchestrator.saveProfile(profile)
                            withContext(Dispatchers.Main) {
                                statusText = "Saved Phase 4 hypervisor profile (${profile.gpuProfile.label})."
                                reloadTick++
                            }
                        }
                    },
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("qemu_phase4_save_profile_btn")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Hypervisor", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }

            val viewerProbe = remember(qemuCapabilities) {
                com.ruralerides.snapvm.core.qemu.QemuNativeViewerProbe.probe(
                    nativeLibraryDir = context.applicationInfo?.nativeLibraryDir?.let { File(it) },
                    capabilities = qemuCapabilities
                )
            }
            val venusProbe = remember(qemuCapabilities, vm.vgaCard, vm.gpuAccelMode, vm.architecture) {
                com.ruralerides.snapvm.engine.resolveVenusOrSafeGpuCard(
                    requestedVga = vm.vgaCard,
                    requestedGpuAccelMode = vm.gpuAccelMode,
                    capabilities = qemuCapabilities,
                    hostVulkanReady = true,
                    virglBundled = context.applicationInfo?.nativeLibraryDir?.let { File(it, "libvirglrenderer.so").exists() } == true,
                    isArm64Guest = vm.architecture.equals("aarch64", ignoreCase = true)
                )
            }
            val avfPromoted = remember(avfSupported) {
                com.ruralerides.snapvm.core.qemu.QemuNativeViewerProbe.shouldPromoteAvfTier0(
                    sdkInt = android.os.Build.VERSION.SDK_INT,
                    avfSupported = avfSupported,
                    gunyahOrKvmAccessible = hostProbe?.kvmReadable == true
                )
            }
            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.45f))
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.backgroundColor.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth().testTag("qemu_wave1_probe_card")
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "Viewer: ${viewerProbe.selectedBackend.label}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "3D Probe: ${venusProbe.selectedCard} (${if (venusProbe.venusEnabled) "Venus Vulkan" else venusProbe.selectedGpuAccelMode})",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "AVF / crosvm Tier-0: ${if (avfPromoted) "Eligible (Android 15+ pKVM/Gunyah)" else "Auto-Fallback to QEMU MTTCG"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun Phase4SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
