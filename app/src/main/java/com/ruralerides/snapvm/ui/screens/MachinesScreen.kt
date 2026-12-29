package com.ruralerides.snapvm.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.ruralerides.snapvm.engine.SnappyVmFeaturePack
import com.ruralerides.snapvm.engine.SystemToolsRunner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.LinearProgressIndicator
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.CvbiImportProgress
import com.ruralerides.snapvm.engine.DiskImageInfo
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.HealthFindingSeverity
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.viewmodel.DiskOperationProgress
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmBootHealthAdvisor
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogo
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogoKind
import com.ruralerides.snapvm.ui.components.SnapLogoBadgeStyle
import com.ruralerides.snapvm.ui.theme.LocalOsVisualTheme
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import com.ruralerides.snapvm.viewmodel.PickedSafFile
import com.ruralerides.snapvm.viewmodel.VmPerformanceTier

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MachinesScreen(
    virtualMachines: List<VirtualMachineEntity>,
    preFlightStatus: QemuPreFlightStatus,
    hostSpecs: HostSystemSpecs,
    processState: QemuProcessState,
    activeVmId: Int?,
    activePid: Int?,
    lastError: String?,
    osTheme: OsVisualTheme,
    onSelectOsTheme: (OsVisualTheme) -> Unit,
    createdLocalDisks: List<DiskImageInfo>,
    diskTargetDirectoryName: String,
    onPickDiskTargetDirectoryClick: () -> Unit,
    onResetDiskTargetDirectoryClick: () -> Unit,
    onCreateInlineVirtualDisk: (
        name: String,
        format: String,
        sizeGb: Int,
        clusterSizeKb: Int,
        preallocation: String,
        lazyRefcounts: Boolean
    ) -> Unit,
    onSelectExistingCreatedDisk: (DiskImageInfo) -> Unit,
    pendingPrimaryFile: PickedSafFile?,
    pendingDriverFile: PickedSafFile?,
    pendingCustomDriverFile: PickedSafFile? = null,
    pendingBiosFile: PickedSafFile?,
    pendingKernelFile: PickedSafFile?,
    pendingInitrdFile: PickedSafFile?,
    pendingDtbFile: PickedSafFile?,
    pendingSharedFolder: Pair<String, String>?,
    autoLinkedArm64Uefi: PickedSafFile?,
    autoLinkedX86Uefi: PickedSafFile?,
    autoLinkedSeaBios: PickedSafFile?,
    autoLinkedVirtioWinIso: PickedSafFile?,
    globalDefaultCustomDriverIso: PickedSafFile? = null,
    onClearCustomDriverIso: () -> Unit = {},
    onClearGlobalCustomDriverDefault: () -> Unit = {},
    onLaunchSafPicker: (SafPickerTarget) -> Unit,
    onLaunchSharedFolderPicker: () -> Unit,
    onClearPendingFiles: () -> Unit,
    onRefreshPreFlight: () -> Unit,
    onOpenSetupAndAssets: () -> Unit,
    onCreateRealWindowsVm: (com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.WindowsGeneration) -> Unit = {},
    onCreateHardenedBundlePreset: (com.ruralerides.snapvm.engine.QemuVmBundleManager.BundleOsPreset) -> Unit = {},
    onExportRealFirmwareRomKit: () -> Unit = {},
    onCreateVm: (CreateVmRequest) -> Unit,
    onUpdateVm: (VirtualMachineEntity) -> Unit,
    onCloneVm: (VirtualMachineEntity) -> Unit,
    onNativeSpeedBoost: (VirtualMachineEntity) -> Unit,
    onAutoOptimizeVm: (VirtualMachineEntity) -> Unit = {},
    onApplyPerformanceTier: (VirtualMachineEntity, VmPerformanceTier) -> Unit = { _, _ -> },
    onExportSnapVmConfig: (VirtualMachineEntity) -> Unit = {},
    onImportSnapVmClick: () -> Unit = {},
    onImportUtmClick: () -> Unit = {},
    onEnableAero3d: (VirtualMachineEntity) -> Unit = {},
    onLaunchVm: (VirtualMachineEntity) -> Unit,
    onQuickResumeSnapshot: (VirtualMachineEntity) -> Unit = {},
    onPauseVm: () -> Unit,
    onResumeVm: () -> Unit,
    onStopActiveVm: () -> Unit,
    onForceStopActiveVm: () -> Unit = onStopActiveVm,
    onResetVmNvram: (VirtualMachineEntity) -> Unit = {},
    onDeleteVmEntity: (VirtualMachineEntity) -> Unit,
    onBuildCliPreview: (VirtualMachineEntity) -> String,
    onMountIsoForVm: (VirtualMachineEntity) -> Unit,
    onMountDriversIsoForVm: (VirtualMachineEntity) -> Unit = onMountIsoForVm,
    onOpenSoftwareCatalogForVm: (VirtualMachineEntity) -> Unit = {},
    onMountVirtioDriversForVm: (VirtualMachineEntity) -> Unit = {},
    onMountCustomDriverIsoForVm: (VirtualMachineEntity) -> Unit = {},
    onEjectCustomDriverIsoForVm: (VirtualMachineEntity) -> Unit = {},
    onAttachVirtioDriversIso: () -> Unit = {},
    onEjectIsoForVm: (VirtualMachineEntity) -> Unit,
    onMountDiskForVm: (VirtualMachineEntity) -> Unit,
    onMountLocalDiskForVm: (VirtualMachineEntity, DiskImageInfo) -> Unit,
    cvbiImportProgress: CvbiImportProgress = CvbiImportProgress(),
    onImportCvbiClick: () -> Unit = {},
    onDismissCvbiStatus: () -> Unit = {},
    managedAssets: Map<VmAssetId, ManagedVmAssetState> = emptyMap(),
    onUpdateAssetUrlOrHash: (VmAssetId, String, String) -> Unit = { _, _, _ -> },
    onDownloadAsset: (VmAssetId) -> Unit = {},
    onCancelAssetDownload: (VmAssetId) -> Unit = {},
    onDeleteAsset: (VmAssetId) -> Unit = {},
    onCreateVmFromAsset: (VmAssetId, Boolean) -> Unit = { _, _ -> },
    onCreateBuiltInMicrodroidVm: ((Boolean) -> Unit)? = null,
    onDownloadAndAutoConfigureWine: (com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType) -> Unit = {},
    vmSoftwareStates: Map<String, com.ruralerides.snapvm.engine.VmSoftwareDownloadState> = emptyMap(),
    onRefreshSoftwareForVm: (Int) -> Unit = {},
    onDownloadWineSoftware: (VirtualMachineEntity, com.ruralerides.snapvm.engine.VmSoftwarePackageId) -> Unit = { _, _ -> },
    onDownloadWineStarterPack: (VirtualMachineEntity, com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType) -> Unit = { _, _ -> },
    onCreateWineEnvironment: (com.ruralerides.snapvm.engine.WineContainerConfig, VirtualMachineEntity, Boolean) -> Unit = { _, _, _ -> },
    openCreateVmRequested: Boolean = false,
    onConsumeOpenCreateVmRequest: () -> Unit = {},
    vmRuntimeErrors: Map<Int, List<com.ruralerides.snapvm.engine.ConsoleLogLine>> = emptyMap(),
    onClearVmRuntimeErrors: (Int) -> Unit = {},
    onCopyCrashReport: () -> Unit = {},
    onOpenDisplayTab: () -> Unit = {},
    onLaunchVmOptions: (VirtualMachineEntity, Boolean, Boolean) -> Unit = { vm, _, _ -> onLaunchVm(vm) },
    onSafe2dLaunch: (VirtualMachineEntity) -> Unit = { onLaunchVm(it) },
    onClearWarmBootTag: (VirtualMachineEntity) -> Unit = {},
    onCloneVmMode: (VirtualMachineEntity, Boolean) -> Unit = { vm, _ -> onCloneVm(vm) },
    onPinShortcut: (VirtualMachineEntity) -> Unit = {},
    onConvertVmDisk: (VirtualMachineEntity, String) -> Unit = { _, _ -> },
    onResizeLocalDisk: (String, Int) -> Unit = { _, _ -> },
    onCompactLocalDisk: (String) -> Unit = {},
    onCheckLocalDisk: (String) -> Unit = {},
    onRepairLocalDisk: (String) -> Unit = {},
    diskOperationProgress: DiskOperationProgress = DiskOperationProgress(),
    onCancelDiskOperation: () -> Unit = {},
    onDismissDiskOperation: () -> Unit = {},
    snapshots: List<com.ruralerides.snapvm.data.VmSnapshotEntity> = emptyList(),
    onToggleAutoCheckpoint: (VirtualMachineEntity, Boolean) -> Unit = { _, _ -> },
    onCreateSnapshotForVm: (Int, String, String) -> Unit = { _, _, _ -> },
    onRestoreSnapshot: (com.ruralerides.snapvm.data.VmSnapshotEntity) -> Unit = {},
    onDeleteSnapshot: (com.ruralerides.snapvm.data.VmSnapshotEntity) -> Unit = {},
    onExportSnapVmToDownloads: (VirtualMachineEntity, Boolean) -> Unit = { _, _ -> },
    onExportSnapVmPickSaf: (VirtualMachineEntity, Boolean) -> Unit = { _, _ -> },
    onExportUtmToDownloads: (VirtualMachineEntity, Boolean) -> Unit = { _, _ -> },
    onExportUtmPickSaf: (VirtualMachineEntity, Boolean) -> Unit = { _, _ -> },
    onLaunchVmInSlot2: (VirtualMachineEntity) -> Unit = {},
    onLaunchVmWithLuksPassphrase: (VirtualMachineEntity, String) -> Unit = { _, _ -> },
    onAuthenticateBiometric: (title: String, onSuccess: () -> Unit) -> Unit = { _, ok -> ok() },
    onToggleWidgetPin: (VirtualMachineEntity) -> Unit = {},
    onPauseAssetDownload: (VmAssetId) -> Unit = {},
    onGenerateWindowsUnattendedIso: (com.ruralerides.snapvm.engine.WindowsUnattendedConfig, (String) -> Unit) -> Unit = { _, _ -> },
    onGenerateLinuxCloudInitIso: (com.ruralerides.snapvm.engine.LinuxCloudInitConfig, (String) -> Unit) -> Unit = { _, _ -> },
    onResetUefiNvram: (Int) -> Unit = {},
    onRecommendHardware: (String, String) -> Triple<Int, Int, String>? = { _, _ -> null },
    onOpenAiAdvisor: () -> Unit = {},
    onOptimizeAllVms: () -> Unit = {},
    onCleanSockets: () -> Unit = {},
    onOpenVmInspector: (VirtualMachineEntity) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val machinesContext = LocalContext.current
    var favoriteIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(machinesContext) {
        favoriteIds = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { SnappyVmFeaturePack.loadFavoriteIds(machinesContext) }.getOrDefault(emptySet())
        }
    }
    var showCreateSheet by remember { mutableStateOf(false) }
    LaunchedEffect(openCreateVmRequested) {
        if (openCreateVmRequested) {
            onClearPendingFiles()
            showCreateSheet = true
            onConsumeOpenCreateVmRequest()
        }
    }
    var showVmCatalogSheet by remember { mutableStateOf(false) }
    var vmCategoryFilter by remember { mutableStateOf("ALL") }
    var selectedFolderTag by remember { mutableStateOf("ALL_FOLDERS") }
    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf("RECENT") }
    var editingVmId by remember { mutableStateOf<Int?>(null) }
    var viewingErrorsVmId by remember { mutableStateOf<Int?>(null) }
    var cloneDialogVm by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var diskManagerVmId by remember { mutableStateOf<Int?>(null) }
    var snapshotTimelineVmId by remember { mutableStateOf<Int?>(null) }
    var exportDialogVm by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var luksPromptTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var showAdbBridgeDialog by remember { mutableStateOf(false) }
    var adbStatusRefreshKey by remember { mutableStateOf(0) }
    val hasAnyMachinesModalOpen = showAdbBridgeDialog ||
        showCreateSheet ||
        editingVmId != null ||
        viewingErrorsVmId != null ||
        showVmCatalogSheet ||
        snapshotTimelineVmId != null ||
        exportDialogVm != null ||
        luksPromptTarget != null ||
        cloneDialogVm != null ||
        diskManagerVmId != null

    BackHandler(enabled = hasAnyMachinesModalOpen) {
        when {
            showAdbBridgeDialog -> {
                showAdbBridgeDialog = false
                adbStatusRefreshKey++
                onRefreshPreFlight()
            }
            viewingErrorsVmId != null -> viewingErrorsVmId = null
            luksPromptTarget != null -> luksPromptTarget = null
            cloneDialogVm != null -> cloneDialogVm = null
            diskManagerVmId != null -> diskManagerVmId = null
            exportDialogVm != null -> exportDialogVm = null
            snapshotTimelineVmId != null -> snapshotTimelineVmId = null
            showVmCatalogSheet -> showVmCatalogSheet = false
            editingVmId != null -> editingVmId = null
            showCreateSheet -> showCreateSheet = false
        }
    }

    val editingVm = remember(editingVmId, virtualMachines) {
        editingVmId?.let { id -> virtualMachines.firstOrNull { it.id == id } }
    }
    fun launchWithGuards(vm: VirtualMachineEntity, bypassWarm: Boolean, sandbox: Boolean) {
        val proceedAfterBiometric = {
            if (vm.luksEncrypted) {
                luksPromptTarget = vm
            } else {
                onLaunchVmOptions(vm, bypassWarm, sandbox)
            }
        }
        if (vm.biometricLocked) {
            onAuthenticateBiometric("Unlock ${vm.name}", proceedAfterBiometric)
        } else {
            proceedAfterBiometric()
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("machines_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            PreFlightBanner(
                preFlight = preFlightStatus,
                hostSpecs = hostSpecs,
                isImportingCvbi = cvbiImportProgress.isImporting,
                onRefreshPreFlight = onRefreshPreFlight,
                onOpenSetupAndAssets = onOpenSetupAndAssets,
                onCreateRealWindowsVm = onCreateRealWindowsVm,
                onCreateHardenedBundlePreset = onCreateHardenedBundlePreset,
                onExportRealFirmwareRomKit = onExportRealFirmwareRomKit,
                onOpenVmCatalogClick = { showVmCatalogSheet = true },
                onImportCvbiClick = onImportCvbiClick,
                onImportSnapVmClick = onImportSnapVmClick,
                onImportUtmClick = onImportUtmClick,
                adbStatusRefreshKey = adbStatusRefreshKey,
                onOpenAdbBridgeClick = { showAdbBridgeDialog = true },
                onCreateVmClick = {
                    onClearPendingFiles()
                    showCreateSheet = true
                }
            )
        }

        if (cvbiImportProgress.isImporting || cvbiImportProgress.statusMessage != null || cvbiImportProgress.error != null) {
            item {
                val isError = cvbiImportProgress.error != null
                val borderColor = if (isError) {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                            else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        )
                        .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                        .testTag("cvbi_import_status_card"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.FolderOpen,
                                contentDescription = "Vectras CVBI Import",
                                tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = when {
                                    isError -> cvbiImportProgress.error ?: "Import failed"
                                    cvbiImportProgress.isImporting -> cvbiImportProgress.statusMessage ?: "Importing Vectras .cvbi..."
                                    else -> cvbiImportProgress.statusMessage ?: "Vectras .cvbi imported"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (!cvbiImportProgress.isImporting) {
                            IconButton(
                                onClick = onDismissCvbiStatus
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss import status", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    if (cvbiImportProgress.isImporting) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "File: ${cvbiImportProgress.currentEntry} • ${cvbiImportProgress.filesExtracted} extracted (${cvbiImportProgress.bytesExtracted / (1024L * 1024L)} MB)",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (diskOperationProgress.isRunning || diskOperationProgress.isCompleted || diskOperationProgress.isError) {
            item {
                DiskOperationStatusBarCard(
                    progress = diskOperationProgress,
                    onCancel = onCancelDiskOperation,
                    onDismiss = onDismissDiskOperation
                )
            }
        }

        if (lastError != null) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
                        .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = "QEMU Error",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        if (virtualMachines.isEmpty()) {
            item {
                val tokens = LocalSnapVmThemeTokens.current
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .snapVmCardChrome(tokens)
                ) {
                    if (tokens.hasHeaderBar) {
                        SnapVmWindowHeaderStrip(
                            title = "Virtual Machine Library",
                            tokens = tokens
                        )
                    }
                    com.ruralerides.snapvm.ui.components.GuidedQuickStartCard(
                        engine = com.ruralerides.snapvm.engine.SnapUxModeAndAutoDefaultsEngine.WorkspaceEngine.QEMU,
                        onQuickStartClick = {
                            onClearPendingFiles()
                            showCreateSheet = true
                        },
                        secondaryActionLabel = "Browse Catalog",
                        onSecondaryActionClick = { showVmCatalogSheet = true },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Computer,
                            contentDescription = "No Virtual Machines",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "No Virtual Machines Configured",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tap 'New VM' to pick an OS Configuration Preset, configure BIOS/UEFI/Direct-Kernel bootloader, Vulkan/OpenGL GPU acceleration, and create a virtual disk image in any folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    onClearPendingFiles()
                                    showCreateSheet = true
                                },
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("empty_create_vm_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Create VM", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                            FilledTonalButton(
                                onClick = { showVmCatalogSheet = true },
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("empty_open_vm_catalog_button")
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("VM Catalog", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        } else {
            val windowsCount = virtualMachines.count { it.osFamily.equals("Windows", ignoreCase = true) }
            val linuxCount = virtualMachines.count { it.osFamily.equals("Linux", ignoreCase = true) }
            val otherCount = virtualMachines.count { !it.osFamily.equals("Windows", ignoreCase = true) && !it.osFamily.equals("Linux", ignoreCase = true) }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Configured Virtual Machines (${virtualMachines.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (windowsCount > 0 && (linuxCount > 0 || otherCount > 0)) {
                item {
                    val tokens = LocalSnapVmThemeTokens.current
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = vmCategoryFilter == "ALL",
                            onClick = { vmCategoryFilter = "ALL" },
                            label = { Text("All (${virtualMachines.size})") },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, vmCategoryFilter == "ALL"),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("filter_vms_all")
                        )
                        if (windowsCount > 0) {
                            FilterChip(
                                selected = vmCategoryFilter == "Windows",
                                onClick = { vmCategoryFilter = "Windows" },
                                label = { Text("Windows ($windowsCount)") },
                                leadingIcon = { Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, vmCategoryFilter == "Windows"),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("filter_vms_windows")
                            )
                        }
                        if (linuxCount > 0) {
                            FilterChip(
                                selected = vmCategoryFilter == "Linux",
                                onClick = { vmCategoryFilter = "Linux" },
                                label = { Text("Linux ($linuxCount)") },
                                leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, vmCategoryFilter == "Linux"),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("filter_vms_linux")
                            )
                        }
                        if (otherCount > 0) {
                            FilterChip(
                                selected = vmCategoryFilter == "Other",
                                onClick = { vmCategoryFilter = "Other" },
                                label = { Text("Other ($otherCount)") },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, vmCategoryFilter == "Other"),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("filter_vms_other")
                            )
                        }
                    }
                }
            }

            item {
                val tokens = LocalSnapVmThemeTokens.current
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search VMs by name, OS, arch, GPU, CPU...") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = "Search VMs")
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear Search")
                                }
                            }
                        },
                        singleLine = true,
                        shape = tokens.nestedPanelShape(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vm_search_input")
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = sortMode == "RECENT",
                            onClick = { sortMode = "RECENT" },
                            label = { Text("Recent") },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, sortMode == "RECENT"),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("vm_sort_recent")
                        )
                        FilterChip(
                            selected = sortMode == "NAME",
                            onClick = { sortMode = "NAME" },
                            label = { Text("Name") },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, sortMode == "NAME"),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("vm_sort_name")
                        )
                        FilterChip(
                            selected = sortMode == "RAM",
                            onClick = { sortMode = "RAM" },
                            label = { Text("RAM") },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, sortMode == "RAM"),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("vm_sort_ram")
                        )
                        FilledTonalButton(
                            onClick = onOpenAiAdvisor,
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("machines_ai_spec_advisor_btn")
                        ) {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("AI Spec Advisor", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onOptimizeAllVms,
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("machines_optimize_all_btn")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Optimize All", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onCleanSockets,
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("machines_clean_sockets_btn")
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clean Sockets", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            val folderTags = virtualMachines
                .mapNotNull { it.vmFolderTag.trim().takeIf(String::isNotBlank) }
                .distinct()
                .sorted()
            if (folderTags.isNotEmpty()) {
                item {
                    val tokens = LocalSnapVmThemeTokens.current
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = selectedFolderTag == "ALL_FOLDERS",
                            onClick = { selectedFolderTag = "ALL_FOLDERS" },
                            label = { Text("All Folders") },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, selectedFolderTag == "ALL_FOLDERS"),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("filter_folder_all")
                        )
                        folderTags.forEach { tag ->
                            FilterChip(
                                selected = selectedFolderTag == tag,
                                onClick = { selectedFolderTag = tag },
                                label = { Text("#$tag") },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, selectedFolderTag == tag),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("filter_folder_${tag.lowercase().replace(" ", "_")}")
                            )
                        }
                    }
                }
            }

            val categoryFiltered = when (vmCategoryFilter) {
                "Windows" -> virtualMachines.filter { it.osFamily.equals("Windows", ignoreCase = true) }
                "Linux" -> virtualMachines.filter { it.osFamily.equals("Linux", ignoreCase = true) }
                "Other" -> virtualMachines.filter { !it.osFamily.equals("Windows", ignoreCase = true) && !it.osFamily.equals("Linux", ignoreCase = true) }
                else -> virtualMachines
            }
            val folderFiltered = if (selectedFolderTag == "ALL_FOLDERS") {
                categoryFiltered
            } else {
                categoryFiltered.filter { it.vmFolderTag.equals(selectedFolderTag, ignoreCase = true) }
            }
            val queryTrimmed = searchQuery.trim().lowercase()
            val queryFiltered = if (queryTrimmed.isEmpty()) {
                folderFiltered
            } else {
                folderFiltered.filter { vm ->
                    vm.name.lowercase().contains(queryTrimmed) ||
                        vm.osFamily.lowercase().contains(queryTrimmed) ||
                        vm.architecture.lowercase().contains(queryTrimmed) ||
                        vm.vgaCard.lowercase().contains(queryTrimmed) ||
                        vm.cpuModel.lowercase().contains(queryTrimmed) ||
                        vm.vmFolderTag.lowercase().contains(queryTrimmed)
                }
            }
            val filteredList = when (sortMode) {
                "NAME" -> queryFiltered.sortedBy { it.name.lowercase() }
                "RAM" -> queryFiltered.sortedByDescending { it.ramLimitMb }
                else -> queryFiltered.sortedByDescending { it.id }
            }.sortedByDescending { it.id in favoriteIds }

            items(filteredList, key = { it.id }) { vm ->
                val isThisActive = activeVmId == vm.id
                val vmState = if (isThisActive) processState else QemuProcessState.STOPPED

                val vmErrCount = vmRuntimeErrors[vm.id]?.size ?: 0
                val safeCliPreview = remember(vm) {
                    runCatching { onBuildCliPreview(vm) }.getOrElse { err ->
                        "# Preview unavailable: ${err.message ?: "check engine configuration"}"
                    }
                }
                VmConfigCard(
                    vm = vm,
                    hostSpecs = hostSpecs,
                    preFlightStatus = preFlightStatus,
                    vmState = vmState,
                    activePid = if (isThisActive) activePid else null,
                    errorCount = vmErrCount,
                    cliPreview = safeCliPreview,
                    isFavorite = vm.id in favoriteIds,
                    onToggleFavorite = {
                        favoriteIds = SnappyVmFeaturePack.toggleFavoriteId(machinesContext, vm.id)
                    },
                    onOpenDeepInspector = { onOpenVmInspector(vm) },
                    onLaunch = { launchWithGuards(vm, false, false) },
                    onQuickResume = {
                        if (vm.biometricLocked) {
                            onAuthenticateBiometric("Unlock ${vm.name} Snapshot") { onQuickResumeSnapshot(vm) }
                        } else {
                            onQuickResumeSnapshot(vm)
                        }
                    },
                    onColdLaunch = { launchWithGuards(vm, true, false) },
                    onSandboxLaunch = { launchWithGuards(vm, true, true) },
                    onSafe2dLaunch = {
                        if (vm.biometricLocked) {
                            onAuthenticateBiometric("Unlock ${vm.name} (Safe 2D Boot)") { onSafe2dLaunch(vm) }
                        } else {
                            onSafe2dLaunch(vm)
                        }
                    },
                    onLaunchSlot2 = {
                        if (vm.biometricLocked) {
                            onAuthenticateBiometric("Unlock ${vm.name} (Slot 2)") { onLaunchVmInSlot2(vm) }
                        } else {
                            onLaunchVmInSlot2(vm)
                        }
                    },
                    onOpenSnapshots = { snapshotTimelineVmId = vm.id },
                    onToggleWidgetPin = { onToggleWidgetPin(vm) },
                    onClearWarmBoot = { onClearWarmBootTag(vm) },
                    onPause = onPauseVm,
                    onResume = onResumeVm,
                    onStop = onStopActiveVm,
                    onForceStop = onForceStopActiveVm,
                    onResetNvram = { onResetVmNvram(vm) },
                    onEdit = { editingVmId = vm.id },
                    onClone = { cloneDialogVm = vm },
                    onPinShortcut = { onPinShortcut(vm) },
                    onOpenDiskManager = { diskManagerVmId = vm.id },
                    onNativeSpeedBoost = { onNativeSpeedBoost(vm) },
                    onAutoOptimize = { onAutoOptimizeVm(vm) },
                    onApplyPerformanceTier = { tier -> onApplyPerformanceTier(vm, tier) },
                    onExportConfig = { exportDialogVm = vm },
                    onEnableAero3d = { onEnableAero3d(vm) },
                    onOpenErrorsWindow = { viewingErrorsVmId = vm.id },
                    onMountIso = { onMountIsoForVm(vm) },
                    onMountDriversIso = { onMountDriversIsoForVm(vm) },
                    onOpenSoftwareCatalog = { onOpenSoftwareCatalogForVm(vm) },
                    onMountVirtioDrivers = { onMountVirtioDriversForVm(vm) },
                    onEjectIso = { onEjectIsoForVm(vm) },
                    onMountDisk = { onMountDiskForVm(vm) },
                    onDelete = { onDeleteVmEntity(vm) }
                )
            }
        }
    }

    if (showCreateSheet) {
        CreateVmBottomSheet(
            hostSpecs = hostSpecs,
            preFlight = preFlightStatus,
            createdLocalDisks = createdLocalDisks,
            diskTargetDirectoryName = diskTargetDirectoryName,
            onPickDiskTargetDirectoryClick = onPickDiskTargetDirectoryClick,
            onResetDiskTargetDirectoryClick = onResetDiskTargetDirectoryClick,
            onCreateInlineVirtualDisk = onCreateInlineVirtualDisk,
            onSelectExistingCreatedDisk = onSelectExistingCreatedDisk,
            onSelectOsTheme = onSelectOsTheme,
            pickedPrimary = pendingPrimaryFile,
            pickedDriver = pendingDriverFile,
            pickedCustomDriver = pendingCustomDriverFile,
            pickedBios = pendingBiosFile,
            pickedKernel = pendingKernelFile,
            pickedInitrd = pendingInitrdFile,
            pickedDtb = pendingDtbFile,
            pickedSharedFolder = pendingSharedFolder,
            autoLinkedArm64Uefi = autoLinkedArm64Uefi,
            autoLinkedX86Uefi = autoLinkedX86Uefi,
            autoLinkedSeaBios = autoLinkedSeaBios,
            autoLinkedVirtioWinIso = autoLinkedVirtioWinIso,
            globalDefaultCustomDriverIso = globalDefaultCustomDriverIso,
            onClearCustomDriverIso = onClearCustomDriverIso,
            onClearGlobalCustomDriverDefault = onClearGlobalCustomDriverDefault,
            onPickFile = onLaunchSafPicker,
            onPickSharedFolder = onLaunchSharedFolderPicker,
            onAttachVirtioDriversIso = onAttachVirtioDriversIso,
            wineDownloadState = managedAssets[VmAssetId.PROTON_11_X86_64_ROOTFS],
            onDownloadAndAutoConfigureWine = onDownloadAndAutoConfigureWine,
            onDismiss = { showCreateSheet = false },
            onCreateVm = { req ->
                onCreateVm(req)
                showCreateSheet = false
            }
        )
    }

    editingVm?.let { target ->
        EditVmBottomSheet(
            vm = target,
            hostSpecs = hostSpecs,
            preFlight = preFlightStatus,
                createdLocalDisks = createdLocalDisks,
                onMountIsoClick = onMountIsoForVm,
                onMountDriversIsoClick = onMountDriversIsoForVm,
                onMountVirtioDriversClick = onMountVirtioDriversForVm,
                onMountCustomDriverIsoClick = onMountCustomDriverIsoForVm,
                onEjectCustomDriverIsoClick = onEjectCustomDriverIsoForVm,
                globalDefaultCustomDriverIsoName = globalDefaultCustomDriverIso?.displayName,
                onEjectIsoClick = onEjectIsoForVm,
                onMountDiskClick = onMountDiskForVm,
                onSelectLocalDiskClick = onMountLocalDiskForVm,
                onGenerateWindowsUnattendedIso = onGenerateWindowsUnattendedIso,
                onGenerateLinuxCloudInitIso = onGenerateLinuxCloudInitIso,
                onResetUefiNvram = onResetUefiNvram,
                onRecommendHardware = onRecommendHardware,
                onDismiss = { editingVmId = null },
                onSave = { updated ->
                    onUpdateVm(updated)
                    editingVmId = null
                }
        )
    }

    val errorTargetVm = viewingErrorsVmId?.let { id -> virtualMachines.firstOrNull { it.id == id } }
    if (errorTargetVm != null) {
        val isErrVmRunning = activeVmId == errorTargetVm.id &&
            (processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING)
        com.ruralerides.snapvm.ui.components.VmErrorsModalDialog(
            vmName = errorTargetVm.name,
            isRunning = isErrVmRunning,
            errors = vmRuntimeErrors[errorTargetVm.id].orEmpty(),
            onClearErrors = { onClearVmRuntimeErrors(errorTargetVm.id) },
            onCopyReport = onCopyCrashReport,
            onOpenLiveDisplay = onOpenDisplayTab,
            onDismiss = { viewingErrorsVmId = null },
            onRelaunchWithQemu = {
                val qemuVm = errorTargetVm.copy(engineType = com.ruralerides.snapvm.engine.VirtualizationEngineType.QEMU)
                onUpdateVm(qemuVm)
                onClearVmRuntimeErrors(errorTargetVm.id)
                viewingErrorsVmId = null
                onLaunchVm(qemuVm)
            },
            onOpenAdbBridge = {
                viewingErrorsVmId = null
                showAdbBridgeDialog = true
            }
        )
    }

    if (showAdbBridgeDialog) {
        com.ruralerides.snapvm.ui.components.AdbBridgeDialog(
            onDismiss = {
                showAdbBridgeDialog = false
                adbStatusRefreshKey++
                onRefreshPreFlight()
            }
        )
    }

    if (showVmCatalogSheet) {
        PreBuiltVmCatalogSheet(
            managedAssets = managedAssets,
            onUpdateUrlOrHash = onUpdateAssetUrlOrHash,
            onDownloadAsset = onDownloadAsset,
            onPauseAssetDownload = onPauseAssetDownload,
            onCancelAssetDownload = onCancelAssetDownload,
            onDeleteAsset = onDeleteAsset,
            onCreateVmFromAsset = onCreateVmFromAsset,
            onCreateBuiltInMicrodroidVm = onCreateBuiltInMicrodroidVm,
            onDismiss = { showVmCatalogSheet = false }
        )
    }

    val timelineVm = snapshotTimelineVmId?.let { id -> virtualMachines.firstOrNull { it.id == id } }
    if (timelineVm != null) {
        com.ruralerides.snapvm.ui.components.SnapshotTimelineDialog(
            vm = timelineVm,
            isVmRunning = activeVmId == timelineVm.id && processState == QemuProcessState.RUNNING,
            snapshots = snapshots,
            onToggleAutoCheckpoint = { enabled -> onToggleAutoCheckpoint(timelineVm, enabled) },
            onCreateCheckpoint = { tag, desc -> onCreateSnapshotForVm(timelineVm.id, tag, desc) },
            onRestoreCheckpoint = onRestoreSnapshot,
            onDeleteCheckpoint = onDeleteSnapshot,
            onDismiss = { snapshotTimelineVmId = null }
        )
    }

    exportDialogVm?.let { target ->
        com.ruralerides.snapvm.ui.components.ExportSnapVmPackageDialog(
            vm = target,
            onExportToDownloads = { includeDisk ->
                onExportSnapVmToDownloads(target, includeDisk)
                exportDialogVm = null
            },
            onPickSafDestination = { includeDisk ->
                onExportSnapVmPickSaf(target, includeDisk)
                exportDialogVm = null
            },
            onExportUtmToDownloads = { includeDisk ->
                onExportUtmToDownloads(target, includeDisk)
                exportDialogVm = null
            },
            onExportUtmPickSaf = { includeDisk ->
                onExportUtmPickSaf(target, includeDisk)
                exportDialogVm = null
            },
            onDismiss = { exportDialogVm = null }
        )
    }

    luksPromptTarget?.let { target ->
        com.ruralerides.snapvm.ui.components.LuksPassphrasePromptDialog(
            vmName = target.name,
            biometricAvailable = true,
            onUnlockWithBiometric = { onRecovered ->
                onAuthenticateBiometric("Decrypt ${target.name} LUKS Disk") {
                    onRecovered("snapvm-biometric-key-${target.id}")
                }
            },
            onSubmitPassphrase = { pass ->
                onLaunchVmWithLuksPassphrase(target, pass)
                luksPromptTarget = null
            },
            onDismiss = { luksPromptTarget = null }
        )
    }

    cloneDialogVm?.let { target ->
        AlertDialog(
            onDismissRequest = { cloneDialogVm = null },
            title = { Text("Clone '${target.name}'", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose how the cloned VM's virtual disk should be created:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            onCloneVmMode(target, true)
                            cloneDialogVm = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("clone_linked_cow_button")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("Linked Clone (Fast CoW)", fontWeight = FontWeight.Bold)
                            Text("Instant ~200 KB QCOW2 overlay backed by base disk", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            onCloneVmMode(target, false)
                            cloneDialogVm = null
                        },
                        modifier = Modifier.fillMaxWidth().testTag("clone_full_standalone_button")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("Full Clone (Standalone Copy)", fontWeight = FontWeight.Bold)
                            Text("Independent disk copy safely isolated from source", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = {
                OutlinedButton(onClick = { cloneDialogVm = null }) { Text("Cancel") }
            }
        )
    }

    val diskMgrVm = diskManagerVmId?.let { id -> virtualMachines.firstOrNull { it.id == id } }
    if (diskMgrVm != null) {
        val ctx = LocalContext.current
        val isLocalPath = diskMgrVm.primaryImageUri.isNotBlank() && !diskMgrVm.primaryImageUri.startsWith("content://")
        val inspectedSizes = remember(diskMgrVm.primaryImageUri, diskMgrVm.primaryImageSizeBytes) {
            if (isLocalPath) SystemToolsRunner.inspectDiskSizesWithQemuImgJson(ctx, diskMgrVm.primaryImageUri) else null
        }
        AlertDialog(
            onDismissRequest = { diskManagerVmId = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Disk Manager (qemu-img)", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${diskMgrVm.name} • ${diskMgrVm.primaryImageName.ifBlank { "No disk" }}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (inspectedSizes != null) {
                            "Format: ${diskMgrVm.primaryImageFormat} • Actual: ${DiskImageParser.formatSize(inspectedSizes.actualSizeBytes)} • Virtual: ${DiskImageParser.formatSize(inspectedSizes.virtualSizeBytes)}"
                        } else {
                            "Format: ${diskMgrVm.primaryImageFormat} • Size: ${DiskImageParser.formatSize(diskMgrVm.primaryImageSizeBytes)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!isLocalPath) {
                        Text(
                            text = "Disk is mounted via Android SAF URI. Create or attach a local disk in filesDir/disks to run in-place convert, resize, compact, or repair.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFAB00)
                        )
                    } else {
                        HorizontalDivider()
                        if (diskOperationProgress.isRunning || diskOperationProgress.isCompleted || diskOperationProgress.isError) {
                            DiskOperationStatusBarCard(
                                progress = diskOperationProgress,
                                onCancel = onCancelDiskOperation,
                                onDismiss = onDismissDiskOperation
                            )
                        }
                        Text("Convert Container Format & Auto-Attach", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("qcow2", "raw", "img", "vmdk", "vdi", "vhdx").forEach { fmt ->
                                FilledTonalButton(
                                    onClick = {
                                        onConvertVmDisk(diskMgrVm, fmt)
                                    },
                                    enabled = !diskOperationProgress.isRunning,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("disk_mgr_convert_$fmt")
                                ) {
                                    Text(".${fmt.uppercase()}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        HorizontalDivider()
                        Text("Resize & Maintenance", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onResizeLocalDisk(diskMgrVm.primaryImageUri, 8)
                                },
                                enabled = !diskOperationProgress.isRunning,
                                modifier = Modifier.testTag("disk_mgr_grow_8g")
                            ) { Text("+8 GB Grow", style = MaterialTheme.typography.labelSmall) }
                            OutlinedButton(
                                onClick = {
                                    onCompactLocalDisk(diskMgrVm.primaryImageUri)
                                },
                                enabled = !diskOperationProgress.isRunning,
                                modifier = Modifier.testTag("disk_mgr_compact")
                            ) { Text("Compact QCOW2", style = MaterialTheme.typography.labelSmall) }
                            OutlinedButton(
                                onClick = { onCheckLocalDisk(diskMgrVm.primaryImageUri) },
                                enabled = !diskOperationProgress.isRunning,
                                modifier = Modifier.testTag("disk_mgr_check")
                            ) { Text("Check", style = MaterialTheme.typography.labelSmall) }
                            OutlinedButton(
                                onClick = { onRepairLocalDisk(diskMgrVm.primaryImageUri) },
                                enabled = !diskOperationProgress.isRunning,
                                modifier = Modifier.testTag("disk_mgr_repair")
                            ) { Text("Repair", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { diskManagerVmId = null }) { Text("Done") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreFlightBanner(
    preFlight: QemuPreFlightStatus,
    hostSpecs: HostSystemSpecs,
    isImportingCvbi: Boolean,
    onRefreshPreFlight: () -> Unit,
    onOpenSetupAndAssets: () -> Unit,
    onCreateRealWindowsVm: (com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.WindowsGeneration) -> Unit,
    onCreateHardenedBundlePreset: (com.ruralerides.snapvm.engine.QemuVmBundleManager.BundleOsPreset) -> Unit = {},
    onExportRealFirmwareRomKit: () -> Unit,
    onOpenVmCatalogClick: () -> Unit,
    onImportCvbiClick: () -> Unit,
    onImportSnapVmClick: () -> Unit,
    onImportUtmClick: () -> Unit,
    adbStatusRefreshKey: Int,
    onOpenAdbBridgeClick: () -> Unit,
    onCreateVmClick: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    var showDiagnostics by remember { mutableStateOf(false) }
    var showImportMenu by remember { mutableStateOf(false) }
    var avfPermissionStatus by remember {
        mutableStateOf(
            com.ruralerides.snapvm.engine.AvfPermissionStatus(
                hasManageVirtualMachine = false,
                hasUseCustomVirtualMachine = false,
                isFullyEnabled = false
            )
        )
    }
    LaunchedEffect(context, adbStatusRefreshKey) {
        avfPermissionStatus = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                com.ruralerides.snapvm.engine.SnapVmAdbBridge.checkStatus(context)
            }.getOrDefault(avfPermissionStatus)
        }
    }
    val coreReady = preFlight.aarch64BinaryExists && preFlight.x8664BinaryExists && preFlight.bundledRomCount > 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens, isHighlighted = true)
    ) {
        if (tokens.hasHeaderBar) {
            SnapVmWindowHeaderStrip(
                title = "SnapVM Studio",
                subtitle = preFlight.recommendedAccel,
                tokens = tokens
            )
        }
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        Icon(
                            imageVector = if (coreReady) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (coreReady) MaterialTheme.colorScheme.secondary else Color(0xFFFFAB00),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (coreReady) "Engines Ready" else "Engine Check Needed",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "${hostSpecs.socLabel} • ${hostSpecs.cpuCoreCount} Cores • ${hostSpecs.totalRamMb} MB RAM",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { showDiagnostics = !showDiagnostics },
                        modifier = Modifier.testTag("toggle_preflight_details_button")
                    ) {
                        Icon(
                            imageVector = if (showDiagnostics) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (showDiagnostics) "Hide system diagnostics" else "Show system diagnostics",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onRefreshPreFlight,
                        modifier = Modifier.testTag("refresh_preflight_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Re-check native engines and /dev/kvm",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showDiagnostics || !coreReady) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val qemuModeLabel = if (preFlight.capabilities.supportsNativeSdl) "FULL SDL2+GL" else "HEADLESS"
                    PreFlightStatusRow(
                        label = "QEMU 11.1.4 ($qemuModeLabel) + Bundled ROM/BIOS/UEFI Pack",
                        ok = coreReady,
                        detail = "arm64:${if (preFlight.aarch64BinaryExists) "OK" else "NO"} • x64:${if (preFlight.x8664BinaryExists) "OK" else "NO"} • i386:${if (preFlight.i386BinaryExists) "OK" else "NO"} • ROMs:${preFlight.bundledRomCount}"
                    )
                    PreFlightStatusRow(
                        label = "3D Graphics (${hostSpecs.vulkanVersionLabel} / GLES ${hostSpecs.openGlEsVersion})",
                        ok = preFlight.virglServerExists || hostSpecs.vulkanSupported,
                        detail = if (preFlight.virglServerExists) "VirGL 3D + GL4ES READY" else "GLES ${hostSpecs.openGlEsVersion}"
                    )
                    PreFlightStatusRow(
                        label = "Android AVF / crosvm & /dev/kvm",
                        ok = preFlight.kvmAccessible || preFlight.avfSupported,
                        detail = if (preFlight.kvmAccessible) "KVM R/W (-accel kvm)" else "Native TCG (${preFlight.recommendedAccel})"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onCreateVmClick,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .heightIn(min = 48.dp)
                        .testTag("create_vm_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Create VM", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Create VM",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip
                    )
                }
                FilledTonalButton(
                    onClick = onOpenVmCatalogClick,
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.08f)
                        .heightIn(min = 48.dp)
                        .testTag("download_vms_catalog_button")
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = "VM Catalog", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "VM Catalog",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip
                    )
                }
                Box {
                    OutlinedButton(
                        onClick = { showImportMenu = true },
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("preflight_more_menu_button")
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Import and Assets", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = showImportMenu,
                        onDismissRequest = { showImportMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (isImportingCvbi) "Importing .cvbi..." else "Import Vectras .cvbi") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                            enabled = !isImportingCvbi,
                            onClick = {
                                showImportMenu = false
                                onImportCvbiClick()
                            },
                            modifier = Modifier.testTag("import_cvbi_button")
                        )
                        DropdownMenuItem(
                            text = { Text("Import .snapvm Package") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                            onClick = {
                                showImportMenu = false
                                onImportSnapVmClick()
                            },
                            modifier = Modifier.testTag("import_snapvm_button")
                        )
                        DropdownMenuItem(
                            text = { Text(if (isImportingCvbi) "Importing .utm..." else "Import UTM (.utm.zip / config.plist)") },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                            enabled = !isImportingCvbi,
                            onClick = {
                                showImportMenu = false
                                onImportUtmClick()
                            },
                            modifier = Modifier.testTag("import_utm_button")
                        )
                        DropdownMenuItem(
                            text = { Text("BIOS, ROMs & Engines") },
                            leadingIcon = { Icon(Icons.Default.Build, contentDescription = null) },
                            onClick = {
                                showImportMenu = false
                                onOpenSetupAndAssets()
                            },
                            modifier = Modifier.testTag("open_setup_assets_button")
                        )
                        DropdownMenuItem(
                            text = { Text("Export EDK2 / SeaBIOS ROM Kit (.zip)") },
                            leadingIcon = { Icon(Icons.Default.DeveloperBoard, contentDescription = null) },
                            onClick = {
                                showImportMenu = false
                                onExportRealFirmwareRomKit()
                            },
                            modifier = Modifier.testTag("export_real_firmware_rom_kit_menu_item")
                        )
                    }
                }
            }

            // Prominent One-Tap ADB Bridge & AVF Enabler right on the VM page
            FilledTonalButton(
                onClick = onOpenAdbBridgeClick,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("machines_open_adb_bridge_button")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Terminal,
                            contentDescription = "ADB Bridge Tool",
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Wireless ADB Bridge",
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (avfPermissionStatus.isFullyEnabled) "AVF / pKVM ready" else "AVF & Wireless Debugging",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (avfPermissionStatus.isFullyEnabled) Color(0x3310B981)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            )
                            .border(
                                1.dp,
                                if (avfPermissionStatus.isFullyEnabled) Color(0xFF10B981)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (avfPermissionStatus.isFullyEnabled) "AVF ACTIVE" else "OPEN ADB",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            color = if (avfPermissionStatus.isFullyEnabled) Color(0xFF10B981) else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Real SnapUEFI / SnapBIOS All-Windows Quick Builder (100% Real QEMU 11.1.4 — Zero Mockups)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        RoundedCornerShape(12.dp)
                    )
                    .padding(10.dp)
                    .testTag("real_all_windows_builder_card"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DesktopWindows,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "SnapUEFI / SnapBIOS • Windows",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "Bradley Callison",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = "Boots real Windows 95–11 & Linux on QEMU 11.1.4 with real EDK2 UEFI / SeaBIOS, BMP boot splash, SMBIOS, 3D graphics & VirtIO/QXL drivers. Tap a version to create a QCOW2 VM, then mount your ISO.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.WindowsGeneration.entries.forEach { gen ->
                        FilterChip(
                            selected = false,
                            onClick = { onCreateRealWindowsVm(gen) },
                            label = {
                                Text(
                                    text = "+ ${gen.shortLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, selected = false),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("quick_create_real_${gen.id.lowercase()}_chip")
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                Text(
                    text = "Self-Contained QEMU Bundles (Isolated ovmf_vars.fd + Atomic manifest.json)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.ruralerides.snapvm.engine.QemuVmBundleManager.BundleOsPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = false,
                            onClick = { onCreateHardenedBundlePreset(preset) },
                            label = {
                                Text(
                                    text = "+ ${preset.shortChipLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, selected = false),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("quick_create_bundle_${preset.id}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreFlightStatusRow(label: String, ok: Boolean, detail: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.secondary else Color(0xFFFFAB00),
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = if (ok) MaterialTheme.colorScheme.secondary else Color(0xFFFFAB00)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VmConfigCard(
    vm: VirtualMachineEntity,
    hostSpecs: HostSystemSpecs,
    preFlightStatus: QemuPreFlightStatus,
    vmState: QemuProcessState,
    activePid: Int?,
    errorCount: Int = 0,
    cliPreview: String,
    isFavorite: Boolean = false,
    onToggleFavorite: () -> Unit = {},
    onOpenDeepInspector: () -> Unit = {},
    onLaunch: () -> Unit,
    onQuickResume: () -> Unit = onLaunch,
    onColdLaunch: () -> Unit = onLaunch,
    onSandboxLaunch: () -> Unit = onLaunch,
    onSafe2dLaunch: () -> Unit = onLaunch,
    onLaunchSlot2: () -> Unit = {},
    onOpenSnapshots: () -> Unit = {},
    onToggleWidgetPin: () -> Unit = {},
    onClearWarmBoot: () -> Unit = {},
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onForceStop: () -> Unit = onStop,
    onResetNvram: () -> Unit = {},
    onEdit: () -> Unit,
    onClone: () -> Unit,
    onPinShortcut: () -> Unit = {},
    onOpenDiskManager: () -> Unit = {},
    onNativeSpeedBoost: () -> Unit,
    onAutoOptimize: () -> Unit = {},
    onApplyPerformanceTier: (VmPerformanceTier) -> Unit = {},
    onExportConfig: () -> Unit = {},
    onEnableAero3d: () -> Unit = {},
    onOpenErrorsWindow: () -> Unit = {},
    onMountIso: () -> Unit,
    onMountDriversIso: () -> Unit = onMountIso,
    onOpenSoftwareCatalog: () -> Unit = {},
    onMountVirtioDrivers: () -> Unit = {},
    onEjectIso: () -> Unit,
    onMountDisk: () -> Unit,
    onDelete: () -> Unit
) {
    var showCli by remember { mutableStateOf(false) }
    var showQuickTools by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    val activeOsTheme = LocalOsVisualTheme.current
    val tokens = LocalSnapVmThemeTokens.current

    val statusText = when (vmState) {
        QemuProcessState.RUNNING -> "● RUNNING"
        QemuProcessState.PAUSED -> "❚❚ PAUSED"
        QemuProcessState.STARTING -> "◌ STARTING"
        QemuProcessState.ERROR -> "▲ ERROR"
        QemuProcessState.STOPPED -> "○ STOPPED"
    }
    val statusColor = when (vmState) {
        QemuProcessState.RUNNING -> MaterialTheme.colorScheme.secondary
        QemuProcessState.PAUSED -> Color(0xFFFFAB00)
        QemuProcessState.STARTING -> MaterialTheme.colorScheme.primary
        QemuProcessState.ERROR -> MaterialTheme.colorScheme.error
        QemuProcessState.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val isWineEnv = remember(vm) { WineContainerConfigStore.isWineEnvironment(vm) }
    val bootHealth = remember(vm, hostSpecs, preFlightStatus) {
        VmBootHealthAdvisor.auditVm(vm, hostSpecs, preFlightStatus)
    }
    val activePerformanceTier = remember(vm.performancePreset, vm.cpuCores, vm.tcgTbSizeMb) {
        VmPerformanceTier.fromVm(vm)
    }
    val hasWarmState = !vm.warmBootSnapshotTag.isNullOrBlank() && vm.autoWarmResumeEnabled

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(
                tokens = tokens,
                isHighlighted = vmState == QemuProcessState.RUNNING,
                isError = vmState == QemuProcessState.ERROR
            )
            .testTag("vm_card_${vm.id}")
    ) {
        if (tokens.hasHeaderBar) {
            val stripTitle = when {
                isWineEnv -> "${vm.name} • Wine Env"
                activeOsTheme == OsVisualTheme.MACOS_AQUA -> "${vm.name}.app"
                activeOsTheme == OsVisualTheme.UBUNTU_YARU -> "${vm.name} • ${vm.osFamily}"
                activeOsTheme == OsVisualTheme.KALI_MATRIX -> "┌──(root㉿kali)-[~/vms/${vm.architecture}]"
                else -> "${vm.name} • ${vm.architecture.uppercase()}"
            }
            SnapVmWindowHeaderStrip(
                title = stripTitle,
                subtitle = if (isWineEnv) "WINE CONTAINER" else vm.engineType,
                tokens = tokens
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Clean Header: Custom-Themed OS/Engine Emblem + Title + Status Pills + Edit & Overflow Menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                val vmLogoKind = remember(vm.osFamily, vm.name, vm.engineType) {
                    SnapEcosystemLogoKind.forVm(vm.osFamily, vm.name, vm.engineType)
                }
                SnapEcosystemLogo(
                    kind = vmLogoKind,
                    size = 38.dp,
                    style = SnapLogoBadgeStyle.ROUNDED_BADGE,
                    contentDescription = "${vm.name} ${vmLogoKind.displayName} logo"
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(statusColor.copy(alpha = 0.16f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (activePid != null && vmState != QemuProcessState.STOPPED) "$statusText • $activePid" else statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isWineEnv) MaterialTheme.colorScheme.tertiaryContainer
                                    else MaterialTheme.colorScheme.secondaryContainer
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (isWineEnv) {
                                    "WINE ENV • ${vm.wineEnvironmentType.ifBlank { "USERSPACE" }}"
                                } else {
                                    "${vm.engineType} • ${vm.architecture}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isWineEnv) MaterialTheme.colorScheme.onTertiaryContainer
                                else MaterialTheme.colorScheme.onSecondaryContainer,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (hasWarmState) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF10B981).copy(alpha = 0.18f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "⚡ WARM",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF10B981),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Text(
                        text = vm.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = if (isWineEnv) {
                            "Userspace Wine Container • ${vm.displayResolution} • ${vm.box64DynarecPreset.ifBlank { "COMPATIBILITY" }}"
                        } else {
                            "${vm.cpuCores} vCPU • ${vm.ramLimitMb} MB • ${vm.vgaCard}${if (vm.enable3dAcceleration) " 3D" else ""} • ${vm.displayResolution}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(48.dp).testTag("favorite_vm_${vm.id}")
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                            contentDescription = if (isFavorite) "Unfavorite ${vm.name}" else "Favorite ${vm.name}",
                            tint = if (isFavorite) Color(0xFFFBBF24) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(48.dp).testTag("edit_vm_${vm.id}")
                    ) {
                        Icon(
                            imageVector = if (isWineEnv) Icons.Default.Tune else Icons.Default.Edit,
                            contentDescription = if (isWineEnv) "Configure Wine Environment" else "Edit VM",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.size(48.dp).testTag("more_actions_vm_${vm.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More VM Actions",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Deep Hypervisor Inspector") },
                                leadingIcon = { Icon(Icons.Default.DeveloperBoard, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenDeepInspector()
                                },
                                modifier = Modifier.testTag("deep_inspector_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Native Speed Boost") },
                                leadingIcon = { Icon(Icons.Default.Bolt, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNativeSpeedBoost()
                                },
                                modifier = Modifier.testTag("boost_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Snapshots Timeline") },
                                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenSnapshots()
                                },
                                modifier = Modifier.testTag("snapshots_timeline_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Disk Manager") },
                                leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenDiskManager()
                                },
                                modifier = Modifier.testTag("disk_manager_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Sandbox Boot (-snapshot)") },
                                leadingIcon = { Icon(Icons.Default.Security, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onSandboxLaunch()
                                },
                                modifier = Modifier.testTag("sandbox_boot_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Safe 2D Boot (-vga std)") },
                                leadingIcon = { Icon(Icons.Default.DesktopWindows, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onSafe2dLaunch()
                                },
                                modifier = Modifier.testTag("safe_2d_boot_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Launch in Dual-VM Slot 2") },
                                leadingIcon = { Icon(Icons.Default.DesktopWindows, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onLaunchSlot2()
                                },
                                modifier = Modifier.testTag("launch_slot2_vm_${vm.id}")
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Clone VM") },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onClone()
                                },
                                modifier = Modifier.testTag("clone_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text("Export .snapvm Config") },
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onExportConfig()
                                },
                                modifier = Modifier.testTag("export_snapvm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text(if (showCli) "Hide QEMU Command" else "Show QEMU Command") },
                                leadingIcon = { Icon(Icons.Default.Code, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showCli = !showCli
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Pin Home Shortcut") },
                                leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onPinShortcut()
                                },
                                modifier = Modifier.testTag("pin_shortcut_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text(if (vm.pinnedForWidget) "Unpin Home Widget" else "Pin to Home Widget") },
                                leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onToggleWidgetPin()
                                },
                                modifier = Modifier.testTag("pin_widget_vm_${vm.id}")
                            )
                            DropdownMenuItem(
                                text = { Text(if (errorCount > 0) "Runtime Errors ($errorCount)" else "Runtime Errors") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = if (errorCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenErrorsWindow()
                                },
                                modifier = Modifier.testTag("vm_errors_button_${vm.id}")
                            )
                            if (!isWineEnv) {
                                DropdownMenuItem(
                                    text = { Text("Reset UEFI NVRAM (ovmf_vars.fd)") },
                                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onResetNvram()
                                    },
                                    modifier = Modifier.testTag("reset_nvram_vm_${vm.id}")
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Delete VM", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onDelete()
                                },
                                modifier = Modifier.testTag("delete_vm_${vm.id}")
                            )
                        }
                    }
                }
            }

            // 2. Compact Media Summary (Disk + Mounted ISO with 1-tap Eject)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val context = LocalContext.current
                val diskSizeLabel = remember(vm.primaryImageUri, vm.primaryImageSizeBytes) {
                    if (vm.primaryImageFormat.equals("QCOW2", ignoreCase = true)) {
                        val parsed = runCatching {
                            SystemToolsRunner.inspectDiskSizesWithQemuImgJson(context, vm.primaryImageUri)
                        }.getOrNull()
                        if (parsed != null) {
                            "${vm.primaryImageName} (${DiskImageParser.formatSize(parsed.actualSizeBytes)} / ${DiskImageParser.formatSize(parsed.virtualSizeBytes)})"
                        } else {
                            "${vm.primaryImageName} (${DiskImageParser.formatSize(vm.primaryImageSizeBytes)})"
                        }
                    } else {
                        "${vm.primaryImageName} (${DiskImageParser.formatSize(vm.primaryImageSizeBytes)})"
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = diskSizeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!vm.driverIsoName.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Album, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "CD/ISO: ${vm.driverIsoName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onEjectIso,
                            modifier = Modifier.testTag("eject_iso_vm_${vm.id}")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Eject ISO", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                if (!vm.uefiBiosName.isNullOrBlank()) {
                    Text(
                        text = "BIOS: ${vm.uefiBiosName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 3. Actionable Alerts Only (Hidden when healthy so cards stay calm & uncluttered)
            if (bootHealth.hasBlockingIssue || bootHealth.canAutoOptimize || errorCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (bootHealth.hasBlockingIssue || bootHealth.canAutoOptimize) {
                        val healthColor = if (bootHealth.hasBlockingIssue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(healthColor.copy(alpha = 0.08f))
                                .border(1.dp, healthColor.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = bootHealth.findings.firstOrNull()?.title ?: "Health ${bootHealth.score}/100",
                                style = MaterialTheme.typography.labelSmall,
                                color = healthColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (bootHealth.canAutoOptimize) {
                                Spacer(modifier = Modifier.width(6.dp))
                                OutlinedButton(
                                    onClick = onAutoOptimize,
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("auto_optimize_vm_${vm.id}")
                                ) {
                                    Text("Fix", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    if (errorCount > 0) {
                        OutlinedButton(
                            onClick = onOpenErrorsWindow,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = "Runtime Errors", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("$errorCount", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 4. Clean 3-Button Action Bar: Software | Drivers | Tools ⌄
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenSoftwareCatalog,
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).testTag("open_software_catalog_vm_${vm.id}")
                ) {
                    Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Software", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
                FilledTonalButton(
                    onClick = if (isWineEnv) onEdit else onMountDriversIso,
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag(if (isWineEnv) "wine_config_button_${vm.id}" else "mount_drivers_iso_vm_${vm.id}")
                ) {
                    Icon(
                        imageVector = if (isWineEnv) Icons.Default.Tune else Icons.Default.Album,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isWineEnv) "Wine Config" else "Drivers",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                OutlinedButton(
                    onClick = { showQuickTools = !showQuickTools },
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).testTag("toggle_vm_tools_${vm.id}")
                ) {
                    Icon(
                        imageVector = if (showQuickTools) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Tools", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                }
            }

            // 5. Expandable Quick Tools Drawer (Performance Profile + Media + Quick Accelerators)
            AnimatedVisibility(visible = showQuickTools) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VmPerformanceTier.entries.forEach { tier ->
                            val tierSelected = activePerformanceTier == tier
                            FilterChip(
                                selected = tierSelected,
                                onClick = { onApplyPerformanceTier(tier) },
                                label = {
                                    Text(
                                        text = tier.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, tierSelected),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.weight(1f).testTag("vm_profile_${vm.id}_${tier.id.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onMountIso,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).testTag("mount_iso_vm_${vm.id}")
                        ) {
                            Icon(Icons.Default.Album, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (vm.driverIsoName.isNullOrBlank()) "Mount ISO" else "Swap ISO", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onMountDisk,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).testTag("mount_disk_vm_${vm.id}")
                        ) {
                            Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Mount Disk", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onMountVirtioDrivers,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).testTag("mount_virtio_drivers_vm_${vm.id}")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("VirtIO ISO", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onEnableAero3d,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).testTag("enable_aero_3d_vm_${vm.id}")
                        ) {
                            Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Aero 3D", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showCli) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF06090F))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = cliPreview,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // 6. Primary Footer Action: Clean Launch / Warm Resume or Pause + Stop
            if (vmState == QemuProcessState.RUNNING || vmState == QemuProcessState.PAUSED || vmState == QemuProcessState.STARTING) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (vmState == QemuProcessState.RUNNING) {
                        OutlinedButton(
                            onClick = onPause,
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pause", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    } else if (vmState == QemuProcessState.PAUSED) {
                        OutlinedButton(
                            onClick = onResume,
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Resume", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("stop_vm_button_${vm.id}")
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "Stop QEMU", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onForceStop,
                        shape = tokens.buttonShape(),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("force_stop_vm_button_${vm.id}")
                    ) {
                        Text(
                            "Force Stop",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = onLaunch,
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("launch_vm_button_${vm.id}")
                    ) {
                        Icon(
                            if (hasWarmState) Icons.Default.Bolt else Icons.Default.PlayArrow,
                            contentDescription = "Launch VM",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (hasWarmState) "Warm Resume (~3s)" else "Launch Machine",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (vm.lastQuickSnapshotTag.isNotBlank() && vm.primaryImageFormat.equals("QCOW2", true)) {
                        FilledTonalButton(
                            onClick = onQuickResume,
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("quick_resume_snapshot_${vm.id}")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = "Quick Resume Snapshot", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "Quick Resume (~2s • ${vm.lastQuickSnapshotTag})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false
                            )
                        }
                    }
                    if (hasWarmState) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onColdLaunch,
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).testTag("cold_boot_vm_${vm.id}")
                            ) {
                                Text("Cold Boot", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onClearWarmBoot,
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("clear_warm_vm_${vm.id}")
                            ) {
                                Text("Reset Warm", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}
