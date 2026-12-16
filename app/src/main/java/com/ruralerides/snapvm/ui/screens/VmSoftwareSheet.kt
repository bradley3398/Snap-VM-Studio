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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import androidx.compose.material3.minimumInteractiveComponentSize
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
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.VmPackagedSoftwareIsoInfo
import com.ruralerides.snapvm.engine.VmSoftwareCategory
import com.ruralerides.snapvm.engine.VmSoftwareDownloadState
import com.ruralerides.snapvm.engine.VmSoftwareManager
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineContainerConfigStore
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
    var showDownloadsSheet by remember { mutableStateOf(false) }

    val isWineEnv = remember(vm.id, vm.engineType, vm.osFamily, vm.customCliFlags, vm.wineEnvironmentType) {
        WineContainerConfigStore.isWineEnvironment(vm)
    }

    val installedAppsInPrefix = remember(vm.id, softwareStates) {
        val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
        if (isWineEnv && prefixDir.isDirectory) {
            runCatching {
                com.ruralerides.snapvm.engine.WineInstalledAppsScanner.discoverInstalledApps(prefixDir)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    val compatiblePackages = remember(vm.osFamily, vm.architecture, vm.name) {
        VmSoftwareManager.compatibleSoftwareForVm(vm)
    }

    val downloadedPackagesForVm = remember(softwareStates, vm.id) {
        compatiblePackages.filter { pkg ->
            softwareStates["${vm.id}_${pkg.name}"]?.isDownloaded == true
        }
    }
    val downloadedCountForVm = downloadedPackagesForVm.size

    val visiblePackages = remember(selectedFilter, recommendedIds, compatiblePackages, searchQuery) {
        val base = when (selectedFilter) {
            "RECOMMENDED" -> compatiblePackages.filter { it in recommendedIds }.ifEmpty { compatiblePackages }
            "BROWSERS" -> compatiblePackages.filter { it.category == VmSoftwareCategory.BROWSERS }
            "MEDIA" -> compatiblePackages.filter { it.category == VmSoftwareCategory.MEDIA }
            "GAMING" -> compatiblePackages.filter {
                it.category == VmSoftwareCategory.GAMING_RUNTIMES && (
                    it.title.contains("Steam", true) ||
                        it.title.contains("Heroic", true) ||
                        it.title.contains("Playnite", true) ||
                        it.title.contains("RetroArch", true) ||
                        it.title.contains("PPSSPP", true) ||
                        it.title.contains("GZDoom", true) ||
                        it.title.contains("OpenTTD", true) ||
                        it.title.contains("Mod", true)
                    )
            }
            "TOOLS" -> compatiblePackages.filter {
                it.category == VmSoftwareCategory.UTILITIES ||
                    it.category == VmSoftwareCategory.DEVELOPMENT ||
                    it.category == VmSoftwareCategory.OFFICE_GRAPHICS
            }
            "RUNTIMES" -> compatiblePackages.filter {
                it.category == VmSoftwareCategory.GAMING_RUNTIMES && !(
                    it.title.contains("Steam", true) ||
                        it.title.contains("Heroic", true) ||
                        it.title.contains("Playnite", true) ||
                        it.title.contains("RetroArch", true) ||
                        it.title.contains("PPSSPP", true) ||
                        it.title.contains("GZDoom", true) ||
                        it.title.contains("OpenTTD", true) ||
                        it.title.contains("Mod", true)
                    )
            }
            else -> compatiblePackages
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
            // Header with Clean App Store title & Downloads Queue Badge Button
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
                        modifier = Modifier.size(24.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Software Catalog",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${vm.name} • ${vm.architecture.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Downloads / Queue Badge Icon Button
                    IconButton(
                        onClick = { showDownloadsSheet = true },
                        modifier = Modifier.testTag("software_downloads_queue_btn")
                    ) {
                        BadgedBox(
                            badge = {
                                if (downloadedCountForVm > 0) {
                                    Badge { Text("$downloadedCountForVm") }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = "Downloads & Queue",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_vm_software_sheet")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close Catalog")
                    }
                }
            }

            // Slim Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search apps, runtimes, tools...", style = MaterialTheme.typography.bodySmall) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search", modifier = Modifier.size(18.dp)) },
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

            // Clean Category Chips: Recommended, Browsers, Media, Gaming, Tools, Runtimes
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val recCount = compatiblePackages.count { it in recommendedIds }
                val browserCount = compatiblePackages.count { it.category == VmSoftwareCategory.BROWSERS }
                val mediaCount = compatiblePackages.count { it.category == VmSoftwareCategory.MEDIA }
                val gamingCount = compatiblePackages.count {
                    it.category == VmSoftwareCategory.GAMING_RUNTIMES && (
                        it.title.contains("Steam", true) || it.title.contains("Heroic", true) ||
                            it.title.contains("Playnite", true) || it.title.contains("RetroArch", true) ||
                            it.title.contains("PPSSPP", true) || it.title.contains("GZDoom", true)
                        )
                }
                val toolCount = compatiblePackages.count {
                    it.category == VmSoftwareCategory.UTILITIES ||
                        it.category == VmSoftwareCategory.DEVELOPMENT ||
                        it.category == VmSoftwareCategory.OFFICE_GRAPHICS
                }
                val runtimeCount = compatiblePackages.size - browserCount - mediaCount - gamingCount - toolCount

                FilterChip(
                    selected = selectedFilter == "RECOMMENDED",
                    onClick = { selectedFilter = "RECOMMENDED" },
                    label = { Text("Recommended ($recCount)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_recommended")
                )
                FilterChip(
                    selected = selectedFilter == "BROWSERS",
                    onClick = { selectedFilter = "BROWSERS" },
                    label = { Text("Browsers ($browserCount)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_browsers")
                )
                FilterChip(
                    selected = selectedFilter == "MEDIA",
                    onClick = { selectedFilter = "MEDIA" },
                    label = { Text("Media ($mediaCount)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_media")
                )
                FilterChip(
                    selected = selectedFilter == "GAMING",
                    onClick = { selectedFilter = "GAMING" },
                    label = { Text("Gaming ($gamingCount)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_gaming")
                )
                FilterChip(
                    selected = selectedFilter == "TOOLS",
                    onClick = { selectedFilter = "TOOLS" },
                    label = { Text("Tools ($toolCount)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_tools")
                )
                FilterChip(
                    selected = selectedFilter == "RUNTIMES",
                    onClick = { selectedFilter = "RUNTIMES" },
                    label = { Text("Runtimes ($runtimeCount)", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("software_filter_runtimes")
                )
            }

            // Sleek Play Store–Style App Rows (LazyColumn)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = if (downloadedCountForVm > 0) 64.dp else 8.dp)
                ) {
                    items(visiblePackages, key = { it.name }) { pkg ->
                        val stateKey = "${vm.id}_${pkg.name}"
                        val state = softwareStates[stateKey] ?: VmSoftwareDownloadState(softwareId = pkg)
                        val titleToken = pkg.title.substringBefore(" (").trim().lowercase()
                        val matchedInstalled = installedAppsInPrefix.firstOrNull { app ->
                            val appLow = "${app.title} ${app.guestCommand}".lowercase()
                            titleToken.length >= 4 && (
                                appLow.contains(titleToken) ||
                                    titleToken.split(' ').firstOrNull { it.length >= 4 }?.let { firstWord ->
                                        appLow.contains(firstWord)
                                    } == true
                                )
                        }
                        PlayStoreAppRow(
                            pkg = pkg,
                            state = state,
                            isAlreadyInstalled = matchedInstalled != null,
                            onGetClick = { onDownloadAndAutoPackage(vm, pkg) },
                            onCancelClick = { onCancelDownload(vm.id, pkg) },
                            onOpenClick = {
                                if (matchedInstalled != null) {
                                    onRunInWine(vm, matchedInstalled.guestCommand)
                                } else {
                                    val fileName = state.localFilePath?.let { File(it).name }?.takeIf { it.isNotBlank() }
                                        ?: pkg.fileName
                                    onRunInWine(vm, fileName)
                                }
                            }
                        )
                    }
                }

                // Sticky Bottom Bar for Downloaded/Ready Installers
                if (downloadedCountForVm > 0) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "$downloadedCountForVm ready to install",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "Cached in Wine E:\\ & C:\\SnapVM_Apps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onSyncAllToWine(vm) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("install_all_software_btn")
                                ) {
                                    Text("Install All", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onSyncAllToWine(vm)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("open_viewer_software_btn")
                                ) {
                                    Text("Open Viewer", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Downloads / Queue Bottom Sheet
    if (showDownloadsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDownloadsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Downloads & Queue ($downloadedCountForVm)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = { showDownloadsSheet = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close Queue")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            onSyncAllToWine(vm)
                            showDownloadsSheet = false
                        },
                        modifier = Modifier.weight(1f).testTag("queue_sync_all_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sync All to Wine", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = {
                            onClearCache(vm.id)
                        },
                        enabled = downloadedCountForVm > 0,
                        modifier = Modifier.testTag("queue_clear_cache_btn")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear Cache", style = MaterialTheme.typography.labelSmall)
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(downloadedPackagesForVm, key = { it.name }) { pkg ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pkg.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = pkg.approxSizeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteSoftware(vm.id, pkg) },
                                    modifier = Modifier.size(48.dp).testTag("queue_delete_${pkg.name.lowercase()}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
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
private fun PlayStoreAppRow(
    pkg: VmSoftwarePackageId,
    state: VmSoftwareDownloadState,
    isAlreadyInstalled: Boolean = false,
    onGetClick: () -> Unit,
    onCancelClick: () -> Unit,
    onOpenClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (isAlreadyInstalled || state.isDownloaded) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(12.dp)
            )
            .testTag("app_row_${pkg.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Left: 40dp Rounded Category/App Icon Badge
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Center: Bold 1-line title, crisp 1-line subtitle, metadata tag
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = pkg.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = pkg.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val archTag = when {
                        "x86_64" in pkg.supportedArchs -> "x64"
                        "i386" in pkg.supportedArchs -> "x86"
                        else -> "x64"
                    }
                    Text(
                        text = "${pkg.approxSizeLabel} • $archTag",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (isAlreadyInstalled) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "Installed",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    } else if (state.isDownloaded) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "Ready",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            // Right: ONE smart pill button (Get -> Live MB/% + X -> Install -> Open)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.width(104.dp)
            ) {
                when {
                    state.isDownloading -> {
                        val mbDone = state.bytesDownloaded / 1_048_576L
                        val progressLabel = if (state.totalBytes > 0L) {
                            "${state.progressPercent}%"
                        } else if (mbDone > 0L) {
                            "${mbDone}MB"
                        } else {
                            "..."
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CircularProgressIndicator(
                                progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = progressLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                            IconButton(
                                onClick = onCancelClick,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(28.dp)
                                    .testTag("cancel_${pkg.name.lowercase()}")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel", modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                    isAlreadyInstalled -> {
                        FilledTonalButton(
                            onClick = onOpenClick,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .height(36.dp)
                                .testTag("open_${pkg.name.lowercase()}")
                        ) {
                            Text("Open", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                    state.isDownloaded -> {
                        Button(
                            onClick = onOpenClick,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .height(36.dp)
                                .testTag("install_${pkg.name.lowercase()}")
                        ) {
                            Text("Install", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                    else -> {
                        Button(
                            onClick = onGetClick,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .height(36.dp)
                                .testTag("get_${pkg.name.lowercase()}")
                        ) {
                            Text("Get", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
