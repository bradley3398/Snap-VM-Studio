package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.RequiredLibrariesAudit
import com.ruralerides.snapvm.engine.RequiredLibraryStatus
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner
import com.ruralerides.snapvm.engine.WinlatorXServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lightweight, live on-device Required Libraries Hub for QEMU VM, Wine Sysroot, and AVF / Microdroid.
 *
 * Performs real filesystem, `nativeLibraryDir`, sysroot ELF, and `VirtualMachineManager` /
 * `libvirtualmachine_jni` checks off the main thread and exposes 1-tap on-demand Install / Restore
 * actions while strictly preserving 16 KB page-size compliance (zero dummy or unaligned `.so` files).
 */
@Composable
fun RequiredLibrariesHub(
    preFlightStatus: QemuPreFlightStatus,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    onDownloadAsset: (VmAssetId) -> Unit,
    onRequestOnDemandModule: (String) -> Unit,
    onRefreshParent: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var audit by remember { mutableStateOf<RequiredLibrariesAudit?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var isProvisioningWine by remember { mutableStateOf(false) }
    var provisionStatus by remember { mutableStateOf<String?>(null) }
    var provisionError by remember { mutableStateOf<String?>(null) }

    val assetReadinessFingerprint = remember(managedAssets) {
        listOf(
            VmAssetId.ARM64_UEFI_FIRMWARE,
            VmAssetId.VIRTIO_WIN_DRIVER_ISO,
            VmAssetId.WINE_BOX64_MINIMAL_ROOTFS,
            VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64,
            VmAssetId.AVF_MICRODROID_UBUNTU_PVM,
            VmAssetId.AVF_MICRODROID_ALPINE_PVM,
            VmAssetId.AVF_FERROCHROME_DEBIAN_PVM
        ).joinToString("|") { id ->
            val st = managedAssets[id]
            "${id.name}:${st?.phase?.name}:${st?.isReadyForVm}"
        }
    }

    LaunchedEffect(preFlightStatus, assetReadinessFingerprint, refreshTick) {
        audit = withContext(Dispatchers.IO) {
            WinlatorSysrootProvisioner.auditAllRequiredLibraries(
                context = context,
                preFlight = preFlightStatus,
                managedAssets = managedAssets
            )
        }
    }

    fun triggerWineSysrootProvision(forceReverify: Boolean = false) {
        if (isProvisioningWine) return
        isProvisioningWine = true
        provisionError = null
        provisionStatus = "Checking Winlator x86_64 glibc loader & runtime packs..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val filesDir = context.filesDir
                val assetsDir = File(filesDir, "assets")
                val sysrootDir = WinlatorXServer.findGlibcSysroot(filesDir)
                    ?: File(filesDir, "winlator_sysroot_amd64")

                if (forceReverify) {
                    runCatching { File(sysrootDir, ".wine_full_libs_v2_ok").delete() }
                }

                WinlatorSysrootProvisioner.repairAndVerifyGlibcSysroot(
                    filesDir = filesDir,
                    assetsDir = assetsDir,
                    sysrootDir = sysrootDir,
                    onStatus = { msg -> provisionStatus = msg }
                )

                WinlatorSysrootProvisioner.ensureWineX11LibsProvisioned(
                    sysrootDir = sysrootDir,
                    onProgress = { msg -> provisionStatus = msg }
                )
            }
            result.onSuccess { count ->
                provisionStatus = if (count > 0) {
                    "Verified & installed $count Wine x86_64 library files into runtime sysroot."
                } else {
                    "All Wine x86_64 sysroot libraries verified ready."
                }
            }.onFailure { err ->
                provisionError = err.message ?: "Failed to download Wine sysroot packs."
                provisionStatus = null
            }
            isProvisioningWine = false
            refreshTick++
            onRefreshParent()
        }
    }

    fun triggerInstallAllMissing(current: RequiredLibrariesAudit) {
        val allItems = current.vmItems + current.wineItems + current.avfItems
        val missingAssets = allItems
            .filter { !it.installed && it.assetId != null }
            .mapNotNull { it.assetId }
            .distinct()
        missingAssets.forEach { assetId ->
            if (managedAssets[assetId]?.phase != AssetDownloadPhase.DOWNLOADING) {
                onDownloadAsset(assetId)
            }
        }
        val needsWineDebs = current.wineItems.any { !it.installed && it.requiresWineDebProvision }
        if (needsWineDebs) {
            triggerWineSysrootProvision(forceReverify = false)
        }
    }

    val currentAudit = audit
    val missingCount = currentAudit?.let { it.totalCount - it.installedCount } ?: 0
    val headerBrush = Brush.horizontalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
        )
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                shape = RoundedCornerShape(16.dp)
            )
            .testTag("required_libraries_hub_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Gradient Header Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBrush)
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Verified,
                                        contentDescription = "Required Libraries Hub",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Required Libraries Hub",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "QEMU VM • Wine Sysroot • AVF / Microdroid (16 KB Aligned)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                refreshTick++
                                onRefreshParent()
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("libraries_hub_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Re-scan required libraries",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    if (currentAudit != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (currentAudit.allReady) {
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
                                } else {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                                }
                            ) {
                                Text(
                                    text = if (currentAudit.allReady) {
                                        "All ${currentAudit.totalCount} / ${currentAudit.totalCount} Libraries Installed"
                                    } else {
                                        "${currentAudit.installedCount} / ${currentAudit.totalCount} Ready • $missingCount Missing"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (currentAudit.allReady) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }

                            if (!currentAudit.allReady) {
                                Button(
                                    onClick = { triggerInstallAllMissing(currentAudit) },
                                    enabled = !isProvisioningWine,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("libraries_hub_install_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Install / Restore All",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Live Wine Sysroot provisioning progress / error banner
            AnimatedVisibility(visible = isProvisioningWine || provisionStatus != null || provisionError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isProvisioningWine) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                    }
                    provisionStatus?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    provisionError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            if (currentAudit == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Probing nativeLibraryDir, Wine sysroot & AVF EL2...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    LibraryStackSection(
                        sectionTag = "vm",
                        title = "QEMU VM Native Engine & Firmware",
                        subtitle = "nativeLibraryDir ELF binaries + EDK2 UEFI (16 KB page-size compliant)",
                        icon = Icons.Default.Memory,
                        items = currentAudit.vmItems,
                        managedAssets = managedAssets,
                        isProvisioningWine = isProvisioningWine,
                        onAction = { item ->
                            when {
                                item.assetId != null -> onDownloadAsset(item.assetId)
                                item.id == "vm_qemu_aarch64_so" -> onRequestOnDemandModule("engine_arm64")
                                item.id == "vm_qemu_x86_64_so" -> onRequestOnDemandModule("engine_x86_64")
                            }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    LibraryStackSection(
                        sectionTag = "wine",
                        title = "Wine Sysroot Runtime Packs",
                        subtitle = "On-demand x86_64 Debian Bookworm libraries extracted into app runtime dir",
                        icon = Icons.Default.Tune,
                        items = currentAudit.wineItems,
                        managedAssets = managedAssets,
                        isProvisioningWine = isProvisioningWine,
                        onAction = { item ->
                            when {
                                item.assetId != null -> onDownloadAsset(item.assetId)
                                item.requiresWineDebProvision -> triggerWineSysrootProvision(forceReverify = item.installed)
                            }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    LibraryStackSection(
                        sectionTag = "avf",
                        title = "AVF / Microdroid EL2 Framework",
                        subtitle = "Live VirtualMachineManager & libvirtualmachine_jni capability probe",
                        icon = Icons.Default.Security,
                        items = currentAudit.avfItems,
                        managedAssets = managedAssets,
                        isProvisioningWine = isProvisioningWine,
                        onAction = { item ->
                            if (item.assetId != null) {
                                onDownloadAsset(item.assetId)
                            }
                        }
                    )

                    // Safe fallback note
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeveloperBoard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "16 KB Safe Fallback Policy: No dummy or unaligned .so files are bundled. Missing Wine packs, EDK2 UEFI firmware, or AVF payloads download cleanly on demand into app storage.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryStackSection(
    sectionTag: String,
    title: String,
    subtitle: String,
    icon: ImageVector,
    items: List<RequiredLibraryStatus>,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    isProvisioningWine: Boolean,
    onAction: (RequiredLibraryStatus) -> Unit
) {
    val readyCount = items.count { it.installed }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("libraries_section_$sectionTag"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (readyCount == items.size) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            ) {
                Text(
                    text = "$readyCount/${items.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (readyCount == items.size) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        items.forEach { item ->
            LibraryStatusRow(
                item = item,
                assetState = item.assetId?.let { managedAssets[it] },
                isProvisioningWine = isProvisioningWine,
                onAction = { onAction(item) }
            )
        }
    }
}

@Composable
private fun LibraryStatusRow(
    item: RequiredLibraryStatus,
    assetState: ManagedVmAssetState?,
    isProvisioningWine: Boolean,
    onAction: () -> Unit
) {
    val isDownloading = assetState?.phase == AssetDownloadPhase.DOWNLOADING ||
        assetState?.phase == AssetDownloadPhase.VERIFYING_SHA256
    val hasAction = item.assetId != null ||
        item.requiresWineDebProvision ||
        (!item.installed && (item.id == "vm_qemu_aarch64_so" || item.id == "vm_qemu_x86_64_so"))

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_row_${item.id}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f),
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (item.installed) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = if (item.installed) "Installed" else "Missing",
                        tint = if (item.installed) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = item.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (item.installed) {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                    }
                ) {
                    Text(
                        text = if (item.installed) "Installed" else "Missing",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (item.installed) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (isDownloading && assetState != null) {
                if (assetState.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { assetState.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            }

            if (hasAction) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    if (item.installed) {
                        OutlinedButton(
                            onClick = onAction,
                            enabled = !isDownloading && !(item.requiresWineDebProvision && isProvisioningWine),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("library_verify_${item.id}")
                        ) {
                            Text(
                                text = "Verify / Restore",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onAction,
                            enabled = !isDownloading && !(item.requiresWineDebProvision && isProvisioningWine),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("library_install_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isDownloading) "Downloading..." else "Install / Restore Pack",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
