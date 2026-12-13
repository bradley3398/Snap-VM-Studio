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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.FolderOpen
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.VmPackagedSoftwareIsoInfo
import com.ruralerides.snapvm.engine.VmSoftwareCategory
import com.ruralerides.snapvm.engine.VmSoftwareDownloadState
import com.ruralerides.snapvm.engine.VmSoftwareManager
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.ui.components.WineBrowserReadinessCard
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VmSoftwareBottomSheet(
    vm: VirtualMachineEntity,
    recommendedIds: Set<VmSoftwarePackageId>,
    softwareStates: Map<String, VmSoftwareDownloadState>,
    packagedIsoInfo: VmPackagedSoftwareIsoInfo?,
    isPackagingIso: Boolean,
    onRefreshVmSoftware: (Int) -> Unit,
    onDownloadAndAutoPackage: (VirtualMachineEntity, VmSoftwarePackageId) -> Unit,
    onCancelDownload: (Int, VmSoftwarePackageId) -> Unit,
    onDeleteSoftware: (Int, VmSoftwarePackageId) -> Unit,
    onClearCache: (Int) -> Unit,
    onRepackageAndMountIso: (VirtualMachineEntity) -> Unit,
    onDownloadCustomUrl: (VirtualMachineEntity, String) -> Unit,
    onSyncAllToWine: (VirtualMachineEntity) -> Unit = {},
    onRunInWine: (VirtualMachineEntity, String) -> Unit = { _, _ -> },
    isAdvancedMode: Boolean = false,
    nativeLibraryDir: String = "",
    onRunBrowserFixAll: ((VirtualMachineEntity) -> Unit)? = null,
    onInstallWebCodecs: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(vm.id) {
        onRefreshVmSoftware(vm.id)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedFilter by remember { mutableStateOf("RECOMMENDED") }
    var searchQuery by remember { mutableStateOf("") }
    var customSoftwareUrl by remember { mutableStateOf("") }

    val isWineEnv = remember(vm.id, vm.engineType, vm.osFamily, vm.customCliFlags, vm.wineEnvironmentType) {
        WineContainerConfigStore.isWineEnvironment(vm)
    }

    val compatiblePackages = remember(vm.osFamily, vm.architecture, vm.name) {
        VmSoftwareManager.compatibleSoftwareForVm(vm)
    }

    val downloadedCountForVm = remember(softwareStates, vm.id) {
        softwareStates.entries.count { (k, st) -> k.startsWith("${vm.id}_") && st.isDownloaded }
    }

    val visiblePackages = remember(selectedFilter, recommendedIds, compatiblePackages, searchQuery) {
        val base = when (selectedFilter) {
            "RECOMMENDED" -> compatiblePackages.filter { it in recommendedIds }.ifEmpty { compatiblePackages }
            "ALL" -> compatiblePackages.sortedByDescending { it in recommendedIds }
            else -> compatiblePackages
                .filter { it.category.name == selectedFilter }
                .sortedByDescending { it in recommendedIds }
        }
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) base else base.filter {
            it.title.lowercase().contains(q) ||
                it.subtitle.lowercase().contains(q) ||
                it.category.label.lowercase().contains(q) ||
                it.targetOsHint.lowercase().contains(q)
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VM Software Catalog",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${vm.name} • ${vm.osFamily} • ${vm.architecture.uppercase()} (Per-VM Library)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_vm_software_sheet")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close Software Catalog")
                }
            }

            // Top Status Card: Wine Software Injector (E:\ & C:\SnapVM_Apps) vs QEMU CD-ROM ISO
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
                            imageVector = if (isWineEnv) Icons.Default.FolderOpen else Icons.Default.Album,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isWineEnv) {
                                    "Wine Software Injector (E:\\ & C:\\SnapVM_Apps)"
                                } else if (packagedIsoInfo != null) {
                                    "Software ISO: ${packagedIsoInfo.isoFileName} (${DiskImageParser.formatSize(packagedIsoInfo.isoSizeBytes)})"
                                } else {
                                    "Per-VM Software CD-ROM (SNAPVM_APPS)"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isWineEnv) {
                                    if (downloadedCountForVm > 0) {
                                        "$downloadedCountForVm cached installer(s) ready — synced directly into Wine E:\\, C:\\SnapVM_Apps & Public Downloads (no ISO needed)."
                                    } else {
                                        "Downloads are injected directly into Wine E:\\ & C:\\SnapVM_Apps live without restarting or mounting a CD-ROM ISO."
                                    }
                                } else if (isPackagingIso) {
                                    "Building ISO-9660 CD-ROM with downloaded apps for ${vm.name}..."
                                } else if (packagedIsoInfo != null && packagedIsoInfo.includedFiles.isNotEmpty()) {
                                    "${packagedIsoInfo.includedFiles.size} app(s) bundled: ${packagedIsoInfo.includedFiles.take(3).joinToString(", ")}"
                                } else {
                                    "Download any app below — it is saved only to this VM, auto-packed into a CD-ROM ISO, and hot-mounted immediately."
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
                        if (isWineEnv) {
                            FilledTonalButton(
                                onClick = { onSyncAllToWine(vm) },
                                enabled = !isPackagingIso,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f).testTag("sync_all_to_wine_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Sync All to Wine", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { onRepackageAndMountIso(vm) },
                                enabled = !isPackagingIso,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f).testTag("repackage_vm_software_iso_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Build & Mount ISO", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            }
                        }
                        OutlinedButton(
                            onClick = { onClearCache(vm.id) },
                            enabled = !isPackagingIso && (if (isWineEnv) downloadedCountForVm > 0 else packagedIsoInfo != null),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("clear_vm_software_cache_button")
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Clear VM Software Cache", modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // Search Field
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search browsers, tools, media, dev apps...", style = MaterialTheme.typography.bodySmall) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search software", modifier = Modifier.size(18.dp)) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vm_software_search_field")
            )

            // Category Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val recCount = compatiblePackages.count { it in recommendedIds }
                FilterChip(
                    selected = selectedFilter == "RECOMMENDED",
                    onClick = { selectedFilter = "RECOMMENDED" },
                    label = { Text("Recommended ($recCount)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_recommended")
                )
                FilterChip(
                    selected = selectedFilter == "ALL",
                    onClick = { selectedFilter = "ALL" },
                    label = { Text("All (${compatiblePackages.size})", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_all")
                )
                VmSoftwareCategory.entries.forEach { cat ->
                    val count = compatiblePackages.count { it.category == cat }
                    if (count > 0) {
                        FilterChip(
                            selected = selectedFilter == cat.name,
                            onClick = { selectedFilter = cat.name },
                            label = { Text("${cat.label} ($count)", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("software_filter_${cat.name.lowercase()}")
                        )
                    }
                }
            }

            // Scrollable Software List + Custom URL Card
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                if (isWineEnv && selectedFilter == "BROWSERS") {
                    item(key = "wine_browser_readiness_header") {
                        val prefixDir = remember(context, vm.id) {
                            File(context.filesDir, "wine_prefix_vm_${vm.id}")
                        }
                        val cfg = remember(context, vm.id) {
                            runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrNull()
                        }
                        WineBrowserReadinessCard(
                            vm = vm,
                            prefixDir = prefixDir,
                            isAdvancedMode = isAdvancedMode,
                            containerConfig = cfg,
                            nativeLibraryDir = nativeLibraryDir,
                            onInstallRuntimePackage = { pkg -> onDownloadAndAutoPackage(vm, pkg) },
                            onRunFixAll = onRunBrowserFixAll?.let { cb -> { cb(vm) } },
                            onInstallWebCodecs = onInstallWebCodecs
                        )
                    }
                }
                items(visiblePackages, key = { it.name }) { pkg ->
                    val stateKey = "${vm.id}_${pkg.name}"
                    val state = softwareStates[stateKey] ?: VmSoftwareDownloadState(softwareId = pkg)
                    SoftwarePackageCard(
                        pkg = pkg,
                        state = state,
                        isRecommended = pkg in recommendedIds,
                        isWineEnv = isWineEnv,
                        onDownloadClick = { onDownloadAndAutoPackage(vm, pkg) },
                        onRunInWineClick = {
                            val fileName = state.localFilePath?.let { File(it).name }?.takeIf { it.isNotBlank() }
                                ?: pkg.fileName
                            onRunInWine(vm, fileName)
                        },
                        onCancelClick = { onCancelDownload(vm.id, pkg) },
                        onDeleteClick = { onDeleteSoftware(vm.id, pkg) }
                    )
                }

                item(key = "custom_software_url_card") {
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
                                    text = if (isWineEnv) {
                                        "Custom Software URL -> Inject into Wine E:\\"
                                    } else {
                                        "Custom Software URL -> Auto-Package to VM ISO"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = if (isWineEnv) {
                                    "Paste any direct .exe, .msi, .zip, .bat, or .reg link to download and inject directly into ${vm.name}'s E:\\ & C:\\SnapVM_Apps."
                                } else {
                                    "Paste any direct .exe, .msi, .zip, .deb, .AppImage, or .iso link to download and auto-mount it inside ${vm.name}."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = customSoftwareUrl,
                                onValueChange = { customSoftwareUrl = it },
                                placeholder = { Text("https://.../installer.exe", style = MaterialTheme.typography.bodySmall) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("custom_software_url_field")
                            )
                            Button(
                                onClick = {
                                    val url = customSoftwareUrl.trim()
                                    if (url.isNotEmpty()) {
                                        onDownloadCustomUrl(vm, url)
                                    }
                                },
                                enabled = customSoftwareUrl.trim().startsWith("http", ignoreCase = true) && !isPackagingIso,
                                modifier = Modifier.fillMaxWidth().testTag("download_custom_software_url_button")
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isWineEnv) "Download to Wine E:\\" else "Download & Mount to VM CD-ROM")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SoftwarePackageCard(
    pkg: VmSoftwarePackageId,
    state: VmSoftwareDownloadState,
    isRecommended: Boolean,
    isWineEnv: Boolean,
    onDownloadClick: () -> Unit,
    onRunInWineClick: () -> Unit,
    onCancelClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (state.isDownloaded) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                else if (isRecommended) MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp)
            )
            .testTag("software_card_${pkg.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = pkg.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                val isYoutubePick = pkg == VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64 ||
                    pkg == VmSoftwarePackageId.FREETUBE_PORTABLE_ZIP
                if (state.isDownloaded) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Downloaded",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                } else if (isYoutubePick) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "RECOMMENDED FOR YOUTUBE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                } else if (isRecommended) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "RECOMMENDED",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            Text(
                text = pkg.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${pkg.category.label} • ${pkg.targetOsHint} • ${pkg.approxSizeLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            if (state.isDownloading || state.isPackagingIso) {
                Spacer(modifier = Modifier.height(2.dp))
                if (state.totalBytes > 0L && state.isDownloading) {
                    LinearProgressIndicator(
                        progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.statusMessage.startsWith("Download failed")) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                if (state.isDownloading) {
                    OutlinedButton(
                        onClick = onCancelClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("software_cancel_${pkg.name.lowercase()}")
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (state.isDownloaded) {
                            IconButton(
                                onClick = onDeleteClick,
                                modifier = Modifier.size(36.dp).testTag("software_delete_${pkg.name.lowercase()}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Delete cached ${pkg.title}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (isWineEnv && state.isDownloaded) {
                            Button(
                                onClick = onRunInWineClick,
                                enabled = !state.isPackagingIso,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("software_run_wine_${pkg.name.lowercase()}")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Run / Install in Wine",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        } else {
                            FilledTonalButton(
                                onClick = onDownloadClick,
                                enabled = !state.isPackagingIso,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("software_download_${pkg.name.lowercase()}")
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = when {
                                        isWineEnv -> "Download to Wine"
                                        state.isDownloaded -> "Re-Download & Mount"
                                        else -> "Download & Mount"
                                    },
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
    }
}
