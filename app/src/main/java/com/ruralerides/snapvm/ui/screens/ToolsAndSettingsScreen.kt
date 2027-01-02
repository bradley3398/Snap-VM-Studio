package com.ruralerides.snapvm.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AppStorageBreakdown
import com.ruralerides.snapvm.engine.CvbiImportProgress
import com.ruralerides.snapvm.engine.DiskImageInfo
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.HealthFindingSeverity
import com.ruralerides.snapvm.engine.HostBenchmarkResult
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.LocalPortProbeResult
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.OnDemandEngineModuleStatus
import com.ruralerides.snapvm.engine.QemuBinaryProbeResult
import com.ruralerides.snapvm.engine.QemuBundledFileEntry
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.ThermalThrottleAction
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import com.ruralerides.snapvm.engine.ThermalThrottleStatus
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Usb
import com.ruralerides.snapvm.engine.SharedFolderFileItem
import com.ruralerides.snapvm.engine.UsbOtgDeviceInfo
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmBootHealthAdvisor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Album
import androidx.compose.material3.AlertDialog
import com.ruralerides.snapvm.engine.AdrenoGpuFamily
import com.ruralerides.snapvm.engine.AppUpdateManager
import com.ruralerides.snapvm.engine.AppUpdateUiState
import com.ruralerides.snapvm.engine.AudioLatencyMode
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.DisplayShaderFilter
import com.ruralerides.snapvm.engine.HostGpuProbeResult
import com.ruralerides.snapvm.engine.InstalledTurnipDriver
import com.ruralerides.snapvm.engine.SnappyCloudClient
import com.ruralerides.snapvm.engine.SnappyVmFeaturePack
import com.ruralerides.snapvm.engine.StudioCheatSheetCatalog
import com.ruralerides.snapvm.engine.TouchCalibrationConfig
import com.ruralerides.snapvm.engine.UtmBundleCodec
import com.ruralerides.snapvm.engine.UtmUpstreamStatus
import com.ruralerides.snapvm.viewmodel.CursorInputMode
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import com.ruralerides.snapvm.ui.components.AppUpdatesSettingsSection
import com.ruralerides.snapvm.ui.components.ExperimentalHypervisorsSettingsSection
import com.ruralerides.snapvm.ui.components.GpuDriversSettingsSection
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.MacTrafficLightDots
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.ui.theme.SnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.SnapVmUiCopy
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmSwitchColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import com.ruralerides.snapvm.core.wine.WineProfileEngine
import com.ruralerides.snapvm.ui.theme.themeTokensFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ToolsAndSettingsScreen(
    selectedSection: Int,
    onSelectSection: (Int) -> Unit,
    setupInitialSection: Int = 0,
    hostSpecs: HostSystemSpecs,
    preFlightStatus: QemuPreFlightStatus,
    onDemandModules: List<OnDemandEngineModuleStatus>,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    createdLocalDisks: List<DiskImageInfo>,
    qemuFileInventory: List<QemuBundledFileEntry>,
    storageBreakdown: AppStorageBreakdown,
    binaryProbeResults: List<QemuBinaryProbeResult>,
    binaryProbeRunning: Boolean,
    localPortProbes: List<LocalPortProbeResult>,
    qemuImgInfoOutput: String?,
    osTheme: OsVisualTheme,
    showWelcomeOnLaunch: Boolean,
    keepScreenOnWhenVmActive: Boolean,
    sustainedPerformanceMode: Boolean,
    autoFullscreenOnLaunch: Boolean,
    vncTargetFps: Int,
    vncTurboVideoMode: Boolean,
    diskTargetDirectoryName: String,
    onSelectOsTheme: (OsVisualTheme) -> Unit,
    onSetShowWelcomeOnLaunch: (Boolean) -> Unit,
    onReopenWelcomeScreen: () -> Unit,
    onSetKeepScreenOnWhenVmActive: (Boolean) -> Unit,
    onSetSustainedPerformanceMode: (Boolean) -> Unit,
    onSetAutoFullscreenOnLaunch: (Boolean) -> Unit,
    onSetTargetFps: (Int) -> Unit,
    onSetTurboVideo: (Boolean) -> Unit,
    onPickDiskTargetDirectoryClick: () -> Unit,
    onResetDiskTargetDirectoryClick: () -> Unit,
    onRunBinaryProbes: () -> Unit,
    onRunLocalPortScan: () -> Unit,
    onRunQemuImgInfo: (String) -> Unit,
    onReExtractAllQemuFiles: () -> Unit,
    onClearSafCache: () -> Unit,
    onClearTempFiles: () -> Unit,
    onExportFullDiagnostic: (Context) -> Unit,
    onRefreshCheck: () -> Unit,
    onRequestOnDemandModule: (String) -> Unit,
    onUpdateAssetUrlOrHash: (VmAssetId, String, String) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    cvbiImportProgress: CvbiImportProgress = CvbiImportProgress(),
    onImportCvbiClick: () -> Unit = {},
    onImportUtmClick: () -> Unit = {},
    onCreateVmFromAsset: (VmAssetId, Boolean) -> Unit = { _, _ -> },
    onCreateBuiltInMicrodroidVm: ((Boolean) -> Unit)? = null,
    onCreateVmClick: () -> Unit = {},
    savedVms: List<VirtualMachineEntity> = emptyList(),
    hostBenchmarkResult: HostBenchmarkResult? = null,
    hostBenchmarkRunning: Boolean = false,
    onRunHostBenchmark: () -> Unit = {},
    onAutoFixVm: (VirtualMachineEntity) -> Unit = {},
    onAutoFixAllVms: () -> Unit = {},
    onBoostAllVms: () -> Unit = {},
    onCheckLocalDisk: (String) -> Unit = {},
    onCompactLocalDisk: (String) -> Unit = {},
    useNativeSurfaceRenderer: Boolean = true,
    onToggleNativeSurfaceRenderer: () -> Unit = {},
    globalSpeedOverrideEnabled: Boolean = false,
    globalSpeedProfile: String = "TURBO_MAX",
    globalTcgTbSizeMb: Int = 512,
    globalDiskCacheMode: String = "unsafe",
    globalDiskAioMode: String = "threads",
    globalIoThreadEnabled: Boolean = true,
    globalPinPerformanceCores: Boolean = true,
    globalFastTrimDiscard: Boolean = true,
    globalRamPreallocEnabled: Boolean = false,
    startVmsMuted: Boolean = false,
    onSetGlobalSpeedOverrideEnabled: (Boolean) -> Unit = {},
    onSetGlobalSpeedProfile: (String) -> Unit = {},
    onSetGlobalTcgTbSizeMb: (Int) -> Unit = {},
    onSetGlobalDiskCacheMode: (String) -> Unit = {},
    onSetGlobalDiskAioMode: (String) -> Unit = {},
    onSetGlobalIoThreadEnabled: (Boolean) -> Unit = {},
    onSetGlobalPinPerformanceCores: (Boolean) -> Unit = {},
    onSetGlobalFastTrimDiscard: (Boolean) -> Unit = {},
    onSetGlobalRamPreallocEnabled: (Boolean) -> Unit = {},
    onSetStartVmsMuted: (Boolean) -> Unit = {},
    thermalThrottleEnabled: Boolean = true,
    thermalThresholdC: Float = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
    thermalThrottleAction: ThermalThrottleAction = ThermalThrottleAction.REDUCE_BOTH,
    thermalThrottledFps: Int = ThermalThrottleGovernor.DEFAULT_THROTTLED_FPS,
    thermalThrottledVcpuCap: Int = ThermalThrottleGovernor.DEFAULT_THROTTLED_VCPU_CAP,
    thermalThrottleStatus: ThermalThrottleStatus = ThermalThrottleStatus(),
    onSetThermalThrottleEnabled: (Boolean) -> Unit = {},
    onSetThermalThresholdC: (Float) -> Unit = {},
    onSetThermalThrottleAction: (ThermalThrottleAction) -> Unit = {},
    onSetThermalThrottledFps: (Int) -> Unit = {},
    onSetThermalThrottledVcpuCap: (Int) -> Unit = {},
    shareServerRunning: Boolean = false,
    shareServerGuestUrl: String = "",
    shareServerWebDavPath: String = "",
    shareServerFiles: List<SharedFolderFileItem> = emptyList(),
    shareServerRootLabel: String = "",
    onStartShareServer: () -> Unit = {},
    onStopShareServer: () -> Unit = {},
    onUploadUriToShareServer: (Uri) -> Unit = {},
    onDeleteShareServerFile: (String) -> Unit = {},
    usbDevices: List<UsbOtgDeviceInfo> = emptyList(),
    micCapturing: Boolean = false,
    micLevel: Float = 0f,
    onRefreshUsbDevices: () -> Unit = {},
    onRequestUsbPermission: (Int) -> Unit = {},
    onSetMicPassthrough: (Boolean) -> Unit = {},
    box64RunnerOutput: String? = null,
    onRunBox64QuickElf: (String, String) -> Unit = { _, _ -> },
    hostGpuProbe: HostGpuProbeResult = HostGpuProbeResult("Unknown GPU", AdrenoGpuFamily.NON_ADRENO, null, false),
    installedTurnipDrivers: List<InstalledTurnipDriver> = emptyList(),
    activeTurnipDriverId: String? = null,
    turnipTuDebugSysmem: Boolean = false,
    turnipAutoInstallBusy: Boolean = false,
    onCheckTurnipUpdates: () -> Unit = {},
    onImportCustomTurnip: () -> Unit = {},
    onSelectVulkanDriver: (String?) -> Unit = {},
    onDeleteVulkanDriver: (String) -> Unit = {},
    onSetTuDebugSysmem: (Boolean) -> Unit = {},
    arrSyncEnabled: Boolean = true,
    onSetArrSyncEnabled: (Boolean) -> Unit = {},
    hapticsEnabled: Boolean = true,
    onSetHapticsEnabled: (Boolean) -> Unit = {},
    autoSuspendOnLockEnabled: Boolean = true,
    onSetAutoSuspendOnLockEnabled: (Boolean) -> Unit = {},
    kioskPin: String = "0000",
    onSetKioskPin: (String) -> Unit = {},
    onCleanCacheAndSockets: () -> Unit = {},
    onImportSnapVmClick: () -> Unit = {},
    onExportCloudConfigBackupClick: () -> Unit = {},
    onImportCloudConfigBackupClick: () -> Unit = {},
    onBuildFolderToIsoClick: () -> Unit = {},
    onPauseAssetDownload: (VmAssetId) -> Unit = {},
    appUpdateState: AppUpdateUiState = AppUpdateManager.initialState(),
    appUpdateAutoCheckEnabled: Boolean = true,
    onCheckAppUpdates: () -> Unit = {},
    onSetAppUpdateAutoCheckEnabled: (Boolean) -> Unit = {},
    onPostAppUpdateNotification: () -> Unit = {},
    scalingMode: ResolutionScalingMode = ResolutionScalingMode.FIT_ASPECT,
    onSetScalingMode: (ResolutionScalingMode) -> Unit = {},
    cursorMode: CursorInputMode = CursorInputMode.DIRECT_TOUCH,
    onSetCursorMode: (CursorInputMode) -> Unit = {},
    pointerSpeedScale: Float = 1.4f,
    onSetPointerSpeedScale: (Float) -> Unit = {},
    touchCalibration: TouchCalibrationConfig = TouchCalibrationConfig(pointerSpeedScale = pointerSpeedScale),
    onUpdateTouchCalibration: ((TouchCalibrationConfig) -> TouchCalibrationConfig) -> Unit = {},
    onResetTouchCalibration: () -> Unit = {},
    utmUpstreamStatus: UtmUpstreamStatus = UtmUpstreamStatus(),
    onCheckUtmUpstream: () -> Unit = {},
    onQuickCreateUtmVm: (windowsArm64: Boolean) -> Unit = {},
    renderScale: Float = 1.0f,
    onSetRenderScale: (Float) -> Unit = {},
    displayShaderFilter: DisplayShaderFilter = DisplayShaderFilter.OFF,
    onSetDisplayShaderFilter: (DisplayShaderFilter) -> Unit = {},
    showPerfHudDefault: Boolean = true,
    onSetShowPerfHudDefault: (Boolean) -> Unit = {},
    autoBootAnyKeyEnabled: Boolean = true,
    onSetAutoBootAnyKeyEnabled: (Boolean) -> Unit = {},
    audioVolume: Float = 1.0f,
    onSetAudioVolume: (Float) -> Unit = {},
    audioLatencyMode: AudioLatencyMode = AudioLatencyMode.SMOOTH_ANTI_CRACKLE,
    onSetAudioLatencyMode: (AudioLatencyMode) -> Unit = {},
    onResetAllSettingsToDefaults: () -> Unit = {},
    isAdvancedMode: Boolean = false,
    onSetAdvancedMode: (Boolean) -> Unit = {},
    apiStatus: SnappyCloudClient.ApiOnlineStatus = SnappyCloudClient.ApiOnlineStatus.Idle(false),
    onCheckApiStatus: () -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("tools_settings_hub_root")
    ) {
        // Horizontal Category Bar for Tools, Settings, All QEMU Files, Assets, About + Create VM exit
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.surfaceColor)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AssistChip(
                onClick = onCreateVmClick,
                label = { Text("Create VM", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) },
                leadingIcon = {
                    Icon(
                        Icons.Default.AddCircleOutline,
                        contentDescription = "Create Virtual Machine",
                        modifier = Modifier.size(16.dp)
                    )
                },
                shape = tokens.buttonShape(),
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = tokens.chipSelectedContainerColor,
                    labelColor = tokens.chipSelectedLabelColor,
                    leadingIconContentColor = tokens.chipSelectedLabelColor
                ),
                border = snapVmFilterChipBorder(tokens, selected = true),
                modifier = Modifier.testTag("hub_create_vm_button")
            )
            FilterChip(
                selected = selectedSection == 0,
                onClick = { onSelectSection(0) },
                label = { Text("Tools", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp)) },
                shape = tokens.buttonShape(),
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selected = selectedSection == 0),
                modifier = Modifier.testTag("hub_tab_tools")
            )
            FilterChip(
                selected = selectedSection == 1,
                onClick = { onSelectSection(1) },
                label = { Text("Settings", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp)) },
                shape = tokens.buttonShape(),
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selected = selectedSection == 1),
                modifier = Modifier.testTag("hub_tab_settings")
            )
            FilterChip(
                selected = selectedSection == 2,
                onClick = { onSelectSection(2) },
                label = { Text("QEMU Files (${qemuFileInventory.size})", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp)) },
                shape = tokens.buttonShape(),
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selected = selectedSection == 2),
                modifier = Modifier.testTag("hub_tab_qemu_files")
            )
            FilterChip(
                selected = selectedSection == 3,
                onClick = { onSelectSection(3) },
                label = { Text("VMs, ISOs & Firmware", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp)) },
                shape = tokens.buttonShape(),
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selected = selectedSection == 3),
                modifier = Modifier.testTag("hub_tab_assets")
            )
            FilterChip(
                selected = selectedSection == 5,
                onClick = { onSelectSection(5) },
                label = { Text("Website, GitHub & Source", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp)) },
                shape = tokens.buttonShape(),
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selected = selectedSection == 5),
                modifier = Modifier.testTag("hub_tab_website_source")
            )
            FilterChip(
                selected = selectedSection == 4,
                onClick = { onSelectSection(4) },
                label = { Text("Licenses & About", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp)) },
                shape = tokens.buttonShape(),
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selected = selectedSection == 4),
                modifier = Modifier.testTag("hub_tab_about")
            )
        }

        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.5f))

        when (selectedSection) {
            0 -> ToolsSectionContent(
                context = context,
                hostSpecs = hostSpecs,
                preFlightStatus = preFlightStatus,
                savedVms = savedVms,
                createdLocalDisks = createdLocalDisks,
                storageBreakdown = storageBreakdown,
                binaryProbeResults = binaryProbeResults,
                binaryProbeRunning = binaryProbeRunning,
                localPortProbes = localPortProbes,
                qemuImgInfoOutput = qemuImgInfoOutput,
                cvbiImportProgress = cvbiImportProgress,
                hostBenchmarkResult = hostBenchmarkResult,
                hostBenchmarkRunning = hostBenchmarkRunning,
                onRunHostBenchmark = onRunHostBenchmark,
                onAutoFixVm = onAutoFixVm,
                onAutoFixAllVms = onAutoFixAllVms,
                onBoostAllVms = onBoostAllVms,
                onImportCvbiClick = onImportCvbiClick,
                onImportUtmClick = onImportUtmClick,
                onRunBinaryProbes = onRunBinaryProbes,
                onRunLocalPortScan = onRunLocalPortScan,
                onRunQemuImgInfo = onRunQemuImgInfo,
                onCheckLocalDisk = onCheckLocalDisk,
                onCompactLocalDisk = onCompactLocalDisk,
                onClearSafCache = onClearSafCache,
                onClearTempFiles = onClearTempFiles,
                onExportFullDiagnostic = { onExportFullDiagnostic(context) },
                onRefreshCheck = onRefreshCheck,
                onOpenWebsiteAndSource = { onSelectSection(5) },
                shareServerRunning = shareServerRunning,
                shareServerGuestUrl = shareServerGuestUrl,
                shareServerWebDavPath = shareServerWebDavPath,
                shareServerFiles = shareServerFiles,
                shareServerRootLabel = shareServerRootLabel,
                onStartShareServer = onStartShareServer,
                onStopShareServer = onStopShareServer,
                onUploadUriToShareServer = onUploadUriToShareServer,
                onDeleteShareServerFile = onDeleteShareServerFile,
                usbDevices = usbDevices,
                micCapturing = micCapturing,
                micLevel = micLevel,
                onRefreshUsbDevices = onRefreshUsbDevices,
                onRequestUsbPermission = onRequestUsbPermission,
                onSetMicPassthrough = onSetMicPassthrough,
                box64RunnerOutput = box64RunnerOutput,
                onRunBox64QuickElf = onRunBox64QuickElf,
                onCleanCacheAndSockets = onCleanCacheAndSockets,
                onImportSnapVmClick = onImportSnapVmClick,
                onExportCloudConfigBackupClick = onExportCloudConfigBackupClick,
                onImportCloudConfigBackupClick = onImportCloudConfigBackupClick,
                onBuildFolderToIsoClick = onBuildFolderToIsoClick,
                utmUpstreamStatus = utmUpstreamStatus,
                onCheckUtmUpstream = onCheckUtmUpstream,
                onQuickCreateUtmVm = onQuickCreateUtmVm,
                turnipReady = installedTurnipDrivers.isNotEmpty() || preFlightStatus.virglServerExists,
                apiStatus = apiStatus,
                onCheckApiStatus = onCheckApiStatus
            )

            1 -> SettingsSectionContent(
                context = context,
                hostSpecs = hostSpecs,
                storageBreakdown = storageBreakdown,
                osTheme = osTheme,
                showWelcomeOnLaunch = showWelcomeOnLaunch,
                keepScreenOnWhenVmActive = keepScreenOnWhenVmActive,
                sustainedPerformanceMode = sustainedPerformanceMode,
                autoFullscreenOnLaunch = autoFullscreenOnLaunch,
                vncTargetFps = vncTargetFps,
                vncTurboVideoMode = vncTurboVideoMode,
                useNativeSurfaceRenderer = useNativeSurfaceRenderer,
                startVmsMuted = startVmsMuted,
                diskTargetDirectoryName = diskTargetDirectoryName,
                globalSpeedOverrideEnabled = globalSpeedOverrideEnabled,
                globalSpeedProfile = globalSpeedProfile,
                globalTcgTbSizeMb = globalTcgTbSizeMb,
                globalDiskCacheMode = globalDiskCacheMode,
                globalDiskAioMode = globalDiskAioMode,
                globalIoThreadEnabled = globalIoThreadEnabled,
                globalPinPerformanceCores = globalPinPerformanceCores,
                globalFastTrimDiscard = globalFastTrimDiscard,
                globalRamPreallocEnabled = globalRamPreallocEnabled,
                onSelectOsTheme = onSelectOsTheme,
                onSetShowWelcomeOnLaunch = onSetShowWelcomeOnLaunch,
                onReopenWelcomeScreen = onReopenWelcomeScreen,
                onSetKeepScreenOnWhenVmActive = onSetKeepScreenOnWhenVmActive,
                onSetSustainedPerformanceMode = onSetSustainedPerformanceMode,
                onSetAutoFullscreenOnLaunch = onSetAutoFullscreenOnLaunch,
                onSetTargetFps = onSetTargetFps,
                onSetTurboVideo = onSetTurboVideo,
                onToggleNativeSurfaceRenderer = onToggleNativeSurfaceRenderer,
                onSetStartVmsMuted = onSetStartVmsMuted,
                onSetGlobalSpeedOverrideEnabled = onSetGlobalSpeedOverrideEnabled,
                onSetGlobalSpeedProfile = onSetGlobalSpeedProfile,
                onSetGlobalTcgTbSizeMb = onSetGlobalTcgTbSizeMb,
                onSetGlobalDiskCacheMode = onSetGlobalDiskCacheMode,
                onSetGlobalDiskAioMode = onSetGlobalDiskAioMode,
                onSetGlobalIoThreadEnabled = onSetGlobalIoThreadEnabled,
                onSetGlobalPinPerformanceCores = onSetGlobalPinPerformanceCores,
                onSetGlobalFastTrimDiscard = onSetGlobalFastTrimDiscard,
                onSetGlobalRamPreallocEnabled = onSetGlobalRamPreallocEnabled,
                onBoostAllVms = onBoostAllVms,
                onPickDiskTargetDirectoryClick = onPickDiskTargetDirectoryClick,
                onResetDiskTargetDirectoryClick = onResetDiskTargetDirectoryClick,
                thermalThrottleEnabled = thermalThrottleEnabled,
                thermalThresholdC = thermalThresholdC,
                thermalThrottleAction = thermalThrottleAction,
                thermalThrottledFps = thermalThrottledFps,
                thermalThrottledVcpuCap = thermalThrottledVcpuCap,
                thermalThrottleStatus = thermalThrottleStatus,
                onSetThermalThrottleEnabled = onSetThermalThrottleEnabled,
                onSetThermalThresholdC = onSetThermalThresholdC,
                onSetThermalThrottleAction = onSetThermalThrottleAction,
                onSetThermalThrottledFps = onSetThermalThrottledFps,
                onSetThermalThrottledVcpuCap = onSetThermalThrottledVcpuCap,
                hostGpuProbe = hostGpuProbe,
                installedTurnipDrivers = installedTurnipDrivers,
                activeTurnipDriverId = activeTurnipDriverId,
                turnipTuDebugSysmem = turnipTuDebugSysmem,
                turnipAutoInstallBusy = turnipAutoInstallBusy,
                onCheckTurnipUpdates = onCheckTurnipUpdates,
                onImportCustomTurnip = onImportCustomTurnip,
                onSelectVulkanDriver = onSelectVulkanDriver,
                onDeleteVulkanDriver = onDeleteVulkanDriver,
                onSetTuDebugSysmem = onSetTuDebugSysmem,
                arrSyncEnabled = arrSyncEnabled,
                onSetArrSyncEnabled = onSetArrSyncEnabled,
                hapticsEnabled = hapticsEnabled,
                onSetHapticsEnabled = onSetHapticsEnabled,
                autoSuspendOnLockEnabled = autoSuspendOnLockEnabled,
                onSetAutoSuspendOnLockEnabled = onSetAutoSuspendOnLockEnabled,
                kioskPin = kioskPin,
                onSetKioskPin = onSetKioskPin,
                onCleanCacheAndSockets = onCleanCacheAndSockets,
                onImportSnapVmClick = onImportSnapVmClick,
                onExportCloudConfigBackupClick = onExportCloudConfigBackupClick,
                onImportCloudConfigBackupClick = onImportCloudConfigBackupClick,
                onBuildFolderToIsoClick = onBuildFolderToIsoClick,
                appUpdateState = appUpdateState,
                appUpdateAutoCheckEnabled = appUpdateAutoCheckEnabled,
                onCheckAppUpdates = onCheckAppUpdates,
                onSetAppUpdateAutoCheckEnabled = onSetAppUpdateAutoCheckEnabled,
                onPostAppUpdateNotification = onPostAppUpdateNotification,
                preFlightStatus = preFlightStatus,
                onRefreshPreFlight = onRefreshCheck,
                scalingMode = scalingMode,
                onSetScalingMode = onSetScalingMode,
                cursorMode = cursorMode,
                onSetCursorMode = onSetCursorMode,
                pointerSpeedScale = pointerSpeedScale,
                onSetPointerSpeedScale = onSetPointerSpeedScale,
                touchCalibration = touchCalibration,
                onUpdateTouchCalibration = onUpdateTouchCalibration,
                onResetTouchCalibration = onResetTouchCalibration,
                renderScale = renderScale,
                onSetRenderScale = onSetRenderScale,
                displayShaderFilter = displayShaderFilter,
                onSetDisplayShaderFilter = onSetDisplayShaderFilter,
                showPerfHudDefault = showPerfHudDefault,
                onSetShowPerfHudDefault = onSetShowPerfHudDefault,
                autoBootAnyKeyEnabled = autoBootAnyKeyEnabled,
                onSetAutoBootAnyKeyEnabled = onSetAutoBootAnyKeyEnabled,
                audioVolume = audioVolume,
                onSetAudioVolume = onSetAudioVolume,
                audioLatencyMode = audioLatencyMode,
                onSetAudioLatencyMode = onSetAudioLatencyMode,
                onResetAllSettingsToDefaults = onResetAllSettingsToDefaults,
                isAdvancedMode = isAdvancedMode,
                onSetAdvancedMode = onSetAdvancedMode,
                onOpenLicensesAndAbout = { onSelectSection(4) }
            )

            2 -> QemuFilesInventorySection(
                preFlightStatus = preFlightStatus,
                qemuFileInventory = qemuFileInventory,
                onReExtractAllQemuFiles = onReExtractAllQemuFiles
            )

            3 -> SetupAndAssetsScreen(
                preFlightStatus = preFlightStatus,
                onDemandModules = onDemandModules,
                managedAssets = managedAssets,
                onRefreshCheck = onRefreshCheck,
                onRequestOnDemandModule = onRequestOnDemandModule,
                onUpdateAssetUrlOrHash = onUpdateAssetUrlOrHash,
                onDownloadAsset = onDownloadAsset,
                onPauseAssetDownload = onPauseAssetDownload,
                onCancelAssetDownload = onCancelAssetDownload,
                onDeleteAsset = onDeleteAsset,
                onCreateVmFromAsset = onCreateVmFromAsset,
                onCreateBuiltInMicrodroidVm = onCreateBuiltInMicrodroidVm,
                onCreateVmClick = onCreateVmClick,
                initialSection = setupInitialSection,
                showCreateVmButton = false
            )

            5 -> WebsiteAndSourceCodePortalSection()

            else -> SetupAndAssetsScreen(
                preFlightStatus = preFlightStatus,
                onDemandModules = onDemandModules,
                managedAssets = managedAssets,
                onRefreshCheck = onRefreshCheck,
                onRequestOnDemandModule = onRequestOnDemandModule,
                onUpdateAssetUrlOrHash = onUpdateAssetUrlOrHash,
                onDownloadAsset = onDownloadAsset,
                onPauseAssetDownload = onPauseAssetDownload,
                onCancelAssetDownload = onCancelAssetDownload,
                onDeleteAsset = onDeleteAsset,
                onCreateVmFromAsset = onCreateVmFromAsset,
                onCreateBuiltInMicrodroidVm = onCreateBuiltInMicrodroidVm,
                onCreateVmClick = onCreateVmClick,
                initialSection = 3,
                showCreateVmButton = false
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolsSectionContent(
    context: Context,
    hostSpecs: HostSystemSpecs,
    preFlightStatus: QemuPreFlightStatus,
    savedVms: List<VirtualMachineEntity>,
    createdLocalDisks: List<DiskImageInfo>,
    storageBreakdown: AppStorageBreakdown,
    binaryProbeResults: List<QemuBinaryProbeResult>,
    binaryProbeRunning: Boolean,
    localPortProbes: List<LocalPortProbeResult>,
    qemuImgInfoOutput: String?,
    cvbiImportProgress: CvbiImportProgress,
    hostBenchmarkResult: HostBenchmarkResult?,
    hostBenchmarkRunning: Boolean,
    onRunHostBenchmark: () -> Unit,
    onAutoFixVm: (VirtualMachineEntity) -> Unit,
    onAutoFixAllVms: () -> Unit,
    onBoostAllVms: () -> Unit,
    onImportCvbiClick: () -> Unit,
    onImportUtmClick: () -> Unit,
    onRunBinaryProbes: () -> Unit,
    onRunLocalPortScan: () -> Unit,
    onRunQemuImgInfo: (String) -> Unit,
    onCheckLocalDisk: (String) -> Unit,
    onCompactLocalDisk: (String) -> Unit,
    onClearSafCache: () -> Unit,
    onClearTempFiles: () -> Unit,
    onExportFullDiagnostic: () -> Unit,
    onRefreshCheck: () -> Unit,
    onOpenWebsiteAndSource: () -> Unit = {},
    shareServerRunning: Boolean = false,
    shareServerGuestUrl: String = "",
    shareServerWebDavPath: String = "",
    shareServerFiles: List<SharedFolderFileItem> = emptyList(),
    shareServerRootLabel: String = "",
    onStartShareServer: () -> Unit = {},
    onStopShareServer: () -> Unit = {},
    onUploadUriToShareServer: (Uri) -> Unit = {},
    onDeleteShareServerFile: (String) -> Unit = {},
    usbDevices: List<UsbOtgDeviceInfo> = emptyList(),
    micCapturing: Boolean = false,
    micLevel: Float = 0f,
    onRefreshUsbDevices: () -> Unit = {},
    onRequestUsbPermission: (Int) -> Unit = {},
    onSetMicPassthrough: (Boolean) -> Unit = {},
    box64RunnerOutput: String? = null,
    onRunBox64QuickElf: (String, String) -> Unit = { _, _ -> },
    onCleanCacheAndSockets: () -> Unit = {},
    onImportSnapVmClick: () -> Unit = {},
    onExportCloudConfigBackupClick: () -> Unit = {},
    onImportCloudConfigBackupClick: () -> Unit = {},
    onBuildFolderToIsoClick: () -> Unit = {},
    utmUpstreamStatus: UtmUpstreamStatus = UtmUpstreamStatus(),
    onCheckUtmUpstream: () -> Unit = {},
    onQuickCreateUtmVm: (windowsArm64: Boolean) -> Unit = {},
    turnipReady: Boolean = false,
    apiStatus: SnappyCloudClient.ApiOnlineStatus = SnappyCloudClient.ApiOnlineStatus.Idle(false),
    onCheckApiStatus: () -> Unit = {}
) {
    val tokens = LocalSnapVmThemeTokens.current
    var showCheatSheetDialog by remember { mutableStateOf(false) }
    val shareUploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onUploadUriToShareServer(uri)
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onSetMicPassthrough(true)
        }
    }
    var box64ElfPath by rememberSaveable { mutableStateOf("") }
    var box64ElfArgs by rememberSaveable { mutableStateOf("--version") }
    val toolCategories = remember {
        listOf("All Tools", "Bench & Speed", "VM Health & Fleet", "Disk & Binary", "Net & Storage")
    }
    var selectedCategory by rememberSaveable { mutableStateOf("All Tools") }
    fun showCat(cat: String) = selectedCategory == "All Tools" || selectedCategory == cat

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.backgroundColor)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            toolCategories.forEach { cat ->
                val isSel = selectedCategory == cat
                FilterChip(
                    selected = isSel,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                    shape = tokens.buttonShape(),
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                    modifier = Modifier.testTag("tool_cat_${cat.lowercase().replace(" ", "_").replace("&", "and")}")
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("tools_section_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                com.ruralerides.snapvm.ui.components.StudioSimpleProModeCard()
            }
            if (showCat("Net & Storage")) {
                item {
                    com.ruralerides.snapvm.ui.components.VisualStorageAndHygieneCard(
                        hasRunningVm = com.ruralerides.snapvm.engine.SnapDisplayPortPool.activeSessions.value.any {
                            it.engine == com.ruralerides.snapvm.engine.SnapDisplayPortPool.EngineKind.QEMU
                        }
                    )
                }
            }
            if (showCat("VM Health & Fleet")) {
                item {
                    com.ruralerides.snapvm.ui.components.DiagnosticAndProfileSharingCard()
                }
            }
            if (showCat("VM Health & Fleet")) {
                item {
                    val wineReady by androidx.compose.runtime.produceState(initialValue = false, context) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            Box64WineRootfsHelper.isWineRuntimeReady(context)
                        }
                    }
                    val readinessRows = remember(preFlightStatus, wineReady, turnipReady, apiStatus) {
                        SnappyVmFeaturePack.buildSubsystemReadinessReport(
                            preFlight = preFlightStatus,
                            wineInstalled = wineReady,
                            turnipReady = turnipReady,
                            apiStatus = apiStatus
                        )
                    }
                    ThemedToolCard(
                        headerTitle = "5-Point Subsystem Readiness",
                        headerSubtitle = "${readinessRows.count { it.ok }}/${readinessRows.size} online",
                        tokens = tokens,
                        highlighted = true
                    ) {
                        readinessRows.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (row.ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = if (row.ok) Color(0xFF10B981) else Color(0xFFF59E0B),
                                    modifier = Modifier.size(16.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(row.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text(row.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onCheckApiStatus,
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tools_check_ai_api_btn")
                            ) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Check AI API")
                            }
                            OutlinedButton(
                                onClick = onCleanCacheAndSockets,
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tools_clean_orphaned_sockets_btn")
                            ) {
                                Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Clean Orphaned Sockets")
                            }
                        }
                    }
                }
            }

            // 1. Host CPU & Memory Speed Benchmark (Bench & Speed)
            if (showCat("Bench & Speed")) {
                item {
                    ThemedToolCard(
                        headerTitle = "Host CPU & Memory Benchmark",
                        headerSubtitle = "${hostSpecs.cpuCoreCount} cores • ${hostSpecs.totalRamMb} MB",
                        tokens = tokens,
                        highlighted = true
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Speed, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("Host CPU & Memory Speed Benchmark", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "Runs multi-threaded ALU + 96 MB RAM copy pass to size TCG/vCPU budgets",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onRunHostBenchmark,
                                enabled = !hostBenchmarkRunning,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_run_benchmark_button")
                            ) {
                                if (hostBenchmarkRunning) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tokens.primaryActionContent)
                                } else {
                                    Text("Run Test", maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        if (hostBenchmarkResult != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .snapVmSunkenPanel(tokens)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                StorageMetricRow(
                                    "Multi-Core ALU (${hostBenchmarkResult.threadsUsed} threads)",
                                    String.format(Locale.US, "%.1f MOPS (%d ms)", hostBenchmarkResult.cpuScoreMops, hostBenchmarkResult.durationMs)
                                )
                                StorageMetricRow(
                                    "Memory Copy Throughput",
                                    String.format(Locale.US, "%.0f MB/s", hostBenchmarkResult.memoryBandwidthMbPerSec)
                                )
                                StorageMetricRow(
                                    "Recommended VM Budget",
                                    "${hostBenchmarkResult.recommendedProfile} • ${hostBenchmarkResult.recommendedTcgCores} vCPU • ${hostBenchmarkResult.recommendedTbSizeMb}M TB • ${hostBenchmarkResult.recommendedRamMb}M RAM"
                                )
                            }
                        }
                    }
                }

                // 1B. QEMU Capabilities & Acceleration Inspector
                item {
                    val caps = preFlightStatus.capabilities
                    ThemedToolCard(
                        headerTitle = "QEMU Acceleration & Capabilities",
                        headerSubtitle = if (preFlightStatus.kvmAccessible) "KVM Active" else "TCG + VirGL",
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Memory, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("QEMU Acceleration & Engine Capabilities", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("Live device kernel virtualization, VirGL/SWTPM & driver probe", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            IconButton(onClick = onRefreshCheck) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh capabilities")
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .snapVmSunkenPanel(tokens)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            StorageMetricRow("/dev/kvm Hypervisor", if (preFlightStatus.kvmAccessible) "ACCESSIBLE" else "Unavailable (TCG JIT)")
                            StorageMetricRow("Android AVF / crosvm", preFlightStatus.avfStatusSummary.ifBlank { "Checked" })
                            StorageMetricRow("Display Backends", caps.supportedDisplayBackends.joinToString(", ").ifBlank { "vnc" })
                            StorageMetricRow("Audio Backends", caps.supportedAudioBackends.joinToString(", ").ifBlank { "wav" })
                            StorageMetricRow("Extracted QEMU ROMs", "${preFlightStatus.bundledRomCount} files")
                            StorageMetricRow("SoC & Big-Core Mask", "${hostSpecs.socLabel} (${hostSpecs.bigCoreMaskHex})")
                        }
                    }
                }
            }

            // 2. VM Fleet Health Auditor & 1-Tap Optimizer (VM Health & Fleet)
            if (showCat("VM Health & Fleet")) {
                item {
                    ThemedToolCard(
                        headerTitle = "VM Fleet Health & Optimizer",
                        headerSubtitle = "${savedVms.size} VM(s)",
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("VM Fleet Health Auditor & Speed Tuner", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "Audits every saved VM for arch mismatches, safe LMK RAM caps, XP SeaBIOS/IDE, and Turbo I/O",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onAutoFixAllVms,
                                enabled = savedVms.isNotEmpty(),
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_auto_fix_all_vms_button")
                            ) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Auto-Fix Fleet", maxLines = 1, softWrap = false)
                            }
                            FilledTonalButton(
                                onClick = onBoostAllVms,
                                enabled = savedVms.isNotEmpty(),
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_boost_all_vms_button")
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Boost All Speed", maxLines = 1, softWrap = false)
                            }
                        }

                        if (savedVms.isEmpty()) {
                            Text(
                                text = "No VMs saved yet. Create or download a VM to audit and tune it here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            savedVms.forEach { vm ->
                                val report = remember(vm, hostSpecs, preFlightStatus) {
                                    VmBootHealthAdvisor.auditVm(vm, hostSpecs, preFlightStatus)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .snapVmSunkenPanel(tokens)
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${vm.name} (${report.score}/100 • ${report.badgeLabel})",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val firstFinding = report.findings.firstOrNull()
                                        Text(
                                            text = firstFinding?.title ?: "Optimal config (${com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine.formatVmSpecSummary(vm)})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (firstFinding?.severity == HealthFindingSeverity.WARNING) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (report.canAutoOptimize) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        FilledTonalButton(
                                            onClick = { onAutoFixVm(vm) },
                                            colors = snapVmTonalButtonColors(tokens),
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.testTag("tool_fix_vm_${vm.id}")
                                        ) {
                                            Text("Fix", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Vectras VM (.cvbi) Importer, QEMU Binary Prober, qemu-img Inspector (Disk & Binary)
            if (showCat("Disk & Binary")) {
                item {
                    ThemedToolCard(
                        headerTitle = "Vectras VM Importer (.cvbi)",
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("Vectras VM Importer (.cvbi)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "Unpacks Vectras .cvbi archives (rom-data.json + .qcow2/.img/.iso) into a ready-to-boot VM",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onImportCvbiClick,
                                enabled = !cvbiImportProgress.isImporting,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_import_cvbi_button")
                            ) {
                                if (cvbiImportProgress.isImporting) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tokens.primaryActionContent)
                                } else {
                                    Text("Import", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        if (!cvbiImportProgress.statusMessage.isNullOrBlank() || !cvbiImportProgress.error.isNullOrBlank()) {
                            Text(
                                text = cvbiImportProgress.error ?: cvbiImportProgress.statusMessage ?: "",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (cvbiImportProgress.error != null) MaterialTheme.colorScheme.error else tokens.primaryAccent
                            )
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "UTM Latest Upstream & Bundle Hub (utmapp/UTM)",
                        headerSubtitle = utmUpstreamStatus.latestVersionTag ?: "v4.6/4.7 Plist",
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.FolderOpen, contentDescription = "UTM Bundle", tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("UTM Release Checker & .utm.zip Hub", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        utmUpstreamStatus.errorMessage ?: utmUpstreamStatus.statusMessage,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (utmUpstreamStatus.errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = onCheckUtmUpstream,
                                enabled = !utmUpstreamStatus.checking,
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_check_utm_upstream_button")
                            ) {
                                if (utmUpstreamStatus.checking) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = "Check Latest UTM Release", modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Check UTM", maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        if (!utmUpstreamStatus.releaseNotesSummary.isNullOrBlank() || !utmUpstreamStatus.virtioWddmLatestTag.isNullOrBlank()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .snapVmSunkenPanel(tokens)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (!utmUpstreamStatus.releaseTitle.isNullOrBlank()) {
                                    StorageMetricRow("Release", "${utmUpstreamStatus.releaseTitle} (${utmUpstreamStatus.publishedAtIso?.take(10) ?: "live"})")
                                }
                                if (!utmUpstreamStatus.virtioWddmLatestTag.isNullOrBlank()) {
                                    StorageMetricRow("utmapp/virtio-gpu-wddm-dod", utmUpstreamStatus.virtioWddmLatestTag)
                                }
                                if (!utmUpstreamStatus.releaseNotesSummary.isNullOrBlank()) {
                                    Text(
                                        text = utmUpstreamStatus.releaseNotesSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = onImportUtmClick,
                                enabled = !cvbiImportProgress.isImporting,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_import_utm_button")
                            ) {
                                if (cvbiImportProgress.isImporting) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tokens.primaryActionContent)
                                } else {
                                    Text("Import .utm.zip", maxLines = 1, softWrap = false)
                                }
                            }
                            FilledTonalButton(
                                onClick = { onQuickCreateUtmVm(true) },
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_create_utm_win11_button")
                            ) {
                                Text("New UTM Win11 ARM64", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = { onQuickCreateUtmVm(false) },
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_create_utm_linux_button")
                            ) {
                                Text("New UTM Linux ARM64", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "QEMU Native Binary Prober",
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Terminal, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("QEMU Native Binary Prober", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("Executes --version against bundled ARM64 ELF binaries", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Button(
                                onClick = onRunBinaryProbes,
                                enabled = !binaryProbeRunning,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_run_binary_probe_button")
                            ) {
                                if (binaryProbeRunning) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tokens.primaryActionContent)
                                } else {
                                    Text("Probe", maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        if (binaryProbeResults.isEmpty()) {
                            Text(
                                text = "Tap Probe to execute libqemu-system-aarch64.so, x86_64, i386, user-mode translators, and qemu-img live on this device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            binaryProbeResults.forEach { res ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .snapVmSunkenPanel(tokens)
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (res.exitCode == 0) Icons.Default.CheckCircle else Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = if (res.exitCode == 0) Color(0xFF10B981) else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(res.binaryName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        Text(res.versionLine, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "qemu-img Disk Inspector & Maintenance",
                        tokens = tokens
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Storage, contentDescription = null, tint = tokens.primaryAccent)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("qemu-img Disk Inspector & Maintenance", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text("Run real libqemu-img.so info, integrity check, or safe QCOW2 compaction", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        if (createdLocalDisks.isEmpty()) {
                            Text(
                                text = "No local virtual disks created yet. Create a disk in the Disks tab to inspect, check, or compact it here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                createdLocalDisks.forEach { disk ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .snapVmSunkenPanel(tokens)
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "${disk.displayName} • ${disk.detectedFormat} (${DiskImageParser.formatSize(disk.physicalSizeBytes)})",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilledTonalButton(
                                                onClick = { onRunQemuImgInfo(disk.uriOrPath) },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.testTag("tool_inspect_disk_${disk.displayName}")
                                            ) {
                                                Text("Info", maxLines = 1, softWrap = false)
                                            }
                                            OutlinedButton(
                                                onClick = { onCheckLocalDisk(disk.uriOrPath) },
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.testTag("tool_check_disk_${disk.displayName}")
                                            ) {
                                                Text("Check", maxLines = 1, softWrap = false)
                                            }
                                            if (disk.detectedFormat.equals("QCOW2", ignoreCase = true)) {
                                                OutlinedButton(
                                                    onClick = { onCompactLocalDisk(disk.uriOrPath) },
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("tool_compact_disk_${disk.displayName}")
                                                ) {
                                                    Text("Compact", maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (!qemuImgInfoOutput.isNullOrBlank()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .snapVmSunkenPanel(tokens)
                                    .padding(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("qemu-img info output", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                                    IconButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("qemu-img info", qemuImgInfoOutput))
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy qemu-img info", modifier = Modifier.size(16.dp))
                                    }
                                }
                                Text(
                                    text = qemuImgInfoOutput,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "QEMU-User Linux ELF Runner",
                        headerSubtitle = "ARM64 User-Mode",
                        tokens = tokens
                    ) {
                        Column(modifier = Modifier.testTag("tools_box64_runner_card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Terminal, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("QEMU-User Linux ELF Runner", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "Runs standalone x86_64/i386/aarch64 Linux binaries via bundled QEMU user-mode translators",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = box64ElfPath,
                                onValueChange = { box64ElfPath = it },
                                label = { Text("Linux ELF Binary Path") },
                                placeholder = { Text("/data/user/0/.../my_x64_binary") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("tools_box64_path_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = box64ElfArgs,
                                    onValueChange = { box64ElfArgs = it },
                                    label = { Text("CLI Args") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("tools_box64_args_input")
                                )
                                Button(
                                    onClick = { onRunBox64QuickElf(box64ElfPath, box64ElfArgs) },
                                    enabled = box64ElfPath.isNotBlank(),
                                    colors = snapVmPrimaryButtonColors(tokens),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.testTag("tools_box64_run_button")
                                ) {
                                    Text("Run ELF", maxLines = 1, softWrap = false)
                                }
                            }
                            if (!box64RunnerOutput.isNullOrBlank()) {
                                Text(
                                    text = box64RunnerOutput,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .snapVmSunkenPanel(tokens)
                                        .padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 4. Loopback VM Service Port Scanner, Storage Cleaner, Website Portal (Net & Storage)
            if (showCat("Net & Storage")) {
                item {
                    ThemedToolCard(
                        headerTitle = "VM Service Port Scanner",
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Router, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("Local VM Service Port Scanner", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("Probes 127.0.0.1 VNC (:5900–5903), SPICE (:5930), RDP (:3389), SSH (:2222), HTTP (:8080)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            FilledTonalButton(
                                onClick = onRunLocalPortScan,
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_scan_vnc_ports_button")
                            ) {
                                Text("Scan", maxLines = 1, softWrap = false)
                            }
                        }

                        if (localPortProbes.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                localPortProbes.forEach { probe ->
                                    val bg = if (probe.isListening) tokens.chipSelectedContainerColor else tokens.chipUnselectedContainerColor
                                    val fg = if (probe.isListening) tokens.chipSelectedLabelColor else MaterialTheme.colorScheme.onSurfaceVariant
                                    Box(
                                        modifier = Modifier
                                            .clip(tokens.buttonShape())
                                            .background(bg)
                                            .border(0.8.dp, if (probe.isListening) tokens.primaryAccent else tokens.borderColor, tokens.buttonShape())
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = "${probe.serviceLabel} :${probe.port} ${if (probe.isListening) "OPEN (${probe.latencyMs}ms)" else "Closed"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = fg,
                                            fontWeight = if (probe.isListening) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "Host-to-Guest Shared Folder Server",
                        headerSubtitle = if (shareServerRunning) "HTTP + WebDAV LIVE" else "Stopped",
                        tokens = tokens,
                        highlighted = shareServerRunning
                    ) {
                        Column(modifier = Modifier.testTag("tools_share_server_card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.FolderShared, contentDescription = null, tint = tokens.primaryAccent)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text("Shared Folder Server (HTTP + WebDAV)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = if (shareServerRootLabel.isNotBlank()) "Root: $shareServerRootLabel" else "Drag-free Windows/Linux guest file transfer via QEMU SLIRP",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Button(
                                    onClick = { if (shareServerRunning) onStopShareServer() else onStartShareServer() },
                                    colors = snapVmPrimaryButtonColors(tokens),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.testTag("tools_share_toggle_button")
                                ) {
                                    Text(if (shareServerRunning) "Stop" else "Start", maxLines = 1, softWrap = false)
                                }
                            }

                            if (shareServerGuestUrl.isNotBlank() || shareServerWebDavPath.isNotBlank()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .snapVmSunkenPanel(tokens)
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text("Guest Browser URL: $shareServerGuestUrl", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                    Text("Windows WebDAV Map: $shareServerWebDavPath", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("Share URL", shareServerGuestUrl))
                                            },
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.testTag("tools_share_copy_url_button")
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Copy HTTP URL", maxLines = 1, softWrap = false)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("WebDAV Path", shareServerWebDavPath))
                                            },
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.testTag("tools_share_copy_webdav_button")
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Copy WebDAV", maxLines = 1, softWrap = false)
                                        }
                                        FilledTonalButton(
                                            onClick = { shareUploadLauncher.launch(arrayOf("*/*")) },
                                            colors = snapVmTonalButtonColors(tokens),
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.testTag("tools_share_upload_button")
                                        ) {
                                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Upload File", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { shareUploadLauncher.launch(arrayOf("*/*")) },
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.testTag("tools_share_upload_button")
                                ) {
                                    Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Upload File & Auto-Start Server", maxLines = 1, softWrap = false)
                                }
                            }

                            if (shareServerFiles.isNotEmpty()) {
                                shareServerFiles.take(8).forEach { fileItem ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .snapVmSunkenPanel(tokens)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${fileItem.name} (${DiskImageParser.formatSize(fileItem.sizeBytes)})",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        IconButton(
                                            onClick = { onDeleteShareServerFile(fileItem.name) },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete shared file", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "USB OTG Enumerator & Mic Bridge",
                        headerSubtitle = "${usbDevices.size} USB • ${if (micCapturing) "Mic LIVE" else "Mic Idle"}",
                        tokens = tokens
                    ) {
                        Column(modifier = Modifier.testTag("tools_usb_mic_card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Usb, contentDescription = null, tint = tokens.primaryAccent)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text("USB OTG Devices & Microphone Bridge", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text("Authorize USB-OTG peripherals and 16kHz PCM mic capture", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                FilledTonalButton(
                                    onClick = onRefreshUsbDevices,
                                    colors = snapVmTonalButtonColors(tokens),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.testTag("tools_usb_refresh_button")
                                ) {
                                    Text("Refresh", maxLines = 1, softWrap = false)
                                }
                            }

                            if (usbDevices.isEmpty()) {
                                Text(
                                    text = "No USB OTG peripherals detected. Connect a flash drive, DAC, or controller via OTG and tap Refresh.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                usbDevices.forEach { dev ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .snapVmSunkenPanel(tokens)
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(dev.displayLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = "VID:PID ${dev.vendorId}:${dev.productId} • ${if (dev.hasPermission) "Authorized" else "Needs Permission"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (!dev.hasPermission) {
                                            Button(
                                                onClick = { onRequestUsbPermission(dev.deviceId) },
                                                colors = snapVmPrimaryButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.testTag("tools_usb_allow_${dev.deviceId}")
                                            ) {
                                                Text("Allow", maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .snapVmSunkenPanel(tokens)
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Mic, contentDescription = null, tint = if (micCapturing) tokens.primaryAccent else MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text("Host Microphone Bridge (16kHz PCM)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = if (micCapturing) "Active • Input Level ${(micLevel * 100).toInt()}%" else "Requests RECORD_AUDIO only when enabled",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = micCapturing,
                                    onCheckedChange = { wantEnable ->
                                        if (!wantEnable) {
                                            onSetMicPassthrough(false)
                                        } else {
                                            val granted = ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (granted) {
                                                onSetMicPassthrough(true)
                                            } else {
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        }
                                    },
                                    colors = snapVmSwitchColors(tokens),
                                    modifier = Modifier.testTag("tools_mic_bridge_switch")
                                )
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "Storage Manager & Cache Cleaner",
                        headerSubtitle = DiskImageParser.formatSize(storageBreakdown.totalManagedBytes),
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.CleaningServices, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("Storage Manager & Cache Cleaner", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("Total App-Managed Storage: ${DiskImageParser.formatSize(storageBreakdown.totalManagedBytes)}", style = MaterialTheme.typography.labelSmall, color = tokens.primaryAccent)
                                }
                            }
                            IconButton(onClick = onRefreshCheck) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh storage stats")
                            }
                        }

                        StorageMetricRow("Virtual Disks (filesDir/disks)", DiskImageParser.formatSize(storageBreakdown.disksBytes))
                        StorageMetricRow("SAF Staged ISO/Disk Cache (${storageBreakdown.safCacheFileCount} files)", DiskImageParser.formatSize(storageBreakdown.safCacheBytes))
                        StorageMetricRow("QEMU Firmware & ROM Pack (${storageBreakdown.qemuShareFileCount} files)", DiskImageParser.formatSize(storageBreakdown.qemuShareBytes))
                        StorageMetricRow("Downloaded UEFI / VirtIO Assets", DiskImageParser.formatSize(storageBreakdown.assetsBytes))
                        StorageMetricRow("Temp Audio Streams & Screenshots", DiskImageParser.formatSize(storageBreakdown.tempAudioAndScreenshotsBytes))

                        val cacheScope = rememberCoroutineScope()
                        var shaderJitCacheBytes by remember { mutableLongStateOf(0L) }
                        var cacheClearBanner by remember { mutableStateOf<String?>(null) }
                        LaunchedEffect(storageBreakdown.totalManagedBytes) {
                            shaderJitCacheBytes = withContext(Dispatchers.IO) {
                                WineProfileEngine.measureAllTranslatorAndShaderCacheBytes(
                                    filesDir = context.filesDir,
                                    cacheDir = context.cacheDir
                                )
                            }
                        }
                        StorageMetricRow(
                            "Shared Wine/Mesa Shader & JIT Caches (DXVK/VKD3D/FEX/Box64)",
                            DiskImageParser.formatSize(shaderJitCacheBytes)
                        )
                        cacheClearBanner?.let { banner ->
                            Text(
                                text = banner,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.primaryAccent,
                                modifier = Modifier.testTag("settings_shader_cache_clear_status")
                            )
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onCleanCacheAndSockets,
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_clean_cache_sockets_button")
                            ) {
                                Text("Clean Cache & Sockets", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onClearSafCache,
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_clear_saf_cache_button")
                            ) {
                                Text("Clear SAF Cache", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onClearTempFiles,
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_clear_temp_files_button")
                            ) {
                                Text("Clean Audio/Shots", maxLines = 1, softWrap = false)
                            }
                            FilledTonalButton(
                                onClick = {
                                    cacheScope.launch(Dispatchers.IO) {
                                        val res = WineProfileEngine.clearAllTranslatorAndShaderCaches(
                                            filesDir = context.filesDir,
                                            cacheDir = context.cacheDir
                                        )
                                        val remaining = WineProfileEngine.measureAllTranslatorAndShaderCacheBytes(
                                            filesDir = context.filesDir,
                                            cacheDir = context.cacheDir
                                        )
                                        withContext(Dispatchers.Main) {
                                            shaderJitCacheBytes = remaining
                                            cacheClearBanner = if (res.filesDeleted > 0) {
                                                "Cleared ${res.filesDeleted} shader/JIT files (${DiskImageParser.formatSize(res.bytesReclaimed)} reclaimed)."
                                            } else {
                                                "DXVK, VKD3D, Mesa, FEX, and Box64 caches are already clean."
                                            }
                                            onRefreshCheck()
                                        }
                                    }
                                },
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_clear_shader_jit_caches_btn")
                            ) {
                                Icon(Icons.Default.CleaningServices, contentDescription = "Clear shader and JIT caches", modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Clear Shader & JIT Caches", maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = onExportFullDiagnostic,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("tool_export_diagnostic_button")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export Diagnostic", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "Portability, Folder-to-ISO & Cheat Sheet",
                        tokens = tokens
                    ) {
                        Text(
                            text = "Package Android folders into ISO 9660 CDs, import/export .snapvm & JSON cloud config backups, or search QEMU/Linux/Windows quick commands.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onBuildFolderToIsoClick,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_folder_to_iso_button")
                            ) {
                                Icon(Icons.Default.Album, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Folder -> ISO Maker", maxLines = 1, softWrap = false)
                            }
                            FilledTonalButton(
                                onClick = onImportSnapVmClick,
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_import_snapvm_button")
                            ) {
                                Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import .snapvm", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onExportCloudConfigBackupClick,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_export_cloud_backup_button")
                            ) {
                                Text("Export Config Backup", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onImportCloudConfigBackupClick,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_import_cloud_backup_button")
                            ) {
                                Text("Restore Config Backup", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = { showCheatSheetDialog = true },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_open_cheat_sheet_button")
                            ) {
                                Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("QEMU/OS Cheat Sheet", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "Website, GitHub & QEMU Source",
                        tokens = tokens
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        "Official Website, Public GitHub & Binary Source",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "Screenshots, GitHub Pages site (docs/index.html), and QEMU 11.1.4 + VirGL NDK build docs",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onOpenWebsiteAndSource,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tool_open_website_source_button")
                            ) {
                                Text("Open Portal", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCheatSheetDialog) {
        StudioCheatSheetDialog(onDismiss = { showCheatSheetDialog = false })
    }
}

@Composable
private fun ThemedToolCard(
    headerTitle: String,
    tokens: SnapVmThemeTokens,
    headerSubtitle: String? = null,
    highlighted: Boolean = false,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpand: (() -> Unit)? = null,
    headerTestTag: String? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens, isHighlighted = highlighted)
    ) {
        if (collapsible && onToggleExpand != null) {
            if (tokens.hasHeaderBar) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleExpand)
                        .then(if (headerTestTag != null) Modifier.testTag(headerTestTag) else Modifier),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SnapVmWindowHeaderStrip(
                            title = headerTitle,
                            subtitle = headerSubtitle,
                            tokens = tokens
                        )
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse $headerTitle" else "Expand $headerTitle",
                        tint = tokens.primaryAccent,
                        modifier = Modifier.padding(end = 12.dp).size(20.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleExpand)
                        .then(if (headerTestTag != null) Modifier.testTag(headerTestTag) else Modifier)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!headerSubtitle.isNullOrBlank()) {
                            Surface(
                                shape = tokens.buttonShape(),
                                color = tokens.primaryAccent.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = headerSubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.primaryAccent,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Icon(
                            imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (expanded) "Collapse $headerTitle" else "Expand $headerTitle",
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        } else if (tokens.hasHeaderBar) {
            SnapVmWindowHeaderStrip(
                title = headerTitle,
                subtitle = headerSubtitle,
                tokens = tokens
            )
        }
        AnimatedVisibility(visible = !collapsible || expanded) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsSectionContent(
    context: Context,
    hostSpecs: HostSystemSpecs,
    storageBreakdown: AppStorageBreakdown,
    osTheme: OsVisualTheme,
    showWelcomeOnLaunch: Boolean,
    keepScreenOnWhenVmActive: Boolean,
    sustainedPerformanceMode: Boolean,
    autoFullscreenOnLaunch: Boolean,
    vncTargetFps: Int,
    vncTurboVideoMode: Boolean,
    useNativeSurfaceRenderer: Boolean,
    startVmsMuted: Boolean,
    diskTargetDirectoryName: String,
    globalSpeedOverrideEnabled: Boolean,
    globalSpeedProfile: String,
    globalTcgTbSizeMb: Int,
    globalDiskCacheMode: String,
    globalDiskAioMode: String,
    globalIoThreadEnabled: Boolean,
    globalPinPerformanceCores: Boolean,
    globalFastTrimDiscard: Boolean,
    globalRamPreallocEnabled: Boolean,
    onSelectOsTheme: (OsVisualTheme) -> Unit,
    onSetShowWelcomeOnLaunch: (Boolean) -> Unit,
    onReopenWelcomeScreen: () -> Unit,
    onSetKeepScreenOnWhenVmActive: (Boolean) -> Unit,
    onSetSustainedPerformanceMode: (Boolean) -> Unit,
    onSetAutoFullscreenOnLaunch: (Boolean) -> Unit,
    onSetTargetFps: (Int) -> Unit,
    onSetTurboVideo: (Boolean) -> Unit,
    onToggleNativeSurfaceRenderer: () -> Unit,
    onSetStartVmsMuted: (Boolean) -> Unit,
    onSetGlobalSpeedOverrideEnabled: (Boolean) -> Unit,
    onSetGlobalSpeedProfile: (String) -> Unit,
    onSetGlobalTcgTbSizeMb: (Int) -> Unit,
    onSetGlobalDiskCacheMode: (String) -> Unit,
    onSetGlobalDiskAioMode: (String) -> Unit,
    onSetGlobalIoThreadEnabled: (Boolean) -> Unit,
    onSetGlobalPinPerformanceCores: (Boolean) -> Unit,
    onSetGlobalFastTrimDiscard: (Boolean) -> Unit,
    onSetGlobalRamPreallocEnabled: (Boolean) -> Unit,
    onBoostAllVms: () -> Unit,
    onPickDiskTargetDirectoryClick: () -> Unit,
    onResetDiskTargetDirectoryClick: () -> Unit,
    thermalThrottleEnabled: Boolean,
    thermalThresholdC: Float,
    thermalThrottleAction: ThermalThrottleAction,
    thermalThrottledFps: Int,
    thermalThrottledVcpuCap: Int,
    thermalThrottleStatus: ThermalThrottleStatus,
    onSetThermalThrottleEnabled: (Boolean) -> Unit,
    onSetThermalThresholdC: (Float) -> Unit,
    onSetThermalThrottleAction: (ThermalThrottleAction) -> Unit,
    onSetThermalThrottledFps: (Int) -> Unit,
    onSetThermalThrottledVcpuCap: (Int) -> Unit,
    hostGpuProbe: HostGpuProbeResult,
    installedTurnipDrivers: List<InstalledTurnipDriver>,
    activeTurnipDriverId: String?,
    turnipTuDebugSysmem: Boolean,
    turnipAutoInstallBusy: Boolean,
    onCheckTurnipUpdates: () -> Unit,
    onImportCustomTurnip: () -> Unit,
    onSelectVulkanDriver: (String?) -> Unit,
    onDeleteVulkanDriver: (String) -> Unit,
    onSetTuDebugSysmem: (Boolean) -> Unit,
    arrSyncEnabled: Boolean,
    onSetArrSyncEnabled: (Boolean) -> Unit,
    hapticsEnabled: Boolean,
    onSetHapticsEnabled: (Boolean) -> Unit,
    autoSuspendOnLockEnabled: Boolean,
    onSetAutoSuspendOnLockEnabled: (Boolean) -> Unit,
    kioskPin: String,
    onSetKioskPin: (String) -> Unit,
    onCleanCacheAndSockets: () -> Unit,
    onImportSnapVmClick: () -> Unit,
    onExportCloudConfigBackupClick: () -> Unit,
    onImportCloudConfigBackupClick: () -> Unit,
    onBuildFolderToIsoClick: () -> Unit,
    appUpdateState: AppUpdateUiState,
    appUpdateAutoCheckEnabled: Boolean,
    onCheckAppUpdates: () -> Unit,
    onSetAppUpdateAutoCheckEnabled: (Boolean) -> Unit,
    onPostAppUpdateNotification: () -> Unit,
    preFlightStatus: QemuPreFlightStatus,
    onRefreshPreFlight: () -> Unit,
    scalingMode: ResolutionScalingMode,
    onSetScalingMode: (ResolutionScalingMode) -> Unit,
    cursorMode: CursorInputMode,
    onSetCursorMode: (CursorInputMode) -> Unit,
    pointerSpeedScale: Float,
    onSetPointerSpeedScale: (Float) -> Unit,
    touchCalibration: TouchCalibrationConfig,
    onUpdateTouchCalibration: ((TouchCalibrationConfig) -> TouchCalibrationConfig) -> Unit,
    onResetTouchCalibration: () -> Unit,
    renderScale: Float,
    onSetRenderScale: (Float) -> Unit,
    displayShaderFilter: DisplayShaderFilter,
    onSetDisplayShaderFilter: (DisplayShaderFilter) -> Unit,
    showPerfHudDefault: Boolean,
    onSetShowPerfHudDefault: (Boolean) -> Unit,
    autoBootAnyKeyEnabled: Boolean,
    onSetAutoBootAnyKeyEnabled: (Boolean) -> Unit,
    audioVolume: Float,
    onSetAudioVolume: (Float) -> Unit,
    audioLatencyMode: AudioLatencyMode,
    onSetAudioLatencyMode: (AudioLatencyMode) -> Unit,
    onResetAllSettingsToDefaults: () -> Unit,
    isAdvancedMode: Boolean = false,
    onSetAdvancedMode: (Boolean) -> Unit = {},
    onOpenLicensesAndAbout: () -> Unit = {}
) {
    val requiresNotifPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    var notificationGranted by remember {
        mutableStateOf(
            if (requiresNotifPermission) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (requiresNotifPermission) {
                    notificationGranted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationGranted = granted
    }

    val tokens = LocalSnapVmThemeTokens.current
    val settingsCategories = remember {
        listOf(
            "All",
            "Appearance",
            "Display & Shaders",
            "Input & Controls",
            "Engine & Speed",
            "Boot & Hypervisors",
            "Audio & Power",
            "Thermal Guard",
            "GPU Drivers",
            "Storage & System",
            "Updates"
        )
    }
    var selectedCategory by rememberSaveable { mutableStateOf("All") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showCheatSheet by remember { mutableStateOf(false) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var kioskPinDraft by remember(kioskPin) { mutableStateOf(kioskPin) }

    // Cleanly collapsible sections so Settings stays scannable in "All" view
    var expandAppearance by rememberSaveable { mutableStateOf(true) }
    var expandDisplay by rememberSaveable { mutableStateOf(true) }
    var expandInput by rememberSaveable { mutableStateOf(false) }
    var expandEngineSpeed by rememberSaveable { mutableStateOf(false) }
    var expandBoot by rememberSaveable { mutableStateOf(false) }
    var expandAudioPower by rememberSaveable { mutableStateOf(false) }
    var expandThermal by rememberSaveable { mutableStateOf(false) }
    var expandStorage by rememberSaveable { mutableStateOf(false) }
    var expandPermissions by rememberSaveable { mutableStateOf(false) }

    val query = searchQuery.trim()
    fun matchesSection(cat: String, keywords: String): Boolean {
        val catOk = selectedCategory == "All" || selectedCategory == cat
        val queryOk = query.isBlank() || cat.contains(query, ignoreCase = true) || keywords.contains(query, ignoreCase = true)
        return catOk && queryOk
    }
    fun isExpandedFor(cat: String, localState: Boolean): Boolean {
        return selectedCategory == cat || query.isNotBlank() || localState
    }

    val allSectionsExpanded = expandAppearance && expandDisplay && expandInput &&
        expandEngineSpeed && expandBoot && expandAudioPower &&
        expandThermal && expandStorage && expandPermissions

    val showUpdates = matchesSection("Updates", "github release apk update notify version changelog")
    val showAdvancedModeCard = selectedCategory == "All" ||
        selectedCategory == "Appearance" ||
        (query.isNotBlank() && "advanced developer simple mode technical driver names box64 flags live logs".contains(query, ignoreCase = true))
    val showHypervisors = (selectedCategory == "All" || selectedCategory == "Boot & Hypervisors" || selectedCategory == "Engine & Speed") &&
        (query.isBlank() || "avf crosvm kvm gunyah phantom processes root adb hypervisor".contains(query, ignoreCase = true) || "boot & hypervisors".contains(query, ignoreCase = true))
    val showBootCard = matchesSection("Boot & Hypervisors", "auto boot any key cd dvd installer welcome startup preview uefi prompt")
    val showAppearance = matchesSection("Appearance", "themes os shell skin windows 11 xp 95 macos ubuntu kali accent colors")
    val showGpu = matchesSection("GPU Drivers", "turnip adreno vulkan zink virgl sysmem driver mesa")
    val showEngineSpeed = matchesSection("Engine & Speed", "vm speed tcg jit tb cache big cores iothread disk cache aio trim discard ram prealloc boost")
    val showDisplay = matchesSection("Display & Shaders", "fps refresh rate surfaceview rgb565 turbo render scale scaling fit stretch 1:1 shader crt xbrz pixel perf hud arr fullscreen")
    val showInput = matchesSection("Input & Controls", "cursor touch trackpad mouse pointer speed sensitivity haptics vibration kiosk pin")
    val showAudioPower = matchesSection("Audio & Power", "volume mute sound speaker audio latency crackle buffer screen on sustained performance lock suspend")
    val showThermal = matchesSection("Thermal Guard", "thermal throttle temperature celsius overheat vcpu fps battery")
    val showStorage = matchesSection("Storage & System", "disk folder saf internal cleanup cache sockets backup restore json snapvm iso permissions notifications battery reset defaults open source licenses credits")

    Column(modifier = Modifier.fillMaxSize()) {
        // Search Bar + Expand/Collapse All Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.backgroundColor)
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search settings (e.g. FPS, shader, trackpad, audio...)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_search_input")
                )
                if (selectedCategory == "All" && query.isBlank()) {
                    FilledTonalButton(
                        onClick = {
                            val target = !allSectionsExpanded
                            expandAppearance = target
                            expandDisplay = target
                            expandInput = target
                            expandEngineSpeed = target
                            expandBoot = target
                            expandAudioPower = target
                            expandThermal = target
                            expandStorage = target
                            expandPermissions = target
                        },
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("settings_expand_collapse_all")
                    ) {
                        Icon(
                            imageVector = if (allSectionsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (allSectionsExpanded) "Collapse All" else "Expand All",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (allSectionsExpanded) "Collapse" else "Expand", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.backgroundColor)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            settingsCategories.forEach { cat ->
                val isSel = selectedCategory == cat
                FilterChip(
                    selected = isSel,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                    shape = tokens.buttonShape(),
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                    modifier = Modifier.testTag("settings_cat_${cat.lowercase().replace(" ", "_").replace("&", "and")}")
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("settings_section_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (showThermal || showEngineSpeed || (showUpdates && showAppearance)) {
                item(key = "snapvm_v79_resource_focus") {
                    com.ruralerides.snapvm.ui.components.SnapResourceFocusCard()
                }
                item(key = "snapvm_github_unleashed_power_suite") {
                    com.ruralerides.snapvm.ui.components.GitHubUnleashedSettingsCard()
                }
            }
            if (!showUpdates && !showAdvancedModeCard && !showHypervisors && !showBootCard && !showAppearance &&
                !showGpu && !showEngineSpeed && !showDisplay && !showInput &&
                !showAudioPower && !showThermal && !showStorage
            ) {
                item {
                    ThemedToolCard(
                        headerTitle = "No Matching Settings",
                        tokens = tokens
                    ) {
                        Text(
                            text = "No settings matched \"$searchQuery\" in $selectedCategory.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedButton(
                            onClick = {
                                searchQuery = ""
                                selectedCategory = "All"
                            },
                            shape = tokens.buttonShape()
                        ) {
                            Text("Clear Search & Filters")
                        }
                    }
                }
            }

            // 0. Plain-English Simple Mode vs Advanced / Developer Mode
            if (showAdvancedModeCard) {
                item {
                    ThemedToolCard(
                        headerTitle = SnapVmUiCopy.ADVANCED_MODE_TITLE,
                        headerSubtitle = if (isAdvancedMode) "Developer Labels ON" else "Simple Plain-English UI",
                        tokens = tokens,
                        highlighted = isAdvancedMode
                    ) {
                        SettingsToggleRow(
                            title = SnapVmUiCopy.ADVANCED_MODE_TITLE,
                            subtitle = SnapVmUiCopy.ADVANCED_MODE_SUBTITLE,
                            checked = isAdvancedMode,
                            onCheckedChange = onSetAdvancedMode,
                            testTag = "settings_toggle_advanced_mode"
                        )
                        OutlinedButton(
                            onClick = onOpenLicensesAndAbout,
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("settings_open_credits_licenses_btn")
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open-Source Credits & Licenses", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // 1. Display, Refresh & AGSL Shaders
            if (showDisplay) {
                item {
                    ThemedToolCard(
                        headerTitle = "Display, Scaling & Shaders",
                        headerSubtitle = "$vncTargetFps FPS • ${displayShaderFilter.label}",
                        tokens = tokens,
                        collapsible = true,
                        expanded = isExpandedFor("Display & Shaders", expandDisplay),
                        onToggleExpand = { expandDisplay = !expandDisplay },
                        headerTestTag = "settings_header_display"
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = tokens.primaryAccent)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Host Display Supports: ${hostSpecs.supportedRefreshRatesHz.joinToString(" / ")} Hz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        Text("Default Screen Refresh Target", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(30, 60, 90, 120, 144).forEach { fps ->
                                val isSel = vncTargetFps == fps
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetTargetFps(fps) },
                                    label = { Text("$fps FPS", maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_fps_$fps")
                                )
                            }
                        }

                        Text("Default Viewport Scaling Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ResolutionScalingMode.entries.forEach { mode ->
                                val isSel = scalingMode == mode
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetScalingMode(mode) },
                                    label = { Text(mode.label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_scaling_${mode.name.lowercase()}")
                                )
                            }
                        }

                        Text("Render Resolution Scale", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1.0f to "1.0x Native Sharp", 0.75f to "0.75x Fast Upscale").forEach { (scale, label) ->
                                val isSel = kotlin.math.abs(renderScale - scale) < 0.05f
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetRenderScale(scale) },
                                    label = { Text(label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_render_scale_${(scale * 100).roundToInt()}")
                                )
                            }
                        }

                        Text("Display Shader Filter (Android 13+ AGSL)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            DisplayShaderFilter.entries.forEach { filter ->
                                val isSel = displayShaderFilter == filter
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetDisplayShaderFilter(filter) },
                                    label = { Text(filter.label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_shader_${filter.name.lowercase()}")
                                )
                            }
                        }
                        Text(
                            text = displayShaderFilter.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        SettingsToggleRow(
                            title = "Hardware NativeDisplaySurfaceView",
                            subtitle = "Zero-recomposition SurfaceView blitter for smooth 60–144 FPS guest video",
                            checked = useNativeSurfaceRenderer,
                            onCheckedChange = { onToggleNativeSurfaceRenderer() },
                            testTag = "settings_toggle_native_surface"
                        )
                        SettingsToggleRow(
                            title = "Turbo 16-bit RGB565 Video",
                            subtitle = "Halves VNC bandwidth for smooth 60–144 FPS guest motion",
                            checked = vncTurboVideoMode,
                            onCheckedChange = onSetTurboVideo,
                            testTag = "settings_toggle_turbo_video"
                        )
                        SettingsToggleRow(
                            title = "Auto-Fullscreen on VM Launch",
                            subtitle = "Automatically expand display console when booting a VM",
                            checked = autoFullscreenOnLaunch,
                            onCheckedChange = onSetAutoFullscreenOnLaunch,
                            testTag = "settings_toggle_auto_fullscreen"
                        )
                        SettingsToggleRow(
                            title = "Adaptive Refresh Rate (ARR) Sync",
                            subtitle = "Dynamically matches Android 15+ screen Hz to live VNC/VirGL FPS (30/60/120 Hz)",
                            checked = arrSyncEnabled,
                            onCheckedChange = onSetArrSyncEnabled,
                            testTag = "settings_toggle_arr_sync"
                        )
                        SettingsToggleRow(
                            title = "Show Live Performance HUD Overlay",
                            subtitle = "Displays top compact FPS / CPU / RAM / Thermal / Disk IO ticker over running VMs",
                            checked = showPerfHudDefault,
                            onCheckedChange = onSetShowPerfHudDefault,
                            testTag = "settings_toggle_perf_hud"
                        )
                    }
                }
            }

            // 2. Input, Touch, Trackpad & Kiosk Controls
            if (showInput) {
                item {
                    ThemedToolCard(
                        headerTitle = "Input, Trackpad & Kiosk",
                        headerSubtitle = "${cursorMode.label} • ${pointerSpeedScale}x",
                        tokens = tokens,
                        collapsible = true,
                        expanded = isExpandedFor("Input & Controls", expandInput),
                        onToggleExpand = { expandInput = !expandInput },
                        headerTestTag = "settings_header_input"
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.TouchApp, contentDescription = null, tint = tokens.primaryAccent)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Configure cursor physics, tactile feedback, and guest lock security",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Text("Default Cursor Input Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CursorInputMode.entries.forEach { mode ->
                                val isSel = cursorMode == mode
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetCursorMode(mode) },
                                    label = { Text(mode.label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_cursor_${mode.name.lowercase()}")
                                )
                            }
                        }

                        Text("Trackpad Pointer Speed (${String.format(Locale.US, "%.2fx", touchCalibration.pointerSpeedScale)})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = touchCalibration.pointerSpeedScale.coerceIn(0.4f, 3.0f),
                            onValueChange = { speed -> onSetPointerSpeedScale(speed) },
                            valueRange = 0.4f..3.0f,
                            modifier = Modifier.testTag("settings_pointer_speed_slider")
                        )

                        Text("Two-Finger Scroll Speed (${String.format(Locale.US, "%.2fx", touchCalibration.scrollSpeedMultiplier)})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = touchCalibration.scrollSpeedMultiplier.coerceIn(0.5f, 2.5f),
                            onValueChange = { s -> onUpdateTouchCalibration { it.copy(scrollSpeedMultiplier = s) } },
                            valueRange = 0.5f..2.5f,
                            modifier = Modifier.testTag("settings_scroll_speed_slider")
                        )

                        Text(
                            text = "Direct Touch Calibration Offset (X: ${touchCalibration.directTouchOffsetX.toInt()}px, Y: ${touchCalibration.directTouchOffsetY.toInt()}px)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onUpdateTouchCalibration { it.copy(directTouchOffsetX = (it.directTouchOffsetX - 2f).coerceIn(-48f, 48f)) } },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_touch_x_minus")
                            ) { Text("X-2") }
                            OutlinedButton(
                                onClick = { onUpdateTouchCalibration { it.copy(directTouchOffsetX = (it.directTouchOffsetX + 2f).coerceIn(-48f, 48f)) } },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_touch_x_plus")
                            ) { Text("X+2") }
                            OutlinedButton(
                                onClick = { onUpdateTouchCalibration { it.copy(directTouchOffsetY = (it.directTouchOffsetY - 2f).coerceIn(-48f, 48f)) } },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_touch_y_minus")
                            ) { Text("Y-2") }
                            OutlinedButton(
                                onClick = { onUpdateTouchCalibration { it.copy(directTouchOffsetY = (it.directTouchOffsetY + 2f).coerceIn(-48f, 48f)) } },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_touch_y_plus")
                            ) { Text("Y+2") }
                        }

                        SettingsToggleRow(
                            title = "Trackpad Ballistic Acceleration",
                            subtitle = "Precision pixel control when slow, rapid screen travel on fast flicks",
                            checked = touchCalibration.trackpadAcceleration,
                            onCheckedChange = { enabled -> onUpdateTouchCalibration { it.copy(trackpadAcceleration = enabled) } },
                            testTag = "settings_toggle_trackpad_accel"
                        )
                        SettingsToggleRow(
                            title = "Trackpad Tap-to-Click",
                            subtitle = "Single light tap acts as left mouse button click",
                            checked = touchCalibration.trackpadTapToClick,
                            onCheckedChange = { enabled -> onUpdateTouchCalibration { it.copy(trackpadTapToClick = enabled) } },
                            testTag = "settings_toggle_trackpad_tap_click"
                        )
                        SettingsToggleRow(
                            title = "Natural Scroll Direction",
                            subtitle = "Drag content like a smartphone touchscreen vs inverted wheel",
                            checked = touchCalibration.naturalScrolling,
                            onCheckedChange = { enabled -> onUpdateTouchCalibration { it.copy(naturalScrolling = enabled) } },
                            testTag = "settings_toggle_natural_scroll"
                        )
                        SettingsToggleRow(
                            title = "Long-Press Right Click (Direct Touch)",
                            subtitle = "Hold finger steady 420ms to open context menu; move to drag",
                            checked = touchCalibration.directTouchLongPressRightClick,
                            onCheckedChange = { enabled -> onUpdateTouchCalibration { it.copy(directTouchLongPressRightClick = enabled) } },
                            testTag = "settings_toggle_long_press_right_click"
                        )
                        SettingsToggleRow(
                            title = "Two-Finger Tap Right Click",
                            subtitle = "Tap two fingers simultaneously for instant right-click anywhere",
                            checked = touchCalibration.directTouchTwoFingerRightClick,
                            onCheckedChange = { enabled -> onUpdateTouchCalibration { it.copy(directTouchTwoFingerRightClick = enabled) } },
                            testTag = "settings_toggle_two_finger_right_click"
                        )
                        SettingsToggleRow(
                            title = "Show Precision Aim Crosshair Overlay",
                            subtitle = "Draws a subtle reticle on the guest cursor for fine touch/trackpad alignment",
                            checked = touchCalibration.showPrecisionCrosshair,
                            onCheckedChange = { enabled -> onUpdateTouchCalibration { it.copy(showPrecisionCrosshair = enabled) } },
                            testTag = "settings_toggle_touch_crosshair"
                        )
                        OutlinedButton(
                            onClick = onResetTouchCalibration,
                            shape = tokens.buttonShape(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_reset_touch_cal")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = "Reset Touch Calibration", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reset Touch & Trackpad Calibration", maxLines = 1, softWrap = false)
                        }

                        SettingsToggleRow(
                            title = "Tactile Haptic Feedback",
                            subtitle = "Crisp mechanical key clicks, gamepad triggers, and VM boot confirmation pulses",
                            checked = hapticsEnabled,
                            onCheckedChange = onSetHapticsEnabled,
                            testTag = "settings_toggle_haptics"
                        )

                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.4f))
                        Text("Kiosk Mode Unlock PIN (4-8 digits)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = kioskPinDraft,
                                onValueChange = { kioskPinDraft = it.filter { ch -> ch.isDigit() }.take(8) },
                                label = { Text("Kiosk PIN") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("settings_kiosk_pin_input")
                            )
                            Button(
                                onClick = { if (kioskPinDraft.length >= 4) onSetKioskPin(kioskPinDraft) },
                                enabled = kioskPinDraft.length >= 4,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("settings_save_kiosk_pin")
                            ) {
                                Text("Save PIN", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            // 3. Boot Automation & Startup
            if (showBootCard) {
                item {
                    ThemedToolCard(
                        headerTitle = "Boot & Startup Behavior",
                        headerSubtitle = if (autoBootAnyKeyEnabled) "Auto-Key ON" else "Manual Prompt",
                        tokens = tokens,
                        collapsible = true,
                        expanded = isExpandedFor("Boot & Hypervisors", expandBoot),
                        onToggleExpand = { expandBoot = !expandBoot },
                        headerTestTag = "settings_header_boot"
                    ) {
                        SettingsToggleRow(
                            title = "Auto-Press 'Boot Any Key' on Installer ISOs",
                            subtitle = "Automatically sends Space/Enter/Ret pulses when Windows/Linux UEFI CD-ROM prompts 'Press any key to boot from CD or DVD'",
                            checked = autoBootAnyKeyEnabled,
                            onCheckedChange = onSetAutoBootAnyKeyEnabled,
                            testTag = "settings_toggle_auto_boot_key"
                        )
                        SettingsToggleRow(
                            title = "Show Welcome Screen on Startup",
                            subtitle = "Display live silicon & QEMU readiness screen before main studio",
                            checked = showWelcomeOnLaunch,
                            onCheckedChange = onSetShowWelcomeOnLaunch,
                            testTag = "settings_toggle_welcome"
                        )
                        OutlinedButton(
                            onClick = onReopenWelcomeScreen,
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_open_welcome_now_button")
                        ) {
                            Text("Preview Welcome Screen Now", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // 4. Experimental Hypervisors (Root / ADB / Custom Kernel)
            if (showHypervisors) {
                item {
                    ExperimentalHypervisorsSettingsSection(
                        preFlightStatus = preFlightStatus,
                        onRefreshPreFlight = onRefreshPreFlight
                    )
                }
            }

            // 5. VM Speed & Engine Acceleration Controls
            if (showEngineSpeed) {
                item {
                    ThemedToolCard(
                        headerTitle = "VM Speed & Engine Acceleration",
                        headerSubtitle = if (globalSpeedOverrideEnabled) "$globalSpeedProfile • ${globalTcgTbSizeMb}M" else "Per-VM • ${globalTcgTbSizeMb}M",
                        tokens = tokens,
                        highlighted = globalSpeedOverrideEnabled,
                        collapsible = true,
                        expanded = isExpandedFor("Engine & Speed", expandEngineSpeed),
                        onToggleExpand = { expandEngineSpeed = !expandEngineSpeed },
                        headerTestTag = "settings_header_engine_speed"
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Bolt, contentDescription = null, tint = tokens.primaryAccent)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Override TCG JIT cache, Big-Core pinning, and async disk I/O to accelerate all VMs",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        SettingsToggleRow(
                            title = "Global Speed Override on Boot",
                            subtitle = "Apply the speed profile below to every VM at launch (protects XP/98 legacy storage)",
                            checked = globalSpeedOverrideEnabled,
                            onCheckedChange = onSetGlobalSpeedOverrideEnabled,
                            testTag = "settings_toggle_global_speed_override"
                        )

                        Text("Engine Speed Profile", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("ECO" to "Eco Battery", "BALANCED" to "Balanced", "TURBO_MAX" to "Turbo Max").forEach { (id, label) ->
                                val isSel = globalSpeedProfile == id
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetGlobalSpeedProfile(id) },
                                    label = { Text(label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_speed_profile_$id")
                                )
                            }
                        }

                        Text("TCG Translation Block Cache (${globalTcgTbSizeMb} MB)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(128, 256, 512, 1024, 2048).forEach { tb ->
                                val isSel = globalTcgTbSizeMb == tb
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetGlobalTcgTbSizeMb(tb) },
                                    label = { Text("${tb}M", maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_tb_$tb")
                                )
                            }
                        }

                        Text("Virtual Disk Cache Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("unsafe" to "Unsafe (Fastest)", "writeback" to "Writeback", "none" to "Direct (None)").forEach { (mode, label) ->
                                val isSel = globalDiskCacheMode == mode
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetGlobalDiskCacheMode(mode) },
                                    label = { Text(label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_disk_cache_$mode")
                                )
                            }
                        }

                        Text("Async Disk I/O Backend", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("threads" to "Threads", "io_uring" to "io_uring", "native" to "Native").forEach { (aio, label) ->
                                val isSel = globalDiskAioMode == aio
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetGlobalDiskAioMode(aio) },
                                    label = { Text(label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_disk_aio_$aio")
                                )
                            }
                        }

                        SettingsToggleRow(
                            title = "Dedicated IOThread0 Data Plane",
                            subtitle = "Offloads VirtIO block requests from vCPU threads for snappier OS boot",
                            checked = globalIoThreadEnabled,
                            onCheckedChange = onSetGlobalIoThreadEnabled,
                            testTag = "settings_toggle_iothread"
                        )
                        SettingsToggleRow(
                            title = "Pin VM Threads to Big Performance Cores",
                            subtitle = "Affines QEMU workers to Prime/Big ARM64 cores (${hostSpecs.bigCoreMaskHex})",
                            checked = globalPinPerformanceCores,
                            onCheckedChange = onSetGlobalPinPerformanceCores,
                            testTag = "settings_toggle_pin_big_cores"
                        )
                        SettingsToggleRow(
                            title = "Fast TRIM / Unmap Discard",
                            subtitle = "Reclaims deleted guest blocks back to QCOW2 host storage automatically",
                            checked = globalFastTrimDiscard,
                            onCheckedChange = onSetGlobalFastTrimDiscard,
                            testTag = "settings_toggle_fast_trim"
                        )
                        SettingsToggleRow(
                            title = "RAM Preallocation (-mem-prealloc)",
                            subtitle = "Pins guest pages upfront to cut mid-session allocation micro-stutters",
                            checked = globalRamPreallocEnabled,
                            onCheckedChange = onSetGlobalRamPreallocEnabled,
                            testTag = "settings_toggle_ram_prealloc"
                        )

                        Button(
                            onClick = onBoostAllVms,
                            colors = snapVmPrimaryButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_boost_all_vms_button")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Boost All Saved VMs to Max Speed", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // 6. Audio & Power Governor
            if (showAudioPower) {
                item {
                    ThemedToolCard(
                        headerTitle = "Audio & Power Governor",
                        headerSubtitle = if (startVmsMuted) "Muted" else "${(audioVolume * 100).roundToInt()}% • ${audioLatencyMode.label}",
                        tokens = tokens,
                        collapsible = true,
                        expanded = isExpandedFor("Audio & Power", expandAudioPower),
                        onToggleExpand = { expandAudioPower = !expandAudioPower },
                        headerTestTag = "settings_header_audio_power"
                    ) {
                        Text(
                            text = "Master Guest Audio Volume (${(audioVolume * 100).roundToInt()}%)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Slider(
                            value = audioVolume.coerceIn(0f, 1f),
                            onValueChange = onSetAudioVolume,
                            valueRange = 0f..1f,
                            modifier = Modifier.fillMaxWidth().testTag("settings_audio_volume_slider")
                        )

                        Text("Audio Pipeline Latency Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            AudioLatencyMode.entries.forEach { mode ->
                                val isSel = audioLatencyMode == mode
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetAudioLatencyMode(mode) },
                                    label = { Text(mode.label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_audio_latency_${mode.name.lowercase()}")
                                )
                            }
                        }

                        SettingsToggleRow(
                            title = "Start VMs Muted",
                            subtitle = "Silence live QEMU stereo audio automatically when a VM boots",
                            checked = startVmsMuted,
                            onCheckedChange = onSetStartVmsMuted,
                            testTag = "settings_toggle_start_muted"
                        )
                        SettingsToggleRow(
                            title = "Keep Screen On While VM Active",
                            subtitle = "Prevents screen timeout during OS installs and benchmarks",
                            checked = keepScreenOnWhenVmActive,
                            onCheckedChange = onSetKeepScreenOnWhenVmActive,
                            testTag = "settings_toggle_keep_screen_on"
                        )
                        SettingsToggleRow(
                            title = "Android Sustained Performance Mode",
                            subtitle = "Hints Android thermal governor for steady long-run CPU clocks",
                            checked = sustainedPerformanceMode,
                            onCheckedChange = onSetSustainedPerformanceMode,
                            testTag = "settings_toggle_sustained_perf"
                        )
                        SettingsToggleRow(
                            title = "Auto-Suspend VM on Screen Lock / Call",
                            subtitle = "Sends QMP stop when Android locks the screen to save battery and prevent OOM",
                            checked = autoSuspendOnLockEnabled,
                            onCheckedChange = onSetAutoSuspendOnLockEnabled,
                            testTag = "settings_toggle_auto_suspend_lock"
                        )
                    }
                }
            }

            // 7. Automated Thermal Throttling Governor
            if (showThermal) {
                item {
                    val tempText = if (hostSpecs.batteryTempC > 0f) {
                        String.format(Locale.US, "%.1f°C", hostSpecs.batteryTempC)
                    } else {
                        "Sensor N/A"
                    }
                    val badgeText = when {
                        thermalThrottleStatus.isThrottled -> "$tempText • THROTTLED"
                        thermalThrottleEnabled -> "$tempText • ARMED"
                        else -> "$tempText • OFF"
                    }
                    ThemedToolCard(
                        headerTitle = "Automated Thermal Throttling",
                        headerSubtitle = badgeText,
                        tokens = tokens,
                        highlighted = thermalThrottleStatus.isThrottled,
                        collapsible = true,
                        expanded = isExpandedFor("Thermal Guard", expandThermal),
                        onToggleExpand = { expandThermal = !expandThermal },
                        headerTestTag = "settings_header_thermal"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    imageVector = Icons.Default.Thermostat,
                                    contentDescription = null,
                                    tint = if (thermalThrottleStatus.isThrottled) Color(0xFFF59E0B) else tokens.primaryAccent
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("Auto Thermal Throttling", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "Automatically lowers VM refresh rate & vCPU load above ${thermalThresholdC.toInt()}°C (or Severe OS thermal)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .snapVmSunkenPanel(tokens)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            val statusColor = when {
                                thermalThrottleStatus.isThrottled -> Color(0xFFF59E0B)
                                thermalThrottleEnabled -> Color(0xFF10B981)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Text(
                                text = when {
                                    thermalThrottleStatus.isThrottled ->
                                        "ACTIVE THROTTLE: ${thermalThrottleStatus.triggerReason ?: "Over threshold"}"
                                    thermalThrottleEnabled ->
                                        "STANDBY (COOL): SoC limit ${thermalThresholdC.toInt()}°C (releases ${(thermalThresholdC - ThermalThrottleGovernor.DEFAULT_HYSTERESIS_C).toInt()}°C) • Battery guard ${ThermalThrottleGovernor.BATTERY_PROTECT_C.toInt()}°C"
                                    else ->
                                        "DISABLED: Full speed unrestricted regardless of device temperature"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                            Text(
                                text = "Temp: $tempText • Battery: ${thermalThrottleStatus.batteryLevelPercent}% • Auto-Eco triggers at SoC >= ${thermalThresholdC.toInt()}°C, Batt >= ${ThermalThrottleGovernor.BATTERY_PROTECT_C.toInt()}°C, or < 15% battery • Target: ${thermalThrottleStatus.effectiveFps} FPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        SettingsToggleRow(
                            title = "Enable Automated Thermal Throttling",
                            subtitle = "Steps down FPS and/or vCPU scheduling when hot, and auto-restores after cooling 2°C",
                            checked = thermalThrottleEnabled,
                            onCheckedChange = onSetThermalThrottleEnabled,
                            testTag = "settings_toggle_thermal_throttle"
                        )

                        Text("CPU/SoC Trigger Threshold (55–85°C)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ThermalThrottleGovernor.SELECTABLE_THRESHOLDS_C.forEach { threshold ->
                                val isSel = kotlin.math.abs(thermalThresholdC - threshold) < 0.5f
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetThermalThresholdC(threshold) },
                                    label = { Text("${threshold.toInt()}°C", maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_thermal_threshold_${threshold.toInt()}")
                                )
                            }
                        }

                        Text("Throttling Action Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ThermalThrottleAction.entries.forEach { action ->
                                val isSel = thermalThrottleAction == action
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSetThermalThrottleAction(action) },
                                    label = { Text(action.label, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_thermal_action_${action.id}")
                                )
                            }
                        }
                        Text(
                            text = thermalThrottleAction.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (thermalThrottleAction != ThermalThrottleAction.REDUCE_VCPU_ONLY) {
                            Text("Throttled Refresh Rate Cap", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ThermalThrottleGovernor.SELECTABLE_THROTTLED_FPS.forEach { fps ->
                                    val isSel = thermalThrottledFps == fps
                                    FilterChip(
                                        selected = isSel,
                                        onClick = { onSetThermalThrottledFps(fps) },
                                        label = { Text("$fps FPS", maxLines = 1, softWrap = false) },
                                        shape = tokens.buttonShape(),
                                        colors = snapVmFilterChipColors(tokens),
                                        border = snapVmFilterChipBorder(tokens, selected = isSel),
                                        modifier = Modifier.testTag("settings_thermal_fps_$fps")
                                    )
                                }
                            }
                        }

                        if (thermalThrottleAction != ThermalThrottleAction.REDUCE_FPS_ONLY) {
                            Text("Throttled vCPU Cap (Next Launch & Live Core Unpin)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ThermalThrottleGovernor.SELECTABLE_VCPU_CAPS.forEach { cap ->
                                    val isSel = thermalThrottledVcpuCap == cap
                                    FilterChip(
                                        selected = isSel,
                                        onClick = { onSetThermalThrottledVcpuCap(cap) },
                                        label = { Text("$cap vCPU${if (cap > 1) "s" else ""}", maxLines = 1, softWrap = false) },
                                        shape = tokens.buttonShape(),
                                        colors = snapVmFilterChipColors(tokens),
                                        border = snapVmFilterChipBorder(tokens, selected = isSel),
                                        modifier = Modifier.testTag("settings_thermal_vcpu_$cap")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 8. True OS Themes Selector + Live Preview
            if (showAppearance) {
                item {
                    ThemedToolCard(
                        headerTitle = "True OS Themes • Appearance Studio",
                        headerSubtitle = osTheme.label,
                        tokens = tokens,
                        highlighted = true,
                        collapsible = true,
                        expanded = isExpandedFor("Appearance", expandAppearance),
                        onToggleExpand = { expandAppearance = !expandAppearance },
                        headerTestTag = "settings_header_appearance"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Palette, contentDescription = null, tint = tokens.primaryAccent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("True OS Themes", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "Instant full-app shell skin (VM display stays hardware-black)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = osTheme.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.primaryAccent,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        val truePresets = OsVisualTheme.trueOsPresets
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            truePresets.chunked(2).forEach { rowThemes ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowThemes.forEach { preset ->
                                        val presetTokens = remember(preset) { themeTokensFor(preset) }
                                        val isSelected = osTheme == preset
                                        TrueOsThemePresetTile(
                                            preset = preset,
                                            presetTokens = presetTokens,
                                            selected = isSelected,
                                            onClick = { onSelectOsTheme(preset) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (rowThemes.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Distro Accents:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OsVisualTheme.distroPresets.forEach { theme ->
                                val isSel = osTheme == theme
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSelectOsTheme(theme) },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(Color(theme.accentHex))
                                        )
                                    },
                                    label = { Text(theme.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                                    shape = tokens.buttonShape(),
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected = isSel),
                                    modifier = Modifier.testTag("settings_theme_${theme.id}")
                                )
                            }
                        }

                        TrueOsThemeLivePreviewCard(tokens = tokens)
                    }
                }
            }

            // 9. Custom Mesa Turnip / Zink GPU Drivers
            if (showGpu) {
                item {
                    GpuDriversSettingsSection(
                        gpuProbeResult = hostGpuProbe,
                        installedDrivers = installedTurnipDrivers,
                        activeDriverId = activeTurnipDriverId,
                        tuDebugSysmemEnabled = turnipTuDebugSysmem,
                        autoInstallBusy = turnipAutoInstallBusy,
                        onCheckDriverUpdates = onCheckTurnipUpdates,
                        onImportCustomDriver = onImportCustomTurnip,
                        onSelectDriver = onSelectVulkanDriver,
                        onDeleteDriver = onDeleteVulkanDriver,
                        onSetTuDebugSysmem = onSetTuDebugSysmem
                    )
                }
            }

            // 10. Storage, Backups, Permissions & Reset
            if (showStorage) {
                item {
                    ThemedToolCard(
                        headerTitle = "Disk Storage, Backups & Maintenance",
                        headerSubtitle = DiskImageParser.formatSize(storageBreakdown.disksBytes),
                        tokens = tokens,
                        collapsible = true,
                        expanded = isExpandedFor("Storage & System", expandStorage),
                        onToggleExpand = { expandStorage = !expandStorage },
                        headerTestTag = "settings_header_storage"
                    ) {
                        Text("Default New Virtual Disk Folder", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = diskTargetDirectoryName,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.primaryAccent
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = onPickDiskTargetDirectoryClick,
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.weight(1f).testTag("settings_pick_disk_dir")
                            ) {
                                Text("Choose Folder", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onResetDiskTargetDirectoryClick,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.weight(1f).testTag("settings_reset_disk_dir")
                            ) {
                                Text("Use Internal", maxLines = 1, softWrap = false)
                            }
                        }

                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.4f))

                        Text("Storage Breakdown & Quick Cleanup", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        StorageMetricRow("VM Disks", DiskImageParser.formatSize(storageBreakdown.disksBytes))
                        StorageMetricRow("UEFI / Firmware / Drivers", DiskImageParser.formatSize(storageBreakdown.assetsBytes + storageBreakdown.qemuShareBytes))
                        StorageMetricRow("SAF Cache & Sockets", DiskImageParser.formatSize(storageBreakdown.safCacheBytes + storageBreakdown.tempAudioAndScreenshotsBytes))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onCleanCacheAndSockets,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("settings_clean_cache_sockets")
                            ) {
                                Text("Clean Cache & Sockets", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onExportCloudConfigBackupClick,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("settings_export_cloud_backup")
                            ) {
                                Text("Backup Configs (JSON)", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onImportCloudConfigBackupClick,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("settings_import_cloud_backup")
                            ) {
                                Text("Restore Configs", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onImportSnapVmClick,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("settings_import_snapvm")
                            ) {
                                Text("Import .snapvm", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = onBuildFolderToIsoClick,
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("settings_folder_to_iso")
                            ) {
                                Text("Folder -> ISO", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = { showCheatSheet = true },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("settings_open_cheat_sheet")
                            ) {
                                Text("Cheat Sheet", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                item {
                    ThemedToolCard(
                        headerTitle = "App Permissions & System Access",
                        headerSubtitle = if (notificationGranted) "All Granted" else "Action Needed",
                        tokens = tokens,
                        collapsible = true,
                        expanded = isExpandedFor("Storage & System", expandPermissions),
                        onToggleExpand = { expandPermissions = !expandPermissions },
                        headerTestTag = "settings_header_permissions"
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .snapVmSunkenPanel(tokens)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    imageVector = if (notificationGranted) Icons.Default.CheckCircle else Icons.Default.NotificationsActive,
                                    contentDescription = null,
                                    tint = if (notificationGranted) Color(0xFF10B981) else tokens.primaryAccent
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("Foreground VM Notifications", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = if (notificationGranted) "POST_NOTIFICATIONS granted" else "Required on Android 13+ to show running VM service",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!notificationGranted && requiresNotifPermission) {
                                Button(
                                    onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    colors = snapVmPrimaryButtonColors(tokens),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.testTag("settings_grant_notifications_button")
                                ) {
                                    Text("Grant", maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        Text(
                            text = "Install-time permissions active: INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, WAKE_LOCK, FOREGROUND_SERVICE, VIBRATE, MODIFY_AUDIO_SETTINGS. Storage uses zero-permission Android SAF (Scoped Storage).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.weight(1f).testTag("settings_open_android_app_info")
                            ) {
                                Text("Android App Info", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    try {
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.fromParts("package", context.packageName, null)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                },
                                shape = tokens.buttonShape(),
                                modifier = Modifier.weight(1f).testTag("settings_open_battery_settings")
                            ) {
                                Text("Battery Settings", maxLines = 1, softWrap = false)
                            }
                        }

                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.4f))

                        OutlinedButton(
                            onClick = { showResetConfirmDialog = true },
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_reset_all_defaults")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Restore All Recommended Settings", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // 11. Live GitHub App Updates & Push Notification Panel
            if (showUpdates) {
                item {
                    AppUpdatesSettingsSection(
                        updateState = appUpdateState,
                        autoCheckEnabled = appUpdateAutoCheckEnabled,
                        notificationGranted = notificationGranted,
                        requiresNotificationPermission = requiresNotifPermission,
                        onCheckUpdatesNow = onCheckAppUpdates,
                        onSetAutoCheckEnabled = onSetAppUpdateAutoCheckEnabled,
                        onRequestNotificationPermission = {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onPostUpdateNotificationNow = onPostAppUpdateNotification
                    )
                }
            }
        }
    }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            title = { Text("Restore Default Settings?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Resets Display, Shaders, Trackpad Speed, Audio, Boot Key Automation, Global Engine Overrides, and Thermal Governor to recommended defaults. Saved VMs and virtual disks are kept.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirmDialog = false
                        onResetAllSettingsToDefaults()
                    },
                    modifier = Modifier.testTag("settings_confirm_reset_defaults")
                ) {
                    Text("Restore Defaults")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showCheatSheet) {
        StudioCheatSheetDialog(onDismiss = { showCheatSheet = false })
    }
}

@Composable
private fun QemuFilesInventorySection(
    preFlightStatus: QemuPreFlightStatus,
    qemuFileInventory: List<QemuBundledFileEntry>,
    onReExtractAllQemuFiles: () -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf("All") }

    val categories = listOf("All", "UEFI/EDK2", "BIOS", "VGA BIOS", "EFI/PXE NIC", "Firmware JSON", "Keymap", "Other ROM", "ARM64 ELF .so")

    val filteredShareFiles = remember(qemuFileInventory, searchQuery, selectedCategory) {
        if (selectedCategory == "ARM64 ELF .so") {
            emptyList()
        } else {
            qemuFileInventory.filter { entry ->
                (selectedCategory == "All" || entry.category == selectedCategory) &&
                    (searchQuery.isBlank() || entry.relativePath.contains(searchQuery, ignoreCase = true) || entry.category.contains(searchQuery, ignoreCase = true))
            }
        }
    }

    val filteredNativeLibs = remember(preFlightStatus.installedNativeSoFiles, searchQuery, selectedCategory) {
        if (selectedCategory != "All" && selectedCategory != "ARM64 ELF .so") {
            emptyList()
        } else {
            preFlightStatus.installedNativeSoFiles.filter { name ->
                val lower = name.lowercase()
                val isWineTranslatorBinary = lower.contains("box64") || lower.contains("fex") || lower.contains("wine")
                !isWineTranslatorBinary && (searchQuery.isBlank() || name.contains(searchQuery, ignoreCase = true))
            }
        }
    }

    val totalShareBytes = remember(qemuFileInventory) { qemuFileInventory.sumOf { it.sizeBytes } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("qemu_files_inventory_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Complete Bundled QEMU 11.1.4 File Pack", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = "${qemuFileInventory.size} Firmware/BIOS/UEFI/NVRAM/VGA/NIC/JSON/Keymap files (${DiskImageParser.formatSize(totalShareBytes)}) + ${preFlightStatus.installedNativeSoFiles.size} ARM64 ELF binaries & shared libraries.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "Share Dir (-L): ${preFlightStatus.qemuShareDir.ifBlank { "filesDir/qemu-share" }}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = onReExtractAllQemuFiles,
                        modifier = Modifier.fillMaxWidth().testTag("reextract_all_qemu_files_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Re-Extract & Verify Files", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search BIOS, UEFI, EDK2, VGA, keymap, .so...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("qemu_files_search_input")
            )
        }

        item {
            val tokens = LocalSnapVmThemeTokens.current
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { cat ->
                    val isSel = selectedCategory == cat
                    FilterChip(
                        selected = isSel,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat, maxLines = 1, softWrap = false) },
                        shape = tokens.buttonShape(),
                        colors = snapVmFilterChipColors(tokens),
                        border = snapVmFilterChipBorder(tokens, selected = isSel)
                    )
                }
            }
        }

        if (filteredShareFiles.isNotEmpty()) {
            item {
                Text(
                    text = "Extracted QEMU Share Data Files (${filteredShareFiles.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            items(filteredShareFiles, key = { "share_${it.relativePath}" }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.relativePath,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = entry.category,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Text(
                        text = DiskImageParser.formatSize(entry.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (filteredNativeLibs.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Native ARM64 ELF Binaries & Shared Libraries (${filteredNativeLibs.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            items(filteredNativeLibs, key = { "lib_$it" }) { libName ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = libName,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "ARM64 ELF",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(text = value, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SettingsToggleRow(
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
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = snapVmSwitchColors(tokens),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun TrueOsThemePresetTile(
    preset: OsVisualTheme,
    presetTokens: SnapVmThemeTokens,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .snapVmCardChrome(
                tokens = presetTokens,
                containerColor = presetTokens.cardContainerColor,
                isHighlighted = selected
            )
            .clickable(onClick = onClick)
            .testTag("settings_theme_${preset.id}")
    ) {
        // Mini OS Header Preview Bar
        when {
            presetTokens.hasHeaderBar && presetTokens.headerGradientColors.size >= 2 && preset == OsVisualTheme.WINDOWS_XP_LUNA -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .background(Brush.verticalGradient(presetTokens.headerGradientColors))
                )
            }
            preset == OsVisualTheme.WINDOWS_95_CLASSIC -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .background(Brush.horizontalGradient(presetTokens.headerGradientColors))
                )
            }
            preset == OsVisualTheme.WINDOWS_81_METRO -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .background(presetTokens.headerSolidColor)
                )
            }
            preset == OsVisualTheme.WINDOWS_10_FLUENT -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .background(presetTokens.headerSolidColor)
                )
            }
            preset == OsVisualTheme.WINDOWS_7_AERO -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .background(Brush.verticalGradient(presetTokens.headerGradientColors))
                )
            }
            presetTokens.hasTrafficLights -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(presetTokens.elevatedSurfaceColor)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MacTrafficLightDots(dotSize = 6.dp)
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(presetTokens.primaryAccent, presetTokens.secondaryAccent)
                            )
                        )
                )
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(if (presetTokens.hasWin95Bevel) RoundedCornerShape(0.dp) else CircleShape)
                            .background(presetTokens.primaryAccent)
                    )
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = presetTokens.textPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Selected theme",
                        tint = presetTokens.primaryAccent,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Text(
                text = preset.badge,
                style = MaterialTheme.typography.labelSmall,
                color = presetTokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TrueOsThemeLivePreviewCard(tokens: SnapVmThemeTokens) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tokens.nestedPanelShape())
            .background(tokens.backgroundColor)
            .border(1.dp, tokens.borderColor.copy(alpha = 0.7f), tokens.nestedPanelShape())
            .padding(10.dp)
            .testTag("settings_theme_live_preview"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "LIVE THEME PREVIEW • ${tokens.theme.label.uppercase()}",
            style = MaterialTheme.typography.labelSmall,
            color = if (tokens.isLightSurface) tokens.textPrimary else tokens.primaryAccent,
            fontWeight = FontWeight.Bold
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens, isHighlighted = true)
        ) {
            if (tokens.hasHeaderBar) {
                SnapVmWindowHeaderStrip(
                    title = "Windows 11 ARM64 • Workstation VM",
                    subtitle = "${tokens.cardTopCornerRadius.value.toInt()}dp",
                    tokens = tokens
                )
            }
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SnapVM Studio Preview",
                            style = MaterialTheme.typography.titleSmall,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Sample Preview • 4 vCPU • 4096 MB • TPM 2.0",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(tokens.buttonShape())
                            .background(tokens.primaryActionContainer)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Launch",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.primaryActionContent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StudioCheatSheetDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember {
        listOf("All") + com.ruralerides.snapvm.engine.StudioCheatSheetCatalog.entries.map { it.category }.distinct()
    }
    val filteredEntries = remember(searchQuery, selectedCategory) {
        com.ruralerides.snapvm.engine.StudioCheatSheetCatalog.entries.filter { entry ->
            (selectedCategory == "All" || entry.category == selectedCategory) &&
                (searchQuery.isBlank() ||
                    entry.title.contains(searchQuery, ignoreCase = true) ||
                    entry.commandOrTip.contains(searchQuery, ignoreCase = true) ||
                    entry.explanation.contains(searchQuery, ignoreCase = true))
        }
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "QEMU / Linux / Windows Cheat Sheet",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search commands, QEMU flags, HMP...") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cheat_sheet_search_input")
                )
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredEntries, key = { "${it.category}_${it.title}" }) { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = entry.category,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                        cm?.setPrimaryClip(android.content.ClipData.newPlainText(entry.title, entry.commandOrTip))
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("cheat_sheet_copy_${entry.title.lowercase().replace(" ", "_")}")
                                ) {
                                    Text("Copy", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Text(
                                text = entry.commandOrTip,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = entry.explanation,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("cheat_sheet_close_button")
            ) {
                Text("Close")
            }
        }
    )
}
