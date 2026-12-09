package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.VmAssetCategory
import com.ruralerides.snapvm.engine.VmAssetId

/**
 * Filterable catalog of Pre-Built Downloadable VMs (Instant GUI desktops, full-size ARM64/x86_64
 * OS ISOs, security suites, server installers, and pre-installed QCOW2 images).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreBuiltVmCatalogContent(
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    onUpdateUrlOrHash: (VmAssetId, String, String) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    onPauseAssetDownload: (VmAssetId) -> Unit = {},
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    onCreateVmFromAsset: (VmAssetId, Boolean) -> Unit,
    onCreateBuiltInMicrodroidVm: ((Boolean) -> Unit)? = null,
    inSheetList: Boolean = false
) {
    val context = LocalContext.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // "ALL", "GUI_ONLY", or a VmAssetCategory name
    var selectedFilter by rememberSaveable { mutableStateOf("ALL") }

    val filteredAssets = remember(searchQuery, selectedFilter) {
        VmAssetId.downloadableVmEntries.filter { asset ->
            val matchesFilter = when (selectedFilter) {
                "ALL" -> true
                "GUI_ONLY" -> asset.hasGuiDesktop
                else -> asset.category.name == selectedFilter
            }
            val q = searchQuery.trim()
            val matchesQuery = q.isBlank() ||
                asset.title.contains(q, ignoreCase = true) ||
                asset.subtitle.contains(q, ignoreCase = true) ||
                asset.targetArch.contains(q, ignoreCase = true) ||
                asset.desktopEnvironment.contains(q, ignoreCase = true) ||
                asset.category.displayTitle.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    val groupedByCategory = remember(filteredAssets) {
        VmAssetCategory.entries
            .filter { it != VmAssetCategory.FIRMWARE_DRIVERS }
            .mapNotNull { cat ->
                val list = filteredAssets.filter { it.category == cat }
                if (list.isNotEmpty()) cat to list else null
            }
    }

    val headerBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.DesktopWindows,
                            contentDescription = "Pre-Built GUI VMs",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Pre-Made Windows, Ready QCOW2 & Linux Desktop VMs (${VmAssetId.downloadableVmEntries.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Organized into 7 dedicated categories: Pre-Made Windows & Win32 VMs, Pre-Installed Ready-to-Boot QCOW2 Disks, Protected AVF EL2 (pVM) ARM64 Linux Distros (Ferrochrome Debian, Alpine 3.21 pVM RootFS, Ubuntu 24.04 pVM RootFS, Debian 12 Raw), Instant-Boot Mini GUIs, ARM64 Desktops, x86_64 PC Desktops, and Kali Security.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            if (onCreateBuiltInMicrodroidVm != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = "Protected Microdroid EL2",
                                tint = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Built-In Protected Microdroid EL2 (0 MB Download • Instant pVM)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        Text(
                            text = "Boots your device's signed /apex/com.android.virt/etc/fs/microdroid.img directly on Qualcomm Gunyah / Google pKVM EL2 hardware — works even when CAPABILITY_NON_PROTECTED_VM=0 (Samsung S25+ / Snapdragon 8 Elite).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { onCreateBuiltInMicrodroidVm(false) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("create_builtin_microdroid_vm_btn")
                            ) {
                                Text("Add Protected pVM", style = MaterialTheme.typography.labelMedium)
                            }
                            Button(
                                onClick = { onCreateBuiltInMicrodroidVm(true) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("launch_builtin_microdroid_vm_btn")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Create & Boot EL2", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search Windows 11, Win10, WinPE, ReactOS, QCOW2, Mint, Ubuntu, Kali...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vm_catalog_search_input")
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedFilter == "ALL",
                    onClick = { selectedFilter = "ALL" },
                    label = { Text("All Categories (${VmAssetId.downloadableVmEntries.size})") },
                    modifier = Modifier.testTag("vm_catalog_filter_all")
                )
                FilterChip(
                    selected = selectedFilter == "GUI_ONLY",
                    onClick = { selectedFilter = "GUI_ONLY" },
                    label = { Text("GUI Desktops") },
                    leadingIcon = { Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("vm_catalog_filter_gui")
                )
                VmAssetCategory.entries
                    .filter { it != VmAssetCategory.FIRMWARE_DRIVERS }
                    .forEach { cat ->
                        val count = VmAssetId.downloadableVmEntries.count { it.category == cat }
                        FilterChip(
                            selected = selectedFilter == cat.name,
                            onClick = { selectedFilter = cat.name },
                            label = { Text("${cat.displayTitle} ($count)") },
                            modifier = Modifier.testTag("vm_catalog_filter_${cat.name}")
                        )
                    }
            }
        }
    }

    if (inSheetList) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("prebuilt_vm_catalog_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { headerBlock() }
            groupedByCategory.forEach { (category, assetsInCat) ->
                item(key = "cat_header_${category.name}") {
                    CatalogCategorySectionHeader(category = category, count = assetsInCat.size)
                }
                items(assetsInCat, key = { it.name }) { assetId ->
                    CatalogVmCard(
                        context = context,
                        assetId = assetId,
                        managedAssets = managedAssets,
                        onUpdateUrlOrHash = onUpdateUrlOrHash,
                        onDownloadAsset = onDownloadAsset,
                        onPauseAssetDownload = onPauseAssetDownload,
                        onCancelAssetDownload = onCancelAssetDownload,
                        onDeleteAsset = onDeleteAsset,
                        onCreateVmFromAsset = onCreateVmFromAsset
                    )
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            headerBlock()
            groupedByCategory.forEach { (category, assetsInCat) ->
                CatalogCategorySectionHeader(category = category, count = assetsInCat.size)
                assetsInCat.forEach { assetId ->
                    CatalogVmCard(
                        context = context,
                        assetId = assetId,
                        managedAssets = managedAssets,
                        onUpdateUrlOrHash = onUpdateUrlOrHash,
                        onDownloadAsset = onDownloadAsset,
                        onPauseAssetDownload = onPauseAssetDownload,
                        onCancelAssetDownload = onCancelAssetDownload,
                        onDeleteAsset = onDeleteAsset,
                        onCreateVmFromAsset = onCreateVmFromAsset
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogCategorySectionHeader(
    category: VmAssetCategory,
    count: Int
) {
    val subtitle = when (category) {
        VmAssetCategory.WINDOWS_PREMADE -> "Official Microsoft Windows 11/10/Server Eval ISOs (auto-creates 64 GB disk), WinPE Live Desktop & ReactOS Windows NT"
        VmAssetCategory.READY_TO_BOOT_QCOW2 -> "Pre-installed .qcow2 virtual hard disks — boots straight into OS login with zero installer wait"
        VmAssetCategory.PROTECTED_AVF_PVM -> "Protected AVF EL2 (pVM) & Ferrochrome ARM64 Linux distros — auto-unpacks .tar.gz into pvm_images/ for Gunyah/pKVM EL2"
        VmAssetCategory.GUI_FAST -> "Lightweight graphical live desktops (40 MB – 1.4 GB) that boot to a desktop in seconds"
        VmAssetCategory.ARM64_FULL_GUI -> "Native ARM64 graphical desktop operating systems for Snapdragon silicon"
        VmAssetCategory.X86_FULL_GUI -> "Full 64-bit PC graphical desktops (Mint Cinnamon, Zorin Windows-style UI, Debian, Ubuntu)"
        VmAssetCategory.SERVER_SECURITY_CLI -> "Offensive Security Kali Linux, Arch Linux, Ubuntu Server & minimal Virt systems"
        VmAssetCategory.FIRMWARE_DRIVERS -> "UEFI EDK2, SeaBIOS & Fedora VirtIO Windows drivers"
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = category.displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "$count VMs",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogVmCard(
    context: android.content.Context,
    assetId: VmAssetId,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    onUpdateUrlOrHash: (VmAssetId, String, String) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    onPauseAssetDownload: (VmAssetId) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    onCreateVmFromAsset: (VmAssetId, Boolean) -> Unit
) {
    val state = managedAssets[assetId] ?: ManagedVmAssetState(
        assetId = assetId,
        localFilePath = "",
        downloadUrl = assetId.defaultUrl,
        expectedSha256 = assetId.expectedSha256
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (assetId.hasGuiDesktop) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (assetId.hasGuiDesktop) Icons.Default.DesktopWindows else Icons.Default.Terminal,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = if (assetId.hasGuiDesktop) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = assetId.desktopEnvironment.ifBlank { if (assetId.hasGuiDesktop) "GUI Desktop" else "CLI Console" },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (assetId.hasGuiDesktop) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            if (assetId.targetArch.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = assetId.targetArch.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            if (assetId.approximateSizeLabel.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = assetId.approximateSizeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        AssetDownloaderCard(
            context = context,
            state = state,
            onUpdateUrlOrHash = { url, sha -> onUpdateUrlOrHash(assetId, url, sha) },
            onDownload = { onDownloadAsset(assetId) },
            onPause = { onPauseAssetDownload(assetId) },
            onCancel = { onCancelAssetDownload(assetId) },
            onDelete = { onDeleteAsset(assetId) },
            onCreateVmFromAsset = { onCreateVmFromAsset(assetId, false) },
            onCreateAndLaunchVm = { onCreateVmFromAsset(assetId, true) }
        )
    }
}

@Composable
fun PreBuiltVmCatalogSheet(
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    onUpdateUrlOrHash: (VmAssetId, String, String) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    onPauseAssetDownload: (VmAssetId) -> Unit = {},
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    onCreateVmFromAsset: (VmAssetId, Boolean) -> Unit,
    onCreateBuiltInMicrodroidVm: ((Boolean) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            dismissOnBackPress = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f))
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 8.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .fillMaxHeight(0.85f)
                    .testTag("prebuilt_vm_catalog_sheet"),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Pre-Built VM Library (GUI, Protected pVM & Full OS)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Download ready VMs, add to Machines, or launch desktop immediately",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("close_prebuilt_catalog_button")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close VM catalog")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    PreBuiltVmCatalogContent(
                        managedAssets = managedAssets,
                        onUpdateUrlOrHash = onUpdateUrlOrHash,
                        onDownloadAsset = onDownloadAsset,
                        onPauseAssetDownload = onPauseAssetDownload,
                        onCancelAssetDownload = onCancelAssetDownload,
                        onDeleteAsset = onDeleteAsset,
                        onCreateVmFromAsset = { id, launch ->
                            onCreateVmFromAsset(id, launch)
                            onDismiss()
                        },
                        onCreateBuiltInMicrodroidVm = onCreateBuiltInMicrodroidVm?.let { cb ->
                            { launch ->
                                cb(launch)
                                onDismiss()
                            }
                        },
                        inSheetList = true
                    )
                }
            }
        }
    }
}
