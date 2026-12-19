package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.VmDriverCategory
import com.ruralerides.snapvm.engine.VmDriverDownloadState
import com.ruralerides.snapvm.engine.VmDriverPackageId
import com.ruralerides.snapvm.engine.VmPackagedDriverIsoInfo
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogo
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogoKind
import com.ruralerides.snapvm.ui.components.SnapLogoBadgeStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VmDriversBottomSheet(
    vm: VirtualMachineEntity,
    recommendedIds: Set<VmDriverPackageId>,
    driverStates: Map<String, VmDriverDownloadState>,
    packagedIsoInfo: VmPackagedDriverIsoInfo?,
    isPackagingIso: Boolean,
    onRefreshVmDrivers: (Int) -> Unit,
    onDownloadAndAutoPackage: (VirtualMachineEntity, VmDriverPackageId) -> Unit,
    onCancelDownload: (Int, VmDriverPackageId) -> Unit,
    onRepackageAndMountIso: (VirtualMachineEntity) -> Unit,
    onDownloadCustomUrl: (VirtualMachineEntity, String) -> Unit,
    onQuickSwitchGpu: (VirtualMachineEntity, String) -> Unit,
    onImportLocalIsoClick: (VirtualMachineEntity) -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(vm.id) {
        onRefreshVmDrivers(vm.id)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // null = Recommended, "ALL" = All, otherwise VmDriverCategory.name
    var selectedFilter by remember { mutableStateOf<String?>("RECOMMENDED") }
    var customDriverUrl by remember { mutableStateOf("") }

    val archCompatibleDrivers = remember(vm.architecture) {
        val all = VmDriverPackageId.entries.toList()
        all.filter { it.supportedArchs.isEmpty() || vm.architecture in it.supportedArchs }.ifEmpty { all }
    }
    val visibleDrivers = remember(selectedFilter, recommendedIds, archCompatibleDrivers) {
        when (selectedFilter) {
            "RECOMMENDED" -> archCompatibleDrivers.filter { it in recommendedIds }.ifEmpty { archCompatibleDrivers }
            "ALL" -> archCompatibleDrivers.sortedByDescending { it in recommendedIds }
            else -> archCompatibleDrivers
                .filter { it.category.name == selectedFilter }
                .sortedByDescending { it in recommendedIds }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SnapEcosystemLogo(
                    kind = SnapEcosystemLogoKind.forVm(vm.osFamily, vm.name, vm.engineType),
                    size = 36.dp,
                    style = SnapLogoBadgeStyle.ROUNDED_BADGE,
                    contentDescription = "${vm.name} Drivers Logo"
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "VM Drivers & Auto-ISO Packager",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val gpuProfile = remember(vm.vgaCard, vm.bootloaderMode) {
                        QemuCommandBuilder.gpuFirmwareDriverProfile(vm.vgaCard, vm.bootloaderMode)
                    }
                    Text(
                        text = "${vm.name} • ${vm.architecture.uppercase()} • GPU: ${vm.vgaCard} • Audio: ${vm.audioDevice}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Firmware ROM: ${gpuProfile.romFileName} • Stack: ${gpuProfile.driverStackLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_vm_drivers_sheet")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close Drivers Menu")
                }
            }

            // Active / Auto-Packaged Driver ISO Status Card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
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
                            imageVector = Icons.Default.Album,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (packagedIsoInfo != null) {
                                    "Packaged ISO: ${packagedIsoInfo.isoFileName} (${DiskImageParser.formatSize(packagedIsoInfo.isoSizeBytes)})"
                                } else if (!vm.driverIsoName.isNullOrBlank()) {
                                    "Mounted ISO: ${vm.driverIsoName}"
                                } else {
                                    "No Driver ISO packaged yet"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isPackagingIso) {
                                    "Building ISO-9660 + Joliet CD-ROM image with Install_Drivers.bat..."
                                } else if (packagedIsoInfo != null && packagedIsoInfo.includedFiles.isNotEmpty()) {
                                    "Auto-bundled ${packagedIsoInfo.includedFiles.size} file(s): ${packagedIsoInfo.includedFiles.take(3).joinToString(", ")}"
                                } else {
                                    "Any driver you download below is automatically packaged into a mountable .ISO and attached to this VM's CD-ROM."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isPackagingIso) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onRepackageAndMountIso(vm) },
                            enabled = !isPackagingIso,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).testTag("repackage_vm_drivers_iso_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Build & Mount ISO", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = { onImportLocalIsoClick(vm) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).testTag("pick_local_driver_iso_button")
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Import Local ISO", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // Quick Display Adapter Switcher (including Intel HD Graphics & Win7 QXL Aero)
            if (vm.architecture != QemuCommandBuilder.ARCH_AARCH64) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.DesktopWindows,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    val quickGpus = listOf(
                        "qxl-vga" to "QXL 128MB (Win7/10)",
                        "vmware-svga" to "VMware / VBox SVGA",
                        "intel-hd-graphics" to "Intel HD Graphics",
                        "intel-gvt-vgpu" to "Intel GVT-g 3D",
                        "virtio-vga" to "VirtIO-VGA"
                    )
                    quickGpus.forEach { (gpuId, label) ->
                        FilterChip(
                            selected = vm.vgaCard == gpuId,
                            onClick = { onQuickSwitchGpu(vm, gpuId) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("drivers_quick_gpu_$gpuId")
                        )
                    }
                }
            }

            // Category Filter Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedFilter == "RECOMMENDED",
                    onClick = { selectedFilter = "RECOMMENDED" },
                    label = {
                        val recCount = archCompatibleDrivers.count { it in recommendedIds }
                        Text("Recommended ($recCount)", style = MaterialTheme.typography.labelSmall)
                    },
                    modifier = Modifier.testTag("driver_filter_recommended")
                )
                FilterChip(
                    selected = selectedFilter == "ALL",
                    onClick = { selectedFilter = "ALL" },
                    label = { Text("All (${archCompatibleDrivers.size})", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("driver_filter_all")
                )
                VmDriverCategory.entries.forEach { cat ->
                    val catCount = archCompatibleDrivers.count { it.category == cat }
                    if (catCount > 0) {
                        FilterChip(
                            selected = selectedFilter == cat.name,
                            onClick = { selectedFilter = cat.name },
                            label = { Text("${cat.label} ($catCount)", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("driver_filter_${cat.name.lowercase()}")
                        )
                    }
                }
            }

            // Scrollable Driver Packages + Custom URL Builder
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                items(visibleDrivers, key = { it.name }) { drv ->
                    val stateKey = "${vm.id}_${drv.name}"
                    val state = driverStates[stateKey] ?: VmDriverDownloadState(driverId = drv)
                    val isRecommended = drv in recommendedIds

                    DriverPackageCard(
                        driver = drv,
                        state = state,
                        isRecommended = isRecommended,
                        onDownloadClick = { onDownloadAndAutoPackage(vm, drv) },
                        onCancelClick = { onCancelDownload(vm.id, drv) }
                    )
                }

                // Custom Direct Driver URL Auto-ISO Card
                item(key = "custom_driver_url_card") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "Custom Driver URL -> Auto-Package to ISO",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "Paste any direct .exe, .msi, .zip, or .iso driver link (Intel, Realtek, NVIDIA, AMD, VirtIO) to download and automatically build it into this VM's CD-ROM ISO.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = customDriverUrl,
                                onValueChange = { customDriverUrl = it },
                                label = { Text("Direct HTTPS Driver URL") },
                                placeholder = { Text("https://.../driver.exe or .zip") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("custom_driver_url_input")
                            )
                            Button(
                                onClick = {
                                    if (customDriverUrl.isNotBlank()) {
                                        onDownloadCustomUrl(vm, customDriverUrl)
                                        customDriverUrl = ""
                                    }
                                },
                                enabled = customDriverUrl.isNotBlank() && !isPackagingIso,
                                modifier = Modifier.fillMaxWidth().testTag("custom_driver_url_download_button")
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download & Package into VM ISO")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DriverPackageCard(
    driver: VmDriverPackageId,
    state: VmDriverDownloadState,
    isRecommended: Boolean,
    onDownloadClick: () -> Unit,
    onCancelClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isRecommended) 0.55f else 0.35f),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (isRecommended) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isRecommended) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "RECOMMENDED",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = driver.category.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                Text(
                    text = driver.approxSizeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = driver.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = driver.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = "Target: ${driver.targetOsHint}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )

            if (state.isDownloading || state.isPackagingIso) {
                Spacer(modifier = Modifier.height(2.dp))
                if (state.isPackagingIso || state.progressPercent == 0) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { state.progressPercent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (state.isDownloaded && !state.isDownloading && !state.isPackagingIso) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Downloaded",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = state.statusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.statusMessage.startsWith("Download failed")) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (state.isDownloading) {
                    OutlinedButton(
                        onClick = onCancelClick,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("cancel_driver_${driver.name.lowercase()}")
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    Button(
                        onClick = onDownloadClick,
                        enabled = !state.isPackagingIso,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("download_driver_${driver.name.lowercase()}")
                    ) {
                        Icon(
                            imageVector = if (state.isDownloaded) Icons.Default.Bolt else Icons.Default.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (state.isDownloaded) "Re-Download & ISO" else "Download & Auto-ISO",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}
